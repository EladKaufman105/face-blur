// Background processing (iOS 26+): while long work shows in TaskCenter, the app holds a BGContinuedProcessingTask, so the
// work goes on after the person leaves the app. The system shows it as a Live Activity and may stop it (or the person may,
// there): then `BackgroundWork.stopped` is posted and the work pauses as it does without this. On iOS 17-25 (or a build
// with an older compiler) nothing happens here and `isHeld` is always false. ARCHITECTURE.md "Background work".
//
// The GPU may not be used in the background: `AppFront` is what every GPU user asks (Engine/DualModel.swift, the
// recognizer switch in Features/Subs, Render/RenderContexts.swift).
import Foundation
import UIKit
#if compiler(>=6.2)
import BackgroundTasks
#endif

/// "The app is in the background", readable from any thread. It also counts the entries, so a step can ask whether the app
/// was in the background at any time while it ran.
final class AppFront: @unchecked Sendable {
    static let shared = AppFront()

    struct Mark: Equatable {
        fileprivate var entries: Int
        fileprivate var inBackground: Bool
    }

    private let lock = NSLock()
    private var background = false
    private var entries = 0
    private var observers: [NSObjectProtocol] = []

    var inBackground: Bool {
        lock.lock()
        defer { lock.unlock() }
        return background
    }

    func set(background on: Bool) {
        lock.lock()
        if on && !background { entries += 1 }
        background = on
        lock.unlock()
    }

    func mark() -> Mark {
        lock.lock()
        defer { lock.unlock() }
        return Mark(entries: entries, inBackground: background)
    }

    /// In the background when the mark was taken, now, or in between.
    func wasInBackground(since m: Mark) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        return m.inBackground || background || entries != m.entries
    }

    /// Follows the app's notifications (the shared one only; called once, at launch). `queue: nil`: the flag is set while
    /// the notification is posted, before any other observer reacts and before iOS takes the GPU away.
    func observe() {
        guard observers.isEmpty else { return }
        let nc = NotificationCenter.default
        observers.append(nc.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: nil) { [weak self] _ in
            self?.set(background: true)
        })
        observers.append(nc.addObserver(forName: UIApplication.willEnterForegroundNotification, object: nil, queue: nil) { [weak self] _ in
            self?.set(background: false)
        })
    }
}

/// The decisions, with no system types (unit-tested).
struct BackgroundRules: Equatable {
    enum Action: Equatable {
        case nothing
        /// Ask the system to let the work go on.
        case submit
        /// Mirror the progress and the title into the held task.
        case update
        /// The work is over: end the held task.
        case complete
        /// The work is over before the system gave the task: take the request back.
        case cancelRequest
        /// The stopped work has unwound: end the stopped task.
        case finishStopped
    }

    /// Tasks at work (a paused one is not).
    var taskCount: Int
    var inFront: Bool
    var requestOut: Bool
    var held: Bool
    /// The system refused or stopped a request: none is made again until the work ends or the app comes back.
    var blocked: Bool = false
    /// The held task was stopped and waits for the work to unwind.
    var stopping: Bool = false

    var action: Action {
        if stopping { return taskCount == 0 ? .finishStopped : .nothing }
        if taskCount == 0 {
            if held { return .complete }
            return requestOut ? .cancelRequest : .nothing
        }
        if held { return .update }
        return !requestOut && inFront && !blocked ? .submit : .nothing
    }

    /// How long work must have lasted before the system is asked (the request shows a Live Activity: a short task must
    /// not). None for work that is known to take a while.
    static func submitDelay(long: [Bool]) -> Double {
        return long.contains(true) ? 0 : 3
    }

    /// The mean of the tasks' progress, a task with none counted as 0.
    static func progress(_ values: [Double?]) -> Double {
        if values.isEmpty { return 0 }
        let sum = values.reduce(0.0) { $0 + min(1, max(0, $1 ?? 0)) }
        return sum / Double(values.count)
    }
}

/// The held task's progress: it never goes back. When the mean drops (a task was added, or one job handed over to the
/// next), what is left of the bar is shared out again from where it stands, with some room kept for another drop.
struct BackgroundProgress: Equatable {
    private(set) var shown = 0.0
    private var base = 0.0
    private var from = 0.0
    private var last = 0.0

    mutating func next(_ value: Double) -> Double {
        let v = min(1, max(0, value))
        if v < last {
            base = shown
            from = v
        }
        last = v
        let share = from < 1 ? (v - from) / (1 - from) : 0
        shown = max(shown, base + (1 - base) * 0.9 * share)
        return shown
    }
}

