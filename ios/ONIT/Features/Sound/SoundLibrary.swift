// Sound effects: the library (the same 51 recordings as the web and Android apps, in their groups), decoding them
// (bundled AAC copies, see SoundLibrary.bundledURL; imported ones are WAV files in the app's folder), previewing one,
// and mixing them into the sound (a port of web/src/lib/sfx.ts mixInto). Effect times are SOURCE time.
import Foundation
import AVFoundation

struct SoundSfxInfo: Equatable, Identifiable {
    /// A bundled sound's id ("whoosh"), the web's and Android's names.
    let id: String
    /// Hebrew (the key of the strings table).
    let name: String
}

struct SoundSfxGroup: Equatable, Identifiable {
    /// Hebrew (the key of the strings table).
    let label: String
    let sounds: [SoundSfxInfo]
    var id: String { label }
}

/// An effect's samples, mono.
struct SoundSfxSamples {
    var at: Double
    var gain: Double
    var rate: Double
    var data: [Float]
}

enum SoundLibraryError: Error {
    case missing(String)
    case unreadable(String)
}

private final class SoundBundleToken {}

enum SoundLibrary {
    /// A sound the user imported is "user:<its name>".
    static let userPrefix = "user:"
    /// At most this long, as the app's imported sounds.
    static let maxImportSeconds = 20.0

    static let groups: [SoundSfxGroup] = [
        SoundSfxGroup(label: "מעברים", sounds: [
            SoundSfxInfo(id: "whoosh", name: "ווש"),
            SoundSfxInfo(id: "swoosh", name: "ווש מהיר"),
            SoundSfxInfo(id: "whip", name: "וויפ"),
            SoundSfxInfo(id: "swipe", name: "החלקה"),
            SoundSfxInfo(id: "reverse", name: "ווש הפוך"),
            SoundSfxInfo(id: "riser", name: "עלייה"),
            SoundSfxInfo(id: "buildup", name: "בילד-אפ"),
            SoundSfxInfo(id: "reverse_cymbal", name: "מצילה הפוכה"),
            SoundSfxInfo(id: "glitch", name: "גליץ'"),
            SoundSfxInfo(id: "static", name: "רעש רדיו"),
            SoundSfxInfo(id: "rewind", name: "הרצה אחורה"),
        ]),
        SoundSfxGroup(label: "אימפקט", sounds: [
            SoundSfxInfo(id: "boom", name: "בום"),
            SoundSfxInfo(id: "impact", name: "פיצוץ"),
            SoundSfxInfo(id: "bass_drop", name: "בס דרופ"),
            SoundSfxInfo(id: "braam", name: "בראאם"),
            SoundSfxInfo(id: "drama", name: "דרמה"),
            SoundSfxInfo(id: "thump", name: "חבטה"),
            SoundSfxInfo(id: "punch", name: "אגרוף"),
            SoundSfxInfo(id: "crash", name: "מצילה"),
            SoundSfxInfo(id: "zap", name: "לייזר"),
        ]),
        SoundSfxGroup(label: "תגובות", sounds: [
            SoundSfxInfo(id: "laugh", name: "צחוק"),
            SoundSfxInfo(id: "cheer", name: "קהל מריע"),
            SoundSfxInfo(id: "boo", name: "בוז"),
            SoundSfxInfo(id: "applause", name: "מחיאות כפיים"),
            SoundSfxInfo(id: "crickets", name: "צרצרים"),
            SoundSfxInfo(id: "rimshot", name: "בדום-טסס"),
            SoundSfxInfo(id: "fail", name: "כישלון"),
            SoundSfxInfo(id: "buzzer", name: "תשובה שגויה"),
            SoundSfxInfo(id: "drumroll", name: "תופים"),
            SoundSfxInfo(id: "scratch", name: "שריטת תקליט"),
            SoundSfxInfo(id: "pop", name: "פופ"),
            SoundSfxInfo(id: "bubble", name: "בועה"),
            SoundSfxInfo(id: "cork", name: "פקק"),
            SoundSfxInfo(id: "poof", name: "פוף"),
            SoundSfxInfo(id: "confetti", name: "קונפטי"),
        ]),
        SoundSfxGroup(label: "התראות", sounds: [
            SoundSfxInfo(id: "ding", name: "דינג"),
            SoundSfxInfo(id: "bell", name: "פעמון"),
            SoundSfxInfo(id: "notify", name: "התראה"),
            SoundSfxInfo(id: "sparkle", name: "נצנוץ"),
            SoundSfxInfo(id: "tada", name: "טה-דה"),
            SoundSfxInfo(id: "levelup", name: "לבל אפ"),
            SoundSfxInfo(id: "error", name: "שגיאה"),
            SoundSfxInfo(id: "countdown", name: "ספירה לאחור"),
        ]),
        SoundSfxGroup(label: "חפצים", sounds: [
            SoundSfxInfo(id: "click", name: "קליק"),
            SoundSfxInfo(id: "typing", name: "הקלדה"),
            SoundSfxInfo(id: "camera", name: "מצלמה"),
            SoundSfxInfo(id: "page", name: "דפדוף"),
            SoundSfxInfo(id: "cash", name: "קופה"),
            SoundSfxInfo(id: "coins", name: "מטבעות"),
            SoundSfxInfo(id: "snap", name: "נקישת אצבע"),
            SoundSfxInfo(id: "heartbeat", name: "דופק"),
        ]),
    ]

