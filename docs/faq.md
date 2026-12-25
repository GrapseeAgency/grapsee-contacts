# Grapsee Contacts: questions and answers

### Is Grapsee Contacts the same as my phone’s Contacts app?

No. It is a separate Grapsee address book. It opens empty until you add local records. Device contacts are optional: Connect asks for permission and displays the authorized device directory without importing or overwriting your private book. On Android the device editor can make changes you explicitly save; on iPhone device contacts are read-only in this version.

### Which platforms does the repository target?

Android 8.0 (API 26) or newer with a Kotlin/Compose app, and iOS 16 or newer with a SwiftUI app. These are configured targets, not a claim that every device was tested. See the [review checklist](review.md) for platform sign-off.

### Can Android and iPhone exchange records?

Not in this preview. They are independent local stores. There is no account, synchronization, or shared database between Contacts, Calendar, Phone and GrapMail.

### Can I use a name without a number?

Yes. Add just a display name, or also add an organization, phone, email or notes. A favorite stays in the main directory and also appears under Favorites.

### Why might a phone or email action be missing?

An action is shown only for a simple, supported address. This avoids sending arbitrary service codes, message subjects or control characters to other apps. The data you entered remains visible. A simulator or a device without a suitable handler may not support even a normal handoff.

### Where can I install it?

This repository provides source and review instructions. No public marketplace listing, official download link, hosted service or production integration is claimed here.
