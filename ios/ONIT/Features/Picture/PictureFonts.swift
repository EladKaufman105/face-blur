// The watermark's fonts: the web's SUB_FONTS (web/src/lib/substyle.ts) from the fonts the app bundles
// (app/src/main/assets/fonts, copied into the app's resources by project.yml), plus the device's own font.
// A font file is read from the bundle and used through its descriptor: nothing has to be registered.
import Foundation
import CoreText
import CoreGraphics

enum PictureFonts {
    struct Entry {
        var id: String
        var file: String?
        var label: String
        /// The default weight of a variable font (0: the font has one weight).
        var weight: Int
        var min: Int?
        var max: Int?
    }

    static let all: [Entry] = [
        Entry(id: "rubik", file: "rubik", label: "Rubik", weight: 800, min: 300, max: 900),
        Entry(id: "allo", file: "allo_hebrew", label: "Allo", weight: 800, min: 100, max: 900),
        Entry(id: "heebo", file: "heebo", label: "Heebo", weight: 800, min: 100, max: 900),
        Entry(id: "assistant", file: "assistant", label: "Assistant", weight: 800, min: 200, max: 800),
        Entry(id: "secular", file: "secular_one", label: "Secular One", weight: 0, min: nil, max: nil),
        Entry(id: "suez", file: "suez_one", label: "Suez One", weight: 0, min: nil, max: nil),
        Entry(id: "varela", file: "varela_round", label: "Varela Round", weight: 0, min: nil, max: nil),
        Entry(id: "fredoka", file: "fredoka", label: "Fredoka", weight: 700, min: 300, max: 700),
        Entry(id: "karantina", file: "karantina", label: "Karantina", weight: 0, min: nil, max: nil),
        Entry(id: "amatic", file: "amatic_sc", label: "Amatic SC", weight: 0, min: nil, max: nil),
        Entry(id: "system", file: nil, label: "System", weight: 0, min: nil, max: nil),
    ]

    static func entry(_ id: String) -> Entry? { all.first { $0.id == id } }

    /// Allo's roundness when none is chosen, and the only font that has the axis.
    static let roundDefault = 50
    static func isRounded(_ id: String) -> Bool { id == "allo" }
    static func effectiveRound(_ round: Int?) -> Int { Swift.min(100, Swift.max(0, round ?? roundDefault)) }

    /// The weight a font is drawn with (substyle.ts `fontWeight`): a variable font's chosen one within its range, else
    /// bold for the device's font and 400 for a single-weight file.
    static func effectiveWeight(id: String, weight: Int) -> Int {
        guard let f = entry(id) else { return 700 }
        if f.weight == 0 { return f.file != nil ? 400 : 700 }
        let w = weight > 0 ? weight : f.weight
        return Swift.min(f.max ?? 900, Swift.max(f.min ?? 100, w))
    }

    private static let lock = NSLock()
    private static var descriptors: [String: CTFontDescriptor] = [:]

    private static func descriptor(_ file: String) -> CTFontDescriptor? {
        lock.lock()
        if let d = descriptors[file] { lock.unlock(); return d }
        lock.unlock()
        guard let url = Bundle.main.url(forResource: file, withExtension: "ttf", subdirectory: "fonts")
                ?? Bundle.main.url(forResource: file, withExtension: "ttf"),
              let list = CTFontManagerCreateFontDescriptorsFromURL(url as CFURL) as? [CTFontDescriptor],
              let d = list.first else { return nil }
        _ = CTFontManagerRegisterFontsForURL(url as CFURL, .process, nil)   // false when already registered: fine
        lock.lock()
        descriptors[file] = d
        lock.unlock()
        return d
    }

    /// The font for a watermark (or a chip): the bundled file at the weight, or the device's font; the device's font
    /// also stands in when a file is not in the app.
    static func ctFont(id: String, weight: Int, round: Int? = nil, size: CGFloat) -> CTFont {
        let font = bundledFont(id: id, weight: weight, round: round, size: size) ?? systemFont(size)
        // A font that cannot show the letters (a file that did not load) is replaced by the device's.
        if CTFontGetGlyphCount(font) == 0 || CTFontGetSize(font) <= 0 { return systemFont(size) }
        return font
    }

    private static func systemFont(_ size: CGFloat) -> CTFont {
        CTFontCreateUIFontForLanguage(.emphasizedSystem, size, nil) ?? CTFontCreateWithName("Helvetica-Bold" as CFString, size, nil)
    }

    private static func bundledFont(id: String, weight: Int, round: Int?, size: CGFloat) -> CTFont? {
        let w = effectiveWeight(id: id, weight: weight)
        if let f = entry(id), let file = f.file, var d = descriptor(file) {
            if f.min != nil {
                // The variable font's weight axis, 'wght'.
                d = CTFontDescriptorCreateCopyWithVariation(d, NSNumber(value: 0x77676874) as CFNumber, CGFloat(w))
                if isRounded(id) {
                    // 'ROND' (0x524F4E44).
                    d = CTFontDescriptorCreateCopyWithVariation(d, NSNumber(value: 0x524F4E44) as CFNumber,
                                                                CGFloat(effectiveRound(round)))
                }
            }
            return CTFontCreateWithFontDescriptor(d, size, nil)
        }
        return nil
    }
}
