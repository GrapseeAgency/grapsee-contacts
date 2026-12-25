import SwiftUI
import Contacts
import UIKit
import UniformTypeIdentifiers
import CoreImage.CIFilterBuiltins

@MainActor final class AddressBook: ObservableObject {
  @Published var people: [Person] = []
  @Published var trash: [DeletedPerson] = []
  @Published var backups: [LocalBackup] = []
  @Published var labels: [String] = []
  @Published var unreadable = false
  @Published var saving = false
  @Published var message: String?
  let file: BookFile
  init() {
    let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
    file = BookFile(
      url: dir.appendingPathComponent("GrapseeContacts", isDirectory: true).appendingPathComponent(
        "contacts-v1.json"))
    reload()
  }
  func reload() {
    do {
      let doc = try file.readDocument()
      people = doc.contacts
      trash = doc.trash ?? []
      backups = doc.backups ?? []
      labels = doc.labels ?? []
      if trash.contains(where: { $0.daysLeft == 0 }) {
        let retained = trash.filter { $0.daysLeft > 0 }
        try file.writeDocument(.init(version: 1, contacts: people, trash: retained, backups: backups, labels: labels))
        trash = retained
      }
      unreadable = false
    } catch { unreadable = true }
  }
  func save(_ rows: [Person], trash nextTrash: [DeletedPerson]? = nil, backups nextBackups: [LocalBackup]? = nil, labels nextLabels: [String]? = nil) -> Bool {
    guard !unreadable && !saving else { return false }
    message = nil
    saving = true
    defer { saving = false }
    do {
      let newTrash = nextTrash ?? trash
      let newBackups = nextBackups ?? backups
      let newLabels = nextLabels ?? labels
      guard rows.allSatisfy(\.valid), Set(rows.map(\.id)).count == rows.count,
            Set(newTrash.map(\.id)).count == newTrash.count,
            Set(rows.map(\.id)).isDisjoint(with: newTrash.map(\.id)),
            newTrash.allSatisfy({ $0.person.valid }) else { throw BookError.invalid }
      try file.writeDocument(.init(version: 1, contacts: rows, trash: newTrash, backups: newBackups, labels: newLabels))
      people = rows
      trash = newTrash
      backups = newBackups
      labels = newLabels
      return true
    } catch {
      message = "Your changes weren’t saved. Your previous address book has not been replaced."
      return false
    }
  }
  func pruneExpired() {
    let retained = trash.filter { $0.daysLeft > 0 }
    if retained.count != trash.count { _ = save(people, trash: retained) }
  }
  func remove(_ person: Person) -> Bool {
    guard let current = people.first(where: { $0.id == person.id }) else { return false }
    return save(people.filter { $0.id != person.id }, trash: trash + [DeletedPerson(person: current, deletedAt: Date())])
  }
  func restore(_ ids: Set<UUID>) -> Bool {
    let entries = trash.filter { ids.contains($0.id) && $0.daysLeft > 0 }
    guard !entries.isEmpty, Set(entries.map(\.id)) == ids, Set(people.map(\.id)).isDisjoint(with: entries.map(\.id)) else { message = "Selected records expired or changed. Refresh Recently Deleted."; return false }
    return save(people + entries.map(\.person), trash: trash.filter { !entries.map(\.id).contains($0.id) })
  }
  func merge(_ ids: Set<UUID>) {
    let rows = people.filter { ids.contains($0.id) }.sorted { $0.id.uuidString < $1.id.uuidString }
    guard rows.count == ids.count, let merged = LocalMaintenance.merge(rows) else {
      message = "The records contain conflicting fields or have changed. Review them separately."; return
    }
    let removed = rows.filter { $0.id != merged.id }
    _ = save(people.filter { !ids.contains($0.id) } + [merged], trash: trash + removed.map { DeletedPerson(person: $0, deletedAt: Date(), mergedInto: merged.id) })
  }
  func appendCopies(_ rows: [Person]) -> Bool {
    guard rows.allSatisfy(\.valid), !rows.isEmpty, rows.count <= PortableContacts.maxRows else { return false }
    let copies = rows.map { value -> Person in var c = value; c.id = UUID(); return c }
    return save(people + copies)
  }

}
@main @MainActor struct ContactsApp: App {
  @StateObject var book = AddressBook()
  @AppStorage("contacts.appearance") private var appearance = "system"
  private var preferredScheme: ColorScheme? {
    switch appearance {
    case "light": return .light
    case "dark": return .dark
    default: return nil
    }
  }
  var body: some Scene {
    WindowGroup { PeopleView().environmentObject(book).preferredColorScheme(preferredScheme) }
  }
}
struct DraftRoute: Identifiable {
  let person: Person
  let isNew: Bool
  var id: UUID { person.id }
}
// Device contacts are read into transient memory only after a deliberate opt-in.
// The existing Grapsee JSON book remains independent and is never overwritten.
private struct DevicePerson: Identifiable {
  let id: String
  let name: String
  let organization: String
  let numbers: [String]
  let emails: [String]
  let thumbnail: Data?
  var phone: String { numbers.first ?? "" }
  var email: String { emails.first ?? "" }
  var labels: [String] = []
  var labelsKnown = false
}

@MainActor private final class DeviceBook: ObservableObject {
  @Published private(set) var people: [DevicePerson] = []
  @Published private(set) var connected = false
  @Published private(set) var status = "Device contacts not connected"
  private var optedIn = UserDefaults.standard.bool(forKey: "contacts.deviceReadOptIn")
  private var generation = 0
  private var foreground = false
  private var consentGeneration = 0
  @Published private(set) var requesting = false
  var hasOptIn: Bool { optedIn }

  private static func canRead() -> Bool {
    let value = CNContactStore.authorizationStatus(for: .contacts)
    if value == .authorized { return true }
    if #available(iOS 18.0, *), value == .limited { return true }
    return false
  }

  func connect() {
    guard !requesting else { return }
    consentGeneration += 1
    let request = consentGeneration
    if Self.canRead() {
      optedIn = true
      UserDefaults.standard.set(true, forKey: "contacts.deviceReadOptIn")
      refresh()
    } else if CNContactStore.authorizationStatus(for: .contacts) == .notDetermined {
      requesting = true
      CNContactStore().requestAccess(for: .contacts) { [weak self] _, _ in
        Task { @MainActor in
          guard let self, self.consentGeneration == request else { return }
          self.requesting = false
          if Self.canRead() {
            self.optedIn = true
            UserDefaults.standard.set(true, forKey: "contacts.deviceReadOptIn")
          }
          if self.optedIn { self.refresh() }
          else { self.status = "Contacts access was not granted. Your local book is available." }
        }
      }
    } else {
      status = "Contacts access is unavailable. You can change it in iPhone Settings."
    }
  }

  func disconnect() {
    generation += 1
    consentGeneration += 1
    requesting = false
    optedIn = false
    UserDefaults.standard.removeObject(forKey: "contacts.deviceReadOptIn")
    people = []
    connected = false
    status = "Device contacts not connected"
  }

  func activate() {
    guard !foreground else { return }
    foreground = true
    refresh()
  }
  func suspend() { foreground = false; generation += 1; people = []; connected = false }

  func refresh() {
    guard foreground else { return }
    generation += 1
    let current = generation
    guard optedIn && Self.canRead() else {
      people = []
      connected = false
      status = optedIn ? "Contacts access is unavailable. Check iPhone Settings." : "Device contacts not connected"
      return
    }
    // Clear the previous snapshot before every refresh, including permission changes.
    people = []
    connected = true
    status = "Loading device contacts…"
    DispatchQueue.global(qos: .userInitiated).async {
      let result = Result { try Self.readContacts() }
      Task { @MainActor [weak self] in
        guard let self, self.generation == current else { return }
        guard self.foreground && self.optedIn && Self.canRead() else { self.refresh(); return }
        switch result {
        case .success(let rows):
          self.people = rows
          if #available(iOS 18.0, *), CNContactStore.authorizationStatus(for: .contacts) == .limited {
            self.status = "Showing only contacts you shared"
          } else {
            self.status = "Device contacts connected · read only"
          }
        case .failure:
          self.status = "Could not read device contacts. Try again."
        }
      }
    }
  }

  func permits(_ id: String) -> Bool {
    foreground && optedIn && Self.canRead() && people.contains(where: { $0.id == id })
  }
  private nonisolated static func readContacts() throws -> [DevicePerson] {
    let store = CNContactStore()
    let keys: [CNKeyDescriptor] = [
      CNContactFormatter.descriptorForRequiredKeys(for: .fullName),
      CNContactIdentifierKey as CNKeyDescriptor,
      CNContactOrganizationNameKey as CNKeyDescriptor,
      CNContactPhoneNumbersKey as CNKeyDescriptor,
      CNContactEmailAddressesKey as CNKeyDescriptor,
      CNContactThumbnailImageDataKey as CNKeyDescriptor
    ]
    let request = CNContactFetchRequest(keysToFetch: keys)
    var result: [DevicePerson] = []
    try store.enumerateContacts(with: request) { contact, _ in
      let name = CNContactFormatter.string(from: contact, style: .fullName) ?? ""
      let numbers = contact.phoneNumbers.map { $0.value.stringValue }.filter { !$0.isEmpty }
      let emails = contact.emailAddresses.map { String($0.value) }.filter { !$0.isEmpty }
      result.append(DevicePerson(id: contact.identifier,
        name: [name, contact.organizationName, numbers.first ?? "", emails.first ?? ""].first { !$0.isEmpty } ?? "Unnamed contact",
        organization: contact.organizationName, numbers: numbers, emails: emails,
        thumbnail: contact.thumbnailImageData))
    }
    // Groups are fetched only for authorized contacts; a limited selection must
    // never be expanded by an unrelated group query.
    if CNContactStore.authorizationStatus(for: .contacts) == .authorized,
       let groups = try? store.groups(matching: nil) {
      var labels: [String: Set<String>] = [:]
      var complete = true
      for group in groups {
        let predicate = CNContact.predicateForContactsInGroup(withIdentifier: group.identifier)
        if let members = try? store.unifiedContacts(matching: predicate, keysToFetch: [CNContactIdentifierKey as CNKeyDescriptor]) {
          for member in members { labels[member.identifier, default: []].insert(group.name) }
        } else { complete = false }
      }
      for i in result.indices {
        let labelList = labels[result[i].id, default: []].sorted()
        result[i].labels = labelList
        result[i].labelsKnown = complete
      }
    }
    return result
  }
}

private struct HomeContact: Identifiable {
  var local: Person?
  var device: DevicePerson?
  var id: String { local.map { "local:" + $0.id.uuidString } ?? "device:" + (device?.id ?? "") }
  var name: String { local?.name ?? device?.name ?? "" }
  var organization: String { local?.organization ?? device?.organization ?? "" }
  var phone: String { local?.phone ?? device?.phone ?? "" }
  var email: String { local?.email ?? device?.email ?? "" }
  var favorite: Bool { local?.favorite ?? false }
  var labels: [String] { local?.labels ?? device?.labels ?? [] }
  var avatar: Data? { device?.thumbnail }
  var number: String? {
    if let local { return local.callableNumbers.compactMap { Person(phone: $0).dialDigits }.first }
    return device?.numbers.compactMap { Person(phone: $0).dialDigits }.first
  }
  var initials: String { Person(name: name).initials }
}

private struct HomePalette {
  let dark: Bool
  var background: Color { dark ? Color(red: 0.086, green: 0.098, blue: 0.114) : Color(red: 0.9765, green: 0.9725, blue: 0.9569) }
  var paper: Color { dark ? Color(red: 0.118, green: 0.13, blue: 0.15) : Color(red: 0.994, green: 0.99, blue: 0.976) }
  var card: Color { dark ? Color(red: 0.145, green: 0.157, blue: 0.184) : Color(red: 0.98, green: 0.958, blue: 0.916) }
  var line: Color { dark ? Color(red: 0.25, green: 0.263, blue: 0.29) : Color(red: 0.856, green: 0.84, blue: 0.805) }
  var ink: Color { dark ? Color(red: 0.94, green: 0.95, blue: 0.98) : Color(red: 0.071, green: 0.086, blue: 0.112) }
  var subtle: Color { dark ? Color(red: 0.69, green: 0.72, blue: 0.78) : Color(red: 0.35, green: 0.36, blue: 0.38) }
  var blue: Color { dark ? Color(red: 0.53, green: 0.70, blue: 1) : Color(red: 0.1294, green: 0.3647, blue: 0.8353) }
  var selected: Color { dark ? Color(red: 0.16, green: 0.23, blue: 0.36) : Color(red: 0.85, green: 0.89, blue: 0.96) }
}

private struct ContactPressStyle: ButtonStyle {
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @Environment(\.isEnabled) private var enabled

  func makeBody(configuration: Configuration) -> some View {
    configuration.label
      .opacity(enabled && configuration.isPressed ? 0.78 : 1)
      // Press feedback is immediate. Only release is eased; no transforms,
      // layout shifts, haptics, or content transitions.
      .animation(reduceMotion || configuration.isPressed ? nil : .easeOut(duration: 0.13),
                 value: configuration.isPressed)
  }
}

private struct ContactGlyph: View {
  let name: String
  let size: CGFloat
  let color: Color

  private var custom: Bool {
    ["phone", "bubble.left", "person.crop.rectangle.fill", "person.2", "briefcase", "briefcase.fill", "plus", "line.3.horizontal", "magnifyingglass", "chevron.left", "chevron.right", "star", "star.fill"].contains(name)
  }

  var body: some View {
    if custom {
      GeometryReader { geo in
        let scale = min(geo.size.width, geo.size.height) / 24
        let transform = CGAffineTransform(scaleX: scale, y: scale)
        let outline = glyphPath.applying(transform)
        if name == "star.fill" {
          outline.fill(color)
        } else {
          outline.stroke(color, style: StrokeStyle(lineWidth: max(1.3, scale * 1.65), lineCap: .round, lineJoin: .round))
        }
      }.frame(width: size, height: size).accessibilityHidden(true)
    } else {
      Image(systemName: name).font(.system(size: size, weight: .regular)).foregroundStyle(color).accessibilityHidden(true)
    }
  }

  private var glyphPath: Path {
    var p = Path()
    func move(_ x: CGFloat, _ y: CGFloat) { p.move(to: CGPoint(x: x, y: y)) }
    func line(_ x: CGFloat, _ y: CGFloat) { p.addLine(to: CGPoint(x: x, y: y)) }
    func curve(_ x: CGFloat, _ y: CGFloat, _ a: CGFloat, _ b: CGFloat, _ c: CGFloat, _ d: CGFloat) {
      p.addCurve(to: CGPoint(x: x, y: y), control1: CGPoint(x: a, y: b), control2: CGPoint(x: c, y: d))
    }
    switch name {
    case "plus":
      move(12, 4); line(12, 20); move(4, 12); line(20, 12)
    case "line.3.horizontal":
      for y in [CGFloat(5), 12, 19] { move(2.5, y); line(21.5, y) }
    case "magnifyingglass":
      p.addEllipse(in: CGRect(x: 3, y: 3, width: 13.5, height: 13.5)); move(14.5, 14.5); line(21, 21)
    case "chevron.left":
      move(15, 4); line(7, 12); line(15, 20)
    case "chevron.right":
      move(9, 4); line(17, 12); line(9, 20)
    case "bubble.left":
      move(7.5, 19.5); line(3.8, 22); line(4.5, 17)
      curve(2, 11.5, 2.5, 15.5, 2, 13.5)
      curve(12, 3.5, 2, 6.7, 6.2, 3.5)
      curve(22, 11.5, 17.8, 3.5, 22, 6.7)
      curve(12, 19.5, 22, 16.2, 17.5, 19.5)
      line(7.5, 19.5); p.closeSubpath()
    case "phone":
      move(5.2, 2.6); curve(8.3, 3.3, 6.2, 2.2, 7.1, 2.3)
      line(10.7, 6.8); curve(10.3, 9.1, 11.4, 7.8, 11.2, 8.4)
      line(8.7, 10.5); curve(13.6, 15.5, 9.5, 12.6, 11.4, 14.6)
      line(15.2, 13.8); curve(17.5, 13.6, 15.9, 13.1, 16.7, 13)
      line(21, 16.3); curve(21.7, 19.2, 22, 17, 22.2, 18.3)
      curve(18, 21.5, 20.9, 20.7, 19.6, 21.5)
      curve(3.2, 7, 11, 21, 3.6, 13.9)
      curve(5.2, 2.6, 3, 5, 3.7, 3.2); p.closeSubpath()
    case "person.crop.rectangle.fill":
      p.addRoundedRect(in: CGRect(x: 5, y: 2.5, width: 16, height: 19), cornerSize: CGSize(width: 2.3, height: 2.3))
      for y in [CGFloat(7),12,17] { move(2, y); line(6, y) }
      p.addEllipse(in: CGRect(x: 10.3, y: 6, width: 5.5, height: 5.5))
      move(8.7, 17); curve(17.5, 17, 8.7, 12.7, 17.5, 12.7)
    case "person.2":
      p.addEllipse(in: CGRect(x: 4, y: 4, width: 6, height: 6))
      p.addEllipse(in: CGRect(x: 14, y: 4, width: 6, height: 6))
      move(1.5, 21); line(1.5, 17.5); curve(12.5, 17.5, 1.5, 11.7, 12.5, 11.7); line(12.5, 21); line(1.5, 21)
      move(14, 13); curve(22.5, 17.5, 18, 11.7, 22.5, 14)
      line(22.5, 21); line(14.8, 21)
    case "briefcase", "briefcase.fill":
      p.addRoundedRect(in: CGRect(x: 2.2, y: 6.9, width: 19.6, height: 14.4), cornerSize: CGSize(width: 2.4, height: 2.4))
      move(8, 6.8); line(8, 4); curve(16, 4, 8, 2.2, 16, 2.2); line(16, 6.8)
      move(2.6, 11.5); line(21.5, 11.5)
      move(8, 19); line(13, 14); curve(17, 10, 15.5, 15.5, 18.7, 12)
      line(14.5, 12.2); line(12.5, 10); curve(8.6, 14, 10, 10.5, 8.5, 12)
      line(5.5, 17); line(8, 19)
    default:
      for index in 0..<10 {
        let angle = -Double.pi / 2 + Double(index) * Double.pi / 5
        let radius = index.isMultiple(of: 2) ? 10.5 : 4.6
        let x = 12 + CGFloat(cos(angle) * radius), y = 12 + CGFloat(sin(angle) * radius)
        if index == 0 { move(x, y) } else { line(x, y) }
      }
      p.closeSubpath()
    }
    return p
  }
}

private struct TactileCard<Actions: View>: View {
  let title: String
  let detail: String
  let palette: HomePalette
  let cancel: () -> Void
  let actions: () -> Actions

  init(title: String, detail: String, palette: HomePalette, cancel: @escaping () -> Void,
       @ViewBuilder actions: @escaping () -> Actions) {
    self.title = title; self.detail = detail; self.palette = palette
    self.cancel = cancel; self.actions = actions
  }

  private var cardContent: some View {
    VStack(alignment: .leading, spacing: 12) {
      Text(title).font(.headline).foregroundStyle(palette.ink).accessibilityAddTraits(.isHeader)
      if !detail.isEmpty {
        Text(detail).font(.subheadline).foregroundStyle(palette.subtle).fixedSize(horizontal: false, vertical: true)
      }
      actions()
    }.padding(17)
  }

  var body: some View {
    ZStack {
      Color(red: 0.125, green: 0.11, blue: 0.094).opacity(palette.dark ? 0.56 : 0.40)
        .ignoresSafeArea().onTapGesture(perform: cancel).accessibilityHidden(true)
      ViewThatFits(in: .vertical) {
        cardContent
        ScrollView { cardContent }
      }.frame(maxWidth: 390)
        .background(palette.paper, in: RoundedRectangle(cornerRadius: 22))
        .overlay { RoundedRectangle(cornerRadius: 22).strokeBorder(palette.line, lineWidth: 0.8).allowsHitTesting(false) }
        .shadow(color: .black.opacity(0.19), radius: 16, y: 6)
        .padding(18).accessibilityElement(children: .contain)
    }
  }
}

private struct TactileAction: View {
  let title: String
  let glyph: String
  let palette: HomePalette
  let action: () -> Void
  var destructive = false
  var primary = false
  var body: some View {
    Button(action: action) {
      HStack(spacing: 10) {
        if !glyph.isEmpty {
          ContactGlyph(name: glyph, size: 17, color: destructive ? .red : (primary ? .white : palette.blue))
            .frame(width: 29, height: 29)
            .background(primary ? Color.white.opacity(0.14) : palette.selected, in: RoundedRectangle(cornerRadius: 8))
        }
        Text(title).font(.subheadline.weight(.medium)).fixedSize(horizontal: false, vertical: true)
        Spacer(minLength: 1)
      }.padding(.horizontal, 10).padding(.vertical, 7).frame(minHeight: 44)
        .foregroundStyle(destructive ? Color.red : (primary ? Color.white : palette.ink))
        .background(primary ? Color(red: 0.13, green: 0.34, blue: 0.76) : palette.card, in: RoundedRectangle(cornerRadius: 11))
        .overlay { RoundedRectangle(cornerRadius: 11).strokeBorder(primary ? Color.clear : palette.line, lineWidth: 0.7).allowsHitTesting(false) }
    }.buttonStyle(ContactPressStyle())
  }
}

private enum HomeFilter: Hashable {
  case all, favorites, group(String), deviceGroup(String), unlabeled
}

private enum ContactSource: String, CaseIterable { case all = "All sources", local = "Grapsee local", device = "Device read-only" }
private enum DirectoryPage: String {
  case home, search, favorites, groups, manage, duplicates, backup, deleted, card, deviceDetail
  case account, general, sources, appearance, privacy, help, filters, cardSelection, favoriteManagement, pinManagement, labelManagement, labelMembers, labelForm, accountInfo, duplicateComparison
  var isSettings: Bool {
    switch self {
    case .account, .general, .sources, .appearance, .privacy, .help, .filters, .cardSelection, .favoriteManagement, .pinManagement, .labelManagement, .labelMembers, .labelForm, .accountInfo, .deviceDetail, .duplicateComparison: return true
    default: return false
    }
  }
}
private enum SearchScope: String, CaseIterable { case all = "All", phone = "Phone", email = "Email", company = "Company", notes = "Notes", favorites = "Favorites" }
private enum DirectoryFocus: Hashable { case home, search, favorites }

