#!/usr/bin/env bash
set -euo pipefail

if (($# != 1)); then
  echo "Usage: $0 <debug-apk|ffmpeg-lgpl-relink-bundle.tar.gz>" >&2
  exit 2
fi

asset="$1"
case "$asset" in
  app/build/outputs/apk/debug/*.apk) asset_kind="apk" ;;
  "${RUNNER_TEMP:-/tmp}/ffmpeg-lgpl-relink-bundle.tar.gz") asset_kind="relink" ;;
  *) echo "Refusing to publish an unrecognized debug/compliance artifact: $asset" >&2; exit 2 ;;
esac
[[ -f "$asset" ]] || { echo "Artifact not found: $asset" >&2; exit 1; }

: "${ROVA_DROPBOX_APP_KEY:?Set the ROVA_DROPBOX_APP_KEY Actions secret before publishing.}"
: "${ROVA_DROPBOX_APP_SECRET:?Set the ROVA_DROPBOX_APP_SECRET Actions secret before publishing.}"
: "${ROVA_DROPBOX_REFRESH_TOKEN:?Set the ROVA_DROPBOX_REFRESH_TOKEN Actions secret before publishing.}"
: "${ROVA_DROPBOX_FOLDER:?Set the Dropbox destination folder.}"
: "${GITHUB_SHA:?GITHUB_SHA is required to version the debug artifact.}"
[[ "$ROVA_DROPBOX_FOLDER" == /* ]] || { echo "ROVA_DROPBOX_FOLDER must be an absolute Dropbox path." >&2; exit 2; }
[[ "$GITHUB_SHA" =~ ^[[:xdigit:]]{40}$ ]] || { echo "GITHUB_SHA must be a full 40-character commit SHA." >&2; exit 2; }
case "$asset_kind" in
  apk) dropbox_name="rova-player-debug-${GITHUB_SHA:0:7}.apk" ;;
  relink) dropbox_name="ffmpeg-lgpl-relink-bundle-${GITHUB_SHA:0:7}.tar.gz" ;;
esac

file_size="$(wc -c < "$asset")"
if ((file_size > 150 * 1024 * 1024)); then
  echo "Artifact exceeds Dropbox's single-request upload limit; use an upload session." >&2
  exit 1
fi

dropbox_path="${ROVA_DROPBOX_FOLDER%/}/$dropbox_name"
dropbox_arg="$(python3 - "$dropbox_path" <<'PY'
import json
import sys

print(json.dumps({
    "path": sys.argv[1],
    "mode": "add",
    "autorename": False,
    "mute": True,
    "strict_conflict": True,
}))
PY
)"
response_file="$(mktemp "${RUNNER_TEMP:-${TMPDIR:-/tmp}}/dropbox-upload.XXXXXX")"
trap 'rm -f "$response_file"' EXIT

access_token="$(curl --fail-with-body --silent --show-error \
  --user "$ROVA_DROPBOX_APP_KEY:$ROVA_DROPBOX_APP_SECRET" \
  --data-urlencode 'grant_type=refresh_token' \
  --data-urlencode "refresh_token=$ROVA_DROPBOX_REFRESH_TOKEN" \
  https://api.dropbox.com/oauth2/token \
  | python3 -c 'import json, sys; print(json.load(sys.stdin)["access_token"])')"
: "${access_token:?Dropbox token refresh returned no access token.}"

curl --fail-with-body --silent --show-error \
  --request POST "https://content.dropboxapi.com/2/files/upload" \
  --header "Authorization: Bearer $access_token" \
  --header "Content-Type: application/octet-stream" \
  --header "Dropbox-API-Arg: $dropbox_arg" \
  --data-binary "@$asset" \
  --output "$response_file"

python3 - "$response_file" <<'PY'
import json
import sys

metadata = json.loads(open(sys.argv[1], encoding="utf-8").read())
print(f"Uploaded {metadata['path_display']} ({metadata['size']} bytes) to Dropbox.")
PY
