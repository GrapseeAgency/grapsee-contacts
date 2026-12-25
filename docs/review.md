# Review the address book

Use an empty emulator or simulator with invented contacts. Do not import a real address book. Do not send a message or complete a call.

| Step | Expected |
| --- | --- |
| Open offline on a new installation | Empty Contacts list, Add person, no permission request until explicit action |
| Add “Élodie Ray”, organization “Paper Lab”, email `editor@example.invalid`, phone `+1 (202) 555-0142` | Save opens one contact; title and optional fields are readable |
| Mark as favorite, return, choose Favorites | The saved person appears without a duplicate |
| Search “elodie”, “paper”, “5550142” | The same person appears for each |
| Add two people named “তারা” at “Paper Lab”, one with a fictional phone ending in 0142 and the other 0143 | Identical rows show “Phone ends in 0142” and “Phone ends in 0143”, not full numbers; open the second and verify only that contact changes |
| Add a name in Bengali, e.g. “তারা” | Script displays intact; searching “তর” does not match |
| Start a note edit and cancel; dismiss a delete prompt | Existing contact remains unchanged |
| Close/reopen; delete the contact; close/reopen | Edits survive relaunch, confirmed deletion moves the contact to Recently Deleted; explicit restore or permanent deletion behaves as selected |
| Enter a service-code-like phone string or email with a query | Record can be saved as text; no corresponding external action |
| Use large text, dark appearance, rotation and screen reader | Rows stay navigable, names/actions read in order; log native observations |
| Review a simulated missing/corrupted/unsupported store | Missing initializes empty; corrupt/unrecognized data does not silently reset |

With a clean synthetic emulator address book only, verify Connect denial, grant, source selection, revocation and disconnect; local entries stay unchanged. Do not use personal contacts, microphone recording or real communication in tests. Android dial handoff should open a device-controlled dialer, not initiate a call. On iOS the platform controls telephone link behavior and user confirmation. For release, verify URL construction/acceptance using an intercepted handler or simulator; no real call or message is needed. A simulator without a handler is a valid negative check, not evidence of a working device handoff.

## Review the same-label cue at large text

Use a clean compact Android or iPhone simulator with a larger system text size. A visible group whose names, captions and favorite indicators match gets a last-four cue only if every row has a distinct ending from a simple 7–15-digit number. For the two synthetic contacts above, verify that the captions and cues wrap without truncation and that TalkBack or VoiceOver reads the name, organization and all four cue digits, including a leading zero, as part of the same row. Confirm neither full number appears in the list. Open the second contact, edit it, relaunch and remove only that person.

Next, filter to one person using phone search, change the organization on one row, and try a same-label pair with the same last four digits. No new cue should appear in those cases, or if any number in the group is absent, short, or has an extension or ambiguous trailing digits. Use search or the details when the cue cannot distinguish the records. Do not use real contacts or trigger phone or mail.

## Optional Android instrumented UI check

On a clean disposable Android emulator only, run `cd android && ./gradlew connectedDebugAndroidTest`. The authored Compose test adds an invented person, favorites and searches, edits, cancels deletion once, then removes that row. It never triggers a phone or mail action. The same-label journey also checks that masked cues identify separate rows, disappear when only one remains, and never show a full phone number. These are native execution gates, not results from a source review.

## Optional iOS UI check

Open the shared GrapseeContacts scheme in Xcode and run Product → Test on a clean, disposable simulator. The authored XCUITest uses a synthetic UUID-based name, edits a local record, verifies a relaunch, cancels deletion once, and then removes only its record. The journey requests standard Dynamic Type while creating the synthetic pair, then requests the largest accessibility category for the app and reopens those same records. Each masked row must become taller and be fully reachable inside the scroll viewport proven to contain that row, or the test fails. The test uses bounded, slow drags sized to the measured vertical overflow, logs each row and viewport frame, and stops if the drags do not make progress. It preserves a synthetic row screenshot on geometry failure when possible. It checks both cues and that neither accessibility label includes a full number, cancels then confirms deletion on the selected row, and verifies the other record remains and no longer needs a cue. The test keeps screenshots of the synthetic rows in its XCTest result. It uses ASCII keyboard input; Bengali rendering, actual VoiceOver speech and visual clipping still need the manual review above. No phone or mail handoff is triggered. These tests require Xcode and cannot execute on the Linux build host.

## Release gates

Document exact Git commit, toolchain, build/test logs, physical or simulator model, OS version and each platform’s signed/unsigned status. Run screen-reader/large-text tests, large-book latency, upgrade/relaunch and system handoff checks on each platform. Confirm screenshots contain only synthetic records. An unsigned/simulator success is not a signed installable release. Do not publish a store URL before the listing exists.

## Logical regression scenarios

Use only invented records. Revoke device access or switch to the private source during a search/number sheet; stale rows and choices must disappear. Return from the system editor and verify the same selected identity is re-resolved rather than retaining a prior snapshot. Confirm same-name records remain distinguishable and Unicode decimal telephone handoff is normalized only at the explicit dialer boundary; the authored text must round-trip unchanged. Check multiple phone/mail fields, group counts, My Card, and favorite/pin reconciliation after delete/restore. Merge only compatible private records with shared valid contact details; restoring a donor is not an undo of the survivor. Try a rejected malformed or unsupported import, a private JSON export, a missing/corrupted backup, and a selected-field card QR preview followed by Cancel. Confirm Trash expiry/restore and permanent deletion without deleting actual device records. Local snapshots do not survive uninstall.

