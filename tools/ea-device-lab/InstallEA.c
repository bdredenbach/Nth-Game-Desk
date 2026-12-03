#include <windows.h>
#include <stdio.h>

/* Install the Wine build's matching Mono package followed by EA's versioned MSI. */
static DWORD run(WCHAR *command, FILE *report, const char *label) {
    STARTUPINFOW startup = {0};
    PROCESS_INFORMATION process = {0};
    DWORD status = 1;
    startup.cb = sizeof(startup);
    if (!CreateProcessW(NULL,command,NULL,NULL,FALSE,0,NULL,NULL,&startup,&process)) return GetLastError();
    fprintf(report,"%s started\n",label); fflush(report);
    if (WaitForSingleObject(process.hProcess,160000)==WAIT_OBJECT_0) GetExitCodeProcess(process.hProcess,&status);
    else status = WAIT_TIMEOUT;
    CloseHandle(process.hThread); CloseHandle(process.hProcess);
    return status;
}
int main(void) {
    WCHAR mono[] = L"msiexec.exe /i G:\\ea-lab\\wine-mono.msi /qn /norestart /L*V G:\\ea-lab\\mono.log";
    /* Values supplied by EA's bootstrap manifest for this exact MSI. */
    WCHAR ea[] =
            L"msiexec.exe /i G:\\ea-lab\\EAapp-13.841.0.6354-16945002.msi /qn /norestart /L*V G:\\ea-lab\\setup.log"
            L" ARPSYSTEMCOMPONENT=1"
            L" MSIFASTINSTALL=7"
            L" INSTALL_ROOT=\"C:\\Program Files\\Electronic Arts\\EA Desktop\""
            L" CLIENT_VERSION=13.841.0.6354"
            L" JUNO_CREATE_DESKTOP_SHORTCUT=1"
            L" INSTALLER_ERROR_REPORTER_SHORTCUT_TITLE=\"EA Error Reporter\""
            L" INSTALLER_UPDATER_SHORTCUT_TITLE=\"EA Updater\""
            L" INSTALLER_RECOVERY_HELPER_SHORTCUT_TITLE=\"App Recovery\""
            L" INSTALLER_ERROR_UNKNOWN=\"EA app encountered an error during the installation. Try again a bit later.\""
            L" BUNDLE_PROVIDERKEY={9e445371-20e0-40db-99f9-e17892e6d6f1}"
            L" PRODUCT_DISPLAY_NAME=\"EA app\""
            L" EAX_LAUNCH_CLIENT=0"
            L" INTREPID_ENABLE=0"
            L" EAX_ALLOW_WINDOWS_7=1"
            L" EAX_DISABLE_SYMLINKS=0"
            L" EAX_DOWNLOAD_IN_PLACE_DIR=\"C:\\Program Files\\EA Games\""
            L" EAX_BUNDLE_EXECUTABLE_NAME=EAappInstaller.exe"
            L" EAX_RAZOR_MODE_ENABLE=0";
    FILE *report = fopen("G:\\ea-lab\\installer-status.txt","w");
    if (!report) return 1;
    DWORD monoStatus = run(mono,report,"Mono");
    fprintf(report,"Mono result 0x%08lx\n",monoStatus); fflush(report);
    DWORD eaStatus = run(ea,report,"EA MSI");
    fprintf(report,"Installer exit 0x%08lx\n",eaStatus); fclose(report);
    return eaStatus == 0 ? 0 : 1;
}
