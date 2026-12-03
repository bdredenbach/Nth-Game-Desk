#define _WIN32_WINNT 0x0600
#include <windows.h>
#include <stdio.h>
#include <wchar.h>

/* Only runs on the disposable guest. Capture EA's own Wine client area for comparison with Android. */
static FILE *report;
static wchar_t folder[MAX_PATH];

static BOOL CALLBACK capture(HWND window, LPARAM time) {
    DWORD pid;
    WCHAR name[MAX_PATH], cls[120];
    DWORD length = MAX_PATH;
    RECT area;
    if (!IsWindowVisible(window) || !GetClientRect(window,&area) || area.right < 180 || area.bottom < 180) return TRUE;
    GetWindowThreadProcessId(window,&pid);
    HANDLE process = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION,FALSE,pid);
    if (!process) return TRUE;
    BOOL named = QueryFullProcessImageNameW(process,0,name,&length);
    CloseHandle(process);
    const WCHAR *base = named ? wcsrchr(name,L'\\') : NULL;
    if (!base || _wcsicmp(base+1,L"EADesktop.exe")) return TRUE;
    GetClassNameW(window,cls,120);
    HDC src = GetDC(window), mem = CreateCompatibleDC(src);
    BITMAPINFO info = {0};
    info.bmiHeader.biSize = sizeof(BITMAPINFOHEADER);
    info.bmiHeader.biWidth = area.right;
    info.bmiHeader.biHeight = -area.bottom;
    info.bmiHeader.biPlanes = 1;
    info.bmiHeader.biBitCount = 32;
    void *bits = NULL;
    HBITMAP image = CreateDIBSection(src,&info,DIB_RGB_COLORS,&bits,NULL,0);
    if (image) {
        HGDIOBJ old = SelectObject(mem,image);
        if (BitBlt(mem,0,0,area.right,area.bottom,src,0,0,SRCCOPY)) {
            GdiFlush();
            WCHAR dest[MAX_PATH];
            swprintf(dest,MAX_PATH,L"%ls\\%ld-%lx.bmp",folder,(long)time,(unsigned long)(ULONG_PTR)window);
            FILE *bmp = _wfopen(dest,L"wb");
            DWORD n = (DWORD)area.right * area.bottom * 4;
            BITMAPFILEHEADER header = {0x4d42,54+n,0,0,54};
            if (bmp) {
                fwrite(&header,sizeof(header),1,bmp); fwrite(&info.bmiHeader,40,1,bmp); fwrite(bits,n,1,bmp); fclose(bmp);
            }
            fprintf(report,"Window pid=%lu class=%ls size=%ldx%ld sample=%ld sec\n",pid,cls,area.right,area.bottom,(long)time);
        }
        SelectObject(mem,old);
        DeleteObject(image);
    }
    DeleteDC(mem);
    ReleaseDC(window,src);
    fflush(report);
    return TRUE;
}

int main(void) {
    WCHAR path[MAX_PATH], dest[MAX_PATH], command[1024];
    const WCHAR *exe = L"C:\\Program Files\\Electronic Arts\\EA Desktop\\EA Desktop\\EADesktop.exe";
    GetModuleFileNameW(NULL,path,MAX_PATH);
    WCHAR *slash = wcsrchr(path,L'\\');
    if (!slash) return 1;
    *slash = 0;
    wcscpy(folder,path);
    const WCHAR *mode = wcsrchr(folder,L'\\');
    if (!mode) return 1;
    mode++;
    swprintf(dest,MAX_PATH,L"%ls\\probe.txt",folder);
    report = _wfopen(dest,L"w");
    if (!report) return 1;
    const WCHAR *flags = L"--disable-gpu --disable-direct-composition";
    if (!_wcsicmp(mode,L"default")) {
        flags = L"";
        SetEnvironmentVariableW(L"QT_QUICK_BACKEND",NULL);
        SetEnvironmentVariableW(L"QTWEBENGINE_CHROMIUM_FLAGS",NULL);
    } else if (!_wcsicmp(mode,L"compositing")) {
        flags = L"--disable-gpu --disable-direct-composition --disable-gpu-compositing";
        SetEnvironmentVariableW(L"QTWEBENGINE_CHROMIUM_FLAGS",flags);
    }
    swprintf(command,1024,L"\"%ls\" %ls",exe,flags);
    STARTUPINFOW startup = {0};
    PROCESS_INFORMATION child = {0};
    startup.cb = sizeof(startup);
    if (!CreateProcessW(exe,command,NULL,NULL,FALSE,0,NULL,L"C:\\Program Files\\Electronic Arts\\EA Desktop\\EA Desktop",&startup,&child)) {
        fprintf(report,"CreateProcess failed %lu\n",GetLastError()); fclose(report); return 1;
    }
    fprintf(report,"Started pid=%lu mode=%ls\n",child.dwProcessId,mode);
    fflush(report);
    Sleep(15000);
    EnumWindows(capture,15);
    Sleep(30000);
    EnumWindows(capture,45);
    Sleep(35000);
    CloseHandle(child.hThread); CloseHandle(child.hProcess); fclose(report);
    return 0;
}
