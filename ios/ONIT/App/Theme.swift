import SwiftUI
import UIKit

private func onitUIColor(_ hex: UInt32) -> UIColor {
    UIColor(red: CGFloat((hex >> 16) & 0xFF) / 255,
            green: CGFloat((hex >> 8) & 0xFF) / 255,
            blue: CGFloat(hex & 0xFF) / 255,
            alpha: 1)
}

/// The palette of the web app (web/src/styles.css), dark and light.
enum Pal {
    static func dyn(_ dark: UInt32, _ light: UInt32) -> Color {
        Color(UIColor { traits in
            traits.userInterfaceStyle == .dark ? onitUIColor(dark) : onitUIColor(light)
        })
    }

    static let bg = dyn(0x0b0d1c, 0xf7f6fb)
    static let surface = dyn(0x12152a, 0xffffff)
    static let surface2 = dyn(0x171a33, 0xf0eff7)
    static let surface3 = dyn(0x1f2340, 0xe8e7f2)
    static let text = dyn(0xeef0ff, 0x13152b)
    static let muted = dyn(0xa5aacb, 0x5a5e7a)
    static let outline = dyn(0x3a4068, 0xc6c5d6)
    static let outlineSoft = dyn(0x262a47, 0xe3e2ee)
    static let primary = dyn(0xff5c7a, 0xe2345a)
    static let onPrimary = dyn(0x2a0711, 0xffffff)
    static let primarySoft = dyn(0x4a1a2c, 0xffdee5)
    static let onPrimarySoft = dyn(0xffd9e1, 0x3f0013)
    static let danger = dyn(0xff6b70, 0xc4262b)
    static let amber = Color(red: 1.0, green: 0.773, blue: 0.239)
    static let heroTop = Color(red: 0.169, green: 0.118, blue: 0.4)
    static let heroBottom = Color(red: 0.102, green: 0.078, blue: 0.259)
}

/// Allo Hebrew is a variable font: its PostScript name, read from the file (allo_hebrew.ttf).
enum AlloFont {
    static let name = "AlloHebrewVariable-Regular"
}

extension Font {
    /// The app's font at a size that follows Dynamic Type.
    static func allo(_ size: CGFloat, _ weight: Font.Weight = .regular, relativeTo style: Font.TextStyle = .body) -> Font {
        Font.custom(AlloFont.name, size: size, relativeTo: style).weight(weight)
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

/// A filled primary button style and a quiet one, used across the app.
struct PrimaryButtonStyle: ButtonStyle {
    var tint: Color = Pal.primary
    var fg: Color = Pal.onPrimary
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.allo(16, .semibold))
            .foregroundColor(fg)
            .padding(.horizontal, 20)
            .frame(minHeight: 48)
            .frame(maxWidth: .infinity)
            .background(tint.opacity(configuration.isPressed ? 0.8 : 1), in: Capsule())
    }
}

struct SoftButtonStyle: ButtonStyle {
    var selected = false
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.allo(14, .medium))
            .foregroundColor(selected ? Pal.onPrimarySoft : Pal.text)
            .padding(.horizontal, 14)
            .frame(minHeight: 40)
            .background((selected ? Pal.primarySoft : Pal.surface3).opacity(configuration.isPressed ? 0.7 : 1), in: Capsule())
    }
}