    static let names: [String: String] = {
        var out: [String: String] = [:]
        for g in groups { for s in g.sounds { out[s.id] = s.name } }
        return out
    }()

    static func isUser(_ id: String) -> Bool { id.hasPrefix(userPrefix) }

    /// Effects on the video that this version of the app does not have (a project from a newer one): the render leaves
    /// them out. An imported sound the user deleted is not one of them.
    static func unavailable(_ clips: [SoundSfxClip]) -> [SoundSfxClip] {
        clips.filter { !isUser($0.sound) && bundledURL($0.sound) == nil }
    }

    /// A sound's name as shown (Hebrew key for a bundled one, the file's name for an imported one).
    static func displayName(_ id: String) -> String {
        if isUser(id) { return String(id.dropFirst(userPrefix.count)) }
        return L.s(names[id] ?? id)
    }

    // MARK: files

    /// The bundled copy of a built-in sound. The Android assets are Ogg Vorbis, which iOS cannot decode, so the
    /// app bundles the same recordings as AAC (ios/ONIT/Resources/sfx/<id>.m4a, made by ios/scripts/make_sfx_m4a.sh
    /// exactly as the web's copy-assets does).
    static func bundledURL(_ id: String) -> URL? {
        let clean = id.hasPrefix("builtin:") ? String(id.dropFirst("builtin:".count)) : id
        let bundle = Bundle(for: SoundBundleToken.self)
        return bundle.url(forResource: clean, withExtension: "m4a", subdirectory: "sfx")
            ?? bundle.url(forResource: clean, withExtension: "m4a")
    }

