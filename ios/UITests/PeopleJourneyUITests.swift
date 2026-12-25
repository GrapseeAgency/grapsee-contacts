import UIKit
import XCTest

/// Run on a disposable simulator. No access to the system address book is required.
final class PeopleJourneyUITests: XCTestCase {
  /// Only the synthetic, disposable hosted simulator journey exports named frames.
  private func captureReview(_ app: XCUIApplication, _ name: String) {
#if targetEnvironment(simulator)
    XCTContext.runActivity(named: "Capture normal launcher ContactsReview-" + name) { activity in
      let attachment = XCTAttachment(screenshot: app.screenshot())
      attachment.name = "ContactsReview-" + name
      attachment.lifetime = .keepAlways
      activity.add(attachment)
    }
#endif
  }

  func testCreateFavoriteEditReopenAndDelete() {
    continueAfterFailure = false
    let app = XCUIApplication()
    let name = "Example " + String(UUID().uuidString.prefix(8))
    verifyAccountSettingsNavigation(app)
    app.launch()
    app.buttons["add-person"].tap()
    let field = app.textFields["contact-name"]
    XCTAssertTrue(field.waitForExistence(timeout: 5))
    field.tap()
    field.typeText(String(name))
    app.buttons["save-person"].tap()
    let favorite = app.buttons["toggle-favorite"]
    XCTAssertTrue(favorite.waitForExistence(timeout: 5))
    let readyToFavorite = XCTNSPredicateExpectation(predicate: NSPredicate(format: "hittable == true AND label == %@", "Add to favorites"), object: favorite)
    XCTAssertEqual(XCTWaiter.wait(for: [readyToFavorite], timeout: 5), .completed)
    favorite.tap()
    let savedFavorite = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label == %@", "Remove from favorites"), object: favorite)
    XCTAssertEqual(XCTWaiter.wait(for: [savedFavorite], timeout: 5), .completed, "A single tap must change the actual favorite action")
    app.buttons["edit-person"].tap()
    let org = app.textFields["contact-organization"]
    XCTAssertTrue(org.waitForExistence(timeout: 5))
    captureReview(app, "11-editor-system")
    org.tap()
    org.typeText("Example Desk")
    let job = app.textFields["contact-job-title"]
    for _ in 0..<4 where !job.isHittable { app.swipeUp() }
    XCTAssertTrue(job.isHittable, "Job title is an editable local contact field")
    job.tap()
    job.typeText("Fixture Engineer")
    app.buttons["save-person"].tap()
    XCTAssertTrue(app.staticTexts["Example Desk"].waitForExistence(timeout: 5))
    app.terminate()
    app.launch()
    let row = app.buttons["person-" + name]
    XCTAssertTrue(row.waitForExistence(timeout: 5))
    for _ in 0..<4 where !row.isHittable { app.swipeUp() }
    XCTAssertTrue(row.isHittable)
    captureReview(app, "12-populated-home-system")
    row.tap()
    XCTAssertTrue(app.buttons["edit-person"].waitForExistence(timeout: 5))
    let reopenedFavorite = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label == %@", "Remove from favorites"), object: app.buttons["toggle-favorite"])
    XCTAssertEqual(XCTWaiter.wait(for: [reopenedFavorite], timeout: 5), .completed, "Favorite must survive edit, save, relaunch and reopening")
    captureReview(app, "13-detail-system")
    let title = app.staticTexts["Fixture Engineer"]
    for _ in 0..<4 where !title.isHittable { app.swipeUp() }
    XCTAssertTrue(title.exists, "Saved job title must survive relaunch and appear in contact details")
    XCTContext.runActivity(named: "Share field selection opens a full page without exporting") { _ in
      let share = app.buttons["Share Contact"]
      for _ in 0..<5 where !share.isHittable { app.swipeUp() }
      XCTAssertTrue(share.isHittable)
      share.tap()
      XCTAssertTrue(app.staticTexts["contacts-share-title"].waitForExistence(timeout: 5))
      XCTAssertFalse(app.buttons["edit-person"].isHittable)
      XCTAssertEqual(app.switches["contacts-share-organization"].value as? String, "0")
      captureReview(app, "14-share-system")
      app.switches["contacts-share-organization"].tap()
      XCTAssertEqual(app.switches["contacts-share-organization"].value as? String, "1")
      app.buttons["contacts-share-back"].tap()
      XCTAssertTrue(app.buttons["edit-person"].waitForExistence(timeout: 5))
      for _ in 0..<5 where !share.isHittable { app.swipeUp() }
      share.tap()
      XCTAssertTrue(app.staticTexts["contacts-share-title"].waitForExistence(timeout: 5))
      XCTAssertEqual(app.switches["contacts-share-organization"].value as? String, "0", "The next explicit share starts with no optional fields selected")
      app.buttons["contacts-share-back"].tap()
    }
    let delete = app.buttons["delete-person"]
    if !delete.isHittable { app.swipeUp() }
    delete.tap()
    app.buttons["contacts-confirm-keep"].tap()
    delete.tap()
    app.buttons["contacts-confirm-delete"].tap()
    XCTAssertTrue(app.buttons["add-person"].waitForExistence(timeout: 5))
    XCTAssertFalse(row.exists)

    XCTContext.runActivity(named: "Choose a duplicate contact by its masked phone ending") { _ in
      verifyMaskedPhoneEndingsInDuplicateRows()
    }
  }


