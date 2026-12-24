// The speech model packs: which ggml files there are (app/src/main/assets/model-registry.json, bundled into the app),
// the tiers (Android's SpeechModel / SpeechVariant / TierRules, adapted to an iPhone), and downloading them on demand
// with the registry's size and sha256 checked, resumable, stored in Application Support/Models, deletable.
// Nothing is bundled: a model is 190 to 874 MB.
import Foundation
import CryptoKit

enum SubsModelFamily: String, CaseIterable {
    case hebrew, multilingual

    var title: String {
        switch self {
        case .hebrew: return L.s("מודל עברית")
        case .multilingual: return L.s("מודל לכל שפה")
        }
    }

    /// The language the model is made for ("he"), or "auto" (any).
    var language: String { self == .hebrew ? "he" : "auto" }
}

enum SubsTier: String, CaseIterable {
    case standard, accurate, fast

    var title: String {
        switch self {
        case .standard: return L.s("רגיל")
        case .accurate: return L.s("מדויק")
        case .fast: return L.s("מהיר")
        }
    }
}

/// One model file the app can download (Android's SpeechVariant).
struct SubsVariant: Identifiable, Equatable {
    var id: String { packID }
    let packID: String
    let fileName: String
    let family: SubsModelFamily
    let tier: SubsTier
    let approxBytes: Int64

    static let all: [SubsVariant] = [
        SubsVariant(packID: "speech-he", fileName: "ggml-ivrit-large-v3-turbo-q5_0.bin", family: .hebrew, tier: .standard, approxBytes: 574_041_195),
        SubsVariant(packID: "speech-he-q8", fileName: "ggml-ivrit-large-v3-turbo-q8_0.bin", family: .hebrew, tier: .accurate, approxBytes: 874_188_075),
        SubsVariant(packID: "speech-any", fileName: "ggml-large-v3-turbo-q5_0.bin", family: .multilingual, tier: .standard, approxBytes: 574_041_195),
        SubsVariant(packID: "speech-any-q8", fileName: "ggml-large-v3-turbo-q8_0.bin", family: .multilingual, tier: .accurate, approxBytes: 874_188_075),
        SubsVariant(packID: "speech-any-small", fileName: "ggml-small-q5_1.bin", family: .multilingual, tier: .fast, approxBytes: 190_085_487),
    ]

    static func of(_ family: SubsModelFamily, _ tier: SubsTier) -> SubsVariant? {
        all.first { $0.family == family && $0.tier == tier }
    }

    /// The tiers a family has.
    static func tiers(of family: SubsModelFamily) -> [SubsTier] {
        all.filter { $0.family == family }.map { $0.tier }
    }
}

/// Whether a phone can hold a tier (Android's TierRules): the Accurate file is 874 MB and the model needs about a
/// gigabyte and a half of working memory on top of it: not offered under 5 GiB of RAM, or without room to store it.
enum SubsTierRules {
    static let accurateMinRAM: UInt64 = 5 * 1024 * 1024 * 1024
    static let storageMargin = 1.2

    static func canHold(_ v: SubsVariant, totalRAM: UInt64, freeBytes: Int64, installed: Bool) -> Bool {
        if v.tier == .accurate && totalRAM < accurateMinRAM { return false }
        return installed || Double(freeBytes) >= Double(v.approxBytes) * storageMargin
    }

    static var totalRAM: UInt64 { ProcessInfo.processInfo.physicalMemory }

    static var freeBytes: Int64 {
        let url = URL(fileURLWithPath: NSHomeDirectory())
        if let v = try? url.resourceValues(forKeys: [.volumeAvailableCapacityForImportantUsageKey]),
           let n = v.volumeAvailableCapacityForImportantUsage { return n }
        return 0
    }
}

// MARK: registry

struct SubsPackFile: Decodable, Equatable {
    var name: String
    var size: Int64
    var sha256: String?
    var url: String
    var title: String?
    var licence: String?
    var copyright: String?
    var source: String?
    var requiresAcceptance: Bool?
    var note: String?
}

struct SubsPack: Decodable, Equatable {
    var id: String
    var feature: String?
    var version: Int?
    var licenceVersion: Int?
    var files: [SubsPackFile]
}

struct SubsRegistry: Decodable {
    var packs: [SubsPack]

    func pack(_ id: String) -> SubsPack? { packs.first { $0.id == id } }

    /// The registry bundled into the app (model-registry.json, copied from the Android assets by project.yml).
    static func bundled(_ bundle: Bundle = .main) -> SubsRegistry? {
        guard let url = bundle.url(forResource: "model-registry", withExtension: "json"),
              let data = try? Data(contentsOf: url) else { return nil }
        return try? JSONDecoder().decode(SubsRegistry.self, from: data)
    }
}

