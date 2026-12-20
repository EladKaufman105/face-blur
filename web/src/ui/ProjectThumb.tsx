import { useEffect, useState } from 'preact/hooks'
import { needsObscuring, obscureThumb, safeThumb, type ProjectMeta } from '../lib/projects'

/**
 * A project's picture on the home screen. A stamped one (drawn with the blur on) or one of a project with no face blur is shown as it is; a project with face
 * blur and an old, unstamped picture shows it coarse (see [obscureThumb]), never the frame; an unfinished one shows a neutral placeholder.
 */
export function ThumbImg({ p, div }: { p: Pick<ProjectMeta, 'thumb' | 'unfinished' | 'blurs' | 'thumbStamp'>; div?: boolean }) {
  const safe = safeThumb(p)
  const raw = !safe && needsObscuring(p) ? p.thumb : null
  const [src, setSrc] = useState<string | null>(null)
  useEffect(() => {
    setSrc(null)
    if (!raw) return
    let live = true
    obscureThumb(raw).then((u) => { if (live) setSrc(u) }, () => {})
    return () => { live = false }
  }, [raw])
  if (safe) return <img src={safe} alt="" />
  if (src) return <img class="obscured" data-obscured="1" src={src} alt="" />
  return div ? <div class="ph" /> : <span class="ph" />
}
