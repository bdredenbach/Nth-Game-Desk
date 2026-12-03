/* Four visible child windows. Each pair uses the same draw call with a different owner. */
#define COBJMACROS
#include <windows.h>
#include <d3d11.h>
#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <string.h>
#include "OwnerFrame.h"

typedef struct { HWND window; int index; } Panel;
static Panel panels[4];
static const char *names[] = {"gdi-owner", "gdi-worker", "d3d-owner", "d3d-worker"};

static DWORD WINAPI paint(void *arg) {
    Panel panel = *(Panel *)arg;
    char path[MAX_PATH];
    snprintf(path, sizeof(path), "G:\\ea-lab\\%s.txt", names[panel.index]);
    FILE *log = fopen(path, "w");
    if (!log) return 1;
    DWORD owner = 0;
    GetWindowThreadProcessId(panel.window, &owner);
    fprintf(log, "owner=%lu drawer=%lu target=%p\n", owner, GetCurrentProcessId(), (void *)panel.window);
    fflush(log);
    int relay = GetFileAttributesA("G:\\ea-lab\\relay-frames.txt") != INVALID_FILE_ATTRIBUTES && owner != GetCurrentProcessId();
    FrameTile tile = {0};
    if (panel.index < 2) {
        COLORREF color = panel.index == 0 ? RGB(234,46,76) : RGB(29,200,93);
        HBRUSH brush = CreateSolidBrush(color);
        for (int i = 0; i < 130 && IsWindow(panel.window); i++) {
            HDC dc = GetDC(panel.window);
            RECT rect;
            GetClientRect(panel.window, &rect);
            int result = FillRect(dc, &rect, brush);
            GdiFlush();
            if (i == 0) { fprintf(log, "FillRect=%d size=%ldx%ld\n", result, rect.right, rect.bottom); fflush(log); }
            if (i == 8) { fprintf(log, "drawing DC pixel=%08lx\n", (unsigned long)GetPixel(dc, 50, 50)); fflush(log); }
            ReleaseDC(panel.window, dc);
            if (relay && gdi_tile(brush, &tile)) {
                int accepted = deliver_tile(panel.window, &tile);
                if (i == 0) { fprintf(log, "frame=%06lx accepted=%d\n", tile.pixels[0] & 0xffffff, accepted); fflush(log); }
            }
            Sleep(500);
        }
        DeleteObject(brush);
    } else {
        DXGI_SWAP_CHAIN_DESC desc = {0};
        desc.BufferCount = 1;
        desc.BufferDesc.Format = DXGI_FORMAT_R8G8B8A8_UNORM;
        desc.BufferUsage = DXGI_USAGE_RENDER_TARGET_OUTPUT;
        desc.OutputWindow = panel.window;
        desc.SampleDesc.Count = 1;
        desc.Windowed = TRUE;
        desc.SwapEffect = DXGI_SWAP_EFFECT_DISCARD;
        ID3D11Device *device = NULL;
        ID3D11DeviceContext *ctx = NULL;
        IDXGISwapChain *swap = NULL;
        ID3D11Texture2D *buffer = NULL, *stage = NULL;
        ID3D11RenderTargetView *view = NULL;
        HRESULT hr = D3D11CreateDeviceAndSwapChain(NULL, D3D_DRIVER_TYPE_HARDWARE, NULL, 0, NULL, 0,
            D3D11_SDK_VERSION, &desc, &swap, &device, NULL, &ctx);
        fprintf(log, "create=%08lx\n", (unsigned long)hr); fflush(log);
        if (SUCCEEDED(hr)) hr = IDXGISwapChain_GetBuffer(swap, 0, &IID_ID3D11Texture2D, (void **)&buffer);
        if (SUCCEEDED(hr)) hr = ID3D11Device_CreateRenderTargetView(device, (ID3D11Resource *)buffer, NULL, &view);
        const float colors[2][4] = {{0.15f,0.32f,0.86f,1.0f},{0.93f,0.64f,0.15f,1.0f}};
        for (int i = 0; SUCCEEDED(hr) && i < 130 && IsWindow(panel.window); i++) {
            ID3D11DeviceContext_ClearRenderTargetView(ctx, view, colors[panel.index - 2]);
            HRESULT capture = relay ? d3d_tile(device, ctx, buffer, &stage, &tile) : S_FALSE;
            hr = IDXGISwapChain_Present(swap, 0, 0);
            if (relay) {
                int accepted = SUCCEEDED(capture) && deliver_tile(panel.window, &tile);
                if (i == 0) { fprintf(log, "readback=%08lx frame=%06lx accepted=%d\n", (unsigned long)capture, tile.pixels[0] & 0xffffff, accepted); fflush(log); }
            }
            if (i == 0 || FAILED(hr)) { fprintf(log, "present=%08lx\n", (unsigned long)hr); fflush(log); }
            Sleep(500);
        }
        if (stage) ID3D11Texture2D_Release(stage);
        if (view) ID3D11RenderTargetView_Release(view);
        if (buffer) ID3D11Texture2D_Release(buffer);
        if (swap) IDXGISwapChain_Release(swap);
        if (ctx) ID3D11DeviceContext_Release(ctx);
        if (device) ID3D11Device_Release(device);
    }
    fclose(log);
    return 0;
}

