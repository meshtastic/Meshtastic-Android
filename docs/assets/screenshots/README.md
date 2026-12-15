# Screenshots

This directory is the **single source of truth** for screenshot assets referenced by the
documentation pages. It is consumed by both:

- the **in-app docs browser**: `scripts/spike-sync-docs-resources.sh` links each file into
  `feature/docs/composeResources/files/docs/assets/screenshots/`, and the links are committed, and
- **meshtastic.org**: `scripts/sync-android-docs.js` copies the files and rewrites the pages'
  `../../assets/screenshots/{name}.png` references.

`DocImageWiringTest` (in `:feature:docs`) fails the build if a doc page references an image
that is not present here.

## Where they come from

Doc screenshots are copies of goldens recorded by the `screenshot-tests` module, which renders
shared previews on the Compose Desktop test host and compares them with `screenshot-tests/goldens/`
(on Linux, in CI's `test` job on the jvm platform):

- Atomic components (signal/battery/hops info, list items, preference widgets, alerts) are
  regression-checked **and** used as doc images. Don't reframe these for docs.
- Doc-framed compositions, whose framing is tuned for the docs site (for example the connections
  BLE-scan crop), live in `screenshot-tests/test/org/meshtastic/screenshots/docs/`, so reframing one never churns a component golden.

`ExportDocsScreenshotsTest` copies the goldens named in
`screenshot-tests/docs-screenshot-aliases.properties` here, and `scripts/check-docs-screenshots.sh`
fails when a copy and its golden differ.

## Updating Screenshots

After changing a UI component, re-record the goldens, then export the doc copies in a second run
(one run does not order the export after the recording):

```shell
SCREENSHOTS_RECORD=1 ./kotlin test -m screenshot-tests   # on Linux
SCREENSHOTS_EXPORT_DOCS=1 ./kotlin test -m screenshot-tests --include-classes='*ExportDocsScreenshotsTest'
```

The goldens render with bundled fonts and a pinned clock, and are compared on Linux only; CJK and emoji text falls back to the system's `fonts-noto-cjk` and `fonts-noto-color-emoji`, so a recording host needs both. The export copies **only** the light-mode goldens that have a semantic
alias in `screenshot-tests/docs-screenshot-aliases.properties`, renaming them on the way.
Commit the refreshed PNGs together with the golden changes.

## Adding a Screenshot for a New Doc Page

1. Add (or reuse) a `Preview*`/`*Preview` composable with representative mock data in the
   feature module. Add a test that calls `capture(...)` on it in `screenshot-tests`: under
   `docs/` if it's a doc-framed composition (full screen / doc-specific crop), or beside the
   feature's other screenshot tests if it's an atomic component. If the component renders
   timestamps, give it a `timeTextOverride`-style parameter so renders stay deterministic.
2. Map the semantic name in `screenshot-tests/docs-screenshot-aliases.properties`:
   `{page-id}_{description}.png={TestClass}/{TestName}_Light.png`
3. Run the record and export commands above, then reference the image from the doc page and rerun
   `scripts/spike-sync-docs-resources.sh` so the in-app bundle links the new file.

## Naming Convention

```text
{page-id}_{description}.png
```

Examples: `onboarding_welcome.png`, `connections_bluetooth_scan.png`, `discovery_preset_result.png`.

## Guidelines

- PNG format, light-mode only (dark variants live with the goldens)
- Name screenshots to match the docs page they appear in
- Keep filenames lowercase with underscores
- Prefer recorded screenshots: they render real app composables, so they can't drift from
  the app. A manual capture, where one is unavoidable, must be a genuine Meshtastic-Android screen.
