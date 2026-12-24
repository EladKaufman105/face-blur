// The edit model's slot for sound: cleanup (noise, enhance, loudness), voice change and sound effects.
// Bleeps belong to Subtitles (FeatureBridge.bleepSpans); their SOUND is made by this group's audio chain.
// Every stored property has a default and is read with decodeIfPresent, so an older or newer project loads.
import Foundation

/// The voice change presets (web/src/lib/voice.ts VOICES; the ids are the web's).
enum SoundVoiceFx: String, Codable, CaseIterable, Equatable {
    case none, deep, high, robot, disguise, mute
}

/// A sound effect placed on the video. `at` is SOURCE time (seconds), `gain` 0...2.
struct SoundSfxClip: Codable, Equatable, Identifiable {
    var id: Int
    /// A bundled sound's id ("whoosh") or "user:<name>" for one the user imported.
    var sound: String
    var at: Double
    var gain: Double

    init(id: Int, sound: String, at: Double, gain: Double = 1) {
        self.id = id
        self.sound = sound
        self.at = at
        self.gain = gain
    }

    enum CodingKeys: String, CodingKey { case id, sound, at, gain }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decodeIfPresent(Int.self, forKey: .id) ?? 0
        sound = try c.decodeIfPresent(String.self, forKey: .sound) ?? ""
        let a = try c.decodeIfPresent(Double.self, forKey: .at) ?? 0
        at = a.isFinite ? max(0, a) : 0
        let g = try c.decodeIfPresent(Double.self, forKey: .gain) ?? 1
        gain = g.isFinite ? min(2, max(0, g)) : 1
    }
}

struct SoundEdit: Codable, Equatable {
    var voice: SoundVoiceFx = .none
    /// 0 off, 1 light, 2 medium, 3 strong.
    var denoise = 0
    var enhance = false
    /// Brought to the networks' loudness (-14 LUFS).
    var loud = false
    var sfx: [SoundSfxClip] = []
    /// The id the next effect gets.
    var nextClipID = 1

    init() {}

    enum CodingKeys: String, CodingKey { case voice, denoise, enhance, loud, sfx, nextClipID }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        if let raw = try c.decodeIfPresent(String.self, forKey: .voice) {
            // A voice this version does not know (from a newer one) hides the speaker completely: fail closed.
            voice = SoundVoiceFx(rawValue: raw) ?? .mute
        }
        denoise = min(3, max(0, try c.decodeIfPresent(Int.self, forKey: .denoise) ?? 0))
        enhance = try c.decodeIfPresent(Bool.self, forKey: .enhance) ?? false
        loud = try c.decodeIfPresent(Bool.self, forKey: .loud) ?? false
        sfx = try c.decodeIfPresent([SoundSfxClip].self, forKey: .sfx) ?? []
        let next = try c.decodeIfPresent(Int.self, forKey: .nextClipID) ?? 1
        nextClipID = max(next, (sfx.map { $0.id }.max() ?? 0) + 1)
    }

    var cleanupOn: Bool { denoise > 0 || enhance || loud }
}

extension EditModel {
    /// The sound edit, never nil to read; writing a default one stores nothing.
    var soundValue: SoundEdit {
        get { sound ?? SoundEdit() }
        set { sound = (newValue == SoundEdit()) ? nil : newValue }
    }
}
