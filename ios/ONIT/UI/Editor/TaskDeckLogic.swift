// The pure part of the strip of background tasks (A/edit/Tasks.kt and A/ui/TaskStack.kt `DeckState`): which card each
// running job makes, their order, and where the deck of cards stands while it is swiped. No views here (unit-tested).
import Foundation

/// What a task is: it picks the icon and the colour. Declared in the order they lead in (Android `TaskKind`: what
/// blocks the export first, then what the person waits for).
enum TaskCardKind: Int, CaseIterable {
    case engine, faces, follow, template, background, motion, speech, translate, speakers, sound, download

    /// The group whose colour the card is drawn in (Android `TaskGroup`).
    var group: EditorGroup {
        switch self {
        case .engine, .faces, .follow: return .faces
        case .template: return .edit
        case .background, .motion: return .picture
        case .speech, .translate, .speakers, .download: return .subs
        case .sound: return .sound
        }
    }
}

/// One card of the strip.
struct TaskCard: Identifiable {
    var id: String
    var kind: TaskCardKind
    var label: String
    /// 0...1, or nil when there is no percent.
    var progress: Double? = nil
    /// A second, smaller text when there is room.
    var hint: String? = nil
    var cancel: (() -> Void)? = nil
    /// It waits for another job: never the lead while another task runs.
    var waiting = false

    /// The face detection: alone, it is the strip's "detecting" state.
    var isDetection: Bool { kind == .engine || (kind == .faces && id.hasPrefix("faces-") && !id.hasPrefix("faces-group-")) }

    /// The percent shown: whole, and never 100 while the task still runs (Android `taskPercent`).
    static func percent(_ progress: Double?) -> Int? {
        progress.map { min(99, max(0, Int($0 * 100))) }
    }

    /// What a screen reader hears of the front task: its progress in steps of 10 % (Android `taskSaid`).
    var said: String {
        guard let p = TaskCard.percent(progress) else { return label }
        return "\(label) \u{2066}\(p / 10 * 10)%\u{2069}"
    }

    /// The leading one first; the order the jobs started in is kept inside a kind.
    static func sorted(_ list: [TaskCard]) -> [TaskCard] {
        list.enumerated().sorted { a, b in
            let l = (a.element.waiting ? 1 : 0, a.element.kind.rawValue, a.offset)
            let r = (b.element.waiting ? 1 : 0, b.element.kind.rawValue, b.offset)
            return l < r
        }.map { $0.element }
    }

    /// The card of a running job. The jobs are told apart by their ids (each feature's own), and where one id has two
    /// stages by the title it has now.
    static func of(_ t: ActiveTask) -> TaskCard {
        var card = TaskCard(id: t.id, kind: .download, label: t.title, progress: t.progress, cancel: t.cancel)
        if t.id.hasPrefix("faces-follow-") {
            card.kind = .follow
        } else if t.id.hasPrefix("faces-group-") {
            card.kind = .faces
        } else if t.id.hasPrefix("faces-") {
            // The detection loads its engine first (no percent), then searches.
            card.kind = t.progress == nil ? .engine : .faces
        } else if t.id.hasPrefix("cut-silences-") || t.id.hasPrefix("sound-render-") {
            card.kind = .sound
        } else if t.id.hasPrefix("picture-people-") {
            card.kind = .background
        } else if t.id.hasPrefix("subs-model-") {
            card.kind = .download
        } else if t.id.hasPrefix("subs-translate-") {
            card.kind = .translate
        } else if t.id.hasPrefix("subs-speakers-") {
            card.kind = .speakers
        } else if t.id.hasPrefix("subs-") {
            card.kind = t.title == L.s("מוריד את חבילת השפה…") || t.title == L.s("מתרגם…") ? .translate : .speech
        } else if t.id.hasPrefix("template") {
            card.kind = .template
            // The step is the second text, as Android's `templateStep`.
            let name = L.s("מחיל את התבנית…")
            card.label = name
            card.hint = t.title == name ? nil : t.title
        } else {
            switch t.kind {
            case .faces: card.kind = .faces
            case .subtitles: card.kind = .speech
            case .sound: card.kind = .sound
            case .picture: card.kind = .background
            case .cut: card.kind = .motion
            case .download, .other: card.kind = .download
            }
        }
        return card
    }
}