private struct ScrollMarker: Equatable {
  let id: String
  let top: CGFloat
  let bottom: CGFloat
}
private struct ScrollMarkerKey: PreferenceKey {
  static var defaultValue: [ScrollMarker] { [] }
  static func reduce(value: inout [ScrollMarker], nextValue: () -> [ScrollMarker]) {
    value.append(contentsOf: nextValue())
  }
}
private final class DirectoryInteractionMemory: ObservableObject {
  private var positions: [DirectoryPage: String] = [:]
  private var pending: DirectoryPage?
  func clear() { positions = [:]; pending = nil }
  func remember(_ id: String, on page: DirectoryPage) { positions[page] = id }
  func requestReturn(to page: DirectoryPage) {
    if positions[page] != nil { pending = page }
  }
  func record(_ markers: [ScrollMarker], height: CGFloat, page: DirectoryPage) {
    guard pending != page else { return }
    let visible = markers.filter { $0.bottom > 0 && $0.top < height }
    if let first = visible.min(by: { $0.top < $1.top }) { positions[page] = first.id }
    else { positions.removeValue(forKey: page) }
  }
  func take(for page: DirectoryPage) -> String? {
    guard pending == page else { return nil }
    pending = nil
    return positions[page]
  }
}

@MainActor struct PeopleView: View {
  @EnvironmentObject var book: AddressBook
  @Environment(\.colorScheme) private var scheme
  @Environment(\.dynamicTypeSize) private var textSize
  @Environment(\.scenePhase) private var scenePhase
  @Environment(\.openURL) private var openURL
  @StateObject private var device = DeviceBook()
  @StateObject private var interactionMemory = DirectoryInteractionMemory()
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @State private var query = ""
  @State private var page: DirectoryPage = .home
  @State private var pageTrail: [DirectoryPage] = []
  @State private var managementQuery = ""
  @AppStorage("contacts.appearance") private var appearance = "system"
  @AppStorage("contacts.defaultSource") private var defaultSource = "all"
  @AppStorage("contacts.descending") private var descending = false
  @AppStorage("contacts.homeFavorites") private var showHomeFavorites = true
  @State private var source: ContactSource = .all
  @State private var selectedMergeRows: [Person] = []
  @State private var comparisonIDs: Set<UUID> = []
  @State private var pendingEraseIDs: Set<UUID> = []
  @State private var importDisclosure = ""
  @State private var backupToDelete: UUID?
  @State private var confirmBackupDelete = false
  @State private var scope: SearchScope = .all
  @State private var recentSearches: [String] = []
  @State private var ignored: Set<String> = []
  @State private var checkedTrash: Set<UUID> = []
  @State private var pendingMerge: Set<UUID> = []
  @State private var confirmMerge = false
  @State private var confirmErase = false
  @State private var groupName = ""
  @State private var selectedGroup = ""
  @State private var groupQuery = ""
  @State private var groupSearchVisible = false
  @State private var pinChoiceID: String?
  @State private var editingLabel: String?
  @State private var labelFormError: String?
  @State private var removeLabel = false
  @State private var creatingMyCard = false
  @State private var importer = false
  @State private var exporter = false
  @State private var output = ContactExport(data: Data())
  @State private var outputType: UTType = .json
  @State private var outputName = "grapsee-contacts"
  @State private var pendingImport: [Person] = []
  @State private var confirmImport = false
  @AppStorage("contacts.pinned") private var pinStorage = ""
  @FocusState private var searchFocus: DirectoryFocus?
  @State private var requestSearchFocus = false
  @State private var filter: HomeFilter = .all
  @State private var draft: DraftRoute?
  @State private var path: [UUID] = []
  @State private var deviceSelection: DevicePerson?
  @AppStorage("contacts.personalCard") private var personalCard = ""
  private var palette: HomePalette { HomePalette(dark: scheme == .dark) }
  private var myCard: Person? { book.people.first { $0.id.uuidString == personalCard } }
  private var all: [HomeContact] {
    book.people.map { HomeContact(local: $0, device: nil) } + device.people.map { HomeContact(local: nil, device: $0) }
  }
  private var groups: [String] { Array(Set(book.labels + book.people.flatMap { $0.labels ?? [] })).sorted() }
  private var deviceGroups: [String] { Array(Set(device.people.flatMap(\.labels))).sorted() }
  private var sourced: [HomeContact] {
    all.filter { source == .all || (source == .local && $0.local != nil) || (source == .device && $0.device != nil) }
  }
  private var favorites: [HomeContact] { all.filter(\.favorite).sorted { $0.name.localizedStandardCompare($1.name) == .orderedAscending } }
  private func filtered(_ value: HomeFilter) -> [HomeContact] {
    sourced.filter { row in
      switch value {
      case .all: return true
      case .favorites: return row.favorite
      case .group(let name): return row.local != nil && row.labels.contains(name)
      case .deviceGroup(let name): return row.device != nil && row.labels.contains(name)
      case .unlabeled: return row.labels.isEmpty && (row.local != nil || row.device?.labelsKnown == true)
      }
    }
  }
  private func localMatches(_ person: Person, query: String) -> Bool {
    var fields = [person.name, person.organization]
    fields.append(contentsOf: person.additionalProfileFields)
    fields.append(contentsOf: person.addresses)
    fields.append(contentsOf: person.numbers)
    fields.append(contentsOf: person.labels ?? [])
    return Directory.matches(fields, phoneNumbers: person.numbers, query: query)
  }
  private var visible: [HomeContact] {
    let q = query.cleaned.folded
    return filtered(filter).filter { row in
      if let person = row.local { return localMatches(person, query: q) }
      let fields = [row.name, row.organization] + (row.device?.numbers ?? []) + (row.device?.emails ?? [])
      return Directory.matches(fields + row.labels, phoneNumbers: row.device?.numbers ?? [], query: q)
    }.sorted { lhs, rhs in
      let comparison = lhs.name.localizedStandardCompare(rhs.name)
      if comparison == .orderedSame { return lhs.id < rhs.id }
      return descending ? comparison == .orderedDescending : comparison == .orderedAscending
    }
  }
  private func section(_ row: HomeContact) -> String {
    guard let letter = row.name.folded.uppercased().first, "ABCDEFGHIJKLMNOPQRSTUVWXYZ".contains(letter) else { return "#" }
    return String(letter)
  }

  var body: some View {
    NavigationStack(path: $path) {
      VStack(spacing: 0) {
        if page == .home {
          if textSize.isAccessibilitySize && !book.unreadable { accessibleHeader }
          else { header }
        }
        if book.unreadable {
          VStack(spacing: 14) {
            Image(systemName: "book.closed").font(.largeTitle)
            Text("Could not open this address book").font(.headline)
            Text("Nothing was changed.")
            Button("Try again") { book.reload() }
          }.padding()
          Spacer()
        } else {
          switch page {
          case .home: directory
          case .search: searchPage
          case .favorites: favoritesPage
          case .groups: groupsPage
          case .manage: managePage
          case .duplicates: duplicatesPage
          case .backup: backupPage
          case .deleted: deletedPage
          case .card: cardPage
          default: settingsRoute
          }
          if !page.isSettings && !pageTrail.contains(where: { $0.isSettings }) { tabBar }
        }
      }
      .background(palette.background.ignoresSafeArea())
      .foregroundStyle(palette.ink)
      .toolbar(.hidden, for: .navigationBar)
      .navigationDestination(for: UUID.self) { id in
        LocalContactDestination(id: id, myCard: personalCard == id.uuidString,
          edit: { draft = DraftRoute(person: $0, isNew: false) },
          deleted: { if path.last == id { path.removeLast() } },
          footer: AnyView(tabBar)).toolbar(.hidden, for: .navigationBar)
      }
    }
    .tint(palette.blue)
    .task { if scenePhase == .active { device.activate(); book.pruneExpired(); cleanMetadata(); if page == .home { applyDefaultSource() } } }
    .onChange(of: book.people) { _ in cleanMetadata() }
    .onChange(of: book.trash) { _ in checkedTrash = checkedTrash.intersection(book.trash.map(\.id)) }
    .onChange(of: scenePhase) { value in
      if value == .active { device.activate(); book.pruneExpired() }
      else {
        withoutMotion {
          clearDirectoryInteraction()
          closeDeviceDetails()
          device.suspend()
        }
      }
    }
    .onReceive(NotificationCenter.default.publisher(for: .CNContactStoreDidChange)) { _ in
      guard scenePhase == .active, device.hasOptIn || device.connected else { return }
      withoutMotion {
        clearDirectoryInteraction()
        closeDeviceDetails()
        device.refresh()
      }
    }
    .fileImporter(isPresented: $importer, allowedContentTypes: [.vCard, .json]) { result in
      do {
        let url = try result.get()
        let scoped = url.startAccessingSecurityScopedResource()
        defer { if scoped { url.stopAccessingSecurityScopedResource() } }
        guard let size = try url.resourceValues(forKeys: [.fileSizeKey]).fileSize, size <= 5_000_000 else { throw BookError.invalid }
        let data = try Data(contentsOf: url)
        guard data.count <= PortableContacts.maxBytes else { throw BookError.invalid }
        if url.pathExtension.lowercased() == "vcf" {
          pendingImport = try ContactTransfer.importVCards(data)
          importDisclosure = "vCard copies name, organization, phone numbers and email addresses only. Job title, department, birthday, website, postal address, notes, favorites and labels are not imported from vCards. Use Grapsee JSON to preserve all local fields."
        } else {
          pendingImport = try PortableContacts.decodeJSON(data)
          importDisclosure = "All supported Grapsee contact fields are copied with new local identifiers."
        }
        guard !pendingImport.isEmpty, pendingImport.count <= 5000, pendingImport.allSatisfy(\.valid) else { throw BookError.invalid }
        confirmImport = true
      } catch { pendingImport = []; book.message = "This file could not be read. No contacts changed." }
    }
    .fileExporter(isPresented: $exporter, document: output, contentType: outputType, defaultFilename: outputName) { result in
      output = ContactExport(data: Data())
      if case .failure = result { book.message = "Export was not completed." }
    }
    .accessibilityHidden(rootDialogVisible)
    .disabled(rootDialogVisible)
    .overlay { rootDialog }
    .fullScreenCover(item: $draft, onDismiss: { creatingMyCard = false }) { route in
      EditView(initial: route.person, isNew: route.isNew) { updated in
        guard let next = try? Directory.put(book.people, updated), book.save(next) else { return false }
        draft = nil
        if route.isNew {
          if creatingMyCard { personalCard = updated.id.uuidString; creatingMyCard = false; returnPage() }
          else { navigate(.home); path.append(updated.id) }
        }
        return true
      }
    }
  }

  private var rootDialogVisible: Bool {
    confirmImport || confirmMerge || confirmErase || confirmBackupDelete || removeLabel || pinChoice != nil || (book.message != nil && draft == nil)
  }

  private var pinChoice: HomeContact? {
    guard let id = pinChoiceID else { return nil }
    return favorites.first { $0.id == id && $0.local != nil }
  }

  @ViewBuilder private var rootDialog: some View {
    if confirmImport {
      TactileCard(title: "Import local copies?", detail: "Add \(pendingImport.count) new local records. Existing contacts will not be replaced. " + importDisclosure,
                  palette: palette, cancel: cancelImport) {
        TactileAction(title: "Import", glyph: "square.and.arrow.down", palette: palette, action: {
          confirmImport = false
          if !book.appendCopies(pendingImport) { book.message = "No contacts imported." }
          pendingImport = []
        }, primary: true)
        TactileAction(title: "Cancel", glyph: "", palette: palette, action: cancelImport)
      }
    } else if confirmMerge {
      TactileCard(title: "Merge local contacts?", detail: "Compatible fields are preserved. Removed source records can be restored separately from Recently Deleted; restoring does not undo the merged record.",
                  palette: palette, cancel: cancelMerge) {
        TactileAction(title: "Merge", glyph: "person.2", palette: palette, action: {
          confirmMerge = false
          let now = book.people.filter { pendingMerge.contains($0.id) }
          if Set(now) == Set(selectedMergeRows) && canMerge(now) { book.merge(pendingMerge) }
          else { book.message = "These records changed or require separate review." }
          pendingMerge = []; selectedMergeRows = []
        }, primary: true)
        TactileAction(title: "Cancel", glyph: "", palette: palette, action: cancelMerge)
      }
    } else if confirmErase {
      TactileCard(title: "Permanently delete selected contacts?", detail: "These entries cannot be restored from Recently Deleted. Previously saved snapshots or exported files may still contain copies.",
                  palette: palette, cancel: cancelErase) {
        TactileAction(title: "Delete", glyph: "trash", palette: palette, action: {
          confirmErase = false
          if book.save(book.people, trash: book.trash.filter { !pendingEraseIDs.contains($0.id) }) { checkedTrash = [] }
          pendingEraseIDs = []
        }, destructive: true)
        TactileAction(title: "Cancel", glyph: "", palette: palette, action: cancelErase)
      }
    } else if confirmBackupDelete {
      TactileCard(title: "Remove local backup?", detail: "Only the selected local snapshot will be removed.", palette: palette, cancel: cancelBackupDelete) {
        TactileAction(title: "Remove", glyph: "trash", palette: palette, action: {
          confirmBackupDelete = false
          if let id = backupToDelete { _ = book.save(book.people, backups: book.backups.filter { $0.id != id }) }
          backupToDelete = nil
        }, destructive: true)
        TactileAction(title: "Cancel", glyph: "", palette: palette, action: cancelBackupDelete)
      }
    } else if removeLabel { labelRemoveConfirmation }
    else if let choice = pinChoice {
      let isPinned = pinned.contains { $0.id == choice.id }
      TactileCard(title: "Speed Dial", detail: "Manage this favorite's local speed dial slot.", palette: palette, cancel: { pinChoiceID = nil }) {
        TactileAction(title: isPinned ? "Unpin" : "Pin speed dial", glyph: "star", palette: palette, action: {
          if let current = pinChoice { pinChoiceID = nil; togglePin(current) } else { pinChoiceID = nil }
        }, primary: true)
        TactileAction(title: "Cancel", glyph: "", palette: palette, action: { pinChoiceID = nil })
      }
    } else if let message = book.message, draft == nil {
      TactileCard(title: "Contacts", detail: message, palette: palette, cancel: { book.message = nil }) {
        TactileAction(title: "OK", glyph: "checkmark", palette: palette, action: { book.message = nil }, primary: true)
      }
    }
  }

  private func cancelImport() { confirmImport = false; pendingImport = [] }
  private func cancelMerge() { confirmMerge = false; pendingMerge = []; selectedMergeRows = [] }
  private func cancelErase() { confirmErase = false; pendingEraseIDs = [] }
  private func cancelBackupDelete() { confirmBackupDelete = false; backupToDelete = nil }

  private var header: some View {
    HStack(spacing: 10) {
      Button { openPage(.account) } label: {
        if let myCard { avatar(HomeContact(local: myCard, device: nil), size: 30) }
        else { Image(systemName: "person.crop.circle.fill").font(.system(size: 30)).foregroundStyle(palette.subtle) }
      }.buttonStyle(ContactPressStyle()).frame(minWidth: 44, minHeight: 44).accessibilityLabel("Account & Settings").accessibilityIdentifier("account-avatar")
      VStack(alignment: .leading, spacing: 1) {
        Text("Contacts").font(.title3.weight(.semibold))
        Text("\(all.count) \(all.count == 1 ? "contact" : "contacts")").font(.subheadline).foregroundStyle(palette.subtle)
      }
      Spacer(minLength: 4)
      iconButton("plus", "Add person") { draft = DraftRoute(person: Person(), isNew: true) }
        .accessibilityIdentifier("add-person").disabled(book.unreadable)
      iconButton("line.3.horizontal", "Fix & Manage") { openPage(.manage) }
    }.padding(.horizontal, 15).padding(.top, 14).padding(.bottom, 12)
  }
  // Keep essential actions fixed without reserving a multi-line title block at
  // accessibility sizes. The full-size heading and count move into the list.
  private var accessibleHeader: some View {
    HStack(spacing: 12) {
      Button { openPage(.account) } label: {
        if let myCard { avatar(HomeContact(local: myCard, device: nil), size: 30) }
        else { Image(systemName: "person.crop.circle.fill").font(.system(size: 30)).foregroundStyle(palette.subtle) }
      }.buttonStyle(ContactPressStyle()).frame(minWidth: 44, minHeight: 44).accessibilityLabel("Account & Settings").accessibilityIdentifier("account-avatar")
      Spacer()
      iconButton("plus", "Add person") { draft = DraftRoute(person: Person(), isNew: true) }
        .accessibilityIdentifier("add-person").disabled(book.unreadable)
      iconButton("line.3.horizontal", "Fix & Manage") { openPage(.manage) }
    }.padding(.horizontal, 15).padding(.vertical, 6)
  }

  private var accessibleDirectoryTitle: some View {
    VStack(alignment: .leading, spacing: 3) {
      Text("Contacts").font(.title2.weight(.semibold)).accessibilityAddTraits(.isHeader)
      Text("\(all.count) \(all.count == 1 ? "contact" : "contacts")")
        .font(.subheadline).foregroundStyle(palette.subtle)
    }.frame(maxWidth: .infinity, alignment: .leading)
      .padding(.horizontal, 15).padding(.bottom, 14)
  }

