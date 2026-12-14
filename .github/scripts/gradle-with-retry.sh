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

ensure_verified_specialsource() {
  case "$*" in
    *1.16.5-forge*) ;;
    *) return 0 ;;
  esac
  local gradle_home="${GRADLE_USER_HOME:-$HOME/.gradle}"
  local dest="$gradle_home/caches/fabric-loom/1.16.5/mcp/1.16.5-20210115.111550/downloads/c04fc0ecd95bb6116f531b22"
  local expected_sha256="9105207cc68fbba768b314fa8584f7c63de2cf664f1fd50aaab4a386975a88bd"
  if [[ -f "$dest" ]]; then
    if echo "$expected_sha256  $dest" | sha256sum -c --status; then
      return 0
    fi
    echo "::warning::Removing corrupted SpecialSource cache entry at $dest"
    rm -f "$dest"
  fi
  mkdir -p "$(dirname "$dest")"
  local tmp
  tmp=$(mktemp "$(dirname "$dest")/.specialsource.XXXXXX")
  local url
  for url in \
    "https://maven-central.storage-download.googleapis.com/maven2/net/md-5/SpecialSource/1.8.3/SpecialSource-1.8.3-shaded.jar" \
    "https://repo1.maven.org/maven2/net/md-5/SpecialSource/1.8.3/SpecialSource-1.8.3-shaded.jar"; do
    if curl -fsSL --connect-timeout 15 --max-time 60 --retry 2 --retry-delay 3 -o "$tmp" "$url"; then
      if echo "$expected_sha256  $tmp" | sha256sum -c --status; then
        mv -f "$tmp" "$dest"
        return 0
      fi
      rm -f "$tmp"
      echo "::error::SHA-256 verification failed for SpecialSource-1.8.3-shaded.jar from $url" >&2
      return 1
    fi
  done
  rm -f "$tmp"
  echo "::warning::Could not pre-seed SpecialSource-1.8.3-shaded.jar; falling back to Gradle/Loom retry."
  return 0
}

ensure_verified_specialsource "$@"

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

  # Never retry once the Minecraft client test agent has started executing scenarios.
  if grep -Fq '[client-test] START ' "$build_log"; then
    exit "$build_status"
  fi

  if ! grep -Eq \
    -e '^Plugin \[id: .* was not found' \
    -e '^[[:space:]>]*Could not resolve all (files|artifacts|dependencies) for configuration' \
    -e '^[[:space:]>]*Could not (download |get resource |GET |HEAD )' \
    -e 'Received status code (429|5[0-9]{2})' \
    -e 'HTTP response code: (429|5[0-9]{2})' \
    -e 'net\.fabricmc\.loom\.util\.download\.DownloadException: Failed to download' \
    -e 'org\.gradle\.api\.resources\.ResourceException' \
    -e 'java\.net\.(SocketException|SocketTimeoutException|ConnectException|UnknownHostException)' \
    -e 'javax\.net\.ssl\.SSLException' \
    -e 'Premature end of Content-Length' \
    "$build_log"; then
    exit "$build_status"
  fi

  refresh=()
  if ! grep -Fq 'loom.util.download.DownloadException: Failed to download' "$build_log"; then
    refresh=(--refresh-dependencies)
  fi
  wait_seconds="$delay"
  if grep -Eq '(HTTP response code|Received status code):? 429' "$build_log" && (( wait_seconds < 65 )); then
    wait_seconds=65
  fi
  echo "::warning::Gradle dependency or asset download failed. Retrying in $wait_seconds seconds."
  sleep "$wait_seconds"
done

# On the last attempt, bypass stale Maven lookup results and log the failing URL if available.
run_gradle_build "${refresh[@]}" --info
