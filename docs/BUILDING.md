# Building Khandaq from Source

## Prerequisites

| Platform | Requirements |
|----------|----------------|
| Linux desktop | Docker (recommended) or Qt 5.15+, CMake, FFmpeg dev libs |
| Windows | MinGW cross-toolchain (see `khandaq-desktop/windows/cross-compile/`) |
| macOS | Xcode, Qt via Homebrew, CMake |
| Android | JDK 17, Android SDK, NDK (see `scripts/build-android-trifa.sh`) |
| iOS | macOS, Xcode 15+, CocoaPods |

## Desktop — Linux (Docker, recommended)

```bash
./scripts/build-linux-docker.sh
```

Output: portable bundle under `dist/linux/` (gitignored; use for releases).

The desktop's tests, in the same image and build directory (after the build above):

```bash
./scripts/test-linux-docker.sh
```

## Desktop — Windows (cross-compile)

```bash
./scripts/build-windows-cross.sh
```

Output: `dist/windows/x86_64/khandaq-x86_64-Release.zip`, installer `.exe`.

## Desktop — macOS

```bash
./scripts/build-macos.sh
```

Output: `dist/macos/khandaq.app`, `khandaq-macos.zip`.

## Android (TRIfA)

```bash
./scripts/build-android-trifa.sh
```

Release signing: copy `secrets/android-signing.env.example` → `secrets/android-signing.env` (never commit).

Output: `dist/android/khandaq-release.apk`. Without the production keystore the script stops and leaves no release
APK (KHQ-01; `scripts/check-site-apk-guard.py` tries it).

The APK on khandaq.org is not this one: it is Google Play's own APK of the release, signed with the Play App Signing
key, which `scripts/deploy-site.sh` publishes only once `scripts/site_apk.py` has let it through
([UPDATES.md](UPDATES.md) section 12.6).

### Older versions of Android

