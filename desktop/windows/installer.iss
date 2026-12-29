; AirCast setup for Windows, built by make-setup.ps1 with Inno Setup 6.
; A page asks who it is for: only me (the default: no administrator rights, into %LOCALAPPDATA%\Programs\AirCast)
; or anyone who uses this computer (C:\Program Files\AirCast). /CURRENTUSER and /ALLUSERS choose without asking.
; Settings live in the user's profile, so updates never touch them.

#ifndef MyVersion
  #error Pass /DMyVersion=x.y.z
#endif
#ifndef Source
  #error Pass /DSource=<folder with AirCast.exe>
#endif

[Setup]
; Never change this: it is how a new version finds the old one.
AppId={{6B1D6A0E-6C0F-4D5E-9D53-3F0C5A8A2D11}
AppName=AirCast
AppVersion={#MyVersion}
AppVerName=AirCast {#MyVersion}
AppPublisher=Jackpison
AppPublisherURL=https://jackpison.github.io/AirCast/
AppSupportURL=https://github.com/Jackpison/AirCast/issues
AppUpdatesURL=https://github.com/Jackpison/AirCast/releases
VersionInfoVersion={#MyVersion}
DefaultDirName={autopf}\AirCast
DisableProgramGroupPage=yes
PrivilegesRequired=lowest
; Inno's own question comes before the wizard. The page below asks instead.
PrivilegesRequiredOverridesAllowed=commandline
UsePreviousPrivileges=yes
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
MinVersion=10.0
SetupIconFile=..\icons\aircast.ico
UninstallDisplayIcon={app}\AirCast.exe
UninstallDisplayName=AirCast
OutputBaseFilename=AirCast-{#MyVersion}-Windows-setup
Compression=lzma2/max
SolidCompression=yes
WizardStyle=modern dynamic
WizardImageFile=wizard\wizard-*.png
WizardImageBackColor=#0A0A0A
WizardSmallImageFile=wizard\small-*.png
WizardImageFileDynamicDark=wizard\wizard-*.png
WizardImageBackColorDynamicDark=#0A0A0A
WizardSmallImageFileDynamicDark=wizard\small-*.png
DisableWelcomePage=no
DisableReadyPage=yes
CloseApplications=yes
RestartApplications=no

[Languages]
Name: "english"; MessagesFile: "compiler:Default.isl"

[Messages]
SelectTasksLabel2=Select the additional tasks you would like Setup to perform while installing [name], then click Install.

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"

[InstallDelete]
; the libraries of the version before, whose names carry their version
Type: filesandordirs; Name: "{app}\app"
Type: filesandordirs; Name: "{app}\runtime"

[Files]
Source: "{#Source}\*"; DestDir: "{app}"; Excludes: "\Data"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{autoprograms}\AirCast"; Filename: "{app}\AirCast.exe"
Name: "{autodesktop}\AirCast"; Filename: "{app}\AirCast.exe"; Tasks: desktopicon

[Run]
Filename: "{app}\AirCast.exe"; Description: "{cm:LaunchProgram,AirCast}"; Flags: nowait postinstall skipifsilent

[Code]
const
  UninstallKey = 'Software\Microsoft\Windows\CurrentVersion\Uninstall\{6B1D6A0E-6C0F-4D5E-9D53-3F0C5A8A2D11}_is1';

var
  ScopePage: TInputOptionWizardPage;
  Relaunched: Boolean;

function HasParam(const Name: String): Boolean;
begin
  Result := Pos(Name, UpperCase(GetCmdTail)) > 0;
end;

// An update keeps the earlier choice.
function AskScope: Boolean;
begin
  Result := not HasParam('/ALLUSERS') and not HasParam('/CURRENTUSER') and
            not RegKeyExists(HKCU, UninstallKey) and not RegKeyExists(HKLM, UninstallKey);
end;

procedure InitializeWizard;
begin
  ScopePage := CreateInputOptionPage(wpWelcome, 'Install for', 'Who should be able to use AirCast on this computer?',
    'Installing for everyone needs an administrator.', True, False);
  ScopePage.Add('Only for me (' + GetUserNameString + ')');
  ScopePage.Add('Anyone who uses this computer');
  ScopePage.Values[0] := True;
end;

function ShouldSkipPage(PageID: Integer): Boolean;
begin
  Result := ((PageID = ScopePage.ID) and not AskScope) or ((PageID = wpWelcome) and HasParam('/SCOPECHOSEN'));
end;

procedure CurPageChanged(CurPageID: Integer);
begin
  if CurPageID = wpSelectTasks then // there is no Ready page after it
    WizardForm.NextButton.Caption := SetupMessage(msgButtonInstall);
end;

// "Anyone who uses this computer": starts this file again with /ALLUSERS, so that Windows asks for permission, and
// waits for it. Setup may not open its own file, so cmd starts it. 0 is installed, 2 is cancelled in the new wizard.
function NextButtonClick(CurPageID: Integer): Boolean;
var
  Code: Integer;
begin
  Result := True;
  if (CurPageID <> ScopePage.ID) or not ScopePage.Values[1] or IsAdminInstallMode then
    Exit;
  Result := False;
  WizardForm.Hide;
  if Exec(ExpandConstant('{cmd}'), '/c start "" /wait "' + ExpandConstant('{srcexe}') + '" /ALLUSERS /SCOPECHOSEN',
          '', SW_HIDE, ewWaitUntilTerminated, Code) and ((Code = 0) or (Code = 2)) then
  begin
    Relaunched := True;
    WizardForm.Show; // a hidden wizard ignores Close
    WizardForm.Close;
  end
  else
  begin
    WizardForm.Show;
    MsgBox('Installing for everyone needs administrator permission. Click Next to be asked again, or choose "Only for me".', mbInformation, MB_OK);
  end;
end;

procedure CancelButtonClick(CurPageID: Integer; var Cancel, Confirm: Boolean);
begin
  if Relaunched then
    Confirm := False;
end;

// A silent uninstall keeps the settings.
procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
begin
  if (CurUninstallStep = usPostUninstall) and not UninstallSilent then
    if MsgBox('Also delete AirCast''s settings and the devices it remembers?' + #13#10#13#10 +
              'Your recordings are kept either way.', mbConfirmation, MB_YESNO or MB_DEFBUTTON2) = IDYES then
      DelTree(ExpandConstant('{userappdata}\AirCast'), True, True, True);
end;
