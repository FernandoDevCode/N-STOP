#!/usr/bin/env bash
# Retry plugin downloads only when no Gradle task has started.
set -euo pipefail
log=$(mktemp)
trap 'rm -f "$log"' EXIT
for attempt in 1 2 3 4; do
  if ./gradlew "$@" 2>&1 | tee "$log"; then exit 0; fi
  if [[ $attempt == 4 ]] || grep -q '^> Task ' "$log" ||
      ! grep -Fq "could not resolve plugin artifact '" "$log"; then
    exit 1
  fi
  sleep $((attempt * attempt * 10 + RANDOM % 8))
done
