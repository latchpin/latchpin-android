#!/usr/bin/env bash
# Latchpin offline release helper. Never source this file.
set -euo pipefail
umask 077
export LC_ALL=C
unset JAVA_TOOL_OPTIONS JDK_JAVA_OPTIONS _JAVA_OPTIONS CLASSPATH JAVA_OPTS
alias_name=latchpin-release
app_id=dev.latchpin.android
usage() {
    cat <<'HELP'
Usage: bash latchpin-sign.sh COMMAND [flags]
  doctor    Check offline readiness, executable paths and versions
  stage     --apk UNSIGNED.apk --version NAME --code NUMBER --out NEW_INPUT_DIRECTORY
  generate  --out NEW_PRIVATE_DIRECTORY
  check-key --keystore FILE.p12 --cert-sha256 HEX
  inspect   --apk FILE.apk
  sign      --apk UNSIGNED.apk --sha256 HEX --version NAME --code NUMBER
            --keystore FILE.p12 --cert-sha256 HEX --out NEW_PUBLIC_DIRECTORY
  verify    --apk SIGNED.apk --version NAME --code NUMBER --cert-sha256 HEX

Hashes are 64 hex digits without separators. Pin the unsigned APK digest and
the SHA-256 fingerprint of the DER signing certificate independently.
Use a trusted PATH with keytool, java, apksigner, aapt2 and zipalign.
Run key operations offline in a private terminal. No passwords in flags.
generate creates a private PKCS#12 file plus its public certificate.
sign outputs only the signed APK, public certificate and SHA256SUMS.
HELP
}
die() { printf 'Error: %s\n' "$*" >&2; exit 1; }
cmd=${1:-}
case "$cmd" in
    doctor) required='' ;;
    stage) required='apk version code out' ;;
    generate) required='out' ;;
    check-key) required='keystore cert_sha256' ;;
    inspect) required='apk' ;;
    sign) required='apk sha256 version code keystore cert_sha256 out' ;;
    verify) required='apk version code cert_sha256' ;;
    -h|--help|help) usage; exit 0 ;;
    *) usage >&2; exit 2 ;;
