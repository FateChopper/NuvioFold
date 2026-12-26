Unicode true
!include MUI2.nsh
Name "NUVIO MAX"
OutFile "${OUT}"
; For this user only, so Windows doesn't ask for an administrator.
RequestExecutionLevel user
InstallDir "$LOCALAPPDATA\Programs\NUVIO MAX"
SetCompressor /SOLID lzma
!define MUI_ICON "${ICON}"
!define MUI_UNICON "${ICON}"
!define MUI_FINISHPAGE_RUN "$INSTDIR\NUVIO MAX.exe"
!define KEY "Software\Microsoft\Windows\CurrentVersion\Uninstall\NUVIO MAX"
!insertmacro MUI_PAGE_DIRECTORY
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_PAGE_FINISH
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_LANGUAGE "English"

Section
  SetOutPath "$INSTDIR"
  File "${APP}\NUVIO MAX.exe"
  File "${APP}\libmpv-2.dll"
  File "${APP}\WebView2Loader.dll"
  File "${APP}\WebView2 license.txt"
  File "${APP}\LICENSE.txt"
  File "${APP}\Font licenses.txt"
  File "${APP}\AI license.txt"
  File "${APP}\Plugins license.txt"
  File "${APP}\nuvio-usenet.exe"
  File "${APP}\Usenet license.txt"
  SetOutPath "$INSTDIR\spare"
  File "${APP}\spare\vulkan-1.dll"
  SetOutPath "$INSTDIR"
  WriteUninstaller "$INSTDIR\Uninstall.exe"
  CreateShortcut "$SMPROGRAMS\NUVIO MAX.lnk" "$INSTDIR\NUVIO MAX.exe"
  CreateShortcut "$DESKTOP\NUVIO MAX.lnk" "$INSTDIR\NUVIO MAX.exe"
  WriteRegStr HKCU "${KEY}" "DisplayName" "NUVIO MAX"
  WriteRegStr HKCU "${KEY}" "DisplayVersion" "${VERSION}"
  WriteRegStr HKCU "${KEY}" "DisplayIcon" "$INSTDIR\NUVIO MAX.exe"
  WriteRegStr HKCU "${KEY}" "UninstallString" '"$INSTDIR\Uninstall.exe"'
  WriteRegDWORD HKCU "${KEY}" "NoModify" 1
  WriteRegDWORD HKCU "${KEY}" "NoRepair" 1
SectionEnd

; Settings and watch progress stay, for a later install.
Section "Uninstall"
  Delete "$INSTDIR\NUVIO MAX.exe"
  Delete "$INSTDIR\libmpv-2.dll"
  Delete "$INSTDIR\WebView2Loader.dll"
  Delete "$INSTDIR\WebView2 license.txt"
  Delete "$INSTDIR\spare\vulkan-1.dll"
  RMDir "$INSTDIR\spare"
  Delete "$INSTDIR\LICENSE.txt"
  Delete "$INSTDIR\Font licenses.txt"
  Delete "$INSTDIR\AI license.txt"
  Delete "$INSTDIR\Plugins license.txt"
  Delete "$INSTDIR\nuvio-usenet.exe"
  Delete "$INSTDIR\Usenet license.txt"
  Delete "$INSTDIR\Uninstall.exe"
  RMDir "$INSTDIR"
  Delete "$SMPROGRAMS\NUVIO MAX.lnk"
  Delete "$DESKTOP\NUVIO MAX.lnk"
  DeleteRegKey HKCU "${KEY}"
SectionEnd
