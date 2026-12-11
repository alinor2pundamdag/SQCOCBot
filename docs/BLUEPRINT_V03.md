# BLUEPRINT v0.3.0 — SQCOCBot full-effectiveness rebuild

Goal: v0.3.0 = functional parity (1,882 checklist items, Phases A–E done) + design parity (DESIGN_AUDIT §1 tokens) + mobile-native UX (drawer + swipe) + permanent release signing, on all Android 8.0+ phones, no emulator, no root.
Authorization: clean-room rewrite from REA audit only. No SimplicityBot code/keys/endpoints copied. ⚠ User risk accepted: CoC ToS — automation can get the account banned (see §9, §13).
Order: PLANNEREA-first (REA audit complete). CODEREA executes F1→F6; CHECKEREA gates each phase.

## 1. Honest scope (read first — user flag)
- Design parity: YES — tokens/fonts/components/icon recovered exactly (DESIGN_AUDIT §1, §3).
- Functional parity: YES at feature/settings/UI level (Phases A–E, audit_parity = 0).
- Effectiveness parity: NO, impossible without root. PC reads game memory (Frida + root libg.so); Android no-root = 0 groups FULL by default, ~5 FULL* (tap-only), ~19 PARTIAL (OCR/visual replaces exact reads), 2 IMPOSSIBLE/N-A (emulator scan, license server), attack replay/health equal-effectiveness impossible. Calibration (§7) is prerequisite — without user-captured templates, FULL* degrade to PARTIAL.
- No-ban / no-detection: CANNOT be guaranteed by any method. Risk-reduction only (§9). Automating CoC violates Supercell ToS regardless of tool.
- No forced-stop guarantee: OEM battery killers can still kill the service; whitelist + FGS + watchdog mitigate (§8), never eliminate.

## 2. Design system spec (DESIGN_AUDIT §1.1–1.3)
Theme attrs — 14 values/theme, positional contract (14th key name inferred = `extra`/press-glow):
| Role | Gold | Blue | Red |
|---|---|---|---|
| bg | #0d0b08 | #080c15 | #110809 |
| bg2 (sidebar) | #110e0a | #0a101c | #150a0c |
| panel (Card) | #17130d | #0f1726 | #1b0f11 |
| panel2 (menu/tooltip) | #211a11 | #152138 | #271518 |
| border | #3a2e1c | #22324f | #45232a |
| accent | #f2b632 | #3d9bff | #ff4d5e |
| accent2 | #ffd36b | #8fcbff | #ff9ca6 |
| deep (gradient end) | #a3700e | #1b5bb5 | #b01f2e |
| shadow (bottom border) | #5e3f06 | #0c2f63 | #5f0c15 |
| text | #f6ecd8 | #e7effd | #fcebed |
| muted | #bba98a | #a2b3cf | #cba4a9 |
| hover | #2a1b02 | #03142b | #2b0408 |
| sel (nav checked) | #2a2116 | #1a2944 | #33191d |
| extra (press/glow) | #2e2412 | #16294a | #3a1519 |

