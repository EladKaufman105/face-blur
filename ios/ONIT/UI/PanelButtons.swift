// The buttons inside a tool's menu (a panel or a sheet), as Android's ui/PanelButtons.kt. A menu has:
//  - at most one primary (`PanelPrimaryStyle`): its main job;
//  - equal alternatives side by side (`PanelPair` of `PanelButtonStyle` buttons);
//  - every other action as a row of one grouped card (`PanelActions` of `ActionItem`s);
//  - choices of one of several in `OnitSegmented` (chips when there are more than four);
//  - the button that leaves a mode is quiet (`PanelQuietStyle`).
// All with the same corners (`PanelShape`). Text buttons stay for a quiet cancel beside something.
import SwiftUI

/// The corners of a menu's buttons (Android `PanelCorners`, `PanelInnerCorners`, `PanelChipCorners`).
enum PanelShape {
    static let card: CGFloat = 12
    /// The chosen segment or tab inside a track of `card`: one step tighter, to sit in it.
    static let inner: CGFloat = 9
    /// Chips and number cells.
    static let chip: CGFloat = 8

    static var corners: RoundedRectangle { RoundedRectangle(cornerRadius: card, style: .continuous) }
    static var innerCorners: RoundedRectangle { RoundedRectangle(cornerRadius: inner, style: .continuous) }
}

/// The menu's main job: filled, the whole width (Android `PanelPrimary`).
struct PanelPrimaryStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        Face(configuration: configuration)
    }

    private struct Face: View {
        let configuration: ButtonStyleConfiguration
        @Environment(\.isEnabled) var enabled

        var body: some View {
            configuration.label
                .font(.allo(14, .semibold))
                .multilineTextAlignment(.center)
                .foregroundColor(Pal.onPrimary)
                .padding(.horizontal, 16)
                .padding(.vertical, 8)
                .frame(maxWidth: .infinity, minHeight: 48)
                .background(Pal.primary.opacity(configuration.isPressed ? 0.8 : 1), in: PanelShape.corners)
                .contentShape(PanelShape.corners)
                .opacity(enabled ? 1 : 0.4)
        }
    }
}

/// A tonal button of the menu's one shape, for `PanelPair` (and the whole width where it stands alone in a form)
/// (Android `PanelButton`). `on`: the one of the two that goes on from here (outlined in `tint`). `danger`: it takes
/// something away. `onCard`: a card of the same tone is under it, so the next tone is used.
struct PanelButtonStyle: ButtonStyle {
    var on = false
    var tint: Color = Pal.primary
    var danger = false
    var onCard = false
    /// A state that is on (a word cut or bleeped): filled with this, the label in `fillText`.
    var fill: Color? = nil
    var fillText: Color = Pal.onPrimary

    func makeBody(configuration: Configuration) -> some View {
        Face(configuration: configuration, style: self)
    }

    private struct Face: View {
        let configuration: ButtonStyleConfiguration
        let style: PanelButtonStyle
        @Environment(\.isEnabled) var enabled

        var body: some View {
            configuration.label
                .font(.allo(14, .semibold))
                .multilineTextAlignment(.center)
                .foregroundColor(style.fill != nil ? style.fillText
                                 : (style.danger ? Pal.danger : (style.on ? style.tint : Pal.text)))
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                // (A pair gives both its buttons the taller one's height.)
                .frame(maxWidth: .infinity, minHeight: 48, maxHeight: .infinity)
                .background((style.fill ?? (style.onCard ? Pal.surface3 : Pal.surface2)).opacity(configuration.isPressed ? 0.7 : 1),
                            in: PanelShape.corners)
                .overlay(PanelShape.corners.strokeBorder(style.on && enabled ? style.tint : Color.clear, lineWidth: 1))
                .contentShape(PanelShape.corners)
                .opacity(enabled ? 1 : 0.4)
        }
    }
}

/// The quiet button that leaves a mode: outlined, the whole width (Android `PanelQuiet`).
struct PanelQuietStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.allo(14, .semibold))
            .multilineTextAlignment(.center)
            .foregroundColor(Pal.text)
            .padding(.horizontal, 16)
            .padding(.vertical, 8)
            .frame(maxWidth: .infinity, minHeight: 48)
            .overlay(PanelShape.corners.strokeBorder(Pal.outline, lineWidth: 1))
            .contentShape(PanelShape.corners)
            .opacity(configuration.isPressed ? 0.6 : 1)
    }
}

/// Equal alternatives side by side, the whole width, all as wide and as tall as each other. Where one's name does not fit
/// its share on one line (large text, a narrow screen) they go one under the other, each the whole width.
struct PanelPair<Content: View>: View {
    let content: Content
    @Environment(\.layoutDirection) private var direction

    init(@ViewBuilder content: () -> Content) {
        self.content = content()
    }

    var body: some View {
        PanelPairLayout(rtl: direction == .rightToLeft) { content }
    }
}

struct PanelPairLayout: Layout {
    var spacing: CGFloat = 8
    /// SwiftUI does not mirror a custom layout by itself (FlowLayout.swift).
    var rtl = false

