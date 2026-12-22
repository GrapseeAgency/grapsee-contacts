# Engineering review evidence

## Hosted preview validation for 9d856b5, December 21, 2026

[GitHub Actions run 50758515134](https://github.com/GrapseeAgency/grapsee-contacts/actions/runs/50758515134) passed for [`9d856b5f09a300596bbfa6425e146e43b854ebc7`](https://github.com/GrapseeAgency/grapsee-contacts/commit/9d856b5f09a300596bbfa6425e146e43b854ebc7). These results apply to the tested revision, not to a released app.

| Platform | Verified in this run | Not established by this run |
| --- | --- | --- |
| [Android](https://github.com/GrapseeAgency/grapsee-contacts/actions/runs/50758515134/job/156631840140) | The debug app APK and instrumentation APK built. All 22 JVM tests passed. | The instrumentation suite did not run on an Android emulator or device. |
| [iPhone](https://github.com/GrapseeAgency/grapsee-contacts/actions/runs/50758515134/job/156631839786) | Xcode 16.4 built the unsigned test app and passed all 14 Swift core tests and the synthetic UI journey on an iPhone 17 simulator (iOS 26.2). Both matching rows grew from 75 to 476 points. Each was reachable after measured scrolling. | No iPad, physical device, actual screen-reader speech or independent visual clipping check was verified. |

In the enlarged iPhone scenario, the test found the two matching rows by their masked endings and checked that their accessibility labels did not include full phone numbers. It opened the row ending in 0143, canceled deletion once, then deleted only that contact. The remaining 0142 contact still opened and no longer displayed a mask. All records were invented.

The run did not publish downloadable APKs, screenshots or any other artifacts. It does not establish signed builds, a physical-device install or an app-store release.

## Earlier hosted native validation, December 21, 2026

[GitHub Actions run 50724867152](https://github.com/GrapseeAgency/grapsee-contacts/actions/runs/50724867152) passed both jobs for [`33b8a2df6121254a7f58a070245cf400cb43d471`](https://github.com/GrapseeAgency/grapsee-contacts/commit/33b8a2df6121254a7f58a070245cf400cb43d471). The results are tied to that tested revision.

| Platform | Verified in this run | Not tested in this run |
| --- | --- | --- |
| [Android](https://github.com/GrapseeAgency/grapsee-contacts/actions/runs/50724867152/job/156525280468) | The debug app APK and instrumentation APK built. All 16 required JVM tests passed. | The instrumentation tests did not run on an Android emulator or device. |
| [iPhone](https://github.com/GrapseeAgency/grapsee-contacts/actions/runs/50724867152/job/156525280294) | With Xcode 16.4, all eight Swift core tests passed. The unsigned simulator test build succeeded, and the synthetic create, favorite, edit, reopen and delete journey passed on an iPhone 17 simulator (iOS 26.2). | No iPad simulator or physical iPhone or iPad was tested. |

The run published no downloadable build artifacts. It does not establish signed builds, physical-device compatibility, or an app-store release.

## Earlier local Linux checks

These earlier checks ran on Linux using invented records in temporary directories. They are preserved here as the baseline before hosted validation.

| Check | Result | Boundary |
| --- | --- | --- |
| Kotlin directory and storage codec | 16 JUnit 4.13.2 tests passed | Exact `Contact.kt` and `ContactDocument.kt` compiled with standalone Kotlin 1.9.24/JDK 17, with JVM org.json 20240303 for codec tests. Not Android ART, AtomicFile device tests, or a Compose build. |
| Swift core and storage | 8 XCTest cases passed with Swift 6.4.4 on Linux | Includes temporary file create, edit, relaunch/decode, clear, unknown version, corruption and duplicate IDs. iOS-specific file protection/backup behavior needs Apple-device testing. |
| Kotlin syntax | All seven Kotlin app and test files parsed without PSI errors | Syntax only for UI/framework files; no Android SDK classpath. |
| Swift syntax | Application and XCUITest Swift files parsed successfully | SwiftUI and XCUIApplication were not type-checked against an Apple SDK. |
| Project and asset integrity | Local structure checker passed; `plutil` accepted the Xcode project and privacy manifest | Verifies references, shared scheme, icon dimensions, Android manifest checks and documentation links; not a running screen. |
| Wrapper | Standard Gradle 8.10.2 wrapper generated and official distribution checksum pinned | Wrapper generation is not app compilation. |

The earlier Linux checks did not verify Android APK assembly or run Android instrumented UI tests. This host had a JVM and Gradle but no installed Android SDK platform/build tools; no SDK license was accepted on the owner’s behalf. No test used a real address book or dialed/emailed someone.

The earlier Linux checks did not verify the Xcode app build, signing, simulator UI journey, backup exclusion on iOS, screen-reader behavior or physical-device handoffs. Linux Swift has no SwiftUI/iOS SDK. The iOS/XCUITest and Android/Compose instrumentation journeys are included so reviewers can execute the real app paths on appropriate disposable devices.

**No store release, signed build, physical-device sign-off, sync service or production integration is claimed.** See [Build](build.md) and [Review](review.md) for the remaining checks.
