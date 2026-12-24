# Templates (iOS)

A template is a named set of choices (face blur, subtitles, voice, cuts, background, stabilizing, export). The JSON is the
same on the web, Android and iOS (`TemplateCodec`); tests compare it with the web's output (`ios/scripts/make_fixtures_template.mjs`).

| File | What |
|---|---|
| `TemplateJSON.swift` | Order-keeping JSON value that prints like `JSON.stringify` (the files and the tests need it). |
| `TemplateModel.swift` | `Template` and its parts, the four built-in looks. |
| `TemplateCodec.swift` | Template <-> JSON: the web's `templateToJson` / `templateFromJson` (colors as signed ARGB ints, enums in capitals, sensitivity rounded UP to 5 %). |
| `TemplateSettings.swift` | The web's `TemplateSettings`, `applyTemplate`, `templateOf`, `blankTemplate` (pure, tested). |
| `TemplateApply.swift` | The settings onto the `EditModel` (one `mutate`), and the project's settings back ("Save as template"). |
| `TemplateRunner.swift` | The steps that take time, each awaited: faces, subtitles, translation, cuts, people, stabilizing, sound. Used by the editor and the batch. |
| `TemplateTranslate.swift` | A template's translation with no screen (web `translateCues` / `translateNote`): languages, when it is skipped and why, what is kept. |
| `TemplateSession.swift` | Applies a template to the open project (one undo step, status strip, cancel). |
| `TemplateStore.swift` | User templates and edited built-ins in Application Support/Templates; import/export of a file. |
| `TemplateSheet.swift`, `TemplatePicker.swift`, `TemplateEditor.swift`, `TemplateWatermarkControls.swift`, `TemplateManager.swift`, `TemplatePreview.swift` | The UI, laid out as the Android app's: radio rows in the editor's sheet, preview cards in the batch, the manager and the editor (with the subtitle design panel, speech model, line splitting, export quality and the logo picker). |

Rules that must stay:
- A template with face blur OFF starts no detection and never removes blur that is there (`TemplateApply`, `TemplateRunner`).
- A template with face blur adds to the blurs (`FacesSession.rerun(.add)`), never removes.
- `TemplateRunner` returns `failures` for protective steps (faces, voice change, people masks) that did not finish. A caller must not export then (the batch does not).

Not on iOS (kept in the template, ignored when applied): the export's quality (`HOOK(export quality)` in `TemplateApply`), "save
SRT files" (iOS saves them from the export's screen), an imported subtitle font that is not on this phone, speaker colors,
"no subtitles burned in" while still creating them (subtitles are then not made, with a note).
A template's run has its own speech model and language (`SubsTemplateSpeech`, Android's `fitSpeechModel`); the Subtitles
panel's choices are not changed. A template that names a language and no model picks the model by the language, and the
Hebrew model never wins over a language it can't write; the translation is from the language the run decoded with.
Line splitting is applied to the recognized words before the translation; "Save as template" keeps the project's own
(`SubsEdit.splitWords` / `splitChars`).

Translation (`subs.translate`; the switch in the editor, and in the picker to leave it out of one run):
- Automatic, as the web: to English, English speech to Hebrew. The source is the template's language, else the recognized one.
- The texts are `SubsTranslate.inputs`, the Subtitles card's own path: masked, and a line the mask cannot vouch for is left out (a note).
- Skipped with a note, never a block on the export: before iOS 18, a pair the device does not translate, and, in a batch, a language pack that is not on the phone (a batch never downloads; a template applied in the editor lets the system ask).
- In the background it waits (`SubsTranslateCoordinator`); a failed run after a visit there marks the batch video as interrupted, so it is made again.
