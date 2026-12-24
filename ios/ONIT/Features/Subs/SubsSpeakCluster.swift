// Grouping voice embeddings into speakers: web/src/lib/speakers.ts (`assignSpeakers`, `normalizeEmbedding`) and Android
// A/subs/Speakers.kt (`SpeakerClusters`): average linkage on cosine similarity, merging the closest pair until no pair is alike
// (similarity at least 0.4) or the speakers are few enough, or until a chosen count is reached.
// As in the web, the normalized embeddings are Float (a Float32Array there) and the similarities Doubles.
import Foundation

enum SubsSpeakCluster {
    /// At most this many speakers (web `MAX_SPEAKERS`).
    static let maxSpeakers = 6
    /// Cosine similarity above which two voices are taken as one speaker.
    static let threshold = 0.4

    static func normalize(_ v: [Float]) -> [Float] {
        var s = 0.0
        for x in v { s += Double(x) * Double(x) }
        let n = s.squareRoot()
        return n > 0 ? v.map { Float(Double($0) / n) } : v
    }

    static func dot(_ a: [Float], _ b: [Float]) -> Double {
        var s = 0.0
        for i in 0..<min(a.count, b.count) { s += Double(a[i]) * Double(b[i]) }
        return s
    }

    /// The speaker of each segment (1..), numbered in order of first appearance. A nil embedding (too short to tell) takes the
    /// speaker of the nearest segment that has one (the one before it when equally near). `count`: the number of speakers if known.
    static func assign(_ embs: [[Float]?], count: Int?, max maxCount: Int = SubsSpeakCluster.maxSpeakers, threshold th: Double = SubsSpeakCluster.threshold) -> [Int] {
        let idx = embs.indices.filter { embs[$0] != nil }
        var out = [Int](repeating: 0, count: embs.count)
        if idx.isEmpty { return [Int](repeating: 1, count: embs.count) }
        let n = idx.count
        let e = idx.map { normalize(embs[$0]!) }
        var sim = [[Double]](repeating: [Double](repeating: 0, count: n), count: n)
        for i in 0..<n { for j in 0..<n where i != j { sim[i][j] = dot(e[i], e[j]) } }
        var size = [Int](repeating: 1, count: n)
        var alive = [Bool](repeating: true, count: n)
        var parent = Array(0..<n)
        var clusters = n
        let target: Int? = (count ?? 0) > 0 ? min(maxCount, Swift.max(1, count!)) : nil
        while clusters > 1 {
            var best = -2.0
            var ba = -1, bb = -1
            for a in 0..<n where alive[a] {
                for b in (a + 1)..<n where alive[b] && sim[a][b] > best {
                    best = sim[a][b]; ba = a; bb = b
                }
            }
            let enough = target != nil ? clusters <= target! : (best < th && clusters <= maxCount)
            if enough || ba < 0 { break }
            for k in 0..<n where alive[k] && k != ba && k != bb {
                let s = (Double(size[ba]) * sim[ba][k] + Double(size[bb]) * sim[bb][k]) / Double(size[ba] + size[bb])
                sim[ba][k] = s
                sim[k][ba] = s
            }
            size[ba] += size[bb]
            alive[bb] = false
            for i in 0..<n where parent[i] == bb { parent[i] = ba }
            parent[bb] = ba
            clusters -= 1
        }
        var number: [Int: Int] = [:]
        for (k, i) in idx.enumerated() {
            var r = k
            while parent[r] != r { r = parent[r] }
            if number[r] == nil { number[r] = number.count + 1 }
            out[i] = number[r]!
        }
        for i in 0..<out.count where out[i] == 0 {
            var before = -1, after = -1
            var j = i - 1
            while j >= 0 { if embs[j] != nil { before = j; break }; j -= 1 }
            j = i + 1
            while j < out.count { if embs[j] != nil { after = j; break }; j += 1 }
            out[i] = before < 0 ? out[after] : after < 0 ? out[before] : (i - before <= after - i ? out[before] : out[after])
        }
        return out
    }
}
