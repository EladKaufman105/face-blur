// The app's icons: the Android app's glyphs as template images of the asset catalog (ios/scripts/make_icons.py).
// Don't use SF Symbols.
import SwiftUI

extension Image {
    /// A glyph at its own 24 pt (menus and Canvas); elsewhere use `OnitIcon`.
    init(onit glyph: OnitGlyph) {
        self.init(decorative: glyph.asset)
    }
}

/// A glyph at `size` points, in the foreground colour, turned around in a right-to-left layout when Android's is.
struct OnitIcon: View {
    let glyph: OnitGlyph
    var size: CGFloat
    /// What VoiceOver says for an icon that means something on its own; nil: the icon is decoration.
    var label: String?

    init(_ glyph: OnitGlyph, size: CGFloat = 24, label: String? = nil) {
        self.glyph = glyph
        self.size = size
        self.label = label
    }

    private var image: Image {
        if let l = label { return Image(glyph.asset, label: Text(l)) }
        return Image(onit: glyph)
    }

    var body: some View {
        image
            .renderingMode(.template)
            .resizable()
            .scaledToFit()
            .frame(width: size, height: size)
            .flipsForRightToLeftLayoutDirection(glyph.mirrors)
    }
}

extension Label where Title == Text, Icon == OnitIcon {
    /// A button's words with its icon (18 dp, as Android's). In a menu use `Label(_:image:)` with the glyph's asset.
    init(_ title: String, onit glyph: OnitGlyph, size: CGFloat = 18) {
        self.init {
            Text(title)
        } icon: {
            OnitIcon(glyph, size: size)
        }
    }
}
