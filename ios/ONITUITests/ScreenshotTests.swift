import XCTest
import UIKit

/// Walks through the app's screens in the simulator and prints every screenshot into the log as base64
/// (scaled to 40% width, JPEG), so they can be read from the CI job log:
///   ONITSHOT BEGIN <name> / ONITSHOT <base64 chunk> ... / ONITSHOT END <name>
/// UI flow problems never fail the run (a missing element just means a screenshot of whatever is shown);
/// only a crash does.
///
/// The flow: Home (empty), Settings; then the demo video is imported at launch and OPENS STRAIGHT IN THE EDITOR
/// (face blur is off); each of the five groups is opened; "Find faces" is tapped, the detection runs in the
/// background (status strip), and the faces panel is shot once it has finished; then the export sheet.
///
/// Accessibility identifiers (keep them stable, the flow and the screenshots depend on them):
///   home-new-video, home-from-files, home-settings, home-empty, home-project-lead, settings-root, settings-language,
///   settings-theme, settings-licences,
///   editor-root, editor-back, editor-undo, editor-redo, editor-more, editor-export, video-stage, timeline,
///   transport-prev, transport-play, transport-next, group-bar, group-faces|edit|picture|subs|sound,
///   tabs-row, tab-<cut|steady|background|frame|mark|make|list|style|clean|voice|sfx>, panel, coming-soon-<group>,
///   status-strip, status-cancel, alert-strip, alert-<id>, alert-action-<id>,
///   faces-panel, faces-find, faces-no-blur, faces-cancel, faces-add, face-chip-<trackId>, look-panel, look-mode,
///   export-sheet, export-go, export-blocked, export-faces.
final class ScreenshotTests: XCTestCase {

    override func setUp() {
        continueAfterFailure = true
    }

    // MARK: Test

    func testScreenshots() {
        run(lang: "he", theme: "dark", full: true)
        run(lang: "en", theme: "dark", full: true)
        run(lang: "he", theme: "light", full: false)
    }

    // MARK: Flow

    private func tap(_ app: XCUIApplication, _ id: String, wait: TimeInterval = 5) {
        let e = element(app, id)
        if e.waitForExistence(timeout: wait) {
            e.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
        } else {
            print("[ONIT] element not found: \(id)")
        }
    }

    private func run(lang: String, theme: String, full: Bool) {
        let prefix = "\(lang)-\(theme)"

        // 1. Home without projects, and Settings.
        var app = launch(lang: lang, theme: theme, reset: true, demo: false)
        _ = element(app, "home-new-video").waitForExistence(timeout: 30)
        sleep(1)
        shoot("\(prefix)-01-home-empty")
        tap(app, "home-settings", wait: 2)
        _ = element(app, "settings-root").waitForExistence(timeout: 10)
        sleep(1)
        shoot("\(prefix)-02-settings")
        app.terminate()

        // 2. The demo project: it opens straight in the editor.
        app = launch(lang: lang, theme: theme, reset: true, demo: true)
        let editor = element(app, "editor-root")
        let reached = editor.waitForExistence(timeout: 90)
        print("[ONIT] \(prefix) editor reached: \(reached)")
        sleep(2)
        shoot("\(prefix)-03-editor")

        // 3. Each group's panel (the four that are not on the iPhone yet say so).
        if full {
            for g in ["edit", "picture", "subs", "sound"] {
                tap(app, "group-\(g)", wait: 3)
                sleep(1)
                shoot("\(prefix)-04-group-\(g)")
            }
        }

        // 4. Faces: turn blur on, the detection runs in the background.
        tap(app, "group-faces", wait: 3)
        sleep(1)
        shoot("\(prefix)-05-faces-off")
        tap(app, "faces-find", wait: 5)
        sleep(3)
        shoot("\(prefix)-06-detecting")
        let chip = app.descendants(matching: .any)
            .matching(NSPredicate(format: "identifier BEGINSWITH 'face-chip-'")).firstMatch
        let found = chip.waitForExistence(timeout: 240)
        print("[ONIT] \(prefix) detection finished: \(found)")
        sleep(2)
        shoot("\(prefix)-07-faces-found")

        if full {
            if found {
                chip.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
                sleep(2)
            }
            shoot("\(prefix)-08-face-selected")
            // The look panel is below the fold on a phone.
            let look = element(app, "look-panel")
            var tries = 0
            while look.exists && !look.isHittable && tries < 4 {
                element(app, "panel").swipeUp()
                tries += 1
            }
            sleep(1)
            shoot("\(prefix)-09-look-panel")
        }

        // 5. The export sheet: opened, never started.
        tap(app, "editor-export", wait: 3)
        _ = element(app, "export-sheet").waitForExistence(timeout: 10)
        sleep(1)
        shoot("\(prefix)-10-export")

        if full {
            // Back out to Home, which now lists the project.
            let sheet = element(app, "export-sheet")
            if sheet.exists { sheet.swipeDown() }
            sleep(1)
            tap(app, "editor-back", wait: 5)
            _ = element(app, "home-new-video").waitForExistence(timeout: 10)
            sleep(2)
            shoot("\(prefix)-11-home-project")
        }
        app.terminate()
    }

    private func launch(lang: String, theme: String, reset: Bool, demo: Bool) -> XCUIApplication {
        let app = XCUIApplication()
        var env: [String: String] = ["ONIT_LANG": lang, "ONIT_THEME": theme]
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
