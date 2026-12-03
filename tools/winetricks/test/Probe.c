#define UNICODE
#include <windows.h>
#include <stdio.h>
#include <wchar.h>
#include <string.h>
int main(void) {
    wchar_t path[MAX_PATH];
    if (!GetModuleFileNameW(NULL, path, MAX_PATH)) return 1;
    wchar_t *tail = wcsrchr(path, L'.');
    if (!tail) return 2;
    wcscpy(tail, L".txt");
    FILE *out = _wfopen(path, L"w");
    if (!out) return 3;
    const wchar_t *names[] = {L"msvcp140.dll", L"msvcp140_2.dll", L"vcruntime140.dll"};
    for (int i = 0; i < 3; ++i) {
        HMODULE module = LoadLibraryW(names[i]);
        if (!module || !GetModuleFileNameW(module, path, MAX_PATH)) {
            fprintf(out, "Unable to load module %d: %lu\n", i, GetLastError());
            fclose(out); return 4;
        }
        fprintf(out,"%ls\n", path);
        if (i == 2) {
            typedef void *(__cdecl *copy_fn)(void *, const void *, size_t);
            copy_fn copy = (copy_fn)(void*)GetProcAddress(module,"memcpy");
            char dest[4] = {0};
            if (!copy || copy(dest,"yes",4) != dest || strcmp(dest,"yes") != 0) { fclose(out); return 5; }
        }
    }
    fprintf(out,"PASS\n"); fclose(out); return 0;
}
