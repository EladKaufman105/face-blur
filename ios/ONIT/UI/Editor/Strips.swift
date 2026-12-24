// The alert strip between the timeline and the panel (privacy alerts first). The status strip of the background tasks
// is TaskDeckView.swift.
import SwiftUI

struct AlertStrip: View {
    let alerts: [EditorAlert]
    let model: EditorModel
    var body: some View {
        if !alerts.isEmpty {
            ScrollView(.vertical, showsIndicators: false) {
                VStack(spacing: 4) {
                    ForEach(alerts) { a in
                        row(a)
                    }
                }
            }
            .frame(maxHeight: 150)
            .fixedSize(horizontal: false, vertical: true)
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier("alert-strip")
        }
    }

    /// Android's card (ui/AlertStrip.kt): the line, and what it offers as text buttons under it, always in view.
    /// A severe one keeps its shield here (Android has none): it is never quieter than the other apps'.
    private func row(_ a: EditorAlert) -> some View {
        let strong = a.severity == .blocking
        let ink = strong ? Pal.onErrorContainer : Pal.text
        return VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 8) {
                if strong {
                    OnitIcon(.shieldAlert, size: 20)
                        .foregroundColor(ink)
                }
                Text(a.message)
                    .font(.allo(14, .semibold))
                    .foregroundColor(ink)
                    .multilineTextAlignment(.leading)
                    .fixedSize(horizontal: false, vertical: true)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            if !a.actions.isEmpty {
                FlowChips {
                    ForEach(a.actions) { act in
                        Button {
                            act.run(model)
                        } label: {
                            Text(act.title)
                                .font(.allo(14, .bold))
                                .foregroundColor(strong ? ink : Pal.primary)
                                .padding(.horizontal, 8)
                                .frame(minHeight: 44)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityIdentifier("alert-action-\(act.id)")
                    }
                }
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .background(strong ? Pal.errorContainer : Pal.surface2, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("alert-\(a.id)")
    }
}
