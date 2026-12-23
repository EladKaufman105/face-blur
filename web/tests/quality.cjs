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
  console.log('PASS')
})().catch((e) => { console.error(e); process.exit(1) })
