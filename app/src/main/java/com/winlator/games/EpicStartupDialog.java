package com.winlator.games;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;

import androidx.appcompat.app.AlertDialog;

import com.winlator.R;
import com.winlator.core.PreloaderDialog;

import java.util.function.Consumer;
import java.util.function.Supplier;

/** Owned by the display activity. All window and timer changes run on the main thread. */
public final class EpicStartupDialog {
    public static final long CONNECTING_MILLIS = 10_000;
    private final Activity activity;
    private final PreloaderDialog preparing;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private AlertDialog waiting;
    private boolean finished;
    private boolean applyingUpdate;
    private long started;
    private long nextPrompt;
    private Supplier<String> details;

    public EpicStartupDialog(Activity activity, PreloaderDialog preparing) {
        this.activity = activity;
        this.preparing = preparing;
    }

    public void watch(String renderer, Supplier<String> details, Consumer<String> stop) {
        watch(renderer, false, details, stop);
    }

    public void watch(String renderer, boolean applyingUpdate, Supplier<String> details, Consumer<String> stop) {
        if (finished || this.details != null) return;
        this.applyingUpdate = applyingUpdate;
        this.details = details;
        started = SystemClock.uptimeMillis();
        nextPrompt = started + 90_000;
        preparing.show(applyingUpdate ? R.string.starting_epic_update : R.string.connecting_epic);
        handler.postDelayed(() -> showDetails(renderer, stop), CONNECTING_MILLIS);
    }

    private void showDetails(String renderer, Consumer<String> stop) {
        if (finished || activity.isFinishing() || activity.isDestroyed()) return;
        preparing.close();
        waiting = new AlertDialog.Builder(activity)
                .setTitle(applyingUpdate ? "Finishing the pending Epic update" : "Opening Epic with " + renderer)
                .setMessage("Waiting for the launcher window…")
                .setNegativeButton("Close and view report", (dialog, which) -> {
                    String target = applyingUpdate ? "Epic’s update installer" : "an Epic window";
                    String report = "Closed by user after waiting " + elapsedSeconds() + " seconds for " + target + ".\n" + details.get();
                    dismiss();
                    stop.accept(report);
                })
                .setNeutralButton("Show Windows", (dialog, which) -> {
                    LastRun.record(activity, EpicClient.ID, "Opened the Windows display manually.\n" + details.get());
                    dismiss();
                })
                .setPositiveButton("Keep waiting", null)
                .setCancelable(false).show();
        waiting.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            nextPrompt = SystemClock.uptimeMillis() + 90_000;
            refresh();
        });
        refresh();
    }

    private long elapsedSeconds() {
        return (SystemClock.uptimeMillis() - started) / 1000;
    }

    private final Runnable tick = this::refresh;

    private void refresh() {
        handler.removeCallbacks(tick);
        if (finished || waiting == null) return;
        boolean prolonged = SystemClock.uptimeMillis() >= nextPrompt;
        String state = applyingUpdate ? "Running Epic’s update installer" : "Waiting for the launcher window";
        String message = state + " · " + elapsedSeconds() + " s\n" + details.get();
        if (prolonged) message += "\n\nYou can keep waiting or close this attempt to see its startup report.";
        waiting.setMessage(message);
        waiting.getButton(AlertDialog.BUTTON_POSITIVE).setVisibility(prolonged ? View.VISIBLE : View.GONE);
        handler.postDelayed(tick, prolonged ? 15_000 : Math.min(15_000, nextPrompt - SystemClock.uptimeMillis()));
    }

    public void dismiss() {
        finished = true;
        handler.removeCallbacksAndMessages(null);
        preparing.close();
        if (waiting != null) {
            waiting.dismiss();
            waiting = null;
        }
    }
}
