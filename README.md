# Grapsee Contacts

A native, local address book for the people you choose to keep close. Add a name, pin a favorite, or find someone by their organization, email or phone number. You don’t need a Grapsee account.

**Status: engineering preview, not a public app-store release.** This repository contains an Android app in Kotlin/Jetpack Compose and an iPhone/iPad app in Swift/SwiftUI. It does not contain a hosted contacts service, cloud sync or a signed distribution build.

## Try the first minute

Open **People** and tap **Add person**. A name is all you need. Organization, phone, email and a private note are optional. Save, mark the person as a favorite and return to **People → Favorites**. To remove a record, open the person, choose **Delete contact**, then confirm.

Search matches names, organizations, emails and phone numbers, including common phone-number formatting. Notes stay out of search. People with the same name remain separate records.

- **Android:** [build and run the Compose app](docs/build.md#android).
- **iOS:** [build and run the SwiftUI app](docs/build.md#ios).
- **Review:** [walk through the core actions](docs/review.md) with invented records.
- **Privacy:** [see exactly where entries go](docs/privacy.md).

## Where it fits

Grapsee is a technology company. Contacts is its standalone local address book project. A phone or email button hands the selected address to the operating system only when you tap it. The OS chooses the eligible app and its confirmation flow. Contacts does not assume Grapsee Phone or GrapMail is installed, does not read your system address book, and does not exchange records with Calendar.

## Source

| Path | Contents |
| --- | --- |
| `android/` | Android Studio project, Compose screens, Kotlin model/storage and JVM tests |
| `ios/GrapseeContacts.xcodeproj` | Xcode application with shared scheme |
| `ios/Sources/ContactsCore/` | Swift model, lookup, validation and persistence |
| `ios/Tests/` | Swift package tests with invented contacts and temporary files |
| `docs/` | Build, design, privacy and review notes |

See [verification results](docs/verification.md), [architecture](docs/architecture.md), [visual language](docs/visual-language.md), [FAQ](docs/faq.md), and [third-party notices](THIRD_PARTY.md).
