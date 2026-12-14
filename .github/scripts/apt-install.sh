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

ubuntu_parts=$(mktemp -d)
trap 'rm -rf "$ubuntu_parts"' EXIT
shopt -s nullglob
for src in /etc/apt/sources.list.d/*ubuntu*; do
  cp -a "$src" "$ubuntu_parts/"
done
shopt -u nullglob

source_opts=(-o "Dir::Etc::sourceparts=$ubuntu_parts")
use_ubuntu_only=true
if [[ ! -s /etc/apt/sources.list ]] && [[ -z "$(ls -A "$ubuntu_parts" 2>/dev/null)" ]]; then
  use_ubuntu_only=false
  source_opts=()
fi

downloaded=false
for attempt in 1 2 3; do
  update_cmd=(sudo timeout --kill-after=10 60 env DEBIAN_FRONTEND=noninteractive apt-get update "${apt_opts[@]}")
  download_cmd=(sudo timeout --kill-after=10 180 env DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends --download-only "${apt_opts[@]}")
  if [[ "$use_ubuntu_only" == true ]]; then
    update_cmd+=("${source_opts[@]}")
    download_cmd+=("${source_opts[@]}")
  fi
  download_cmd+=("$@")

  dl_log=$(mktemp)
  if "${update_cmd[@]}" && "${download_cmd[@]}" 2>&1 | tee "$dl_log"; then
    rm -f "$dl_log"
    downloaded=true
    break
  fi
  if [[ "$use_ubuntu_only" == true ]] && grep -Fq "Unable to locate package" "$dl_log"; then
    echo "::warning::Ubuntu-only apt sources lacked a requested package; falling back to all configured apt sources."
    use_ubuntu_only=false
    source_opts=()
  fi
  rm -f "$dl_log"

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

sudo env DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends --no-download "$@"