  private var directory: some View {
    let rows = visible
    let grouped = Dictionary(grouping: rows, by: section)
    let keys = grouped.keys.sorted { descending ? $0 > $1 : $0 < $1 }
    let suffixes = Directory.listPhoneSuffixes(rows.compactMap(\.local))
    let collisions = localNameCollisions
    let space = "contacts-home-scroll"
    return GeometryReader { viewport in
      ScrollViewReader { proxy in
      ScrollView {
        LazyVStack(alignment: .leading, spacing: 0) {
          if textSize.isAccessibilitySize { accessibleDirectoryTitle }
          searchBar.padding(.horizontal, 15).padding(.bottom, 14)
            .id("directory-start").background(marker("directory-start", space: space))
          chipStrip.padding(.bottom, 15)
          if filter == .all && query.isEmpty {
            profileCard.padding(.horizontal, 15)
            if showHomeFavorites { favoriteStrip.padding(.top, 15) }
          }
          caption(filter == .favorites ? "FAVORITES" : "ALL CONTACTS").padding(.horizontal, 15)
            .padding(.top, 16).padding(.bottom, 5)
          if rows.isEmpty {
            VStack(alignment: .leading, spacing: 9) {
              Text(query.isEmpty ? (filter == .favorites ? "No favorites yet" : "No contacts here") : "No matches").font(.headline)
              Text(query.isEmpty ? "Add a person or connect device contacts to get started." : "Try another name, organization, phone or email.")
                .font(.subheadline).foregroundStyle(palette.subtle)
              if query.isEmpty && !device.connected {
                Button("Connect device contacts") { openPage(.sources) }.foregroundStyle(palette.blue)
              }
            }.padding(15)
          } else {
            ForEach(keys, id: \.self) { key in
              Text(key).font(.headline).frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 15).padding(.vertical, 4)
                .background(palette.card.opacity(0.5)).overlay(alignment: .bottom) { Rectangle().fill(palette.line).frame(height: 0.6) }
                .id("section-" + key)
              ForEach(grouped[key] ?? []) { row in
                contactRow(row, suffixes: suffixes, collisions: collisions)
                  .id(row.id).background(marker(row.id, space: space))
              }
            }
          }
        }.padding(.bottom, 10)
      }
      .coordinateSpace(name: space)
      .onPreferenceChange(ScrollMarkerKey.self) { marks in
        if page == .home && scenePhase == .active { recordMarkers(marks, rows: rows, height: viewport.size.height, page: .home) }
      }
      .onAppear { restoreScroll(.home, rows: rows, proxy: proxy) }
      .scrollDismissesKeyboard(.interactively)
      .overlay(alignment: .trailing) {
        if !keys.isEmpty && !textSize.isAccessibilitySize {
          VStack(spacing: 0) {
            ForEach(Array("ABCDEFGHIJKLMNOPQRSTUVWXYZ#"), id: \.self) { letter in
              Button {
                if keys.contains(String(letter)) {
                  if reduceMotion { withoutMotion { proxy.scrollTo("section-" + String(letter), anchor: .top) } }
                  else { withAnimation(.easeOut(duration: 0.18)) { proxy.scrollTo("section-" + String(letter), anchor: .top) } }
                }
              } label: {
                Text(String(letter)).font(.system(size: 8)).foregroundStyle(keys.contains(String(letter)) ? palette.blue : palette.subtle)
                  .frame(width: 15, height: 12)
              }.buttonStyle(ContactPressStyle()).disabled(!keys.contains(String(letter)))
            }
          }.padding(.vertical, 4).background(palette.card, in: Capsule())
            .padding(.trailing, 2)
        }
      }
    }
  }
  }

  private var searchBar: some View {
    let field: DirectoryFocus = page == .home ? .home : (page == .favorites ? .favorites : .search)
    return HStack(spacing: 8) {
      ContactGlyph(name: "magnifyingglass", size: 19, color: palette.subtle)
      TextField("Search \(all.count) contacts…", text: $query).focused($searchFocus, equals: field)
        .onChange(of: searchFocus) { active in
          if active == .home && page == .home {
            requestSearchFocus = true
            searchFocus = nil
            page = .search
          }
        }
        .submitLabel(.search)
        .onSubmit { rememberSearch(); searchFocus = nil }
        .font(.body).accessibilityIdentifier("contact-search")
      if !query.isEmpty {
        Button { query = "" } label: { Image(systemName: "xmark.circle.fill").foregroundStyle(palette.subtle) }
          .buttonStyle(ContactPressStyle()).accessibilityLabel("Clear search")
      }
      iconButton("mic", "Keyboard dictation using the iPhone keyboard microphone") {
        searchFocus = field
      }
      iconButton("slider.horizontal.3", "Filter and sort") { openPage(.filters) }
    }.padding(.leading, 12).padding(.trailing, 3)
      .background(palette.paper, in: RoundedRectangle(cornerRadius: 9))
      .overlay { RoundedRectangle(cornerRadius: 9).stroke(palette.line, lineWidth: 0.8) }
      .shadow(color: .black.opacity(0.04), radius: 2, y: 1)
  }

  private var chipCounts: [HomeFilter: Int] {
    var counts: [HomeFilter: Int] = [:]
    for row in sourced {
      counts[.all, default: 0] += 1
      if row.favorite { counts[.favorites, default: 0] += 1 }
      if row.labels.isEmpty && (row.local != nil || row.device?.labelsKnown == true) { counts[.unlabeled, default: 0] += 1 }
      for label in Set(row.labels) {
        let key: HomeFilter = row.local != nil ? .group(label) : .deviceGroup(label)
        counts[key, default: 0] += 1
      }
    }
    return counts
  }
  private var chipStrip: some View {
    let counts = chipCounts
    return ScrollView(.horizontal, showsIndicators: false) {
      HStack(spacing: 7) {
        chip("All", .all, count: counts[.all, default: 0])
        chip("Favorites", .favorites, count: counts[.favorites, default: 0])
        ForEach(groups, id: \.self) { label in chip(label, .group(label), count: counts[.group(label), default: 0]) }
        ForEach(deviceGroups, id: \.self) { label in chip(label + " · Device", .deviceGroup(label), count: counts[.deviceGroup(label), default: 0]) }
        chip("Unlabeled", .unlabeled, count: counts[.unlabeled, default: 0])
        Button { openPage(.filters) } label: { Label(source.rawValue, systemImage: "line.3.horizontal.decrease").font(.caption).padding(8).frame(minHeight: 44).background(palette.card, in: Capsule()) }
          .buttonStyle(ContactPressStyle()).accessibilityLabel("Contact sources and filters")
      }.padding(.horizontal, 15)
    }
  }
  private func chip(_ title: String, _ value: HomeFilter, count: Int) -> some View {
    Button { filter = value } label: {
      VStack(spacing: 0) {
        Text(title).font(.subheadline.weight(.semibold))
        Text("(\(count))").font(.caption).foregroundStyle(filter == value ? palette.blue : palette.subtle)
      }.padding(.horizontal, 12).padding(.vertical, 5)
        .foregroundStyle(filter == value ? palette.blue : palette.ink)
        .background(filter == value ? palette.selected : palette.background, in: Capsule())
        .overlay { Capsule().stroke(filter == value ? Color.clear : palette.line, lineWidth: 0.7) }
    }.buttonStyle(ContactPressStyle()).accessibilityAddTraits(filter == value ? .isSelected : [])
  }
  private var profileCard: some View {
    VStack(alignment: .leading, spacing: 6) {
      caption("MY CARD")
      Button { page = .card } label: {
        HStack(spacing: 11) {
          if let myCard {
            avatar(HomeContact(local: myCard, device: nil), size: 48)
              .overlay(alignment: .bottomTrailing) {
                Text("Me").font(.caption2.weight(.semibold)).padding(.horizontal, 5).padding(.vertical, 2)
                  .background(palette.blue, in: Capsule()).foregroundStyle(.white)
              }
            VStack(alignment: .leading, spacing: 2) {
              Text(myCard.name).font(.headline)
              Text(["My Card", myCard.phone].filter { !$0.isEmpty }.joined(separator: " · "))
                .font(.subheadline).foregroundStyle(palette.subtle)
              if !myCard.email.isEmpty { Text(myCard.email).font(.subheadline).foregroundStyle(palette.subtle) }
            }
          } else {
            Image(systemName: "person.crop.circle").font(.system(size: 44)).foregroundStyle(palette.blue)
            VStack(alignment: .leading, spacing: 2) {
              Text("Set up My Card").font(.headline)
              Text("Choose your own local contact").font(.subheadline).foregroundStyle(palette.subtle)
            }
          }
          Spacer(minLength: 6)
          Image(systemName: "chevron.right").foregroundStyle(palette.subtle)
        }.padding(11).frame(maxWidth: .infinity, alignment: .leading)
          .background(palette.card, in: RoundedRectangle(cornerRadius: 11))
          .overlay { RoundedRectangle(cornerRadius: 11).stroke(palette.line, lineWidth: 0.8) }
          .shadow(color: .black.opacity(0.05), radius: 2, y: 1)
      }.buttonStyle(ContactPressStyle())
    }
  }
  private var favoriteStrip: some View {
    VStack(alignment: .leading, spacing: 6) {
      HStack(spacing: 5) {
        Image(systemName: "star.fill").foregroundStyle(palette.blue)
        caption("FAVORITES (\(min(6, favorites.count)))")
      }.padding(.horizontal, 15)
      if favorites.isEmpty {
        Text("Your favorite contacts will appear here.").font(.subheadline).foregroundStyle(palette.subtle)
          .padding(.horizontal, 15).padding(.bottom, 2)
      } else {
        favoriteSlots(Array(favorites.prefix(6)), showOrder: false).padding(.horizontal, 15)
      }
    }
  }
  private func favoriteSlot(_ row: HomeContact, number: Int?, compact: Bool) -> some View {
    Button { select(row) } label: {
      VStack(spacing: 4) {
        avatar(row, size: compact ? 46 : 50).overlay(alignment: .bottomTrailing) {
          if number != nil {
            ContactGlyph(name: "star.fill", size: 12, color: favoriteGold).padding(1).background(palette.paper, in: Circle())
          }
        }
        Text(row.name).font(.caption).lineLimit(compact ? 2 : 4).multilineTextAlignment(.center)
        if let number { Text("Speed Dial \(number)").font(.caption2).foregroundStyle(palette.subtle).multilineTextAlignment(.center) }
      }.frame(width: compact ? 48 : 76).frame(minHeight: 44, alignment: .top)
    }.buttonStyle(ContactPressStyle()).accessibilityLabel((number == nil ? "Favorite " : "Speed Dial \(number ?? 0), ") + row.name)
      .simultaneousGesture(LongPressGesture().onEnded { _ in if number != nil && row.local != nil { pinChoiceID = row.id } })
  }

  private func scrollingFavoriteSlots(_ rows: [HomeContact], showOrder: Bool) -> some View {
    ScrollView(.horizontal, showsIndicators: false) {
      HStack(alignment: .top, spacing: 9) {
        ForEach(Array(rows.enumerated()), id: \.offset) { item in
          favoriteSlot(item.element, number: showOrder ? item.offset + 1 : nil, compact: false)
        }
      }
    }.frame(maxWidth: .infinity, alignment: .leading)
  }

  @ViewBuilder private func favoriteSlots(_ rows: [HomeContact], showOrder: Bool) -> some View {
    if textSize.isAccessibilitySize {
      scrollingFavoriteSlots(rows, showOrder: showOrder)
    } else {
      ViewThatFits(in: .horizontal) {
        HStack(alignment: .top, spacing: 7) {
          ForEach(Array(rows.enumerated()), id: \.offset) { item in
            favoriteSlot(item.element, number: showOrder ? item.offset + 1 : nil, compact: true)
          }
        }.fixedSize(horizontal: true, vertical: false)
        scrollingFavoriteSlots(rows, showOrder: showOrder)
      }.frame(maxWidth: .infinity, alignment: .leading)
    }
  }

  private func caption(_ label: String) -> some View { Text(label).font(.caption.weight(.medium)).foregroundStyle(palette.subtle) }
  private func iconButton(_ system: String, _ label: String, action: @escaping () -> Void) -> some View {
    Button(action: action) {
      ContactGlyph(name: system, size: 19, color: palette.ink).frame(minWidth: 44, minHeight: 44)
        .contentShape(Rectangle())
    }.buttonStyle(ContactPressStyle()).accessibilityLabel(label)
  }
  private func avatar(_ row: HomeContact, size: CGFloat) -> some View {
    ZStack {
      Circle().fill(monogramColors(row).0)
      if let data = row.avatar, let image = UIImage(data: data) {
        Image(uiImage: image).resizable().scaledToFill()
      } else { Text(row.initials).font(.system(size: size * 0.39, weight: .semibold)).foregroundStyle(monogramColors(row).1) }
    }.frame(width: size, height: size).clipShape(Circle()).accessibilityHidden(true)
  }
  private func monogramColors(_ row: HomeContact) -> (Color, Color) {
    let index = row.name.unicodeScalars.reduce(0) { ($0 + Int($1.value)) % 4 }
    if palette.dark {
      let backgrounds: [Color] = [palette.selected, Color(red: 0.20, green: 0.29, blue: 0.24), Color(red: 0.31, green: 0.26, blue: 0.19), Color(red: 0.27, green: 0.23, blue: 0.35)]
      let inks: [Color] = [palette.blue, Color(red: 0.65, green: 0.85, blue: 0.72), Color(red: 0.96, green: 0.82, blue: 0.58), Color(red: 0.82, green: 0.75, blue: 0.98)]
      return (backgrounds[index], inks[index])
    }
    let backgrounds: [Color] = [Color(red: 0.79, green: 0.87, blue: 0.96), Color(red: 0.82, green: 0.92, blue: 0.85), Color(red: 0.98, green: 0.89, blue: 0.70), Color(red: 0.91, green: 0.86, blue: 0.96)]
    let inks: [Color] = [Color(red: 0.16, green: 0.33, blue: 0.57), Color(red: 0.16, green: 0.40, blue: 0.30), Color(red: 0.48, green: 0.32, blue: 0.09), Color(red: 0.42, green: 0.26, blue: 0.61)]
    return (backgrounds[index], inks[index])
  }
  private var favoriteGold: Color { Color(red: 0.78, green: 0.52, blue: 0.13) }
  private func select(_ row: HomeContact) {
    guard pinChoiceID == nil else { return }
    if page == .search { rememberSearch() }
    searchFocus = nil
    requestSearchFocus = false
    if let person = row.local { path.append(person.id) }
    else if let contact = row.device, device.permits(contact.id) {
      interactionMemory.remember(row.id, on: page)
      deviceSelection = contact
      openPage(.deviceDetail)
    }
  }
  private func open(_ scheme: String, number: String) {
    guard let url = URL(string: scheme + ":" + number) else { return }
    openURL(url) { accepted in if !accepted { book.message = "No app accepted this action." } }
  }
  private var localNameCollisions: Set<UUID> {
    let buckets = Dictionary(grouping: book.people, by: \.name)
    return Set(buckets.values.filter { $0.count > 1 }.flatMap { $0.map(\.id) })
  }
  private func contactRow(_ row: HomeContact, suffixes: [UUID: String], collisions: Set<UUID>) -> some View {
    let suffix = row.local.flatMap { suffixes[$0.id] }
    let collision = row.local.map { collisions.contains($0.id) } ?? false
    let detailContext = [row.phone, row.organization, row.labels.joined(separator: " · ")].filter { !$0.isEmpty }.joined(separator: " · ")
    let caption = collision ? (row.local.map(Directory.listCaption) ?? "") : (detailContext.isEmpty ? (row.local.map(Directory.listCaption) ?? "") : detailContext)
    let spokenSuffix = suffix.map { "Phone ends in " + $0.map { String($0) }.joined(separator: " ") }
    let sourceLabel = row.local != nil ? "Grapsee local" : "Device · read-only"
    let spoken = ([row.name, caption, sourceLabel] + (spokenSuffix.map { [$0] } ?? [])).joined(separator: ", ")
    return Group {
      if textSize.isAccessibilitySize {
        // Reserve the entire row width for the identity button. Communication
        // actions remain separately reachable and never squeeze its text.
        VStack(alignment: .leading, spacing: 4) {
          identityButton(row, caption: caption, suffix: suffix, sourceLabel: sourceLabel, spoken: spoken, expanded: true)
          if let number = row.number {
            HStack(spacing: 12) {
              contactActions(row, number: number)
              Spacer(minLength: 0)
            }
            .padding(.bottom, 4)
          }
        }
      } else {
        HStack(spacing: 6) {
          identityButton(row, caption: caption, suffix: suffix, sourceLabel: sourceLabel, spoken: spoken, expanded: false)
          if let number = row.number { contactActions(row, number: number) }
        }
      }
    }
    .padding(.leading, 15).padding(.trailing, textSize.isAccessibilitySize ? 15 : 28)
    .frame(minHeight: 47)
    .overlay(alignment: .bottomTrailing) { Rectangle().fill(palette.line).frame(height: 0.6).padding(.leading, 60) }
  }

  private func identityButton(_ row: HomeContact, caption: String, suffix: String?, sourceLabel: String, spoken: String, expanded: Bool) -> some View {
    Button { select(row) } label: {
      Group {
        if expanded {
          VStack(alignment: .leading, spacing: 4) {
            HStack(alignment: .top, spacing: 8) {
              contactAvatar(row)
              contactName(row).font(.headline).fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            contactSupportingText(caption, suffix: suffix, sourceLabel: sourceLabel)
          }.frame(maxWidth: .infinity, alignment: .leading)
        } else {
          HStack(alignment: .center, spacing: 11) {
            contactAvatar(row)
            VStack(alignment: .leading, spacing: 2) {
              HStack(alignment: .firstTextBaseline, spacing: 4) {
                contactName(row).font(.subheadline.weight(.semibold)).fixedSize(horizontal: false, vertical: true)
                if page == .favorites && row.favorite { ContactGlyph(name: "star.fill", size: 11, color: favoriteGold) }
                Spacer(minLength: 0)
                Text(row.local != nil ? "Local" : "Device").font(.caption2.weight(.medium)).foregroundStyle(palette.subtle).accessibilityHidden(true)
              }
              compactSupportingText(caption, suffix: suffix)
            }
            Spacer(minLength: 0)
          }
        }
      }.padding(.vertical, 7).contentShape(Rectangle())
    }.buttonStyle(ContactPressStyle())
      .accessibilityLabel(spoken).accessibilityValue(row.id).accessibilityIdentifier("person-" + row.name)
      .simultaneousGesture(LongPressGesture().onEnded { _ in
        if page == .favorites && row.local != nil { pinChoiceID = row.id }
      })
  }

  private func contactName(_ row: HomeContact) -> Text {
    let needle = query.cleaned
    guard page == .search, !needle.isEmpty,
          let range = row.name.range(of: needle, options: [.caseInsensitive, .diacriticInsensitive]) else { return Text(row.name) }
    return Text(String(row.name[..<range.lowerBound]))
      + Text(String(row.name[range])).foregroundColor(palette.blue).bold()
      + Text(String(row.name[range.upperBound...]))
  }
  @ViewBuilder private func compactSupportingText(_ caption: String, suffix: String?) -> some View {
    if !caption.isEmpty {
      Text(caption).font(.caption).foregroundStyle(palette.subtle)
        .lineLimit(suffix == nil ? (page == .search ? 2 : 1) : nil)
        .fixedSize(horizontal: false, vertical: true)
    }
    if let suffix { Text("Phone ends in " + suffix).font(.caption).foregroundStyle(palette.subtle).fixedSize(horizontal: false, vertical: true) }
  }

  private func contactAvatar(_ row: HomeContact) -> some View {
    avatar(row, size: 34).overlay(alignment: .bottomTrailing) {
      if row.favorite { ContactGlyph(name: "star.fill", size: 11, color: favoriteGold).padding(1).background(palette.paper, in: Circle()) }
    }
  }

  @ViewBuilder private func contactSupportingText(_ caption: String, suffix: String?, sourceLabel: String) -> some View {
    if !caption.isEmpty {
      Text(caption).font(.subheadline).foregroundStyle(palette.subtle).fixedSize(horizontal: false, vertical: true)
    }
    if let suffix {
      Text("Phone ends in " + suffix).font(.caption).foregroundStyle(palette.subtle).fixedSize(horizontal: false, vertical: true)
    }
    Text(sourceLabel).font(.caption2).foregroundStyle(palette.subtle).fixedSize(horizontal: false, vertical: true)
  }

  @ViewBuilder private func contactActions(_ row: HomeContact, number: String) -> some View {
    iconButton("phone", "Call " + row.name) {
      if row.device != nil || (row.local?.numbers.count ?? 0) > 1 { select(row) } else { open("tel", number: number) }
    }
    iconButton("bubble.left", "Message " + row.name) {
      if row.device != nil || (row.local?.numbers.count ?? 0) > 1 { select(row) } else { open("sms", number: number) }
    }
  }

  private var tabBar: some View {
    Group {
      if textSize.isAccessibilitySize {
        ScrollView(.horizontal, showsIndicators: true) {
          HStack(spacing: 8) { tabItems }.padding(.horizontal, 12)
        }.fixedSize(horizontal: false, vertical: true)
      } else {
        HStack(spacing: 0) { tabItems }
      }
    }.padding(.top, 5).padding(.bottom, 2).background(palette.background)
      .overlay(alignment: .top) { Rectangle().fill(palette.line).frame(height: 0.7) }
  }

  @ViewBuilder private var tabItems: some View {
    tab("Favorites", page == .favorites ? "star.fill" : "star", page == .favorites) { navigate(.favorites) }
    tab("Contacts", "person.crop.rectangle.fill", [.home,.search,.card].contains(page)) { navigate(.home) }
    tab("Groups", "person.2", page == .groups) { navigate(.groups) }
    tab("Fix & Manage", "briefcase", [.manage,.duplicates,.backup,.deleted].contains(page)) { navigate(.manage) }
    tab("Settings", "gearshape", false) { openPage(.account) }
  }

  @ViewBuilder private func selectedTabGlyph(_ name: String, selected: Bool) -> some View {
    if selected && name == "person.crop.rectangle.fill" {
      Image(systemName: "person.crop.rectangle.fill").font(.system(size: 22, weight: .medium)).foregroundStyle(palette.blue).accessibilityHidden(true)
    } else if selected && name == "person.2" {
      Image(systemName: "person.2.fill").font(.system(size: 22, weight: .medium)).foregroundStyle(palette.blue).accessibilityHidden(true)
    } else if selected && name == "briefcase" {
      Image(systemName: "briefcase.fill").font(.system(size: 22, weight: .medium)).foregroundStyle(palette.blue).accessibilityHidden(true)
    } else { ContactGlyph(name: name, size: 21, color: selected ? palette.blue : palette.subtle) }
  }
  private func tab(_ title: String, _ icon: String, _ selected: Bool, action: @escaping () -> Void) -> some View {
    Button(action: action) {
      if textSize.isAccessibilitySize {
        HStack(spacing: 6) {
          selectedTabGlyph(icon, selected: selected)
          Text(title).font(.caption2).fixedSize(horizontal: true, vertical: true)
        }.padding(.horizontal, 8).frame(minHeight: 44)
      } else {
        VStack(spacing: 3) {
          selectedTabGlyph(icon, selected: selected)
          Text(title).font(.caption2).lineLimit(2).multilineTextAlignment(.center)
        }.frame(maxWidth: .infinity, minHeight: 44)
      }
    }.buttonStyle(ContactPressStyle()).foregroundStyle(selected ? palette.blue : palette.subtle)
      .accessibilityLabel(title).accessibilityAddTraits(selected ? .isSelected : [])
  }

  private func applyDefaultSource() { source = defaultSource == "local" ? .local : .all }
  private func navigate(_ target: DirectoryPage) {
    interactionMemory.clear()
    path = []; pageTrail = []; page = target; filter = .all; query = ""; scope = .all
    if target == .home { applyDefaultSource() }
    else if target == .groups { source = .all }
    searchFocus = nil
    requestSearchFocus = false
  }
  private func openPage(_ target: DirectoryPage) {
    if page == target { return }
    path = []
    searchFocus = nil
    requestSearchFocus = false
    managementQuery = ""
    pageTrail.append(page)
    page = target
  }
  private func returnPage() {
    path = []
    managementQuery = ""
    if let previous = pageTrail.popLast() {
      interactionMemory.requestReturn(to: previous)
      page = previous
    } else { navigate(.home) }
  }
  private func closeDeviceDetails() {
    deviceSelection = nil
    if page == .deviceDetail { returnPage() }
  }
  private func withoutMotion(_ changes: () -> Void) {
    var transaction = Transaction(animation: nil)
    transaction.disablesAnimations = true
    withTransaction(transaction, changes)
  }
  private func clearDirectoryInteraction() {
    interactionMemory.clear()
    recentSearches = []; query = ""; managementQuery = ""; groupQuery = ""
    groupSearchVisible = false; searchFocus = nil; requestSearchFocus = false
    if case .deviceGroup = filter { filter = .all }
    pinChoiceID = nil
  }
  private func marker(_ id: String, space: String) -> some View {
    GeometryReader { geometry in
      let frame = geometry.frame(in: .named(space))
      Color.clear.preference(key: ScrollMarkerKey.self, value: [ScrollMarker(id: id, top: frame.minY, bottom: frame.maxY)])
    }.allowsHitTesting(false).accessibilityHidden(true)
  }
  private func recordMarkers(_ markers: [ScrollMarker], rows: [HomeContact], height: CGFloat, page: DirectoryPage) {
    // Preference updates can arrive after a snapshot has been revoked. Only
    // record locally available or currently permitted identities.
    let markerIDs = Set(markers.map(\.id))
    let validIDs = Set(rows.lazy.filter { row in
      markerIDs.contains(row.id) && (row.local != nil || row.device.map { device.permits($0.id) } == true)
    }.map(\.id))
    interactionMemory.record(markers.filter { $0.id == "directory-start" || validIDs.contains($0.id) },
                             height: height, page: page)
  }
  private func restoreScroll(_ page: DirectoryPage, rows: [HomeContact], proxy: ScrollViewProxy) {
    guard let remembered = interactionMemory.take(for: page) else { return }
    let allowed = remembered == "directory-start" || rows.contains { row in
      row.id == remembered && (row.local != nil || row.device.map { device.permits($0.id) } == true)
    }
    withoutMotion { proxy.scrollTo(allowed ? remembered : "directory-start", anchor: .top) }
  }
  private func cleanMetadata() {
    let active = Set(book.people.map { $0.id.uuidString })
    if !personalCard.isEmpty && !active.contains(personalCard) { personalCard = "" }
    let eligible = Set(book.people.filter(\.favorite).map { "local:" + $0.id.uuidString })
    var seen = Set<String>()
    pinStorage = pinStorage.split(separator: ",").map(String.init).filter { eligible.contains($0) && seen.insert($0).inserted }.prefix(6).joined(separator: ",")
  }
  private func rememberSearch() {
    let value = query.cleaned
    if !value.isEmpty { recentSearches = Array(([value] + recentSearches.filter { $0 != value }).prefix(8)) }
  }
  private func pageHeader<Actions: View>(_ title: String, _ subtitle: String? = nil, @ViewBuilder actions: () -> Actions) -> some View {
    HStack(spacing: 6) {
      iconButton("chevron.left", "Back") {
        if !pageTrail.isEmpty { returnPage() }
        else { navigate(page == .duplicates || page == .backup || page == .deleted ? .manage : .home) }
      }
      VStack(alignment: .leading, spacing: 2) {
        Text(title).font(.title2.weight(.semibold)).fixedSize(horizontal: false, vertical: true)
        if let subtitle { Text(subtitle).font(.subheadline).foregroundStyle(palette.subtle) }
      }
      Spacer(minLength: 1)
      actions()
    }.padding(.horizontal, 10).padding(.vertical, 10)
  }
  private func sectionTitle(_ title: String) -> some View {
    caption(title).padding(.top, 5).frame(maxWidth: .infinity, alignment: .leading)
  }
  private func sheetCard<Content: View>(@ViewBuilder content: () -> Content) -> some View {
    VStack(alignment: .leading, spacing: 0, content: content)
      .frame(maxWidth: .infinity, alignment: .leading)
      .background(palette.paper, in: RoundedRectangle(cornerRadius: 11))
      .overlay { RoundedRectangle(cornerRadius: 11).stroke(palette.line, lineWidth: 0.8) }
      .shadow(color: .black.opacity(0.035), radius: 2, y: 1)
  }
  private func lazySheetCard<Content: View>(@ViewBuilder content: () -> Content) -> some View {
    LazyVStack(alignment: .leading, spacing: 0, content: content)
      .frame(maxWidth: .infinity, alignment: .leading)
      .background(palette.paper, in: RoundedRectangle(cornerRadius: 11))
      .overlay { RoundedRectangle(cornerRadius: 11).strokeBorder(palette.line, lineWidth: 0.8).allowsHitTesting(false) }
      .shadow(color: .black.opacity(0.035), radius: 2, y: 1)
  }
  private func lineRow(_ icon: String, _ title: String, _ subtitle: String, action: (() -> Void)? = nil) -> some View {
    Button { action?() } label: {
      HStack(spacing: 12) {
        ContactGlyph(name: icon, size: 18, color: palette.ink).frame(width: 24)
        VStack(alignment: .leading, spacing: 3) {
          Text(title).font(.subheadline.weight(.semibold)).fixedSize(horizontal: false, vertical: true)
          Text(subtitle).font(.caption).foregroundStyle(palette.subtle).fixedSize(horizontal: false, vertical: true)
        }
        Spacer(minLength: 4)
        if action != nil { Image(systemName: "chevron.right").foregroundStyle(palette.subtle) }
      }.padding(.horizontal, 11).padding(.vertical, 7).frame(minHeight: 46).contentShape(Rectangle())
    }.buttonStyle(ContactPressStyle()).disabled(action == nil)
      .overlay(alignment: .bottom) { Rectangle().fill(palette.line).frame(height: 0.6).padding(.leading, 48) }
  }
  private func pill(_ title: String, selected: Bool = false, action: @escaping () -> Void) -> some View {
    Button(action: action) {
      Text(title).font(.subheadline.weight(.medium)).padding(.horizontal, 11).padding(.vertical, 8)
        .background(selected ? palette.selected : palette.card, in: Capsule())
        .overlay { Capsule().stroke(selected ? Color.clear : palette.line, lineWidth: 0.8) }
        .foregroundStyle(selected ? palette.blue : palette.ink)
    }.buttonStyle(ContactPressStyle())
  }
  private var scopedRows: [HomeContact] {
    let queryKey = query.cleaned.folded
    let rows = sourced.filter { row in matchesScope(row, queryKey: queryKey) }
    return rows.sorted(by: scopeOrder)
  }

  private func scopeOrder(_ first: HomeContact, _ second: HomeContact) -> Bool {
    let comparison = first.name.localizedStandardCompare(second.name)
    if comparison == .orderedSame { return first.id < second.id }
    return descending ? comparison == .orderedDescending : comparison == .orderedAscending
  }

  private func matchesScope(_ row: HomeContact, queryKey: String) -> Bool {
    if scope == .favorites && !row.favorite { return false }
    let numbers: [String] = row.local?.numbers ?? row.device?.numbers ?? []
    let emails: [String] = row.local?.addresses ?? row.device?.emails ?? []
    var fields: [String] = []
    var phoneFields: [String] = []
    switch scope {
    case .phone:
      fields = numbers
      phoneFields = numbers
    case .email:
      fields = emails
    case .company:
      fields = [row.organization] + (row.local?.workContext ?? [])
    case .notes:
      fields = [row.local?.note ?? ""]
    case .all, .favorites:
      fields = [row.name, row.organization]
      fields.append(contentsOf: row.local?.additionalProfileFields ?? [])
      fields.append(contentsOf: row.labels)
      fields.append(contentsOf: numbers)
      fields.append(contentsOf: emails)
      phoneFields = numbers
    }
    return Directory.matches(fields, phoneNumbers: phoneFields, query: queryKey)
  }

  private var searchPage: some View {
    let rows = scopedRows
    let suffixes = Directory.listPhoneSuffixes(rows.compactMap(\.local))
    let collisions = localNameCollisions
    let matched = rows.filter { !$0.labels.isEmpty }
    let space = "contacts-search-scroll"
    return VStack(spacing: 8) {
      HStack(spacing: 4) {
        iconButton("chevron.left", "Back") { rememberSearch(); navigate(.home) }
        searchBar
      }.padding(.horizontal, 10).padding(.top, 14)
      ScrollView(.horizontal, showsIndicators: false) {
        HStack(spacing: 8) { ForEach(SearchScope.allCases, id: \.self) { value in
          pill(value.rawValue, selected: value == scope) { scope = value }
        }}.padding(.horizontal, 15)
      }
      GeometryReader { viewport in
        ScrollViewReader { proxy in
        ScrollView {
        LazyVStack(alignment: .leading, spacing: 12) {
          sectionTitle("RECENT SEARCHES").id("directory-start").background(marker("directory-start", space: space))
          if recentSearches.isEmpty { Text("No recent searches").foregroundStyle(palette.subtle).font(.subheadline) }
          ScrollView(.horizontal, showsIndicators: false) {
            HStack { ForEach(recentSearches, id: \.self) { value in
              HStack(spacing: 5) {
                Button(value) { query = value }.buttonStyle(ContactPressStyle())
                Button { recentSearches.removeAll { $0 == value } } label: {
                  Image(systemName: "xmark").font(.caption)
                }.buttonStyle(ContactPressStyle()).accessibilityLabel("Remove search " + value)
              }.padding(8).overlay { Capsule().stroke(palette.line) }
            }}
          }
          sectionTitle("MATCHING CONTACTS (\(rows.count))")
          lazySheetCard {
            if rows.isEmpty { Text("No matching contacts").padding(15) }
            ForEach(rows) { row in
              contactRow(row, suffixes: suffixes, collisions: collisions)
                .id(row.id).background(marker(row.id, space: space))
            }
          }
          sectionTitle("SEARCH RESULTS FROM LABELS")
          lazySheetCard {
            if matched.isEmpty { Text("No matching labels").padding(15).foregroundStyle(palette.subtle) }
            ForEach(matched) { row in lineRow("tag", row.labels.joined(separator: " · ") + " > " + row.name, "Contact") { select(row) } }
          }
        }.padding(15)
        }.coordinateSpace(name: space)
          .onPreferenceChange(ScrollMarkerKey.self) { marks in
            if page == .search && scenePhase == .active { recordMarkers(marks, rows: rows, height: viewport.size.height, page: .search) }
          }
          .onAppear { restoreScroll(.search, rows: rows, proxy: proxy) }
          .scrollDismissesKeyboard(.interactively)
        }
      }
    }.onAppear {
      if requestSearchFocus { requestSearchFocus = false; searchFocus = .search }
    }
  }
  private var pinned: [HomeContact] {
    let keys = pinStorage.split(separator: ",").map(String.init)
    let rows = favorites
    return keys.compactMap { key in rows.first { $0.id == key } }
  }
  private var favoritesPage: some View {
    let rows = favorites
    let pinnedRows = pinned
    let pinnedIDs = Set(pinnedRows.map(\.id))
    let list = rows.filter { row in
      let matches = row.local.map { localMatches($0, query: query) } ?? false
      switch filter {
      case .favorites: return matches && pinnedIDs.contains(row.id)
      case .group(let name): return matches && row.labels.contains(name)
      default: return matches
      }
    }
    let suffixes = Directory.listPhoneSuffixes(list.compactMap(\.local))
    let collisions = localNameCollisions
    let space = "contacts-favorites-scroll"
    return VStack(spacing: 8) {
      HStack(spacing: 10) {
        if !pageTrail.isEmpty { iconButton("chevron.left", "Back", action: returnPage) }
        else {
          Button { openPage(.account) } label: { Image(systemName: "person.crop.circle.fill").font(.largeTitle).foregroundStyle(palette.subtle) }.buttonStyle(ContactPressStyle()).accessibilityLabel("Account & Settings").accessibilityIdentifier("account-avatar")
        }
        VStack(alignment: .leading) {
          Text("Favorites").font(.title2.bold())
          Text("\(rows.count) starred contacts").font(.subheadline).foregroundStyle(palette.subtle)
        }
        Spacer()
        iconButton("plus", "Add favorite") { openPage(.favoriteManagement) }
        iconButton("arrow.up.arrow.down", "Manage speed dial") { openPage(.pinManagement) }
      }.padding(.horizontal, 15).padding(.vertical, 12)
      searchBar.padding(.horizontal, 15)
      ScrollView(.horizontal, showsIndicators: false) {
        HStack {
          pill("All Favorites (\(rows.count))", selected: filter == .all) { filter = .all }
          pill("Speed Dial (\(pinnedRows.count))", selected: filter == .favorites) { filter = .favorites }
          ForEach(groups, id: \.self) { name in
            pill("\(name) (\(rows.filter { $0.labels.contains(name) }.count))", selected: filter == .group(name)) { filter = .group(name) }
          }
        }.padding(.horizontal, 15)
      }
      GeometryReader { viewport in
        ScrollViewReader { proxy in
        ScrollView {
        LazyVStack(alignment: .leading, spacing: 12) {
          sectionTitle("PINNED SPEED DIAL (\(pinnedRows.count)) ★").id("directory-start").background(marker("directory-start", space: space))
          if pinnedRows.isEmpty { Text("Press and hold a favorite to pin it.").font(.subheadline).foregroundStyle(palette.subtle) }
          favoriteSlots(pinnedRows, showOrder: true)
          sectionTitle("ALL FAVORITES (\(list.count))")
          lazySheetCard {
            if list.isEmpty { Text("No favorites here").padding(15) }
            ForEach(list) { row in
              contactRow(row, suffixes: suffixes, collisions: collisions)
                .id(row.id).background(marker(row.id, space: space))

            }
          }
        }.padding(15)
        }.coordinateSpace(name: space)
          .onPreferenceChange(ScrollMarkerKey.self) { marks in
            if page == .favorites && scenePhase == .active { recordMarkers(marks, rows: list, height: viewport.size.height, page: .favorites) }
          }
          .onAppear { restoreScroll(.favorites, rows: list, proxy: proxy) }
          .scrollDismissesKeyboard(.interactively)
        }
      }
    }
  }
  private func togglePin(_ row: HomeContact) {
    guard row.local != nil, row.favorite else { return }
    var keys = pinned.map(\.id)
    if keys.contains(row.id) { keys.removeAll { $0 == row.id } }
    else if keys.count < 6 { keys.append(row.id) }
    else { book.message = "Six speed-dial slots are already filled."; return }
    pinStorage = keys.joined(separator: ",")
  }
  private func featuredGroupCard(_ name: String) -> some View {
    let rows = name == "Favorites" ? favorites : filtered(.group(name))
    let glyph = name == "Family" ? "house" : name == "Work" ? "briefcase" : name == "Favorites" ? "star.fill" : "person.2"
    let ink = name == "Favorites" ? favoriteGold : (name == "Friends" ? Color(red: 0.51, green: 0.31, blue: 0.72) : palette.blue)
    return Button {
      if name == "Favorites" { navigate(.favorites) }
      else { navigate(.home); filter = .group(name) }
    } label: {
      HStack(spacing: 7) {
        ContactGlyph(name: glyph, size: 16, color: ink)
          .frame(width: 27, height: 27).background(ink.opacity(0.13), in: Circle())
        VStack(alignment: .leading, spacing: 2) {
          Text(name).font(.subheadline.weight(.semibold))
          Text("\(rows.count) contacts").font(.caption).foregroundStyle(palette.subtle)
        }.fixedSize(horizontal: false, vertical: true)
        Spacer(minLength: 0)
        if !textSize.isAccessibilitySize && !rows.isEmpty {
          HStack(spacing: -5) {
            ForEach(Array(rows.prefix(3))) { row in avatar(row, size: 16).overlay { Circle().stroke(palette.paper, lineWidth: 1) } }
          }
        }
        ContactGlyph(name: "chevron.right", size: 10, color: palette.subtle)
      }.padding(9).frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
        .background(palette.paper, in: RoundedRectangle(cornerRadius: 11))
        .overlay { RoundedRectangle(cornerRadius: 11).strokeBorder(palette.line, lineWidth: 0.7).allowsHitTesting(false) }
        .shadow(color: .black.opacity(0.035), radius: 1, y: 1)
    }.buttonStyle(ContactPressStyle())
  }

  private func groupListRow(_ name: String, sourceLabel: String, count: Int, action: @escaping () -> Void) -> some View {
    Button(action: action) {
      HStack(spacing: 10) {
        ContactGlyph(name: "tag", size: 19, color: palette.ink).frame(width: 24)
        VStack(alignment: .leading, spacing: 2) {
          Text(name).font(.subheadline.weight(.semibold)).fixedSize(horizontal: false, vertical: true)
          Text("\(count) members · " + sourceLabel).font(.caption).foregroundStyle(palette.subtle).fixedSize(horizontal: false, vertical: true)
        }
        Spacer(minLength: 0)
        if !textSize.isAccessibilitySize { Text("\(count)").font(.subheadline).foregroundStyle(palette.subtle).accessibilityHidden(true) }
        ContactGlyph(name: "chevron.right", size: 11, color: palette.subtle)
      }.padding(.horizontal, 11).padding(.vertical, 7).frame(minHeight: 44).contentShape(Rectangle())
    }.buttonStyle(ContactPressStyle())
      .overlay(alignment: .bottom) { Rectangle().fill(palette.line).frame(height: 0.65).padding(.leading, 44).allowsHitTesting(false) }
  }

  private var groupsPage: some View {
    VStack(spacing: 0) {
      pageHeader("Groups & Labels", "\(groups.count) labels · \(all.count) contacts") {
        iconButton("plus", "Create label") { beginLabelForm() }
        iconButton("magnifyingglass", "Search labels") { groupSearchVisible.toggle(); if !groupSearchVisible { groupQuery = "" } }
      }
      ScrollView {
        VStack(alignment: .leading, spacing: 12) {
          if groupSearchVisible { TextField("Search labels", text: $groupQuery).padding(11).background(palette.paper, in: RoundedRectangle(cornerRadius: 9)) }
          ScrollView(.horizontal, showsIndicators: false) {
            HStack {
              pill("All sources", selected: source == .all) { source = .all }
              pill("Local (\(book.people.count))", selected: source == .local) { source = .local }
              pill("Device (\(device.people.count))", selected: source == .device) { source = .device }
            }
          }
          sectionTitle("FEATURED GROUPS")
          LazyVGrid(columns: textSize.isAccessibilitySize ? [GridItem(.flexible())] : [GridItem(.flexible()), GridItem(.flexible())], spacing: 10) {
            ForEach(["Family", "Work", "Favorites", "Friends"].filter { $0 == "Favorites" || (source != .device && groups.contains($0)) }, id: \.self) { name in
              featuredGroupCard(name)
            }
          }
          let list = source == .device ? [] : groups.filter { groupQuery.isEmpty || $0.folded.contains(groupQuery.folded) }
          let deviceList = source == .local ? [] : deviceGroups.filter { groupQuery.isEmpty || $0.folded.contains(groupQuery.folded) }
          sectionTitle("LOCAL LABELS & LISTS (\(list.count))")
          sheetCard {
            ForEach(list, id: \.self) { name in
              groupListRow(name, sourceLabel: "Local label", count: book.people.filter { ($0.labels ?? []).contains(name) }.count) {
                navigate(.home); source = .local; filter = .group(name)
              }
            }
            groupListRow("Unlabeled Contacts", sourceLabel: "Contacts without any label", count: filtered(.unlabeled).count) {
              let previousSource = source
              navigate(.home); source = previousSource; filter = .unlabeled
            }
          }
          if !deviceList.isEmpty {
            sectionTitle("DEVICE GROUPS · READ ONLY")
            sheetCard { ForEach(deviceList, id: \.self) { name in
              groupListRow(name, sourceLabel: "Device group · read only", count: device.people.filter { $0.labels.contains(name) }.count) {
                navigate(.home); source = .device; filter = .deviceGroup(name)
              }
            } }
          }
          sectionTitle("ACTIONS")
          sheetCard {
            lineRow("plus", "Create New Label", "Organize local contacts into lists") { beginLabelForm() }
            lineRow("gearshape", "Manage Labels & Group Rules", "Assign local contacts to labels") { openPage(.labelManagement) }
              .accessibilityIdentifier("contacts-groups-manage-labels")
          }
        }.padding(15)
      }
    }
  }
  private var cardPage: some View {
    Group {
      if let myCard {
        LocalContactDestination(id: myCard.id, myCard: true, edit: { draft = DraftRoute(person: $0, isNew: false) },
          deleted: { if pageTrail.isEmpty { navigate(.home) } else { returnPage() } }, footer: AnyView(EmptyView()), back: { returnPage() }, chooseCard: { openPage(.cardSelection) })
      } else {
        pageHeader("My Card") { iconButton("pencil", "Choose My Card") { openPage(.cardSelection) } }
        sheetCard { lineRow("person.crop.circle", "Set up My Card", "Choose your own local contact") { openPage(.cardSelection) } }.padding(15)
        Spacer()
      }
    }
  }
  private var managePage: some View {
    VStack(spacing: 0) {
      pageHeader("Fix & Manage") { iconButton("gearshape", "Account & Settings") { openPage(.account) } }
      ScrollView {
        VStack(alignment: .leading, spacing: 12) {
          sectionTitle("CONTACT TOOLS")
          sheetCard {
            lineRow("person.2.badge.plus", "Merge & Fix Duplicates", "Review local matching names") { openPage(.duplicates) }
            lineRow("arrow.up.arrow.down.circle", "Import, Export & Backup", "Transfer local contacts using files") { openPage(.backup) }
            lineRow("trash", "Recently Deleted", "\(book.trash.count) recoverable local contacts") { openPage(.deleted) }
          }
        }.padding(15)
      }
    }
  }
  private func canMerge(_ group: [Person]) -> Bool {
    let pins = Set(pinStorage.split(separator: ",").map(String.init))
    return LocalMaintenance.merge(group) != nil && !group.contains { pins.contains("local:" + $0.id.uuidString) || $0.id.uuidString == personalCard }
  }
  private var duplicatesPage: some View {
    let candidates = LocalMaintenance.duplicateGroups(book.people).filter { !ignored.contains($0[0].id.uuidString) }
    return VStack(spacing: 0) {
      pageHeader("Merge & Fix Duplicates") {
        iconButton("arrow.clockwise", "Rescan duplicates") { ignored = [] }
        iconButton("ellipsis", "Fix & Manage") { openPage(.manage) }
      }
      ScrollView {
        VStack(alignment: .leading, spacing: 12) {
          HStack(alignment: .top, spacing: 11) {
            ContactGlyph(name: "person.2", size: 24, color: palette.blue).frame(width: 31)
            VStack(alignment: .leading, spacing: 4) {
              Text("\(candidates.flatMap { $0 }.count) Duplicate Contacts Found").font(.headline)
              Text("\(candidates.count) matching-name groups. Review before merging shared numbers or emails.").font(.caption).foregroundStyle(palette.subtle)
            }
            Spacer(minLength: 0)
            if let first = candidates.first {
              Button { reviewDuplicates(first) } label: {
                Text("Review").font(.caption.weight(.semibold)).foregroundStyle(.white).padding(.horizontal, 10)
                  .frame(minHeight: 44).background(Color(red: 0.13, green: 0.34, blue: 0.76), in: RoundedRectangle(cornerRadius: 8))
              }.buttonStyle(ContactPressStyle()).accessibilityIdentifier("contacts-duplicate-review-first")
            }
          }.padding(12).frame(maxWidth: .infinity, alignment: .leading)
            .background(palette.selected.opacity(0.55), in: RoundedRectangle(cornerRadius: 11))
            .overlay { RoundedRectangle(cornerRadius: 11).strokeBorder(palette.blue.opacity(0.32), lineWidth: 0.7) }
          sectionTitle("DUPLICATE GROUPS TO REVIEW (\(candidates.count))")
          ForEach(Array(candidates.enumerated()), id: \.offset) { entry in
            let group = entry.element
            sheetCard {
              HStack {
                Text("Duplicate group \(entry.offset + 1) · Same name").font(.headline)
                Spacer()
                Button("Review") { reviewDuplicates(group) }
                  .buttonStyle(.borderedProminent)
              }.padding(10)
              ForEach(group) { person in
                Button { path.append(person.id) } label: {
                  HStack(spacing: 9) {
                    avatar(HomeContact(local: person, device: nil), size: 27)
                    VStack(alignment: .leading, spacing: 2) {
                      Text(person.name).font(.subheadline.weight(.semibold))
                      Text([person.phone, person.email, person.organization].filter { !$0.isEmpty }.joined(separator: " · ")).font(.caption).foregroundStyle(palette.subtle)
                    }
                    Spacer(minLength: 0)
                  }.padding(.horizontal, 10).padding(.vertical, 6).frame(minHeight: 44)
                }.buttonStyle(ContactPressStyle())
                Divider().background(palette.line)
              }
              HStack {
                Button("View detail comparison") { reviewDuplicates(group) }.font(.caption.weight(.medium))
                Spacer()
                Button("Ignore") { ignored.insert(group[0].id.uuidString) }
              }.padding(12)
            }
          }
          sectionTitle("OTHER RECOMMENDATIONS")
          sheetCard {
            lineRow("exclamationmark.circle", "Incomplete Contacts (\(book.people.filter { $0.numbers.isEmpty && $0.addresses.isEmpty }.count))", "Contacts without a phone or email") { navigate(.home) }
            lineRow("checkmark.seal", "Format Phone Numbers", "Existing numbers are preserved; edit explicitly")
            lineRow("clock", "Rarely Contacted", "Interaction history is not available on iPhone")
          }
        }.padding(15)
      }
    }
  }
  private func reviewDuplicates(_ group: [Person]) {
    comparisonIDs = Set(group.map(\.id))
    openPage(.duplicateComparison)
  }

  private func comparisonFields(_ person: Person) -> [(String, String)] {
    [
      ("Organization", person.organization), ("Job title", person.title ?? ""),
      ("Department", person.department ?? ""), ("Phone numbers", person.numbers.joined(separator: "\n")),
      ("Email addresses", person.addresses.joined(separator: "\n")), ("Birthday", person.birthday ?? ""),
      ("Website", person.website ?? ""), ("Address", person.address ?? ""), ("Notes", person.note),
      ("Labels", (person.labels ?? []).joined(separator: " · ")), ("Favorite", person.favorite ? "Yes" : "No")
    ]
  }

  private var duplicateComparisonPage: some View {
    let group = book.people.filter { comparisonIDs.contains($0.id) }.sorted { $0.id.uuidString < $1.id.uuidString }
    let canCombine = group.count == comparisonIDs.count && canMerge(group)
    return settingsScreen("Compare Duplicates") {
      settingsGroup("Review") {
        settingsRow(canCombine ? "Compatible local records" : "Separate review required",
                    canCombine ? "A shared identity and compatible profile fields allow a confirmed merge." : "Conflicting fields, missing shared identity, changed records or profile/pin selections prevent a safe merge.",
                    icon: "person.2", id: "contacts-comparison-status")
      }
      ForEach(Array(group.enumerated()), id: \.offset) { entry in
        let person = entry.element
        settingsGroup("Record \(entry.offset + 1) · Local") {
          settingsRow(person.name, "Private Grapsee contact", icon: "person.crop.circle", id: "contacts-comparison-record-" + person.id.uuidString) { path.append(person.id) }
          ForEach(Array(comparisonFields(person).enumerated()), id: \.offset) { field in
            if !field.element.1.isEmpty {
              settingsDivider
              settingsRow(field.element.0, field.element.1, id: "contacts-comparison-field-" + String(entry.offset) + "-" + String(field.offset))
            }
          }
        }
      }
      Button {
        pendingMerge = Set(group.map(\.id)); selectedMergeRows = group; confirmMerge = true
      } label: {
        Text("Merge reviewed records").font(.subheadline.weight(.semibold)).frame(maxWidth: .infinity, minHeight: 44)
          .foregroundStyle(.white).background(Color(red: 0.13, green: 0.34, blue: 0.76), in: RoundedRectangle(cornerRadius: 9))
      }.buttonStyle(ContactPressStyle()).disabled(!canCombine).opacity(canCombine ? 1 : 0.5)
        .accessibilityIdentifier("contacts-comparison-merge")
    }
  }

  private func export(_ format: UTType) {
    do {
      if format == .vCard { output = ContactExport(data: Data(ContactTransfer.vCard(book.people).utf8)) }
      else if format == .commaSeparatedText { output = ContactExport(data: Data(ContactTransfer.csv(book.people).utf8)) }
      else { output = ContactExport(data: try PortableContacts.encodeJSON(book.people)) }
      guard output.data.count <= PortableContacts.maxBytes else { throw BookError.invalid }
      outputType = format; outputName = "grapsee-contacts"; exporter = true
    } catch { book.message = "Could not prepare export." }
  }
  private func backupHistoryRow(_ snapshot: LocalBackup) -> some View {
    HStack(alignment: .center, spacing: 8) {
      ContactGlyph(name: "doc.badge.clock", size: 20, color: palette.ink).frame(width: 24)
      VStack(alignment: .leading, spacing: 3) {
        Text(snapshot.date.formatted(date: .abbreviated, time: .shortened)).font(.subheadline.weight(.semibold))
        Text("\(snapshot.contacts.count) contacts · In-app snapshot").font(.caption).foregroundStyle(palette.subtle)
      }
      Spacer(minLength: 1)
      Button {
        pendingImport = snapshot.contacts
        importDisclosure = "Restores as new local copies; existing records and profile/pin selections remain unchanged."
        confirmImport = true
      } label: {
        Text("Restore").font(.caption.weight(.semibold)).foregroundStyle(palette.blue).padding(8).frame(minHeight: 44)
          .overlay { RoundedRectangle(cornerRadius: 6).strokeBorder(palette.blue, lineWidth: 0.8) }
      }.buttonStyle(ContactPressStyle())
      iconButton("trash", "Remove backup") { backupToDelete = snapshot.id; confirmBackupDelete = true }
    }.padding(.horizontal, 10).padding(.vertical, 5)
  }

  private var backupPage: some View {
    VStack(spacing: 0) {
      pageHeader("Import, Export & Backup") { iconButton("info.circle", "Backup information") { book.message = "Local backups stay in this app and may be lost if it is removed. Export an independent JSON file to preserve records outside the app. Exported files are not encrypted by Grapsee." } }
      ScrollView {
        VStack(alignment: .leading, spacing: 12) {
          sectionTitle("CLOUD BACKUP & SYNC")
          sheetCard {
            lineRow("icloud.and.arrow.up", "Auto-Backup to Grapsee Cloud", "Unavailable · no cloud service connected")
            lineRow("arrow.triangle.2.circlepath", "Sync Status", "Offline local book")
            lineRow("lock.shield", "End-to-End Encryption", "No cloud encryption claim; local file protection")
          }
          sectionTitle("IMPORT CONTACTS")
          sheetCard {
            lineRow("square.and.arrow.down", "Import from .vcf File", "Add supported contact fields as local copies") { importer = true }
            lineRow("simcard", "Import from SIM Card", "Not exposed to this iPhone app")
            lineRow("folder", "Import from Device Storage", "Select vCard or Grapsee JSON") { importer = true }
            lineRow("person.2", "Migrate from Other Accounts", "Account migration unavailable")
          }
          sectionTitle("EXPORT CONTACTS")
          sheetCard {
            lineRow("square.and.arrow.up", "Export to .vcf (vCard)", "Name, organization, phone and email only; other profile fields, notes, favorites and labels omitted") { export(.vCard) }
            lineRow("doc.text", "Export to CSV Spreadsheet", "Readable table; JSON is the restorable record format") { export(.commaSeparatedText) }
            lineRow("square.and.arrow.up", "Share All Contacts", "Save a portable JSON file with all local contact fields; no shared link") { export(.json) }
            lineRow("simcard", "Export to SIM Card", "Not exposed to this iPhone app")
          }
          sectionTitle("LOCAL BACKUP HISTORY")
          sheetCard {
            lineRow("doc.badge.plus", "Create Local Backup", "Save a protected in-app snapshot; not an external backup") {
              if book.backups.count >= 12 { book.message = "Twelve local backups are retained. Export a file instead."; return }
              _ = book.save(book.people, backups: [LocalBackup(date: Date(), contacts: book.people)] + book.backups)
            }
            ForEach(book.backups) { snapshot in
              backupHistoryRow(snapshot)
            }
          }
        }.padding(15)
      }
    }
  }
  private var deletedPage: some View {
    let entries = book.trash.filter { $0.daysLeft > 0 }
    let ids = Set(entries.map(\.id))
    return VStack(spacing: 0) {
      pageHeader("Recently Deleted") {
        Button("Empty Trash") { pendingEraseIDs = ids; confirmErase = true }.foregroundStyle(.red).disabled(ids.isEmpty)
      }
      ScrollView {
        VStack(alignment: .leading, spacing: 12) {
          sheetCard {
            HStack(alignment: .top, spacing: 12) {
              Image(systemName: "trash.circle").font(.title2).foregroundStyle(palette.subtle)
              VStack(alignment: .leading, spacing: 4) {
                Text("Items here expire after 30 days").font(.headline)
                Text("Currently storing \(entries.count) local contacts. Expired items are removed when the local book opens.").font(.subheadline).foregroundStyle(palette.subtle)
              }
              Spacer(minLength: 0)
              Button("Restore All") { if book.restore(ids) { checkedTrash = [] } }.disabled(ids.isEmpty)
            }.padding(14)
          }
          HStack {
            Text("\(entries.count) items").font(.headline); Spacer()
            Button { checkedTrash = checkedTrash == ids ? [] : ids } label: { Label("Select all", systemImage: checkedTrash == ids && !ids.isEmpty ? "checkmark.square" : "square") }.disabled(ids.isEmpty)
          }
          sheetCard {
            if entries.isEmpty { Text("Nothing in Recently Deleted").padding(15) }
            ForEach(entries) { entry in
              HStack(spacing: 9) {
                iconButton(checkedTrash.contains(entry.id) ? "checkmark.circle.fill" : "circle", "Select " + entry.person.name) {
                  if checkedTrash.contains(entry.id) { checkedTrash.remove(entry.id) } else { checkedTrash.insert(entry.id) }
                }
                avatar(HomeContact(local: entry.person, device: nil), size: 36)
                VStack(alignment: .leading, spacing: 4) {
                  Text(entry.person.name).font(.subheadline.weight(.semibold))
                  let context = Directory.listCaption(entry.person)
                  Text(context + " · Deleted " + String(max(0, 30 - entry.daysLeft)) + " days ago").font(.caption).foregroundStyle(palette.subtle)
                  if entry.mergedInto != nil { Text("Merge source · restoring does not undo merge").font(.caption2).foregroundStyle(palette.subtle) }
                }
                Spacer(minLength: 0)
                Text("\(entry.daysLeft) days left").font(.caption2).padding(4).background(palette.card, in: RoundedRectangle(cornerRadius: 6))
                iconButton("arrow.uturn.backward", "Restore " + entry.person.name) { if book.restore([entry.id]) { checkedTrash.remove(entry.id) } }
              }.padding(8)
              Divider().background(palette.line)
            }
          }
          sheetCard {
            lineRow("arrow.uturn.backward", "Bulk Restore Selected", "Return selected local records") { if book.restore(checkedTrash) { checkedTrash = [] } }
            lineRow("trash", "Permanently Delete Selected", "Erase selected items immediately") { if !checkedTrash.isEmpty { pendingEraseIDs = checkedTrash.intersection(ids); confirmErase = !pendingEraseIDs.isEmpty } }
          }
        }.padding(15)
      }
    }
  }

  private var settingsRoute: AnyView {
    switch page {
    case .deviceDetail: return AnyView(deviceDetailPage)
    case .account: return AnyView(accountPage)
    case .general: return AnyView(generalPage)
    case .sources: return AnyView(sourcesPage)
    case .appearance: return AnyView(appearancePage)
    case .privacy: return AnyView(privacyPage)
    case .help: return AnyView(helpPage)
    case .filters: return AnyView(filtersPage)
    case .cardSelection: return AnyView(cardSelectionPage)
    case .favoriteManagement: return AnyView(favoriteManagementPage)
    case .pinManagement: return AnyView(pinManagementPage)
    case .labelManagement: return AnyView(labelManagementPage)
    case .labelMembers: return AnyView(labelMembersPage)
    case .labelForm: return AnyView(labelFormPage)
    case .accountInfo: return AnyView(accountInfoPage)
    case .duplicateComparison: return AnyView(duplicateComparisonPage)
    default: return AnyView(EmptyView())
    }
  }

  private var settingsBodySurface: Color { palette.background }
  private var settingsCardSurface: Color { palette.paper }

  private var settingsDivider: some View {
    palette.line.frame(height: 0.65).accessibilityHidden(true)
  }

  private func settingsScreen<Content: View>(_ title: String, help: Bool = false, @ViewBuilder content: () -> Content) -> some View {
    VStack(spacing: 0) {
      HStack(spacing: 7) {
        iconButton("chevron.left", "Back", action: returnPage)
          .accessibilityIdentifier("contacts-settings-back")
        Text(title).font(.headline).fixedSize(horizontal: false, vertical: true)
          .accessibilityAddTraits(.isHeader).accessibilityIdentifier("contacts-settings-title")
        Spacer(minLength: 4)
        if help { iconButton("questionmark.circle", "About & help") { openPage(.help) } }
      }.padding(.horizontal, 8)
        .frame(maxWidth: 560).frame(maxWidth: .infinity).frame(minHeight: 56).background(palette.background)
      settingsDivider
      ScrollView {
        VStack(alignment: .leading, spacing: 15, content: content)
          .frame(maxWidth: .infinity, alignment: .leading)
          .padding(.horizontal, 12).padding(.top, 13).padding(.bottom, 20)
          .frame(maxWidth: 560).frame(maxWidth: .infinity)
      }.background(settingsBodySurface)
    }.background(palette.background.ignoresSafeArea())
  }

  private func settingsGroup<Content: View>(_ title: String, @ViewBuilder content: () -> Content) -> some View {
    VStack(alignment: .leading, spacing: 6) {
      Text(title.uppercased()).font(.caption).foregroundStyle(palette.subtle)
        .accessibilityAddTraits(.isHeader)
      VStack(alignment: .leading, spacing: 0, content: content)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(settingsCardSurface, in: RoundedRectangle(cornerRadius: 12))
        .overlay { RoundedRectangle(cornerRadius: 12).strokeBorder(palette.line, lineWidth: 0.7).allowsHitTesting(false) }
        .shadow(color: .black.opacity(0.045), radius: 1, y: 1)
    }
  }

  private func settingsRowLabel(_ title: String, _ detail: String, icon: String, value: String?, actionable: Bool) -> some View {
    HStack(alignment: .top, spacing: 8) {
      if !icon.isEmpty {
        Image(systemName: icon).font(.system(size: 15)).frame(width: 20)
          .foregroundStyle(palette.subtle).padding(.top, 2).accessibilityHidden(true)
      }
      VStack(alignment: .leading, spacing: 3) {
        if let value, !textSize.isAccessibilitySize {
          HStack(alignment: .firstTextBaseline, spacing: 8) {
            Text(title).font(.subheadline.weight(.semibold)).foregroundStyle(palette.ink)
              .fixedSize(horizontal: false, vertical: true)
            Spacer(minLength: 0)
            Text(value).font(.subheadline).foregroundStyle(palette.subtle)
              .fixedSize(horizontal: false, vertical: true)
          }
        } else {
          Text(title).font(.subheadline.weight(.semibold)).foregroundStyle(palette.ink)
            .fixedSize(horizontal: false, vertical: true)
          if let value { Text(value).font(.subheadline).foregroundStyle(palette.blue) }
        }
        if !detail.isEmpty {
          Text(detail).font(.caption).foregroundStyle(palette.subtle)
            .fixedSize(horizontal: false, vertical: true)
        }
      }.frame(maxWidth: .infinity, alignment: .leading)
      if actionable { Image(systemName: "chevron.right").font(.caption2.weight(.medium)).foregroundStyle(palette.subtle).accessibilityHidden(true) }
    }.padding(.horizontal, 10).padding(.vertical, 6).frame(minHeight: 48).contentShape(Rectangle())
  }

  @ViewBuilder private func settingsRow(_ title: String, _ detail: String, icon: String = "", value: String? = nil,
                                        id: String, action: (() -> Void)? = nil) -> some View {
    if let action {
      Button(action: action) { settingsRowLabel(title, detail, icon: icon, value: value, actionable: true) }
        .buttonStyle(ContactPressStyle()).accessibilityIdentifier(id)
    } else {
      settingsRowLabel(title, detail, icon: icon, value: value, actionable: false)
        .accessibilityElement(children: .combine).accessibilityIdentifier(id)
    }
  }

  private var appearanceLabel: String {
    switch appearance {
    case "light": return "Light"
    case "dark": return "Dark"
    default: return "System"
    }
  }

  private var accountIdentityCard: some View {
    VStack(alignment: .leading, spacing: 11) {
      HStack(alignment: .top, spacing: 10) {
        ZStack {
          RoundedRectangle(cornerRadius: 9).fill(palette.selected)
          if let myCard { avatar(HomeContact(local: myCard, device: nil), size: 34) }
          else { Image(systemName: "person.crop.circle").font(.system(size: 23, weight: .medium)).foregroundStyle(palette.blue) }
        }.frame(width: 36, height: 36).accessibilityHidden(true)
        VStack(alignment: .leading, spacing: 4) {
          Text(myCard?.name ?? "Guest · Local Contacts").font(.subheadline.weight(.semibold))
            .accessibilityIdentifier("contacts-account-local-identity")
          Text(myCard == nil ? "Your address book works on this device without signing in. Choose My Card to identify yourself." : "My Card · Private address book · No account connected")
            .font(.caption).foregroundStyle(palette.subtle).fixedSize(horizontal: false, vertical: true)
        }
        Spacer(minLength: 0)
      }
      Button { openPage(myCard == nil ? .cardSelection : .card) } label: {
        VStack(spacing: 3) {
          Label(myCard == nil ? "Set up My Card" : "View My Card", systemImage: "person.text.rectangle")
            .font(.subheadline.weight(.semibold))
          Text("Local profile · No sign-in required").font(.caption)
        }.padding(.vertical, 7).padding(.horizontal, 10).frame(maxWidth: .infinity, minHeight: 47)
          .foregroundStyle(.white).background(Color(red: 0.22, green: 0.404, blue: 0.796), in: RoundedRectangle(cornerRadius: 9))
      }.buttonStyle(ContactPressStyle()).accessibilityIdentifier("contacts-account-card-setup")
      Button { openPage(myCard == nil ? .sources : .cardSelection) } label: {
        Text(myCard == nil ? "Manage contact source" : "Choose another My Card")
          .font(.caption.weight(.medium)).foregroundStyle(palette.blue)
          .frame(maxWidth: .infinity, minHeight: 44)
      }.buttonStyle(ContactPressStyle()).accessibilityIdentifier("contacts-account-card-secondary")
    }.padding(12).frame(maxWidth: .infinity, alignment: .leading)
      .background(settingsCardSurface, in: RoundedRectangle(cornerRadius: 12))
      .overlay { RoundedRectangle(cornerRadius: 12).strokeBorder(palette.line, lineWidth: 0.7).allowsHitTesting(false) }
      .shadow(color: .black.opacity(0.05), radius: 1, y: 1)
  }

  private var accountContactSettings: some View {
    settingsGroup("CONTACTS SETTINGS") {
      settingsRow("Contacts General Settings", "Sort order and Home preferences", icon: "gearshape", value: "Manage app preferences", id: "contacts-account-general") { openPage(.general) }
      settingsDivider
      settingsRow("Groups & Labels", "Organize private labels or browse device labels", icon: "person.2", id: "contacts-account-groups") { openPage(.groups) }
      settingsDivider
      settingsRow("Appearance & Accessibility", "Theme and system text accessibility", icon: "paintpalette", value: appearanceLabel, id: "contacts-account-appearance") { openPage(.appearance) }
      settingsDivider
      settingsRow("Favorites & Speed Dial", "Favorites and up to six pinned contacts", icon: "star", id: "contacts-account-favorites") { openPage(.favorites) }
      settingsDivider
      settingsRow("Contact Sources & Access", "Choose your local or device address book", icon: "person.crop.rectangle", value: device.connected ? source.rawValue : "Private address book", id: "contacts-account-sources") { openPage(.sources) }
      settingsDivider
      settingsRow("Fix & Manage", "Duplicates, backups and recently deleted contacts", icon: "briefcase", id: "contacts-account-tools") { openPage(.manage) }
    }
  }

  private var accountConnectionSettings: some View {
    settingsGroup("GRAPSEE ACCOUNT") {
      settingsRow("Account connection", "Contacts is local-first; account sync is not available", icon: "icloud.slash", value: "Not connected", id: "contacts-account-connection") { openPage(.accountInfo) }
    }
  }

  private var accountInfoPage: some View {
    settingsScreen("Grapsee Account") {
      settingsGroup("Account connection") {
        settingsRow("Not connected", "GrapMail account linking and cloud synchronization are not available in Contacts. Nothing is uploaded.", icon: "icloud.slash", id: "contacts-account-unavailable")
        settingsDivider
        settingsRow("Local-first privacy", "Use your local address book without an account", icon: "lock.shield", id: "contacts-account-info-privacy") { openPage(.privacy) }
      }
    }
  }

  private var accountPrivacySettings: some View {
    settingsGroup("Data & Privacy") {
      settingsRow("Local-First Policy", "Personal data stays on your device", icon: "lock.shield", value: "Manage privacy", id: "contacts-account-privacy") { openPage(.privacy) }
      settingsDivider
      settingsRow("Import, Export & Backup", "User-selected files and local contact snapshots", icon: "square.and.arrow.up", value: "Manage files", id: "contacts-account-backup") { openPage(.backup) }
    }
  }

  private var accountPage: some View {
    settingsScreen("Account & Settings", help: true) {
      accountIdentityCard
      accountContactSettings
      accountConnectionSettings
      accountPrivacySettings
      Label("Local-First Privacy · Contacts works without an account. Device access and file transfers are always optional.", systemImage: "checkmark.shield")
        .font(.caption).foregroundStyle(palette.subtle).padding(10)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(palette.card, in: RoundedRectangle(cornerRadius: 9))
        .overlay { RoundedRectangle(cornerRadius: 9).strokeBorder(palette.line, lineWidth: 0.65).allowsHitTesting(false) }
    }
  }

  private var generalPage: some View {
    settingsScreen("Contacts General Settings") {
      settingsGroup("Directory defaults") {
        settingsRow("All sources", "Show local and any explicitly connected device entries", icon: defaultSource != "local" ? "checkmark.circle.fill" : "circle", value: defaultSource != "local" ? "Selected" : nil, id: "contacts-default-all") {
          defaultSource = "all"; applyDefaultSource()
        }
        settingsDivider
        settingsRow("Grapsee local", "Only records stored in this app", icon: defaultSource == "local" ? "checkmark.circle.fill" : "circle", value: defaultSource == "local" ? "Selected" : nil, id: "contacts-default-local") {
          defaultSource = "local"; applyDefaultSource()
        }
      }
      settingsGroup("Sort order") {
        settingsRow("A–Z", "Names ascending", icon: !descending ? "checkmark.circle.fill" : "circle", id: "contacts-sort-ascending") { descending = false }
        settingsDivider
        settingsRow("Z–A", "Names descending", icon: descending ? "checkmark.circle.fill" : "circle", id: "contacts-sort-descending") { descending = true }
      }
      settingsGroup("Contacts Home") {
        Toggle(isOn: $showHomeFavorites) {
          VStack(alignment: .leading, spacing: 3) {
            Text("Show Favorites strip").font(.subheadline.weight(.semibold))
            Text("Favorites remain available in their own tab.").font(.caption).foregroundStyle(palette.subtle)
          }
        }.padding(12).accessibilityIdentifier("contacts-home-favorites-toggle")
      }
      settingsGroup("Your address book") {
        settingsRow("My Card", "Your local personal contact", icon: "person.crop.circle", id: "contacts-general-card") { openPage(.card) }
        settingsDivider
        settingsRow("Add local contact", "Create a new record on this device", icon: "plus", id: "contacts-general-add") { draft = DraftRoute(person: Person(), isNew: true) }
      }
    }
  }

  private var sourcesPage: some View {
    settingsScreen("Contact Sources & Access") {
      settingsGroup("Grapsee local") {
        settingsRow("Local address book", "Stored separately; all editing and recovery apply to these records", icon: "iphone", value: "\(book.people.count) contacts", id: "contacts-sources-local")
      }
      settingsGroup("Device contacts · read only") {
        settingsRow("Access status", device.status, icon: "lock.shield", value: "\(device.people.count) visible", id: "contacts-sources-status")
        settingsDivider
        if device.connected {
          settingsRow("Refresh device contacts", "Read the currently authorized contacts again", icon: "arrow.clockwise", id: "contacts-sources-refresh") { withoutMotion { clearDirectoryInteraction(); closeDeviceDetails(); device.refresh() } }
          settingsDivider
        }
        if device.hasOptIn || device.requesting {
          settingsRow("Disconnect device contacts", "Clear the app's temporary device snapshot", icon: "link.badge.plus", id: "contacts-sources-disconnect") {
            withoutMotion { clearDirectoryInteraction(); closeDeviceDetails(); device.disconnect(); source = .all; filter = .all }
          }
        } else {
          settingsRow("Connect device contacts", "Optional iOS contacts permission. Limited access is supported.", icon: "person.badge.plus", id: "contacts-sources-connect") { device.connect() }
        }
        settingsDivider
        if let url = URL(string: UIApplication.openSettingsURLString) {
          settingsRow("iPhone permission settings", "Change or revoke Contacts access in iOS Settings", icon: "gearshape", id: "contacts-sources-permissions") { openURL(url) }
        }
      }
      settingsGroup("Source privacy") {
        settingsRow("No automatic copying", "Device data is read-only, kept in memory while active, and never copied, merged, edited or synced.", icon: "checkmark.shield", id: "contacts-source-privacy")
      }
    }
  }

  private var appearancePage: some View {
    settingsScreen("Appearance & Accessibility") {
      settingsGroup("Theme") {
        settingsRow("System", "Follow iPhone appearance", icon: appearance == "system" ? "checkmark.circle.fill" : "circle", value: appearance == "system" ? "Selected" : nil, id: "contacts-theme-system") { appearance = "system" }
        settingsDivider
        settingsRow("Light", "Warm paper and cobalt accents", icon: appearance == "light" ? "checkmark.circle.fill" : "circle", value: appearance == "light" ? "Selected" : nil, id: "contacts-theme-light") { appearance = "light" }
        settingsDivider
        settingsRow("Dark", "Cool charcoal and blue accents", icon: appearance == "dark" ? "checkmark.circle.fill" : "circle", value: appearance == "dark" ? "Selected" : nil, id: "contacts-theme-dark") { appearance = "dark" }
      }
      settingsGroup("Accessibility") {
        settingsRow("Text size", "Contacts follows your iPhone Dynamic Type setting. Larger sizes reflow text and controls.", icon: "textformat.size", id: "contacts-text-size")
        settingsDivider
        if let url = URL(string: UIApplication.openSettingsURLString) {
          settingsRow("Open iPhone settings", "Manage system preferences", icon: "gearshape", id: "contacts-appearance-system") { openURL(url) }
        }
      }
    }
  }

  private var privacyPage: some View {
    settingsScreen("Data & Privacy") {
      settingsGroup("Your contacts") {
        settingsRow("Offline by design", "No Grapsee sign-in or connection is required. No cloud sync or telemetry for your address book.", icon: "lock.shield", id: "contacts-privacy-offline")
        settingsDivider
        settingsRow("Local storage", "Grapsee records and protected snapshots remain in the app. Removing the app may remove this data.", icon: "iphone", id: "contacts-privacy-storage")
        settingsDivider
        settingsRow("Device contacts", "Only contacts permitted by iOS are shown while the app is active. They are never imported automatically.", icon: "person.crop.rectangle", id: "contacts-privacy-device") { openPage(.sources) }
      }
      settingsGroup("Manage data") {
        settingsRow("Export & Backup", "Export independent JSON files for restoration. Files you save are handled by your chosen destination.", icon: "square.and.arrow.up", id: "contacts-privacy-backup") { openPage(.backup) }
        settingsDivider
        settingsRow("Recently Deleted", "Restore local contacts before their 30-day expiry or explicitly erase entries", icon: "trash", id: "contacts-privacy-deleted") { openPage(.deleted) }
        settingsDivider
        settingsRow("Clear recent searches", "Searches are held in memory only; clears the current search and recents.", icon: "clock.arrow.circlepath", id: "contacts-privacy-clear-search") {
          query = ""; recentSearches = []; book.message = "Recent searches cleared."
        }
      }
    }
  }

  private var helpPage: some View {
    settingsScreen("Help & About") {
      settingsGroup("Grapsee Contacts") {
        settingsRow("Local contacts", "Create and organize contacts without an account. Device access is optional and read-only.", icon: "info.circle", id: "contacts-help-local")
        settingsDivider
        settingsRow("Account connection", "GrapMail linking and cloud sync are not configured in this app.", icon: "person.crop.circle", id: "contacts-help-account")
        settingsDivider
        settingsRow("Privacy & backups", "Review where contacts are stored and how to export them", icon: "lock.shield", id: "contacts-help-privacy") { openPage(.privacy) }
      }
      if let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String {
        Text("Grapsee Contacts · Version " + version).font(.caption).foregroundStyle(palette.subtle)
          .frame(maxWidth: .infinity, alignment: .center)
      }
    }
  }

  private var filtersPage: some View {
    settingsScreen("Search Filters") {
      settingsGroup("Sort order") {
        settingsRow("Sort A–Z", "Names ascending", icon: !descending ? "checkmark.circle.fill" : "circle", id: "contacts-filter-sort-az") { descending = false }
        settingsDivider
        settingsRow("Sort Z–A", "Names descending", icon: descending ? "checkmark.circle.fill" : "circle", id: "contacts-filter-sort-za") { descending = true }
      }
      settingsGroup("Contact sources") {
        ForEach(ContactSource.allCases, id: \.self) { item in
          settingsRow(item.rawValue, item == .device ? "Only explicitly authorized device entries" : "Directory source", icon: source == item ? "checkmark.circle.fill" : "circle", id: "contacts-filter-source-" + item.rawValue) { source = item; filter = .all }
        }
      }
      settingsGroup("Show contacts") {
        settingsRow("All contacts", "Include matching records from the selected source", icon: "person.2", id: "contacts-filter-all") { filter = .all; scope = .all }
        settingsDivider
        settingsRow("Favorites", "Include starred local contacts", icon: "star", id: "contacts-filter-favorites") { if pageTrail.last == .search { scope = .favorites } else { filter = .favorites } }
      }
      Button("Done", action: returnPage).buttonStyle(.borderedProminent).frame(maxWidth: .infinity, alignment: .trailing)
    }
  }

  private var managementSearch: some View {
    HStack(spacing: 8) {
      Image(systemName: "magnifyingglass").foregroundStyle(palette.subtle)
      TextField("Search local contacts", text: $managementQuery).accessibilityIdentifier("contacts-management-search")
    }.padding(12).background(palette.paper, in: RoundedRectangle(cornerRadius: 9))
      .overlay { RoundedRectangle(cornerRadius: 9).strokeBorder(palette.line, lineWidth: 0.65).allowsHitTesting(false) }
  }

  private var managedPeople: [Person] { Directory.visible(book.people, managementQuery) }

  private func pickerDescription(_ person: Person) -> String {
    let identifier = String(person.id.uuidString.prefix(6))
    return [Directory.listCaption(person), identifier].joined(separator: " · ")
  }

  private var cardSelectionPage: some View {
    settingsScreen("Choose My Card") {
      settingsGroup("Selected profile") {
        settingsRow(myCard?.name ?? "Guest", "Local contact only, not your iPhone system card", icon: "person.crop.circle", id: "contacts-card-current")
        if myCard != nil {
          settingsDivider
          settingsRow("Remove My Card selection", "Keep the original local contact", icon: "person.crop.circle.badge.minus", id: "contacts-card-remove") { personalCard = "" }
        }
      }
      managementSearch
      settingsGroup("Local contacts") {
        if managedPeople.isEmpty { settingsRow("No matching local contacts", "Create a local record below", id: "contacts-card-empty") }
        ForEach(managedPeople) { person in
          settingsRow(person.name, pickerDescription(person), icon: person.id.uuidString == personalCard ? "checkmark.circle.fill" : "person.crop.circle", id: "contacts-card-select-" + person.id.uuidString) { personalCard = person.id.uuidString; returnPage() }
          settingsDivider
        }
        settingsRow("Create local contact", "Create a record and select it as My Card", icon: "plus", id: "contacts-card-create") {
          creatingMyCard = true; draft = DraftRoute(person: Person(), isNew: true)
        }
      }
    }
  }

  private var favoriteManagementPage: some View {
    settingsScreen("Manage Favorites") {
      settingsGroup("Speed Dial") {
        settingsRow("Pinned contacts", "\(pinned.count) of 6 slots in use", icon: "star.fill", id: "contacts-favorites-pins") { openPage(.pinManagement) }
      }
      managementSearch
      settingsGroup("Local contacts") {
        if managedPeople.isEmpty { settingsRow("No local contacts", "Add a local contact first", id: "contacts-favorites-empty") }
        ForEach(managedPeople) { person in
          settingsRow(person.name, pickerDescription(person), icon: person.favorite ? "star.fill" : "star", value: person.favorite ? "Starred" : nil, id: "contacts-favorite-select-" + person.id.uuidString) {
            var next = person; next.favorite.toggle()
            if let rows = try? Directory.put(book.people, next) { _ = book.save(rows) }
          }
          settingsDivider
        }
      }
    }
  }

  private func movePin(_ id: String, direction: Int) {
    var keys = pinned.map(\.id)
    guard let index = keys.firstIndex(of: id), keys.indices.contains(index + direction) else { return }
    keys.swapAt(index, index + direction)
    pinStorage = keys.joined(separator: ",")
  }

  private var pinManagementPage: some View {
    settingsScreen("Manage Speed Dial") {
      settingsGroup("Pinned slots (\(pinned.count)/6)") {
        if pinned.isEmpty { settingsRow("No pinned favorites", "Tap a favorite below to pin it", id: "contacts-pins-empty") }
        ForEach(Array(pinned.enumerated()), id: \.offset) { item in
          VStack(alignment: .leading, spacing: 3) {
            settingsRow(item.element.name, "Slot \(item.offset + 1) · Tap to unpin", icon: "star.fill", id: "contacts-pin-remove-" + item.element.id) { togglePin(item.element) }
            HStack {
              Button { movePin(item.element.id, direction: -1) } label: { Label("Move up", systemImage: "arrow.up").font(.caption) }
                .disabled(item.offset == 0)
              Spacer()
              Button { movePin(item.element.id, direction: 1) } label: { Label("Move down", systemImage: "arrow.down").font(.caption) }
                .disabled(item.offset == pinned.count - 1)
            }.padding(.horizontal, 12).padding(.bottom, 8)
          }
          settingsDivider
        }
      }
      settingsGroup("Starred contacts") {
        ForEach(favorites.filter { favorite in !pinned.contains { $0.id == favorite.id } }) { row in
          settingsRow(row.name, row.local.map(pickerDescription) ?? "", icon: "plus.circle", id: "contacts-pin-add-" + row.id) { togglePin(row) }
          settingsDivider
        }
      }
    }
  }

  private var labelManagementPage: some View {
    settingsScreen("Manage Labels") {
      settingsGroup("Grapsee local labels") {
        if groups.isEmpty { settingsRow("No local labels", "Create a label to organize your contacts", id: "contacts-label-empty") }
        ForEach(groups, id: \.self) { name in
          let count = book.people.filter { ($0.labels ?? []).contains(name) }.count
          settingsRow(name, "\(count) local members", icon: "tag", id: "contacts-label-" + name) {
            selectedGroup = name; openPage(.labelMembers)
          }
          settingsDivider
        }
        settingsRow("Create New Label", "Organize local contacts into lists", icon: "plus", id: "contacts-label-create") { beginLabelForm() }
      }
      if !deviceGroups.isEmpty {
        settingsGroup("Device labels · read only") {
          ForEach(deviceGroups, id: \.self) { name in
            settingsRow(name, "Device group; edits are not supported", icon: "tag", id: "contacts-device-label-" + name)
            settingsDivider
          }
        }
      }
    }
  }

  private var labelMembersPage: some View {
    settingsScreen(selectedGroup.isEmpty ? "Label Members" : selectedGroup) {
      settingsGroup("Label settings") {
        settingsRow("Rename label", "Change the name for active local contacts", icon: "pencil", id: "contacts-label-rename") { beginLabelForm(rename: selectedGroup) }
        settingsDivider
        settingsRow("Remove label", "Remove membership, not the contacts themselves", icon: "trash", id: "contacts-label-remove") { removeLabel = true }
      }
      managementSearch
      settingsGroup("Local members") {
        if managedPeople.isEmpty { settingsRow("No matching contacts", "Search or add a local contact", id: "contacts-label-members-empty") }
        ForEach(managedPeople) { person in
          let assigned = (person.labels ?? []).contains(selectedGroup)
          settingsRow(person.name, pickerDescription(person), icon: assigned ? "checkmark.circle.fill" : "circle", value: assigned ? "Member" : nil, id: "contacts-label-member-" + person.id.uuidString) {
            var next = person
            let old = next.labels ?? []
            next.labels = assigned ? old.filter { $0 != selectedGroup } : old + [selectedGroup]
            if let rows = try? Directory.put(book.people, next) { _ = book.save(rows) }
          }
          settingsDivider
        }
      }
    }
  }

  private func beginLabelForm(rename old: String? = nil) {
    editingLabel = old
    groupName = old ?? ""
    labelFormError = nil
    openPage(.labelForm)
  }

  private var labelNameProblem: String? {
    let name = groupName.cleaned
    if name.isEmpty { return "Enter a label name." }
    if name.utf16.count > 80 { return "Use no more than 80 characters." }
    if let old = editingLabel, !groups.contains(old) { return "The original label no longer exists." }
    if groups.contains(where: { name in
      if let original = editingLabel, name == original { return false }
      return name.folded == groupName.cleaned.folded
    }) {
      return "A label with this name already exists."
    }
    return nil
  }

  private var labelFormPage: some View {
    settingsScreen(editingLabel == nil ? "Create New Label" : "Rename Label") {
      settingsGroup("Label details") {
        VStack(alignment: .leading, spacing: 8) {
          Text("Label name").font(.subheadline.weight(.semibold))
          TextField("Label name", text: $groupName)
            .font(.body).textInputAutocapitalization(.words)
            .padding(12).background(palette.background, in: RoundedRectangle(cornerRadius: 9))
            .overlay { RoundedRectangle(cornerRadius: 9).strokeBorder(palette.line, lineWidth: 0.65).allowsHitTesting(false) }
            .accessibilityIdentifier("contacts-label-form-name")
            .onChange(of: groupName) { _ in labelFormError = nil }
          Text("\(groupName.cleaned.utf16.count)/80").font(.caption).foregroundStyle(palette.subtle)
          if let issue = labelNameProblem ?? labelFormError {
            Text(issue).font(.caption).foregroundStyle(palette.subtle).accessibilityIdentifier("contacts-label-form-error")
          }
        }.padding(12)
      }
      Text(editingLabel == nil ? "Labels organize local contacts. No device contacts are modified."
           : "Only active local contacts change. Historical backups and deleted entries retain the original labels.")
        .font(.caption).foregroundStyle(palette.subtle)
      Button { saveLabelForm() } label: {
        Text(editingLabel == nil ? "Create Label" : "Save Label")
          .font(.subheadline.weight(.semibold)).frame(maxWidth: .infinity, minHeight: 44)
          .foregroundStyle(.white).background(Color(red: 0.11, green: 0.33, blue: 0.79), in: RoundedRectangle(cornerRadius: 9))
      }.buttonStyle(ContactPressStyle()).disabled(labelNameProblem != nil)
       .opacity(labelNameProblem == nil ? 1 : 0.5).accessibilityIdentifier("contacts-label-form-save")
      Button("Cancel") { returnPage() }.frame(maxWidth: .infinity, minHeight: 44).accessibilityIdentifier("contacts-label-form-cancel")
    }
  }

  private func saveLabelForm() {
    guard labelNameProblem == nil else { return }
    let name = groupName.cleaned
    if let original = editingLabel {
      guard original == selectedGroup else { labelFormError = "The label changed. Go back and reopen it."; return }
      if name == original { returnPage(); return }
      if updateLabel(to: name) { returnPage() }
      else { labelFormError = "Could not save this label. Try again." }
    } else if book.save(book.people, labels: book.labels + [name]) {
      returnPage()
    } else { labelFormError = "Could not create this label. Try again." }
  }

  private var labelRemoveBody: some View {
    VStack(alignment: .leading, spacing: 14) {
      Text("Remove local label?").font(.headline).accessibilityAddTraits(.isHeader)
      Text("Contacts remain in your address book. Historical backups and deleted entries retain their previous labels.")
        .font(.subheadline).foregroundStyle(palette.subtle).fixedSize(horizontal: false, vertical: true)
      settingsDivider
      Button {
        removeLabel = false
        _ = updateLabel(to: nil)
      } label: { Text("Remove Label").font(.subheadline.weight(.semibold)).foregroundStyle(.red).frame(maxWidth: .infinity, minHeight: 44) }
        .buttonStyle(ContactPressStyle()).accessibilityIdentifier("contacts-label-remove-confirm")
      Button("Cancel") { removeLabel = false }.frame(maxWidth: .infinity, minHeight: 44)
        .accessibilityIdentifier("contacts-label-remove-cancel")
    }.padding(18)
  }

  private var labelRemoveConfirmation: some View {
    ZStack {
      Color.black.opacity(scheme == .dark ? 0.52 : 0.34).ignoresSafeArea()
        .onTapGesture { removeLabel = false }.accessibilityHidden(true)
      ViewThatFits(in: .vertical) {
        labelRemoveBody
        ScrollView { labelRemoveBody }
      }.frame(maxWidth: 390)
        .background(palette.paper, in: RoundedRectangle(cornerRadius: 20))
        .overlay { RoundedRectangle(cornerRadius: 20).strokeBorder(palette.line, lineWidth: 0.65).allowsHitTesting(false) }
        .shadow(color: .black.opacity(0.16), radius: 15, y: 5)
        .padding(18).accessibilityElement(children: .contain)
    }
  }

  @discardableResult private func updateLabel(to replacement: String?) -> Bool {
    let old = selectedGroup
    if let replacement {
      if replacement == old { return true }
      guard !replacement.isEmpty, replacement.utf16.count <= 80,
            !groups.contains(where: { $0 != old && $0.folded == replacement.folded }) else { return false }
    }
    guard !old.isEmpty, groups.contains(old) else { return false }
    let rows = book.people.map { person -> Person in
      guard (person.labels ?? []).contains(old) else { return person }
      var updated = person
      updated.labels = (person.labels ?? []).compactMap { $0 == old ? replacement : $0 }
      return updated
    }
    var labels = book.labels.filter { $0 != old }
    if let replacement, !labels.contains(replacement) { labels.append(replacement) }
    guard book.save(rows, labels: labels) else { return false }
    if let replacement { selectedGroup = replacement }
    else { returnPage() }
    return true
  }

  @ViewBuilder private var deviceDetailPage: some View {
    if let row = deviceSelection, device.permits(row.id) {
      DeviceDetails(row: row, palette: palette, canAct: { device.permits(row.id) }, onBack: closeDeviceDetails)
    } else {
      settingsScreen("Device contact") {
        settingsGroup("Unavailable") {
          settingsRow("Device access changed", "Return to Contacts and choose an available record.", icon: "lock", id: "contacts-device-detail-unavailable")
        }
      }
    }
  }


}
private struct DeviceDetails: View {
  let row: DevicePerson
  let palette: HomePalette
  let canAct: () -> Bool
  let onBack: () -> Void
  @Environment(\.openURL) private var openURL
  @Environment(\.dynamicTypeSize) private var textSize
  @State private var choice: DeviceAction?
  @State private var showFailure = false

