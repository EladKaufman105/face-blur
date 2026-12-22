// The Style tab: ready-made looks, the font, size, colors, outline / shadow / glow / box, position and the per-word effect.
// Every control is one undo step (a slider: one step per drag). The picture shows the result: the burn-in is the preview.
import SwiftUI

struct SubsStyleView: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var session: SubsSession

    private var style: SubsStyle { model.edit.subsValue.style }

    private func set(_ label: String, _ change: @escaping (inout SubsStyle) -> Void) {
        session.setStyle(model, label, change)
    }

    private static func live(_ e: inout EditModel, _ change: (inout SubsStyle) -> Void) {
        var s = e.subs ?? SubsEdit()
        change(&s.style)
        s.touch()
        e.subs = s
    }

    var body: some View {
        VStack(spacing: 12) {
            presetsCard
            fontCard
            sizeCard
            colorsCard
            SubsSpeakColorsCard(model: model, session: session)
            lookCard
            effectCard
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("subs-style")
    }

    // MARK: presets

    private var presetsCard: some View {
        PanelCard {
            Text(L.s("סגנון")).font(.allo(16, .semibold, relativeTo: .headline))
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(Array(SubsPresets.all.indices), id: \.self) { i in
                        let p = SubsPresets.all[i]
                        SubsChip(title: L.s(p.name), on: matches(p.style), identifier: "subs-preset-\(i)") {
                            let cur = style
                            set(L.s("סגנון")) { $0 = SubsPresets.applying(p.style, over: cur) }
                        }
                    }
                }
            }
        }
    }

    private func matches(_ p: SubsStyle) -> Bool {
        var a = style, b = p
        a.maskBleeped = true; b.maskBleeped = true
        a.show = .src; b.show = .src
        a.speakerColors = nil; b.speakerColors = nil
        return a == b
    }

    // MARK: font

    private var fontCard: some View {
        PanelCard {
            Text(L.s("גופן")).font(.allo(16, .semibold, relativeTo: .headline))
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(Array(SubsFonts.all.indices), id: \.self) { i in
                        let f = SubsFonts.all[i]
                        SubsChip(title: f.id == "system" ? L.s("מערכת") : f.label, on: style.font == f.id, identifier: "subs-font-\(f.id)") {
                            set(L.s("גופן")) { $0.font = f.id }
                        }
                    }
                }
            }
            .environment(\.layoutDirection, .leftToRight)
            if let f = SubsFonts.info(style.font), f.weight > 0 {
                row(L.s("עובי")) {
                    GestureSlider(model: model, label: L.s("עובי"), value: Double(SubsFonts.weight(style)), range: Double(f.min)...Double(f.max)) { e, v in
                        SubsStyleView.live(&e) { $0.weight = Int(v.rounded()) }
                    }
                    .accessibilityIdentifier("subs-weight")
                }
            }
        }
    }

    // MARK: size and position

    private var sizeCard: some View {
        PanelCard {
            row(L.s("גודל")) {
                GestureSlider(model: model, label: L.s("גודל"), value: style.size, range: 0.5...2.5) { e, v in
                    SubsStyleView.live(&e) { $0.size = v }
                }
                .accessibilityIdentifier("subs-size")
            }
            row(L.s("מיקום")) {
                GestureSlider(model: model, label: L.s("מיקום"), value: style.position, range: 0.05...0.95) { e, v in
                    SubsStyleView.live(&e) { $0.position = min(0.95, max(0.05, v)) }
                }
                .accessibilityIdentifier("subs-position")
            }
        }
    }

    private func row<Content: View>(_ title: String, @ViewBuilder _ content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title).font(.allo(13)).foregroundColor(Pal.muted)
            content()
        }
    }

    // MARK: colors

    private var colorsCard: some View {
        PanelCard {
            colorRow(L.s("צבע הטקסט"), current: style.color, id: "color") { c in set(L.s("צבע הטקסט")) { $0.color = c } }
            colorRow(L.s("צבע ההדגשה"), current: style.accent, id: "accent") { c in set(L.s("צבע ההדגשה")) { $0.accent = c } }
            colorRow(L.s("צבע המסגרת"), current: style.outlineColor, id: "outline") { c in set(L.s("צבע המסגרת")) { $0.outlineColor = c } }
        }
    }

    private func colorRow(_ title: String, current: String, id: String, pick: @escaping (String) -> Void) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title).font(.allo(13)).foregroundColor(Pal.muted)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 10) {
                    ForEach(SubsPresets.colors, id: \.self) { hex in
                        Button(action: { pick(hex) }) {
                            Circle()
                                .fill(Color(SubsDraw.color(hex)))
                                .frame(width: 30, height: 30)
                                .overlay(Circle().stroke(current.lowercased() == hex ? Pal.text : Pal.outline, lineWidth: current.lowercased() == hex ? 3 : 1))
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(hex)
                        .accessibilityAddTraits(current.lowercased() == hex ? [.isSelected] : [])
                        .accessibilityIdentifier("subs-\(id)-\(hex.dropFirst())")
                    }
                }
                .padding(2)
            }
            .environment(\.layoutDirection, .leftToRight)
        }
    }

    // MARK: outline, shadow, glow, box

    private var lookCard: some View {
        PanelCard {
            row(L.s("עובי המסגרת")) {
                GestureSlider(model: model, label: L.s("עובי המסגרת"), value: style.outline, range: 0...0.4) { e, v in
                    SubsStyleView.live(&e) { $0.outline = v }
                }
                .accessibilityIdentifier("subs-outline")
            }
            SubsSwitchRow(title: L.s("צל"), on: style.shadow, identifier: "subs-shadow") { on in set(L.s("צל")) { $0.shadow = on } }
            SubsSwitchRow(title: L.s("זוהר"), on: style.glow, identifier: "subs-glow") { on in set(L.s("זוהר")) { $0.glow = on } }
            SubsSwitchRow(title: L.s("רקע"), on: style.box, identifier: "subs-box") { on in set(L.s("רקע")) { $0.box = on } }
            if style.box {
                colorRow(L.s("צבע הרקע"), current: String(style.boxColor.prefix(7)).lowercased(), id: "box") { c in
                    set(L.s("צבע הרקע")) { $0.boxColor = c + "b8" }
                }
            }
        }
    }

    // MARK: effect

    private var effectCard: some View {
        PanelCard {
            Text(L.s("אפקט")).font(.allo(16, .semibold, relativeTo: .headline))
            SubsFlow(rtl: false) {
                ForEach(Array(SubsPresets.effects.indices), id: \.self) { i in
                    let e = SubsPresets.effects[i]
                    SubsChip(title: L.s(e.name), on: style.effect == e.id, identifier: "subs-effect-\(e.id)") {
                        set(L.s("אפקט")) { $0.effect = e.id }
                    }
                }
            }
        }
    }
}
