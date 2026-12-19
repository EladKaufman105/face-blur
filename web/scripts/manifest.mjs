// The web app manifest of each channel. The release's is public/manifest.webmanifest as it is (the site's root, installed as "ONIT"); the beta's is
// the same file with its own identity, so that it installs beside the release as a second app: its own id, name and icons. Everything in it is
// relative (start_url, scope, the icons, the share target): it works under any path (github.io/face-blur/, a custom domain) and each channel
// stays inside its own folder. Used by vite.config.ts (the beta's build and dev server) and tests/manifest.cjs.
import { readFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

const web = join(dirname(fileURLToPath(import.meta.url)), '..')

/** The release's manifest, from public/. */
export const releaseManifest = () => JSON.parse(readFileSync(join(web, 'public', 'manifest.webmanifest'), 'utf8'))

/** The beta's: the release's with its own id and name (an absolute path on the origin, so that it never equals the release's id, the start URL's). */
export const betaManifest = () => ({ ...releaseManifest(), id: 'onit-beta', name: 'ONIT Beta', short_name: 'ONIT Beta' })

/** The manifest of [channel] as a file's text. */
export const manifestText = (channel) => JSON.stringify(channel === 'beta' ? betaManifest() : releaseManifest(), null, 2) + '\n'
