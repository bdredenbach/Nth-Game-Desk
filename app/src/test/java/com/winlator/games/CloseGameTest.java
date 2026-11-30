package com.winlator.games;

import android.app.PictureInPictureParams;
import android.content.pm.PackageManager;
import android.view.MenuItem;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.view.menu.MenuBuilder;
import androidx.drawerlayout.widget.DrawerLayout;
import com.winlator.R;
import com.winlator.XServerDisplayActivity;
import java.lang.reflect.Field;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowDialog;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={28,35}, qualifiers="en")
public class CloseGameTest {
    public static class Display extends XServerDisplayActivity {
        PictureInPictureParams requested;
        boolean allowPip = true;
        @Override public boolean enterPictureInPictureMode(PictureInPictureParams params) {
            requested = params;
            return allowPip;
        }
    }
    private static Display display() throws Exception {
        Display display = Robolectric.buildActivity(Display.class).get();
        display.setTheme(R.style.AppThemeFullscreenDark);
        Field drawer = XServerDisplayActivity.class.getDeclaredField("drawerLayout");
        drawer.setAccessible(true);
        drawer.set(display, new DrawerLayout(display));
        shadowOf(display.getPackageManager()).setSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE, true);
        return display;
    }
    private static void pressClose(Display activity) {
        MenuBuilder menu = new MenuBuilder(activity);
        activity.getMenuInflater().inflate(R.menu.xserver_menu, menu);
        MenuItem close = menu.findItem(R.id.menu_item_close_game);
        assertEquals("Close game", close.getTitle().toString());
        assertTrue(activity.onNavigationItemSelected(close));
    }
    @Test public void closeGameRequestsPipAndKeepsSessionOpen() throws Exception {
        Display activity = display();
        pressClose(activity);
        assertNotNull(activity.requested);
        assertFalse(activity.isFinishing());
    }
    @Test public void dismissingMinimizedActivityStopsItsWindowsEnvironment() throws Exception {
        android.content.Intent intent = new android.content.Intent(org.robolectric.RuntimeEnvironment.getApplication(), Display.class)
                .putExtra("generate_wineprefix", true);
        org.robolectric.android.controller.ActivityController<Display> controller =
                Robolectric.buildActivity(Display.class, intent).create();
        Display activity = controller.get();
        shadowOf(activity.getPackageManager()).setSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE, true);
        java.util.concurrent.atomic.AtomicBoolean stopped = new java.util.concurrent.atomic.AtomicBoolean();
        com.winlator.xenvironment.XEnvironment environment = new com.winlator.xenvironment.XEnvironment(activity, null);
        environment.addComponent(new com.winlator.xenvironment.EnvironmentComponent() {
            @Override public void start() {}
            @Override public void stop() { stopped.set(true); }
        });
        Field field = XServerDisplayActivity.class.getDeclaredField("environment");
        field.setAccessible(true);
        field.set(activity, environment);
        pressClose(activity);
        assertFalse(stopped.get());
        activity.finish();
        controller.destroy();
        assertTrue(stopped.get());
    }
    @Test public void aShortcutResumesItsSessionAndCanStartAnotherAfterClose() {
        android.app.Activity caller = Robolectric.buildActivity(android.app.Activity.class).setup().get();
        android.content.Intent current = new android.content.Intent(caller, Display.class)
                .putExtra("generate_wineprefix", true).putExtra("container_id", 1)
                .putExtra("shortcut_path", "First.desktop");
        org.robolectric.android.controller.ActivityController<Display> controller =
                Robolectric.buildActivity(Display.class, current).create();
        android.content.Intent second = new android.content.Intent(current).putExtra("shortcut_path", "Second.desktop");
        try {
            XServerDisplayActivity.startOrResume(caller, second);
            assertNull(shadowOf(caller).getNextStartedActivity());
            XServerDisplayActivity.startOrResume(caller, current);
            assertEquals("First.desktop", shadowOf(caller).getNextStartedActivity().getStringExtra("shortcut_path"));
            controller.get().finish();
            XServerDisplayActivity.startOrResume(caller, second);
            assertEquals("Second.desktop", shadowOf(caller).getNextStartedActivity().getStringExtra("shortcut_path"));
        } finally {
            controller.destroy();
        }
    }

    @Test public void deniedPipLetsPlayerCancelAndKeepPlaying() throws Exception {
        Display activity = display();
        activity.allowPip = false;
        pressClose(activity);
        AlertDialog dialog = (AlertDialog)ShadowDialog.getLatestDialog();
        assertTrue(dialog.isShowing());
        dialog.getButton(-2).performClick();
        shadowOf(android.os.Looper.getMainLooper()).idle();
        assertFalse(activity.isFinishing());
    }
}
