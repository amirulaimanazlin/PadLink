# Installs PadLink for the current user (no admin needed) and makes it start at every sign-in.
#   powershell -ExecutionPolicy Bypass -File tools\install-pc.ps1 [-Exe path\to\PadLink.exe]
# Installs to %LOCALAPPDATA%\Programs\PadLink, adds a Start menu shortcut, registers it under
# HKCU\...\Run (the tray menu's "Start with Windows"), replaces any running copy and starts it.
# Pairings and settings in %APPDATA%\PadLink are kept.
param(
    [string]$Exe = (Join-Path $PSScriptRoot '..\dist\pc\PadLink.exe')
)
$ErrorActionPreference = 'Stop'

$Exe = (Resolve-Path $Exe).Path
$dir = Join-Path $env:LOCALAPPDATA 'Programs\PadLink'
$target = Join-Path $dir 'PadLink.exe'

# Stop running copies (an old build, or one started with "dotnet run"), so the new one can start
# (only one PadLink runs at a time) and the file can be replaced.
$running = Get-Process -Name PadLink -ErrorAction SilentlyContinue
foreach ($p in $running) {
    Write-Host "Stopping running PadLink (PID $($p.Id))"
    $p.CloseMainWindow() | Out-Null
    Stop-Process -Id $p.Id -Force -ErrorAction SilentlyContinue
}
if ($running) { Start-Sleep -Seconds 1 }

New-Item -ItemType Directory -Force $dir | Out-Null
Copy-Item $Exe $target -Force
Write-Host "Installed $target"

# Start menu shortcut.
$programs = [Environment]::GetFolderPath('Programs')
$shell = New-Object -ComObject WScript.Shell
$link = $shell.CreateShortcut((Join-Path $programs 'PadLink.lnk'))
$link.TargetPath = $target
$link.WorkingDirectory = $dir
$link.Description = 'Use your phone as a trackpad, keyboard and remote for this PC'
$link.Save()
Write-Host 'Added a Start menu shortcut'

# Start at sign-in (same value the tray menu's "Start with Windows" uses).
Set-ItemProperty -Path 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Run' -Name 'PadLink' -Value "`"$target`""
Write-Host 'PadLink will start when you sign in'

Start-Process $target -WorkingDirectory $dir
Write-Host 'PadLink is running (look for the phone icon in the tray).'
