// The subtitle fonts: the bundled TTFs (app/src/main/assets/fonts, copied into the app by project.yml) registered for the
// process, sized and weighted for drawing (web/src/lib/substyle.ts: SUB_FONTS, fontWeight). A variable font gets its
// weight axis set; a font that cannot be found falls back to the system font, so a subtitle is always drawn.
import Foundation
import CoreText
import UIKit

struct SubsFontInfo {
    let id: String
    let file: String?
    let label: String
    /// The default weight of a variable font (0: not variable).
    let weight: Int
    let min: Int
    let max: Int
}

enum SubsFonts {
    static let all: [SubsFontInfo] = [
        SubsFontInfo(id: "rubik", file: "rubik", label: "Rubik", weight: 800, min: 300, max: 900),
        SubsFontInfo(id: "allo", file: "allo_hebrew", label: "Allo", weight: 800, min: 100, max: 900),
        SubsFontInfo(id: "heebo", file: "heebo", label: "Heebo", weight: 800, min: 100, max: 900),
        SubsFontInfo(id: "assistant", file: "assistant", label: "Assistant", weight: 800, min: 200, max: 800),
        SubsFontInfo(id: "secular", file: "secular_one", label: "Secular One", weight: 0, min: 0, max: 0),
        SubsFontInfo(id: "suez", file: "suez_one", label: "Suez One", weight: 0, min: 0, max: 0),
        SubsFontInfo(id: "varela", file: "varela_round", label: "Varela Round", weight: 0, min: 0, max: 0),
        SubsFontInfo(id: "fredoka", file: "fredoka", label: "Fredoka", weight: 700, min: 300, max: 700),
        SubsFontInfo(id: "karantina", file: "karantina", label: "Karantina", weight: 0, min: 0, max: 0),
        SubsFontInfo(id: "amatic", file: "amatic_sc", label: "Amatic SC", weight: 0, min: 0, max: 0),
        SubsFontInfo(id: "system", file: nil, label: "System", weight: 0, min: 0, max: 0),
    ]

    static func info(_ id: String) -> SubsFontInfo? { all.first { $0.id == id } }

    /// The weight drawn with: the variable font's chosen one (within its range), else bold (400 for a fixed bundled font).
    static func weight(_ style: SubsStyle) -> Int {
        guard let f = info(style.font), f.weight > 0 else { return info(style.font)?.file != nil ? 400 : 700 }
        let w = style.weight > 0 ? style.weight : f.weight
        return Swift.min(f.max, Swift.max(f.min, w))
    }

    private static let lock = NSLock()
    private static var descriptors: [String: CTFontDescriptor] = [:]
    private static var missing = Set<String>()
    private static var fonts: [String: CTFont] = [:]

    private static func descriptor(_ f: SubsFontInfo, bundle: Bundle) -> CTFontDescriptor? {
        guard let file = f.file else { return nil }
        if let d = descriptors[file] { return d }
        if missing.contains(file) { return nil }
        let url = bundle.url(forResource: file, withExtension: "ttf", subdirectory: "fonts") ?? bundle.url(forResource: file, withExtension: "ttf")
        guard let u = url else { missing.insert(file); return nil }
        CTFontManagerRegisterFontsForURL(u as CFURL, .process, nil)   // false when already registered: fine
        guard let list = CTFontManagerCreateFontDescriptorsFromURL(u as CFURL) as? [CTFontDescriptor], let d = list.first else {
            missing.insert(file)
            return nil
        }
        descriptors[file] = d
        return d
    }

    /// Allo's roundness when none is chosen (its own default).
    static let roundDefault = 50

    static func isRounded(_ id: String) -> Bool { id == "allo" }

    /// Forgets the drawn fonts (an imported one was added or deleted).
    static func forgetCache() {
        lock.lock()
        defer { lock.unlock() }
        fonts.removeAll()
    }

    /// The font of a style at `size` pixels.
    static func font(_ style: SubsStyle, size: CGFloat, bundle: Bundle = .main) -> CTFont {
        let w = weight(style)
        let r = isRounded(style.font) ? min(100, max(0, style.round ?? roundDefault)) : roundDefault
        let key = "\(style.customFont ?? "")|\(style.font)|\(w)|\(r)|\(Int((size * 100).rounded()))"
        lock.lock()
        defer { lock.unlock() }
        if let f = fonts[key] { return f }
        let out: CTFont
        if let custom = style.customFont, let d = SubsFontStore.descriptor(custom) {
            out = CTFontCreateWithFontDescriptor(d, size, nil)
        } else if let fi = info(style.font), let d = descriptor(fi, bundle: bundle) {
            var desc = d
            if fi.weight > 0 {
                // The variation axis 'wght' (0x77676874).
                desc = CTFontDescriptorCreateCopyWithVariation(d, NSNumber(value: 0x77676874) as CFNumber, CGFloat(w))
                if isRounded(fi.id) {
                    // 'ROND' (0x524F4E44).
                    desc = CTFontDescriptorCreateCopyWithVariation(desc, NSNumber(value: 0x524F4E44) as CFNumber, CGFloat(r))
                }
            }
            out = CTFontCreateWithFontDescriptor(desc, size, nil)
        } else {
            out = UIFont.systemFont(ofSize: size, weight: .bold) as CTFont
        }
        if fonts.count > 64 { fonts.removeAll() }
        fonts[key] = out
        return out
    }

