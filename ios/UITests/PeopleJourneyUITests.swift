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
  }
}
