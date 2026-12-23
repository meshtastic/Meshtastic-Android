<!--
SYNC IMPACT REPORT
==================
Version change: 1.5.3 → 1.5.4
Modified principles:
  - I. Kotlin Multiplatform Core: names the Kotlin Toolchain's source directories (`src/`,
    `src@<platform>`) in place of Gradle's source sets.
  - II. Zero Lint Tolerance, VII. Verify Before Push: the commands are the Toolchain's
    (`./kotlin do lintFormat`, `./kotlin check detekt lint`) in place of `./gradlew`.
    PATCH: the principles' rules are unchanged.
Modified sections: none
Added sections: none
Removed sections: none
Downstream references (Amendment Procedure step 3):
  - AGENTS.md ✅ already names the Toolchain commands
Follow-up TODOs: none
-->

<!--
SYNC IMPACT REPORT
==================
Version change: 1.5.2 → 1.5.3
Modified principles: none
Modified sections:
  - Operational Standards, Branch naming: the numeric spec prefix is gone, since the repo no
    longer carries feature specs.
    PATCH: no principle changed.
Added sections: none
Removed sections: none
Downstream references (Amendment Procedure step 3):
  - AGENTS.md ✅ does not state branch prefixes
Follow-up TODOs: none
-->

<!--
SYNC IMPACT REPORT
==================
Version change: 1.5.1 → 1.5.2
Modified principles: none
Modified sections:
  - Governance, Amendment Procedure step 3: the Spec Kit skill and templates are gone from the
    repo, so they are no longer downstream references.
  - Governance, Compliance Review: complexity justifications go in the PR description, since
    there is no plan document template.
    PATCH: no principle changed.
Added sections: none
Removed sections: none
Downstream references (Amendment Procedure step 3):
  - AGENTS.md ✅ updated (skill list)
Follow-up TODOs: none
-->

<!--
SYNC IMPACT REPORT
==================
Version change: 1.5.0 → 1.5.1
Modified principles:
  - VI. Documentation Freshness: two consumers, not three. The GitHub Pages (Jekyll) site is
    retired; meshtastic.org carries the web docs. The in-app consumer is described as the
    committed bundle `scripts/spike-sync-docs-resources.sh` maintains. The locale front matter
    check and `sync-locale-front-matter.py` are gone, since only Jekyll read locale front matter.
    PATCH: the principle's rules are unchanged; a delivery channel and its check were removed.
Added sections: none
Removed sections: none
Templates requiring updates:
  - .specify/templates/* ✅ no reference to the Jekyll site or the locale front matter check
Downstream references (Amendment Procedure step 3):
  - .skills/speckit/SKILL.md ✅ updated (declared constitution version; principle VI summary)
  - AGENTS.md ✅ no reference to the docs site
Follow-up TODOs: none
-->

<!--
SYNC IMPACT REPORT
==================
Version change: 1.4.2 → 1.5.0
Modified principles:
  - I. Kotlin Multiplatform Core: the multiplatform library list names Metro 1.6+ in place of
    Koin 4.2+.
  - Technology Constraints, Dependency Injection: now "Metro 1.6+ (Kotlin compiler plugin) with
    AppScope aggregation (@ContributesBinding, @ContributesTo, @ContributesIntoMap); one
    @DependencyGraph per app entry point in platform source sets; metrox-viewmodel for
    ViewModels." MINOR: the DI framework changed from Koin to Metro. The Koin compiler plugin
    could not aggregate bindings across modules without hand-listed includes (see
    InsertKoinIO/koin-compiler-plugin#152), which Metro's contribution aggregation removes.
    The rule that no alternative DI framework may be introduced is unchanged.
Added sections: none
Removed sections: none
Templates requiring updates:
  - .specify/templates/* ✅ no reference to the DI framework
Downstream references (Amendment Procedure step 3):
  - .skills/speckit/SKILL.md ✅ updated (declared constitution version)
  - AGENTS.md ✅ updated (DI skill description; principle count still 7)
Follow-up TODOs: none
-->

<!--
SYNC IMPACT REPORT
==================
Version change: 1.4.1 → 1.4.2
Modified principles:
  - I. Kotlin Multiplatform Core: the list of source sets that may hold actual declarations
    gains `jvmAndroidMain`, the source set Android and Desktop share through
    meshtastic.kmp.jvm.android, and the iOS source sets `iosMain` and `nativeMain`. Actuals
    already live in all three, and JVM-only APIs such as java.util.zip cannot move to
    commonMain. The principle is unchanged: commonMain still
    holds the business logic and still takes no java.* or android.* imports. PATCH: the
    text now matches the source sets the modules use.
Added sections: none
Removed sections: none
Templates requiring updates:
  - .specify/templates/spec-template.md ✅ updated (source-set table: jvmMain is Desktop-only,
    jvmAndroidMain row added)
  - .specify/templates/plan-template.md ✅ no change (names no source set)
  - .specify/templates/checklist-template.md ✅ no change (names no source set)
  - .specify/templates/tasks-template.md ✅ no reference
Downstream references (Amendment Procedure step 3):
  - .skills/speckit/SKILL.md ✅ updated (declared constitution version)
  - AGENTS.md ✅ no change (names no actual-declaration source sets; principle count still 7)
Follow-up TODOs: none

SYNC IMPACT REPORT
==================
Version change: 1.4.0 → 1.4.1
Modified principles:
  - VI. Documentation Freshness: the docs-quality.yml gate also runs on PRs that touch
    any docs/**/*.md, locale pages included, and runs
    scripts/docs/sync-locale-front-matter.py --check, which fails when a docs/<locale>/
    page's layout or nav_order differs from docs/en. The local command list gains that
    check. PATCH: the principle now describes the gate the workflow already runs.
