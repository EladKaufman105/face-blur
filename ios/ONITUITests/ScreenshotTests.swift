import XCTest
import UIKit

/// Walks through the app's screens in the simulator and prints every screenshot into the log as base64
/// (scaled to 40% width, JPEG), so they can be read from the CI job log:
///   ONITSHOT BEGIN <name> / ONITSHOT <base64 chunk> ... / ONITSHOT END <name>
/// UI flow problems never fail the run (a missing element just means a screenshot of whatever is shown);
/// only a crash does.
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

    private func run(lang: String, theme: String, full: Bool) {
        let prefix = "\(lang)-\(theme)"

        // 1. Home without projects, and Settings.
        var app = launch(lang: lang, theme: theme, reset: true, demo: false)
        _ = element(app, "home-new-video").waitForExistence(timeout: 30)
        sleep(1)
        shoot("\(prefix)-01-home-empty")
        let settingsButton = element(app, "home-settings")
        if settingsButton.exists { settingsButton.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap() }
        _ = element(app, "settings-root").waitForExistence(timeout: 10)
        sleep(1)
        shoot("\(prefix)-02-settings")
        app.terminate()

        // 2. The demo project: analysis, then the editor.
        app = launch(lang: lang, theme: theme, reset: true, demo: true)
        let analyze = element(app, "analyze-root")
        let editor = element(app, "editor-root")
        if analyze.waitForExistence(timeout: 40) {
            shoot("\(prefix)-03-analysis")
        } else {
            shoot("\(prefix)-03-analysis-missed")
        }
        let reached = editor.waitForExistence(timeout: 180)
        print("[ONIT] \(prefix) editor reached: \(reached)")
        sleep(3)
        shoot("\(prefix)-04-editor")

        if full {
            let chip = app.descendants(matching: .any)
                .matching(NSPredicate(format: "identifier BEGINSWITH 'face-chip-'")).firstMatch
            if chip.waitForExistence(timeout: 5) {
                chip.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
                sleep(2)
            }
            shoot("\(prefix)-05-editor-face")
        }

        // The look panel is below the fold on a phone.
        let look = element(app, "look-panel")
        var tries = 0
        while look.exists && !look.isHittable && tries < 4 {
            app.scrollViews.firstMatch.swipeUp()
            tries += 1
        }
        sleep(1)
        shoot("\(prefix)-06-look-panel")

        // The export sheet: opened, never started.
        let exportButton = element(app, "editor-export")
        if exportButton.exists && !exportButton.isHittable {
            app.scrollViews.firstMatch.swipeDown()
        }
        if exportButton.exists { exportButton.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap() }
        _ = element(app, "export-sheet").waitForExistence(timeout: 10)
        sleep(1)
        shoot("\(prefix)-07-export")

        if full {
            // Back out to Home, which now lists the project.
            let sheet = element(app, "export-sheet")
            if sheet.exists { sheet.swipeDown() }
            sleep(1)
            let back = element(app, "editor-back")
            if back.waitForExistence(timeout: 5) { back.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap() }
            _ = element(app, "home-new-video").waitForExistence(timeout: 10)
            sleep(2)
            shoot("\(prefix)-08-home-project")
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
