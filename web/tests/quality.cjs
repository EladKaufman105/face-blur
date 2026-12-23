// What each export quality really gives: the video bitrate, the estimated size, how it compares with "as the original"
// and when it makes no difference (the app's QualityEstimateTest has the same cases and numbers). Pure, no browser.
// Run: node tests/quality.cjs
globalThis.__CHANNEL__ = 'release'
const fail = (m) => { throw new Error(m) }

// [name, width, height, fps, source video bitrate, HEVC, the choices, seconds, [bitrate, bytes, percent, same] for original, high, saver]
const CASES = [
  ['heavy 4K, HEVC choice off', 2160, 3840, 30, 20e6, false, {}, 60, [[20000000, 150960000, 100, false], [20000000, 150960000, 100, true], [10000000, 75960000, 50, false]]],
  ['heavy 1080p', 1920, 1080, 30, 20e6, false, {}, 60, [[20000000, 150960000, 100, false], [8087040, 61612800, 41, false], [4043520, 31286400, 21, false]]],
  ['light 1080p', 1920, 1080, 30, 3e6, false, {}, 60, [[3000000, 23460000, 100, false], [3000000, 23460000, 100, true], [1500000, 12210000, 52, false]]],
  ['HEVC 1080p', 1920, 1080, 30, 20e6, true, {}, 60, [[20000000, 150960000, 100, false], [5256576, 40384320, 27, false], [2628288, 20672160, 14, false]]],
  ['lowered to 720p', 1920, 1080, 30, 20e6, false, { shortSide: 720 }, 60, [[8888889, 67626667, 100, false], [3594240, 27916800, 41, false], [1797120, 14438400, 21, false]]],
  ['unknown bitrate', 1920, 1080, 30, 0, false, {}, 60, [[11321856, 85873920, 100, false], [8087040, 61612800, 72, false], [4043520, 31286400, 36, false]]],
  ['half cut out', 1920, 1080, 30, 20e6, false, {}, 30, [[20000000, 75480000, 100, false], [8087040, 30806400, 41, false], [4043520, 15643200, 21, false]]],
  ['60 to 30 fps', 1920, 1080, 60, 30e6, false, { fps: 30 }, 60, [[19792619, 149404642, 100, false], [8087040, 61612800, 41, false], [4043520, 31286400, 21, false]]],
]

