#define UNICODE
#include <windows.h>
#include <stdio.h>
#include <wchar.h>

int main(void) {
    wchar_t folder[MAX_PATH], command[2 * MAX_PATH];
    if (!GetModuleFileNameW(NULL, folder, MAX_PATH)) return 1;
    wchar_t *end = wcsrchr(folder, L'\\');
    if (!end) return 2;
    *end = 0;
    if (!SetCurrentDirectoryW(folder)) return 3;
    FILE *out = _wfopen(L"previous.txt", L"w");
    if (!out) return 4;
    const wchar_t *parts[] = {L"Minimum", L"Additional"};
    for (int i = 0; i < 2; i++) {
        swprintf(command, sizeof(command)/sizeof(*command),
                 L"msiexec /i \"%ls\\%ls\\package.msi\" NOVSUI=1 MSIFASTINSTALL=7 /qn /norestart", folder, parts[i]);
        STARTUPINFOW startup = {sizeof(startup)};
        PROCESS_INFORMATION proc = {0};
        if (!CreateProcessW(NULL, command, NULL, NULL, FALSE, 0, NULL, NULL, &startup, &proc)) return 5;
        DWORD result = 0;
        if (WaitForSingleObject(proc.hProcess, 90000) != WAIT_OBJECT_0 || !GetExitCodeProcess(proc.hProcess, &result)) return 6;
        fprintf(out, "%ls MSI returned %lu\n", parts[i], result); fflush(out);
        CloseHandle(proc.hProcess); CloseHandle(proc.hThread);
        if (result != ERROR_SUCCESS && result != ERROR_SUCCESS_REBOOT_REQUIRED) return 7;
    }
    HKEY key;
    wchar_t version[60] = {0};
    DWORD size = sizeof(version);
    if (RegOpenKeyExW(HKEY_LOCAL_MACHINE,L"SOFTWARE\\Microsoft\\VisualStudio\\14.0\\VC\\Runtimes\\x86",0,KEY_READ | KEY_WOW64_32KEY,&key)) return 8;
    LONG result = RegQueryValueExW(key,L"Version",NULL,NULL,(BYTE*)version,&size);
    RegCloseKey(key);
    if (result || !wcsstr(version,L"14.36.32532")) return 9;
    fprintf(out,"Installed %ls PASS\n",version); fclose(out); return 0;
}
