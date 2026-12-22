<#
.SYNOPSIS
    Wakes unattended from hibernate, optionally connects to a configured Wi-Fi SSID,
    runs SpookCue's whenjumpscare.com scraper in an isolated clone, pushes any
    new/updated movie files to GitHub, and returns to hibernate if unattended.

    Runs locally because GitHub Actions datacenter IPs receive HTTP 403 from
    whenjumpscare.com, while daily TMDB enrichment runs in GitHub Actions.
#>
[CmdletBinding()]
param(
    [switch]$SkipHibernate,
    [string]$WifiName = $env:SPOOKCUE_WIFI_SSID,
    [string]$WifiInterface = "Wi-Fi",
    [string]$RepoUrl = "https://github.com/aarav-fred-mehta/SpookCue.git",
    [string]$BaseDir = "$env:LOCALAPPDATA\SpookCueScraper",
    [string]$PythonExe = $env:SPOOKCUE_PYTHON_EXE
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$LogDir = Join-Path $BaseDir "logs"
$RepoDir = Join-Path $BaseDir "repo"
New-Item -ItemType Directory -Path $LogDir -Force | Out-Null
$LogFile = Join-Path $LogDir ("scrape_{0}.log" -f (Get-Date -Format "yyyy-MM-dd_HHmmss"))
$LatestLog = Join-Path $LogDir "latest.log"

# Keep only last 14 days of logs
Get-ChildItem -Path $LogDir -Filter "scrape_*.log" -ErrorAction SilentlyContinue |
    Where-Object { $_.LastWriteTime -lt (Get-Date).AddDays(-14) } |
    Remove-Item -Force -ErrorAction SilentlyContinue

function Write-Log {
    param([string]$Message)
    $line = "{0} {1}" -f (Get-Date -Format "yyyy-MM-dd HH:mm:ss"), $Message
    Add-Content -Path $LogFile -Value $line -Encoding UTF8
    [Console]::WriteLine($line)
}

function Invoke-LoggedCommand {
    param(
        [string]$FilePath,
        [string[]]$ArgumentList
    )
    $prevPref = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        $output = & $FilePath @ArgumentList 2>&1
        foreach ($item in $output) {
            if ($null -ne $item) {
                $text = $item.ToString().TrimEnd()
                if ($text) {
                    Write-Log $text
                }
            }
        }
        return [int]$LASTEXITCODE
    } finally {
        $ErrorActionPreference = $prevPref
    }
}

function Capture-NativeOutput {
    param(
        [string]$FilePath,
        [string[]]$ArgumentList
    )
    $prevPref = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        $output = (& $FilePath @ArgumentList 2>&1 | ForEach-Object { if ($null -ne $_) { $_.ToString() } }) -join "`n"
        return [pscustomobject]@{
            ExitCode = [int]$LASTEXITCODE
            Output   = $output
        }
    } finally {
        $ErrorActionPreference = $prevPref
    }
}

Add-Type -TypeDefinition @"
using System;
using System.Runtime.InteropServices;
using System.Text;

public static class SpookCuePower {
    [StructLayout(LayoutKind.Sequential)]
    public struct LASTINPUTINFO {
        public uint cbSize;
        public uint dwTime;
    }

    [DllImport("kernel32.dll", SetLastError = true)]
    public static extern uint SetThreadExecutionState(uint esFlags);

    [DllImport("user32.dll")]
    public static extern bool GetLastInputInfo(ref LASTINPUTINFO plii);

    [DllImport("user32.dll", SetLastError = true)]
    public static extern IntPtr OpenInputDesktop(uint dwFlags, bool fInherit, uint dwDesiredAccess);

    [DllImport("user32.dll", SetLastError = true)]
    public static extern bool CloseDesktop(IntPtr hDesktop);

    [DllImport("user32.dll", SetLastError = true, CharSet = CharSet.Unicode)]
    public static extern bool GetUserObjectInformationW(IntPtr hObj, int nIndex, StringBuilder pvInfo, int nLength, out int lpnLengthNeeded);

