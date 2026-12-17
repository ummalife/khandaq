Unicode True
!include "FileFunc.nsh"
!include "LogicLib.nsh"
###################
#META
###################
!define APP_NAME "Khandaq"
!define COMP_NAME "Khandaq"
!define WEB_SITE "https://khandaq.org"
!define VERSION "0.2.112.0"
!define DESCRIPTION "Khandaq Messenger Installer"
!define COPYRIGHT "Khandaq Project"
!define INSTALLER_NAME "Khandaq-installer.exe"
!define MAIN_APP_EXE "bin\Khandaq.exe"
!define REG_ROOT "HKLM"
!define REG_APP_PATH "Software\Microsoft\Windows\CurrentVersion\App Paths\Khandaq.exe"
!define UNINSTALL_PATH "Software\Microsoft\Windows\CurrentVersion\Uninstall\${APP_NAME}"
; KHANDAQ (0.2.68 installer review): Khandaq.exe as a command line, quoted: the install folder has a
; space in it, and an unquoted path is tried as "C:\Program" first.
!define MAIN_APP_COMMAND "$\"$INSTDIR\${MAIN_APP_EXE}$\""
; KHANDAQ (0.2.66): 1 when the app runs this installer to update itself:
; /S /UPDATE /WAITPID=<the app's process> /D=<the install folder>
var UpdateMode

Name "${APP_NAME}"
Caption "${APP_NAME}"
OutFile "${INSTALLER_NAME}"
BrandingText "${APP_NAME}"
InstallDir "$PROGRAMFILES64\${APP_NAME}"
SetCompressor /SOLID lzma

VIProductVersion "${VERSION}"
VIAddVersionKey "ProductName" "${APP_NAME}"
VIAddVersionKey "CompanyName" "${COMP_NAME}"
VIAddVersionKey "LegalCopyright" "${COPYRIGHT}"
VIAddVersionKey "FileDescription" "${DESCRIPTION}"
VIAddVersionKey "FileVersion" "${VERSION}"

##############
#DEFINE MACROS
##############
;Set the name of the uninstall log
  !define UninstLog "uninstall.log"
  Var UninstLog

;AddItem macro
  !macro AddItem Path
    FileWriteUTF16LE $UninstLog "${Path}$\r$\n"
  !macroend
  !define AddItem "!insertmacro AddItem"

;File macro
  !macro File FileName
     IfFileExists "$OUTDIR\${FileName}" +2
     FileWriteUTF16LE $UninstLog "$OUTDIR\${FileName}$\r$\n"
     File "${FileName}"
  !macroend
  !define File "!insertmacro File"

;CreateShortcut macro
  !macro CreateShortcut FilePath FilePointer Pamameters Icon IconIndex
    FileWriteUTF16LE $UninstLog "${FilePath}$\r$\n"
    CreateShortcut "${FilePath}" "${FilePointer}" "${Pamameters}" "${Icon}" "${IconIndex}"
  !macroend
  !define CreateShortcut "!insertmacro CreateShortcut"

;Copy files macro
  !macro CopyFiles SourcePath DestPath
    IfFileExists "${DestPath}" +2
    FileWriteUTF16LE $UninstLog "${DestPath}$\r$\n"
    CopyFiles "${SourcePath}" "${DestPath}"
  !macroend
  !define CopyFiles "!insertmacro CopyFiles"

;Rename macro
  !macro Rename SourcePath DestPath
    IfFileExists "${DestPath}" +2
    FileWriteUTF16LE $UninstLog "${DestPath}$\r$\n"
    Rename "${SourcePath}" "${DestPath}"
  !macroend
  !define Rename "!insertmacro Rename"

;CreateDirectory macro
  !macro CreateDirectory Path
    CreateDirectory "${Path}"
    FileWriteUTF16LE $UninstLog "${Path}$\r$\n"
  !macroend
  !define CreateDirectory "!insertmacro CreateDirectory"

