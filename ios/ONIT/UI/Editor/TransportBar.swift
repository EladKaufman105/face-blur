import SwiftUI

/// m:ss.s
func clockString(_ t: Double) -> String {
    let total = max(0, t)
    let m = Int(total) / 60
    let s = total - Double(m * 60)
    return String(format: "%d:%04.1f", m, s)
}

/// The time, the previous frame, play, the next frame, the length. Left to right in any language.
struct TransportBar: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var player: PlayerController

    var body: some View {
        HStack(spacing: 0) {
            Text(clockString(player.time))
                .font(.allo(12))
                .monospacedDigit()
                .foregroundColor(Pal.muted)
                .frame(width: 64, alignment: .leading)
            Spacer(minLength: 0)
            HStack(spacing: 22) {
                Button { model.step(-1) } label: {
                    Image(systemName: "backward.frame.fill").font(.system(size: 19))
                        .frame(width: 44, height: 44)
                }
                .accessibilityLabel("-1")
                .accessibilityIdentifier("transport-prev")
                Button { player.toggle() } label: {
                    Image(systemName: player.isPlaying ? "pause.fill" : "play.fill")
                        .font(.system(size: 25))
                        .frame(width: 52, height: 44)
                }
                .accessibilityIdentifier("transport-play")
                Button { model.step(1) } label: {
                    Image(systemName: "forward.frame.fill").font(.system(size: 19))
                        .frame(width: 44, height: 44)
                }
                .accessibilityLabel("+1")
                .accessibilityIdentifier("transport-next")
            }
            .foregroundColor(Pal.text)
            Spacer(minLength: 0)
            Text(clockString(player.duration))
                .font(.allo(12))
                .monospacedDigit()
                .foregroundColor(Pal.muted)
                .frame(width: 64, alignment: .trailing)
        }
        .environment(\.layoutDirection, .leftToRight)
    }
}
