// The strip of the background tasks under the video (A/ui/TaskStack.kt): one line, 48 pt, whatever runs. One task: its
// icon, the big percent, what it does and Cancel. Several: a deck of such cards, the next one's edge under the front;
// a swipe up or down turns to the next one, round and round, like a stack of widgets.
import SwiftUI
import UIKit

struct StatusStrip: View {
    @ObservedObject var tasks: TaskCenter
    let projectID: UUID
    /// The sound shows only once it takes a moment, so a slider moved never makes the strip flicker (Android
    /// `SOUND_SLOW_MS`).
    @State private var soundSlow = false

    private var cards: [TaskCard] {
        let list = tasks.tasks(for: projectID).map { TaskCard.of($0) }
        return TaskCard.sorted(list.filter { soundSlow || !$0.id.hasPrefix("sound-render-") })
    }

    var body: some View {
        let list = cards
        let soundRunning = tasks.tasks(for: projectID).contains { $0.id.hasPrefix("sound-render-") }
        VStack(spacing: 0) {
            if list.count == 1 {
                SingleTaskCard(card: list[0])
            } else if list.count > 1 {
                TaskDeck(cards: list)
            } else {
                // (Something for the timer below to live on while only a short sound job runs.)
                Color.clear.frame(height: 0)
            }
        }
        .task(id: soundRunning) {
            soundSlow = false
            if soundRunning {
                try? await Task.sleep(nanoseconds: 700_000_000)
                if !Task.isCancelled { soundSlow = true }
            }
        }
    }
}

private struct SingleTaskCard: View {
    let card: TaskCard

    var body: some View {
        TaskLine(card: card, front: true, moves: true, onCancel: { card.cancel?() })
            .padding(.leading, 12)
            .padding(.trailing, 8)
            .background(Pal.surface2, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(Pal.outlineSoft, lineWidth: 1))
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier("status-strip")
            .saysTask(card.said)
    }
}

private extension View {
    /// What a screen reader is told as it changes (the visible numbers move too often to be read out).
    func saysTask(_ said: String) -> some View {
        onChange(of: said) { UIAccessibility.post(notification: .announcement, argument: $0) }
    }
}

