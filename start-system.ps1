param([int]$UiPort=18080,[int]$ApiPort=18082,[ValidateSet("sender","receiver")][string]$Role="sender",[int]$ReceivePort=19021)
$ErrorActionPreference='Stop'
$root=$PSScriptRoot
$backendProcess=$null
$bridgeProcess=$null
function Wait-Ready([string]$url,$process){
    for($i=0;$i -lt 100;$i++){
        if($process.HasExited){throw "Service exited. Read logs in $root\runtime\logs\$Role"}
        try { $null=Invoke-RestMethod -Uri $url -TimeoutSec 1; return } catch { Start-Sleep -Milliseconds 300 }
    }
    throw "Service startup timed out: $url. Read runtime\logs\$Role."
}
try {
    $java=(Get-Command java -ErrorAction Stop).Source
    $node=(Get-Command node -ErrorAction Stop).Source
    $javaInfo=(& $java --version | Out-String)
    if($javaInfo -notmatch '(?:openjdk|java)\s+(\d+)' -or [int]$Matches[1] -lt 17){throw 'Java 17 or newer is required. Check java -version.'}
    $nodeInfo=(& $node --version | Out-String)
    if($nodeInfo -notmatch 'v(\d+)' -or [int]$Matches[1] -lt 18){throw 'Node.js 18.17 or newer is required.'}
    foreach($port in @($UiPort,$ApiPort)){
        $listener=New-Object System.Net.Sockets.TcpListener([System.Net.IPAddress]::Loopback,$port)
        try{$listener.Start()}finally{$listener.Stop()}
    }
    $jar=Join-Path $root 'runtime\wheel-replay-system.jar'
    if(!(Test-Path $jar)){throw 'Missing runtime\wheel-replay-system.jar. Fully extract the complete release ZIP.'}
    if(!(Test-Path (Join-Path $root 'frontend\dist\index.html'))){throw 'Missing built frontend. Fully extract the complete release ZIP.'}
    $logs=Join-Path $root "runtime\logs\$Role";New-Item -ItemType Directory -Force -Path $logs | Out-Null
    $backendProcess=Start-Process -FilePath $java -ArgumentList @('-Xms128m','-Xmx1536m','-jar',('"'+$jar+'"'),"--server.port=$ApiPort",'--server.address=127.0.0.1',"--wheel.runtime.role=$Role","--wheel.replay.receive-port=$ReceivePort","--wheel.replay.input-port=$(if($Role -eq 'receiver'){0}else{19020})",'--wheel.recording.dir=../runtime/wheel-recordings') -WorkingDirectory (Join-Path $root 'backend') -RedirectStandardOutput (Join-Path $logs 'backend.log') -RedirectStandardError (Join-Path $logs 'backend-error.log') -PassThru
    Wait-Ready "http://127.0.0.1:$ApiPort/api/wheel/replay/options" $backendProcess
    $env:BRIDGE_HOST='127.0.0.1';$env:BRIDGE_PORT="$UiPort";$env:BACKEND_URL="http://127.0.0.1:$ApiPort";$env:AUTO_START_RECEIVER='false';$env:DEFAULT_RECEIVER_PORT='18081';$env:DEFAULT_RECEIVER_BOOTSTRAP_PORT="$UiPort"
    $bridgeProcess=Start-Process -FilePath $node -ArgumentList @('src/server.mjs') -WorkingDirectory (Join-Path $root 'bridge') -RedirectStandardOutput (Join-Path $logs 'bridge.log') -RedirectStandardError (Join-Path $logs 'bridge-error.log') -PassThru
    Wait-Ready "http://127.0.0.1:$UiPort/api/wheel/replay/options" $bridgeProcess
    $page=if($Role -eq "receiver"){"wheel-receiver"}else{"wheel"};$url="http://127.0.0.1:$UiPort/$page";Write-Host "Ready: $url";Write-Host 'Use the page to select capture, algorithm and level, then start. Ctrl+C stops these services.'
    Start-Process $url
    while(!$backendProcess.HasExited -and !$bridgeProcess.HasExited){Start-Sleep -Milliseconds 500}
    throw 'A service exited. Read runtime\logs.'
} finally {
    foreach($p in @($bridgeProcess,$backendProcess)){if($null -ne $p -and !$p.HasExited){Stop-Process -Id $p.Id -ErrorAction SilentlyContinue}}
}