Status (all themes): OK #43d17f/text #7ff0b0; WARN #f5a623/#ffc970; BAD #e5484d/#ff9a9a; INFO text #9cc3ff. Badge tints: ok rgba(67,209,127,.12)/border .35; warn rgba(245,166,35,.12/.35); bad rgba(229,72,77,.14/.4); info rgba(110,170,255,.14/.35). Card tone borders: ok #2f6b49, warn #7a5a1e, bad #7a2c30. Inset: base rgba(0,0,0,.22), warn rgba(245,166,35,.07), bad rgba(229,72,77,.07).
Resources: gold #f5c542, elixir #c45cf0, dark #6d5bd0, BB-gold #e8b23c, BB-elixir #5fd0ff, +1 #43d17f (6th key inferred).
Buttons: Primary = vertical gradient deep→accent→accent2, 3dp bottom border `shadow`, pressed 1dp. Stop (all themes, hardcoded): gradient #ff8f8f→#e5484d→#a3242a, border #a3242a, bottom #6d1418, text #fff; hover #ffa3a3→#ef5a5f→#b52b31. Ghost = transparent/muted. Seg checked = `sel`.
Fonts: wire bundled TTFs (currently in `assets/images/fonts/`, unwired) → `res/font/lilita_one.xml` + `res/font/nunito.xml` (variable font: use default instance, weights via `fontVariationSettings` or accept single weight). Type ladder sp (≈pt×1.33): tiny/badge 11sp w900 ls1px, small 12sp w700, base 13sp w600, nav 14sp w700, numsm 17sp Lilita, h 19sp, AppName 23sp, h2 24sp, PageTitle 28sp, hxl 32sp (all Lilita except base/nav/small).
Radii: Card 16dp, Inset 12, Seg frame 12/button 8, Badge 10, Chip 15, Nav 10, Button 10, big button 12, Toast 14, inputs 10, ProgressBar 6 (chunk 5, h 11dp), radial chip 21. Padding: Nav 9×12, Button 7×16, big 9×20, Seg 6×14, Toast 11×18, inputs 6×10.
Components (drawables/styles in `res/values/themes.xml` + `res/drawable/`): Card(tone ok/warn/bad/accent), Inset, Badge(tone), Chip(bad), Seg, Toggle, Toast(tone), StatTile(icon+number+caption), ProgressRing(% center), ResourceBar(res color), Sidebar→Drawer (§3), TopBar(title+chips+swatches+run buttons), NavGroup label 11sp w900 ls1.5px muted.
Icons: `assets/icons.json` SVG (24×24, stroke 1.8, round caps) → Android VectorDrawables (`res/drawable/ic_*.xml`, `android:tint` = theme text/accent). Convert each path; keep strokeWidth 1.8, strokeColor @android:color/white + tint. Keys: i-dash, i-vill, i-sword, i-hammer, i-shield, i-up, i-gift, i-rec, i-chart, i-chip, i-gear, … (full set from icons.json).

## 3. Navigation spec
PRIMARY (parity): `DrawerLayout` + `NavigationView` = sidebar analog. Exclusive selection (one checked item, `sel` bg, accent icon/text), NavGroup headers (Play/Tools), per-page vertical scroll (`ScrollView`/`NestedScrollView` = QScrollArea analog, horizontal scroll off).
SWIPE ENHANCEMENT (new, user-requested — NOT original parity, zero swipe evidence in original): horizontal swipe on page content → next/prev page in drawer order. Implementation: `GestureDetector` on content container (NOT ViewPager2 — avoids fragment-refactor risk): trigger only if horizontal distance > 120dp AND velocity > 200dp/s AND horizontal-dominant (|dx| > 2×|dy|); left-edge 24dp reserved for drawer open; disabled while calibration crop active, text field focused, or child is horizontal-scrollable (carousels/sliders). Animate fragment slide (150ms). Accessibility alternative retained: drawer + nav buttons always work (TalkBack path unchanged). Setting `prefs.swipeNav` (default ON) to disable.
TopBar: page title (Lilita 28sp), game/status chips, theme swatches (gold/blue/red), Start/Pause/Stop/End-battle.