  private enum DeviceAction {
    case call, message, email
    var glyph: String {
      switch self {
      case .call: return "phone"
      case .message: return "bubble.left"
      case .email: return "envelope"
      }
    }
    var title: String {
      switch self {
      case .call: return "Call"
      case .message: return "Message"
      case .email: return "Email"
      }
    }
    var scheme: String {
      switch self {
      case .call: return "tel"
      case .message: return "sms"
      case .email: return "mailto"
      }
    }
  }

  private var validNumbers: [String] {
    Array(Set(row.numbers.filter { Person(phone: $0).dialDigits != nil })).sorted()
  }
  private var validEmails: [String] {
    Array(Set(row.emails.filter { Person(email: $0).mailAddress != nil })).sorted()
  }
  private func options(_ action: DeviceAction) -> [String] {
    action == .email ? validEmails : validNumbers
  }
  private func begin(_ action: DeviceAction) {
    guard canAct() else { onBack(); return }
    let values = options(action)
    if values.count == 1, let value = values.first { handoff(action, value) }
    else if !values.isEmpty { choice = action }
  }
  private func handoff(_ action: DeviceAction, _ value: String) {
    choice = nil
    // Recheck the current authorization and snapshot immediately before
    // each explicit user action. Never use stale values after revocation.
    guard canAct(), options(action).contains(value) else { onBack(); return }
    let verified: String?
    switch action {
    case .call, .message: verified = Person(phone: value).dialDigits
    case .email: verified = Person(email: value).mailAddress
    }
    guard let verified else { return }
    var components = URLComponents()
    components.scheme = action.scheme
    components.path = verified
    guard let url = components.url else { return }
    openURL(url) { accepted in
      if !accepted && canAct() { showFailure = true }
    }
  }

