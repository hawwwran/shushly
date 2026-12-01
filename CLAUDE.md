# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this is

Shushly is a single-module Android app (Kotlin, Jetpack Compose) that runs an **app-owned smart quiet mode**: it silences ordinary notifications through a user-authorised Do-Not-Disturb rule, then plays a **sound** to re-surface only the notifications an AI judges important. It posts no notification of its own (sound-only) and never edits the user's global DND.

Package `com.hawwwran.shushly` (debug installs as `.debug`). minSdk 31, targetSdk 35, compileSdk 36 — 36 only to satisfy current AndroidX; targetSdk stays 35 to match the test device's Android 15 runtime behaviour.

## Build, test, run

The Gradle daemon is pinned to JDK 21 in `gradle.properties` (the machine default JDK is unsupported by this AGP line), so `./gradlew` works without setting `JAVA_HOME`.

- Build debug APK: `./gradlew :app:assembleDebug` → `app/build/outputs/apk/debug/app-debug.apk`
- Build release APK: `./gradlew :app:assembleRelease` → `app/build/outputs/apk/release/app-release.apk`, signed with the release key when `keystore.jks` is in the repo root (`docs/signing.md`); without it the build writes an unsigned `app-release-unsigned.apk` instead
- All unit tests (pure JVM, no device): `./gradlew :app:testDebugUnitTest`
- One class or method: `./gradlew :app:testDebugUnitTest --tests "com.hawwwran.shushly.service.listener.NotificationPipelineTest"` (append `.methodName` for a single case)
- Install on the test device: `adb -s 10ACAF0ULK0027Y install -r app/build/outputs/apk/debug/app-debug.apk`

### On-device verification

DND, listener survival, and audio routing are **not** unit-tested; they are verified by hand over adb on a vivo V2145 (Android 15 / FunTouch, serial `10ACAF0ULK0027Y`). Hard-won notes:

- Confirm the quiet-mode state objectively: `adb shell dumpsys notification | grep mZenMode` (`ZEN_MODE_IMPORTANT_INTERRUPTIONS` = on, `ZEN_MODE_OFF` = off).
- Alarm volume is stream 4: `adb shell cmd audio set-volume 4 <n>` (alerts ride the alarm lane; keep it > 0).
- Get tap coordinates from `adb shell uiautomator dump` + the element's `bounds=`; screenshots are vertically scaled, so don't eyeball them. Capture with `adb shell screencap -p /sdcard/s.png && adb pull /sdcard/s.png`.
- logcat is flaky on FunTouch after a process restart; treat the in-app **Decision history** screen as the source of truth for what the pipeline decided.
- `adb cmd statusbar click-tile` is a no-op on this build; test the Quick Settings tile by tapping the real panel.

## Release

`.project-manager/release` (Project Manager runs it; the interface is in `~/git/project-manager/docs/project-folder.md`) bumps `versionCode` and `versionName`, runs the unit tests, builds and signs the APK on this computer, and publishes it as a GitHub release and to the F-Droid repo of the hwnhub channel (`~/git/hwnhub`, `publish-apk.sh`). Shushly has no updater of its own: phones update through an F-Droid client that has the channel. Its `hwnhub` action publishes an existing release's APK to the channel again.

- **Signing key.** `keystore.jks` in the repo root (gitignored, alias `shushly`), its password in `~/.gradle/gradle.properties` as the three `SHUSHLY_` lines; `docs/signing.md` has the identity, the backup and what to do on a new computer. `CERT_SHA256` in the release script is the certificate's fingerprint and changes only with the key. The package name has to be registered with that fingerprint in Google's Android developer verification.
- **Debug builds** are another app (`.debug`), signed with the computer's debug key, so they install beside a released Shushly and never replace it.
- **Listing.** `fastlane/metadata/android/en-US/` holds what the F-Droid client shows: `title.txt`, `summary.txt` (80 characters at most), `description.txt` (4000) and `images/icon.png`. The release script writes each build's notes to `changelogs/<versionCode>.txt`. The launcher icon is an adaptive icon (`res/mipmap-anydpi/ic_launcher.xml`) and fdroid cannot take one out of the APK, so `icon.png` is made by hand. Both come from `art/ic_launcher_source.png`: `icon.png` is the whole picture at 512x512, and the `ic_launcher_foreground.webp` layers are the picture centred on the bell and scaled so the bell's farthest point sits 27dp from the centre of the 108dp layer, with the margin filled by folding a 100px edge band of the 1254px source picture back and forth (narrower than the gap around the bell, so no second bell shows up in the margin). Render both again when the picture changes.

