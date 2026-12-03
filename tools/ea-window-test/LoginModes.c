#define UNICODE
#define _UNICODE
#include <windows.h>
#include <stdio.h>
#include <wchar.h>
#include <tlhelp32.h>
static FILE *out;
static DWORD self;
static BOOL CALLBACK window_line(HWND window, LPARAM depth) {
    DWORD pid;
    WCHAR cls[100] = L"";
    RECT rect;
    GetWindowThreadProcessId(window,&pid);
    GetClassNameW(window,cls,100);
    GetWindowRect(window,&rect);
    if (!depth && (pid!=self && wcsstr(cls,L"Qt")==NULL && wcsstr(cls,L"Chrome")==NULL)) return TRUE;
    fprintf(out,"level=%ld hwnd=%p pid=%lu cls=%ls visible=%d size=%ldx%ld\n",(long)depth,(void*)window,pid,cls,
            IsWindowVisible(window),rect.right-rect.left,rect.bottom-rect.top);
    if (!depth) EnumChildWindows(window,window_line,1);
    return TRUE;
}
static void env(const WCHAR *name,const WCHAR *value) { SetEnvironmentVariableW(name,value); }
int main(void) {
    WCHAR dir[MAX_PATH],path[MAX_PATH],cmd[1024];
    GetModuleFileNameW(NULL,dir,MAX_PATH); WCHAR *slash=wcsrchr(dir,L'\\'); if (!slash) return 1; *slash=0;
    const WCHAR *mode=wcsrchr(dir,L'\\')+1;
    swprintf(path,MAX_PATH,L"%ls\\windows.txt",dir);
    out=_wfopen(path,L"w"); if(!out)return 2;
    WCHAR *exe=L"C:\\Program Files\\Electronic Arts\\EA Desktop\\EA Desktop\\EADesktop.exe";
    const WCHAR *flags=L"";
    env(L"QTWEBENGINE_CHROMIUM_FLAGS",NULL);
    env(L"QT_QUICK_BACKEND",NULL);
    if (!_wcsicmp(mode,L"mesa")) {
        env(L"QT_OPENGL",L"desktop"); env(L"QSG_RENDER_LOOP",L"basic");
        env(L"GALLIUM_DRIVER",L"llvmpipe"); env(L"LP_NUM_THREADS",L"2"); env(L"LIBGL_ALWAYS_SOFTWARE",L"1");
        flags=L"--disable-gpu-compositing --disable-direct-composition";
    } else if (!_wcsicmp(mode,L"swiftshader")) {
        env(L"QT_QUICK_BACKEND",L"software"); env(L"QSG_RENDER_LOOP",L"basic");
        flags=L"--use-gl=angle --use-angle=swiftshader --disable-direct-composition";
    } else if (!_wcsicmp(mode,L"win-gdi")) {
        env(L"QT_QUICK_BACKEND",L"software"); env(L"QSG_RENDER_LOOP",L"basic");
        flags=L"--in-process-gpu --disable-gpu --disable-gpu-compositing --disable-direct-composition";
    }
    swprintf(cmd,1024,L"\"%ls\" %ls",exe,flags);
    STARTUPINFOW si={0};PROCESS_INFORMATION pi={0};si.cb=sizeof(si);
    if(!CreateProcessW(exe,cmd,NULL,NULL,FALSE,0,NULL,L"C:\\Program Files\\Electronic Arts\\EA Desktop\\EA Desktop", &si,&pi)){
        fprintf(out,"start failed %lu\n",GetLastError()); return 3;
    }
    self=pi.dwProcessId;
    for (int i=0;i<4;i++) { Sleep(i==0?14000:20000);fprintf(out,"Observation %d\n",i);EnumWindows(window_line,0);fflush(out); }
    CloseHandle(pi.hProcess);CloseHandle(pi.hThread);fclose(out);return 0;
}
