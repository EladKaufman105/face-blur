// The hidden game's rules (Settings, five taps on the version): spawn, physics, difficulty, hit test, combo, lives, score.
// Pure: no page, no sound, no drawing. The app's copy is ui/egg/EggLogic.kt, with the same constants: change both together.
// Units are CSS px (dp in the app), seconds.

export const FACES = 20
export const LIVES = 3
/** The least time between white flashes: at most three in a second (photosensitivity). */
export const FLASH_GAP = 0.4
export const FLASH = 0.75
export const FLASH_FADE = 3.2
export const SHAKE = 0.35
export const COMBO_TIME = 0.4
export const COMBO_MIN = 3
/** The attract mode's pause between faces behind the start card. */
export const IDLE_GAP = 0.75

export type Kind = 'face' | 'dog' | 'cat' | 'magic'
export type Mode = 'start' | 'play' | 'over' | 'pause'
export interface Thing {
  kind: Kind
  /** Which of the faces (a face only). */
  face: number
  x: number; y: number; vx: number; vy: number; r: number; a: number; va: number
  /** Blurred, or touched: a second stroke does nothing. */
  done: boolean
  gone: boolean
  pop: number
}
export type Ev =
  | { e: 'hide'; x: number; y: number; r: number; face: number; streak: number }
  | { e: 'animal'; kind: 'dog' | 'cat'; x: number }
  | { e: 'magic'; x: number; y: number }
  | { e: 'miss'; x: number }
  | { e: 'combo'; n: number }
  | { e: 'over' }

export const radius = (w: number, h: number) => Math.max(38, Math.min(72, Math.min(w, h) * 0.142))
export const gravity = (h: number) => h * 1.25
export const startsEasy = (wave: number) => wave <= 3
/** The curve of a wave's size: it throws up to this many things, or one more while the curve is between two whole numbers. */
export const waveMax = (clock: number) => Math.min(4, Math.floor(1.6 + clock / 13))
/** The chance that a thing is a dog or a cat. */
export const animalChance = (clock: number) => Math.min(0.24, 0.1 + clock / 500)
export const MAGIC_ABOVE = 0.972
export const waveGap = (clock: number, n: number) => Math.max(0.62, 1.45 - clock * 0.011) + n * 0.14

/** A small seeded random source (mulberry32): the tests replay a round. */
export function seeded(seed: number): () => number {
  let a = seed >>> 0
  return () => {
    a = (a + 0x6d2b79f5) >>> 0
    let t = Math.imul(a ^ (a >>> 15), 1 | a)
    t ^= t + Math.imul(t ^ (t >>> 7), 61 | t)
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296
  }
}

/** Whether the finger's segment a-b crosses the thing: the whole segment, so a fast finger hits too. */
export function crosses(ax: number, ay: number, bx: number, by: number, o: { x: number; y: number; r: number; kind: Kind }): boolean {
  const dx = bx - ax, dy = by - ay, l = dx * dx + dy * dy
  const u = l ? Math.max(0, Math.min(1, ((o.x - ax) * dx + (o.y - ay) * dy) / l)) : 0
  return Math.hypot(ax + dx * u - o.x, ay + dy * u - o.y) < o.r * (o.kind === 'face' ? 1 : 0.72)
}

export class Egg {
  w = 360; h = 640; r = 51
  mode: Mode = 'start'
  things: Thing[] = []
  /** The faces blurred this round, in order. */
  wall: number[] = []
  score = 0
  lives = LIVES
  clock = 0
  next = 0
  waves = 0
  combo = 0
  comboT = 0
  flash = 0
  shake = 0
  stop = 0
  /** How far the page behind has blurred (0 to 1); the first faces come when it has. */
  open: number
  private time = 0
  private flashAt = -FLASH_GAP
  private rand: () => number
  readonly calm: boolean
  private out: Ev[] = []

  constructor(rand: () => number = Math.random, calm = false) {
    this.rand = rand
    this.calm = calm
    this.open = calm ? 1 : -0.35
  }

  private sized = false

  /**
   * The field's size. A change (a rotation, a resized window) pauses a round, and what is in the air keeps its place and its
   * path in proportion, so no face is lost to it.
   */
  resize(w: number, h: number) {
    const r = radius(w, h)
    if (this.sized && (Math.abs(w - this.w) >= 1 || Math.abs(h - this.h) >= 1)) {
      const kx = w / this.w, ky = h / this.h
      for (const o of this.things) {
        o.x *= kx
        o.vx *= kx
        // Below the bottom edge: as far below it, in radii.
        o.y = o.y <= this.h ? o.y * ky : h + (o.y - this.h) * r / o.r
        o.vy *= ky
        o.r = r
      }
      this.pause()
    }
    this.sized = true
    this.w = w
    this.h = h
    this.r = r
  }

  private rnd(a: number, b: number) { return a + this.rand() * (b - a) }
  private face() { return Math.floor(this.rand() * FACES) }

