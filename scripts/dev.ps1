[CmdletBinding()]
param([ValidateSet('start','check','status','logs','stop')][string]$Action = 'start')
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
function New-DevRandomHex {
    $data = New-Object byte[] 32
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($data) } finally { $rng.Dispose() }
    return [BitConverter]::ToString($data).Replace('-', '')
}
function Invoke-DevCompose {
    & docker compose --project-name shturman-ai-dev --env-file .env.dev.local -f compose.dev.yaml @args
    if ($LASTEXITCODE -ne 0) { throw "Docker Compose failed ($LASTEXITCODE)" }
}
function Test-DevStack {
    $base = 'http://127.0.0.1:18080'
    $ready = $false
    for ($i = 0; $i -lt 60; $i++) {
        try {
            $ping = Invoke-RestMethod -Uri "$base/api/ping" -TimeoutSec 3
            if ($ping.status -eq 'ok' -and $ping.database -eq 'up') {
                $ready = $true
                break
            }
        } catch { }
        $running = Invoke-DevCompose ps --status running --quiet app
        if (-not $running) {
            Invoke-DevCompose logs --tail 80 app
            throw 'Spring Boot container stopped. See the application log above.'
        }
        Start-Sleep -Seconds 2
    }
    if (-not $ready) { throw 'Application or database not ready. Run scripts/dev.ps1 logs.' }
    $sql = "SELECT current_setting('server_version_num')::int / 10000, count(*) FILTER (WHERE success AND version IS NOT NULL), count(*) FILTER (WHERE NOT success), count(*) FILTER (WHERE success AND version='16') FROM flyway_schema_history"
    $result = Invoke-DevCompose exec -T postgres psql -U postgres -d shturman_dev -At -v ON_ERROR_STOP=1 -c $sql
    Write-Host "PG major | migrations | failures | V16 = $result"
    if ($result -ne '17|16|0|1') { throw 'Expected PostgreSQL 17 and Flyway V1-V16.' }
    $swagger = Invoke-WebRequest -UseBasicParsing -Uri "$base/swagger-ui.html" -TimeoutSec 20
    $spec = Invoke-RestMethod -Uri "$base/v3/api-docs" -TimeoutSec 30
    if ($swagger.StatusCode -ne 200 -or -not $spec.openapi) { throw 'Swagger/OpenAPI check failed.' }
    Write-Host "PASS: ping, database, Flyway, Swagger, OpenAPI $($spec.openapi)"
    $email = "dev-$([guid]::NewGuid().ToString('N'))@example.invalid"
    $credentials = @{email=$email; password=('Aa7!' + (New-DevRandomHex))}
    $body = $credentials.Clone()
    $body["fullName"] = 'Development Test'
    $registered = Invoke-RestMethod -Uri "$base/api/v1/auth/register" -Method Post -ContentType 'application/json' -Body ($body | ConvertTo-Json) -TimeoutSec 15
    if (-not $registered.accessToken) { throw 'Registration failed.' }
    $login = Invoke-RestMethod -Uri "$base/api/v1/auth/login" -Method Post -ContentType 'application/json' -Body ($credentials | ConvertTo-Json) -TimeoutSec 15
    $devProfile = Invoke-RestMethod -Uri "$base/api/v1/users/me" -Headers @{Authorization="Bearer $($login.accessToken)"} -TimeoutSec 15
    if ($devProfile.email -ne $email) { throw 'Account mismatch.' }
    Write-Host "PASS: registration, login, profile. Open $base"
}
Push-Location (Join-Path $PSScriptRoot '..')
try {
    if ((& docker context show) -ne 'desktop-linux') { throw 'Select the local desktop-linux context.' }
    if ($env:DOCKER_HOST) { throw 'Check DOCKER_HOST before using local Docker Desktop.' }
    & docker info --format '{{.ServerVersion}}'
    if ($LASTEXITCODE -ne 0) { throw 'Start Docker Desktop.' }
    if ($env:SHTURMAN_DEV_DB_PASSWORD -or $env:SHTURMAN_DEV_JWT_SECRET) {
        throw 'Remove conflicting SHTURMAN_DEV variables from this session.'
    }
    if (-not (Test-Path -LiteralPath .env.dev.local)) {
        if ($Action -ne 'start') { throw 'Missing .env.dev.local. Run start first.' }
        & git check-ignore -q -- .env.dev.local
        if ($LASTEXITCODE -ne 0) { throw 'Ensure .env.dev.local is ignored and untracked.' }
        $lines = @("SHTURMAN_DEV_DB_PASSWORD=$(New-DevRandomHex)", "SHTURMAN_DEV_JWT_SECRET=$(New-DevRandomHex)")
        [IO.File]::WriteAllLines((Join-Path $PWD '.env.dev.local'), [string[]]$lines, [Text.Encoding]::ASCII)
    }
    switch ($Action) {
        'start' {
            Invoke-DevCompose config --quiet
            Invoke-DevCompose stop app
            & .\mvnw.cmd clean package
            if ($LASTEXITCODE -ne 0) { throw 'Maven build failed.' }
            Invoke-DevCompose up -d --force-recreate app
            Invoke-DevCompose ps
            Test-DevStack
        }
        'check'  { Test-DevStack }
        'status' { Invoke-DevCompose ps }
        'logs'   { Invoke-DevCompose logs --tail 100 app }
        'stop'   { Invoke-DevCompose down }
    }
} finally { Pop-Location }
