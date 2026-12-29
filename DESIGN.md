---
version: alpha
name: Airvia
description: Stock Material 3 Android app (Jetpack Compose) that casts phone audio to AirPlay, Chromecast, Sonos and DLNA speakers. Reverse-engineered from app/src/main/java/com/opus/airvia/Theme.kt and the screens.
colors:
  # Fallback palette, used when Material You dynamic color is unavailable (API < 31) or the theme is Glass.
  primary: "#0F766E"
  on-primary: "#FFFFFF"
  primary-container: "#CCFBF1"
  on-primary-container: "#134E4A"
  secondary: "#2563EB"
  background: "#F7FAFC"
  surface: "#FFFFFF"
  surface-container: "#EBF0F4"
  on-surface-variant: "#52606D"
  error: "#B3261E"
  error-container: "#F9DEDC"
  dark:
    primary: "#5EEAD4"
    on-primary: "#00382F"
    primary-container: "#0E3B34"
    on-primary-container: "#9FF5E3"
    secondary: "#93C5FD"
    background: "#0B0F14"
    surface: "#11161C"
    surface-container: "#1A2129"
    on-surface: "#E6EDF3"
    on-surface-variant: "#9FB0BE"
    error: "#FF8A80"
    error-container: "#5B1D1D"
  glass:
    backdrop: "#161634"
    primary: "#2DD4BF"
    primary-container: "#8C0D9488"
    secondary: "#A7F3EA"
    surface: "#B31B1B3D"
    surface-container: "#80222248"
    on-surface: "#F2F4FF"
    on-surface-variant: "#B9C2E8"
  # Semantic status colors Material 3 has no slot for (LocalStatusColors).
  status:
    success: "#15803D"
    success-container: "#DCFCE7"
    warning: "#B45309"
    warning-container: "#FEF3C7"
    dark-success: "#4ADE80"
    dark-success-container: "#143523"
    dark-warning: "#FBBF24"
    dark-warning-container: "#3A2E10"
typography:
  # No custom fonts: the platform default with the stock Material 3 type scale.
  screen-title: { fontFamily: system, fontSize: 22px, fontWeight: 400 }   # titleLarge
  card-title:   { fontFamily: system, fontSize: 16px, fontWeight: 500 }   # titleMedium
  body:         { fontFamily: system, fontSize: 14px }                    # bodyMedium
  caption:      { fontFamily: system, fontSize: 12px }                    # bodySmall, muted
  label:        { fontFamily: system, fontSize: 14px, fontWeight: 500 }   # labelLarge: buttons, slider rows
  log:          { fontFamily: monospace, fontSize: 12px }                 # connection log only
rounded:
  sm: 2px      # equalizer bars
  md: 16px     # inner surfaces
  lg: 20px     # cards (shapes.large)
  xl: 24px     # sheets, hero cards (shapes.extraLarge)
  full: 9999px # pills
spacing:
  xs: 4px
  sm: 8px
  md: 12px
  lg: 16px     # card padding, screen gutter
  touch: 48px  # minimum tap target
components:
  card:
    backgroundColor: "{colors.surface-container}"
    rounded: "{rounded.lg}"
    padding: 16px
  card-now-casting:
    backgroundColor: "{colors.primary-container}"
    textColor: "{colors.on-primary-container}"
    rounded: "{rounded.xl}"
  card-error:
    backgroundColor: "{colors.error-container}"
    rounded: "{rounded.xl}"
  button-primary:
    backgroundColor: "{colors.primary}"
    textColor: "{colors.on-primary}"
    typography: "{typography.label}"
    height: 48px
  slider-centered:
    height: 48px
---

## Overview

A calm, utilitarian remote control for speakers. Everything is stock Material 3: Compose `Card`, `ListItem`, `Switch`, `Slider`, `NavigationBar`, `TopAppBar`, `SegmentedButton` and dialogs, with no hand-drawn replacements. The identity comes from two things only: a deep-blue-and-teal color scheme (sonic teal on blue-black) and an animated equalizer-bars motif that shows audio is flowing.