    public static uint GetLastInputTick() {
        LASTINPUTINFO lii = new LASTINPUTINFO();
        lii.cbSize = (uint)Marshal.SizeOf(typeof(LASTINPUTINFO));
        if (GetLastInputInfo(ref lii)) {
            return lii.dwTime;
        }
        return 0;
    }

    public static uint GetIdleMs() {
        LASTINPUTINFO lii = new LASTINPUTINFO();
        lii.cbSize = (uint)Marshal.SizeOf(typeof(LASTINPUTINFO));
        if (GetLastInputInfo(ref lii)) {
            unchecked {
                return (uint)Environment.TickCount - lii.dwTime;
            }
        }
        return 0;
    }

    public static bool IsDesktopLocked() {
        IntPtr hDesk = OpenInputDesktop(0, false, 0x0001);
        if (hDesk == IntPtr.Zero) {
            return true;
        }
        try {
            StringBuilder sb = new StringBuilder(256);
            int needed;
            if (GetUserObjectInformationW(hDesk, 2, sb, sb.Capacity * 2, out needed)) {
                return !string.Equals(sb.ToString(), "Default", StringComparison.OrdinalIgnoreCase);
            }
            return true;
        } finally {
            CloseDesktop(hDesk);
        }
    }
}
"@ -ErrorAction SilentlyContinue

function Test-IsWorkstationLocked {
    $hasLogonUi = (Get-Process -Name "LogonUI" -ErrorAction SilentlyContinue | Measure-Object).Count -gt 0
    return $hasLogonUi -or [SpookCuePower]::IsDesktopLocked()
}

function Test-WokeRecently {
    param([datetime]$ReferenceTime, [int]$WindowMinutes = 5)
    try {
        $ev = Get-WinEvent -FilterHashtable @{
            LogName      = "System"
            ProviderName = "Microsoft-Windows-Power-Troubleshooter"
            StartTime    = $ReferenceTime.AddMinutes(-$WindowMinutes)
        } -MaxEvents 1 -ErrorAction SilentlyContinue
        return $null -ne $ev
    } catch {
        return $false
    }
}

function Invoke-GitWithRetry {
    param(
        [string[]]$ArgumentList,
        [int]$Attempts = 3,
        [int]$DelaySeconds = 5
    )
    for ($i = 1; $i -le $Attempts; $i++) {
        $rc = Invoke-LoggedCommand -FilePath "git.exe" -ArgumentList $ArgumentList
        if ($rc -eq 0) {
            return 0
        }
        if ($i -lt $Attempts) {
            Write-Log "git command failed (exit $rc); retrying in ${DelaySeconds}s ($i/$Attempts)..."
            Start-Sleep -Seconds $DelaySeconds
        }
    }
    return 1
}

function Test-TcpHost {
    param([string]$HostName, [int]$Port = 443, [int]$TimeoutMs = 4000)
    $client = New-Object System.Net.Sockets.TcpClient
    try {
        $ar = $client.BeginConnect($HostName, $Port, $null, $null)
        if ($ar.AsyncWaitHandle.WaitOne($TimeoutMs, $false)) {
            $client.EndConnect($ar)
            return $true
        }
        return $false
    } catch {
        return $false
    } finally {
        $client.Close()
    }
}

