package com.bratan.bouncekeys;

import android.animation.TimeInterpolator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.SparseArray;
import android.util.TypedValue;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Клавиатура, полностью нарисованная на Canvas.
 * Анимация нажатия как в видео: подложка клавиши исчезает, буква подпрыгивает
 * вверх и чуть увеличивается, а при отпускании пружинисто возвращается на место.
 */
public class KeyboardView extends View {

    public interface Listener {
        void onText(String text);
        void onSpace();
        void onDelete();
        void onEnter();
        void onCursor(int dir);
        void onLanguageChanged(boolean russian);
        void onImePicker();
        void onSettings();
        void onHide();
        void onPasteClip();
        void onSuggestion(String word);
        void onClipsToggle();
        void onEmoji();
    }

    static final int T_CHAR = 0, T_SHIFT = 1, T_DEL = 2, T_SYM = 3, T_LETTERS = 4, T_LANG = 5,
            T_ENTER = 6, T_SPACE = 7, T_SYM2 = 8, T_SETTINGS = 9, T_CLIP = 10, T_HIDE = 11, T_SUGG = 12, T_CLIPS = 13;

    static final int MODE_LETTERS = 0, MODE_SYM = 1, MODE_SYM2 = 2;

    // Цвета (тёмная тема как в видео)
    private static final int COLOR_BG = 0xF2141416;
    private static final int COLOR_BG_BLUR = 0xCC141416;
    private static final int COLOR_KEY = 0x2EFFFFFF;
    private static final int COLOR_KEY_SPECIAL = 0x1CFFFFFF;
    private static final int COLOR_KEY_ACTIVE = 0x55FFFFFF;
    private static final int COLOR_ENTER = 0xFF4A66F5;
    private static final int COLOR_LABEL = 0xFFF5F5F7;
    private static final int COLOR_HINT = 0x99FFFFFF;
    private static final int COLOR_POPUP = 0xFF46464B;

    static final class Key {
        final int type;
        final String label;
        final String[] alts;
        final float weight;
        final RectF rect = new RectF();
        boolean primary;

        // анимация
        float p;            // 0 — покой, 1 — нажата (может уходить чуть ниже 0 при отскоке)
        float from, to;
        long start;
        int dur;
        boolean anim;
        long releaseAt;
        TimeInterpolator interp;

        Key(int type, String label, String[] alts, float weight) {
            this.type = type;
            this.label = label;
            this.alts = alts;
            this.weight = weight;
        }
    }

    static final class Ptr {
        Key key;
        float downX, downY, lastX;
        boolean popup;
        int sel;
        float curX;
        boolean cursorMode;
        boolean langSwitched;
        boolean cancelled;
        Runnable longPress;
    }

    private Listener listener;
    private final float dp, sp;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF tmp = new RectF();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SparseArray<Ptr> ptrs = new SparseArray<>();
    private final TimeInterpolator downInterp = new DecelerateInterpolator(1.6f);
    private final TimeInterpolator upInterp = new OvershootInterpolator(2.4f);
    private final Vibrator vibrator;
    private final AudioManager audio;

    private boolean russian = true;
    private int mode = MODE_LETTERS;
    private int shift = 0; // 0 — выкл, 1 — одна заглавная, 2 — Caps Lock
    private long lastShiftTap;
    private String clipText;

    private final List<List<Key>> rows = new ArrayList<>();
    private final List<Key> strip = new ArrayList<>();
    private final List<String> suggestions = new ArrayList<>();
    private final Key keySettings = new Key(T_SETTINGS, "", null, 0);
    private final Key keyClip = new Key(T_CLIP, "", null, 0);
    private final Key keyHide = new Key(T_HIDE, "", null, 0);
    private final Key keyClips = new Key(T_CLIPS, "", null, 0);
    private boolean clipsOpen;
    private boolean rowsHidden;

    // анимация смены языка на пробеле
    private long langAnimStart;
    private int langAnimDir = 1;
    private float units = 11f;

    private float liftPx;
    private boolean vibrate = true, sound = false, blurred = false;
    private int bottomInset;

    private final float stripH, rowH, gapX, gapY, padX, padBottom, radius;

    private Ptr popupPtr;
    private final RectF popupRect = new RectF();
    private float popupCell;

    private Ptr delPtr;
    private final Runnable delRepeat = new Runnable() {
        @Override
        public void run() {
            if (delPtr == null || listener == null) return;
            listener.onDelete();
            handler.postDelayed(this, 55);
        }
    };

    public KeyboardView(Context context) {
        super(context);
        dp = getResources().getDisplayMetrics().density;
        sp = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 1f, getResources().getDisplayMetrics());