;SetOutPath macro
  !macro SetOutPath Path
    SetOutPath "${Path}"
    FileWriteUTF16LE $UninstLog "${Path}$\r$\n"
  !macroend
  !define SetOutPath "!insertmacro SetOutPath"

;WriteUninstaller macro
  !macro WriteUninstaller Path
    WriteUninstaller "${Path}"
    FileWriteUTF16LE $UninstLog "${Path}$\r$\n"
  !macroend
  !define WriteUninstaller "!insertmacro WriteUninstaller"

;WriteIniStr macro
  !macro WriteIniStr IniFile SectionName EntryName NewValue
     IfFileExists "${IniFile}" +2
     FileWriteUTF16LE $UninstLog "${IniFile}$\r$\n"
     WriteIniStr "${IniFile}" "${SectionName}" "${EntryName}" "${NewValue}"
  !macroend

;WriteRegStr macro
  !macro WriteRegStr RegRoot UnInstallPath Key Value
     FileWriteUTF16LE $UninstLog "${RegRoot} ${UnInstallPath}$\r$\n"
     WriteRegStr "${RegRoot}" "${UnInstallPath}" "${Key}" "${Value}"
  !macroend
  !define WriteRegStr "!insertmacro WriteRegStr"

;WriteRegDWORD macro
  !macro WriteRegDWORD RegRoot UnInstallPath Key Value
     FileWriteUTF16LE $UninstLog "${RegRoot} ${UnInstallPath}$\r$\n"
     WriteRegDWORD "${RegRoot}" "${UnInstallPath}" "${Key}" "${Value}"
  !macroend
  !define WriteRegDWORD "!insertmacro WriteRegDWORD"

;BackupFile macro
  !macro BackupFile FILE_DIR FILE BACKUP_TO
   IfFileExists "${BACKUP_TO}\*.*" +2
    CreateDirectory "${BACKUP_TO}"
   IfFileExists "${FILE_DIR}\${FILE}" 0 +2
    Rename "${FILE_DIR}\${FILE}" "${BACKUP_TO}\${FILE}"
  !macroend
  !define BackupFile "!insertmacro BackupFile"

;RestoreFile macro
  !macro RestoreFile BUP_DIR FILE RESTORE_TO
   IfFileExists "${BUP_DIR}\${FILE}" 0 +2
    Rename "${BUP_DIR}\${FILE}" "${RESTORE_TO}\${FILE}"
  !macroend
  !define RestoreFile "!insertmacro RestoreFile"

;BackupFiles macro
  !macro BackupFiles FILE_DIR FILE BACKUP_TO
   IfFileExists "${BACKUP_TO}\*.*" +2
    CreateDirectory "22222"
   IfFileExists "${FILE_DIR}\${FILE}" 0 +7
    FileWriteUTF16LE $UninstLog "${FILE_DIR}\${FILE}$\r$\n"
    FileWriteUTF16LE $UninstLog "${BACKUP_TO}\${FILE}$\r$\n"
    FileWriteUTF16LE $UninstLog "FileBackup$\r$\n"
    Rename "${FILE_DIR}\${FILE}" "${BACKUP_TO}\${FILE}"
    SetOutPath "${FILE_DIR}"
    File "${FILE}" #After the Original file is backed up write the new file.
  !macroend
  !define BackupFiles "!insertmacro BackupFiles"

;RestoreFiles macro
  !macro RestoreFiles BUP_FILE RESTORE_FILE
   IfFileExists "${BUP_FILE}" 0 +2
    CopyFiles "${BUP_FILE}" "${RESTORE_FILE}"
  !macroend
  !define RestoreFiles "!insertmacro RestoreFiles"

##############
#MODERN UI
##############
!include "MUI.nsh"

