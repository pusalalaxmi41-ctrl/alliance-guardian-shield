# Morning Handoff — Alliance Guardian Shield & Becoming (`v40.0` Checkpoint)

## 1. Repository, Branch, & Draft Pull Request
- **Repository**: `https://github.com/pusalalaxmi41-ctrl/alliance-guardian-shield`
- **Baseline Commit (`main`, untouched)**: `e7c5babdc374b8532fce5cf4b06f171e895a50a0` (`v39.0`)
- **Feature Branch**: `feat/v40-android-first`
- **Draft Pull Request**: `https://github.com/pusalalaxmi41-ctrl/alliance-guardian-shield/pull/1`
- **Android Package Identity Preserved**: `com.alliance.shieldpet` (`versionCode = 40`, `versionName = "40.0"`)
- **Protected Baseline Backup (Outside Repo)**: `C:\Users\Lenovo\AppData\Local\GuardianPanic\backups\v39-baseline-20261206\`
  - Contains `AllianceShield-v39.0.apk`, `release.keystore`, `v39-signing-cert-fingerprint.txt`, and `windows-config-backup.json`.

---

## 2. Stale `Today` Investigation & Becoming Source Discovery
1. **Original Becoming Source Located Locally**:
   - While missing from the `guardian-panic` git repo, the full editable Expo TypeScript project was found on this laptop at `C:\projects\becoming` (`package.json`, `src/types/index.ts`, `src/services/repository.ts`, `src/services/domain.ts`, `src/features/progress/selectors.ts`, `src/store/AppProvider.tsx`, `BACKEND.md`).
2. **Three Compounding Causes Reproduced for Stale `Today` & Store Divergence in `v39.0`**:
   - **WebView Loopback Port Drift (`28931` → `28932` → Ephemeral `0`)**: `MainActivity.startLocalAssetServer()` fell back to alternate ports when socket `28931` was still closing across activity recreation. Because `window.localStorage` is partitioned by `(scheme, host, port)`, port fallback opened an isolated `localStorage` origin.
   - **UTC Date Slicing (`new Date().toISOString().slice(0, 10)`) + Seed Overwrite Hazard**: Between `00:00` and `05:29` in `Asia/Kolkata` (`UTC+05:30`), `index.html` seeded yesterday's UTC date. Additionally, `MainActivity.getJourney()` wrote `user-champion` seed JSON into `SharedPreferences("becoming_storage")` whenever empty, and `@becoming/journey/v1/backup` was never mirrored to native preferences.
   - **Paused WebView Timers on Android Resume**: `AppProvider.tsx` relied on a `30_000ms` JS `setInterval` and `NativeAppState`. When backgrounded overnight or hidden behind the Blocker tab, Chromium throttled `setInterval`, and `MainActivity.onResume()` did not resume WebView timers or dispatch `visibilitychange`.

---

## 3. What Works Right Now (Implemented & Verified in Code)

### A. Daily Tracking, `Asia/Kolkata` Rollover, & Legacy History Preservation
- **Injectable Clock & Observable Day Engine (`DayCalendarEngine`, `ObservableDayTracker`)**:
  - Defaults to `Asia/Kolkata` (changeable in `Settings`, applying prospectively while preserving assigned historical keys).
  - Recalculates `Today` on launch, `ON_RESUME`, exact next local midnight coroutine timer, and `ACTION_DATE_CHANGED` / `ACTION_TIME_SET` / `ACTION_TIMEZONE_CHANGED` broadcasts.
  - Yesterday's completions remain intact in `History` when a new day opens, and manually selected `History` dates are preserved across resumes.
- **Recoverable, Idempotent Legacy Import (`LegacyBecomingParser`, `PlannerRepository`)**:
  - Reads and snapshots `SharedPreferences("becoming_storage")` (`@becoming/journey/v1` and `@becoming/journey/v1/backup`) into `recovery_snapshots` before initializing or mutating native tables.
  - Distinguishes `v39` `user-champion` zero-completion prototype seeds from real user progress so real completions always win when snapshots disagree, keeping separate recovery copies.
  - Marks unavailable migrated voice reflection files (`isFileAvailable = false`).
  - Keeps the bundled legacy tracker accessible in isolated **read-only** mode (`History → Journal & Archive → Open Legacy Becoming Archive` via `LegacyBecomingActivity`, with zero general write bridge and external links opened outside the WebView).

### B. Complete Offline Study & Reusable Personal Focus Flow
- **End-to-End Flow (`Today` → Choose Task → Start Studying/Working → Pause/Resume → Finish → `History`)**:
  - Built-in renamable presets (**`Study`** 25m default, **`Work`** 45m, **`Fitness`** 30m, **`Personal`** 20m, **`Wind-down`** 45m) plus user-created custom presets.
  - Double-tap start guard (`750ms` atomic debounce + active-session conflict check).
  - Persists task, timer state, focus intervals, attached PDF/lecture URI, and `"Where I left off"` resume note to Room (`checkpointActiveFocusSession`) on start, pause, resume, note edit, and 5-second background ticks.
  - **App Restart / Process Death Recovery (`restorePersistedSession`)**: Reopening the app recovers the active session (`RUNNING` across short restarts; `PAUSED(RECOVERABLE_DISCONTINUITY)` across long uncertain outages) with task, elapsed time, intervals, and resume note intact.
  - Works 100% offline with all optional permissions turned off. Calls, WhatsApp, Calculator, ChatGPT, and Claude remain accessible (with honest Snackbar notice if an app/link is unavailable while keeping the session intact).
- **Direct Routine Logging & Quick Capture Inbox**:
  - Log binary checkmarks (*"Take out trash"*), numeric units (*"3 gym sets"*), or busy-day minimums directly on `Today` without starting a timer, with 1-tap `Undo`.
  - `+ Capture` on `Today` and on the active `Focus` screen saves ideas/follow-ups in 1 tap offline while keeping the session timer running; `Inbox` supports `To Task`, `Handled`, and `Delete`.
  - `Weekly Review` aggregates finished tasks, routines kept up (with numeric totals), explicitly `Postponed` tasks, focus minutes per preset, and saves one next-week adjustment locally.

### C. Scrolling Reminder (Feature-Flagged Cover) & Bedtime
- **2-Minute Shared Reels & Shorts Allowance (`FeedSurfaceClassifier`, `FeedBudgetEngine`, `FeedOverlayController`)**:
  - Enabled per preset (`feedRemindersEnabled`). Presets with feed reminders off never deduct budget or render overlays.
  - Structural cues match **Instagram Reels** and **YouTube Shorts** while failing open on DMs, Search, long-form YouTube lessons, phone calls, lock screen, and split screen.
  - **Feature Flag Respected (`feedCoverFeatureFlagEnabled = false` by default)**: Because feed classification was verified with structural fixtures rather than a live connected phone tonight, the full-screen `0:00` Feed Cover is gated behind **`Settings → Enable full-screen Feed Cover at 0:00 (Feature flag)`** (OFF by default; shows non-blocking expired pill until enabled on your phone). When enabled, the cover offers `Return to study` / `Return to my task` / `Continue wind-down`, `Take a break`, `Two more minutes` (once per session), `Dismiss this incorrect match`, and `End session` (works offline).
- **Bedtime**:
  - Saves weekday bedtime schedule in the active zone; `Going to bed` writes an explicit, editable `Logged bedtime` entry assigned to its evening `nightKey` even after midnight.

### D. Supabase Migrations & Windows `.NET 8` Companion
- **Supabase (`supabase/migrations/20261206000001_personal_dashboard_sync.sql`)**:
  - Owner-scoped sync tables, unexposed `private_guardian` device credentials/challenges, row-locked `owner_sync_counters` cursor allocation, strict RLS, and durable Android Room `sync_outbox` + `OutboxSyncWorker`. Private journals, voice files, and browsing/accessibility details are excluded from sync and excluded from OS cloud backup (`backup_rules.xml` / `data_extraction_rules.xml` allowlist).
- **Windows WPF (`GuardianPanic/`)**:
  - Legacy unauthenticated LAN/`ntfy.sh` remote-control endpoints are **disabled by default** (`EnableLegacyRemoteControl = false`, `MobileSyncServer` bound to `127.0.0.1`).
  - Added portable `PersonalFocusEngine.cs` + `RestoreAppOwnedStartupSettingsOnly()`.

---

## 4. Exact Builds & Tests Executed (Fixture / JVM Results vs Physical Device)

> **Important Distinction**: No physical Android phone was connected over `adb` during this overnight session, and no hosted Supabase project URL/key was provided. All automated results below are **local JVM, in-memory SQLite DDL, Gradle build/lint, `apksigner`, and `.NET 8` xUnit results**—**not** physical-device runs.

### Automated Suites Run & Passed (`16 / 16` Total)
1. **Android Gradle Build, Lint, & JVM/SQLite Unit Tests (`12 / 12 PASSED`)**:
   - Command: `.\gradlew.bat testDebugUnitTest assembleDebug assembleRelease --no-daemon` → **`BUILD SUCCESSFUL`** (`lintVitalRelease` 0 errors).
   - `DayRolloverAndMigrationTest` (`6/6 PASSED`):
     - `11_59pm completion stays in yesterday History when Asia_Kolkata rolls to 00_00am`
     - `india midnight rollover updates Today while preserving manual History date`
     - `focus intervals split cleanly across local midnight and deduplicate overlapping devices`
     - `bedtime logged after midnight keeps preceding evening nightKey`
     - `legacy reconciliation prefers real user progress over v39 prototype seed and marks missing voice`
     - `sqlite v1 to v2 migration adds focus_presets and quick_captures without losing v1 tasks` (plus `v2 → v3` `feedCoverFeatureFlagEnabled = 0` check)
   - `PersonalDashboardFlowsTest` (`6/6 PASSED`):
     - `complete Study 25m flow - double tap guard, resource and resume note, and app restart recovery`
     - `offline flow 1 - Work session for Edit a reel with mid-session Quick Capture keeps timer running`
     - `offline flow 2 - log 3 gym sets directly without timer and verify History and Weekly Review`
     - `offline flow 3 - custom preset with feedRemindersEnabled false NEVER shows feed pill or cover`
     - `feed classifier keeps DMs, search, calls, and YouTube lessons open while catching Reels and Shorts`
     - `feed budget shares 2m across Reels and Shorts, supports Take a break, 1x extension, and Wind-down label`
2. **Windows `.NET 8` xUnit Tests (`4 / 4 PASSED`)**:
   - Command: `dotnet test GuardianPanic.Tests\GuardianPanic.Tests.csproj -c Debug` → **`Passed: 4, Failed: 0`**.

### Built APK Artifacts (Debug APK vs Signed Upgrade APK)
1. **Signed Upgrade APK (Matches Installed `v39.0` Certificate — Ready for In-Place Upgrade)**:
   - Path: `C:\Users\Lenovo\Desktop\AllianceShield-v40.0.apk` (also in `android-app\build\outputs\apk\release\android-app-release.apk`, `16,017,720` bytes).
   - Verified via `apksigner verify -v --print-certs`:
     - `Verifies` (`v2: true`, `v3: true`)
     - `SHA-256`: `258da8cd2ee542976b2ea3039721d3c5109dddb2f5c1e5402551959dec2be106` (**identical** to installed `v39.0` APK).
2. **Debug APK (Unsigned Release Credentials Not Needed; Separate Debug Signature — Do NOT Install Over `v39.0` Without Backing Up First)**:
   - Path: `C:\Users\Lenovo\Desktop\AllianceShield-v40.0-debug.apk` (also in `android-app\build\outputs\apk\debug\android-app-debug.apk`, `22,102,149` bytes).

---

## 5. What Still Needs Your Physical Phone or Supabase Account

1. **Physical Phone Upgrade & Live Reels/Shorts Selector Check**:
   - Install `C:\Users\Lenovo\Desktop\AllianceShield-v40.0.apk` directly over your installed `v39.0` app on your phone (same package `com.alliance.shieldpet` and same SHA-256 signing certificate, so Android upgrades in place without uninstalling).
   - Verify your real prior Becoming routines/completions appear in `Today` / `History` (and check `History → Journal & Archive → Open Legacy Becoming Archive`).
   - Turn ON `Settings → Enable full-screen Feed Cover at 0:00 (Feature flag)` on your phone and test live Instagram (Reels vs DMs/Search) and YouTube (Shorts vs normal lecture video) against your installed app versions.
2. **Supabase Test & Production Project Connection**:
   - Supply your designated Supabase test/prod project URL + publishable anon key (`GUARDIAN_SUPABASE_URL` / `GUARDIAN_SUPABASE_ANON_KEY`) and run `supabase db push` to apply `supabase/migrations/20261206000001_personal_dashboard_sync.sql`, then execute `supabase/tests/rls_and_cursor_verification.sql` and test live phone ↔ Windows pairing.

---

## 6. Recommended Next Task to Pick Up This Morning
1. Install **`C:\Users\Lenovo\Desktop\AllianceShield-v40.0.apk`** (the **signed upgrade APK**) over `v39.0` on your phone, immediately tap **`Settings → Export data`** to save a JSON snapshot of your real migrated phone data, and run a quick 2-minute live test of **Instagram Reels vs DMs** and **YouTube Shorts vs a normal lecture** with the Feed Cover feature flag toggled ON.
