// Settings > Models and the first-launch sheet "ONIT's models" (A/ui/ModelsUi.kt). The face, selfie, people, speakers and
// same-person models come inside the iPhone app; the speech models are downloaded, deleted and listed here. Translation
// is Apple's own: iOS keeps and removes its languages, the row here downloads them. The words are the Android app's.
import SwiftUI

/// "Unify the same person's faces automatically" (Android `identityWanted`, on unless turned off).
enum FacesIdentity {
    static let key = "onit.identity"
    static var wanted: Bool { UserDefaults.standard.object(forKey: key) as? Bool ?? true }
}

enum ModelsText {
    /// "19.2 MB", "574 MB", "1.15 GB" (left to right in Hebrew too).
    static func size(_ bytes: Int64) -> String {
        let mb = Double(bytes) / 1e6
        var s: String
        if mb >= 1000 {
            s = String(format: "%.2f GB", mb / 1000)
        } else if mb >= 100 {
            s = "\(Int(mb.rounded())) MB"
        } else {
            s = String(format: "%.1f MB", mb).replacingOccurrences(of: ".0 MB", with: " MB")
        }
        return "\u{2066}" + s + "\u{2069}"
    }

    static func name(_ v: SubsVariant) -> String {
        switch (v.family, v.tier) {
        case (.hebrew, .accurate): return L.s("כתוביות בעברית, מדויק יותר")
        case (.hebrew, _): return L.s("כתוביות בעברית")
        case (.multilingual, .accurate): return L.s("כתוביות בכל שפה, מדויק יותר")
        case (.multilingual, .fast): return L.s("כתוביות בכל שפה, מהיר יותר")
        case (.multilingual, _): return L.s("כתוביות בכל שפה")
        }
    }

    static func desc(_ v: SubsVariant) -> String {
        switch (v.family, v.tier) {
        case (.hebrew, .accurate): return L.s("Whisper של ivrit.ai בדיוק גבוה יותר: קובץ גדול יותר, מהיר יותר ברוב הטלפונים החדשים")
        case (.hebrew, _): return L.s("Whisper של ivrit.ai, כותב גם דיבור באנגלית")
        case (.multilingual, .accurate): return L.s("Whisper רב-לשוני בדיוק גבוה יותר: קובץ גדול יותר, קרוב יותר למודל המקורי")
        case (.multilingual, .fast): return L.s("Whisper קטן רב-לשוני: מהיר וקטן, פחות מדויק")
        case (.multilingual, _): return L.s("Whisper רב-לשוני")
        }
    }

    static func enables(_ v: SubsVariant) -> String {
        if v.tier == .accurate { return L.s("מאפשר: תמלול מדויק יותר") }
        if v.tier == .fast { return L.s("מאפשר: תמלול מהיר יותר") }
        return v.family == .hebrew ? L.s("מאפשר: תמלול על המכשיר") : L.s("מאפשר: תמלול בשפות נוספות")
    }

    static func ruleLine(_ rule: SubsNetworkRule) -> String {
        if rule.wifiOnly { return L.s("כל הורדה מחכה ל-Wi-Fi.") }
        if rule.askOverMb == 0 { return L.s("בסלולרי: שואל לפני כל הורדה.") }
        return L.s("בסלולרי: מוריד עד %@ בלי לשאול, ושואל לפני קובץ גדול יותר.", "\u{2066}\(rule.askOverMb) MB\u{2069}")
    }
}

/// "Download all" is one decision for the whole set, on the total size (A/models/ModelDownloads.kt `request`).
enum ModelBatch {
    static func decide(_ rule: SubsNetworkRule, _ net: SubsNet, bytes: [Int64]) -> SubsNetDecision {
        SubsNetPolicy.decide(rule, net, bytes: bytes.reduce(0, +), mobileOk: false, asking: true)
    }

    static func bytesLeft(_ v: SubsVariant, _ store: SubsModelStore) -> Int64 {
        max(0, store.expectedSize(v) - store.partialBytes(v))
    }

