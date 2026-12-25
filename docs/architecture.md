# How the address book works

## One job per screen

**Contacts** is the starting point: real count, search, label and favorite filters, My Card, alphabetical directory, Add person and explicit device source controls. **Contact** contains the fields you filled in; an absent number or address does not leave a fake action on screen. **New/Edit person** uses an explicit Save. Canceling a changed draft asks whether to discard it. Deletion is confirmed by the person using the app.

The user-provided Home reference uses warm paper, restrained cobalt, tactile cards and charcoal/navy dark appearance. Android uses native Compose and platform insets; iOS uses SwiftUI with Dynamic Type, NavigationStack and system appearance. Buttons retain text labels. Both apps use monograms or authorized device thumbnails, never externally fetched photographs. Screen-reader behavior, contrast, rotation and large text still need native-device review.

## Data and state

A record has a random ID, display name, optional organization, phone, email and note, plus a favorite flag. There is no uniqueness rule for names. Updating a person preserves the ID; deleting a person removes just that ID. Empty devices start with zero people, not sample data.

Each native application owns a version-1 JSON document with its own records. Only a missing document initializes an empty book; a malformed or unsupported document shows a read-error/retry screen. The app does not reset such a document. Save failures do not publish success to the in-memory list. There is no migration/import protocol between the two files, even though the schemas look similar.

On Android the ViewModel loads and commits through a background coroutine using the platform AtomicFile. On iOS the current preview uses a small local JSON file and atomic Foundation writes; it rewrites the file per save. Very large address books and multi-window concurrent editing are not supported or benchmarked.

## Search and handoffs

Query matching is local. It includes Latin-accent and case folding, name/organization/email/phone substrings, and an optional formatted digit match. Enter at least three decimal digits to match a phone number even if you type them in a different script (for example, `৫৫৫০১৪২` matches `555-0142`). Spaces, parentheses, `+` and `-` can be included in that search. This does not rewrite the saved number or change which numbers the app can hand off to the dialer. Non-Latin marks such as Bengali vowels should not collapse to a different spelling. Search is not fuzzy matching, transliteration, or a remote people directory.

A normal phone number may enable an OS dial handoff. Numbers with extensions, * or # sequences, fewer than three or more than fifteen digits, or unsupported punctuation remain viewable as text; they don’t get an action. Plain single mailboxes may enable a compose handoff. The app never calls a number or sends an email in the background. For a valid but unsupported address, keep it as a note or view the text directly.

## Scope boundaries

No sync, global contacts provider, background task, network service, Android role request, Siri integration, chat, data broker, analytics SDK, real profile samples or sign-in flow. Those features require separate design and consent. Optional device contact authorization is user-initiated and only displayed locally; there is no app-initiated provider write. Android additionally allows optional on-device microphone use for search, with no cloud fallback. No notification, call or location permission is requested.
