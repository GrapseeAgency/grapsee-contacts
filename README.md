# Grapsee Contacts

A native, local address book for the people you choose to keep close. Add a name, pin a favorite, or find someone by their organization, email or phone number. You don’t need a Grapsee account.

**Status: engineering preview, not a public app-store release.** This repository contains an Android app in Kotlin/Jetpack Compose and an iPhone/iPad app in Swift/SwiftUI. It does not contain a hosted contacts service, cloud sync or a signed distribution build.

## Try the first minute

Open **Contacts** and tap the avatar to open the full **Account & Settings** page, with My Card, source/access, appearance, privacy and management destinations. Tap the plus button (**Add person**). A name is all you need. Organization, phone, email and a private note are optional. Save, mark the person as a favorite and return to **Contacts → Favorites**. To remove a record, open the person, choose **Delete contact**, then confirm. Private deleted contacts go to Recently Deleted for 30 days, with explicit restore and permanent deletion controls.

Search, favorite filters, pinned speed dial and local labels use real records. My Card shares only selected contact fields. Private import/export, local contact-field backup and duplicate review require explicit user actions. Local snapshots exclude separate app metadata and do not survive uninstall; export a contact JSON file for external recovery. Restoring a removed merge donor does not undo the survivor’s merged fields. Cloud sync, SIM migration, call records and direct system contact writes are not implemented. Search matches names, organizations, emails and phone numbers, including common phone-number formatting. Notes stay out of search. People with the same name remain separate records.

- **Android:** [build and run the Compose app](docs/build.md#android).
- **iOS:** [build and run the SwiftUI app](docs/build.md#ios).
- **Review:** [walk through the core actions](docs/review.md) with invented records.
- **Privacy:** [see exactly where entries go](docs/privacy.md).

## Where it fits

Grapsee is a technology company. Contacts is its standalone local address book project. A phone or email button hands the selected address to the operating system only when you tap it. The OS chooses the eligible app and its confirmation flow. Contacts does not assume Grapsee Phone or GrapMail is installed, does not exchange records with Calendar, and never imports system contacts automatically. You can explicitly connect device contacts: Android shows the device directory and opens the device editor for user-controlled changes; iOS offers an explicit source selector and provenance for authorized or shared read-only contacts alongside the independent private book. Device contacts are not copied into the Grapsee book.

## Source

| Path | Contents |
| --- | --- |
| `android/` | Android Studio project, Compose screens, Kotlin model/storage and JVM tests |
| `ios/GrapseeContacts.xcodeproj` | Xcode application with shared scheme |
| `ios/Sources/ContactsCore/` | Swift model, lookup, validation and persistence |
| `ios/Tests/` | Swift package tests with invented contacts and temporary files |
| `docs/` | Build, design, privacy and review notes |

See [verification results](docs/verification.md), [architecture](docs/architecture.md), [visual language](docs/visual-language.md), [FAQ](docs/faq.md), and [third-party notices](THIRD_PARTY.md).
