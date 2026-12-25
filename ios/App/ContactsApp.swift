import SwiftUI
import Contacts
import UIKit

@MainActor final class AddressBook: ObservableObject {
  @Published var people: [Person] = []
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
      people = try file.read()
      unreadable = false
    } catch { unreadable = true }
  }
  func save(_ rows: [Person]) -> Bool {
    guard !unreadable && !saving else { return false }
    message = nil
    saving = true
    defer { saving = false }
    do {
      try file.write(rows)
      people = rows
      return true
    } catch {
      message = "Your changes weren’t saved. Your previous address book has not been replaced."
      return false
    }
  }
}
@main @MainActor struct ContactsApp: App {
  @StateObject var book = AddressBook()
  var body: some Scene {
    WindowGroup { PeopleView().environmentObject(book) }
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

  private static func canRead() -> Bool {
    let value = CNContactStore.authorizationStatus(for: .contacts)
    if value == .authorized { return true }
    if #available(iOS 18.0, *), value == .limited { return true }
    return false
  }

  func connect() {
    if Self.canRead() {
      optedIn = true
      UserDefaults.standard.set(true, forKey: "contacts.deviceReadOptIn")
      refresh()
    } else if CNContactStore.authorizationStatus(for: .contacts) == .notDetermined {
      CNContactStore().requestAccess(for: .contacts) { [weak self] _, _ in
        Task { @MainActor in
          guard let self else { return }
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
    optedIn = false
    UserDefaults.standard.removeObject(forKey: "contacts.deviceReadOptIn")
    people = []
    connected = false
    status = "Device contacts not connected"
  }

  func activate() { foreground = true; refresh() }
  func suspend() { foreground = false; generation += 1; people = [] }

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
  var labels: [String] { device?.labels ?? [] }
  var avatar: Data? { device?.thumbnail }
  var number: String? {
    if let local { return local.dialDigits }
    return device?.numbers.compactMap { Person(phone: $0).dialDigits }.first
  }
  var initials: String { Person(name: name).initials }
}

private struct HomePalette {
  let dark: Bool
  var background: Color { dark ? Color(red: 0.086, green: 0.098, blue: 0.114) : Color(red: 0.982, green: 0.976, blue: 0.958) }
  var paper: Color { dark ? Color(red: 0.118, green: 0.13, blue: 0.15) : Color(red: 0.994, green: 0.99, blue: 0.976) }
  var card: Color { dark ? Color(red: 0.145, green: 0.157, blue: 0.184) : Color(red: 0.98, green: 0.958, blue: 0.916) }
  var line: Color { dark ? Color(red: 0.25, green: 0.263, blue: 0.29) : Color(red: 0.856, green: 0.84, blue: 0.805) }
  var ink: Color { dark ? Color(red: 0.94, green: 0.95, blue: 0.98) : Color(red: 0.071, green: 0.086, blue: 0.112) }
  var subtle: Color { dark ? Color(red: 0.69, green: 0.72, blue: 0.78) : Color(red: 0.35, green: 0.36, blue: 0.38) }
  var blue: Color { dark ? Color(red: 0.53, green: 0.70, blue: 1) : Color(red: 0.13, green: 0.34, blue: 0.72) }
  var selected: Color { dark ? Color(red: 0.16, green: 0.23, blue: 0.36) : Color(red: 0.85, green: 0.89, blue: 0.96) }
}

private enum HomeFilter: Hashable {
  case all, favorites, group(String), unlabeled
}

private enum HomePanel: String, Identifiable {
  case menu, settings, groups, manage, profile, filters
  var id: String { rawValue }
}

@MainActor struct PeopleView: View {
  @EnvironmentObject var book: AddressBook
  @Environment(\.colorScheme) private var scheme
  @Environment(\.dynamicTypeSize) private var textSize
  @Environment(\.scenePhase) private var scenePhase
  @Environment(\.openURL) private var openURL
  @StateObject private var device = DeviceBook()
  @State private var query = ""
  @FocusState private var searchFocused: Bool
  @State private var filter: HomeFilter = .all
  @State private var descending = false
  @State private var draft: DraftRoute?
  @State private var path: [UUID] = []
  @State private var panel: HomePanel?
  @State private var deviceSelection: DevicePerson?
  @AppStorage("contacts.personalCard") private var personalCard = ""
  private var palette: HomePalette { HomePalette(dark: scheme == .dark) }
  private var myCard: Person? { book.people.first { $0.id.uuidString == personalCard } }
  private var all: [HomeContact] {
    book.people.map { HomeContact(local: $0, device: nil) } + device.people.map { HomeContact(local: nil, device: $0) }
  }
  private var groups: [String] { Array(Set(device.people.flatMap(\.labels))).sorted() }
  private var favorites: [HomeContact] { all.filter(\.favorite).sorted { $0.name.localizedStandardCompare($1.name) == .orderedAscending } }
  private func filtered(_ value: HomeFilter) -> [HomeContact] {
    all.filter { row in
      switch value {
      case .all: return true
      case .favorites: return row.favorite
      case .group(let name): return row.labels.contains(name)
      case .unlabeled: return row.labels.isEmpty && (row.local != nil || row.device?.labelsKnown == true)
      }
    }
  }
  private var visible: [HomeContact] {
    let localMatches = Set(Directory.visible(book.people, query).map(\.id))
    let q = query.cleaned.folded
    return filtered(filter).filter { row in
      if let person = row.local { return localMatches.contains(person.id) }
      let fields = [row.name, row.organization] + (row.device?.numbers ?? []) + (row.device?.emails ?? [])
      return q.isEmpty || fields.contains { $0.folded.contains(q) }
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
        header
        if book.unreadable {
          VStack(spacing: 14) {
            Image(systemName: "book.closed").font(.largeTitle)
            Text("Could not open this address book").font(.headline)
            Text("Nothing was changed.")
            Button("Try again") { book.reload() }
          }.padding()
          Spacer()
        } else {
          directory
          tabBar
        }
      }
      .background(palette.background.ignoresSafeArea())
      .foregroundStyle(palette.ink)
      .toolbar(.hidden, for: .navigationBar)
      .navigationDestination(for: UUID.self) { id in
        if let person = book.people.first(where: { $0.id == id }) {
          DetailView(person: person, edit: { draft = DraftRoute(person: person, isNew: false) },
            deleted: { if path.last == id { path.removeLast() } }).toolbar(.visible, for: .navigationBar)
        } else { Text("This contact is no longer in your book.") }
      }
    }
    .tint(palette.blue)
    .task { if scenePhase == .active { device.activate() } }
    .onChange(of: scenePhase) { value in
      deviceSelection = nil
      if value == .active { device.activate() } else { device.suspend() }
    }
    .onReceive(NotificationCenter.default.publisher(for: .CNContactStoreDidChange)) { _ in
      guard scenePhase == .active else { return }
      deviceSelection = nil
      device.refresh()
    }
    .sheet(item: $panel) { item in panelView(item) }
    .sheet(item: $deviceSelection) { row in DeviceDetails(row: row, palette: palette) }
    .sheet(item: $draft) { route in
      EditView(initial: route.person, isNew: route.isNew) { updated in
        guard let next = try? Directory.put(book.people, updated), book.save(next) else { return false }
        draft = nil
        if route.isNew { path.append(updated.id) }
        return true
      }
    }
    .alert("Contacts", isPresented: Binding(
      get: { book.message != nil && draft == nil }, set: { if !$0 { book.message = nil } })) {
      Button("OK") { book.message = nil }
    } message: { Text(book.message ?? "") }
  }

  private var header: some View {
    HStack(spacing: 10) {
      Button { panel = .profile } label: {
        if let myCard { avatar(HomeContact(local: myCard, device: nil), size: 30) }
        else { Image(systemName: "person.crop.circle.fill").font(.system(size: 30)).foregroundStyle(palette.subtle) }
      }.buttonStyle(.plain).frame(minWidth: 44, minHeight: 44).accessibilityLabel("My Card")
      VStack(alignment: .leading, spacing: 1) {
        Text("Contacts").font(.title2.weight(.semibold))
        Text("\(all.count) \(all.count == 1 ? "contact" : "contacts")").font(.subheadline).foregroundStyle(palette.subtle)
      }
      Spacer(minLength: 4)
      iconButton("plus", "Add person") { draft = DraftRoute(person: Person(), isNew: true) }
        .accessibilityIdentifier("add-person").disabled(book.unreadable)
      iconButton("line.3.horizontal", "Menu") { panel = .menu }
    }.padding(.horizontal, 15).padding(.top, 14).padding(.bottom, 12)
  }
  private var directory: some View {
    let rows = visible
    let keys = Array(Set(rows.map(section))).sorted { descending ? $0 > $1 : $0 < $1 }
    let suffixes = Directory.listPhoneSuffixes(rows.compactMap(\.local))
    return ScrollViewReader { proxy in
      ScrollView {
        LazyVStack(alignment: .leading, spacing: 0) {
          searchBar.padding(.horizontal, 15).padding(.bottom, 14)
          chipStrip.padding(.bottom, 15)
          if filter == .all && query.isEmpty {
            profileCard.padding(.horizontal, 15)
            favoriteStrip.padding(.top, 15)
          }
          caption(filter == .favorites ? "FAVORITES" : "ALL CONTACTS").padding(.horizontal, 15)
            .padding(.top, 16).padding(.bottom, 5)
          if rows.isEmpty {
            VStack(alignment: .leading, spacing: 9) {
              Text(query.isEmpty ? (filter == .favorites ? "No favorites yet" : "No contacts here") : "No matches").font(.headline)
              Text(query.isEmpty ? "Add a person or connect device contacts to get started." : "Try another name, organization, phone or email.")
                .font(.subheadline).foregroundStyle(palette.subtle)
              if query.isEmpty && !device.connected {
                Button("Connect device contacts") { panel = .settings }.foregroundStyle(palette.blue)
              }
            }.padding(15)
          } else {
            ForEach(keys, id: \.self) { key in
              Text(key).font(.headline).frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 15).padding(.vertical, 4)
                .background(palette.card.opacity(0.5)).overlay(alignment: .bottom) { Rectangle().fill(palette.line).frame(height: 0.6) }
                .id("section-" + key)
              ForEach(rows.filter { section($0) == key }) { row in contactRow(row, suffixes: suffixes) }
            }
          }
        }.padding(.bottom, 10)
      }
      .scrollDismissesKeyboard(.interactively)
      .overlay(alignment: .trailing) {
        if !keys.isEmpty && !textSize.isAccessibilitySize {
          VStack(spacing: 0) {
            ForEach(Array("ABCDEFGHIJKLMNOPQRSTUVWXYZ#"), id: \.self) { letter in
              Button {
                if keys.contains(String(letter)) { proxy.scrollTo("section-" + String(letter), anchor: .top) }
              } label: {
                Text(String(letter)).font(.system(size: 8)).foregroundStyle(keys.contains(String(letter)) ? palette.blue : palette.subtle)
                  .frame(width: 15, height: 12)
              }.buttonStyle(.plain).disabled(!keys.contains(String(letter)))
            }
          }.padding(.vertical, 4).background(palette.card, in: Capsule())
            .padding(.trailing, 2)
        }
      }
    }
  }

  private var searchBar: some View {
    HStack(spacing: 8) {
      Image(systemName: "magnifyingglass").font(.title3).foregroundStyle(palette.subtle)
      TextField("Search \(all.count) contacts…", text: $query).focused($searchFocused)
        .font(.body).accessibilityIdentifier("contact-search")
      if !query.isEmpty {
        Button { query = "" } label: { Image(systemName: "xmark.circle.fill").foregroundStyle(palette.subtle) }
          .buttonStyle(.plain).accessibilityLabel("Clear search")
      }
      iconButton("mic", "Keyboard dictation") {
        searchFocused = true
        book.message = "Use the microphone on your iPhone keyboard to dictate your search, if available."
      }
      iconButton("slider.horizontal.3", "Filter and sort") { panel = .filters }
    }.padding(.leading, 12).padding(.trailing, 3)
      .background(palette.paper, in: RoundedRectangle(cornerRadius: 9))
      .overlay { RoundedRectangle(cornerRadius: 9).stroke(palette.line, lineWidth: 0.8) }
      .shadow(color: .black.opacity(0.04), radius: 2, y: 1)
  }

  private var chipStrip: some View {
    ScrollView(.horizontal, showsIndicators: false) {
      HStack(spacing: 7) {
        chip("All", .all)
        chip("Favorites", .favorites)
        ForEach(groups, id: \.self) { label in chip(label, .group(label)) }
        chip("Unlabeled", .unlabeled)
      }.padding(.horizontal, 15)
    }
  }
  private func chip(_ title: String, _ value: HomeFilter) -> some View {
    Button { filter = value } label: {
      VStack(spacing: 0) {
        Text(title).font(.subheadline.weight(.semibold))
        Text("(\(filtered(value).count))").font(.caption).foregroundStyle(filter == value ? palette.blue : palette.subtle)
      }.padding(.horizontal, 12).padding(.vertical, 5)
        .foregroundStyle(filter == value ? palette.blue : palette.ink)
        .background(filter == value ? palette.selected : palette.background, in: Capsule())
        .overlay { Capsule().stroke(filter == value ? Color.clear : palette.line, lineWidth: 0.7) }
    }.buttonStyle(.plain).accessibilityAddTraits(filter == value ? .isSelected : [])
  }
  private var profileCard: some View {
    VStack(alignment: .leading, spacing: 6) {
      caption("MY CARD")
      Button { if let myCard { path.append(myCard.id) } else { panel = .profile } } label: {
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
      }.buttonStyle(.plain)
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
        ScrollView(.horizontal, showsIndicators: false) {
          HStack(alignment: .top, spacing: 12) {
            ForEach(Array(favorites.prefix(6))) { row in
              Button { select(row) } label: {
                VStack(spacing: 4) {
                  avatar(row, size: 48)
                  Text(row.name).font(.caption).multilineTextAlignment(.center).lineLimit(2)
                }.frame(width: 51)
              }.buttonStyle(.plain).accessibilityLabel("Favorite " + row.name)
            }
          }.padding(.horizontal, 15)
        }
      }
    }
  }
  private func caption(_ label: String) -> some View { Text(label).font(.caption.weight(.medium)).foregroundStyle(palette.subtle) }
  private func iconButton(_ system: String, _ label: String, action: @escaping () -> Void) -> some View {
    Button(action: action) {
      Image(systemName: system).font(.system(size: 19, weight: .regular)).frame(minWidth: 40, minHeight: 44)
        .contentShape(Rectangle())
    }.buttonStyle(.plain).accessibilityLabel(label)
  }
  private func avatar(_ row: HomeContact, size: CGFloat) -> some View {
    ZStack {
      Circle().fill(palette.selected)
      if let data = row.avatar, let image = UIImage(data: data) {
        Image(uiImage: image).resizable().scaledToFill()
      } else { Text(row.initials).font(.system(size: size * 0.39, weight: .semibold)).foregroundStyle(palette.blue) }
    }.frame(width: size, height: size).clipShape(Circle()).accessibilityHidden(true)
  }
  private func select(_ row: HomeContact) {
    if let person = row.local { path.append(person.id) }
    else if let contact = row.device { deviceSelection = contact }
  }
  private func open(_ scheme: String, number: String) {
    guard let url = URL(string: scheme + ":" + number) else { return }
    openURL(url) { accepted in if !accepted { book.message = "No app accepted this action." } }
  }
  private func contactRow(_ row: HomeContact, suffixes: [UUID: String]) -> some View {
    let suffix = row.local.flatMap { suffixes[$0.id] }
    let caption = row.local.map(Directory.listCaption) ?? ([row.phone, row.organization, row.labels.joined(separator: " · ")].filter { !$0.isEmpty }.joined(separator: " · "))
    let spokenSuffix = suffix.map { "Phone ends in " + $0.map { String($0) }.joined(separator: " ") }
    let spoken = ([row.name, caption] + (spokenSuffix.map { [$0] } ?? [])).joined(separator: ", ")
    return HStack(spacing: 6) {
      Button { select(row) } label: {
        HStack(alignment: .center, spacing: 11) {
          avatar(row, size: 34).overlay(alignment: .bottomTrailing) {
            if row.favorite { Image(systemName: "star.fill").font(.caption2).foregroundStyle(palette.blue).padding(1).background(palette.paper, in: Circle()) }
          }
          VStack(alignment: .leading, spacing: 2) {
            Text(row.name).font(.headline).fixedSize(horizontal: false, vertical: true)
            if !caption.isEmpty { Text(caption).font(.subheadline).foregroundStyle(palette.subtle).fixedSize(horizontal: false, vertical: true) }
            if let suffix { Text("Phone ends in " + suffix).font(.caption).foregroundStyle(palette.subtle).fixedSize(horizontal: false, vertical: true) }
          }
          Spacer(minLength: 0)
        }.padding(.vertical, 7).contentShape(Rectangle())
      }.buttonStyle(.plain)
        .accessibilityLabel(spoken).accessibilityIdentifier("person-" + row.name)
      if let number = row.number {
        iconButton("phone", "Call " + row.name) {
          if (row.device?.numbers.count ?? 0) > 1 { select(row) } else { open("tel", number: number) }
        }
        iconButton("bubble.left", "Message " + row.name) {
          if (row.device?.numbers.count ?? 0) > 1 { select(row) } else { open("sms", number: number) }
        }
      }
    }.padding(.leading, 15).padding(.trailing, textSize.isAccessibilitySize ? 15 : 28)
      .frame(minHeight: 47)
      .overlay(alignment: .bottomTrailing) { Rectangle().fill(palette.line).frame(height: 0.6).padding(.leading, 60) }
  }
  private var tabBar: some View {
    HStack(spacing: 0) {
      tab("Favorites", "star", filter == .favorites) { filter = .favorites }
      tab("Contacts", "person.crop.rectangle.fill", filter != .favorites) { filter = .all; query = "" }
      tab("Groups", "person.2", false) { panel = .groups }
      tab("Fix & Manage", "briefcase", false) { panel = .manage }
      tab("Settings", "gearshape", false) { panel = .settings }
    }.padding(.top, 5).padding(.bottom, 2).background(palette.background)
      .overlay(alignment: .top) { Rectangle().fill(palette.line).frame(height: 0.7) }
  }
  private func tab(_ title: String, _ icon: String, _ selected: Bool, action: @escaping () -> Void) -> some View {
    Button(action: action) {
      VStack(spacing: 3) {
        Image(systemName: icon).font(.system(size: 21))
        Text(title).font(.caption2).lineLimit(2).multilineTextAlignment(.center)
      }.frame(maxWidth: .infinity, minHeight: 44)
    }.buttonStyle(.plain).foregroundStyle(selected ? palette.blue : palette.subtle)
  }

  private func panelView(_ item: HomePanel) -> some View {
    VStack(alignment: .leading, spacing: 14) {
      HStack {
        Text(item == .profile ? "My Card" : item == .manage ? "Fix & Manage" : item.rawValue.capitalized).font(.title2.weight(.semibold))
        Spacer()
        Button("Close") { panel = nil }.foregroundStyle(palette.blue)
      }
      ScrollView {
        VStack(alignment: .leading, spacing: 12) {
          if item == .profile {
            Text("Choose which Grapsee contact represents you.").foregroundStyle(palette.subtle)
            if let myCard {
              Button("Remove My Card selection") { personalCard = "" }.foregroundStyle(palette.blue)
              Text(myCard.name).font(.headline)
            }
            ForEach(Directory.visible(book.people, "")) { person in
              Button(person.name) { personalCard = person.id.uuidString; panel = nil }.foregroundStyle(palette.blue)
            }
            if book.people.isEmpty {
              Button("Create a local contact") { panel = nil; draft = DraftRoute(person: Person(), isNew: true) }
            }
          } else if item == .groups {
            if groups.isEmpty { Text("No device groups are available.").foregroundStyle(palette.subtle) }
            ForEach(groups, id: \.self) { group in
              Button(group) { filter = .group(group); panel = nil }.foregroundStyle(palette.blue)
            }
            Button("Unlabeled") { filter = .unlabeled; panel = nil }.foregroundStyle(palette.blue)
          } else if item == .filters {
            Button(descending ? "Sort A to Z" : "Sort Z to A") { descending.toggle(); panel = nil }
            Button("Show all contacts") { filter = .all; panel = nil }
            Button("Show favorites") { filter = .favorites; panel = nil }
          } else {
            Text(device.status).font(.subheadline).foregroundStyle(palette.subtle)
            Text("Grapsee contacts are stored separately. Connecting device contacts shows shared entries read-only; no entries are copied, merged, edited or synced.").foregroundStyle(palette.subtle)
            if device.connected {
              Button("Refresh device contacts") { device.refresh() }
              Button("Disconnect device contacts") { device.disconnect() }
            } else { Button("Connect device contacts") { device.connect() } }
            if let url = URL(string: UIApplication.openSettingsURLString) {
              Button("iPhone permission settings") { openURL(url) }
            }
            Button("Add local contact") { panel = nil; draft = DraftRoute(person: Person(), isNew: true) }
          }
        }.frame(maxWidth: .infinity, alignment: .leading)
      }
    }.padding(20).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
      .background(palette.paper.ignoresSafeArea()).foregroundStyle(palette.ink)
      .presentationDetents([.medium, .large])
  }
}
private struct DeviceDetails: View {
  let row: DevicePerson
  let palette: HomePalette
  @Environment(\.dismiss) var dismiss
  @Environment(\.openURL) var openURL
  var body: some View {
    VStack(alignment: .leading, spacing: 16) {
      HStack {
        Text(row.name).font(.title.weight(.semibold))
        Spacer()
        Button("Close") { dismiss() }
      }
      Text("Device contact · read only").foregroundStyle(palette.subtle)
      ScrollView {
        VStack(alignment: .leading, spacing: 12) {
          if !row.organization.isEmpty { Text(row.organization) }
          ForEach(Array(row.numbers.enumerated()), id: \.offset) { item in
            Text(item.element).textSelection(.enabled)
            if let number = Person(phone: item.element).dialDigits {
              Button("Open phone app") { if let url = URL(string: "tel:" + number) { openURL(url) } }
              Button("Compose message") { if let url = URL(string: "sms:" + number) { openURL(url) } }
            }
          }
          ForEach(Array(row.emails.enumerated()), id: \.offset) { item in
            Text(item.element).textSelection(.enabled)
          }
        }.frame(maxWidth: .infinity, alignment: .leading)
      }
      Spacer(minLength: 0)
    }.padding(20).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
      .background(palette.paper.ignoresSafeArea()).foregroundStyle(palette.ink)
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
struct DetailView: View {
  @EnvironmentObject var book: AddressBook
  @Environment(\.openURL) var openURL
  let person: Person
  let edit: () -> Void
  let deleted: () -> Void
  @State private var confirm = false
  var body: some View {
    List {
      Section {
        VStack(alignment: .leading, spacing: 9) {
          Monogram(person: person)
          Text(person.name).font(.title.weight(.semibold))
          if !person.organization.isEmpty { Text(person.organization).foregroundStyle(.secondary) }
        }.padding(.vertical, 6)
        Button {
          var c = person
          c.favorite.toggle()
          if let next = try? Directory.put(book.people, c) { _ = book.save(next) }
        } label: {
          Label(
            person.favorite ? "Remove from favorites" : "Add to favorites",
            systemImage: person.favorite ? "star.fill" : "star")
        }.accessibilityIdentifier("toggle-favorite")
      }
      if !person.phone.isEmpty {
        Section("Phone") {
          Text(person.phone).textSelection(.enabled)
          if let number = person.dialDigits { Button("Open phone app") { launch("tel", number) } }
        }
      }
      if !person.email.isEmpty {
        Section("Email") {
          Text(person.email).textSelection(.enabled)
          if let email = person.mailAddress { Button("Draft email") { launch("mailto", email) } }
        }
      }
      if !person.note.isEmpty { Section("Notes") { Text(person.note).textSelection(.enabled) } }
      Section {
        Button("Delete contact", role: .destructive) { confirm = true }.accessibilityIdentifier(
          "delete-person")
      }
    }.navigationTitle("Contact").navigationBarTitleDisplayMode(.inline)
      .toolbar {
        ToolbarItem(placement: .navigationBarTrailing) {
          Button("Edit", action: edit).accessibilityIdentifier("edit-person")
        }
      }
      .alert("Delete this contact?", isPresented: $confirm) {
        Button("Keep contact", role: .cancel) {}
        Button("Delete", role: .destructive) {
          if book.save(book.people.filter { $0.id != person.id }) { deleted() }
        }
      } message: {
        Text("This removes \(person.name) from this device’s Grapsee Contacts.")
      }
  }
  func launch(_ scheme: String, _ path: String) {
    var c = URLComponents()
    c.scheme = scheme
    c.path = path
    guard let url = c.url else { return }
    openURL(url) { accepted in if !accepted { book.message = "No app accepted this action." } }
  }
}
struct EditView: View {
  @Environment(\.dismiss) var dismiss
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
  var body: some View {
    NavigationStack {
      Form {
        Section {
          TextField("Name", text: $draft.name).accessibilityIdentifier("contact-name")
          TextField("Organization", text: $draft.organization).accessibilityIdentifier(
            "contact-organization")
        } footer: {
          Text("Only a name is required.")
        }
        Section("Reach them") {
          TextField("Phone", text: $draft.phone).keyboardType(.phonePad)
          TextField("Email", text: $draft.email).keyboardType(.emailAddress)
            .textInputAutocapitalization(.never).autocorrectionDisabled()
        }
        Section("Notes") {
          TextField("Add a note", text: $draft.note, axis: .vertical).lineLimit(3...8)
        }
        if !draft.name.cleaned.isEmpty && !draft.trimmed.valid {
          Text("Shorten a field: name 120, organization 160, phone 80, email 254, notes 2,000.")
            .font(.caption)
        }
      }.navigationTitle(isNew ? "New person" : "Edit person").navigationBarTitleDisplayMode(.inline)
        .toolbar {
          ToolbarItem(placement: .cancellationAction) {
            Button("Cancel") { if draft == initial { dismiss() } else { discard = true } }
          }
          ToolbarItem(placement: .confirmationAction) {
            Button("Save") { if !submit(draft.trimmed) { failure = true } }.accessibilityIdentifier(
              "save-person"
            ).disabled(!draft.trimmed.valid)
          }
        }
    }.interactiveDismissDisabled(draft != initial)
      .confirmationDialog("Discard changes?", isPresented: $discard, titleVisibility: .visible) {
        Button("Discard", role: .destructive) { dismiss() }
        Button("Keep editing", role: .cancel) {}
      }
      .alert("Could not save", isPresented: $failure) {
        Button("OK") {}
      } message: {
        Text("Your draft is still here. Try again before leaving.")
      }
  }
}