  func testSearchFilterReturnPreservesQueryWithoutForcingKeyboard() {
    continueAfterFailure = false
    let app = XCUIApplication()
    let name = "Softness " + String(UUID().uuidString.prefix(6))
    app.launch()
    let add = app.buttons["add-person"]
    XCTAssertTrue(add.waitForExistence(timeout: 5))
    add.tap()
    let nameField = app.textFields["contact-name"]
    XCTAssertTrue(nameField.waitForExistence(timeout: 5))
    nameField.tap(); nameField.typeText(name)
    app.buttons["save-person"].tap()
    let detailBack = app.buttons["Back"]
    XCTAssertTrue(detailBack.waitForExistence(timeout: 5))
    detailBack.tap()
    let search = app.textFields["contact-search"]
    XCTAssertTrue(search.waitForExistence(timeout: 5))
    search.tap()
    XCTAssertTrue(app.keyboards.firstMatch.waitForExistence(timeout: 5))
    search.typeText(name)
    let filters = app.buttons["Filter and sort"]
    XCTAssertTrue(filters.waitForExistence(timeout: 5))
    filters.tap()
    let settingsTitle = app.staticTexts["contacts-settings-title"]
    XCTAssertTrue(settingsTitle.waitForExistence(timeout: 5))
    XCTAssertEqual(settingsTitle.label, "Search Filters")
    app.buttons["contacts-settings-back"].tap()
    XCTAssertTrue(search.waitForExistence(timeout: 5))
    XCTAssertEqual(search.value as? String, name)
    let keyboard = app.keyboards.firstMatch
    XCTAssertTrue(NSPredicate(format: "exists == false").evaluate(with: keyboard))
    let result = app.buttons["person-" + name]
    XCTAssertTrue(result.waitForExistence(timeout: 5))
    result.tap()
    let delete = app.buttons["delete-person"]
    for _ in 0..<5 where !delete.isHittable { app.swipeUp() }
    XCTAssertTrue(delete.isHittable)
    delete.tap()
    app.buttons["contacts-confirm-delete"].tap()
    XCTAssertTrue(search.waitForExistence(timeout: 5))
    XCTAssertFalse(result.exists)
  }

