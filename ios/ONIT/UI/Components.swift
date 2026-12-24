// The one set of controls, as the Android app draws them (ios/DESIGN.md): segmented choice, chip, switch, text field,
// slider, progress bar, spinner, swatch, dropdown menu, close button. The dialog is in OnitDialog.swift, the buttons
// in App/Theme.swift. Everything follows the layout direction. Don't use the system controls beside these.
import SwiftUI
import UIKit

// MARK: fold (Android `Fold`)

/// A closed section: its name, what is chosen in it, and an arrow; a tap opens it.
struct OnitFold<Content: View>: View {
    let title: String
    var value: String = ""
    @Binding var open: Bool
    var identifier = "fold"
    @ViewBuilder let content: () -> Content

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Button {
                withAnimation(.easeOut(duration: 0.2)) { open.toggle() }
            } label: {
                HStack(spacing: 8) {
                    Text(title).font(.allo(14, .semibold))
                    Text(value)
                        .font(.allo(12))
                        .foregroundColor(Pal.muted)
                        .lineLimit(1)
                        .frame(maxWidth: .infinity, alignment: .trailing)
                    OnitIcon(.keyboardArrowDown, size: 20)
                        .foregroundColor(Pal.muted)
                        .rotationEffect(.degrees(open ? 180 : 0))
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .frame(minHeight: 48)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityAddTraits(.isHeader)
            .accessibilityIdentifier(identifier)
            if open {
                VStack(alignment: .leading, spacing: 12) { content() }
                    .padding(.horizontal, 12)
                    .padding(.bottom, 12)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
        .background(Pal.surface2, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
    }
}

// MARK: segmented choice (Android `Segments`)

/// A track with a marker that slides to the chosen option. One of 2 to 4 choices.
struct OnitSegmented<T: Hashable>: View {
    let items: [(T, String)]
    let selected: T
    /// The row's identifier; a segment is "identifier-index" unless `ids` names it.
    var identifier: String = "segments"
    var ids: [String]? = nil
    var isOff: (T) -> Bool = { _ in false }
    let choose: (T) -> Void

    @Namespace var space

    var body: some View {
        HStack(spacing: 0) {
            ForEach(items.indices, id: \.self) { i in
                segment(i)
            }
        }
        .padding(4)
        .frame(height: 44)
        .background(Pal.surface2, in: PanelShape.corners)
        .animation(.spring(response: 0.3, dampingFraction: 0.8), value: selected)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(identifier)
    }

    private func segment(_ i: Int) -> some View {
        let item = items[i]
        let on = item.0 == selected
        return Button { choose(item.0) } label: {
            Text(item.1)
                .font(.allo(13, .bold))
                .lineLimit(1)
                .minimumScaleFactor(0.7)
                .foregroundColor(on ? Pal.text : Pal.muted)
                .padding(.horizontal, 2)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background {
                    if on {
                        PanelShape.innerCorners
                            .fill(Pal.surface)
                            .overlay(PanelShape.innerCorners.strokeBorder(Pal.outline, lineWidth: 1))
                            .matchedGeometryEffect(id: "pill", in: space)
                    }
                }
                .contentShape(PanelShape.innerCorners)
        }
        .buttonStyle(.plain)
        .disabled(isOff(item.0))
        .opacity(isOff(item.0) ? 0.4 : 1)
        .accessibilityAddTraits(on ? .isSelected : [])
        .accessibilityIdentifier(ids?[i] ?? "\(identifier)-\(i)")
    }
}

// MARK: chip (Android Material `FilterChip`)

/// A choice among many, in a wrapping row (`FlowChips`): outlined, filled when chosen.
struct OnitChip: View {
    let title: String
    var on = false
    var identifier: String? = nil
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(title)
                .font(.allo(14, .semibold))
                .lineLimit(1)
                .padding(.horizontal, 14)
                .frame(minHeight: 32)
                .foregroundColor(on ? Pal.text : Pal.muted)
                .background(on ? Pal.surface3 : Color.clear, in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                .overlay(RoundedRectangle(cornerRadius: 8, style: .continuous)
                    .strokeBorder(on ? Color.clear : Pal.outlineSoft, lineWidth: 1))
                .padding(.vertical, 2)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(on ? [.isSelected] : [])
        .accessibilityIdentifier(identifier ?? "chip")
    }
}

// MARK: switch (Android Material `Switch`)

/// The label at the start, the switch at the end of the row (so at the left in Hebrew), as Android's `SwitchRow`.
struct OnitSwitchStyle: ToggleStyle {
    func makeBody(configuration: Configuration) -> some View {
        OnitSwitchBody(configuration: configuration)
    }
}

private struct OnitSwitchBody: View {
    let configuration: ToggleStyleConfiguration
    @Environment(\.isEnabled) var enabled

    var body: some View {
        let on = configuration.isOn
        Button {
            configuration.isOn.toggle()
        } label: {
            HStack(spacing: 12) {
                configuration.label
                    .frame(maxWidth: .infinity, alignment: .leading)
                ZStack(alignment: on ? .trailing : .leading) {
                    Capsule()
                        .fill(on ? Pal.primary : Pal.surface3)
                        .overlay(Capsule().strokeBorder(on ? Color.clear : Pal.outline, lineWidth: 2))
                    Circle()
                        .fill(on ? Pal.onPrimary : Pal.outline)
                        .frame(width: on ? 24 : 16, height: on ? 24 : 16)
                        .padding(.horizontal, on ? 4 : 8)
                }
                .frame(width: 52, height: 32)
                .animation(.easeOut(duration: 0.18), value: on)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .opacity(enabled ? 1 : 0.4)
        .accessibilityAddTraits(.isToggle)
        .accessibilityValue(on ? "1" : "0")
    }
}

// MARK: text field (Android `OutlinedTextField`)

extension View {
    /// The outlined box of a text field or a text editor; the border is the primary's while typed in.
    func onitField(focused: Bool = false) -> some View {
        self.font(.allo(16))
            .foregroundColor(Pal.text)
            .padding(.horizontal, 14)
            .padding(.vertical, 8)
            .frame(minHeight: 48)
            .overlay(RoundedRectangle(cornerRadius: 8, style: .continuous)
                .strokeBorder(focused ? Pal.primary : Pal.outline, lineWidth: focused ? 2 : 1))
    }
}

// MARK: slider (Android Material3 `Slider`)

/// A thick rounded track with a bar for a thumb. A UISlider underneath (its touches, scrolling and accessibility
/// are the system's). It fills from the start of the reading direction, as Android's does.
struct OnitSlider: UIViewRepresentable {
    @Binding var value: Double
    let range: ClosedRange<Double>
    var step: Double = 0
    var onEditingChanged: (Bool) -> Void = { _ in }

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIView(context: Context) -> UISlider {
        let s = OnitUISlider()
        s.addTarget(context.coordinator, action: #selector(Coordinator.began(_:)), for: .touchDown)
        s.addTarget(context.coordinator, action: #selector(Coordinator.changed(_:)), for: .valueChanged)
        s.addTarget(context.coordinator, action: #selector(Coordinator.ended(_:)), for: [.touchUpInside, .touchUpOutside, .touchCancel])
        s.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        return s
    }

    func updateUIView(_ slider: UISlider, context: Context) {
        context.coordinator.parent = self
        let rtl = context.environment.layoutDirection == .rightToLeft
        slider.semanticContentAttribute = rtl ? .forceRightToLeft : .forceLeftToRight
        slider.isEnabled = context.environment.isEnabled
        slider.minimumValue = Float(range.lowerBound)
        slider.maximumValue = Float(range.upperBound)
        if !slider.isTracking { slider.value = Float(value) }
        (slider as? OnitUISlider)?.paint(dark: context.environment.colorScheme == .dark)
    }

    func sizeThatFits(_ proposal: ProposedViewSize, uiView: UISlider, context: Context) -> CGSize? {
        var width = proposal.width ?? 200
        if !width.isFinite { width = 200 }
        return CGSize(width: width, height: 44)
    }

    final class Coordinator: NSObject {
        var parent: OnitSlider
        private var editing = false

        init(_ parent: OnitSlider) { self.parent = parent }

        @objc func began(_ s: UISlider) {
            editing = true
            parent.onEditingChanged(true)
        }

        @objc func changed(_ s: UISlider) {
            var v = Double(s.value)
            if parent.step > 0 {
                let low = parent.range.lowerBound
                v = min(parent.range.upperBound, low + ((v - low) / parent.step).rounded() * parent.step)
                s.value = Float(v)
            }
            // An accessibility adjustment comes without a drag: its own begin and end.
            let alone = !editing && !s.isTracking
            if alone { parent.onEditingChanged(true) }
            parent.value = v
            if alone { parent.onEditingChanged(false) }
        }

        @objc func ended(_ s: UISlider) {
            guard editing else { return }
            editing = false
            parent.onEditingChanged(false)
        }
    }
}

private final class OnitUISlider: UISlider {
    private var painted: Bool?

    override func trackRect(forBounds bounds: CGRect) -> CGRect {
        CGRect(x: bounds.minX, y: bounds.midY - 8, width: bounds.width, height: 16)
    }

    func paint(dark: Bool) {
        if painted == dark { return }
        painted = dark
        let traits = UITraitCollection(userInterfaceStyle: dark ? .dark : .light)
        let primary = UIColor(Pal.primary).resolvedColor(with: traits)
        let rest = UIColor(Pal.surface3).resolvedColor(with: traits)
        setMinimumTrackImage(OnitUISlider.track(primary), for: .normal)
        setMaximumTrackImage(OnitUISlider.track(rest), for: .normal)
        let thumb = UIGraphicsImageRenderer(size: CGSize(width: 16, height: 44)).image { _ in
            primary.setFill()
            UIBezierPath(roundedRect: CGRect(x: 6, y: 0, width: 4, height: 44), cornerRadius: 2).fill()
        }
        setThumbImage(thumb, for: .normal)
        setThumbImage(thumb, for: .highlighted)
    }

    private static func track(_ color: UIColor) -> UIImage {
        UIGraphicsImageRenderer(size: CGSize(width: 17, height: 16)).image { _ in
            color.setFill()
            UIBezierPath(roundedRect: CGRect(x: 0, y: 0, width: 17, height: 16), cornerRadius: 8).fill()
        }
        .resizableImage(withCapInsets: UIEdgeInsets(top: 0, left: 8, bottom: 0, right: 8))
    }
}

// MARK: progress (Android `LinearProgressIndicator`, `CircularProgressIndicator`)

struct OnitProgressBar: View {
    let value: Double
    var color: Color = Pal.primary

    var body: some View {
        let v = value.isFinite ? min(1, max(0, value)) : 0
        GeometryReader { geo in
            ZStack(alignment: .leading) {
                Capsule().fill(Pal.surface3)
                Capsule().fill(color).frame(width: geo.size.width * CGFloat(v))
            }
            .frame(width: geo.size.width, height: 4)
        }
        .frame(height: 4)
        .accessibilityElement()
        .accessibilityValue("\(Int((v * 100).rounded()))%")
        .accessibilityAddTraits(.updatesFrequently)
    }
}

struct OnitSpinner: View {
    var color: Color = Pal.primary
    @State var turning = false

    var body: some View {
        Circle()
            .trim(from: 0, to: 0.72)
            .stroke(color, style: StrokeStyle(lineWidth: 2, lineCap: .round))
            .frame(width: 18, height: 18)
            .rotationEffect(.degrees(turning ? 360 : 0))
            .animation(.linear(duration: 0.9).repeatForever(autoreverses: false), value: turning)
            .onAppear { turning = true }
            .accessibilityAddTraits(.updatesFrequently)
    }
}

// MARK: colour swatch (Android `Swatches`)

/// A round colour; the chosen one has a thick primary ring.
struct OnitSwatch: View {
    let color: Color
    let selected: Bool

    var body: some View {
        Circle()
            .fill(color)
            .frame(width: 34, height: 34)
            .overlay(Circle().strokeBorder(selected ? Pal.primary : Color.gray.opacity(0.5), lineWidth: selected ? 3 : 1))
    }
}

// MARK: dropdown menu (Android `DropdownMenu`)

/// A button that opens a small panel of rows. A row's action is run after the panel is gone (an action that opens a
/// sheet or a picker would otherwise be refused while the panel is still up).
struct OnitMenu<Label: View, Content: View>: View {
    let content: (_ pick: @escaping (@escaping () -> Void) -> Void) -> Content
    let label: Label

    @State private var open = false
    @State private var pending: (() -> Void)?
    @Environment(\.layoutDirection) private var direction

    init(@ViewBuilder content: @escaping (_ pick: @escaping (@escaping () -> Void) -> Void) -> Content,
         @ViewBuilder label: () -> Label) {
        self.content = content
        self.label = label()
    }

    var body: some View {
        Button { open = true } label: { label }
            .popover(isPresented: $open) {
                VStack(alignment: .leading, spacing: 0) {
                    content { action in
                        pending = action
                        open = false
                    }
                }
                .padding(.vertical, 8)
                .frame(minWidth: 240, alignment: .leading)
                .fixedSize(horizontal: false, vertical: true)
                .foregroundColor(Pal.text)
                .environment(\.layoutDirection, direction)
                .presentationCompactAdaptation(.popover)
                .presentationBackground(Pal.surface2)
                .onDisappear {
                    let action = pending
                    pending = nil
                    DispatchQueue.main.async { action?() }
                }
            }
    }
}

struct OnitMenuItem: View {
    let title: String
    let glyph: OnitGlyph
    var on = false
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 12) {
                OnitIcon(glyph)
                    .foregroundColor(on ? Pal.primary : Pal.text)
                    .frame(width: 24)
                Text(title).font(.allo(16))
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 16)
            .frame(minHeight: 48)
            .background(on ? Pal.primary.opacity(0.14) : Color.clear)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(on ? .isSelected : [])
    }
}

// MARK: close button (Android `IconButton(Icons.Filled.Close)`)

struct OnitCloseButton: View {
    let label: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            OnitIcon(.close, size: 24)
                .foregroundColor(Pal.muted)
                .frame(width: 44, height: 44)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(label)
    }
}
