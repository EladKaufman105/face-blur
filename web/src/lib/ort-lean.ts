// The low-memory profile's ONNX sessions on the CPU (lib/lowmem.ts): no memory arena and no memory pattern. The arena keeps the largest activations of every shape it has
// seen (a 640 px frame, then a crop, then a tile), and WebAssembly's memory never shrinks: what it kept stays in the tab. A session without it allocates and frees each run
// (a little slower). Set once by a worker that runs under the profile; a normal device keeps ONNX Runtime's defaults.
export const lean = { on: false }
/** [o] as the CPU session's options, leaner when the profile asks. */
export const cpuOpts = <T extends object>(o: T): T => (lean.on ? { ...o, enableCpuMemArena: false, enableMemPattern: false } : o)
// [on] is worker-wide: set by boot() of a worker that runs under the profile, and it stays for that worker's life (a worker runs one analysis; a prepared one is taken only by a run with
// the same profile, see bootKey). A selfie run (BlazeFace, `analyzeSelfie`) never goes through boot() and always gets a fresh worker (templaterun.ts), so its sessions keep ONNX Runtime's defaults.
