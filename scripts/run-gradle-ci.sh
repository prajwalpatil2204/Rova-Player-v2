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
    printf 'Gradle failure details:\n\n```text\n'
    tail -n 120 "$log_file"
    printf '\n```\n'
  } >> "${GITHUB_STEP_SUMMARY:?GITHUB_STEP_SUMMARY is not set}"

  excerpt="$(python3 - "$log_file" <<'PY'
from pathlib import Path
import re
import sys

lines = Path(sys.argv[1]).read_text(errors="replace").splitlines()
selected: list[str] = []

# Keep Gradle's concise exception summary, which precedes its long stack trace.
start = next((i for i, line in enumerate(lines) if "FAILURE: Build failed" in line), None)
if start is not None:
    end = next((i for i in range(start + 1, len(lines)) if lines[i].startswith("* Exception is:") or "BUILD FAILED" in lines[i]), len(lines))
    selected.extend(lines[start:min(end, start + 100)])

# Also surface compiler/dependency diagnostics that may appear before the Gradle summary.
pattern = re.compile(
    r"\b(e:|error:|unresolved reference|cannot find symbol|compilation error|"
    r"execution failed for task|could not resolve|could not find|could not determine|"
    r"no matching variant|not found|cannot access|type mismatch|overload resolution ambiguity)\b",
    re.IGNORECASE,
)
indices = [i for i, line in enumerate(lines) if pattern.search(line)]
for index in indices[:30]:
    selected.extend(lines[max(0, index - 1):min(len(lines), index + 4)])

if not selected:
    selected = lines[:20] + lines[-35:]

# Preserve order and avoid duplicate context lines.
selected = list(dict.fromkeys(selected))
message = " | ".join(selected)
message = message.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A")
print(message[:6000])
PY
)"
  printf '::notice title=Gradle failure excerpt::%s\n' "$excerpt"
fi

exit "$status"
