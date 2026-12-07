param([string]$Device = 'chrome')
$ErrorActionPreference = 'Stop'
Push-Location (Join-Path $PSScriptRoot '../apps/mobile')
try {
    if (!(Test-Path '.env')) { throw 'Copia apps/mobile/.env.example a .env y configura las claves publicas.' }
    & flutter run -d $Device --dart-define-from-file=.env
    exit $LASTEXITCODE
} finally { Pop-Location }
