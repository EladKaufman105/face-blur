import SwiftUI

/// A slider whose whole drag is ONE undo step of the editor (beginGesture / mutateLive / endGesture).
struct GestureSlider: View {
    let model: EditorModel
    /// Names the undo step.
    let label: String
    let value: Double
    let range: ClosedRange<Double>
    let apply: (inout EditModel, Double) -> Void

    @State private var editing = false

    var body: some View {
        OnitSlider(value: Binding<Double>(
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
        ), range: range, onEditingChanged: { began in
            editing = began
            if began { model.beginGesture(label) } else { model.endGesture() }
        })
    }
}

/// A card as the panels draw them.
struct PanelCard<Content: View>: View {
    let content: Content
    @Environment(\.flatPanels) private var flat

    init(@ViewBuilder _ content: () -> Content) {
        self.content = content()
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            content
        }
        .padding(flat ? 0 : 14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(flat ? Color.clear : Pal.surface, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
    }
}

/// In the editor's sheet and side panel the panels are flat, as Android's: no cards.
private struct FlatPanelsKey: EnvironmentKey {
    static let defaultValue = false
}

extension EnvironmentValues {
    var flatPanels: Bool {
        get { self[FlatPanelsKey.self] }
        set { self[FlatPanelsKey.self] = newValue }
    }
}