!define MUI_ABORTWARNING
!define MUI_FINISHPAGE_NOAUTOCLOSE
; KHANDAQ (0.2.68 installer review): the installer and the uninstaller carry the app's icon, not
; NSIS's. The build copies windows/* beside this script, so khandaq.ico is found next to it.
!define MUI_ICON "khandaq.ico"
!define MUI_UNICON "khandaq.ico"
!insertmacro MUI_PAGE_WELCOME
!insertmacro MUI_PAGE_DIRECTORY
; KHANDAQ (0.2.68 installer review): no Start menu folder page. It asked for a folder name that the
; Install section never used (the shortcuts always go to "$SMPROGRAMS\Khandaq", which the
; uninstaller removes by that name), so whatever the person typed there was ignored.
!insertmacro MUI_PAGE_INSTFILES

Function finishpageaction
${CreateShortcut} "$DESKTOP\Khandaq.lnk" "$INSTDIR\${MAIN_APP_EXE}" "" "" ""
FunctionEnd

!define MUI_FINISHPAGE_SHOWREADME ""
!define MUI_FINISHPAGE_SHOWREADME_TEXT "Create Desktop Shortcut"
!define MUI_FINISHPAGE_SHOWREADME_FUNCTION finishpageaction

!define MUI_FINISHPAGE_RUN_FUNCTION Launch_Khandaq_without_Admin
!define MUI_FINISHPAGE_RUN
!define MUI_FINISHPAGE_LINK "Khandaq Messenger"
!define MUI_FINISHPAGE_LINK_LOCATION "https://khandaq.org"
!insertmacro MUI_PAGE_FINISH

Function Launch_Khandaq_without_Admin
   SetOutPath $INSTDIR
   ShellExecAsUser::ShellExecAsUser "" "$INSTDIR\${MAIN_APP_EXE}" ""
FunctionEnd

; KHANDAQ (0.2.66): the update the app starts. /WAITPID waits up to two minutes for the app to quit
; before anything is written, and gives up without touching the install if it has not. /UPDATE with
; /S starts the updated app as the person once the files are in place, as the Finish page does, and
; starts what is in place again when the update fails or gives up after the app has quit for it.
; Without these options the installer runs exactly as before.
Function .onInit
  StrCpy $UpdateMode 0
  ${GetParameters} $R0
  ClearErrors
  ${GetOptions} $R0 "/UPDATE" $R1
  ${IfNot} ${Errors}
  ${AndIf} ${Silent}
    StrCpy $UpdateMode 1
  ${EndIf}
  ClearErrors
  ${GetOptions} $R0 "/WAITPID=" $R1
  ${IfNot} ${Errors}
    IntOp $R1 $R1 + 0
    ; SYNCHRONIZE: enough to wait for the process, nothing more.
    System::Call "kernel32::OpenProcess(i 0x00100000, i 0, i $R1) p .R2"
    ${If} $R2 != 0
      System::Call "kernel32::WaitForSingleObject(p $R2, i 120000) i .R3"
      System::Call "kernel32::CloseHandle(p $R2)"
      ${If} $R3 <> 0
        Abort
      ${EndIf}
    ${Else}
      ; Gone already, or not this account's to open: elevated with another account's password
      ; (over the shoulder), the installer runs as that account. Wait for the program file instead.
      Call WaitForTheProgramFile
    ${EndIf}
  ${EndIf}
FunctionEnd

; KHANDAQ (0.2.66): while Khandaq runs, Windows keeps its program file from being opened for writing,
; whoever asks. Tried every half second for two minutes; a program that is not there has nothing to
; wait for. Still held after that, the update gives up before anything is written and starts Khandaq
; again for the person, who quit it for the update: an Abort here calls no .onInstFailed.
Function WaitForTheProgramFile
  StrCpy $R6 "$INSTDIR\${MAIN_APP_EXE}"
  StrCpy $R9 0
  ${Do}
    ; GENERIC_WRITE, no sharing, OPEN_EXISTING; the path from $R6, whatever it holds.
    System::Call "kernel32::CreateFileW(w R6, i 0x40000000, i 0, p 0, i 3, i 0x80, p 0) p .R7 ?e"
    Pop $R8
    ${If} $R7 != -1
      System::Call "kernel32::CloseHandle(p $R7)"
      Return
    ${EndIf}
    ; ERROR_FILE_NOT_FOUND, ERROR_PATH_NOT_FOUND
    ${If} $R8 == 2
    ${OrIf} $R8 == 3
      Return
    ${EndIf}
    IntOp $R9 $R9 + 1
    ${If} $R9 >= 240
      ${ExitDo}
    ${EndIf}
    Sleep 500
  ${Loop}
  ${If} $UpdateMode == 1
    Call Launch_Khandaq_without_Admin
  ${EndIf}
  Abort
