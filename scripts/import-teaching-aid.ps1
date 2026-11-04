param(
    [Parameter(Mandatory = $true)][string]$Manifest,
    [switch]$Apply,
    [switch]$ConfirmApply,
    [switch]$AllowUnresolvedCustodian,
    [string]$OperatorUsername = 'admin',
    [string]$Report = '',
    [string]$Jar = ''
)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$Manifest = [System.IO.Path]::GetFullPath($Manifest)
if (-not (Test-Path -LiteralPath $Manifest -PathType Leaf)) { throw "Manifest not found: $Manifest" }
if ($Apply -and -not $ConfirmApply) { throw 'Apply requires -ConfirmApply. Run without -Apply first and review the report.' }

$localEnv = Join-Path $root '.env'
if (Test-Path -LiteralPath $localEnv) {
    foreach ($line in Get-Content -LiteralPath $localEnv) {
        if ($line -match '^([A-Za-z_][A-Za-z0-9_]*)=(.*)$' -and -not [Environment]::GetEnvironmentVariable($matches[1], 'Process')) {
            [Environment]::SetEnvironmentVariable($matches[1], $matches[2], 'Process')
        }
    }
}
if ($env:DB_URL -notmatch '^jdbc:mysql://192\.168\.1\.247:3307/erp(?:\?|$)') { throw 'DB_URL does not match the designated database' }
if (-not $env:DB_USERNAME -or -not $env:DB_PASSWORD) { throw 'DB_USERNAME and DB_PASSWORD are required' }

if (-not $Jar) {
    $candidates = Get-ChildItem -LiteralPath (Join-Path $root 'erp\target') -Filter 'erp-*.jar' -File -ErrorAction SilentlyContinue |
        Where-Object { $_.Name -notmatch 'sources|javadoc' } | Sort-Object LastWriteTime -Descending
    if (-not $candidates) { throw 'ERP jar not found. Run: cd erp; .\mvnw.cmd clean package -DskipTests' }
    $Jar = $candidates[0].FullName
}
$Jar = [System.IO.Path]::GetFullPath($Jar)
if (-not (Test-Path -LiteralPath $Jar -PathType Leaf)) { throw "Jar not found: $Jar" }

if (-not $Report) {
    $Report = Join-Path $root ('.local\import\teaching-aid-import-' + (Get-Date -Format 'yyyyMMdd-HHmmss') + '.json')
}
$Report = [System.IO.Path]::GetFullPath($Report)
$reportDirectory = Split-Path -Parent $Report
if ($reportDirectory) { New-Item -ItemType Directory -Force -Path $reportDirectory | Out-Null }

$java = Get-Command java.exe -ErrorAction SilentlyContinue
if (-not $java) { throw 'java.exe is not on PATH' }

Write-Host "Mode: $(if ($Apply) { 'APPLY' } else { 'DRY-RUN' })"
Write-Host "Manifest: $Manifest"
Write-Host "Jar: $Jar"
Write-Host "Report: $Report"
if ($Apply) { Write-Host 'WARNING: this will write business data. Ensure the pre-import backup is verified.' }

$arguments = @(
    '-Dfile.encoding=UTF-8', '-Dstdout.encoding=UTF-8', '-Dstderr.encoding=UTF-8',
    '-jar', $Jar,
    '--spring.profiles.active=teaching-aid-import',
    '--spring.flyway.enabled=false',
    '--spring.main.web-application-type=none',
    '--erp.import.teaching-aid.enabled=true',
    "--erp.import.teaching-aid.manifest=$Manifest",
    "--erp.import.teaching-aid.apply=$($Apply.IsPresent.ToString().ToLowerInvariant())",
    "--erp.import.teaching-aid.allow-unresolved-custodian=$($AllowUnresolvedCustodian.IsPresent.ToString().ToLowerInvariant())",
    "--erp.import.teaching-aid.operator-username=$OperatorUsername",
    "--erp.import.teaching-aid.report=$Report"
)
& $java.Source @arguments
$exitCode = $LASTEXITCODE
if ($exitCode -ne 0) { throw "Import command failed with exit code $exitCode. Report: $Report" }
Write-Host "Report written: $Report"
