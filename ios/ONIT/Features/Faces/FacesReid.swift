// The same person in many blurs: the pure parts. Port of web/src/lib/reid.ts (the Android twin is A/analysis/FaceReid.kt).
// Constants are shared/detect/reid.json's. Only LABELS change (`Track.person`): no blur ever gains or loses a frame here.
// The embedder (SFace on Core ML) is Engine/FaceEmbedder.swift; the frames it reads are FacesReidRunner.swift's.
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
    static let cropPad = 0.5
    static let landmarkScore: Float = 0.5
    static let size = 112
    static let dim = 128
    /// SFace's template: where the five landmarks (right eye, left eye, nose, right and left mouth corner) go in the crop.
    static let template: [Double] = [38.2946, 51.6963, 73.5318, 51.5014, 56.0252, 71.7366, 41.5493, 92.3655, 70.7299, 92.2041]
    /// The most grouping may take after the faces are found (web REID_BUDGET_MS): blur never waits longer for it.
    static let budgetSeconds: TimeInterval = 120
}

/// What the grouping needs of a track: its frames and the embeddings of its crops.
struct ReidItem: Equatable {
    var id: Int
    var first: Int
    var last: Int
    var samples: [[Double]]
    /// A short piece the extra coverage added (`Track.piece`), grouped after the others.
    var piece: Bool = false
}

/// The embedder behind the automatic grouping: the face at a box of a frame to 128 numbers.
protocol ReidEmbedding: AnyObject {
    /// The embedding (unit length) of the face at `box` (cx, cy, w, h as fractions) in `frame` (an upright BGRA frame), or nil.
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
    // MARK: The face in a crop (web lib/reid.ts, the pure parts of lib/reid-embed.ts)

    /// The similarity transform (scale, rotation, shift; no reflection) that takes `kps` (5 points, x y x y ...) onto
    /// `dst` in the least-squares sense: [a, b, c, d, e, f] with x' = a x + c y + e, y' = b x + d y + f.
    static func alignTransform(_ kps: [Double], dst: [Double] = ReidConst.template) -> [Double] {
        let n = 5
        var msx = 0.0, msy = 0.0, mdx = 0.0, mdy = 0.0
        for i in 0..<n {
            msx += kps[2 * i]
            msy += kps[2 * i + 1]
            mdx += dst[2 * i]
            mdy += dst[2 * i + 1]
        }
        msx /= Double(n)
        msy /= Double(n)
        mdx /= Double(n)
        mdy /= Double(n)
        var re = 0.0, im = 0.0, norm = 0.0
        for i in 0..<n {
            let sx = kps[2 * i] - msx, sy = kps[2 * i + 1] - msy
            let dx = dst[2 * i] - mdx, dy = dst[2 * i + 1] - mdy
            re += sx * dx + sy * dy
            im += sx * dy - sy * dx
            norm += sx * sx + sy * sy
        }
        let ar = re / norm, ai = im / norm
        return [ar, ai, -ai, ar, mdx - (ar * msx - ai * msy), mdy - (ai * msx + ar * msy)]
    }

    /// How far the nose is from the middle of the eyes, in eye distances: 0 facing the camera, from about 0.5 a profile.
    static func yawOf(_ kps: [Double]) -> Double {
        let dx = kps[2] - kps[0], dy = kps[3] - kps[1]
        let ied = (dx * dx + dy * dy).squareRoot()
        return abs(kps[4] - (kps[0] + kps[2]) / 2) / max(ied, 1e-6)
    }

    /// A face a crop may come from: sure, big enough, facing the camera.
    static func usable(score: Float, widthPx: Double, kps: [Double]) -> Bool {
        return score >= ReidConst.minScore && widthPx >= Double(ReidConst.minFacePx) && yawOf(kps) <= ReidConst.yawMax
    }

    // MARK: Which crops

    /// The width of the frames the crops come from (1280 px on the long side at most).
    static func decodeWidth(_ width: Int, _ height: Int) -> Int {
        let s = min(1.0, 1280.0 / Double(max(1, max(width, height))))
        return max(1, Int((Double(width) * s + 0.5).rounded(.down)))
    }

    /// The crops to take (a few detected frames of each of the longest tracks), in frame order (web `planOf`).
    static func planOf(_ tracks: [Track], dets: [Int: [Det]], width: Int, height: Int) -> [ReidPick] {
        let dw = Double(decodeWidth(width, height))
        var out: [ReidPick] = []
        for t in chosenOf(tracks) {
            for s in pickSamples(t, dets: dets, frameW: dw) { out.append(ReidPick(id: t.id, frame: s.frame, box: s.box)) }
        }
        return out.enumerated().sorted { a, b in
            if a.element.frame != b.element.frame { return a.element.frame < b.element.frame }
            return a.offset < b.offset
        }.map { $0.element }
    }

    /// The longest `maxTracks` tracks, and as many of the pieces (their own count, so a piece never pushes a track out):
    /// the ones grouped (web `chosenOf`).
    static func chosenOf(_ tracks: [Track]) -> [Track] {
        return [false, true].flatMap { piece in
            tracks.filter { ($0.piece ?? false) == piece }.enumerated().sorted { a, b in
                if a.element.count != b.element.count { return a.element.count > b.element.count }
                return a.offset < b.offset
            }.prefix(ReidConst.maxTracks).map { $0.element }
        }
    }

