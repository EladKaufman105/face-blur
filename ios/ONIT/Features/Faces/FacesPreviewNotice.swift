// What the preview says about faces it does not blur (web `Editor.tsx` `.not-yet` / `.orig-badge`): never both.
//
//
// A first search draws nothing while faces are looked for: the video is shown as it is, under "not blurred yet". Once
// they are found they are taken in and blurred (the people are still being compared, as the web draws them then), and
// the label stays until a frame with the blurs, at the playhead or after it, is composed. A search over faces found
// before keeps their blurs as they were until its result replaces them: no such label.
// A search that was cancelled or failed leaves no label (the alert strip says the faces are not blurred).
import SwiftUI

enum FacesPreviewNotice: Equatable {
    case none
    /// A first search is going (or its frame with the blurs is not there yet).
    case notYetBlurred
    /// The outlines view over blurs: the picture is the video without its blur.
    case original

    static func of(edit: FacesEdit, running: Bool, awaitingBlurredFrame: Bool, outlinesOnly: Bool) -> FacesPreviewNotice {
        if (running && edit.analysis == nil) || (awaitingBlurredFrame && edit.blurOn) { return .notYetBlurred }
        if outlinesOnly && !edit.tracks.isEmpty { return .original }
        return .none
    }

    /// How long after a blurred frame composed at output time `composed` the label may go, with the playhead at
    /// `playhead`: until the playhead reaches that frame, and a moment for it to reach the screen. nil: the frame is
    /// behind the playhead (or nothing is known of the frames), so the label stays.
    static func labelDelay(composed: Double, playhead: Double, times: [Double], timeMap: TimeMap) -> Double? {
        guard !times.isEmpty else { return nil }
        let made = Analysis.frameAt(times, timeMap.sourceTime(forOutput: composed))
        let shown = Analysis.frameAt(times, timeMap.sourceTime(forOutput: playhead))
        guard made >= shown else { return nil }
        return max(0, composed - playhead) + 0.2
    }

    /// Subtitles at the top of the picture: the label goes to the foot (web `subsAtTop`).
    static func atFoot(_ subs: SubsEdit?) -> Bool {
        guard let s = subs, !s.cues.isEmpty else { return false }
        return s.style.position < 0.3
    }
}

/// The label of a first search: a dark pill, whole, over the stage.
struct FacesNotYetLabel: View {
    var body: some View {
        Text(L.s("הפנים עוד לא טושטשו · הטשטוש יופיע בסיום"))
            .font(.allo(13, .medium))
            .foregroundColor(.white)
            .multilineTextAlignment(.center)
            .fixedSize(horizontal: false, vertical: true)
            .padding(.horizontal, 12)
            .padding(.vertical, 5)
            .background(Color.black.opacity(0.78), in: RoundedRectangle(cornerRadius: 18))
            .environment(\.layoutDirection, L.current == .he ? .rightToLeft : .leftToRight)
            .accessibilityIdentifier("preview-not-yet")
    }
}

/// The search is over and no frame with its blurs is on screen yet: the picture is covered, not shown unblurred
/// (A/ui/PreviewNotices.kt `SearchingCover`).
struct FacesPreparingCover: View {
    var body: some View {
        ZStack {
            Pal.surface3
            Text(L.s("התמונה נטענת…"))
                .font(.allo(14, .semibold))
                .foregroundColor(Pal.text)
                .multilineTextAlignment(.center)
                .padding(16)
                .environment(\.layoutDirection, L.current == .he ? .rightToLeft : .leftToRight)
        }
        .contentShape(Rectangle())
        .accessibilityIdentifier("preview-preparing")
    }
}

/// The red label of the outlines view, at the start side.
struct FacesOriginalBadge: View {
    var body: some View {
        Text(L.s("מקור: הפנים לא מטושטשות"))
            .font(.allo(12, .medium))
            .foregroundColor(.white)
            .padding(.horizontal, 10)
            .padding(.vertical, 3)
            .background(Color(red: 198.0 / 255, green: 40.0 / 255, blue: 40.0 / 255), in: Capsule())
            // (The stage is forced left to right: the start side is picked here.)
            .frame(maxWidth: .infinity, alignment: L.current == .he ? .trailing : .leading)
            .accessibilityIdentifier("preview-original")
    }
}
