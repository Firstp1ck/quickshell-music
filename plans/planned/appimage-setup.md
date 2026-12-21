# AppImage distribution and first-run setup

## Outcome

A user can run a Quickshell Music AppImage from an arbitrary path, complete setup,
and play local music without manually copying QML/Python files. Existing source
launches, history, favorites and playlists continue to work.

## Approved decisions

- MIT license for this project's own code and assets; bundled components retain
  their own licenses and source/provenance notices.
- Configuration is `${XDG_CONFIG_HOME:-~/.config}/quickshell-music/config.toml`.
- Setup completion is recorded in that file. Missing/deleted config opens setup;
  cancelled or failed setup does not mark completion or discard prior user data.
- GitHub Actions builds a versioned AppImage artifact. Writing the workflow does
  not authorize a public release, repository visibility change, or CI dispatch.
- Bundle a matching Quickshell/Qt runtime and Python, avoiding host Qt ABI coupling.
- Bundle MPD and offer a separate per-user service without sudo. Setup also
  supports an existing MPD. User explicitly selected this option.
- Managed MPD uses its own state and unit, binds loopback on port 6601 by default,
  and persists playback after the window closes. It never alters an existing MPD.
- AppImage setup offers an installed copy/menu entry; managed service requires a
  stable installed copy. Download import remains disabled unless explicitly enabled.
- One implementation writer in isolated branch/worktree `feat/appimage-setup`.

## Implementation

1. Shared typed/validated TOML settings, atomic initial save, explicit legacy
   environment compatibility, and configuration-aware playlist/download paths.
2. Launcher plus themed setup component with diagnostics, explicit save/cancel,
   and standalone/scratchpad/bar/overlay modes using one configuration source.
3. MPD provisioning according to the user's choice, isolated from existing MPD
   and music state, with visible process ownership and failure handling.
4. Reproducible AppDir/AppImage recipe and GitHub Actions build/test artifact job;
   pinned runtime/tool provenance, notices and bundled dependencies.
5. Update README and approved companions for AppImage setup and source use.

## Acceptance checks

- Missing config requests setup; completed config starts player; deleting config
  requests setup again without removing history/playlists. Invalid config is
  diagnosed and never silently replaced.
- Setup can select a music directory and MPD connection, verifies connection,
  writes config atomically, and preserves settings through subsequent launches.
- Existing MPD_MUSIC_DIR/MPD_PORT source integrations remain compatible.
- Custom playlist paths round-trip relative M3U8 entries; import remains opt-in
  and preserves baseline exclusions and no-overwrite moves.
- Headless component tests and inspected demo screenshots verify setup layout;
  no foreground windows or automatic installation against the user's desktop.
- Full Python and QML checks pass once on final integrated candidate.
- AppImage smoke test in a clean home/container, with matching bundled Qt and no
  installed Quickshell/Python requirement. Background services are cleaned up.
- Independent review covers config creation, migration, MPD provisioning and
  recovery; verify and disposition every finding before delivery.

## Problems

- Context7 quota is exhausted in this thread. Consult official upstream docs and
  installed interfaces for new Qt/packaging APIs; record the versions used.
- Host Quickshell reports a Qt build/runtime mismatch; app packaging must use its
  own matching Qt. Existing runtime remains untouched during implementation.
- Docker is available and stores its data on Development storage. Any heavy
  container build must be coordinated and resource limited with t3-build and
  explicit container memory/CPU limits.
- Public publication/repository visibility and release dispatch remain outside
  this implementation's authorized external effects.

## Verification and review

- Settings: 7 focused checks passed. Setup: 7 passed, including a fail-before /
  pass-after regression for a changed Downloads folder. Deployment: 6 passed,
  including real private MPD startup/reconfiguration and installation ownership.
- Existing library/history focused checks: 12 passed after the baseline update.
- Setup QML component: layout, form payload, retry and invalid-config checks
  passed offscreen. Inspected demo screenshot saved as docs/images/setup.png.
- Independent round 1 by GPT Sol: accepted two reproduced findings. Changing an
  import source now captures a source-bound baseline with rollback; icon writes
  validate ownership and uninstall checks its installed hash. Both regression
  tests failed before their fixes and passed afterward.
- Docker resource limits verified on the actual cgroup: 8 GiB memory.max and
  cpu.max 400000/100000. Docker's systemd driver refused the nested shared slice
  path, so the launcher plus explicit container limits bound packaging instead.
- Packaging build corrections so far: CLI11/libdrm build prerequisites,
  Quickshell Hyprland IPC dependency on foreign-toplevel support, actual target
  location src/quickshell and PipeWire client configuration package.
- Additional real-MPD queue preservation regression failed before adding stopped
  database/state/sticker snapshots and passed afterward. Deployment now 7 passed.
- Settings now 8 passed, including a running importer observing disable/deletion.
- Independent fresh-context round 2 by GPT Sol found no unresolved blockers in
  the accepted fixes, queue snapshot recovery or their direct regressions. It
  was read-only, did not rerun checks and excluded packaging.
- Final integrated source passed all 47 Python tests and 22 QML tests in Ubuntu
  24.04 with the packaged Qt 6.8.3. Reused these results for packaging-only edits.
- Built the 0.1.0 x86-64 AppImage. Packaged QML/Quickshell startup, MPD, Python,
  setup persistence, config reload and opt-in import passed the artifact smoke.
- Repeated that artifact smoke in fresh Ubuntu 24.04 with no installed Python,
  Quickshell or MPD; only host graphics runtime libraries were installed. Passed.
- GitHub Actions workflow was written but not dispatched. Public release still
  requires inventory/license review and desktop checks for systemd user startup,
  physical PipeWire audio, compositor placement and scratchpad behavior.