enum SubsDownloadError: Error, Equatable {
    case noRegistry
    case notEnoughSpace
    case badStatus(Int)
    case wrongSize
    case wrongHash
    case cancelled
}

// MARK: the store

final class SubsModelStore: ObservableObject {
    static let shared = SubsModelStore()

    /// pack id -> 0...1, while it downloads.
    @Published private(set) var progress: [String: Double] = [:]
    /// pack id -> the reason the last download failed.
    @Published private(set) var failed: [String: String] = [:]
    /// pack ids of the files that are on the phone and complete.
    @Published private(set) var ready: Set<String> = []
    /// pack id -> waiting for Wi-Fi (true) or for any connection (false).
    @Published private(set) var waiting: [String: Bool] = [:]
    /// "Download on mobile data?" for this model (RootView asks).
    @Published var question: SubsVariant?
    private var waitingTasks: [String: TaskCenter] = [:]

    let registry: SubsRegistry?
    private let dir: URL
    private var jobs: [String: SubsDownloader] = [:]
    private let acceptKey = "onit.subs.accepted"

    /// The network and the user's rule (a test gives its own).
    var net: () -> SubsNet = { SubsNetMonitor.shared.net }
    var rule: () -> SubsNetworkRule = { SubsNetworkRule.load() }

    init(registry: SubsRegistry? = SubsRegistry.bundled(), directory: URL? = nil) {
        self.registry = registry
        if let d = directory {
            dir = d
        } else {
            let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
                ?? URL(fileURLWithPath: NSTemporaryDirectory())
            dir = base.appendingPathComponent("Models", isDirectory: true)
        }
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        var d = dir
        var rv = URLResourceValues()
        rv.isExcludedFromBackup = true
        try? d.setResourceValues(rv)
        refresh()
    }

    func file(of v: SubsVariant) -> SubsPackFile? {
        registry?.pack(v.packID)?.files.first { $0.name == v.fileName }
    }

    func url(of v: SubsVariant) -> URL { dir.appendingPathComponent(v.fileName) }

    private func partURL(_ v: SubsVariant) -> URL { dir.appendingPathComponent(v.fileName + ".part") }

    /// The size the file must have: the registry's, else the table's.
    func expectedSize(_ v: SubsVariant) -> Int64 { file(of: v)?.size ?? v.approxBytes }

    private func onMain(_ f: @escaping () -> Void) {
        if Thread.isMainThread { f() } else { DispatchQueue.main.async(execute: f) }
    }

    func refresh() {
        var r = Set<String>()
        for v in SubsVariant.all {
            let size = (try? FileManager.default.attributesOfItem(atPath: url(of: v).path)[.size] as? NSNumber)?.int64Value
            if size == expectedSize(v) { r.insert(v.packID) }
        }
        // Published only when it changed: a view that observes the store is not drawn again for nothing.
        onMain { if self.ready != r { self.ready = r } }
    }

    func isReady(_ v: SubsVariant) -> Bool { ready.contains(v.packID) }

    /// The model file to run, when it is on the phone and complete.
    func readyURL(_ v: SubsVariant) -> URL? { isReady(v) ? url(of: v) : nil }

    /// Bytes already downloaded of an unfinished file (0: none).
    func partialBytes(_ v: SubsVariant) -> Int64 {
        (try? FileManager.default.attributesOfItem(atPath: partURL(v).path)[.size] as? NSNumber)?.int64Value ?? 0
    }

    func isDownloading(_ v: SubsVariant) -> Bool { progress[v.packID] != nil }

    // MARK: consent

    /// The licence of the pack when its terms must be accepted first and were not (the consent dialog's text).
    func pendingAcceptance(_ v: SubsVariant) -> SubsPackFile? {
        guard let f = file(of: v), f.requiresAcceptance == true else { return nil }
        let accepted = UserDefaults.standard.stringArray(forKey: acceptKey) ?? []
        return accepted.contains(acceptToken(v)) ? nil : f
    }

    private func acceptToken(_ v: SubsVariant) -> String {
        "\(v.packID)#\(registry?.pack(v.packID)?.licenceVersion ?? 1)"
    }

    func accept(_ v: SubsVariant) {
        var a = UserDefaults.standard.stringArray(forKey: acceptKey) ?? []
        if !a.contains(acceptToken(v)) { a.append(acceptToken(v)) }
        UserDefaults.standard.set(a, forKey: acceptKey)
    }

    // MARK: download, delete

    /// The answer to "Download on mobile data?".
    func answer(mobile: Bool) {
        guard let v = question else { return }
        question = nil
        if mobile {
            download(v, tasks: waitingTasks[v.packID], mobileOk: true)
        } else {
            wait(v, wifi: true)
        }
    }

