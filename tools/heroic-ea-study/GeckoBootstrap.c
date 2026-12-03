#include <windows.h>
#include <stdio.h>

/* Compare the official EA bootstrapper after installing Wine's matching HTML components. */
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
    WCHAR gecko32[] = L"msiexec.exe /i G:\\ea-lab\\wine-gecko-x86.msi /qn /norestart";
    WCHAR gecko64[] = L"msiexec.exe /i G:\\ea-lab\\wine-gecko-x86_64.msi /qn /norestart";
    fprintf(report,"Gecko 32-bit result %lu\n",run(gecko32,report,"Gecko x86"));
    fprintf(report,"Gecko 64-bit result %lu\n",run(gecko64,report,"Gecko x64"));
    DWORD monoStatus = run(mono,report,"Mono");
    fprintf(report,"Mono result 0x%08lx\n",monoStatus); fflush(report);
    fprintf(report,"Epic protocol marker result %lu\n",run(reg,report,"reg"));
    DWORD eaStatus = run(ea,report,"EA bootstrapper");
    fprintf(report,"Installer exit 0x%08lx\n",eaStatus); fclose(report);
    return eaStatus == 0 ? 0 : 1;
}
