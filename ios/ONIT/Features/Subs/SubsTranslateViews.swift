// The translation's UI: the Create tab's card ("Translate to" chips, Translate, what the video shows, delete) and the line
// editor's translation field with the note under a translation the video does not show. Wording and behaviour:
// web/src/ui/EditorTabs.tsx (TranslateCard), Android SubtitlesSheet.kt (TranslateToPicker, HiddenTranslationNote).
import SwiftUI

struct SubsTranslateCard: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var session: SubsSession
    @ObservedObject private var job: SubsTranslateJob

    init(model: EditorModel, session: SubsSession) {
        self.model = model
        self.session = session
        _job = ObservedObject(wrappedValue: SubsTranslateJobs.shared.job(for: model.projectID))
    }

    private var subs: SubsEdit { model.edit.subsValue }

    static let shows: [(mode: SubsShow, name: String)] = [(.src, "המקור"), (.tr, "התרגום"), (.both, "שניהם")]

    var body: some View {
        let from = SubsTranslate.sourceLanguage(subs)
        let to = SubsTranslate.target(from: from, pick: job.pick)
        let translated = SubsTranslate.has(subs)
        return PanelCard {
            Text(L.s("תרגום")).font(.allo(16, .semibold, relativeTo: .headline))
            if !SubsTranslateJob.platformSupported {
                Text(L.s("תרגום זמין מ-iOS 18"))
                    .font(.allo(13)).foregroundColor(Pal.muted)
                    .accessibilityIdentifier("subs-translate-needs-ios")
            } else {
                chips(from: from)
                Text(L.s("אוטומטי: לאנגלית, ודיבור באנגלית לעברית.")).font(.allo(12)).foregroundColor(Pal.muted)
                if !subs.bleeped.isEmpty {
                    Text(L.s("התרגום נעשה מהטקסט המוסתר, בלי המילים המצופצפות.")).font(.allo(12)).foregroundColor(Pal.muted)
                }
                if job.running { running } else {
                    let possible = job.route(from: from, to: to) != nil
                    Button(action: { job.start(model) }) {
                        Text(translated ? L.s("תרגם שוב") : L.s("תרגם")).frame(maxWidth: .infinity)
                    }
                    .buttonStyle(SoftButtonStyle())
                    .disabled(!possible)
                    .accessibilityIdentifier("subs-translate-go")
                    if !possible {
                        Text(L.s("אין תרגום בין השפות האלה באייפון.")).font(.allo(13)).foregroundColor(Pal.muted)
                            .accessibilityIdentifier("subs-translate-unavailable")
                    }
                }
                if let e = job.error {
                    Text(e).font(.allo(13)).foregroundColor(Pal.danger).accessibilityIdentifier("subs-translate-error")
                }
                if let n = job.note {
                    Text(n).font(.allo(13)).foregroundColor(Pal.primary).accessibilityIdentifier("subs-translate-note")
                }
            }
            if !translated {
                Button(action: { session.apply(model, L.s("הוסף תרגום ביד")) { SubsOps.addEmptyTranslations(&$0) } }) {
                    Text(L.s("הוסף תרגום ביד")).frame(maxWidth: .infinity)
                }
                .buttonStyle(SoftButtonStyle())
                .accessibilityIdentifier("subs-translate-manual")
            } else {
                showRow
                Button(action: { session.apply(model, L.s("מחק את התרגום")) { SubsOps.deleteTranslations(&$0) } }) {
                    Text(L.s("מחק את התרגום")).frame(maxWidth: .infinity)
                }
                .buttonStyle(SoftButtonStyle())
                .accessibilityIdentifier("subs-translate-delete")
            }
        }
        .onAppear {
            job.touch(model)
            job.refreshAvailability()
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("subs-translate")
    }

    /// "Translate to…": automatic and the languages but the source (web: the source's chip is left out); a language the device
    /// cannot translate into from the source is dimmed and does nothing.
    private func chips(from: String) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(L.s("תרגום ל…")).font(.allo(13)).foregroundColor(Pal.muted)
            FlowChips {
                SubsChip(title: L.s("אוטומטי"), on: job.pick == nil || job.pick == from, identifier: "subs-translate-auto") { job.pick = nil }
                ForEach(Array(SubsTranslate.languages.indices), id: \.self) { i in
                    let lang = SubsTranslate.languages[i]
                    let can = job.route(from: from, to: lang.code) != nil
                    if lang.code != from {
                        SubsChip(title: L.s(lang.name), on: job.pick == lang.code, identifier: "subs-translate-to-\(lang.code)") {
                            if can { job.pick = lang.code }
                        }
                        .opacity(can ? 1 : 0.4)
                    }
                }
            }
        }
    }

    private var running: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 10) {
                Text(job.stage == .download ? L.s("מוריד את חבילת השפה…") : L.s("מתרגם…")).font(.allo(14, .medium)).frame(maxWidth: .infinity, alignment: .leading)
                Text("\(min(99, Int((job.progress * 100).rounded())))%")
                    .font(.allo(14, .semibold)).monospacedDigit()
                    .environment(\.layoutDirection, .leftToRight)
                Button(L.s("ביטול")) { job.cancel() }
                    .buttonStyle(SoftButtonStyle())
                    .accessibilityIdentifier("subs-translate-cancel")
            }
            OnitProgressBar(value: job.progress)
        }
        .accessibilityIdentifier("subs-translate-running")
    }

    /// What the video shows: the original, the translation or both.
    private var showRow: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(L.s("בסרטון")).font(.allo(13)).foregroundColor(Pal.muted)
            FlowChips {
                ForEach(Array(SubsTranslateCard.shows.indices), id: \.self) { i in
                    let item = SubsTranslateCard.shows[i]
                    SubsChip(title: L.s(item.name), on: subs.style.show == item.mode, identifier: "subs-show-\(item.mode.rawValue)") {
                        let mode = item.mode
                        session.setStyle(model, L.s("בסרטון")) { $0.show = mode }
                    }
                }
            }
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
        session.apply(model, L.s("תרגום")) { SubsOps.setTranslation(&$0, cue: id, text: text) }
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
                .onChange(of: cue.tr) { _, new in draft.follow(new ?? "") }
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
