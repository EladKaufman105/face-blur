import XCTest
import UIKit

/// Walks through the app's screens in the simulator and prints every screenshot into the log as base64
/// (scaled to 40% width, JPEG), so they can be read from the CI job log:
///   ONITSHOT BEGIN <name> / ONITSHOT <base64 chunk> ... / ONITSHOT END <name>
/// UI flow problems never fail the run (a missing element just means a screenshot of whatever is shown);
/// only a crash does.
///
/// The flow: Home (empty), Settings; then the demo video is imported at launch and OPENS STRAIGHT IN THE EDITOR
/// (face blur is off). The editor's tool sheet is opened at FULL height by the launch switch ONIT_SHEET=full (no drag
/// needed); every group is opened and, in the full he-dark run, every TAB of every group is shot; "Find faces" is
/// tapped, the detection runs in the background (status strip), and the faces panel is shot once it has finished;
/// then the rerun sheet, the template sheet, the export sheet, Home with the batch button, and Settings > Models.
/// A tap on the group that is already open folds the sheet to its peek, so the flow only taps the other groups.
///
/// Accessibility identifiers (keep them stable, the flow and the screenshots depend on them):
///   home-new-video, home-from-files, home-settings, home-empty, home-project-lead, settings-root, settings-language,
///   settings-theme, settings-licences,
///   editor-root, editor-back, editor-undo, editor-redo, editor-more, editor-export, video-stage, timeline,
///   transport-prev, transport-play, transport-next, zoom-out, zoom-in, sheet-smaller, sheet-bigger, context-bar, cut-bar, group-bar, group-faces|edit|picture|subs|sound,
///   tabs-row, tab-<group>-<tab> (tab-edit-cut, tab-edit-steady, tab-picture-background|frame|mark, tab-subs-make|list|style,
///   tab-sound-clean|voice|sfx), tool-sheet, sheet-handle, panel, coming-soon-<group>, home-batch, settings-models,
///   faces-rerun, rerun-sheet, rerun-cancel, editor-template, template-sheet, template-close,
///   status-strip, status-cancel, alert-strip, alert-<id>, alert-action-<id>,
///   faces-panel, faces-find, faces-no-blur, faces-cancel, faces-add, face-chip-<trackId>, look-panel, look-mode,
///   export-sheet, export-go, export-blocked, export-faces.
final class ScreenshotTests: XCTestCase {

    override func setUp() {
        continueAfterFailure = true
    }

    // MARK: Test

    func testScreenshots() {
        run(lang: "he", theme: "dark", mode: .full)
        run(lang: "en", theme: "dark", mode: .groups)
        run(lang: "he", theme: "light", mode: .few)
    }

    private enum Mode { case full, groups, few }

    // MARK: Flow

    private func tap(_ app: XCUIApplication, _ id: String, wait: TimeInterval = 5) {
        let e = element(app, id)
        if e.waitForExistence(timeout: wait) {
            e.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
        } else {
            print("[ONIT] element not found: \(id)")
        }
    }

    /// Swipes the container up until the element can be tapped (at most `maxSwipes` times). Never fails.
    private func scrollTo(_ app: XCUIApplication, _ id: String, in container: String = "panel", maxSwipes: Int = 5) {
        let e = element(app, id)
        var n = 0
        while n < maxSwipes && !(e.exists && e.isHittable) {
            let c = element(app, container)
            if c.exists { c.swipeUp() } else { break }
            n += 1
        }
    }

    /// Opens a group. A tap on the open group would fold the sheet, so the open one is left alone.
    private func openGroup(_ app: XCUIApplication, _ g: String, current: inout String) {
        if g != current { tap(app, "group-\(g)", wait: 3) }
        current = g
        sleep(1)
    }

    private func shootTab(_ app: XCUIApplication, _ prefix: String, _ n: String, group: String, tab: String) {
        tap(app, "tab-\(group)-\(tab)", wait: 3)
        sleep(1)
        shoot("\(prefix)-\(n)-\(group)-\(tab)")
    }