FunctionEnd

Function .onInstSuccess
  ${If} $UpdateMode == 1
    Call Launch_Khandaq_without_Admin
  ${EndIf}
FunctionEnd

; KHANDAQ (0.2.66): an update that fails once it has begun, on a file it could not write, would leave
; the person without Khandaq, which they quit for it: what is in place is started again.
Function .onInstFailed
  ${If} $UpdateMode == 1
    Call Launch_Khandaq_without_Admin
  ${EndIf}
FunctionEnd

!define MUI_UNABORTWARNING
!define MUI_UNFINISHPAGE_NOAUTOCLOSE
!insertmacro MUI_UNPAGE_WELCOME
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_UNPAGE_FINISH

!insertmacro MUI_LANGUAGE "English"

###################
#PREPARE UNINST LOG
###################
  ;Uninstall log file missing.
    LangString UninstLogMissing ${LANG_ENGLISH} "${UninstLog} not found!$\r$\nUninstallation cannot proceed!"

  Section "Create install directory"
    CreateDirectory "$INSTDIR"
    nsExec::ExecToStack 'icacls "$PROGRAMFILES64" /save "$TEMP\program-files-permissions.txt"'
    Pop $0 # return value/error/timeout
    Pop $1 # printed text, up to ${NSIS_MAX_STRLEN}
    FileOpen $0 "$TEMP\program-files-permissions.txt" r
      FileReadUTF16LE $0 $1 1024
      FileReadUTF16LE $0 $2 1024
    FileClose $0
    FileOpen $0 "$TEMP\Khandaq-install-file-permissions.txt" w
      FileWriteUTF16LE  $0 "$INSTDIR"
      FileWriteUTF16LE  $0 "$\r$\n"
      DetailPrint "Writing to file: $2"
      FileWriteUTF16LE  $0 "$2"
    FileClose $0
    nsExec::Exec 'icacls "" /restore "$TEMP\Khandaq-install-file-permissions.txt"'
  SectionEnd

  Section -openlogfile
    CreateDirectory "$INSTDIR"
    IfFileExists "$INSTDIR\${UninstLog}" +3
      FileOpen $UninstLog "$INSTDIR\${UninstLog}" w
    Goto +4
      SetFileAttributes "$INSTDIR\${UninstLog}" NORMAL
      FileOpen $UninstLog "$INSTDIR\${UninstLog}" a
      FileSeek $UninstLog 0 END
  SectionEnd

