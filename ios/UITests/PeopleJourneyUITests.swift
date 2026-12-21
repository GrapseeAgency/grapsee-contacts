import UIKit
import XCTest

/// Run on a disposable simulator. No access to the system address book is required.
final class PeopleJourneyUITests: XCTestCase {
  func testCreateFavoriteEditReopenAndDelete() {
    continueAfterFailure = false
    let app = XCUIApplication()
    let name = "Example " + String(UUID().uuidString.prefix(8))
    app.launch()
    app.buttons["add-person"].tap()
    let field = app.textFields["contact-name"]
    XCTAssertTrue(field.waitForExistence(timeout: 5))
    field.tap()
    field.typeText(String(name))
    app.buttons["save-person"].tap()
    let favorite = app.buttons["toggle-favorite"]
    XCTAssertTrue(favorite.waitForExistence(timeout: 5))
    favorite.tap()
    XCTAssertTrue(app.buttons["Remove from favorites"].exists || favorite.label.contains("Remove"))
    app.buttons["edit-person"].tap()
    let org = app.textFields["contact-organization"]
    org.tap()
    org.typeText("Example Desk")
    app.buttons["save-person"].tap()
    XCTAssertTrue(app.staticTexts["Example Desk"].waitForExistence(timeout: 5))
    app.terminate()
    app.launch()
    let row = app.buttons["person-" + name]
    XCTAssertTrue(row.waitForExistence(timeout: 5))
    row.tap()
    let delete = app.buttons["delete-person"]
    if !delete.isHittable { app.swipeUp() }
    delete.tap()
    app.alerts.buttons["Keep contact"].tap()
    delete.tap()
    app.alerts.buttons["Delete"].tap()
    XCTAssertTrue(app.buttons["add-person"].waitForExistence(timeout: 5))
    XCTAssertFalse(row.exists)

    XCTContext.runActivity(named: "Choose a duplicate contact by its masked phone ending") { _ in
      verifyMaskedPhoneEndingsInDuplicateRows()
    }
  }

