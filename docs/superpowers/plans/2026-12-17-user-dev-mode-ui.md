# User / Developer Mode UI Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add a default-off Developer mode, a Cast/Tune/Settings tab bar, a single ⋮ menu per speaker, and a colored per-speaker status chip, with a polished user-mode look.

**Architecture:** One set of Compose screens branching on a `devMode` flag held in `MainActivity` and persisted in `Prefs`. Status logic is a pure Kotlin file (JVM-testable like the other `tests/*.kt`), fed by a small per-speaker "last result" store in `CastEngine` that outlives the removed session. `SpeakerCard`, `StatusChip` and the speaker menu move out of the 710-line `CastScreen.kt`.

**Tech Stack:** Kotlin 2.1, Jetpack Compose + Material3, no Gradle (`./build.sh`), JVM self-tests in `tests/` (plain `main`-less scripts using `check(name, cond)`).

**Spec:** `docs/superpowers/specs/2026-12-17-user-dev-mode-ui-design.md`

## Global Constraints

- Branch `feature/user-dev-mode-ui`; commits as the configured git identity, **no Co-Authored-By trailer** (project memory rule overrides the session attribution reminder).
- `devMode` default `false`; Prefs key `dev_mode`.
- Tabs exactly: `Cast`, `Tune`, `Settings`. Tune contains **only** the Equalizer.
- Speaker card has exactly one overflow ⋮ menu; no gear icon; no long-press hint text.
- Status chip = icon + text + color (never color alone). Colors: green Connected, amber Connecting/Reconnecting/Needs PIN, red Permission needed/Couldn't connect.
- Dev mode loses no capability present on `main` today.
- Min Android 10 (API 29); no new dependencies.

## Review Focus

- Speaker fails, then the user taps Cast again: old red chip must clear immediately, not flash.
- Speaker stopped by the user (Stop / Stop all): no failure chip may appear.
- Capture consent denied when the speaker list has several speakers: only the tapped speaker shows "Permission needed".
- Toggling Developer mode off while on the Settings→Logs section: screen must fall back cleanly (no blank/crashed tab).
- Process restart with Developer mode on: setting persists; sticky failure chips (in-memory) do not.

## File Structure

- Create `app/src/main/java/com/opus/airvia/SpeakerStatus.kt` — pure status types + resolver (no Android imports).
- Create `app/src/main/java/com/opus/airvia/SpeakerCard.kt` — `SpeakerCard`, `StatusChip`, `SpeakerMenu` (moved/extended from `CastScreen.kt`).
- Create `app/src/main/java/com/opus/airvia/SettingsScreen.kt` — new Settings tab.
- Modify `CastEngine.kt`, `Prefs.kt`, `Theme.kt`, `CastScreen.kt`, `TuneScreen.kt`, `MainActivity.kt`, `LogScreen.kt` (embed only).
- Create `tests/test_speaker_status.kt`.

---

### Task 1: Pure status model

**Files:**
- Create: `app/src/main/java/com/opus/airvia/SpeakerStatus.kt`
- Test: `tests/test_speaker_status.kt`

**Interfaces:**
- Produces:
  - `enum class StatusKind { IDLE, CONNECTING, CONNECTED, RECONNECTING, NEEDS_PIN, CONSENT_DENIED, FAILED }`
  - `enum class LiveState { NONE, CONNECTING, STREAMING, ERROR }`
  - `data class SpeakerStatus(val kind: StatusKind, val detail: String? = null)`
  - `object StatusResolver { fun resolve(live: LiveState, sticky: SpeakerStatus?, reconnecting: Boolean, pinPrompt: Boolean): SpeakerStatus; fun classifyError(message: String?): StatusKind; fun userLabel(kind: StatusKind): String; fun userHint(kind: StatusKind): String? }`

