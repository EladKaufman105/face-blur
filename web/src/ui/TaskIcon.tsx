// The icon of a background task: a small looping animation that says what the task is doing, in the color of its feature
// (the strip sets --tc). SVG and CSS only. With reduced motion the icon stands still and only breathes (see .task-ic in styles.css).
import type { TaskKind } from '../lib/tasks'

const P = { fill: 'none', stroke: 'currentColor', 'stroke-width': 1.75, 'stroke-linecap': 'round', 'stroke-linejoin': 'round' } as const

const FACE = <><ellipse cx="12" cy="12" rx="6.5" ry="8" {...P} /><path d="M9.5 10.5h.01M14.5 10.5h.01M9.8 15c.6.6 1.4.9 2.2.9s1.6-.3 2.2-.9" {...P} /></>

/** One animated icon. [kind] picks the drawing; its parts have the classes the CSS moves. */
export function TaskIcon({ kind, size = 24 }: { kind: TaskKind; size?: number }) {
  let body: any
  switch (kind) {
    case 'engine': // a chip: its core pulses and its pins light one after the other
      body = <><rect x="6" y="6" width="12" height="12" rx="2.5" {...P} /><rect class="ti-core" x="9.5" y="9.5" width="5" height="5" rx="1" fill="currentColor" stroke="none" />
        <path class="ti-pin ti-p1" d="M9.5 3v3M14.5 3v3" {...P} /><path class="ti-pin ti-p2" d="M21 9.5h-3M21 14.5h-3" {...P} /><path class="ti-pin ti-p3" d="M9.5 21v-3M14.5 21v-3" {...P} /><path class="ti-pin ti-p4" d="M3 9.5h3M3 14.5h3" {...P} /></>
      break
    case 'faces': // a face outline with a scanning line going over it
      body = <>{FACE}<path class="ti-scan" d="M3.5 12h17" {...P} /></>
      break
    case 'follow': // a face with a frame that keeps up with it
      body = <><g class="ti-follow">{FACE}</g><path class="ti-frame" d="M3.5 8V5.5a2 2 0 0 1 2-2H8M16 3.5h2.5a2 2 0 0 1 2 2V8M20.5 16v2.5a2 2 0 0 1-2 2H16M8 20.5H5.5a2 2 0 0 1-2-2V16" {...P} /></>
      break
    case 'speech': // lines of text that appear one after the other
      body = <><rect x="3" y="4" width="18" height="16" rx="3" {...P} /><path class="ti-line ti-l1" d="M7 9h10" {...P} /><path class="ti-line ti-l2" d="M7 12.5h7" {...P} /><path class="ti-line ti-l3" d="M7 16h9" {...P} /></>
      break
    case 'translate': // two speech bubbles taking turns
      body = <><path class="ti-b1" d="M4 4.5h10a1.5 1.5 0 0 1 1.5 1.5v5a1.5 1.5 0 0 1-1.5 1.5H8l-3 2.5V12.5A1.5 1.5 0 0 1 4 11V6A1.5 1.5 0 0 1 4 4.5z" {...P} />
        <path class="ti-b2" d="M20 11.5H11A1.5 1.5 0 0 0 9.5 13v5A1.5 1.5 0 0 0 11 19.5h5.5l3 2.5V19.5a1.5 1.5 0 0 0 .5-.1V13A1.5 1.5 0 0 0 20 11.5z" {...P} /></>
      break
    case 'speakers': // two people, each lighting up in turn
      body = <><g class="ti-s1"><circle cx="8" cy="8.5" r="3" {...P} /><path d="M2.5 19c0-3 2.4-5 5.5-5s5.500 2 5.500 5" {...P} /></g><g class="ti-s2"><circle cx="17" cy="9.500" r="2.500" {...P} /><path d="M14.500 15c.8-.3 1.600-.5 2.500-.5 2.500 0 4.500 1.700 4.500 4.500" {...P} /></g></>
      break
    case 'background': // a figure that stays while the background closes in around it
      body = <><rect class="ti-bg" x="3" y="3" width="18" height="18" rx="3" {...P} /><circle cx="12" cy="9.500" r="2.800" fill="currentColor" stroke="none" /><path d="M6.500 19c0-3.200 2.400-5 5.500-5s5.500 1.800 5.500 5z" fill="currentColor" stroke="none" /></>
      break
    case 'motion': // a viewfinder drifting across the frame
      body = <><rect x="3" y="3" width="18" height="18" rx="3" {...P} opacity=".45" /><g class="ti-drift"><path d="M8 11V9.500A1.500 1.500 0 0 1 9.500 8H11M13 8h1.500A1.500 1.500 0 0 1 16 9.500V11M16 13v1.500a1.500 1.500 0 0 1-1.500 1.500H13M11 16H9.500A1.500 1.500 0 0 1 8 14.500V13" {...P} /></g></>
      break
    case 'sound': // a waveform that moves
      body = <>{[4, 7.5, 11, 14.5, 18].map((x, i) => <path class={'ti-bar ti-w' + (i + 1)} d={`M${x} 6v12`} {...P} />)}</>
      break
    case 'download': // an arrow that fills from its top down
      body = <><path d="M12 4v10M7.500 10.500 12 15l4.500-4.500M5 19.500h14" {...P} opacity=".4" /><path class="ti-fill" d="M12 4v10M7.500 10.500 12 15l4.500-4.500" {...P} /><path d="M5 19.500h14" {...P} /></>
      break
    case 'template': // a wand with sparks
      body = <><path d="M4 20 15 9" {...P} /><path class="ti-sp ti-k1" d="M17.500 3v4M15.500 5h4" {...P} /><path class="ti-sp ti-k2" d="M20 11v2.500M18.800 12.200h2.400" {...P} /><path class="ti-sp ti-k3" d="M9 4.500v2.500M7.800 5.700h2.400" {...P} /></>
      break
  }
  return <svg class={'task-ic ti-' + kind} width={size} height={size} viewBox="0 0 24 24" aria-hidden="true">{body}</svg>
}
