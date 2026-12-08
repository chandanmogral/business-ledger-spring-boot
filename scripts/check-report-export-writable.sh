#!/bin/sh
# Proves the running API container can write its configured local export directory as UID/GID 10001.
# Requires the Compose API service to be up. Does not delete export artifacts or database volumes.
set -eu
cd "$(dirname "$0")/.."

docker compose exec -T -u 10001:10001 api sh -c '
set -eu
path="${REPORT_EXPORT_STORAGE_PATH:-}"
if [ -z "$path" ]; then
  echo "REPORT_EXPORT_STORAGE_PATH is not set" >&2
  exit 1
fi
case "$path" in
  /app|/app/*)
    echo "local export path must not be under /app: $path" >&2
    exit 1
    ;;
esac
uid=$(id -u)
gid=$(id -g)
if [ "$uid" != "10001" ] || [ "$gid" != "10001" ]; then
  echo "expected uid/gid 10001, got ${uid}:${gid}" >&2
  exit 1
fi
if [ ! -d "$path" ]; then
  echo "export directory does not exist: $path" >&2
  exit 1
fi
probe="${path}/.writable-probe-$$"
if ! touch "$probe"; then
  echo "export directory is not writable by uid 10001: $path" >&2
  exit 1
fi
rm -f "$probe"
echo "writable ${path} as ${uid}:${gid}"
'
