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


  func testSecondaryFieldsSearchScopeAndExactStorage() throws {
    var person = Person(name: "Synthetic", organization: "Paper Lab", note: "Private note")
    person.alternatePhones = ["+১ ২০২ ৫৫৫০১৪২", ""]
    person.alternateEmails = ["second@example.invalid"]
    person.labels = ["Friends"]
    let rows = try Directory.put([], person)
    XCTAssertEqual(rows[0].numbers, ["+১ ২০২ ৫৫৫০১৪২"])
    XCTAssertEqual(Directory.visible(rows, "5550142"), rows)
    XCTAssertEqual(Directory.visible(rows, "second@"), rows)
    XCTAssertEqual(Directory.visible(rows, "friends"), rows)
    XCTAssertTrue(Directory.visible(rows, "private note").isEmpty)
    XCTAssertTrue(Directory.matches([rows[0].note], query: "private note"))
    XCTAssertTrue(rows[0].callableNumbers.isEmpty)
    XCTAssertEqual(try PortableContacts.decodeJSON(PortableContacts.encodeJSON(rows)), rows)
  }
  func testMergePreservesAlternatesAndRequiresSharedNormalizedIdentity() {
    var a = Person(name: "Same", phone: "+1 (202) 555-0142", note: "A", favorite: true)
    var b = Person(name: "Same", phone: "+12025550142", email: "second@example.invalid", note: "B")
    a.labels = ["One"]; b.labels = ["Two"]
    b.alternatePhones = ["12025550143"]
    let merged = LocalMaintenance.merge([a, b])
    XCTAssertEqual(merged?.numbers, ["+1 (202) 555-0142", "+12025550142", "12025550143"])
    XCTAssertEqual(merged?.addresses, ["second@example.invalid"])
    XCTAssertEqual(merged?.note, "A\nB")
    XCTAssertEqual(merged?.labels, ["One", "Two"])
    XCTAssertEqual(merged?.favorite, true)
    b.organization = "B"; a.organization = "A"
    XCTAssertNil(LocalMaintenance.merge([a,b]))
  }
  func testDocumentValidationAndRecoverableMergeProvenance() throws {
    let file = temp()
    defer { try? FileManager.default.removeItem(at: file.url.deletingLastPathComponent()) }
    let donor = Person(name: "Synthetic donor")
    let retained = Person(name: "Synthetic retained")
    let tombstone = DeletedPerson(person: donor, deletedAt: Date(timeIntervalSince1970: 1), mergedInto: retained.id)
    let snapshot = LocalBackup(date: Date(timeIntervalSince1970: 1), contacts: [retained])
    let document = BookFile.Document(version: 1, contacts: [retained], trash: [tombstone], backups: [snapshot], labels: ["Friends"])
    try file.writeDocument(document)
    XCTAssertEqual(try file.readDocument().trash?.first?.mergedInto, retained.id)
    XCTAssertEqual(try file.readDocument().trash?.first?.daysLeft, 0)
    let original = try Data(contentsOf: file.url)
    var malformed = document; malformed.contacts = [retained, donor]
    XCTAssertThrowsError(try file.writeDocument(malformed))
    XCTAssertEqual(try Data(contentsOf: file.url), original)
    malformed = document; malformed.backups = [snapshot, snapshot]
    XCTAssertThrowsError(try file.writeDocument(malformed))
    XCTAssertEqual(try Data(contentsOf: file.url), original)
  }
  func testPortableRejectsUnknownAndDuplicateRecords() throws {
    let row = Person(name: "Synthetic")
    XCTAssertThrowsError(try PortableContacts.encodeJSON([row,row]))
    XCTAssertThrowsError(try PortableContacts.decodeJSON(JSONEncoder().encode([row,row])))
    let bytes = try PortableContacts.encodeJSON([row])
    var array = try XCTUnwrap(JSONSerialization.jsonObject(with: bytes) as? [[String: Any]])
    array[0]["unknownPrivateField"] = "must not disappear"
    XCTAssertThrowsError(try PortableContacts.decodeJSON(JSONSerialization.data(withJSONObject: array)))
  }

  func testLegacyV1AndCompleteLocalProfileRoundTrip() throws {
    let file = temp()
    defer { try? FileManager.default.removeItem(at: file.url.deletingLastPathComponent()) }
    let legacy = Person(name: "Legacy fixture", phone: "12025550142")
    let original = try JSONEncoder().encode(BookFile.Document(version: 1, contacts: [legacy]))
    XCTAssertFalse(String(decoding: original, as: UTF8.self).contains("\"birthday\""))
    try file.write([legacy])
    XCTAssertEqual(try file.read().first, legacy)
    var profile = legacy
    profile.title = "  Fixture Engineer  "
    profile.department = "Studio"
    profile.birthday = "October 14"
    profile.website = "example.invalid/profile"
    profile.address = "Synthetic Office, Test City"
    let saved = try XCTUnwrap(Directory.put([legacy], profile).first)
    XCTAssertEqual(saved.title, "Fixture Engineer")
    XCTAssertEqual(saved.workContext, ["Fixture Engineer", "Studio"])
    XCTAssertEqual(Directory.visible([saved], "Fixture Engineer"), [saved])
    XCTAssertEqual(Directory.visible([saved], "October 14"), [saved])
    XCTAssertEqual(try PortableContacts.decodeJSON(PortableContacts.encodeJSON([saved])), [saved])
    let deleted = DeletedPerson(person: saved, deletedAt: Date())
    let snapshot = LocalBackup(date: Date(), contacts: [saved])
    try file.writeDocument(.init(version: 1, contacts: [], trash: [deleted], backups: [snapshot]))
    let reopened = try file.readDocument()
    XCTAssertEqual(reopened.trash?.first?.person, saved)
    XCTAssertEqual(reopened.backups?.first?.contacts, [saved])
  }

  func testProfileMetadataBoundsAndMergeConflicts() throws {
    let first = Person(name: "Same fixture", phone: "12025550142")
    var second = Person(name: first.name, phone: first.phone)
    second.title = "Engineer"; second.department = "Studio"; second.birthday = "October 14"
    second.website = "example.invalid"; second.address = "Synthetic office"
    let merged = try XCTUnwrap(LocalMaintenance.merge([first, second]))
    XCTAssertEqual(merged.title, second.title)
    XCTAssertEqual(merged.department, second.department)
    XCTAssertEqual(merged.birthday, second.birthday)
    XCTAssertEqual(merged.website, second.website)
    XCTAssertEqual(merged.address, second.address)
    let fields: [WritableKeyPath<Person, String?>] = [\.title, \.department, \.birthday, \.website, \.address]
    for key in fields {
      var conflicting = first; conflicting[keyPath: key] = "Different"
      XCTAssertNil(LocalMaintenance.merge([conflicting, second]))
      var tooLong = first; tooLong[keyPath: key] = String(repeating: "x", count: 501)
      XCTAssertFalse(tooLong.valid)
      var nul = first; nul[keyPath: key] = "Invalid\0value"
      XCTAssertFalse(nul.valid)
    }
  }
}
