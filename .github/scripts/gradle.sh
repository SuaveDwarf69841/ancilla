#!/usr/bin/env bash
# Runs Gradle, and tries again only when a library server refused a download. Real failures stop at once.
set -o pipefail
chmod +x gradlew
for TRY in 1 2 3; do
  ./gradlew --no-daemon "$@" 2>&1 | tee "${RUNNER_TEMP:-/tmp}/gradle.txt" && exit 0
  grep -qE "Could not (GET|HEAD) .*|status code (429|5[0-9][0-9])" "${RUNNER_TEMP:-/tmp}/gradle.txt" || exit 1
  [ "$TRY" = 3 ] && exit 1
  echo "::warning::A library server refused a download. Waiting before try $((TRY + 1))."; sleep $((TRY * 60))
done
