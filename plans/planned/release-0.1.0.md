# Release 0.1.0

Publish the approved first release with dependency sources packaged alongside the AppImage in one archive. Keep repository visibility unchanged.

- Fix two-CPU hosted-runner bounds and compiler workers.
- Add documented tag publication, release notes and bundle checksums.
- Reuse unchanged 47 Python/22 QML results; run focused packaging checks and verify PR CI.
- Merge verified candidate, tag v0.1.0 through scripts/release.sh, monitor publication and verify assets.

## Problems

The original PR build failed before starting its container because --cpus=4 exceeded the private runner's two CPUs. There was no publication procedure; the user approved v0.1.0 and requires dependency sources in the same package.