  func testLocalSecondaryEditorAndTrashEntryPoint() {
    continueAfterFailure = false
    let app = XCUIApplication()
    let name = "LogicFixture " + String(UUID().uuidString.prefix(6))
    app.launch()
    app.buttons["add-person"].tap()
    let field = app.textFields["contact-name"]
    XCTAssertTrue(field.waitForExistence(timeout: 5))
    field.tap()
    field.typeText(name)
    let add = app.buttons["Add phone number"]
    for _ in 0..<4 where !add.isHittable { app.swipeUp() }
    XCTAssertTrue(add.isHittable)
    add.tap()
    let secondary = app.textFields["Additional phone"]
    XCTAssertTrue(secondary.waitForExistence(timeout: 5))
    if !secondary.isHittable { app.swipeUp() }
    secondary.tap()
    secondary.typeText("12025550143")
    app.buttons["save-person"].tap()
    XCTAssertTrue(app.staticTexts["12025550143"].waitForExistence(timeout: 5))
    let delete = app.buttons["delete-person"]
    for _ in 0..<4 where !delete.isHittable { app.swipeUp() }
    XCTAssertTrue(delete.isHittable)
    delete.tap()
    app.buttons["contacts-confirm-delete"].tap()
    XCTAssertTrue(app.buttons["add-person"].waitForExistence(timeout: 5))
    app.buttons["Fix & Manage"].tap()
    let recentlyDeleted = app.buttons.containing(.staticText, identifier: "Recently Deleted").firstMatch
    XCTAssertTrue(recentlyDeleted.waitForExistence(timeout: 5))
    recentlyDeleted.tap()
    let restore = app.buttons["Restore " + name]
    for _ in 0..<4 where !restore.isHittable { app.swipeUp() }
    XCTAssertTrue(restore.isHittable)
    restore.tap()
    XCTAssertFalse(restore.exists)
    app.buttons["Contacts"].tap()
    XCTAssertTrue(app.buttons["person-" + name].waitForExistence(timeout: 5))
  }

