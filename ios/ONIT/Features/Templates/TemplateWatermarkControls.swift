// The watermark of a template: none, text or logo, with the same controls as the picture panel's watermark card
// (Features/Picture/PictureWatermarkCard), over the template's own values. A logo is kept in the template as a data URL.
import SwiftUI
import UIKit

struct TemplateWatermarkControls: View {
    @Binding var mark: TemplateWatermark
    /// None, text or logo: what is chosen here (a logo is chosen before its picture is).
    @State private var kind: Int
    /// The text to bring back when "text" is chosen again.
    @State private var lastText: String
    @State private var failed = false
    @FocusState private var typing: Bool

    init(mark: Binding<TemplateWatermark>) {
        _mark = mark
        let w = mark.wrappedValue
        _kind = State(initialValue: w.image != nil ? 2 : (w.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? 0 : 1))
        _lastText = State(initialValue: w.text)
    }

    private func choose(_ k: Int) {
        kind = k
        typing = false
        if !mark.text.isEmpty { lastText = mark.text }
        switch k {
        case 0:
            mark.text = ""
            mark.image = nil
        case 1:
            mark.image = nil
            mark.text = lastText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "@" : lastText
        default:
            if mark.image == nil { mark.image = TemplateImages.dataURL(file: PictureStore.lastLogo, png: true) }
        }
    }

    /// The picked logo as a PNG data URL, its long side at most 512 pixels.
    static func logoDataURL(_ data: Data) -> String? {
        guard let image = UIImage(data: data), image.size.width > 0, image.size.height > 0 else { return nil }
        let scale = min(1, 512 / max(image.size.width * image.scale, image.size.height * image.scale))
        let size = CGSize(width: max(1, (image.size.width * image.scale * scale).rounded()),
                          height: max(1, (image.size.height * image.scale * scale).rounded()))
        let format = UIGraphicsImageRendererFormat.default()
        format.scale = 1
        format.opaque = false
        let small = UIGraphicsImageRenderer(size: size, format: format).image { _ in image.draw(in: CGRect(origin: .zero, size: size)) }
        guard let png = small.pngData() else { return nil }
        return "data:image/png;base64," + png.base64EncodedString()
    }