  launch(kind: Kind, face = 0, x?: number) {
    const { w, h, r } = this, g = gravity(h)
    const up = h * this.rnd(0.55, 0.8), vy = -Math.sqrt(2 * g * up), air = 2 * -vy / g, to = this.rnd(w * 0.2, w * 0.8)
    const at = x ?? this.rnd(r, w - r)
    const o: Thing = { kind, face, x: at, y: h + r, vx: (to - at) / air, vy, r, a: this.rnd(-0.4, 0.4), va: this.rnd(-1.6, 1.6), done: false, gone: false, pop: 0 }
    this.things.push(o)
    return o
  }

  private wave() {
    this.waves++
    const t = this.clock, easy = startsEasy(this.waves), n = easy ? 1 : 1 + Math.floor(this.rand() * Math.min(4, 1.6 + t / 13))
    for (let i = 0; i < n; i++) {
      const p = this.rand(), bad = easy ? 0 : animalChance(t)
      if (p < bad) this.launch(this.rand() < 0.5 ? 'dog' : 'cat')
      else if (p > MAGIC_ABOVE && !easy) this.launch('magic')
      else this.launch('face', this.face())
    }
    this.next = waveGap(t, n)
  }

  begin() {
    this.things = []; this.wall = []; this.score = 0; this.lives = LIVES; this.clock = 0; this.next = 0.4
    this.waves = 0; this.combo = 0; this.comboT = 0; this.flash = 0; this.shake = 0; this.stop = 0; this.mode = 'play'
  }

  pause() { if (this.mode === 'play') this.mode = 'pause' }
  resume() { if (this.mode === 'pause') this.mode = 'play' }

  private endCombo() {
    if (this.combo >= COMBO_MIN) { this.score += this.combo; this.out.push({ e: 'combo', n: this.combo }) }
    this.combo = 0
  }

  private lose() {
    this.lives--
    this.shake = this.calm ? 0 : SHAKE
    if (this.lives > 0) return
    this.endCombo()
    this.mode = 'over'
    this.out.push({ e: 'over' })
  }

  private hide(o: Thing) {
    o.done = true; o.pop = 0.16
    this.score++
    this.wall.push(o.face)
    this.combo++
    this.comboT = COMBO_TIME
    this.stop = this.calm ? 0 : 0.035
    this.out.push({ e: 'hide', x: o.x, y: o.y, r: o.r, face: o.face, streak: this.combo - 1 })
  }

  private hit(o: Thing) {
    if (o.done) return
    if (o.kind === 'face') return this.hide(o)
    o.done = true
    if (o.kind === 'magic') {
      o.gone = true
      this.out.push({ e: 'magic', x: o.x, y: o.y })
      for (const q of this.things) if (!q.done && q.kind === 'face') this.hide(q)
      return
    }
    // A dog or a cat: it flies off, and a life with it.
    o.vy = -this.h * (o.kind === 'dog' ? 0.5 : 0.55)
    this.out.push({ e: 'animal', kind: o.kind, x: o.x })
    this.lose()
  }

  /** A move of the finger from a to b: what the stroke crosses is blurred. Nothing outside a round. */
  swipe(ax: number, ay: number, bx: number, by: number): Ev[] {
    this.out = []
    for (const o of this.things) if (this.mode === 'play' && crosses(ax, ay, bx, by, o)) this.hit(o)
    this.things = this.things.filter((o) => !o.gone)
    return this.out
  }

  /** One frame of [dt] seconds. */
  step(dt: number): Ev[] {
    this.out = []
    this.time += dt
    this.flash = Math.max(0, this.flash - dt * FLASH_FADE)
    this.shake = Math.max(0, this.shake - dt)
    if (this.mode === 'pause') return this.out
    if (this.open < 1) this.open = Math.min(1, this.open + dt * 1.6)
    if (this.stop > 0) { this.stop -= dt; return this.out }
    if (this.comboT > 0 && (this.comboT -= dt) <= 0) this.endCombo()
    if (this.mode === 'play') {
      this.clock += dt
      if ((this.next -= dt) <= 0) this.wave()
    } else if (this.mode === 'start' && this.open >= 1 && (this.next -= dt) <= 0) {
      this.launch('face', this.face())
      this.next = IDLE_GAP
    }
    const g = gravity(this.h)
    for (const o of this.things) {
      o.vy += g * dt; o.x += o.vx * dt; o.y += o.vy * dt; o.a += o.va * dt; o.pop = Math.max(0, o.pop - dt)
      if (o.y > this.h + o.r * 1.3 && o.vy > 0) {
        o.gone = true
        if (this.mode === 'play' && !o.done && o.kind === 'face') {
          if (!this.calm && this.time - this.flashAt >= FLASH_GAP) { this.flash = FLASH; this.flashAt = this.time }
          this.out.push({ e: 'miss', x: o.x })
          this.lose()
        }
      }
    }
    this.things = this.things.filter((o) => !o.gone)
    return this.out
  }
}