    private func wait(_ v: SubsVariant, wifi: Bool) {
        waiting[v.packID] = wifi
        SubsNetMonitor.shared.onChange = { [weak self] _ in self?.startWaiting() }
    }

    /// A connection came: what may start now does.
    private func startWaiting() {
        let rule = self.rule()
        for v in SubsVariant.all {
            guard let forWifi = waiting[v.packID] else { continue }
            if SubsNetPolicy.decide(rule, net(), bytes: expectedSize(v), mobileOk: false,
                                    asking: false, wifiWait: forWifi && !rule.wifiOnly) == .start {
                download(v, tasks: waitingTasks[v.packID])
            }
        }
    }

    /// Downloads the file (resuming a partial one), by the user's network rule (it may ask first, or wait).
    /// `tasks`: the editor's status strip, when it is open. `mobileOk`: the user said yes to mobile data.
    func download(_ v: SubsVariant, tasks: TaskCenter? = nil, mobileOk: Bool = false) {
        guard jobs[v.packID] == nil else { return }
        let rule = self.rule()
        let bytes = max(0, expectedSize(v) - partialBytes(v))
        waitingTasks[v.packID] = tasks
        switch SubsNetPolicy.decide(rule, net(), bytes: bytes, mobileOk: mobileOk, asking: true) {
        case .ask:
            question = v
            return
        case .waitWifi:
            wait(v, wifi: true)
            return
        case .waitNetwork:
            wait(v, wifi: false)
            return
        case .start:
            waiting[v.packID] = nil
        }
        guard let f = file(of: v), let url = URL(string: f.url) else {
            failed[v.packID] = L.s("משהו השתבש")
            return
        }
        if SubsTierRules.freeBytes < expectedSize(v) - partialBytes(v) {
            failed[v.packID] = L.s("אין מספיק מקום פנוי במכשיר")
            return
        }
        failed[v.packID] = nil
        progress[v.packID] = partialBytes(v) > 0 ? Double(partialBytes(v)) / Double(max(1, f.size)) : 0
        let id = "subs-model-\(v.packID)"
        let job = SubsDownloader(url: url, part: partURL(v), size: f.size, sha256: f.sha256,
                                 mobile: SubsNetPolicy.mayUseMobile(rule, bytes: bytes, mobileOk: mobileOk)) { [weak self] p in
            self?.onMain {
                self?.progress[v.packID] = p
                tasks?.update(id, progress: p)
            }
        }
        jobs[v.packID] = job
        tasks?.set(ActiveTask(id: id, projectID: nil, kind: .download, title: L.s("מוריד את המודל…"), progress: progress[v.packID],
                              cancel: { [weak self] in self?.cancel(v) }, long: true))
        Task.detached { [weak self] in
            guard let self = self else { return }
            do {
                try await job.run()
                let dest = self.url(of: v)
                try? FileManager.default.removeItem(at: dest)
                try FileManager.default.moveItem(at: self.partURL(v), to: dest)
                self.onMain {
                    self.jobs[v.packID] = nil
                    self.progress[v.packID] = nil
                    tasks?.remove(id)
                }
                self.refresh()
            } catch {
                self.onMain {
                    self.jobs[v.packID] = nil
                    self.progress[v.packID] = nil
                    tasks?.remove(id)
                    if let e = error as? SubsDownloadError, e == .cancelled { return }
                    if error is CancellationError { return }
                    self.failed[v.packID] = SubsModelStore.message(error)
                }
            }
        }
    }

    static func message(_ e: Error) -> String {
        switch e as? SubsDownloadError {
        case .some(.wrongSize), .some(.wrongHash): return L.s("הקובץ שהורד לא תקין. נסה שוב.")
        case .some(.notEnoughSpace): return L.s("אין מספיק מקום פנוי במכשיר")
        default: return L.s("ההורדה נכשלה. בדוק את החיבור ונסה שוב.")
        }
    }

    /// Stops the download; the part stays, a new download goes on from it.
    func cancel(_ v: SubsVariant) {
        waiting[v.packID] = nil
        if question == v { question = nil }
        jobs[v.packID]?.cancel()
    }

    /// Forgets why the last download failed ("Not now" on an offer).
    func dismissFailure(_ v: SubsVariant) { failed[v.packID] = nil }

    /// Deletes the file (and a part of it).
    func delete(_ v: SubsVariant) {
        jobs[v.packID]?.cancel()
        try? FileManager.default.removeItem(at: url(of: v))
        try? FileManager.default.removeItem(at: partURL(v))
        refresh()
    }
}

