// The alert strip between the timeline and the panel (privacy alerts first). The status strip of the background tasks
// is TaskDeckView.swift.
import SwiftUI

/// The strip's rules (Android ui/AlertStrip.kt and `SheetSpec.alertMax`), apart from the views.
enum AlertStripLogic {
    /// Under this the strip is never squeezed: a headline and its action.
    static let floor: CGFloat = 96

    /// The most the strip takes of `height` before it scrolls, beside what stays on screen.
    static func cap(height: CGFloat, kept: [CGFloat]) -> CGFloat {
        max(floor, height - kept.reduce(0, +))
    }

    /// The alert to bring into view when the list changes from `old`: the first privacy one that came in; when alerts
    /// went away, the first privacy one (an earlier arrival may have pushed it out). One that only informs never moves the
    /// strip.
    static func scrollTarget(old: [String], now: [(id: String, blocking: Bool)]) -> String? {
        if let new = now.first(where: { $0.blocking && !old.contains($0.id) }) { return new.id }
        let ids = now.map { $0.id }
        if old.contains(where: { !ids.contains($0) }) { return now.first(where: { $0.blocking })?.id }
        return nil
    }

    /// Whether something is out of view above, and below: the content's frame in a viewport of `height`.
    static func hidden(content: CGRect, height: CGFloat) -> (above: Bool, below: Bool) {
        (content.minY < -1, content.maxY > height + 1)
    }
}

private struct AlertContentKey: PreferenceKey {
    static var defaultValue: CGRect = .zero
    static func reduce(value: inout CGRect, nextValue: () -> CGRect) {
        let next = nextValue()
        if next != .zero { value = next }
    }
}

private struct AlertCardsKey: PreferenceKey {
    static var defaultValue: [String: CGFloat] = [:]
    static func reduce(value: inout [String: CGFloat], nextValue: () -> [String: CGFloat]) {
        value.merge(nextValue()) { $1 }
    }
}

struct AlertStrip: View {
    let alerts: [EditorAlert]
    let model: EditorModel
    var maxHeight: CGFloat = 240
    @State private var content: CGRect = .zero
    @State private var cards: [String: CGFloat] = [:]
    @State private var seen: [String] = []

    private static let space = "alert-strip"

    var body: some View {
        if !alerts.isEmpty {
            ScrollViewReader { scroll in
                list(scroll)
            }
        }
    }

    private func list(_ scroll: ScrollViewProxy) -> some View {
        let ids = alerts.map { $0.id }
        let height = min(content.height, maxHeight)
        let out = AlertStripLogic.hidden(content: content, height: height)
        return ScrollView(.vertical) {
            VStack(spacing: 4) {
                ForEach(alerts) { a in
                    row(a)
                        .background(GeometryReader { g in
                            Color.clear.preference(key: AlertCardsKey.self, value: [a.id: g.size.height])
                        })
                }
            }
            .background(GeometryReader { g in
                Color.clear.preference(key: AlertContentKey.self, value: g.frame(in: .named(AlertStrip.space)))
            })
        }
        .coordinateSpace(name: AlertStrip.space)
        .frame(maxHeight: maxHeight)
        .fixedSize(horizontal: false, vertical: true)
        .onPreferenceChange(AlertContentKey.self) { content = $0 }
        .onPreferenceChange(AlertCardsKey.self) { cards = $0 }
        // An alert out of view always shows: an arrow on the side it is on.
        .overlay(alignment: .topTrailing) {
            if out.above {
                more(.keyboardArrowUp) { scroll.scrollTo(ids.first ?? "", anchor: .top) }
            }
        }
        .overlay(alignment: .bottomTrailing) {
            if out.below {
                more(.keyboardArrowDown) { scroll.scrollTo(ids.last ?? "", anchor: .bottom) }
            }
        }
        .onAppear { seen = ids }
        .onChange(of: ids) { _, now in
            let target = AlertStripLogic.scrollTarget(old: seen, now: alerts.map { ($0.id, $0.severity == .blocking) })
            seen = now
            guard let id = target else { return }
            // (After the new card is laid out.)
            DispatchQueue.main.async {
                // The least move that shows it; a card taller than the strip from its headline.
                let tall = (cards[id] ?? 0) > maxHeight
                withAnimation(.easeOut(duration: 0.2)) { scroll.scrollTo(id, anchor: tall ? .top : nil) }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("alert-strip")
    }

    private func more(_ glyph: OnitGlyph, _ action: @escaping () -> Void) -> some View {
        Button {
            withAnimation(.easeOut(duration: 0.2)) { action() }
        } label: {
            OnitIcon(glyph, size: 20)
                .foregroundColor(Pal.onPrimary)
                .frame(width: 28, height: 28)
                .background(Pal.primary, in: Circle())
                .contentShape(Circle())
        }
        .buttonStyle(.plain)
        // (VoiceOver reaches every card by itself.)
        .accessibilityHidden(true)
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
