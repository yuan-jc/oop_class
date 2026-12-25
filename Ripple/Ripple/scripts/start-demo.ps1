[CmdletBinding()]
param(
    [ValidateSet('start','stop','restart','status')][string]$Action = 'start',
    [switch]$NoBrowser,
    [switch]$Build,
    [string]$Maven = '',
    [ValidateRange(1024,65535)][int]$ServerApiPort = 24101,
    [ValidateRange(1024,65535)][int]$ClientApiPort = 24102,
    [ValidateRange(1024,65535)][int]$ServerUiPort = 24180,
    [ValidateRange(1024,65535)][int]$ClientUiPort = 24181,
    [ValidateRange(5,300)][int]$TimeoutSeconds = 45
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$demo = Join-Path $root '.ripple-demo'
$stateFile = Join-Path $demo 'processes.json'
New-Item -ItemType Directory -Force -Path $demo | Out-Null
try { $lock = [IO.File]::Open((Join-Path $demo 'launcher.lock'), 'OpenOrCreate', 'ReadWrite', 'None') }
catch { throw 'Another demo launcher is running. Wait for it to finish.' }
$state = @()
function Read-State {
    if (Test-Path -LiteralPath $stateFile) {
        $parsed = Get-Content -LiteralPath $stateFile -Raw | ConvertFrom-Json
        foreach ($item in $parsed) { if ($item) { Write-Output $item } }
    }
}
function Owned-Process($entry) {
    if (!$entry) { return $null }
    $p = Get-Process -Id $entry.pid -ErrorAction SilentlyContinue
    if (!$p) { return $null }
    $info = Get-CimInstance Win32_Process -Filter "ProcessId=$($entry.pid)"
    if ($p.StartTime.ToUniversalTime().Ticks.ToString() -ne $entry.started -or !$info.CommandLine -or !$info.CommandLine.Contains("-Dripple.demo.owner=$($entry.token)")) {
        throw "PID $($entry.pid) does not match demo ownership. It will not be stopped. Inspect $stateFile manually."
    }
    return $p
}
function Write-State { ConvertTo-Json -InputObject @($script:state) -Depth 5 | Set-Content -LiteralPath $stateFile -Encoding UTF8 }
function Stop-Demo {
    # Validate every identity first; never terminate an unrelated/reused PID.
    $owned = @($script:state | ForEach-Object { Owned-Process $_ })
    foreach ($p in $owned) { if ($p) { Stop-Process -Id $p.Id; $p.WaitForExit(10000) | Out-Null } }
    $script:state = @(); Write-State
    Write-Host 'Demo stopped. Data and logs were preserved.'
}
function Wait-Ui($entry) {
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    while ((Get-Date) -lt $deadline) {
        if (!(Owned-Process $entry)) { throw "$($entry.role) exited. See $($entry.stderr) and $($entry.stdout)" }
        try {
            $r = Invoke-WebRequest -Uri $entry.url -UseBasicParsing -TimeoutSec 2
            if ($r.StatusCode -eq 200 -and $r.Content.Contains('demo-card')) { return }
        } catch { }
        Start-Sleep -Milliseconds 300
    }
    throw "HTTP readiness timed out: $($entry.url). See $($entry.stderr) and $($entry.stdout)"
}
try {
    $state = @(Read-State | Where-Object { $null -ne $_ })
    if ($Action -eq 'status') {
        foreach ($entry in $state) { Write-Host "$($entry.role): running=$(!!(Owned-Process $entry)) $($entry.url)" }
        if (!$state.Count) { Write-Host 'Demo is stopped.' }; return
    }
    if ($Action -eq 'stop' -or $Action -eq 'restart') { Stop-Demo; if ($Action -eq 'stop') { return } }
    $live = @($state | Where-Object { $null -ne (Owned-Process $_) })
    if ($live.Count) {
        if ($live.Count -ne 2) { throw 'Partial demo is running. Run start-demo.cmd restart to recover.' }
        foreach ($entry in $live) { Wait-Ui $entry; Write-Host "$($entry.role): $($entry.url)" }
        Write-Host 'Already running. Use start-demo.cmd restart to apply saved settings.'
        return # Repeated start never opens duplicate browser tabs.
    }
    $state = @(); Write-State
    $java = Get-Command java -ErrorAction SilentlyContinue
    if (!$java) { throw 'Java is missing. Install JDK 8 or newer and add java to PATH.' }
    # Windows PowerShell 5 treats java -version's normal stderr as an error record.
    $ErrorActionPreference = 'Continue'
    $javaVersion = & $java.Source -version 2>&1 | ForEach-Object { $_.ToString() } | Out-String
    $javaExit = $LASTEXITCODE
    $ErrorActionPreference = 'Stop'
    if ($javaExit -ne 0) { throw 'Java cannot run. Check your JDK installation.' }
    Write-Host $javaVersion.Trim()
    $archives = @('server','client') | ForEach-Object { Join-Path $root "ripple-$_/target/ripple-$_-publish.tar.gz" }
    $inputs = @(Get-ChildItem -LiteralPath $root -Recurse -File | Where-Object { $_.FullName -notmatch '[\\/](target|\.git|\.ripple-demo)[\\/]' -and ($_.Extension -eq '.java' -or $_.Name -eq 'pom.xml' -or $_.Name -eq 'assembly.xml') })
    $latest = ($inputs | Measure-Object -Property LastWriteTimeUtc -Maximum).Maximum
    $needsBuild = $Build -or @($archives | Where-Object { !(Test-Path -LiteralPath $_) -or (Get-Item -LiteralPath $_).LastWriteTimeUtc -lt $latest }).Count -gt 0
    if ($needsBuild) {
        if (!$Maven -and $env:MAVEN_HOME) { $Maven = Join-Path $env:MAVEN_HOME 'bin/mvn.cmd' }
        if (!$Maven) { $found = Get-Command mvn -ErrorAction SilentlyContinue; if ($found) { $Maven = $found.Source } }
        if (!$Maven -or !(Test-Path -LiteralPath $Maven)) { throw 'Build required: install Maven and add mvn to PATH, set MAVEN_HOME, or pass -Maven "C:\path with spaces\apache-maven\bin\mvn.cmd". Then run start-demo.cmd again.' }
        Push-Location $root
        try { & $Maven package; if ($LASTEXITCODE -ne 0) { throw "Maven package failed ($LASTEXITCODE). No demo processes started." } }
        finally { Pop-Location }
    }
    $tar = Get-Command tar -ErrorAction SilentlyContinue
    if (!$tar) { throw 'tar is required to extract the Maven release packages (included in current Windows versions).' }
    foreach ($role in @('server','client')) {
        $dist = Join-Path $demo "dist/$role"
        New-Item -ItemType Directory -Force -Path $dist | Out-Null
        & $tar.Source -xzf (Join-Path $root "ripple-$role/target/ripple-$role-publish.tar.gz") -C $dist
        if ($LASTEXITCODE -ne 0 -or !(Test-Path -LiteralPath "$dist/ripple-$role.jar") -or !(Test-Path -LiteralPath "$dist/lib/ripple-common-1.0.0.jar")) { throw "Invalid $role release archive." }
    }
    $config = Join-Path $demo 'ripple.properties'
    if (!(Test-Path -LiteralPath $config)) {
        # New demo only. Never overwrite the user's project settings or existing demo file.
        [IO.File]::WriteAllLines($config, @('demo.server.backend=sqlite','demo.client.backend=sqlite','ripple.wire.packedFrame=false','ripple.wire.frameCompression=false','ripple.wire.compact=false','ripple.sync.mode=single','ripple.delivery.mode=unordered','demo.pm.ready=false'), (New-Object Text.UTF8Encoding($false)))
    }
    # Freeze shared protocol choices for this pair. UI saves remain pending
    # until the next unified restart, including saves during startup.
    Copy-Item -LiteralPath $config -Destination (Join-Path $demo 'startup.properties') -Force
    $ports = @($ServerApiPort,$ClientApiPort,$ServerUiPort,$ClientUiPort)
    if (@($ports | Select-Object -Unique).Count -ne 4) { throw 'All four demo ports must be different.' }
    $listeners = @()
    try {
        foreach ($port in $ports) {
            $listener = New-Object Net.Sockets.TcpListener([Net.IPAddress]::Any, $port)
            $listener.Start(); $listeners += $listener
        }
    } catch { throw "A demo port is occupied ($($ports -join ', ')). Nothing was stopped. Choose free ports with -ServerApiPort / -ClientApiPort / -ServerUiPort / -ClientUiPort. $($_.Exception.Message)" }
    finally { foreach ($listener in $listeners) { $listener.Stop() } }
    New-Item -ItemType Directory -Force -Path (Join-Path $demo 'logs') | Out-Null
    try {
        foreach ($role in @('server','client')) {
            $token = [Guid]::NewGuid().ToString('N')
            $api = if ($role -eq 'server') { $ServerApiPort } else { $ClientApiPort }
            $ui = if ($role -eq 'server') { $ServerUiPort } else { $ClientUiPort }
            $out = Join-Path $demo "logs/$role-$token.out.log"
            $err = Join-Path $demo "logs/$role-$token.err.log"
            $jar = Join-Path $demo "dist/$role/ripple-$role.jar"
            $arguments = @('-Xms32m','-Xmx256m','-Dio.netty.eventLoopThreads=4',"-Dripple.demo.owner=$token",'-Dripple.demo=true','-Daddress=127.0.0.1',"-DapiPort=$api", "-DuiPort=$ui", "-Dnodes=1:127.0.0.1:$ServerApiPort",'-DcandidateCount=1','-Ddivisor=1','-Did=1','-Dprotocol=star','-jar',('"' + $jar + '"'))
            $p = Start-Process -FilePath $java.Source -ArgumentList $arguments -WorkingDirectory $demo -WindowStyle Hidden -RedirectStandardOutput $out -RedirectStandardError $err -PassThru
            $entry = [pscustomobject]@{role=$role;pid=$p.Id;started=$p.StartTime.ToUniversalTime().Ticks.ToString();token=$token;url="http://127.0.0.1:$ui/Runtime";stdout=$out;stderr=$err}
            $state += $entry; Write-State
            Wait-Ui $entry
            Write-Host "$role ready: $($entry.url)"
        }
    } catch {
        $failure = $_
        foreach ($entry in $state) { Write-Host "--- $($entry.role) diagnostics ---"; Get-Content -LiteralPath $entry.stderr -Tail 15 -ErrorAction SilentlyContinue | Write-Host }
        Stop-Demo
        throw $failure
    }
    if (!$NoBrowser) { foreach ($entry in $state) { Start-Process -FilePath $entry.url } }
    Write-Host 'Ready. Stop: start-demo.cmd stop | Apply saved settings: start-demo.cmd restart'
} finally { $lock.Dispose() }
