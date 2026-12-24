// The two strips between the timeline and the panel: the ONE status strip for background tasks (progress and
// Cancel), and the alert strip (privacy alerts first).
import SwiftUI

struct StatusStrip: View {
    @ObservedObject var tasks: TaskCenter
    let projectID: UUID
    @State private var index = 0

    var body: some View {
        let list = tasks.tasks(for: projectID)
        if !list.isEmpty {
            let i = min(index, list.count - 1)
            let t = list[i]
            let color = t.kind.group?.color ?? Pal.primary
            HStack(spacing: 10) {
                if t.progress == nil {
                    OnitSpinner(color: color)
                } else {
                    OnitIcon(t.kind.group?.glyph ?? .download, size: 20)
                        .foregroundColor(color)
                }
                if let p = t.progress {
                    Text("\(min(99, Int((p * 100).rounded(.down))))%")
                        .font(.allo(15, .bold))
                        .monospacedDigit()
                        .environment(\.layoutDirection, .leftToRight)
                }
                Text(t.title)
                    .font(.allo(14, .medium))
                    .lineLimit(1)
                Spacer(minLength: 4)
                if list.count > 1 {
                    Text("\(i + 1)/\(list.count)")
                        .font(.allo(11))
                        .foregroundColor(Pal.muted)
                        .environment(\.layoutDirection, .leftToRight)
                }
                if let cancel = t.cancel {
                    Button(L.s("ביטול"), action: cancel)
                        .buttonStyle(SoftButtonStyle())
                        .accessibilityIdentifier("status-cancel")
                }
            }
            .padding(.horizontal, 12)
            .frame(height: 48)
            .background(Pal.surface2, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            .contentShape(Rectangle())
            .onTapGesture {
                if list.count > 1 { index = (i + 1) % list.count }
            }
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier("status-strip")
        }
    }
}

struct AlertStrip: View {
    let alerts: [EditorAlert]
    let model: EditorModel
    @State private var open: String?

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

    /// Android's card: the line, a chevron when it has something to do, and its actions as text buttons under it.
    /// A severe one keeps its shield here (Android has none): it is never quieter than the other apps'.
    private func row(_ a: EditorAlert) -> some View {
        let strong = a.severity == .blocking
        let isOpen = open == a.id
        let ink = strong ? Pal.onErrorContainer : Pal.text
        return VStack(alignment: .leading, spacing: 4) {
            Button {
                open = isOpen ? nil : a.id
            } label: {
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
                    if !a.actions.isEmpty {
                        OnitIcon(isOpen ? .keyboardArrowUp : .keyboardArrowDown, size: 20)
                            .foregroundColor(ink)
                    }
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            if isOpen {
                FlowChips {
                    ForEach(a.actions) { act in
                        Button {
                            open = nil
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
