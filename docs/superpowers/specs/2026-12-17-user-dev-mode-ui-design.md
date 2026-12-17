# User mode / Developer mode UI — design

Branch: `feature/user-dev-mode-ui` (from `main` @ 065eeb2)
Status: APPROVED direction (answers of 2026-12-17 folded in). Nothing is implemented.

## Intent

Airvia's UI today is an engineer's console: host:port on every speaker, a
"Long-press for…" hint, Connect-by-IP, protocol pickers, a Log tab. That is
right for troubleshooting but noisy for normal listeners. Add two modes:

- **User mode (default):** simple, polished, no jargon, no IPs.
- **Developer mode:** today's UI, unchanged in content (plus the new status
  chip and the new settings/overflow icons, which are in both modes).

## Goals

1. `Developer mode` switch, persisted in `Prefs`, default **off**.
2. Tabs: **Cast · Tune · Settings**. The Log tab goes away; logs live inside
   Settings (dev mode only).
3. Connect-by-IP card and any IP/port text are dev-mode only.
4. Remove the "Long-press for…" hint. Each speaker card shows one **⋮ menu**
   (single compound menu, no separate gear icon) so configuration is discoverable.
5. Each speaker card shows a **status** (Connecting, Connected, failure
   reasons, …), colored but never color-only.
6. User mode gets a visual refresh ("simple, nice, shiny").

## Non-goals / anti-goals

- No new casting features, protocol changes or engine behaviour changes
  (other than remembering per-speaker status, see below).
- Dev mode must not lose any capability it has today.
- Don't fork the screens into two copies; one codebase, one flag.
- Don't hide anything in user mode that is needed to *recover* from a
  failure (e.g. PIN pairing stays reachable from ⋮ and from the
  "needs PIN" status).

## Findings from the code that shape this

- Tabs are in `MainActivity.kt` (`NavigationBar`, `tab` 0/1/2; Log = 2,
  refreshed via `LogBus.snapshot()`). `LogScreen.kt` is self-contained.
- `CastScreen.kt`: `SpeakerCard` shows `host:port`, the long-press hint, and
  uses `combinedClickable` + `DropdownMenu` (PIN pairing, protocol,
  speaker options, Speaker Doctor). `IpConnectCard` is at the bottom.
- `TuneScreen.kt` mixes sound things (EQ, capture-from) with app things
  (Appearance, Playback, Now playing, Updates & automation, volume keys).
- **Status gap:** `CastEngine.runSession` records `ss.error` / `State.ERROR`
  and then *removes the session* in `finally`. The UI only sees
  `sessionStates` for live sessions, so a failed speaker's reason is
  lost; only a global `lastError` remains. Per-speaker status needs a small
  engine addition.
- **Consent rejection** happens in `MainActivity` before any session
  exists (`requestCaptureConsent`, mic permission denial), so it is not
  attached to a speaker today. The UI knows which speaker the user tapped
  (`beginCast`), so it can attach the status to that one.

## Design

### 1. Mode flag

`Prefs.devMode(ctx)` / `saveDevMode` (default `false`). `MainActivity` holds
`devMode` as Compose state and passes it to `CastScreen`, `TuneScreen`,
`SettingsScreen`. Toggle: Settings → "Developer mode" switch with a one-line
explanation. (No hidden gesture; the switch is plain.)

### 2. Tabs and content placement

| Tab | Content (both modes) | Dev-mode extras |
|---|---|---|
| **Cast** | speaker list, Now-casting card, rescan | IP:port, protocol/pairing text, Connect-by-IP, raw error text, tip card |
| **Tune** | Equalizer only | (none) |
| **Settings** | Capture from (apps), Appearance, Playback (hi-res, auto-reconnect), Now playing, Volume buttons, Updates & automation, Developer mode switch, About | **Logs** section (opens the existing log view), Connection defaults |

Settings is a *new* screen split out of today's Tune; Tune keeps only the
Equalizer (decided).

### 3. Speaker card