#################
#INSTALL
#################
Section "Install"
  SetShellVarContext all
  # Install files
  ${SetOutPath} "$INSTDIR"
  ${WriteUninstaller} "uninstall.exe"

  ${CreateDirectory} "$INSTDIR\bin"
  ${SetOutPath} "$INSTDIR\bin"
  ${File} "khandaq\*.*"

  ${CreateDirectory} "$INSTDIR\bin\imageformats"
  ${SetOutPath} "$INSTDIR\bin\imageformats"
  File /nonfatal "khandaq\imageformats\*.*"
  ${SetOutPath} "$INSTDIR\bin"

  ${CreateDirectory} "$INSTDIR\bin\iconengines"
  ${SetOutPath} "$INSTDIR\bin\iconengines"
  File /nonfatal "khandaq\iconengines\*.*"
  ${SetOutPath} "$INSTDIR\bin"

  ${CreateDirectory} "$INSTDIR\bin\platforms"
  ${SetOutPath} "$INSTDIR\bin\platforms"
  File /nonfatal "khandaq\platforms\*.*"
  ${SetOutPath} "$INSTDIR\bin"

  ${CreateDirectory} "$INSTDIR\bin\libsnore-qt5"
  ${SetOutPath} "$INSTDIR\bin\libsnore-qt5"
  File /nonfatal "khandaq\libsnore-qt5\*.*"
  ${SetOutPath} "$INSTDIR\bin"

  # Create shortcuts
  ${CreateDirectory} "$SMPROGRAMS\Khandaq"
  ${CreateShortCut} "$SMPROGRAMS\Khandaq\Khandaq.lnk" "$INSTDIR\${MAIN_APP_EXE}" "" "" ""
  ${CreateShortCut} "$SMPROGRAMS\Khandaq\Uninstall Khandaq.lnk" "$INSTDIR\uninstall.exe" "" "" ""
  ; KHANDAQ (parity SYS-01): Khandaq in the Send to menu of a file: Windows starts it with the files
  ; chosen, and the app asks the chat they go to. Settings > Data and storage takes it away or puts
  ; it back; a portable copy puts its own there.
  ${CreateShortCut} "$SENDTO\Khandaq.lnk" "$INSTDIR\${MAIN_APP_EXE}" "" "" ""

  # Write setup/app info into the registry
  SetRegView 64
  ${WriteRegStr} "${REG_ROOT}" "${REG_APP_PATH}" "" "$INSTDIR\${MAIN_APP_EXE}"
  ${WriteRegStr} "${REG_ROOT}" "${REG_APP_PATH}" "Path" "$INSTDIR\bin\"
  ${WriteRegStr} ${REG_ROOT} "${UNINSTALL_PATH}" "DisplayName" "Khandaq"
  ${WriteRegStr} ${REG_ROOT} "${UNINSTALL_PATH}" "DisplayVersion" "0.2.112"
  ${WriteRegStr} ${REG_ROOT} "${UNINSTALL_PATH}" "Publisher" "Khandaq Project"
  ; KHANDAQ (0.2.68 installer review): quoted, like every command line below, and with the app's
  ; icon in Settings > Apps instead of a blank one.
  ${WriteRegStr} ${REG_ROOT} "${UNINSTALL_PATH}" "UninstallString" "$\"$INSTDIR\uninstall.exe$\""
  ${WriteRegStr} ${REG_ROOT} "${UNINSTALL_PATH}" "DisplayIcon" "$INSTDIR\${MAIN_APP_EXE}"
  ${WriteRegStr} ${REG_ROOT} "${UNINSTALL_PATH}" "URLInfoAbout" "https://khandaq.org"

  # Register the tox: protocol
  ${WriteRegStr} HKCR "tox" "" "URL:tox Protocol"
  ${WriteRegStr} HKCR "tox" "URL Protocol" ""
  ${WriteRegStr} HKCR "tox\shell\open\command" "" "${MAIN_APP_COMMAND} $\"%1$\""
  ; KHANDAQ (links, task 11): khandaq:// links (docs/LINKS.md §3), beside tox:.
  ${WriteRegStr} HKCR "khandaq" "" "URL:khandaq Protocol"
  ${WriteRegStr} HKCR "khandaq" "URL Protocol" ""
  ${WriteRegStr} HKCR "khandaq\shell\open\command" "" "${MAIN_APP_COMMAND} $\"%1$\""

  # Register the .tox file associations
  ; KHANDAQ (0.2.68 installer review): "%1" quoted. Unquoted, a profile under a folder with a space
  ; in its name (C:\Users\Jane Doe\...) reached the app as two arguments, and the app took the first
  ; half for its argument and quit with "Invalid argument".
  ${WriteRegStr} "HKCR" "Applications\Khandaq.exe\SupportedTypes" ".tox" ""
  ${WriteRegStr} HKCR ".tox" "" "toxsave"
  ${WriteRegStr} HKCR "toxsave" "" "Tox save file"
  ${WriteRegStr} HKCR "toxsave\DefaultIcon" "" "$INSTDIR\${MAIN_APP_EXE}"
  ${WriteRegStr} HKCR "toxsave\shell\open\command" "" "${MAIN_APP_COMMAND} $\"%1$\""

  ; KHANDAQ (PRF-02): an encrypted backup of a profile opens in Import profile, as a .tox file does
  ; (docs/PROFILE-BACKUP.md 10.2).
  ${WriteRegStr} "HKCR" "Applications\Khandaq.exe\SupportedTypes" ".kbk" ""
  ${WriteRegStr} HKCR ".kbk" "" "khandaqbackup"
  ${WriteRegStr} HKCR "khandaqbackup" "" "Khandaq backup"
  ${WriteRegStr} HKCR "khandaqbackup\DefaultIcon" "" "$INSTDIR\${MAIN_APP_EXE}"
  ${WriteRegStr} HKCR "khandaqbackup\shell\open\command" "" "${MAIN_APP_COMMAND} $\"%1$\""
