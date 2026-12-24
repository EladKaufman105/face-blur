// The full-screen preview (A/ui/FullPreview.kt): the editor's own player fills the screen on black and shows what is
// exported, with no outlines, handles or safe zone. Play / pause, a seek bar with the time, and exit; the controls
// hide by themselves while it plays.
import SwiftUI

struct FullPreview: View {
    @ObservedObject var model: EditorModel
    @ObservedObject var player: PlayerController
    @ObservedObject var faces: FacesSession

    @State private var shown = true
    @State private var touches = 0

    /// What must be said over the picture about faces that are not blurred (never silent on an unfinished detection).
    static func warning(edit: FacesEdit, notice: FacesPreviewNotice) -> String? {
        if notice == .notYetBlurred { return L.s("הפנים עוד לא טושטשו · הטשטוש יופיע בסיום") }
        if edit.faceBlurPending { return L.s("הזיהוי לא הסתיים: הפנים לא מטושטשות") }
        return nil
    }

    var body: some View {
        let notice = FacesPreviewNotice.of(edit: model.edit.faces, running: faces.isRunning,
                                           awaitingBlurredFrame: faces.awaitingBlurredFrame, outlinesOnly: false)
        ZStack {
            Color.black.ignoresSafeArea()
            PlayerView(player: player.player)
                .contentShape(Rectangle())
                .onTapGesture {
                    shown.toggle()
                    touches += 1
                }
            if faces.awaitingBlurredFrame && model.edit.faces.blurOn {
                FacesPreparingCover()
                    .ignoresSafeArea()
                    .onTapGesture {
                        shown.toggle()
                        touches += 1
                    }
            }
            VStack(spacing: 8) {
                if let w = FullPreview.warning(edit: model.edit.faces, notice: notice) {
                    Text(w)
                        .font(.allo(13, .medium))
                        .foregroundColor(.white)
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 6)
                        .background(Color.black.opacity(0.78), in: Capsule())
                        .padding(.top, 8)
                }
                Spacer()
                if shown || !player.isPlaying { controls }
            }
            .padding(.horizontal, 16)
        }
        // Playing, the controls go 2.5 s after the last touch; paused, they stay.
        .task(id: "\(touches)-\(player.isPlaying)-\(shown)") {
            guard player.isPlaying, shown else { return }
            try? await Task.sleep(nanoseconds: 2_500_000_000)
            if !Task.isCancelled { shown = false }
        }
        .statusBarHidden(true)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("full-preview")
    }

    private var controls: some View {
        VStack(spacing: 6) {
            OnitSlider(value: Binding<Double>(get: { player.time }, set: { touches += 1; player.seek($0) }),
                       range: 0...max(0.04, player.duration))
            HStack(spacing: 16) {
                Button {
                    touches += 1
                    player.toggle()
                } label: {
                    OnitIcon(player.isPlaying ? .pause : .playArrow, size: 28)
                        .frame(width: 44, height: 44)
                }
                .accessibilityLabel(player.isPlaying ? L.s("השהה") : L.s("נגן"))
                Text(clockString(player.time) + " / " + clockString(player.duration))
                    .font(.allo(13))
                    .monospacedDigit()
                Spacer()
                Button {
                    model.fullPreview = false
                } label: {
                    OnitIcon(.close, size: 24)
                        .frame(width: 44, height: 44)
                }
                .accessibilityLabel(L.s("צא ממסך מלא"))
                .accessibilityIdentifier("full-exit")
            }
        }
        .foregroundColor(.white)
        .padding(10)
        .background(Color.black.opacity(0.55), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        .environment(\.layoutDirection, .leftToRight)
    }
}
