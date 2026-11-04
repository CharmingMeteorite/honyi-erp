[CmdletBinding()]
param(
    [switch]$SkipBuild,
    [switch]$Background,
    [ValidateRange(1, 65535)]
    [int]$Port = 8080,
    [string]$JarPath,
    [string]$ConfigPath,
    [string]$LogDirectory
)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$buildScript = Join-Path $root 'scripts/build-release.ps1'
$releaseDirectory = Join-Path $root '.local/releases'

function Resolve-ProjectPath([string]$path) {
    if ([string]::IsNullOrWhiteSpace($path)) { return $null }
    if ([System.IO.Path]::IsPathRooted($path)) { return [System.IO.Path]::GetFullPath($path) }
    return [System.IO.Path]::GetFullPath((Join-Path $root $path))
}

function Get-Java17Path {
    if ($env:JAVA_HOME) {
        $javaFromHome = Join-Path $env:JAVA_HOME 'bin/java.exe'
        if (Test-Path $javaFromHome) { return $javaFromHome }
        throw "JAVA_HOME does not contain a Java executable: $javaFromHome"
    }
    $candidateRoots = @(
        (Join-Path ${env:ProgramFiles} 'Java'),
        (Join-Path ${env:ProgramFiles} 'Eclipse Adoptium'),
        (Join-Path ${env:ProgramFiles} 'Microsoft')
    ) | Where-Object { $_ -and (Test-Path $_) }
    $candidate = $candidateRoots |
        ForEach-Object { Get-ChildItem $_ -Directory -ErrorAction SilentlyContinue } |
        Where-Object { $_.Name -match '(^|[-_.])17([-.]|$)' -or $_.Name -match 'jdk17' } |
        Sort-Object FullName -Descending |
        ForEach-Object { Join-Path $_.FullName 'bin/java.exe' } |
        Where-Object { Test-Path $_ } |
        Select-Object -First 1
    if ($candidate) {
        $env:JAVA_HOME = Split-Path (Split-Path $candidate -Parent) -Parent
        Write-Host "JAVA_HOME was not set; using discovered JDK 17: $env:JAVA_HOME"
        return $candidate
    }

    $javaCommand = Get-Command java.exe -ErrorAction SilentlyContinue
    if ($javaCommand) { return $javaCommand.Source }
    throw 'Java 17 is required. Set JAVA_HOME to a JDK 17 installation.'
}

function Assert-Java17([string]$javaPath) {
    $previousErrorAction = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $versionLine = (& $javaPath -version 2>&1 | Select-Object -First 1).ToString()
    } finally {
        $ErrorActionPreference = $previousErrorAction
    }
    if ($versionLine -notmatch 'version "17\.') {
        throw "Java 17 is required; found $versionLine. Set JAVA_HOME to a JDK 17 installation."
    }
    Write-Host $versionLine
}

function Assert-PortAvailable([int]$port) {
    $connection = Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($connection) {
        throw "Port $port is already in use by process $($connection.OwningProcess). Stop that confirmed ERP process or choose another port with -Port."
    }
}

function Get-LatestReleaseJar {
    if (-not (Test-Path $releaseDirectory)) { return $null }
    return Get-ChildItem $releaseDirectory -Filter 'erp-*.jar' -File |
        Sort-Object LastWriteTime -Descending |
        Select-Object -First 1
}

function Assert-ReleaseJar([string]$path) {
    if (-not (Test-Path $path -PathType Leaf)) { throw "JAR was not found: $path" }
    $jarCommand = Join-Path (Split-Path (Split-Path $javaPath -Parent) -Parent) 'bin/jar.exe'
    if (-not (Test-Path $jarCommand)) { $jarCommand = 'jar.exe' }
    $entries = & $jarCommand tf $path
    if ($LASTEXITCODE -ne 0) { throw "Cannot read JAR: $path" }
    foreach ($entry in @('BOOT-INF/classes/static/index.html', 'BOOT-INF/classes/com/haucheng/erp/ErpApplication.class')) {
        if ($entries -notcontains $entry) { throw "JAR is missing ${entry}: $path" }
    }
    if (-not ($entries | Where-Object { $_ -match '^BOOT-INF/classes/static/assets/.+\.js$' } | Select-Object -First 1)) {
        throw "JAR is missing front-end JavaScript assets: $path"
    }
    if (-not ($entries | Where-Object { $_ -match '^BOOT-INF/classes/static/assets/.+\.css$' } | Select-Object -First 1)) {
        throw "JAR is missing front-end CSS assets: $path"
    }
}

$javaPath = Get-Java17Path
Assert-Java17 $javaPath

if (-not $SkipBuild) {
    if (-not (Test-Path $buildScript)) { throw "Build script was not found: $buildScript" }
    Write-Host '== Build release JAR ==' -ForegroundColor Cyan
    & $buildScript
    if ($LASTEXITCODE -ne 0) { throw "Release build failed (exit $LASTEXITCODE)" }
}

$jar = if ($JarPath) { Get-Item -LiteralPath (Resolve-ProjectPath $JarPath) } else { Get-LatestReleaseJar }
if (-not $jar) { throw 'No release JAR found. Run without -SkipBuild or provide -JarPath.' }
Assert-ReleaseJar $jar.FullName

$config = if ($ConfigPath) { Resolve-ProjectPath $ConfigPath } else { Join-Path $releaseDirectory 'config/application.properties' }
if (-not (Test-Path $config -PathType Leaf)) {
    throw "Runtime configuration was not found: $config. Build with scripts/build-release.ps1 or provide -ConfigPath."
}

Assert-PortAvailable $Port

$configUri = 'file:' + ([System.IO.Path]::GetFullPath($config) -replace '\\', '/')
$javaArguments = @(
    '-jar', $jar.FullName,
    "--spring.config.additional-location=$configUri",
    '--spring.profiles.active=prod',
    "--server.port=$Port"
)

Write-Host "JAR: $($jar.FullName)"
Write-Host "Config: $config"
Write-Host "URL: http://localhost:$Port"

if ($Background) {
    $logRoot = if ($LogDirectory) { Resolve-ProjectPath $LogDirectory } else { Join-Path $releaseDirectory 'logs' }
    New-Item -ItemType Directory -Force -Path $logRoot | Out-Null
    $stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
    $stdout = Join-Path $logRoot "erp-$stamp.out.log"
    $stderr = Join-Path $logRoot "erp-$stamp.err.log"
    $process = Start-Process -FilePath $javaPath -ArgumentList $javaArguments -WorkingDirectory $root -RedirectStandardOutput $stdout -RedirectStandardError $stderr -PassThru
    Write-Host "Started PID: $($process.Id)"
    Write-Host "Output log: $stdout"
    Write-Host "Error log: $stderr"
    exit 0
}

Write-Host 'Starting in the foreground. Press Ctrl+C to stop.' -ForegroundColor Green
& $javaPath @javaArguments
exit $LASTEXITCODE