## 4. Icon spec (DESIGN_AUDIT §3)
Master: `assets/icons/logo.png` 512×512 (better than .ico 256 max; .ico frames 16–256 purple #3E2464/#63378A = fallback reference only).
Generate with Pillow (Termux OK): adaptive foreground = logo scaled to 264px (66dp safe zone) centered on transparent 432px canvas → `mipmap-*/ic_launcher_foreground.png` (mdpi 108, hdpi 162, xhdpi 216, xxhdpi 324, xxxhdpi 432); background = solid #3E2464 PNG same densities; `mipmap-anydpi-v26/ic_launcher.xml` (+`ic_launcher_round.xml`). Legacy 48dp: 48/72/96/144/192. Round: same set circular-masked. Monochrome (API 33+): alpha-derived silhouette in `mipmap-anydpi-v33` `<monochrome>` layer. Notification small icon: alpha-only silhouette PNG. Manifest: `android:icon` + `android:roundIcon`.

## 5. Compatibility spec (DESIGN_AUDIT §6)
Keep minSdk 26 / targetSdk 35 / compileSdk 35. Rationale: dispatchGesture floor = API 24; 26 covers ~98% active devices, <2% gain from 24 not worth gesture edge cases; below 24 impossible (no gesture API).
Runtime guards: POST_NOTIFICATIONS request at 33+ (degrade gracefully if denied); FGS started from foreground UI only (31+ background-launch restriction), `mediaProjection` type declared ✓, `ServiceCompat.startForeground` at 34+; MediaProjection consent re-request flow after stop/reboot/process-death (14+ single-use token) via BootReceiver re-arm notification; battery-whitelist onboarding step (§8); app-private dirs only (scoped storage 29+); verify OpenCV AAR 16KB page-size alignment in Actions build (35) — fallback Kotlin NCC if misaligned.
Device matrix: Honor/Huawei + Xiaomi/Oppo/Vivo = aggressive OEM killers → whitelist prompt critical (§8); Samsung = battery "sleeping apps" prompt; Pixel/stock = baseline behavior.

## 6. Effectiveness spec (26 groups, DESIGN_AUDIT §4 condensed)
Android mechanism for all: MediaProjection screenshot + template match (OpenCV TM_CCOEFF_NORMED multi-scale) + OCR + Accessibility tap/swipe. No memory reads, no Frida, no root.
| # | Group | Android mechanism | Verdict |
|---|---|---|---|
|1|Home ready/travel/camera|screen-state templates|PARTIAL|
|2|Collect resources|template tap collectors|FULL*|
|3|Magic Snacks|snack UI taps; counts visual|PARTIAL|
|4|Castle request|dialog taps; room/units visual|PARTIAL|
|5|Donations|chat scroll + donate taps|PARTIAL|
|6|Home upgrades|build-menu taps; cost/time OCR|PARTIAL|
|7|Helper Hut|hut UI taps|PARTIAL|
|8|Hero equipment|blacksmith taps; ore OCR|PARTIAL|
|9|Home attacks|loot OCR + heuristic deploy|PARTIAL|
|10|Ranked attacks|ranked taps + OCR counters|PARTIAL|
|11|Attack record/replay/health|record gestures; replay unreliable cross-base|PARTIAL→IMPOSSIBLE (equal)|
|12|Battle conditions/speed/end|visual timers/templates|PARTIAL|
|13|BB attacks|BB deploy heuristics|PARTIAL|
|14|BB upgrades+walls|BB menu taps; wall levels visual|PARTIAL|
|15|Capital raids|raid map templates; district % guess|PARTIAL|
|16|Capital Gold upgrades|capital upgrade taps|PARTIAL|
|17|Forge claim/craft/give|forge UI taps|FULL*|
|18|Clan Games|board templates + challenge OCR|PARTIAL|
|19|Multi-village|Supercell ID switcher taps; single instance|PARTIAL|
|20|Rewards|dialog/button templates|FULL*|
|21|Watchdog/crash recovery|local loop checkpoint|FULL (local)|
|22|Connection guard|dialog templates|FULL*|
|23|Emulator scan/claims|N/A phone|IMPOSSIBLE (N-A)|
|24|Stats book|own-action log; loot/stars OCR|PARTIAL|
|25|License/integrity|local stub by design|IMPOSSIBLE (not ported)|
|26|Workers|TemplateMatcher+BotSteps state machine|PARTIAL|
FULL* only when calibrated template exists + state unambiguous; with catalog-proxy templates → PARTIAL in practice.
OCR decision: **ML Kit Text Recognition v2 (bundled model)** `com.google.mlkit:text-recognition:16.0.0`. Why: on-device/offline after install, no tessdata files, no native .so (avoids 16KB page-size risk), numbers/Latin strong, Maven AAR builds cleanly in Actions. Tesseract rejected: per-language tessdata downloads, native lib alignment risk, slower integration. OCR used for: loot, costs/times, ore amounts, counters, result screens (stats).

## 7. Calibration wizard spec (Phase F3 — prerequisite for any effectiveness claim)
Flow: (1) grant MediaProjection → live preview; (2) step list per screen state (DESIGN_AUDIT §5: village home, dialogs, build menus, clan, capital, battle) — prompt "Open CoC → go to \<screen\>, tap Capture"; (3) crop editor: drag rectangle stored as normalized 0–1 coords + device px size, label picker (97 names + custom); (4) save WebP to app-private `templates/user/<name>.webp` + manifest entry (device model, resolution, DPI bucket, game version, timestamp); (5) test-match: run matcher on current frame, overlay score/bbox, threshold slider (default 0.80), accept/reject; (6) multi-scale match, native-res capture, scale factor stored; user pack overrides shipped defaults; (7) export/import calibration pack (zip) for cross-device sharing. Deploy points stored as normalized coordinates, NOT images. Pack format: `pack.json` (version, device profile, entries{name,file,rect_norm,threshold,scale}) + webp files; versioned, forward-compatible.

## 8. Anti-forced-stop spec
FGS `mediaProjection` type + START_STICKY; BootReceiver re-arm (wdBoot) → notification to re-grant projection after reboot; battery-whitelist onboarding step: `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` intent + OEM-specific guidance text (Honor/Xiaomi autostart = unrestricted); crash guard: BotLoop try/catch per step, checkpoint.json resume (never blindly repeat spending step; battle crash → wait end); partial WakeLock with timeout (e.g. 30min, re-acquire per turn — never indefinite); accessibility bind-state monitor surfaced in UI; overlay controls as secondary stop path (13+ dismissible FGS notification).

## 9. Risk-reduction spec (honest — NOT evasion)
Tap jitter ±3–6px around template center; variable stroke durations (taps 50–150ms, swipes 300–600ms); randomized inter-step delays (configurable ranges in Settings: base delay + jitter %, log-normal-ish, occasional pauses); stop-on-anomaly: unknown screen/dialog → pause + notify, never blind-tap; session/step limits honored; ToS warning in onboarding (explicit checkbox). Explicit non-goals: NO root, NO Frida attach, NO injection into CoC process, NO package/signature spoofing, NO background FGS launch tricks. Detection surface remains: enumerable AccessibilityService, visible overlay, projection icon, package name, timing fingerprint — reduced, not removed.

## 10. Permanent signing spec
Generate once, locally: `keytool -genkeypair -keystore ~/SQCOCBot/keystore/sq-release.jks -alias sqcocbot -keyalg RSA -keysize 4096 -validity 9125` (25y). Storage: (a) local `~/SQCOCBot/keystore/` — gitignored (`.gitignore` entry + verify), chmod 600; (b) GitHub Secrets for Actions: `KEYSTORE_BASE64` (base64 of .jks), `KEY_ALIAS`, `KEY_PASSWORD`, `STORE_PASSWORD`. `build.gradle.kts`: release signingConfig reads env/props (fall back to debug key locally when absent — dev builds stay debug-signed). NEVER commit keystore/passwords to any repo (public or private). User backup instruction (in README + onboarding note): copy keystore + passwords to a safe place (password manager/USB) — losing them = cannot update the same app identity ever again; new key = users must uninstall + reinstall.
⚠ One-time break: v0.1/v0.2 APKs are debug-signed; v0.3.0 release-signed = different signature → existing installs must uninstall first (one-time, unavoidable).

## 11. Phases (CODEREA deliverables → CHECKEREA criteria)
- F1 Design system + fonts + icon: theme attrs (3×14), res/font wiring, component drawables/styles, icons.json→vector drawables, launcher icon set (§4). Verify: token diff vs DESIGN_AUDIT §1.1 exact; all densities present; manifest icon wired.
- F2 Navigation: drawer polish (exclusive sel, NavGroups) + swipe gesture (§3) + `prefs.swipeNav`. Verify: swipe next/prev works, drawer works, no conflict with vertical scroll/text fields/calibration; TalkBack path intact.
- F3 Calibration wizard + template packs (§7). Verify: capture→crop→label→test-match→save round-trip on mock frame; pack export/import; user pack overrides shipped.
- F4 Effectiveness upgrades: ML Kit OCR integration + per-feature visual logic for PARTIAL groups (loot/cost/ore/counter reads). Verify: OCR unit tests (fixture images → expected numbers); per-group tests still green; no root/Frida deps added.
- F5 Anti-forced-stop + risk-reduction (§8, §9): whitelist onboarding, crash guard, jitter/delay settings, stop-on-anomaly, ToS onboarding. Verify: settings keys wired end-to-end; anomaly pauses (mock test); delays/jitter within configured ranges.
- F6 Permanent signing + v0.3.0 release (§10): keystore gen, gitignore, GitHub Secrets, signingConfig, version 0.3.0, Actions release APK. Verify: Actions release build succeeds; `apksigner verify --print-certs` shows release cert (not debug); keystore absent from repo tree.

## 12. Verification criteria (global CHECKEREA gate)
1. Theme token values == DESIGN_AUDIT §1.1 (script diff). 2. Icon densities: adaptive+legacy+round+mono present. 3. Swipe works + drawer works + scroll unaffected. 4. Calibration flow functional (mock test). 5. OCR unit tests pass. 6. Keystore secrets wired; Actions release APK verifies with release cert; no keystore/passwords in repo. 7. No root/Frida/injection deps (grep). 8. `audit_parity.py` still 0 unmapped. 9. `pytest` green. 10. Actions APK installs; on-device smoke: perms→projection→calibrate 1 template→collect-only run→stop.

## 13. Risks / honest limits (what remains missing)
- ~19/26 groups PARTIAL forever without root (memory reads → OCR/visual estimation: slower, resolution-sensitive, error-prone). #11 replay/health + #23 emulator + #25 license server IMPOSSIBLE/N-A by design.
- Catalog-proxy templates (80/97) won't match real screens — effectiveness claims void until user calibrates (§7).
- No-ban impossible (ToS); detection surface reduced only (§9). OEM battery killers may still force-stop (§8). MediaProjection re-grant needed after reboot/stop (14+).
- QML layout/pixels/animations, exact PC algorithms/thresholds, 14th theme key + 6th RES key names: unrecoverable (checklist §5) — rebuilt from tokens, not pixel copy.
- v0.3.0 signature break: users uninstall v0.2 once (§10). Losing keystore = losing update identity forever.

## CODEREA task list (exact order)
1. F1: theme attrs 3×14 + status/resource/stop colors; res/font (Lilita One + Nunito); component drawables (Card/Inset/Badge/Chip/Seg/Toggle/Toast/StatTile/ProgressRing/ResourceBar); icons.json→vector drawables.
2. F1: launcher icon from logo.png (adaptive+legacy+round+mono+notification), manifest wiring.
3. F2: drawer polish + swipe gesture + `prefs.swipeNav` setting.
4. F3: calibration wizard (capture/crop/label/test-match/save) + pack format + export/import.
5. F4: ML Kit OCR dep + OCR reads (loot/cost/ore/counters/results) wired into PARTIAL-group steps + unit tests.
6. F5: battery-whitelist onboarding, crash guard, WakeLock policy, jitter/delay settings, stop-on-anomaly, ToS onboarding checkbox.
7. F6: keystore generation + gitignore + GitHub Secrets + signingConfig + version 0.3.0 + Actions release APK + README signing/backup section.
Gate per phase: CHECKEREA criteria in §11; final gate §12.

Next: CODEREA — start F1 task 1 (theme attrs + fonts + components). Memory updated below.