  private func verifyAccountSettingsNavigation(_ app: XCUIApplication) {
    app.launch()
    let avatar = app.buttons["account-avatar"]
    XCTAssertTrue(avatar.waitForExistence(timeout: 5))
    captureReview(app, "00-home-default")
    avatar.tap()
    let heading = app.staticTexts["contacts-settings-title"]
    let back = app.buttons["contacts-settings-back"]
    XCTAssertTrue(heading.waitForExistence(timeout: 5))
    XCTAssertEqual(heading.label, "Account & Settings")
    XCTAssertFalse(app.buttons["add-person"].exists, "Account must replace the Home screen")
    captureReview(app, "01-account-default")
    func open(_ identifier: String, title: String) {
      let row = app.buttons[identifier]
      for _ in 0..<5 where !row.isHittable { app.swipeUp() }
      for _ in 0..<5 where !row.isHittable { app.swipeDown() }
      XCTAssertTrue(row.isHittable, "Cannot reach " + identifier)
      row.tap()
      XCTAssertTrue(heading.waitForExistence(timeout: 5))
      XCTAssertEqual(heading.label, title)
    }
    func returnToAccount() {
      XCTAssertTrue(back.isHittable)
      back.tap()
      XCTAssertEqual(heading.label, "Account & Settings")
    }
    open("contacts-account-general", title: "Contacts General Settings")
    XCTAssertTrue(app.buttons["contacts-default-all"].exists)
    captureReview(app, "02-general-default")
    returnToAccount()
    open("contacts-account-sources", title: "Contact Sources & Access")
    XCTAssertTrue(app.buttons["contacts-sources-connect"].exists, "No permission request in the synthetic journey")
    captureReview(app, "03-sources-default")
    returnToAccount()
    open("contacts-account-appearance", title: "Appearance & Accessibility")
    app.buttons["contacts-theme-light"].tap()
    XCTAssertTrue(app.buttons["contacts-theme-light"].label.contains("Selected"))
    captureReview(app, "04-appearance-light")
    returnToAccount()
    captureReview(app, "05-account-light")
    back.tap()
    XCTAssertTrue(avatar.waitForExistence(timeout: 5))
    captureReview(app, "06-home-light")
    avatar.tap()
    open("contacts-account-appearance", title: "Appearance & Accessibility")
    app.buttons["contacts-theme-dark"].tap()
    XCTAssertTrue(app.buttons["contacts-theme-dark"].label.contains("Selected"))
    captureReview(app, "07-appearance-dark")
    returnToAccount()
    captureReview(app, "08-account-dark")
    back.tap()
    XCTAssertTrue(avatar.waitForExistence(timeout: 5))
    captureReview(app, "09-home-dark")
    avatar.tap()
    open("contacts-account-appearance", title: "Appearance & Accessibility")
    XCTAssertTrue(app.buttons["contacts-theme-dark"].label.contains("Selected"))
    app.buttons["contacts-theme-system"].tap()
    returnToAccount()
    open("contacts-account-card-setup", title: "Choose My Card")
    XCTAssertTrue(app.buttons["contacts-card-create"].exists)
    returnToAccount()
    back.tap()
    XCTAssertTrue(app.buttons["add-person"].waitForExistence(timeout: 5))
    XCTContext.runActivity(named: "Create and rename a real local label through full-screen forms") { _ in
      let groupName = "Fixture " + String(UUID().uuidString.prefix(6))
      let renamed = groupName + " Revised"
      app.buttons["Groups"].tap()
      let create = app.buttons["Create label"]
      XCTAssertTrue(create.waitForExistence(timeout: 5))
      create.tap()
      XCTAssertEqual(heading.label, "Create New Label")
      XCTAssertFalse(app.alerts.firstMatch.exists)
      let field = app.textFields["contacts-label-form-name"]
      let save = app.buttons["contacts-label-form-save"]
      XCTAssertTrue(field.waitForExistence(timeout: 5))
      XCTAssertFalse(save.isEnabled)
      field.tap(); field.typeText(groupName)
      XCTAssertTrue(save.isEnabled)
      save.tap()
      XCTAssertTrue(create.waitForExistence(timeout: 5))
      captureReview(app, "10-groups-system")
      let manage = app.buttons["contacts-groups-manage-labels"]
      for _ in 0..<5 where !manage.isHittable { app.swipeUp() }
      XCTAssertTrue(manage.isHittable)
      manage.tap()
      XCTAssertEqual(heading.label, "Manage Labels")
      let created = app.buttons["contacts-label-" + groupName]
      XCTAssertTrue(created.waitForExistence(timeout: 5))
      created.tap()
      app.buttons["contacts-label-rename"].tap()
      XCTAssertEqual(heading.label, "Rename Label")
      XCTAssertFalse(app.alerts.firstMatch.exists)
      XCTAssertEqual(field.value as? String, groupName)
      field.tap(); field.typeText(" Revised")
      save.tap()
      XCTAssertEqual(heading.label, renamed)
      app.buttons["contacts-label-remove"].tap()
      XCTAssertTrue(app.buttons["contacts-label-remove-cancel"].waitForExistence(timeout: 5))
      app.buttons["contacts-label-remove-cancel"].tap()
      XCTAssertEqual(heading.label, renamed)
      app.buttons["contacts-label-remove"].tap()
      app.buttons["contacts-label-remove-confirm"].tap()
      XCTAssertEqual(heading.label, "Manage Labels")
      XCTAssertFalse(app.buttons["contacts-label-" + renamed].exists)
    }
    app.terminate()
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

    func reveal(_ element: XCUIElement, _ description: String) -> Bool {
      for offset in 0..<8 {
        if element.exists && element.isHittable { return true }
        if offset < 4 { app.swipeUp() } else { app.swipeDown() }
      }
      if element.exists && element.isHittable { return true }
      XCTFail("Cannot reach \(description) at requested Dynamic Type size")
      return false
    }

    typealias Viewport = (kind: String, element: XCUIElement)

    func containingViewport(_ cue: String?) -> Viewport? {
      // A container is evidence only if its own button descendants include this
      // fixture row and cue; an arbitrary first window is not a list viewport.
      let kinds = [("collection", app.collectionViews), ("table", app.tables),
                   ("scroll view", app.scrollViews)]
      for (kind, query) in kinds {
        let containers = query.containing(.button, identifier: "person-" + name)
          .allElementsBoundByIndex.filter { container in
            let named = container.buttons.matching(identifier: "person-" + name)
            if let cue {
              return named.matching(NSPredicate(format: "label CONTAINS %@", cue)).count == 1
            }
            return named.count == 1
          }
        if containers.count == 1 { return (kind, containers[0]) }
        if containers.count > 1 {
          XCTContext.runActivity(named: "Ambiguous \(kind) viewport for fixture: \(containers.count)") { _ in }
          return nil
        }
      }
      return nil
    }

    func reportGeometry(_ row: XCUIElement, _ viewport: Viewport?, _ phase: String,
                        screenshot: Bool = false) {
      let exists = row.exists
      let hittable = exists && row.isHittable
      let rowFrame = exists ? String(describing: row.frame) : "missing"
      let listFrame = viewport.map { "\($0.kind) \($0.element.frame)" } ?? "not proven"
      let windows = app.windows.allElementsBoundByIndex.map { String(describing: $0.frame) }
      var message = "Contact geometry [\(phase)]: row=\(rowFrame), hittable=\(hittable), "
        + "viewport=\(listFrame), app=\(app.frame), windows=\(windows)"
      if viewport == nil {
        let candidates = [("collection", app.collectionViews), ("table", app.tables),
                          ("scroll view", app.scrollViews)].flatMap { kind, query in
          query.allElementsBoundByIndex.map { "\(kind) \($0.frame)" }
        }
        message += ", unverified scroll frames=\(candidates)"
      }
      XCTContext.runActivity(named: message) { activity in
        if screenshot && hittable {
          let attachment = XCTAttachment(screenshot: row.screenshot())
          attachment.name = "Synthetic row geometry at \(phase)"
          attachment.lifetime = .keepAlways
          activity.add(attachment)
        }
      }
    }

    func dragTowardRow(_ frame: CGRect, in viewport: Viewport, visible: CGRect,
                       upward: Bool, overflow: CGFloat, phase: String) -> Bool {
      let travelBounds = visible.insetBy(dx: 16, dy: 24)
      guard !travelBounds.isNull, !travelBounds.isEmpty else { return false }

      // Start in the exposed part of the row when possible, not over fixed
      // chrome at the center of a tall-list viewport.
      let exposed = frame.intersection(travelBounds)
      let y = exposed.isNull || exposed.isEmpty
        ? travelBounds.minY + travelBounds.height * (upward ? 0.75 : 0.25)
        : exposed.midY
      let x = exposed.isNull || exposed.isEmpty ? travelBounds.midX : exposed.midX
      let room = upward ? y - travelBounds.minY : travelBounds.maxY - y
      let clearance = max(0, visible.height - frame.height)
      let requested = max(overflow + min(8, clearance / 2), 18)
      let distance = min(requested, overflow + clearance, room, visible.height * 0.45)
      guard distance >= 12 else { return false }

      let endY = upward ? y - distance : y + distance
      let reference = viewport.element.frame
      let origin = viewport.element.coordinate(withNormalizedOffset: CGVector(dx: 0, dy: 0))
      let start = origin.withOffset(CGVector(dx: x - reference.minX, dy: y - reference.minY))
      let end = origin.withOffset(CGVector(dx: x - reference.minX, dy: endY - reference.minY))
      XCTContext.runActivity(
        named: "Measured drag [\(phase)]: overflow=\(overflow), distance=\(distance), y=\(y)->\(endY)"
      ) { _ in
        start.press(forDuration: 0.05, thenDragTo: end, withVelocity: .slow,
                    thenHoldForDuration: 0.25)
      }
      return true
    }

    func revealListRow(_ cue: String?, phase: String) -> CGFloat? {
      let row = cue.map(maskedRow) ?? rows.firstMatch
      var reason = "row was not hittable"
      var previousOverflow: CGFloat?
      var noProgress = 0
      for offset in 0...8 {
        let viewport = containingViewport(cue)
        reportGeometry(row, viewport, phase + " sample \(offset)")
        if row.exists, let viewport {
          let frame = row.frame
          let visible = viewport.element.frame.intersection(app.frame)
          guard !frame.isEmpty, !visible.isNull, !visible.isEmpty else {
            reason = "invalid row or viewport geometry"
            break
          }
          let tolerance = visible.insetBy(dx: -1, dy: -1)
          if tolerance.contains(frame) {
            guard row.isHittable else {
              reason = "contained row was not hittable"
              break
            }
            reportGeometry(row, viewport, phase + " reachable")
            return frame.height
          }
          reason = "row falls outside the verified scroll viewport"
          // Vertical scrolling cannot remedy a horizontal or oversized overflow.
          if frame.minX < tolerance.minX || frame.maxX > tolerance.maxX
            || frame.height > tolerance.height || offset == 8 { break }

          let below = frame.maxY - visible.maxY
          let above = visible.minY - frame.minY
          let overflow = max(below, above)
          if let previousOverflow, overflow >= previousOverflow - 1 {
            noProgress += 1
          } else {
            noProgress = 0
          }
          if noProgress >= 2 {
            reason = "two measured drags did not reduce vertical overflow"
            break
          }
          previousOverflow = overflow
          guard dragTowardRow(frame, in: viewport, visible: visible, upward: below > above,
                              overflow: overflow, phase: phase) else {
            reason = "no safe bounded drag can expose the row"
            break
          }
        } else if row.exists && row.isHittable {
          reason = "no unique scroll container contains the fixture row"
          break
        } else if offset < 8 {
          // Discovery only: continue in one direction before reversing once.
          // Never use these large swipes when the target geometry is available.
          let scroller = viewport?.element ?? app
          if offset < 4 { scroller.swipeUp(velocity: .slow) }
          else { scroller.swipeDown(velocity: .slow) }
        }
      }
      reportGeometry(row, containingViewport(cue), phase + " failed", screenshot: true)
      XCTFail("Cannot safely reach \(phase) at requested Dynamic Type size: \(reason)")
      return nil
    }

    func removeSelected(_ number: String, cancelFirst: Bool = false) {
      let delete = app.buttons["delete-person"]
      guard reveal(delete, "Delete contact") else { return }
      delete.tap()
      if cancelFirst {
        app.buttons["contacts-confirm-keep"].tap()
        guard reveal(app.staticTexts[number], "same contact detail after cancel"),
              reveal(delete, "Delete contact after cancel") else { return }
        delete.tap()
      }
      app.buttons["contacts-confirm-delete"].tap()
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
      guard let height = revealListRow(cue, phase: "standard \(cue)") else { return }
      standardHeights[cue] = height
    }

    app.terminate()
    launch(.accessibilityExtraExtraExtraLarge)
    XCTAssertTrue(app.buttons["add-person"].waitForExistence(timeout: 5))
    app.buttons["account-avatar"].tap()
    XCTAssertTrue(app.staticTexts["contacts-settings-title"].waitForExistence(timeout: 5))
    XCTAssertEqual(app.staticTexts["contacts-settings-title"].label, "Account & Settings")
    captureReview(app, "15-account-largest")
    app.buttons["contacts-settings-back"].tap()
    XCTAssertTrue(app.buttons["add-person"].waitForExistence(timeout: 5))
    for cue in [firstCue, secondCue] {
      let row = maskedRow(cue)
      guard let largerHeight = revealListRow(cue, phase: "largest \(cue)") else { return }
      let standardHeight = standardHeights[cue] ?? 0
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
      if cue == firstCue { captureReview(app, "16-home-largest") }
    }

    let target = maskedRow(secondCue)
    guard revealListRow(secondCue, phase: "select \(secondCue)") != nil else { return }
    XCTAssertTrue(target.isHittable)
    target.tap()
    guard reveal(app.staticTexts[secondNumber], "second contact detail") else { return }
    XCTAssertFalse(app.staticTexts[firstNumber].exists)
    captureReview(app, "17-detail-largest")
    removeSelected(secondNumber, cancelFirst: true)

    let survivor = rows.firstMatch
    guard revealListRow(nil, phase: "remaining contact") != nil else { return }
    XCTAssertTrue(survivor.isHittable)
    XCTAssertEqual(rows.count, 1)
    XCTAssertFalse(maskedRow(firstCue).exists)
    XCTAssertFalse(maskedRow(secondCue).exists)
    survivor.tap()
    guard reveal(app.staticTexts[firstNumber], "first contact detail") else { return }
    XCTAssertFalse(app.staticTexts[secondNumber].exists)
    removeSelected(firstNumber)
  }
}
