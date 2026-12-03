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
    WCHAR reg[] = L"reg.exe add HKEY_CLASSES_ROOT\\com.epicgames.launcher /f";
    WCHAR ea[] = L"\"G:\\ea-lab\\EAappInstaller.exe\" EAX_LAUNCH_CLIENT=0 IGNORE_INSTALLED=1 /quiet /norestart /log G:\\ea-lab\\setup.log";
    FILE *report = fopen("G:\\ea-lab\\installer-status.txt","w");
    if (!report) return 1;
    DWORD monoStatus = run(mono,report,"Mono");
    fprintf(report,"Mono result 0x%08lx\n",monoStatus); fflush(report);
    fprintf(report,"Epic protocol marker result %lu\n",run(reg,report,"reg"));
    DWORD eaStatus = run(ea,report,"EA bootstrapper");
    fprintf(report,"Installer exit 0x%08lx\n",eaStatus); fclose(report);
    return eaStatus == 0 ? 0 : 1;
}
