// A wrapping layout for chips and tiles: items go in a row and the row wraps onto the next line when the next item
// does not fit (the web's `flex-wrap`). The editor's panels use it wherever a row of choices could be wider than a
// phone (web/src/styles.css: only the timeline scrolls sideways; the style tabs, categories and fonts wrap).
import SwiftUI

/// Items that wrap onto new lines. `rtl`: start each line at the right edge (SwiftUI does not mirror a custom
/// layout by itself; `FlowChips` passes the reading direction).
struct FlowLayout: Layout {
    var spacing: CGFloat = 8
    var rtl = false

    /// An item's size: its natural size, but never wider than the line.
    private func size(_ s: LayoutSubview, _ width: CGFloat) -> CGSize {
        let natural = s.sizeThatFits(.unspecified)
        if natural.width <= width { return natural }
        return s.sizeThatFits(ProposedViewSize(width: width, height: nil))
    }

    private func lineWidth(_ proposal: ProposedViewSize) -> CGFloat {
        if let w = proposal.width, w.isFinite, w > 0 { return w }
        return 320
    }

    private func rows(_ width: CGFloat, _ subviews: Subviews) -> [[Int]] {
        var out: [[Int]] = [[]]
        var x: CGFloat = 0
        for (i, s) in subviews.enumerated() {
            let w = min(width, size(s, width).width)
            if x > 0 && x + w > width + 0.5 {
                out.append([])
                x = 0
            }
            out[out.count - 1].append(i)
            x += w + spacing
        }
        return out
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = lineWidth(proposal)
        var h: CGFloat = 0
        var n = 0
        for r in rows(width, subviews) where !r.isEmpty {
            let rh = r.map { size(subviews[$0], width).height }.max() ?? 0
            h += rh + spacing
            n += 1
        }
        return CGSize(width: width, height: n == 0 ? 0 : max(0, h - spacing))
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let width = bounds.width
        var y = bounds.minY
        for r in rows(width, subviews) where !r.isEmpty {
            let rh = r.map { size(subviews[$0], width).height }.max() ?? 0
            var x = rtl ? bounds.maxX : bounds.minX
            for i in r {
                var sz = size(subviews[i], width)
                sz.width = min(sz.width, width)
                let px = rtl ? x - sz.width : x
                subviews[i].place(at: CGPoint(x: px, y: y), anchor: .topLeading, proposal: ProposedViewSize(width: sz.width, height: sz.height))
                x += rtl ? -(sz.width + spacing) : (sz.width + spacing)
            }
            y += rh + spacing
        }
    }
}

/// The old name (the Subtitles panels' wrapping layout).
typealias SubsFlow = FlowLayout

/// A wrapping row of chips that follows the reading direction: use it in place of a horizontal ScrollView of chips.
struct FlowChips<Content: View>: View {
    let spacing: CGFloat
    let content: Content
    @Environment(\.layoutDirection) private var direction

    init(spacing: CGFloat = 8, @ViewBuilder content: () -> Content) {
        self.spacing = spacing
        self.content = content()
    }

    var body: some View {
        FlowLayout(spacing: spacing, rtl: direction == .rightToLeft) {
            content
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}