static LRESULT CALLBACK window_proc(HWND window, UINT message, WPARAM wparam, LPARAM lparam) {
    if (message == WM_COPYDATA) return show_tile(window, (const COPYDATASTRUCT *)lparam);
    if (message == WM_DESTROY && !GetParent(window)) PostQuitMessage(0);
    return DefWindowProcA(window, message, wparam, lparam);
}

int main(int argc, char **argv) {
    if (argc == 3) {
        Panel panel = {(HWND)(uintptr_t)strtoull(argv[2], NULL, 16), atoi(argv[1])};
        if ((panel.index != 1 && panel.index != 3) || !IsWindow(panel.window)) return 2;
        return paint(&panel);
    }
    HINSTANCE instance = GetModuleHandleA(NULL);
    WNDCLASSA cls = {0};
    cls.lpfnWndProc = window_proc;
    cls.hInstance = instance;
    cls.hbrBackground = (HBRUSH)GetStockObject(BLACK_BRUSH);
    cls.lpszClassName = "FrameOwnership";
    if (!RegisterClassA(&cls)) return 3;
    int only = -1;
    FILE *selection = fopen("G:\\ea-lab\\only-panel.txt", "r");
    if (selection) {
        if (fscanf(selection, "%d", &only) != 1 || only < 0 || only > 3) return 6;
        fclose(selection);
    }
    HWND parent = CreateWindowA(cls.lpszClassName, "Game Desk frame ownership test",
        WS_OVERLAPPEDWINDOW | WS_CLIPCHILDREN, 90, 60, 650, 465, NULL, NULL, instance, NULL);
    if (!parent) return 4;
    for (int i = 0; i < 4; i++) {
        if (only >= 0 && only != i) continue;
        int position = only >= 0 ? 0 : i;
        panels[i].index = i;
        panels[i].window = CreateWindowA(cls.lpszClassName, "", WS_CHILD | WS_VISIBLE | WS_CLIPSIBLINGS,
            12+(position%2)*310, 12+(position/2)*198, 288, 180, parent, NULL, instance, NULL);
        if (!panels[i].window) return 5;
    }
    ShowWindow(parent, SW_SHOW);
    UpdateWindow(parent);
    char exe[MAX_PATH];
    GetModuleFileNameA(NULL, exe, MAX_PATH);
    for (int i = 0; i < 4; i++) {
        if (only >= 0 && only != i) continue;
        if (i % 2 == 0) {
            HANDLE thread = CreateThread(NULL, 0, paint, &panels[i], 0, NULL);
            if (thread) CloseHandle(thread);
        } else {
            STARTUPINFOA si = {0};
            PROCESS_INFORMATION pi = {0};
            char cmd[MAX_PATH+64];
            si.cb = sizeof(si);
            snprintf(cmd, sizeof(cmd), "\"%s\" %d %llx", exe, i, (unsigned long long)(uintptr_t)panels[i].window);
            if (CreateProcessA(exe, cmd, NULL, NULL, FALSE, CREATE_NO_WINDOW, NULL, NULL, &si, &pi)) {
                CloseHandle(pi.hProcess);
                CloseHandle(pi.hThread);
            }
        }
    }
    MSG message;
    while (GetMessageA(&message, NULL, 0, 0) > 0) {
        TranslateMessage(&message);
        DispatchMessageA(&message);
    }
    return 0;
}