/// A bool behind a lock (`isHeld` is read outside the main actor).
private final class LockedFlag: @unchecked Sendable {
    private let lock = NSLock()
    private var on = false
    var value: Bool {
        get { lock.lock(); defer { lock.unlock() }; return on }
        set { lock.lock(); on = newValue; lock.unlock() }
    }
}

@MainActor
final class BackgroundWork {
    static let shared = BackgroundWork()

    /// Posted on the main thread when the system (or the person, in the Live Activity) stops the held task.
    nonisolated static let stopped = Notification.Name("ONITBackgroundWorkStopped")
    /// Listed in Info.plist `BGTaskSchedulerPermittedIdentifiers` (ios/project.yml).
    nonisolated static let identifier = "com.elad.onit.work"

    /// This device and this build can go on in the background.
    nonisolated static var isSupported: Bool {
        #if compiler(>=6.2)
        if #available(iOS 26.0, *) { return true }
        #endif
        return false
    }

    private nonisolated static let heldFlag = LockedFlag()
    /// The system is letting the work continue.
    nonisolated static var isHeld: Bool { return heldFlag.value }

    private nonisolated static let askedFlag = LockedFlag()
    /// The background task is held or asked for: only then may a screen say the app can be left.
    nonisolated static var isAsked: Bool { return askedFlag.value }

    private func noteAsked() {
        BackgroundWork.askedFlag.value = requestOut || (held != nil && !stopping)
    }

    private var tasks: [ActiveTask] = []
    private var requestOut = false { didSet { noteAsked() } }
    private var blocked = false
    /// The BGContinuedProcessingTask (kept as AnyObject: the type exists on iOS 26 only).
    private var held: AnyObject? { didSet { noteAsked() } }
    private var shownTitle = ""
    private var shownProgress = BackgroundProgress()
    /// Which task is held: a late expiry of an earlier one must not end it.
    private var heldNumber = 0
    private var stopping = false { didSet { noteAsked() } }
    /// Bumped whenever there is work, so a delayed end that is waiting is dropped.
    private var workNumber = 0
    /// Bumped whenever there is no work, so a request waiting for the work to last is dropped.
    private var quietNumber = 0
    /// Waiting for short work to last before asking.
    private var waitingToSubmit = false
    private var observer: NSObjectProtocol?

    private init() {
        observer = NotificationCenter.default.addObserver(forName: UIApplication.willEnterForegroundNotification, object: nil, queue: .main) { [weak self] _ in
            Task { @MainActor in self?.blocked = false }
        }
    }

    // MARK: Launch

