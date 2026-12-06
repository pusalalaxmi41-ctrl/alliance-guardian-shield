# Step 0 — Baseline, Stale-Today Reproduction, and Signing Inventory

- **Baseline Commit**: `e7c5babdc374b8532fce5cf4b06f171e895a50a0` (`main`, `v39.0`)
- **Feature Branch**: `feat/v40-android-first`
- **Installed Package Identity**: `com.alliance.shieldpet`
- **Protected Baseline Archive (Outside Repository)**: `%LOCALAPPDATA%\GuardianPanic\backups\v39-baseline-20261206\`
  - `AllianceShield-v39.0.apk` (`12,416,249` bytes, `versionCode=39`, `versionName="39.0"`)
  - `release.keystore` (copied out of legacy `android-build/` into protected local app-data storage)
  - `v39-signing-cert-fingerprint.txt`
  - `windows-config-backup.json`

## 1. Verified Release Signing Certificate (`v39.0`)
Verified via `apksigner verify --print-certs`:
- **Signer DN**: `CN=AllianceShield, OU=Guardian, O=Alliance, L=City, ST=State, C=US`
- **SHA-256 Digest**: `258da8cd2ee542976b2ea3039721d3c5109dddb2f5c1e5402551959dec2be106`
- **SHA-1 Digest**: `1225ba33d505bc8c7d9a70e93f9211bbdd4a2d46`
- **Gradle Signing Contract**: `android-app/build.gradle.kts` reads signing credentials strictly from `GUARDIAN_KEYSTORE_*` environment variables or `%LOCALAPPDATA%\GuardianPanic\signing.properties` (outside git). CI test builds succeed without release credentials.

## 2. Original Becoming Expo Source Inventory
Located locally at `C:\projects\becoming` (`package.json`, `src/types/index.ts`, `src/services/repository.ts`, `src/services/domain.ts`, `src/features/progress/selectors.ts`, `BACKEND.md`):
- **Primary WebView/AsyncStorage Key**: `@becoming/journey/v1` (schema `version: 2`, migrated from `version: 1`).
- **Backup Key**: `@becoming/journey/v1/backup` (written prior to each serialized save in `LocalJourneyRepository`).
- **Native SharedPreferences Mirror (`v36–v39`)**: `SharedPreferences("becoming_storage")` key `@becoming/journey/v1` (note: `@becoming/journey/v1/backup` was *not* mirrored to native preferences in `v39`).
- **Entities Covered**: `user`, `habits` (with `schedules: [{ effectiveFrom, frequency }]`, `unit`, `target`, `fallbackTitle`, `fallbackMinutes`, `archivedAt`), `completions` (`habitId`, `date`, `completed`, `value`), `journal`, `goals`, `milestones`, `weeklyTargets`, `affirmations`, `moments`, `voiceReflections` (local URI or data URL), `growth` (`YYYY-MM -> highWaterPercent`), `settings`, `demo`.

## 3. Exact Reproduction & Root Causes of "Stale Today" & Store Divergence (`v39.0`)
Static + runtime reproduction across `MainActivity.java`, `android-src/assets/becoming/index.html`, and `C:\projects\becoming\src\store\AppProvider.tsx` established three compounding causes:
1. **Loopback Port Origin Drift (`28931` → `28932` → Ephemeral `0`)**:
   - `MainActivity.startLocalAssetServer()` bound `127.0.0.1:28931`, falling back to `28932` or `ServerSocket(0)` whenever the prior socket was still closing on activity recreation. Because `window.localStorage` is partitioned by `(scheme, host, port)`, switching ports opened an empty `localStorage` origin.
2. **UTC Date Slicing (`toISOString().slice(0, 10)`) & Prototype Seed Overwrite**:
   - Between `00:00` and `05:29` in `Asia/Kolkata` (`UTC+05:30`), `new Date().toISOString().slice(0, 10)` in `index.html` produced **yesterday's** calendar date (`YYYY-MM-DD`).
   - Additionally, `MainActivity.getJourney()` immediately persisted `getSeedJourneyJson()` (`user-champion`) into `SharedPreferences("becoming_storage")` whenever native preferences were empty, and if a fallback port initialized with seed data and subsequently invoked `saveJourney()`, it could overwrite prior progress unless reconciled before write.
3. **Suspended WebView Timers & Missing `visibilitychange` on Android Resume**:
   - `AppProvider.tsx` relied on `setInterval(() => setDay(dateKey()), 30_000)` and `NativeAppState.addEventListener("change", ...)`. When the WebView was hidden behind `TAB_BLOCKER` or the phone slept across midnight, Chromium throttled `setInterval`, and `MainActivity.onResume()` refreshed only native views without resuming WebView timers or dispatching `visibilitychange`, leaving `Today` stuck on yesterday's date key upon morning unlock.

## 4. Resolution in `v40.0`
- **Native Observable Day Engine (`DayCalendarEngine`)**: Computes `dayKey` from an injected `Clock` and configurable IANA `ZoneId` (default `Asia/Kolkata`), refreshing immediately on launch, `ON_RESUME`, exact next local midnight alarm/coroutine delay, and `ACTION_DATE_CHANGED` / `ACTION_TIME_CHANGED` / `ACTION_TIMEZONE_CHANGED` broadcasts, while preserving any manually selected `History` date.
- **Read-Only Legacy Recovery Before Any Write (`LegacyBecomingImporter`)**:
  - Snapshots `SharedPreferences("becoming_storage")` (`@becoming/journey/v1` and `@becoming/journey/v1/backup`) and probes legacy WebView origins (`28931`, `28932`) read-only before seeding or mutating Room.
  - Classifies `user-champion` zero-completion records as prototype seed (`isPrototypeSeed = true`) so real user history always wins.
  - Preserves conflicting snapshots in `recovery_snapshots` and marks missing voice reflection files (`isFileAvailable = false`) for explicit UI status.
