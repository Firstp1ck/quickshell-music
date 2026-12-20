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
- MPD belongs in the easy setup path. Provisioning choice is pending user input:
  bundled private user service versus confirmed distribution package installation.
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

Pending implementation.
