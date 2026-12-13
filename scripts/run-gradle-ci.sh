#!/usr/bin/env bash
set -uo pipefail

if (($# < 2)); then
  echo "Usage: $0 <label> <gradle-task> [<gradle-task> ...]" >&2
  exit 2
fi

label="$1"
shift
log_file="${RUNNER_TEMP:?RUNNER_TEMP is not set}/gradle-${label}.log"

set +e
./gradlew --no-daemon --stacktrace --console=plain "$@" 2>&1 | tee "$log_file"
status=${PIPESTATUS[0]}
set -e

if ((status != 0)); then
  {
    printf '### Gradle failure: %s\n\n' "$label"
    printf 'Last 120 lines of the Gradle output:\n\n```text\n'
    tail -n 120 "$log_file"
    printf '\n```\n'
  } >> "${GITHUB_STEP_SUMMARY:?GITHUB_STEP_SUMMARY is not set}"

  excerpt="$(python3 - "$log_file" <<'PY'
from pathlib import Path
import sys

lines = Path(sys.argv[1]).read_text(errors="replace").splitlines()[-35:]
message = " | ".join(lines)
message = message.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A")
print(message[:6000])
PY
)"
  printf '::notice title=Gradle failure excerpt::%s\n' "$excerpt"
fi

exit "$status"
