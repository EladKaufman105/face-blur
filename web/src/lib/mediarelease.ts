// Lets go of a <video> (or <audio>) element's media. A page that only drops the element keeps its decoder and buffered frames
// until the garbage collector gets to it: on iOS (WebKit) a 4K HEVC player holds a hardware decoder and its frames, and the
// analysis' own decoder starts beside it, in a tab that has little memory to give. Detaching the source frees them now.

/** Pauses [el], removes its source and loads nothing: the browser frees its decoder and buffers. Never throws. */
export function releaseMedia(el: HTMLMediaElement | null | undefined): void {
  if (!el) return
  try {
    el.pause()
    el.removeAttribute('src')
    el.load()
  } catch {}
}
