package com.winlator.games;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import com.winlator.XServerDisplayActivity;

/** Keeps a retry scoped to the lifetime of a single Epic launch. */
public final class EpicRetryApplication extends Application implements Application.ActivityLifecycleCallbacks {
    private static final String FINISHED = "com.nthwinpc.epicRetryFinished";
    private EpicConnectionRetry retry;

    @Override public void onCreate() {
        super.onCreate();
        registerActivityLifecycleCallbacks(this);
    }

    @Override public void onActivityCreated(Activity activity, Bundle state) {
        if (!(activity instanceof XServerDisplayActivity)) return;
        if (retry != null) retry.close();
        retry = null;
        if ((state == null || !state.getBoolean(FINISHED)) && EpicConnectionRetry.eligible(activity.getIntent()))
            retry = new EpicConnectionRetry((XServerDisplayActivity)activity);
    }

    @Override public void onActivityResumed(Activity activity) {
        if (retry != null && retry.activity == activity) retry.resume();
    }

    @Override public void onActivityPaused(Activity activity) {
        if (retry != null && retry.activity == activity) retry.pause();
    }

    @Override public void onActivityDestroyed(Activity activity) {
        if (retry != null && retry.activity == activity) {
            retry.close();
            retry = null;
        }
    }

    @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) {
        if (retry != null && retry.activity == activity) state.putBoolean(FINISHED, retry.finished());
    }

    @Override public void onActivityStarted(Activity activity) {}
    @Override public void onActivityStopped(Activity activity) {}
}