```
┌──────────────────────────────────────────┐
│ (🔊)  Living room            [● Connected]│
│       AirPlay                          ⋮  │
│                               [ Stop ]    │
│  🔈 ───────────●──────── 🔊               │  (slider only while active)
└──────────────────────────────────────────┘
dev mode subtitle:  AirPlay · 10.0.0.148:7000 · AirPlay 2 · Paired
```

- **⋮** is one compound menu: Speaker options (EQ, delay, max volume),
  Pair with PIN, Connection protocol, Forget pairing, and Speaker Doctor
  (Doctor dev-mode only; the rest in both modes).
- Card tap still casts. Long-press is removed (the menu is now visible).
- Primary action button is unchanged (Cast / spinner / Stop).

### 4. Status model

New in `CastEngine`: a per-speaker `SpeakerStatus` that survives session
removal: `{ kind, detail, atMs }`, keyed by `speaker.key`, cleared on the
next cast attempt for that speaker or on Stop/Dismiss. Exposed alongside
`snapshot()`.

| Kind | Label (user mode) | Color | When |
|---|---|---|---|
| IDLE | none (no chip) | — | nothing happened |
| CONNECTING | Connecting… | amber + spinner | `State.CONNECTING` |
| CONNECTED | Connected | green | `State.STREAMING` |
| RECONNECTING | Reconnecting… | amber | auto-reconnect pending |
| NEEDS_PIN | Needs PIN | amber | receiver demands a code (tap → pairing dialog) |
| CONSENT_DENIED | Permission needed | red | capture consent or mic permission rejected |
| FAILED | Couldn't connect | red | session ended in error |

Dev mode appends the raw `detail` (exception message) under the chip. User
mode shows a short friendly hint for known kinds (e.g. "Allow audio capture
to cast. Tap to retry.") and hides stack-like text.

Colors: add semantic `success / warning` colors to `Theme.kt` for every
theme (including Glass), with light/dark variants. Each chip also has an
icon + text so meaning never relies on color alone.

Cast failures that end in `ERROR` also keep feeding the existing top
"Now casting" error card in dev mode; in user mode that card shows the
friendly version only.

### 5. User-mode visual refresh

Built on the existing `Theme.kt` themes, not a new design system:
larger rounded cards, gradient accent behind the active speaker, soft
animated equalizer on playing cards (already exists: `EqualizerBars`),
friendlier empty state ("Looking for speakers…"), no tip/jargon cards.
Direction approved as described; no mockup round.

## Approaches considered

1. **One set of screens, branch on `devMode` (recommended).** Shared
   composables take a flag; dev adds/reveals pieces. Least duplication,
   status and the ⋮ menu work lands once. Risk: `if (devMode)` sprinkled in
   `CastScreen` (710 lines) — mitigated by extracting `SpeakerCard`,
   `StatusChip`, `SpeakerMenu` into their own files first.
2. **Two separate screen implementations.** Cleanest visuals per mode,
   but every future change has to be made twice and they will drift.
3. **Skin-only (theme) difference.** Doesn't fit: the modes differ in
   *content*, not just styling.

## Work breakdown (for the plan)

1. `Prefs.devMode` + state plumbing in `MainActivity`.
2. Engine: `SpeakerStatus` store + tests (JVM tests exist in `tests/`).
3. Theme: success/warning colors per theme.
4. Extract `SpeakerCard`, add `StatusChip`, single ⋮ menu, remove long-press
   hint; gate IP/port, protocol text, Doctor, Connect-by-IP on `devMode`.
5. Consent/permission denial → `CONSENT_DENIED` on the tapped speaker.
6. New `SettingsScreen`; trim `TuneScreen`; 3-tab bar; move Log into
   Settings (dev only).
7. User-mode visual polish.
8. Manual verification on device in both modes; bump version/changelog.

## Left to the builder

Exact copy, icon choice, chip dimensions, the TTL (if any) for a sticky
failure chip (default: stays until next attempt or dismiss), and the
migration of existing users (they start in user mode; nothing stored).
