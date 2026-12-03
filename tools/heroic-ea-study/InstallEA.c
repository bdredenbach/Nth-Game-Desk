#include <windows.h>
#include <stdio.h>
#include <shlobj.h>
#include <wchar.h>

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
/* Disposable lab only. Measure EA's custom action with the authentic installer cached
 * and the same uninstall-key view the bundle uses. Do not use as a product installer. */
static int prepare_cache_control(FILE *report) {
    const WCHAR *key = L"Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\{9e445371-20e0-40db-99f9-e17892e6d6f1}";
    WCHAR common[MAX_PATH], folder[MAX_PATH], exe[MAX_PATH];
    HKEY handle;
    if (FAILED(SHGetFolderPathW(NULL,CSIDL_COMMON_APPDATA,NULL,SHGFP_TYPE_CURRENT,common))) return 0;
    if (swprintf(folder,MAX_PATH,L"%ls\\Package Cache\\{9e445371-20e0-40db-99f9-e17892e6d6f1}",common)<0 ||
        swprintf(exe,MAX_PATH,L"%ls\\EAappInstaller.exe",folder)<0) return 0;
    DWORD attrs=GetFileAttributesW(exe);
    LONG open=RegOpenKeyExW(HKEY_LOCAL_MACHINE,key,0,KEY_READ|KEY_WOW64_32KEY,&handle);
    if (open==ERROR_SUCCESS) RegCloseKey(handle);
    fprintf(report,"Before control: cached EA bootstrap %d, uninstall key open result %ld\n",attrs!=INVALID_FILE_ATTRIBUTES,open);
    int made=SHCreateDirectoryExW(NULL,folder,NULL);
    if (made!=ERROR_SUCCESS && made!=ERROR_ALREADY_EXISTS && made!=ERROR_FILE_EXISTS) return 0;
    if (!CopyFileW(L"G:\\ea-lab\\EAappInstaller.exe",exe,FALSE)) return 0;
    LONG reg=RegCreateKeyExW(HKEY_LOCAL_MACHINE,key,0,NULL,0,KEY_READ|KEY_WRITE|KEY_WOW64_32KEY,NULL,&handle,NULL);
    if (reg==ERROR_SUCCESS) RegCloseKey(handle);
    fprintf(report,"After control: cached EA bootstrap %d, uninstall key create result %ld\n",GetFileAttributesW(exe)!=INVALID_FILE_ATTRIBUTES,reg);
    fflush(report);
    return reg==ERROR_SUCCESS;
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
    if (!prepare_cache_control(report)) { fprintf(report,"cache control error\n"); fclose(report); return 2; }
    DWORD eaStatus = run(ea,report,"EA MSI");
    fprintf(report,"Installer exit 0x%08lx\n",eaStatus);
    if (eaStatus==0) {
        HKEY protocol;
        LONG reg=RegOpenKeyExW(HKEY_CLASSES_ROOT,L"link2ea\\shell\\open\\command",0,KEY_READ,&protocol);
        fprintf(report,"link2ea protocol command registry open %ld\n",reg);
        if (reg==ERROR_SUCCESS) RegCloseKey(protocol);
        SC_HANDLE scm=OpenSCManagerW(NULL,NULL,SC_MANAGER_CONNECT);
        SC_HANDLE service=scm?OpenServiceW(scm,L"EABackgroundService",SERVICE_QUERY_STATUS):NULL;
        fprintf(report,"EABackgroundService registered %d\n",service!=NULL);
        if (service) CloseServiceHandle(service);
        if (scm) CloseServiceHandle(scm);
    }
    fclose(report);
    return eaStatus == 0 ? 0 : 1;
}