  private var avatar: some View {
    let initials = Person(name: row.name).initials
    let index = row.name.unicodeScalars.reduce(0) { ($0 + Int($1.value)) % 3 }
    let backgrounds: [Color] = palette.dark
      ? [palette.selected, Color(red: 0.20, green: 0.29, blue: 0.24), Color(red: 0.31, green: 0.26, blue: 0.19)]
      : [Color(red: 0.79, green: 0.87, blue: 0.96), Color(red: 0.82, green: 0.92, blue: 0.85), Color(red: 0.98, green: 0.89, blue: 0.70)]
    let inks: [Color] = palette.dark
      ? [palette.blue, Color(red: 0.65, green: 0.85, blue: 0.72), Color(red: 0.96, green: 0.82, blue: 0.58)]
      : [Color(red: 0.16, green: 0.33, blue: 0.57), Color(red: 0.16, green: 0.40, blue: 0.30), Color(red: 0.48, green: 0.32, blue: 0.09)]
    return ZStack {
      Circle().fill(backgrounds[index])
      if let data = row.thumbnail, let image = UIImage(data: data) {
        Image(uiImage: image).resizable().scaledToFill()
      } else {
        Text(initials).font(.system(size: 31, weight: .semibold)).foregroundStyle(inks[index])
      }
    }.frame(width: 68, height: 68).clipShape(Circle())
      .padding(4).overlay { Circle().strokeBorder(palette.line, lineWidth: 1) }.accessibilityHidden(true)
  }

