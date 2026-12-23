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
                    Image(systemName: t.kind.group?.symbol ?? "arrow.down.circle")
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
                VStack(spacing: 6) {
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

    private func row(_ a: EditorAlert) -> some View {
        let strong = a.severity == .blocking
        let isOpen = open == a.id
        return VStack(alignment: .leading, spacing: 8) {
            Button {
                open = isOpen ? nil : a.id
            } label: {
                HStack(alignment: .top, spacing: 8) {
                    Image(systemName: strong ? "exclamationmark.shield.fill" : "info.circle.fill")
                        .foregroundColor(strong ? Pal.onErrorContainer : Pal.amber)
                    Text(a.message)
                        .font(.allo(13, .semibold))
                        .foregroundColor(strong ? Pal.onErrorContainer : Pal.text)
                        .multilineTextAlignment(.leading)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    if !a.actions.isEmpty {
                        Image(systemName: isOpen ? "chevron.up" : "chevron.down")
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundColor(strong ? Pal.onErrorContainer : Pal.muted)
                    }
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            if isOpen {
                FlowChips {
                    ForEach(a.actions) { act in
                        Button(act.title) {
                            open = nil
                            act.run(model)
                        }
                        .buttonStyle(SoftButtonStyle())
                        .accessibilityIdentifier("alert-action-\(act.id)")
                    }
                }
            }
        }
        .padding(10)
        .background(strong ? Pal.errorContainer : Pal.surface2, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
        .accessibilityIdentifier("alert-\(a.id)")
    }
}
