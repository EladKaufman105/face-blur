// The SRT files of subtitles that have a translation: one file per language, as Android saves them (A/subs/Srt.kt `files`): the
// spoken text and, when some line has a translation that may show, the translation in a file of its own named by its language.
// The translation is held to the same rule as the video (SubsTranslate.visibleTranslation): hidden over bleeped words unless it
// was made from the masked text the line shows now, and dropped from a line that has a word cut out of the video.
import Foundation

struct SubsSrtFile: Equatable {
    /// The language in the file's name: "<video name>.<tag>.srt".
    let tag: String
    let text: String
}

extension SubsExported {
    /// The files an export saves: the spoken subtitles as the video shows them (masked, cuts taken out) and the translation.
    static func srtFiles(_ s: SubsEdit, cutRanges: [TimeSpan]) -> [SubsSrtFile] {
        // The files are in the CUT video's time (web `cutCues`); the burn-in draws at source time and is not touched.
        let spoken = SubsCuts.cutCues(cues(s, cutRanges: cutRanges, show: .src), cutRanges: cutRanges)
        let both = cues(s, cutRanges: cutRanges, show: .both)
        let translated: [SubsCue] = both.compactMap { c in
            guard let t = c.tr else { return nil }
            var o = c
            o.text = t
            o.tr = nil
            return o
        }
        return files(spoken: spoken, translated: SubsCuts.cutCues(translated, cutRanges: cutRanges))
    }

    /// The unmasked copy for editing (every word as said, every translation as it is): not for publishing.
    static func srtFilesUnmasked(_ s: SubsEdit, cutRanges: [TimeSpan] = []) -> [SubsSrtFile] {
        let list = SubsOps.sorted(s)
        let translated: [SubsCue] = list.compactMap { c in
            let t = SubsM.jsTrim(c.tr ?? "")
            if t.isEmpty { return nil }
            var o = c
            o.text = t
            o.tr = nil
            return o
        }
        return files(spoken: SubsCuts.cutCues(list, cutRanges: cutRanges), translated: SubsCuts.cutCues(translated, cutRanges: cutRanges))
    }

    private static func files(spoken: [SubsCue], translated: [SubsCue]) -> [SubsSrtFile] {
        var out: [SubsSrtFile] = []
        if !spoken.isEmpty { out.append(SubsSrtFile(tag: SubsSrt.tag(spoken), text: SubsSrt.format(spoken))) }
        if !translated.isEmpty {
            let text = SubsSrt.format(translated)
            if !out.contains(where: { $0.text == text }) {
                var tag = SubsSrt.tag(translated, fallback: "en")
                if out.contains(where: { $0.tag == tag }) { tag += "2" }
                out.append(SubsSrtFile(tag: tag, text: text))
            }
        }
        return out
    }
}

extension SubsSession {
    /// The SRT files for saving, written to the temporary folder: as exported (bleeped words hidden) or with every word (`unmasked`).
    func srtFileURLs(_ model: EditorModel, unmasked: Bool) -> [URL] {
        guard let s = model.edit.subs, !s.cues.isEmpty else { return [] }
        let files = unmasked ? SubsExported.srtFilesUnmasked(s, cutRanges: model.edit.cutRanges) : SubsExported.srtFiles(s, cutRanges: model.edit.cutRanges)
        var urls: [URL] = []
        for f in files {
            let name = "\(soundSafeFileName(model.projectName))\(unmasked ? "-unmasked" : "").\(f.tag).srt"
            let url = FileManager.default.temporaryDirectory.appendingPathComponent(name)
            if (try? f.text.write(to: url, atomically: true, encoding: .utf8)) != nil { urls.append(url) }
        }
        return urls
    }
}
