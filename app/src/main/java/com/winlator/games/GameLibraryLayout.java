package com.winlator.games;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.util.AttributeSet;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;

import com.winlator.R;

/** Keeps the waterfront fixed to the visible shelf while the game list scrolls. */
public final class GameLibraryLayout extends FrameLayout {
    private ImageView scenery;
    private View column;
    private View heading;
    private int sceneResource;

    public GameLibraryLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override protected void onFinishInflate() {
        super.onFinishInflate();
        scenery = findViewById(R.id.library_scenery);
        column = findViewById(R.id.library_column);
        heading = findViewById(R.id.library_heading);
        scenery.setForeground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0x75081020, 0x20081020, 0x0A081020}));
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        int height = MeasureSpec.getSize(heightSpec);
        int scene = width > height ? R.drawable.desk_waterfront_wide : R.drawable.desk_waterfront;
        if (scene != sceneResource) {
            sceneResource = scene;
            scenery.setImageResource(scene);
        }
        float density = getResources().getDisplayMetrics().density;
        int gutter = Math.max(Math.round(18 * density), (width - Math.round(540 * density)) / 2);
        if (column.getPaddingLeft() != gutter) {
            column.setPadding(gutter, column.getPaddingTop(), gutter, column.getPaddingBottom());
        }
        int headerBottom = Math.min(Math.round(168 * density), Math.round(height * .235f));
        int headingHeight = Math.max(0, headerBottom - column.getPaddingTop());
        if (heading.getMinimumHeight() != headingHeight) {
            heading.setMinimumHeight(headingHeight);
        }
        super.onMeasure(widthSpec, heightSpec);
    }
}
