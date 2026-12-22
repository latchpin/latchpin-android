# Contributing to Latchpin

The 1.0 feature freeze is active. Please focus changes on defects, tests, documentation and release preparation. Discuss new features in [GitHub Issues](https://github.com/latchpin/latchpin-android/issues). Follow [SECURITY.md](SECURITY.md) for sensitive reports.

1. Read the [README](README.md) and [privacy policy](PRIVACY.md).
2. Reproduce defects with synthetic inputs on a disposable emulator. Write a failing test first. Keep personal devices, credentials, recordings and real alert destinations out of fixtures.
3. Preserve explicit user initiation, visible monitoring, Android permission checks and encrypted-only Matrix delivery. Keep the five coverage requirements at 100%.
4. Run the checks below. Include the failure scenario, test results, and any hardware limitations in the pull request. Never commit signing keys or local environments.

Original project code uses [GPL-3.0-only](LICENSE). Document the source and license of any new dependency or asset.

## Checks

Use JDK 21, Android SDK Platform 37.0 and Build Tools 36.0.0. From the project root, run

```sh
./gradlew verifyCoverage lintDebug assembleDebug assembleDebugAndroidTest assembleRelease
python3 .github/check_unsigned_apk.py app/build/outputs/apk/release/app-release-unsigned.apk
python3 -B -m unittest discover -s .github -p 'test_*.py'
```

The coverage badge shows the lowest percentage across lines, branches, instructions, methods and classes. Only generated Room implementations are excluded. After a successful coverage run, refresh the badge with `python3 .github/coverage_badge.py > .github/coverage.svg`.

For the full device suite, start a fresh API 37 emulator with no screen lock or previous installation, cameras disabled and host audio off. Run `python3 -B .github/device_suite.py emulator-5582` with its actual emulator serial. The harness supplies synthetic migration and recovery fixtures and checks that missing fixtures are reported.

The [F-Droid workflow](.github/workflows/fdroid.yml) scans the source and unsigned APK. On published releases it also checks the signed APK against the pinned certificate and rebuilt APK. Use the metadata draft from the exact release tag and verify the signed APK before publication.
