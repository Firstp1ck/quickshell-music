# GitHub releases

Releases use the version in `quickshell/music/version.py` and a matching `vX.Y.Z` tag. Publication does not change repository visibility.

1. Update the version, user documentation and `releases/vX.Y.Z.md`. Review generated dependency notices and source provenance. Record any remaining desktop compatibility limits in the notes.
2. Pass local affected checks. Merge the verified candidate to `main`; pull requests do not start AppImage builds.
3. From a clean checkout of that exact main commit, run `bash scripts/release.sh vX.Y.Z`. The script checks the version, notes, branch and remote tag before pushing an annotated tag and manually dispatching `appimage.yml` on `main`. Never replace a published tag.
4. Follow the manually dispatched AppImage workflow through publication. On a failure, read the failing job logs and fix the cause before retrying. Published versions require a new version; an unpublished failed build may be retried without moving its tag.
5. Verify the release contains the versioned `.AppImage` and `.tar` bundle, each with a `.sha256` file. The bundle includes the same AppImage, matching dependency sources and checksums for both. Verify the downloaded checksum before use.

The workflow builds on two CPUs with 5 GiB of container memory, runs source tests and packaged smoke checks, then creates the release. `packaging/publish-release.sh` refuses to replace a published release and can resume an unpublished draft. The only trigger is `workflow_dispatch` on `main`, with the existing `release_tag` input. The workflow checks that this tag points to the dispatched main commit; PRs, pushes and tag creation never start builds. To retry an unpublished failed release, dispatch the workflow on `main` with the same tag, provided main still points at that release commit.

The first release is `v0.1.0`. Source checks and headless smoke checks passed locally; manual desktop/audio limitations remain documented in its release notes.

If a failed release requires a new main commit, use `bash scripts/release.sh vX.Y.Z --replace-unpublished-tag`. It refuses published releases and replaces the unpublished tag with an exact remote lease before manually dispatching main. An existing draft and its notes stay in place until publication. Never use this for a published version.
