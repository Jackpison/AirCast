# Photographs the pages of the installer, up to its Install button, in dark and in light mode.
#   show-setup.ps1 -Setup build\packages\AirCast-0.2.0-Windows-setup.exe -Out build\setup-pages
param([Parameter(Mandatory)][string]$Setup, [Parameter(Mandatory)][string]$Out)
$ErrorActionPreference = "Stop"
Add-Type -AssemblyName System.Windows.Forms, System.Drawing
Add-Type @"
using System; using System.Runtime.InteropServices;
public static class Win {
  [StructLayout(LayoutKind.Sequential)] public struct Rect { public int L, T, R, B; }
  [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr h, out Rect r);
  [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr h);
  [DllImport("user32.dll")] public static extern bool SetProcessDPIAware();
}
"@
[Win]::SetProcessDPIAware() | Out-Null
New-Item -ItemType Directory -Force $Out | Out-Null
$theme = "HKCU:\Software\Microsoft\Windows\CurrentVersion\Themes\Personalize"
New-Item -Force $theme | Out-Null
foreach ($mode in "dark", "light") {
  Set-ItemProperty $theme AppsUseLightTheme ([int]($mode -eq "light")) -Type DWord
  Start-Process -FilePath $Setup
  $wizard = $null
  for ($i = 0; $i -lt 60 -and -not $wizard; $i++) {
    Start-Sleep -Milliseconds 500
    $wizard = Get-Process | Where-Object { $_.MainWindowTitle -like "Setup - AirCast*" } | Select-Object -First 1
  }
  if (-not $wizard) { throw "The installer did not open" }
  foreach ($page in "1-welcome", "2-install-for", "3-folder", "4-desktop-icon") {
    Start-Sleep -Seconds 1
    $r = New-Object Win+Rect
    [Win]::GetWindowRect($wizard.MainWindowHandle, [ref]$r) | Out-Null
    $image = New-Object Drawing.Bitmap ($r.R - $r.L), ($r.B - $r.T)
    [Drawing.Graphics]::FromImage($image).CopyFromScreen($r.L, $r.T, 0, 0, $image.Size)
    $image.Save((Join-Path (Resolve-Path $Out).Path "$mode-$page.png"))
    if ($page -notlike "4*") { [Win]::SetForegroundWindow($wizard.MainWindowHandle) | Out-Null; [Windows.Forms.SendKeys]::SendWait("{ENTER}") }
  }
  $wizard | Stop-Process -Force
  Get-Process | Where-Object { $_.Name -like "AirCast-*-setup*" } | Stop-Process -Force -ErrorAction SilentlyContinue
  Start-Sleep -Seconds 1
}
