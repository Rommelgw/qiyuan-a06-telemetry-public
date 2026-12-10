#!/usr/bin/env bash
set -euo pipefail

source_root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
target_root="${A06_SERVER_DIR:-/opt/a06/server}"

fail() {
  printf '%s\n' "$*" >&2
  exit 1
}

health() {
  local url="$1"
  local attempt
  for attempt in {1..10}; do
    if curl --fail --silent --show-error "$url/health"; then
      printf '\n'
      return 0
    fi
    sleep 1
  done
  return 1
}

(( EUID == 0 )) || fail "Run as root."
command -v rsync >/dev/null || fail "rsync is required."
[[ -x "$target_root/.venv/bin/python" ]] || fail "Missing virtual environment: $target_root/.venv"
[[ -d "$target_root/qiyuan" ]] || fail "Missing server package: $target_root/qiyuan"

git -C "$source_root" status --porcelain -- server/qiyuan server/requirements-lock.txt | grep -q . && \
  fail "Commit or discard local server-source changes before deployment."
git -C "$source_root" pull --ff-only origin main

rsync -a --delete --chown=a06:a06 \
  --exclude='__pycache__/' \
  --exclude='*.pyc' \
  "$source_root/server/qiyuan/" "$target_root/qiyuan/"
chmod 600 "$target_root/qiyuan/core.py"

if ! cmp --silent "$source_root/server/requirements-lock.txt" "$target_root/requirements-lock.txt"; then
  install -o a06 -g a06 -m 0644 \
    "$source_root/server/requirements-lock.txt" "$target_root/requirements-lock.txt"
  runuser -u a06 -- "$target_root/.venv/bin/python" -m pip install \
    --requirement "$target_root/requirements-lock.txt"
fi

systemctl restart a06-ingest.service a06-view.service
health http://127.0.0.1:8000
health http://127.0.0.1:8001
