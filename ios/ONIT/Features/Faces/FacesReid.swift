// The same person in many blurs: the pure parts. Port of web/src/lib/reid.ts (the Android twin is A/analysis/FaceReid.kt).
// Constants are shared/detect/reid.json's. Only LABELS change (`Track.person`): no blur ever gains or loses a frame here.
// The embedder (SFace) is NOT in this app yet: see `ReidEmbedding` and README.md.
import Foundation

enum ReidConst {
    static let merge = 0.60
    static let link = 0.50
    static let minSamples = 2
    static let maxTracks = 48
    static let samples = 6
    static let minScore: Float = 0.60
    static let minFacePx = 24
    static let yawMax = 0.45
}

/// What the grouping needs of a track: its frames and the embeddings of its crops.
struct ReidItem: Equatable {
    var id: Int
    var first: Int
    var last: Int
    var samples: [[Double]]
}

/// The embedder behind the automatic grouping: a face crop (an aligned 112 x 112 RGB crop) to 128 numbers.
/// No implementation ships: SFace is an ONNX file that is not in `models/` and iOS runs Core ML (Faces/README.md).
protocol ReidEmbedding: AnyObject {
    /// The embedding of the face at `box` (cx, cy, w, h as fractions) in `frame` (an upright BGRA frame), or nil.
    func embed(frame: BGRAImage, box: [Float]) throws -> [Double]?
}

/// The people of the blurs.
struct FacesPerson: Equatable {
    var key: Int
    var tracks: [Track]
    var first: Int
    var last: Int
}

enum FacesReid {
    // MARK: Grouping (needs the embeddings)

    static func trackEmbedding(_ samples: [[Double]], minSamples: Int = ReidConst.minSamples) -> [Double]? {
        if samples.count < minSamples || samples.isEmpty { return nil }
        let dim = samples[0].count
        var mean = [Double](repeating: 0, count: dim)
        for s in samples {
            var n = 0.0
            for i in 0..<dim { n += s[i] * s[i] }
            n = n.squareRoot()
            if !(n > 0) { continue }
            for i in 0..<dim { mean[i] += s[i] / n }
        }
        var n = 0.0
        for i in 0..<dim { n += mean[i] * mean[i] }
        n = n.squareRoot()
        if !(n > 1e-9) { return nil }
        for i in 0..<dim { mean[i] /= n }
        return mean
    }

    static func cosine(_ a: [Double], _ b: [Double]) -> Double {
        var s = 0.0
        for i in 0..<a.count { s += a[i] * b[i] }
        return s
    }

    /// Two frame ranges share a frame: both faces are on screen together, so they are two people.
    static func overlaps(_ a0: Int, _ a1: Int, _ b0: Int, _ b1: Int) -> Bool {
        return !(a1 < b0 || b1 < a0)
    }

    /// The tracks that are one person, as lists of track ids (groups of two or more; each in time order, the groups in order of
    /// their first track's id). Average-linkage clustering, never joining tracks that share a frame (web `groupTracks`).
    static func groupTracks(_ items: [ReidItem], merge: Double = ReidConst.merge, link: Double = ReidConst.link,
                            minSamples: Int = ReidConst.minSamples) -> [[Int]] {
        let order = items.enumerated().sorted { a, b in
            if a.element.first != b.element.first { return a.element.first < b.element.first }
            if a.element.id != b.element.id { return a.element.id < b.element.id }
            return a.offset < b.offset
        }.map { $0.element }
        let emb: [[Double]?] = order.map { trackEmbedding($0.samples, minSamples: minSamples) }
        var idx: [Int] = []
        for (i, e) in emb.enumerated() where e != nil { idx.append(i) }
        let n = idx.count
        var sim = [[Double]](repeating: [Double](repeating: 0, count: n), count: n)
        var clash = [[Bool]](repeating: [Bool](repeating: false, count: n), count: n)
        for p in 0..<n {
            for q in 0..<n {
                sim[p][q] = cosine(emb[idx[p]]!, emb[idx[q]]!)
                clash[p][q] = overlaps(order[idx[p]].first, order[idx[p]].last, order[idx[q]].first, order[idx[q]].last)
            }
        }
        var clusters: [[Int]] = (0..<n).map { [$0] }
        while true {
            var bi = -1, bj = -1
            var bs = -Double.infinity
            for x in 0..<clusters.count {
                for y in (x + 1)..<max(x + 1, clusters.count) {
                    var sum = 0.0
                    var ok = true
                    for p in clusters[x] {
                        for q in clusters[y] {
                            if clash[p][q] || sim[p][q] < link { ok = false; break }
                            sum += sim[p][q]
                        }
                        if !ok { break }
                    }
                    if !ok { continue }
                    let avg = sum / Double(clusters[x].count * clusters[y].count)
                    if avg >= merge && avg > bs { bs = avg; bi = x; bj = y }
                }
            }
            if bi < 0 { break }
            clusters[bi] = (clusters[bi] + clusters[bj]).sorted()
            clusters.remove(at: bj)
        }
        return clusters.filter { $0.count > 1 }.map { c in c.map { order[idx[$0]].id } }.sorted { $0[0] < $1[0] }
    }

