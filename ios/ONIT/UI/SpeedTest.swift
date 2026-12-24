// The speed test (A/subs/SpeedTest.kt and A/ui/SpeedTestSheet.kt): a hidden developer sheet, opened by tapping the version
// line in Settings seven times. The first 60 s of a video's sound run through the speech models on the device, variant after
// variant, and a short report can be read, copied or shared.
// Privacy: the report holds numbers and the phone's description. No video name, no transcript, no word of the speech.
// What iOS can't measure like Android: whisper's own encode/decode times ("n/a"), other CPU kernels and the audio context.
import SwiftUI
import PhotosUI
import AVFoundation

/// How a variant's words compare with the reference run (Android `SpeedAgreement`).
enum SpeedAgreement {
    struct Result: Equatable {
        let equalPct: Double
        let medianMs: Int
        let p95Ms: Int
    }

    static let windowMs = 1000

    static func norm(_ text: String) -> String {
        String(text.lowercased().unicodeScalars.filter { CharacterSet.alphanumerics.contains($0) })
    }

    /// Pairs each reference word with the same word of `other` nearest in time and within the window, one to one.
    static func compare(_ ref: [SubsRawWord], _ other: [SubsRawWord]) -> Result {
        var taken = [Bool](repeating: false, count: other.count)
        let names = other.map { norm($0.text) }
        var diffs: [Int] = []
        for w in ref {
            let n = norm(w.text)
            var best = -1
            var bd = Int.max
            for j in other.indices where !taken[j] && names[j] == n {
                let d = abs(other[j].startMs - w.startMs)
                if d <= windowMs && d < bd { bd = d; best = j }
            }
            if best >= 0 { taken[best] = true; diffs.append(bd) }
        }
        diffs.sort()
        func q(_ p: Double) -> Int { diffs.isEmpty ? 0 : diffs[Int(Double(diffs.count - 1) * p)] }
        let denom = max(1, ref.count, other.count)
        return Result(equalPct: 100 * Double(diffs.count) / Double(denom), medianMs: q(0.5), p95Ms: q(0.95))
    }
}

/// One thing to run.
struct SpeedVariant: Equatable {
    let label: String
    let threads: Int
    let beam: Int
    var windowSec = 60
    var gpu = true

    /// The variants of one model on a phone with `cpus` cores. The first is the reference (what a run does today).
    static func list(cpus: Int, normalThreads n: Int, quick: Bool) -> [SpeedVariant] {
        var out = [
            SpeedVariant(label: "today (\(n) threads, beam 3, word timing)", threads: n, beam: 3),
            SpeedVariant(label: "beam 1, word timing", threads: n, beam: 1),
            SpeedVariant(label: "CPU only (\(n) threads, beam 3, word timing)", threads: n, beam: 3, gpu: false),
        ]
        if !quick {
            for t in Set([4, 6, 8, cpus]).sorted() where t >= 1 && t <= cpus && t != n {
                out.append(SpeedVariant(label: "\(t) threads, beam 3, word timing", threads: t, beam: 3))
            }
        }
        out.append(SpeedVariant(label: "10 s window, word timing", threads: n, beam: 3, windowSec: 10))
        return out
    }
}

/// What one variant did. `error` is set when it could not run (the others go on).
struct SpeedRow {
    let model: String
    let variant: String
    var loadMs = 0
    var totalMs = 0
    var speed = 0.0
    var peakMb = 0
    var words = 0
    var agreement: SpeedAgreement.Result? = nil
    var error: String? = nil
}

enum SpeedReport {
    static func format(header: [(String, String)], rows: [SpeedRow]) -> String {
        let posix = Locale(identifier: "en_US_POSIX")
        var out = "ONIT speed test\n"
        for (k, v) in header { out += "\(k): \(v)\n" }
        var model = ""
        for r in rows {
            if r.model != model { model = r.model; out += "\n== \(r.model)\n" }
            if let e = r.error { out += "\(r.variant): failed: \(e)\n"; continue }
            out += "\(r.variant): speed " + String(format: "%.2f", locale: posix, r.speed)
            out += String(format: " | total %.1f s (load %.1f, encode n/a, decode n/a, rest n/a)", locale: posix,
                          Double(r.totalMs) / 1000, Double(r.loadMs) / 1000)
            out += " | peak memory \(r.peakMb) MB | \(r.words) words"
            if let a = r.agreement {
                out += String(format: " | same as reference %.1f%%", locale: posix, a.equalPct)
                out += ", start diff median \(a.medianMs) ms, p95 \(a.p95Ms) ms"
            }
            out += "\n"
        }
        return out
    }
}

/// The process's memory now, in MB.
private func speedMemoryMb() -> Int {
    var info = task_vm_info_data_t()
    var count = mach_msg_type_number_t(MemoryLayout<task_vm_info_data_t>.size / MemoryLayout<integer_t>.size)
    let ok = withUnsafeMutablePointer(to: &info) { p in
        p.withMemoryRebound(to: integer_t.self, capacity: Int(count)) {
            task_info(mach_task_self_, task_flavor_t(TASK_VM_INFO), $0, &count)
        }
    }
    return ok == KERN_SUCCESS ? Int(info.phys_footprint / 1_000_000) : 0
}