  private var header: some View {
    HStack(spacing: 7) {
      Button(action: onBack) {
        ContactGlyph(name: "chevron.left", size: 19, color: palette.ink).frame(width: 44, height: 44)
      }.buttonStyle(ContactPressStyle()).accessibilityLabel("Back").accessibilityIdentifier("contacts-device-detail-back")
      Spacer(minLength: 4)
      Label("Read only", systemImage: "lock").font(.caption).foregroundStyle(palette.subtle)
      Spacer(minLength: 4)
      Color.clear.frame(width: 44, height: 44).accessibilityHidden(true)
    }.padding(.horizontal, 8).frame(maxWidth: 560).frame(maxWidth: .infinity)
  }
  private var identity: some View {
    VStack(spacing: 4) {
      avatar
      Text(row.name).font(.title2.weight(.bold)).multilineTextAlignment(.center)
        .fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
      if !row.organization.isEmpty {
        Text(row.organization).font(.subheadline).foregroundStyle(palette.subtle)
          .multilineTextAlignment(.center).fixedSize(horizontal: false, vertical: true)
      }
      Label("Device contact · read only", systemImage: "lock.shield")
        .font(.caption).foregroundStyle(palette.blue).padding(7)
        .background(palette.selected, in: Capsule())
    }.frame(maxWidth: .infinity)
  }
  private func actionTile(_ action: DeviceAction) -> some View {
    let enabled = !options(action).isEmpty
    return Button { begin(action) } label: {
      VStack(spacing: 5) {
        ContactGlyph(name: action.glyph, size: 19, color: action == .call ? .white : palette.blue)
          .frame(width: 35, height: 35)
          .background(action == .call ? palette.blue : palette.selected, in: Circle())
        Text(action.title).font(.caption).multilineTextAlignment(.center)
      }.frame(maxWidth: .infinity, minHeight: 48).padding(.vertical, 2).contentShape(Rectangle())
    }.buttonStyle(ContactPressStyle()).disabled(!enabled).opacity(enabled ? 1 : 0.48)
      .accessibilityIdentifier("contacts-device-action-" + action.title.lowercased())
  }
  private var videoUnavailable: some View {
    VStack(spacing: 5) {
      ContactGlyph(name: "video", size: 19, color: palette.subtle).frame(width: 35, height: 35)
        .background(palette.card, in: Circle())
      Text("Video").font(.caption).foregroundStyle(palette.subtle)
      Text("Unavailable").font(.caption2).foregroundStyle(palette.subtle).multilineTextAlignment(.center)
    }.frame(maxWidth: .infinity, minHeight: 48)
      .accessibilityElement(children: .combine)
  }
  @ViewBuilder private var actionTiles: some View {
    actionTile(.call)
    actionTile(.message)
    videoUnavailable
    actionTile(.email)
  }
  private var actionPanel: some View {
    Group {
      if textSize.isAccessibilitySize {
        LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 12) { actionTiles }
      } else {
        HStack(alignment: .top, spacing: 4) { actionTiles }
      }
    }.padding(10).background(palette.paper, in: RoundedRectangle(cornerRadius: 11))
      .overlay { RoundedRectangle(cornerRadius: 11).strokeBorder(palette.line, lineWidth: 0.7).allowsHitTesting(false) }
      .shadow(color: .black.opacity(0.035), radius: 1, y: 1)
  }
  private func section(_ name: String) -> some View {
    Text(name).font(.caption.weight(.medium)).foregroundStyle(palette.subtle)
      .padding(.horizontal, 13).padding(.top, 12).padding(.bottom, 4)
      .accessibilityAddTraits(.isHeader)
  }
  private func rowAction(_ action: DeviceAction, _ value: String) -> some View {
    Button { handoff(action, value) } label: {
      ContactGlyph(name: action.glyph, size: 19, color: palette.ink).frame(width: 44, height: 44)
    }.buttonStyle(ContactPressStyle()).accessibilityLabel(action.title + " " + value)
  }
  private func field<Actions: View>(_ glyph: String, value: String, @ViewBuilder actions: () -> Actions) -> some View {
    Group {
      if textSize.isAccessibilitySize {
        VStack(alignment: .leading, spacing: 4) {
          Text(value).font(.body).fixedSize(horizontal: false, vertical: true)
          HStack(spacing: 4) {
            ContactGlyph(name: glyph, size: 19, color: palette.subtle)
            Spacer(minLength: 0)
            actions()
          }
        }.frame(maxWidth: .infinity, alignment: .leading)
      } else {
        HStack(spacing: 10) {
          ContactGlyph(name: glyph, size: 19, color: palette.ink).frame(width: 24)
          Text(value).font(.body).fixedSize(horizontal: false, vertical: true)
          Spacer(minLength: 2)
          actions()
        }
      }
    }.padding(.horizontal, 12).padding(.vertical, 5).frame(minHeight: 44)
      .overlay(alignment: .bottom) { Rectangle().fill(palette.line).frame(height: 0.6).padding(.leading, 46).allowsHitTesting(false) }
  }
  private var phoneFields: some View {
    VStack(alignment: .leading, spacing: 0) {
      section("PHONE NUMBERS")
      if row.numbers.isEmpty { field("phone", value: "No phone numbers") { EmptyView() } }
      ForEach(Array(row.numbers.enumerated()), id: \.offset) { entry in
        field("phone", value: entry.element) {
          if validNumbers.contains(entry.element) {
            rowAction(.call, entry.element)
            rowAction(.message, entry.element)
          }
        }
      }
    }
  }
  private var emailFields: some View {
    VStack(alignment: .leading, spacing: 0) {
      section("EMAIL ADDRESSES")
      if row.emails.isEmpty { field("envelope", value: "No email addresses") { EmptyView() } }
      ForEach(Array(row.emails.enumerated()), id: \.offset) { entry in
        field("envelope", value: entry.element) {
          if validEmails.contains(entry.element) { rowAction(.email, entry.element) }
        }
      }
    }
  }
  private var organizationFields: some View {
    VStack(alignment: .leading, spacing: 0) {
      section("ORGANIZATION & WORK")
      field("briefcase", value: row.organization.isEmpty ? "No organization" : row.organization) { EmptyView() }
      section("LABELS & GROUPS")
      field("tag", value: row.labels.isEmpty ? (row.labelsKnown ? "Unlabeled" : "Group information unavailable") : row.labels.joined(separator: " · ")) { EmptyView() }
      if !row.labelsKnown && !row.labels.isEmpty {
        Text("Only available device group information is shown.").font(.caption).foregroundStyle(palette.subtle)
          .padding(.horizontal, 12).padding(.vertical, 6)
      }
    }
  }
  private var fieldsPanel: some View {
    VStack(alignment: .leading, spacing: 0) {
      phoneFields
      emailFields
      organizationFields
      Label("Read-only device entry. The Grapsee local address book is separate.", systemImage: "lock.shield")
        .font(.caption).foregroundStyle(palette.subtle).padding(12)
    }.background(palette.paper, in: RoundedRectangle(cornerRadius: 11))
      .overlay { RoundedRectangle(cornerRadius: 11).strokeBorder(palette.line, lineWidth: 0.7).allowsHitTesting(false) }
  }

  var body: some View {
    VStack(spacing: 0) {
      header
      ScrollView {
        VStack(spacing: 12) {
          identity
          actionPanel
          fieldsPanel
        }.padding(.horizontal, 15).padding(.vertical, 12)
          .frame(maxWidth: 560).frame(maxWidth: .infinity)
      }
    }.background(palette.background.ignoresSafeArea()).foregroundStyle(palette.ink).tint(palette.blue)
      .accessibilityHidden(choice != nil || showFailure).disabled(choice != nil || showFailure)
      .overlay { actionDialog }
      .onAppear { if !canAct() { onBack() } }
  }

  @ViewBuilder private var actionDialog: some View {
    if let action = choice {
      TactileCard(title: action == .email ? "Choose an email address" : "Choose a number",
                  detail: "Open the system app with the selected value.", palette: palette, cancel: { choice = nil }) {
        ForEach(options(action), id: \.self) { value in
          TactileAction(title: value, glyph: action.glyph, palette: palette, action: { handoff(action, value) })
        }
        TactileAction(title: "Cancel", glyph: "", palette: palette, action: { choice = nil })
      }
    } else if showFailure {
      TactileCard(title: "Action unavailable", detail: "No app accepted this action on the device.", palette: palette, cancel: { showFailure = false }) {
        TactileAction(title: "OK", glyph: "checkmark", palette: palette, action: { showFailure = false }, primary: true)
      }
    }
  }
}