    private func run(lang: String, theme: String, mode: Mode) {
        let prefix = "\(lang)-\(theme)"
        let full = mode == .full

        // 1. Home without projects (it has the batch button), and Settings.
        var app: XCUIApplication
        if mode != .few {
            app = launch(lang: lang, theme: theme, reset: true, demo: false)
            _ = element(app, "home-new-video").waitForExistence(timeout: 30)
            sleep(1)
            shoot("\(prefix)-01-home-empty")
            tap(app, "home-settings", wait: 2)
            _ = element(app, "settings-root").waitForExistence(timeout: 10)
            sleep(1)
            shoot("\(prefix)-02-settings")
            if full {
                scrollTo(app, "settings-models", in: "settings-root", maxSwipes: 6)
                sleep(1)
                shoot("\(prefix)-02b-settings-models")
                // The models' page itself.
                tap(app, "settings-models", wait: 2)
                _ = element(app, "settings-models-page").waitForExistence(timeout: 5)
                sleep(1)
                shoot("\(prefix)-02c-models-page")
                element(app, "settings-root").swipeUp()
                element(app, "settings-root").swipeUp()
                sleep(1)
                shoot("\(prefix)-02d-models-page-end")
            }
            app.terminate()
        }

        // 2. The demo project: it opens straight in the editor, the tool sheet at full height.
        app = launch(lang: lang, theme: theme, reset: true, demo: true)
        let editor = element(app, "editor-root")
        let reached = editor.waitForExistence(timeout: 90)
        print("[ONIT] \(prefix) editor reached: \(reached)")
        sleep(2)
        shoot("\(prefix)-03-editor")
        var current = "faces"

        // 3. Each group's panel; in the full run every tab of every group.
        if mode == .few {
            openGroup(app, "picture", current: &current)
            shoot("\(prefix)-04-group-picture")
            openGroup(app, "subs", current: &current)
            shoot("\(prefix)-04-group-subs")
        } else if mode == .groups {
            for g in ["edit", "picture", "subs", "sound"] {
                openGroup(app, g, current: &current)
                shoot("\(prefix)-04-group-\(g)")
            }
        } else {
            openGroup(app, "edit", current: &current)
            shootTab(app, prefix, "04", group: "edit", tab: "cut")
            shootTab(app, prefix, "04", group: "edit", tab: "steady")
            openGroup(app, "picture", current: &current)
            shootTab(app, prefix, "04", group: "picture", tab: "background")
            shootTab(app, prefix, "04", group: "picture", tab: "frame")
            shootTab(app, prefix, "04", group: "picture", tab: "mark")
            openGroup(app, "subs", current: &current)
            shootTab(app, prefix, "04", group: "subs", tab: "make")
            shootTab(app, prefix, "04", group: "subs", tab: "style")   // (the list needs subtitles: skipped)
            openGroup(app, "sound", current: &current)
            shootTab(app, prefix, "04", group: "sound", tab: "clean")
            shootTab(app, prefix, "04", group: "sound", tab: "voice")
            shootTab(app, prefix, "04", group: "sound", tab: "sfx")
        }

        // 4. Faces: turn blur on, the detection runs in the background.
        if mode == .few {
            app.terminate()
            return
        }
        openGroup(app, "faces", current: &current)
        shoot("\(prefix)-05-faces-off")
        if mode == .groups {
            // English: one shot per group is enough; the export sheet shows the rest of the screens.
            tap(app, "editor-export", wait: 3)
            _ = element(app, "export-sheet").waitForExistence(timeout: 10)
            sleep(1)
            shoot("\(prefix)-10-export")
            app.terminate()
            return
        }
        tap(app, "faces-find", wait: 5)
        sleep(3)
        shoot("\(prefix)-06-detecting")
        let chip = app.descendants(matching: .any)
            .matching(NSPredicate(format: "identifier BEGINSWITH 'face-chip-'")).firstMatch
        let found = chip.waitForExistence(timeout: 240)
        print("[ONIT] \(prefix) detection finished: \(found)")
        // The faces show while they are still compared into people: the run (and "detect again") ends a little later.
        let again = element(app, "faces-rerun")
        var waited = 0
        while waited < 130 && again.exists && !again.isEnabled {
            sleep(1)
            waited += 1
        }
        sleep(2)
        shoot("\(prefix)-07-faces-found")

        // The status line thrown away by a swipe (only "protected" and a closable notice have the X): the gesture itself.
        let close = element(app, "face-status-close")
        if found && close.exists {
            let text = element(app, "face-status-text")
            let before = text.label
            element(app, "face-status").swipeRight()
            sleep(2)
            XCTAssertTrue(!close.exists || text.label != before, "the status line did not go: \(before)")
            shoot("\(prefix)-07b-status-swiped")
        }
        print("[ONIT] \(prefix) status swipe tried: \(found)")

        if found {
            chip.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
            sleep(2)
        }
        shoot("\(prefix)-08-face-selected")
        // The look panel is further down the panel.
        scrollTo(app, "look-panel", maxSwipes: 4)
        sleep(1)
        shoot("\(prefix)-09-look-panel")

        // 5. The rerun sheet (the button is at the foot of the faces list).
        scrollTo(app, "faces-rerun", maxSwipes: 6)
        tap(app, "faces-rerun", wait: 3)
        _ = element(app, "rerun-sheet").waitForExistence(timeout: 5)
        sleep(1)
        shoot("\(prefix)-09b-rerun-sheet")
        tap(app, "rerun-cancel", wait: 2)
        sleep(1)

        // 6. The template sheet (the editor's menu).
        tap(app, "editor-more", wait: 3)
        sleep(1)
        tap(app, "editor-template", wait: 3)
        _ = element(app, "template-sheet").waitForExistence(timeout: 5)
        sleep(1)
        shoot("\(prefix)-09c-template-sheet")
        tap(app, "template-close", wait: 2)
        let tsheet = element(app, "template-sheet")
        if tsheet.exists { tsheet.swipeDown() }
        sleep(1)

        // 7. The export sheet: opened, never started.
        tap(app, "editor-export", wait: 3)
        _ = element(app, "export-sheet").waitForExistence(timeout: 10)
        sleep(1)
        shoot("\(prefix)-10-export")

        // 8. Back out to Home, which now lists the project and has the batch button.
        closeExportSheet(app, lang: lang)
        tap(app, "editor-back", wait: 5)
        _ = element(app, "home-new-video").waitForExistence(timeout: 10)
        sleep(2)
        shoot("\(prefix)-11-home-project")
        app.terminate()
    }

