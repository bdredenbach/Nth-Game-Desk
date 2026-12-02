package com.winlator.games;

import com.winlator.XServerDisplayActivity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.PixelCopy;
import android.view.View;
import com.winlator.xserver.Pointer;
import com.winlator.xserver.Window;
import com.winlator.xserver.XServer;
import com.winlator.xserver.XLock;
import com.winlator.R;
import com.winlator.widget.TouchpadView;
import com.winlator.widget.XServerView;
import java.io.File;
import java.io.IOException;

final class EpicConnectionRetry {
    private static final long STARTUP_LIMIT_MS = 90_000;
    private static final int MAX_DIMENSION = 1920;
    private static final int MAX_PIXELS = 1_500_000;
    final XServerDisplayActivity activity;
    private final Intent launch;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable poll = this::capture;
    private final long deadline = SystemClock.elapsedRealtime() + STARTUP_LIMIT_MS;
    private HandlerThread thread;
    private Handler worker;
    private Bitmap image;
    private int[] pixels;
    private RetryDetector detector;
    private RetryDetector.Target previous;
    private boolean pointing, active, busy, done;
    private int generation;
    private short pointerX, pointerY;
    private XServerView surface;
    private TouchpadView touchpad;

    EpicConnectionRetry(XServerDisplayActivity activity) {
        this.activity = activity;
        this.launch = activity.getIntent();
    }

    static boolean eligible(Intent intent) {
        if (intent == null || !intent.getBooleanExtra("nth_game", false)
                || intent.getBooleanExtra("nth_installer", false)
                || intent.hasExtra("nth_epic_repair_service_run")) return false;
        String path = intent.getStringExtra("exec_path");
        if (path == null || !"EpicGamesLauncher.exe".equalsIgnoreCase(new File(path).getName())) return false;
        return EpicLaunch.isStorefront(intent) || GameImport.validEpicUri(intent.getStringExtra("nth_epic_uri"));
    }

    boolean finished() { return done; }

    void resume() {
        if (done || active) return;
        active = true;
        schedule(650);
    }

    void pause() {
        active = false;
        generation++;
        main.removeCallbacks(poll);
        previous = null;
        pointing = false;
    }

    void close() {
        pause();
        done = true;
        if (busy) return;
        if (thread != null) thread.quitSafely();
        thread = null;
        worker = null;
        freeImage();
    }

    private void freeImage() {
        if (image != null) image.recycle();
        image = null;
        pixels = null;
    }

    private void schedule(int delayMs) {
        if (done || !active || busy) return;
        if (SystemClock.elapsedRealtime() >= deadline) close();
        else {
            main.removeCallbacks(poll);
            main.postDelayed(poll, delayMs);
        }
    }

    private boolean ready() {
        if (!active || done || activity.getIntent() != launch || activity.isFinishing() || activity.isDestroyed()
                || activity.isInPictureInPictureMode() || !activity.hasWindowFocus()) return false;
        View navigation = activity.findViewById(R.id.NavigationView);
        View waiting = activity.findViewById(R.id.EpicRestartWait);
        if ((navigation != null && navigation.isShown() && navigation.getGlobalVisibleRect(new Rect()))
                || (waiting != null && waiting.isShown())) return false;
        surface = activity.getXServerView();
        touchpad = activity.getInputControlsView() == null ? null : activity.getInputControlsView().getTouchpadView();
        return surface != null && touchpad != null && surface.isShown() && touchpad.isShown()
                && touchpad.isEnabled() && touchpad.isPointerButtonLeftEnabled() && surface.getWidth() > 0 && surface.getHeight() > 0
                && surface.getHolder().getSurface().isValid();
    }

    private boolean online() {
        ConnectivityManager cm = activity.getSystemService(ConnectivityManager.class);
        NetworkCapabilities caps = cm == null ? null : cm.getNetworkCapabilities(cm.getActiveNetwork());
        return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }

