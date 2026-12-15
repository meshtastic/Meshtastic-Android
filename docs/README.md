# Documentation Structure

This directory contains the source documentation for the Meshtastic Android and Desktop app.
It serves two consumers:

1. **In-app docs browser**: bundled as Compose Resources through links committed under `feature/docs/composeResources`
2. **meshtastic.org**: a weekly workflow in meshtastic/meshtastic runs `scripts/sync-android-docs.js` from the
   latest production release and publishes the English pages at
   [meshtastic.org/docs/software/android](https://meshtastic.org/docs/software/android/)

## Locale Layout

```text
docs/
├── assets/screenshots/                       ← Screenshots shared by every consumer
├── en/                                       ← English source (edit here)
│   ├── user/                                 ← User Guide pages
│   ├── developer/                            ← Developer Guide pages (English only)
│   ├── user.md                               ← User Guide landing page on meshtastic.org
│   └── developer.md                          ← Developer Guide landing page on meshtastic.org
├── fr/                                       ← French (Crowdin-generated)
│   └── user/                                 ← Translated user guide
├── de/                                       ← German (Crowdin-generated)
│   └── user/
└── ...                                       ← Other locales
```

## Editing Guidelines

- **How to write**: Section 11 of the
  [Meshtastic Client Design Standards](https://github.com/meshtastic/design/tree/master/standards)
  is the style guide for everything under `docs/en/` — voice, terminology, page
  structure, code examples, media and accessibility. Read it first.
  [Documentation Style](en/developer/documentation-style.md) carries what is
  specific to this repository, including the admonition form, and defers to
  Section 11 everywhere else. The rules below are mechanics, not style.
- **English source**: Edit files under `docs/en/`. These are the authoritative source.
- **Translations**: Do **not** edit files in locale folders directly. They are auto-generated
  by [Crowdin](https://crowdin.com/project/meshtastic-android) and will be overwritten on sync.
  Contribute translations via Crowdin instead.
- **Adding a page**: Create the `.md` file in `docs/en/user/` or `docs/en/developer/`, then
  register it in `feature/docs/.../DocBundleLoader.kt` and rerun
  `scripts/spike-sync-docs-resources.sh` for in-app bundling (rerun it after adding, removing or
  editing a page, or adding or removing a screenshot: an edit can move a translation across the
  English-share threshold that decides whether it is bundled). The `docs-quality.yml` workflow fails a pull request when a page and the
  loader disagree, and `pull-request.yml` when the bundle is stale.

## How Translations Work

1. English source files (`docs/en/user/*.md`) are uploaded to Crowdin as translation
   sources; the developer guide stays English-only
2. Volunteers translate via the Crowdin web UI
3. Crowdin PRs land translated files at `docs/{locale}/user/*.md`, named like
   the app's `values-*` directories (`fr`, `pt-rBR`, `b+sr+Latn`)
4. A page counts as translated when under half of its prose is identical to the English page
   (`scripts/docs/english_share.py`)
5. `scripts/spike-sync-docs-resources.sh` links the translated user pages into locale-qualified Compose
   Resources for the in-app reader; rerun it after a page or translation changes
6. The in-app `DocBundleLoader` tries the user's locale first, then falls back to English