    /// Starts the set. Returns the set when the person has to be asked first (nothing was started then).
    static func request(_ list: [SubsVariant], store: SubsModelStore) -> [SubsVariant] {
        if list.isEmpty { return [] }
        if decide(SubsNetworkRule.load(), SubsNetMonitor.shared.net, bytes: list.map { bytesLeft($0, store) }) == .ask {
            return list
        }
        list.forEach { store.download($0) }
        return []
    }

    static func answer(_ list: [SubsVariant], mobile: Bool, store: SubsModelStore) {
        for v in list {
            if mobile {
                store.download(v, mobileOk: true)
            } else {
                // "Wait for Wi-Fi", also for a file that alone would be under the asking size.
                store.question = v
                store.answer(mobile: false)
            }
        }
    }
}

private extension View {
    /// The one question for a set of downloads.
    func modelBatchQuestion(_ asking: Binding<[SubsVariant]>, store: SubsModelStore) -> some View {
        let list = asking.wrappedValue
        return onitDialog(L.s("להוריד בחבילת הגלישה?"),
                          isPresented: Binding(get: { !asking.wrappedValue.isEmpty }, set: { if !$0 { asking.wrappedValue = [] } }),
                          message: L.s("ההורדה היא %@. ברשת סלולרית זה עלול לעלות כסף.",
                                       ModelsText.size(list.reduce(0) { $0 + ModelBatch.bytesLeft($1, store) })),
                          buttons: [OnitDialogButton(title: L.s("חכה ל-Wi-Fi"), role: .cancel) {
                                        ModelBatch.answer(list, mobile: false, store: store)
                                        asking.wrappedValue = []
                                    },
                                    OnitDialogButton(title: L.s("הורד עכשיו")) {
                                        ModelBatch.answer(list, mobile: true, store: store)
                                        asking.wrappedValue = []
                                    }])
    }
}

/// Translation's languages, kept by iOS: listed with the models (A `TranslationRow`).
private struct TranslationModelRow: View {
    private enum Status: Equatable { case checking, unsupported, missing, downloading, ready, failed }
    @State private var state = Status.checking

