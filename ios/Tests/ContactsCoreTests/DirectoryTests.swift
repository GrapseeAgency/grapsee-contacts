import XCTest

@testable import ContactsCore

final class DirectoryTests: XCTestCase {
  let one = Person(
    name: "  Élodie  Ray  ", organization: "Paper Lab", phone: "+1 (202) 555-0142",
    email: "editor+one@example.invalid", note: "Synthetic test only.")
  let two = Person(name: "তারা", organization: "Archive", favorite: true)
  func testCreateEditRemoveAndDuplicateName() throws {
    var list = try Directory.put([], one)
    XCTAssertEqual(list.first?.name, "Élodie  Ray")
    var c = one
    c.name = "Rowan"
    list = try Directory.put(list, c)
    XCTAssertEqual(list.count, 1)
    c.id = UUID()
    list = try Directory.put(list, c)
    XCTAssertEqual(list.count, 2)
    list.removeAll { $0.id == one.id }
    XCTAssertEqual(list.first?.id, c.id)
  }
  func testFoldingDigitsOrganizationAndBengali() {
    let all = [one, two]
    for q in ["ELODIE", "paper LAB", "+1 202", "editor+"] {
      XCTAssertEqual(Directory.visible(all, q), [one])
    }
    XCTAssertEqual(Directory.visible(all, "তারা"), [two])
    XCTAssertTrue(Directory.visible(all, "Synthetic test only").isEmpty)
  }
  func testFindsPhoneAcrossDecimalDigitScripts() {
    let localized = Person(name: two.name, phone: "+১ (২০২) ৫৫৫-০১৪২", favorite: true)
    let all = [one, localized]
    for query in ["5550142", "৫৫৫০১৪২", "٥٥٥٠١٤٢", "５５５０１４２", "𐒥𐒥𐒥𐒠𐒡𐒤𐒢", "+১\u{202f}(২০২)"] {
      XCTAssertEqual(Directory.visible(all, query), [one, localized], query)
      XCTAssertEqual(Directory.visible(all, query, true), [localized], query)
    }
  }
  func testDoesNotTreatNonPhoneQueriesAsDigitSearch() {
    for query in ["desk ০১৪২", "০১", "₀₁₄₂", "০১৪২#", "০১৪৩"] {
      XCTAssertTrue(Directory.visible([one], query).isEmpty, query)
    }
  }
  func testLocalizedSearchPreservesStoredPhoneAndHandoffPolicy() throws {
    let raw = "+১ (২০২) ৫৫৫-০১৪২"
    let s = temp()
    defer { try? FileManager.default.removeItem(at: s.url.deletingLastPathComponent()) }
    try s.write(Directory.put([], Person(name: two.name, phone: raw)))
    let reopened = try s.read()
    XCTAssertEqual(reopened.first?.phone, raw)
    XCTAssertEqual(Directory.visible(reopened, "2025550142"), reopened)
    XCTAssertNil(reopened.first?.dialDigits)
    XCTAssertEqual(one.dialDigits, "+12025550142")
  }
  func testListOnlyReturnsDistinctMaskedSuffixesForCollidingRows() {
    let first = Person(name: "তারা", organization: "Paper Lab", phone: "+1 (202) 555-0142")
    let second = Person(name: "তারা", organization: "Paper Lab", phone: "+১ (২০২) ৫৫৫-০১৪৩")
    let ordinary = Person(name: "তারা", organization: "Example Desk", phone: second.phone)
    XCTAssertEqual(Directory.listCaption(first), "Paper Lab")
    XCTAssertEqual(
      Directory.listPhoneSuffixes([first, second, ordinary]),
      [first.id: "0142", second.id: "0143"])
    XCTAssertNil(second.dialDigits)
  }
  func testListKeepsHintsOffDistinguishableOrFilteredRows() {
    let first = Person(name: "তারা", organization: "Paper Lab", phone: "+1 (202) 555-0142")
    let second = Person(name: "তারা", organization: "Paper Lab", phone: "+১ (২০২) ৫৫৫-০১৪৩")
    for alreadyDistinct in [
      Person(name: "রিমা", organization: "Paper Lab", phone: second.phone),
      Person(name: "তারা", organization: "Example Desk", phone: second.phone),
      Person(name: "তারা", organization: "Paper Lab", phone: second.phone, favorite: true),
    ] {
      XCTAssertTrue(Directory.listPhoneSuffixes([first, alreadyDistinct]).isEmpty)
    }
    XCTAssertTrue(Directory.listPhoneSuffixes(Directory.visible([first, second], "5550143")).isEmpty)
  }
  func testListWithholdsAllHintsWhenSuffixesAreNotSafeOrDistinct() {
    let first = Person(name: "তারা", organization: "Paper Lab", phone: "+1 (202) 555-0142")
    let second = Person(name: "তারা", organization: "Paper Lab", phone: "+১ (২০২) ৫৫৫-০১৪৩")
    for unsuitable in [
      "+১ ২০২ ৫৫৫-০১৪২", "", "0143", "100143", "2025550143 ext 7",
      "*2025550143#", "202+5550143", "1234567890123456",
      "2025550142 (77)", "2025550142 77", "2025550142 7777",
      "+1 (202 555-0143", "+1 202) 555-0143", "202-555-(0143)",
    ] {
      let third = Person(name: "তারা", organization: "Paper Lab", phone: unsuitable)
      XCTAssertTrue(Directory.listPhoneSuffixes([first, second, third]).isEmpty, unsuitable)
    }
  }
  func testPreservesBanglaVowelSigns() { XCTAssertTrue(Directory.visible([two], "তর").isEmpty) }
  func testFavorites() {
    XCTAssertEqual(Directory.visible([one, two], "", true), [two])
    XCTAssertTrue(Directory.visible([one, two], "lab", true).isEmpty)
  }
  func testValidation() {
    var c = one
    c.name = " "
    XCTAssertThrowsError(try Directory.put([], c))
    c = one
    c.note = String(repeating: "x", count: 2001)
    XCTAssertFalse(c.valid)
  }
  func testSafeActions() {
    XCTAssertEqual(one.dialDigits, "+12025550142")
    XCTAssertEqual(one.mailAddress, one.email)
    for bad in ["*123#", "123;456", "12", "tel:123", "123+456"] {
      var c = one
      c.phone = bad
      XCTAssertNil(c.dialDigits)
    }
    for bad in ["foo@example.invalid?subject=x", "a@example.invalid\nBcc:x@y.test"] {
      var c = one
      c.email = bad
      XCTAssertNil(c.mailAddress)
    }
  }
  func temp() -> BookFile {
    BookFile(
      url: FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        .appendingPathComponent("contacts.json"))
  }
  func testRestartEditAndDelete() throws {
    let s = temp()
    defer { try? FileManager.default.removeItem(at: s.url.deletingLastPathComponent()) }
    XCTAssertEqual(try s.read(), [])
    try s.write([one.trimmed, two])
    XCTAssertEqual(try BookFile(url: s.url).read(), [one.trimmed, two])
    try s.write([])
    XCTAssertEqual(try s.read(), [])
  }
  func testUnsupportedVersionCorruptionAndDuplicateIDsDoNotOpen() throws {
    let s = temp()
    defer { try? FileManager.default.removeItem(at: s.url.deletingLastPathComponent()) }
    try s.write([])
    for data in [
      Data("not json".utf8), Data(#"{"version":2,"contacts":[]}"#.utf8),
      try JSONEncoder().encode(BookFile.Document(version: 1, contacts: [two, two])),
    ] {
      try data.write(to: s.url)
      XCTAssertThrowsError(try s.read())
      XCTAssertEqual(try Data(contentsOf: s.url), data)
    }
  }
  func testLocalMergeRequiresSharedContactDetail() {
    let first = Person(name: "Synthetic Same", phone: "12025550142", note: "One")
    let unrelated = Person(name: "Synthetic Same", phone: "12025550143")
    XCTAssertNil(LocalMaintenance.merge([first, unrelated]))
    var matching = Person(name: first.name, phone: first.phone, email: "example@example.invalid")
    matching.labels = ["Example"]
    let merged = LocalMaintenance.merge([first, matching])
    XCTAssertEqual(merged?.phone, first.phone)
    XCTAssertEqual(merged?.email, matching.email)
    XCTAssertEqual(merged?.note, first.note)
    XCTAssertEqual(merged?.labels, matching.labels)
  }

}
