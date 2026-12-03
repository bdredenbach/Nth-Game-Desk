/* A small readback for a disposable drawing fixture. The owner receives pixel bytes
 * produced by its helper, with no knowledge of the helper's expected color. */
#define TILE_W 64
#define TILE_H 40
typedef struct { DWORD pixels[TILE_W * TILE_H]; } FrameTile;

static BITMAPINFO tile_info(void) {
    BITMAPINFO info = {0};
    info.bmiHeader.biSize = sizeof(info.bmiHeader);
    info.bmiHeader.biWidth = TILE_W;
    info.bmiHeader.biHeight = -TILE_H;
    info.bmiHeader.biPlanes = 1;
    info.bmiHeader.biBitCount = 32;
    info.bmiHeader.biCompression = BI_RGB;
    return info;
}

static LRESULT show_tile(HWND window, const COPYDATASTRUCT *copy) {
    if (!copy || copy->dwData != 1 || !copy->lpData || copy->cbData != sizeof(FrameTile)) return 0;
    RECT client;
    GetClientRect(window, &client);
    BITMAPINFO info = tile_info();
    HDC dc = GetDC(window);
    if (!dc) return 0;
    int rows = StretchDIBits(dc, 0, 0, client.right, client.bottom, 0, 0, TILE_W, TILE_H,
        copy->lpData, &info, DIB_RGB_COLORS, SRCCOPY);
    GdiFlush();
    ReleaseDC(window, dc);
    return rows > 0;
}

static int deliver_tile(HWND window, FrameTile *frame) {
    COPYDATASTRUCT copy = {1, sizeof(*frame), frame};
    DWORD_PTR shown = 0;
    return SendMessageTimeoutA(window, WM_COPYDATA, 0, (LPARAM)&copy, SMTO_ABORTIFHUNG, 1500, &shown) && shown;
}

static int gdi_tile(HBRUSH brush, FrameTile *frame) {
    BITMAPINFO info = tile_info();
    HDC dc = CreateCompatibleDC(NULL);
    void *bytes = NULL;
    HBITMAP dib = CreateDIBSection(dc, &info, DIB_RGB_COLORS, &bytes, NULL, 0);
    if (!dc || !dib) {
        if (dc) DeleteDC(dc);
        if (dib) DeleteObject(dib);
        return 0;
    }
    HGDIOBJ old = SelectObject(dc, dib);
    RECT rect = {0, 0, TILE_W, TILE_H};
    int ok = FillRect(dc, &rect, brush);
    GdiFlush();
    if (ok) memcpy(frame->pixels, bytes, sizeof(*frame));
    SelectObject(dc, old);
    DeleteObject(dib);
    DeleteDC(dc);
    return ok;
}

static HRESULT d3d_tile(ID3D11Device *device, ID3D11DeviceContext *ctx, ID3D11Texture2D *source,
        ID3D11Texture2D **stage, FrameTile *frame) {
    HRESULT hr;
    if (!*stage) {
        D3D11_TEXTURE2D_DESC desc = {0};
        ID3D11Texture2D_GetDesc(source, &desc);
        if (desc.Width < TILE_W || desc.Height < TILE_H || desc.Format != DXGI_FORMAT_R8G8B8A8_UNORM) return E_INVALIDARG;
        desc.Width = TILE_W;
        desc.Height = TILE_H;
        desc.Usage = D3D11_USAGE_STAGING;
        desc.CPUAccessFlags = D3D11_CPU_ACCESS_READ;
        desc.BindFlags = desc.MiscFlags = 0;
        hr = ID3D11Device_CreateTexture2D(device, &desc, NULL, stage);
        if (FAILED(hr)) return hr;
    }
    D3D11_BOX region = {0,0,0,TILE_W,TILE_H,1};
    ID3D11DeviceContext_CopySubresourceRegion(ctx, (ID3D11Resource *)*stage, 0, 0, 0, 0, (ID3D11Resource *)source, 0, &region);
    D3D11_MAPPED_SUBRESOURCE mapped = {0};
    hr = ID3D11DeviceContext_Map(ctx, (ID3D11Resource *)*stage, 0, D3D11_MAP_READ, 0, &mapped);
    if (FAILED(hr)) return hr;
    for (int y = 0; y < TILE_H; y++) {
        const BYTE *row = (BYTE *)mapped.pData + y * mapped.RowPitch;
        for (int x = 0; x < TILE_W; x++) {
            const BYTE *pixel = row + 4*x;
            frame->pixels[y*TILE_W+x] = ((DWORD)pixel[0] << 16) | ((DWORD)pixel[1] << 8) | pixel[2];
        }
    }
    ID3D11DeviceContext_Unmap(ctx, (ID3D11Resource *)*stage, 0);
    return S_OK;
}