;(async () => {
  const E = await import('../src/lib/exportopts.ts')
  for (const [name, w, h, fps, rate, hevc, extra, seconds, want] of CASES) {
    const got = E.qualityEstimates({ ...E.DEFAULT_EXPORT, ...extra }, w, h, fps, rate, hevc, seconds)
    if (got.map((g) => g.quality).join() !== 'original,high,saver') fail(`${name}: the order`)
    got.forEach((g, i) => {
      const [bitrate, bytes, percent, same] = want[i]
      if (g.bitrate !== bitrate || Math.abs(g.bytes - bytes) > 1 || g.percentOfOriginal !== percent || g.sameAsOriginal !== same) {
        fail(`${name} ${g.quality}: ${g.bitrate} ${Math.floor(g.bytes)} ${g.percentOfOriginal} ${g.sameAsOriginal}, not ${want[i]}`)
      }
      // No quality changes the resolution: the size asked for is the one that comes out.
      const size = E.outputSize(w, h, extra.shortSide ?? 0)
      if (size.join() !== E.outputSize(w, h, extra.shortSide ?? 0, 'original').join()) fail(`${name}: the size moved`)
    })
  }
  // ---- what the sheet says (the app's QualityTextTest has the same table): [name, the video, the choices, the line, "no difference" or null, the note's first sentence]
  const X = await import('../src/lib/exporttext.ts')
  const he = (s, ...a) => a.reduce((r, x) => r.replace(/%[sd]/, String(x)), s)
  const clean = (s) => s && s.replace(/[\u2066\u2069]/g, '').replace(/\u00a0/g, ' ')
  const stays = 'הרזולוציה לא משתנה כאן, היא נבחרת למעלה.'
  const SAME_SOURCE = 'הסרטון כבר דחוס, אז אין הבדל מהמקור'
  const SAME_OPTION = 'הסרטון כבר דחוס, אז אין הבדל מ"כמו המקור"'
  const PLAIN = 'דוחס בקצב של המקור, כך שהאיכות כמעט זהה.'
  const SCALED = 'קצב המקור, מוקטן לפי הגודל ומספר הפריימים.'
  const SAVER = 'חצי מהקצב של "גבוהה": פרטים קטנים ותנועה מהירה עלולים להיראות פחות חדים.'
  const HIGH = 'אם הסרטון המקורי כבד, הוא נדחס יותר והקובץ קטן יותר.'
  const FLOOR = 'זה הקצב הנמוך ביותר שמקודדים בו.'
  const wide = { srcW: 1920, srcH: 1080, srcFps: 30, srcBitrate: 8e6, sourceHevc: false, seconds: 60 }
  const TEXT = [
    ['unchanged, original', wide, {}, '1080p כמו במקור · 8.0 Mbps · בערך 61 MB', null, PLAIN],
    ['unchanged, high', wide, { quality: 'high' }, '1080p כמו במקור · 8.0 Mbps · בערך 61 MB', SAME_SOURCE, null],
    ['unchanged, saver', wide, { quality: 'saver' }, '1080p כמו במקור · 4.0 Mbps · בערך 31 MB (חצי מהמקור)', null, SAVER],
    ['720p, original', wide, { shortSide: 720 }, '720p (במקור 1080p) · 3.6 Mbps · בערך 28 MB', null, SCALED],
    ['720p, high', wide, { shortSide: 720, quality: 'high' }, '720p (במקור 1080p) · 3.6 Mbps · בערך 28 MB', SAME_OPTION, null],
    ['720p, saver', wide, { shortSide: 720, quality: 'saver' }, '720p (במקור 1080p) · 1.8 Mbps · בערך 14 MB (חצי מ"כמו המקור")', null, SAVER],
    ['9:16 crop, saver', wide, { aspect: '9:16', quality: 'saver' }, '608p (במקור 1080p) · 1.3 Mbps · בערך 10 MB (חצי מ"כמו המקור")', null, SAVER],
    ['1:1 crop keeps the short side, saver', wide, { aspect: '1:1', quality: 'saver' }, '1080p · 2.3 Mbps · בערך 18 MB (חצי מ"כמו המקור")', null, SAVER],
    ['24 fps, saver', wide, { fps: 24, quality: 'saver' }, '1080p כמו במקור · 24 fps · 3.5 Mbps · בערך 27 MB (חצי מ"כמו המקור")', null, SAVER],
    ['cuts, saver', { ...wide, cut: true, seconds: 30 }, { quality: 'saver' }, '1080p כמו במקור · 4.0 Mbps · בערך 15 MB (חצי מ"כמו המקור")', null, SAVER],
    ['cuts, high', { ...wide, cut: true, seconds: 30 }, { quality: 'high' }, '1080p כמו במקור · 8.0 Mbps · בערך 30 MB', SAME_OPTION, null],
    ['HEVC, saver', wide, { codec: 'hevc', quality: 'saver' }, '1080p כמו במקור · 2.6 Mbps · בערך 21 MB (34% מ"כמו המקור")', null, SAVER],
    ['HEVC source as H.264, original', { ...wide, sourceHevc: true }, { codec: 'avc' }, '1080p כמו במקור · 8.0 Mbps · בערך 61 MB', null, 'דוחס בקצב של המקור.'],
    ['720p, 24 fps, cuts, HEVC, saver', { ...wide, cut: true, seconds: 30 }, { shortSide: 720, fps: 24, codec: 'hevc', quality: 'saver' }, '720p (במקור 1080p) · 24 fps · 1.0 Mbps · בערך 4.3 MB (36% מ"כמו המקור")', null, SAVER],
    ['9:16, 24 fps, high', wide, { aspect: '9:16', fps: 24, quality: 'high' }, '608p (במקור 1080p) · 24 fps · 2.2 Mbps · בערך 18 MB', SAME_OPTION, null],
    ['unknown bitrate, original', { ...wide, srcBitrate: 0 }, {}, '1080p כמו במקור · 11.3 Mbps · בערך 86 MB', null, 'קצב המקור לא ידוע, אז נבחר קצב גבוה.'],
    ['unknown bitrate, high', { ...wide, srcBitrate: 0 }, { quality: 'high' }, '1080p כמו במקור · 8.1 Mbps · בערך 62 MB (72% מ"כמו המקור")', null, 'קצב המקור לא ידוע, אז נבחר קצב מומלץ.'],
    ['at the floor, original', { ...wide, srcW: 640, srcH: 360, srcBitrate: 3e5 }, {}, '360p כמו במקור · 0.5 Mbps · בערך 4.7 MB', null, FLOOR],
    ['at the floor, saver', { ...wide, srcW: 640, srcH: 360, srcBitrate: 3e5 }, { quality: 'saver' }, '360p כמו במקור · 0.5 Mbps · בערך 4.7 MB', SAME_OPTION, null],
  ]
  const wrong = []
  for (const [name, v, choice, line, same, note] of TEXT) {
    const o = { ...E.DEFAULT_EXPORT, ...choice }
    const hevc = o.codec === 'hevc' || (o.codec === 'same' && v.sourceHevc)
    const input = { cut: false, ...v, o, hevc }
    const chosen = E.qualityEstimates(o, v.srcW, v.srcH, v.srcFps, v.srcBitrate, hevc, v.seconds).find((q) => q.quality === o.quality)
    const got = [clean(X.qualityLine(he, input, chosen)), chosen.sameAsOriginal ? X.sameText(he, input) : null, X.qualityNoteText(he, o.quality, X.qualityCase(input), chosen.sameAsOriginal)]
    const want = [line, same, note ? `${note} ${stays}` : stays]
    if (got.join('|') !== want.join('|')) wrong.push(`${name}\n  got  ${got.join('|')}\n  want ${want.join('|')}`)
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
