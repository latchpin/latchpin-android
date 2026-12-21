# Contributing to Latchpin

The 1.0 feature freeze is active. Please focus changes on defects, tests, documentation and release preparation. Discuss new features in [GitHub Issues](https://github.com/latchpin/latchpin-android/issues). Follow [SECURITY.md](SECURITY.md) for sensitive reports.

1. Read the [developer guide](docs/development.md) and [privacy policy](PRIVACY.md).
2. Reproduce defects with synthetic inputs on a disposable emulator. Write a failing test first. Keep personal devices, credentials, recordings and real alert destinations out of fixtures.
3. Preserve explicit user initiation, visible monitoring, Android permission checks and encrypted-only Matrix delivery. Keep the five coverage requirements at 100%.
4. Run the checks in the developer guide. Include the failure scenario, test results, and any hardware limitations in the pull request. Never commit signing keys or local environments.

Original project code uses [GPL-3.0-only](LICENSE). Document the source and license of any new dependency or asset.