    private func importLogo(_ data: Data) {
        guard let url = TemplateWatermarkControls.logoDataURL(data) else {
            failed = true
            return
        }
        failed = false
        mark.image = url
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            OnitSegmented(items: [(0, L.s("בלי")), (1, L.s("טקסט")), (2, L.s("לוגו"))], selected: kind,
                          identifier: "template-wm-mode",
                          ids: ["template-wm-none", "template-wm-text-mode", "template-wm-logo-mode"]) { choose($0) }
            if kind == 1 { textField }
            if kind == 2 { logoRow }
            if kind != 0 {
                HStack(alignment: .top, spacing: 14) {
                    VStack(spacing: 4) {
                        valueSlider(L.s("גודל"), value: $mark.size, range: 0.5...3, id: "template-wm-size")
                        valueSlider(L.s("שקיפות"), value: $mark.opacity, range: 0.15...1, id: "template-wm-opacity")
                    }
                    VStack(spacing: 4) {
                        Text(L.s("מיקום")).font(.allo(14, .semibold))
                        positions
                    }
                }
            }
            if kind == 1 {
                fontRows
                Text(L.s("צבע")).font(.allo(14, .semibold))
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 38), spacing: 2)], alignment: .leading, spacing: 2) {
                    ForEach(PictureWatermarkCard.colors, id: \.self) { c in
                        PictureSwatch(hex: c, selected: mark.color.lowercased() == c) { mark.color = c }
                    }
                }
                Text(L.s("בולטות")).font(.allo(14, .semibold))
                OnitSegmented(items: [(PictureWmLook.plain, L.s("רגיל")), (.shadow, L.s("צל")),
                                      (.outline, L.s("קו מתאר")), (.box, L.s("רקע\u{200F}"))],
                              selected: mark.look, identifier: "template-wm-look") { mark.look = $0 }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("template-watermark")
    }

    private var textField: some View {
        TextField(L.s("הטקסט"), text: Binding<String>(get: { mark.text }, set: { mark.text = String($0.prefix(40)) }))
            .focused($typing)
            .onitField(focused: typing)
            .submitLabel(.done)
            .accessibilityIdentifier("template-wm-text")
    }

    private var logo: UIImage? {
        guard let url = mark.image, let data = TemplateImages.data(of: url) else { return nil }
        return UIImage(data: data)
    }

    private var logoRow: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 12) {
                Group {
                    if let image = logo {
                        Image(uiImage: image).resizable().scaledToFit()
                    } else {
                        OnitIcon(.background).foregroundColor(Pal.muted)
                    }
                }
                .frame(width: 56, height: 56)
                .background(Color(red: 0.227, green: 0.247, blue: 0.294), in: RoundedRectangle(cornerRadius: 8, style: .continuous))
                PictureImageMenu(onData: importLogo) {
                    PictureOutlinedLabel(title: mark.image == nil ? L.s("בחר תמונה") : L.s("החלף תמונה"))
                }
                .accessibilityIdentifier("template-wm-image")
                Spacer(minLength: 0)
            }
            if failed { Text(L.s("משהו השתבש")).font(.allo(12)).foregroundColor(Pal.danger) }
        }
    }

    private func valueSlider(_ title: String, value: Binding<Double>, range: ClosedRange<Double>, id: String) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title).font(.allo(14, .semibold))
            HStack(spacing: 6) {
                OnitSlider(value: value, range: range)
                    .accessibilityLabel(title)
                    .accessibilityIdentifier(id)
                Text("\(Int((value.wrappedValue * 100).rounded()))%")
                    .font(.allo(12))
                    .monospacedDigit()
                    .foregroundColor(Pal.muted)
                    .environment(\.layoutDirection, .leftToRight)
                    .frame(width: 44)
            }
        }
    }

    private var positions: some View {
        VStack(spacing: 0) {
            ForEach(0..<3, id: \.self) { row in
                HStack(spacing: 0) {
                    ForEach(0..<3, id: \.self) { col in
                        let p = PictureWatermarkLayout.positions[row * 3 + col]
                        Button { mark.position = p } label: {
                            Circle()
                                .fill(mark.position == p ? Pal.primary : Pal.muted.opacity(0.45))
                                .frame(width: mark.position == p ? 14 : 8, height: mark.position == p ? 14 : 8)
                                .frame(width: 33, height: 23)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(p.rawValue)
                        .accessibilityAddTraits(mark.position == p ? .isSelected : [])
                    }
                }
            }
        }
        .padding(4)
        .background(Pal.surface3, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 10, style: .continuous).strokeBorder(Pal.outlineSoft, lineWidth: 1))
        // Left and right as on the video, in any language.
        .environment(\.layoutDirection, .leftToRight)
        .accessibilityIdentifier("template-wm-positions")
    }

    @ViewBuilder
    private var fontRows: some View {
        Text(L.s("פונט")).font(.allo(14, .semibold))
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 84), spacing: 8)], alignment: .leading, spacing: 8) {
            ForEach(PictureFonts.all, id: \.id) { f in
                Button {
                    mark.font = f.id
                    mark.weight = 0
                } label: {
                    VStack(spacing: 0) {
                        Text("אבג Ab")
                            .font(Font(PictureFonts.ctFont(id: f.id, weight: 0, size: 18)))
                            .lineLimit(1)
                            .minimumScaleFactor(0.7)
                        Text(f.id == "system" ? L.s("של המכשיר") : f.label)
                            .font(.allo(11))
                            .foregroundColor(Pal.muted)
                            .lineLimit(1)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 8)
                    .padding(.horizontal, 4)
                    .foregroundColor(Pal.text)
                    .background(Pal.surface2, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .strokeBorder(mark.font == f.id ? Pal.primary : Pal.outlineSoft, lineWidth: mark.font == f.id ? 2.5 : 1))
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(mark.font == f.id ? .isSelected : [])
                .accessibilityIdentifier("template-wm-font-\(f.id)")
            }
        }
        if let f = PictureFonts.entry(mark.font), let lo = f.min, let hi = f.max {
            HStack(spacing: 10) {
                Text(L.s("עובי")).font(.allo(14)).lineLimit(1).minimumScaleFactor(0.7).frame(width: 64, alignment: .leading)
                OnitSlider(value: Binding<Double>(
                    get: { Double(PictureFonts.effectiveWeight(id: mark.font, weight: Int(mark.weight))) },
                    set: { mark.weight = $0.rounded() }), range: Double(lo)...Double(hi))
                    .accessibilityLabel(L.s("עובי"))
            }
        }
    }
}