    private nonisolated static let registerOnce: Void = {
        #if compiler(>=6.2)
        if #available(iOS 26.0, *) {
            // A second registration of one identifier crashes: this runs once.
            _ = BGTaskScheduler.shared.register(forTaskWithIdentifier: identifier, using: DispatchQueue.main) { task in
                guard let task = task as? BGContinuedProcessingTask else { return }
                MainActor.assumeIsolated { BackgroundWork.shared.deliver(task) }
            }
        }
        #endif
    }()

    /// Called once, early (ONITApp's init).
    nonisolated static func start() {
        AppFront.shared.observe()
        _ = registerOnce
    }

    /// What TaskCenter calls after every change.
    nonisolated static func mirror(_ center: TaskCenter) {
        guard isSupported else { return }
        Task { @MainActor [weak center] in
            guard let c = center else { return }
            BackgroundWork.shared.sync(tasks: c.tasks)
        }
    }

    // MARK: The tasks

    func sync(tasks all: [ActiveTask]) {
        tasks = all.filter { !$0.paused }
        if !tasks.isEmpty { workNumber += 1 }
        apply()
    }

    private var rules: BackgroundRules {
        return BackgroundRules(taskCount: tasks.count, inFront: !AppFront.shared.inBackground,
                               requestOut: requestOut, held: held != nil, blocked: blocked,
                               stopping: stopping)
    }

    private func apply() {
        if tasks.isEmpty {
            quietNumber += 1
            if !stopping { blocked = false }
        }
        switch rules.action {
        case .nothing:
            break
        case .submit:
            submitWhenDue()
        case .update:
            mirrorHeld()
        case .complete:
            // In the background one job may hand over to the next a moment later (a download, then the recognition):
            // ending at once would let iOS suspend the app in between.
            if AppFront.shared.inBackground {
                let work = workNumber, number = heldNumber
                DispatchQueue.main.asyncAfter(deadline: .now() + 2) { [weak self] in
                    Task { @MainActor in
                        guard let self = self, self.tasks.isEmpty, self.workNumber == work, self.heldNumber == number else { return }
                        self.complete(success: true)
                    }
                }
            } else {
                complete(success: true)
            }
        case .finishStopped:
            complete(success: false)
            // The stopped work is over: the next job asks again.
            blocked = false
        case .cancelRequest:
            requestOut = false
            #if compiler(>=6.2)
            if #available(iOS 26.0, *) { BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: BackgroundWork.identifier) }
            #endif
        }
    }

    private func submitWhenDue() {
        let delay = BackgroundRules.submitDelay(long: tasks.map { $0.long })
        if delay == 0 {
            submit()
            return
        }
        if waitingToSubmit { return }
        waitingToSubmit = true
        let quiet = quietNumber
        DispatchQueue.main.asyncAfter(deadline: .now() + delay) { [weak self] in
            Task { @MainActor in
                guard let self = self else { return }
                self.waitingToSubmit = false
                // Other work by now: it waits its own time.
                if self.quietNumber != quiet { self.apply() } else if self.rules.action == .submit { self.submit() }
            }
        }
    }

    private var subtitle: String { return L.s("ONIT ממשיכה לעבוד ברקע") }

    private func submit() {
        #if compiler(>=6.2)
        if #available(iOS 26.0, *) {
            guard let first = tasks.first else { return }
            // No required resources: the GPU is not asked for (there is none in the background on iPhone).
            let request = BGContinuedProcessingTaskRequest(identifier: BackgroundWork.identifier, title: first.title, subtitle: subtitle)
            request.strategy = .queue
            do {
                try BGTaskScheduler.shared.submit(request)
                requestOut = true
            } catch {
                // Without it the work pauses when the app leaves the front, as before.
                blocked = true
            }
        }
        #endif
    }

    #if compiler(>=6.2)
    @available(iOS 26.0, *)
    private func deliver(_ task: BGContinuedProcessingTask) {
        requestOut = false
        // (fine steps: after a few drops what is left of the bar is small, and it must still be seen to move)
        task.progress.totalUnitCount = 1_000_000
        if tasks.isEmpty {
            task.setTaskCompleted(success: true)
            return
        }
        // One held before is ended before it is let go.
        if held != nil { complete(success: false) }
        heldNumber += 1
        let number = heldNumber
        held = task
        BackgroundWork.heldFlag.value = true
        shownTitle = ""
        shownProgress = BackgroundProgress()
        task.expirationHandler = { @Sendable in
            DispatchQueue.main.async {
                MainActor.assumeIsolated { BackgroundWork.shared.expired(number) }
            }
        }
        mirrorHeld()
    }
    #endif

    private func mirrorHeld() {
        #if compiler(>=6.2)
        if #available(iOS 26.0, *) {
            guard let task = held as? BGContinuedProcessingTask, let first = tasks.first else { return }
            let value = shownProgress.next(BackgroundRules.progress(tasks.map { $0.progress }))
            task.progress.completedUnitCount = Int64(value * 1_000_000)
            if first.title != shownTitle {
                shownTitle = first.title
                task.updateTitle(first.title, subtitle: subtitle)
            }
        }
        #endif
    }

    private func expired(_ number: Int) {
        guard held != nil, number == heldNumber, !stopping else { return }
        // In front already (back before the stop came): no later return would lift the block.
        blocked = AppFront.shared.inBackground
        stopping = true
        BackgroundWork.heldFlag.value = false
        NotificationCenter.default.post(name: BackgroundWork.stopped, object: nil)
        // Ended when the work has unwound (ending it at once could suspend the app half way), after 2 s at the latest.
        DispatchQueue.main.asyncAfter(deadline: .now() + 2) { [weak self] in
            Task { @MainActor in
                guard let self = self, self.stopping, self.heldNumber == number else { return }
                self.complete(success: false)
            }
        }
    }

    private func complete(success: Bool) {
        BackgroundWork.heldFlag.value = false
        stopping = false
        #if compiler(>=6.2)
        if #available(iOS 26.0, *) {
            (held as? BGContinuedProcessingTask)?.setTaskCompleted(success: success)
        }
        #endif
        held = nil
    }
}
