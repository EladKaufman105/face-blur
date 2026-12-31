// What each export quality really gives: the video bitrate, the estimated size
// and when it makes no difference (the app's QualityEstimateTest has the same cases and numbers). Pure, no browser.
// Run: node tests/quality.cjs
globalThis.__CHANNEL__ = 'release'
const fail = (m) => { throw new Error(m) }

// [name, width, height, fps, source video bitrate, HEVC, the choices, seconds, [bitrate, bytes, same] for original, high, saver]
const CASES = [
  ['heavy 4K, HEVC choice off', 2160, 3840, 30, 20e6, false, {}, 60, [[20000000, 150960000, false], [20000000, 150960000, true], [10000000, 75960000, false]]],
  ['heavy 1080p', 1920, 1080, 30, 20e6, false, {}, 60, [[20000000, 150960000, false], [8087040, 61612800, false], [4043520, 31286400, false]]],
  ['light 1080p', 1920, 1080, 30, 3e6, false, {}, 60, [[3000000, 23460000, false], [3000000, 23460000, true], [1500000, 12210000, false]]],
  ['HEVC 1080p', 1920, 1080, 30, 20e6, true, {}, 60, [[20000000, 150960000, false], [5256576, 40384320, false], [2628288, 20672160, false]]],
  ['lowered to 720p', 1920, 1080, 30, 20e6, false, { shortSide: 720 }, 60, [[8888889, 67626667, false], [3594240, 27916800, false], [1797120, 14438400, false]]],
  ['unknown bitrate', 1920, 1080, 30, 0, false, {}, 60, [[11321856, 85873920, false], [8087040, 61612800, false], [4043520, 31286400, false]]],
  ['half cut out', 1920, 1080, 30, 20e6, false, {}, 30, [[20000000, 75480000, false], [8087040, 30806400, false], [4043520, 15643200, false]]],
  ['60 to 30 fps', 1920, 1080, 60, 30e6, false, { fps: 30 }, 60, [[19792619, 149404642, false], [8087040, 61612800, false], [4043520, 31286400, false]]],
]

