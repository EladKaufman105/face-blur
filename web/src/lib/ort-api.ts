// The ONNX Runtime a thread uses, chosen when it first needs one. The WebGPU build's WebAssembly file is 29 MB (it carries the GPU
// bridge), the plain one 15 MB: a thread that will only run on the CPU (the detector workers, YuNet's worker, a device with no GPU
// adapter) takes the plain one, which halves what every worker fetches, compiles and instantiates before its first session.
// The first choice in a thread sticks (one runtime per thread: a session and its tensors must come from the same one).
import type * as Types from 'onnxruntime-web/webgpu'

export type Ort = typeof Types
export type { InferenceSession, Tensor } from 'onnxruntime-web/webgpu'

/** The runtime, once [loadOrt] has resolved (a live binding: modules read `ort.env`, `ort.Tensor`, `ort.InferenceSession` after it). */
export let ort = undefined as unknown as Ort
let loading: Promise<Ort> | null = null

/** 'wasm': CPU only (the 15 MB file); 'webgpu': the GPU bridge too. Later calls get the runtime the first one chose. */
export function loadOrt(kind: 'webgpu' | 'wasm' = 'wasm'): Promise<Ort> {
  loading ??= (kind === 'webgpu' ? import('onnxruntime-web/webgpu') : import('onnxruntime-web/wasm')).then((m) => (ort = m as unknown as Ort))
  return loading
}