    private void capture() {
        if (done || !active || busy) return;
        if (SystemClock.elapsedRealtime() >= deadline) { close(); return; }
        if (!ready()) { previous = null; pointing = false; schedule(850); return; }
        final int vw = surface.getWidth(), vh = surface.getHeight();
        final double scale = Math.min(1, Math.min((double)MAX_DIMENSION / Math.max(vw, vh),
                Math.sqrt((double)MAX_PIXELS / ((double)vw * vh))));
        final int w = Math.max(1, (int)Math.round(vw * scale)), h = Math.max(1, (int)Math.round(vh * scale));
        if (image == null || image.getWidth() != w || image.getHeight() != h) {
            freeImage();
            image = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            pixels = new int[w * h];
            previous = null;
            pointing = false;
        }
        if (thread == null) {
            thread = new HandlerThread("Epic connection screen", android.os.Process.THREAD_PRIORITY_BACKGROUND);
            thread.start();
            worker = new Handler(thread.getLooper());
        }
        final int epoch = generation;
        final Bitmap copy = image;
        final int[] buffer = pixels;
        final long started = SystemClock.elapsedRealtime();
        busy = true;
        try {
            PixelCopy.request(surface, copy, result -> {
                RetryDetector.Target target = null;
                boolean failed = false;
                try {
                    if (result == PixelCopy.SUCCESS) {
                        if (detector == null) detector = new RetryDetector(activity.getAssets().open("epic-retry/labels.bin"));
                        copy.getPixels(buffer, 0, w, 0, 0, w, h);
                        target = detector.find(buffer, w, h);
                    }
                } catch (IOException | RuntimeException e) {
                    failed = true;
                }
                final RetryDetector.Target observed = target;
                final boolean error = failed;
                main.post(() -> {
                    busy = false;
                    if (done || error) { close(); return; }
                    if (epoch != generation || SystemClock.elapsedRealtime() - started > 900 || !ready()
                            || vw != surface.getWidth() || vh != surface.getHeight()) {
                        previous = null;
                        pointing = false;
                        schedule(650);
                        return;
                    }
                    respond(observed, vw / (float)w, vh / (float)h);
                });
            }, worker);
        } catch (IllegalArgumentException | IllegalStateException e) {
            busy = false;
            previous = null;
            pointing = false;
            schedule(850);
        }
    }

    private void respond(RetryDetector.Target target, float sx, float sy) {
        if (target == null || !target.same(previous)) {
            previous = target;
            pointing = false;
            schedule(target == null ? 950 : 260);
            return;
        }
        if (SystemClock.elapsedRealtime() >= deadline || !online()) { close(); return; }
        int[] origin = new int[2], pad = new int[2];
        surface.getLocationInWindow(origin);
        touchpad.getLocationInWindow(pad);
        float x = target.x * sx + origin[0] - pad[0], y = target.y * sy + origin[1] - pad[1];
        if (x < 0 || x >= touchpad.getWidth() || y < 0 || y >= touchpad.getHeight()) { close(); return; }
        if (!pointing) {
            pointing = true;
            long now = SystemClock.uptimeMillis();
            MotionEvent move = MotionEvent.obtain(now, now, MotionEvent.ACTION_HOVER_MOVE, x, y, 0);
            try {
                move.setSource(InputDevice.SOURCE_MOUSE);
                touchpad.onExternalMouseEvent(move);
            } finally {
                move.recycle();
            }
            Pointer pointer = activity.getXServer().pointer;
            pointerX = pointer.getClampedX();
            pointerY = pointer.getClampedY();
            schedule(420);
            return;
        }
        if (target.hovered && clickEpicWindow())
            LastRun.record(activity, launch.getStringExtra("nth_game_id"), "Game Desk selected Retry connection in the Epic launcher.");
        close();
    }

    private boolean clickEpicWindow() {
        XServer server = activity.getXServer();
        try (XLock lock = server.lock(XServer.Lockable.WINDOW_MANAGER, XServer.Lockable.INPUT_DEVICE)) {
            Pointer pointer = server.pointer;
            if (pointer.getClampedX() != pointerX || pointer.getClampedY() != pointerY
                    || pointer.isButtonPressed(Pointer.Button.BUTTON_LEFT)) return false;
            Window target = server.windowManager.findPointWindow(pointerX, pointerY, true);
            for (Window window = target; window != null; window = window.getParent()) {
                if (EpicLaunch.isClientWindow(window.getClassName(), window.getName(), window.getWidth(), window.getHeight())) {
                    server.injectPointerButtonPress(Pointer.Button.BUTTON_LEFT);
                    server.injectPointerButtonRelease(Pointer.Button.BUTTON_LEFT);
                    return true;
                }
            }
        }
        return false;
    }
}