/// Where the deck stands, up and down only, like a stack of widgets. `y` is the front card's offset; the card joined to
/// it on the side it came from (`underID`) is there before the front card has moved a point. A card that is sent away is
/// the back one at once: the offset is counted from the arriving card, the picture stays as it was, and every motion
/// left is that card settling at 0.
struct TaskDeckState: Equatable {
    static let cardHeight = 48.0
    /// How much of the next card shows below the front one, and how much more of the one after it.
    static let edge = 6.0, edge2 = 4.0
    static let edgeInset = 8.0
    /// How much of the card's way it has to go before letting go sends it away.
    static let far = 0.4
    static let gap = 5.5
    static let shrink = 0.05
    static let rubber = 5.5
    static let cut = 4.0
    static let fadeEdge = 8.0
    static let edgesGo = 6.0
    /// The spring's stiffness: critically damped, there in about 300 ms.
    static let settleStiffness = 600.0
    static let fadeSeconds = 0.15
    static let shadow = 3.0
    /// A release this fast (points a second) sends the card away however short the drag.
    static let fling = 400.0
    static let rest = 0.5

    /// What a release (or a jump to a card) leaves to animate.
    enum Motion: Equatable {
        case none
        case settle(velocity: Double)
        case crossfade
    }

    private(set) var ids: [String]
    private(set) var curID: String
    var y = 0.0
    /// Past a card's way: how far the arriving card gives.
    var rub = 0.0
    var held = false
    /// How far a card goes to make way for the next: its height and the gap.
    var travel = 0.0
    /// Reduced motion: the card that fades out over the new front one, and how much of it is left.
    var fading: String? = nil
    var fade = 0.0
    private(set) var left: String? = nil
    private var leftSide = 0.0
    /// Grows when the card a finger holds is taken from under it: that finger's gesture is over.
    private(set) var gesture = 0

    init(ids: [String], cur: String? = nil) {
        self.ids = ids
        curID = cur.flatMap { ids.contains($0) ? $0 : nil } ?? ids.first ?? ""
    }

    var busy: Bool { held || y != 0 || rub != 0 || fading != nil }

    private static func sign(_ v: Double) -> Double { v > 0 ? 1 : (v < 0 ? -1 : 0) }

    func neighbour(_ step: Int) -> String {
        guard !ids.isEmpty else { return curID }
        let at = ids.firstIndex(of: curID) ?? 0
        let n = ids.count
        return ids[((at + step) % n + n) % n]
    }

    /// The card joined to the front one: below it (the next) once it moved up, above it (the previous) once it moved down.
    var underID: String {
        if let l = left, TaskDeckState.sign(y) == leftSide, ids.contains(l), l != curID { return l }
        return neighbour(y > 0 ? -1 : 1)
    }

    /// Where the card `id` is from where the front one rests; nil when it isn't on screen.
    func place(_ id: String) -> Double? {
        let moving = y != 0
        let under = moving ? underID : nil
        let at: Double
        if id == curID {
            at = y
        } else if id == under {
            at = y - TaskDeckState.sign(y) * travel
        } else {
            return nil
        }
        // Past the way, only the card that has arrived gives.
        let arriving: String? = !moving ? curID : (abs(y) >= travel ? under : nil)
        return id == arriving ? at + rub : at
    }

    /// How far down among the edges a card placed there is: 0 in the strip's place (or above), 1 where the next starts.
    func low(_ place: Double, height: Double) -> Double {
        travel > height / 2 ? min(1, max(0, (place - height / 2) / (travel - height / 2))) : 0
    }

    /// How visible the edges of the cards underneath are: they make way while cards move over them.
    var edgesShow: Double {
        1 - min(1, max(0, min(abs(y), travel - abs(y)) / TaskDeckState.edgesGo))
    }

    /// The list of tasks changed: a front card whose task ended makes way for the card that was joined to it, else the next.
    mutating func sync(_ now: [String]) {
        if now == ids { return }
        if !now.contains(curID) {
            let old = ids
            let at = old.firstIndex(of: curID) ?? 0
            let under: String? = y != 0 && now.contains(underID) ? underID : nil
            var next: String? = under
            if next == nil && old.count > 1 {
                next = (1..<old.count).map { old[(at + $0) % old.count] }.first { now.contains($0) }
            }
            curID = next ?? now.first ?? ""
            rest()
            gesture += 1
        }
        ids = now
    }

    mutating func rest() {
        fading = nil
        left = nil
        y = 0
        rub = 0
    }

