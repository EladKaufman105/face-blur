// The Subtitles panel (Android `SubtitlesPanel`, in its order): what there is, the SRT import, the edit rows, the model
// (which one, the spoken language, accuracy and speed with the estimate, its download), the translation, the offer of the
// Hebrew model, the warning before a long run, "Create subtitles" and what the export does with them.
import SwiftUI
import UniformTypeIdentifiers

struct SubsMakeView: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var session: SubsSession
    @ObservedObject var store = SubsModelStore.shared
    @EnvironmentObject private var projects: ProjectStore
    @AppStorage("subs.translateOnCreate") private var translateOnCreate = false
    @AppStorage("subs.hebrewOfferUntil") private var hebrewOfferUntil = 0.0
    @State private var createOpen = false
    @State private var speakersOpen = false
    /// "Use the Hebrew model" was tapped: it is chosen as soon as it is there.
    @State private var hebrewWish = false
    @State private var longWarn: SubsLongVideo.Verdict?

    private var subs: SubsEdit { model.edit.subsValue }
    @ObservedObject private var speakers: SubsSpeakJob
    @AppStorage("subs.fasterOfferUntil") private var fasterOfferUntil = 0.0

    init(model: EditorModel, session: SubsSession) {
        self.model = model
        self.session = session
        _speakers = ObservedObject(wrappedValue: SubsSpeakJobs.shared.job(for: model.projectID))
    }

    private var busy: Bool { session.isRunning }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(subs.cues.isEmpty
                 ? L.s("עדיין אין כתוביות. המערכת תזהה את הדיבור, הכול במכשיר.")
                 : L.s("יש %d כתוביות. הקש על כתובית בסרטון או בציר הזמן כדי לערוך.", subs.cues.count))
                .font(.allo(14))
                .foregroundColor(Pal.muted)
            // (The progress and "Cancel" are on the task's card under the video, as Android.)
            if session.stage == .running || speakers.running {
                Text(L.s("ההתקדמות מוצגת מתחת לסרטון"))
                    .font(.allo(13)).foregroundColor(Pal.muted)
                    .accessibilityIdentifier("subs-running")
            }
            if session.stage == .downloading, let v = session.downloadingVariant {
                SubsModelStatus(variant: v, tasks: model.tasks)
            }
            if !busy {
                if case .failed(let why) = session.stage {
                    Text(why).font(.allo(13)).foregroundColor(Pal.danger).accessibilityIdentifier("subs-error")
                }
                if session.resumable { resumeCard }
                Button(L.s("ייבוא קובץ SRT")) { session.importing = true }
                    .buttonStyle(SoftButtonStyle())
                    .accessibilityIdentifier("subs-import-srt")
                if let e = session.importError {
                    Text(e).font(.allo(13)).foregroundColor(Pal.danger).accessibilityIdentifier("subs-import-error")
                }
                importConfirm
            }
            // Bleeped words with no lines left to show them: their settings stay reachable.
            if subs.cues.isEmpty && !subs.bleeped.isEmpty { SubsBleepFold(model: model, session: session) }
            if !subs.cues.isEmpty {
                section(L.s("עריכה"))
                editRows
                section(L.s("יצירה מחדש"))
                if !createOpen {
                    SubsActionRow(glyph: .subtitles, title: L.s("צור כתוביות מחדש"),
                                  detail: L.s("מזהה את הדיבור שוב ומחליף את הכתוביות"), enabled: !busy,
                                  identifier: "subs-recreate") { createOpen = true }
                }
            }
            if (subs.cues.isEmpty || createOpen) && !busy { createBlock }
            if subs.cues.isEmpty {
                SubsActionRow(glyph: .add, title: L.s("או כתוב כתוביות בעצמך"), detail: L.s("כתובית ריקה במיקום הנוכחי"),
                              enabled: !busy, identifier: "subs-add-own") { addHere() }
            }
            section(L.s("בייצוא"))
            SubsExportOptions(model: model, burn: burn)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .onAppear { store.refresh() }
        // A model deleted or downloaded changes what can be continued.
        .onChange(of: store.ready) { _, _ in session.refreshResumable() }
        .onChange(of: store.progress.isEmpty) { _ in
            if hebrewWish && SubsVariant.all.contains(where: { $0.family == .hebrew && store.isReady($0) }) {
                hebrewWish = false
                if session.hebrewSpeech { session.pickFamily(.hebrew) }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("subs-make")
        .onitDialog(L.s("מודל זיהוי דיבור"), isPresented: Binding(get: { session.consentFor != nil }, set: { if !$0 { session.consentFor = nil } }),
                    message: consentText,
                    buttons: [OnitDialogButton(title: L.s("ביטול"), role: .cancel) { session.consentFor = nil },
                              OnitDialogButton(title: L.s("הורד והמשך")) { accept() }])
    }

    private var burn: Binding<Bool> {
        Binding(get: { projects.project(model.projectID)?.export.burnSubs ?? true },
                set: { v in projects.update(model.projectID, bumpModified: false) { $0.export.burnSubs = v } })
    }

    private func section(_ title: String) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Divider()
            Text(title).font(.allo(14, .semibold)).foregroundColor(Pal.primary)
        }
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

    // MARK: a run that stopped

    private var resumeCard: some View {
        PanelCard {
            Text(L.s("יצירת הכתוביות הופסקה ב-%d%%", session.resumePercent)).font(.allo(15, .semibold))
            Text(L.s("אפשר להמשיך מאיפה שעצרנו. מה שכבר זוהה נשמר ולא יזוהה שוב.")).font(.allo(13)).foregroundColor(Pal.muted)
            HStack(spacing: 8) {
                Button(L.s("המשך")) { session.resume(model) }
                    .buttonStyle(SoftButtonStyle())
                    .accessibilityIdentifier("subs-resume")
                Button(L.s("התחל מחדש")) { session.discardResume() }
                    .buttonStyle(OnitTextButtonStyle())
                    .accessibilityIdentifier("subs-resume-restart")
            }
        }
    }

    // MARK: with subtitles

    @ViewBuilder
    private var editRows: some View {
        SubsSplitControls(model: model, session: session)
        SubsActionRow(glyph: .listLines, title: L.s("כל הכתוביות"), detail: L.s("לתקן את הטקסט של כולן ברשימה אחת"),
                      identifier: "subs-all") { model.setTab(.list, for: .subs) }
        SubsActionRow(glyph: .textFormat, title: L.s("עיצוב"), detail: L.s("סגנון, גופן, צבע ואפקטים"),
                      identifier: "subs-design") { model.setTab(.style, for: .subs) }
        ExportDoneSrt(edit: model.edit, projectID: model.projectID, model: model)
        SubsTranslateCard(model: model, session: session)
        SubsActionRow(glyph: .add, title: L.s("הוסף כתובית"), detail: L.s("במיקום הנוכחי בסרטון"), enabled: !busy,
                      identifier: "subs-add-here") { addHere() }
        SubsActionRow(glyph: .person, title: L.s("זיהוי דוברים"), detail: L.s("כל דובר בצבע משלו, גם ברשימת הכתוביות"),
                      enabled: !busy, identifier: "subs-speakers-row") { speakersOpen.toggle() }
        if speakersOpen { SubsSpeakCard(model: model, session: session) }
    }

    /// Android `addCueHere`: a new line at the playhead, opened in its dialog.
    private func addHere() {
        var id: Int?
        let ok = session.tryApply(model, L.s("הוסף כתובית כאן")) { s in
            id = SubsOps.add(&s, at: model.sourceTime)
            return id != nil
        }
        guard ok else {
            model.notice = L.s("אין כאן מקום לכתובית חדשה. אפשר לפצל כתובית קיימת.")
            return
        }
        session.openCueID = id
        session.editorCueID = id
    }

    // MARK: create

    @ViewBuilder
    private var createBlock: some View {
        let family = session.family
        VStack(alignment: .leading, spacing: 8) {
            caption(L.s("מודל זיהוי דיבור"))
            ForEach(SubsModelFamily.allCases, id: \.self) { f in
                let v = SubsVariant.of(f, session.tier(of: f))
                SubsOptionRow(title: f == .hebrew ? L.s("עברית (ivrit.ai)") : L.s("רב-לשוני"),
                              trailing: v.map { sizeOrThere($0) } ?? "",
                              detail: f == .hebrew ? L.s("מותאם לעברית ומבין גם אנגלית.")
                                : L.s("מזהה כל שפה לבד, או לפי הבחירה: עברית, ערבית, אנגלית ופרסית. פחות מדויק בעברית."),
                              on: family == f, identifier: "subs-model-\(f.rawValue)") { session.pickFamily(f) }
            }
            if family == .multilingual {
                caption(L.s("שפת הדיבור"))
                FlowChips {
                    ForEach(Array(SubsLang.speech.indices), id: \.self) { i in
                        let item = SubsLang.speech[i]
                        SubsChip(title: L.s(item.label), on: session.lang == item.code, identifier: "subs-lang-\(item.code)") {
                            session.pickedNow = .multilingual
                            session.lang = item.code
                        }
                    }
                }
            }
            tierBlock(family)
            if let v = session.variant { SubsModelStatus(variant: v, tasks: model.tasks, consent: { session.consentFor = $0 }) }
        }
        Toggle(isOn: $translateOnCreate) {
            VStack(alignment: .leading, spacing: 2) {
                Text(L.s("הוסף תרגום")).font(.allo(15, .semibold))
                Text(L.s("עברית, אנגלית, ערבית ופרסית, במכשיר")).font(.allo(13)).foregroundColor(Pal.muted)
            }
        }
        .toggleStyle(OnitSwitchStyle())
        .disabled(!SubsTranslateJob.platformSupported)
        .accessibilityIdentifier("subs-translate-on-create")
        if !SubsTranslateJob.platformSupported {
            Text(L.s("תרגום זמין מ-iOS 18")).font(.allo(12)).foregroundColor(Pal.muted)
        } else if translateOnCreate {
            SubsTranslateToPicker(job: SubsTranslateJobs.shared.job(for: model.projectID), from: nil)
        }
        if !busy {
            hebrewOffer
            fasterOffer
        }
        if !subs.bleeped.isEmpty {
            Text(subs.bleeped.count == 1
                 ? L.s("מילה אחת מצופצפת. בכתוביות חדשות יצופצפו המילים שבאותו זמן.")
                 : L.s("%d מילים מצופצפות. בכתוביות חדשות יצופצפו המילים שבאותו זמן.", subs.bleeped.count))
                .font(.allo(13))
        }
        if let w = longWarn, case .warn(let audio, let estimate) = w {
            longCard(audio: audio, estimate: estimate)
        }
        Button {
            create(ask: true)
        } label: {
            Text(subs.cues.isEmpty ? L.s("צור כתוביות") : L.s("צור כתוביות מחדש")).frame(maxWidth: .infinity)
        }
        .buttonStyle(PrimaryButtonStyle())
        .disabled(!canCreate)
        .opacity(canCreate ? 1 : 0.4)
        .accessibilityIdentifier("subs-create")
    }

    /// The model is on the phone (or a test gives the recognition); else the download above comes first.
    private var canCreate: Bool {
        if session.recognition != nil || !SubsRecognizerFactory.isAvailable { return true }
        return session.variant.map { store.isReady($0) } ?? false
    }

    private func create(ask: Bool) {
        if ask, let v = session.variant {
            let verdict = SubsLongVideo.check(audioSec: Int(model.sourceDuration), speed: SubsLongVideo.speed(v))
            if case .warn = verdict {
                longWarn = verdict
                return
            }
        }
        longWarn = nil
        createOpen = false
        session.start(model)
    }

    private func longCard(audio: Int, estimate: Int) -> some View {
        PanelCard {
            Text(L.s("הסרטון באורך %@. היצירה תיקח כ-%@.", SubsLongVideo.durText(audio),
                     SubsLongVideo.durText(SubsLongVideo.minutes(estimate) * 60)))
                .font(.allo(15, .semibold))
            Text(BackgroundWork.isAsked
                 ? L.s("אפשר להמשיך לערוך, וגם לצאת מהאפליקציה: הזיהוי ממשיך ברקע. אם iOS עוצרת אותו, אפשר להמשיך אותו כשחוזרים.")
                 : L.s("אפשר להמשיך לערוך. הזיהוי רץ ברקע על המכשיר. השאר את האפליקציה פתוחה עד שהוא מסתיים."))
                .font(.allo(13)).foregroundColor(Pal.muted)
            HStack(spacing: 8) {
                Button(L.s("המשך")) { create(ask: false) }
                    .buttonStyle(SoftButtonStyle())
                    .accessibilityIdentifier("subs-long-continue")
                Button(L.s("לא עכשיו")) { longWarn = nil }
                    .buttonStyle(OnitTextButtonStyle())
                    .accessibilityIdentifier("subs-long-cancel")
            }
        }
        .accessibilityIdentifier("subs-long-warn")
    }

    @ViewBuilder
    private var hebrewOffer: some View {
        if let v = SubsVariant.of(.hebrew, session.tier(of: .hebrew)),
           SubsHebrewOffer.shouldShow(hebrewSpeech: session.hebrewSpeech,
                                      hebrewReady: SubsVariant.all.contains { $0.family == .hebrew && store.isReady($0) },
                                      hebrewSelected: session.family == .hebrew, inProgress: hebrewWish,
                                      snoozedUntil: hebrewOfferUntil, now: Date().timeIntervalSince1970) {
            PanelCard {
                Text(L.s("מודל העברית מדויק הרבה יותר בעברית")).font(.allo(15, .semibold))
                if hebrewWish {
                    SubsModelStatus(variant: v, tasks: model.tasks, consent: { session.consentFor = $0 })
                    Text(L.s("אפשר ליצור כתוביות כבר עכשיו עם המודל הרב-לשוני. כשההורדה תסתיים, מודל העברית ישמש בעברית."))
                        .font(.allo(13)).foregroundColor(Pal.muted)
                } else {
                    Text(L.s("לכתוביות בעברית מומלץ מודל העברית של ivrit.ai. הוא מדויק הרבה יותר מהמודל הרב-לשוני.")).font(.allo(13))
                    Text(L.s("הורדה חד-פעמית של %@. מומלץ להוריד ב-Wi-Fi. המודל נשמר במכשיר ורץ בלי חיבור לאינטרנט.",
                             "\u{2066}" + SubsFormat.megabytes(store.expectedSize(v)) + "\u{2069}"))
                        .font(.allo(13)).foregroundColor(Pal.muted)
                    HStack(spacing: 8) {
                        Button(L.s("השתמש במודל העברית")) {
                            hebrewWish = true
                            fetch(v)
                        }
                        .buttonStyle(SoftButtonStyle())
                        .accessibilityIdentifier("subs-hebrew-use")
                        Button(L.s("לא עכשיו")) {
                            hebrewOfferUntil = Date().timeIntervalSince1970 + Double(SubsHebrewOffer.snoozeDays) * 86_400
                        }
                        .buttonStyle(OnitTextButtonStyle())
                        .accessibilityIdentifier("subs-hebrew-later")
                    }
                }
            }
            .accessibilityIdentifier("subs-hebrew-offer")
        }
    }

    private func caption(_ text: String) -> some View {
        Text(text).font(.allo(13)).foregroundColor(Pal.muted)
    }

    private func sizeOrThere(_ v: SubsVariant) -> String {
        store.isReady(v) ? L.s("במכשיר") : "\u{2066}" + SubsFormat.megabytes(store.expectedSize(v)) + "\u{2069}"
    }

    /// Accuracy and speed: the tiers this phone can hold, and how long this video would take.
    @ViewBuilder
    private func tierBlock(_ family: SubsModelFamily) -> some View {
        let offered = SubsVariant.tiers(of: family).compactMap { SubsVariant.of(family, $0) }.filter { session.canHold($0) }
        if (offered.count > 1 || family == .hebrew), let v = session.variant {
            caption(L.s("דיוק ומהירות"))
            ForEach(offered) { o in
                SubsOptionRow(title: o.tier.title, trailing: sizeOrThere(o), detail: nil, on: o.tier == v.tier,
                              identifier: "subs-tier-\(o.tier.rawValue)") { session.setTier(o.tier, of: family) }
            }
            let estimate = SubsLongVideo.minutes(SubsLongVideo.estimateSec(audioSec: Int(model.sourceDuration), speed: SubsLongVideo.speed(v)))
            Text(L.s("%@ · כ-%d דק׳ לסרטון הזה%@", "\u{2066}" + SubsFormat.megabytes(store.expectedSize(v)) + "\u{2069}", estimate,
                     SubsLongVideo.learnedSpeed(v) == nil ? L.s(" (הערכה)") : ""))
                .font(.allo(13)).foregroundColor(Pal.muted)
                .accessibilityIdentifier("subs-estimate")
            if family == .hebrew {
                Text(L.s("מודל מהיר יותר לעברית עדיין לא זמין")).font(.allo(13)).foregroundColor(Pal.muted)
            }
        }
    }

    // MARK: the faster model

    /// Android `FasterModelOfferCard`: the default is the more accurate file but only another one is on the phone. It runs
    /// now; the faster one is offered, "Not now" hides the offer for two weeks.
    @ViewBuilder
    private var fasterOffer: some View {
        if session.family == .hebrew, let v = session.pick(of: .hebrew).offerFaster {
            let live = store.progress[v.packID] != nil || store.waiting[v.packID] != nil || store.question == v
            let failed = store.failed[v.packID] != nil
            if live || failed || fasterOfferUntil <= Date().timeIntervalSince1970 {
                PanelCard {
                    Text(L.s("יש מודל עברית מהיר ומדויק יותר")).font(.allo(15, .semibold))
                    if live || failed {
                        SubsModelStatus(variant: v, tasks: model.tasks, consent: { session.consentFor = $0 })
                        Text(failed ? L.s("ממשיכים עם המודל שכבר במכשיר.")
                             : L.s("אפשר ליצור כתוביות כבר עכשיו עם המודל שכבר במכשיר. כשההורדה תסתיים, המודל המהיר ישמש."))
                            .font(.allo(13)).foregroundColor(Pal.muted)
                        if failed {
                            Button(L.s("לא עכשיו")) { snoozeFaster() }.buttonStyle(OnitTextButtonStyle())
                        }
                    } else {
                        Text(L.s("מהיר ומדויק יותר, %@. הורדה חד-פעמית, מומלץ ב-Wi-Fi. אפשר גם להמשיך עכשיו עם המודל שכבר במכשיר.",
                                 "\u{2066}" + SubsFormat.megabytes(store.expectedSize(v)) + "\u{2069}"))
                            .font(.allo(13))
                        HStack(spacing: 8) {
                            Button(L.s("הורד את המודל המהיר")) { fetch(v) }
                                .buttonStyle(SoftButtonStyle())
                                .accessibilityIdentifier("subs-faster-use")
                            Button(L.s("לא עכשיו")) { snoozeFaster() }
                                .buttonStyle(OnitTextButtonStyle())
                                .accessibilityIdentifier("subs-faster-later")
                        }
                    }
                }
                .accessibilityIdentifier("subs-faster-offer")
            }
        }
    }

    private func snoozeFaster() {
        fasterOfferUntil = Date().timeIntervalSince1970 + Double(SubsHebrewOffer.snoozeDays) * 86_400
        if let v = session.pick(of: .hebrew).offerFaster { store.dismissFailure(v) }
    }

    // MARK: the model

    /// The download, asking about the model's terms first.
    private func fetch(_ v: SubsVariant) {
        if store.pendingAcceptance(v) != nil {
            session.consentFor = v
            return
        }
        store.download(v, tasks: model.tasks)
    }

    private func accept() {
        guard let v = session.consentFor else { return }
        store.accept(v)
        session.consentFor = nil
        store.download(v, tasks: model.tasks)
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

/// A tappable row: icon, title and a line about it, and a chevron (Android `ActionRow`).
struct SubsActionRow: View {
    let glyph: OnitGlyph
    let title: String
    let detail: String
    var enabled = true
    let identifier: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 14) {
                OnitIcon(glyph, size: 20)
                    .frame(width: 40, height: 40)
                    .background(Pal.surface3, in: Circle())
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).font(.allo(15, .semibold))
                    Text(detail).font(.allo(13)).foregroundColor(Pal.muted).multilineTextAlignment(.leading)
                }
                Spacer(minLength: 0)
                OnitIcon(.keyboardArrowRight).foregroundColor(Pal.muted)
            }
            .padding(.vertical, 6)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
        .opacity(enabled ? 1 : 0.4)
        .accessibilityIdentifier(identifier)
    }
}

/// One choice of a list: a ring, its name, its size and a line about it (Android `OptionRows`).
struct SubsOptionRow: View {
    let title: String
    let trailing: String
    let detail: String?
    let on: Bool
    let identifier: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(alignment: .top, spacing: 10) {
                Circle()
                    .strokeBorder(on ? Pal.primary : Pal.outline, lineWidth: on ? 6 : 2)
                    .frame(width: 20, height: 20)
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 2) {
                    HStack {
                        Text(title).font(.allo(15, .semibold))
                        Spacer(minLength: 8)
                        Text(trailing).font(.allo(13)).foregroundColor(Pal.muted)
                    }
                    if let d = detail {
                        Text(d).font(.allo(13)).foregroundColor(Pal.muted).multilineTextAlignment(.leading)
                    }
                }
            }
            .padding(12)
            .frame(maxWidth: .infinity, alignment: .leading)
            .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous)
                .strokeBorder(on ? Pal.primary : Pal.outlineSoft, lineWidth: 1))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(on ? [.isSelected] : [])
        .accessibilityIdentifier(identifier)
    }
}
