import Foundation

struct Person: Identifiable, Codable, Hashable {
  var id = UUID()
  var name = "", organization = "", phone = "", email = "", note = ""
  var favorite = false
  var alternatePhones: [String]?
  var alternateEmails: [String]?
  var labels: [String]?
  var numbers: [String] { ([phone] + (alternatePhones ?? [])).filter { !$0.isEmpty } }
  var addresses: [String] { ([email] + (alternateEmails ?? [])).filter { !$0.isEmpty } }

  var trimmed: Person {
    var c = self
    c.name = name.cleaned
    c.organization = organization.cleaned
    c.phone = phone.cleaned
    c.email = email.cleaned
    c.note = note.cleaned
    return c
  }
  var valid: Bool {
    !name.cleaned.isEmpty && name.utf16.count <= 120 && organization.utf16.count <= 160
      && phone.utf16.count <= 80 && email.utf16.count <= 254 && note.utf16.count <= 2000
      && (alternatePhones ?? []).count <= 50 && (alternatePhones ?? []).allSatisfy { !$0.cleaned.isEmpty && $0.utf16.count <= 80 }
      && (alternateEmails ?? []).count <= 50 && (alternateEmails ?? []).allSatisfy { !$0.cleaned.isEmpty && $0.utf16.count <= 254 }
      && (labels ?? []).count <= 100 && (labels ?? []).allSatisfy { !$0.cleaned.isEmpty && $0.utf16.count <= 80 }
  }
  var dialDigits: String? {
    let text = phone.cleaned
    guard text.range(of: #"^\+?[0-9 ()-]+$"#, options: .regularExpression) != nil else {
      return nil
    }
    let digits = text.filter { "0123456789".contains($0) }
    return (3...15).contains(digits.count) ? (text.hasPrefix("+") ? "+" : "") + digits : nil
  }
  var mailAddress: String? {
    let text = email.cleaned
    return text.range(
      of: #"^[A-Za-z0-9._+%-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,63}$"#, options: .regularExpression)
      != nil ? text : nil
  }
  var initials: String {
    name.split(whereSeparator: \.isWhitespace).prefix(2).compactMap(\.first).map {
      String($0).uppercased()
    }.joined()
  }
}
extension String {
  var cleaned: String { trimmingCharacters(in: .whitespacesAndNewlines) }
  var folded: String {
    var latin = false
    var out = String.UnicodeScalarView()
    for scalar in decomposedStringWithCanonicalMapping.unicodeScalars {
      let mark = CharacterSet.nonBaseCharacters.contains(scalar)
      if !mark {
        let n = scalar.value
        latin =
          (65...90).contains(n) || (97...122).contains(n) || (192...591).contains(n)
          || (7680...7935).contains(n)
      }
      if !mark || !latin { out.append(scalar) }
    }
    return String(out).precomposedStringWithCanonicalMapping.lowercased()
  }
}
enum BookError: Error { case invalid, unreadable }
enum Directory {
  // Search only: decimal digits from any script share a comparison key.
  // Stored numbers and dial handoff validation still use the original text.
  private static func phoneDigits(_ text: String) -> String {
    var digits = ""
    for scalar in text.unicodeScalars where scalar.properties.numericType == .decimal {
      if let value = scalar.properties.numericValue {
        digits += String(Int(value))
      }
    }
    return digits
  }
  private static func phoneQueryDigits(_ query: String) -> String? {
    guard query.unicodeScalars.allSatisfy({ scalar in
      scalar.properties.numericType == .decimal
        || scalar.properties.generalCategory == .spaceSeparator
        || scalar == "+" || scalar == "(" || scalar == ")" || scalar == "-"
    }) else { return nil }
    let digits = phoneDigits(query)
    return digits.count >= 3 ? digits : nil
  }
  static func listCaption(_ person: Person) -> String {
    [person.organization, person.email, person.phone].first { !$0.isEmpty } ?? "Contact"
  }
  private struct ListIdentity: Hashable {
    let name: String
    let caption: String
    let favorite: Bool
  }
  // Only collisions in the visible list can show a hint, and no full number is returned.
  static func listPhoneSuffixes(_ visible: [Person]) -> [UUID: String] {
    let groups = Dictionary(grouping: visible) {
      ListIdentity(name: $0.name, caption: listCaption($0), favorite: $0.favorite)
    }
    var result: [UUID: String] = [:]
    for group in groups.values where group.count > 1 {
      let suffixes = group.compactMap { person in
        listPhoneSuffix(person.phone).map { (id: person.id, suffix: $0) }
      }
      guard suffixes.count == group.count, Set(suffixes.map { $0.suffix }).count == group.count else {
        continue
      }
      for (id, suffix) in suffixes { result[id] = suffix }
    }
    return result
  }
  // A numeric annotation such as "(77)" must not be mistaken for the phone ending.
  private static let listNumberPattern =
    #"\A\+?(?:(?:\p{Nd}{1,3}[\p{Zs}-]+)?\(\p{Nd}{1,5}\)[\p{Zs}-]*)?(?:\p{Nd}{1,5}[\p{Zs}-]+)*\p{Nd}{4,15}\z"#
  private static func listPhoneSuffix(_ phone: String) -> String? {
    let number = phone.cleaned
    guard number.range(of: listNumberPattern, options: .regularExpression) != nil else {
      return nil
    }
    let digits = phoneDigits(number)
    return (7...15).contains(digits.count) ? String(digits.suffix(4)) : nil
  }
  static func visible(_ all: [Person], _ query: String, _ stars: Bool = false) -> [Person] {
    let q = query.cleaned.folded
    let digits = phoneQueryDigits(q)
    return all.filter { c in
      (!stars || c.favorite)
        && (q.isEmpty
          || ([c.name, c.organization, c.note] + c.addresses + c.numbers + (c.labels ?? [])).contains { $0.folded.contains(q) }
          || (digits.map { needle in c.numbers.contains { phoneDigits($0).contains(needle) } } ?? false))
    }
    .sorted { a, b in
      a.name.folded == b.name.folded
        ? a.id.uuidString < b.id.uuidString : a.name.folded < b.name.folded
    }
  }
  static func put(_ all: [Person], _ draft: Person) throws -> [Person] {
    let c = draft.trimmed
    guard c.valid else { throw BookError.invalid }
    return all.filter { $0.id != c.id } + [c]
  }
}
struct DeletedPerson: Codable, Identifiable, Hashable {
  let person: Person
  let deletedAt: Date
  var id: UUID { person.id }
  var daysLeft: Int { max(0, Int(ceil((deletedAt.addingTimeInterval(30 * 86400).timeIntervalSinceNow) / 86400))) }
}
struct LocalBackup: Codable, Identifiable {
  var id = UUID()
  let date: Date
  let contacts: [Person]
}
enum LocalMaintenance {
  static func duplicateGroups(_ rows: [Person]) -> [[Person]] {
    Dictionary(grouping: rows, by: { $0.name.cleaned.folded }).values.filter { $0.count > 1 }
      .map { $0.sorted { $0.id.uuidString < $1.id.uuidString } }.sorted { $0[0].id.uuidString < $1[0].id.uuidString }
  }
  static func merge(_ rows: [Person]) -> Person? {
    guard var winner = rows.first, rows.count > 1,
          rows.allSatisfy({ $0.name == winner.name && ($0.organization.isEmpty || winner.organization.isEmpty || $0.organization == winner.organization) }) else { return nil }
    let organizations = Set(rows.map(\.organization).filter { !$0.isEmpty })
    guard organizations.count <= 1 else { return nil }
    // An identical name can belong to different people. Demand a contact detail
    // present in every record before exposing a merge action.
    func identity(_ row: Person) -> Set<String> {
      Set(row.numbers.filter { Person(phone: $0).dialDigits != nil }.map { "phone:" + $0 }
        + row.addresses.filter { Person(email: $0).mailAddress != nil }.map { "email:" + $0 })
    }
    let common = rows.dropFirst().reduce(identity(winner)) { $0.intersection(identity($1)) }
    guard !common.isEmpty else { return nil }
    func unique(_ values: [String]) -> [String] {
      var seen = Set<String>()
      return values.filter { seen.insert($0).inserted }
    }
    let numbers = unique(rows.flatMap(\.numbers)), addresses = unique(rows.flatMap(\.addresses))
    winner.organization = organizations.first ?? ""
    winner.phone = numbers.first ?? ""; winner.alternatePhones = Array(numbers.dropFirst())
    winner.email = addresses.first ?? ""; winner.alternateEmails = Array(addresses.dropFirst())
    winner.note = unique(rows.map(\.note).filter { !$0.isEmpty }).joined(separator: "\n")
    winner.labels = unique(rows.flatMap { $0.labels ?? [] })
    winner.favorite = rows.contains { $0.favorite }
    return winner.valid ? winner : nil
  }
}
struct BookFile {
  let url: URL
  struct Document: Codable {
    var version: Int
    var contacts: [Person]
    var trash: [DeletedPerson]?
    var backups: [LocalBackup]?
    var labels: [String]?
  }
  func read() throws -> [Person] { try readDocument().contacts }
  func readDocument() throws -> Document {
    let bytes: Data
    do { bytes = try Data(contentsOf: url) } catch let e as CocoaError
      where e.code == .fileReadNoSuchFile
    { return Document(version: 1, contacts: []) }
    let doc = try JSONDecoder().decode(Document.self, from: bytes)
    guard doc.version == 1, Set(doc.contacts.map(\.id)).count == doc.contacts.count,
      doc.contacts.allSatisfy(\.valid),
      (doc.trash ?? []).allSatisfy({ $0.person.valid }),
      Set((doc.trash ?? []).map(\.id)).count == (doc.trash ?? []).count,
      Set(doc.contacts.map(\.id)).isDisjoint(with: (doc.trash ?? []).map(\.id)),
      (doc.backups ?? []).allSatisfy({ $0.contacts.allSatisfy(\.valid) })
    else { throw BookError.unreadable }
    return doc
  }
  func write(_ all: [Person]) throws { try writeDocument(Document(version: 1, contacts: all)) }
  func writeDocument(_ document: Document) throws {
    let dir = url.deletingLastPathComponent()
    try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
    #if os(iOS)
      var protectedDirectory = dir
      var policy = URLResourceValues()
      policy.isExcludedFromBackup = true
      try protectedDirectory.setResourceValues(policy)
    #endif
    let bytes = try JSONEncoder().encode(document)
    #if os(iOS)
      try bytes.write(to: url, options: [.atomic, .completeFileProtection])
    #else
      try bytes.write(to: url, options: .atomic)
    #endif
  }
}
