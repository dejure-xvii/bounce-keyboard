package com.bratan.bouncekeys;

import android.content.Context;
import android.view.View;
import android.widget.FrameLayout;

/**
 * Корень клавиатуры. Высота всегда равна высоте самой клавиатуры, а панели
 * (эмодзи, «Скопированное») занимают ровно место клавиш и листаются внутри —
 * окно никогда не растягивается на весь экран.
 */
final class KeyboardRoot extends FrameLayout {

    private final KeyboardView kv;

    KeyboardRoot(Context ctx, KeyboardView kv) {
        super(ctx);
        this.kv = kv;
        addView(kv, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }

    void addPanel(View panel) {
        LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
        lp.topMargin = kv.getStripHeight();
        addView(panel, lp);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        kv.measure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        int h = kv.getMeasuredHeight();
        int inset = kv.getBottomInset();
        for (int i = 0; i < getChildCount(); i++) {
            View c = getChildAt(i);
            if (c == kv) continue;
            LayoutParams lp = (LayoutParams) c.getLayoutParams();
            if (lp.bottomMargin != inset) lp.bottomMargin = inset;
        }
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
    }
}
