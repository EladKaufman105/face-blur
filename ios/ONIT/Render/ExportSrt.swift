// The .srt files of an export and of the done screen (Android ui/SrtSave.kt, EditModel.automaticSrtCues).
// PRIVACY: a file the export saves by itself never holds a bleeped word, whatever the video's own mask setting: the
// words are masked, and a line that may still show one is left out.
import Foundation

struct ExportSrtSaved: Equatable {
    var files: Int
    /// The files hide bleeped words (or leave lines out) although the video's subtitles show them.
    var masked: Bool
    /// Lines left out because they may show a bleeped word.
    var leftOut: Int
    var failed: Bool
}

/// A line under the done screen's note about the .srt files; `warn`: a failure, or something left out.
struct ExportSubtitleFact: Equatable {
    var text: String
    var warn = false
}

enum ExportSrt {
    /// The files an export saves by itself, and how many lines were left out of them.
    static func automatic(_ edit: EditModel) -> (files: [SubsSrtFile], leftOut: Int) {
        guard var s = edit.subs, !s.cues.isEmpty else { return ([], 0) }
        s.style.maskBleeped = true
        let warned = SubsDerived.of(s, cutRanges: edit.cutRanges).warned
        let leftOut = SubsExported.cues(s, cutRanges: edit.cutRanges, show: .src).filter { warned.contains($0.id) }.count
        s.cues.removeAll { warned.contains($0.id) }
        return (SubsExported.srtFiles(s, cutRanges: edit.cutRanges), leftOut)
    }

    /// The files "Save subtitles (SRT)" writes for the exported edit: as the video shows them, or (`unmasked`, after a
    /// yes) with every word.
    static func files(_ edit: EditModel, unmasked: Bool) -> [SubsSrtFile] {
        guard let s = edit.subs, !s.cues.isEmpty else { return [] }
        return unmasked ? SubsExported.srtFilesUnmasked(s, cutRanges: edit.cutRanges)
            : SubsExported.srtFiles(s, cutRanges: edit.cutRanges)
    }

    /// Where the files are kept: the app's folder in the Files app, under "Download/ONIT".
    static var folder: URL {
        FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("Download/ONIT", isDirectory: true)
    }

    /// Writes "<base><mark>.<language>.srt" per file, never over one that is there; the names written. `mark`
    /// ("-unmasked") is added after a long name is cut, so it is never lost.
    static func write(_ files: [SubsSrtFile], base: String, mark: String = "", to folder: URL = ExportSrt.folder) -> [String] {
        let fm = FileManager.default
        try? fm.createDirectory(at: folder, withIntermediateDirectories: true)
        var names: [String] = []
        for f in files {
            let stem = "\(soundSafeFileName(base, maxBytes: 200 - mark.utf8.count))\(mark).\(f.tag)"
            var name = "\(stem).srt"
            var n = 1
            while fm.fileExists(atPath: folder.appendingPathComponent(name).path) {
                name = "\(stem) (\(n)).srt"
                n += 1
            }
            if (try? f.text.write(to: folder.appendingPathComponent(name), atomically: true, encoding: .utf8)) != nil {
                names.append(name)
            }
        }
        return names
    }

    /// The mask hides bleeped words and a line may still show one: no file is saved (PRIVACY).
    static func blocked(_ edit: EditModel) -> Bool {
        guard let s = edit.subs, s.style.maskBleeped else { return false }
        return !SubsDerived.of(s, cutRanges: edit.cutRanges).warned.isEmpty
    }

    static func saveAutomatic(edit: EditModel, base: String, to folder: URL = ExportSrt.folder) -> ExportSrtSaved {
        let auto = automatic(edit)
        let written = write(auto.files, base: base, to: folder).count
        return ExportSrtSaved(files: written,
                              masked: written > 0 && auto.files != files(edit, unmasked: false),
                              leftOut: auto.leftOut,
                              failed: written == 0 && !auto.files.isEmpty)
    }

    /// Android `subtitleFacts` and `resizedFact`.
    static func facts(_ saved: ExportSrtSaved?, resizedTo: Int) -> [ExportSubtitleFact] {
        var out: [ExportSubtitleFact] = []
        if let s = saved {
            let hidden = s.masked ? L.s(" (המילים המצופצפות מוסתרות)") : ""
            if s.files > 0 { out.append(ExportSubtitleFact(text: L.s("כתוביות SRT ב-Download/ONIT") + hidden)) }
            if s.failed {
                out.append(ExportSubtitleFact(text: L.s("לא נשמר SRT: השמירה נכשלה"), warn: true))
            } else if s.leftOut > 0 && s.files == 0 {
                out.append(ExportSubtitleFact(text: L.s("לא נשמר SRT: כל הכתוביות עלולות להראות מילה מצופצפת"), warn: true))
            } else if s.leftOut > 0 {
                out.append(ExportSubtitleFact(text: L.s("%d כתוביות לא נכנסו ל-SRT כי הן עלולות להראות מילה מצופצפת", s.leftOut), warn: true))
            }
        }
        if resizedTo > 0 {
            out.append(ExportSubtitleFact(text: L.s("המקודד של המכשיר לא תומך בגודל שנבחר, ולכן הסרטון נשמר ב-%@", "\u{2066}\(resizedTo)p\u{2069}"), warn: true))
        }
        return out
    }
}
