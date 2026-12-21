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

Manual run 50705230427 compiled Quickshell, then failed repeat-one history accounting in the real MPD test; 46 other Python tests passed. Three isolated Ubuntu repeat runs and a repeat within the full sequence passed. The diagnostic full-suite container lacked fuser, causing unrelated import failures; correct its dependency list before using its full-suite result. Investigating elapsed-position sampling before retrying. The draft remains unpublished with no assets.

The release retry entrypoint rejected unpublished drafts, although publication can resume them. It now accepts only an absent release or a draft, retains the explicit tag replacement flag and exact remote lease, and stops on published releases or API failure. Independent read-only review found no blockers. Real local Git fixtures verify retry and refusal paths.

Corrected Ubuntu verification passed all 52 Python tests. Repeat-one also passed three isolated runs, two favorite/seek variants and a fast-storage variant. The original CI failure remains unreproduced; do not claim a playback fix. Added before/after history samples to this isolated integration test's stderr to diagnose any recurrence, without changing assertions or app logic. Python checks now run before Quickshell compilation to stop failed attempts sooner.
