# Notepad

Lightweight Windows 11 Notepad-inspired Android text editor built in Kotlin (no Google Play Services required), with optional Cloudflare Workers + D1 cloud sync and a key-protected Web Viewer.

## Key Features

- Multi-tab editor with auto-title, rename, session restore, and native selection toolbar (`Edit`: Copy line / Copy all)
- `File` | `Edit` | `View` menu, Find & Replace, undo/redo, word wrap, zoom, themes, and keyboard shortcuts
- SAF file open/save (`UTF-8`, `UTF-16 LE`, `ISO-8859-1`; `CRLF`/`LF`)
- Optional Cloudflare Workers + D1 sync: auto-pull on resume, conflict check (`409`), auto-prompt on invalid key (`401`), HTTPS-only, and Keystore-encrypted Sync Key

## Requirements

- **JDK 17+** (JDK 21 recommended; `keytool` in `PATH` for release signing)
- **Gradle 9.4.1 / AGP 9.2.1** (bundled via `./gradlew`)
- **Android SDK** (`compileSdk 36`, `build-tools 36.0.0`)
- `ANDROID_HOME` or `ANDROID_SDK_ROOT` set (auto-detected from common macOS/Linux paths if unset)
- Internet access on the first build to download Gradle wrapper, plugins, and dependencies (Google, Maven Central)

## Build

Run the build script to produce `dist/notepad.apk`:

```bash
./build.sh
```

Output: `dist/notepad.apk`

### Options

- **Debug build (no keystore required)**:
  ```bash
  BUILD_TYPE=debug ./build.sh
  ```
- **Custom output path**:
  ```bash
  ./build.sh /path/to/notepad.apk
  # or
  OUT_APK=/path/to/notepad.apk ./build.sh
  ```
- **Release signing** (required for `./build.sh` in default `release` mode):
  1. Generate a keystore (never commit it):
     ```bash
     keytool -genkeypair -v -keystore release.jks -alias notepad \
       -keyalg RSA -keysize 2048 -validity 10000
     ```
  2. Create `keystore.properties` in the project root (gitignored):
     ```properties
     storeFile=../release.jks
     storePassword=<KEYSTORE_PASSWORD>
     keyAlias=notepad
     keyPassword=<KEY_PASSWORD>
     ```
- **Direct Gradle build & tests**:
  ```bash
  ./gradlew testDebugUnitTest assembleDebug
  ./gradlew assembleRelease
  ```
  Raw Gradle outputs are written to `app/build/outputs/apk/<buildType>/`.

## Install via ADB

```bash
adb install -r dist/notepad.apk
```

## Cloud Sync Backend

For Cloudflare Worker + D1 setup and REST API endpoints, see [cloudflare-worker/README.md](cloudflare-worker/README.md).
