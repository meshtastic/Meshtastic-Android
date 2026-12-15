---
applyTo: "**/*.yml"
excludeAgent: "code-review"
---

# CI Workflow Rules

- Every build step is a `./kotlin` command, run after the kmp-toolchain `kotlin-toolchain-setup` composite action (pinned by commit). Name the platform (`./kotlin test -p android`), and the modules when a job needs only some (`./kotlin build -m android-foss -m android-google`), rather than building everything.
- Use `fetch-depth: 0` only where needed (the lint plugin's formatter ratchets from `origin/main`; version codes count commits). Use `fetch-depth: 1` otherwise.
- Runner labels are named by tier here; the workflows carry the versions.
- Desktop build matrix: `macos-latest`, `windows-latest`, and Ubuntu x64 and arm64; `build-desktop`
  in `reusable-check.yml` lists the labels.
- Lightweight jobs off the required-check path (labelers, run-cancellers, changelog/release
  cleanup): use `ubuntu-slim`. It is container-backed and starts in seconds, but it is
  single-CPU, unprivileged, x64-only, and its 15-minute job cap is a hard platform limit. It
  fits API/script work (`gh`, `jq`, `git`, stdlib `python3`, `github-script`) and nothing that
  needs `sudo`, `apt-get`, Docker, a mounted filesystem, or a long full-history clone.
- Lightweight jobs that break any of those constraints, and the required `Check Workflow Status`
  gates, which must not queue on slim's separate pool: use the pinned Ubuntu LTS arm label.
- Build-heavy jobs: use the pinned Ubuntu LTS x64 label that `reusable-check.yml` uses.