## Full-page account and settings navigation

On each native app, tap the Home avatar whether My Card is empty or chosen; both states open Account & Settings. Open Appearance and select Light, Dark, and Follow device; confirm account cards and app-controlled confirmations follow the chosen theme. Return using Back, open Contact Sources & Access, and verify device access is explicit and separate. The Settings tab and management rows open dedicated pages. Open Sort & Filter on Contacts Home; it replaces the list with the full-page source-specific filters, and Done restores Home with the actual selection. In Help & About, compare Version to the debug APK's commit identifier. Select another My Card through the full searchable native picker; cancellation and permission revocation must not retain a device selection. Review full search/favorite filters, pin management, private label membership/editor, duplicate comparison and QR display; Back returns to the previous route. Use the management overflow to navigate to the Fix & Manage hub and another section, then return to the original section. On iPhone, create and rename a synthetic label in the full-page editor, and open Share Contact to check its selected-field full page without sharing or exporting; only explicit fields may be selected and reopened shares start empty. Brief, user-confirmed operations and OS permission/file/share interfaces remain contextual. Use only invented records; actual device permissions and physical-device appearance require manual review.


## Reference geometry review (source-level, not a pixel-diff claim)

Reference images use two sizes (672×1456 and 756×1344). Geometry is normalized to a 390dp-wide phone (×0.5804 or ×0.5159); OS status/navigation bars and accessible text-scale changes are intentionally platform-owned. Samples show page backgrounds near #F9F8F4–#FAF9F5, off-white cards #FDFCF8–#FEFDF9, pale duplicate summary #F2F5FA, warm trash notice #FFF9F1, and cobalt actions. The dark palette uses the active cool charcoal/navy theme, not yellow surfaces.

| View | Correction against reference geometry |
|---|---|
| Home | 15dp gutters, compact visually inset search with full-size touch regions, six actual favorite cells fit a standard 360–390dp display; extra source banner appears only for empty private mode, source access stays in the header and settings. |
| Search / Favorites | Continuous grouped card with one inset divider, reference-shaped compact rows, actual contact masks and source information. Normal visual row density is separated from minimum 44/48pt or dp targets. |
| Groups | Distinct featured icons, up to three real member avatars, coherent label cards, no invented records or account groups. |
| Details / My Card | Native line glyphs, compact section rows, grouped fields, responsive action tiles, full selected-field share/QR page. Optional share fields start unselected; OS recipient/file picker only after explicit confirmation. |
| Duplicates | Pale summary and compact cobalt action visuals; merge eligibility is unchanged and remains based on actual compatible private records. |
| Import / Export / Backup | Grouped history, actual local snapshots and truthful disabled/unavailable account or SIM features. |
| Trash | Continuous card and compact circular-ring selection with full-size touch regions; real retention days and context. |
| Account / Settings / Editor | Centered responsive body, intact Calendar-derived header, section geometry and active theme; substantial forms are native pages, app-owned confirmations are tactile and platform-required dialogs remain OS-controlled. |

Synthetic navigation and opt-in share-field assertions are authored for native review. Native screenshot comparison is still required: this Linux cloud has no hardware acceleration; the official API 35 x86_64 emulator rejected ordinary software acceleration, and its bounded explicit TCG attempt never completed boot. Local native compilation was also blocked by official Gradle plugin dependency resolution, not by a demonstrated compiler result. Hosted CI/device screenshot review remains required before claiming visual fidelity.


### Remaining objective geometry and real-content corrections

The Home reference's icon ink bounds normalized to 390dp are gear 20.3×20.3, toolbox 20.3×18, groups 24.4×16.8, contact book 18.6×20.3, and star 19.7×19.7. Native vector glyphs use individual visual sizes inside full minimum touch targets; the gear has eight rounded teeth rather than the coarse polygon. The empty private directory has a clear source invitation; the populated directory retains the reference hierarchy. Device access still requires an explicit source choice and OS consent, never an automatic read. The Account footer exposes the installed revision. Compact or accessibility-width group grids, contact actions, management buttons and history cards reflow rather than clipping.

On iPhone, the extra local job title, department, birthday, website and address fields now have real editor/detail routes and optional backward-compatible v1 storage. JSON, local snapshots, trash and compatible merges preserve them, conflicting values prevent automatic merges, CSV includes them, and the standard vCard-only subset is disclosed. Explicit selected-field sharing still excludes the new fields. Authorized device records remain separate and read-only, with a native reference-cohesive detail route and validated user-selected system handoffs only. No account linking, sync, fabricated contact records, identity verification, call history or new provider access is included.


### Actual native screenshot evidence (hosted simulator only)

The same existing iPhone CI job creates a disposable, account-free simulator and runs the normal-launcher synthetic journey. It captures eighteen explicitly named full-app screenshots from Home, Account, General, Sources, Appearance, Groups, Editor, populated Detail, and selected-sharing pages, including explicit light, explicit dark, and largest Dynamic Type. The existing functional assertions remain and the screenshot capture uses only synthetic local records; no Contacts permission request or external handoff occurs. The exporter admits only the named PNGs from that test, with a commit SHA, image dimensions and checksum receipt, and reports missing/failed frames as incomplete. GitHub's short-retention artifact contains the selected images and receipt, not the raw result bundle or arbitrary attachments. Screenshots are actual hosted iPhone app evidence, not Android/device screenshots or proof of pixel equivalence.
