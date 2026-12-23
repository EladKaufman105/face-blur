// The "Open-source licences" screen (web/src/ui/Licences.tsx + LicenceDetail.tsx, Android ui/LicencesUi.kt): the models,
// libraries, fonts and sound effects ONIT is made of, each opening its notice (copyright line, licence name, note) and the full
// licence text. The data is the Android app's: the models from model-registry.json (bundled by project.yml), the library and
// the fonts from shared/assets/licences/components.json, the texts from the folders "licences" (shared/assets/licences) and
// "licenses" (app/src/main/assets/fonts/licenses) in the bundle, the sound effects' credits from sfx/CREDITS.txt. A text that
// is missing at runtime shows the notice alone.
import SwiftUI

enum LicenceKind: String, CaseIterable {
    case model, library, font, sound
}

struct LicenceItem: Identifiable, Equatable {
    let id: String
    let kind: LicenceKind
    let title: String
    let licence: String
    let copyright: String
    let source: String
    /// A path as in the registry / components.json ("licences/MIT.txt", "fonts/licenses/OFL-heebo.txt"); "" when there is none.
    let licenceFile: String
    let note: String
    /// The registry's file names this entry covers (models only).
    let files: [String]
}

// MARK: the data

private struct LicRegistryFile: Decodable {
    var name: String
    var title: String?
    var licence: String?
    var copyright: String?
    var source: String?
    var licenceFile: String?
    var note: String?
}
private struct LicRegistryPack: Decodable { var files: [LicRegistryFile] }
private struct LicRegistry: Decodable { var packs: [LicRegistryPack] }
private struct LicComponent: Decodable {
    var id: String
    var name: String
    var kind: String
    var licence: String
    var copyright: String?
    var source: String?
    var licenceFile: String?
    var note: String?
}
private struct LicComponents: Decodable { var components: [LicComponent] }

private final class LicBundleToken {}

enum LicenceCatalog {
    /// The registry's files the iOS app runs or downloads, in the order shown: the bundled Core ML models' sources
    /// (ios/scripts/convert_models.py; BlazeFace is the registry's blaze_face_full_range.tflite converted), then the speech models.
    static let modelFiles: [String] = [
        "retinaface_mv2.onnx",
        "face_detection_yunet_2023mar.onnx",
        "blaze_face_full_range.tflite",
        "face_recognition_sface_2021dec.onnx",
        "human_segmentation_pphumanseg_2023mar.onnx",
        "speaker-wespeaker-r34lm-fp16.onnx",
        "ggml-large-v3-turbo-q5_0.bin",
        "ggml-large-v3-turbo-q8_0.bin",
        "ggml-small-q5_1.bin",
        "ggml-ivrit-large-v3-turbo-q5_0.bin",
        "ggml-ivrit-large-v3-turbo-q8_0.bin",
    ]
    /// components.json's library ids the iOS app links (Apple's frameworks have the Core ML line below).
    static let libraryIDs: [String] = ["whispercpp"]
    /// The app's bundle (also the one the tests run against).
    static var appBundle: Bundle { Bundle(for: LicBundleToken.self) }

    static func load(_ bundle: Bundle = LicenceCatalog.appBundle) -> [LicenceItem] {
        return models(bundle) + libraries(bundle) + fonts(bundle) + [soundEffects]
    }

    /// One entry per set of files with the same terms and copyright (as the web's modelEntries); the title is the files' titles
    /// up to their first ")" (so "Whisper large-v3-turbo (multilingual), q8_0" is "Whisper large-v3-turbo (multilingual)").
    static func models(_ bundle: Bundle) -> [LicenceItem] {
        guard let url = bundle.url(forResource: "model-registry", withExtension: "json"),
              let data = try? Data(contentsOf: url),
              let reg = try? JSONDecoder().decode(LicRegistry.self, from: data) else { return [] }
        var byName: [String: LicRegistryFile] = [:]
        for p in reg.packs { for f in p.files where byName[f.name] == nil { byName[f.name] = f } }
        var order: [String] = []
        var groups: [String: (info: LicRegistryFile, titles: [String], notes: [String], files: [String])] = [:]
        for name in modelFiles {
            guard let f = byName[name], let licence = f.licence, !licence.isEmpty else { continue }
            let key = [licence, f.copyright ?? "", f.licenceFile ?? ""].joined(separator: "\n")
            let full = f.title ?? f.name
            var base = full
            if let close = full.firstIndex(of: ")") { base = String(full[full.startIndex...close]) }
            if var g = groups[key] {
                if !g.titles.contains(base) { g.titles.append(base) }
                if let n = f.note, !n.isEmpty, !g.notes.contains(n) { g.notes.append(n) }
                g.files.append(name)
                groups[key] = g
            } else {
                order.append(key)
                var notes: [String] = []
                if let n = f.note, !n.isEmpty { notes.append(n) }
                groups[key] = (f, [base], notes, [name])
            }
        }
        return order.enumerated().compactMap { pair -> LicenceItem? in
            let i = pair.offset
            guard let g = groups[pair.element] else { return nil }
            return LicenceItem(id: "model-\(i)", kind: .model, title: g.titles.joined(separator: " / "),
                               licence: g.info.licence ?? "", copyright: g.info.copyright ?? "", source: g.info.source ?? "",
                               licenceFile: g.info.licenceFile ?? "", note: g.notes.joined(separator: " "), files: g.files)
        }
    }

