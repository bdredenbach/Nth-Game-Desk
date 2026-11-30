package com.winlator.inputcontrols;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;

import com.winlator.core.FileUtils;
import com.winlator.widget.InputControlsView;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {28, 35})
public class ControllerSkinTest {
    @Test public void profileFilesRoundTripSkinsWithoutChangingLayoutOrBindings() throws Exception {
        Context app = RuntimeEnvironment.getApplication();
        InputControlsManager manager = new InputControlsManager(app);
        ControlsProfile profile = manager.getProfile(5);
        assertSame(ControllerSkin.CLASSIC, profile.getSkin());
        String original = new JSONObject(FileUtils.readString(ControlsProfile.getProfileFile(app, 5)))
                .getJSONArray("elements").toString();
        profile.setSkin(ControllerSkin.fromId("#cc00a8"));
        profile.save();
        JSONObject exported = new JSONObject(FileUtils.readString(ControlsProfile.getProfileFile(app, 5)));
        assertEquals(original, exported.getJSONArray("elements").toString());
        assertEquals("#CC00A8", exported.getString("skin"));
        assertEquals("#CC00A8", manager.duplicateProfile(profile).getSkin().id);
        assertEquals("#CC00A8", manager.importProfile(exported).getSkin().id);
        for (Object oldSkin : new Object[]{"future-skin", JSONObject.NULL}) {
            exported.put("skin", oldSkin);
            ControlsProfile loaded = InputControlsManager.loadProfile(app, new ByteArrayInputStream(
                    exported.toString().getBytes(StandardCharsets.UTF_8)));
            assertSame(ControllerSkin.CLASSIC, loaded.getSkin());
        }
        assertEquals("classic", manager.getProfile(6).getSkin().id);
    }

    @Test @Config(sdk = 35) @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void gameOverlayDrawsSkinsWithTheSameBindingsHitboxesAndOpacity() {
        Context app = RuntimeEnvironment.getApplication();
        ControlsProfile profile = new InputControlsManager(app).getProfile(5);
        InputControlsView overlay = new InputControlsView(app);
        overlay.layout(0, 0, 960, 480);
        overlay.setProfile(profile);
        Bitmap classic = draw(overlay);
        ControlElement stick = profile.getElements().get(0);
        Rect bounds = new Rect(stick.getBoundingBox());
        Binding up = stick.getBindingAt(0);
        int alpha = Color.alpha(stick.getLightColor());
        profile.setSkin(ControllerSkin.fromId("pulse"));
        Bitmap pulse = draw(overlay);
        assertFalse(classic.sameAs(pulse));
        assertTrue(stick.containsPoint(bounds.centerX(), bounds.centerY()));
        assertEquals(bounds, stick.getBoundingBox());
        assertSame(up, stick.getBindingAt(0));
        assertEquals(alpha, Color.alpha(stick.getLightColor()));
        assertEquals(0xff75ce, stick.getLightColor() & 0xffffff);
        overlay.setOverlayOpacity(0);
        assertTrue(draw(overlay).sameAs(Bitmap.createBitmap(960, 480, Bitmap.Config.ARGB_8888)));
    }

    private static Bitmap draw(InputControlsView overlay) {
        Bitmap bitmap = Bitmap.createBitmap(overlay.getWidth(), overlay.getHeight(), Bitmap.Config.ARGB_8888);
        overlay.draw(new Canvas(bitmap));
        return bitmap;
    }
}