- [ ] **Step 1: Write failing tests** in `tests/test_speaker_status.kt` (same `check` harness as `tests/test_discovery_merge.kt`; exit non-zero on failures):
  - `resolve(STREAMING, sticky=FAILED, …).kind == CONNECTED` (live beats sticky)
  - `resolve(CONNECTING, null, false, false).kind == CONNECTING`
  - `resolve(NONE, null, reconnecting=true, …).kind == RECONNECTING`
  - `resolve(NONE, SpeakerStatus(FAILED,"x"), false, false)` keeps `FAILED` + detail `"x"`
  - `resolve(CONNECTING, null, false, pinPrompt=true).kind == NEEDS_PIN`
  - `resolve(NONE, null, false, false).kind == IDLE`
  - `classifyError("PIN required by receiver") == NEEDS_PIN`, `classifyError("wrong PIN") == NEEDS_PIN`, `classifyError("connection refused") == FAILED`, `classifyError(null) == FAILED`
  - `userLabel(CONSENT_DENIED) == "Permission needed"`, `userLabel(FAILED) == "Couldn't connect"`, `userLabel(IDLE) == ""`
- [ ] **Step 2: Run to verify failure** — compile `SpeakerStatus.kt` + the test with the project's kotlinc (`~/kotlinc/kotlin-2.1.0/kotlinc/bin/kotlinc … -include-runtime -d /tmp/t.jar`, as used by the other tests) and run; expect compile error (unresolved `StatusResolver`).
- [ ] **Step 3: Implement** the types above in `SpeakerStatus.kt`. Priority in `resolve`: pinPrompt → NEEDS_PIN; live STREAMING → CONNECTED; live CONNECTING → CONNECTING; reconnecting → RECONNECTING; sticky non-null → sticky; else IDLE. `userHint`: CONSENT_DENIED → "Allow audio capture to cast. Tap to retry."; NEEDS_PIN → "Enter the PIN shown by the speaker."; FAILED → "Check the speaker is on and on the same Wi-Fi."; others null.
- [ ] **Step 4: Run tests; expect all PASS, exit 0.**
- [ ] **Step 5: Commit** `Add pure per-speaker status model`

### Task 2: Engine remembers the last result per speaker

**Files:**
- Modify: `CastEngine.kt` (`runSession` catch/finally ~l.388-420, `stopSpeaker`, `stopAll`, cast start path)
- Test: manual (engine is Android/thread-bound) — see Step 3.

**Interfaces:**
- Consumes: `SpeakerStatus`, `StatusResolver.classifyError` (Task 1).
- Produces on `CastEngine`: `fun lastStatusFor(sp: Speaker): SpeakerStatus?`, `fun setStatus(sp: Speaker, status: SpeakerStatus)`, `fun clearStatus(sp: Speaker)`, `fun isReconnecting(sp: Speaker): Boolean` (true when `reconnects` has an entry), and a `ConcurrentHashMap<String, SpeakerStatus>` keyed by `speaker.key`.

- [ ] **Step 1:** Add the map and the four functions above.
- [ ] **Step 2:** In `runSession`'s `catch`, when `!ss.stopRequested`, store `SpeakerStatus(StatusResolver.classifyError(ss.error), ss.error)`. Clear the entry at the start of a new cast attempt for that speaker, in `stopSpeaker` and in `stopAll` (user-initiated stop must never leave a failure chip). Call `notifyChanged()` after storing so the UI refreshes.
- [ ] **Step 3: Verify** with `./build.sh` compiling clean; on device: cast to an unreachable manual IP → status stored (checked in Task 5 UI). Record the result in the commit message.
- [ ] **Step 4: Commit** `Keep last cast result per speaker in CastEngine`

### Task 3: Prefs flag and theme status colors

**Files:**
- Modify: `Prefs.kt` (next to `autoReconnect`), `Theme.kt`

**Interfaces:**
- Produces: `Prefs.devMode(ctx: Context): Boolean` (default false), `Prefs.saveDevMode(ctx: Context, on: Boolean)`; in `Theme.kt` `@Immutable data class StatusColors(val success: Color, val warning: Color)` with `val LocalStatusColors = staticCompositionLocalOf { … }`, provided inside `AirviaTheme` for all four `ThemeMode`s (light/dark/glass variants chosen for ≥4.5:1 contrast on their chip background).

- [ ] **Step 1:** Add the two Prefs functions mirroring `autoReconnect`/`saveAutoReconnect`.
- [ ] **Step 2:** Add `StatusColors`, `LocalStatusColors`, and provide it in `AirviaTheme`.
- [ ] **Step 3: Verify** `./build.sh` succeeds.
- [ ] **Step 4: Commit** `Add dev-mode pref and status colors`

