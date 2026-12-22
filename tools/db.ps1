# Start, stop or check the local PostgreSQL 16 + pgvector database (Windows, conda-forge build).
#
#   powershell -File tools\db.ps1 start     start the server (only reachable from this computer)
#   powershell -File tools\db.ps1 stop      stop it
#   powershell -File tools\db.ps1 status    is it running?
#   powershell -File tools\db.ps1 psql      open an SQL prompt on the videosearch database
#
# Paths can be changed with environment variables; the defaults match the setup in CLAUDE.md.
# The postgres password is read from backend/.env (DB_PASSWORD=...), which is not in Git.
param([Parameter(Mandatory = $true)][ValidateSet("start", "stop", "status", "psql")][string]$Command)

$ErrorActionPreference = "Stop"
$pgEnv = if ($env:VIDEOSEARCH_PG_ENV) { $env:VIDEOSEARCH_PG_ENV } else { "D:\conda\envs\videosearch-db" }
$data = if ($env:VIDEOSEARCH_PGDATA) { $env:VIDEOSEARCH_PGDATA } else { "D:\postgres\videosearch-16" }
$bin = Join-Path $pgEnv "Library\bin"
$log = "$data.log"

switch ($Command) {
    "start"  { & "$bin\pg_ctl.exe" -D $data -l $log -w start }
    "stop"   { & "$bin\pg_ctl.exe" -D $data -w stop }
    "status" { & "$bin\pg_ctl.exe" -D $data status }
    "psql" {
        $envFile = Join-Path $PSScriptRoot "..\backend\.env"
        $line = Get-Content $envFile | Where-Object { $_ -like "DB_PASSWORD=*" } | Select-Object -First 1
        $env:PGPASSWORD = $line -replace '^DB_PASSWORD=', ''
        try { & "$bin\psql.exe" -h 127.0.0.1 -U postgres -d videosearch }
        finally { Remove-Item Env:PGPASSWORD }
    }
}
