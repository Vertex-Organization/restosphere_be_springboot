#!/usr/bin/env bash
# Reapplies the QA seed (db/seed/V10_1__qa_seed.sql) to the local compose database.
# It removes seed data and anything testers attached to it, then rebuilds it relative to now.
set -euo pipefail

if [ "${1:-}" != "--yes" ]; then
    echo "Usage: scripts/reset-qa-seed.sh --yes" >&2
    echo "Resets seed data in the local compose database (service 'postgres'). Never run on production." >&2
    exit 1
fi

root="$(cd "$(dirname "$0")/.." && pwd)"
db_name="${DB_NAME:-restosphere}"
db_user="${DB_USERNAME:-restosphere}"

docker compose -f "$root/compose.yaml" exec -T postgres \
    psql -U "$db_user" -d "$db_name" -v ON_ERROR_STOP=1 --single-transaction \
    < "$root/src/main/resources/db/seed/V10_1__qa_seed.sql"
echo "QA seed reapplied to database '$db_name'."