    /// Whether a crop of the detection's plan still belongs to `t`: the track covers that frame and its box there is the
    /// face the crop was taken of (overlap of at least a half). A deleted blur's crops are never lent to another.
    static func keepPick(_ t: Track, frame: Int, box: [Float]) -> Bool {
        let k = frame - t.first
        if k < 0 || (k + 1) * 4 > t.boxes.count || box.count < 4 { return false }
        let b = [Double(t.boxes[k * 4]), Double(t.boxes[k * 4 + 1]), Double(t.boxes[k * 4 + 2]), Double(t.boxes[k * 4 + 3])]
        return iouBox(b, box.map { Double($0) }) >= 0.5
    }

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
    ///
    /// The pieces (`ReidItem.piece`) come second, so that the others' groups are the ones there would be without them: each
    /// joins the group (or the lone track) it is most like, by the same two thresholds against its tracks that are not
    /// pieces and sharing a frame with none of it; the pieces that join none are grouped among themselves.
    static func groupTracks(_ items: [ReidItem], merge: Double = ReidConst.merge, link: Double = ReidConst.link,
                            minSamples: Int = ReidConst.minSamples) -> [[Int]] {
        let base = items.filter { !$0.piece }
        let groups = cluster(base, merge: merge, link: link, minSamples: minSamples)
        if base.count == items.count { return groups }
        func byTime(_ a: ReidItem, _ b: ReidItem) -> Bool { return a.first != b.first ? a.first < b.first : a.id < b.id }
        var by: [Int: ReidItem] = [:], emb: [Int: [Double]] = [:]
        for it in items {
            by[it.id] = it
            emb[it.id] = trackEmbedding(it.samples, minSamples: minSamples)
        }
        let grouped = Set(groups.flatMap { $0 })
        // Every group and every lone track with an embedding, in time order: the tracks a piece is compared with, and all of it.
        let lone = base.filter { !grouped.contains($0.id) && emb[$0.id] != nil }.map { [$0.id] }
        var sets = (groups + lone).map { (known: $0, ids: $0) }.sorted { byTime(by[$0.known[0]]!, by[$1.known[0]]!) }
        var left: [ReidItem] = []
        for p in items.filter({ $0.piece }).sorted(by: byTime) {
            var best = -1
            var bs = -Double.infinity
            if let e = emb[p.id] {
                for (n, s) in sets.enumerated() {
                    if s.ids.contains(where: { overlaps(p.first, p.last, by[$0]!.first, by[$0]!.last) }) { continue }
                    var sum = 0.0
                    var ok = true
                    for id in s.known {
                        let v = cosine(e, emb[id]!)
                        if v < link { ok = false; break }
                        sum += v
                    }
                    let avg = sum / Double(s.known.count)
                    if ok && avg >= merge && avg > bs { bs = avg; best = n }
                }
            }
            if best >= 0 { sets[best].ids.append(p.id) } else { left.append(p) }
        }
        let all = sets.filter { $0.ids.count > 1 }.map { $0.ids } + cluster(left, merge: merge, link: link, minSamples: minSamples)
        return all.sorted { $0[0] < $1[0] }
    }

    private static func cluster(_ items: [ReidItem], merge: Double, link: Double, minSamples: Int) -> [[Int]] {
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

    /// The blurs `ids` that were compared and found alone (no person yet) each get their own person, so they are not
    /// offered for grouping again. Labels only.
    static func settleAlone(_ tracks: [Track], _ ids: Set<Int>) -> [Track] {
        var fresh = nextPerson(tracks)
        return tracks.map { t in
            if !ids.contains(t.id) || t.manual || t.person != nil { return t }
            var r = t
            r.person = fresh
            fresh += 1
            return r
        }
    }

    /// The blurs of `sent` that are still exactly what was sent to be compared: the same boxes and first frame.
    static func unchangedIds(sent: [Track], now: [Track]) -> Set<Int> {
        var cur: [Int: Track] = [:]
        for t in now { cur[t.id] = t }
        var out = Set<Int>()
        for a in sent {
            if let b = cur[a.id], a.boxes == b.boxes, a.first == b.first { out.insert(a.id) }
        }
        return out
    }

    /// `groups` reduced to the blurs that are still what was sent; a group left with under two blurs goes.
    static func unchangedGroups(_ groups: [[Int]], sent: [Track], now: [Track]) -> [[Int]] {
        let same = unchangedIds(sent: sent, now: now)
        return groups.map { g in g.filter { same.contains($0) } }.filter { $0.count > 1 }
    }

    /// `now` with the people of a comparison of `sent` added: only to blurs that are still what was sent, never into or
    /// out of one that is turned off; the ones compared and found alone get a person of their own.
    static func labelled(_ now: [Track], groups: [[Int]], sent: [Track]) -> [Track] {
        let same = unchangedIds(sent: sent, now: now)
        let kept = unchangedGroups(groups, sent: sent, now: now)
        let off = Set(now.filter { $0.off }.map { $0.id })
        return settleAlone(addPeopleTo(now, kept, locked: off), same)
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
