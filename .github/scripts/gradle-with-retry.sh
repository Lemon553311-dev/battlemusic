#!/usr/bin/env bash
set -euo pipefail

build=(bash ./gradlew "$@" --console=plain)
if [[ "${RECORD_DEPENDENCIES:-}" == true ]]; then
  mkdir -p build
  build+=(--init-script .github/scripts/dependencies.init.gradle --no-configuration-cache)
fi

run_gradle_build() {
  # Only the successful attempt belongs in the submitted dependency graph.
  if [[ "${RECORD_DEPENDENCIES:-}" == true ]]; then
    : > build/dependencies.jsonl
  fi
  "${build[@]}" "$@"
}

build_log=$(mktemp)
trap 'rm -f "$build_log"' EXIT

for delay in 10 30; do
  if run_gradle_build 2>&1 | tee "$build_log"; then
    exit 0
  else
    build_status=$?
  fi

  if grep -Fq 'Dependency verification failed' "$build_log"; then
    echo "::error::Gradle rejected a missing or changed checksum. Review the dependency and follow .github/DEPENDENCIES.md before updating the checksum list."
    exit "$build_status"
  fi

  if ! grep -Eq \
    -e '^Plugin \[id: .* was not found' \
    -e '^[[:space:]>]*Could not resolve all (files|artifacts|dependencies) for configuration' \
    -e '^[[:space:]>]*Could not (download |get resource |GET |HEAD )' \
    -e 'HTTP response code: (429|5[0-9]{2})' \
    -e 'net\.fabricmc\.loom\.util\.download\.DownloadException: Failed to download' \
    -e '^Exception in thread "main" java\.net\.(SocketException: Connection reset|SocketTimeoutException:)' \
    "$build_log"; then
    exit "$build_status"
  fi

  refresh=()
  if ! grep -Fq 'loom.util.download.DownloadException: Failed to download' "$build_log"; then
    refresh=(--refresh-dependencies)
  fi
  echo "::warning::Gradle dependency or asset download failed. Retrying in $delay seconds."
  sleep "$delay"
done

# On the last attempt, bypass stale Maven lookup results and log the failing URL if available.
run_gradle_build "${refresh[@]}" --info
