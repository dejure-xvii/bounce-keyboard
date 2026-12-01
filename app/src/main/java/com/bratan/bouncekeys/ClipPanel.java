package com.bratan.bouncekeys;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Вкладка «Скопированное»: список всего, что копировал пользователь. */
public class ClipPanel extends LinearLayout {

    public interface Listener {
        void onClipPick(String text);
    }

    private final float dp;
    private final LinearLayout list;
    private ClipHistory history;
    private Listener listener;

    public ClipPanel(Context ctx) {
        super(ctx);
        dp = getResources().getDisplayMetrics().density;
        setOrientation(VERTICAL);
        int pad = (int) (8 * dp);
        setPadding(pad, 0, pad, 0);

        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding((int) (6 * dp), (int) (2 * dp), 0, (int) (6 * dp));

        TextView title = new TextView(ctx);
        title.setText("Скопированное");
        title.setTextColor(0xFFF5F5F7);
        title.setTextSize(16);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(title, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        TextView clear = new TextView(ctx);
        clear.setText("Очистить");
        clear.setTextColor(0xFF7D93FF);
        clear.setTextSize(14);
        clear.setPadding((int) (12 * dp), (int) (6 * dp), (int) (10 * dp), (int) (6 * dp));
        clear.setOnClickListener(v -> {
            if (history != null) {
                history.clear();
                refresh();
            }
        });
        header.addView(clear);
        addView(header);

        ScrollView sv = new ScrollView(ctx);
        sv.setVerticalScrollBarEnabled(false);
        sv.setOverScrollMode(OVER_SCROLL_NEVER);
        list = new LinearLayout(ctx);
        list.setOrientation(VERTICAL);
        list.setPadding(0, 0, 0, (int) (8 * dp));
        sv.addView(list);
        addView(sv, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));
    }

    void setHistory(ClipHistory h) {
        history = h;
    }

    void setListener(Listener l) {
        listener = l;
    }

    void refresh() {
        list.removeAllViews();
        if (history == null || history.items.isEmpty()) {
            TextView empty = new TextView(getContext());
            empty.setText("Тут появится всё, что ты скопируешь");
            empty.setTextColor(0x88FFFFFF);
            empty.setTextSize(14);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, (int) (40 * dp), 0, 0);
            list.addView(empty);
            return;
        }
        for (String s : history.items) list.addView(item(s));
    }

    private View item(final String text) {
        Context ctx = getContext();
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x2EFFFFFF);
        bg.setCornerRadius(10 * dp);
        row.setBackground(bg);
        row.setPadding((int) (14 * dp), (int) (10 * dp), (int) (4 * dp), (int) (10 * dp));
        LayoutParams lp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) (6 * dp);
        row.setLayoutParams(lp);

        TextView tv = new TextView(ctx);
        tv.setText(text.replaceAll("\\s+", " ").trim());
        tv.setTextColor(0xFFF5F5F7);
        tv.setTextSize(15);
        tv.setMaxLines(2);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(tv, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        TextView del = new TextView(ctx);
        del.setText("✕");
        del.setTextColor(0x88FFFFFF);
        del.setTextSize(16);
        del.setPadding((int) (12 * dp), (int) (4 * dp), (int) (12 * dp), (int) (4 * dp));
        del.setOnClickListener(v -> {
            if (history != null) history.remove(text);
            refresh();
        });
        row.addView(del);

        // та же «прыгающая» анимация, что и у клавиш
        row.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                v.animate().translationY(-4 * dp).scaleX(1.02f).scaleY(1.02f).alpha(0.85f)
                        .setInterpolator(new DecelerateInterpolator()).setDuration(90).start();
            } else if (e.getActionMasked() == MotionEvent.ACTION_UP
                    || e.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                v.animate().translationY(0).scaleX(1f).scaleY(1f).alpha(1f)
                        .setInterpolator(new OvershootInterpolator(2.4f)).setDuration(320).start();
            }
            return false;
        });
        row.setOnClickListener(v -> {
            if (listener != null) listener.onClipPick(text);
        });
        return row;
    }
}
