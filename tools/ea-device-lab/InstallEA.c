#include <windows.h>
#include <stdio.h>

/* Run the official installer quietly on the disposable test drive. */
int main(void) {
    WCHAR command[] = L"msiexec.exe /i G:\\ea-lab\\EAapp-13.841.0.6354-16945002.msi /qn /norestart /L*V G:\\ea-lab\\setup.log";
    STARTUPINFOW startup = {0};
    PROCESS_INFORMATION process = {0};
    DWORD status = 1;
    startup.cb = sizeof(startup);
    FILE *report = fopen("G:\\ea-lab\\installer-status.txt", "w");
    if (!report) return 1;
    if (!CreateProcessW(NULL, command, NULL, NULL, FALSE, 0, NULL, NULL, &startup, &process)) {
        fprintf(report, "CreateProcess error %lu\n", GetLastError());
    } else {
        fprintf(report, "EA installer started\n");
        fflush(report);
        if (WaitForSingleObject(process.hProcess, 210000) == WAIT_OBJECT_0 && GetExitCodeProcess(process.hProcess, &status))
            fprintf(report, "Installer exit 0x%08lx\n", status);
        else fprintf(report, "Installer still running or wait failed\n");
        CloseHandle(process.hThread);
        CloseHandle(process.hProcess);
    }
    fclose(report);
    return status == 0 ? 0 : 1;
}
