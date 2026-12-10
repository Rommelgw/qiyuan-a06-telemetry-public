#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")"

if [[ $# -ne 1 || -z $1 ]]; then
    echo "Usage: A06_KEYSTORE=/path/release.p12 A06_KEY_ALIAS=release A06_KEYSTORE_PASSWORD=... $0 'Release notes'" >&2
    exit 64
fi

: "${ANDROID_SDK_ROOT:?Set ANDROID_SDK_ROOT}"
: "${A06_KEYSTORE:?Set A06_KEYSTORE}"
: "${A06_KEY_ALIAS:?Set A06_KEY_ALIAS}"
: "${A06_KEYSTORE_PASSWORD:?Set A06_KEYSTORE_PASSWORD}"

if [[ ! -f $A06_KEYSTORE ]]; then
    echo "Signing keystore not found: $A06_KEYSTORE" >&2
    exit 66
fi

notes=$1
update_dir=${A06_UPDATE_DIR:-/var/www/a06-update}
tools="$ANDROID_SDK_ROOT/build-tools/36.0.0"
apksigner="$tools/apksigner"

if [[ ! -x $apksigner ]]; then
    echo "apksigner not found: $apksigner" >&2
    exit 69
fi

python3 - "$notes" <<'PY'
import sys
if len(sys.argv[1]) > 4000:
    raise SystemExit("Release notes must contain at most 4000 characters")
PY

read -r version_code version_name < <(python3 - <<'PY'
import xml.etree.ElementTree as ET
root = ET.parse("AndroidManifest.xml").getroot()
android = "{http://schemas.android.com/apk/res/android}"
print(root.attrib[android + "versionCode"], root.attrib[android + "versionName"])
PY
)

if ! [[ $version_code =~ ^[1-9][0-9]*$ && $version_name =~ ^[0-9]+(\.[0-9]+)+$ ]]; then
    echo "Invalid version in AndroidManifest.xml" >&2
    exit 65
fi

./build.sh
unsigned="build/qiyuan-a06-telemetry-unsigned.apk"
if [[ ! -f $unsigned ]]; then
    echo "Build did not produce $unsigned" >&2
    exit 70
fi

mkdir -p -- "$update_dir"
stage=$(mktemp -d "$update_dir/.publish.XXXXXX")
trap 'rm -rf -- "${stage:-}"' EXIT

signed="$stage/qiyuan-a06-telemetry-$version_name.apk"
key_pass_args=()
if [[ -n ${A06_KEY_PASSWORD:-} ]]; then
    key_pass_args=(--key-pass env:A06_KEY_PASSWORD)
fi
"$apksigner" sign --ks "$A06_KEYSTORE" --ks-key-alias "$A06_KEY_ALIAS" --ks-pass env:A06_KEYSTORE_PASSWORD "${key_pass_args[@]}" --out "$signed" "$unsigned"
"$apksigner" verify --verbose --print-certs "$signed"

apk_name=$(basename "$signed")
apk_bytes=$(stat -c%s "$signed")
sha256=$(sha256sum "$signed" | awk '{print $1}')
manifest="$stage/manifest.json"
VERSION_CODE="$version_code" VERSION_NAME="$version_name" APK_NAME="$apk_name" APK_BYTES="$apk_bytes" SHA256="$sha256" RELEASE_NOTES="$notes" python3 - "$manifest" <<'PY'
import json
import os
import sys

payload = {
    "version_code": int(os.environ["VERSION_CODE"]),
    "version_name": os.environ["VERSION_NAME"],
    "apk_url": "https://info.n0d3.lol/a06-update/" + os.environ["APK_NAME"],
    "apk_bytes": int(os.environ["APK_BYTES"]),
    "sha256": os.environ["SHA256"],
    "release_notes": os.environ["RELEASE_NOTES"],
}
with open(sys.argv[1], "w", encoding="utf-8") as output:
    json.dump(payload, output, ensure_ascii=False, separators=(",", ":"))
    output.write("\n")
PY

chmod 0644 "$signed" "$manifest"
mv -f -- "$signed" "$update_dir/$apk_name"
mv -f -- "$manifest" "$update_dir/manifest.json"

echo "Published https://info.n0d3.lol/a06-update/$apk_name"
echo "SHA-256: $sha256"
