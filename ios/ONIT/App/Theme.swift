import SwiftUI
import UIKit
import CoreText

private func onitUIColor(_ hex: UInt32) -> UIColor {
    UIColor(red: CGFloat((hex >> 16) & 0xFF) / 255,
            green: CGFloat((hex >> 8) & 0xFF) / 255,
            blue: CGFloat(hex & 0xFF) / 255,
            alpha: 1)
}

/// The Android app's palette (app/.../ui/Theme.kt, the ONIT accent), dark and light. ios/DESIGN.md has the rules.
enum Pal {
    static func dyn(_ dark: UInt32, _ light: UInt32) -> Color {
        Color(UIColor { traits in
            traits.userInterfaceStyle == .dark ? onitUIColor(dark) : onitUIColor(light)
        })
    }

    static let bg = dyn(0x0b0d1c, 0xf7f6fb)
    static let surface = dyn(0x12152a, 0xffffff)
    static let surface2 = dyn(0x1b1f3a, 0xefeef7)
    static let surface3 = dyn(0x1f2340, 0xe8e7f2)
    static let text = dyn(0xeef0ff, 0x13152b)
    static let muted = dyn(0xa5aacb, 0x5a5e7a)
    static let outline = dyn(0x6b72a8, 0x7c809e)
    static let outlineSoft = dyn(0x2a2f52, 0xdad8e8)
    static let primary = dyn(0xff4d6d, 0xd92b52)
    static let onPrimary = dyn(0x2a0711, 0xffffff)
    static let primarySoft = dyn(0x4a1a2c, 0xffdee5)
    static let onPrimarySoft = dyn(0xffd9e1, 0x3f0013)
    static let danger = dyn(0xff7a85, 0xc8283a)
    static let errorContainer = dyn(0x8c1d18, 0xf9dedc)
    static let onErrorContainer = dyn(0xf9dedc, 0x410e0b)
    /// Android's tertiary container: the box of a detection's warning.
    static let tertiaryContainer = dyn(0x3a2616, 0xffe8d2)
    static let onTertiaryContainer = dyn(0xffc08a, 0x6a3200)
    static let amber = Color(red: 1.0, green: 0.773, blue: 0.239)
    static let heroTop = Color(red: 0.169, green: 0.118, blue: 0.4)
    static let heroBottom = Color(red: 0.102, green: 0.078, blue: 0.259)
}

/// Allo Hebrew is a variable font: its PostScript name, read from the file (allo_hebrew.ttf).
enum AlloFont {
    static let name = "AlloHebrewVariable-Regular"
}

extension UIFont {
    /// Allo with its variable axes set as Android sets them (Theme.kt `typography`): the weight, the optical size
    /// following the text size, and fully round letters for titles. Scales with Dynamic Type.
    static func allo(_ size: CGFloat, _ weight: Font.Weight = .regular, relativeTo style: UIFont.TextStyle = .body) -> UIFont {
        let scaled = UIFontMetrics(forTextStyle: style).scaledValue(for: size)
        let variation: [NSNumber: NSNumber] = [
            NSNumber(value: 0x77676874): NSNumber(value: axisWeight(weight)),                        // wght
            NSNumber(value: 0x6F70737A): NSNumber(value: Int(min(32, max(9, size)))),                // opsz
            NSNumber(value: 0x524F4E44): NSNumber(value: size >= 20 ? 100 : 50),                     // ROND
        ]
        let descriptor = UIFontDescriptor(fontAttributes: [
            .name: AlloFont.name,
            UIFontDescriptor.AttributeName(rawValue: kCTFontVariationAttribute as String): variation,
        ])
        return UIFont(descriptor: descriptor, size: scaled)
    }

    private static func axisWeight(_ weight: Font.Weight) -> Int {
        if weight == .black { return 900 }
        if weight == .heavy { return 800 }
        if weight == .bold { return 700 }
        if weight == .semibold { return 600 }
        if weight == .medium { return 500 }
        if weight == .light { return 300 }
        return 400
    }
}

