// The app's version, set at build time (vite.config.ts). A deploy passes what ci/version.sh computes (.github/workflows/web.yml):
// "1.4.0" on the release site, "1.4.0 beta" on the beta; a build without it says "dev". Nobody types it.
declare const __VERSION__: string
declare const __BUILD__: string

export const VERSION = __VERSION__
/** The build's number on GitHub Actions, "dev" locally. */
export const BUILD = __BUILD__

/** "1.4.0 (123)"; a local build: "dev". */
export const VERSION_LABEL = VERSION === BUILD ? VERSION : `${VERSION} (${BUILD})`
