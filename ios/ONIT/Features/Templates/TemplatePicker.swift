// Picking a template, as the Android app does it: radio rows in the editor's sheet (TemplateSheet.kt), and one row of
// preview cards you scroll sideways in the batch setup (TemplatesUi.kt `TemplatePicker`). "No template" is first.
import SwiftUI

struct TemplatePickerView: View {
    @ObservedObject private var store = TemplateStore.shared
    @Binding var selection: String?
    /// Preview cards in a sideways row (the batch setup); false: radio rows (the editor's sheet).
    var cards = false
    var idPrefix = "template-card-"
    /// "Add a translation" for this run, shown when the chosen template translates; off leaves it out (web TemplatePicker).
    @Binding var translate: Bool

    var body: some View {
        VStack(spacing: 8) {
            if cards {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(alignment: .top, spacing: 8) {
                        card(id: nil, title: L.s("בלי תבנית"), template: nil)
                        ForEach(store.all) { t in card(id: t.id, title: TemplateText.label(t), template: t) }
                    }
                    .padding(.vertical, 2)
                }
            } else {
                row(id: nil, title: L.s("ללא תבנית"), line: L.s("בלי שינוי: ההגדרות נשארות כמו שהן"))
                ForEach(store.all) { t in
                    row(id: t.id, title: TemplateText.label(t), line: TemplateText.sheetSummary(t))
                }
            }
            if store.find(selection)?.translates == true {
                translateRow
            }
        }
        .accessibilityIdentifier("template-picker")
    }

    private var translateRow: some View {
        Toggle(isOn: $translate) {
            VStack(alignment: .leading, spacing: 2) {
                Text(L.s("הוסף תרגום")).font(.allo(15, .semibold)).foregroundColor(Pal.text)
                Text(SubsTranslateJob.platformSupported ? L.s("אוטומטי: לאנגלית, ודיבור באנגלית לעברית.") : L.s("תרגום זמין מ-iOS 18"))
                    .font(.allo(12)).foregroundColor(Pal.muted)
            }
        }
        .toggleStyle(OnitSwitchStyle())
        .padding(12)
        .background(Pal.surface, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .accessibilityIdentifier("template-translate-run")
    }

    private func row(id: String?, title: String, line: String) -> some View {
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
            .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier(idPrefix + (id ?? "none"))
        .accessibilityAddTraits(on ? .isSelected : [])
    }

    private func card(id: String?, title: String, template: Template?) -> some View {
        let on = selection == id
        let shape = RoundedRectangle(cornerRadius: 12, style: .continuous)
        return Button {
            selection = id
        } label: {
            VStack(spacing: 4) {
                ZStack {
                    if let t = template {
                        TemplatePreviewView(template: t, mini: true)
                    } else {
                        Image(systemName: "xmark")
                            .font(.system(size: 24))
                            .foregroundColor(Pal.muted)
                    }
                }
                .frame(width: 104, height: 92)
                .padding(4)
                .background(Pal.bg, in: shape)
                .overlay(shape.strokeBorder(on ? Pal.primary : Pal.outlineSoft, lineWidth: on ? 2.5 : 1))
                .overlay(alignment: .topTrailing) {
                    if on {
                        Image(systemName: "checkmark.circle.fill")
                            .font(.system(size: 18))
                            .foregroundColor(Pal.primary)
                            .padding(4)
                    }
                }
                Text(title)
                    .font(.allo(14, on ? .bold : .medium))
                    .foregroundColor(on ? Pal.primary : Pal.text)
                    .lineLimit(1)
            }
            .frame(width: 112)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(title)
        .accessibilityIdentifier(idPrefix + (id ?? "none"))
        .accessibilityAddTraits(on ? .isSelected : [])
    }
}
