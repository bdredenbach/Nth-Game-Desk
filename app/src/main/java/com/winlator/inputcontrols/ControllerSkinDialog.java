package com.winlator.inputcontrols;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.winlator.R;
import com.winlator.core.AppUtils;
import com.winlator.widget.InputControlsView;

public final class ControllerSkinDialog {
    private ControllerSkinDialog() {}

    public static void show(Context context, ControlsProfile profile, Runnable onApplied) {
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        Context themed = builder.getContext();
        int text = AppUtils.getThemeColor(context, R.attr.colorPrimaryText);
        int muted = AppUtils.getThemeColor(context, R.attr.colorSecondaryText);
        int accent = AppUtils.getThemeColor(context, androidx.appcompat.R.attr.colorAccent);
        int gap = Math.round(16 * context.getResources().getDisplayMetrics().density);

        LinearLayout content = new LinearLayout(themed);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(gap, gap / 2, gap, gap / 2);
        content.setFocusableInTouchMode(true);
        ScrollView scroll = new ScrollView(themed);
        scroll.addView(content);
        TextView description = new TextView(themed);
        description.setText(profile.getName());
        description.setTextColor(text);
        description.setPadding(0, 0, 0, gap / 2);
        content.addView(description);
        Preview preview = new Preview(themed, profile.getSkin());
        content.addView(preview, -1, gap * 5);

        RadioGroup choices = new RadioGroup(themed);
        content.addView(choices);
        ColorStateList tint = new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}}, new int[]{accent, muted});
        RadioButton initial = null;
        for (ControllerSkin skin : ControllerSkin.PRESETS) {
            RadioButton item = choice(choices, skin.name, text, tint);
            item.setTag(skin);
            if (skin == profile.getSkin()) initial = item;
        }
        RadioButton custom = choice(choices, "Custom color", text, tint);
        choices.check(initial == null ? custom.getId() : initial.getId());

        EditText hex = new EditText(themed);
        hex.setSingleLine();
        hex.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        hex.setFilters(new InputFilter[]{new InputFilter.LengthFilter(7)});
        hex.setTextColor(text);
        hex.setHintTextColor(muted);
        hex.setHint("#RRGGBB");
        hex.setContentDescription("Custom controller color in hexadecimal");
        hex.setText(initial == null ? profile.getSkin().id : "#65F5D0");
        content.addView(hex);
        AlertDialog dialog = builder.setTitle(R.string.controller_skin).setView(scroll)
                .setNegativeButton(android.R.string.cancel, null).setPositiveButton("Apply", (d, which) -> {
                    profile.setSkin(preview.getSkin());
                    profile.save();
                    onApplied.run();
                }).create();
        Runnable update = () -> {
            RadioButton selected = choices.findViewById(choices.getCheckedRadioButtonId());
            boolean useCustom = selected == custom;
            hex.setVisibility(useCustom ? View.VISIBLE : View.GONE);
            ControllerSkin skin = useCustom ? ControllerSkin.custom(hex.getText().toString()) : (ControllerSkin)selected.getTag();
            if (skin != null) preview.showSkin(skin);
            hex.setError(useCustom && skin == null ? "Use # followed by six hex digits" : null);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(skin != null);
        };
        choices.setOnCheckedChangeListener((group, checked) -> update.run());
        hex.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { update.run(); }
            @Override public void afterTextChanged(Editable s) {}
        });
        dialog.setOnShowListener(d -> update.run());
        dialog.show();
    }

    private static RadioButton choice(RadioGroup group, String name, int color, ColorStateList tint) {
        RadioButton radio = new RadioButton(group.getContext());
        radio.setId(View.generateViewId());
        radio.setMinHeight(Math.round(48 * group.getResources().getDisplayMetrics().density));
        radio.setText(name);
        radio.setTextColor(color);
        radio.setButtonTintList(tint);
        group.addView(radio);
        return radio;
    }

    /** Draw sample controls with the same renderer and a separate, in-memory profile. */
    private static final class Preview extends InputControlsView {
        private final ControlElement stick, a, b;
        Preview(Context context, ControllerSkin skin) {
            super(context);
            ControlsProfile sample = new ControlsProfile(context, 0);
            sample.setSkin(skin);
            stick = sampleControl(sample, ControlElement.Type.STICK, "", 1.55f);
            a = sampleControl(sample, ControlElement.Type.BUTTON, "A", 2f);
            b = sampleControl(sample, ControlElement.Type.BUTTON, "B", 2f);
            setProfile(sample);
            setOverlayOpacity(1f);
            setBackgroundColor(Color.rgb(10, 17, 31));
            setClickable(false);
            setFocusable(false);
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        private ControlElement sampleControl(ControlsProfile profile, ControlElement.Type type, String label, float scale) {
            ControlElement element = new ControlElement(this);
            element.setType(type);
            element.setText(label);
            element.setScale(scale);
            profile.addElement(element);
            return element;
        }

        @Override public boolean onTouchEvent(android.view.MotionEvent event) { return false; }

        @Override protected void onSizeChanged(int w, int h, int oldWidth, int oldHeight) {
            super.onSizeChanged(w, h, oldWidth, oldHeight);
            stick.setX(w / 5);
            stick.setY(h / 2);
            a.setX(w * 61 / 100);
            a.setY(h * 58 / 100);
            b.setX(w * 80 / 100);
            b.setY(h * 42 / 100);
        }

        void showSkin(ControllerSkin skin) {
            getProfile().setSkin(skin);
            invalidate();
        }
    }
}
