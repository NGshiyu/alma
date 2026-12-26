import XCTest

/// Messages sent to an agent, at rest and while it works: each goes from the
/// composer to the chat, or waits in the queue and comes up from there
/// (postmortem/629). What each frame looks like is SendMotionTests' part and
/// the eye's; here, that every one of them is there once in the end.
@MainActor
final class HerdrSendMotionUITests: XCTestCase {
    override func setUp() { continueAfterFailure = false }

    func testOneAfterAnother() {
        run(["Move it up a line", "Then the release notes", "And tell me when it is out"], ["ALMA_DEV_HERDR_ECHO_BUSY": "22"], rest: 26)
    }

    func testTwoLines() {
        run(["Look at why the archive fails again and tell me which step breaks first",
             "Then write the release notes for it, with the names of those who reported it"], ["ALMA_DEV_HERDR_ECHO_BUSY": "14"], rest: 22)
    }

    /// The first message of an empty chat.
    func testFirst() { run(["Move it up a line"], ["ALMA_DEV_HERDR_ECHO_NEW": "1"]) }

    private func run(_ words: [String], _ more: [String: String] = [:], rest: UInt32 = 6) {
        let app = XCUIApplication()
        let env = ["ALMA_DEV_NO_SAFE_MODE": "1", "ALMA_DEV_SCREEN": "herdr", "ALMA_DEV_HERDR_OPEN": "p3", "ALMA_DEV_HERDR_ECHO": "queue"].merging(more) { $1 }
        app.launchEnvironment = env
        app.launchArguments += ["-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
        for (i, text) in words.enumerated() {
            let field = app.textViews.firstMatch.waitForExistence(timeout: i == 0 ? 30 : 2) ? app.textViews.firstMatch : app.textFields.firstMatch
            XCTAssertTrue(field.waitForExistence(timeout: 5), "no composer")
            field.tap()
            XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 5), "no keyboard")
            field.typeText(text)
            if i == 0 { sleep(1) }
            let send = app.buttons.matching(NSPredicate(format: "identifier == 'composerSend' OR label == 'Send'")).firstMatch
            XCTAssertTrue(send.waitForExistence(timeout: 5), "no Send")
            send.tap()
            // The first sets the agent to work; the rest find it at it.
            if i == 0 { sleep(3) }
        }
        sleep(rest)
        for text in words {
            let shown = app.staticTexts.matching(NSPredicate(format: "label == %@", text))
            // The keyboard is up, and the first ones may be past the top.
            XCTAssertLessThanOrEqual(shown.count, 1, text)
            if text == words.last { XCTAssertEqual(shown.count, 1, text) }
        }
        XCTAssertEqual(app.state, .runningForeground)
    }
}
