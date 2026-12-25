<#
.SYNOPSIS
    Configures local PostgreSQL + PostGIS databases and .env for Tomato Live on Windows without Docker.
.EXAMPLE
    .\scripts\setup-db.ps1
    .\scripts\setup-db.ps1 -PostgresPassword "your_postgres_password"
#>
[CmdletBinding()]
param(
    [string]$HostName = "localhost",
    [int]$Port = 5432,
    [string]$PostgresUser = "postgres",
    [string]$PostgresPassword = $env:PGPASSWORD,
    [string]$AppUser = "tomato",
    [string]$AppPassword = "tomato",
    [string]$DevDb = "tomato",
    [string]$TestDb = "tomato_test"
)

$ErrorActionPreference = "Stop"

function Find-Psql {
    $cmd = Get-Command psql -ErrorAction SilentlyContinue
    if ($cmd) {
        return $cmd.Source
    }
    $candidates = Get-ChildItem "C:\Program Files\PostgreSQL\*\bin\psql.exe" -ErrorAction SilentlyContinue |
        Sort-Object FullName -Descending
    if ($candidates -and $candidates.Count -gt 0) {
        return $candidates[0].FullName
    }
    throw "psql.exe not found in PATH or C:\Program Files\PostgreSQL\*\bin. Install PostgreSQL with PostGIS first."
}

$psql = Find-Psql
Write-Host "Using psql: $psql"

if ([string]::IsNullOrEmpty($PostgresPassword)) {
    $secure = Read-Host -Prompt "Enter password for PostgreSQL superuser '$PostgresUser'" -AsSecureString
    $bstr = [System.Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
    try {
        $PostgresPassword = [System.Runtime.InteropServices.Marshal]::PtrToStringAuto($bstr)
    } finally {
        [System.Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr)
    }
}

$env:PGPASSWORD = $PostgresPassword

function Invoke-Psql {
    param([string]$Database, [string]$Sql)
    $result = & $psql -w -h $HostName -p $Port -U $PostgresUser -d $Database -t -A -c $Sql 2>&1
    if ($LASTEXITCODE -ne 0) {
        throw "psql failed on database '$Database':`n$result"
    }
    return ($result | Out-String).Trim()
}

Write-Host "Checking PostgreSQL connection on ${HostName}:${Port}..."
$pgVersion = Invoke-Psql -Database "postgres" -Sql "SELECT version();"
Write-Host "Connected: $pgVersion"

Write-Host "Checking PostGIS availability..."
$postgisAvail = Invoke-Psql -Database "postgres" -Sql "SELECT default_version FROM pg_available_extensions WHERE name = 'postgis';"
if ([string]::IsNullOrWhiteSpace($postgisAvail)) {
    throw @"
PostGIS extension is NOT installed on this PostgreSQL server.
Install PostGIS for your PostgreSQL version (via PostgreSQL Stack Builder -> Spatial Extensions -> PostGIS, or the OSGeo/PostGIS Windows installer), then re-run this script.
"@
}
Write-Host "PostGIS available version: $postgisAvail"

$roleExists = Invoke-Psql -Database "postgres" -Sql "SELECT 1 FROM pg_roles WHERE rolname = '$AppUser';"
if ($roleExists -ne "1") {
    Write-Host "Creating role '$AppUser'..."
    Invoke-Psql -Database "postgres" -Sql "CREATE ROLE `"$AppUser`" WITH LOGIN PASSWORD '$AppPassword';" | Out-Null
} else {
    Write-Host "Role '$AppUser' already exists."
}

foreach ($db in @($DevDb, $TestDb)) {
    $dbExists = Invoke-Psql -Database "postgres" -Sql "SELECT 1 FROM pg_database WHERE datname = '$db';"
    if ($dbExists -ne "1") {
        Write-Host "Creating database '$db' owned by '$AppUser'..."
        Invoke-Psql -Database "postgres" -Sql "CREATE DATABASE `"$db`" OWNER `"$AppUser`";" | Out-Null
    } else {
        Write-Host "Database '$db' already exists."
    }

    Write-Host "Enabling PostGIS in '$db'..."
    Invoke-Psql -Database $db -Sql "CREATE EXTENSION IF NOT EXISTS postgis;" | Out-Null
    $ver = Invoke-Psql -Database $db -Sql "SELECT PostGIS_Version();"
    Write-Host "  $db PostGIS_Version: $ver"
}

$envPath = Join-Path (Split-Path $PSScriptRoot -Parent) ".env"
$envExamplePath = Join-Path (Split-Path $PSScriptRoot -Parent) ".env.example"
if (-not (Test-Path $envPath) -and (Test-Path $envExamplePath)) {
    Copy-Item $envExamplePath $envPath
    $bytes = New-Object byte[] 32
    [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
    $jwtSecret = -join ($bytes | ForEach-Object { $_.ToString("x2") })
    $content = Get-Content $envPath -Raw
    $content = $content -replace "(?m)^JWT_SECRET=$", "JWT_SECRET=$jwtSecret"
    Set-Content -Path $envPath -Value $content -NoNewline
    Write-Host "Created .env from .env.example with a generated JWT_SECRET."
} else {
    Write-Host ".env already exists; leaving it unchanged."
}

Write-Host "`nSetup complete. Next steps:"
Write-Host "  mvn test"
Write-Host "  mvn verify"
Write-Host "  mvn spring-boot:run"
