#!/usr/bin/env bash
# Retry plugin downloads only when no Gradle task has started.
set -euo pipefail
log=$(mktemp)
trap 'rm -f "$log"' EXIT
for attempt in 1 2 3; do
  if ./gradlew "$@" 2>&1 | tee "$log"; then exit 0; fi
  if [[ $attempt == 3 ]] || grep -q '^> Task ' "$log" ||
      ! grep -Fq "could not resolve plugin artifact '" "$log"; then
    exit 1
  fi
  sleep $((attempt * 10))
done
