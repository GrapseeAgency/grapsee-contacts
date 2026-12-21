# Review the address book

Use an empty emulator or simulator with invented contacts. Do not import a real address book. Do not send a message or complete a call.

| Step | Expected |
| --- | --- |
| Open offline on a new installation | Empty People list, Add person, no contacts/network permission request |
| Add “Élodie Ray”, organization “Paper Lab”, email `editor@example.invalid`, phone `+1 (202) 555-0142` | Save opens one contact; title and optional fields are readable |
| Mark as favorite, return, choose Favorites | The saved person appears without a duplicate |
| Search “elodie”, “paper”, “5550142” | The same person appears for each |
| Add two different people with the same name; edit one | IDs remain separate; changes apply only to the selected contact |
| Add a name in Bengali, e.g. “তারা” | Script displays intact; searching “তর” does not match |
| Start a note edit and cancel; dismiss a delete prompt | Existing contact remains unchanged |
| Close/reopen; delete the contact; close/reopen | Edits survive relaunch, confirmed deletion persists |
| Enter a service-code-like phone string or email with a query | Record can be saved as text; no corresponding external action |
| Use large text, dark appearance, rotation and screen reader | Rows stay navigable, names/actions read in order; log native observations |
| Review a simulated missing/corrupted/unsupported store | Missing initializes empty; corrupt/unrecognized data does not silently reset |

Android dial handoff should open a device-controlled dialer, not initiate a call. On iOS the platform controls telephone link behavior and user confirmation. For release, verify URL construction/acceptance using an intercepted handler or simulator; no real call or message is needed. A simulator without a handler is a valid negative check, not evidence of a working device handoff.

## Optional Android instrumented UI check

On a clean disposable Android emulator only, run `cd android && ./gradlew connectedDebugAndroidTest`. The authored Compose test adds an invented person, favorites and searches, edits, cancels deletion once, then removes that row. It never triggers a phone or mail action. This is a pending native execution gate, not a recorded result from this source review.

## Optional iOS UI check

Open the shared GrapseeContacts scheme in Xcode and run Product → Test on a clean, disposable simulator. The authored XCUITest uses a synthetic UUID-based name, edits a local record, verifies a relaunch, cancels deletion once, and then removes only its record. No phone or mail handoff is triggered. This test requires Xcode and has not been run on the Linux build host.

## Release gates

Document exact Git commit, toolchain, build/test logs, physical or simulator model, OS version and each platform’s signed/unsigned status. Run screen-reader/large-text tests, large-book latency, upgrade/relaunch and system handoff checks on each platform. Confirm screenshots contain only synthetic records. An unsigned/simulator success is not a signed installable release. Do not publish a store URL before the listing exists.
