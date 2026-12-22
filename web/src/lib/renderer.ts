// Draws a video frame with its faces blurred, pixelated or covered (WebGL2), the same look as
// the Android app: a soft ellipse around each face, blur relative to the face's size.
import type { Look } from './types'
import type { Background } from './background'

export interface Ellipse {
  /** Pixels, image orientation (origin top-left). */
  cx: number
  cy: number
  rx: number
  ry: number
  alpha: number
}

const MASK_INNER = 0.7
const MASK_OUTER = 1.15
const SLOT = 128

const VS = `#version 300 es
in vec2 aPos;
out vec2 vUV;
void main() { vUV = aPos * 0.5 + 0.5; gl_Position = vec4(aPos, 0.0, 1.0); }`

// Full frame copy: canvas pixel -> source texel (the texture's row 0 is the image's top).
const COPY_FS = `#version 300 es
precision highp float;
in vec2 vUV;
uniform sampler2D uSrc;
out vec4 o;
void main() { o = texture(uSrc, vec2(vUV.x, 1.0 - vUV.y)); }`

// The region around a face, pre-shrunk through the mipmaps (a box filter) into a SLOT square.
const ROI_FS = `#version 300 es
precision highp float;
in vec2 vUV;
uniform sampler2D uSrc;
uniform vec2 uSrcSize;
uniform vec3 uRoi; // x, y (top-left, px), side
uniform float uLod;
out vec4 o;
void main() {
  vec2 p = uRoi.xy + vec2(vUV.x, 1.0 - vUV.y) * uRoi.z;
  o = textureLod(uSrc, clamp(p, vec2(0.5), uSrcSize - 0.5) / uSrcSize, uLod);
}`

const GAUSS_FS = `#version 300 es
precision highp float;
in vec2 vUV;
uniform sampler2D uSrc;
uniform vec2 uDir; // one texel along the pass
uniform float uSigma;
out vec4 o;
void main() {
  float s = max(uSigma, 0.5);
  vec4 acc = texture(uSrc, vUV);
  float tw = 1.0;
  for (int i = 1; i <= 32; i++) {
    float x = float(i);
    if (x > 3.0 * s) break;
    float w = exp(-0.5 * x * x / (s * s));
    acc += w * (texture(uSrc, vUV + uDir * x) + texture(uSrc, vUV - uDir * x));
    tw += 2.0 * w;
  }
  o = acc / tw;
}`

// The face's effect over the frame, through a soft ellipse.
const COMP_VS = `#version 300 es
in vec2 aPos;
uniform vec3 uRoi;
uniform vec2 uCanvas;
out vec2 vImg;
void main() {
  vImg = uRoi.xy + (aPos * 0.5 + 0.5) * uRoi.z;
  gl_Position = vec4(vImg.x / uCanvas.x * 2.0 - 1.0, 1.0 - vImg.y / uCanvas.y * 2.0, 0.0, 1.0);
}`

const COMP_FS = `#version 300 es
precision highp float;
in vec2 vImg;
uniform sampler2D uSrc;
uniform sampler2D uBlur;
uniform vec2 uSrcSize;
uniform vec3 uRoi;
uniform vec4 uEll; // cx, cy, rx, ry (px)
uniform int uMode; // 0 blur, 1 pixelate, 2 solid
uniform float uBlock;
uniform float uAlpha;
out vec4 o;
void main() {
  vec2 d = (vImg - uEll.xy) / uEll.zw;
  float e = length(d);
  if (uMode == 0) {
    vec2 uv = vec2((vImg.x - uRoi.x) / uRoi.z, 1.0 - (vImg.y - uRoi.y) / uRoi.z);
    float a = 1.0 - smoothstep(${MASK_INNER.toFixed(2)}, ${MASK_OUTER.toFixed(2)}, e);
    o = vec4(texture(uBlur, uv).rgb, a * uAlpha);
  } else if (uMode == 1) {
    vec2 c = (floor(vImg / uBlock) + 0.5) * uBlock;
    float a = 1.0 - smoothstep(0.96, 1.02, e);
    o = vec4(textureLod(uSrc, c / uSrcSize, log2(uBlock)).rgb, a * uAlpha);
  } else {
    float a = 1.0 - smoothstep(0.96, 1.02, e);
    o = vec4(0.07, 0.07, 0.09, a * uAlpha);
  }
}`