### Task 4: SpeakerCard, StatusChip, single ⋮ menu

**Files:**
- Create: `SpeakerCard.kt`
- Modify: `CastScreen.kt` (remove old `SpeakerCard`, call the new one)

**Interfaces:**
- Consumes: `SpeakerStatus`, `StatusResolver.userLabel/userHint`, `LocalStatusColors`.
- Produces: `@Composable fun SpeakerCard(speaker: Speaker, status: SpeakerStatus, active: Boolean, devMode: Boolean, volumePct: Int, protocol: String?, protocolPref: ProtocolPref, hasPairing: Boolean, muted: Boolean, onCast: () -> Unit, onStop: () -> Unit, onVolume: (Int) -> Unit, onMute: () -> Unit, onSpeakerOptions: () -> Unit, onPairWithPin: () -> Unit, onProtocolPref: (ProtocolPref) -> Unit, onForgetPairing: () -> Unit, onDoctor: () -> Unit)` and `@Composable fun StatusChip(status: SpeakerStatus, devMode: Boolean)`.

- [ ] **Step 1:** Move `SpeakerCard` (and its `EqualizerBars` use) into `SpeakerCard.kt` unchanged, compile.
- [ ] **Step 2:** Replace the subtitle: user mode = kind label only ("AirPlay" / "DLNA / Sonos" / "Chromecast"); dev mode = today's `host:port · protocol · Paired` text. Delete the "Long-press…" `Text` and the `onLongClick` wiring (card tap still casts when not active).
- [ ] **Step 3:** Add `StatusChip` under the name: icon + `userLabel`, container tinted with success/warning/`error`; spinner for CONNECTING/RECONNECTING; IDLE renders nothing; user mode shows `userHint` for FAILED/CONSENT_DENIED/NEEDS_PIN, dev mode shows `status.detail`. Tapping a NEEDS_PIN chip calls `onPairWithPin`; tapping CONSENT_DENIED calls `onCast`.
- [ ] **Step 4:** Add the ⋮ `IconButton` + `DropdownMenu` with items: "Speaker options" (EQ, delay, max volume), "Pair with PIN" (AirPlay only), "Connection: Auto/AirPlay 2/AirPlay 1" (AirPlay only, existing `ProtocolPref` choices), "Forget pairing" (only when `hasPairing`), "Speaker Doctor" (only when `devMode`). Wire "Forget pairing" to `Prefs.forgetCredentials` via a new `onForgetPairing` lambda from `MainActivity` (Task 6).
- [ ] **Step 5: Verify** `./build.sh`; on device, user mode shows no IP/hint, ⋮ lists the right items; dev mode shows Doctor and IP.
- [ ] **Step 6: Commit** `Extract SpeakerCard; add status chip and overflow menu`

### Task 5: Cast screen wiring and dev-mode gating

**Files:**
- Modify: `CastScreen.kt`, `MainActivity.kt` (state + `CastScreen(...)` call ~l.535)

**Interfaces:**
- Consumes: `SpeakerCard` (Task 4), `CastEngine.lastStatusFor/isReconnecting/setStatus` (Task 2), `Prefs.devMode` (Task 3).
- Produces: `CastScreen` gains `devMode: Boolean`, `statuses: Map<String, SpeakerStatus>` (key = `speaker.key`), `onForgetPairing: (Speaker) -> Unit`.

- [ ] **Step 1:** `MainActivity` builds `statuses` in the existing refresh block (~l.389) with `StatusResolver.resolve(...)` for every listed speaker (live state from `sessionStates`, sticky from `lastStatusFor`, `isReconnecting`, `pinPrompt = pinPromptSpeaker == sp.key`).
- [ ] **Step 2:** In `beginCast` set `CastEngine.clearStatus(sp)` first; in the mic-permission-denied and capture-consent-denied handlers (~l.156, l.168) call `CastEngine.setStatus(pendingSpeaker, SpeakerStatus(CONSENT_DENIED))` then clear `pendingSpeaker`.
- [ ] **Step 3:** In `CastScreen`, render `IpConnectCard`, the multi-speaker tip text and the raw error text of `NowCastingCard` only when `devMode`; user-mode `NowCastingCard` shows the friendly hint instead of `castError`.
- [ ] **Step 4: Verify on device** the Review-Focus cases: re-tap Cast clears red chip; Stop shows no failure; consent denied marks only the tapped speaker.
- [ ] **Step 5: Commit** `Show per-speaker status; gate IP connect on dev mode`

