// A small preview of what a template looks like: a frame in the template's shape with a blurred face in its blur style,
// a sample subtitle in its style and the watermark. An approximation drawn with SwiftUI (not the render chain): the real
// picture is only seen on a video.
import SwiftUI

enum TemplateColor {
    /// "#rrggbb" or "#rrggbbaa".
    static func color(_ hex: String) -> Color {
        var h = hex
        if h.hasPrefix("#") { h.removeFirst() }
        guard h.count == 6 || h.count == 8, let v = UInt64(h, radix: 16) else { return .white }
        if h.count == 6 {
            return Color(red: Double((v >> 16) & 255) / 255, green: Double((v >> 8) & 255) / 255, blue: Double(v & 255) / 255)
        }
        return Color(red: Double((v >> 24) & 255) / 255, green: Double((v >> 16) & 255) / 255, blue: Double((v >> 8) & 255) / 255,
                     opacity: Double(v & 255) / 255)
    }
}

struct TemplatePreviewView: View {
    let template: Template
    /// Only the picture, small (a picker card, a manager row).
    var mini = false

    private var ratio: CGFloat {
        switch template.export?.aspect ?? .original {
        case .original: return 16.0 / 9.0
        case .vertical: return 9.0 / 16.0
        case .square: return 1
        case .portrait: return 4.0 / 5.0
        }
    }

    private var style: TemplateSubStyle { return template.subs?.style ?? TemplateSubStyle.standard }

    var body: some View {
        if mini {
            stage
                .accessibilityHidden(true)
        } else {
            VStack(alignment: .leading, spacing: 6) {
                Text(L.s("תצוגה מקדימה"))
                    .font(.allo(12, .medium))
                    .foregroundColor(Pal.muted)
                stage
                    .frame(maxHeight: 188)
                    .accessibilityElement(children: .ignore)
                    .accessibilityLabel(L.s("תצוגה מקדימה"))
                    .accessibilityIdentifier("template-preview")
                Text(L.s("תצוגה משוערת. התצוגה הסופית מופיעה בסרטון."))
                    .font(.allo(11))
                    .foregroundColor(Pal.muted)
            }
        }
    }

    private var stage: some View {
        ZStack {
            LinearGradient(colors: [Color(red: 0.2, green: 0.25, blue: 0.4), Color(red: 0.1, green: 0.12, blue: 0.2)],
                           startPoint: .top, endPoint: .bottom)
            GeometryReader { geo in
                ZStack {
                    face(size: min(geo.size.width, geo.size.height) * 0.38)
                        .position(x: geo.size.width / 2, y: geo.size.height * 0.4)
                    if template.subs != nil {
                        Text(L.s("כך ייראו הכתוביות"))
                            .font(.system(size: (mini ? 0.55 : 1) * max(10, 14 * CGFloat(style.size)), weight: style.weight > 0.5 ? .bold : .semibold))
                            .lineLimit(1)
                            .minimumScaleFactor(0.5)
                            .foregroundColor(TemplateColor.color(style.color))
                            .shadow(color: style.shadow ? .black.opacity(0.8) : .clear, radius: 2)
                            .padding(.horizontal, mini ? 2 : 6)
                            .padding(.vertical, 2)
                            .background(style.box ? TemplateColor.color(style.boxColor) : Color.clear)
                            .position(x: geo.size.width / 2, y: geo.size.height * CGFloat(min(0.95, max(0.05, style.position))))
                    }
                    if let w = template.export?.watermark, w.isOn, !w.text.isEmpty {
                        Text(w.text)
                            .font(.system(size: mini ? 7 : 11, weight: .semibold))
                            .lineLimit(1)
                            .foregroundColor(TemplateColor.color(w.color).opacity(w.opacity))
                            .padding(mini ? 3 : 6)
                            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomTrailing)
                    }
                }
            }
        }
        .aspectRatio(ratio, contentMode: .fit)
        .clipShape(RoundedRectangle(cornerRadius: mini ? 6 : 12, style: .continuous))
        .environment(\.layoutDirection, .leftToRight)
    }

    @ViewBuilder
    private func face(size: CGFloat) -> some View {
        let strength = CGFloat(template.blur?.strength ?? 0.6)
        let off = template.blur?.none == true || template.blur == nil
        let mode = template.blur?.mode ?? .blur
        ZStack {
            Circle().fill(Color(red: 0.93, green: 0.76, blue: 0.62))
            if off {
                Circle().fill(Color(red: 0.2, green: 0.2, blue: 0.2)).frame(width: size * 0.12).offset(x: -size * 0.15, y: -size * 0.05)
                Circle().fill(Color(red: 0.2, green: 0.2, blue: 0.2)).frame(width: size * 0.12).offset(x: size * 0.15, y: -size * 0.05)
            } else {
                switch mode {
                case .blur:
                    Circle().fill(Color.white.opacity(0.25)).blur(radius: 4 + 10 * strength)
                case .pixelate:
                    Image(systemName: "squareshape.split.3x3")
                        .resizable()
                        .scaledToFit()
                        .foregroundColor(Color.black.opacity(0.35))
                        .padding(size * 0.12)
                case .solid:
                    Circle().fill(Color.black)
                }
            }
        }
        .frame(width: size, height: size)
        .blur(radius: !off && mode == .blur ? 3 + 8 * strength : 0)
        .clipShape(Circle())
    }
}
