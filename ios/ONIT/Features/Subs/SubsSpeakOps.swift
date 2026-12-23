// The edits of speakers and translations as pure functions on a SubsEdit (the session wraps each in ONE undo step).
import Foundation

enum SubsSpeakStyle {
    /// The look of a line said by `speaker`: the style with the speaker's text colour (web: `{ ...st, color: speakerColor(...) }`).
    static func forSpeaker(_ st: SubsStyle, _ speaker: Int?) -> SubsStyle {
        guard let sp = speaker, sp > 1 else { return st }
        var o = st
        o.color = SubsSpeakColor.color(base: st.color, speaker: sp, chosen: st.speakerColors)
        return o
    }
}

extension SubsOps {
    /// Who says the line (1...6). Returns whether anything changed.
    @discardableResult
    static func setSpeaker(_ s: inout SubsEdit, cue id: Int, to speaker: Int) -> Bool {
        guard let i = s.cues.firstIndex(where: { $0.id == id }) else { return false }
        let v = min(SubsSpeakCluster.maxSpeakers, max(1, speaker))
        if s.cues[i].speaker == v { return false }
        s.cues[i].speaker = v
        s.touch()
        return true
    }

    /// Takes every speaker away ("Clear").
    static func clearSpeakers(_ s: inout SubsEdit) {
        for i in s.cues.indices { s.cues[i].speaker = nil }
        s.touch()
    }

    /// The colour of speaker `speaker` (2...) set to `color`.
    static func setSpeakerColor(_ s: inout SubsEdit, speaker: Int, color: String) {
        s.style.speakerColors = SubsSpeakColor.with(base: s.style.color, chosen: s.style.speakerColors, speaker: speaker, color: color)
        s.touch()
    }

    // MARK: translations

    /// A translation typed by hand. It is not made from any text, so its source is cleared: over bleeped words it stays hidden
    /// (docs/parity.md: "typed by hand" is hidden) until "Translate again" makes one from the masked text.
    static func setTranslation(_ s: inout SubsEdit, cue id: Int, text: String) {
        guard let i = s.cues.firstIndex(where: { $0.id == id }), s.cues[i].tr != text else { return }
        s.cues[i].tr = text
        s.cues[i].trm = nil
        s.touch()
    }

    /// "Add a translation by hand": every line gets an empty translation to type in (the ones that have one keep it).
    static func addEmptyTranslations(_ s: inout SubsEdit) {
        for i in s.cues.indices where s.cues[i].tr == nil { s.cues[i].tr = "" }
        s.touch()
    }

    /// "Delete the translation": the translations and where they came from are gone, and the video shows the original again.
    static func deleteTranslations(_ s: inout SubsEdit) {
        for i in s.cues.indices {
            s.cues[i].tr = nil
            s.cues[i].trm = nil
        }
        s.style.show = .src
        s.touch()
    }
}