SectionEnd


################
#UNINSTALL
################
Section Uninstall
  SetShellVarContext all
  ;If there's no uninstall log, we'll try anyway to clean what we can
  IfFileExists "$INSTDIR\${UninstLog}" +3
    Goto noLog

  Push $R0
  Push $R1
  Push $R2
  SetFileAttributes "$INSTDIR\${UninstLog}" NORMAL
  FileOpen $UninstLog "$INSTDIR\${UninstLog}" r
  StrCpy $R1 -1

  ; KHANDAQ (0.2.68 installer review): the log is written UTF-16LE (FileWriteUTF16LE above), so it
  ; is read the same way, as qtox.nsi does. FileRead read it as ANSI and stopped at the zero byte
  ; after each character, so every "line" was one character, which the -2 below left empty: nothing
  ; the log names was ever removed, and the desktop shortcut the Finish page makes, which only the
  ; log names, stayed behind after an uninstall.
  GetLineCount:
    ClearErrors
    FileReadUTF16LE $UninstLog $R0
    IntOp $R1 $R1 + 1
    StrCpy $R0 $R0 -2
    Push $R0
    IfErrors 0 GetLineCount

  Pop $R0

  LoopRead:
    StrCmp $R1 0 LoopDone
    Pop $R0

    IfFileExists "$R0\*.*" 0 +3
      RMDir $R0  #is dir
    Goto +9
    IfFileExists $R0 0 +3
      Delete $R0 #is file
    Goto +6
    StrCmp $R0 "${REG_ROOT} ${REG_APP_PATH}" 0 +3
      DeleteRegKey ${REG_ROOT} "${REG_APP_PATH}" #is Reg Element
    Goto +3
    StrCmp $R0 "${REG_ROOT} ${UNINSTALL_PATH}" 0 +2
      DeleteRegKey ${REG_ROOT} "${UNINSTALL_PATH}" #is Reg Element

    IntOp $R1 $R1 - 1
    Goto LoopRead
  LoopDone:
  FileClose $UninstLog
  Delete "$INSTDIR\${UninstLog}"
  noLog:
  Delete /REBOOTOK "$INSTDIR\uninstall.exe"
  RMDir /r /REBOOTOK "$INSTDIR\bin"
  RMDir /REBOOTOK "$INSTDIR"
  Pop $R2
  Pop $R1
  Pop $R0

  ;Remove start menu entries
  RMDir /r /REBOOTOK "$SMPROGRAMS\Khandaq"
  ; KHANDAQ (parity SYS-01): and the Send to menu's.
  Delete "$SENDTO\Khandaq.lnk"

  ;Remove registry keys
  SetRegView 64
  DeleteRegKey ${REG_ROOT} "${REG_APP_PATH}"
  DeleteRegKey ${REG_ROOT} "${UNINSTALL_PATH}"
  DeleteRegKey HKCR "Applications\Khandaq.exe"
  DeleteRegKey HKCR ".tox"
  DeleteRegKey HKCR "tox"
  DeleteRegKey HKCR "khandaq"
  DeleteRegKey HKCR "toxsave"
  DeleteRegKey HKCR ".kbk"
  DeleteRegKey HKCR "khandaqbackup"
SectionEnd
