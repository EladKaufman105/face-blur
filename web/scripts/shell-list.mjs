// The app shell's list for the service worker (public/sw.js): every built file that is part of the app (not the landing page
// home/ with its videos, source maps, the worker itself), each with its size, a content hash and a group, plus a version made from
// all of them. Written into the built sw.js in place of `/*SHELL*/null`. A new build copies the files whose hash did not change from the
// previous complete cache instead of fetching them again (sw.js). Used by vite.config.ts at the end of a build, and by tests/offline.cjs
// to make a "next build" of a built folder.
//
// Groups: `core` is what the editor needs to blur faces on any device; the others are asked for: `fp16` (RetinaFace in half precision,
// for a graphics processor that has it; the CPU path and the fallback use the float32 file, which is core), and the models of features
// that are turned on one by one: `people` (background removal), `speakers` (a colour per speaker), `selfie` (selfie mode), `identity` (grouping the faces of one person).
import { createHash } from 'node:crypto'
import { readdirSync, readFileSync, statSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'

const GROUPS = { 'models/retinaface_fp16.onnx': 'fp16', 'models/people.onnx': 'people', 'models/speaker.onnx': 'speakers', 'models/blazeface_full_range.onnx': 'selfie', 'models/sface.onnx': 'identity' }
const walk = (dir, base = '') => readdirSync(dir, { withFileTypes: true }).flatMap((e) => (e.isDirectory() ? walk(join(dir, e.name), `${base}${e.name}/`) : [`${base}${e.name}`]))

const META = /(<meta name="onit-shell" content=")[0-9a-f]*(")/

export function shellList(outDir) {
  // The build's version is made from every file (index.html's own copy of the version left empty) and is written into index.html,
  // so the page can tell the worker which build it is (a page of an older build gets that build's own files).
  const idx = join(outDir, 'index.html')
  const html = readFileSync(idx, 'utf8')
  const files0 = walk(outDir)
    .filter((f) => f !== 'sw.js' && !f.startsWith('home/') && !/\.(map|sha256|mp4)$/.test(f))
    .sort()
    // (index.html is hashed with the id's own place left empty: an index-only change is a new build.)
    .map((p) => ({ p, h: createHash('sha256').update(p === 'index.html' ? html.replace(META, '$1$2') : readFileSync(join(outDir, p))).digest('hex').slice(0, 16) }))
  const id = createHash('sha256').update(files0.map((f) => `${f.p}:${f.h}`).join('\n')).digest('hex').slice(0, 12)
  if (META.test(html)) writeFileSync(idx, html.replace(META, `$1${id}$2`))
  const files = walk(outDir)
    .filter((f) => f !== 'sw.js' && !f.startsWith('home/') && !/\.(map|sha256|mp4)$/.test(f))
    .sort()
    .map((p) => {
      const b = readFileSync(join(outDir, p))
      return { p, h: createHash('sha256').update(b).digest('hex').slice(0, 16), s: statSync(join(outDir, p)).size, g: GROUPS[p] ?? 'core' }
    })
  return { id, files }
}

/** Writes the list into [outDir]/sw.js, made from [template] (public/sw.js's text). */
export function writeShell(outDir, template) {
  if (!template.includes('/*SHELL*/null')) throw new Error('public/sw.js has no /*SHELL*/null to fill in')
  const list = shellList(outDir)
  writeFileSync(join(outDir, 'sw.js'), template.replace('/*SHELL*/null', JSON.stringify(list)))
  return list
}