/// One task as a line: the animated icon in its feature's colour, the big percent (none when it has none), what it does,
/// and Cancel. The words are never cut: the hint takes a second line where both don't fit on one.
private struct TaskLine: View {
    let card: TaskCard
    /// The card in front: the only one with identifiers and a Cancel that acts.
    let front: Bool
    let moves: Bool
    let onCancel: () -> Void

    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        if typeSize >= .xxxLarge {
            // A large font: the words take their own rows under the icon, the percent and Cancel.
            VStack(alignment: .leading, spacing: 0) {
                HStack(spacing: 8) {
                    icon
                    percent
                    Spacer(minLength: 0)
                    cancel
                }
                .frame(minHeight: 48)
                label
                hint
            }
            .padding(.bottom, 4)
            .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
        } else {
            HStack(spacing: 8) {
                ViewThatFits(in: .horizontal) {
                    HStack(spacing: 8) {
                        icon
                        percent
                        label.lineLimit(1).fixedSize()
                        hint.lineLimit(1).fixedSize()
                    }
                    VStack(alignment: .leading, spacing: 0) {
                        HStack(spacing: 8) {
                            icon
                            percent
                            label
                        }
                        hint
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                cancel
            }
            .frame(minHeight: 48)
        }
    }

    private var icon: some View {
        TaskIconView(kind: card.kind, color: card.kind.group.color, moves: moves)
    }

    @ViewBuilder private var percent: some View {
        if let p = TaskCard.percent(card.progress) {
            Text("\(p)%")
                .font(.allo(20, .bold, relativeTo: .title3))
                .monospacedDigit()
                .lineLimit(1)
                .environment(\.layoutDirection, .leftToRight)
        }
    }

    private var label: some View {
        Text(card.label)
            .font(.allo(13, .bold))
            .foregroundColor(Pal.text)
            .fixedSize(horizontal: false, vertical: true)
    }

    @ViewBuilder private var hint: some View {
        if let h = card.hint {
            Text(h)
                .font(.allo(13))
                .monospacedDigit()
                .foregroundColor(Pal.muted)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    @ViewBuilder private var cancel: some View {
        if card.cancel != nil {
            Button(action: onCancel) {
                Text(L.s("ביטול"))
                    .font(.allo(13, .bold))
                    .underline()
                    .foregroundColor(Pal.text)
                    .lineLimit(1)
                    .padding(.horizontal, 4)
                    .frame(minWidth: 44, minHeight: 48)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier(front ? "status-cancel" : "status-cancel-under")
        }
    }
}

/// Moves the deck after a finger lets go: the state is driven frame by frame (not by a SwiftUI animation), so a new
/// finger can take over wherever the cards are.
final class TaskDeckModel: ObservableObject {
    @Published var state: TaskDeckState
    private var job: Task<Void, Never>?

    init(ids: [String]) {
        state = TaskDeckState(ids: ids)
    }

    func stop() {
        job?.cancel()
        job = nil
        if state.fading != nil { state.fading = nil }
    }

    func run(_ motion: TaskDeckState.Motion) {
        stop0()
        switch motion {
        case .none:
            break
        case .settle(let velocity):
            let y0 = state.y, rub0 = state.rub
            job = Task { @MainActor [weak self] in
                let start = Date()
                while !Task.isCancelled {
                    let t = Date().timeIntervalSince(start)
                    guard let self = self else { return }
                    let y = TaskDeckState.spring(from: y0, velocity: velocity, t: t)
                    let rub = TaskDeckState.spring(from: rub0, velocity: 0, t: t)
                    if (abs(y) < TaskDeckState.rest && abs(rub) < TaskDeckState.rest) || t > 1 {
                        self.state.settled()
                        return
                    }
                    self.state.y = abs(y) < TaskDeckState.rest ? 0 : y
                    self.state.rub = rub
                    try? await Task.sleep(nanoseconds: 16_000_000)
                }
            }
        case .crossfade:
            job = Task { @MainActor [weak self] in
                let start = Date()
                while !Task.isCancelled {
                    let left = 1 - Date().timeIntervalSince(start) / TaskDeckState.fadeSeconds
                    guard let self = self else { return }
                    if left <= 0 {
                        self.state.fading = nil
                        return
                    }
                    self.state.fade = left
                    try? await Task.sleep(nanoseconds: 16_000_000)
                }
            }
        }
    }

    /// Ends the job that moves the cards, keeping what the state is about to fade.
    private func stop0() {
        job?.cancel()
        job = nil
    }
}

private struct TaskDeck: View {
    let cards: [TaskCard]
    @StateObject private var deck: TaskDeckModel
    @Environment(\.accessibilityReduceMotion) private var still
    /// A face detection that came to lead and waits for the deck to be at rest.
    @State private var lead: String?
    /// The drag under way: nil until its direction is known.
    @State private var drag: Drag?
    @GestureState private var touching = false

    private struct Drag {
        var vertical: Bool
        var base: Double
        var from: Double
        var gesture: Int
    }

    init(cards: [TaskCard]) {
        self.cards = cards
        _deck = StateObject(wrappedValue: TaskDeckModel(ids: cards.map { $0.id }))
    }

    var body: some View {
        let ids = cards.map { $0.id }
        let state = synced(ids)
        let n = cards.count
        let i = cards.firstIndex { $0.id == state.curID } ?? 0
        let edges = min(n - 1, 2)
        let depth: Double = edges == 2 ? TaskDeckState.edge + TaskDeckState.edge2 : TaskDeckState.edge
        let position = L.s("משימה %d מתוך %d", i + 1, n)
        // Every card lies in the same place, as high as the highest, so a change of the front one moves nothing around.
        sizing
            .padding(.bottom, depth)
            .background(alignment: .top) {
                ZStack {
                    ForEach(Array((1...max(1, edges)).reversed()), id: \.self) { k in
                        edge(k, depth: depth).opacity(state.edgesShow)
                    }
                }
            }
            .overlay(alignment: .top) {
                GeometryReader { geo in
                    stack(state, size: geo.size, depth: depth)
                }
                .padding(.bottom, depth)
            }
            .contentShape(Rectangle())
            .gesture(swipe)
            .onChange(of: touching) { down in
                // The system took the gesture: the cards only spring back.
                if down { return }
                // (After the gesture's own end, when it has one.)
                DispatchQueue.main.async {
                    if drag != nil && !touching {
                        let d = drag
                        drag = nil
                        end(d, velocity: 0, sends: false)
                    }
                }
            }
            .onChange(of: ids) { now in deck.state.sync(now) }
            .onChange(of: cards.first?.id) { _ in
                // A face detection coming to lead (it blocks the export) is brought to the front, but never from under
                // a finger or a moving card.
                if let first = cards.first, first.kind == .faces || first.kind == .engine {
                    lead = first.id
                    takeLead()
                }
            }
            .onChange(of: deck.state.busy) { _ in takeLead() }
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier("status-strip")
            .accessibilityLabel(L.s("משימות ברקע"))
            .accessibilityValue(position)
            .accessibilityAction(named: Text(L.s("המשימה הבאה (%d מתוך %d)", i + 1, n))) { turn(forward: true) }
            .accessibilityAction(named: Text(L.s("המשימה הקודמת (%d מתוך %d)", i + 1, n))) { turn(forward: false) }
            .saysTask(cards[i].said)
    }

    /// The deck's state with the cards of now (the model itself is told in `onChange`, outside the view's update).
    private func synced(_ ids: [String]) -> TaskDeckState {
        var s = deck.state
        s.sync(ids)
        return s
    }

    private func takeLead() {
        guard let to = lead, !deck.state.busy else { return }
        lead = nil
        deck.state.sync(cards.map { $0.id })
        if cards.contains(where: { $0.id == to }) { deck.run(deck.state.go(to, forward: true, still: still)) }
    }

    private func turn(forward: Bool) {
        deck.stop()
        deck.state.sync(cards.map { $0.id })
        deck.run(forward ? deck.state.next(still: still) : deck.state.previous(still: still))
    }

    /// The highest card gives the deck its height.
    private var sizing: some View {
        ZStack {
            ForEach(cards) { c in
                TaskLine(card: c, front: false, moves: false, onCancel: {})
                    .padding(.leading, 12)
                    .padding(.trailing, 8)
            }
        }
        .fixedSize(horizontal: false, vertical: true)
        .frame(maxWidth: .infinity)
        .hidden()
        .accessibilityHidden(true)
    }

    /// The edge of a card further down.
    private func edge(_ k: Int, depth: Double) -> some View {
        let drop = k == 2 ? TaskDeckState.edge + TaskDeckState.edge2 : TaskDeckState.edge
        return RoundedRectangle(cornerRadius: 12, style: .continuous)
            .fill(Pal.surface)
            .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(Pal.outlineSoft, lineWidth: 1))
            .padding(.horizontal, TaskDeckState.edgeInset * Double(k))
            .padding(.top, drop)
            .padding(.bottom, depth - drop)
            .accessibilityHidden(true)
    }

    private func stack(_ state: TaskDeckState, size: CGSize, depth: Double) -> some View {
        let height = Double(size.height), width = max(1, Double(size.width))
        return ZStack {
            ForEach(cards) { c in
                card(c, state: state, width: width, height: height)
            }
        }
        .frame(width: size.width, height: size.height)
        .mask(alignment: .top) { cutMask(state, height: height, depth: depth) }
        .onAppear { deck.state.travel = height + TaskDeckState.gap }
        .onChange(of: height) { h in deck.state.travel = h + TaskDeckState.gap }
    }

    /// A moving card goes out of sight just past the strip, fading above and below; at rest nothing is cut.
    @ViewBuilder private func cutMask(_ state: TaskDeckState, height: Double, depth: Double) -> some View {
        if state.y == 0 {
            Rectangle().padding(-12)
        } else {
            let seen = height + TaskDeckState.cut + depth
            let part = min(0.4, TaskDeckState.fadeEdge / max(1, seen))
            let solid = Color.black.opacity(state.edgesShow)
            LinearGradient(stops: [.init(color: solid, location: 0), .init(color: .black, location: part),
                                   .init(color: .black, location: 1 - part), .init(color: solid, location: 1)],
                           startPoint: .top, endPoint: .bottom)
                .frame(height: seen)
                .padding(.horizontal, -TaskDeckState.edgeInset)
                .offset(y: -TaskDeckState.cut)
        }
    }

    private func card(_ c: TaskCard, state: TaskDeckState, width: Double, height: Double) -> some View {
        let front = c.id == state.curID
        let fading = c.id == state.fading
        let beneath = !front && c.id == state.underID && state.y != 0
        let place = fading ? 0 : state.place(c.id)
        let low = place.map { state.low($0, height: height) } ?? 0
        // A little smaller half way, and narrower down where the edges show.
        let small = 1 - TaskDeckState.shrink * sin(Double.pi * (state.travel > 0 ? abs(state.y) / state.travel : 0))
        let narrow = small * (1 - 2 * TaskDeckState.edgeInset * low / width)
        return TaskLine(card: c, front: front, moves: front || beneath, onCancel: {
            // Only the front card at rest: a drag, or a card on its way, never stops a task.
            if c.id == deck.state.curID && abs(deck.state.y) < 1 { c.cancel?() }
        })
        .padding(.leading, 12)
        .padding(.trailing, 8)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        .background {
            ZStack {
                RoundedRectangle(cornerRadius: 12, style: .continuous).fill(Pal.surface2)
                RoundedRectangle(cornerRadius: 12, style: .continuous).fill(Pal.surface.opacity(low))
            }
        }
        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(Pal.outlineSoft, lineWidth: 1))
        .shadow(color: .black.opacity(0.22), radius: TaskDeckState.shadow, y: 1)
        .scaleEffect(x: narrow, y: small)
        .offset(y: place ?? 0)
        .opacity(fading ? state.fade : (place == nil ? 0 : 1))
        .zIndex(fading ? 2 : (front ? 1 : 0))
        .allowsHitTesting(front)
        .accessibilityHidden(!front)
    }

    /// Up and down only: a sideways drag is not the deck's.
    private var swipe: some Gesture {
        DragGesture(minimumDistance: 8, coordinateSpace: .global)
            .updating($touching) { _, down, _ in down = true }
            .onChanged { v in
                if drag == nil {
                    // A card that is settling is caught where it is.
                    deck.stop()
                    if abs(deck.state.y) < 1 { deck.state.rest() }
                    let vertical = abs(v.translation.height) >= abs(v.translation.width)
                    // (Where the drag was recognized: the card starts from there, so it does not jump.)
                    drag = Drag(vertical: vertical, base: deck.state.y,
                                from: min(8, max(-8, Double(v.translation.height))), gesture: deck.state.gesture)
                    deck.state.held = vertical
                }
                guard let d = drag, d.vertical, d.gesture == deck.state.gesture else { return }
                deck.state.finger(d.base + Double(v.translation.height) - d.from)
            }
            .onEnded { v in
                let d = drag
                drag = nil
                end(d, velocity: Double(v.velocity.height), sends: true)
            }
    }

    private func end(_ d: Drag?, velocity: Double, sends: Bool) {
        deck.state.held = false
        guard let d = d, d.gesture == deck.state.gesture, deck.state.y != 0 || deck.state.rub != 0 else { return }
        deck.run(deck.state.release(velocity: d.vertical ? velocity : 0, sends: sends && d.vertical, still: still))
    }
}
