#!/usr/bin/env bash
# Local rehearsal only. Uses a throwaway key, a pseudo-terminal and no real secrets.
set -euo pipefail
umask 077
cd "$(dirname "$0")/.."
apk=app/build/outputs/apk/release/app-release-unsigned.apk
debug=app/build/outputs/apk/debug/app-debug.apk
script="$PWD/tools/latchpin-sign.sh"
[[ -s $script ]] || { echo "Missing signing tool" >&2; exit 1; }
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
export tmp
interactive() {
  expect -f - "$script" "$@" <<'TCL'
log_user 0
set timeout 120
spawn -noecho bash {*}$argv
expect {
    -nocase -re {(password|new password|re-enter new password)[^\r\n]*: *$} {
        send -- "Disposable-TEST-only-8127\r"
        exp_continue
    }
    timeout {exit 3}
    eof {exit [lindex [wait] 3]}
}
TCL
}
reject() {
  if "$@" >"$tmp/rejected.log" 2>&1; then echo "Unexpected success: $*" >&2; exit 1; fi
}
bash "$script" --help >/dev/null
bash "$script" doctor
bash "$script" inspect --apk "$apk"
reject bash "$script" generate --password no
interactive generate --out "$tmp/keys"
key="$tmp/keys/latchpin-release.p12"
[[ -s $key ]]
reject interactive generate --out "$tmp/keys"
cert=$(sha256sum "$tmp/keys/latchpin-release.der" | cut -c1-64)
interactive check-key --keystore "$key" --cert-sha256 "$cert"
bad=$(printf '%064d' 0)
reject interactive check-key --keystore "$key" --cert-sha256 "$bad"
hash=$(sha256sum "$apk" | cut -c1-64)
version=$(aapt2 dump badging "$apk" | sed -n "s/^package: .*versionName='\([^']*\)'.*/\1/p")
code=$(aapt2 dump badging "$apk" | sed -n "s/^package: .*versionCode='\([0-9]*\)'.*/\1/p")
info=(--version "$version" --code "$code")
bash "$script" stage --apk "$apk" "${info[@]}" --out "$tmp/input"
(cd "$tmp/input" && sha256sum -c SHA256SUMS)
cmp "$tmp/input/app-release-unsigned.apk" "$apk"
reject bash "$script" stage --apk "$debug" "${info[@]}" --out "$tmp/not-release"
sign=(sign --keystore "$key" --cert-sha256 "$cert" "${info[@]}" --out "$tmp/out")
reject interactive "${sign[@]}" --apk "$apk" --sha256 "$bad"
reject interactive "${sign[@]}" --apk "$debug" --sha256 "$(sha256sum "$debug"|cut -c1-64)"
[[ ! -e $tmp/out ]]
interactive "${sign[@]}" --apk "$apk" --sha256 "$hash"
signed="$tmp/out/Latchpin-$version.apk"
(cd "$tmp/out" && sha256sum -c SHA256SUMS)
bash "$script" verify --apk "$signed" --cert-sha256 "$cert" "${info[@]}"
reject bash "$script" verify --apk "$signed" --cert-sha256 "$bad" "${info[@]}"
reject bash "$script" verify --apk "$signed" --cert-sha256 "$cert" --version invalid --code "$code"
reject bash "$script" verify --apk "$signed" --cert-sha256 "$cert" --code 99999999 --version "$version"
reject interactive "${sign[@]}" --apk "$apk" --sha256 "$hash"
reject interactive sign --keystore "$key" --cert-sha256 "$cert" "${info[@]}" --out "$tmp/second" --apk "$signed" --sha256 "$(sha256sum "$signed"|cut -c1-64)"
[[ ! -e $tmp/second && ! -e $tmp/out/latchpin-release.p12 ]]
printf 'tamper' >> "$signed"
reject bash "$script" verify --apk "$signed" --cert-sha256 "$cert" "${info[@]}"
echo "Offline signing rehearsal passed."
