import SwiftUI

/// m:ss.s
func clockString(_ t: Double) -> String {
    let total = max(0, t)
    let m = Int(total) / 60
    let s = total - Double(m * 60)
    return String(format: "%d:%04.1f", m, s)
}

/// The time and the length, the previous frame, play, the next frame, the timeline's zoom (A/ui/EditorScreen.kt
/// `Transport`). Left to right in any language. The times are the source's, as the timeline's ruler.
struct TransportBar: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var player: PlayerController
    @ObservedObject var zoom: TimelineZoom

    var body: some View {
        ZStack {
            HStack(spacing: 0) {
                (Text(clockString(model.sourceTime)).font(.allo(12, .bold)).foregroundColor(Pal.text)
                    + Text(" / " + clockString(model.sourceDuration)))
                    .font(.allo(12))
                    .monospacedDigit()
                    .foregroundColor(Pal.muted)
                    .lineLimit(1)
                Spacer(minLength: 0)
                Button { zoomBy(1 / 1.6) } label: {
                    Image(systemName: "minus.magnifyingglass").font(.system(size: 18))
                        .frame(width: 40, height: 44)
                }
                .accessibilityLabel(L.s("הקטן את ציר הזמן"))
                .accessibilityIdentifier("zoom-out")
                Button { zoomBy(1.6) } label: {
                    Image(systemName: "plus.magnifyingglass").font(.system(size: 18))
                        .frame(width: 40, height: 44)
                }
                .accessibilityLabel(L.s("הגדל את ציר הזמן"))
                .accessibilityIdentifier("zoom-in")
            }
            HStack(spacing: 4) {
                Button { model.step(-1) } label: {
                    Image(systemName: "chevron.left").font(.system(size: 19, weight: .semibold))
                        .frame(width: 44, height: 44)
                }
                .accessibilityLabel(L.s("פריים קודם"))
                .accessibilityIdentifier("transport-prev")
                Button { player.toggle() } label: {
                    Image(systemName: player.isPlaying ? "pause.fill" : "play.fill")
                        .font(.system(size: 20))
                        .frame(width: 44, height: 44)
                        .overlay(Circle().strokeBorder(Pal.outline, lineWidth: 1.5))
                        .contentShape(Circle())
                }
                .accessibilityLabel(player.isPlaying ? L.s("השהה") : L.s("נגן"))
                .accessibilityIdentifier("transport-play")
                Button { model.step(1) } label: {
                    Image(systemName: "chevron.right").font(.system(size: 19, weight: .semibold))
                        .frame(width: 44, height: 44)
                }
                .accessibilityLabel(L.s("פריים הבא"))
                .accessibilityIdentifier("transport-next")
            }
        }
        .foregroundColor(Pal.text)
        .frame(height: EditorSheetSpec.transport)
        .environment(\.layoutDirection, .leftToRight)
    }

    private func zoomBy(_ f: CGFloat) {
        zoom.fitted = true
        withAnimation(.easeOut(duration: 0.18)) { zoom.set(zoom.pxPerSec * f) }
    }
}
