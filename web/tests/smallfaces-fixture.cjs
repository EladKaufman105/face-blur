// Makes tests/smallfaces.json's frame (a PNG) and a short clip of it. ffmpeg only; the faces come from the test-media clips in /tmp/samples.
const { execFileSync } = require('child_process')
const fs = require('fs')
const path = require('path')

/** [dir]: output folder; [samples]: where the test-media clips are. Returns { png, mp4, labels: [{ x, y, w, h }] (px of the frame), width, height }. */
function build(dir, samples = '/tmp/samples', frames = 8) {
  const spec = JSON.parse(fs.readFileSync(path.join(__dirname, 'smallfaces.json'), 'utf8'))
  fs.mkdirSync(dir, { recursive: true })
  const args = ['-v', 'error', '-y']
  const bg = spec.background
  args.push('-ss', String(bg.t), '-i', path.join(samples, bg.clip))
  for (const f of spec.faces) args.push('-ss', String(f.t), '-i', path.join(samples, f.clip))
  const [bx, by, bw, bh] = bg.crop
  const parts = [`[0:v]crop=${bw}:${bh}:${bx}:${by},scale=${spec.width}:${spec.height}:flags=bicubic[b0]`]
  spec.faces.forEach((f, i) => {
    const [x, y, w, h] = f.crop
    parts.push(`[${i + 1}:v]crop=${w}:${h}:${x}:${y},scale=${f.size[0]}:${f.size[1]}:flags=area[f${i}]`)
    parts.push(`[b${i}][f${i}]overlay=${f.at[0]}:${f.at[1]}[b${i + 1}]`)
  })
  const png = path.join(dir, 'smallfaces.png')
  args.push('-filter_complex', parts.join(';'), '-map', `[b${spec.faces.length}]`, '-frames:v', '1', png)
  execFileSync('ffmpeg', args)
  const mp4 = path.join(dir, 'smallfaces.mp4')
  execFileSync('ffmpeg', ['-v', 'error', '-y', '-loop', '1', '-framerate', '8', '-i', png, '-frames:v', String(frames), '-c:v', 'libx264', '-crf', '12', '-pix_fmt', 'yuv420p', '-r', '8', mp4])
  return { png, mp4, width: spec.width, height: spec.height, labels: spec.faces.map((f) => ({ x: f.face[0], y: f.face[1], w: f.face[2], h: f.face[3] })) }
}
module.exports = { build }
