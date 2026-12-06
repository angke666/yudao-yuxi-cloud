#!/bin/sh
# Emit additive Python-engine integration SQL. The base platform dump is installed separately.
set -eu
case "${1:-}" in
    all|system|ai) target=$1 ;;
    *) echo 'Usage: sh ai-platform-install.sh all|system|ai' >&2; exit 2 ;;
esac
cd "$(dirname "$0")"

emit() {
    # A mixed historical script starts in the declared database and changes at a whole-line marker.
    awk -v target="$target" -v database="$1" '
        /^-- @database / {
            if (NF != 3 || ($3 != "ai" && $3 != "system")) exit 2
            database = $3
            next
        }
        target == "all" || target == database { print }
    ' "$2"
}

echo 'SET NAMES utf8mb4;'
while IFS= read -r line; do
    case "$line" in
        '-- @database ai'|'-- @database system') database=${line##* } ;;
        '-- @database '*) echo "Unknown datasource: $line" >&2; exit 2 ;;
        'SOURCE /opt/yudao/sql/mysql/'*) emit "${database:?Missing datasource marker}" "${line##*/}" ;;
        ''|'-- '*|'SET NAMES utf8mb4;') ;;
        *) echo "Unexpected SQL manifest entry: $line" >&2; exit 2 ;;
    esac
done < ai-platform-install.sql
