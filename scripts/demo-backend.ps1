# Chay backend tren database rieng "restosphere_demo" (khong dung toi database dev).
#   .\scripts\demo-backend.ps1           chay tiep voi du lieu demo dang co
#   .\scripts\demo-backend.ps1 -Reset    xoa database demo, tao lai tu dau (roi chay seed-demo.py)
# payOS dung link gia, khong gui email, khong upload Cloudinary.
param([switch]$Reset, [int]$Port = 8080)

$ErrorActionPreference = 'Stop'
Set-Location (Split-Path $PSScriptRoot -Parent)
$database = 'restosphere_demo'

docker compose up -d --wait postgres
if ($LASTEXITCODE -ne 0) { throw 'Khong khoi dong duoc PostgreSQL. Mo Docker Desktop truoc.' }

if ($Reset) {
    docker compose exec -T postgres sh -c "dropdb --if-exists --force -U `"`$POSTGRES_USER`" $database"
    if ($LASTEXITCODE -ne 0) { throw 'Khong xoa duoc database demo.' }
}
$exists = docker compose exec -T postgres sh -c "psql -U `"`$POSTGRES_USER`" -d postgres -Atc 'select datname from pg_database'"
if ($exists -notcontains $database) {
    docker compose exec -T postgres sh -c "createdb -U `"`$POSTGRES_USER`" $database"
    if ($LASTEXITCODE -ne 0) { throw 'Khong tao duoc database demo.' }
}

$env:DB_NAME = $database
$env:SPRING_PROFILES_ACTIVE = 'dev'
$env:SPRING_DOCKER_COMPOSE_ENABLED = 'false'
$env:SERVER_PORT = "$Port"
$env:PAYOS_FAKE = 'true'
$env:MAIL_ENABLED = 'false'
$env:MANAGEMENT_HEALTH_MAIL_ENABLED = 'false'
$env:CLOUDINARY_ENABLED = 'false'
$env:ADMIN_EMAIL = 'admin@restosphere.demo'
$env:ADMIN_PASSWORD = 'Demo@123456'

.\mvnw.cmd spring-boot:run