    // MARK: People: tracks that share `Track.person`

    /// A track's person: its `person`, or (a blur by hand, an old project) one of its own that no assigned person can equal.
    static func personOf(_ t: Track) -> Int { return t.person ?? -(t.id + 1) }

    static func nextPerson(_ tracks: [Track]) -> Int { return FacesRerun.nextPerson(tracks) }

    private static func lastOf(_ t: Track) -> Int { return t.first + t.boxes.count / 4 - 1 }

    private static func byPerson(_ tracks: [Track]) -> [(key: Int, tracks: [Track])] {
        var order: [Int] = []
        var by: [Int: [Track]] = [:]
        for t in tracks {
            let k = personOf(t)
            if by[k] == nil { order.append(k); by[k] = [t] } else { by[k]!.append(t) }
        }
        return order.map { ($0, by[$0]!) }
    }

    /// The tracks with every person that has two tracks on screen together taken apart (a safety net: grouping, a re-run or a
    /// hand edit must never leave two simultaneous faces as one person, whose one tap would un-blur both). Labels only.
    static func normalizePeople(_ tracks: [Track]) -> [Track] {
        var fresh = -1
        var out: [Int: Int] = [:]
        for (_, ts) in byPerson(tracks) {
            if ts.count < 2 { continue }
            let sorted = ts.sorted { $0.first != $1.first ? $0.first < $1.first : $0.id < $1.id }
            var lanes: [[Track]] = []
            var ends: [Int] = []
            for t in sorted {
                if let r = ends.firstIndex(where: { $0 < t.first }) {
                    lanes[r].append(t)
                    ends[r] = lastOf(t)
                } else {
                    lanes.append([t])
                    ends.append(lastOf(t))
                }
            }
            if lanes.count < 2 { continue }
            if fresh < 0 { fresh = nextPerson(tracks) }
            for i in 1..<lanes.count {
                let key = fresh
                fresh += 1
                for t in lanes[i] { out[t.id] = key }
            }
        }
        if out.isEmpty { return tracks }
        return tracks.map { t in
            guard let p = out[t.id] else { return t }
            var r = t
            r.person = p
            return r
        }
    }

    /// The people, in order of their first frame. A person with one track is one blur, as before.
    static func peopleOf(_ tracksIn: [Track]) -> [FacesPerson] {
        let tracks = normalizePeople(tracksIn)
        var out: [FacesPerson] = []
        for (key, ts0) in byPerson(tracks) {
            let ts = ts0.sorted { $0.first != $1.first ? $0.first < $1.first : $0.id < $1.id }
            out.append(FacesPerson(key: key, tracks: ts, first: ts[0].first, last: ts.map { lastOf($0) }.max() ?? ts[0].first))
        }
        return out.sorted { $0.first != $1.first ? $0.first < $1.first : $0.tracks[0].id < $1.tracks[0].id }
    }

