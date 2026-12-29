# Makes the installer and the portable zip from the app folder, and tries both out.
#   make-setup.ps1 -Version 0.2.0 -App build\packaging\AirCast -Out build\packages
param([Parameter(Mandatory)][string]$Version, [Parameter(Mandatory)][string]$App, [Parameter(Mandatory)][string]$Out)
$ErrorActionPreference = "Stop"
$App = (Resolve-Path $App).Path; $Out = (Resolve-Path $Out).Path
$tmp = Join-Path ([IO.Path]::GetTempPath()) "aircast-setup"
Remove-Item -Recurse -Force $tmp -ErrorAction SilentlyContinue
New-Item -ItemType Directory $tmp | Out-Null

function Run($file, $arguments, $what) {
  $p = Start-Process -FilePath $file -ArgumentList $arguments -PassThru
  if (-not $p.WaitForExit(180000)) { $p.Kill(); throw "$what did not end" }
  if ($p.ExitCode -ne 0) { throw "$what failed ($($p.ExitCode))" }
}

# --- The installer. Inno Setup is pinned, and checked before it runs.
$inno = "$tmp\innosetup.exe"
Invoke-WebRequest "https://github.com/jrsoftware/issrc/releases/download/is-6_7_4/innosetup-6.7.4.exe" -OutFile $inno
if ((Get-FileHash $inno -Algorithm SHA256).Hash -ne "a549929319f9120716677c685535ca4671e4b937b5fdc87e2585f32d8eb30e8c") { throw "Inno Setup is not the file expected" }
$quiet = "/VERYSILENT", "/SUPPRESSMSGBOXES", "/NORESTART"
Run $inno ($quiet + "/CURRENTUSER" + "/DIR=$tmp\inno") "Installing Inno Setup"
& "$tmp\inno\ISCC.exe" /Qp "/DMyVersion=$Version" "/DSource=$App" "/O$Out" "$PSScriptRoot\installer.iss"
if ($LASTEXITCODE -ne 0) { throw "Building the installer failed" }
$setup = "$Out\AirCast-$Version-Windows-setup.exe"

# --- The portable zip. A folder "Data" next to the program is what makes it portable (Settings.kt).
$portable = "$tmp\AirCast"
Copy-Item -Recurse $App $portable
New-Item -ItemType Directory "$portable\Data" | Out-Null
Set-Content "$portable\Data\About this folder.txt" "AirCast keeps its settings here, so it can move with them, for example on a USB stick.`r`nIt holds this copy's private keys: do not share it. Without this folder, settings are kept in your Windows profile."
$zip = "$Out\AirCast-$Version-Windows-portable.zip"
Compress-Archive $portable $zip

# --- Try both, as a person would get them.
$profileSettings = "$env:APPDATA\AirCast"
if (Test-Path $profileSettings) { throw "$profileSettings exists already, so this cannot tell who made it" }
Expand-Archive $zip "$tmp\stick"
Run "$tmp\stick\AirCast\AirCast.exe" "--self-test" "The portable app"
Run "$tmp\stick\AirCast\AirCast.exe" "--where-settings=$tmp\where.txt" "The portable app"
$where = (Get-Content -Raw $tmp\where.txt).Trim()
if ($where -ne "$tmp\stick\AirCast\Data") { throw "The portable app keeps its settings in $where" }
Write-Host "Portable: starts, and keeps its settings in its own folder"

$target = "$tmp\installed"
foreach ($round in "Installing", "Updating") {
  Run $setup ($quiet + "/CURRENTUSER" + "/DIR=$target") $round
  Run "$target\AirCast.exe" "--self-test" "The installed app"
}
if (Test-Path "$target\Data") { throw "The installed app would be portable" }
Run "$target\AirCast.exe" "--where-settings=$tmp\where.txt" "The installed app"
$where = (Get-Content -Raw $tmp\where.txt).Trim()
if ($where -ne $profileSettings) { throw "The installed app keeps its settings in $where" }
if (-not (Test-Path "$([Environment]::GetFolderPath('Programs'))\AirCast.lnk")) { throw "There is no entry in the Start menu" }
Run "$target\unins000.exe" $quiet "Uninstalling"
for ($i = 0; $i -lt 20 -and (Test-Path "$target\AirCast.exe"); $i++) { Start-Sleep -Milliseconds 500 }
if (Test-Path "$target\AirCast.exe") { throw "Uninstalling left the app behind" }
Write-Host "Installer: installs, updates, starts and uninstalls"
