# iOS design rules

The source of truth is the Android app (`app/src/main/java/com/elad/faceblur/ui/`). iOS copies it; it has no design of its own.

## Colours, shapes, type
- Palette: `Pal` (`ONIT/App/Theme.swift`) holds Android's values from `Theme.kt`, dark and light.
- Primary (coral) is the colour of controls: main buttons, switches, sliders, progress bars.
- A tool group's colour (faces cyan, edit green, picture blue, subtitles amber, sound violet) marks only its tab, header,
  lane, icons and status spinner. Chips and segments are neutral.
- Corner radius: control 8, card and panel 12, sheet and dialog 20, buttons and tracks fully round.
- Font: Allo only, through `Font.allo` / `UIFont.allo` (weight, optical size and roundness axes as Android sets them).
  Sizes: display 28, title 20, heading 16 (all semibold), body 14, label 12 medium, caption 11. Digits are monospaced.
- Icons: Android's own glyphs, never SF Symbols: `OnitIcon(.name)`, `Label(_, onit:)`, `Image(onit:)`; in a menu
  `Label(title, image: OnitGlyph.name.asset)`. The assets and `ONIT/Gen/Icons.swift` are written by
  `scripts/make_icons.py` from the Android sources and `@material-design-icons/svg` (Apache 2.0).

## Controls (use these, not the system ones)
| Control | Component | Look |
|---|---|---|
| 2 to 4 choices | `OnitSegmented` | 44pt track; chosen: raised pill with an outline; 13 bold |
| One of many | `OnitChip` in `FlowChips` | 32pt, radius 8, outlined; chosen: filled; 14 semibold |
| On / off | `Toggle` + `OnitSwitchStyle` | 52x32; label at the start of the row, switch at its end (left in Hebrew) |
| Text | `TextField`/`TextEditor` + `.onitField(focused:)` | outlined, radius 8, primary border while typing |
| Slider | `OnitSlider` | 16pt track, bar thumb, fills from the reading start |
| Progress | `OnitProgressBar`, `OnitSpinner` | 4pt bar; 18pt ring |
| Colour | `OnitSwatch` | 34pt circle, 3pt primary ring when chosen |
| Menu | `OnitMenu` + `OnitMenuItem` | 48pt rows, chosen row tinted |
| Dialog, confirmation | `.onitDialog` | radius 20; buttons at the row's end, dismiss before confirm (Hebrew: confirm is leftmost); destructive in the error colour |
| Closed section | `OnitFold` | tonal card, radius 12: title, the chosen value, a turning arrow |
| Bottom sheet | `OnitBottomSheet` | as tall as its content, grab handle |
| Action row, option row | `SubsActionRow`, `SubsOptionRow` | the app's `ActionRow` and radio `OptionRow` |
| Preview cards | `SubsStylePreview`, `TemplatePickerView(cards: true)` | styles, fonts, effects, templates |
| Close | `OnitCloseButton` | a plain X |
| Buttons | `PrimaryButtonStyle`, `SoftButtonStyle`, `OnitTextButtonStyle` | filled, tonal, text |
| Buttons in a menu (`UI/PanelButtons.swift`) | `PanelPrimaryStyle`, `PanelButtonStyle`, `PanelPair`, `PanelActions`, `PanelQuietStyle` | corners 12; one primary, equal pairs, one card of rows, outlined to leave a mode |

## Direction
Follow the environment's `layoutDirection`. Force left to right only for what is a picture of the video (the watermark
position grid) or for numbers and times. Put a ratio such as 9:16 inside `\u{2066}…\u{2069}`.

## The editor
- Always dark, whatever the theme (`AppSettings.editorOpen`).
- Top bar, 56: back, undo, redo, the name (only when wider than 440), ⋯ (a dot while the guides or outlines are on) and
  Export (off while detecting, following or cutting out the background). On a wide iPad the ⋯ entries are buttons.
- Phone, top to bottom: video (full screen button at its end corner), status (tasks, then the face-blur line,
  `StatusLine.swift`), transport, timeline, alerts, the first-run hint, the selection's bar, the sheet.
- Sheet: handle row, groups row, panel. Every panel's header is `EditorPanelHeader`: tabs or the title, its action,
  "סיום" (a side panel: an X). Panels are flat: `PanelCard` draws no card there (`flatPanels`).
- Alerts stay as they are even where the status line could say the same: the line steps aside for a blocking alert.
- iPad wide (840 and up, or 600 and up in landscape): 88 rail of groups, side panel 320 to 400 that its X hides; a tall
  video gets its own column.
- A closed section is `OnitFold`.
