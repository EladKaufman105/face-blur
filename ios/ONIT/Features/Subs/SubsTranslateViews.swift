// The translation's UI: the Create tab's card ("Translate to" chips, Translate, what the video shows, delete) and the line
// editor's translation field with the note under a translation the video does not show. Wording and behaviour:
// web/src/ui/EditorTabs.tsx (TranslateCard), Android SubtitlesSheet.kt (TranslateToPicker, HiddenTranslationNote).
import SwiftUI

/// The panel's cards of actions once there are subtitles, as Android lays them out: the menu's card (`first`), then, only
/// while something needs translating, "Translate to…" and a card that begins with "add" or "complete the translation".
/// The rows that are always there (`more`) close whichever card is last. What the video shows is chosen with the
/// export's options below.
struct SubsTranslateCard<First: View, Between: View, More: View>: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var session: SubsSession
    @ObservedObject private var job: SubsTranslateJob

    let first: First
    let between: Between
    let more: More

    init(model: EditorModel, session: SubsSession, @ViewBuilder first: () -> First,
         @ViewBuilder between: () -> Between, @ViewBuilder more: () -> More) {
        self.model = model
        self.session = session
        self.first = first()
        self.between = between()
        self.more = more()
        _job = ObservedObject(wrappedValue: SubsTranslateJobs.shared.job(for: model.projectID))
    }

    private var subs: SubsEdit { model.edit.subsValue }

    var body: some View {
        let from = SubsTranslate.sourceLanguage(subs)
        let to = SubsTranslate.target(from: from, pick: job.pick)
        let translated = SubsTranslate.has(subs)
        let todo = SubsTranslate.todo(subs, cutRanges: model.edit.cutRanges)
        let left = todo.missing.count + todo.again.count
        let translating = left > 0 && SubsTranslateJob.platformSupported && !job.running
        VStack(alignment: .leading, spacing: 12) {
            PanelActions {
                first
                if !translating { more }
            }
            between
            if job.running {
                running
            } else if translating {
                SubsTranslateToPicker(job: job, from: from)
                if !subs.bleeped.isEmpty {
                    Text(L.s("התרגום נעשה מהטקסט המוסתר, בלי המילים המצופצפות.")).font(.allo(12)).foregroundColor(Pal.muted)
                }
                let possible = job.route(from: from, to: to) != nil
                let parts = [todo.missing.isEmpty ? nil : L.s("%d כתוביות עוד בלי תרגום", todo.missing.count),
                             todo.again.isEmpty ? nil : L.s("%d לתרגום מחדש (מוסתרות בגלל מילים מוסתרות)", todo.again.count)]
                    .compactMap { $0 }.joined(separator: " · ")
                PanelActions {
                    ActionItem(glyph: .translate, title: translated ? L.s("השלם תרגום") : L.s("הוסף תרגום"),
                               note: translated ? parts : L.s("עברית, אנגלית, ערבית ופרסית, במכשיר"),
                               enabled: possible && !session.isRunning, tint: EditorGroup.subs.color,
                               identifier: "subs-translate-go") { job.start(model) }
                    more
                }
                if !possible {
                    Text(L.s("אין תרגום בין השפות האלה באייפון.")).font(.allo(13)).foregroundColor(Pal.muted)
                        .accessibilityIdentifier("subs-translate-unavailable")
                }
            } else if left > 0 {
                Text(L.s("תרגום זמין מ-iOS 18"))
                    .font(.allo(13)).foregroundColor(Pal.muted)
                    .accessibilityIdentifier("subs-translate-needs-ios")
                // (iOS 17 has no on-device translation: the translation can still be typed.)
                if !translated {
                    PanelActions {
                        ActionItem(glyph: .edit, title: L.s("הוסף תרגום ביד"), tint: EditorGroup.subs.color,
                                   identifier: "subs-translate-manual") {
                            session.apply(model, L.s("הוסף תרגום ביד")) { SubsOps.addEmptyTranslations(&$0) }
                        }
                    }
                }
            }
            if let e = job.error {
                Text(e).font(.allo(13)).foregroundColor(Pal.danger).accessibilityIdentifier("subs-translate-error")
            }
            if let n = job.note {
                Text(n).font(.allo(13)).foregroundColor(Pal.primary).accessibilityIdentifier("subs-translate-note")
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .onAppear {
            job.touch(model)
            job.refreshAvailability()
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("subs-translate")
    }

    private var running: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 10) {
                Text(job.stage == .download ? L.s("מוריד את חבילת השפה…") : L.s("מתרגם…")).font(.allo(14, .medium)).frame(maxWidth: .infinity, alignment: .leading)
                Text("\(min(99, Int((job.progress * 100).rounded())))%")
                    .font(.allo(14, .semibold)).monospacedDigit()
                    .environment(\.layoutDirection, .leftToRight)
                Button(L.s("ביטול")) { job.cancel() }
                    .buttonStyle(PanelButtonStyle())
                    .fixedSize()
                    .accessibilityIdentifier("subs-translate-cancel")
            }
            OnitProgressBar(value: job.progress)
        }
        .accessibilityIdentifier("subs-translate-running")
    }
}

