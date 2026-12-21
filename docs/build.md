# Build and run

## Android

Use JDK 17, Android Studio with SDK Platform 35 and installed Android Build Tools, and a device or emulator at API 26+. Install free SDK components using Google's normal SDK Manager after reviewing the relevant terms. The project pins Android Gradle Plugin 8.7.3, Kotlin/Compose plugin 2.0.21, Compose BOM 2024.12.01, and a checksum-pinned Gradle 8.10.2 wrapper. The first build downloads dependencies.

```sh
cd android
./gradlew testDebugUnitTest assembleDebug
# Device/emulator only, after selecting the intended device:
./gradlew installDebug
```

Or open the `android` folder in Android Studio and Run the `app` configuration. The ordinary debug APK path is `app/build/outputs/apk/debug/app-debug.apk`. No release signing key, token or private endpoint is required to run locally.

## iOS

Use Xcode 16 or compatible newer Xcode with an iOS simulator runtime. No third-party Swift library is needed. Open `ios/GrapseeContacts.xcodeproj`, choose the shared GrapseeContacts scheme, choose a simulator and Run.

```sh
cd ios
swift test
xcodebuild -project GrapseeContacts.xcodeproj -scheme GrapseeContacts \
  -configuration Debug -sdk iphonesimulator \
  -destination 'generic/platform=iOS Simulator' CODE_SIGNING_ALLOWED=NO build
```

A physical-device or distribution build requires the owner's Apple developer team and signing setup. Do not commit profiles or certificates. The Swift package contains the domain model, search and persistence tests. Passing `swift test` on Linux is not a SwiftUI or Xcode build.

## Validation and provenance

The app does not ship the developer toolchain or generated outputs in its source tree. The native Xcode project is already checked in. To regenerate its file/scheme structure use `python3 tools/generate-project.py`; you do not need Python to run it in Xcode.

Platform references: [AGP 8.7 compatibility](https://developer.android.com/build/releases/agp-8-7-0-release-notes), [Android common intents](https://developer.android.com/guide/components/intents-common), [Apple openURL](https://developer.apple.com/documentation/swiftui/openurlaction), and [Apple backup exclusion](https://developer.apple.com/documentation/foundation/urlresourcevalues/isexcludedfrombackup).
