# Reapplies the QA seed (db/seed/V10_1__qa_seed.sql) to the local compose database.
# It removes seed data and anything testers attached to it, then rebuilds it relative to now.
param([switch]$Yes)
$ErrorActionPreference = 'Stop'

if (-not $Yes) {
    Write-Error "Usage: scripts/reset-qa-seed.ps1 -Yes  (resets seed data in the local compose database; never run on production)"
}

$root = Split-Path -Parent $PSScriptRoot
$dbName = if ($env:DB_NAME) { $env:DB_NAME } else { 'restosphere' }
$dbUser = if ($env:DB_USERNAME) { $env:DB_USERNAME } else { 'restosphere' }
$seed = Join-Path $root 'src/main/resources/db/seed/V10_1__qa_seed.sql'

Get-Content -Raw -Encoding UTF8 $seed |
    docker compose -f (Join-Path $root 'compose.yaml') exec -T -e PGOPTIONS='-c client_min_messages=warning' postgres `
        psql -q -U $dbUser -d $dbName -v ON_ERROR_STOP=1 --single-transaction
if ($LASTEXITCODE -ne 0) { throw "Seed failed with exit code $LASTEXITCODE" }
Write-Host "QA seed reapplied to database '$dbName'."