  private func verifyMaskedPhoneEndingsInDuplicateRows() {
    continueAfterFailure = false
    let app = XCUIApplication()
    // Use ASCII keyboard input here; the manual large-text review uses a Bengali name.
    let name = "Duplicate " + String(UUID().uuidString.prefix(8))
    let firstNumber = "12025550142"
    let secondNumber = "12025550143"
    let firstCue = "Phone ends in 0 1 4 2"
    let secondCue = "Phone ends in 0 1 4 3"
    let rows = app.buttons.matching(identifier: "person-" + name)
    let originalLaunchArguments = app.launchArguments
    defer { app.terminate() }

    func launch(_ category: UIContentSizeCategory) {
      // App-scoped request on this disposable test run. The row-height check
      // below fails if the requested category did not affect rendered text.
      app.launchArguments = originalLaunchArguments
        + ["-UIPreferredContentSizeCategoryName", category.rawValue]
      app.launch()
    }

    func add(_ number: String) {
      let addPerson = app.buttons["add-person"]
      XCTAssertTrue(addPerson.waitForExistence(timeout: 5))
      addPerson.tap()
      let nameField = app.textFields["contact-name"]
      XCTAssertTrue(nameField.waitForExistence(timeout: 5))
      nameField.tap()
      nameField.typeText(name)
      let organization = app.textFields["contact-organization"]
      organization.tap()
      organization.typeText("Paper Lab")
      let phone = app.textFields["Phone"]
      XCTAssertTrue(phone.exists)
      phone.tap()
      phone.typeText(number)
      app.buttons["save-person"].tap()
      XCTAssertTrue(app.staticTexts[number].waitForExistence(timeout: 5))
      app.terminate()
      app.launch()
    }

    func maskedRow(_ cue: String) -> XCUIElement {
      rows.matching(NSPredicate(format: "label CONTAINS %@", cue)).firstMatch
    }

    func reveal(_ element: XCUIElement, _ description: String, wholeRow: Bool = false) -> Bool {
      func isInReach() -> Bool {
        guard element.exists, element.isHittable else { return false }
        if !wholeRow { return true }
        return app.windows.firstMatch.frame.insetBy(dx: -1, dy: -1).contains(element.frame)
      }

      // The other row might be above or below the current scroll position.
      for offset in 0..<8 {
        if isInReach() { return true }
        if offset < 4 { app.swipeUp() } else { app.swipeDown() }
      }
      if isInReach() { return true }
      XCTFail("Cannot reach \(description) at requested Dynamic Type size")
      return false
    }

    func removeSelected(_ number: String, cancelFirst: Bool = false) {
      let delete = app.buttons["delete-person"]
      guard reveal(delete, "Delete contact") else { return }
      delete.tap()
      if cancelFirst {
        app.alerts.buttons["Keep contact"].tap()
        guard reveal(app.staticTexts[number], "same contact detail after cancel"),
              reveal(delete, "Delete contact after cancel") else { return }
        delete.tap()
      }
      app.alerts.buttons["Delete"].tap()
      XCTAssertTrue(app.buttons["add-person"].waitForExistence(timeout: 5))
    }

    launch(.large)
    add(firstNumber)
    XCTAssertTrue(rows.firstMatch.waitForExistence(timeout: 5))
    XCTAssertFalse(maskedRow(firstCue).exists)
    add(secondNumber)
    XCTAssertTrue(maskedRow(firstCue).waitForExistence(timeout: 5))
    XCTAssertTrue(maskedRow(secondCue).waitForExistence(timeout: 5))
    XCTAssertEqual(rows.count, 2)
    var standardHeights: [String: CGFloat] = [:]
    for cue in [firstCue, secondCue] {
      let row = maskedRow(cue)
      guard reveal(row, "standard row for \(cue)", wholeRow: true) else { return }
      standardHeights[cue] = row.frame.height
    }

    app.terminate()
    launch(.accessibilityExtraExtraExtraLarge)
    XCTAssertTrue(app.buttons["add-person"].waitForExistence(timeout: 5))
    for cue in [firstCue, secondCue] {
      let row = maskedRow(cue)
      guard reveal(row, cue, wholeRow: true) else { return }
      let standardHeight = standardHeights[cue] ?? 0
      let largerHeight = row.frame.height
      XCTAssertGreaterThan(standardHeight, 0)
      XCTContext.runActivity(named: "Requested largest Dynamic Type row height: \(standardHeight) -> \(largerHeight)") {
        activity in
        XCTAssertGreaterThan(largerHeight, standardHeight + 8,
                             "The same masked row must grow; a default-size fallback is not a pass")
        XCTAssertTrue(row.label.contains(name))
        XCTAssertTrue(row.label.contains("Paper Lab"))
        XCTAssertTrue(row.label.contains(cue))
        XCTAssertFalse(row.label.contains(firstNumber))
        XCTAssertFalse(row.label.contains(secondNumber))
        let screenshot = XCTAttachment(screenshot: row.screenshot())
        screenshot.name = "Synthetic masked row at largest Dynamic Type"
        screenshot.lifetime = .keepAlways
        activity.add(screenshot)
      }
    }

    let target = maskedRow(secondCue)
    guard reveal(target, secondCue, wholeRow: true) else { return }
    target.tap()
    guard reveal(app.staticTexts[secondNumber], "second contact detail") else { return }
    XCTAssertFalse(app.staticTexts[firstNumber].exists)
    removeSelected(secondNumber, cancelFirst: true)

    let survivor = rows.firstMatch
    guard reveal(survivor, "remaining contact", wholeRow: true) else { return }
    XCTAssertEqual(rows.count, 1)
    XCTAssertFalse(maskedRow(firstCue).exists)
    XCTAssertFalse(maskedRow(secondCue).exists)
    survivor.tap()
    guard reveal(app.staticTexts[firstNumber], "first contact detail") else { return }
    XCTAssertFalse(app.staticTexts[secondNumber].exists)
    removeSelected(firstNumber)
  }
}