extension Font {
    /// The app's font at a size that follows Dynamic Type.
    static func allo(_ size: CGFloat, _ weight: Font.Weight = .regular, relativeTo style: Font.TextStyle = .body) -> Font {
        let uiStyle: UIFont.TextStyle
        switch style {
        case .largeTitle: uiStyle = .largeTitle
        case .title: uiStyle = .title1
        case .title2: uiStyle = .title2
        case .title3: uiStyle = .title3
        case .headline: uiStyle = .headline
        case .caption: uiStyle = .caption1
        default: uiStyle = .body
        }
        return Font(UIFont.allo(size, weight, relativeTo: uiStyle) as CTFont)
    }
}

/// The two-triangle logo, drawn (pink and amber), for headers and the empty state.
struct OnitLogo: View {
    var size: CGFloat = 36

    var body: some View {
        Canvas { ctx, sz in
            let w = sz.width, h = sz.height
            var left = Path()
            left.move(to: CGPoint(x: w * 0.22, y: h * 0.18))
            left.addLine(to: CGPoint(x: w * 0.44, y: h * 0.18))
            left.addLine(to: CGPoint(x: w * 0.47, y: h * 0.80))
            left.addLine(to: CGPoint(x: w * 0.22, y: h * 0.80))
            left.closeSubpath()
            ctx.fill(left, with: .color(Color(red: 1, green: 0.36, blue: 0.48)))
            var right = Path()
            right.move(to: CGPoint(x: w * 0.55, y: h * 0.20))
            right.addLine(to: CGPoint(x: w * 0.86, y: h * 0.50))
            right.addLine(to: CGPoint(x: w * 0.55, y: h * 0.80))
            right.closeSubpath()
            ctx.fill(right, with: .color(Pal.amber))
        }
        .frame(width: size, height: size)
        .accessibilityHidden(true)
    }
}

/// Swipe-back keeps working with the navigation bar hidden.
extension UINavigationController: UIGestureRecognizerDelegate {
    open override func viewDidLoad() {
        super.viewDidLoad()
        interactivePopGestureRecognizer?.delegate = self
    }

    public func gestureRecognizerShouldBegin(_ gestureRecognizer: UIGestureRecognizer) -> Bool {
        viewControllers.count > 1
    }
}

/// Android's buttons: the filled primary (the main action of a card or a screen), the quiet tonal pill, and the
/// text button (dialogs and small links).
struct PrimaryButtonStyle: ButtonStyle {
    var tint: Color = Pal.primary
    var fg: Color = Pal.onPrimary
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.allo(16, .semibold))
            .foregroundColor(fg)
            .padding(.horizontal, 24)
            .frame(minHeight: 48)
            .frame(maxWidth: .infinity)
            .background(tint.opacity(configuration.isPressed ? 0.8 : 1), in: Capsule())
    }
}

struct SoftButtonStyle: ButtonStyle {
    /// A state that is on (not one choice of several: that is `OnitSegmented` or `OnitChip`).
    var selected = false
    func makeBody(configuration: Configuration) -> some View {
        SoftButtonBody(configuration: configuration, selected: selected)
    }

    private struct SoftButtonBody: View {
        let configuration: ButtonStyleConfiguration
        let selected: Bool
        @Environment(\.isEnabled) var enabled

        var body: some View {
            configuration.label
                .font(.allo(14, .semibold))
                .foregroundColor(selected ? Pal.onPrimarySoft : Pal.text)
                .padding(.horizontal, 16)
                .frame(minHeight: 40)
                .background((selected ? Pal.primarySoft : Pal.surface3).opacity(configuration.isPressed ? 0.7 : 1), in: Capsule())
                .opacity(enabled ? 1 : 0.4)
        }
    }
}

struct OnitTextButtonStyle: ButtonStyle {
    var color: Color = Pal.primary
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.allo(14, .semibold))
            .foregroundColor(color)
            .padding(.horizontal, 12)
            .frame(minHeight: 40)
            .contentShape(Rectangle())
            .opacity(configuration.isPressed ? 0.6 : 1)
    }
}
