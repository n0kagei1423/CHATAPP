param(
    [string]$HostAddress = "127.0.0.1",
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
Write-Host "==> Starting SecureChat Client ..." -ForegroundColor Cyan
& java "-Dfile.encoding=UTF-8" "--add-opens" "java.base/java.lang=ALL-UNNAMED" -cp $Classpath com.chatapp.client.ChatClientApp $HostAddress $TcpPort $UdpPort