// The background replaced or blurred behind the people (from their mask) or in front of a green
// or blue screen, as in the app. uv here is bottom-up; every texture's row 0 is the image's top.
const BG_FS = `#version 300 es
precision highp float;
in vec2 vUV;
uniform sampler2D uSrc;
uniform sampler2D uMask;
uniform sampler2D uBg;
uniform int uSource; // 0 people, 1 a screen
uniform int uFill;   // 1 blur, 2 color, 3 picture
uniform int uKeyChannel;
uniform vec3 uColor;
uniform vec2 uKey;
uniform float uTol;
uniform vec2 uRadius;
uniform vec4 uBgMap;
uniform vec2 uMaskTexel;
uniform float uFlipY; // 1: drawn into a texture, whose row 0 must be the image's top
out vec4 o;
vec3 srcAt(vec2 uv) { return texture(uSrc, vec2(uv.x, 1.0 - uv.y)).rgb; }
float maskAt(vec2 uv) { return texture(uMask, vec2(uv.x, 1.0 - uv.y)).r; }
vec2 cbcr(vec3 c) { return vec2(-0.168736 * c.r - 0.331264 * c.g + 0.5 * c.b, 0.5 * c.r - 0.418688 * c.g - 0.081312 * c.b); }
// How much of the point is foreground: quick, for the blur's samples.
float fgAlpha(vec2 uv) {
  if (uSource == 0) return smoothstep(0.3, 0.7, maskAt(uv));
  return smoothstep(uTol, uTol + 0.08, distance(cbcr(srcAt(uv)), uKey));
}
// The person mask is coarse: around each point it's averaged over neighbours that look alike
// (joint bilateral), so its edge snaps to the picture's own edges.
float personAlpha(vec2 uv) {
  vec3 c0 = srcAt(uv);
  float acc = 0.0, wsum = 0.0;
  for (int j = -2; j <= 2; j++) {
    for (int i = -2; i <= 2; i++) {
      vec2 d = vec2(float(i), float(j)) * uMaskTexel;
      vec3 dc = srcAt(uv + d) - c0;
      float w = exp(-dot(dc, dc) * 40.0 - float(i * i + j * j) * 0.3);
      acc += maskAt(uv + d) * w;
      wsum += w;
    }
  }
  return smoothstep(0.38, 0.62, acc / wsum);
}
void main() {
  vec2 uv0 = uFlipY > 0.5 ? vec2(vUV.x, 1.0 - vUV.y) : vUV;
  vec3 fg = srcAt(uv0);
  float a = uSource == 0 ? personAlpha(uv0) : fgAlpha(uv0);
  if (uSource == 1) {
    // Spill: the screen's color reflected on the subject is taken out.
    if (uKeyChannel == 1) fg.g = min(fg.g, max(fg.r, fg.b));
    else fg.b = min(fg.b, max(fg.r, fg.g));
  }
  vec3 bg;
  if (uFill == 2) {
    bg = uColor;
  } else if (uFill == 3) {
    bg = texture(uBg, vec2(uv0.x, 1.0 - uv0.y) * uBgMap.xy + uBgMap.zw).rgb;
  } else {
    // A disc of samples from the background only, so the person leaves no halo.
    vec3 acc = vec3(0.0);
    float wsum = 0.0;
    for (int i = 0; i < 28; i++) {
      float fi = float(i);
      float r = sqrt((fi + 0.5) / 28.0);
      float th = fi * 2.39996;
      vec2 uv = clamp(uv0 + vec2(cos(th), sin(th)) * r * uRadius, 0.0, 1.0);
      float w = 1.0 - fgAlpha(uv) + 0.03;
      acc += srcAt(uv) * w;
      wsum += w;
    }
    bg = acc / wsum;
  }
  o = vec4(mix(bg, fg, a), 1.0);
}`

// A full-frame picture with transparency (the watermark), over everything.
const OVERLAY_FS = `#version 300 es
precision highp float;
in vec2 vUV;
uniform sampler2D uSrc;
out vec4 o;
void main() { o = texture(uSrc, vec2(vUV.x, 1.0 - vUV.y)); }`

