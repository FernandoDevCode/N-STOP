#!/usr/bin/env bash
# Retry only the plugin portal resolution failure seen before task execution.
set -euo pipefail
log=$(mktemp)
trap 'rm -f "$log"' EXIT
for attempt in 1 2 3; do
  if ./gradlew "$@" 2>&1 | tee "$log"; then exit 0; fi
  if [[ $attempt == 3 ]] || grep -q '^> Task ' "$log" ||
      ! grep -Fq "could not resolve plugin artifact 'org.gradle.kotlin.kotlin-dsl:" "$log"; then
    exit 1
  fi
  sleep $((attempt * 10))
done
