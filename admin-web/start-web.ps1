#Requires -Version 7.4
param([switch]$CheckOnly)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$settings = @{}
foreach ($line in Get-Content -LiteralPath (Join-Path $root '.env')) {
    if ($line -match '^\s*(CAMPUSAI_JDBC_\w+)\s*=\s*(.+)$') {
        $settings[$Matches[1]] = $Matches[2].Trim().Trim('"', "'")
    }
}
if ($settings.CAMPUSAI_JDBC_PASSWORD) { throw 'Remove the password from .env and enter it at the prompt.' }
$url = $settings.CAMPUSAI_JDBC_URL
if (!$settings.CAMPUSAI_JDBC_USERNAME -or $url -notmatch '^jdbc:postgresql://[a-z0-9.-]+:\d+/postgres\?sslmode=verify-full$') {
    throw 'Expected a Supabase host, port, /postgres?sslmode=verify-full and a JDBC username in .env.'
}
$cert = (Resolve-Path -LiteralPath (Join-Path $root 'backend/deploy/supabase-ca.crt')).ProviderPath
$url += '&sslrootcert=' + [Uri]::EscapeDataString($cert.Replace('\','/'))
$node = (Get-Command node.exe).Source
$maven = (Get-Command mvn.cmd).Source
$null = Get-Command java.exe
$null = Resolve-Path -LiteralPath (Join-Path $PSScriptRoot 'node_modules/vite/bin/vite.js')
if ($CheckOnly) { Write-Host 'Web and backend prerequisites OK (offline check).'; return }

$vite = $null
$names = @('CAMPUSAI_JDBC_PASSWORD','CAMPUSAI_JDBC_URL','CAMPUSAI_JDBC_USERNAME',
    'SPRING_PROFILES_ACTIVE','SPRING_SQL_INIT_MODE','CAMPUSAI_ADDRESS','CAMPUSAI_PORT')
$saved = @{}
foreach ($name in $names) { $saved[$name] = [Environment]::GetEnvironmentVariable($name) }
try {
    foreach ($port in 5173,8080) {
        if ([Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners().Port -contains $port) {
            throw "Port $port is already in use."
        }
    }
    $vite = Start-Process -FilePath $node -ArgumentList 'node_modules/vite/bin/vite.js --strictPort' `
        -WorkingDirectory $PSScriptRoot -WindowStyle Hidden -PassThru `
        -Environment @{ CAMPUSAI_JDBC_PASSWORD=$null; CAMPUSAI_JDBC_USERNAME=$null; CAMPUSAI_JDBC_URL=$null; CAMPUSAI_BACKEND_URL='http://127.0.0.1:8080' }
    $env:SPRING_PROFILES_ACTIVE = 'postgresql'
    $env:SPRING_SQL_INIT_MODE = 'never'
    $env:CAMPUSAI_ADDRESS = '127.0.0.1'
    $env:CAMPUSAI_PORT = '8080'
    $env:CAMPUSAI_JDBC_URL = $url
    $env:CAMPUSAI_JDBC_USERNAME = $settings.CAMPUSAI_JDBC_USERNAME
    $env:CAMPUSAI_JDBC_PASSWORD = Read-Host 'Supabase backend role password' -MaskInput
    if (!$env:CAMPUSAI_JDBC_PASSWORD) { throw 'Password required.' }
    if ($vite.HasExited) { throw 'Vite failed to start.' }
    Write-Host 'Open http://127.0.0.1:5173/ after Spring Boot starts. Press Ctrl+C to stop.'
    & $maven -f (Join-Path $root 'backend/pom.xml') spring-boot:run
    if ($LASTEXITCODE) { throw 'Backend failed to start or exited with an error.' }
} finally {
    foreach ($name in $names) { [Environment]::SetEnvironmentVariable($name, $saved[$name]) }
    if ($vite -and !$vite.HasExited) { $vite.Kill() }
}
