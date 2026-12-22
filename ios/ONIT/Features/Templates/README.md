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
| `TemplateRunner.swift` | The steps that take time, each awaited: faces, subtitles, cuts, people, stabilizing, sound. Used by the editor and the batch. |
| `TemplateSession.swift` | Applies a template to the open project (one undo step, status strip, cancel). |
| `TemplateStore.swift` | User templates and edited built-ins in Application Support/Templates; import/export of a file. |
| `TemplateSheet.swift`, `TemplatePicker.swift`, `TemplateEditor.swift`, `TemplateManager.swift`, `TemplatePreview.swift` | The UI. |

Rules that must stay:
- A template with face blur OFF starts no detection and never removes blur that is there (`TemplateApply`, `TemplateRunner`).
- A template with face blur adds to the blurs (`FacesSession.rerun(.add)`), never removes.
- `TemplateRunner` returns `failures` for protective steps (faces, voice change, people masks) that did not finish. A caller must not export then (the batch does not).

Not on iOS (kept in the template, ignored when applied): frame rate and quality of the export, imported subtitle fonts, speaker colors, "no subtitles burned in" while still creating them (subtitles are then not made, with a note), translation (the Subtitles group has none yet: a note).
`TemplateRunner` sets `SubsSession.lang` (which the app remembers) to the template's language.