### Task 6: Settings tab, trimmed Tune, Logs, Developer switch

**Files:**
- Create: `SettingsScreen.kt`
- Modify: `TuneScreen.kt` (keep only the Equalizer item block), `MainActivity.kt` (tab bar ~l.505-530, `when (tab)` ~l.534-660), `LogScreen.kt` (extract its body as a reusable composable if it is a full-screen scaffold)

**Interfaces:**
- Produces: `@Composable fun SettingsScreen(devMode: Boolean, onDevMode: (Boolean) -> Unit, logLines: List<String>, onRefreshLogs: () -> Unit, <the existing parameters moved from TuneScreen: nowPlaying, metaAccessGranted, onGrantMetaAccess, placeholderEnabled, onTogglePlaceholder, apps, selectedApps, onToggleApp, onCaptureAllApps, themeMode, onThemeMode, hiRes, onHiRes, autoReconnect, onAutoReconnect, updateStatus, onCheckUpdates>)`. `TuneScreen` keeps only `eqGains`, `eqPreamp`, `onEqChange`.

- [ ] **Step 1:** Move the Capture-from, Now-playing, Appearance, Playback, Updates & automation (and volume-key controls, wherever they live today) item blocks verbatim from `TuneScreen` into `SettingsScreen`; add a "Developer mode" `Switch` row with one-line explanation; add a "Logs" section shown only when `devMode`, reusing the log view.
- [ ] **Step 2:** Tab bar: Cast (speaker icon), Tune (`Icons.Filled.Tune` or existing equalizer-like icon), Settings (`Icons.Filled.Settings`); remove the Log tab. Tab index 2 → Settings; refresh `logLines` when Settings is opened (replaces the `tab == 2` poll at ~l.212), and `metaAccessGranted` refresh moves to the Settings tab click.
- [ ] **Step 3:** Persist the switch with `Prefs.saveDevMode`; load into `MainActivity` state in `onCreate`. Turning it off simply hides the Logs section (no navigation needed).
- [ ] **Step 4: Verify on device:** default fresh install shows no Logs and no IP card; flipping the switch reveals both immediately; restart keeps the setting.
- [ ] **Step 5: Commit** `Add Settings tab; Tune keeps only the equalizer; logs move to Settings`

### Task 7: User-mode visual polish

**Files:**
- Modify: `SpeakerCard.kt`, `CastScreen.kt` (empty state, header), `Theme.kt` if needed

- [ ] **Step 1:** User mode only: active speaker card gets a vertical-gradient container (primaryContainer → surface), 24 dp corner radius, 20 dp padding; `EqualizerBars` shown while CONNECTED; empty state text "Looking for speakers…" with the scanning indicator and no technical wording. Dev mode keeps today's 20 dp plain cards.
- [ ] **Step 2: Verify on device** in LIGHT, DARK and GLASS themes: chip text readable, no clipped text at 1.3× font scale.
- [ ] **Step 3: Commit** `Polish user-mode cast screen`

### Task 8: Docs and release bookkeeping

**Files:**
- Modify: `README.md` (one paragraph on Developer mode), version/changelog files as the repo's last release commit (`065eeb2 Update app sources to 1.3.5`) shows.

- [ ] **Step 1:** Add the README paragraph; bump version per the same files the 1.3.5 commit touched.
- [ ] **Step 2:** Run all `tests/*.kt` as before, expect PASS; run `./build.sh`, expect an APK.
- [ ] **Step 3: Commit** `Document Developer mode; bump version`

## Self-review notes

- Spec coverage: mode flag (T3,T6), tabs (T6), IP dev-only (T5), single ⋮ (T4), status + colors (T1-T5), visual refresh (T7). Non-goal respected: only engine change is the status store.
- Open assumption: where the volume-key service controls currently live in `TuneScreen` is not re-verified here; Task 6 Step 1 moves them to Settings, and the executor must grep for them.
- Assumption: `classifyError` relies on "PIN" appearing in `PinRequired`/`WrongPin` messages; verify against `Ap2Pairing.kt` messages in Task 1 and adjust the test strings to the real ones.
