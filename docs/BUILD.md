# Build SQCOCBot

Current version: **0.3.2** (`versionCode 5` in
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
→ Gradle 8.9 (exact patch pinned) → `./gradlew assembleDebug
assembleRelease` → uploads `SQCOCBot-debug` and `SQCOCBot-release`
APK artifacts (Actions tab → latest run → Artifacts). The release
build is signed with the permanent release key decoded from the
`KEYSTORE_BASE64` GitHub secret (alias/passwords via `KEY_ALIAS` /
`KEY_PASSWORD` / `STORE_PASSWORD` secrets — never echoed). If those
secrets are absent (e.g. fork PRs), the release build falls back to
the debug key. Verify locally first with
`python3 -m pytest tests/ -q` and `python3 tools/audit_parity.py`
(0 unmapped).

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

## Keystore (release signing) — permanent, local only

v0.3.0+ is signed with a permanent release keystore generated once,
locally (BLUEPRINT_V03 §10):

- Keystore: `~/SQCOCBot/keystore/sqcocbot-release.jks` (RSA 4096,
  alias `sqcocbot`, validity 10000 days ≈ 27 years).
- Passwords: `~/SQCOCBot/keystore/keystore.properties` (chmod 600).
- The whole `keystore/` directory is gitignored — **never commit it**
  (verify with `git check-ignore keystore/sqcocbot-release.jks`).
- `android/app/build.gradle.kts` reads `keystore/keystore.properties`
  when present, else env vars (`KEYSTORE_PATH`, `KEY_ALIAS`,
  `KEY_PASSWORD`, `STORE_PASSWORD` — set from GitHub Secrets in CI).
  When neither is configured, release builds fall back to the debug
  key so local dev builds keep working.
- Release minify/shrink stay **off** on purpose: the bot resolves
  template/step names by reflection and string keys at runtime —
  R8 obfuscation would break them.

> ⚠ **Signature break (once, v0.2.0 → v0.3.0):** v0.1/v0.2 APKs are
> debug-signed; v0.3.0+ are release-signed. Installing over a v0.2.0
> build requires **uninstall first**.
>
> ✅ **Signing continuity (v0.3.0 → v0.3.1 → v0.3.2):** the SAME
> release keystore signs every release (cert SHA-256
> `1E:51:2E:12:EB:30:…:0A:64`). v0.3.1 and v0.3.2 therefore
> **update in place** — no uninstall, no data loss.
>
> 🔑 **Backup:** copy the keystore + passwords to a password
> manager / USB. Losing them = losing the app's update identity
> forever (new key ⇒ every user must uninstall + reinstall).

Verify a release APK's signer:

```bash
apksigner verify --print-certs app-release.apk   # must show the release cert, not Android Debug
```