// The soft cover: a frame whose faces are not found yet, the whole of it under a blur no face can be made out through, a bit darkened.
// The least sigma is 5.5% of the frame's long side: a face blur's sigma is the face's size x (0.035 + 0.075 x strength), so this is the
// strongest face blur for any face up to half the frame, and never below the weakest for a face as large as the frame.
/** What is drawn: a margin over the 5.5% for the kernel being cut at three sigmas. */
const COVER_SIGMA = 0.06
/** The longest sigma, in texels, the pass below reaches (25 taps a side). */
const COVER_MAX_SIGMA = 8
// One pass of its Gaussian over level uLod of a picture in the uScale corner of uSrc, mirrored at its edges (a clamp would weigh the
// edge's own texels up, so blur them less). uDir: one texel along the pass, in the picture's own 0..1.
const COVER_GAUSS_FS = `#version 300 es
precision highp float;
in vec2 vUV;
uniform sampler2D uSrc;
uniform float uLod;
uniform vec2 uScale;
uniform vec2 uDir;
uniform float uSigma;
out vec4 o;
vec3 at(vec2 p) { return textureLod(uSrc, (1.0 - abs(1.0 - mod(p, 2.0))) * uScale, uLod).rgb; }
void main() {
  float k = -0.5 / (uSigma * uSigma);
  float reach = 3.0 * uSigma + 0.5;
  vec3 acc = at(vUV);
  float total = 1.0;
  for (int i = 1; i <= 25; i++) {
    float fi = float(i);
    if (fi > reach) break;
    float w = exp(fi * fi * k);
    acc += (at(vUV + uDir * fi) + at(vUV - uDir * fi)) * w;
    total += 2.0 * w;
  }
  o = vec4(acc / total, 1.0);
}`
// The small blurred picture (uRegion texels in the corner of uSrc, row 0 the image's top) over the whole canvas, bicubic (a B-spline,
// four bilinear taps: no grid of the small texels shows), mixed towards a dark tone.
const COVER_DRAW_FS = `#version 300 es
precision highp float;
in vec2 vUV;
uniform sampler2D uSrc;
uniform vec2 uRegion;
uniform float uTexel;
out vec4 o;
vec3 at(vec2 t) {
  vec2 e = 1.0 - abs(1.0 - mod(t / uRegion, 2.0));
  return textureLod(uSrc, clamp(e * uRegion, vec2(0.5), uRegion - 0.5) * uTexel, 0.0).rgb;
}
void main() {
  vec2 p = vec2(vUV.x, 1.0 - vUV.y) * uRegion - 0.5;
  vec2 i = floor(p);
  vec2 f = p - i;
  vec2 f2 = f * f;
  vec2 f3 = f2 * f;
  vec2 w0 = (1.0 - 3.0 * f + 3.0 * f2 - f3) / 6.0;
  vec2 w1 = (4.0 - 6.0 * f2 + 3.0 * f3) / 6.0;
  vec2 w3 = f3 / 6.0;
  vec2 g0 = w0 + w1;
  vec2 g1 = 1.0 - g0;
  vec2 t0 = i - 0.5 + w1 / g0;
  vec2 t1 = i + 1.5 + w3 / g1;
  vec3 c = g0.y * (g0.x * at(t0) + g1.x * at(vec2(t1.x, t0.y)))
         + g1.y * (g0.x * at(vec2(t0.x, t1.y)) + g1.x * at(t1));
  o = vec4(mix(c, vec3(0.07, 0.07, 0.09), 0.25), 1.0);
}`

type Prog = { p: WebGLProgram; u: Record<string, WebGLUniformLocation | null> }

export class BlurRenderer {
  readonly gl: WebGL2RenderingContext
  private quad: WebGLBuffer
  private copy: Prog
  private roi: Prog
  private gauss: Prog
  private comp: Prog
  private src: WebGLTexture
  private fbo: WebGLFramebuffer[] = []
  private fboTex: WebGLTexture[] = []
  private overlayProg: Prog
  /** The soft cover's two programs, made at its first use (null: not yet; a failure to make them leaves covered frames dark). */
  private coverProgs: { gauss: Prog; draw: Prog } | null = null
  private overlayTex: WebGLTexture | null = null
  private srcW = 0
  private srcH = 0
  private bgProg: Prog
  private bg: Background | null = null
  private maskTex: WebGLTexture | null = null
  private maskKey: unknown = null
  private maskW = 1
  private maskH = 1
  private hasMask = false
  private bgTex: WebGLTexture | null = null
  private bgKey: unknown = null
  private bgW = 1
  private bgH = 1
  // The frame with its background changed, as a texture: the faces are blurred from it, not from the original frame (which has the
  // screen or the background the faces' surroundings would carry back). Only made while a background is on.
  private offTex: WebGLTexture | null = null
  private offFbo: WebGLFramebuffer | null = null
  private offW = 0
  private offH = 0
  /** The driver refused a framebuffer of the size [offW] x [offH]. */
  private offBad = false
  /** What the faces are drawn from: the frame as shot, or the offscreen frame with the new background. */
  private faceSrc: WebGLTexture
  /** The key of the frame in [src] (the caller's, undefined: unknown) and whether it has its mip chain. */
  private upKey: number | undefined
  private upMips = false

