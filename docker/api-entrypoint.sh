#!/bin/sh
# Start as root so a named volume mounted at the export path can be given to UID/GID 10001,
# then run the API as that user. A fresh Docker volume is root-owned and hides the image directory.
set -eu

path="${REPORT_EXPORT_STORAGE_PATH:-/var/lib/business-ledger/report-exports}"
case "$path" in
  /app|/app/*)
    echo "REPORT_EXPORT_STORAGE_PATH must not be under /app: $path" >&2
    exit 1
    ;;
esac

mkdir -p "$path"
chown -R 10001:10001 "$(dirname "$path")"

# setpriv replaces this process so PID 1 is the API, running as UID/GID 10001.
exec setpriv --reuid=10001 --regid=10001 --clear-groups --inh-caps=-all java -jar /app/app.jar "$@"
