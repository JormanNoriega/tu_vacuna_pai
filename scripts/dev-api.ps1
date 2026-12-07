$ErrorActionPreference = 'Stop'
Push-Location (Join-Path $PSScriptRoot '../services/api')
try {
    if (!(Test-Path '.env.local')) { throw 'Copia services/api/.env.example a .env.local y configura la conexion.' }
    & .\mvnw.cmd spring-boot:run
    exit $LASTEXITCODE
} finally { Pop-Location }
