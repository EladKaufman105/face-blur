// The Create tab: the language, the quality (model), the model's download, "Create subtitles", the run's progress, and (with
// subtitles made) delete and SRT import. Wording: the web's (web/src/ui/EditorTabs.tsx, SpeechUi.tsx).
import SwiftUI
import UniformTypeIdentifiers

struct SubsMakeView: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var session: SubsSession
    @ObservedObject var store = SubsModelStore.shared

    private var subs: SubsEdit { model.edit.subsValue }

    var body: some View {
        VStack(spacing: 12) {
            if subs.cues.isEmpty {
                createCard
            } else {
                madeCard
                SubsTranslateCard(model: model, session: session)
                SubsSpeakCard(model: model, session: session)
            }
            if subs.cues.isEmpty && !subs.bleeped.isEmpty {
                SubsBleepFold(model: model, session: session)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("subs-make")
        .onitDialog(L.s("מודל זיהוי דיבור"), isPresented: Binding(get: { session.consentFor != nil }, set: { if !$0 { session.consentFor = nil } }),
                    message: consentText,
                    buttons: [OnitDialogButton(title: L.s("ביטול"), role: .cancel) { session.consentFor = nil },
                              OnitDialogButton(title: L.s("הורד והמשך")) { session.acceptAndStart(model) }])
    }

    static var srtTypes: [UTType] {
        var t: [UTType] = [.plainText, .text]
        if let s = UTType(filenameExtension: "srt") { t.insert(s, at: 0) }
        return t
    }

    static func readFile(_ url: URL, model: EditorModel, session: SubsSession) {
        let scoped = url.startAccessingSecurityScopedResource()
        defer { if scoped { url.stopAccessingSecurityScopedResource() } }
        guard let data = try? Data(contentsOf: url) else {
            session.importError = L.s("לא נמצאו כתוביות בקובץ")
            return
        }
        let text = String(data: data, encoding: .utf8) ?? String(data: data, encoding: .utf16) ?? String(decoding: data, as: UTF8.self)
        session.readSrt(model, text: text)
    }

    private var consentText: String {
        guard let v = session.consentFor, let f = store.file(of: v) else { return "" }
        var parts: [String] = []
        if let t = f.title { parts.append(t) }
        if let l = f.licence { parts.append(l) }
        if let c = f.copyright { parts.append(c) }
        parts.append(SubsFormat.megabytes(f.size))
        return parts.joined(separator: "\n")
    }

    // MARK: before subtitles

    private var createCard: some View {
        PanelCard {
            Text(L.s("כתוביות")).font(.allo(16, .semibold, relativeTo: .headline))
            if session.isRunning {
                runningBlock
            } else {
                Text(L.s("שפת הדיבור")).font(.allo(13)).foregroundColor(Pal.muted)
                FlowChips {
                    ForEach(Array(SubsLang.speech.indices), id: \.self) { i in
                        let item = SubsLang.speech[i]
                        SubsChip(title: L.s(item.label), on: session.lang == item.code, identifier: "subs-lang-\(item.code)") {
                            session.lang = item.code
                        }
                    }
                }
                qualityBlock
                if !subs.bleeped.isEmpty {
                    Text(subs.bleeped.count == 1
                         ? L.s("מילה אחת מצופצפת. בכתוביות חדשות יצופצפו המילים שבאותו זמן.")
                         : L.s("%d מילים מצופצפות. בכתוביות חדשות יצופצפו המילים שבאותו זמן.", subs.bleeped.count))
                        .font(.allo(13))
                }
                if case .failed(let why) = session.stage {
                    Text(L.s("משהו השתבש") + ": " + why)
                        .font(.allo(13))
                        .foregroundColor(Pal.danger)
                        .accessibilityIdentifier("subs-error")
                }
                Button(action: { session.start(model) }) {
                    Text(session.resumable ? L.s("המשך יצירת כתוביות") : L.s("צור כתוביות"))
                        .frame(maxWidth: .infinity)
                }
                .buttonStyle(PrimaryButtonStyle())
                .accessibilityIdentifier("subs-create")
                Button(action: { session.importing = true }) {
                    Text(L.s("או ייבא קובץ SRT")).frame(maxWidth: .infinity)
                }
                .buttonStyle(SoftButtonStyle())
                .accessibilityIdentifier("subs-import-srt")
                if let e = session.importError {
                    Text(e).font(.allo(13)).foregroundColor(Pal.danger).accessibilityIdentifier("subs-import-error")
                }
                importConfirm
                Text(L.s("הזיהוי רץ במכשיר, בלי לשלוח את הסרטון לשום מקום."))
                    .font(.allo(12))
                    .foregroundColor(Pal.muted)
            }
        }
    }

    private var runningBlock: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 10) {
                Text(session.stageText).font(.allo(14, .medium)).frame(maxWidth: .infinity, alignment: .leading)
                if session.stage == .running || session.progress > 0 {
                    Text("\(min(99, Int((session.progress * 100).rounded())))%")
                        .font(.allo(14, .semibold)).monospacedDigit()
                        .environment(\.layoutDirection, .leftToRight)
                }
                Button(L.s("ביטול")) { session.cancel() }
                    .buttonStyle(SoftButtonStyle())
                    .accessibilityIdentifier("subs-cancel")
            }
            OnitProgressBar(value: session.progress)
            if session.stage == .running {
                Text(BackgroundWork.isAsked
                     ? L.s("אפשר להמשיך לערוך, וגם לצאת מהאפליקציה: הזיהוי ממשיך ברקע. אם iOS עוצרת אותו, אפשר להמשיך אותו כשחוזרים.")
                     : L.s("אפשר להמשיך לערוך. הזיהוי רץ ברקע על המכשיר. השאר את האפליקציה פתוחה עד שהוא מסתיים."))
                    .font(.allo(12)).foregroundColor(Pal.muted)
            }
        }
        .accessibilityIdentifier("subs-running")
    }

    // MARK: quality

    private var qualityBlock: some View {
        let family = session.family
        let tiers = SubsVariant.tiers(of: family)
        return VStack(alignment: .leading, spacing: 8) {
            Text(L.s("איכות הזיהוי")).font(.allo(13)).foregroundColor(Pal.muted)
            Text(family.title).font(.allo(14, .semibold))
            FlowChips {
                ForEach(tiers, id: \.self) { tier in
                    if let v = SubsVariant.of(family, tier) {
                        SubsChip(title: tier.title, on: session.tier(of: family) == tier, identifier: "subs-tier-\(tier.rawValue)") {
                            if session.canHold(v) { session.setTier(tier, of: family) }
                        }
                        .opacity(session.canHold(v) ? 1 : 0.4)
                    }
                }
            }
            if let v = session.variant { modelStatus(v) }
        }
    }

    @ViewBuilder
    private func modelStatus(_ v: SubsVariant) -> some View {
        if store.isReady(v) {
            HStack {
                Text(L.s("המודל במכשיר") + " · " + SubsFormat.megabytes(store.expectedSize(v)))
                    .font(.allo(12)).foregroundColor(Pal.muted)
                Spacer()
                Button(L.s("מחק מודל")) { store.delete(v) }
                    .buttonStyle(OnitTextButtonStyle()).accessibilityIdentifier("subs-model-delete")
            }
        } else if let p = store.progress[v.packID] {
            VStack(alignment: .leading, spacing: 4) {
                OnitProgressBar(value: p)
                HStack {
                    Text(L.s("מוריד את המודל…")).font(.allo(12)).foregroundColor(Pal.muted)
                    Spacer()
                    Button(L.s("ביטול")) { store.cancel(v) }.buttonStyle(OnitTextButtonStyle()).accessibilityIdentifier("subs-model-cancel")
                }
            }
        } else {
            VStack(alignment: .leading, spacing: 4) {
                Text(L.s("המודל יורד פעם אחת: %@", SubsFormat.megabytes(store.expectedSize(v))))
                    .font(.allo(12)).foregroundColor(Pal.muted)
                if let why = store.failed[v.packID] {
                    Text(why).font(.allo(12)).foregroundColor(Pal.danger)
                }
            }
        }
    }

    // MARK: with subtitles

    private var madeCard: some View {
        PanelCard {
            Text(L.s("כתוביות")).font(.allo(16, .semibold, relativeTo: .headline))
            Text(L.s("%d כתוביות", subs.cues.count)).font(.allo(14))
            Button(action: { session.importing = true }) {
                Text(L.s("ייבוא קובץ SRT")).frame(maxWidth: .infinity)
            }
            .buttonStyle(SoftButtonStyle())
            .accessibilityIdentifier("subs-import-srt")
            if let e = session.importError {
                Text(e).font(.allo(13)).foregroundColor(Pal.danger).accessibilityIdentifier("subs-import-error")
            }
            importConfirm
            Button(action: { session.apply(model, L.s("מחק כתוביות")) { SubsOps.deleteAllCues(&$0) } }) {
                Text(L.s("מחק כתוביות")).frame(maxWidth: .infinity)
            }
            .buttonStyle(SoftButtonStyle())
            .accessibilityIdentifier("subs-delete-all")
        }
    }

    @ViewBuilder
    private var importConfirm: some View {
        if let list = session.pendingImport {
            VStack(alignment: .leading, spacing: 8) {
                Text(L.s("להחליף את הכתוביות?")).font(.allo(14, .semibold))
                Text(subs.bleeped.count > 0
                     ? L.s("הכתוביות הקיימות יוחלפו בקובץ, והצפצופים (%d) יוסרו. אפשר לבטל את הפעולה.", subs.bleeped.count)
                     : L.s("הכתוביות הקיימות יוחלפו בקובץ. אפשר לבטל את הפעולה."))
                    .font(.allo(13))
                FlowChips {
                    Button(L.s("החלף")) { session.applyImport(model, list) }
                        .buttonStyle(PrimaryButtonStyle())
                        .accessibilityIdentifier("subs-import-yes")
                    Button(L.s("השאר את הקיימות")) { session.pendingImport = nil }
                        .buttonStyle(SoftButtonStyle())
                        .accessibilityIdentifier("subs-import-no")
                }
            }
            .padding(10)
            .background(Pal.surface2, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier("subs-import-confirm")
        }
    }
}