    /// `tracks` with the people `groups` (lists of track ids) set: each group shares the person of its first track; the others have their own.
    static func assignPeople(_ tracks: [Track], _ groups: [[Int]]) -> [Track] {
        var of: [Int: Int] = [:]
        for t in tracks { of[t.id] = t.id }
        for g in groups { for id in g { of[id] = g[0] } }
        return tracks.map { t in var r = t; r.person = of[t.id]; return r }
    }

    static func sameTime(_ a: [Track], _ b: [Track]) -> Bool {
        return a.contains { x in b.contains { y in overlaps(x.first, lastOf(x), y.first, lastOf(y)) } }
    }

    /// Person `b` joined into person `a` by hand: every track of `b` takes `a`'s person (a real key, never a track's own one).
    /// Nil if they were on screen together (two people), or either has no track. Only labels change.
    static func mergePeople(_ tracksIn: [Track], _ a: Int, _ b: Int) -> [Track]? {
        let tracks = normalizePeople(tracksIn)
        if a == b { return nil }
        let pa = tracks.filter { personOf($0) == a }, pb = tracks.filter { personOf($0) == b }
        if pa.isEmpty || pb.isEmpty || sameTime(pa, pb) { return nil }
        let key = a >= 0 ? a : (b >= 0 ? b : nextPerson(tracks))
        return tracks.map { t in
            if personOf(t) == a || personOf(t) == b { var r = t; r.person = key; return r }
            return t
        }
    }

    /// The tracks `ids` taken out of their person into a new one together (a wrongly grouped face). Nil if none of them has company.
    static func splitOut(_ tracksIn: [Track], _ ids: [Int]) -> [Track]? {
        let tracks = normalizePeople(tracksIn)
        let want = Set(ids)
        let key = nextPerson(tracks)
        let inGroup = tracks.contains { t in want.contains(t.id) && tracks.contains { o in !want.contains(o.id) && personOf(o) == personOf(t) } }
        if !inGroup { return nil }
        return tracks.map { t in
            if want.contains(t.id) { var r = t; r.person = key; return r }
            return t
        }
    }

    /// Every track of `person` on its own (the whole group was wrong): the first keeps the key, the others get new ones.
    static func unmerge(_ tracksIn: [Track], _ person: Int) -> [Track] {
        let tracks = normalizePeople(tracksIn)
        var key = nextPerson(tracks)
        var kept = false
        return tracks.map { t in
            if personOf(t) != person { return t }
            if !kept { kept = true; return t }
            var r = t
            r.person = key
            key += 1
            return r
        }
    }

    /// Groups (found among the tracks) applied to tracks that may have people already: only blurs with no person yet are
    /// labelled, an existing person is never changed, never joined to another, and never given a blur that shares a frame with
    /// one of its own, nor (`locked`: the blurs turned off) one that has a stretch turned off (web `addPeopleTo`).
    static func addPeopleTo(_ tracks: [Track], _ groups: [[Int]], locked: Set<Int> = []) -> [Track] {
        var label: [Int: Int] = [:]
        var fresh = nextPerson(tracks)
        func live(_ id: Int) -> Int? {
            if let l = label[id] { return l }
            return tracks.first(where: { $0.id == id })?.person
        }
        func members(_ key: Int) -> [Track] { return tracks.filter { live($0.id) == key } }
        func clash(_ t: Track, _ others: [Track]) -> Bool {
            return others.contains { overlaps(t.first, lastOf(t), $0.first, lastOf($0)) }
        }
        for g in groups {
            let ts = g.compactMap { id in tracks.first(where: { $0.id == id }) }.filter { !$0.manual }
            let free = ts.filter { live($0.id) == nil && !locked.contains($0.id) }
            if free.isEmpty { continue }
            var keys: [Int] = []
            for t in ts { if let k = live(t.id), !keys.contains(k) { keys.append(k) } }
            var key: Int? = nil
            if keys.count == 1 && !members(keys[0]).contains(where: { locked.contains($0.id) }) { key = keys[0] }
            var placed: [Track] = key == nil ? [] : members(key!)
            for t in free.sorted(by: { $0.first != $1.first ? $0.first < $1.first : $0.id < $1.id }) {
                if clash(t, placed) { continue }
                if key == nil {
                    if placed.isEmpty { placed.append(t); continue }
                    key = fresh
                    fresh += 1
                    for p in placed { label[p.id] = key! }
                }
                label[t.id] = key!
                placed.append(t)
            }
        }
        return tracks.map { t in
            guard let l = label[t.id] else { return t }
            var r = t
            r.person = l
            return r
        }
    }