    var body: some View {
        HStack(alignment: .top, spacing: 12) {
            OnitIcon(.translate, size: 22)
                .foregroundColor(Pal.primary)
                .frame(width: 40, height: 40)
                .background(Pal.primary.opacity(0.14), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            VStack(alignment: .leading, spacing: 4) {
                Text(L.s("תרגום עברית ↔ אנגלית")).font(.allo(14, .semibold))
                Text(L.s("מאפשר: כתוביות בשתי השפות")).font(.allo(12)).foregroundColor(Pal.muted)
                if state == .unsupported {
                    Text(SubsTranslateJob.platformSupported ? L.s("אין תרגום בין השפות האלה באייפון.") : L.s("תרגום זמין מ-iOS 18"))
                        .font(.allo(11)).foregroundColor(Pal.muted)
                }
                if state == .downloading { OnitSpinner() }
                if state == .missing || state == .failed {
                    Button { download() } label: { Label(L.s("הורד"), onit: .download) }
                        .buttonStyle(SoftButtonStyle())
                        .accessibilityIdentifier("settings-model-download-translation")
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            switch state {
            case .ready: ModelChip(text: L.s("במכשיר"), ready: true, color: Pal.primarySoft)
            case .downloading: ModelChip(text: L.s("מוריד…"), color: Pal.primarySoft)
            case .failed: ModelChip(text: L.s("ההורדה נכשלה"), color: Pal.errorContainer)
            case .missing: ModelChip(text: L.s("לא הורד"))
            case .checking, .unsupported: EmptyView()
            }
        }
        .task { await refresh() }
    }

    @MainActor
    private func refresh() async {
        guard SubsTranslateJob.platformSupported else { state = .unsupported; return }
        let there = await SubsTranslatePlatform.status(from: "he", to: "en")
        let back = await SubsTranslatePlatform.status(from: "en", to: "he")
        guard state != .downloading else { return }
        if there == .installed && back == .installed {
            state = .ready
        } else if there == .unsupported || back == .unsupported {
            state = .unsupported
        } else {
            state = .missing
        }
    }

    /// Translating one word each way makes iOS fetch the two languages (it asks the person itself).
    private func download() {
        state = .downloading
        Task { @MainActor in
            do {
                _ = try await SubsTranslateCoordinator.shared.translate(["שלום"], from: "he", to: "en") { _, _ in }
                _ = try await SubsTranslateCoordinator.shared.translate(["Hello"], from: "en", to: "he") { _, _ in }
                state = .checking
                await refresh()
            } catch {
                state = .failed
            }
        }
    }
}

/// The models that are part of the app: name, what they make possible, the licence's file names.
private struct BundledPack: Identifiable {
    let id: String
    let glyph: OnitGlyph
    let name: String
    let enables: String
    let files: [String]
    /// The compiled Core ML models in the app, for the size.
    let compiled: [String]

    /// How much of the app these models take.
    var bytes: Int64 {
        compiled.reduce(Int64(0)) { sum, name in
            guard let root = Bundle.main.url(forResource: name, withExtension: "mlmodelc"),
                  let walk = FileManager.default.enumerator(at: root, includingPropertiesForKeys: [.fileSizeKey]) else { return sum }
            var total = sum
            for case let url as URL in walk {
                total += Int64((try? url.resourceValues(forKeys: [.fileSizeKey]))?.fileSize ?? 0)
            }
            return total
        }
    }

    static var all: [BundledPack] {
        var out = [
            BundledPack(id: "faces", glyph: .face, name: L.s("טשטוש פנים"), enables: L.s("מאפשר: טשטוש פנים, אצוות ותבניות עם טשטוש"),
                        files: ["retinaface_mv2.onnx", "face_detection_yunet_2023mar.onnx"],
                        compiled: ["FaceRetina", "FaceYuNet", "FaceYuNetFull"]),
            BundledPack(id: "selfie", glyph: .face, name: L.s("מצב סלפי"), enables: L.s("מאפשר: מצב זיהוי סלפי (אדם אחד קרוב למצלמה)"),
                        files: ["blaze_face_full_range.tflite"], compiled: ["FaceBlaze"]),
            BundledPack(id: "people", glyph: .person, name: L.s("הסרת רקע"), enables: L.s("מאפשר: להשאיר את האנשים ולהחליף את הרקע"),
                        files: ["human_segmentation_pphumanseg_2023mar.onnx"], compiled: ["PeopleSeg"]),
        ]
        if SubsSpeakCoreML.isAvailable {
            out.append(BundledPack(id: "speakers", glyph: .voice, name: L.s("זיהוי דוברים"), enables: L.s("מאפשר: צבע לכל דובר"),
                                   files: ["speaker-wespeaker-r34lm-fp16.onnx"], compiled: ["SpeakerEmbed"]))
        }
        out.append(BundledPack(id: "identity", glyph: .person, name: L.s("איחוד פנים של אותו אדם"),
                               enables: L.s("מאפשר: טשטוש אחד לכל אדם, גם כשהוא יוצא ונכנס לפריים"), files: ["face_recognition_sface_2021dec.onnx"],
                               compiled: ["FaceSFace"]))
        return out
    }
}

struct ModelChip: View {
    let text: String
    var ready = false
    var color: Color = Pal.surface3

    var body: some View {
        HStack(spacing: 4) {
            if ready { OnitIcon(.checkCircle, size: 14) }
            Text(text).font(.allo(11)).lineLimit(1)
        }
        .padding(.horizontal, 8)
        .padding(.vertical, 4)
        .background(color, in: Capsule())
        .fixedSize()
    }
}

/// The mobile-data rule: Wi-Fi only, or ask above a size.
struct NetworkRuleControl: View {
    @State private var rule = SubsNetworkRule.load()

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(L.s("הורדות ברשת סלולרית")).font(.allo(12, .medium)).foregroundColor(Pal.muted)
            OnitSegmented(items: [(true, L.s("רק Wi-Fi")), (false, L.s("גם בסלולרי"))], selected: rule.wifiOnly, identifier: "models-rule") {
                rule.wifiOnly = $0
                rule.save()
            }
            Text(ModelsText.ruleLine(rule)).font(.allo(12)).foregroundColor(Pal.muted)
            if !rule.wifiOnly {
                FlowChips {
                    ForEach(SubsNetworkRule.choicesMB, id: \.self) { mb in
                        OnitChip(title: "\u{2066}\(mb) MB\u{2069}", on: rule.askOverMb == mb, identifier: "models-ask-\(mb)") {
                            rule.askOverMb = mb
                            rule.save()
                        }
                    }
                }
            }
        }
    }
}

/// "Download on mobile data?", once at the top of the app.
struct ModelQuestionHost: View {
    @ObservedObject private var store = SubsModelStore.shared

