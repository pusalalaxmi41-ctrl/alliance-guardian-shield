# Alliance Guardian Shield and Becoming | AntiGravity engineering handoff

**18 December 2026 · Android first · Personal use · Offline by default**

Start from [PR #2](https://github.com/pusalalaxmi41-ctrl/alliance-guardian-shield/pull/2), branch `feat/android-shield-rules`. The tested app source is [ca17ee8](https://github.com/pusalalaxmi41-ctrl/alliance-guardian-shield/commit/ca17ee87dfacaef06e97a0cafbb06136bfb63d3d). This handoff follows that build. PR #2 targets the v40 planner in [PR #1](https://github.com/pusalalaxmi41-ctrl/alliance-guardian-shield/pull/1). Both were drafts at handoff. The released v39 code on `main` lacks these changes.

## Release blocked · Owner reports that none of the features work on the phone

**AntiGravity, take over the investigation and continuation of this project.** The owner tried the phone app, reports that none of the features work and wants to remove it. Respect that choice. The owner does not need to keep the preview installed for this work. Do not reinstall it, erase local progress, disable safeguards, enroll the phone in device management or change phone settings on their behalf. If the preview is gone, use a clean test device or emulator and record which observations still need the owner's phone.

The symptom is reported. The root cause is unknown. The exact installed package, phone model, Android build, service state and individual failure points have not been confirmed. The earlier green build and unit tests did not establish that any live phone flow worked. Treat every Android feature in the inventory as unverified on hardware. Do not publish or recommend this build as a working upgrade.

### First work session · reproduce the failure before adding features

1. Establish which build was tested if evidence is available. Distinguish `com.alliance.shieldpet.preview` from `com.alliance.shieldpet`, older v39 and the earlier v40 planner. Verify launcher, package, version, signing identity and the exact source revision. Check whether a pre-existing service from the other package could explain a mismatch. Do not assume user error.
2. Split the diagnosis into app startup, local planner storage, timer state, Accessibility service connection, window detection, overlay display, bedtime alarm delivery and optional network state. Test a clean profile and a returning profile. Compare opening Today, saving a habit, relaunching and starting an ordinary timer against the protection features. These local controls should work offline.
3. Check the service's actual connection and disconnect callbacks against what the UI reports. On an authorized test device, first try a five-minute Panic against one explicitly selected social app with Focus idle. Trace a single action through saved deadline, app identification, policy decision, overlay attach result, visible cover and release. Document the first step that diverges. Inspect swallowed exceptions and stale state. Do not log screen text, URLs, messages, keywords, tokens or private records.
4. Test each path independently. If whole-app Panic works, isolate feed classification, the countdown, cover settings and Chrome address visibility. If timers work but reminders fail, isolate notification permission, channel, schedule registration, receiver and clock. Inspect crash and lifecycle evidence. Never mark a saved preference as proof that a restriction took effect.
5. Make the smallest reproducible fix, add regression coverage and rerun the same device cases. Then prove a complete everyday flow with Focus idle. Open Reels, switch to messages, return to the feed, reach the limit and leave. Verify a bedtime boundary while the app is already open. Also verify owner recovery and accurate failure states.
6. Your first deliverable is a failure matrix with feature, environment, steps, expected outcome, observed outcome, first failing component, evidence, fix commit and retest result. Use **reported**, **reproduced**, **fixed and retested** or **untested** per case. Return a candidate build only with an honest list of supported and unresolved paths. Prioritize this investigation over cloud rollout, AI and further design work.

AntiGravity owns implementation, device integration, storage, tests, sync and release engineering. Codex owns visual design. Keep the current navigation and working controls. For new screens, hand Codex the actual models, status values, actions and failure states. Use the same Focus engine for Work, Fitness, Personal, Study, Wind-down and custom activities.

### Get the right source

On the laptop, check for uncommitted or unpushed changes first. Record the current branch and compare local work with the remote. A separate worktree keeps the existing checkout intact. From the existing repository in PowerShell, run the following using a fresh path and branch name if these already exist.

```powershell
git status --short --branch
git fetch origin feat/android-shield-rules
git worktree add -b feat/shield-device-validation ../shield-device-validation FETCH_HEAD
Set-Location ../shield-device-validation
git merge-base --is-ancestor ca17ee87dfacaef06e97a0cafbb06136bfb63d3d HEAD
if ($LASTEXITCODE -ne 0) { throw "Check the PR #2 base before changing code." }
git log -1 --oneline
```

For a new checkout, clone https://github.com/pusalalaxmi41-ctrl/alliance-guardian-shield.git with `--branch feat/android-shield-rules` and create the work branch. If the drafts merge later, choose the descendant that contains the tested features. Inspect local changes before reconciling them. Keep keys, signing files, personal backups, diagnostic captures and APKs out of Git.

### Build and evidence

Use JDK 17, Android SDK 34, Build Tools 34.0.0, the Gradle 8.7 wrapper and .NET 8 for Windows. Build Android from the repo root. The active module is `android-app`. The legacy `android-src` tree supplies assets and migration context. The old APK script targets different sources.

```powershell
.\gradlew.bat :android-app:testDebugUnitTest :android-app:assembleDebug
dotnet test .\GuardianPanic.Tests\GuardianPanic.Tests.csproj -c Debug
```

The normal Android build uses `com.alliance.shieldpet`. Keep it off the owner's phone until the upgrade checks below pass. To reproduce the **separate preview**, save this snippet as `preview.init.gradle` one folder above the checkout. Beside it, create `preview-res/values/strings.xml` using the XML below. The override affects debug builds only.

```groovy
beforeProject { p ->
    p.pluginManager.withPlugin('com.android.application') {
        p.androidComponents.finalizeDsl { dsl ->
            dsl.buildTypes.getByName("debug").applicationIdSuffix = ".preview"
            dsl.buildTypes.getByName("debug").versionNameSuffix = "-preview"
            dsl.sourceSets.getByName("debug").res.srcDir(new File(p.rootDir.parentFile, "preview-res"))
        }
    }
}
```

```xml
<resources>
    <string name="app_name">Shield Preview</string>
    <string name="acc_label">Shield Preview</string>
</resources>
```

With the two preview inputs one folder above the checkout and Supabase settings unset, run the following.

```powershell
.\gradlew.bat -I ..\preview.init.gradle :android-app:assembleDebug :android-app:testDebugUnitTest
$apk = "android-app\build\outputs\apk\debug\android-app-debug.apk"
$tools = Join-Path $env:ANDROID_HOME "build-tools\34.0.0"
& "$tools\apksigner.bat" verify --verbose --print-certs $apk
& "$tools\aapt2.exe" dump badging $apk | Select-String "package:|application-label:|launchable-activity:"
Get-FileHash $apk -Algorithm SHA256
```

| Evidence at handoff | Result |
| --- | --- |
| Android debug preview | Build succeeded. Verified APK signature and manifest. `com.alliance.shieldpet.preview`, version `40.0-preview`, code 40, min SDK 24. Supabase build settings were empty. |
| Tests | 22 passed, zero failed or skipped. 10 Shield policy, 6 planner flows, 6 rollover and migration. See the XML under `android-app/build/test-results/testDebugUnitTest`. |
| Original preview fingerprint | `Shield-Preview.apk`, 22,269,633 bytes. SHA-256 `baf9142c29b404def2c2a837ab0b28ab3c294bc00343b644c36cd433a76a1825`. This identifies the original file only. A new local signing key or build can change the digest. |
| Still unverified | Physical Android behavior, signed in-place upgrade, Windows integration with the new rules, hosted Supabase and AI. Earlier Windows results in [the v40 notes](../MORNING_HANDOFF.md) predate this work. |

A newly generated debug key may differ from the preview's key. A signature mismatch is a reason to stop that install and check the package and certificate. Preserve the original app and its data.

## Code inventory · verify each path on a real phone

Android paths below start at [the Kotlin package](../android-app/src/main/java/com/alliance/shieldpet/).

| Area | Start here | Intended behavior in this revision |
| --- | --- | --- |
| Shield and planner | `ui/ShieldScreen.kt`, `ui/PlannerScreens.kt`, `ui/PlannerViewModel.kt`, `MainActivity.kt` | Shield opens first. Today, Focus, History, Settings, Quick Capture, inbox, routines, reflections and breathing reset remain available. |
| Panic | `domain/ShieldPolicy.kt`, `platform/ShieldStore.kt`, `PanicTileService.kt` | 5, 15 or 30 minutes for selected apps, default 15. Today, Focus and an optional Quick Settings tile use the saved duration. Duplicate triggers leave an active deadline unchanged. |
| Protect Panic | Same policy and store plus the Shield screen | Opt-in during manual and automatic Panic. Pause rule edits, backup import and in-app data deletion. Early exit requires 30 elapsed seconds and confirmation. A previous request expires with its incident. Android uninstall policy is read-only. |
| Whole apps and content | `GuardianAccessibilityService.kt`, `DestinationRules` in `domain/ShieldPolicy.kt` | Select Instagram, YouTube, Facebook, Snapchat, Pinterest or X for Panic and bedtime or always pause an app. Optional Chrome checks use a visible unfocused address, domains, word-boundary phrases and supported Google search URLs. A content match can cover the page or also trigger Panic. |
| Feed controls | `domain/FeedSurfaceClassifier.kt`, `domain/FeedBudgetEngine.kt`, `EverydayVisit`, `platform/FeedOverlayController.kt` | Everyday is independent of Focus. Verified Reels and Shorts share two foreground minutes. One optional two-minute extension, then a new visit after 15 continuous minutes away. Cover is optional. Focus has its own budget. |
| Night schedule | `platform/BedtimeReminder.kt`, `platform/SystemClockAndBootReceiver.kt`, `platform/AppRuntimeGraph.kt` | Select start weekdays, times and apps. Optional reminder targets 15 minutes before bedtime. Android can delay it. Schedule checks run independently. Skip or restore tonight. Actual bedtime is logged separately. |
| Daily data | `domain/DayCalendarEngine.kt`, `domain/SessionCoordinator.kt`, `data/local/PlannerRepository.kt`, `data/migration/LegacyBecomingParser.kt` | Local day rollover, separate history dates, recovery snapshots, continuous intervals and session checkpointing. Preserve the original archive. |

**Owner control.** The owner asked for resistance to impulsive removal. Explain exactly what Protect Panic covers. Android Accessibility does not grant an ordinary app uninstall control. Keep Settings, calls, alarms, emergency access, permission withdrawal and owner recovery available. Never cover system management screens, obstruct removal or restore permissions after withdrawal. Device policy status can be unknown. Keep the [Android policy API](https://developer.android.com/reference/android/app/admin/DevicePolicyManager#isUninstallBlocked(android.content.ComponentName,%20java.lang.String)) read-only here.

## A · Validate and harden the Android Shield

Record device model, Android version, app versions, package ID, source commit and the actual outcome of each case. Use harmless test data. If no physical device is available, run the independent tests below, record the device cases as pending and proceed with local engineering.

1. With no network or Focus session, enable Accessibility for the preview and select Everyday. Check the top countdown only on verified feeds. Spend 70 seconds in Reels, open a DM, then switch to Shorts. Expect about 50 seconds remaining. DMs, ordinary videos, search, input fields, calls, screen off and ambiguous windows should consume no feed time. A separately chosen whole-app rule intentionally covers that app's messages too.
2. At zero, test the reminder alone and the optional cover. Verify Leave feed, return to the current task, Take a break, one extension and incorrect-match dismissal. No stuck overlay. Return resumes once. A manual break stays paused. Restart with an extension already used. Test the 15-minute absence boundary.
3. Start a five-minute Panic from each entry point. Verify unrelated apps, normal expiry, a restart during the timer and repeated taps. With Protect Panic on, try deleting data, importing a backup, changing a rule and ending early. Cancel the wait and repeat. Check no automatic exit at 30 seconds. Try an expired request against a new timer.
4. Test Chrome with `example.org` and a harmless phrase such as `red apple`. Verify subdomains, unrelated hosts, plurals, focused editing, removal, hidden addresses, safe preview and Auto Panic. Avoid counting a refresh as a new incident. Mark unsupported browsers and hidden searches as unavailable. Do not infer full page coverage.
5. Check the local decision order. Essential access and owner recovery come first. End feed accounting before navigation. Apply each independent app, content, Panic and bedtime rule to the correct target. Ending one timer must leave other applicable restrictions intact.
6. Measure battery use, missed surfaces, false positives and response times on real hardware. Fix any repeated scans, duplicate events or stale overlays. Keep scope limited to supported surfaces. Only offer a three-video limit after distinct transitions are reliably measurable. Keep time-based limits as the default.

Later refinements include per-rule exceptions, editable allowances, optional limits by mode and a reminder-only content response. If reintroducing 15/30-minute escalation within 12 hours, make it opt-in and count only distinct confirmed incidents. Support corrections. Repeated events and false matches must never increase the duration.

## B · Verify bedtime, daily tracking and upgrades

- Start with a short test window while a selected feed is already visible. Verify start, release, overlap with Panic, an exempt app, notifications denied, skipped night, schedule edits, reboot and battery saver. Test an overnight Friday window with Saturday disabled. It belongs to Friday. Verify one reminder at most per occurrence and cancellation of obsolete reminders.
- Verify 22:30–07:00 in Asia/Kolkata as an editable example, with the reminder around 22:15. Log bedtime after midnight and check the previous evening. Track time in each activity separately. Keep scheduled windows, self-reported bedtime and measured sleep distinct.
- Log habits and tasks at 23:59. Reopen at 00:01, then repeat with the app kept open overnight. Today should be fresh, yesterday intact, a manually selected History date unchanged, and a cross-midnight session split once. Test changes of zone, process death, repeated migration and offline Quick Capture during a Work session.
- Before upgrading, inspect [the migration notes](STEP0_BASELINE_AND_MIGRATION.md) and [the device checklist](UPGRADE_AND_DEVICE_CHECKLIST.md). Verify a restorable backup, original package, exact signing certificate and version compatibility. Rehearse on test data first. Preview runs in a separate sandbox and cannot demonstrate v39 data migration. Validate legacy and native record counts, voice references, history and recovery snapshots. Keep the signing key outside the repository.

**Milestones A and B pass** when there is a real-device report covering the above and repeatable automated checks for fixed defects. An unconnected device leaves physical validation pending.

## C · Connect Android, Supabase and Windows

Start with [the Android sync client](../android-app/src/main/java/com/alliance/shieldpet/data/sync/SupabaseSyncClient.kt), its [worker](../android-app/src/main/java/com/alliance/shieldpet/data/sync/OutboxSyncWorker.kt), [the migration](../supabase/migrations/20261206000001_personal_dashboard_sync.sql), [SQL checks](../supabase/tests/rls_and_cursor_verification.sql) and [the WPF focus model](../GuardianPanic/PersonalFocusEngine.cs). Run development migrations on an isolated test project. Keep local operation independent of sign-in.

### Sequence of work

1. **Correct misleading success states first.** The offline pairing rehearsal can write a paired name and synthetic ID. Separate simulation from verified pairing, including recovery for saved rehearsal state. The pull code currently advances a preferences cursor after counting rows. It must persist changes before reporting success. Revocation currently swallows RPC errors. Disconnect locally immediately, track pending remote revocation and retry with owner authorization.
2. **Scope database changes.** Review the migration's schema-wide revoke on all public tables before applying it anywhere. Scope privileges to this app's objects. Check migration history first and preserve unrelated grants. Verify row-level security and function permissions for every exposed table and operation. Keep device secrets and challenges private. Keep service credentials out of Android, Windows, extensions, logs and Git.
3. **Authenticate the owner.** Implement sign-in, token renewal, sign-out and explicit device registration. Require the authenticated owner and a current device binding for shared operations. Keep data, cursor and retry queues separate by account. Use platform-protected storage. Show a local-only state without a configured backend.
4. **Finish two-device pairing.** The migration defines `device_revoke` and `sync_pull`. Implement the missing `pair_begin`, `pair_confirm` and `sync_push` against a versioned contract. Require a different device to redeem a short-lived single-use challenge, enforce expiry and retry limits, then confirm both sides. Deliver each device its own credential and support revocation. Report applied status only after acknowledgement.
5. **Add durable shared records.** Introduce owner-scoped rules, schedules, device-specific mappings, revisions, deletion markers, and expiring Panic events with IDs, origin, targets, start and end instants, acknowledgements and owner-ended markers. Keep private keywords local by default. Sync only explicitly approved categories, including keyword removals. Avoid resurrecting deleted keywords by union.
6. **Repair push and pull.** Use the existing operation UUID, expected revision and owner cursor. Commit data, receipt and ordered change together on the server. Distinguish applied, duplicate, conflict and rejected results. Apply each incoming page, deletions, local conflict records and cursor in one Room transaction. Persist the cursor in that same database. Handle retry, pagination, interrupted writes and stale clients. Explicitly resync clients whose old cursor may have skipped records. Preserve unsent local changes before rebuilding state.
7. **Connect Windows.** Wire the device client to `GuardianPanic/App.xaml.cs`, `MainWindow.xaml.cs`, `AppConfig.cs` and `PersonalFocusEngine.cs`. Use a user-enabled extension for supported browser destinations. Review `GuardianExtension/` and `GuardianBlurExtension/` separately. Report each browser's true coverage. Keep legacy unauthenticated LAN and relay controls disabled. Keep the optional Windows blur setting local unless sharing is explicitly enabled.
8. **Reconcile offline actions.** Store the last applied rule revision locally. Deliver a shared Panic only for the remaining time. Replays after expiry or local exit must do nothing. Make ending local versus shared protection explicit. If remote pause or end is added, scope it to the owner's approved devices, target event and expiry. Focus auto-join is optional. Use a common session ID, preserve manual pauses and merge overlapping focus intervals once. Feed allowances stay per device initially.

### Contract tests to deliver

| Scenario | Required evidence |
| --- | --- |
| Two owners, three devices | Cross-owner reads and writes fail. Expired, repeated and same-device pairing attempts fail. A revoked device loses access. |
| Add, change and remove a harmless domain | Phone and a supported Windows browser apply identical revisions. Both show actual acknowledgements. Removing a rule survives a stale device reconnecting. |
| Panic from either device | A late device sees only remaining time. No replay after expiry or owner exit. Local protection works while offline. |
| Duplicate push, concurrent edits, multi-page pull and interruption before commit | One durable result per operation, no skipped records, explicit conflict handling and a safe retry. |
| Offline revocation or missing endpoint | Local disconnect works. Remote status remains pending until confirmed. No false success. |

Provide Codex with device name, connection state, supported surfaces, pending count, last applied revision, last acknowledged time, expired status and recovery action. Keep “saved locally”, “waiting for laptop” and “applied on laptop” distinct.

## D · Make progress measurable, then add optional AI

1. **Record minimal local events.** Use one event ID per incident, device ID, category, optional rule ID, start and end instants, measured duration, action, outcome and corrections. Separate manual Panic from Auto Panic. Count an actual task return only when confirmed. Deduplicate repeated events, support clearing history and exclude corrected false matches.
2. **Calculate charts locally.** Provide hourly feed minutes, daily and weekly trends, reminder responses, completed tasks, routine consistency, focused minutes by preset and planned versus logged bedtime. Keep missing observations distinguishable from zero. Use the saved time zone, split across midnight and avoid double-counting overlapping sessions. Record daily habit quantities in each routine's own unit.
3. **Keep daily use broad.** Preserve capture without leaving a task, a small optional minimum for busy days, a weekly review of deferred tasks and one adjustment for next week. Use the same timer for creative work, errands, business, fitness, personal routines and study. Avoid shame-based scores.
4. **Add a server-side, opt-in assistant.** Keep the provider key on the server. Send approved aggregates or a deliberately entered phrase only. Never send private journal entries, voice recordings, clipboard contents, credentials, screenshots, message text, raw browser addresses or search history. Keep API calls out of the protection path. Enforce a spending limit, rate limits, timeouts and a local fallback.
5. **Return drafts for owner approval.** Support questions about scrolling patterns and suggestions for reminders or phrase variations. A proposed change includes scope, time zone, days, targets, duration and reason. Preview its effect on a harmless example. Apply only after approval, then show the real save or scheduling result. Test refusal, invalid drafts, disabled AI and loss of connectivity.

## Delivery and release record

Work in small reviewable commits on the continuation branch. Keep the draft chain intact. Return each milestone with the following evidence.

- Commit and branch, modified components, exact build commands, test counts, package identity and artifact checksum.
- Device and browser versions, observed behavior and remaining unsupported cases. Mark every unrun check as pending. Exclude personal content from examples and logs.
- Migration order, restore procedure, test-project results and rollback rehearsal before any production database change.
- Any local-only changes that need reconciliation, release signing status, deployment status and the next concrete action.

If the phone, Windows machine, signing identity, Supabase project or AI key is unavailable, continue every independent engineering and test task. Preserve the release installation, existing progress and backups. Keep a clean distinction between a verified preview, a tested upgrade and a production deployment.
