// What the audio chain has to make from the edit (`SoundJob`), and where the result is kept (`SoundCache`).
// The processed sound is rendered OFFLINE to a WAV file in SOURCE time with the source's own length, cached by a hash
// of everything that shapes it, so the cuts' TimeMap applies to it unchanged and the preview and the export play the
// very same file.
import Foundation
import CryptoKit

struct SoundJob: Codable, Equatable {
    var voice: SoundVoiceFx
    var cleanup: SoundCleanupSettings
    /// The bleeped stretches, SOURCE time (FeatureBridge.bleepSpans).
    var bleeps: [TimeSpan]
    /// true: a beep in place of a bleeped word; false: silence.
    var tone: Bool
    var sfx: [SoundSfxClip]

    /// The voice change or a bleep hides who speaks or what is said: the original sound must never reach the
    /// output, so the export waits for the processed file or fails.
    var replacesOriginal: Bool { voice != .none || !bleeps.isEmpty }

    /// The sound goes through the mono chain (cleanup, voice, bleeps); otherwise only the effects are mixed in.
    var needsMono: Bool { voice != .none || cleanup.isOn || !bleeps.isEmpty }

    var isEmpty: Bool { !needsMono && sfx.isEmpty }

    /// The same job without the effects (what is cached in memory between two effect changes).
    var withoutSfx: SoundJob {
        var j = self
        j.sfx = []
        return j
    }
}

struct SoundRenderMeta: Codable, Equatable {
    var lufs: Double?
    var gainDb: Double
    var seconds: Double
}

enum SoundCache {
    /// Bump when the DSP changes: old files are not used.
    static let version = "sound-v1"

    /// The source of the editor that is open (so the export blockers, which see only the edit, can find the file).
    static var activeSource: URL?

    static var directory: URL {
        let base = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        let dir = base.appendingPathComponent("ONITSound", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    /// What identifies the source video (not its path: the app's folder can move).
    static func sourceID(_ url: URL) -> String {
        let attrs = try? FileManager.default.attributesOfItem(atPath: url.path)
        let size = (attrs?[.size] as? NSNumber)?.int64Value ?? -1
        let mod = (attrs?[.modificationDate] as? Date)?.timeIntervalSince1970 ?? 0
        return hash("\(url.lastPathComponent)|\(size)|\(Int(mod))", length: 10)
    }

    private static func hash(_ s: String, length: Int) -> String {
        let digest = SHA256.hash(data: Data(s.utf8))
        return String(digest.map { String(format: "%02x", $0) }.joined().prefix(length))
    }

    private struct Hashed: Encodable {
        var version: String
        var job: SoundJob
        var fingerprints: [String]
    }

    private static func jobHash(_ job: SoundJob) -> String {
        let enc = JSONEncoder()
        enc.outputFormatting = [.sortedKeys]
        let h = Hashed(version: version, job: job, fingerprints: job.sfx.map { SoundLibrary.fingerprint($0.sound) })
        // Never hash empty data (every job that fails to encode would share one key and one file): fall back to the
        // job's own description, which is still different for every job.
        var data = (try? enc.encode(h)) ?? Data()
        if data.isEmpty { data = Data("unencodable|\(h)".utf8) }
        return String(SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined().prefix(24))
    }

    /// The cache key of the finished file: the source and the whole job.
    static func key(_ job: SoundJob, sourceURL: URL) -> String {
        sourceID(sourceURL) + "-" + jobHash(job)
    }

    /// The cache key of the part before the effects.
    static func baseKey(_ job: SoundJob, sourceURL: URL) -> String {
        key(job.withoutSfx, sourceURL: sourceURL)
    }

    static let partialSuffix = ".partial.wav"
    static func partialURL(_ key: String) -> URL { directory.appendingPathComponent(key + partialSuffix) }
    static func wavURL(_ key: String) -> URL { directory.appendingPathComponent(key + ".wav") }
    static func metaURL(_ key: String) -> URL { directory.appendingPathComponent(key + ".json") }

    /// The finished file, when it is there.
    static func readyFile(_ key: String) -> URL? {
        let u = wavURL(key)
        return FileManager.default.fileExists(atPath: u.path) ? u : nil
    }

    static func meta(_ key: String) -> SoundRenderMeta? {
        guard let d = try? Data(contentsOf: metaURL(key)) else { return nil }
        return try? JSONDecoder().decode(SoundRenderMeta.self, from: d)
    }

    /// Removes the other files of the same source (an old result is of no use once a newer one exists).
    static func evict(keeping key: String) {
        let prefix = String(key.prefix(while: { $0 != "-" })) + "-"
        let files = (try? FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)) ?? []
        for f in files where f.lastPathComponent.hasPrefix(prefix) && !f.lastPathComponent.hasPrefix(key) {
            // A `<key>.partial.wav` belongs to a render that is still running (another key of this source): leave it.
            if f.lastPathComponent.hasSuffix(partialSuffix) { continue }
            try? FileManager.default.removeItem(at: f)
        }
    }
}
