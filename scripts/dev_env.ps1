param(
    [switch]$CheckOnly
)

$ErrorActionPreference = "Stop"

$RepoRoot = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot "..")).Path

function Find-Jdk21 {
    $candidates = @()

    $envJavaHome = [Environment]::GetEnvironmentVariable("JAVA_HOME", "Process")
    $machineJavaHome = [Environment]::GetEnvironmentVariable("JAVA_HOME", "Machine")
    $userJavaHome = [Environment]::GetEnvironmentVariable("JAVA_HOME", "User")

    foreach ($path in @($envJavaHome, $machineJavaHome, $userJavaHome)) {
        if ($path) {
            $candidates += $path.TrimEnd("\")
        }
    }

    foreach ($root in @("C:\Program Files\Microsoft", "C:\Program Files\Java", "C:\Program Files\Eclipse Adoptium")) {
        if (Test-Path -LiteralPath $root) {
            $candidates += Get-ChildItem -LiteralPath $root -Directory -ErrorAction SilentlyContinue |
                Where-Object { $_.Name -match "21" -and $_.Name -match "jdk|openjdk|hotspot|temurin" } |
                ForEach-Object { $_.FullName }
        }
    }

    foreach ($candidate in ($candidates | Select-Object -Unique)) {
        $javac = Join-Path $candidate "bin\javac.exe"
        if (Test-Path -LiteralPath $javac) {
            $versionOutput = & $javac -version 2>&1
            if ($versionOutput -match "javac 21\.") {
                return $candidate
            }
        }
    }

    return $null
}

function Find-LocalGradle {
    $candidates = Get-ChildItem -LiteralPath $RepoRoot -Directory -ErrorAction SilentlyContinue |
        Where-Object { $_.Name -like "gradle-*" } |
        Sort-Object Name -Descending

    foreach ($candidate in $candidates) {
        $gradleBat = Join-Path $candidate.FullName "bin\gradle.bat"
        if (Test-Path -LiteralPath $gradleBat) {
            return $candidate.FullName
        }
    }

    return $null
}

function Get-CommandVersion {
    param(
        [Parameter(Mandatory = $true)][string]$Command,
        [Parameter(Mandatory = $true)][string[]]$Arguments
    )

    $resolved = Get-Command $Command -ErrorAction SilentlyContinue
    if (-not $resolved) {
        return "missing"
    }

    try {
        $output = & $Command @Arguments 2>&1
        $firstLine = $output | Where-Object { "$_".Trim() } | Select-Object -First 1
        if ($firstLine) {
            return "$firstLine".Trim()
        }
        return "available"
    } catch {
        return "error: $($_.Exception.Message)"
    }
}

function Get-GradleVersion {
    $resolved = Get-Command "gradle" -ErrorAction SilentlyContinue
    if (-not $resolved) {
        return "missing"
    }

    try {
        $output = & gradle --version 2>&1
        $versionLine = $output | Where-Object { "$_".Trim() -match "^Gradle " } | Select-Object -First 1
        if ($versionLine) {
            return "$versionLine".Trim()
        }
        $firstLine = $output | Where-Object { "$_".Trim() } | Select-Object -First 1
        if ($firstLine) {
            return "$firstLine".Trim()
        }
        return "available"
    } catch {
        return "error: $($_.Exception.Message)"
    }
}

$jdk21 = Find-Jdk21
if (-not $jdk21) {
    throw "JDK 21 was not found. Install Microsoft.OpenJDK.21 or another JDK 21 distribution."
}

$localGradle = Find-LocalGradle

if (-not $CheckOnly) {
    $env:JAVA_HOME = $jdk21
    $jdkBin = Join-Path $jdk21 "bin"
    $preferredPathParts = @($jdkBin)

    if ($localGradle) {
        $preferredPathParts += (Join-Path $localGradle "bin")
    }

    $pathParts = $env:Path -split ";" | Where-Object { $_ -and ($preferredPathParts -notcontains $_) }
    $env:Path = ($preferredPathParts + $pathParts) -join ";"
}

$summary = [ordered]@{
    RepoRoot = $RepoRoot
    JAVA_HOME = if ($CheckOnly) { [Environment]::GetEnvironmentVariable("JAVA_HOME", "Process") } else { $env:JAVA_HOME }
    LocalGradle = if ($localGradle) { $localGradle } else { "missing" }
    Java = Get-CommandVersion "java" @("-version")
    Javac = Get-CommandVersion "javac" @("-version")
    Maven = Get-CommandVersion "mvn" @("--version")
    Gradle = Get-GradleVersion
    Node = Get-CommandVersion "node" @("--version")
    Npm = Get-CommandVersion "npm" @("--version")
    Git = Get-CommandVersion "git" @("--version")
    FFmpeg = Get-CommandVersion "ffmpeg" @("-version")
    Docker = Get-CommandVersion "docker" @("--version")
    SQLite = Get-CommandVersion "sqlite3" @("--version")
}

$summary.GetEnumerator() | ForEach-Object {
    "{0}: {1}" -f $_.Key, $_.Value
}

if (-not $CheckOnly) {
    ""
    "Environment prepared for this PowerShell process."
    "To apply it to your interactive shell, run:"
    ". .\scripts\dev_env.ps1"
}