function Enable-WifiAndConnect {
    param(
        [string]$Ssid,
        [string]$InterfaceName
    )

    Write-Log "Ensuring Wi-Fi adapter '$InterfaceName' is enabled..."
    try {
        $adapter = Get-NetAdapter -Name $InterfaceName -ErrorAction SilentlyContinue
        if ($adapter -and ($adapter.AdminStatus -ne "Up" -or $adapter.Status -eq "Disabled")) {
            Enable-NetAdapter -Name $InterfaceName -Confirm:$false -ErrorAction Stop
            Write-Log "Enabled network adapter '$InterfaceName'."
            Start-Sleep -Seconds 3
        }
    } catch {
        Write-Log "Enable-NetAdapter skipped/non-fatal: $($_.Exception.Message)"
    }

    # Turn on Windows Software Wi-Fi Radio if toggled Off
    try {
        Add-Type -AssemblyName System.Runtime.WindowsRuntime | Out-Null
        $asTaskGeneric = ([System.WindowsRuntimeSystemExtensions].GetMethods() |
            Where-Object {
                $_.Name -eq 'AsTask' -and
                $_.GetParameters().Count -eq 1 -and
                $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1'
            })[0]

        function Await-WinRtOp($WinRtOp, [Type]$ResultType) {
            $netTask = $asTaskGeneric.MakeGenericMethod($ResultType).Invoke($null, @($WinRtOp))
            $netTask.Wait(-1) | Out-Null
            return $netTask.Result
        }

        [Windows.Devices.Radios.Radio, Windows.System.Devices, ContentType = WindowsRuntime] | Out-Null
        [Windows.Devices.Radios.RadioAccessStatus, Windows.System.Devices, ContentType = WindowsRuntime] | Out-Null
        [Windows.Devices.Radios.RadioState, Windows.System.Devices, ContentType = WindowsRuntime] | Out-Null
        [Windows.Devices.Radios.RadioKind, Windows.System.Devices, ContentType = WindowsRuntime] | Out-Null

        $radios = Await-WinRtOp ([Windows.Devices.Radios.Radio]::GetRadiosAsync()) ([System.Collections.Generic.IReadOnlyList[Windows.Devices.Radios.Radio]])
        foreach ($radio in $radios) {
            if ($radio.Kind -eq [Windows.Devices.Radios.RadioKind]::WiFi -and $radio.State -ne [Windows.Devices.Radios.RadioState]::On) {
                $status = Await-WinRtOp ($radio.SetStateAsync([Windows.Devices.Radios.RadioState]::On)) ([Windows.Devices.Radios.RadioAccessStatus])
                Write-Log "Turned Wi-Fi software radio On (status: $status)."
                Start-Sleep -Seconds 3
            }
        }
    } catch {
        Write-Log "WinRT Wi-Fi radio check note: $($_.Exception.Message)"
    }

    # Ensure auto-connect is enabled on the saved profile when a target SSID is configured.
    if ([string]::IsNullOrWhiteSpace($Ssid)) {
        Write-Log "No WifiName / SPOOKCUE_WIFI_SSID configured; waiting for active network connectivity..."
        $deadline = (Get-Date).AddSeconds(45)
        while ((Get-Date) -lt $deadline) {
            if ((Test-TcpHost -HostName "github.com") -and (Test-TcpHost -HostName "www.whenjumpscare.com")) {
                Write-Log "Active network connection verified and HTTPS hosts are reachable."
                return $true
            }
            Start-Sleep -Seconds 2
        }
        Write-Log "ERROR: Network unreachable after 45s wait."
        return $false
    }

    $null = Capture-NativeOutput -FilePath "netsh.exe" -ArgumentList @("wlan", "set", "profileparameter", "name=$Ssid", "connectionmode=auto")

    $deadline = (Get-Date).AddSeconds(45)
    $lastAttempt = [DateTime]::MinValue
    while ((Get-Date) -lt $deadline) {
        $wlanRes = Capture-NativeOutput -FilePath "netsh.exe" -ArgumentList @("wlan", "show", "interfaces")
        $wlanInfo = $wlanRes.Output
        $isConnectedTarget = ($wlanInfo -match "(?im)^\s*State\s*:\s*connected") -and ($wlanInfo -match ("(?im)^\s*SSID\s*:\s*" + [regex]::Escape($Ssid) + "\s*$"))
        if (-not $isConnectedTarget -and ((Get-Date) - $lastAttempt).TotalSeconds -ge 8) {
            Write-Log "Connecting Wi-Fi interface '$InterfaceName' to '$Ssid'..."
            $connRes = Capture-NativeOutput -FilePath "netsh.exe" -ArgumentList @("wlan", "connect", "name=$Ssid", "interface=$InterfaceName")
            if ($connRes.Output.Trim()) {
                Write-Log ("netsh wlan connect: " + $connRes.Output.Trim())
            }
            $lastAttempt = Get-Date
        }

        if ($isConnectedTarget) {
            if ((Test-TcpHost -HostName "github.com") -and (Test-TcpHost -HostName "www.whenjumpscare.com")) {
                Start-Sleep -Seconds 2
                Write-Log "Wi-Fi connected to '$Ssid' and HTTPS hosts are reachable."
                return $true
            } else {
                Write-Log "Wi-Fi connected to '$Ssid'; waiting for DNS/gateway..."
            }
        }
        Start-Sleep -Seconds 2
    }

    # Fallback check in case Ethernet already provides connectivity while Wi-Fi failed
    if ((Test-TcpHost -HostName "github.com") -and (Test-TcpHost -HostName "www.whenjumpscare.com")) {
        Write-Log "Network reachable via active connection despite Wi-Fi check timeout."
        return $true
    }
    Write-Log "ERROR: Network unreachable after 45s wait."
    return $false
}

