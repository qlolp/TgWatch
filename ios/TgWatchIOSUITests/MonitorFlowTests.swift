import XCTest
final class MonitorFlowTests: XCTestCase {
    private func launchFixture(_ arguments: [String]) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = arguments
        // One retry covers Xcode/LLDB “Timed out while launching” flakes on cold simulators.
        app.launch()
        if !app.wait(for: .runningForeground, timeout: 5) {
            app.terminate()
            app.launch()
        }
        return app
    }

    func testManualCheckHistoryAndDeleteConfirmation() {
        let app = launchFixture(["--fixture", "ok", "-AppleLanguages", "(en)"])
        XCTAssertTrue(app.staticTexts["foregroundExplanation"].exists)
        app.buttons["checkNow"].tap()
        XCTAssertTrue(app.staticTexts["status"].waitForExistence(timeout: 3))
        expectation(for: NSPredicate(format: "label CONTAINS %@", "Available"), evaluatedWith: app.staticTexts["status"])
        waitForExpectations(timeout: 3)
        let monitorScreenshot = XCTAttachment(screenshot: app.screenshot())
        monitorScreenshot.name = "Monitor fixture"; monitorScreenshot.lifetime = .keepAlways; add(monitorScreenshot)
        app.buttons["history"].tap()
        XCTAssertTrue(app.descendants(matching: .any).matching(identifier: "historyEntry").firstMatch.waitForExistence(timeout: 3))
        let historyScreenshot = XCTAttachment(screenshot: app.screenshot())
        historyScreenshot.name = "History fixture"; historyScreenshot.lifetime = .keepAlways; add(historyScreenshot)
        app.buttons["clearHistory"].tap()
        app.alerts.buttons["Cancel"].tap()
        XCTAssertTrue(app.descendants(matching: .any).matching(identifier: "historyEntry").firstMatch.exists)
        app.buttons["clearHistory"].tap()
        let confirmScreenshot = XCTAttachment(screenshot: app.screenshot())
        confirmScreenshot.name = "Explicit delete confirmation"; confirmScreenshot.lifetime = .keepAlways; add(confirmScreenshot)
        app.alerts.buttons["Delete history"].tap()
        XCTAssertTrue(app.staticTexts["historyEmpty"].waitForExistence(timeout: 5))
    }
    func testCancelDoesNotProduceHealthyStatus() {
        let app = launchFixture(["--fixture", "slow"])
        app.buttons["checkNow"].tap(); app.buttons["cancelCheck"].tap()
        XCTAssertFalse(app.staticTexts["status"].label.contains("Available"))
    }
    func testLargestTextKeepsHistoryAndCheckReachable() {
        let app = launchFixture([
            "--fixture", "ok",
            "-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL",
        ])
        XCTAssertTrue(app.buttons["history"].isHittable)
        for _ in 0..<5 {
            if app.buttons["checkNow"].isHittable { break }
            app.swipeUp()
        }
        XCTAssertTrue(app.buttons["checkNow"].isHittable)
        let screenshot = XCTAttachment(screenshot: app.screenshot())
        screenshot.name = "Largest Dynamic Type"; screenshot.lifetime = .keepAlways; add(screenshot)
    }
    func testStatisticsAndFrequencyProfile() {
        let app = launchFixture(["--fixture", "ok", "-AppleLanguages", "(en)"])
        app.buttons["checkFrequency"].tap()
        app.buttons["Frequent · 15 s"].tap()
        app.buttons["checkNow"].tap()
        expectation(for: NSPredicate(format: "label CONTAINS %@", "Available"),
                    evaluatedWith: app.staticTexts["status"])
        waitForExpectations(timeout: 5)
        app.buttons["historyReport"].tap()
        XCTAssertTrue(app.staticTexts["Availability"].waitForExistence(timeout: 5))
        app.buttons["7 days"].tap()
        for _ in 0..<6 {
            if app.buttons["exportCSV"].isHittable { break }
            app.swipeUp()
        }
        XCTAssertTrue(app.buttons["exportCSV"].isHittable)
        let screenshot = XCTAttachment(screenshot: app.screenshot())
        screenshot.name = "Statistics and chart"
        screenshot.lifetime = .keepAlways
        add(screenshot)
    }

    func testRussianOfflineFixture() {
        let app = launchFixture(["--fixture", "offline", "-AppleLanguages", "(ru)"])
        app.buttons["checkNow"].tap()
        XCTAssertTrue(app.staticTexts["status"].waitForExistence(timeout: 3))
        let predicate = NSPredicate(format: "label CONTAINS %@", "Нет подключения")
        expectation(for: predicate, evaluatedWith: app.staticTexts["status"])
        waitForExpectations(timeout: 3)
        for label in ["Telegram Web", "Контрольный адрес"] {
            for _ in 0..<4 {
                if app.staticTexts[label].exists { break }
                app.swipeUp()
            }
            XCTAssertTrue(app.staticTexts[label].exists, label)
        }
    }
}
