// The export sheet's extra parts: the bleeped words' line, the done screen's video, privacy notes and subtitle files.
import SwiftUI
import AVKit

/// How many words are bleeped, and whether the burned-in subtitles show them as said (Android's export card).
struct ExportBleepNote: View {
    let edit: EditModel
    /// The export draws the subtitles into the video.
    let burned: Bool
    let openSettings: () -> Void

    static func text(_ edit: EditModel, burned: Bool) -> (text: String, shown: Bool)? {
        guard let s = edit.subs, !s.bleeped.isEmpty else { return nil }
        let shown = burned && !s.style.maskBleeped && !s.cues.isEmpty
        let count = s.bleeped.count == 1 ? L.s("מילה אחת מצופצפת") : L.s("%d מילים מצופצפות", s.bleeped.count)
        return (shown ? count + " · " + L.s("מוצגות בכתוביות") : count, shown)
    }

    var body: some View {
        if let line = ExportBleepNote.text(edit, burned: burned) {
            HStack(spacing: 8) {
                Text(line.text)
                    .font(.allo(13, line.shown ? .bold : .regular))
                    .frame(maxWidth: .infinity, alignment: .leading)
                Button(L.s("הגדרות צפצוף"), action: openSettings)
                    .font(.allo(13, .medium))
            }
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier("export-bleeps")
        }
    }
}

struct ExportNote: Equatable {
    var text: String
    var strong: Bool
}

/// The done screen's privacy lines (Android `videoResult` / `doneNote`): what a fast or selfie detection may have
/// missed, else what to look over before publishing.
enum ExportDoneNotes {
    static func of(_ edit: EditModel?) -> [ExportNote] {
        guard let edit = edit else { return [] }
        if edit.faces.blurActive, let a = edit.faces.analysis, a.ranFast || a.ranSelfie {
            var out: [ExportNote] = []
            if a.ranFast { out.append(ExportNote(text: FacesFeature.fastText(), strong: true)) }
            if a.ranSelfie { out.append(ExportNote(text: FacesFeature.selfieText(), strong: true)) }
            return out
        }
        let text: String
        if edit.faces.blurActive {
            text = L.s("כדאי לעבור על הסרטון לפני פרסום: זיהוי אוטומטי עלול לפספס פנים מסובבות, מוסתרות או קטנות מאוד.")
        } else if !(edit.subs?.words.isEmpty ?? true) {
            text = L.s("כדאי לעבור על הכתוביות לפני פרסום: זיהוי דיבור ותרגום אוטומטיים עלולים לטעות.")
        } else {
            text = L.s("כדאי לצפות בסרטון לפני שמפרסמים.")
        }
        return [ExportNote(text: text, strong: false)]
    }
}

/// The exported file, played on the done screen.
struct ExportResultPlayer: View {
    let url: URL
    @State private var player: AVPlayer?

    var body: some View {
        VideoPlayer(player: player)
            .frame(height: 260)
            .background(Color.black)
            .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
            .environment(\.layoutDirection, .leftToRight)
            .onAppear { if player == nil { player = AVPlayer(url: url) } }
            .onDisappear { player?.pause() }
            .accessibilityIdentifier("export-player")
    }
}

/// "Open" on the done screen.
struct ExportOpenButton: View {
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Label(L.s("פתח"), onit: .playArrow)
                .frame(maxWidth: .infinity)
        }
        .buttonStyle(SoftButtonStyle())
        .accessibilityIdentifier("export-open")
    }
}

/// "Save subtitles (SRT)" (Android ui/SrtSave.kt): after an export (`ExportDoneSrt`) and as a row of the subtitles menu
/// (`row`). The files are those of `edit` (the exported one), saved in "Download/ONIT" of the app's folder. Never while a
/// line may show a bleeped word the mask cannot hide, and the unmasked file only after a yes. With `open`, "Open" sits
/// beside it (the done screen).
struct ExportDoneSrt: View {
    let edit: EditModel
    let name: String
    var open: (() -> Void)?
    /// A row of the subtitles menu's card (Android `ActionItem`) instead of the done screen's button.
    var row = false
    var enabled = true
    /// The project's edit now (the subtitles menu): typed text is written first and the files are made of this.
    var current: (() -> EditModel)? = nil
    @State private var askUnmasked = false
    @State private var result: (saved: Bool, text: String)?

