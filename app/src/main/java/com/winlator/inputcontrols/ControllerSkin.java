package com.winlator.inputcontrols;

import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;

import androidx.core.graphics.ColorUtils;

import java.util.Locale;
import java.util.regex.Pattern;

/** Visual properties shared by the layout editor, the skin preview and the game overlay. */
public final class ControllerSkin {
    public static final ControllerSkin CLASSIC = new ControllerSkin("classic", "Classic", Color.WHITE, Color.WHITE, Color.BLACK, 0xff0277bd, 1f);
    public static final ControllerSkin[] PRESETS = {
            CLASSIC,
            new ControllerSkin("mint", "Neon mint", 0xff5fffd1, 0xffddfff7, 0xff082b26, 0xffff80cb, 1.4f),
            new ControllerSkin("pulse", "Magenta pulse", 0xffff75ce, 0xffc8f9ff, 0xff32152e, 0xff6affed, 1.4f),
            new ControllerSkin("amber", "Arcade amber", 0xffffbf58, 0xfffff2d5, 0xff352106, 0xff86dcff, 1.6f)
    };
    private static final Pattern HEX_COLOR = Pattern.compile("#[a-fA-F0-9]{6}");
    public final String id;
    public final String name;
    public final int outline, label, pressedLabel, highlight;
    public final float strokeScale;
    private ColorFilter iconTint, pressedIconTint;

    private ControllerSkin(String id, String name, int outline, int label, int pressedLabel, int highlight, float strokeScale) {
        this.id = id;
        this.name = name;
        this.outline = outline;
        this.label = label;
        this.pressedLabel = pressedLabel;
        this.highlight = highlight;
        this.strokeScale = strokeScale;
    }

    public static ControllerSkin fromId(String id) {
        for (ControllerSkin skin : PRESETS) if (skin.id.equals(id)) return skin;
        ControllerSkin custom = custom(id);
        return custom != null ? custom : CLASSIC;
    }

    public static ControllerSkin custom(String hex) {
        if (hex == null || !HEX_COLOR.matcher(hex).matches()) return null;
        int color = Color.parseColor(hex);
        int ink = ColorUtils.calculateContrast(Color.WHITE, color) >= ColorUtils.calculateContrast(Color.BLACK, color)
                ? Color.WHITE : Color.BLACK;
        return new ControllerSkin(hex.toUpperCase(Locale.ROOT), "Custom color", color,
                ColorUtils.blendARGB(color, Color.WHITE, .75f), ink,
                ColorUtils.blendARGB(color, 0xff7bd7ff, .65f), 1.4f);
    }

    public ColorFilter iconTint(boolean pressed) {
        if (pressed) {
            if (pressedIconTint == null) pressedIconTint = new PorterDuffColorFilter(pressedLabel, PorterDuff.Mode.SRC_IN);
            return pressedIconTint;
        }
        if (iconTint == null) iconTint = new PorterDuffColorFilter(label, PorterDuff.Mode.SRC_IN);
        return iconTint;
    }
}