    /// The folder of the imported sounds.
    static var userDirectory: URL {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        let dir = base.appendingPathComponent("ONIT", isDirectory: true).appendingPathComponent("sfx-user", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    static func userURL(_ id: String) -> URL {
        userDirectory.appendingPathComponent(String(id.dropFirst(userPrefix.count)) + ".wav")
    }

    /// The URL of any sound (nil when it is gone).
    static func url(_ id: String) -> URL? {
        if isUser(id) {
            let u = userURL(id)
            return FileManager.default.fileExists(atPath: u.path) ? u : nil
        }
        return bundledURL(id)
    }

    /// The imported sounds' names, oldest first.
    static func userSounds() -> [String] {
        let keys: [URLResourceKey] = [.contentModificationDateKey]
        let files = (try? FileManager.default.contentsOfDirectory(at: userDirectory, includingPropertiesForKeys: keys)) ?? []
        let wavs = files.filter { $0.pathExtension == "wav" }
        let dated = wavs.map { u -> (String, Date) in
            let d = (try? u.resourceValues(forKeys: Set(keys)))?.contentModificationDate ?? Date.distantPast
            return (u.deletingPathExtension().lastPathComponent, d)
        }
        return dated.sorted { $0.1 < $1.1 }.map { $0.0 }
    }

    /// Part of the render cache's key: what changes when an imported sound's file does.
    static func fingerprint(_ id: String) -> String {
        guard isUser(id) else { return "" }
        let attrs = try? FileManager.default.attributesOfItem(atPath: userURL(id).path)
        let size = (attrs?[.size] as? NSNumber)?.int64Value ?? -1
        let mod = (attrs?[.modificationDate] as? Date)?.timeIntervalSince1970 ?? 0
        return "\(size)-\(Int(mod))"
    }

    /// Imports a sound from a file the user picked: the first 20 s, mono, as a WAV in the app's folder. Returns its id.
    static func importSound(from url: URL) throws -> String {
        let scoped = url.startAccessingSecurityScopedResource()
        defer { if scoped { url.stopAccessingSecurityScopedResource() } }
        let decoded: (data: [Float], rate: Double)
        do {
            decoded = try decode(url: url, maxSeconds: maxImportSeconds)
        } catch {
            throw SoundLibraryError.unreadable(url.lastPathComponent)
        }
        if decoded.data.isEmpty { throw SoundLibraryError.unreadable(url.lastPathComponent) }
        var base = url.deletingPathExtension().lastPathComponent
            .replacingOccurrences(of: "/", with: "-")
            .replacingOccurrences(of: ":", with: "-")
        if base.isEmpty { base = L.s("צליל") }
        let taken = Set(userSounds())
        var name = base
        var k = 2
        while taken.contains(name) {
            name = "\(base) (\(k))"
            k += 1
        }
        let out = userDirectory.appendingPathComponent(name + ".wav")
        try SoundWav.write(planes: [decoded.data], rate: decoded.rate, to: out)
        return userPrefix + name
    }

    static func deleteUser(_ id: String) {
        guard isUser(id) else { return }
        try? FileManager.default.removeItem(at: userURL(id))
        cacheLock.lock()
        samplesCache[id] = nil
        cacheLock.unlock()
    }

    // MARK: decoding

    /// A file's first `maxSeconds` as mono Float samples.
    static func decode(url: URL, maxSeconds: Double? = nil) throws -> (data: [Float], rate: Double) {
        let file = try AVAudioFile(forReading: url)
        let format = file.processingFormat
        let rate = format.sampleRate
        var frames = AVAudioFrameCount(max(0, min(file.length, Int64(UInt32.max / 2))))
        if let m = maxSeconds { frames = min(frames, AVAudioFrameCount(m * rate)) }
        if frames == 0 { return ([], rate) }
        guard let buf = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: frames) else {
            throw SoundLibraryError.unreadable(url.lastPathComponent)
        }
        try file.read(into: buf, frameCount: frames)
        let n = Int(buf.frameLength)
        let ch = Int(format.channelCount)
        guard let data = buf.floatChannelData, n > 0, ch > 0 else { return ([], rate) }
        var mono = [Float](repeating: 0, count: n)
        for c in 0..<ch {
            let p = data[c]
            for i in 0..<n { mono[i] += p[i] / Float(ch) }
        }
        return (mono, rate)
    }

    private static let cacheLock = NSLock()
    private static var samplesCache: [String: (data: [Float], rate: Double)] = [:]

    /// The samples of a sound (decoded once).
    static func samples(_ id: String) throws -> (data: [Float], rate: Double) {
        cacheLock.lock()
        if let c = samplesCache[id] {
            cacheLock.unlock()
            return c
        }
        cacheLock.unlock()
        guard let url = url(id) else { throw SoundLibraryError.missing(id) }
        let s = try decode(url: url, maxSeconds: isUser(id) ? maxImportSeconds : nil)
        cacheLock.lock()
        samplesCache[id] = s
        cacheLock.unlock()
        return s
    }

    /// A sound's length in seconds (0 when it is gone).
    static func duration(_ id: String) -> Double {
        cacheLock.lock()
        if let c = samplesCache[id] {
            cacheLock.unlock()
            return Double(c.data.count) / max(1, c.rate)
        }
        cacheLock.unlock()
        guard let u = url(id), let f = try? AVAudioFile(forReading: u) else { return 0 }
        let d = Double(f.length) / max(1, f.processingFormat.sampleRate)
        return isUser(id) ? min(d, maxImportSeconds) : d
    }

    // MARK: preview

    private static var player: AVAudioPlayer?

    /// Plays a sound once, to hear it before adding it.
    static func preview(_ id: String) {
        guard let u = url(id) else { return }
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .default)
        try? AVAudioSession.sharedInstance().setActive(true)
        player?.stop()
        player = try? AVAudioPlayer(contentsOf: u)
        player?.prepareToPlay()
        player?.play()
    }