        stripH = 44 * dp;
        rowH = 56 * dp;
        gapX = 5 * dp;
        gapY = 10 * dp;
        padX = 3 * dp;
        padBottom = 6 * dp;
        radius = 7 * dp;
        liftPx = 11 * dp;

        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(1.8f * dp);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        stroke.setColor(COLOR_LABEL);
        fill.setStyle(Paint.Style.FILL);

        vibrator = context.getSystemService(Vibrator.class);
        audio = context.getSystemService(AudioManager.class);

        rebuildStrip();

        setHapticFeedbackEnabled(true);
        build();
    }

    // ---------------------------------------------------------------- публичное API

    public void setListener(Listener l) {
        listener = l;
    }

    /** bounce: 0..100 — высота прыжка буквы. */
    public void applyPrefs(boolean vibrate, boolean sound, int bounce) {
        this.vibrate = vibrate;
        this.sound = sound;
        liftPx = (4 + 14 * Math.max(0, Math.min(100, bounce)) / 100f) * dp;
        invalidate();
    }

    public void setBlurred(boolean b) {
        if (blurred != b) {
            blurred = b;
            invalidate();
        }
    }

    public void setRussian(boolean ru) {
        russian = ru;
        build();
    }

    public void startInput(boolean numeric) {
        mode = numeric ? MODE_SYM : MODE_LETTERS;
        if (shift != 2) shift = 0;
        cancelAllPointers();
        build();
    }

    public void setAutoShift(boolean on) {
        if (shift == 2) return;
        int want = on ? 1 : 0;
        if (shift != want) {
            shift = want;
            invalidate();
        }
    }

    public void setClip(String clip) {
        if (clip != null) {
            clip = clip.replaceAll("\\s+", " ").trim();
            if (clip.isEmpty()) clip = null;
        }
        clipText = clip;
        invalidate();
    }

    /** Подсказки слов в верхней полосе (null/пусто — показываем буфер обмена). */
    public void setSuggestions(List<String> s) {
        List<String> n = s == null ? new ArrayList<>() : s;
        if (n.equals(suggestions)) return;
        suggestions.clear();
        suggestions.addAll(n);
        rebuildStrip();
        layoutKeys();
        invalidate();
    }

    public void setClipsOpen(boolean open) {
        clipsOpen = open;
        invalidate();
    }

    /** Спрятать клавиши (поверх открыта панель «Скопированное» или эмодзи). */
    public void setRowsHidden(boolean hidden) {
        rowsHidden = hidden;
        cancelAllPointers();
        invalidate();
    }

    public int getBottomInset() {
        return bottomInset;
    }

    public int getStripHeight() {
        return (int) stripH;
    }

    private void rebuildStrip() {
        strip.clear();
        strip.add(keySettings);
        strip.add(keyClips);
        {
            for (int i = 0; i < suggestions.size(); i++) {
                Key k = new Key(T_SUGG, suggestions.get(i), null, 0);
                k.primary = i == 0;
                strip.add(k);
            }
        }
        strip.add(keyHide);
    }

    // ---------------------------------------------------------------- раскладки

    private static String[] split(String s) {
        if (s == null || s.isEmpty()) return null;
        String[] out = new String[s.length()];
        for (int i = 0; i < s.length(); i++) out[i] = String.valueOf(s.charAt(i));
        return out;
    }

    private static List<Key> chars(String chars, String[] alts, float w) {
        List<Key> r = new ArrayList<>();
        for (int i = 0; i < chars.length(); i++) {
            String a = alts == null ? null : alts[i];
            r.add(new Key(T_CHAR, String.valueOf(chars.charAt(i)), split(a), w));
        }
        return r;
    }

    private static final String[] DIGITS = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "0"};

    private void build() {
        rows.clear();
        if (mode == MODE_LETTERS && russian) {
            units = 11f;
            rows.add(chars("йцукенгшщзх",
                    new String[]{"1", "2", "3", "4", "5ё", "6", "7", "8", "9", "0", "ъ"}, 1f));
            rows.add(chars("фывапролджэ",
                    new String[]{"-", "/", ":", ";", "(", ")", "₽", "&", "@", "\"", "="}, 1f));
            List<Key> r3 = new ArrayList<>();
            r3.add(new Key(T_SHIFT, "", null, 1f));
            r3.addAll(chars("ячсмитьбю",
                    new String[]{"$", "€", "%", "?", "!", "'", "ъ", "«", "»"}, 1f));
            r3.add(new Key(T_DEL, "", null, 1f));
            rows.add(r3);
        } else if (mode == MODE_LETTERS) {
            units = 10f;
            rows.add(chars("qwertyuiop", DIGITS, 1f));
            rows.add(chars("asdfghjkl",
                    new String[]{"@", "#", "$", "&", "*", "(", ")", "'", "\""}, 1f));
            List<Key> r3 = new ArrayList<>();
            r3.add(new Key(T_SHIFT, "", null, 1.5f));
            r3.addAll(chars("zxcvbnm", new String[]{"%", "-", "+", "=", "/", ";", ":"}, 1f));
            r3.add(new Key(T_DEL, "", null, 1.5f));
            rows.add(r3);
        } else if (mode == MODE_SYM) {
            units = 10f;
            rows.add(chars("1234567890",
                    new String[]{"¹½", "²", "³", "⁴", "", "", "", "", "", "°"}, 1f));
            rows.add(chars("-/:;()₽&@\"",
                    new String[]{"_–—", "\\", "", "", "", "", "$€£", "", "", "«»„"}, 1f));
            List<Key> r3 = new ArrayList<>();
            r3.add(new Key(T_SYM2, "#+=", null, 1.5f));
            r3.addAll(chars(".,?!'", new String[]{"…", "", "¿", "¡", "`"}, 1.4f));
            r3.add(new Key(T_DEL, "", null, 1.5f));
            rows.add(r3);
        } else {
            units = 10f;
            rows.add(chars("[]{}#%^*+=", null, 1f));
            rows.add(chars("_\\|~<>€$£•", null, 1f));
            List<Key> r3 = new ArrayList<>();
            r3.add(new Key(T_SYM, "123", null, 1.5f));
            r3.addAll(chars(".,?!'", new String[]{"…", "", "¿", "¡", "`"}, 1.4f));
            r3.add(new Key(T_DEL, "", null, 1.5f));
            rows.add(r3);
        }

        float f = units / 11f;
        List<Key> b = new ArrayList<>();
        if (mode == MODE_LETTERS) b.add(new Key(T_SYM, "123", null, 1.3f * f));
        else b.add(new Key(T_LETTERS, russian ? "АБВ" : "ABC", null, 1.3f * f));
        b.add(new Key(T_CHAR, ",", null, 1.1f * f));
        b.add(new Key(T_SPACE, "", null, 5.6f * f));
        b.add(new Key(T_CHAR, ".", split("…!?"), 1.1f * f));
        b.add(new Key(T_ENTER, "", null, 1.9f * f));
        rows.add(b);

        layoutKeys();
        invalidate();
    }

    // ---------------------------------------------------------------- размеры

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int h = (int) (stripH + rowH * 4 + padBottom) + bottomInset;
        setMeasuredDimension(w, h);
    }

    @Override
    public WindowInsets onApplyWindowInsets(WindowInsets insets) {
        int b;
        if (Build.VERSION.SDK_INT >= 30) {
            b = insets.getInsets(WindowInsets.Type.navigationBars()).bottom;
        } else {
            b = insets.getSystemWindowInsetBottom();
        }
        if (b != bottomInset) {
            bottomInset = b;
            requestLayout();
        }
        return insets;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        layoutKeys();
    }

    private void layoutKeys() {
        float w = getWidth();
        if (w <= 0) return;

        float btn = 48 * dp;
        keySettings.rect.set(padX, 0, padX + btn, stripH);
        keyClips.rect.set(padX + btn, 0, padX + 2 * btn, stripH);
        keyHide.rect.set(w - padX - btn, 0, w - padX, stripH);
        float midL = padX + 2 * btn + 4 * dp, midR = w - padX - btn - 4 * dp;
        keyClip.rect.set(midL + 4 * dp, 7 * dp, midR - 4 * dp, stripH - 7 * dp);
        int n = suggestions.size();
        if (n > 0) {
            float slot = (midR - midL) / n;
            int i = 0;
            for (Key k : strip) {
                if (k.type != T_SUGG) continue;
                k.rect.set(midL + i * slot, 0, midL + (i + 1) * slot, stripH);
                i++;
            }
        }

        float unitW = (w - 2 * padX) / units;
        for (int r = 0; r < rows.size(); r++) {
            List<Key> row = rows.get(r);
            float total = 0;
            for (Key k : row) total += k.weight;
            float x = padX + (units - total) * unitW / 2f;
            float top = stripH + r * rowH + gapY / 2f;
            float bottom = top + rowH - gapY;
            for (Key k : row) {
                float kw = k.weight * unitW;
                k.rect.set(x + gapX / 2f, top, x + kw - gapX / 2f, bottom);
                x += kw;
            }
        }
    }

    // ---------------------------------------------------------------- анимация

    private void startAnim(Key k, boolean down, long now) {
        k.from = k.p;
        k.to = down ? 1f : 0f;
        k.start = now;
        k.dur = down ? 80 : 360;
        k.interp = down ? downInterp : upInterp;
        k.anim = true;
    }

    private void press(Key k) {
        k.releaseAt = 0;
        startAnim(k, true, SystemClock.uptimeMillis());
        tick();
    }

    private void release(Key k) {
        long now = SystemClock.uptimeMillis();
        if (k.anim && k.to == 1f) {
            // быстрый тап: даём букве допрыгнуть до верха, потом отпускаем
            k.releaseAt = k.start + k.dur + 35;
        } else {
            startAnim(k, false, now);
        }
        tick();
    }

    private boolean step(Key k, long now) {
        if (k.releaseAt > 0 && now >= k.releaseAt) {
            k.releaseAt = 0;
            k.p = k.to;
            startAnim(k, false, now);
        }
        if (!k.anim) return k.releaseAt > 0;
        float t = (now - k.start) / (float) k.dur;
        if (t >= 1f) {
            k.p = k.to;
            k.anim = false;
            return k.releaseAt > 0;
        }
        k.p = k.from + (k.to - k.from) * k.interp.getInterpolation(t);
        return true;
    }

    private void tick() {
        postInvalidateOnAnimation();
    }

    private static float clamp01(float v) {
        return v < 0 ? 0 : (v > 1 ? 1 : v);
    }

    // ---------------------------------------------------------------- отрисовка

    @Override
    protected void onDraw(Canvas c) {
        long now = SystemClock.uptimeMillis();
        boolean animating = false;

        fill.setColor(blurred ? COLOR_BG_BLUR : COLOR_BG);
        c.drawRect(0, 0, getWidth(), getHeight(), fill);

        boolean firstSugg = true;
        fill.setColor(0x26FFFFFF);
        for (Key k : strip) {
            if (k.type != T_SUGG) continue;
            if (!firstSugg) c.drawRect(k.rect.left - 0.5f * dp, 13 * dp, k.rect.left + 0.5f * dp, stripH - 13 * dp, fill);
            firstSugg = false;
        }
        for (Key k : strip) {
            animating |= step(k, now);
            if (k.type == T_CLIP && clipText == null) continue;
            drawKey(c, k);
        }
        if (langAnimT(now) < 1f) animating = true;
        if (!rowsHidden) {
            for (List<Key> row : rows) {
                for (Key k : row) {
                    animating |= step(k, now);
                    drawKey(c, k);
                }
            }
            if (popupPtr != null) drawPopup(c);
        }

        if (animating) tick();
    }

    private int keyColor(Key k) {
        switch (k.type) {
            case T_CHAR:
            case T_SPACE:
                return COLOR_KEY;
            case T_ENTER:
                return COLOR_ENTER;
            case T_SETTINGS:
            case T_CLIP:
            case T_HIDE:
            case T_SUGG:
                return 0;
            case T_CLIPS:
                return clipsOpen ? COLOR_KEY : 0;
            case T_SHIFT:
                return shift == 2 ? COLOR_KEY_ACTIVE : COLOR_KEY_SPECIAL;
            default:
                return COLOR_KEY_SPECIAL;
        }
    }

    private String display(String s) {
        if (mode == MODE_LETTERS && shift > 0) {
            return s.toUpperCase(russian ? new Locale("ru") : Locale.US);
        }
        return s;
    }

    private void drawKey(Canvas c, Key k) {
        float p = k.p;
        RectF r = k.rect;
        float cx = r.centerX(), cy = r.centerY();

        int color = keyColor(k);
        if (color != 0) {
            float bgA = clamp01(1f - p);
            fill.setColor(color);
            fill.setAlpha((int) (Color.alpha(color) * bgA));
            c.drawRoundRect(r, radius, radius, fill);
        }

        // маленькая подсказка сверху (цифры/символы) — остаётся на месте и чуть гаснет
        if (k.type == T_CHAR && k.alts != null && mode == MODE_LETTERS && k.label.length() == 1
                && Character.isLetter(k.label.charAt(0))) {
            text.setTextSize(9.5f * sp);
            text.setColor(COLOR_HINT);
            text.setAlpha((int) (Color.alpha(COLOR_HINT) * clamp01(1f - 0.7f * p)));
            c.drawText(k.alts[0], cx, r.top + 11 * dp, text);
        }

        // маленький смайлик на запятой — подсказка, что там эмодзи
        if (k.type == T_CHAR && ",".equals(k.label)) {
            float hx = cx, hy = r.top + 10 * dp, hr = 3.6f * dp;
            int a = (int) (0x99 * clamp01(1f - 0.7f * p));
            float sw = stroke.getStrokeWidth();
            stroke.setStrokeWidth(1.1f * dp);
            stroke.setColor(COLOR_HINT);
            stroke.setAlpha(a);
            c.drawCircle(hx, hy, hr, stroke);
            tmp.set(hx - 2f * dp, hy - 1.6f * dp, hx + 2f * dp, hy + 2.2f * dp);
            c.drawArc(tmp, 20, 140, false, stroke);
            stroke.setStrokeWidth(sw);
            stroke.setColor(COLOR_LABEL);
        }

        c.save();
        c.translate(0, -liftPx * p);
        float s = 1f + 0.14f * p;
        c.scale(s, s, cx, cy);
        drawContent(c, k, cx, cy);
        c.restore();
    }

    private void drawCentered(Canvas c, String s, float x, float y) {
        Paint.FontMetrics fm = text.getFontMetrics();
        c.drawText(s, x, y - (fm.ascent + fm.descent) / 2f, text);
    }

    private void drawContent(Canvas c, Key k, float cx, float cy) {
        float u = dp;
        switch (k.type) {
            case T_CHAR: {
                text.setColor(COLOR_LABEL);
                text.setTextSize((mode == MODE_LETTERS ? 22f : 21f) * sp);
                drawCentered(c, display(k.label), cx, cy + 1.5f * u);
                break;
            }
            case T_SYM:
            case T_SYM2:
            case T_LETTERS: {
                text.setColor(COLOR_LABEL);
                text.setTextSize(15f * sp);
                drawCentered(c, k.label, cx, cy);
                break;
            }
            case T_SPACE: {
                text.setTextSize(13.5f * sp);
                float t = langAnimT(SystemClock.uptimeMillis());
                if (t < 1f) {
                    // старое название уезжает в сторону свайпа, новое въезжает с другой стороны
                    float e = 1f - (1f - t) * (1f - t) * (1f - t);
                    float shiftW = k.rect.width() * 0.55f;
                    c.save();
                    c.clipRect(k.rect);
                    text.setColor(0xA6FFFFFF);
                    text.setAlpha((int) (0xA6 * (1f - e)));
                    drawCentered(c, langLabel(!russian), cx + langAnimDir * shiftW * e, cy);
                    text.setColor(0xA6FFFFFF);
                    text.setAlpha((int) (0xA6 * e));
                    drawCentered(c, langLabel(russian), cx - langAnimDir * shiftW * (1f - e), cy);
                    c.restore();
                } else {
                    text.setColor(0xA6FFFFFF);
                    drawCentered(c, langLabel(russian), cx, cy);
                }
                break;
            }
            case T_CLIPS: {
                // мини-список: точки и строки
                stroke.setColor(clipsOpen ? COLOR_LABEL : 0xB3FFFFFF);
                fill.setColor(clipsOpen ? COLOR_LABEL : 0xB3FFFFFF);
                for (int i = -1; i <= 1; i++) {
                    float y = cy + i * 5.5f * u;
                    c.drawCircle(cx - 7 * u, y, 1.3f * u, fill);
                    c.drawLine(cx - 3 * u, y, cx + 8 * u, y, stroke);
                }
                stroke.setColor(COLOR_LABEL);
                break;
            }
            case T_SUGG: {
                text.setColor(COLOR_LABEL);
                text.setTextSize(16f * sp);
                text.setFakeBoldText(k.primary);
                CharSequence t = TextUtils.ellipsize(k.label, text, k.rect.width() - 10 * u, TextUtils.TruncateAt.END);
                drawCentered(c, t.toString(), cx, cy);
                text.setFakeBoldText(false);
                break;
            }
            case T_SHIFT: {
                path.reset();
                path.moveTo(cx, cy - 9 * u);
                path.lineTo(cx + 9 * u, cy + 1 * u);
                path.lineTo(cx + 4.5f * u, cy + 1 * u);
                path.lineTo(cx + 4.5f * u, cy + 8 * u);
                path.lineTo(cx - 4.5f * u, cy + 8 * u);
                path.lineTo(cx - 4.5f * u, cy + 1 * u);
                path.lineTo(cx - 9 * u, cy + 1 * u);
                path.close();
                if (shift > 0) {
                    fill.setColor(COLOR_LABEL);
                    c.drawPath(path, fill);
                } else {
                    c.drawPath(path, stroke);
                }
                if (shift == 2) c.drawLine(cx - 4.5f * u, cy + 11.5f * u, cx + 4.5f * u, cy + 11.5f * u, stroke);
                break;
            }
            case T_DEL: {
                path.reset();
                path.moveTo(cx - 11 * u, cy);
                path.lineTo(cx - 5 * u, cy - 8 * u);
                path.lineTo(cx + 11 * u, cy - 8 * u);
                path.lineTo(cx + 11 * u, cy + 8 * u);
                path.lineTo(cx - 5 * u, cy + 8 * u);
                path.close();
                c.drawPath(path, stroke);
                c.drawLine(cx - 1 * u, cy - 4 * u, cx + 7 * u, cy + 4 * u, stroke);
                c.drawLine(cx + 7 * u, cy - 4 * u, cx - 1 * u, cy + 4 * u, stroke);
                break;
            }
            case T_ENTER: {
                stroke.setColor(0xFFFFFFFF);
                path.reset();
                path.moveTo(cx + 8 * u, cy - 7 * u);
                path.lineTo(cx + 8 * u, cy + 2 * u);
                path.lineTo(cx - 8 * u, cy + 2 * u);
                path.moveTo(cx - 4 * u, cy - 2 * u);
                path.lineTo(cx - 8 * u, cy + 2 * u);
                path.lineTo(cx - 4 * u, cy + 6 * u);
                c.drawPath(path, stroke);
                stroke.setColor(COLOR_LABEL);
                break;
            }
            case T_LANG: {
                c.drawCircle(cx, cy, 9 * u, stroke);
                tmp.set(cx - 4 * u, cy - 9 * u, cx + 4 * u, cy + 9 * u);
                c.drawOval(tmp, stroke);
                c.drawLine(cx - 9 * u, cy, cx + 9 * u, cy, stroke);
                break;
            }
            case T_SETTINGS: {
                stroke.setColor(0xB3FFFFFF);
                c.drawCircle(cx, cy, 3.2f * u, stroke);
                c.drawCircle(cx, cy, 7 * u, stroke);
                for (int i = 0; i < 8; i++) {
                    double a = Math.PI / 4 * i;
                    float dx = (float) Math.cos(a), dy = (float) Math.sin(a);
                    c.drawLine(cx + dx * 7 * u, cy + dy * 7 * u, cx + dx * 9.5f * u, cy + dy * 9.5f * u, stroke);
                }
                stroke.setColor(COLOR_LABEL);
                break;
            }
            case T_HIDE: {
                stroke.setColor(0xB3FFFFFF);
                path.reset();
                path.moveTo(cx - 8 * u, cy - 3 * u);
                path.lineTo(cx, cy + 5 * u);
                path.lineTo(cx + 8 * u, cy - 3 * u);
                c.drawPath(path, stroke);
                stroke.setColor(COLOR_LABEL);
                break;
            }
            case T_CLIP: {
                if (clipText == null) break;
                RectF r = k.rect;
                fill.setColor(0x24FFFFFF);
                c.drawRoundRect(r, r.height() / 2f, r.height() / 2f, fill);
                text.setColor(0xDDFFFFFF);
                text.setTextSize(13.5f * sp);
                CharSequence t = TextUtils.ellipsize("📋  " + clipText, text,
                        r.width() - 24 * u, TextUtils.TruncateAt.END);
                drawCentered(c, t.toString(), cx, cy);
                break;
            }
        }
    }

    private static String langLabel(boolean ru) {
        return ru ? "‹  Русский  ›" : "‹  English  ›";
    }

    private float langAnimT(long now) {
        if (langAnimStart == 0) return 1f;
        return clamp01((now - langAnimStart) / 280f);
    }

    private void drawPopup(Canvas c) {
        Ptr p = popupPtr;
        Key k = p.key;
        float r = 10 * dp;
        tmp.set(popupRect);
        tmp.offset(0, 2 * dp);
        fill.setColor(0x66000000);
        c.drawRoundRect(tmp, r, r, fill);
        fill.setColor(COLOR_POPUP);
        c.drawRoundRect(popupRect, r, r, fill);

        text.setTextSize(22 * sp);
        for (int i = 0; i < k.alts.length; i++) {
            float left = popupRect.left + 4 * dp + i * popupCell;
            tmp.set(left + 2 * dp, popupRect.top + 4 * dp, left + popupCell - 2 * dp, popupRect.bottom - 4 * dp);
            if (i == p.sel) {
                fill.setColor(COLOR_ENTER);
                c.drawRoundRect(tmp, 7 * dp, 7 * dp, fill);
            }
            text.setColor(0xFFFFFFFF);
            drawCentered(c, display(k.alts[i]), tmp.centerX(), tmp.centerY());
        }
    }

    // ---------------------------------------------------------------- касания

    private Key keyAt(float x, float y) {
        if (y < stripH || rowsHidden) {
            for (Key k : strip) {
                if (k.type == T_CLIP && clipText == null) continue;
                tmp.set(k.rect);
                tmp.inset(0, -7 * dp);
                if (tmp.contains(x, y)) return k;
            }
            return null;
        }
        Key best = null;
        float bd = Float.MAX_VALUE;
        for (List<Key> row : rows) {
            for (Key k : row) {
                float dx = Math.max(0, Math.max(k.rect.left - x, x - k.rect.right));
                float dy = Math.max(0, Math.max(k.rect.top - y, y - k.rect.bottom));
                float d = dx * dx + dy * dy;
                if (d < bd) {
                    bd = d;
                    best = k;
                }
            }
        }
        return best;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN: {
                int i = e.getActionIndex();
                onDown(e.getPointerId(i), e.getX(i), e.getY(i));
                break;
            }
            case MotionEvent.ACTION_MOVE: {
                for (int i = 0; i < e.getPointerCount(); i++) {
                    onMove(e.getPointerId(i), e.getX(i), e.getY(i));
                }
                break;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP: {
                int i = e.getActionIndex();
                onUp(e.getPointerId(i), e.getX(i), true);
                break;
            }
            case MotionEvent.ACTION_CANCEL:
                cancelAllPointers();
                break;
        }
        return true;
    }

    private void cancelAllPointers() {
        for (int i = ptrs.size() - 1; i >= 0; i--) {
            onUp(ptrs.keyAt(i), 0, false);
        }
        ptrs.clear();
        popupPtr = null;
    }

    private void scheduleLong(final Ptr p) {
        Key k = p.key;
        if (k.type == T_CHAR && ",".equals(k.label)) {
            // долгое нажатие на запятую — эмодзи
            p.longPress = () -> {
                p.longPress = null;
                p.cancelled = true;
                feedback(T_CHAR);
                if (listener != null) listener.onEmoji();
            };
            handler.postDelayed(p.longPress, 380);
        } else if (k.type == T_CHAR && k.alts != null) {
            p.longPress = () -> showPopup(p);
            handler.postDelayed(p.longPress, 380);
        } else if (k.type == T_SPACE) {
            // долгое нажатие на пробел — режим перемещения курсора
            p.longPress = () -> {
                p.longPress = null;
                p.cursorMode = true;
                p.lastX = p.curX;
                feedback(T_SPACE);
            };
            handler.postDelayed(p.longPress, 350);
        } else if (k.type == T_SETTINGS) {
            p.longPress = () -> {
                p.longPress = null;
                p.cancelled = true;
                if (listener != null) listener.onImePicker();
            };
            handler.postDelayed(p.longPress, 500);
        }
    }

    private void cancelLong(Ptr p) {
        if (p.longPress != null) {
            handler.removeCallbacks(p.longPress);
            p.longPress = null;
        }
    }

    private void onDown(int id, float x, float y) {
        Key k = keyAt(x, y);
        if (k == null || listener == null) return;
        Ptr p = new Ptr();
        p.key = k;
        p.downX = x;
        p.downY = y;
        p.lastX = x;
        p.curX = x;
        ptrs.put(id, p);

        press(k);
        feedback(k.type);

        if (k.type == T_DEL) {
            listener.onDelete();
            delPtr = p;
            handler.removeCallbacks(delRepeat);
            handler.postDelayed(delRepeat, 420);
        } else if (k.type == T_SHIFT) {
            onShiftTap();
        } else {
            scheduleLong(p);
        }
    }

    private void onMove(int id, float x, float y) {
        Ptr p = ptrs.get(id);
        if (p == null) return;
        p.curX = x;

        if (p.popup) {
            int s = popupIndex(x);
            if (s != p.sel) {
                p.sel = s;
                invalidate();
            }
            return;
        }

        Key k = p.key;
        if (k.type == T_SPACE) {
            if (!p.cursorMode) {
                // свайп по пробелу влево/вправо — смена языка
                if (!p.langSwitched && Math.abs(x - p.downX) > 36 * dp) {
                    p.langSwitched = true;
                    cancelLong(p);
                    switchLanguage(p, x > p.downX ? 1 : -1);
                }
                return;
            }
            float step = 11 * dp;
            float dx = x - p.lastX;
            while (Math.abs(dx) >= step) {
                int dir = dx > 0 ? 1 : -1;
                if (listener != null) listener.onCursor(dir);
                p.lastX += dir * step;
                dx = x - p.lastX;
            }
            return;
        }

        if (k.type != T_CHAR) return;
        Key n = keyAt(x, y);
        if (n != null && n != k && n.type == T_CHAR) {
            cancelLong(p);
            release(k);
            p.key = n;
            press(n);
            scheduleLong(p);
        }
    }

    private void onUp(int id, float x, boolean commit) {
        Ptr p = ptrs.get(id);
        if (p == null) return;
        ptrs.remove(id);
        cancelLong(p);
        Key k = p.key;
        release(k);

        if (p == delPtr) {
            delPtr = null;
            handler.removeCallbacks(delRepeat);
        }

        if (p.popup) {
            popupPtr = null;
            if (commit) commitChar(k.alts[p.sel]);
            invalidate();
            return;
        }
        if (!commit || p.cancelled || listener == null) return;

        switch (k.type) {
            case T_CHAR:
                commitChar(k.label);
                break;
            case T_SPACE:
                if (!p.cursorMode && !p.langSwitched) listener.onSpace();
                break;
            case T_SUGG:
                listener.onSuggestion(k.label);
                break;
            case T_CLIPS:
                listener.onClipsToggle();
                break;
            case T_ENTER:
                listener.onEnter();
                break;
            case T_SYM:
                mode = MODE_SYM;
                build();
                break;
            case T_SYM2:
                mode = MODE_SYM2;
                build();
                break;
            case T_LETTERS:
                mode = MODE_LETTERS;
                build();
                break;
            case T_SETTINGS:
                listener.onSettings();
                break;
            case T_HIDE:
                listener.onHide();
                break;
            case T_CLIP:
                if (clipText != null) listener.onPasteClip();
                break;
        }
    }

    private void switchLanguage(Ptr p, int dir) {
        russian = !russian;
        langAnimDir = dir;
        langAnimStart = SystemClock.uptimeMillis();
        if (listener != null) listener.onLanguageChanged(russian);
        feedback(T_SPACE);
        Key old = p.key;
        build();
        // переносим «нажатость» на новый пробел, чтобы анимация не дёрнулась
        for (Key k : rows.get(rows.size() - 1)) {
            if (k.type == T_SPACE) {
                k.p = old.p;
                p.key = k;
                break;
            }
        }
        tick();
    }

    private void commitChar(String s) {
        if (listener == null) return;
        listener.onText(display(s));
        if (mode == MODE_LETTERS && shift == 1) {
            shift = 0;
            invalidate();
        }
    }

    private void onShiftTap() {
        long now = SystemClock.uptimeMillis();
        if (shift == 0) shift = 1;
        else if (shift == 1) shift = (now - lastShiftTap < 350) ? 2 : 0;
        else shift = 0;
        lastShiftTap = now;
        invalidate();
    }

    private void showPopup(Ptr p) {
        p.longPress = null;
        Key k = p.key;
        if (popupPtr != null || k.alts == null || indexOfPtr(p) == Integer.MIN_VALUE) return;
        p.popup = true;
        p.sel = 0;
        popupPtr = p;

        int n = k.alts.length;
        popupCell = Math.max(k.rect.width() + 6 * dp, 38 * dp);
        float w = popupCell * n + 8 * dp;
        float h = k.rect.height() + 8 * dp;
        float left = k.rect.centerX() - popupCell / 2f - 4 * dp;
        left = Math.max(padX, Math.min(left, getWidth() - padX - w));
        float bottom = k.rect.top - 4 * dp;
        float top = bottom - h;
        if (top < 2 * dp) {
            top = 2 * dp;
            bottom = top + h;
        }
        popupRect.set(left, top, left + w, bottom);
        feedback(T_CHAR);
        invalidate();
    }

    private int indexOfPtr(Ptr p) {
        for (int i = 0; i < ptrs.size(); i++) {
            if (ptrs.valueAt(i) == p) return ptrs.keyAt(i);
        }
        return Integer.MIN_VALUE;
    }

    private int popupIndex(float x) {
        Key k = popupPtr.key;
        int i = (int) Math.floor((x - popupRect.left - 4 * dp) / popupCell);
        return Math.max(0, Math.min(k.alts.length - 1, i));
    }

    // ---------------------------------------------------------------- отклик

    private void feedback(int type) {
        if (vibrate) {
            if (Build.VERSION.SDK_INT >= 29 && vibrator != null && vibrator.hasVibrator()) {
                try {
                    vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK));
                } catch (Exception ignored) {
                }
            } else {
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            }
        }
        if (sound && audio != null) {
            int fx;
            if (type == T_DEL) fx = AudioManager.FX_KEYPRESS_DELETE;
            else if (type == T_SPACE) fx = AudioManager.FX_KEYPRESS_SPACEBAR;
            else if (type == T_ENTER) fx = AudioManager.FX_KEYPRESS_RETURN;
            else fx = AudioManager.FX_KEYPRESS_STANDARD;
            audio.playSoundEffect(fx, -1f);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        handler.removeCallbacksAndMessages(null);
        delPtr = null;
        popupPtr = null;
        ptrs.clear();
    }
}