    var body: some View {
        if let s = edit.subs, !s.cues.isEmpty {
            let hides = s.style.maskBleeped
            let doubtful = hides ? SubsDerived.of(s, cutRanges: edit.cutRanges).warned.count : 0
            Group {
                if row {
                    VStack(spacing: 1) {
                        if doubtful > 0 {
                            warning(doubtful)
                                .padding(12)
                                .frame(maxWidth: .infinity)
                                .background(Pal.surface2)
                        }
                        ActionItem(glyph: .download, title: L.s("שמור כתוביות (SRT)"),
                                   note: L.s("קובצי SRT ב-Download/ONIT, בלי לייצא את הסרטון"),
                                   enabled: enabled && doubtful == 0, tint: EditorGroup.subs.color,
                                   identifier: "export-srt") { tap() }
                    }
                } else {
                    VStack(spacing: 8) {
                        if doubtful > 0 { warning(doubtful) }
                        HStack(spacing: 8) {
                            if let open = open { ExportOpenButton(action: open) }
                            Button { tap() } label: {
                                Label(L.s("שמור כתוביות (SRT)"), onit: .download)
                                    .lineLimit(1)
                                    .minimumScaleFactor(0.7)
                                    .frame(maxWidth: .infinity)
                            }
                            .buttonStyle(SoftButtonStyle())
                            .disabled(doubtful > 0)
                            .accessibilityIdentifier("export-srt")
                        }
                    }
                }
            }
            .onitDialog(L.s("לשמור SRT בלי הסתרה?"), isPresented: $askUnmasked,
                        message: L.s("קובץ ה-SRT יכלול את המילים המצופצפות כפי שהן. אל תפרסם אותו."),
                        buttons: [OnitDialogButton(title: L.s("ביטול"), role: .cancel),
                                  OnitDialogButton(title: L.s("שמור"), role: .destructive) { save(true, written()) }])
            .background(Color.clear.onitDialog(result?.saved == true ? L.s("קובצי ה-SRT נשמרו") : L.s("ה-SRT לא נשמר"),
                                               isPresented: Binding(get: { result != nil }, set: { if !$0 { result = nil } }),
                                               message: result?.text,
                                               buttons: [OnitDialogButton(title: L.s("סגור"), role: .cancel)]))
        } else if let open = open {
            ExportOpenButton(action: open)
        }
    }

    private func warning(_ doubtful: Int) -> some View {
        Text(doubtful == 1
             ? L.s("בכתובית אחת מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות גם בקובץ ה-SRT. בדוק אותה לפני ששומרים. אל תפרסם את הקובץ.")
             : L.s("ב-%d כתוביות מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות גם בקובץ ה-SRT. בדוק אותן לפני ששומרים. אל תפרסם את הקובץ.", doubtful))
            .font(.allo(13))
            .foregroundColor(Pal.primary)
            .multilineTextAlignment(.center)
    }

    /// The edit to save: with what is being typed written into it.
    private func written() -> EditModel {
        guard let current else { return edit }
        PendingTextEdits.shared.flush()
        return current()
    }

    private func tap() {
        let e = written()
        // The typed text may have brought back a word the mask cannot hide: the warning shows, nothing is saved.
        if ExportSrt.blocked(e) { return }
        if let s = e.subs, !s.style.maskBleeped && !s.bleeped.isEmpty {
            askUnmasked = true
        } else {
            save(false, e)
        }
    }

    private func save(_ unmasked: Bool, _ edit: EditModel) {
        let files = ExportSrt.files(edit, unmasked: unmasked)
        if files.isEmpty {
            result = (false, L.s("אין טקסט בכתוביות לשמירה."))
            return
        }
        let names = ExportSrt.write(files, base: name, mark: unmasked ? "-unmasked" : "")
        result = names.isEmpty ? (false, L.s("לא ניתן לשמור את קובצי ה-SRT."))
            : (true, L.s("נשמר ב-Download/ONIT:") + "\n" + names.map { "\u{2066}\($0)\u{2069}" }.joined(separator: "\n"))
    }
}
