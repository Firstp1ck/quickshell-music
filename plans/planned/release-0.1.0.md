# Release 0.1.0

Publish the approved first release with dependency sources packaged alongside the AppImage in one archive. Keep repository visibility unchanged.

- Fix two-CPU hosted-runner bounds and compiler workers.
- Add documented tag publication, release notes and bundle checksums.
- Reuse unchanged 47 Python/22 QML results; run focused packaging checks and verify the manually dispatched main build.
- Merge verified candidate, tag v0.1.0 and manually dispatch on main through scripts/release.sh, monitor publication and verify assets.

## Problems

The original PR build failed before starting its container because --cpus=4 exceeded the private runner's two CPUs. There was no publication procedure; the user approved v0.1.0 and requires dependency sources in the same package.

User correction: AppImage builds must be manual on main only. Removed PR, push and tag triggers and cancelled the obsolete PR run.

Manual run 50705019509 failed before building: persist-credentials=false meant a later private git fetch lacked authentication. Fetch history/tags within authenticated checkout instead. No release or draft exists; the unpublished tag will be moved with an exact lease to include this fix.
