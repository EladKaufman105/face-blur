import SwiftUI

/// A slider whose whole drag is ONE undo step of the editor (beginGesture / mutateLive / endGesture). Always
/// left to right, in any language.
struct GestureSlider: View {
    let model: EditorModel
    /// Names the undo step.
    let label: String
    let value: Double
    let range: ClosedRange<Double>
    let apply: (inout EditModel, Double) -> Void

    @State private var editing = false

    var body: some View {
        Slider(value: Binding<Double>(
            get: { value },
            set: { v in
                if editing {
                    model.mutateLive { apply(&$0, v) }
                } else {
                    // A change without a drag (an accessibility adjustment): its own step.
                    model.beginGesture(label)
                    model.mutateLive { apply(&$0, v) }
                    model.endGesture()
                }
            }
        ), in: range, onEditingChanged: { began in
            editing = began
            if began { model.beginGesture(label) } else { model.endGesture() }
        })
        .environment(\.layoutDirection, .leftToRight)
    }
}

/// A card as the panels draw them.
struct PanelCard<Content: View>: View {
    let content: Content

    init(@ViewBuilder _ content: () -> Content) {
        self.content = content()
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            content
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Pal.surface, in: RoundedRectangle(cornerRadius: 16, style: .continuous))
    }
}