## Architecture

Two cooperating halves plus an AI layer.

**1. System-level quiet (DND).** `ZenRuleQuietModeController` owns one `AutomaticZenRule`, whose declared owner component is `ShushlyConditionProviderService`. Enabling activates Shushly's own rule and never edits the user's global DND. `SmartQuietModeManager` is the single entry point for toggling, so the Home toggle and the Quick Settings tile can't drift. Whether the rule is *active* is derived from the pure `desiredZenActive(master, activeWhenLocked, inUse)` and applied by `reconcile()` (Mutex-serialised; it never mutates the persisted master flag). Lock/unlock transitions are reconciled by a runtime `BroadcastReceiver` in `ShushlyApp` (SCREEN_ON/OFF/USER_PRESENT) and once at process start.

**2. Observe and re-alert.** `ShushlyNotificationListenerService` hands each posted notification to `NotificationPipeline.processExtracted`, an ordered chain of guards (most record a decision to history). The order is load-bearing:

1. static/persistent drop — ongoing or `!StatusBarNotification.isClearable()`; checked first and the only branch that records nothing
2. burst dedupe — collapse an exact-content repeat posted within ~1s (same app + title + body) to just the first; records nothing (`DedupeRateLimiter.isFirstInBurst`). Tiny window, so it's safe ahead of the bypass gates — a same-instant identical repeat is one event double-posted (e.g. WhatsApp)
3. learn the app (`SeenAppsRepository`, feeds the picker's "most used")
4. dead silent — total-silence override (`AppSettings.deadSilent`): if on, record `SKIPPED_DEAD_SILENT` and stop (no AI, no sound; every re-alert suppressed). Checked ahead of quiet-mode-off because it forces the zen rule active even when the master is off
5. quiet-mode-off, then active-when-locked-and-in-use
6. protected source (`ProtectedSourcePolicy`: telephony/clock/auth/wallet packages, CALL/ALARM categories, OTP shape)
7. always-alert apps (sound immediately, AI bypassed)
8. group-summary, eligibility, usable-text, then the dedupe guards: content-dedupe (drop an exact repeat of app + title + body seen within 60 min outright — no history, no AI; catches re-posts even under a new notification key, `DedupeRateLimiter.isFreshContent`) and the per-key 30s AI cooldown (`SKIPPED_DUPLICATE`, for same-key updates whose text changed). Content-dedupe sits *after* the bypass/eligibility gates so it can never swallow a guaranteed-sound notification or poison the window from a post seen while Quiet Mode was off.
9. classify via AI, then alert iff `decision == ALERT && confidence >= 0.80` (`NotificationPipeline.ALERT_THRESHOLD`)

An alert (AI or always-alert) calls `CriticalAlertSounder` and is gated by a global anti-storm backstop (`DedupeRateLimiter`). It is never a posted notification.

**3. AI (direct, bring-your-own-key).** `AiClassifier` is bound to `RoutingAiClassifier`, which per call selects `DirectAiClassifier` when a key is present **and** `aiConnection.isVerified` (then `OpenAiProvider` calls OpenAI directly with the user's key from `ApiKeyStore`, Keystore-backed); otherwise the deterministic `FakeAiClassifier` in debug, or it throws in release so the pipeline fails safe to sound (an eligible notification the AI can't classify sounds by default). There is **no relay/server** (it was removed; see `secret.plans/decisions.md` D12). `BuildConfig.USE_FAKE_CLASSIFIER` is true in debug, false in release.

### Invariants that explain non-obvious code

- **Alarm-lane.** The zen policy is `disallowAllSounds()` + `allowAlarms` + `allowMedia` (plus `allowCalls`/`allowRepeatCallers`): it silences notification and system sounds, but leaves the alarm lane open and never touches the user's media (music keeps playing under Quiet Mode). Shushly's own tone **and** haptic must be emitted on `USAGE_ALARM` (`CriticalAlertSounder`) or its own DND rule would silence them. Don't change the usage to NOTIFICATION or MEDIA.
- **Dead silent.** `AppSettings.deadSilent` is a total-silence override (theatre): `ZenRuleQuietModeController` applies a stricter policy — `disallowAllSounds()` + `allowMedia` only, so notifications, **calls and alarms** are all muted (only already-playing media survives), and `desiredZenActive` forces the rule active even with the master off. The closed alarm lane is intentional here because the pipeline suppresses every Shushly re-alert in this mode (it never tries to sound), so it doesn't conflict with the alarm-lane rule above.
- **Sound-only.** Shushly posts no notification for an alert; the source app's silenced notification already sits in the shade, and the sound is the cue to look.
- **Fail-safe to sound.** When the AI can't classify an eligible notification (no key, network, bad response — the classifier always throws on failure), the pipeline sounds by default rather than swallowing a possibly-important alert; still gated by the anti-storm backstop. Infrastructure failures (DB write, tone playback) are caught so they can't break the pipeline.
- **Privacy-minimal.** Decision history (Room) stores enums and metadata only, never raw notification title/body. (Temporary exception: in **debug builds only**, `DecisionHistoryEntity.debugTitle`/`debugBody` capture the raw text to diagnose dedupe hash mismatches; always null in release. Remove these columns once that's sorted.)

### DI and the system-service bridge

Hilt, with `@HiltAndroidApp` on `ShushlyApp` and `@AndroidEntryPoint` only on `MainActivity` + ViewModels. System-instantiated components (the listener, the QS tile, `HistoryPurgeWorker`, `ShushlyApp` itself) cannot use constructor injection; they reach singletons through `EntryPointAccessors` + `ServiceEntryPoint`. Repositories and services are interfaces bound to impls with `@Binds` in `di/AppModule` — this is what lets `NotificationPipeline` run in a plain-JVM test. Add a new pipeline collaborator as an interface so it can be faked.

### Layout

- `core/model` — data classes and enums (`Decision`, `DecisionReasonCode`, `ExtractedNotification`, `AppSettings`, …)
- `core/data` — repositories (interface + impl), the Room DB, the encrypted key store. Settings and seen-apps are DataStore; history is Room (30-day purge by `service/work/HistoryPurgeWorker` via WorkManager)
- `core/policy` — `ProtectedSourcePolicy`
- `service/{listener,ai,quietmode,alerting,tile,work}` — the runtime
- `feature/*` — a Compose screen + ViewModel per area (home, history, picker, settings, onboarding, about, aiconnection); the nav graph lives in `MainActivity`

## Testing approach

Pure-JVM only (`app/src/test`); no Robolectric or instrumented tests. `testOptions.unitTests.isReturnDefaultValues = true` lets the `android.jar` stubs (e.g. `android.util.Log`) no-op so pipeline logic runs without a device. The pipeline tests use recording fakes (`PipelineTestDoubles.kt`) for the I/O collaborators while keeping the pure ones (extractor, eligibility, dedupe) real.

## Conventions

- UI copy says **Shushly**, never "SiftPing" (the spec's internal codename).
- The authoritative spec is local-only, gitignored under `secret.plans/`: `siftping_implementation_plan.md` (full spec), `plans-progress.md` (running state — read first), `decisions.md` (decision log). Code comments cite its `§x.y` sections.
- Commits use identity `hawwwran` on branch `master`, with **no AI / co-author trailer**. `secret.plans/` is gitignored; never stage it.
