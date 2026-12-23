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

    /// The font of a style at `size` pixels.
    static func font(_ style: SubsStyle, size: CGFloat, bundle: Bundle = .main) -> CTFont {
        let w = weight(style)
        let key = "\(style.font)|\(w)|\(Int((size * 100).rounded()))"
        lock.lock()
        defer { lock.unlock() }
        if let f = fonts[key] { return f }
        let out: CTFont
        if let fi = info(style.font), let d = descriptor(fi, bundle: bundle) {
            var desc = d
            if fi.weight > 0 {
                // The variation axis 'wght' (0x77676874).
                desc = CTFontDescriptorCreateCopyWithVariation(d, NSNumber(value: 0x77676874) as CFNumber, CGFloat(w))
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
