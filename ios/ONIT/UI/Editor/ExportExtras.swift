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

/// "Save subtitles (SRT)" after an export, with the rules of the subtitles list: never while a line may show a bleeped
/// word the mask cannot hide, and the unmasked file only after a yes.
struct ExportDoneSrt: View {
    let edit: EditModel
    let projectID: UUID
    let model: EditorModel
    @State private var shared: SubsSharedFile?
    @State private var askUnmasked = false

    var body: some View {
        if let s = edit.subs, !s.cues.isEmpty {
            let hides = s.style.maskBleeped
            let doubtful = hides ? SubsDerived.of(s, cutRanges: edit.cutRanges).warned.count : 0
            let warned = doubtful > 0
            let unmasked = !hides && !s.bleeped.isEmpty
            VStack(spacing: 6) {
                if warned {
                    Text(doubtful == 1
                         ? L.s("בכתובית אחת מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות גם בקובץ ה-SRT. בדוק אותה לפני ששומרים. אל תפרסם את הקובץ.")
                         : L.s("ב-%d כתוביות מופיעה מילה שאולי היא המילה המצופצפת, ולכן היא עלולה להיראות גם בקובץ ה-SRT. בדוק אותן לפני ששומרים. אל תפרסם את הקובץ.", doubtful))
                        .font(.allo(13))
                        .foregroundColor(Pal.primary)
                        .multilineTextAlignment(.center)
                }
                Button(unmasked ? L.s("שמור כתוביות (SRT, בלי הסתרה)") : L.s("שמור כתוביות (SRT)")) {
                    if unmasked { askUnmasked = true } else { share(false) }
                }
                .buttonStyle(SoftButtonStyle())
                .disabled(warned)
                .opacity(warned ? 0.4 : 1)
                .accessibilityIdentifier("export-srt")
            }
            .onitDialog(L.s("להוריד SRT בלי הסתרה?"), isPresented: $askUnmasked,
                        message: L.s("קובץ ה-SRT יכלול את המילים המצופצפות כפי שהן. אל תפרסם אותו."),
                        buttons: [OnitDialogButton(title: L.s("ביטול"), role: .cancel),
                                  OnitDialogButton(title: L.s("שמור"), role: .destructive) { share(true) }])
            .sheet(item: $shared) { f in ShareSheet(items: f.urls) }
        }
    }

    private func share(_ unmasked: Bool) {
        let urls = SubsSessions.shared.session(for: projectID).srtFileURLs(model, unmasked: unmasked)
        if !urls.isEmpty { shared = SubsSharedFile(urls: urls) }
    }
}
