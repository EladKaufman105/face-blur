// The hidden game's rules (lib/egg.ts, lib/egg-taps.ts; the app's twin is EggLogicTest.kt), seeded: a face that falls costs a life,
// so does a dog or a cat, a fast finger's whole segment hits, the streak's bonus, the difficulty curve, the magic cube, the five
// taps, and never more than three white flashes a second (none with less motion). Pure, no browser. Run: node tests/egg.cjs
const path = require('path')
const { execFileSync } = require('child_process')
const script = `
const fail = (m) => { console.log(JSON.stringify({ fail: m })); process.exit(0) }
const ok = (c, m) => { if (!c) fail(m) }
const E = await import('./src/lib/egg.ts')
const { tapCounter } = await import('./src/lib/egg-taps.ts')
const game = (calm = false, seed = 7) => { const g = new E.Egg(E.seeded(seed), calm); g.resize(390, 800); g.begin(); return g }
// One thing on an otherwise quiet field, standing at the middle.
const put = (g, kind, x = 195, y = 400) => { g.next = 1e9; const o = g.launch(kind, 2); Object.assign(o, { x, y, vx: 0, vy: 0 }); return o }
const run = (g, s, dt = 1 / 60) => { const out = []; for (let t = 0; t < s; t += dt) out.push(...g.step(dt)); return out }

{ // a miss costs a life; the third ends the round
  const g = game()
  for (let i = 0; i < 3; i++) { put(g, 'face', 195, 900).vy = 10; const ev = g.step(1 / 60); ok(ev.some((e) => e.e === 'miss'), 'no miss'); ok(g.lives === 2 - i, 'lives ' + g.lives); ok((g.mode === 'over') === (i === 2), 'mode ' + g.mode) }
  put(g, 'face', 195, 900).vy = 10; g.step(1 / 60); ok(g.lives === 0, 'a miss after the end counted')
}
{ // a dog that falls is no miss, a touched one costs a life, once
  const g = game()
  put(g, 'dog', 195, 900).vy = 10; g.step(1 / 60); ok(g.lives === 3, 'a falling dog cost a life')
  for (const kind of ['dog', 'cat']) {
    const before = g.lives; put(g, kind)
    ok(g.swipe(100, 400, 300, 400).filter((e) => e.e === 'animal').length === 1, kind + ' not hit'); g.swipe(300, 400, 100, 400)
    ok(g.lives === before - 1 && g.score === 0, kind + ' lives ' + g.lives)
    g.things = []
  }
}
{ // the whole segment hits: both ends far from the face
  const g = game(); put(g, 'face')
  g.swipe(-500, 400, 900, 400); ok(g.score === 1 && g.wall[0] === 2, 'a fast finger missed')
  put(g, 'face'); g.swipe(0, 400 - g.r - 2, 390, 400 - g.r - 2); ok(g.score === 1, 'a stroke beside the face hit')
  const d = put(g, 'dog'); g.things = [d]; g.swipe(0, 400 - g.r * 0.8, 390, 400 - g.r * 0.8); ok(g.lives === 3, 'an animal has the smaller reach')
}
{ // three in one stroke: +3; two: nothing
  const g = game(); for (const x of [80, 195, 300]) put(g, 'face', x)
  g.swipe(0, 400, 390, 400); ok(g.score === 3, 'score ' + g.score)
  const ev = run(g, 0.6); ok(ev.some((e) => e.e === 'combo' && e.n === 3) && g.score === 6, 'no bonus ' + g.score)
  g.things = []; for (const x of [80, 300]) put(g, 'face', x)
  g.swipe(0, 400, 390, 400); run(g, 0.6); ok(g.score === 8, 'a bonus for two ' + g.score)
}
{ // the magic cube blurs every face on the field, never the dog
  const g = game(); put(g, 'face', 60, 100); put(g, 'face', 330, 700); const dog = put(g, 'dog', 60, 700); put(g, 'magic')
  const ev = g.swipe(150, 400, 240, 400); ok(ev.some((e) => e.e === 'magic') && g.score === 2 && g.lives === 3 && !dog.done, 'magic')
}
{ // the difficulty curve
  ok(E.waveMax(0) === 1 && E.waveMax(20) === 3 && E.waveMax(500) === 4, 'waveMax')
  ok(Math.abs(E.animalChance(0) - 0.1) < 1e-9 && E.animalChance(1000) === 0.24, 'animalChance')
  ok(E.waveGap(0, 1) > E.waveGap(30, 1) && Math.abs(E.waveGap(500, 1) - 0.76) < 1e-9, 'waveGap')
  ok(E.radius(100, 100) === 38 && E.radius(2000, 2000) === 72 && Math.abs(E.radius(390, 800) - 55.38) < 1e-9, 'radius')
  // the first three waves are one face each, and the same seed gives the same round
  const g = game(); const first = []
  while (g.waves < 3) { const n = g.things.length, w = g.waves; g.step(1 / 60); if (g.waves > w) first.push(...g.things.slice(n)) }
  ok(first.length === 3 && first.every((o) => o.kind === 'face'), 'the easy start')
  const a = game(false, 3), b = game(false, 3); run(a, 8); run(b, 8); ok(JSON.stringify(a.things) === JSON.stringify(b.things), 'not seeded')
}
{ // the waves' sizes for one seed: the app's test has the same numbers
  const g = game(false, 5), sizes = []
  while (sizes.length < 60) { g.next = 0; g.step(0.25); sizes.push(g.things.length); g.things = [] }
  ok(sizes.join('') === '111112111221122221222212121221211132132212231111211212231333', 'wave sizes ' + sizes.join(''))
}
{ // the attract mode behind the start card: faces only, nothing to lose
  const g = new E.Egg(E.seeded(1)); g.resize(390, 800); const ev = run(g, 6)
  ok(g.mode === 'start' && g.things.length > 0 && g.things.every((o) => o.kind === 'face') && ev.length === 0 && g.lives === 3, 'attract mode')
}
{ // never more than three flashes in any second, even with a face falling on every frame and rounds restarted at once
  const g = game(); const flashes = []; let time = 0
  for (let i = 0; i < 600; i++) {
    if (g.mode !== 'play') g.begin()
    put(g, 'face', 195, 900).vy = 10
    const was = g.flash; time += 1 / 60; g.step(1 / 60)
    if (g.flash > was) flashes.push(time)
  }
  ok(flashes.length > 5, 'no flashes')
  for (const t of flashes) ok(flashes.filter((u) => u >= t && u < t + 1).length <= 3, 'more than 3 flashes in a second')
  const calm = game(true); put(calm, 'face', 195, 900).vy = 10; calm.step(1 / 60); ok(calm.flash === 0 && calm.shake === 0 && calm.lives === 2, 'less motion')
}
{ // pause: nothing moves
  const g = game(); const o = put(g, 'face'); o.vy = 100; g.pause(); run(g, 1); ok(o.y === 400, 'moved while paused'); g.swipe(0, 400, 390, 400); ok(g.score === 0, 'hit while paused'); g.resume(); run(g, 0.1); ok(o.y > 400, 'did not resume')
}
{ // a new size pauses a round and keeps what is in the air in proportion: nothing is lost to it
  for (const [w, h] of [[800, 390], [390, 1600], [300, 500]]) {
    const g = game(); const up = put(g, 'face', 100, 200); const low = put(g, 'face', 300, 800 + g.r); low.vy = 10
    g.resize(w, h)
    ok(g.mode === 'pause' && g.lives === 3, 'not paused')
    ok(Math.abs(up.x - 100 * w / 390) < 1e-6 && Math.abs(up.y - 200 * h / 800) < 1e-6 && up.r === g.r, 'not in proportion')
    ok(low.y > h && low.y < h + low.r * 1.3, 'below the edge ' + low.y)
    g.resume(); up.vy = 0; const ev = g.step(1 / 600); ok(g.lives === 3 && g.things.length === 2 && !ev.length, 'lost to the new size')
  }
  const g = game(); g.resize(390, 800); ok(g.mode === 'play', 'the same size paused')
}
{ // five taps within four seconds; the notes climb
  const tap = tapCounter(); const notes = [0, 300, 600, 900].map((t) => tap(t)); ok(notes.map((x) => x.note).join() === '0,1,2,3' && !notes.some((x) => x.open), 'notes')
  const fifth = tap(1200); ok(fifth.open && fifth.note === 4, 'fifth tap')
  ok(tap(1300).note === 0, 'the count starts again')
  const slow = tapCounter(); for (let i = 0; i < 12; i++) ok(!slow(i * 1100).open, 'slow taps opened it')
}
console.log(JSON.stringify({ ok: true }))
`
const r = JSON.parse(execFileSync(process.execPath, ['--experimental-strip-types', '--no-warnings', '--input-type=module', '-e', script], { cwd: path.join(__dirname, '..') }).toString().trim().split('\n').pop())
if (!r.ok) { console.error('FAIL', r.fail); process.exit(1) }
console.log('egg: ok')