    private static func components(_ bundle: Bundle) -> [LicComponent] {
        guard let url = bundle.url(forResource: "components", withExtension: "json", subdirectory: "licences"),
              let data = try? Data(contentsOf: url),
              let c = try? JSONDecoder().decode(LicComponents.self, from: data) else { return [] }
        return c.components
    }

    private static func item(_ c: LicComponent, _ kind: LicenceKind) -> LicenceItem {
        return LicenceItem(id: c.id, kind: kind, title: c.name, licence: c.licence, copyright: c.copyright ?? "",
                           source: c.source ?? "", licenceFile: c.licenceFile ?? "", note: c.note ?? "", files: [])
    }

    static func libraries(_ bundle: Bundle) -> [LicenceItem] {
        let all = components(bundle)
        var out: [LicenceItem] = []
        for id in libraryIDs {
            if let c = all.first(where: { $0.id == id }) { out.append(item(c, .library)) }
        }
        // The app's icons (ios/scripts/make_icons.py): Material icons, and the platforms' logos in the safe-zone chooser.
        out.append(LicenceItem(id: "material-icons", kind: .library, title: "Material icons", licence: "Apache-2.0",
                               copyright: "Google LLC", source: "https://github.com/google/material-design-icons",
                               licenceFile: "licences/Apache-2.0.txt",
                               note: "The TikTok, Instagram and YouTube logos are from Simple Icons (CC0-1.0); they are trademarks of their owners and only label the platform.", files: []))
        out.append(LicenceItem(id: "coreml", kind: .library, title: "Core ML (Apple)", licence: "Apple", copyright: "",
                               source: "", licenceFile: "", note: "The face models run with Apple's Core ML, part of iOS", files: []))
        return out
    }

    /// The fonts the app bundles (project.yml), as components.json lists them.
    static func fonts(_ bundle: Bundle) -> [LicenceItem] {
        return components(bundle).filter { $0.kind == "font" }.map { item($0, .font) }
    }

    static let soundEffects = LicenceItem(id: "sfx", kind: .sound, title: "ONIT sound effects", licence: "CC0 1.0", copyright: "",
                                          source: "", licenceFile: "", note: "", files: [])

    // MARK: the texts

    /// The full licence text of a registry/components path, from the bundle: "licences/MIT.txt" is the folder
    /// shared/assets/licences, "fonts/licenses/OFL-x.txt" the folder app/src/main/assets/fonts/licenses (its folder reference
    /// lands in the bundle as "licenses"). nil when there is none.
    static func licenceText(_ path: String, _ bundle: Bundle = LicenceCatalog.appBundle) -> String? {
        if path.isEmpty { return nil }
        let ns = path as NSString
        let file = ns.lastPathComponent as NSString
        let name = file.deletingPathExtension
        let ext = file.pathExtension
        let dir = ns.deletingLastPathComponent
        var dirs = [dir]
        if dir.hasPrefix("fonts/") { dirs.append(String(dir.dropFirst("fonts/".count))) }
        for d in dirs {
            if let url = bundle.url(forResource: name, withExtension: ext, subdirectory: d.isEmpty ? nil : d),
               let s = try? String(contentsOf: url, encoding: .utf8), !s.isEmpty { return s }
        }
        return nil
    }

    /// The sound effects' credits (ios/ONIT/Resources/sfx/CREDITS.txt, bundled inside the folder "sfx").
    static func soundCredits(_ bundle: Bundle = LicenceCatalog.appBundle) -> String? {
        guard let url = bundle.url(forResource: "CREDITS", withExtension: "txt", subdirectory: "sfx"),
              let s = try? String(contentsOf: url, encoding: .utf8), !s.isEmpty else { return nil }
        return s
    }
}

// MARK: the screen

struct LicencesView: View {
    @EnvironmentObject private var settings: AppSettings
    @Environment(\.dismiss) private var dismiss
    @State private var items: [LicenceItem] = []
    @State private var loaded = false
    @State private var open: LicenceItem?

