# Publishing on F-Droid

## Borja · Apps

The [personal F-Droid repository](https://github.com/borborborja/fdroid)
indexes the original signed phone and Wear OS APKs from a stable GitHub
Release. Publish both together with the same version name, application ID
and signing certificate. Use distinct version codes so both variants are
available. See the [catalog maintenance guide](https://github.com/borborborja/fdroid/blob/main/MANTENIMIENTO.md)
for the local signing and verification steps.

## Upstream recipe

This repo is set up to be buildable by the F-Droid build server with no
local secrets. Follow the checklist below to submit.

## What's in the repo

- `metadata/com.bor_devs.shoplist.yml` — F-Droid build recipe template.
  Copy it into `fdroiddata/metadata/` when opening the merge request.
- `fastlane/metadata/android/{en-US,es-ES,ca}/` — store listing texts,
  icon, and per-version changelog. F-Droid auto-imports these.
- `app/keystore.properties` is **gitignored** and only used for local
  signing. F-Droid signs its own builds with the F-Droid key, so the
  recipe explicitly removes the file before building (`rm:` in the YAML).

## Pre-submit checklist

- [x] FOSS license present (`LICENSE`, MIT).
- [ ] Check the build dependencies against upstream policy. The watch
      companion uses the Google Play services Data Layer.
- [x] No tracking / analytics SDKs.
- [x] No hard-coded secrets in committed files.
- [x] `applicationId` (`com.bor_devs.shoplist`) is unique and stable.
- [x] Repo URL, issue tracker and changelog are public.
- [ ] Use a published Git tag matching the version in the recipe.
- [ ] Add 2–8 phone screenshots under
      `fastlane/metadata/android/en-US/images/phoneScreenshots/`
      (PNG, 1080×1920 or similar, named `01_*.png`, `02_*.png`, …).
- [ ] Re-render the launcher icon if you changed the SVG
      (`app/src/main/res/branding/icon*.svg`).

## How F-Droid will build it

1. F-Droid clones the repo at the tag in the recipe and builds from `android/`.
2. Removes `android/app/keystore.properties` (so the `if (keystorePropsFile.exists())`
   branch in `build.gradle.kts` is skipped — no signing config is added,
   F-Droid signs the APK with its own key).
3. Runs `./gradlew assembleRelease`.
4. Selects the phone APK from `app/build/outputs/apk/release/` and signs it with the
   F-Droid release key.

## Submit

1. Fork https://gitlab.com/fdroid/fdroiddata
2. Copy `metadata/com.bor_devs.shoplist.yml` into the fork's
   `metadata/` directory.
3. Run `fdroid readmeta` and `fdroid lint com.bor_devs.shoplist`
   to verify locally (optional but recommended).
4. Open a merge request titled `New app: Haul`.

## Reproducible builds (optional, recommended)

For [Reproducible Builds](https://f-droid.org/docs/Reproducible_Builds/),
ensure:

- The build is deterministic (no embedded timestamps in resources).
- The same source at the same tag produces a byte-identical unsigned APK.

Once F-Droid confirms reproducibility, the app gets a green "Built and
signed by the developer" badge — at which point you can also upload your
own signed APKs to GitHub Releases and F-Droid will verify them match.
