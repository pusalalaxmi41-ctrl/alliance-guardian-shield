# Alliance Guardian Shield & Becoming Habit Ecosystem

Cross-platform, offline-first **Anti-Relapse, `<2ms` Search/Browser Blackout Shield, and Daily Habit Mastery System** across **Windows Desktop (`.NET 8 WPF`)** and **Android Mobile (`Native Java APK v39.0`)**.

### Direct Android APK Download (GitHub Release `v39.0`)
- **1-Click Global APK Download:** [AllianceShield.apk (v39.0)](https://github.com/pusalalaxmi41-ctrl/alliance-guardian-shield/releases/download/v39.0/AllianceShield.apk)

---

## 1. Repository Structure

| Path | Description |
| :--- | :--- |
| `GuardianPanic/` | **Windows Laptop App (C# / .NET 8 WPF)**: Background daemon (`--background`), Win32 low-level keyboard hook (`WH_KEYBOARD_LL`), active browser window/tab scanner (`EnumWindows`), Edge/Chrome/Brave/Firefox Incognito & Guest disabler, 3-layer self-healing startup + 1-minute Task Scheduler watchdog, multi-monitor blackout lock with box breathing & webcam affirmation mirror, LAN sync server (`:7788`), and optional YOLOv8 ONNX (`NudeNet 320n`) screen blur guard. |
| `android-src/` | **Android Mobile App (`com.alliance.shieldpet` v39.0)**: Dual-tab `MainActivity.java` (`🌱 Becoming` 100% offline habit tracker via deterministic loopback `127.0.0.1:28931` + native `SharedPreferences` backup, and `🛡 Shield Blocker` dashboard with large mobile touch buttons), `GuardianAccessibilityService.java` (`<2ms` zero-IPC fast-path search & click blocker + `180ms` throttled `getWindows()` tree scanner + RAM-prebuilt strict `TYPE_ACCESSIBILITY_OVERLAY` blackout lock), and `GuardianMonitorService.java` (foreground lock enforcer + 2-way LAN/Cloud sync). |
| `GuardianExtension/` & `GuardianBlurExtension/` | Companion Chromium browser extension manifests and content scripts. |
| `build_apk.ps1` | Standalone Windows PowerShell Android build pipeline (`aapt2` -> `javac` -> `d8` -> `zipalign` -> `apksigner` v2+v3). |

---

## 2. Core Technical Highlights

1. **Zero-Lag `<2ms` Search & App Blocking (Offline-First)**:
   - Detects restricted adult and soft-trigger searches across Chrome, Edge, Brave, Firefox, Pinterest, YouTube, and Google Search using word-boundary matching with hyphen/space normalization.
   - On Windows, `Ctrl+V` clipboard pastes are ignored so copying/pasting normal prompts, code, or articles never causes false-positive locks.
   - On Android (`v38.0+`), all phone-side tap-to-unlock shortcuts (`3x`/`5x` tap) are removed—once locked, the phone stays strictly locked until `00:00` or until remotely unlocked from the Laptop Command Center.
2. **Becoming Habit Tracker (100% Offline Persistence)**:
   - Bundled inside `android-src/assets/becoming/` and served locally on `127.0.0.1:28931` with a `JavascriptInterface` (`AndroidStorage`) mirroring state into `SharedPreferences("becoming_storage")` so streaks, habits, and check-ins persist permanently across days and reboots.
3. **2-Way LAN + Cloud Sync Protocol**:
   - Compact idempotent sync line over `http://<laptop-ip>:7788/api/phone-sync` and `ntfy.sh`:
     `SYNC|UNLOCK=<token>|PAUSE=<0|1>|BLUR=<0|1>|FIRST=15|SECOND=30|LOCK_TOK=<token>|LOCK_MINS=15|KWS=<csv_keywords>`
   - Merges custom keywords via non-destructive `LinkedHashSet` union on both devices.
