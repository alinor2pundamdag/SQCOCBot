# Build SQCOCBot

Current version: **0.2.0** (`versionCode 2` in
`android/app/build.gradle.kts`).

## Python core (Termux, no Android SDK needed)

```bash
cd ~/SQCOCBot
pip install numpy Pillow pytest        # OpenCV optional; matcher falls back to numpy NCC
python3 tools/migrate_assets.py        # copy assets from local source setup (optional if assets/ present)
python3 -m pytest tests/ -q
```

Termux note: `opencv-python-headless` has no aarch64 wheel and fails to
build from source on Termux; `pkg install python-opencv` is not available
in the configured repos. The numpy/Pillow fallback in `core/matcher.py`
is therefore the primary path on Termux. On desktop/CI, OpenCV is used
automatically when installed.

## Android APK — GitHub Actions (recommended)

Push to GitHub (`main`); `.github/workflows/build.yml` runs on
`ubuntu-latest`: JDK 17 → Android SDK (platform 35, build-tools 35.0.0)
→ Gradle 8.9 → `./gradlew assembleDebug` → uploads `SQCOCBot-debug`
APK artifact (Actions tab → latest run → Artifacts). v0.2.0 is the
full-parity build (Phases A–D); verify locally first with
`python3 -m pytest tests/ -q` (113 pass) and
`python3 tools/audit_parity.py` (0 unmapped).

## Android APK — local Termux (best effort)

Requires: JDK 17+, Android SDK with platform 35 + build-tools 35,
Gradle 8.9 (wrapper or system `gradle`).

```bash
export ANDROID_HOME=$HOME/android-sdk   # adjust to your SDK path
cd ~/SQCOCBot/android
gradle assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

Known Termux limitations (verified 2026-12-10 on Honor 200 Pro):
`gradle assembleDebug` fails at `:app:processDebugResources` because
AGP's bundled `aapt2` is an x86_64 binary that cannot execute on arm64
Termux ("syntax error: unexpected '('"). Dependencies resolve fine
(online), and the Gradle wrapper (8.9) is committed. On-device APK
builds need an arm64 aapt2 or a proot/Linux distro; otherwise use
GitHub Actions above — the project structure is identical. The OpenCV
AAR (`org.opencv:opencv:4.10.0`) may also fail on-device; if so, delete
that dependency line in `app/build.gradle.kts` — `TemplateMatcher`
falls back to pure-Kotlin NCC.

## Keystore (release signing)

Generate your own keystore locally and never commit it:

```bash
keytool -genkeypair -v -keystore ~/sqcocbot-release.jks \
  -alias sqcocbot -keyalg RSA -keysize 2048 -validity 10000
```

Keep the `.jks` and passwords out of git (add to `.gitignore` / store in
CI secrets). Debug builds are signed with the standard debug key and are
fine for testing. This project has no upstream signing material and
reuses none.