Khandaq installs from Android 8 on, and a phone a release is tried on is seldom that old. Three faults in a row closed
the app, or left it unusable, on older versions alone: every screen was made again without end below Android 13 (#1874),
a chat with a file under way closed the app below Android 14 (#1903), a fixed language closed it at each start on
Android 9 and 10 (#1970). So before a build of Android goes anywhere, its commit passes the first of these, and its APK
the second:

```bash
cd khandaq-android-trifa/android-refimpl-app
./gradlew :app:testOldAndroid
python3 ../../tools/old-android/scan_apk.py <the APK of the release>
```

- **`testOldAndroid`** starts the app on Android 8.1, 9, 10, 11 and 14 (API 27, 28, 29, 30 and 34) and opens the main
  screen with each of its tabs, a chat twice with files under way, and a chat of a group: in Russian, in Arabic and in
  Persian at night, and in the language of the phone. Then every screen, service, receiver and content provider of the
  manifest. It runs on Robolectric, with the app's own resources and manifest and without the classes Android has only
  from a later version on; the native libraries, the encrypted store, the drawing and the firmware of a phone are not in
  it. Its JVM is not that of the other tests (`app/old_android.gradle` says why), so it is a task of its own, which
  `testDebugUnitTest` leaves out. It takes about three minutes.
- **`scan_apk.py`** reads the code of an APK, the libraries with it, and names what it takes from a later Android than
  the oldest phone has, where nothing asks for the version first, with the way that code is reached. It exits with 0
  when there is nothing but `tools/old-android/known.json` (what it cannot see the guard of in the libraries, each with
  the reason; nothing of ours), with 1 when there is, and with 2 when it could not look.
- **lint** holds the same in the sources: `NewApi` and `InlinedApi` are errors (`app/lint.xml`), so a release build
  stops on them (`lintVitalRelease`).

### What the app deletes, and its unit tests

Every delete of the app that goes through a folder (a folder with all it holds, or what a folder holds) asks
`DeleteGuard` first. It goes only inside the app's own folders on the device: its data folder, every external files
folder and every external cache folder. An empty name, a relative one, a root of the file system, one of those folders
itself and anything outside them are refused, with a line in the log (`trifa.DeleteGuard`) and nothing deleted. A name
is judged where it really leads, every link on the way to it resolved (`Path.toRealPath`: on Windows `getCanonicalPath`
leaves a junction as it is). A link, or a junction on Windows, goes as itself, and what it points to stays. The reason:
a unit test ran the cleanup of the temporary files while the name of their folder was still empty, and the cleanup
deleted from the root of the disk of the computer that ran the tests (22.12.2026).

A unit test that runs such a delete has the rule `OwnFolders`: the static folders of the app (`MainActivity.SD_CARD_*`,
`app_files_directory`) are folders of the test's own temporary folder, and the guard takes that folder for one of the
app's. The rule's remover deletes only inside it and the folders Robolectric gives the app, which must lie in the
temporary folder of the JVM, and throws on any other delete. `DeleteGuardTest` holds both sides: no method of the app
that lists a folder and deletes goes around the guard, and no test that runs one goes without the rule.

## iOS (Antidote fork)

**Build the vendored native libraries first.** `.gitignore` excludes `*.a`, so
`libopus.xcframework/*/libopus.a` is NOT in the repository — only its headers and `Info.plist` are.
libopus is a `vendored_frameworks` entry, so `pod install` succeeds and the omission surfaces only at
link time as `ld: library 'opus' not found`. Anyone who has built before has it lying around from an
earlier run; a clean checkout does not (audit 2026-08-21, found by the first run of
`.github/workflows/ios-build.yml`).

`ios/vpx.framework`'s binaries *are* committed — but note that `vpx` is byte-identical to
`vpx-simulator`, so a **device** build from a clean checkout links the simulator slice until
`vpx-device` is copied over it. The script below rebuilds both and leaves the simulator slice active.

```bash
./scripts/build-ios-native-deps.sh     # libopus + libvpx; needs Xcode CLI tools. Once per checkout.
cd khandaq-ios
bundle install
bundle exec pod install
open Antidote.xcworkspace
```

Build with scheme **Antidote**, configuration **Release**.

**The app builds in Swift 4.** Every target of `Antidote.xcodeproj` (the app, its two extensions, its unit tests and
its UI tests) has `SWIFT_VERSION = 4.0`, where a name Swift 4.2 gave the SDK is an error. Write what the code around
it writes: `bringSubview(toFront:)` for `bringSubviewToFront(_:)`, `.UIApplicationDidBecomeActive` for
`UIApplication.didBecomeActiveNotification`, `UIAccessibilityPostNotification(_:_:)` for `UIAccessibility.post`,
`accessibilityTraits & UIAccessibilityTraitSelected != 0` for `accessibilityTraits.contains(.selected)`. A type keeps
its new name (`NSAttributedString.Key`), and a name the SDK took after Swift 4.2 has only that one
(`UIAccessibility.isVideoAutoplayEnabled`). `scripts/check-ios-swift4-names.py`, one of the checks of the workflow,
finds those names on any system, each with what Swift 4 writes and a place in the code that writes it so, and leaves
the Swift of the pods and of the builds (`Pods`, `build`, `DerivedData`, `.build`); `--list` prints all it knows.

TestFlight upload (maintainers only): `khandaq-ios/scripts/upload-testflight.sh` — requires App Store Connect API key in `~/.appstoreconnect/config` (not in repo).

The builds of iOS keep an order between testers and the App Store ([KEEP-HISTORY.md](KEEP-HISTORY.md) section 6):
`upload-testflight.sh` refuses a tree whose schema number another schema took, and a tree for testers whose
schema is above that of the build the App Store sells while that build moves a newer database aside; such a
build is uploaded with `APP_STORE_FIRST=1`, for the App Store alone, and given to testers by
`distribute-testflight.py` once it is there. Each build uploaded is recorded in
`tools/keep-history/ios_builds.json`, committed with the release; `prepare-appstore.py --build` refuses a build
not recorded or older than a build of testers.

## Verify Linux portable bundle

```bash
./scripts/verify-linux-build.sh
```

## Reproducibility notes

- `khandaq-ios/Pods/` is not committed — run `bundle exec pod install` after clone.
  Always go through Bundler: the committed `Gemfile.lock` pins CocoaPods 1.16.2 and fastlane
  2.237.0, and a bare `pod` uses whatever Homebrew put on the machine instead (audit K-07).
  Needs Ruby >= 3.1, which is what `Gemfile.lock`'s activesupport 7.2.x requires.
- Android and desktop builds download dependencies on first compile.
- Exact compiler versions are pinned in Docker scripts where possible.