/// "Translate to…" (Android `TranslateToPicker`): automatic and the languages but the source; a language the device cannot
/// translate into from the source is dimmed and does nothing. `from` nil: there are no words yet.
struct SubsTranslateToPicker: View {
    @ObservedObject var job: SubsTranslateJob
    let from: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(L.s("תרגום ל…")).font(.allo(13)).foregroundColor(Pal.muted)
            FlowChips {
                SubsChip(title: L.s("אוטומטי"), on: job.pick == nil || job.pick == from, identifier: "subs-translate-auto") { job.pick = nil }
                ForEach(Array(SubsTranslate.languages.indices), id: \.self) { i in
                    let lang = SubsTranslate.languages[i]
                    let can = from.map { job.route(from: $0, to: lang.code) != nil } ?? true
                    if lang.code != from {
                        SubsChip(title: L.s(lang.name), on: job.pick == lang.code, identifier: "subs-translate-to-\(lang.code)") {
                            if can { job.pick = lang.code }
                        }
                        .opacity(can ? 1 : 0.4)
                    }
                }
            }
            Text(L.s("אוטומטי: לאנגלית, ודיבור באנגלית לעברית.")).font(.allo(12)).foregroundColor(Pal.muted)
        }
    }
}

/// The line editor's translation: a field to type in, and the note when the video does not show it.
struct SubsTranslateField: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var session: SubsSession
    let cue: SubsCue
    @State private var draft: CueDraft
    @State private var field = UUID()
    @FocusState private var focus: Bool

    init(model: EditorModel, session: SubsSession, cue: SubsCue) {
        self.model = model
        self.session = session
        self.cue = cue
        _draft = State(initialValue: CueDraft(cue.tr ?? ""))
    }

    /// nil: the line is gone.
    private var stored: String? { model.edit.subsValue.cues.first { $0.id == cue.id }.map { $0.tr ?? "" } }

    private func commit() {
        guard let now = stored, let text = draft.take(stored: now) else { return }
        let id = cue.id
        PendingTextEdits.shared.write { session.apply(model, L.s("תרגום")) { SubsOps.setTranslation(&$0, cue: id, text: text) } }
        if let after = stored { draft.follow(after) }
    }

    var body: some View {
        let hidden = SubsTranslate.hidden(model.edit.subsValue, cue, cutRanges: model.edit.cutRanges)
        return VStack(alignment: .leading, spacing: 6) {
            TextEditor(text: $draft.text)
                .frame(minHeight: 56)
                .scrollContentBackground(.hidden)
                .focused($focus)
                .onitField(focused: focus)
                .accessibilityLabel(L.s("תרגום"))
                .accessibilityIdentifier("subs-line-translation")
                .onChange(of: focus) { _, now in if !now { commit() } }
                .followsStoredText(stored, $draft)
                .onAppear { PendingTextEdits.shared.register(field) { commit() } }
                .onDisappear {
                    commit()
                    PendingTextEdits.shared.remove(field)
                }
            if hidden {
                Text(L.s("התרגום לא מוצג בסרטון: הוא עלול להציג מילה מצופצפת. תרגם שוב כדי לקבל תרגום מהטקסט המוסתר."))
                    .font(.allo(12)).foregroundColor(Pal.muted)
                    .accessibilityIdentifier("subs-line-translation-hidden")
            }
        }
    }
}

/// A translation as a closed line shows it (muted, under the text; dimmed when the video does not show it).
struct SubsTranslateRowText: View {
    let subs: SubsEdit
    let cue: SubsCue
    let cutRanges: [TimeSpan]

    var body: some View {
        if let tr = cue.tr, !SubsM.jsTrim(tr).isEmpty {
            Text(tr)
                .font(.allo(13)).foregroundColor(Pal.muted)
                .lineLimit(2).multilineTextAlignment(.leading)
                .opacity(SubsTranslate.hidden(subs, cue, cutRanges: cutRanges) ? 0.5 : 1)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}