    private func title(_ k: LicenceKind) -> String {
        switch k {
        case .model: return L.s("מודלים")
        case .library: return L.s("ספריות")
        case .font: return L.s("גופנים")
        case .sound: return L.s("אפקטי סאונד")
        }
    }

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 8) {
                if open != nil {
                    Button {
                        open = nil
                    } label: {
                        OnitIcon(.arrowBack, size: 24)
                            .foregroundColor(Pal.muted)
                    }
                    .accessibilityLabel(settings.t(.back))
                    .accessibilityIdentifier("licences-back")
                }
                Text(L.s("רישיונות קוד פתוח"))
                    .font(.allo(20, .semibold, relativeTo: .title3))
                Spacer()
                OnitCloseButton(label: settings.t(.close)) { dismiss() }
                    .accessibilityIdentifier("licences-close")
            }
            .padding(.horizontal, 20)
            .padding(.top, 18)
            .padding(.bottom, 8)

            ScrollView {
                VStack(alignment: .leading, spacing: 20) {
                    if let e = open {
                        LicenceDetailView(item: e)
                    } else {
                        Text(L.s("המודלים, הספריות והגופנים ש-ONIT בנוי מהם. נוסחי הרישיונות המלאים מוצגים כאן, והם חלק מהאפליקציה."))
                            .font(.allo(13))
                            .foregroundColor(Pal.muted)
                        if loaded && items.isEmpty {
                            Text(L.s("לא הצלחתי לטעון את רשימת הרישיונות."))
                                .font(.allo(13))
                                .foregroundColor(Pal.danger)
                        }
                        ForEach(LicenceKind.allCases, id: \.rawValue) { k in
                            let group = items.filter { $0.kind == k }
                            if !group.isEmpty {
                                VStack(alignment: .leading, spacing: 8) {
                                    Text(title(k))
                                        .font(.allo(13, .semibold))
                                        .foregroundColor(Pal.muted)
                                        .padding(.horizontal, 4)
                                    VStack(alignment: .leading, spacing: 0) {
                                        ForEach(group) { e in
                                            row(e)
                                        }
                                    }
                                    .background(Pal.surface, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                                }
                            }
                        }
                    }
                }
                .padding(20)
            }
        }
        .foregroundColor(Pal.text)
        .background(Pal.bg.ignoresSafeArea())
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("licences-root")
        .onAppear {
            if !loaded {
                items = LicenceCatalog.load()
                loaded = true
            }
        }
    }

    private func row(_ e: LicenceItem) -> some View {
        Button {
            open = e
        } label: {
            HStack(spacing: 10) {
                Text(e.title)
                    .font(.allo(14, .medium))
                    .multilineTextAlignment(.leading)
                    .frame(maxWidth: .infinity, alignment: .leading)
                Text(e.licence)
                    .font(.allo(12))
                    .foregroundColor(Pal.muted)
                    .environment(\.layoutDirection, .leftToRight)
                OnitIcon(.keyboardArrowRight, size: 18)
                    .foregroundColor(Pal.muted)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("licence-row-\(e.id)")
    }
}

/// One entry: the notice above the terms (copyright line, licence name, note) as the upstream wrote it (English, left to right),
/// its source, and the full licence text behind a button. A missing text shows the notice alone.
struct LicenceDetailView: View {
    let item: LicenceItem
    @State private var showText = false

    private var notice: String {
        return [item.copyright, item.licence, item.note].filter { !$0.isEmpty }.joined(separator: "\n")
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(item.title)
                .font(.allo(17, .semibold))
                .environment(\.layoutDirection, .leftToRight)
                .frame(maxWidth: .infinity, alignment: .leading)
            if item.kind == .sound {
                Text(item.licence)
                    .font(.allo(12))
                    .foregroundColor(Pal.muted)
                    .environment(\.layoutDirection, .leftToRight)
                Text(LicenceCatalog.soundCredits() ?? L.s("נוסח הרישיון לא נמצא באפליקציה."))
                    .font(.system(size: 12, design: .monospaced))
                    .textSelection(.enabled)
                    .environment(\.layoutDirection, .leftToRight)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .accessibilityIdentifier("licence-credits")
            } else {
                Text(notice)
                    .font(.system(size: 13, design: .monospaced))
                    .textSelection(.enabled)
                    .environment(\.layoutDirection, .leftToRight)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(12)
                    .background(Pal.surface, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .accessibilityIdentifier("licence-notice")
                if !item.source.isEmpty {
                    (Text(L.s("מקור המידע") + ": ") + Text(item.source))
                        .font(.allo(12))
                        .foregroundColor(Pal.muted)
                        .environment(\.layoutDirection, .leftToRight)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                if item.licenceFile.isEmpty {
                    Text(L.s("הנוסח המלא של התנאים נמצא בכתובת המקור."))
                        .font(.allo(12))
                        .foregroundColor(Pal.muted)
                } else {
                    Button {
                        showText.toggle()
                    } label: {
                        Text(showText ? L.s("הסתר את הרישיון המלא") : L.s("הצג את הרישיון המלא"))
                            .font(.allo(13, .medium))
                            .foregroundColor(Pal.onPrimarySoft)
                            .padding(.horizontal, 14)
                            .padding(.vertical, 8)
                            .background(Pal.primarySoft, in: Capsule())
                    }
                    .accessibilityIdentifier("licence-toggle")
                    if showText {
                        if let text = LicenceCatalog.licenceText(item.licenceFile) {
                            Text(text.trimmingCharacters(in: .whitespacesAndNewlines))
                                .font(.system(size: 11, design: .monospaced))
                                .textSelection(.enabled)
                                .environment(\.layoutDirection, .leftToRight)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .accessibilityIdentifier("licence-text")
                        } else {
                            Text(L.s("נוסח הרישיון לא נמצא באפליקציה."))
                                .font(.allo(12))
                                .foregroundColor(Pal.danger)
                        }
                    }
                }
            }
        }
    }
}
