# Upgrade, Recovery, and Verification Checklist (`v39.0` → `v40.0`)

## 1. Signed Upgrade & Certificate Parity
- **Package Identity**: `com.alliance.shieldpet` (`versionCode: 39` → `40`, `versionName: "39.0"` → `"40.0"`).
- **Signing Certificate SHA-256**: `258da8cd2ee542976b2ea3039721d3c5109dddb2f5c1e5402551959dec2be106` (`CN=AllianceShield, OU=Guardian, O=Alliance, L=City, ST=State, C=US`).
- **Pre-Upgrade Backup Archive (Outside Repo)**: `%LOCALAPPDATA%\GuardianPanic\backups\v39-baseline-20261206\`.
- **Reproducible Build Commands**:
  - Test build without release credentials (CI-safe): `./gradlew testDebugUnitTest assembleDebug`
  - Signed upgrade build: `./gradlew testDebugUnitTest assembleRelease` (reads `GUARDIAN_KEYSTORE_*` env vars or `%LOCALAPPDATA%\GuardianPanic\signing.properties`).

## 2. Legacy History Recovery & Rollback Guide
1. **Automatic Read-Only Reconciliation on First Launch (`LegacyBecomingImporter`)**:
   - Reads `SharedPreferences("becoming_storage")` (`@becoming/journey/v1` and `@becoming/journey/v1/backup`) before any write.
   - Preserves every distinct raw JSON snapshot inside `recovery_snapshots` (`guardian_private.db`).
   - Detects `v39` `user-champion` zero-completion prototype seeds so real user history is never overwritten by seed defaults.
   - Marks missing migrated voice audio files (`isFileAvailable = false`) in `History → Journal & Archive`.
2. **Manual Port-Origin / File Recovery**:
   - Open `History → Journal & Archive → Open Legacy Becoming Archive` to inspect bundled Becoming in isolated read-only mode, or use `Settings → Export data / Import backup` with Android's system file picker (`becoming-personal-backup.json` or `@becoming/journey/v1` JSON).
3. **Rollback Without Data Loss**:
   - Native data lives in `guardian_planner.db` and `guardian_private.db`; legacy `SharedPreferences("becoming_storage")` is left untouched read-only during `v40.0` so neither store destroys the other.

## 3. Features Intentionally Disabled by Default & Why
- **Legacy Unauthenticated LAN / `ntfy.sh` Remote Control (`EnableLegacyRemoteControl = false` on Windows)**:
  - Disabled by default so unauthenticated callers on port `7788` cannot trigger locks or mutate settings. `MobileSyncServer` binds to `127.0.0.1` loopback by default.
- **Windows Live AI Blur (`EnableLiveSkinImageBlur = false` by default)**:
  - Released independently of Focus Sessions and Wind-down; `PersonalFocusEngine.IsWindowsBlurModelAvailable()` checks actual local `nudenet_320n.onnx` presence rather than assuming availability.
- **Supabase Cloud Sync (Opt-in Only)**:
  - Runs 100% offline locally until `SUPABASE_URL`, `SUPABASE_ANON_KEY`, and explicit one-time device pairing (`Settings → Pair a device`) are configured. Private reflections, voice files, keywords, and accessibility observations are excluded from the cloud schema.
- **Sleep Duration Tracking**:
  - Out of scope per product specification; `v40.0` records planned bedtime and explicit user-logged `Logged bedtime` (with morning correction).

## 4. Verification Matrix (Automated vs Physical Device Pilot)

| Check | Automated Verification Run Here | Physical Phone / Pilot Step Required |
| :--- | :--- | :--- |
| `Asia/Kolkata` midnight rollover & manual History date preservation | **PASSED** (`DayRolloverAndMigrationTest`) | Leave `Today` open across `00:00` IST & test overnight background resume |
| Offline Flow #1: `Work` session (`"Edit a reel"`) + mid-session `Quick Capture` + `History` & `Inbox` | **PASSED** (`PersonalDashboardFlowsTest` & `PersonalFocusEngineTests`) | Run once on owner's Android phone in Airplane Mode |
| Offline Flow #2: Log `3 gym sets` directly without starting a timer → `History` & `Weekly Review` | **PASSED** (`PersonalDashboardFlowsTest`) | Tap `Log sets` on `Today` and inspect `History` |
| Offline Flow #3: Custom preset with `feedRemindersEnabled = false` never shows feed pill/cover | **PASSED** (`PersonalDashboardFlowsTest`) | Open Reels/Shorts during custom no-feed preset on phone |
| Reels & Shorts structural classifier (DMs, Search, calls, YouTube lessons fail open) | **PASSED** (`PersonalDashboardFlowsTest`) | Validate against installed Instagram & YouTube app versions on Vivo phone |
| Signed `v39.0` → `v40.0` certificate & APK signature verification (`v1/v2/v3`) | **VERIFIED** via `apksigner verify --print-certs` | Install `AllianceShield.apk` (`v40.0`) over existing `v39.0` on owner's phone |
| Supabase migrations (`20261206000001_personal_dashboard_sync.sql`) | **AUTHORED & SYNTAX/GRANT CHECKED** | Apply to designated test & production Supabase projects via `supabase db push` |
