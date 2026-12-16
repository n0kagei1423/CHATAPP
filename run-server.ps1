param(
    [int]$TcpPort = 9000,
    [int]$UdpPort = 9001
)

$Root = $PSScriptRoot
$OutDir = Join-Path $Root "target\classes"
$LibDir = Join-Path $Root "lib"

if (-not (Test-Path $OutDir)) {
    & (Join-Path $Root "build.ps1")
}

$Classpath = @($OutDir) + (Get-ChildItem -Path $LibDir -Filter "*.jar" | ForEach-Object { $_.FullName }) -join ";"
Write-Host "==> Starting SecureChat Server (TCP=$TcpPort, UDP=$UdpPort) ..." -ForegroundColor Green
& java "-Dfile.encoding=UTF-8" -cp $Classpath com.chatapp.server.ChatServer $TcpPort $UdpPort