Added sections: none
Removed sections: none
Templates requiring updates:
  - .specify/templates/plan-template.md ✅ no change (names no gate trigger)
  - .specify/templates/checklist-template.md ✅ no change (CHK006 names no gate trigger)
  - .specify/templates/spec-template.md ✅ no reference
  - .specify/templates/tasks-template.md ✅ no reference
Downstream references (Amendment Procedure step 3):
  - .skills/speckit/SKILL.md ✅ updated (declared constitution version; its principle VI
    summary already names the locale check)
  - AGENTS.md ✅ no change (names no docs gate; principle count still 7)
Follow-up TODOs: none

SYNC IMPACT REPORT
==================
Version change: 1.3.7 → 1.4.0
Modified principles:
  - V. Design Standards Compliance: the canonical reference is now the standards
    index (github.com/meshtastic/design/tree/master/standards) rather than the raw
    URL for meshtastic_design_standards_latest.md, which returns 35 bytes with HTTP
    200 because GitHub serves a symlink as its target's filename.
    Adds a requirement: contributors and agents MUST NOT fetch that symlink over
    HTTP. MINOR rather than PATCH because a new prohibition is materially expanded
    guidance, not a clarification.
Added sections: none
Removed sections: none
Templates requiring updates:
  - .specify/templates/spec-template.md ✅ updated (same raw URL in the UI checklist)
  - .specify/templates/plan-template.md ✅ no reference
  - .specify/templates/tasks-template.md ✅ no reference
  - .specify/templates/checklist-template.md ✅ no change (CHK005 names no URL)
Downstream references (Amendment Procedure step 3):
  - .skills/speckit/SKILL.md ✅ updated (declared constitution version)
  - AGENTS.md ✅ no change (names no URL; principle count still 7)
Follow-up TODOs: none

SYNC IMPACT REPORT
==================
Version change: 1.3.5 → 1.3.6
Modified principles:
  - VI. Documentation Freshness: the verification-tooling block gains
    scripts/check-doc-aliases.js, a fourth check and the third blocking one. Every page
    carries an `aliases:` frontmatter list and DocBundleLoader.kt carries its own alias
    list per page; only the loader's copy reaches a running app (the in-app renderer
    strips frontmatter before render, and sync-android-docs.js discards aliases for
    Docusaurus), so a frontmatter-only alias is a search term no consumer ever sees.
    Nothing compared the two and six pages had silently drifted. The check requires the
    loader to be a superset of the frontmatter, not equal to it: loader-only aliases are
    deliberate extra search vocabulary and are reported as non-fatal notes.
Modified sections: None.
Added sections: None.

