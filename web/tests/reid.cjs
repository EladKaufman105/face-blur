// Face re-identification's pure parts: the grouping of tracks by their face embeddings (the shared vectors, which the app's
// FaceReidTest reads too), the rule that two tracks sharing a frame are never one person, the invariant that grouping never changes
// what a blur covers (every frame of every track stays, boxes untouched), the alignment onto SFace's template, the choice of crops,
// and splitting and merging people by hand. Pure: no browser.
// Run: node tests/reid.cjs
const path = require('path')
const fs = require('fs')
const { execFileSync } = require('child_process')
const vec = (n) => JSON.parse(fs.readFileSync(path.join(__dirname, '..', '..', 'shared', 'vectors', 'reid', n + '.json'), 'utf8'))
const script = `
const R = await import('./src/lib/reid.ts')
const G = await import('./src/gen/reid.ts')
const fs = await import('fs')
const fail = (m) => { console.log(JSON.stringify({ fail: m })); process.exit(0) }
const near = (a, b, e = 1e-9) => Math.abs(a - b) <= e
const cluster = ${JSON.stringify(vec('cluster'))}
const align = ${JSON.stringify(vec('align'))}

// ---- the shared constants are the ones the vectors were made with
if (cluster.merge !== G.REID_MERGE || cluster.link !== G.REID_LINK || cluster.minSamples !== G.REID_MIN_SAMPLES) fail('the vectors and shared/detect/reid.json differ')
if (G.REID_SIZE !== 112 || G.REID_DIM !== 128 || R.TEMPLATE.length !== 10) fail('the model input constants')

// ---- the grouping, case by case
for (const c of cluster.cases) {
  const got = R.groupTracks(c.items)
  if (JSON.stringify(got) !== JSON.stringify(c.groups)) fail('cluster "' + c.name + '": ' + JSON.stringify(got) + ' not ' + JSON.stringify(c.groups))
}

// ---- no two tracks that share a frame are ever in one group; every group is pairwise alike; on random embeddings
{
  let seed = 12345
  const rnd = () => ((seed = (seed * 1103515245 + 12345) & 0x7fffffff) / 0x7fffffff)
  let groupsSeen = 0
  for (let round = 0; round < 300; round++) {
    const n = 2 + Math.floor(rnd() * 14)
    const dirs = Array.from({ length: 1 + Math.floor(rnd() * 4) }, () => Array.from({ length: 6 }, () => rnd() - 0.5))
    const items = []
    for (let i = 0; i < n; i++) {
      const first = Math.floor(rnd() * 200), len = 5 + Math.floor(rnd() * 60)
      const d = dirs[Math.floor(rnd() * dirs.length)]
      const k = Math.floor(rnd() * 4)
      items.push({ id: i * 3 + 1, first, last: first + len, samples: Array.from({ length: k }, () => d.map((x) => x + (rnd() - 0.5) * 0.4)) })
    }
    const groups = R.groupTracks(items)
    const by = new Map(items.map((t) => [t.id, t]))
    const seen = new Set()
    for (const g of groups) {
      groupsSeen++
      for (const id of g) { if (seen.has(id)) fail('a track is in two groups'); seen.add(id); if (by.get(id).samples.length < G.REID_MIN_SAMPLES) fail('a track with too few crops was grouped') }
      for (let a = 0; a < g.length; a++) for (let b = a + 1; b < g.length; b++) {
        const x = by.get(g[a]), y = by.get(g[b])
        if (R.overlaps(x.first, x.last, y.first, y.last)) fail('round ' + round + ': two tracks that share a frame were grouped')
        const s = R.cosine(R.trackEmbedding(x.samples), R.trackEmbedding(y.samples))
        if (s < G.REID_LINK - 1e-12) fail('a pair in a group is under the link line: ' + s)
      }
    }
  }
  if (groupsSeen < 20) fail('the random test grouped almost nothing: ' + groupsSeen)
}

// ---- pieces never change who the other tracks are: with them taken out of the answer, it is the answer without them
{
  let seed = 777
  const rnd = () => ((seed = (seed * 1103515245 + 12345) & 0x7fffffff) / 0x7fffffff)
  let joined = 0
  for (let round = 0; round < 500; round++) {
    const dirs = Array.from({ length: 1 + Math.floor(rnd() * 4) }, () => Array.from({ length: 6 }, () => rnd() - 0.5))
    const items = Array.from({ length: 3 + Math.floor(rnd() * 16) }, (_, id) => {
      const first = Math.floor(rnd() * 200), d = dirs[Math.floor(rnd() * dirs.length)], piece = rnd() < 0.4
      return { id, first, last: first + (piece ? 4 : 5 + Math.floor(rnd() * 60)), piece, samples: Array.from({ length: Math.floor(rnd() * 4) }, () => d.map((x) => x + (rnd() - 0.5) * 0.4)) }
    })
    const all = R.groupTracks(items)
    const without = all.map((g) => g.filter((id) => !items[id].piece)).filter((g) => g.length > 1)
    const alone = R.groupTracks(items.filter((t) => !t.piece))
    if (JSON.stringify(without) !== JSON.stringify(alone)) fail('round ' + round + ': a piece changed the grouping: ' + JSON.stringify(without) + ' not ' + JSON.stringify(alone))
    for (const g of all) {
      for (let a = 0; a < g.length; a++) for (let b = a + 1; b < g.length; b++) if (R.overlaps(items[g[a]].first, items[g[a]].last, items[g[b]].first, items[g[b]].last)) fail('round ' + round + ': two on screen together were grouped')
      if (g.some((id) => items[id].piece) && g.some((id) => !items[id].piece)) joined++
    }
  }
  if (joined < 20) fail('almost no piece was ever grouped: ' + joined)
}

// ---- grouping only labels: coverage never shrinks
const box = (cx) => [cx, 0.5, 0.1, 0.12]
const mk = (id, first, len, cx = 0.5) => ({ id, first, boxes: Float32Array.from(Array.from({ length: len }, (_, k) => box(cx + k * 0.001)).flat()), best: first })
const last = (t) => t.first + t.boxes.length / 4 - 1
const covered = (ts) => { const s = new Set(); for (const t of ts) for (let f = t.first; f <= last(t); f++) s.add(f); return s }
{
  const tracks = [mk(0, 0, 50), mk(1, 60, 30), mk(2, 40, 50, 0.2), mk(3, 120, 20)]
  const before = tracks.map((t) => ({ first: t.first, boxes: Array.from(t.boxes), best: t.best, id: t.id }))
  const out = R.assignPeople(tracks, [[0, 1, 3]])
  if (out.length !== tracks.length) fail('assignPeople changed the number of tracks')
  out.forEach((t, i) => {
    if (t.id !== before[i].id || t.first !== before[i].first || t.best !== before[i].best || JSON.stringify(Array.from(t.boxes)) !== JSON.stringify(before[i].boxes)) fail('assignPeople changed track ' + t.id)
  })
  const a = covered(tracks), b = covered(out)
  if (a.size !== b.size || [...a].some((f) => !b.has(f))) fail('coverage changed')
  const people = R.peopleOf(out)
  if (people.length !== 2) fail('people ' + people.length)
  if (people[0].tracks.map((t) => t.id).join() !== '0,1,3' || people[1].tracks.map((t) => t.id).join() !== '2') fail('people tracks ' + JSON.stringify(people.map((p) => p.tracks.map((t) => t.id))))
  if (people[0].first !== 0 || people[0].last !== 139) fail('a person spans its tracks: ' + people[0].first + '..' + people[0].last)
  // a track with no person (a blur by hand, an old project) is a person of its own
  const plain = R.peopleOf(tracks)
  if (plain.length !== 4) fail('tracks without a person are not four people')

  // by hand: join, refuse when on screen together, split out, unmerge. Each only relabels.
  const solo = R.assignPeople(tracks, [])
  const j = R.mergePeople(solo, 0, 1)
  if (!j || R.peopleOf(j).length !== 3) fail('merge by hand')
  if (R.mergePeople(solo, 0, 2) !== null) fail('merged two people on screen together')
  if (R.mergePeople(solo, 0, 0) !== null) fail('merged a person with itself')
  if (R.mergePeople(solo, 0, 99) !== null) fail('merged with nobody')
  const j2 = R.mergePeople(j, R.personOf(j[0]), 3)
  if (!j2 || R.peopleOf(j2).length !== 2) fail('merge a third in')
  const s1 = R.splitOut(j2, [1])
  if (!s1 || R.peopleOf(s1).length !== 3) fail('split one segment out: ' + (s1 && R.peopleOf(s1).length))
  if (R.splitOut(solo, [0]) !== null) fail('split out of a person with no company')
  if (R.splitOut(j2, [0, 1, 3]) !== null) fail('split out the whole person is no split')
  const u = R.unmerge(j2, R.personOf(j2[0]))
  if (R.peopleOf(u).length !== 4) fail('unmerge ' + R.peopleOf(u).length)
  for (const r of [j, j2, s1, u]) {
    const c = covered(r); if (c.size !== a.size || [...a].some((f) => !c.has(f))) fail('a hand edit changed the coverage')
    r.forEach((t, i) => { if (t.boxes !== tracks[i].boxes || t.first !== tracks[i].first) fail('a hand edit changed a track') })
    const keys = new Set(R.peopleOf(r).map((p) => p.key)); if (keys.size !== R.peopleOf(r).length) fail('two people share a key')
  }
  // people never share a key with a track that was in another (new key from nextPerson)
  if (R.nextPerson(j2) <= Math.max(...j2.map((t) => Math.max(t.id, t.person ?? 0)))) fail('nextPerson')
}

// ---- alignment: the least-squares similarity onto the template; the vectors come from numpy
for (const c of align.cases) {
  const m = R.alignTransform(c.kps)
  m.forEach((v, i) => { if (!near(v, c.m[i], 1e-7)) fail('align ' + i + ': ' + v + ' vs ' + c.m[i]) })
  if (!near(R.yawOf(c.kps), c.yaw, 1e-9)) fail('yaw')
  // the landmarks land on the template (the last case is the template itself: the identity)
  const [a, b, cc, d, e, f] = m
  let err = 0
  for (let i = 0; i < 5; i++) {
    const x = a * c.kps[2 * i] + cc * c.kps[2 * i + 1] + e, y = b * c.kps[2 * i] + d * c.kps[2 * i + 1] + f
    err = Math.max(err, Math.hypot(x - R.TEMPLATE[2 * i], y - R.TEMPLATE[2 * i + 1]))
  }
  if (err > 3) fail('the landmarks land ' + err.toFixed(1) + ' px from the template')
}
{
  const m = R.alignTransform(R.TEMPLATE)
  if (!near(m[0], 1, 1e-9) || !near(m[1], 0, 1e-9) || !near(m[4], 0, 1e-7) || !near(m[5], 0, 1e-7)) fail('the template maps to itself')
  if (R.usable(0.9, 100, [0, 0, 10, 0, 5, 5, 0, 10, 10, 10]) !== true) fail('a frontal face is usable')
  if (R.usable(0.9, 100, [0, 0, 10, 0, 10.5, 5, 0, 10, 10, 10]) !== false) fail('a profile is skipped')
  if (R.usable(0.5, 100, null) !== false || R.usable(0.9, 10, null) !== false) fail('a weak or tiny face is skipped')
}

// ---- the crops: evenly spread over real detections of the track's own face, never the interpolated frames
{
  const t = mk(0, 10, 100)
  const dets = new Map()
  for (let f = 10; f < 110; f += 2) dets.set(f, [{ cx: 0.5 + (f - 10) * 0.001, cy: 0.5, w: 0.1, h: 0.12, score: 0.9, verify: 0 }, { cx: 0.1, cy: 0.1, w: 0.1, h: 0.1, score: 0.95, verify: 0 }])
  const s = R.pickSamples(t, dets, 1000)
  if (s.length !== G.REID_SAMPLES) fail('samples ' + s.length)
  if (s.some((x) => x.frame % 2 !== 0 || x.frame < 10 || x.frame > 109)) fail('a sample is not a detected frame')
  if (s.some((x) => Math.abs(x.box[0] - 0.1) < 0.01)) fail('a sample is another face')
  if (s[0].frame !== 10 || s[s.length - 1].frame !== 108) fail('the samples do not span the track: ' + s.map((x) => x.frame))
  if (R.pickSamples(t, dets, 100).length !== 0) fail('a 10 px face was sampled')
  const weak = new Map([[20, [{ cx: 0.51, cy: 0.5, w: 0.1, h: 0.12, score: 0.5, verify: 0 }]]])
  if (R.pickSamples(t, weak, 1000).length !== 0) fail('a weak detection was sampled')
  if (R.pickSamples(mk(0, 200, 10), dets, 1000).length !== 0) fail('frames outside the track')
}

// ---- B1: a new run's people never join an old person (re-run, first detection after hand blurs), and no person ever holds two faces on screen together
{
  const M = await import('./src/lib/rerun.ts')
  const box = (cx) => [cx, 0.5, 0.1, 0.12]
  const mkb = (id, first, len, cx) => ({ id, first, boxes: Float32Array.from(Array.from({ length: len }, () => box(cx)).flat()), best: first })
  const cover = (ts) => JSON.stringify([...ts].map((t) => [t.id, t.first, Array.from(t.boxes)]).sort((a, b) => a[0] - b[0]))
  const noClash = (ts) => R.peopleOf(ts).every((p) => !p.tracks.some((a, i) => p.tracks.some((b, j) => i < j && R.overlaps(a.first, a.first + a.boxes.length / 4 - 1, b.first, b.first + b.boxes.length / 4 - 1))))
  const old = R.assignPeople([mkb(0, 0, 100, 0.2), mkb(1, 0, 100, 0.8)], [])
  const fresh = R.assignPeople([mkb(0, 0, 100, 0.5)], [])
  for (const mode of ['add', 'replace']) {
    const m = M.mergeRerun(old, new Set(), fresh, mode)
    if (!noClash(m.tracks)) fail('a re-run (' + mode + ') put two faces on screen together in one person')
    const people = R.peopleOf(m.tracks)
    const alice = people.find((p) => p.tracks.some((t) => t.id === 0))
    if (alice && alice.tracks.length !== 1) fail('Alice gained a track after a ' + mode + ' re-run')
    if (mode === 'add' && people.length !== 3) fail('people after Add ' + people.length)
    if (mode === 'add' && cover(m.tracks.filter((t) => t.id < 2)) !== cover(old)) fail('Add changed an old track')
  }
  // A fresh run that grouped two stretches of one face keeps them as one person, above every old key.
  const old2 = R.assignPeople([mkb(0, 0, 100, 0.2)], [])
  const fresh2 = R.assignPeople([mkb(0, 0, 40, 0.5), mkb(1, 60, 40, 0.5)], [[0, 1]])
  const m2 = M.mergeRerun(old2, new Set(), fresh2, 'add')
  const p2 = R.peopleOf(m2.tracks)
  if (p2.length !== 2 || !p2.some((p) => p.tracks.length === 2)) fail('the fresh grouping was lost or merged into an old person: ' + JSON.stringify(p2.map((p) => p.tracks.map((t) => t.id))))
  // First detection after hand blurs: hand blurs re-keyed above the new run's keys.
  const hand = R.mergePeople([{ ...mkb(5, 0, 10, 0.3), manual: true }, { ...mkb(6, 50, 10, 0.3), manual: true }], -6, -7)
  const newRun = R.assignPeople([mkb(0, 0, 100, 0.7), mkb(1, 0, 100, 0.2)], [])
  const rk = R.rekeyPeople(hand.map((t, i) => ({ ...t, id: 2 + i })), R.nextPerson(newRun.concat(hand.map((t, i) => ({ ...t, id: 2 + i })))))
  const all = [...newRun, ...rk]
  if (!noClash(all) || R.peopleOf(all).length !== 3) fail('hand blurs joined a new person: ' + R.peopleOf(all).length)
  // The safety net: a person that somehow holds two simultaneous faces is split, and a toggle on a person touches only its own tracks.
  const bad = [{ ...mkb(0, 0, 100, 0.2), person: 7 }, { ...mkb(1, 0, 100, 0.8), person: 7 }, { ...mkb(2, 200, 10, 0.2), person: 7 }, mkb(3, 0, 50, 0.5)]
  const ps = R.peopleOf(bad)
  if (!noClash(bad)) fail('the safety net left two faces in one person')
  if (ps.length !== 3) fail('people after the safety net ' + ps.length)
  const total = ps.flatMap((p) => p.tracks.map((t) => t.id)).sort().join()
  if (total !== '0,1,2,3') fail('a track was lost or doubled by the safety net: ' + total)
  const off = new Set()
  for (const t of ps.find((p) => p.tracks.some((x) => x.id === 1)).tracks) off.add(t.id)
  if (off.has(0) || off.has(3)) fail('a toggle on one person turned off another')
  const mp = R.mergePeople(bad, ps[0].key, ps[1].key)
  if (mp && !noClash(mp)) fail('a hand merge put two simultaneous faces together')
  // The coverage invariant: every operation keeps every track, its frames and boxes, so the set that is exported never changes.
  const base = [mkb(0, 0, 40, 0.2), mkb(1, 60, 40, 0.2), mkb(2, 0, 100, 0.8), mkb(3, 120, 10, 0.2)]
  const c0 = cover(base)
  const g = R.assignPeople(base, [[0, 1]])
  const ops = { grouped: g, merged: R.mergePeople(g, 0, 3), split: R.splitOut(g, [1]), unmerged: R.unmerge(g, 0), normalized: Array.from(R.normalizePeople(bad)) }
  for (const [k, v] of Object.entries(ops)) { if (v && k !== 'normalized' && cover(v) !== c0) fail('the tracks changed by ' + k) }
  if (cover(ops.normalized) !== cover(bad)) fail('the tracks changed by the safety net')
  const re = M.mergeRerun(g, new Set(), [], 'add')
  if (cover(re.tracks) !== c0) fail('an empty re-run changed the tracks')
}

// ---- round 2: a crop plan made at detection time never lends crops to a track it was not made of (ids deleted and reused, a split, Start here)
{
  const bx = (cx) => [cx, 0.5, 0.1, 0.12]
  const trk = (id, first, len, cx, manual) => ({ id, first, manual, boxes: Float32Array.from(Array.from({ length: len }, () => bx(cx)).flat()), best: first })
  const plan = [{ id: 3, frame: 400, box: bx(0.2) }, { id: 3, frame: 450, box: bx(0.2) }, { id: 3, frame: 499, box: bx(0.2) }]
  const kept = (t) => plan.filter((p) => p.id === t.id && R.keepPick(t, p.frame, p.box)).length
  if (kept(trk(3, 400, 100, 0.2)) !== 3) fail('the track the plan was made of lost its crops')
  // Alice's second appearance (id 3, the highest id) is deleted, then a hand blur on a passer-by takes id 3 at other frames: no crops.
  if (kept(trk(3, 600, 51, 0.7, true)) !== 0) fail('a reused id inherited crops (other frames)')
  // ...or even on the same frames but at another face.
  if (kept(trk(3, 400, 100, 0.7)) !== 0) fail('a reused id inherited crops (another face)')
  // A split: the new half has a new id (no crops), the first half keeps only the crops it still covers.
  const first = trk(3, 400, 50, 0.2)
  if (kept(first) !== 1) fail('the first half of a split keeps ' + kept(first))
  if (plan.filter((p) => p.id === 4).length !== 0) fail('plan ids')
  // Start here (trimmed to start at 440): the crops before it go. Re-followed elsewhere: all go.
  if (kept(trk(3, 440, 60, 0.2)) !== 2) fail('a trimmed track keeps ' + kept(trk(3, 440, 60, 0.2)))
  if (kept(trk(3, 400, 100, 0.25)) !== 0) fail('a re-followed track kept crops')
  // Grouping later: only blurs with no person yet are labelled, an existing person never changes, nothing joins a person it shares a frame with.
  const mkb = (id, first, len, cx, person) => ({ ...trk(id, first, len, cx), person })
  const base = [mkb(0, 0, 40, 0.2, 0), mkb(1, 60, 40, 0.2, 1), mkb(2, 0, 100, 0.8, 2), mkb(5, 120, 10, 0.2, undefined), mkb(6, 10, 10, 0.5, undefined), mkb(7, 130, 10, 0.5, undefined)]
  const out = R.addPeopleTo(base, [[0, 5], [2, 6], [6, 7], [0, 1], [2, 5]])
  const per = Object.fromEntries(out.map((t) => [t.id, t.person]))
  if (per[0] !== 0 || per[1] !== 1 || per[2] !== 2) fail('addPeopleTo changed an existing person: ' + JSON.stringify(per))
  if (per[5] !== 0) fail('a free blur did not join its person: ' + JSON.stringify(per))
  if (per[6] === 2 || per[6] === 0) fail('a blur on screen with its person joined it: ' + JSON.stringify(per))
  if (per[6] === undefined || per[6] !== per[7]) fail('free blurs of a new person were not joined: ' + JSON.stringify(per))
  if (R.peopleOf(out).some((p) => p.tracks.some((a, i) => p.tracks.some((b, j) => i < j && R.overlaps(a.first, a.first + a.boxes.length / 4 - 1, b.first, b.first + b.boxes.length / 4 - 1))))) fail('addPeopleTo left two faces on screen together in one person')
  if (JSON.stringify(out.map((t) => [t.id, t.first, Array.from(t.boxes)])) !== JSON.stringify(base.map((t) => [t.id, t.first, Array.from(t.boxes)]))) fail('addPeopleTo changed the tracks')
  if (R.addPeopleTo([{ ...trk(8, 0, 10, 0.2, true), person: undefined }, mkb(9, 20, 10, 0.2, undefined)], [[8, 9]]).some((t) => t.person !== undefined)) fail('a hand blur was grouped')
  // A person with a stretch turned off is not joined by a free blur: the free ones make a new person.
  {
    const t0 = { ...mkb(20, 0, 10, 0.2, 20) }, t1 = { ...mkb(21, 30, 10, 0.2, undefined) }
    const joined = R.addPeopleTo([t0, t1], [[20, 21]])
    if (joined.find((t) => t.id === 21).person !== 20) fail('without a lock the free blur should join: ' + JSON.stringify(joined.map((t) => t.person)))
    const kept = R.addPeopleTo([t0, t1], [[20, 21]], new Set([20]))
    if (kept.find((t) => t.id === 21).person === 20 || kept.find((t) => t.id === 20).person !== 20) fail('a free blur joined a person with a stretch turned off')
  }
  // An off blur is never given a person by the grouping, and never shares one with a blurred face: it stays alone, the blurred ones group.
  {
    const a = mkb(30, 0, 10, 0.2, undefined), b = mkb(31, 30, 10, 0.2, undefined), c = mkb(32, 60, 10, 0.2, undefined)
    const r = R.settleAlone(R.addPeopleTo([a, b, c], [[30, 31, 32]], new Set([30])), new Set([30, 31, 32]))
    const p = (id) => r.find((t) => t.id === id).person
    if (p(31) !== p(32)) fail('the blurred faces should group: ' + JSON.stringify(r.map((t) => t.person)))
    if (p(30) === p(31)) fail('an off blur was grouped with a blurred one')
    // A re-run's new person made of an off and a blurred blur is taken apart; one that is all off or all on, or holds an old blur, is left.
    const n = (id, person) => ({ ...mkb(id, id * 10, 5, 0.2, person) })
    const t0 = [n(40, 40), n(41, 40), n(42, 42), n(43, 42), n(44, 44), n(45, 44)]
    const sep = R.separateOff(t0, new Set([40, 42, 43]), new Set([40, 41, 42, 43, 44]))
    const q = (id) => sep.find((t) => t.id === id).person
    if (q(40) === q(41)) fail('the off and the blurred blur stayed one person')
    if (q(42) !== q(43)) fail('an all-off person was taken apart')
    if (q(44) !== q(45)) fail('a person with an old blur was changed')
    if (new Set(sep.map((t) => t.person)).size !== 4) fail('the people after separateOff: ' + JSON.stringify(sep.map((t) => t.person)))
  }
  // Blurs compared and found alone are settled into their own people (so they are not offered again), never joined, boxes untouched.
  {
    const settled = R.settleAlone(out, new Set(out.map((t) => t.id)))
    if (settled.some((t) => t.person === undefined)) fail('settleAlone left a blur without a person')
    if (R.peopleOf(settled).length !== R.peopleOf(out).length) fail('settleAlone changed the number of people')
    if (JSON.stringify(settled.map((t) => [t.id, t.first, Array.from(t.boxes)])) !== JSON.stringify(out.map((t) => [t.id, t.first, Array.from(t.boxes)]))) fail('settleAlone changed the tracks')
    if (R.settleAlone([{ ...trk(8, 0, 10, 0.2, true), person: undefined }], new Set([8]))[0].person !== undefined) fail('a hand blur was given a person')
  }
}

// ---- round 3: ids are never reused (a deleted blur's id can linger in the off list of a reopened project), and a grouping answer only labels blurs as they were sent
{
  const I = await import('./src/lib/ids.ts')
  const tr = (id) => ({ id })
  // A shown (off) hand blur 12 was deleted; the project is saved and reopened: no blur 12, no crops of it, but off still lists it.
  const tracks = [tr(0), tr(1), tr(2)]
  const mark = I.idMarkOf(tracks, [{ id: 1 }], [12])
  if (mark !== 13) fail('idMark ignores the off list: ' + mark)
  const id = I.freshTrackId(tracks, 0, new Set([3, 4]))
  if (id !== 5) fail('a fresh id is in the off list: ' + id)
  if (I.freshTrackId(tracks, mark, new Set([12])) !== 13) fail('fresh id after reload ' + I.freshTrackId(tracks, mark, new Set([12])))
  if (I.freshTrackId(tracks, 0, new Set()) !== 3) fail('fresh id plain')
  // Blurs edited while the grouping ran are not labelled; the rest of their group is.
  const A = new Float32Array(8), B = new Float32Array(8), C = new Float32Array(8), D = new Float32Array(8)
  const sent = new Map([[0, { boxes: A, first: 0 }], [1, { boxes: B, first: 50 }], [2, { boxes: C, first: 100 }], [3, { boxes: D, first: 150 }]])
  const now = new Map([[0, { boxes: A, first: 0 }], [1, { boxes: new Float32Array(8), first: 50 }] /* re-followed or split: new boxes */, [2, { boxes: C, first: 101 }] /* trimmed: start moved */, [3, { boxes: D, first: 150 }]])
  const g = R.unchangedGroups([[0, 1, 3], [1, 2], [0, 9]], sent, now)
  if (JSON.stringify(g) !== '[[0,3]]') fail('unchangedGroups ' + JSON.stringify(g))
}
console.log(JSON.stringify({ ok: true }))
`
const r = JSON.parse(execFileSync(process.execPath, ['--experimental-strip-types', '--no-warnings', '--input-type=module', '-e', script], { cwd: path.join(__dirname, '..') }).toString().trim().split('\n').pop())
if (!r.ok) { console.error('FAIL', r.fail); process.exit(1) }
console.log('reid: ok')
