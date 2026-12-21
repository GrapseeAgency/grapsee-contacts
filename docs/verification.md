# Engineering review evidence

These checks ran on Linux using invented records in temporary directories. Results apply to this source snapshot, not to a published app.

| Check | Result | Boundary |
| --- | --- | --- |
| Kotlin directory and storage codec | 16 JUnit 4.13.2 tests passed | Exact `Contact.kt` and `ContactDocument.kt` compiled with standalone Kotlin 1.9.24/JDK 17, with JVM org.json 20240303 for codec tests. Not Android ART, AtomicFile device tests, or a Compose build. |
| Swift core and storage | 8 XCTest cases passed with Swift 6.4.4 on Linux | Includes temporary file create, edit, relaunch/decode, clear, unknown version, corruption and duplicate IDs. iOS-specific file protection/backup behavior needs Apple-device testing. |
| Kotlin syntax | All seven Kotlin app and test files parsed without PSI errors | Syntax only for UI/framework files; no Android SDK classpath. |
| Swift syntax | Application and XCUITest Swift files parsed successfully | SwiftUI and XCUIApplication were not type-checked against an Apple SDK. |
| Project and asset integrity | Local structure checker passed; `plutil` accepted the Xcode project and privacy manifest | Verifies references, shared scheme, icon dimensions, Android manifest checks and documentation links; not a running screen. |
| Wrapper | Standard Gradle 8.10.2 wrapper generated and official distribution checksum pinned | Wrapper generation is not app compilation. |

Android APK assembly and instrumented UI tests are **not verified**. This host had a JVM and Gradle but no installed Android SDK platform/build tools; no SDK license was accepted on the owner’s behalf. No test used a real address book or dialed/emailed someone.

The Xcode app build, signing, simulator UI journey, backup exclusion on iOS, screen-reader behavior and physical-device handoffs are **not verified**. Linux Swift has no SwiftUI/iOS SDK. The iOS/XCUITest and Android/Compose instrumentation journeys are included so reviewers can execute the real app paths on appropriate disposable devices.

**No store release, signed build, physical-device sign-off, sync service or production integration is claimed.** See [Build](build.md) and [Review](review.md) for the remaining checks.