/// The highest memory seen while a variant runs (asked from whisper's progress and cancel callbacks, and in between).
private final class SpeedPeak {
    private let lock = NSLock()
    private var high = 0

    func sample() {
        let now = speedMemoryMb()
        lock.lock()
        high = max(high, now)
        lock.unlock()
    }

    var mb: Int {
        lock.lock()
        defer { lock.unlock() }
        return high
    }
}

@MainActor
final class SpeedTestRunner: ObservableObject {
    @Published var status = ""
    @Published private(set) var report = ""
    @Published private(set) var running = false
    private var task: Task<Void, Never>?
    private var flag: SubsActiveFlag?

    static var thermal: String {
        switch ProcessInfo.processInfo.thermalState {
        case .nominal: return "nominal"
        case .fair: return "fair"
        case .serious: return "serious"
        case .critical: return "critical"
        @unknown default: return "?"
        }
    }

    private static func header(_ files: [(String, Int64)]) -> [(String, String)] {
        var sys = utsname()
        uname(&sys)
        let machine = withUnsafeBytes(of: &sys.machine) { raw in
            String(decoding: raw.prefix { $0 != 0 }, as: UTF8.self)
        }
        let info = ProcessInfo.processInfo
        return [
            ("Phone", machine),
            ("iOS", info.operatingSystemVersionString),
            ("RAM", "\(info.physicalMemory / 1_000_000) MB"),
            ("Cores", "\(info.processorCount)"),
            ("App", Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "?"),
            ("Models", files.map { "\($0.0) \($0.1) bytes" }.joined(separator: ", ")),
            ("Thermal before", thermal),
        ]
    }

    func stop() {
        guard running else { return }
        flag?.off()
        task?.cancel()
        status = L.s("נעצר")
    }

    func start(video: URL, models: [SubsVariant], quick: Bool) {
        guard !running else { return }
        running = true
        report = ""
        status = L.s("מפענח את הקול")
        let active = SubsActiveFlag()
        flag = active
        let store = SubsModelStore.shared
        let files = models.map { (variant: $0, url: store.url(of: $0), size: store.expectedSize($0)) }
        let wasIdle = UIApplication.shared.isIdleTimerDisabled
        UIApplication.shared.isIdleTimerDisabled = true
        task = Task { @MainActor [weak self] in
            var rows: [SpeedRow] = []
            var header: [(String, String)] = []
            defer {
                UIApplication.shared.isIdleTimerDisabled = wasIdle
                self?.running = false
            }
            let temp = FileManager.default.temporaryDirectory.appendingPathComponent("speed-\(UUID().uuidString).pcm")
            defer { try? FileManager.default.removeItem(at: temp) }
            var sound: [Float] = []
            do {
                // Only the first minute is decoded.
                let asset = AVURLAsset(url: video)
                let composition = AVMutableComposition()
                let length = try await asset.load(.duration)
                let range = CMTimeRange(start: .zero, duration: CMTimeMinimum(length, CMTime(seconds: 60, preferredTimescale: 600)))
                if let from = try await asset.loadTracks(withMediaType: .audio).first,
                   let to = composition.addMutableTrack(withMediaType: .audio, preferredTrackID: kCMPersistentTrackID_Invalid) {
                    try to.insertTimeRange(range, of: from, at: .zero)
                }
                let pcm = try await SubsPcm.decode(asset: composition, to: temp, isActive: { active.isOn }, progress: { _ in })
                sound = try pcm.read(start: 0, count: 60 * SubsPcm.rate)
            } catch {}
            if !active.isOn { return }
            if sound.isEmpty { self?.status = L.s("אי אפשר לקרוא קול מהסרטון"); return }
            let cpus = ProcessInfo.processInfo.activeProcessorCount
            let normal = min(6, max(2, cpus - 2))
            header = SpeedTestRunner.header(files.map { ($0.variant.fileName, $0.size) })
            for (i, m) in files.enumerated() {
                self?.status = L.s("מריץ") + " \(i + 1)/\(files.count) \(m.variant.fileName)"
                var reference: [SubsRawWord]?
                for v in SpeedVariant.list(cpus: cpus, normalThreads: normal, quick: quick) {
                    if !active.isOn { return }
                    let part = Array(sound.prefix(v.windowSec * SubsPcm.rate))
                    let lang = m.variant.family.language
                    let path = m.url.path
                    let isReference = reference == nil
                    let ran = await Task.detached(priority: .userInitiated) { () -> (SpeedRow, [SubsRawWord]) in
                        var row = SpeedRow(model: m.variant.fileName, variant: v.label)
                        let peak = SpeedPeak()
                        let started = Date()
                        do {
                            let recognizer = try SubsRecognizerFactory.make(modelPath: path, gpu: v.gpu)
                            row.loadMs = Int(Date().timeIntervalSince(started) * 1000)
                            peak.sample()
                            let out = try recognizer.transcribe(samples: part, lang: lang, threads: v.threads, beam: v.beam,
                                                                progress: { _ in peak.sample() },
                                                                cancelled: { peak.sample(); return !active.isOn })
                            peak.sample()
                            row.totalMs = Int(Date().timeIntervalSince(started) * 1000)
                            let audio = Double(part.count) / Double(SubsPcm.rate)
                            row.speed = audio > 0 ? Double(row.totalMs) / 1000 / audio : 0
                            row.peakMb = peak.mb
                            row.words = out.words.count
                            return (row, out.words)
                        } catch {
                            row.error = "\((error as NSError).domain) \((error as NSError).code)"
                            return (row, [])
                        }
                    }.value
                    if !active.isOn { return }
                    var row = ran.0
                    if row.error == nil {
                        if isReference {
                            reference = ran.1
                        } else if let ref = reference {
                            // The short window is compared with the reference's words inside it.
                            row.agreement = SpeedAgreement.compare(ref.filter { $0.startMs < v.windowSec * 1000 }, ran.1)
                        }
                    }
                    rows.append(row)
                    self?.report = SpeedReport.format(header: header, rows: rows)
                }
            }
            self?.status = L.s("הסתיים")
        }
    }
}

