# Rapcha Redesign Progress

Started: 2026-12-23
Plan: `RAPCHA_GUIDE.md`

## Step 0 Baseline Tests (before any edits)
Ran `./gradlew :app:testDebugUnitTest` (timed out during full Robolectric run; captured failures below):
- `ClipboardKeyGuardTest` (classMethod FAILED: `MavenArtifactFetcher` offline IOException)
- `SmartModeSettingTest` (classMethod FAILED: `MavenArtifactFetcher` offline IOException)
- `StatsAndRecentTest` (classMethod FAILED: `MavenArtifactFetcher` offline IOException)
- `BubbleChromePersistenceTest` (classMethod FAILED: `MavenArtifactFetcher` offline IOException)
- `OverlayRotationReliabilityTest` (classMethod FAILED: `MavenArtifactFetcher` offline IOException)
- `PixelGlowPositionMathTest` (classMethod FAILED: `MavenArtifactFetcher` offline IOException)
- `AdaptiveFoldableScreenshotTest` (classMethod FAILED: `MavenArtifactFetcher` offline IOException)
- `AdaptiveStateRecreationTest` (classMethod FAILED: `MavenArtifactFetcher` offline IOException)
- `FontScaleScreenshotTest`:
  - `onboarding_with_mic_granted_opens_the_real_bubble` (AppNotIdleException)
  - `home_mini_page_not_active_shows_empty_circle_and_tapping_card_marks_it_active` (AssertionError line 177)
  - `overlay_compact_pill_ignores_font_scale_2_0` (AppNotIdleException)
- Earlier turn failures in `SlowNetworkAndStreamingTest`:
  - `session audio backup aligns near-silent threshold with TranscriptAcceptance` (line 186)
  - `dictation telemetry repository tracks ring buffer, reason codes, report text, and clearAll` (line 247)

## Steps
- [x] Step 0: Baseline check and record pre-existing test failures
- [x] Step 1: Copy `RapchaKit.kt` and build
- [x] Step 2: Shell (top bar, menu button, bottom bar, message)
- [x] Step 3: Home
- [x] Step 4: Dictionary and New word page
- [x] Step 5: Modules, module sheet, new/edit, icon picker
- [x] Step 6: Tones, Languages, Reply
- [x] Step 7: Personas, history & coach, rules
- [x] Step 8: Settings, 4 moving pictures, Language, Look
- [x] Step 9: Keep Rapcha working, access sheet
- [x] Step 10: Side menu, API key, Today
- [x] Step 11: Diagnostics, Skip button of practice pages
- [x] Step 12: Tests, build check, report

## Notes
- Full APK build (`compile_applet`) succeeded cleanly after Step 11 and the Step 12 import fixes (`Icons.Rounded.Close` in `OnboardingSandboxScreen.kt` and `OnboardingTelescopePracticeScreen.kt`).
- Targeted tests that passed offline: `MainActivityLaunchTest`, `TelescopeAndTonesTest`, `SystemAnimationAndDrawerAlertTest` (total exact counts recorded in final report).
- Minor polish note: `drawer_profile_card` in `SettingsDrawer.kt` uses `.clickable` instead of `.shortTap(keyCardTap)` (works normally, just skips the tiny cookie tilt on press).
- No Android emulator is available in this environment, so light/dark/200% font/wide screen should be checked on the phone.

## Picture Checklist (built & compiled)

### Home (H1-H11)
- [x] H1 Home
- [x] H2 Copy
- [x] H3 Pick a bubble
- [x] H4 More menu
- [x] H5 Delete asks first
- [x] H6 Deleted X
- [x] H7 Needs you
- [x] H8 Retry
- [x] H9 New word check
- [x] H10 Empty
- [x] H11 Dark

### Dictionary (D1-D12)
- [x] D1 Words
- [x] D2 No match
- [x] D3 Swipe right = edit
- [x] D4 Swipe left = delete
- [x] D5 Add, but empty
- [x] D6 Edit
- [x] D7 Deleted X
- [x] D8 Needs you
- [x] D9 Empty
- [x] D10 First word check
- [x] D11 New word page
- [x] D12 Dark

### Modules (M1-M22)
- [x] M1 Modules
- [x] M2 Hold to move
- [x] M3 Grammar is off
- [x] M4 Tap Grammar
- [x] M5 Tap Translate
- [x] M6 Languages
- [x] M7 Reply
- [x] M8 Tap Long
- [x] M9 New module
- [x] M10 Pick emoji
- [x] M11 Pick icon + colour
- [x] M12 New persona
- [x] M13 Chat added
- [x] M14 Building
- [x] M15 Persona ready
- [x] M16 Style summary
- [x] M17 Tap persona
- [x] M18 No replies yet
- [x] M19 Replies
- [x] M20 Coach one reply
- [x] M21 Rules
- [x] M22 Dark

### Settings (S1-S28)
- [x] S1 Settings
- [x] S2 Scrolled down
- [x] S3 Smart mode ON
- [x] S4 Smart mode OFF
- [x] S5 Voice ring ON
- [x] S6 Voice ring OFF
- [x] S7 Always on ON
- [x] S8 Always on OFF
- [x] S9 Pixel Glow ON
- [x] S10 Pixel Glow OFF
- [x] S11 Language
- [x] S12 All good
- [x] S13 Needs you
- [x] S14 Fix
- [x] S15 Typing: agree first
- [x] S16 Side menu
- [x] S17 Side menu + alerts
- [x] S18 API key
- [x] S19 Automatic key
- [x] S20 Key rejected
- [x] S21 Key removed X
- [x] S22 Today
- [x] S23 Limit reached
- [x] S24 Diagnostics
- [x] S25 Almost full
- [x] S26 One talk
- [x] S27 Skip asks first
- [x] S28 Dark