/// One resumable download: appends to a `.part` file (a Range request from where it stopped), hashes as it goes, and
/// checks the size and the sha256 of the registry at the end. A file that fails the check is removed.
final class SubsDownloader: NSObject, URLSessionDataDelegate {
    private let url: URL
    private let part: URL
    private let size: Int64
    private let sha: String?
    private let onProgress: (Double) -> Void
    private var session: URLSession?
    private var task: URLSessionDataTask?
    private var handle: FileHandle?
    private var hasher = SHA256()
    private var received: Int64 = 0
    private var continuation: CheckedContinuation<Void, Error>?
    private var cancelled = false
    private var lastReport = Date.distantPast

    private let mobile: Bool

    init(url: URL, part: URL, size: Int64, sha256: String?, mobile: Bool = true, onProgress: @escaping (Double) -> Void) {
        self.mobile = mobile
        self.url = url
        self.part = part
        self.size = size
        self.sha = sha256?.lowercased()
        self.onProgress = onProgress
    }

    func cancel() {
        cancelled = true
        task?.cancel()
    }

    func run() async throws {
        let fm = FileManager.default
        if !fm.fileExists(atPath: part.path) { fm.createFile(atPath: part.path, contents: nil) }
        // What is there is hashed first, so the hash covers the whole file.
        var have: Int64 = 0
        if let h = try? FileHandle(forReadingFrom: part) {
            while let chunk = try? h.read(upToCount: 4 * 1024 * 1024), !chunk.isEmpty {
                // Cancel is honoured while a big partial file is hashed too.
                if cancelled || Task.isCancelled {
                    try? h.close()
                    throw SubsDownloadError.cancelled
                }
                hasher.update(data: chunk)
                have += Int64(chunk.count)
            }
            try? h.close()
        }
        if have > size {
            try? fm.removeItem(at: part)
            fm.createFile(atPath: part.path, contents: nil)
            hasher = SHA256()
            have = 0
        }
        received = have
        if cancelled { throw SubsDownloadError.cancelled }
        if have < size {
            try await fetch(from: have)
        }
        try finish()
    }

    private func fetch(from offset: Int64) async throws {
        var req = URLRequest(url: url)
        req.timeoutInterval = 60
        if offset > 0 { req.setValue("bytes=\(offset)-", forHTTPHeaderField: "Range") }
        let cfg = URLSessionConfiguration.default
        cfg.timeoutIntervalForResource = 6 * 3600
        cfg.allowsCellularAccess = mobile
        cfg.allowsExpensiveNetworkAccess = mobile
        cfg.allowsConstrainedNetworkAccess = mobile
        let s = URLSession(configuration: cfg, delegate: self, delegateQueue: nil)
        session = s
        handle = try FileHandle(forWritingTo: part)
        try handle?.seekToEnd()
        try await withCheckedThrowingContinuation { (c: CheckedContinuation<Void, Error>) in
            continuation = c
            let t = s.dataTask(with: req)
            task = t
            t.resume()
        }
    }

    private func end(_ error: Error?) {
        try? handle?.close()
        handle = nil
        session?.invalidateAndCancel()
        guard let c = continuation else { return }
        continuation = nil
        if let e = error { c.resume(throwing: cancelled ? SubsDownloadError.cancelled : e) } else { c.resume() }
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive response: URLResponse,
                    completionHandler: @escaping (URLSession.ResponseDisposition) -> Void) {
        let code = (response as? HTTPURLResponse)?.statusCode ?? 0
        if code == 200 && received > 0 {
            // The server ignored the Range: start again from zero.
            try? handle?.truncate(atOffset: 0)
            try? handle?.seek(toOffset: 0)
            hasher = SHA256()
            received = 0
        } else if code != 200 && code != 206 {
            completionHandler(.cancel)
            end(SubsDownloadError.badStatus(code))
            return
        }
        completionHandler(.allow)
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
        do {
            try handle?.write(contentsOf: data)
        } catch {
            dataTask.cancel()
            end(error)
            return
        }
        hasher.update(data: data)
        received += Int64(data.count)
        let now = Date()
        if now.timeIntervalSince(lastReport) > 0.25 {
            lastReport = now
            onProgress(min(1, Double(received) / Double(max(1, size))))
        }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        end(error)
    }

    private func finish() throws {
        let actual = (try? FileManager.default.attributesOfItem(atPath: part.path)[.size] as? NSNumber)?.int64Value ?? 0
        if actual != size {
            try? FileManager.default.removeItem(at: part)
            throw SubsDownloadError.wrongSize
        }
        if let expected = sha, !expected.isEmpty {
            let hex = hasher.finalize().map { String(format: "%02x", $0) }.joined()
            if hex != expected {
                try? FileManager.default.removeItem(at: part)
                throw SubsDownloadError.wrongHash
            }
        }
        onProgress(1)
    }
}
