---
title: Developer Guide
layout: default
nav_order: 2
has_children: true
---

# Developer Guide

Technical documentation for contributing to the Meshtastic Android and Desktop app.

## Before You Open a PR

Things that trip up first-time contributors — check these before requesting review:

- **Formatting passes** — run `./kotlin do lintFormat` to auto-format, then verify with `./kotlin check lint`
- **Detekt passes** — run `./kotlin check detekt` and fix all reported issues
- **All tests pass** — run `./kotlin test -p jvm -p android`
- **Protos are an external dependency** — protobuf models come from the `org.meshtastic:protobufs` Maven artifact (pinned in `gradle/libs.versions.toml`); change protos upstream and bump the version, never edit generated code locally
- **Docs updated** — if you changed user-visible UI, update the corresponding page under `docs/en/user/`
- **Previews updated** — if you changed UI composables, update the corresponding `*Previews.kt` file
- **Branch naming** — start the branch with `feat/`, `fix/`, `chore/`, `docs/`, `build/`, `ci/`, `refactor/`, `test/`, or `deps/`, or use a spec branch name; [Contributing](developer/contributing) has the full rule

## What's New for Developers

<!-- DEV_WHATS_NEW_START -->
<!-- Add new entries at the top. Format:
**Month YYYY** — [Page or area](relative/path) — One sentence on what changed architecturally or procedurally.
Keep the last 5–8 entries and trim older ones from the bottom.
-->

**December 2026** — [Persistence](developer/persistence) — Every packet is also stored in three packet log tables, with each time it was heard (schema version 72). No screen reads them yet.

**December 2026** — [Codebase](developer/codebase) — The build is the Kotlin Toolchain (`./kotlin`): modules are listed in `project.yaml` with a `module.yaml` each, source trees are `src` and `src@<platform>`, and the two Android apps are `apps/android-foss` and `apps/android-google`.

**November 2026** — [Persistence](developer/persistence) — A file database serves reads from Room's reader pool, and `MeshLog` has indexes for its per-node and per-type queries (schema version 68).

**October 2026** — [Navigation & Deep Links](developer/navigation-and-deep-links) — The route table covers every pattern the router accepts, including the fallbacks that open the nearest nodes, map, or settings route for an unknown sub-path.

**October 2026** — [Persistence](developer/persistence) — Each connected node has its own database, app data backup and restore are documented, and telemetry is read from `MeshLog` rather than `Packet`.

**October 2026** — [Test Builds & Obtainium](developer/test-builds) — Promotion moves one release from tag to tag, and post-release cleanup deletes the prereleases.

**September 2026** — [Navigation & Deep Links](developer/navigation-and-deep-links) — Deep links route through Navigation 3's `UriDeepLinkMatcher` instead of a hand-rolled `when` block.

**September 2026** — [Measurement & Formatting](developer/measurement) — `NumberFormatter.format` follows the OS locale; `formatInvariant` is the fixed-dot one for payloads another system parses.

<!-- DEV_WHATS_NEW_END -->