    var body: some View {
        Color.clear
            .onitDialog(L.s("להוריד בחבילת הגלישה?"),
                        isPresented: Binding(get: { store.question != nil }, set: { if !$0 { store.question = nil } }),
                        message: L.s("ההורדה היא %@. ברשת סלולרית זה עלול לעלות כסף.",
                                     ModelsText.size(store.question.map { store.expectedSize($0) } ?? 0)),
                        buttons: [OnitDialogButton(title: L.s("חכה ל-Wi-Fi"), role: .cancel) { store.answer(mobile: false) },
                                  OnitDialogButton(title: L.s("הורד עכשיו")) { store.answer(mobile: true) }])
    }
}

/// The models on the device: how much they take, the download rule, and each one's download or removal.
struct ModelsSettingsContent: View {
    @ObservedObject private var store = SubsModelStore.shared
    @State private var consent: SubsVariant?
    @State private var deleting: SubsVariant?
    @State private var licences: [LicenceItem] = []
    @State private var licenceTitle: String?
    @State private var asking: [SubsVariant] = []
    @State private var bundledBytes: [String: Int64] = [:]
    @State private var offline = false
    @AppStorage(FacesIdentity.key) private var identity = true

    private var inApp: Int64 { bundledBytes.values.reduce(0, +) }
    private var used: Int64 { inApp + SubsVariant.all.filter { store.isReady($0) }.reduce(0) { $0 + store.expectedSize($1) } }
    private var all: Int64 { inApp + SubsVariant.all.reduce(0) { $0 + store.expectedSize($1) } }

