# Follow-ups

Review nits and edge cases that were deferred at merge time. A finding that is not a real bug, crash, data loss, security or privacy issue, broken build or CI, or broken release or versioning does not block a merge: it is added here instead.

Each item is one line: the problem, the platform (`[web]`, `[app]` or `[both]`), the source PR, and a suggested fix after "—".

How items leave this file: a dedicated cleanup PR picks a group of items from one area, fixes them, and deletes their lines from this file in the same PR. Items under "Privacy" are handled first.

Add new items to the right area. Keep each item on one line, and do not duplicate an item that is already here.

## Privacy

Blur coverage, unblurred faces, leaks of bleeped words, and the visibility of privacy alerts.

- The app's strip ranks a pending gate above a newer gate that arrives behind it, while the web prefers the new arrival. [app] (from #73) — order by `compareBy({ !gate }, { it !in news }, { it })`.
- The web strip loses a pending gate if a minor alert arrives before the rAF; the gate stays in view but is no longer brought into view. [web] (from #73) — keep the pending gate across the rAF.
- In the app, a finger during the bring animation ends the arrival, while a finger already scrolling is waited out. [app] (from #73) — unify the two cases, or document the difference in `docs/parity.md`.
- A mask warning headline is taller than the strip at 320x568 in English at 40 px with the keyboard up. [web] (from #75) — let the strip scroll to the headline, or cap the headline's font there.
- A doubled or stacked quote after a Hebrew prefix is not seen through (`ל''רוני''`, `ל""רוני""`, `ל("רוני")`), so a bleeped word can show with no warning. [both] (from #74) — allow 1 to 2 characters in `PREFIX_QUOTE`.
- `[ { < ‹ ‚` and the backtick (also as a possessive) are not in the quote class. [both] (from #74) — add them to `PREFIX_QUOTE` and the possessive rule.
- A Hebrew prefix, a quote and a Latin name (`ל'Danny'` for `Dani`) shows with no warning. [both] (from #74) — widen the lookahead from the Hebrew letters to `\p{L}`.
- Prefix chains of five letters are not tried (known limit). [both] (from #74) — try a fifth letter if the warn rate stays in budget.
- Far respellings of one-letter bleeped words are not warned (known limit). [both] (from #74) — measure the warn rate, then widen the rule if it fits the budget.

## Editor & sheet layout

- The web phone held sideways keeps today's page, because the portrait stack has no room at 360 px of height. [web] (from #73) — needs the owner's decision, then a side-by-side layout.
- At 320x568 with the keyboard up and a 40 px font, the focused field is 4 px taller than the sheet's 56 px floor. [web] (from #75) — raise the floor by 4 px there, or shrink the field's padding.

## Alert strip

- The app's opened-text "72 dp at least" floor is dead code: the short mode clamps the text to 40 dp, below one line at font 2.0. [app] (from #73) — remove the floor or the clamp, and fix the docs.
- Stale comments and `docs/parity.md` wording about the old "whole gate" rule, and ".tsx" says "not a gate (a strong one)". [both] (from #73) — rewrite them to the current rule (`vis(t0 - delta)` is not reduced for any gate in view).
- With the keyboard down, the largest font and many alerts, the strip can take the whole video and timeline area (it does scroll). [both] (from #73) — needs the owner's decision: cap the strip's share of the stage.
- `AlertItem.quiet` is never set, so it is dead code. [web] (from #75) — remove it and its check in `AlertStrip.tsx`.

## Subtitles & masking

- The subtitle loop and stock-line hallucination guards were split out to the branch `feature/subs-guards` (no PR). [web] (from #75) — redo them and test them against real Whisper output.
- `Resampler` hangs on a sample rate that is NaN or 0 or less. [web] (from #75) — reject such a rate in the constructor or in `audio16k`.

## Speech models / Hebrew model

- In the English UI, once the Hebrew model is installed, "Automatic" opens on the Hebrew model (develop's rule: Hebrew is the default whenever it is ready). [app] (from #77) — in `defaultModel`, prefer MULTILINGUAL when `!hebrewSpeech && multilingualReady && remembered != HEBREW`.
- The Hebrew-model card is not compact: it sits above Create and takes about 180 dp. [app] (from #77) — make it one row like the web's card, placed after Create.
- `hebrewInstalled()` reads the wish outside the lock. [app] (from #77) — make the method `@Synchronized`.
- `hebrewWishOn` is not Compose state, so the card can lag behind a download queued in Settings. [app] (from #77) — make the wish Compose state.
- `docs/parity.md` and comments are stale: the card's place, the title wrap, "a phone keeps the small model", the `hebrewInstalled` and `HebrewOfferCard` comments, and that a download done only from Settings makes ivrit the Hebrew default on the web. [both] (from #77) — update them to the current behaviour.
- At 280 px in Hebrew the card's buttons split onto two rows (below the tested minimum). [web] (from #77) — fix it, or state 320 px as the minimum.

## Face grouping (re-ID)

- SFace has not yet run on a real phone (only compiled and unit-tested; the e2e does not run it). [app] (from #79) — measure speed and cosine against the web on a device.
- The app groups faces only when a button is pressed. [app] (from #79) — group by itself after tracking when the `identity` pack is there, as the web does.
- A blur id can be reused after a project is reopened, because `idMark` is not saved (no privacy effect today). [web] (from #79) — save `idMark` in the project state.
- The app's `fingerprint` is a linear hash, so a constructed collision is possible (not a privacy issue). [app] (from #79) — compare the fields directly, or use a non-linear mixer.
- The app's `groupFaces` notice can report merges that did not happen when blurs are deleted mid-run. [app] (from #79) — base the notice on what `addPeople` returns.
- The web's Wi-Fi notice says grouping is "waiting", but nothing resumes it, and it also blocks when the model is already cached. [web] (from #79) — resume on Wi-Fi or reword it, and skip the check when the model is cached.

## Full-screen preview & cuts

- None yet.

## Safe zones

- None yet.

## Web-only

- The web `.model-toast` is fixed-position and sits outside `.screen` (older than #80); check that it shows in full-screen preview. [web] (from #80) — render it inside the full-screen container, or confirm with a test.

## App-only

- None yet.

## CI & tests

- The Android unit-test job sometimes hangs in Gradle for 40 minutes. [app] (from #79) — find the hanging task, and set a shorter timeout and a retry in `pr.yml`.
- The `face-model` data branch is not yet in the branch-deletion ruleset. [both] (from #79) — owner action: add it to the ruleset.
- The new instrumented test does not assert that the drag hit a running bring (`sheetStripKeepsAGateThatIsNotWholeInViewAndLetsTheFingerWin`). [app] (from #73) — assert the pending bring before the swipe.
- The comment above `resample.cjs` in `ci/web-tests.sh` still describes the subtitle guards. [web] (from #75) — describe the resampler only.
- No `sheet2.cjs` test for the merged "+N" line (reduced and fast notices together). [web] (from #75) — add the case.
- No tests for a replaced mobile-data question, `pump()` calling `hebrewInstalled`, or the `hebrewSwitch` effect. [app] (from #77) — add JVM or instrumented tests.
- No UI test for the people tiles. [app] (from #79) — add an instrumented test for tiles, merge and separate.
