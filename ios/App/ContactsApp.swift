import SwiftUI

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
    WindowGroup { PeopleView().environmentObject(book).tint(Color("AccentColor")) }
  }
}
struct DraftRoute: Identifiable {
  let person: Person
  let isNew: Bool
  var id: UUID { person.id }
}
struct PeopleView: View {
  @EnvironmentObject var book: AddressBook
  @State private var query = ""
  @State private var starred = false
  @State private var draft: DraftRoute?
  @State private var path: [UUID] = []
  var body: some View {
    NavigationStack(path: $path) {
      Group {
        if book.unreadable {
          VStack(spacing: 14) {
            Image(systemName: "book.closed").font(.largeTitle)
            Text("Could not open this address book").font(.headline)
            Text("Nothing was changed.")
            Button("Try again") { book.reload() }
          }.padding()
        } else {
          List {
            Section {
              VStack(alignment: .leading, spacing: 6) {
                Text("GRAPSEE  /  CONTACTS").font(.caption.weight(.bold)).tracking(1.8)
                  .foregroundStyle(.secondary)
                Text(
                  "\(book.people.count) \(book.people.count == 1 ? "contact" : "contacts") on this device"
                ).font(.subheadline)
              }.padding(.vertical, 5)
              Picker("Filter", selection: $starred) {
                Text("All people").tag(false)
                Text("Favorites").tag(true)
              }.pickerStyle(.segmented)
            }
            let matches = Directory.visible(book.people, query, starred)
            if matches.isEmpty {
              Section {
                VStack(alignment: .leading, spacing: 8) {
                  Text(
                    !query.cleaned.isEmpty
                      ? "No matches" : (starred ? "No favorites yet" : "Your people, together.")
                  ).font(.headline)
                  Text(
                    !query.cleaned.isEmpty
                      ? "Try a name, organization, phone or email."
                      : (starred
                        ? "Mark a person as a favorite from their details."
                        : "Add your first person. Your address book stays on this device.")
                  ).foregroundStyle(.secondary)
                }.padding(.vertical, 8)
              }
            } else {
              let phoneSuffixes = Directory.listPhoneSuffixes(matches)
              Section {
                ForEach(matches) { person in
                  NavigationLink(value: person.id) {
                    HStack(spacing: 12) {
                      Monogram(person: person)
                      VStack(alignment: .leading) {
                        Text(person.name).font(.body.weight(.semibold))
                        Text(Directory.listCaption(person)).font(.caption).foregroundStyle(.secondary)
                        if let suffix = phoneSuffixes[person.id] {
                          let spoken = suffix.map { String($0) }.joined(separator: " ")
                          Text("Phone ends in \(suffix)").font(.caption).foregroundStyle(.secondary)
                            .accessibilityLabel("Phone ends in \(spoken)")
                        }
                      }
                      if person.favorite {
                        Spacer()
                        Image(systemName: "star.fill").foregroundStyle(.secondary)
                          .accessibilityLabel("Favorite")
                      }
                    }
                  }.accessibilityIdentifier("person-" + person.name)
                }
              }
            }
          }.searchable(text: $query, prompt: "Search contacts")
        }
      }.navigationTitle("People").toolbar {
        ToolbarItem(placement: .navigationBarTrailing) {
          Button {
            draft = DraftRoute(person: Person(), isNew: true)
          } label: {
            Label("Add person", systemImage: "person.badge.plus")
          }.accessibilityIdentifier("add-person").disabled(book.unreadable)
        }
      }
      .navigationDestination(for: UUID.self) { id in
        if let person = book.people.first(where: { $0.id == id }) {
          DetailView(
            person: person, edit: { draft = DraftRoute(person: person, isNew: false) },
            deleted: { if path.last == id { path.removeLast() } })
        } else {
          Text("This contact is no longer in your book.")
        }
      }
    }.sheet(item: $draft) { route in
      EditView(initial: route.person, isNew: route.isNew) { updated in
        guard let next = try? Directory.put(book.people, updated), book.save(next) else {
          return false
        }
        draft = nil
        if route.isNew { path.append(updated.id) }
        return true
      }
    }
    .alert(
      "Contacts",
      isPresented: Binding(
        get: { book.message != nil && draft == nil }, set: { if !$0 { book.message = nil } })
    ) {
      Button("OK") { book.message = nil }
    } message: {
      Text(book.message ?? "")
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
