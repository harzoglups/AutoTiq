# Release Guide

AutoTiq is distributed through Google Play. GitHub releases only record what changed in each version.

## Why GitHub releases have no APK

Google Play re-signs the app with Google's app signing key; the upload key in `keystore.properties` only
signs the AAB sent to Play. An APK built on GitHub (or locally) therefore has another signature: it cannot
update a Play Store install, and Play cannot update it. The APKs once attached to old releases were also signed
with a throwaway debug key per build and are no longer offered; the README explains how to move to Play.

## Releasing a version

1. Bump `versionCode` and `versionName` in `app/build.gradle.kts` and commit
   (`chore: bump version to X.Y.Z`).
2. Build the signed AAB (`./gradlew bundleRelease`, or `./scripts/build/build-play-store.sh`) and publish it on
   Google Play (internal testing first, then production).
3. Tag the commit that was built, once the version is live:
   ```bash
   git tag -a vX.Y.Z -m "AutoTiq X.Y.Z"
   git push origin vX.Y.Z
   ```
4. The **Release on Tag** workflow (`.github/workflows/release-on-tag.yml`):
   - fails if the tag does not match `versionName` (it never rewrites the version);
   - runs the unit tests and a debug build;
   - creates a **draft** release with the commits since the previous tag, grouped by type, and a Google Play link.
5. Read the draft on the GitHub Releases page and publish it.

## Troubleshooting

- **"Tag vX.Y.Z does not match versionName"**: the tag is on the wrong commit or the version was not bumped.
  Delete the tag (`git tag -d vX.Y.Z` and `git push origin :refs/tags/vX.Y.Z`), fix, and tag again.
- **A release already exists for the tag**: delete the draft on GitHub, then re-run the workflow.