struct SpeedTestContent: View {
    @StateObject private var runner = SpeedTestRunner()
    @ObservedObject private var store = SubsModelStore.shared
    @Environment(\.scenePhase) private var phase
    @State private var chosen: Set<String> = []
    @State private var quick = true
    @State private var picked: PhotosPickerItem?
    @State private var video: URL?
    @State private var sharing = false
    @State private var copied = false

    private var installed: [SubsVariant] { SubsVariant.all.filter { store.isReady($0) } }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(L.s("בדיקת מהירות")).font(.allo(20, .semibold, relativeTo: .title3))
            Text(L.s("מריץ דקה מהקול של סרטון על המודלים שבמכשיר ומודד. בדוח רק מספרים ותיאור המכשיר: בלי שם הסרטון ובלי מילים."))
                .font(.allo(12)).foregroundColor(Pal.muted)
            if installed.isEmpty {
                Text(L.s("אין מודל תמלול במכשיר. מורידים אחד במסך המודלים.")).font(.allo(14))
            } else {
                controls
            }
            if !runner.status.isEmpty {
                Text(runner.status).font(.allo(12)).foregroundColor(Pal.muted)
                    .accessibilityIdentifier("speed-status")
            }
            if !runner.report.isEmpty {
                Text(runner.report)
                    .font(.allo(12))
                    .textSelection(.enabled)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .environment(\.layoutDirection, .leftToRight)
                HStack(spacing: 8) {
                    Button(L.s("העתקה")) {
                        UIPasteboard.general.string = runner.report
                        copied = true
                    }
                    Button(L.s("שיתוף")) { sharing = true }
                    if copied { Text(L.s("הועתק")).font(.allo(12)).foregroundColor(Pal.muted) }
                }
                .buttonStyle(OnitTextButtonStyle())
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("speed-test")
        .onAppear { if chosen.isEmpty, let first = installed.first { chosen = [first.packID] } }
        .onDisappear {
            runner.stop()
            removeVideo()
        }
        .onChange(of: phase) { _, now in if now == .background { runner.stop() } }
        .onChange(of: picked) { _, item in
            guard let item = item else { return }
            Task { @MainActor in
                if let movie = try? await item.loadTransferable(type: PickedMovie.self) {
                    removeVideo()
                    video = movie.url
                }
                picked = nil
            }
        }
        .sheet(isPresented: $sharing) { ShareSheet(items: [runner.report]) }
    }

    @ViewBuilder private var controls: some View {
        Text(L.s("מודלים")).font(.allo(16, .bold, relativeTo: .headline))
        FlowChips {
            ForEach(installed) { v in
                OnitChip(title: "\u{2066}\(v.fileName)\u{2069}", on: chosen.contains(v.packID)) {
                    if chosen.contains(v.packID) { chosen.remove(v.packID) } else { chosen.insert(v.packID) }
                }
            }
        }
        .disabled(runner.running)
        FlowChips {
            OnitChip(title: L.s("מהיר"), on: quick) { quick = true }
            OnitChip(title: L.s("מלא"), on: !quick) { quick = false }
        }
        .disabled(runner.running)
        HStack(spacing: 8) {
            PhotosPicker(selection: $picked, matching: .videos) {
                Text(video == nil ? L.s("בחירת סרטון") : L.s("סרטון נבחר"))
            }
            .buttonStyle(OnitTextButtonStyle())
            .disabled(runner.running)
            if runner.running {
                Button(L.s("עצירה")) { runner.stop() }.buttonStyle(SoftButtonStyle())
            } else {
                Button(L.s("התחלה")) {
                    guard let url = video else { return }
                    copied = false
                    runner.start(video: url, models: installed.filter { chosen.contains($0.packID) }, quick: quick)
                }
                .buttonStyle(SoftButtonStyle())
                .disabled(video == nil || !installed.contains { chosen.contains($0.packID) })
            }
        }
    }

    /// The picked video is the app's own temporary copy. A run reading it is stopped first.
    private func removeVideo() {
        if let url = video { try? FileManager.default.removeItem(at: url) }
        video = nil
    }
}
