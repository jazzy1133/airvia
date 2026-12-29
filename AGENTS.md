# Agent notes

## UI and design

Read [DESIGN.md](DESIGN.md) before changing any screen, theme, text or layout. It records the app's design system (tokens plus rationale) in the [design.md](https://github.com/google-labs-code/design.md) format.

- Use stock Material 3 components and `MaterialTheme` / `LocalStatusColors` tokens. Don't hard-code colors or add custom controls.
- Developer mode adds content only. It must not restyle screens.
- When a design decision changes, update DESIGN.md in the same change, then run `npx @google/design.md lint DESIGN.md`.