Two audiences share one UI. **User mode** (default) is simple: speaker names, a Cast button, volume, status. **Developer mode** (Settings toggle) adds IPs, protocol detail, Connect by IP, Speaker Doctor, the connection log, and the Chromecast, Sonos and connection fix switches. Developer mode adds sections and detail. It never restyles the screens, and shared texts (such as the Cast screen footer) are identical in both modes.

## Colors

Four theme modes: **System** (default), **Light**, **Dark** and **Glass**.

- **System, Light and Dark** use Material You dynamic color on API 31+. The palette above is the fallback for older devices, so only teal-on-neutral is guaranteed.
- **Glass** is the brand direction: deep navy `#161634` backdrop, teal gradient `#A7F3EA` → `#2DD4BF` → `#0D9488`, and translucent surfaces so the backdrop shows through every card and bar. It is always dark.
- **Primary (teal)** marks the active or playing state. **Error** is for failed connections. **Success** (green) and **warning** (amber) come from `LocalStatusColors` for speaker status. Do not use them for decoration.
- Text on a tinted card always uses that card's matching `on-*` color, never plain `on-surface`.

## Typography

System font, stock Material 3 scale. Screen titles use `titleLarge`, card headings `titleMedium`, descriptions `bodyMedium`, and helper footers `bodySmall` in `on-surface-variant`. Controls, slider row labels and values use `labelLarge`. Monospace appears only in the connection log. Keep helper copy short, with one sentence of what and one of why.

## Layout

A single-activity, three-tab app. A `Scaffold` holds a `TopAppBar` and a `NavigationBar` with Cast, Tune and Settings tabs. Settings sub-pages (apps to capture, connection log) use a stock `TopAppBar` with a back arrow. Content is a `LazyColumn` of cards on a 16 dp gutter, with 8 to 16 dp between items and 4 dp as the smallest step.

- **Slider rows** (EQ bands, per-speaker lip-sync) sit on one line: fixed-width label, flexible centered slider, fixed-width **right-aligned** value. Fixed widths keep every slider the same length.
- **Settings** use section labels above cards. Switch rows carry a title and a one-sentence description. Footers explain a section only when its rows don't explain themselves.
- Respect system insets. `Scaffold`, `TopAppBar` and `NavigationBar` consume them.

## Elevation & Depth

Flat. Hierarchy comes from tonal `surfaceContainer*` levels, not shadows. In Glass mode, depth is the translucency of the surfaces over the blurred backdrop (blur applies on API 31+, with an unblurred gradient fallback).

## Shapes

`large` 20 dp for cards, `extraLarge` 24 dp for hero cards and sheets, fully round for pills, and 2 dp for the equalizer bars. Do not mix in other radii.

## Motion & Micro-interaction

Motion carries meaning: the equalizer bars animate (`tween` of about 420 ms plus 130 ms per bar, repeating) only while audio is actually audible, and rest otherwise. Animations are skipped when the system animator scale is 0 (reduce motion). Nothing else animates decoratively.

## Components

- **Speaker card:** name, protocol or status line, equalizer bars when audible, a Cast or Stop button, a volume slider, a mute button and an overflow menu. Developer mode adds IP and protocol detail.
- **Now-casting card:** tinted `primary-container`, or `error-container` on failure, with the sleep timer and Stop all.
- **Centered slider:** the stock `Slider` with `SliderDefaults.CenteredTrack`. It fills from the middle, is continuous, snaps to a step and has no tick marks. Used for EQ (±12 dB, 1 dB step) and lip-sync (±500 ms, 10 ms step).
- **Buttons:** filled for the primary action, `FilledTonal` for secondary, `Outlined` for retry or rescan, and `Text` for cancel and in-card actions.

## Do's and Don'ts

- **Do** use stock Material 3 components and theme tokens. Prefer the platform control over a custom one.
- **Do** keep user mode free of IPs, protocol names and jargon. Put detail behind Developer mode.
- **Do** keep tap targets at 48 dp or more, and give sliders and icon buttons content descriptions and state descriptions.
- **Don't** hard-code colors in screens. Use `MaterialTheme.colorScheme` or `LocalStatusColors`.
- **Don't** add shadows, custom fonts, or decorative animation.
- **Don't** restyle a screen per mode. Developer mode adds content only.