Version change: 1.3.4 → 1.3.5
Modified principles:
  - VI. Documentation Freshness: (1) image references — the rule said root-relative
    (/assets/…) MUST; every page, the in-app renderer's own documentation
    (ComposeResourceImageTransformer: "Authored pages use paths relative to the Jekyll
    source layout"), and the docs style guide use page-relative ../../assets/… paths,
    which all three consumers resolve. The rule now matches the working convention.
    (2) The verification tooling is wired into CI again: .github/workflows/docs-quality.yml
    (restoring the enforcing half of the pruned docs-governance.yml) runs
    validate-doc-links.js, check-doc-coverage.js and a two-way DocBundleLoader registry
    check as a blocking gate on PRs touching docs/en/**, with check-doc-freshness.js
    advisory. This closes 1.3.4's follow-up TODO, which anticipated exactly this
    re-amendment if the gate came back.
Modified sections: None.
Added sections: None.
Removed sections: None.
Templates requiring updates:
  - .skills/speckit/SKILL.md (version 1.3.4 → 1.3.5; principle VI summary no longer says
    "not wired into CI")
Follow-up TODOs: None.

Previous report (1.3.3 → 1.3.4):
Version change: 1.3.3 → 1.3.4
Modified principles:
  - I. Kotlin Multiplatform Core: "androidMain/desktopMain" → "androidMain/jvmMain" (no desktopMain source set exists)
  - VI. Documentation Freshness: rewrote the governance rules to describe the tooling that
    exists. The docs checks are three Node scripts run on demand, not CI gates: there is no
    docs-governance workflow, no blocking staleness gate and no skip-docs-check label, and
    no workflow references check-doc-coverage.js, validate-doc-links.js or
    check-doc-freshness.js. Doc paths are docs/en/user/ and docs/en/developer/, not
    docs/user/ and docs/developer/. sync-android-docs.js discovers slugs from the source
    tree (discoverSlugs), so the KNOWN_*_SLUGS sets are no longer hand-maintained.
Modified sections: None.
Added sections: None.
Removed sections: None.
Templates requiring updates:
  - .skills/speckit/SKILL.md (version 1.3.3 → 1.3.4; principle VI no longer "blocking CI gate")
  - .specify/templates/{plan,checklist}-template.md (drop the skip-docs-check label from the
    Principle VI gate; it does not exist)
Root cause (recorded because this was not aspirational text):
  docs-governance.yml existed — 419 lines, built by the app-docs-markdown spec (tasks T206,
  T250, T262, T280, still marked [X] complete in
  specs/20260507-161858-app-docs-markdown/tasks.md). It was deleted on 2026-06-28 by #6000
  "chore(ci): prune dead workflows", six days after this constitution was last amended, in the
  same commit that removed dependency-submission.yml, models_issue_triage.yml,
  models_pr_triage.yml and moderate.yml — exactly the workflows
  .specify/memory/agent-governance.md was still listing. One CI prune, no governance update,
  two documents left asserting a gate that had stopped running.
Follow-up TODOs:
  - Principle VI's checks are advisory by construction. Restoring the gate means restoring a
    workflow that was deliberately pruned as dead, so that is a decision to take rather than a
    repair to make; if it is taken, re-amend this principle to match.
-->

# Meshtastic Android (KMP) Constitution

## Core Principles

### I. Kotlin Multiplatform Core

Business logic MUST reside exclusively in common code, a module's `src/`. KMP-equivalent libraries
MUST be used in place of JVM/Android-specific APIs:

- MUST use Okio (not `java.io`), Ktor (not `java.net`/OkHttp in common), Mutex/atomicfu
  (not `java.util.concurrent`), Room KMP, DataStore KMP, and Metro 1.6+.
- MUST NOT import `java.*` or `android.*` in common code.
- Platform-specific implementations belong in platform source sets as actual declarations
  only: `src@android`, `src@jvm`, `src@jvmAndroid`, `src@ios` and `src@wasmJs` (Desktop is the
  `jvm` platform). `src@jvmAndroid`, an alias declared in the module's `aliases:`, holds the
  JVM APIs Android and Desktop share, such as `java.util.zip`, which common code cannot use.
<!-- Rationale: Multi-platform parity (Android, Desktop, iOS). Framework bleed in common code breaks compilability on non-Android targets. -->

### II. Zero Lint Tolerance

All code contributions MUST pass static analysis before merge:

- `./kotlin do lintFormat` MUST be run and `./kotlin check lint` MUST pass with no violations.
- `./kotlin check detekt` MUST pass with no new violations introduced.
- A task or PR is considered incomplete if either check fails.
<!-- Rationale: Consistent code style and static analysis gates prevent technical debt accumulation. -->

### III. Compose Multiplatform UI

All UI MUST use JetBrains Compose Multiplatform, not Android-only Jetpack Compose APIs:

- MUST use `MeshtasticNavDisplay` and `NavigationBackHandler` for navigation across all
  entry points.
- Floats MUST be pre-formatted using `NumberFormatter.format()` before display in any
  composable.
- UI MUST compile and render correctly on all supported targets (Android, Compose Desktop).
<!-- Rationale: Compose Multiplatform ensures UI consistency across platforms. -->

### IV. Privacy First

The application handles sensitive mesh network data; user privacy MUST be protected at all
times:

- MUST NOT log or expose PII, location data, or cryptographic keys in logs, crash reports,
  or any debug output.
- Secrets MUST be git-ignored and MUST NOT be committed to the repository under any
  circumstances.
- Protobuf models come from the upstream `org.meshtastic:protobufs` Maven dependency (pinned
  in `gradle/libs.versions.toml`). MUST NOT hand-edit generated proto; proto changes require
  an upstream change and a dependency version bump.
<!-- Rationale: Meshtastic users rely on the mesh for private, off-grid communications. Data leaks could endanger users in sensitive deployments. -->

### V. Design Standards Compliance

All user-facing UI MUST conform to the Meshtastic Client Design Standards:

- The canonical reference is the standards index, which always names the current
  version: <https://github.com/meshtastic/design/tree/master/standards>
- Contributors and agents MUST NOT fetch
  `meshtastic_design_standards_latest.md` over HTTP. It is a symlink, and GitHub
  serves a symlink as its target's filename, so the blob and raw views return 35
  bytes with HTTP 200 and no error.
- New screens and significant UI changes (any screen with ≥3 composables or a new
  navigation destination) MUST be reviewed against the design standards before merge.
- Deviations from the design standards require explicit justification in the PR description
  with a rationale for why the standard cannot or should not be followed.
- Features that affect multiple platforms (messaging, settings, telemetry, etc.) MUST
  reference an existing cross-platform behavior spec in
  [`meshtastic/design/features/`](https://github.com/meshtastic/design/tree/master/features),
  or create one using the `TEMPLATE.md` in that directory before writing the
  Android implementation spec. Platform-specific-only features (e.g., Android widget,
  Wear OS tile) may mark the `Cross-Platform Spec` field as N/A with justification.
<!-- Rationale: Consistent cross-platform UX ensures users have a predictable experience regardless of platform. -->

### VI. Documentation Freshness

In-app documentation MUST remain accurate and current as the codebase evolves.
Documentation changes propagate to **two consumers**, and both MUST be considered:

1. **In-app docs browser**: `scripts/spike-sync-docs-resources.sh` links `docs/` pages into
   the Compose Resources committed under `feature/docs/composeResources`, and
   `pull-request.yml` fails a PR whose bundle is stale.
2. **Docusaurus site** (meshtastic.org): `scripts/sync-android-docs.js` transforms
   `docs/en/` for the external site. Runs weekly via the `meshtastic/meshtastic` repo,
   from the latest production release.

Governance rules:

- Every doc page MUST include a `last_updated` frontmatter field (YYYY-MM-DD).
  Update this field whenever page content changes.
- A PR that changes user-facing behaviour MUST update the corresponding page(s) under
  `docs/en/user/` or `docs/en/developer/`, or state in the PR description why no page
  changed.
- Every user-facing feature module MUST have a corresponding page under `docs/en/user/`
  or `docs/en/developer/`.
- New doc pages MUST be registered in `DocBundleLoader.kt` (the in-app index) with a
  `navOrder`. `sync-android-docs.js` discovers slugs from the source tree and needs no
  registration step.
- Image references MUST use paths relative to the page
  (`../../assets/screenshots/filename.png`) — the authored form the in-app renderer
  documents and every existing page uses. The in-app renderer anchors on the `assets/`
  segment, and the sync script rewrites them to
  Docusaurus paths automatically.
- English pages are the only ones written by hand. `docs/<locale>/user/` is downloaded
  from Crowdin (`crowdin.yml`) — never hand-edit a locale page; deleting an English page
  means deleting its locale copies in the same commit.

Verification tooling, also enforced in CI: `.github/workflows/docs-quality.yml` runs the
link check, the coverage check, a two-way `DocBundleLoader.kt` registry check, the alias
registration check and the docs screenshot check as a **blocking** gate on PRs touching `docs/en/**`
or any other `docs/**/*.md`, locale pages included (freshness stays advisory). Run locally
before pushing docs changes:

```bash
node scripts/check-doc-coverage.js    # every user-facing feature module has a page
node scripts/validate-doc-links.js    # internal cross-references and image paths resolve
node scripts/check-doc-aliases.js     # frontmatter aliases are registered in DocBundleLoader.kt
node scripts/check-doc-freshness.js   # advisory: pages >180 days old, or missing last_updated
```
<!-- Rationale: Documentation drift misleads users and increases support burden. Two distinct consumers means changes must be verified across both delivery channels. -->

### VII. Verify Before Push

Local verification MUST complete successfully before any `git push`:

- MUST run `./kotlin do lintFormat`, `./kotlin check detekt lint` and `./kotlin test -m <module>`
  for all modules touched.
- After pushing, CI status MUST be confirmed via `gh pr checks <PR>` or
  `gh run list --branch <branch> --limit 5`. Phrases like "CI should be green" are
  explicitly prohibited.
<!-- Rationale: Verification is a hard gate, not an optimistic assumption. Skipped local checks are the leading cause of CI failures. -->

## Development Workflow

Non-negotiable workflow steps are defined in `AGENTS.md` `<process_essentials>`. Key
requirements: bootstrap before build, baseline verification before push, sort-strings after
adding resources, update `.agent_memory/session_context.md` per session, plan complex
refactors (touching ≥3 modules or >200 LOC changed) in `.agent_plans/`, limit context
reads to relevant modules.

## Architecture Constraints

The following module boundaries and technology choices are fixed for this project:

- **KMP Modules**: `core:domain` (business logic), `core:data` (repositories),
  `core:database` (Room KMP), `core:datastore` (preferences), `core:network` (Ktor),
  `core:ble` (Kable multiplatform BLE).
- **State Management**: Unidirectional Data Flow (UDF) with ViewModels, Kotlin Coroutines,
  and Flow. No reactive frameworks other than Coroutines/Flow in common code.
- **Dependency Injection**: Metro 1.6+ (Kotlin compiler plugin) with AppScope aggregation
  (@ContributesBinding, @ContributesTo, @ContributesIntoMap); one @DependencyGraph per app
  entry point in platform source sets; metrox-viewmodel for ViewModels.
  No alternative DI framework may be introduced.
- **Navigation**: JetBrains Navigation 3 for multiplatform routing with RESTful deep
  linking. All navigation MUST use `MeshtasticNavDisplay`.
- **Data Protocol**: Protobuf for device communications (the `org.meshtastic:protobufs`
  Maven dependency). Room KMP for local persistence. DataStore for user preferences.
- **Language & Toolchain**: Kotlin 2.4+ targeting JDK 21. Java source files MUST NOT be
  introduced in KMP modules.

## Operational Standards

The following coding standards are enforced by contextual instruction files
(`.github/instructions/`) scoped to relevant source sets. They are acknowledged by this
constitution but defined and maintained in their respective files:

- `safeCatching {}` over `runCatching {}` in coroutine/suspend contexts
- `org.meshtastic.core.common.util.ioDispatcher` over `Dispatchers.IO`
- `MeshtasticIcons` (from `core/ui/icon/`) over `material.icons.Icons`
- `MetricFormatter` for display strings (temperature, voltage, percent, signal)
- `stringResource(Res.string.key)` with `python3 scripts/sort-strings.py` after additions
- `kotlinx.coroutines.CancellationException` (not `kotlin.coroutines.cancellation.*`)
- Branch naming: `feat/`, `fix/`, `chore/`, `docs/`, `build/`, `ci/`, `refactor/`,
  `test/` or `deps/`; always off `origin/main`

## Governance

This constitution is the canonical governance document and supersedes all other practices,
coding guidelines, and agent instructions. `AGENTS.md` is the agent-facing operational
summary derived from this constitution. The files `.github/copilot-instructions.md`,
`CLAUDE.md`, and `GEMINI.md` MUST redirect to `AGENTS.md` and MUST NOT diverge from it.

**Amendment Procedure**:
1. Propose the amendment with rationale and a migration plan in a PR description.
2. Update `AGENTS.md` and this constitution atomically in the same commit.
3. Update all downstream references in the same commit:
   - The SYNC IMPACT REPORT comment at the top of this file
4. Increment `CONSTITUTION_VERSION` per the versioning policy below.
5. All PRs and code reviews MUST verify compliance with the current constitution version.

**Versioning Policy**:
- MAJOR: Backward-incompatible principle removal or fundamental redefinition.
- MINOR: New principle or section added, or materially expanded guidance.
- PATCH: Clarifications, wording fixes, or non-semantic refinements.

**Compliance Review**: Every PR description MUST include a
Constitution Check confirming all seven principles were evaluated. Complexity violations
require explicit justification in the PR description.

**Version**: 1.5.4 | **Ratified**: 2026-05-07 | **Last Amended**: 2026-12-23