struct Monogram: View {
  let person: Person
  var body: some View {
    Text(person.initials).font(.headline).foregroundStyle(Color("AccentColor"))
      .frame(minWidth: 44, minHeight: 44).background(
        Color("AccentColor").opacity(0.13), in: Circle()
      ).accessibilityHidden(true)
  }
}
private struct ContactExport: FileDocument {
  static var readableContentTypes: [UTType] { [.json, .vCard, .commaSeparatedText] }
  var data: Data
  init(data: Data) { self.data = data }
  init(configuration: ReadConfiguration) throws {
    guard let data = configuration.file.regularFileContents else { throw BookError.invalid }
    self.data = data
  }
  func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper { FileWrapper(regularFileWithContents: data) }
}
private enum ContactTransfer {
  static func vCard(_ people: [Person]) -> String {
    func esc(_ value: String) -> String {
      value.replacingOccurrences(of: "\\", with: "\\\\").replacingOccurrences(of: "\r\n", with: "\\n")
        .replacingOccurrences(of: "\n", with: "\\n").replacingOccurrences(of: "\r", with: "\\n")
        .replacingOccurrences(of: ";", with: "\\;").replacingOccurrences(of: ",", with: "\\,")
    }
    return people.map { person in
      var lines = ["BEGIN:VCARD", "VERSION:3.0", "FN:" + esc(person.name), "N:" + esc(person.name) + ";;;;"]
      if !person.organization.isEmpty { lines.append("ORG:" + esc(person.organization)) }
      lines += person.numbers.map { "TEL:" + esc($0) }
      lines += person.addresses.map { "EMAIL:" + esc($0) }
      // Avoid implicitly including personal notes in a shared business card.
      lines.append("END:VCARD")
      return lines.joined(separator: "\r\n") + "\r\n"
    }.joined()
  }
  static func csv(_ people: [Person]) -> String {
    func cell(_ value: String) -> String {
      let unsafe = value.drop(while: { $0.isWhitespace }).first.map { "=+-@".contains($0) } ?? false
      let control = value.first.map { $0 == "\t" || $0 == "\r" || $0 == "\n" } ?? false
      return "\"" + ((unsafe || control) ? "'" + value : value).replacingOccurrences(of: "\"", with: "\"\"") + "\""
    }
    return (["Name,Organization,Phone,Email,Notes,Labels,Favorite,Job Title,Department,Birthday,Website,Address"] + people.map { person in
      var cells = [person.name, person.organization, person.numbers.joined(separator: " | "), person.addresses.joined(separator: " | "), person.note]
      cells.append((person.labels ?? []).joined(separator: " | "))
      cells.append(person.favorite ? "Yes" : "No")
      cells.append(contentsOf: [person.title ?? "", person.department ?? "", person.birthday ?? "", person.website ?? "", person.address ?? ""])
      return cells.map(cell).joined(separator: ",")
    }).joined(separator: "\r\n")
  }
  static func importVCards(_ data: Data) throws -> [Person] {
    try CNContactVCardSerialization.contacts(with: data).map { contact in
      let name = CNContactFormatter.string(from: contact, style: .fullName) ?? ""
      let phones = contact.phoneNumbers.map { $0.value.stringValue }.filter { !$0.isEmpty }
      let emails = contact.emailAddresses.map { String($0.value) }.filter { !$0.isEmpty }
      var p = Person(name: name.isEmpty ? contact.organizationName : name, organization: contact.organizationName,
                     phone: phones.first ?? "", email: emails.first ?? "")
      p.alternatePhones = Array(phones.dropFirst()); p.alternateEmails = Array(emails.dropFirst())
      guard p.valid else { throw BookError.invalid }
      return p
    }
  }
}
/// A navigation destination lives longer than the closure that constructed it.
/// Observe the book here and resolve by stable ID, never by a captured Person.
private struct LocalContactDestination: View {
  @EnvironmentObject private var book: AddressBook
  let id: UUID
  var myCard: Bool
  let edit: (Person) -> Void
  let deleted: () -> Void
  var footer: AnyView
  var back: (() -> Void)? = nil
  var chooseCard: (() -> Void)? = nil

  var body: some View {
    if let current = book.people.first(where: { $0.id == id }) {
      DetailView(person: current, myCard: myCard, edit: {
        if let latest = book.people.first(where: { $0.id == id }) { edit(latest) }
      }, deleted: deleted, footer: footer, back: back, chooseCard: chooseCard)
    } else {
      Text("This contact is no longer in your book.")
    }
  }
}

struct DetailView: View {
  @EnvironmentObject var book: AddressBook
  @Environment(\.openURL) var openURL
  @Environment(\.dismiss) var dismiss
  @Environment(\.colorScheme) var scheme
  @Environment(\.dynamicTypeSize) private var textSize
  let person: Person
  var myCard = false
  let edit: () -> Void
  let deleted: () -> Void
  var footer: AnyView = AnyView(EmptyView())
  var back: (() -> Void)? = nil
  var chooseCard: (() -> Void)? = nil
  @State private var confirm = false
  @State private var shareQR = false
  @State private var shareFields = false
  @State private var shareOrganization = false
  @State private var sharedNumbers: Set<String> = []
  @State private var sharedEmails: Set<String> = []
  @State private var exportCard = false
  @State private var chooseCall = false
  @State private var chooseMessage = false
  @State private var chooseEmail = false
  @State private var showTools = false
  private var palette: HomePalette { HomePalette(dark: scheme == .dark) }
  private func icon(_ name: String, _ label: String, action: @escaping () -> Void) -> some View {
    Button(action: action) {
      ContactGlyph(name: name, size: 19, color: palette.ink)
        .frame(width: 44, height: 44)
        .contentShape(Rectangle())
    }
    .buttonStyle(ContactPressStyle()).accessibilityLabel(label)
  }
  private func title(_ value: String) -> some View {
    Text(value).font(.caption.weight(.medium)).foregroundStyle(palette.subtle).padding(.top, 12).padding(.horizontal, 14)
  }
  private func dataRow(_ icon: String, _ value: String, _ detail: String? = nil,
                       actionGlyph: String? = nil, actionLabel: String? = nil, action: (() -> Void)? = nil) -> some View {
    Group {
      if textSize.isAccessibilitySize {
        VStack(alignment: .leading, spacing: 5) {
          detailValue(value, detail: detail)
          HStack {
            Image(systemName: icon).font(.title3).accessibilityHidden(true)
            Spacer(minLength: 2)
            if let action { self.icon(actionGlyph ?? (myCard ? "document.on.document" : icon), actionLabel ?? (myCard ? "Copy" : "Open"), action: action) }
          }
        }.frame(maxWidth: .infinity, alignment: .leading)
      } else {
        HStack(spacing: 10) {
          Image(systemName: icon).font(.title3).frame(width: 24)
          detailValue(value, detail: detail)
          Spacer(minLength: 2)
          if let action { self.icon(actionGlyph ?? (myCard ? "document.on.document" : icon), actionLabel ?? (myCard ? "Copy" : "Open"), action: action) }
        }
      }
    }.padding(.horizontal, 14).padding(.vertical, 5)
      .overlay(alignment: .bottom) { Rectangle().fill(palette.line).frame(height: 0.6).padding(.leading, 46) }
  }