    /// The finger is `to` from where the card rests. One card a gesture: past its way only the arriving card gives a little.
    mutating func finger(_ to: Double) {
        y = min(travel, max(-travel, to))
        let over = abs(to) - travel
        let r = TaskDeckState.rubber
        rub = over > 0 ? TaskDeckState.sign(to) * r * (1 - 1 / (over / (2 * r) + 1)) : 0
    }

    /// `to` is the front card from now on; `offset` is where it is, so that nothing on screen moves.
    private mutating func turn(_ to: String, _ offset: Double) {
        left = curID
        leftSide = TaskDeckState.sign(offset)
        curID = to
        y = offset
    }

    private mutating func crossfade(_ to: String) -> Motion {
        let from = curID
        rest()
        curID = to
        fade = 1
        fading = from
        return .crossfade
    }

    /// `to` takes the front, arriving from below (`forward`) or from above.
    mutating func go(_ to: String, forward: Bool, still: Bool) -> Motion {
        rest()
        if to == curID { return .none }
        if still || travel <= 0 { return crossfade(to) }
        turn(to, forward ? travel : -travel)
        return .settle(velocity: 0)
    }

    mutating func next(still: Bool) -> Motion { go(neighbour(1), forward: true, still: still) }
    mutating func previous(still: Bool) -> Motion { go(neighbour(-1), forward: false, still: still) }

    /// The finger let go at `velocity` (down is positive): past `far` of the card, or flung on, the card leaves; else it
    /// springs back. `sends` is false when the gesture was taken away: it only springs back.
    mutating func release(velocity: Double, sends: Bool, still: Bool) -> Motion {
        let side = TaskDeckState.sign(y)
        let onward = velocity * side
        if sends && y != 0 && (onward > TaskDeckState.fling || (abs(y) > travel * TaskDeckState.far && onward > -TaskDeckState.fling)) {
            let to = underID
            if still { return crossfade(to) }
            turn(to, y - side * travel)
        } else if still {
            rest()
            return .none
        }
        return .settle(velocity: velocity)
    }

    /// The spring has arrived.
    mutating func settled() {
        y = 0
        rub = 0
        left = nil
    }

    /// A critically damped spring from `from` towards 0, `t` seconds after it started with `velocity`. The velocity
    /// towards home is capped so the card never passes it.
    static func spring(from: Double, velocity: Double, t: Double) -> Double {
        let w = settleStiffness.squareRoot()
        let most = w * abs(from)
        let v = -sign(from) * velocity > most ? -sign(from) * most : velocity
        return (from + (v + w * from) * t) * exp(-w * t)
    }
}

/// The task icons' clock: the web's and the app's CSS keyframes (A/ui/TaskIcon.kt).
enum TaskMotion {
    /// Where an animation of `duration` seconds that started `delay` late stands at `time`, 0..1.
    static func phase(_ time: Double, _ duration: Double, _ delay: Double = 0) -> Double {
        let m = (time - delay).truncatingRemainder(dividingBy: duration)
        return (m < 0 ? m + duration : m) / duration
    }

    /// CSS "ease-in-out": the cubic bezier (0.42, 0, 0.58, 1).
    static func ease(_ x: Double) -> Double {
        if x <= 0 { return 0 }
        if x >= 1 { return 1 }
        func at(_ t: Double, _ a: Double, _ b: Double) -> Double {
            let u = 1 - t
            return 3 * u * u * t * a + 3 * u * t * t * b + t * t * t
        }
        var lo = 0.0, hi = 1.0
        for _ in 0..<24 {
            let mid = (lo + hi) / 2
            if at(mid, 0.42, 0.58) < x { lo = mid } else { hi = mid }
        }
        return at((lo + hi) / 2, 0, 1)
    }

    /// The value at `p` of the keyframes `stops` (position 0..1, value).
    static func keyframe(_ p: Double, _ stops: [(Double, Double)]) -> Double {
        for i in 1..<max(1, stops.count) {
            let (a, from) = stops[i - 1]
            let (b, to) = stops[i]
            if p <= b {
                return b <= a ? to : from + (to - from) * ease(min(1, max(0, (p - a) / (b - a))))
            }
        }
        return stops.last?.1 ?? 0
    }

    /// There and back: `from` at both ends, `to` in the middle.
    static func swing(_ p: Double, _ from: Double, _ to: Double) -> Double {
        keyframe(p, [(0, from), (0.5, to), (1, from)])
    }
}