    /// Tracks where a person made only of the blurs `ids` (a re-run's new ones) holds both blurs turned off and blurs that are
    /// on: each of the off ones goes to a person of its own (a wrong match must never let one tap unblur a blurred face).
    static func separateOff(_ tracks: [Track], ids: Set<Int>) -> [Track] {
        var fresh = nextPerson(tracks)
        var groups: [Int: [Track]] = [:]
        for t in tracks { if let p = t.person { groups[p, default: []].append(t) } }
        var move = Set<Int>()
        for (_, ms) in groups {
            if !ms.allSatisfy({ ids.contains($0.id) }) || !ms.contains(where: { $0.off }) || !ms.contains(where: { !$0.off }) { continue }
            for t in ms where t.off { move.insert(t.id) }
        }
        return tracks.map { t in
            if move.contains(t.id) { var r = t; r.person = fresh; fresh += 1; return r }
            return t
        }
    }

    // MARK: Person-level switches (the Faces panel's tiles)

    /// Every stretch of the person is blurred.
    static func allOn(_ p: FacesPerson) -> Bool { return p.tracks.allSatisfy { !$0.off } }
    static func allOff(_ p: FacesPerson) -> Bool { return p.tracks.allSatisfy { $0.off } }

    // MARK: Samples (which frames the crops come from)

    /// The frames to embed a track from: at most `max`, spread evenly over the frames where a detection of the track's face was made.
    static func pickSamples(_ t: Track, dets: [Int: [Det]], frameW: Double, max maxN: Int = ReidConst.samples) -> [(frame: Int, box: [Float])] {
        var found: [(frame: Int, box: [Float])] = []
        let last = lastOf(t)
        for frame in dets.keys.sorted() {
            if frame < t.first || frame > last { continue }
            let k = (frame - t.first) * 4
            let tb = [Double(t.boxes[k]), Double(t.boxes[k + 1]), Double(t.boxes[k + 2]), Double(t.boxes[k + 3])]
            var best: Det? = nil
            var bi = 0.5
            for d in dets[frame] ?? [] {
                let v = iouBox([Double(d.cx), Double(d.cy), Double(d.w), Double(d.h)], tb)
                if v > bi { bi = v; best = d }
            }
            if let b = best, b.score >= ReidConst.minScore, Double(b.w) * frameW >= Double(ReidConst.minFacePx) {
                found.append((frame, [b.cx, b.cy, b.w, b.h]))
            }
        }
        if found.count <= maxN { return found }
        var out: [(frame: Int, box: [Float])] = []
        for i in 0..<maxN {
            // JS Math.round: halves up.
            let x = Double(i * (found.count - 1)) / Double(maxN - 1)
            out.append(found[Int((x + 0.5).rounded(.down))])
        }
        return out
    }

    private static func iouBox(_ a: [Double], _ b: [Double]) -> Double {
        let iw = min(a[0] + a[2] / 2, b[0] + b[2] / 2) - max(a[0] - a[2] / 2, b[0] - b[2] / 2)
        let ih = min(a[1] + a[3] / 2, b[1] + b[3] / 2) - max(a[1] - a[3] / 2, b[1] - b[3] / 2)
        if iw <= 0 || ih <= 0 { return 0 }
        let inter = iw * ih
        return inter / (a[2] * a[3] + b[2] * b[3] - inter)
    }
}
