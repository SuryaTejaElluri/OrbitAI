# Sets OrbitAI's production secrets on Railway, from backend/.env on THIS computer.
# Run it yourself (in the OrbitAI folder, after `railway login` and `railway link`):
#     powershell -ExecutionPolicy Bypass -File tools\railway-secrets.ps1
# Nothing is printed: values go straight from your .env to Railway. A new random sign-in secret
# (ORBIT_JWT_SECRET) is generated for production, separate from the one used on your laptop.

$ErrorActionPreference = "Stop"
$envFile = Join-Path $PSScriptRoot "..\backend\.env"
if (-not (Test-Path $envFile)) { throw "backend\.env not found." }

$values = @{}
foreach ($line in Get-Content $envFile) {
    if ($line -match '^\s*([A-Z_][A-Z0-9_]*)\s*=\s*(.*)\s*$') { $values[$Matches[1]] = $Matches[2].Trim().Trim('"').Trim("'") }
}
foreach ($required in "ORBIT_DATABASE_URL", "OPENAI_API_KEY") {
    if (-not $values[$required]) { throw "$required is empty in backend\.env." }
}
if ($values["ORBIT_DATABASE_URL"] -notmatch '^postgres') { throw "ORBIT_DATABASE_URL must be your Neon PostgreSQL URL, not SQLite." }

$bytes = New-Object byte[] 48
[System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
$jwt = [Convert]::ToBase64String($bytes).TrimEnd('=').Replace('+', '-').Replace('/', '_')

railway variables --skip-deploys `
    --set "ORBIT_DATABASE_URL=$($values['ORBIT_DATABASE_URL'])" `
    --set "OPENAI_API_KEY=$($values['OPENAI_API_KEY'])" `
    --set "ORBIT_JWT_SECRET=$jwt" | Out-Null
if ($LASTEXITCODE -ne 0) { throw "railway variables failed (exit $LASTEXITCODE). Are you logged in and linked?" }
Write-Host "Secrets set on Railway: ORBIT_DATABASE_URL, OPENAI_API_KEY, ORBIT_JWT_SECRET (new)." -ForegroundColor Green
