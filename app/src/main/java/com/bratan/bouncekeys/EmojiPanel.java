package com.bratan.bouncekeys;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Панель эмодзи с объёмными 3D-картинками (Microsoft Fluent Emoji, MIT). */
public class EmojiPanel extends LinearLayout {

    public interface Listener {
        void onEmojiPick(String emoji);
        void onEmojiDelete();
        void onEmojiClose();
    }

    private static final int COLUMNS = 8;
    private static final int MAX_RECENT = 24;
    private static final int GROUPS = 8;
    // эмодзи для вкладок категорий
    private static final String[] TAB_ICONS = {"😀", "👋", "🐶", "🍔", "🚗", "⚽", "💡", "❤️"};

    private final float dp;
    private final SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());

    // все эмодзи: строка, номер картинки, группа
    private final List<String> allEmoji = new ArrayList<>();
    private final List<Integer> allImg = new ArrayList<>();
    private final List<Integer> allGroup = new ArrayList<>();
    private final HashMap<String, Integer> imgByEmoji = new HashMap<>();

    // текущий список в сетке: сначала недавние, потом все
    private final List<String> items = new ArrayList<>();
    private final List<Integer> itemImg = new ArrayList<>();
    private final int[] sectionStart = new int[GROUPS + 1]; // 0 — недавние, 1..8 — группы
    private final List<String> recent = new ArrayList<>();

    private final LruCache<Integer, Bitmap> cache = new LruCache<Integer, Bitmap>(16 * 1024 * 1024) {
        @Override
        protected int sizeOf(Integer key, Bitmap value) {
            return value.getByteCount();
        }
    };

    private final ExecutorService decoder = Executors.newSingleThreadExecutor();
    private final GridView grid;
    private final Adapter adapter = new Adapter();
    private final View[] tabs = new View[GROUPS + 1];
    private int activeTab = -1;
    private Listener listener;

    public EmojiPanel(Context ctx) {
        super(ctx);
        dp = getResources().getDisplayMetrics().density;
        prefs = ctx.getSharedPreferences(BounceIME.PREFS, Context.MODE_PRIVATE);
        setOrientation(VERTICAL);
        loadList();
        String r = prefs.getString("recent_emoji", "");
        for (String s : r.split("\n")) if (!s.isEmpty() && imgByEmoji.containsKey(s)) recent.add(s);

        grid = new GridView(ctx);
        grid.setNumColumns(COLUMNS);
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setVerticalScrollBarEnabled(false);
        grid.setOverScrollMode(OVER_SCROLL_NEVER);
        grid.setSelector(new android.graphics.drawable.ColorDrawable(0));
        grid.setPadding((int) (4 * dp), 0, (int) (4 * dp), 0);
        grid.setClipToPadding(false);
        grid.setAdapter(adapter);
        grid.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(AbsListView v, int s) {
            }

            @Override
            public void onScroll(AbsListView v, int first, int visible, int total) {
                int tab = 0;
                for (int i = 0; i <= GROUPS; i++) if (first >= sectionStart[i]) tab = i;
                setActiveTab(tab);
            }
        });
        addView(grid, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));
        addView(bottomBar(ctx));
        rebuild();
    }

    void setListener(Listener l) {
        listener = l;
    }

    private void loadList() {
        try (BufferedReader br = new BufferedReader(new InputStreamReader(
                getContext().getAssets().open("emoji/list.txt"), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                String[] p = line.split("\t");
                if (p.length != 3) continue;
                int g = Integer.parseInt(p[0]);
                int img = Integer.parseInt(p[2]);
                allGroup.add(g);
                allEmoji.add(p[1]);
                allImg.add(img);
                imgByEmoji.put(p[1], img);
            }
        } catch (Exception ignored) {
        }
    }

    /** Вызывать при открытии панели — обновляет «недавние». */
    void rebuild() {
        items.clear();
        itemImg.clear();
        sectionStart[0] = 0;
        for (String s : recent) {
            items.add(s);
            itemImg.add(imgByEmoji.get(s));
        }
        // выравниваем «недавние» до полной строки, чтобы группы начинались с новой строки
        while (items.size() % COLUMNS != 0) {
            items.add(null);
            itemImg.add(-1);
        }
        int lastGroup = -1;
        for (int i = 0; i < allEmoji.size(); i++) {
            int g = allGroup.get(i);
            if (g != lastGroup) {
                while (items.size() % COLUMNS != 0) {
                    items.add(null);
                    itemImg.add(-1);
                }
                for (int k = lastGroup + 1; k <= g; k++) sectionStart[k + 1] = items.size();
                lastGroup = g;
            }
            items.add(allEmoji.get(i));
            itemImg.add(allImg.get(i));
        }
        adapter.notifyDataSetChanged();
        grid.setSelection(0);
        setActiveTab(recent.isEmpty() ? 1 : 0);
    }

    private Bitmap decode(int img) {
        try (InputStream in = getContext().getAssets().open("emoji/" + img + ".webp")) {
            return BitmapFactory.decodeStream(in);
        } catch (Exception e) {
            return null;
        }
    }

    /** Картинка для сетки: из кэша сразу, иначе грузим в фоне и подставляем, когда готова. */
    private void loadInto(final ImageView iv, final String emoji, final int img) {
        Bitmap b = cache.get(img);
        if (b != null) {
            iv.setImageBitmap(b);
            return;
        }
        iv.setImageBitmap(null);
        decoder.execute(() -> {
            Bitmap d = cache.get(img);
            if (d == null) {
                d = decode(img);
                if (d != null) cache.put(img, d);
            }
            final Bitmap res = d;
            handler.post(() -> {
                if (emoji.equals(iv.getTag())) iv.setImageBitmap(res);
            });
        });
    }

    Bitmap bitmap(int img) {
        if (img < 0) return null;
        Bitmap b = cache.get(img);
        if (b == null) {
            try (InputStream in = getContext().getAssets().open("emoji/" + img + ".webp")) {
                b = BitmapFactory.decodeStream(in);
                if (b != null) cache.put(img, b);
            } catch (Exception ignored) {
            }
        }
        return b;
    }

    private void pick(String e) {
        recent.remove(e);
        recent.add(0, e);
        while (recent.size() > MAX_RECENT) recent.remove(recent.size() - 1);
        prefs.edit().putString("recent_emoji", String.join("\n", recent)).apply();
        if (listener != null) listener.onEmojiPick(e);
    }

    private static void bounceDown(View v, float dp) {
        v.animate().translationY(-6 * dp).scaleX(1.25f).scaleY(1.25f)
                .setInterpolator(new DecelerateInterpolator()).setDuration(80).start();
    }

    private static void bounceUp(View v) {
        v.animate().translationY(0).scaleX(1f).scaleY(1f)
                .setInterpolator(new OvershootInterpolator(2.6f)).setDuration(340).start();
    }

    private final class Adapter extends BaseAdapter {
        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public Object getItem(int i) {
            return items.get(i);
        }

        @Override
        public long getItemId(int i) {
            return i;
        }

        @Override
        public View getView(int pos, View convert, ViewGroup parent) {
            ImageView iv = (ImageView) convert;
            if (iv == null) {
                iv = new ImageView(getContext());
                iv.setLayoutParams(new AbsListView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, (int) (46 * dp)));
                int pad = (int) (5 * dp);
                iv.setPadding(pad, pad, pad, pad);
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                iv.setOnTouchListener((v, e) -> {
                    if (v.getTag() == null) return false;
                    int a = e.getActionMasked();
                    if (a == MotionEvent.ACTION_DOWN) {
                        bounceDown(v, dp);
                        v.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
                    } else if (a == MotionEvent.ACTION_UP) {
                        bounceUp(v);
                        pick((String) v.getTag());
                    } else if (a == MotionEvent.ACTION_CANCEL) {
                        bounceUp(v);
                    }
                    return true;
                });
            }
            iv.animate().cancel();
            iv.setTranslationY(0);
            iv.setScaleX(1f);
            iv.setScaleY(1f);
            String e = items.get(pos);
            iv.setTag(e);
            if (e == null) iv.setImageBitmap(null);
            else loadInto(iv, e, itemImg.get(pos));
            return iv;
        }
    }

    // ---------------------------------------------------------------- нижняя панель

    private View bottomBar(Context ctx) {
        LinearLayout bar = new LinearLayout(ctx);
        bar.setOrientation(HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding((int) (4 * dp), (int) (4 * dp), (int) (4 * dp), (int) (6 * dp));

        TextView abc = textButton(ctx, "АБВ");
        abc.setOnClickListener(v -> {
            if (listener != null) listener.onEmojiClose();
        });
        bar.addView(abc, new LayoutParams((int) (48 * dp), (int) (38 * dp)));

        for (int i = 0; i <= GROUPS; i++) {
            final int tab = i;
            View t;
            Integer clock = imgByEmoji.get("🕘");
            if (i == 0 && clock == null) {
                TextView tv = new TextView(ctx);
                tv.setText("🕘");
                tv.setTextSize(17);
                tv.setGravity(Gravity.CENTER);
                t = tv;
            } else if (i == 0) {
                ImageView iv = new ImageView(ctx);
                iv.setImageBitmap(bitmap(clock));
                int pad = (int) (7 * dp);
                iv.setPadding(pad, pad, pad, pad);
                t = iv;
            } else {
                ImageView iv = new ImageView(ctx);
                Integer img = imgByEmoji.get(TAB_ICONS[i - 1]);
                if (img == null) img = findGroupFirst(i - 1);
                iv.setImageBitmap(bitmap(img));
                int pad = (int) (7 * dp);
                iv.setPadding(pad, pad, pad, pad);
                t = iv;
            }
            t.setOnClickListener(v -> {
                grid.setSelection(sectionStart[tab]);
                setActiveTab(tab);
            });
            tabs[i] = t;
            bar.addView(t, new LayoutParams(0, (int) (38 * dp), 1f));
        }

        TextView del = textButton(ctx, "⌫");
        del.setOnTouchListener(new OnTouchListener() {
            final Runnable repeat = new Runnable() {
                @Override
                public void run() {
                    if (listener != null) listener.onEmojiDelete();
                    handler.postDelayed(this, 60);
                }
            };

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                int a = e.getActionMasked();
                if (a == MotionEvent.ACTION_DOWN) {
                    bounceDown(v, dp / 2);
                    v.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
                    if (listener != null) listener.onEmojiDelete();
                    handler.postDelayed(repeat, 420);
                } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                    handler.removeCallbacks(repeat);
                    bounceUp(v);
                }
                return true;
            }
        });
        bar.addView(del, new LayoutParams((int) (48 * dp), (int) (38 * dp)));
        return bar;
    }

    private int findGroupFirst(int g) {
        for (int i = 0; i < allGroup.size(); i++) if (allGroup.get(i) == g) return allImg.get(i);
        return -1;
    }

    private TextView textButton(Context ctx, String s) {
        TextView tv = new TextView(ctx);
        tv.setText(s);
        tv.setTextColor(0xFFF5F5F7);
        tv.setTextSize(15);
        tv.setTypeface(Typeface.DEFAULT);
        tv.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x1CFFFFFF);
        bg.setCornerRadius(7 * dp);
        tv.setBackground(bg);
        return tv;
    }

    private void setActiveTab(int tab) {
        if (tab == activeTab) return;
        activeTab = tab;
        for (int i = 0; i < tabs.length; i++) {
            if (tabs[i] == null) continue;
            if (i == tab) {
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(0x2EFFFFFF);
                bg.setCornerRadius(8 * dp);
                tabs[i].setBackground(bg);
                tabs[i].setAlpha(1f);
            } else {
                tabs[i].setBackground(null);
                tabs[i].setAlpha(0.6f);
            }
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        handler.removeCallbacksAndMessages(null);
    }
}
