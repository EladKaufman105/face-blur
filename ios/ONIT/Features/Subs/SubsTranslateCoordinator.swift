// The one place translation requests go to, so a translation does not depend on which screen is up (the panel, a template
// in the editor, a batch). Requests wait in a queue; the host view that appeared last runs the first one
// (SubsTranslateApple.swift). `SubsTranslateQueue` holds the decisions, with no system types (unit-tested).
//
// BACKGROUND: Apple's Translation is not relied on there, also while iOS 26 lets the app's other work go on
// (App/BackgroundWork.swift). A request is not started in the background, one that was running is run again from its
// start when the app is back, and one that failed after a visit to the background is tried again. It is never dropped:
// it ends with a translation, an error, or the caller's own cancel.
import Foundation
import Combine
import UIKit

struct SubsTranslateQueue: Equatable {
    /// One run of one request: a request that has to run again gets a new attempt, and the old run's answer is ignored.
    struct Key: Equatable {
        let ticket: UUID
        let attempt: Int
    }

    private(set) var waiting: [UUID] = []
    private(set) var hosts: [UUID] = []
    /// The host that runs the first request now.
    private(set) var takenBy: UUID?
    private(set) var attempt = 0
    private(set) var suspended = false

    var head: Key? { waiting.first.map { Key(ticket: $0, attempt: attempt) } }

    /// What `host` should start now: nil when there is nothing for it.
    func trigger(for host: UUID) -> Key? {
        guard !suspended, takenBy == nil, host == hosts.last else { return nil }
        return head
    }

    mutating func add(_ ticket: UUID) { waiting.append(ticket) }

    /// Cancelled, failed or answered.
    mutating func remove(_ ticket: UUID) {
        if waiting.first == ticket { takenBy = nil }
        waiting.removeAll { $0 == ticket }
    }

    mutating func hostAppeared(_ host: UUID) {
        if !hosts.contains(host) { hosts.append(host) }
    }

    /// A host that went away while it ran the request: the request runs again in another one.
    mutating func hostGone(_ host: UUID) {
        hosts.removeAll { $0 == host }
        if takenBy == host { again() }
    }

    mutating func suspend() {
        suspended = true
        if takenBy != nil { again() }
    }

    mutating func resume() { suspended = false }

    /// Run `key` ended with no answer and nothing here asked for that (SwiftUI cancelled its task): it runs again.
    /// A run already replaced (another attempt, a host gone, the background) is left as it is.
    mutating func requeue(_ key: Key) -> Bool {
        guard takenBy != nil, head == key else { return false }
        again()
        return true
    }

    private mutating func again() {
        takenBy = nil
        attempt += 1
    }

    mutating func take(host: UUID, key: Key) -> Bool {
        guard trigger(for: host) == key else { return false }
        takenBy = host
        return true
    }

    /// An answer of run `key`: true when it is the run that counts (the request is then off the queue).
    mutating func complete(_ key: Key) -> Bool {
        guard takenBy != nil, head == key else { return false }
        remove(key.ticket)
        return true
    }
}

/// State changes happen on the main thread.
final class SubsTranslateCoordinator: ObservableObject, SubsTranslating {
    static let shared = SubsTranslateCoordinator()

    /// How long a request may wait at the head with no host taking it.
    private static let startWait: TimeInterval = 20

    @Published private(set) var queue = SubsTranslateQueue()
    private var tickets: [UUID: SubsTranslateTicket] = [:]
    private var observers: [NSObjectProtocol] = []

    init() {
        if AppFront.shared.inBackground { queue.suspend() }
        let nc = NotificationCenter.default
        observers.append(nc.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main) { [weak self] _ in
            self?.queue.suspend()
        })
        observers.append(nc.addObserver(forName: UIApplication.willEnterForegroundNotification, object: nil, queue: .main) { [weak self] _ in
            guard let self = self else { return }
            self.queue.resume()
            self.watch()
        })
    }

    deinit {
        for o in observers { NotificationCenter.default.removeObserver(o) }
    }

    func translate(_ texts: [String], from: String, to: String, progress: @escaping (SubsTranslateStage, Double) -> Void) async throws -> [String] {
        while true {
            try Task.checkCancellation()
            let mark = AppFront.shared.mark()
            do {
                return try await once(texts, from: from, to: to, progress: progress)
            } catch {
                if error is CancellationError || Task.isCancelled || !AppFront.shared.wasInBackground(since: mark) { throw error }
                // Failed after a visit to the background: again, once the app is in front.
                while AppFront.shared.inBackground { try await Task.sleep(nanoseconds: 300_000_000) }
            }
        }
    }

    private func once(_ texts: [String], from: String, to: String, progress: @escaping (SubsTranslateStage, Double) -> Void) async throws -> [String] {
        let ticket = SubsTranslateTicket(texts: texts, from: from, to: to, progress: progress)
        return try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { (c: CheckedContinuation<[String], Error>) in
                ticket.attach(c)
                if Task.isCancelled { ticket.finish(.failure(CancellationError())); return }
                DispatchQueue.main.async { [weak self] in
                    guard let self = self else { ticket.finish(.failure(SubsTranslateError.interrupted)); return }
                    if ticket.isFinished { return }
                    self.tickets[ticket.id] = ticket
                    self.queue.add(ticket.id)
                    self.watch()
                }
            }
        } onCancel: { [weak self] in
            ticket.finish(.failure(CancellationError()))
            DispatchQueue.main.async { self?.drop(ticket.id) }
        }
    }

    private func drop(_ id: UUID) {
        tickets[id] = nil
        queue.remove(id)
        watch()
    }

    /// A first request that no host takes fails instead of waiting for ever.
    private func watch() {
        guard let key = queue.head, queue.takenBy == nil, !queue.suspended else { return }
        DispatchQueue.main.asyncAfter(deadline: .now() + SubsTranslateCoordinator.startWait) { [weak self] in
            guard let self = self, self.queue.head == key, self.queue.takenBy == nil, !self.queue.suspended else { return }
            self.tickets[key.ticket]?.finish(.failure(SubsTranslateError.interrupted))
            self.drop(key.ticket)
        }
    }

    // MARK: the hosts

    func hostAppeared(_ host: UUID) { queue.hostAppeared(host) }

    func hostGone(_ host: UUID) {
        queue.hostGone(host)
        watch()
    }

    func ticket(_ id: UUID) -> SubsTranslateTicket? { tickets[id] }

    @MainActor
    func take(host: UUID, key: SubsTranslateQueue.Key) -> SubsTranslateTicket? {
        guard queue.take(host: host, key: key) else { return nil }
        return tickets[key.ticket]
    }

    /// The host's run returned nothing: the request goes back in the queue (with the usual wait for a host).
    @MainActor
    func requeue(_ key: SubsTranslateQueue.Key) {
        if queue.requeue(key) { watch() }
    }

    @MainActor
    func complete(_ key: SubsTranslateQueue.Key, _ result: Result<[String], Error>) {
        guard queue.complete(key) else { return }
        let t = tickets[key.ticket]
        tickets[key.ticket] = nil
        t?.finish(result)
        watch()
    }
}