    /// A bundled font's available (the check for tests and the style tab's sample).
    static func isBundled(_ id: String, bundle: Bundle = .main) -> Bool {
        guard let f = info(id) else { return false }
        lock.lock()
        defer { lock.unlock() }
        return descriptor(f, bundle: bundle) != nil
    }
}

/// The fonts the person imported (Android `FontStore`): TTF / OTF files the app keeps, shown under "My fonts".
enum SubsFontStore {
    static let maxBytes = 40 * 1024 * 1024

    static var folder: URL {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        let dir = base.appendingPathComponent("fonts", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }

    /// Imported font file names, oldest first.
    static func list(in dir: URL = folder) -> [String] {
        let files = (try? FileManager.default.contentsOfDirectory(at: dir, includingPropertiesForKeys: [.contentModificationDateKey])) ?? []
        func date(_ u: URL) -> Date { (try? u.resourceValues(forKeys: [.contentModificationDateKey]))?.contentModificationDate ?? .distantPast }
        return files.filter { ["ttf", "otf"].contains($0.pathExtension.lowercased()) }
            .sorted { date($0) < date($1) }
            .map { $0.lastPathComponent }
    }

    /// "My Font" from "My Font.ttf".
    static func label(_ name: String) -> String { (name as NSString).deletingPathExtension }

    /// TrueType / OpenType by their first bytes, whatever the file is called.
    static func kind(_ data: Data) -> String? {
        let head = [UInt8](data.prefix(4))
        if head == [0x4F, 0x54, 0x54, 0x4F] { return "otf" }
        if head == [0, 1, 0, 0] || head == [0x74, 0x72, 0x75, 0x65] { return "ttf" }
        return nil
    }

    static func descriptor(_ name: String, in dir: URL = folder) -> CTFontDescriptor? {
        // A name from a project or a template file never leaves the folder.
        let file = (name as NSString).lastPathComponent
        let url = dir.appendingPathComponent(file)
        guard !file.isEmpty, FileManager.default.fileExists(atPath: url.path),
              let list = CTFontManagerCreateFontDescriptorsFromURL(url as CFURL) as? [CTFontDescriptor] else { return nil }
        return list.first
    }

    /// Copies the font in and checks it loads. Returns its file name, nil when it is not a usable font.
    static func add(_ source: URL, to dir: URL = folder) -> String? {
        let scoped = source.startAccessingSecurityScopedResource()
        defer { if scoped { source.stopAccessingSecurityScopedResource() } }
        let size = (try? source.resourceValues(forKeys: [.fileSizeKey]))?.fileSize ?? 0
        guard size <= maxBytes, let data = try? Data(contentsOf: source), data.count <= maxBytes, let ext = kind(data) else { return nil }
        var base = (source.lastPathComponent as NSString).deletingPathExtension
        for c in ["\\", "/", ":", "*", "?", "\"", "<", ">", "|"] { base = base.replacingOccurrences(of: c, with: "_") }
        base = String(base.prefix(60))
        if base.trimmingCharacters(in: .whitespaces).isEmpty || base.hasPrefix(".") { base = "font" }
        var name = base + "." + ext
        var i = 2
        while FileManager.default.fileExists(atPath: dir.appendingPathComponent(name).path) {
            name = "\(base) \(i).\(ext)"
            i += 1
        }
        let url = dir.appendingPathComponent(name)
        guard (try? data.write(to: url)) != nil else { return nil }
        if descriptor(name, in: dir) == nil {
            try? FileManager.default.removeItem(at: url)
            return nil
        }
        SubsFonts.forgetCache()
        return name
    }

    static func delete(_ name: String, in dir: URL = folder) {
        try? FileManager.default.removeItem(at: dir.appendingPathComponent((name as NSString).lastPathComponent))
        SubsFonts.forgetCache()
    }

    /// The font has Hebrew letters.
    static func hasHebrew(_ name: String, in dir: URL = folder) -> Bool {
        guard let d = descriptor(name, in: dir) else { return false }
        let font = CTFontCreateWithFontDescriptor(d, 20, nil)
        var chars: [UniChar] = [0x05D0]
        var glyphs: [CGGlyph] = [0]
        return CTFontGetGlyphsForCharacters(font, &chars, &glyphs, 1)
    }
}