    /// Whether items with these one-line widths fit side by side in equal shares of `width`.
    static func sideBySide(ideals: [CGFloat], width: CGFloat, spacing: CGFloat) -> Bool {
        let n = CGFloat(ideals.count)
        if n == 0 { return true }
        let share = (width - spacing * (n - 1)) / n
        return ideals.allSatisfy { $0 <= share + 0.5 }
    }

    /// Where the items go: side by side in equal shares (the tallest one's height), or one under the other.
    static func frames(ideals: [CGFloat], width: CGFloat, spacing: CGFloat, rtl: Bool,
                       height: (_ index: Int, _ width: CGFloat) -> CGFloat) -> [CGRect] {
        let n = ideals.count
        if n == 0 { return [] }
        if sideBySide(ideals: ideals, width: width, spacing: spacing) {
            let share = (width - spacing * CGFloat(n - 1)) / CGFloat(n)
            let tall = (0..<n).map { height($0, share) }.max() ?? 0
            return (0..<n).map { i in
                let x = CGFloat(i) * (share + spacing)
                return CGRect(x: rtl ? width - x - share : x, y: 0, width: share, height: tall)
            }
        }
        var y: CGFloat = 0
        return (0..<n).map { i in
            let h = height(i, width)
            let frame = CGRect(x: 0, y: y, width: width, height: h)
            y += h + spacing
            return frame
        }
    }

    private func frames(_ width: CGFloat, _ subviews: Subviews) -> [CGRect] {
        PanelPairLayout.frames(ideals: subviews.map { $0.sizeThatFits(.unspecified).width }, width: width,
                               spacing: spacing, rtl: rtl) { i, w in
            subviews[i].sizeThatFits(ProposedViewSize(width: w, height: nil)).height
        }
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        var width = proposal.width ?? 320
        if !width.isFinite || width <= 0 { width = 320 }
        let height = frames(width, subviews).map { $0.maxY }.max() ?? 0
        return CGSize(width: width, height: height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        for (i, f) in frames(bounds.width, subviews).enumerated() {
            subviews[i].place(at: CGPoint(x: bounds.minX + f.minX, y: bounds.minY + f.minY), anchor: .topLeading,
                              proposal: ProposedViewSize(width: f.width, height: f.height))
        }
    }
}

/// The one grouped card of a menu's actions; hairlines between them, the card's colour showing through the gaps
/// (Android `PanelActions`).
struct PanelActions<Content: View>: View {
    let content: Content

    init(@ViewBuilder content: () -> Content) {
        self.content = content()
    }

    var body: some View {
        VStack(spacing: 1) { content }
            .frame(maxWidth: .infinity)
            .background(Pal.outlineSoft)
            .clipShape(PanelShape.corners)
    }
}

/// How a row of `PanelActions` looks: the icon in the group's colour, the name at the start, a line under it. `opens`: it
/// opens another page, sheet or mode (a chevron); an action that acts at once has none. `on`: the mode it opened is open.
/// On its own only where something else is the button (a picture menu's label); elsewhere `ActionItem`.
struct ActionRowFace: View {
    var glyph: OnitGlyph? = nil
    let title: String
    var note: String? = nil
    var opens = false
    var on = false
    var danger = false
    var tint: Color = Pal.primary
    var noteColor: Color = Pal.muted
    /// The picture the row is about (a chosen image), in the icon's place.
    var thumb: AnyView? = nil
    @Environment(\.isEnabled) private var enabled

    var body: some View {
        HStack(spacing: 12) {
            if let thumb {
                thumb
            } else {
                ZStack {
                    if let glyph {
                        OnitIcon(glyph, size: 22).foregroundColor(danger ? Pal.danger : tint)
                    }
                }
                .frame(width: 24, height: 24)
                .accessibilityHidden(true)
            }
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.allo(14, .semibold))
                    .foregroundColor(danger ? Pal.danger : Pal.text)
                    .multilineTextAlignment(.leading)
                    .fixedSize(horizontal: false, vertical: true)
                if let note {
                    Text(note)
                        .font(.allo(12))
                        .foregroundColor(noteColor)
                        .multilineTextAlignment(.leading)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            if opens { OnitIcon(.keyboardArrowRight).foregroundColor(Pal.muted) }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .frame(maxWidth: .infinity, minHeight: 52, alignment: .leading)
        .opacity(enabled ? 1 : 0.4)
        .background {
            ZStack {
                Pal.surface2
                if on { tint.opacity(0.14) }
            }
        }
        .contentShape(Rectangle())
    }
}

/// A row of `PanelActions` (Android `ActionItem`).
struct ActionItem: View {
    var glyph: OnitGlyph? = nil
    let title: String
    var note: String? = nil
    var enabled = true
    var opens = false
    var on = false
    var danger = false
    var tint: Color = Pal.primary
    var noteColor: Color = Pal.muted
    var thumb: AnyView? = nil
    var identifier: String = "action"
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            ActionRowFace(glyph: glyph, title: title, note: note, opens: opens, on: on, danger: danger, tint: tint,
                          noteColor: noteColor, thumb: thumb)
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
        .accessibilityAddTraits(on ? [.isSelected] : [])
        .accessibilityIdentifier(identifier)
    }
}