;(async () => {
  const E = await import('../src/lib/exportopts.ts')
  for (const [name, w, h, fps, rate, hevc, extra, seconds, want] of CASES) {
    const got = E.qualityEstimates({ ...E.DEFAULT_EXPORT, ...extra }, w, h, fps, rate, hevc, seconds)
    if (got.map((g) => g.quality).join() !== 'original,high,saver') fail(`${name}: the order`)
    got.forEach((g, i) => {
      const [bitrate, bytes, same] = want[i]
      if (g.bitrate !== bitrate || Math.abs(g.bytes - bytes) > 1 || g.sameAsOriginal !== same) {
        fail(`${name} ${g.quality}: ${g.bitrate} ${Math.floor(g.bytes)} ${g.sameAsOriginal}, not ${want[i]}`)
      }
      // No quality changes the resolution: the size asked for is the one that comes out.
      const size = E.outputSize(w, h, extra.shortSide ?? 0)
      if (size.join() !== E.outputSize(w, h, extra.shortSide ?? 0, 'original').join()) fail(`${name}: the size moved`)
    })
  }
  // ---- what the sheet says under the quality: that it makes no difference (the app's QualityTextTest has the same table): [name, the video, the choices, the sentence or null]
  const X = await import('../src/lib/exporttext.ts')
  const he = (s, ...a) => a.reduce((r, x) => r.replace(/%[sd]/, String(x)), s)
  const SAME_SOURCE = 'הסרטון כבר דחוס, אז אין הבדל מהמקור'
  const SAME_OPTION = 'הסרטון כבר דחוס, אז אין הבדל מ"כמו המקור"'
  const wide = { srcW: 1920, srcH: 1080, srcFps: 30, srcBitrate: 8e6, sourceHevc: false, seconds: 60 }
  const TEXT = [
    ['unchanged, original', wide, {}, null],
    ['unchanged, high', wide, { quality: 'high' }, SAME_SOURCE],
    ['unchanged, saver', wide, { quality: 'saver' }, null],
    ['720p, original', wide, { shortSide: 720 }, null],
    ['720p, high', wide, { shortSide: 720, quality: 'high' }, SAME_OPTION],
    ['720p, saver', wide, { shortSide: 720, quality: 'saver' }, null],
    ['9:16 crop, saver', wide, { aspect: '9:16', quality: 'saver' }, null],
    ['1:1 crop keeps the short side, saver', wide, { aspect: '1:1', quality: 'saver' }, null],
    ['24 fps, saver', wide, { fps: 24, quality: 'saver' }, null],
    ['cuts, saver', { ...wide, cut: true, seconds: 30 }, { quality: 'saver' }, null],
    ['cuts, high', { ...wide, cut: true, seconds: 30 }, { quality: 'high' }, SAME_OPTION],
    ['HEVC, saver', wide, { codec: 'hevc', quality: 'saver' }, null],
    ['HEVC source as H.264, original', { ...wide, sourceHevc: true }, { codec: 'avc' }, null],
    ['720p, 24 fps, cuts, HEVC, saver', { ...wide, cut: true, seconds: 30 }, { shortSide: 720, fps: 24, codec: 'hevc', quality: 'saver' }, null],
    ['9:16, 24 fps, high', wide, { aspect: '9:16', fps: 24, quality: 'high' }, SAME_OPTION],
    ['unknown bitrate, original', { ...wide, srcBitrate: 0 }, {}, null],
    ['unknown bitrate, high', { ...wide, srcBitrate: 0 }, { quality: 'high' }, null],
    ['at the floor, original', { ...wide, srcW: 640, srcH: 360, srcBitrate: 3e5 }, {}, null],
    ['at the floor, saver', { ...wide, srcW: 640, srcH: 360, srcBitrate: 3e5 }, { quality: 'saver' }, SAME_OPTION],
  ]
  const wrong = []
  for (const [name, v, choice, same] of TEXT) {
    const o = { ...E.DEFAULT_EXPORT, ...choice }
    const hevc = o.codec === 'hevc' || (o.codec === 'same' && v.sourceHevc)
    const input = { cut: false, ...v, o, hevc }
    const chosen = E.qualityEstimates(o, v.srcW, v.srcH, v.srcFps, v.srcBitrate, hevc, v.seconds).find((q) => q.quality === o.quality)
    const got = chosen.sameAsOriginal ? X.sameText(he, input) : null
    if (got !== same) wrong.push(`${name}\n  got  ${got}\n  want ${same}`)
  }
  // ---- what a quality does, as the template editor says it (no video): [quality, a smaller picture or fewer frames, the first sentence]
  const stays = 'הרזולוציה לא משתנה כאן, היא נבחרת למעלה.'
  for (const [quality, scaled, note] of [
    ['original', false, 'דוחס בקצב של המקור, כך שהאיכות כמעט זהה.'],
    ['original', true, 'קצב המקור, מוקטן לפי הגודל ומספר הפריימים.'],
    ['high', false, 'אם הסרטון המקורי כבד, הוא נדחס יותר והקובץ קטן יותר.'],
    ['high', true, 'אם הסרטון המקורי כבד, הוא נדחס יותר והקובץ קטן יותר.'],
    ['saver', false, 'חצי מהקצב של "מאוזנת": פרטים קטנים ותנועה מהירה עלולים להיראות פחות חדים.'],
  ]) {
    const got = X.qualityNoteText(he, quality, scaled)
    if (got !== `${note} ${stays}`) wrong.push(`${quality} ${scaled}: ${got}`)
  }
  if (wrong.length) fail(wrong.join('\n'))

  // ---- the codec that really comes out, where the browser can't encode the one asked for
  const can = (...ok) => async (c) => ok.includes(c)
  for (const [codec, sourceHevc, able, want] of [['hevc', false, ['avc'], 'avc'], ['same', true, ['avc'], 'avc'], ['same', false, ['avc', 'hevc'], 'avc'], ['hevc', false, ['avc', 'hevc'], 'hevc'], ['avc', false, ['hevc'], 'hevc'], ['same', false, [], null]]) {
    const got = await E.chooseCodec(codec, sourceHevc, 1920, 1080, can(...able))
    if (got !== want) fail(`codec ${codec} ${sourceHevc} of ${able}: ${got}`)
  }
  console.log('PASS')
})().catch((e) => { console.error(e); process.exit(1) })
