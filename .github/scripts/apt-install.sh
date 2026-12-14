#!/usr/bin/env bash
set -euo pipefail

if (( $# == 0 )); then
  echo "Usage: $0 <package> [<package>...]" >&2
  exit 1
fi

apt_opts=(
  -o Acquire::Retries=3
  -o Acquire::http::Timeout=30
  -o Acquire::https::Timeout=30
)

downloaded=false
for attempt in 1 2 3; do
  if sudo timeout --kill-after=10 60 env DEBIAN_FRONTEND=noninteractive apt-get update "${apt_opts[@]}" \
    && sudo timeout --kill-after=10 120 env DEBIAN_FRONTEND=noninteractive apt-get install -y --download-only "${apt_opts[@]}" "$@"; then
    downloaded=true
    break
  fi

  if (( attempt < 3 )); then
    delay=$((5 * attempt))
    echo "::warning::apt-get update/download attempt $attempt failed or timed out; retrying in ${delay}s."
    sleep "$delay"
  fi
done

if [[ "$downloaded" != true ]]; then
  echo "::error::apt-get update/download failed after 3 attempts." >&2
  exit 1
fi

sudo env DEBIAN_FRONTEND=noninteractive apt-get install -y --no-download "$@"