esac
shift
unset apk sha256 version code keystore cert_sha256 out
while (($#)); do
    case "$1" in
        -h|--help) usage; exit 0 ;;
        --apk|--sha256|--version|--code|--keystore|--cert-sha256|--out)
            flag=${1#--}; flag=${flag//-/_} ;;
        *) die "Unknown flag" ;;
    esac
    [[ " $required " == *" $flag "* ]] || die "Unexpected flag for $cmd: $1"
    [[ -z ${!flag:-} ]] || die "Duplicate flag: $1"
    [[ $# -ge 2 && -n $2 && $2 != -* ]] || die "Missing value for $1"
    printf -v "$flag" '%s' "$2"
    shift 2
done
for flag in $required; do
    [[ -n ${!flag:-} ]] || die "Missing --${flag//_/-}"
done
digest() { sha256sum < "$1" | cut -c1-64; }
normalize() {
    [[ "$1" =~ ^[A-Fa-f0-9]{64}$ ]] || die "Invalid SHA-256"
    printf %s "$1" | tr A-F a-f
}
if [[ -n ${out:-} ]]; then
    [[ ! -e $out && ! -L $out ]] || die "Output already exists"
fi
if [[ -n ${version:-} ]]; then
    [[ $version =~ ^[A-Za-z0-9][A-Za-z0-9._+-]*$ && $code =~ ^[1-9][0-9]*$ ]] || die "Invalid version or code"
    for tool in aapt2 apksigner zipalign; do
        command -v "$tool" >/dev/null || die "Missing $tool"
    done
fi
if [[ -n ${cert_sha256:-} ]]; then cert_sha256=$(normalize "$cert_sha256"); fi
if [[ -n ${sha256:-} ]]; then sha256=$(normalize "$sha256"); fi
if [[ $cmd == generate || $cmd == sign || $cmd == check-key || $cmd == doctor ]]; then
    [[ $cmd == doctor || ( -t 0 && -t 1 ) ]] || die "Use a private interactive terminal"
    # Secondary Linux tripwire. The operator must select Tails Offline Mode.
    if [[ $(uname -s) == Linux ]]; then
        links=$(ip -o link show up) || die "Cannot check interfaces"
        [[ -z $(printf '%s\n' "$links" | awk '$2 != "lo:" && NF') ]] || die "Non-loopback interface up. Stop and boot offline."
    else
        echo 'Warning: Linux link check unavailable. Use offline Tails for production.' >&2
    fi
    command -v keytool >/dev/null || die "Missing keytool"
fi
if [[ $cmd == doctor ]]; then
    for tool in keytool java apksigner aapt2 zipalign python3 sha256sum; do
        command -v "$tool" || die "Missing $tool"
    done
    java -version
    keytool -help >/dev/null 2>&1
    apksigner version
    aapt2 version
    python3 -I -c 'import zipfile'
    align_help=$(zipalign 2>&1 || true)
    [[ $align_help == *"-P <pagesize_kb>"* ]] || die "Need zipalign with -P support"
    printf 'Temporary directory: %s\n' "${TMPDIR:-/tmp}"
    exit 0
fi
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
trap 'exit 1' HUP INT TERM

read_cert() {
    keytool -exportcert -alias "$alias_name" -storetype PKCS12 -keystore "$1" -file "$tmp/latchpin-release.der"
    fingerprint=$(digest "$tmp/latchpin-release.der")
    printf 'Certificate SHA-256: %s\n' "$fingerprint"
}
if [[ $cmd == generate ]]; then
    keytool -genkeypair -keystore "$tmp/latchpin-release.p12" -storetype PKCS12 \
        -alias "$alias_name" -keyalg RSA -keysize 4096 -validity 18263 \
        -dname 'CN=Latchpin,O=Latchpin'
    read_cert "$tmp/latchpin-release.p12"
    mkdir "$out"
    cp "$tmp/latchpin-release.der" "$tmp/latchpin-release.p12" "$out/"
    printf 'PRIVATE directory created: %s\n' "$out"
    exit 0
fi
if [[ -n ${keystore:-} ]]; then
    [[ -f $keystore && ! -L $keystore ]] || die "Expected a regular PKCS#12 file"
    cp "$keystore" "$tmp/key.p12"
fi
check_key() {
    read_cert "$tmp/key.p12"
    [[ $fingerprint == "$cert_sha256" ]] || die "Wrong signing certificate"
}
if [[ $cmd == check-key ]]; then
    check_key
    # Exercise the private key, not just the public certificate in the store.
    keytool -certreq -storetype PKCS12 -keystore "$tmp/key.p12" -alias "$alias_name" -file "$tmp/check.csr"
    echo 'Certificate matches and private key is usable.'
    exit 0
fi

[[ -f $apk && ! -L $apk ]] || die "Expected a regular APK"
cp "$apk" "$tmp/input.apk"
actual=$(digest "$tmp/input.apk")
printf 'Input SHA-256: %s\n' "$actual"
if [[ $cmd == sign ]]; then
    [[ $actual == "$sha256" ]] || die "Wrong unsigned APK digest"
fi
badging=$(aapt2 dump badging "$tmp/input.apk")
printf '%s\n' "$badging" | sed -n '1,3p'
if [[ $cmd == inspect ]]; then exit 0; fi
[[ $badging == "package: name='$app_id' versionCode='$code' versionName='$version'"* ]] || die "Wrong package or version"
if grep -q '^application-debuggable' <<< "$badging"; then die "Debuggable APK"; fi
zipalign -c -P 16 4 "$tmp/input.apk" || die "APK is not aligned"
verify_signature() {
    local report signer
    report=$(apksigner verify --verbose --print-certs "$1") || die "APK signature verification failed"
    printf '%s\n' "$report"
    signer=$(sed -nE 's/^Signer #[0-9]+ certificate SHA-256 digest: ([0-9a-fA-F]+)$/\1/p' <<< "$report")
    [[ $signer == "$cert_sha256" ]] || die "Expected exactly one matching signer"
}
if [[ $cmd == verify ]]; then
    verify_signature "$tmp/input.apk"
    exit 0
fi
# Reject JAR signatures and APK signing blocks, including damaged signatures.
python3 -I - "$tmp/input.apk" <<'PY'
from pathlib import Path
import sys, zipfile
apk = Path(sys.argv[1])
with zipfile.ZipFile(apk) as z:
    names = z.namelist()
    if len(set(names)) != len(names) or "AndroidManifest.xml" not in names:
        sys.exit("Invalid APK")
    if any(n.upper().startswith("META-INF/") and n.upper().endswith((".RSA",".DSA",".EC",".SF")) for n in names):
        sys.exit("JAR signature already present")
    with apk.open("rb") as f:
        f.seek(z.start_dir - 16)
        if f.read(16) == b"APK Sig Block 42":
            sys.exit("APK signing block already present")
PY
if [[ $cmd == stage ]]; then
    mkdir "$out"
    cp "$tmp/input.apk" "$out/app-release-unsigned.apk"
    printf '%s  app-release-unsigned.apk\n' "$actual" > "$out/SHA256SUMS"
    (cd "$out" && sha256sum -c SHA256SUMS)
    printf 'Transfer directory: %s\n' "$out"
    exit 0
fi
check_key
file="Latchpin-$version.apk"
apksigner sign --ks "$tmp/key.p12" --ks-type PKCS12 --ks-key-alias "$alias_name" \
    --v4-signing-enabled false --out "$tmp/$file" "$tmp/input.apk"
verify_signature "$tmp/$file"
zipalign -c -P 16 4 "$tmp/$file"
(cd "$tmp" && sha256sum "$file" latchpin-release.der > SHA256SUMS)
mkdir "$out"
cp "$tmp/$file" "$tmp/latchpin-release.der" "$tmp/SHA256SUMS" "$out/"
(cd "$out" && sha256sum -c SHA256SUMS)
printf 'Verified release files: %s\n' "$out"