$ES_CONTINUOUS = [uint32]::Parse("80000000", [System.Globalization.NumberStyles]::HexNumber)
$ES_SYSTEM_REQUIRED = [uint32]1
$scriptStartTime = Get-Date
$initialLastInputTick = [SpookCuePower]::GetLastInputTick()
$wasLockedAtStart = Test-IsWorkstationLocked

Write-Log "=== SpookCue local wake-and-scrape started (PID=$PID, Locked=$wasLockedAtStart) ==="
[void][SpookCuePower]::SetThreadExecutionState($ES_CONTINUOUS -bor $ES_SYSTEM_REQUIRED)

try {
    $netOk = Enable-WifiAndConnect -Ssid $WifiName -InterfaceName $WifiInterface
    if (-not $netOk) {
        throw "Could not establish network connectivity."
    }

    if (-not (Test-Path (Join-Path $RepoDir ".git"))) {
        Write-Log "Cloning repository into isolated runner directory: $RepoDir"
        New-Item -ItemType Directory -Path (Split-Path $RepoDir -Parent) -Force | Out-Null
        $rc = Invoke-GitWithRetry -ArgumentList @("clone", "--branch", "main", $RepoUrl, $RepoDir)
        if ($rc -ne 0) {
            throw "git clone failed after retries"
        }
    } else {
        Write-Log "Syncing isolated clone at $RepoDir with origin/main..."
        $rc = Invoke-GitWithRetry -ArgumentList @("-C", $RepoDir, "fetch", "origin", "main")
        if ($rc -ne 0) { throw "git fetch failed after retries" }
        $rc = Invoke-LoggedCommand -FilePath "git.exe" -ArgumentList @("-C", $RepoDir, "checkout", "main")
        if ($rc -ne 0) { throw "git checkout failed ($rc)" }
        $rc = Invoke-LoggedCommand -FilePath "git.exe" -ArgumentList @("-C", $RepoDir, "reset", "--hard", "origin/main")
        if ($rc -ne 0) { throw "git reset failed ($rc)" }
        $rc = Invoke-LoggedCommand -FilePath "git.exe" -ArgumentList @("-C", $RepoDir, "clean", "-fd")
        if ($rc -ne 0) { throw "git clean failed ($rc)" }
    }

    if ([string]::IsNullOrWhiteSpace($PythonExe) -or -not (Test-Path $PythonExe)) {
        $cmdPy = Get-Command python -ErrorAction Stop
        $PythonExe = $cmdPy.Source
    }

    $env:PYTHONPATH = Join-Path $RepoDir "scraper\src"
    Write-Log "Running whenjumpscare.com scraper (--mode whenjumpscare --update-sitemap)..."
    $dataDir = Join-Path $RepoDir "data"
    $rc = Invoke-LoggedCommand -FilePath $PythonExe -ArgumentList @("-m", "spookcue_scraper", "--data-dir", $dataDir, "--mode", "whenjumpscare", "--update-sitemap")
    if ($rc -ne 0) {
        throw "spookcue_scraper exited with code $rc"
    }

    $dataChanged = (Capture-NativeOutput -FilePath "git.exe" -ArgumentList @("-C", $RepoDir, "status", "--porcelain", "--", "data/")).Output.Trim()
    if ($dataChanged) {
        $userName = (Capture-NativeOutput -FilePath "git.exe" -ArgumentList @("config", "--get", "user.name")).Output.Trim()
        $userEmail = (Capture-NativeOutput -FilePath "git.exe" -ArgumentList @("config", "--get", "user.email")).Output.Trim()
        if ($userName) { $null = Invoke-LoggedCommand -FilePath "git.exe" -ArgumentList @("-C", $RepoDir, "config", "user.name", $userName) }
        if ($userEmail) { $null = Invoke-LoggedCommand -FilePath "git.exe" -ArgumentList @("-C", $RepoDir, "config", "user.email", $userEmail) }

        $rc = Invoke-LoggedCommand -FilePath "git.exe" -ArgumentList @("-C", $RepoDir, "add", "data/", "scraper/src/spookcue_scraper/data/whenjumpscare_sitemap.xml")
        if ($rc -ne 0) { throw "git add failed ($rc)" }
        $rc = Invoke-LoggedCommand -FilePath "git.exe" -ArgumentList @("-C", $RepoDir, "commit", "-m", "chore(data): whenjumpscare local sync")
        if ($rc -ne 0) { throw "git commit failed ($rc)" }

        $rc = Invoke-GitWithRetry -ArgumentList @("-C", $RepoDir, "pull", "--rebase", "origin", "main")
        if ($rc -ne 0) { throw "git pull --rebase failed after retries" }
        $rc = Invoke-GitWithRetry -ArgumentList @("-C", $RepoDir, "push", "origin", "main")
        if ($rc -ne 0) { throw "git push failed after retries" }

        Write-Log "Pushed whenjumpscare updates to GitHub (will trigger TMDB sync)."
    } else {
        Write-Log "No movie data changes found; skipping git commit/push."
    }
} catch {
    Write-Log "ERROR: $($_.Exception.Message)"
} finally {
    [void][SpookCuePower]::SetThreadExecutionState($ES_CONTINUOUS)
    $finalLastInputTick = [SpookCuePower]::GetLastInputTick()
    $isLockedNow = Test-IsWorkstationLocked
    $wokeRecently = Test-WokeRecently -ReferenceTime $scriptStartTime -WindowMinutes 5
    $inWakeWindow = ($scriptStartTime.Hour -eq 3) -or ($scriptStartTime.Hour -eq 2 -and $scriptStartTime.Minute -ge 55)
    Copy-Item -Path $LogFile -Destination $LatestLog -Force -ErrorAction SilentlyContinue

    if ($SkipHibernate) {
        Write-Log "SkipHibernate specified; leaving PC awake."
    } elseif (-not ($wasLockedAtStart -and $isLockedNow)) {
        Write-Log "Workstation unlocked (wasLocked=$wasLockedAtStart, isLockedNow=$isLockedNow); leaving PC awake."
    } elseif (-not $wokeRecently) {
        Write-Log "Laptop was already awake prior to scheduled run (no recent resume event); leaving PC awake."
    } elseif (-not $inWakeWindow) {
        Write-Log "Run occurred outside 03:00 AM wake window (catch-up run); leaving PC awake."
    } elseif ($finalLastInputTick -ne $initialLastInputTick) {
        Write-Log "User input detected during run; leaving PC awake."
    } else {
        Write-Log "Unattended 03:00 AM wake run finished cleanly (locked & idle); returning PC to hibernate in 5 seconds..."
        Copy-Item -Path $LogFile -Destination $LatestLog -Force -ErrorAction SilentlyContinue
        Start-Sleep -Seconds 5
        Start-Process -FilePath "shutdown.exe" -ArgumentList "/h" -WindowStyle Hidden
    }
}