    static func stopPreview() {
        player?.stop()
        player = nil
    }

    // MARK: mixing

    /// The clips' samples for the mix. A clip whose sound is gone is skipped: an imported one the user deleted, or a
    /// bundled id this version does not have (a project made by a newer version). One missing effect never fails the
    /// whole render (that would also leave the voice change / bleeps unmade, and with them the export). A sound that
    /// exists but cannot be read is still an error. `skipped` tells the ids that were left out.
    static func samples(for clips: [SoundSfxClip], skipped: ((String) -> Void)? = nil) throws -> [SoundSfxSamples] {
        var out: [SoundSfxSamples] = []
        for c in clips {
            do {
                let s = try samples(c.sound)
                out.append(SoundSfxSamples(at: c.at, gain: c.gain, rate: s.rate, data: s.data))
            } catch SoundLibraryError.missing(let id) {
                skipped?(id)
                continue
            }
        }
        return out
    }

    /// Adds the sounds into planar audio `planes` (one array per channel) starting at `t0` (web `mixInto`), with a
    /// soft limit instead of hard clipping where sounds pile up.
    static func mixInto(_ planes: inout [[Float]], rate: Double, t0: Double, sounds: [SoundSfxSamples]) {
        let n = planes.first?.count ?? 0
        if n == 0 { return }
        let t1 = t0 + Double(n) / rate
        var touched = false
        for s in sounds {
            let dur = Double(s.data.count) / s.rate
            if s.at >= t1 || s.at + dur <= t0 { continue }
            touched = true
            let start = soundClampIndex(((s.at - t0) * rate).rounded(.down), 0, n)
            if start >= n { continue }
            for i in start..<n {
                let p = ((t0 + Double(i) / rate) - s.at) * s.rate
                if p < 0 { continue }
                let k = Int(p.rounded(.down))
                if k + 1 >= s.data.count { break }
                let a = Double(s.data[k]), b = Double(s.data[k + 1])
                let v = (a + (b - a) * (p - Double(k))) * s.gain
                for c in 0..<planes.count {
                    planes[c][i] = Float(Double(planes[c][i]) + v)
                }
            }
        }
        if !touched { return }
        for c in 0..<planes.count {
            for i in 0..<n {
                let x = Double(planes[c][i])
                let a = abs(x)
                if a > 0.8 {
                    let sign: Double = x < 0 ? -1 : 1
                    planes[c][i] = Float(sign * (0.8 + 0.2 * tanh((a - 0.8) / 0.2)))
                }
            }
        }
    }
}
