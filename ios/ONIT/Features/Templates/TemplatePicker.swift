// The picker cards: every template with a line on what it turns on, one selected. Used by the editor's template sheet,
// the batch setup and the settings' template manager.
import SwiftUI

struct TemplatePickerView: View {
    @ObservedObject private var store = TemplateStore.shared
    @Binding var selection: String?
    /// Offers "No template" first (the settings stay as they are / the batch's defaults).
    var allowNone = false
    var idPrefix = "template-card-"

    var body: some View {
        VStack(spacing: 8) {
            if allowNone {
                card(id: nil, title: L.s("בלי תבנית"), line: L.s("בלי תבנית: ההגדרות נשארות כמו שהן."))
            }
            ForEach(store.all) { t in
                card(id: t.id, title: TemplateText.label(t), line: TemplateText.summary(t))
            }
        }
        .accessibilityIdentifier("template-picker")
    }

    private func card(id: String?, title: String, line: String) -> some View {
        let on = selection == id
        return Button {
            selection = id
        } label: {
            HStack(spacing: 12) {
                Image(systemName: on ? "largecircle.fill.circle" : "circle")
                    .font(.system(size: 20))
                    .foregroundColor(on ? Pal.primary : Pal.muted)
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).font(.allo(15, .semibold)).foregroundColor(Pal.text)
                    Text(line).font(.allo(12)).foregroundColor(Pal.muted).multilineTextAlignment(.leading)
                }
                Spacer(minLength: 0)
            }
            .padding(12)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(on ? Pal.primarySoft : Pal.surface, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            .contentShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier(idPrefix + (id ?? "none"))
        .accessibilityAddTraits(on ? .isSelected : [])
    }
}