    /// Closes the export sheet with its ✕. (A swipe on the sheet only scrolls the options inside it.)
    private func closeExportSheet(_ app: XCUIApplication, lang: String) {
        let sheet = element(app, "export-sheet")
        guard sheet.exists else { return }
        let close = app.buttons.matching(NSPredicate(format: "label == %@", lang == "he" ? "סגור" : "Close"))
        if let x = close.allElementsBoundByIndex.first(where: { $0.isHittable }) { x.tap() }
        sleep(1)
        if sheet.exists {
            // From the sheet's header, which does not scroll, to the bottom of the screen.
            let from = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.11))
            from.press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.97)))
            sleep(1)
        }
        if sheet.exists { print("[ONIT] the export sheet did not close") }
    }

    private func launch(lang: String, theme: String, reset: Bool, demo: Bool) -> XCUIApplication {
        let app = XCUIApplication()
        var env: [String: String] = ["ONIT_LANG": lang, "ONIT_THEME": theme, "ONIT_SHEET": "full"]
        if reset { env["ONIT_RESET"] = "1" }
        if demo, let path = demoClipPath() { env["ONIT_DEMO_VIDEO"] = path }
        app.launchEnvironment = env
        app.launch()
        return app
    }

    private func element(_ app: XCUIApplication, _ id: String) -> XCUIElement {
        app.descendants(matching: .any).matching(identifier: id).firstMatch
    }

    private func demoClipPath() -> String? {
        let bundle = Bundle(for: ScreenshotTests.self)
        for name in ["walk", "classroom"] {
            if let p = bundle.path(forResource: name, ofType: "mp4", inDirectory: "Media") { return p }
            if let p = bundle.path(forResource: name, ofType: "mp4") { return p }
            if let root = bundle.resourcePath {
                let p = (root as NSString).appendingPathComponent("Media/\(name).mp4")
                if FileManager.default.fileExists(atPath: p) { return p }
            }
        }
        print("[ONIT] no demo clip found in the UI test bundle")
        return nil
    }

    // MARK: Screenshots in the log

    private func shoot(_ name: String) {
        let image = XCUIScreen.main.screenshot().image
        guard let jpeg = scaledJPEG(image) else {
            print("[ONIT] screenshot \(name): could not encode")
            return
        }
        let b64 = jpeg.base64EncodedString()
        var lines = ["ONITSHOT BEGIN \(name)"]
        var i = b64.startIndex
        while i < b64.endIndex {
            let j = b64.index(i, offsetBy: 900, limitedBy: b64.endIndex) ?? b64.endIndex
            lines.append("ONITSHOT " + String(b64[i..<j]))
            i = j
        }
        lines.append("ONITSHOT END \(name)")
        print(lines.joined(separator: "\n"))
        fflush(stdout)
    }

    private func scaledJPEG(_ image: UIImage) -> Data? {
        let pixelW = image.size.width * image.scale
        let pixelH = image.size.height * image.scale
        guard pixelW > 0 else { return nil }
        let target = CGSize(width: (pixelW * 0.4).rounded(), height: (pixelH * 0.4).rounded())
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = true
        let renderer = UIGraphicsImageRenderer(size: target, format: format)
        let scaled = renderer.image { _ in
            image.draw(in: CGRect(origin: .zero, size: target))
        }
        return scaled.jpegData(compressionQuality: 0.55)
    }
}
