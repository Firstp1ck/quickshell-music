# GitHub releases

Releases use the version in `quickshell/music/version.py` and a matching `vX.Y.Z` tag. Publication does not change repository visibility.

1. Update the version, user documentation and `releases/vX.Y.Z.md`. Review generated dependency notices and source provenance. Record any remaining desktop compatibility limits in the notes.
2. Pass local affected checks and the PR AppImage workflow. Merge the verified candidate to `main`.
3. From a clean checkout of that exact main commit, run `bash scripts/release.sh vX.Y.Z`. The script checks the version, notes, branch and remote tag before pushing an annotated tag. Never replace a published tag.
4. Follow the tag's AppImage workflow through publication. On a failure, read the failing job logs and fix the cause before retrying. Published versions require a new version; an unpublished failed build may be retried without moving its tag.
5. Verify the release contains the versioned `.tar` bundle and its `.sha256`. The bundle includes the executable AppImage, matching dependency sources and checksums for both. Verify the downloaded checksum before use.

The workflow builds on two CPUs with 5 GiB of container memory, runs source tests and packaged smoke checks, then creates the release. `packaging/publish-release.sh` refuses to replace a published release and can resume an unpublished draft. Pull requests and manual branch builds only upload temporary Actions artifacts.

The first release is `v0.1.0`. Source checks and headless smoke checks passed locally; manual desktop/audio limitations remain documented in its release notes.