  private func detailValue(_ value: String, detail: String?) -> some View {
    VStack(alignment: .leading, spacing: 2) {
      Text(value).font(.body).textSelection(.enabled).fixedSize(horizontal: false, vertical: true)
      if let detail { Text(detail).font(.subheadline).foregroundStyle(palette.subtle).fixedSize(horizontal: false, vertical: true) }
    }
  }
  private func actionTile(_ icon: String, _ label: String, primary: Bool = false, enabled: Bool = true, action: @escaping () -> Void) -> some View {
    Button(action: action) {
      VStack(spacing: 5) {
        ContactGlyph(name: icon, size: 19, color: primary ? .white : palette.blue).frame(width: 35, height: 35)
          .background(primary ? palette.blue : palette.selected, in: Circle())
        Text(label).font(.caption).multilineTextAlignment(.center)
      }.frame(maxWidth: .infinity)
    }.buttonStyle(ContactPressStyle()).disabled(!enabled).opacity(enabled ? 1 : 0.5)
  }
  private var detailActionPanel: some View {
    Group {
      if textSize.isAccessibilitySize {
        LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 12) { detailActionItems }
      } else {
        HStack(alignment: .top, spacing: 4) { detailActionItems }
      }
    }.padding(10).background(palette.paper, in: RoundedRectangle(cornerRadius: 11))
      .overlay { RoundedRectangle(cornerRadius: 11).stroke(palette.line, lineWidth: 0.8) }
  }

  @ViewBuilder private var detailActionItems: some View {
  if myCard {
    actionTile("qrcode", "Share QR", primary: true) { startSharing() }
    actionTile("wave.3.right", "Send Card") { startSharing() }
    actionTile("pencil", "Edit Card", action: edit)
    actionTile("square.and.arrow.down", "Export vCard") { startSharing() }
  } else {
    actionTile("phone.fill", "Call", primary: true, enabled: !person.callableNumbers.isEmpty) { chooseCall = true }
    actionTile("bubble.left", "Message", enabled: !person.callableNumbers.isEmpty) { chooseMessage = true }
    actionTile("video", "Video", enabled: false) {}
    actionTile("envelope", "Email", enabled: !person.usableEmails.isEmpty) { chooseEmail = true }
  }
  }

  @ViewBuilder private var detailFooterActions: some View {
    Button { startSharing() } label: {
      Text("Share Contact").font(.subheadline.weight(.semibold)).frame(maxWidth: .infinity, minHeight: 44)
        .background(palette.paper, in: RoundedRectangle(cornerRadius: 9))
        .overlay { RoundedRectangle(cornerRadius: 9).strokeBorder(palette.line, lineWidth: 0.8) }
    }.buttonStyle(ContactPressStyle())
    Button {
      book.message = "Blocking and spam reporting are managed by supported phone services."
    } label: {
      Text("Block & Report Spam").font(.subheadline.weight(.semibold)).frame(maxWidth: .infinity, minHeight: 44)
        .background(palette.paper, in: RoundedRectangle(cornerRadius: 9))
        .overlay { RoundedRectangle(cornerRadius: 9).strokeBorder(palette.line, lineWidth: 0.8) }
    }.buttonStyle(ContactPressStyle())
  }

  private var chosenCard: Person {
    let phones = person.numbers.filter { sharedNumbers.contains($0) }
    let emails = person.addresses.filter { sharedEmails.contains($0) }
    var card = Person(name: person.name, organization: shareOrganization ? person.organization : "",
                      phone: phones.first ?? "", email: emails.first ?? "")
    card.alternatePhones = Array(phones.dropFirst()); card.alternateEmails = Array(emails.dropFirst())
    return card
  }
  private func startSharing() {
    shareQR = false; shareOrganization = false; sharedNumbers = []; sharedEmails = []; exportCard = false; shareFields = true
  }
  private var qrImage: UIImage? {
    let filter = CIFilter.qrCodeGenerator()
    filter.message = Data(ContactTransfer.vCard([chosenCard]).utf8)
    guard let output = filter.outputImage else { return nil }
    let scaled = output.transformed(by: CGAffineTransform(scaleX: 8, y: 8))
    guard let cg = CIContext().createCGImage(scaled, from: scaled.extent) else { return nil }
    return UIImage(cgImage: cg)
  }
  var body: some View {
    VStack(spacing: 0) {
      HStack {
        icon("chevron.left", "Back") { if let back { back() } else { dismiss() } }
        if myCard { Text("My Card").font(.title2.bold()) }
        Spacer()
        if !myCard {
          icon(person.favorite ? "star.fill" : "star", person.favorite ? "Remove from favorites" : "Add to favorites") {
            // Toggle the current saved record, not a previously displayed snapshot.
            guard var current = book.people.first(where: { $0.id == person.id }) else { return }
            current.favorite.toggle()
            if let next = try? Directory.put(book.people, current) { _ = book.save(next) }
          }.accessibilityIdentifier("toggle-favorite")
        } else {
          icon("person.text.rectangle", "Share card") { startSharing() }
        }
        icon("pencil", "Edit", action: edit).accessibilityIdentifier("edit-person")
        icon("ellipsis", "More contact actions") { showTools = true }
      }.padding(.horizontal, 10).padding(.vertical, 5)
      ScrollView {
        VStack(spacing: 12) {
          VStack(spacing: 4) {
            Text(person.initials).font(.system(size: 31, weight: .semibold)).foregroundStyle(palette.blue)
              .frame(width: 68, height: 68).background(palette.selected, in: Circle())
              .padding(4).overlay { Circle().stroke(palette.line, lineWidth: 1) }
            Text(person.name).font(.title2.weight(.bold)).multilineTextAlignment(.center)
            if !person.organization.isEmpty || !(person.title ?? "").isEmpty {
              Text((["Local"] + [person.title ?? "", person.organization].filter { !$0.isEmpty }).joined(separator: " · "))
                .font(.subheadline).foregroundStyle(palette.subtle).multilineTextAlignment(.center)
            }
            if myCard { Text("My Profile Card · Local").font(.caption).padding(7).background(palette.selected, in: Capsule()).foregroundStyle(palette.blue) }
            else if person.favorite || !(person.labels ?? []).isEmpty {
              ViewThatFits(in: .horizontal) {
                HStack(spacing: 5) {
                  ForEach(person.labels ?? [], id: \.self) { label in Text(label).font(.caption).padding(6).background(palette.card, in: Capsule()) }
                  if person.favorite { Text("Favorite ★").font(.caption).padding(6).background(palette.card, in: Capsule()) }
                }
                Text((person.labels ?? []).joined(separator: " · ") + (person.favorite ? " · Favorite ★" : ""))
                  .font(.caption).multilineTextAlignment(.center).padding(7).background(palette.card, in: Capsule())
              }
            }
          }
          detailActionPanel
          VStack(alignment: .leading, spacing: 0) {
            title(myCard ? "MY CONTACT NUMBERS" : "PHONE NUMBERS")
            if person.numbers.isEmpty { dataRow("phone", "No phone numbers") }
            ForEach(Array(person.numbers.enumerated()), id: \.offset) { entry in
              dataRow("phone", entry.element, action: {
                if myCard { UIPasteboard.general.string = entry.element }
                else if let number = Person(phone: entry.element).dialDigits { launch("tel", number) }
              })
            }
            title("EMAIL ADDRESSES")
            if person.addresses.isEmpty { dataRow("envelope", "No email addresses") }
            ForEach(Array(person.addresses.enumerated()), id: \.offset) { entry in
              dataRow("envelope", entry.element, action: {
                if myCard { UIPasteboard.general.string = entry.element }
                else if let address = Person(email: entry.element).mailAddress { launch("mailto", address) }
              })
            }
            title(myCard ? "WORK & ORGANIZATIONS" : "ORGANIZATION & WORK")
            dataRow("briefcase", person.organization.isEmpty ? "No organization" : person.organization,
                    person.workContext.isEmpty ? nil : person.workContext.joined(separator: " · "),
                    actionGlyph: "chevron.right", actionLabel: "Edit work details", action: edit)
            if myCard || !(person.birthday ?? "").isEmpty || !(person.website ?? "").isEmpty || !(person.address ?? "").isEmpty {
              title("PERSONAL DETAILS & SOCIALS")
              if myCard || !(person.birthday ?? "").isEmpty {
                dataRow("birthday.cake", "Birthday", person.birthday ?? "Not added",
                        actionGlyph: "chevron.right", actionLabel: "Edit birthday", action: edit)
              }
              if myCard || !(person.website ?? "").isEmpty {
                dataRow("globe", "Website & Social", person.website ?? "Not added",
                        actionGlyph: "chevron.right", actionLabel: "Edit website", action: edit)
              }
              if myCard || !(person.address ?? "").isEmpty {
                dataRow("location", "Address", person.address ?? "Not added",
                        actionGlyph: "chevron.right", actionLabel: "Edit address", action: edit)
              }
            }
            if myCard {
              title("MY QR CODE PREVIEW")
              Button { startSharing() } label: {
                HStack {
                  Image(systemName: "qrcode").font(.largeTitle).frame(width: 48,height: 48)
                  VStack(alignment: .leading) { Text("Scan to exchange contact").font(.headline); Text("Show full QR code").font(.caption).foregroundStyle(palette.blue) }
                  Spacer()
                }.padding(12)
              }.buttonStyle(ContactPressStyle())
            } else {
              title("LABELS & GROUPS")
              dataRow("tag", (person.labels ?? []).isEmpty ? "Unlabeled" : (person.labels ?? []).joined(separator: " · "))
              VStack(alignment: .leading, spacing: 4) {
                Text("RECENT INTERACTIONS").font(.caption.weight(.medium)).foregroundStyle(palette.subtle)
                Text("Interaction history unavailable").font(.subheadline)
                Text("iPhone does not provide this call history.").font(.caption).foregroundStyle(palette.subtle)
              }.padding(10).frame(maxWidth: .infinity, alignment: .leading)
                .background(palette.card, in: RoundedRectangle(cornerRadius: 9)).padding(8)
            }
            title("NOTES")
            dataRow("square.and.pencil", person.note.isEmpty ? "No notes" : person.note)
          }.background(palette.paper, in: RoundedRectangle(cornerRadius: 11))
            .overlay { RoundedRectangle(cornerRadius: 11).stroke(palette.line, lineWidth: 0.8) }
          ViewThatFits(in: .horizontal) {
            HStack(spacing: 8) { detailFooterActions }
            VStack(spacing: 8) { detailFooterActions }
          }
          Button("Delete contact", role: .destructive) { confirm = true }.accessibilityIdentifier("delete-person").padding(.bottom, 12)
        }.padding(15)
      }
      footer
    }.background(palette.background.ignoresSafeArea()).foregroundStyle(palette.ink)
      .accessibilityHidden(detailDialogVisible)
      .disabled(detailDialogVisible)
      .overlay { detailDialog }
      .fullScreenCover(isPresented: $shareFields, onDismiss: clearShareSelection) {
        selectedSharingPage
      }
  }

  private var detailDialogVisible: Bool { chooseCall || chooseMessage || chooseEmail || showTools || confirm }
  private func closeDetailDialog() {
    chooseCall = false; chooseMessage = false; chooseEmail = false; showTools = false; confirm = false
  }

  @ViewBuilder private var detailDialog: some View {
    if confirm {
      TactileCard(title: "Delete this contact?", detail: "This moves the local contact to Recently Deleted for up to 30 days.", palette: palette, cancel: closeDetailDialog) {
        TactileAction(title: "Delete", glyph: "trash", palette: palette, action: {
          closeDetailDialog()
          if book.remove(person) { deleted() }
        }, destructive: true).accessibilityIdentifier("contacts-confirm-delete")
        TactileAction(title: "Keep contact", glyph: "", palette: palette, action: closeDetailDialog)
          .accessibilityIdentifier("contacts-confirm-keep")
      }
    } else if chooseCall || chooseMessage {
      let call = chooseCall
      TactileCard(title: "Choose a number", detail: call ? "Open the phone app with the selected number." : "Compose a message to the selected number.",
                  palette: palette, cancel: closeDetailDialog) {
        ForEach(Array(Set(person.callableNumbers)).sorted(), id: \.self) { value in
          TactileAction(title: value, glyph: call ? "phone" : "bubble.left", palette: palette, action: {
            closeDetailDialog()
            if let number = Person(phone: value).dialDigits { launch(call ? "tel" : "sms", number) }
          })
        }
        TactileAction(title: "Cancel", glyph: "", palette: palette, action: closeDetailDialog)
      }
    } else if chooseEmail {
      TactileCard(title: "Choose an email address", detail: "Open your email app to compose a message.", palette: palette, cancel: closeDetailDialog) {
        ForEach(Array(Set(person.usableEmails)).sorted(), id: \.self) { value in
          TactileAction(title: value, glyph: "envelope", palette: palette, action: {
            closeDetailDialog()
            if let address = Person(email: value).mailAddress { launch("mailto", address) }
          })
        }
        TactileAction(title: "Cancel", glyph: "", palette: palette, action: closeDetailDialog)
      }
    } else if showTools {
      TactileCard(title: "Contact actions", detail: "Manage this local contact.", palette: palette, cancel: closeDetailDialog) {
        TactileAction(title: "Edit", glyph: "pencil", palette: palette, action: { closeDetailDialog(); edit() })
        if let chooseCard {
          TactileAction(title: "Choose a different My Card", glyph: "person.crop.circle", palette: palette, action: { closeDetailDialog(); chooseCard() })
        }
        TactileAction(title: "Delete contact", glyph: "trash", palette: palette, action: { closeDetailDialog(); confirm = true }, destructive: true)
        TactileAction(title: "Cancel", glyph: "", palette: palette, action: closeDetailDialog)
      }
    }
  }

  private func clearShareSelection() {
    shareQR = false
    shareOrganization = false
    sharedNumbers = []
    sharedEmails = []
    exportCard = false
  }

  private func shareFieldCard<Content: View>(_ title: String, @ViewBuilder content: () -> Content) -> some View {
    VStack(alignment: .leading, spacing: 6) {
      Text(title.uppercased()).font(.caption).foregroundStyle(palette.subtle).accessibilityAddTraits(.isHeader)
      VStack(alignment: .leading, spacing: 0, content: content)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(palette.paper, in: RoundedRectangle(cornerRadius: 11))
        .overlay { RoundedRectangle(cornerRadius: 11).strokeBorder(palette.line, lineWidth: 0.65).allowsHitTesting(false) }
    }
  }

  private var selectedFieldChoices: some View {
    shareFieldCard("Selected contact fields") {
      HStack(alignment: .top, spacing: 10) {
        Image(systemName: "person.crop.circle").font(.title3).foregroundStyle(palette.blue).accessibilityHidden(true)
        VStack(alignment: .leading, spacing: 3) {
          Text(person.name).font(.headline).fixedSize(horizontal: false, vertical: true)
          Text("Name is always included").font(.caption).foregroundStyle(palette.subtle)
        }
        Spacer(minLength: 0)
        Image(systemName: "checkmark.circle.fill").foregroundStyle(palette.blue).accessibilityHidden(true)
      }.padding(12).frame(minHeight: 44)
      if !person.organization.isEmpty {
        Divider().background(palette.line)
        Toggle(person.organization, isOn: $shareOrganization).padding(12).frame(minHeight: 44)
          .accessibilityIdentifier("contacts-share-organization")
      }
      ForEach(Array(Set(person.numbers)).sorted(), id: \.self) { value in
        Divider().background(palette.line)
        Toggle(value, isOn: Binding(
          get: { sharedNumbers.contains(value) },
          set: { enabled in
            if enabled { sharedNumbers.insert(value) } else { sharedNumbers.remove(value) }
            shareQR = false
          }
        )).padding(12).frame(minHeight: 44)
      }
      ForEach(Array(Set(person.addresses)).sorted(), id: \.self) { value in
        Divider().background(palette.line)
        Toggle(value, isOn: Binding(
          get: { sharedEmails.contains(value) },
          set: { enabled in
            if enabled { sharedEmails.insert(value) } else { sharedEmails.remove(value) }
            shareQR = false
          }
        )).padding(12).frame(minHeight: 44)
      }
    }
  }

  private var selectedShareActions: some View {
    shareFieldCard("Share or export") {
      Button { shareQR.toggle() } label: {
        Label(shareQR ? "Hide QR" : "Show selected QR", systemImage: "qrcode")
          .frame(maxWidth: .infinity, alignment: .leading).frame(minHeight: 44).padding(.horizontal, 12)
      }.buttonStyle(ContactPressStyle()).accessibilityIdentifier("contacts-share-qr")
      if shareQR {
        if let image = qrImage {
          Image(uiImage: image).interpolation(.none).resizable().scaledToFit()
            .frame(maxWidth: 260, maxHeight: 260).padding(10)
            .frame(maxWidth: .infinity).accessibilityLabel("QR code containing only the selected contact fields")
        } else {
          Text("Selected fields are too large for QR.").font(.caption).foregroundStyle(palette.subtle).padding(12)
        }
      }
      Divider().background(palette.line)
      ShareLink(item: ContactTransfer.vCard([chosenCard])) {
        Label("Share selected card as text", systemImage: "square.and.arrow.up")
          .frame(maxWidth: .infinity, alignment: .leading).frame(minHeight: 44).padding(.horizontal, 12)
      }.buttonStyle(ContactPressStyle())
      Divider().background(palette.line)
      Button { exportCard = true } label: {
        Label("Save selected vCard file", systemImage: "arrow.down.doc")
          .frame(maxWidth: .infinity, alignment: .leading).frame(minHeight: 44).padding(.horizontal, 12)
      }.buttonStyle(ContactPressStyle()).accessibilityIdentifier("contacts-share-export")
    }
  }

  private var selectedSharingPage: some View {
    VStack(spacing: 0) {
      HStack(spacing: 7) {
        icon("chevron.left", "Back") { shareFields = false }
          .accessibilityIdentifier("contacts-share-back")
        Text("Share Contact").font(.headline).fixedSize(horizontal: false, vertical: true)
          .accessibilityAddTraits(.isHeader).accessibilityIdentifier("contacts-share-title")
        Spacer(minLength: 4)
        icon("xmark", "Close") { shareFields = false }
      }.padding(.horizontal, 8).frame(maxWidth: 560).frame(maxWidth: .infinity)
      palette.line.frame(height: 0.65).accessibilityHidden(true)
      ScrollView {
        VStack(alignment: .leading, spacing: 15) {
          Text("Choose only the fields you want to share. Name is included. Job title, department, birthday, website, postal address, notes and labels are excluded.")
            .font(.subheadline).foregroundStyle(palette.subtle).fixedSize(horizontal: false, vertical: true)
          selectedFieldChoices
          selectedShareActions
          Label("Your selection stays on this device until you explicitly choose a share or file destination. Anyone who sees a displayed QR can read its selected fields.", systemImage: "lock.shield")
            .font(.caption).foregroundStyle(palette.subtle).fixedSize(horizontal: false, vertical: true)
        }.frame(maxWidth: .infinity, alignment: .leading)
         .padding(.horizontal, 14).padding(.top, 13).padding(.bottom, 20)
         .frame(maxWidth: 560).frame(maxWidth: .infinity)
      }
    }.background(palette.background.ignoresSafeArea()).foregroundStyle(palette.ink).tint(palette.blue)
      .onChange(of: shareOrganization) { _ in shareQR = false }
      .fileExporter(isPresented: $exportCard,
        document: ContactExport(data: Data(ContactTransfer.vCard([chosenCard]).utf8)),
        contentType: .vCard, defaultFilename: "grapsee-contact") { _ in }
  }

  func launch(_ scheme: String, _ value: String) {
    var c = URLComponents(); c.scheme = scheme; c.path = value
    guard let url = c.url else { return }
    openURL(url) { accepted in if !accepted { book.message = "No app accepted this action." } }
  }
}

struct EditView: View {
  @Environment(\.dismiss) var dismiss
  @Environment(\.colorScheme) private var scheme
  let initial: Person
  let isNew: Bool
  let submit: (Person) -> Bool
  @State private var draft: Person
  @State private var discard = false
  @State private var failure = false
  init(initial: Person, isNew: Bool, submit: @escaping (Person) -> Bool) {
    self.initial = initial
    self.isNew = isNew
    self.submit = submit
    _draft = State(initialValue: initial)
  }
  private var palette: HomePalette { HomePalette(dark: scheme == .dark) }
  private var dialogVisible: Bool { discard || failure }
  private func cancel() { if draft == initial { dismiss() } else { discard = true } }
  private func card<Content: View>(_ title: String, @ViewBuilder content: () -> Content) -> some View {
    VStack(alignment: .leading, spacing: 6) {
      Text(title.uppercased()).font(.caption).foregroundStyle(palette.subtle).accessibilityAddTraits(.isHeader)
      VStack(alignment: .leading, spacing: 0, content: content)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(palette.paper, in: RoundedRectangle(cornerRadius: 11))
        .overlay { RoundedRectangle(cornerRadius: 11).strokeBorder(palette.line, lineWidth: 0.7).allowsHitTesting(false) }
    }
  }
  private var separator: some View { palette.line.frame(height: 0.6).accessibilityHidden(true) }
  private func fieldRow<Content: View>(_ glyph: String, @ViewBuilder content: () -> Content) -> some View {
    HStack(alignment: .center, spacing: 10) {
      ContactGlyph(name: glyph, size: 17, color: palette.subtle).frame(width: 23)
      content()
    }.padding(.horizontal, 12).padding(.vertical, 8).frame(minHeight: 44)
  }
  private var primaryFields: some View {
    card("Contact details · only a name is required") {
      fieldRow("person.crop.circle") {
        TextField("Name", text: $draft.name).accessibilityIdentifier("contact-name")
      }
      separator
      fieldRow("briefcase") {
        TextField("Organization", text: $draft.organization).accessibilityIdentifier("contact-organization")
      }
      separator
      fieldRow("phone") { TextField("Phone", text: $draft.phone).keyboardType(.phonePad) }
      separator
      fieldRow("envelope") {
        TextField("Email", text: $draft.email).keyboardType(.emailAddress)
          .textInputAutocapitalization(.never).autocorrectionDisabled()
      }
    }
  }
  private var additionalFields: some View {
    card("Additional contact information") {
      ForEach((draft.alternatePhones ?? []).indices, id: \.self) { index in
        fieldRow("phone") {
          TextField("Additional phone", text: Binding(get: {
            guard draft.alternatePhones?.indices.contains(index) == true else { return "" }
            return draft.alternatePhones?[index] ?? ""
          }, set: { if draft.alternatePhones?.indices.contains(index) == true { draft.alternatePhones?[index] = $0 } })).keyboardType(.phonePad)
          Button(role: .destructive) { if draft.alternatePhones?.indices.contains(index) == true { draft.alternatePhones?.remove(at: index) } } label: {
            Image(systemName: "minus.circle").frame(minWidth: 44, minHeight: 44).accessibilityLabel("Remove additional phone")
          }
        }
        separator
      }
      fieldRow("plus") {
        Button("Add phone number") { draft.alternatePhones = (draft.alternatePhones ?? []) + [""] }
          .disabled((draft.alternatePhones ?? []).count >= 50)
      }
      separator
      ForEach((draft.alternateEmails ?? []).indices, id: \.self) { index in
        fieldRow("envelope") {
          TextField("Additional email", text: Binding(get: {
            guard draft.alternateEmails?.indices.contains(index) == true else { return "" }
            return draft.alternateEmails?[index] ?? ""
          }, set: { if draft.alternateEmails?.indices.contains(index) == true { draft.alternateEmails?[index] = $0 } })).keyboardType(.emailAddress)
            .textInputAutocapitalization(.never).autocorrectionDisabled()
          Button(role: .destructive) { if draft.alternateEmails?.indices.contains(index) == true { draft.alternateEmails?.remove(at: index) } } label: {
            Image(systemName: "minus.circle").frame(minWidth: 44, minHeight: 44).accessibilityLabel("Remove additional email")
          }
        }
        separator
      }
      fieldRow("plus") {
        Button("Add email address") { draft.alternateEmails = (draft.alternateEmails ?? []) + [""] }
          .disabled((draft.alternateEmails ?? []).count >= 50)
      }
    }
  }
  private func localField(_ keyPath: WritableKeyPath<Person, String?>) -> Binding<String> {
    Binding(get: { draft[keyPath: keyPath] ?? "" }, set: { draft[keyPath: keyPath] = $0 })
  }
  private var workFields: some View {
    card("Work & organization") {
      fieldRow("briefcase") {
        TextField("Job title", text: localField(\.title)).accessibilityIdentifier("contact-job-title")
      }
      separator
      fieldRow("person.2") {
        TextField("Department", text: localField(\.department)).accessibilityIdentifier("contact-department")
      }
    }
  }
  private var personalFields: some View {
    card("Personal details · local only") {
      fieldRow("birthday.cake") {
        TextField("Birthday", text: localField(\.birthday)).accessibilityIdentifier("contact-birthday")
      }
      separator
      fieldRow("globe") {
        TextField("Website & Social", text: localField(\.website))
          .textInputAutocapitalization(.never).autocorrectionDisabled()
          .accessibilityIdentifier("contact-website")
      }
      separator
      fieldRow("location") {
        TextField("Address", text: localField(\.address), axis: .vertical).lineLimit(2...5)
          .accessibilityIdentifier("contact-address")
      }
    }
  }
  var body: some View {
    VStack(spacing: 0) {
      HStack(spacing: 8) {
        Button("Cancel", action: cancel).frame(minHeight: 44)
        Spacer(minLength: 0)
        Text(isNew ? "New person" : "Edit person").font(.headline).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
        Spacer(minLength: 0)
        Button("Save") { if !submit(draft.trimmed) { failure = true } }.frame(minHeight: 44)
          .accessibilityIdentifier("save-person").disabled(!draft.trimmed.valid)
      }.padding(.horizontal, 12).frame(maxWidth: 560).frame(maxWidth: .infinity)
      separator
      ScrollView {
        VStack(alignment: .leading, spacing: 15) {
          primaryFields
          additionalFields
          workFields
          personalFields
          card("Notes") {
            fieldRow("square.and.pencil") {
              TextField("Add a note", text: $draft.note, axis: .vertical).lineLimit(3...8)
            }
          }
          if !draft.name.cleaned.isEmpty && !draft.trimmed.valid {
            Text("Shorten a field: name 120; organization, job title and department 160; birthday and phone 80; email 254; website and address 500; notes 2,000.").font(.caption).foregroundStyle(palette.subtle)
          }
        }.padding(.horizontal, 14).padding(.top, 13).padding(.bottom, 20)
          .frame(maxWidth: 560).frame(maxWidth: .infinity)
      }.scrollDismissesKeyboard(.interactively)
    }.background(palette.background.ignoresSafeArea()).foregroundStyle(palette.ink).tint(palette.blue)
      .interactiveDismissDisabled(draft != initial)
      .accessibilityHidden(dialogVisible).disabled(dialogVisible)
      .overlay {
        if discard {
          TactileCard(title: "Discard changes?", detail: "The unsaved edits will not be kept.", palette: palette, cancel: { discard = false }) {
            TactileAction(title: "Discard", glyph: "trash", palette: palette, action: { discard = false; dismiss() }, destructive: true)
            TactileAction(title: "Keep editing", glyph: "", palette: palette, action: { discard = false })
          }
        } else if failure {
          TactileCard(title: "Could not save", detail: "Your draft is still here. Try again before leaving.", palette: palette, cancel: { failure = false }) {
            TactileAction(title: "OK", glyph: "checkmark", palette: palette, action: { failure = false }, primary: true)
          }
        }
      }
  }
}