    private func sizeLine(_ bytes: Int64, packID: String, usable: Bool) -> String {
        guard usable, let version = store.registry?.pack(packID)?.version else { return ModelsText.size(bytes) }
        return ModelsText.size(bytes) + " · " + L.s("גרסה %d", version)
    }
    private var missing: [SubsVariant] {
        SubsVariant.all.filter {
            !store.isReady($0) && !store.isDownloading($0)
                && SubsTierRules.canHold($0, totalRAM: SubsTierRules.totalRAM, freeBytes: SubsTierRules.freeBytes, installed: false)
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            VStack(alignment: .leading, spacing: 8) {
                HStack {
                    Text(L.s("בשימוש: %@", ModelsText.size(used))).font(.allo(14, .semibold))
                    Spacer()
                    Text(L.s("פנוי במכשיר: %@", ModelsText.size(SubsTierRules.freeBytes))).font(.allo(12)).foregroundColor(Pal.muted)
                }
                OnitProgressBar(value: all > 0 ? Double(used) / Double(all) : 0)
                // (One that needs its terms accepted is downloaded from its own row.)
                let open = missing.filter { store.pendingAcceptance($0) == nil }
                Button {
                    asking = ModelBatch.request(open, store: store)
                } label: {
                    Label(L.s("הורד את החסרים · %@", ModelsText.size(open.reduce(0) { $0 + store.expectedSize($1) })), onit: .download)
                }
                .buttonStyle(SoftButtonStyle())
                .disabled(open.isEmpty || offline)
                .accessibilityIdentifier("settings-models-missing")
                if offline { Text(L.s("אין חיבור לאינטרנט")).font(.allo(12)).foregroundColor(Pal.danger) }
            }
            NetworkRuleControl()
            divider
            Toggle(isOn: $identity) {
                VStack(alignment: .leading, spacing: 4) {
                    Text(L.s("איחוד אוטומטי של פנים של אותו אדם")).font(.allo(14, .semibold))
                    Text(L.s("חלק מזיהוי הפנים. ההשוואה נעשית על המכשיר, והפנים מטושטשות גם בלי האיחוד."))
                        .font(.allo(12)).foregroundColor(Pal.muted)
                }
            }
            .toggleStyle(OnitSwitchStyle())
            .accessibilityIdentifier("models-identity")
            divider
            ForEach(BundledPack.all) { p in
                HStack(alignment: .top, spacing: 12) {
                    tile(p.glyph)
                    VStack(alignment: .leading, spacing: 4) {
                        Text(p.name).font(.allo(14, .semibold))
                        Text(p.enables).font(.allo(12)).foregroundColor(Pal.muted)
                        if let bytes = bundledBytes[p.id], bytes > 0 {
                            Text(sizeLine(bytes, packID: p.id, usable: true)).font(.allo(11)).foregroundColor(Pal.muted)
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    VStack(alignment: .trailing, spacing: 4) {
                        ModelChip(text: L.s("במכשיר"), ready: true, color: Pal.primarySoft)
                        licenceButton(p.name, files: p.files, id: p.id)
                    }
                }
                divider
            }
            ForEach(SubsVariant.all) { v in
                row(v)
                divider
            }
            TranslationModelRow()
        }
        .onAppear {
            store.refresh()
            bundledBytes = Dictionary(uniqueKeysWithValues: BundledPack.all.map { ($0.id, $0.bytes) })
            offline = SubsNetMonitor.shared.net == .none
            // Looking at the models shows the Hebrew model's offer again ("Not now" ended).
            UserDefaults.standard.removeObject(forKey: "subs.hebrewOfferUntil")
        }
        .onReceive(Timer.publish(every: 2, on: .main, in: .common).autoconnect()) { _ in
            offline = SubsNetMonitor.shared.net == .none
        }
        .modelBatchQuestion($asking, store: store)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("settings-models-page")
        .onitDialog(L.s("להוריד את מודל זיהוי הדיבור?"), isPresented: Binding(get: { consent != nil }, set: { if !$0 { consent = nil } }),
                    message: consent.flatMap { store.file(of: $0) }.map { [$0.title, $0.licence, $0.copyright].compactMap { $0 }.joined(separator: "\n") },
                    buttons: [OnitDialogButton(title: L.s("ביטול"), role: .cancel) { consent = nil },
                              OnitDialogButton(title: L.s("הורד והמשך")) {
                                  if let v = consent { store.accept(v); store.download(v) }
                                  consent = nil
                              }])
        .onitDialog(L.s("למחוק את \"%@\"?", deleting.map { ModelsText.name($0) } ?? ""),
                    isPresented: Binding(get: { deleting != nil }, set: { if !$0 { deleting = nil } }),
                    message: L.s("יתפנו %@. כדי להשתמש בכלי שוב צריך להוריד את המודל מחדש.",
                                 ModelsText.size(deleting.map { store.expectedSize($0) } ?? 0)),
                    buttons: [OnitDialogButton(title: L.s("ביטול"), role: .cancel) { deleting = nil },
                              OnitDialogButton(title: L.s("מחק"), role: .destructive) {
                                  if let v = deleting { store.delete(v) }
                                  deleting = nil
                              }])
        .sheet(isPresented: Binding(get: { licenceTitle != nil }, set: { if !$0 { licenceTitle = nil } })) {
            ScrollView {
                VStack(alignment: .leading, spacing: 20) {
                    Text(licenceTitle ?? "").font(.allo(20, .semibold, relativeTo: .title3))
                    ForEach(licences) { LicenceDetailView(item: $0) }
                }
                .padding(20)
            }
            .foregroundColor(Pal.text)
            .presentationBackground(Pal.bg)
            .presentationCornerRadius(20)
        }
    }

    private var divider: some View { Rectangle().fill(Pal.outlineSoft).frame(height: 1) }

    private func tile(_ glyph: OnitGlyph) -> some View {
        OnitIcon(glyph, size: 22)
            .foregroundColor(Pal.primary)
            .frame(width: 40, height: 40)
            .background(Pal.primary.opacity(0.14), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
    }

    /// The model's licence, read-only (also before it is downloaded).
    private func licenceButton(_ title: String, files: [String], id: String) -> some View {
        Button {
            licences = LicenceCatalog.models(LicenceCatalog.appBundle).filter { !Set($0.files).isDisjoint(with: files) }
            licenceTitle = title
        } label: {
            OnitIcon(.info, size: 20).foregroundColor(Pal.muted).frame(width: 44, height: 40)
        }
        .accessibilityLabel(L.s("רישיון"))
        .accessibilityIdentifier("model-licence-\(id)")
    }

    private func row(_ v: SubsVariant) -> some View {
        let downloading = store.isDownloading(v)
        let wifi = store.waiting[v.packID]
        return HStack(alignment: .top, spacing: 12) {
            tile(.subtitles)
            VStack(alignment: .leading, spacing: 4) {
                Text(ModelsText.name(v)).font(.allo(14, .semibold))
                Text(ModelsText.enables(v)).font(.allo(12)).foregroundColor(Pal.muted)
                Text(sizeLine(store.expectedSize(v), packID: v.packID, usable: store.isReady(v)))
                    .font(.allo(11)).foregroundColor(Pal.muted)
                if let p = store.progress[v.packID] { OnitProgressBar(value: p) }
                if let why = store.failed[v.packID] {
                    HStack(spacing: 4) {
                        OnitIcon(.warning, size: 14)
                        Text(why).font(.allo(12))
                    }
                    .foregroundColor(Pal.danger)
                }
                HStack(spacing: 8) {
                    if downloading || wifi != nil {
                        Button(L.s("ביטול")) { store.cancel(v) }
                            .buttonStyle(OnitTextButtonStyle())
                            .accessibilityIdentifier("settings-model-cancel-\(v.packID)")
                        if wifi == true {
                            Button(L.s("הורד עכשיו")) { store.download(v, mobileOk: true) }.buttonStyle(SoftButtonStyle())
                        }
                    } else if store.isReady(v) {
                        Button { deleting = v } label: { Label(L.s("מחק"), onit: .delete) }
                            .buttonStyle(OnitTextButtonStyle(color: Pal.danger))
                            .accessibilityIdentifier("settings-model-delete-\(v.packID)")
                    } else {
                        Button {
                            if store.pendingAcceptance(v) != nil { consent = v } else { store.download(v) }
                        } label: {
                            Label(store.failed[v.packID] != nil ? L.s("נסה שוב") : L.s("הורד"), onit: .download)
                        }
                        .buttonStyle(SoftButtonStyle())
                        .disabled(!SubsTierRules.canHold(v, totalRAM: SubsTierRules.totalRAM, freeBytes: SubsTierRules.freeBytes, installed: false))
                        .accessibilityIdentifier("settings-model-download-\(v.packID)")
                    }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            VStack(alignment: .trailing, spacing: 4) {
                if downloading {
                    ModelChip(text: L.s("מוריד %d%%", Int((store.progress[v.packID] ?? 0) * 100)), color: Pal.primarySoft)
                } else if let w = wifi {
                    ModelChip(text: w ? L.s("ממתין ל-Wi-Fi") : L.s("ממתין לרשת"))
                } else if store.failed[v.packID] != nil {
                    ModelChip(text: L.s("ההורדה נכשלה"), color: Pal.errorContainer)
                } else if store.isReady(v) {
                    ModelChip(text: L.s("במכשיר"), ready: true, color: Pal.primarySoft)
                } else {
                    ModelChip(text: L.s("לא הורד"))
                }
                licenceButton(ModelsText.name(v), files: [v.fileName], id: v.packID)
            }
        }
    }
}

// MARK: first launch

enum ModelsIntro {
    static let key = "onit.models.introSeen"

    static func markSeen() { UserDefaults.standard.set(true, forKey: key) }

    static func shouldShow() -> Bool {
        #if DEBUG
        // The screenshot run walks the app itself: no sheet over it.
        if DemoLaunch.language != nil || DemoLaunch.videoPath != nil { return false }
        #endif
        if UserDefaults.standard.bool(forKey: key) { return false }
        return !SubsVariant.all.allSatisfy { SubsModelStore.shared.isReady($0) }
    }
}

/// "ONIT's models": download the recommended speech models, or choose from a checklist; then their progress.
struct ModelsIntroContent: View {
    let close: () -> Void
    @ObservedObject private var store = SubsModelStore.shared
    private enum Step { case intro, choose, progress }
    @State private var step = Step.intro
    @State private var chosen: Set<String> = Set(recommended.map { $0.packID })
    @State private var asking: [SubsVariant] = []

    /// The standard models are the recommended ones.
    private static var recommended: [SubsVariant] { SubsVariant.all.filter { $0.tier == .standard } }

    private func bytes(_ list: [SubsVariant]) -> Int64 { list.reduce(0) { $0 + store.expectedSize($1) } }

    private func start(_ list: [SubsVariant]) {
        // A model with terms to accept is downloaded from its own row, where they are shown.
        asking = ModelBatch.request(list.filter { !store.isReady($0) && store.pendingAcceptance($0) == nil }, store: store)
        ModelsIntro.markSeen()
        step = .progress
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            switch step {
            case .intro: intro
            case .choose: choose
            case .progress: progress
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("models-sheet")
        .modelBatchQuestion($asking, store: store)
    }

    @ViewBuilder private var intro: some View {
        let missing = SubsVariant.all.filter { !store.isReady($0) && store.pendingAcceptance($0) == nil && Self.recommended.contains($0) }
        Text(L.s("המודלים של ONIT")).font(.allo(20, .semibold, relativeTo: .title3))
        Text(L.s("הכל רץ על הטלפון שלך. כדי שהאפליקציה תישאר קטנה, המודלים יורדים בנפרד, פעם אחת, מהמאגר של ONIT ב-GitHub."))
            .font(.allo(14)).foregroundColor(Pal.muted)
        ForEach(SubsVariant.all) { v in
            HStack(spacing: 12) {
                OnitIcon(.subtitles).foregroundColor(Pal.muted)
                Text(ModelsText.name(v)).font(.allo(14)).frame(maxWidth: .infinity, alignment: .leading)
                if store.isReady(v) {
                    ModelChip(text: L.s("כבר במכשיר"), ready: true, color: Pal.primarySoft)
                } else {
                    Text(ModelsText.size(store.expectedSize(v))).font(.allo(12)).foregroundColor(Pal.muted)
                }
            }
        }
        NetworkRuleControl()
        Button(L.s("הורד הכל · %@", ModelsText.size(bytes(missing)))) { start(missing) }
            .buttonStyle(PrimaryButtonStyle())
            .disabled(missing.isEmpty)
            .accessibilityIdentifier("models-download-all")
        Button { step = .choose } label: { Text(L.s("בחר מודלים")).frame(maxWidth: .infinity) }
            .buttonStyle(SoftButtonStyle())
            .accessibilityIdentifier("models-choose")
        Button { close() } label: { Text(L.s("אחר כך")).frame(maxWidth: .infinity) }
            .buttonStyle(OnitTextButtonStyle())
            .accessibilityIdentifier("models-later")
        HStack(alignment: .top, spacing: 8) {
            OnitIcon(.info, size: 16)
            Text(L.s("אפשר להוריד כל מודל גם מתוך הכלי שלו, או בהגדרות › מודלים."))
        }
        .font(.allo(12)).foregroundColor(Pal.muted)
    }

    @ViewBuilder private var choose: some View {
        HStack {
            Button { step = .intro } label: { OnitIcon(.arrowBack).frame(width: 44, height: 44) }
                .accessibilityLabel(L.s("חזרה"))
            Text(L.s("בחר מה להוריד")).font(.allo(20, .semibold, relativeTo: .title3))
        }
        Text(L.s("מומלצים מסומנים. את המודלים הגדולים כדאי להוריד ב-Wi-Fi.")).font(.allo(14)).foregroundColor(Pal.muted)
        ForEach(SubsVariant.all) { v in checkRow(v) }
        let selected = SubsVariant.all.filter { chosen.contains($0.packID) && !store.isReady($0) }
        NetworkRuleControl()
        Button(L.s("הורד %d · %@", selected.count, ModelsText.size(bytes(selected)))) { start(selected) }
            .buttonStyle(PrimaryButtonStyle())
            .disabled(selected.isEmpty)
        Button { close() } label: { Text(L.s("אחר כך")).frame(maxWidth: .infinity) }
            .buttonStyle(OnitTextButtonStyle())
    }

    private func checkRow(_ v: SubsVariant) -> some View {
        let ready = store.isReady(v)
        let on = ready || chosen.contains(v.packID)
        return Button {
            if chosen.contains(v.packID) { chosen.remove(v.packID) } else { chosen.insert(v.packID) }
        } label: {
            HStack(spacing: 12) {
                OnitIcon(.subtitles).foregroundColor(Pal.muted)
                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 8) {
                        Text(ModelsText.name(v)).font(.allo(14, .semibold))
                        if v.tier == .standard && !ready { ModelChip(text: L.s("מומלץ"), color: Pal.primarySoft) }
                    }
                    Text(ModelsText.desc(v)).font(.allo(12)).foregroundColor(Pal.muted)
                    Text((ready ? L.s("כבר במכשיר") : ModelsText.size(store.expectedSize(v))) + " · " + ModelsText.enables(v))
                        .font(.allo(11)).foregroundColor(Pal.muted)
                }
                .multilineTextAlignment(.leading)
                .frame(maxWidth: .infinity, alignment: .leading)
                OnitIcon(on ? .checkBox : .checkBoxOutlineBlank)
                    .foregroundColor(on ? Pal.primary : Pal.muted)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(ready)
        .accessibilityAddTraits(on ? .isSelected : [])
    }

    @ViewBuilder private var progress: some View {
        Text(L.s("מוריד מודלים")).font(.allo(20, .semibold, relativeTo: .title3))
        let shown = SubsVariant.all.filter { chosen.contains($0.packID) || store.isDownloading($0) }
        ForEach(shown) { v in
            VStack(alignment: .leading, spacing: 4) {
                HStack {
                    Text(ModelsText.name(v)).font(.allo(14, .semibold))
                    Spacer()
                    if store.isReady(v) {
                        ModelChip(text: L.s("במכשיר"), ready: true, color: Pal.primarySoft)
                    } else if store.isDownloading(v) || store.waiting[v.packID] != nil {
                        Button(L.s("ביטול")) { store.cancel(v) }.buttonStyle(OnitTextButtonStyle())
                    }
                }
                Text(ModelsText.size(store.expectedSize(v))).font(.allo(12)).foregroundColor(Pal.muted)
                if let p = store.progress[v.packID] { OnitProgressBar(value: p) }
                if let why = store.failed[v.packID] { Text(why).font(.allo(12)).foregroundColor(Pal.danger) }
            }
        }
        if shown.contains(where: { store.isDownloading($0) || store.waiting[$0.packID] != nil }) {
            Button { close() } label: { Text(L.s("סגור")).frame(maxWidth: .infinity) }.buttonStyle(SoftButtonStyle())
        } else {
            Button(L.s("סיום")) { close() }.buttonStyle(PrimaryButtonStyle())
        }
    }
}
