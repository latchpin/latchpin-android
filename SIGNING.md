# Latchpin APK signing on offline Tails

**Release identity** — `dev.latchpin.android` is reserved here for the planned `latchpin.dev` domain. Confirm ownership before publishing. The debug ID is `dev.latchpin.android.debug`. The Kotlin namespace stays `app.latchpin.android`. Earlier APKs with the old IDs remain separate installations. Their private data, permissions, accounts and keys stay there. Keep them installed until you have reviewed your history.

This procedure is for developer-signed APKs, including the [F-Droid reproducible build route](https://f-droid.org/docs/Reproducible_Builds/). F-Droid must independently reproduce the APK to distribute it with your signature. Coordinate that route before the first production release. An APK signed with an unrelated F-Droid key would have a different update identity.

## Quick reference

Use [the signing helper](tools/latchpin-sign.sh) with Bash. `--help` lists all options. Output directories must be new. Use regular files and simple ASCII paths.

| Command | Where | Required flags |
| --- | --- | --- |
| `doctor` | Offline Tails | None. Checks tools, Linux interfaces and alignment support |
| `generate` | Offline Tails, once | `--out` private directory |
| `check-key` | Offline Tails | `--keystore`, `--cert-sha256` |
| `stage` | Build machine | `--apk`, `--version`, `--code`, `--out` |
| `inspect` | Either | `--apk` prints identity and digest only |
| `sign` | Offline Tails | `--apk`, `--sha256`, `--version`, `--code`, `--keystore`, `--cert-sha256`, `--out` |
| `verify` | Either | `--apk`, `--version`, `--code`, `--cert-sha256` |

Use the **unsigned APK digest** for `--sha256`. Use the **certificate fingerprint** for `--cert-sha256`, the SHA-256 of the public DER certificate. Both take 64 hex digits without colons. Keep the fingerprint in a trusted release record separate from the transfer drive. The signed APK has a third, different digest in the output SHA256SUMS.

## Prepare before any keys exist

1. Prepare a verified [Tails USB](https://tails.net/install/index.en.html) and a trusted offline tools kit. Keep the signing key and backups on dedicated [LUKS-encrypted volumes](https://tails.net/doc/encryption_and_privacy/encrypted_volumes/index.en.html). Use separate drives for unsigned input and signed output. Only those transfer drives travel between environments.
2. On a trusted Linux x86-64 machine, obtain a Linux x86-64 JDK 21 and the complete Android SDK Build Tools 36.0.0 directory. Use [SDK Manager](https://developer.android.com/tools/sdkmanager) with `sdkmanager 'build-tools;36.0.0'`. A macOS SDK contains incompatible executables. Keep the whole directory, including libraries, and preserve executable bits using an archive. Include the reviewed signing script. Verify vendor downloads and pin hashes of the tool archives and helper independently before loading them. Never execute a script supplied alongside an untrusted APK.
3. Boot Tails, select [Offline Mode](https://tails.net/doc/first_steps/welcome_screen/index.en.html), unplug Ethernet and keep Persistent Storage locked. Check the clock before generating a certificate. Copy the verified tools into the temporary home directory. No network, Gradle, Android Studio, repository clone or GitHub login is needed on Tails. Use an ordinary terminal as the Tails user.
4. Arrange extracted tools as shown and run this setup in each fresh Tails session. Run the preflight **before** inserting a key drive.

```bash
umask 077
export JAVA_HOME="$HOME/tools/jdk-21"
export PATH="$JAVA_HOME/bin:$HOME/tools/build-tools/36.0.0:/usr/bin:/bin:/usr/sbin:/sbin"
export TMPDIR=/tmp
SIGN="$HOME/tools/latchpin-sign.sh"
bash "$SIGN" doctor
```

Expect Bash, Python 3, coreutils, iproute2, Java, keytool, aapt2, zipalign and apksigner. Check the printed paths. If anything is missing, stop and rebuild the tool kit without the key present. The Linux helper refuses key operations when it sees a non-loopback link up. This is an extra check. It cannot attest that the machine is trusted or permanently offline. On other systems the link check is unavailable.

## Generate and back up once

Use a dedicated offline session without APK transfer media. Run this command **once for the lifetime of the release identity**.

```bash
bash "$SIGN" generate --out "$HOME/new-key"
```

Keytool prompts directly for a strong, unique passphrase. Use long printable ASCII for reliable entry across keyboard layouts. Re-enter it at certificate export. The helper accepts no password flags. Keep the passphrase recoverable separately from the drives. Avoid shell tracing, clipboard history and recordings.

- `latchpin-release.p12` holds the RSA-4096 private key, alias `latchpin-release`. Keep it offline. Certificate subject is `CN=Latchpin,O=Latchpin`, validity 18,263 days.
- `latchpin-release.der` is public. Record its printed certificate SHA-256 separately. Never upload the private directory.
- Unlock each encrypted drive individually. Copy both files into a **new** directory on the working drive and two separately stored backups. Verify with `cmp` before ejecting. Example for one already mounted and unlocked drive, replacing the mount path with the one shown by Files.

```bash
DEST="/media/amnesia/KEY-A"
mountpoint -q "$DEST" && mkdir "$DEST/Latchpin" &&
  cp "$HOME/new-key/"latchpin-release.{p12,der} "$DEST/Latchpin/" &&
  cmp "$HOME/new-key/latchpin-release.p12" "$DEST/Latchpin/latchpin-release.p12" &&
  cmp "$HOME/new-key/latchpin-release.der" "$DEST/Latchpin/latchpin-release.der" &&
  sync && echo "Copy matches"
```

Eject and lock the drive. Reconnect each copy and test it before discarding the original session. Repeat a restore rehearsal in a fresh offline boot. Enter the independently recorded public fingerprint at the prompt.

```bash
read -r -p 'Certificate SHA-256: ' CERT
bash "$SIGN" check-key --keystore "$DEST/Latchpin/latchpin-release.p12" --cert-sha256 "$CERT"
```

This checks the certificate and exercises the private key with a temporary certificate request. It never submits that request. Keep a tested backup offsite. If a key is lost or compromised, pause publication. Replacing a key without an Android-compatible migration plan can break updates.

## Build and transfer each release

From the reviewed commit in a clean checkout on the build machine, use the normal project JDK and SDK. Adapt the example version name and code to the approved release. Record the Git commit and version independently.

```bash
export PATH="$ANDROID_HOME/build-tools/36.0.0:$PATH"
git rev-parse HEAD
./gradlew verifyCoverage lintDebug assembleDebug assembleDebugAndroidTest assembleRelease
APK=app/build/outputs/apk/release/app-release-unsigned.apk
python3 .github/check_unsigned_apk.py "$APK"
bash tools/latchpin-sign.sh stage --apk "$APK" --version 1.0.0-rc1 --code 16 --out ../latchpin-input
```

Compare the unsigned SHA-256 with a second clean build or the Build workflow for that exact commit. Investigate differences before signing. Copy only `latchpin-input` to the input drive. Carry the approved digest separately, for example on paper. A checksum delivered with the same file only detects accidental corruption.

## Sign each release

1. In a fresh offline session, run the setup and `doctor` above. Copy the unsigned APK to `$HOME/input.apk`, then eject the input drive. Check its hash against the independent record before inspecting it. Never install the APK on the signing machine.
2. Unlock the working key drive, copy only the PKCS#12 file to `$HOME/signing.p12`, eject and lock the key drive. Keep backups disconnected.
3. Run these commands. Enter only public hashes at the shell prompts and the passphrase at keytool and apksigner prompts. A failed check means stop.

```bash
read -r -p 'Approved unsigned APK SHA-256: ' HASH
read -r -p 'Trusted certificate SHA-256: ' CERT
bash "$SIGN" sign --apk "$HOME/input.apk" --sha256 "$HASH" \
  --version 1.0.0-rc1 --code 16 --keystore "$HOME/signing.p12" \
  --cert-sha256 "$CERT" --out "$HOME/release"
```

The helper checks a private copy, enforces the release ID and version, rejects debuggable or already signed input, checks alignment and checks the key fingerprint before signing. It uses [apksigner](https://developer.android.com/tools/apksigner) and verifies a single matching signer. The signature is embedded in the APK. No detached v4 file is required. Do not realign, repackage or modify the result.

4. Copy only the three files in `$HOME/release` to a new directory on the output drive. Expect `Latchpin-1.0.0-rc1.apk`, `latchpin-release.der` and `SHA256SUMS`. Verify the copy, sync, eject and fully shut down Tails before returning to the online machine. Do not suspend. Temporary files are removed on normal exit. Shutdown is part of the procedure.
5. On the upload machine, verify the transferred files using the independently recorded certificate fingerprint. Run from the repository with Build Tools on PATH. Substitute the actual release directory.

```bash
RELEASE=/path/to/copied/release
read -r -p 'Trusted certificate SHA-256: ' CERT
(cd "$RELEASE" && sha256sum -c SHA256SUMS) &&
  bash tools/latchpin-sign.sh verify --apk "$RELEASE/Latchpin-1.0.0-rc1.apk" \
    --version 1.0.0-rc1 --code 16 --cert-sha256 "$CERT"
```

Only after verification, attach those three public files to the matching GitHub release. Publish the certificate fingerprint in the release notes. Record the signed APK digest, unsigned digest, source commit, version code and tool versions. Keep a stable versioned download URL for F-Droid. No helper uploads, tags or publishes anything.

## Rehearsal and failure handling

Developers can run `bash tools/test-signing.sh` after assembling debug and release APKs with Build Tools, JDK and Expect on PATH. This test creates a disposable key with a known test password. Never distribute its output or use the test key for production. Linux requires an offline session for this test. Do the first Tails rehearsal with the real key drives disconnected.

If a command fails, treat any partial output as unusable. Keep the original private key safe, choose a new output directory and repeat the checks. A wrong signing fingerprint, unexpected version, unrecognized package, hash mismatch or failed backup restore needs investigation. Never delete an existing phone installation to resolve a signing conflict.
