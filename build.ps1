$ErrorActionPreference = "Stop"

$Root = $PSScriptRoot
$LibDir = Join-Path $Root "lib"
$OutDir = Join-Path $Root "target\classes"
$SrcDir = Join-Path $Root "src\main\java"

New-Item -ItemType Directory -Force -Path $LibDir | Out-Null
New-Item -ItemType Directory -Force -Path $OutDir | Out-Null

$Deps = @(
    @{ Name = "flatlaf-3.5.4.jar"; Url = "https://repo1.maven.org/maven2/com/formdev/flatlaf/3.5.4/flatlaf-3.5.4.jar" },
    @{ Name = "sqlite-jdbc-3.47.1.0.jar"; Url = "https://repo1.maven.org/maven2/org/xerial/sqlite-jdbc/3.47.1.0/sqlite-jdbc-3.47.1.0.jar" },
    @{ Name = "slf4j-api-2.0.16.jar"; Url = "https://repo1.maven.org/maven2/org/slf4j/slf4j-api/2.0.16/slf4j-api-2.0.16.jar" },
    @{ Name = "slf4j-simple-2.0.16.jar"; Url = "https://repo1.maven.org/maven2/org/slf4j/slf4j-simple/2.0.16/slf4j-simple-2.0.16.jar" },
    @{ Name = "webcam-capture-0.3.12.jar"; Url = "https://repo1.maven.org/maven2/com/github/sarxos/webcam-capture/0.3.12/webcam-capture-0.3.12.jar" },
    @{ Name = "bridj-0.7.0.jar"; Url = "https://repo1.maven.org/maven2/com/nativelibs4java/bridj/0.7.0/bridj-0.7.0.jar" }
)

Write-Host "==> Checking dependencies in $LibDir ..." -ForegroundColor Cyan
foreach ($dep in $Deps) {
    $dest = Join-Path $LibDir $dep.Name
    if (-not (Test-Path $dest)) {
        Write-Host "    Downloading $($dep.Name) ..."
        curl.exe -sSL -o $dest $dep.Url
        if ($LASTEXITCODE -ne 0 -or -not (Test-Path $dest)) {
            throw "Failed to download $($dep.Url)"
        }
    }
}

$JavaFiles = Get-ChildItem -Path $SrcDir -Recurse -Filter "*.java" | ForEach-Object { $_.FullName }
if (-not $JavaFiles -or $JavaFiles.Count -eq 0) {
    Write-Host "No Java source files found in $SrcDir" -ForegroundColor Yellow
    exit 0
}

$SourcesList = Join-Path $Root "target\sources.txt"
$QuotedFiles = $JavaFiles | ForEach-Object { '"' + ($_ -replace '\\', '/') + '"' }
[System.IO.File]::WriteAllLines($SourcesList, $QuotedFiles)

$Classpath = (Get-ChildItem -Path $LibDir -Filter "*.jar" | ForEach-Object { $_.FullName }) -join ";"

Write-Host "==> Compiling $($JavaFiles.Count) Java source files with JDK 21 ..." -ForegroundColor Cyan
& javac -encoding UTF-8 -d $OutDir -cp $Classpath "@$SourcesList"
if ($LASTEXITCODE -ne 0) {
    throw "Compilation failed with exit code $LASTEXITCODE"
}

Write-Host "==> Build succeeded! Output: $OutDir" -ForegroundColor Green