  constructor(readonly canvas: HTMLCanvasElement | OffscreenCanvas) {
    const gl = canvas.getContext('webgl2', { premultipliedAlpha: false, preserveDrawingBuffer: true, antialias: false }) as WebGL2RenderingContext | null
    if (!gl) throw new Error('WebGL2 unavailable')
    this.gl = gl
    this.quad = gl.createBuffer()!
    gl.bindBuffer(gl.ARRAY_BUFFER, this.quad)
    gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([-1, -1, 1, -1, -1, 1, 1, 1]), gl.STATIC_DRAW)
    this.copy = this.program(VS, COPY_FS, ['uSrc'])
    this.roi = this.program(VS, ROI_FS, ['uSrc', 'uSrcSize', 'uRoi', 'uLod'])
    this.gauss = this.program(VS, GAUSS_FS, ['uSrc', 'uDir', 'uSigma'])
    this.comp = this.program(COMP_VS, COMP_FS, ['uSrc', 'uBlur', 'uSrcSize', 'uRoi', 'uCanvas', 'uEll', 'uMode', 'uBlock', 'uAlpha'])
    this.overlayProg = this.program(VS, OVERLAY_FS, ['uSrc'])
    this.bgProg = this.program(VS, BG_FS, ['uSrc', 'uMask', 'uBg', 'uSource', 'uFill', 'uKeyChannel', 'uColor', 'uKey', 'uTol', 'uRadius', 'uBgMap', 'uMaskTexel', 'uFlipY'])
    this.src = gl.createTexture()!
    this.faceSrc = this.src
    for (let i = 0; i < 2; i++) {
      const t = gl.createTexture()!
      gl.bindTexture(gl.TEXTURE_2D, t)
      gl.texStorage2D(gl.TEXTURE_2D, 1, gl.RGBA8, SLOT, SLOT)
      this.params(gl.LINEAR, gl.LINEAR)
      const f = gl.createFramebuffer()!
      gl.bindFramebuffer(gl.FRAMEBUFFER, f)
      gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, t, 0)
      this.fbo.push(f)
      this.fboTex.push(t)
    }
    gl.bindFramebuffer(gl.FRAMEBUFFER, null)
  }

  /**
   * The ONLY writer of [src] (the frame as shot): every path that puts pixels in it goes through here, so the frame cache ([upKey]) can never name a frame the
   * texture no longer holds. Same [key] as the frame already in it (the caller's, from a frame the player presented; undefined: unknown, always uploaded) and its
   * mip chain when wanted: not uploaded again. The texture must be bound.
   */
  private uploadSrc(source: TexImageSource, w: number, h: number, mips: boolean, key: number | undefined) {
    const gl = this.gl
    this.srcW = w
    this.srcH = h
    if (key !== undefined && key === this.upKey && (!mips || this.upMips)) return
    this.upKey = undefined
    gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, source)
    if (mips) gl.generateMipmap(gl.TEXTURE_2D)
    this.upKey = key
    this.upMips = mips
  }

  /** The frame in [src] is not known any more (a seek, a reload, a new source): the next draw uploads. */
  invalidateFrame() {
    this.upKey = undefined
    this.upMips = false
  }

  /** Draws [source] (the whole frame, w x h) with [faces] hidden as [look] says. */
  draw(source: TexImageSource, w: number, h: number, faces: Ellipse[], look: Look, frameKey?: number) {
    const gl = this.gl
    // An empty frame has nothing to draw (and no mip chain to allocate).
    if (!(w >= 1) || !(h >= 1)) return
    if (this.canvas.width !== w || this.canvas.height !== h) {
      this.canvas.width = w
      this.canvas.height = h
    }
    const bgOn = this.backgroundReady()
    // The faces' blur and pixelation read mip levels; a solid cover reads nothing.
    const needMips = faces.length > 0 && look.mode !== 'solid'
    // With a background the faces read the offscreen frame with the new background, so the frame as shot is only sampled at its
    // own size. The offscreen frame is made only when the faces read it (and the driver gave a complete framebuffer for it).
    const useOff = bgOn && needMips && this.ensureOffscreen(w, h)
    if (!bgOn) this.freeOffscreen()
    const srcMips = needMips && !useOff
    gl.bindTexture(gl.TEXTURE_2D, this.src)
    gl.pixelStorei(gl.UNPACK_FLIP_Y_WEBGL, false)
    gl.pixelStorei(gl.UNPACK_PREMULTIPLY_ALPHA_WEBGL, false)
    this.uploadSrc(source, w, h, srcMips, frameKey)
    this.params(srcMips ? gl.LINEAR_MIPMAP_LINEAR : gl.LINEAR, gl.LINEAR)

    gl.disable(gl.BLEND)
    gl.bindFramebuffer(gl.FRAMEBUFFER, null)
    gl.viewport(0, 0, w, h)
    let from = this.src
    if (useOff) {
      // The background pass into a texture of its own, then to the canvas: the faces take their pixels from it.
      gl.bindFramebuffer(gl.FRAMEBUFFER, this.offFbo)
      gl.viewport(0, 0, w, h)
      this.drawBackground(w, h, true)
      // Unbound before the mip chain is made (some mobile drivers read a bound attachment as a feedback loop).
      gl.bindFramebuffer(gl.FRAMEBUFFER, null)
      gl.viewport(0, 0, w, h)
      gl.activeTexture(gl.TEXTURE0)
      gl.bindTexture(gl.TEXTURE_2D, this.offTex)
      gl.generateMipmap(gl.TEXTURE_2D)
      this.params(gl.LINEAR_MIPMAP_LINEAR, gl.LINEAR)
      from = this.offTex!
    } else if (bgOn) {
      // No face reads the new frame (none, or a solid cover): the background goes straight to the canvas.
      this.drawBackground(w, h, false)
      this.faceSrc = from
      this.drawFaces(faces, look, w, h)
      return
    }
    this.faceSrc = from
    this.use(this.copy)
    gl.activeTexture(gl.TEXTURE0)
    gl.bindTexture(gl.TEXTURE_2D, from)
    gl.uniform1i(this.copy.u.uSrc, 0)
    this.drawQuad(this.copy)

    this.drawFaces(faces, look, w, h)
  }

  /** The canvas as one dark picture, with nothing of any frame (the frame to cover is not there yet: a seek). */
  blank(w: number, h: number) {
    const gl = this.gl
    if (!(w >= 1) || !(h >= 1)) return
    if (this.canvas.width !== w || this.canvas.height !== h) {
      this.canvas.width = w
      this.canvas.height = h
    }
    gl.disable(gl.BLEND)
    gl.bindFramebuffer(gl.FRAMEBUFFER, null)
    gl.viewport(0, 0, w, h)
    gl.clearColor(0.06, 0.06, 0.07, 1)
    gl.clear(gl.COLOR_BUFFER_BIT)
  }

  /**
   * Draws [source] (the whole frame, w x h) under the soft cover (the frame's faces are not found yet): people are shapes, colours and
   * movement, no face can be made out. The canvas is filled dark first, so whatever fails leaves it dark: never the frame as it is.
   */
  obscure(source: TexImageSource, w: number, h: number) {
    if (!(w >= 1) || !(h >= 1)) return
    this.blank(w, h)
    try {
      this.softCover(source, w, h)
    } catch (e) {
      console.warn('the soft cover failed, the frame is covered dark', e)
      this.blank(w, h)
    }
  }

  /** The frame's mip chain (box filtered) down to a small level, a Gaussian there in two passes, and a bicubic enlargement. */
  private softCover(source: TexImageSource, w: number, h: number) {
    const gl = this.gl
    this.coverProgs ??= {
      gauss: this.program(VS, COVER_GAUSS_FS, ['uSrc', 'uLod', 'uScale', 'uDir', 'uSigma']),
      draw: this.program(VS, COVER_DRAW_FS, ['uSrc', 'uRegion', 'uTexel']),
    }
    const { gauss, draw } = this.coverProgs
    gl.activeTexture(gl.TEXTURE0)
    gl.bindTexture(gl.TEXTURE_2D, this.src)
    gl.pixelStorei(gl.UNPACK_FLIP_Y_WEBGL, false)
    gl.pixelStorei(gl.UNPACK_PREMULTIPLY_ALPHA_WEBGL, false)
    // (Through the one writer, with no key: the frame cache is dropped, the next draw uploads its frame again.)
    this.uploadSrc(source, w, h, true, undefined)
    this.params(gl.LINEAR_MIPMAP_LINEAR, gl.LINEAR)
    // The first mip level that fits a SLOT buffer, with the sigma in its own texels by its real size on each axis (the frame's own size, not the canvas's).
    const sw: number = (source as any).videoWidth || (source as any).width || w, sh: number = (source as any).videoHeight || (source as any).height || h
    const sigma = COVER_SIGMA * Math.max(sw, sh)
    let level = 0, lw = sw, lh = sh
    while (Math.max(lw, lh) > SLOT || (lw > 1 && (sigma * lw) / sw > COVER_MAX_SIGMA) || (lh > 1 && (sigma * lh) / sh > COVER_MAX_SIGMA)) {
      if (lw === 1 && lh === 1) throw new Error(`no level for ${sw}x${sh}`)
      level++
      lw = Math.max(1, sw >> level)
      lh = Math.max(1, sh >> level)
    }
    gl.disable(gl.BLEND)
    this.use(gauss)
    gl.uniform1i(gauss.u.uSrc, 0)
    for (let pass = 0; pass < 2; pass++) {
      gl.bindFramebuffer(gl.FRAMEBUFFER, this.fbo[pass])
      gl.viewport(0, 0, lw, lh)
      // (A pass that drew nothing must not leave what was in the buffer before.)
      gl.clearColor(0.06, 0.06, 0.07, 1)
      gl.clear(gl.COLOR_BUFFER_BIT)
      gl.bindTexture(gl.TEXTURE_2D, pass === 0 ? this.src : this.fboTex[0])
      gl.uniform1f(gauss.u.uLod, pass === 0 ? level : 0)
      gl.uniform2f(gauss.u.uScale, pass === 0 ? 1 : lw / SLOT, pass === 0 ? 1 : lh / SLOT)
      gl.uniform2f(gauss.u.uDir, pass === 0 ? 1 / lw : 0, pass === 0 ? 0 : 1 / lh)
      gl.uniform1f(gauss.u.uSigma, Math.min(COVER_MAX_SIGMA, pass === 0 ? (sigma * lw) / sw : (sigma * lh) / sh))
      this.drawQuad(gauss)
    }
    gl.bindFramebuffer(gl.FRAMEBUFFER, null)
    gl.viewport(0, 0, w, h)
    this.use(draw)
    gl.bindTexture(gl.TEXTURE_2D, this.fboTex[1])
    gl.uniform1i(draw.u.uSrc, 0)
    gl.uniform2f(draw.u.uRegion, lw, lh)
    gl.uniform1f(draw.u.uTexel, 1 / SLOT)
    this.drawQuad(draw)
  }

  /** The faces over the canvas, then the watermark. */
  private drawFaces(faces: Ellipse[], look: Look, w: number, h: number) {
    const gl = this.gl
    for (const f of faces) this.face(f, look)
    if (this.overlayTex) {
      gl.bindFramebuffer(gl.FRAMEBUFFER, null)
      gl.viewport(0, 0, w, h)
      gl.enable(gl.BLEND)
      gl.blendFuncSeparate(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA, gl.ZERO, gl.ONE)
      this.use(this.overlayProg)
      gl.activeTexture(gl.TEXTURE0)
      gl.bindTexture(gl.TEXTURE_2D, this.overlayTex)
      gl.uniform1i(this.overlayProg.u.uSrc, 0)
      this.drawQuad(this.overlayProg)
      gl.disable(gl.BLEND)
    }
  }

  /**
   * The background behind the people or in front of a screen (null: as shot). For the people, a
   * mask must be set too ([setMask]); for a picture, [setBackgroundImage].
   */
  setBackground(bg: Background | null) {
    this.bg = bg && bg.fill !== 'none' ? bg : null
  }

  /** The people at the frame drawn next: w x h, 0..255, row 0 at the top. [key]: same key, same mask (not uploaded again). */
  setMask(w: number, h: number, data: Uint8Array | null, key: unknown) {
    const gl = this.gl
    if (!data) { this.hasMask = false; return }
    this.hasMask = true
    if (key === this.maskKey) return
    this.maskKey = key
    this.maskTex ??= gl.createTexture()!
    gl.bindTexture(gl.TEXTURE_2D, this.maskTex)
    gl.pixelStorei(gl.UNPACK_ALIGNMENT, 1)
    gl.texImage2D(gl.TEXTURE_2D, 0, gl.R8, w, h, 0, gl.RED, gl.UNSIGNED_BYTE, data)
    gl.pixelStorei(gl.UNPACK_ALIGNMENT, 4)
    this.params(gl.LINEAR, gl.LINEAR)
    this.maskW = w
    this.maskH = h
  }

  /** The picture behind (covers the frame, centered). */
  setBackgroundImage(img: (TexImageSource & { width: number; height: number }) | null, key: unknown) {
    const gl = this.gl
    if (!img) { this.bgKey = null; return }
    if (key === this.bgKey) return
    this.bgKey = key
    this.bgTex ??= gl.createTexture()!
    gl.bindTexture(gl.TEXTURE_2D, this.bgTex)
    gl.pixelStorei(gl.UNPACK_FLIP_Y_WEBGL, false)
    gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, img)
    this.params(gl.LINEAR, gl.LINEAR)
    this.bgW = img.width
    this.bgH = img.height
  }

  /** Whether the frame's background is changed now (a mask or a picture it needs may be missing). */
  private backgroundReady(): boolean {
    const bg = this.bg
    if (!bg) return false
    if (bg.key === 'person' && (!this.hasMask || !this.maskTex)) return false
    if (bg.fill === 'image' && !this.bgKey) return false
    return true
  }

  /**
   * A frame-sized RGBA texture with all its mip levels (the faces' blur and pixelation read the small ones), and its framebuffer.
   * False when the driver does not give a complete framebuffer for it: the caller then draws the faces from the frame as shot
   * (still blurred or pixelated; only the new background's colours are not in their surroundings). Tried once per size.
   */
  private ensureOffscreen(w: number, h: number): boolean {
    const gl = this.gl
    if (this.offW === w && this.offH === h && (this.offTex || this.offBad)) return !this.offBad
    this.freeOffscreen()
    this.offW = w
    this.offH = h
    this.offBad = false
    const tex = gl.createTexture()!
    gl.activeTexture(gl.TEXTURE0)
    gl.bindTexture(gl.TEXTURE_2D, tex)
    while (gl.getError() !== gl.NO_ERROR) { /* an old error is not this one's */ }
    gl.texStorage2D(gl.TEXTURE_2D, Math.floor(Math.log2(Math.max(w, h))) + 1, gl.RGBA8, w, h)
    this.params(gl.LINEAR, gl.LINEAR)
    const fbo = gl.createFramebuffer()!
    gl.bindFramebuffer(gl.FRAMEBUFFER, fbo)
    gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, tex, 0)
    const ok = gl.checkFramebufferStatus(gl.FRAMEBUFFER) === gl.FRAMEBUFFER_COMPLETE && gl.getError() === gl.NO_ERROR
    gl.bindFramebuffer(gl.FRAMEBUFFER, null)
    if (!ok) {
      gl.deleteFramebuffer(fbo)
      gl.deleteTexture(tex)
      this.offBad = true
      return false
    }
    this.offTex = tex
    this.offFbo = fbo
    return true
  }

  /** Frees the offscreen frame (the background is off, or the size changed). */
  private freeOffscreen() {
    const gl = this.gl
    if (this.offTex) gl.deleteTexture(this.offTex)
    if (this.offFbo) gl.deleteFramebuffer(this.offFbo)
    this.offTex = null
    this.offFbo = null
    this.offW = 0
    this.offH = 0
    this.offBad = false
  }

  /** Draws the frame with its background changed (to the bound framebuffer; [flip]: it is a texture, whose row 0 is the image's top, not the canvas). Call only when [backgroundReady]. */
  private drawBackground(w: number, h: number, flip: boolean) {
    const bg = this.bg!
    const gl = this.gl
    const person = bg.key === 'person'
    const p = this.bgProg
    this.use(p)
    gl.activeTexture(gl.TEXTURE0)
    gl.bindTexture(gl.TEXTURE_2D, this.src)
    gl.uniform1i(p.u.uSrc, 0)
    gl.activeTexture(gl.TEXTURE1)
    gl.bindTexture(gl.TEXTURE_2D, this.maskTex ?? this.src)
    gl.uniform1i(p.u.uMask, 1)
    gl.activeTexture(gl.TEXTURE2)
    gl.bindTexture(gl.TEXTURE_2D, this.bgTex ?? this.src)
    gl.uniform1i(p.u.uBg, 2)
    gl.uniform1i(p.u.uSource, person ? 0 : 1)
    gl.uniform1i(p.u.uFill, bg.fill === 'blur' ? 1 : bg.fill === 'color' ? 2 : 3)
    gl.uniform1i(p.u.uKeyChannel, bg.key === 'blue' ? 2 : 1)
    const c = parseInt(bg.color.slice(1), 16)
    gl.uniform3f(p.u.uColor, ((c >> 16) & 255) / 255, ((c >> 8) & 255) / 255, (c & 255) / 255)
    // The screen's color in CbCr.
    const [kr, kg, kb] = bg.key === 'blue' ? [0.1, 0.25, 0.85] : [0.15, 0.75, 0.2]
    gl.uniform2f(p.u.uKey, -0.168736 * kr - 0.331264 * kg + 0.5 * kb, 0.5 * kr - 0.418688 * kg - 0.081312 * kb)
    gl.uniform1f(p.u.uTol, 0.08 + 0.22 * bg.tolerance)
    gl.uniform2f(p.u.uMaskTexel, 1 / this.maskW, 1 / this.maskH)
    const r = 0.03
    gl.uniform2f(p.u.uRadius, r, (r * w) / Math.max(1, h))
    // The picture covers the frame, centered.
    const s = Math.max(w / this.bgW, h / this.bgH)
    const sx = w / (this.bgW * s), sy = h / (this.bgH * s)
    gl.uniform4f(p.u.uBgMap, sx, sy, (1 - sx) / 2, (1 - sy) / 2)
    gl.uniform1f(p.u.uFlipY, flip ? 1 : 0)
    this.drawQuad(p)
    gl.activeTexture(gl.TEXTURE0)
  }

  /** A frame-sized picture drawn over every frame (null: none). */
  setOverlay(img: TexImageSource | null) {
    const gl = this.gl
    if (!img) {
      if (this.overlayTex) gl.deleteTexture(this.overlayTex)
      this.overlayTex = null
      return
    }
    this.overlayTex ??= gl.createTexture()!
    gl.bindTexture(gl.TEXTURE_2D, this.overlayTex)
    gl.pixelStorei(gl.UNPACK_FLIP_Y_WEBGL, false)
    gl.pixelStorei(gl.UNPACK_PREMULTIPLY_ALPHA_WEBGL, false)
    gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA, gl.RGBA, gl.UNSIGNED_BYTE, img)
    this.params(gl.LINEAR, gl.LINEAR)
  }

  private face(f: Ellipse, look: Look) {
    const gl = this.gl
    const rx = Math.max(2, f.rx), ry = Math.max(2, f.ry)
    const size = 2 * Math.max(rx, ry)
    let sigma = 0, block = 0
    if (look.mode === 'blur') sigma = size * (0.035 + 0.075 * look.strength)
    else if (look.mode === 'pixelate') block = Math.max(2, size / (16 - 9 * look.strength))
    const r = Math.max(rx, ry) * MASK_OUTER + 3 * sigma + 2
    const roi: [number, number, number] = [f.cx - r, f.cy - r, 2 * r]

    if (look.mode === 'blur') {
      const scale = SLOT / roi[2]
      gl.viewport(0, 0, SLOT, SLOT)
      gl.bindFramebuffer(gl.FRAMEBUFFER, this.fbo[0])
      this.use(this.roi)
      gl.activeTexture(gl.TEXTURE0)
      gl.bindTexture(gl.TEXTURE_2D, this.faceSrc)
      gl.uniform1i(this.roi.u.uSrc, 0)
      gl.uniform2f(this.roi.u.uSrcSize, this.srcW, this.srcH)
      gl.uniform3f(this.roi.u.uRoi, roi[0], roi[1], roi[2])
      gl.uniform1f(this.roi.u.uLod, Math.max(0, Math.log2(1 / scale) - 0.5))
      this.drawQuad(this.roi)
      const s = sigma * scale
      this.use(this.gauss)
      gl.uniform1f(this.gauss.u.uSigma, s)
      gl.uniform1i(this.gauss.u.uSrc, 0)
      for (const [from, to, dir] of [[0, 1, [1 / SLOT, 0]], [1, 0, [0, 1 / SLOT]]] as const) {
        gl.bindFramebuffer(gl.FRAMEBUFFER, this.fbo[to])
        gl.bindTexture(gl.TEXTURE_2D, this.fboTex[from])
        gl.uniform2f(this.gauss.u.uDir, dir[0], dir[1])
        this.drawQuad(this.gauss)
      }
    }

    gl.bindFramebuffer(gl.FRAMEBUFFER, null)
    gl.viewport(0, 0, this.srcW, this.srcH)
    gl.enable(gl.BLEND)
    gl.blendFuncSeparate(gl.SRC_ALPHA, gl.ONE_MINUS_SRC_ALPHA, gl.ZERO, gl.ONE)
    this.use(this.comp)
    gl.activeTexture(gl.TEXTURE0)
    gl.bindTexture(gl.TEXTURE_2D, this.faceSrc)
    gl.activeTexture(gl.TEXTURE1)
    gl.bindTexture(gl.TEXTURE_2D, this.fboTex[0])
    gl.uniform1i(this.comp.u.uSrc, 0)
    gl.uniform1i(this.comp.u.uBlur, 1)
    gl.uniform2f(this.comp.u.uSrcSize, this.srcW, this.srcH)
    gl.uniform2f(this.comp.u.uCanvas, this.srcW, this.srcH)
    gl.uniform3f(this.comp.u.uRoi, roi[0], roi[1], roi[2])
    gl.uniform4f(this.comp.u.uEll, f.cx, f.cy, rx, ry)
    gl.uniform1i(this.comp.u.uMode, look.mode === 'blur' ? 0 : look.mode === 'pixelate' ? 1 : 2)
    gl.uniform1f(this.comp.u.uBlock, Math.max(1, block))
    gl.uniform1f(this.comp.u.uAlpha, f.alpha)
    this.drawQuad(this.comp)
    gl.activeTexture(gl.TEXTURE0)
    gl.disable(gl.BLEND)
  }

  private params(min: number, mag: number) {
    const gl = this.gl
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, min)
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, mag)
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE)
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE)
  }

  private use(p: Prog) {
    this.gl.useProgram(p.p)
  }

  private drawQuad(p: Prog) {
    const gl = this.gl
    const loc = gl.getAttribLocation(p.p, 'aPos')
    gl.bindBuffer(gl.ARRAY_BUFFER, this.quad)
    gl.enableVertexAttribArray(loc)
    gl.vertexAttribPointer(loc, 2, gl.FLOAT, false, 0, 0)
    gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4)
  }

  private program(vs: string, fs: string, uniforms: string[]): Prog {
    const gl = this.gl
    const sh = (type: number, src: string) => {
      const s = gl.createShader(type)!
      gl.shaderSource(s, src)
      gl.compileShader(s)
      if (!gl.getShaderParameter(s, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(s) ?? 'shader')
      return s
    }
    const p = gl.createProgram()!
    gl.attachShader(p, sh(gl.VERTEX_SHADER, vs))
    gl.attachShader(p, sh(gl.FRAGMENT_SHADER, fs))
    gl.linkProgram(p)
    if (!gl.getProgramParameter(p, gl.LINK_STATUS)) throw new Error(gl.getProgramInfoLog(p) ?? 'link')
    const u: Prog['u'] = {}
    for (const n of uniforms) u[n] = gl.getUniformLocation(p, n)
    return { p, u }
  }
}

/** The ellipse that hides a face box (fractions of the frame), as the Android app draws it. */
export function ellipseFor(box: [number, number, number, number], w: number, h: number, padding: number, alpha = 1): Ellipse {
  const [cx, cy, bw, bh] = box
  return { cx: cx * w, cy: (cy - 0.06 * bh) * h, rx: (bw * w) / 2 * padding, ry: (bh * h) / 2 * padding * 1.18, alpha }
}
