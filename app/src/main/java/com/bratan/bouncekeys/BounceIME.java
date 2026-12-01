package com.bratan.bouncekeys;

import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipDescription;
import android.os.PersistableBundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class BounceIME extends InputMethodService implements KeyboardView.Listener, ClipPanel.Listener {

    static final String PREFS = "bounce";

    private KeyboardView kv;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refresh = this::refreshState;
    private ClipPanel clipPanel;
    private EmojiPanel emojiPanel;
    // последнее автоисправление — чтобы Backspace мог его отменить
    private String acOriginal, acFixed, acSuffix;
    private ClipHistory clips;
    private ClipboardManager clipboard;
    private final ClipboardManager.OnPrimaryClipChangedListener clipListener = this::captureClip;

    private final WordDict dictRu = new WordDict();
    private final WordDict dictEn = new WordDict();
    private final HashMap<String, Integer> userWords = new HashMap<>();
    private int userDirty;
    private int selStart = -1, selEnd = -1;

    @Override
    public void onCreate() {
        super.onCreate();
        loadUserWords();
        clips = new ClipHistory(this);
        clipboard = getSystemService(ClipboardManager.class);
        if (clipboard != null) clipboard.addPrimaryClipChangedListener(clipListener);
        new Thread(() -> {
            dictRu.load(this, "ru.txt");
            dictEn.load(this, "en.txt");
        }, "dict-loader").start();
    }

    @Override
    public void onDestroy() {
        saveUserWords();
        if (clipboard != null) clipboard.removePrimaryClipChangedListener(clipListener);
        super.onDestroy();
    }

    SharedPreferences prefs() {
        return getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    @Override
    public View onCreateInputView() {
        kv = new KeyboardView(this);
        kv.setListener(this);
        kv.setRussian(prefs().getBoolean("lang_ru", true));
        applyPrefs();

        clipPanel = new ClipPanel(this);
        clipPanel.setHistory(clips);
        clipPanel.setListener(this);
        clipPanel.setVisibility(View.GONE);

        KeyboardRoot root = new KeyboardRoot(this, kv);
        root.addPanel(clipPanel);

        emojiPanel = new EmojiPanel(this);
        emojiPanel.setListener(new EmojiPanel.Listener() {
            @Override
            public void onEmojiPick(String emoji) {
                acOriginal = null;
                InputConnection ic = getCurrentInputConnection();
                if (ic != null) ic.commitText(emoji, 1);
            }

            @Override
            public void onEmojiDelete() {
                onDelete();
            }

            @Override
            public void onEmojiClose() {
                showPanel(0);
            }
        });
        emojiPanel.setVisibility(View.GONE);
        root.addPanel(emojiPanel);
        return root;
    }

    private void applyPrefs() {
        if (kv == null) return;
        SharedPreferences sp = prefs();
        kv.applyPrefs(sp.getBoolean("vibrate", true), sp.getBoolean("sound", false), sp.getInt("bounce", 60));
    }

    @Override
    public boolean onEvaluateFullscreenMode() {
        return false;
    }

    @Override
    public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        if (kv == null) return;
        applyPrefs();
        int cls = info.inputType & InputType.TYPE_MASK_CLASS;
        kv.startInput(cls == InputType.TYPE_CLASS_NUMBER
                || cls == InputType.TYPE_CLASS_PHONE
                || cls == InputType.TYPE_CLASS_DATETIME);
        captureClip();
        selStart = info.initialSelStart;
        selEnd = info.initialSelEnd;
        scheduleRefresh();
        applyBlur();
    }

    @Override
    public void onFinishInputView(boolean finishingInput) {
        super.onFinishInputView(finishingInput);
        if (kv != null) kv.setSuggestions(null);
        showPanel(0);
        acOriginal = null;
        if (userDirty > 0) saveUserWords();
    }

    @Override
    public void onWindowShown() {
        super.onWindowShown();
        applyBlur();
    }

    @Override
    public void onUpdateSelection(int oldSelStart, int oldSelEnd, int newSelStart, int newSelEnd,
                                  int candidatesStart, int candidatesEnd) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd);
        selStart = newSelStart;
        selEnd = newSelEnd;
        scheduleRefresh();
    }

    /** Обновление регистра и подсказок — не чаще одного раза за кадр. */
    private void scheduleRefresh() {
        handler.removeCallbacks(refresh);
        handler.post(refresh);
    }

    /** Один запрос текста у приложения на всё: и для заглавной буквы, и для подсказок. */
    private void refreshState() {
        if (kv == null) return;
        InputConnection ic = getCurrentInputConnection();
        EditorInfo ei = getCurrentInputEditorInfo();
        if (ic == null || ei == null) {
            kv.setAutoShift(false);
            kv.setSuggestions(null);
            return;
        }
        boolean text = (ei.inputType & InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_TEXT;
        boolean wantCaps = text && prefs().getBoolean("autocaps", true);
        int capModes = ei.inputType & (InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                | InputType.TYPE_TEXT_FLAG_CAP_WORDS | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        boolean wantSugg = suggestField(ei) && selStart == selEnd;
        if (!(wantCaps && capModes != 0) && !wantSugg) {
            kv.setAutoShift(false);
            kv.setSuggestions(null);
            return;
        }
        CharSequence before = ic.getTextBeforeCursor(64, 0);
        if (before == null) before = "";
        kv.setAutoShift(wantCaps && capModes != 0
                && TextUtils.getCapsMode(before, before.length(), capModes) != 0);
        updateSuggestions(wantSugg ? wordFrom(before) : "");
    }

    // ---------------------------------------------------------------- подсказки слов

    private boolean suggestField(EditorInfo ei) {
        if (ei == null || !prefs().getBoolean("suggest", true)) return false;
        int t = ei.inputType;
        if ((t & InputType.TYPE_MASK_CLASS) != InputType.TYPE_CLASS_TEXT) return false;
        int v = t & InputType.TYPE_MASK_VARIATION;
        return v != InputType.TYPE_TEXT_VARIATION_PASSWORD
                && v != InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                && v != InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                && v != InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                && v != InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
                && v != InputType.TYPE_TEXT_VARIATION_URI;
    }

    private static boolean wordChar(char c) {
        return Character.isLetter(c) || c == '-' || c == '\'';
    }

    /** Слово, которое сейчас набирается (буквы прямо перед курсором). */
    private String currentWord(InputConnection ic) {
        return wordFrom(ic.getTextBeforeCursor(48, 0));
    }

    private static String wordFrom(CharSequence b) {
        if (b == null) return "";
        int i = b.length();
        while (i > 0 && wordChar(b.charAt(i - 1))) i--;
        while (i < b.length() && !Character.isLetter(b.charAt(i))) i++; // без дефиса/апострофа в начале
        return b.subSequence(i, b.length()).toString();
    }

    private static boolean isCyrillic(char c) {
        return Character.UnicodeBlock.of(c) == Character.UnicodeBlock.CYRILLIC;
    }

    private static String matchCase(String sugg, String typed) {
        if (typed.length() > 1 && typed.equals(typed.toUpperCase(Locale.ROOT))
                && !typed.equals(typed.toLowerCase(Locale.ROOT))) {
            return sugg.toUpperCase(Locale.ROOT);
        }
        if (Character.isUpperCase(typed.charAt(0))) {
            return Character.toUpperCase(sugg.charAt(0)) + sugg.substring(1);
        }
        return sugg;
    }

    private void updateSuggestions(String typed) {
        if (typed.isEmpty()) {
            kv.setSuggestions(null);
            return;
        }
        String lw = typed.toLowerCase(Locale.ROOT);
        boolean cyr = isCyrillic(lw.charAt(0));
        WordDict d = cyr ? dictRu : dictEn;
        WordDict.Top top = new WordDict.Top(3);
        d.suggest(cyr ? lw.replace('ё', 'е') : lw, top, userWords);
        if (cyr && lw.indexOf('ё') >= 0) d.suggest(lw, top, userWords);
        for (Map.Entry<String, Integer> e : userWords.entrySet()) {
            String w = e.getKey();
            if (w.startsWith(lw) && !d.contains(w) && e.getValue() >= 2) {
                top.add(w, e.getValue() * WordDict.USER_BOOST);
            }
        }
        List<String> out = new ArrayList<>();
        for (int i = 0; i < top.count; i++) out.add(matchCase(top.w[i], typed));
        kv.setSuggestions(out);
    }

    /** Т9: исправленное слово или null, если исправлять не нужно. */
    private String autocorrect(String typed) {
        if (!prefs().getBoolean("autocorrect", true) || typed.length() < 3) return null;
        for (int i = 0; i < typed.length(); i++) {
            char ch = typed.charAt(i);
            if (!Character.isLetter(ch)) return null;
            if (i > 0 && Character.isUpperCase(ch)) return null; // аббревиатуры не трогаем
        }
        String lw = typed.toLowerCase(Locale.ROOT);
        boolean cyr = isCyrillic(lw.charAt(0));
        WordDict d = cyr ? dictRu : dictEn;
        String key = cyr ? lw.replace('ё', 'е') : lw;
        if (d.contains(lw) || d.contains(key)) return null;
        Integer known = userWords.get(lw);
        if (known != null && known >= 2) return null;
        String fix = d.bestCorrection(key, userWords);
        return fix == null ? null : matchCase(fix, typed);
    }

    /** Перед пробелом/знаком: исправляем опечатку и запоминаем слово. */
    private void finishWord(InputConnection ic) {
        acOriginal = null;
        if (!suggestField(getCurrentInputEditorInfo())) return;
        String w = currentWord(ic);
        if (w.isEmpty()) return;
        String fix = autocorrect(w);
        if (fix != null && !fix.equals(w)) {
            ic.deleteSurroundingText(w.length(), 0);
            ic.commitText(fix, 1);
            acOriginal = w;
            acFixed = fix;
            learn(fix);
        } else {
            learn(w);
        }
    }

    private void learn(String word) {
        if (word == null || word.length() < 2) return;
        String lw = word.toLowerCase(Locale.ROOT);
        if (!userWords.containsKey(lw) && userWords.size() > 5000) return;
        Integer c = userWords.get(lw);
        userWords.put(lw, c == null ? 1 : c + 1);
        if (++userDirty >= 10) saveUserWords();
    }

    private File userFile() {
        return new File(getFilesDir(), "user_words.txt");
    }

    private void loadUserWords() {
        File f = userFile();
        if (!f.exists()) return;
        try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                int t = line.indexOf('\t');
                if (t > 0) userWords.put(line.substring(0, t), Integer.parseInt(line.substring(t + 1).trim()));
            }
        } catch (Exception ignored) {
        }
    }

    private void saveUserWords() {
        userDirty = 0;
        try (Writer w = new OutputStreamWriter(new FileOutputStream(userFile()), StandardCharsets.UTF_8)) {
            for (Map.Entry<String, Integer> e : userWords.entrySet()) {
                w.write(e.getKey() + "\t" + e.getValue() + "\n");
            }
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onSuggestion(String word) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        acOriginal = null;
        String typed = currentWord(ic);
        ic.beginBatchEdit();
        if (!typed.isEmpty()) ic.deleteSurroundingText(typed.length(), 0);
        ic.commitText(word + " ", 1);
        ic.endBatchEdit();
        learn(word);
    }

    /** Размытие фона под клавиатурой (Android 12+, если устройство поддерживает). */
    private void applyBlur() {
        if (kv == null) return;
        boolean on = false;
        if (Build.VERSION.SDK_INT >= 31) {
            Dialog d = getWindow();
            Window w = d != null ? d.getWindow() : null;
            WindowManager wm = getSystemService(WindowManager.class);
            if (w != null) {
                try {
                    on = prefs().getBoolean("blur", true) && wm != null && wm.isCrossWindowBlurEnabled();
                    if (on) w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                    w.setBackgroundBlurRadius(on ? (int) (30 * getResources().getDisplayMetrics().density) : 0);
                } catch (Throwable t) {
                    on = false;
                }
            }
        }
        kv.setBlurred(on);
    }

    // ---------------------------------------------------------------- «Скопированное»

    private void captureClip() {
        if (clips == null || clipboard == null) return;
        try {
            ClipData cd = clipboard.getPrimaryClip();
            if (cd == null || cd.getItemCount() == 0) return;
            ClipDescription desc = cd.getDescription();
            if (desc != null) {
                PersistableBundle ex = desc.getExtras();
                // пароли из менеджеров паролей не сохраняем
                if (ex != null && ex.getBoolean("android.content.extra.IS_SENSITIVE", false)) return;
            }
            CharSequence t = cd.getItemAt(0).coerceToText(this);
            if (t != null && clips.add(t.toString()) && clipPanel != null
                    && clipPanel.getVisibility() == View.VISIBLE) {
                clipPanel.refresh();
            }
        } catch (Exception ignored) {
        }
    }

    /** 0 — клавиатура, 1 — «Скопированное», 2 — эмодзи. */
    private void showPanel(int panel) {
        if (clipPanel == null || emojiPanel == null || kv == null) return;
        if (panel == 1) {
            captureClip();
            clipPanel.refresh();
        }
        if (panel == 2 && emojiPanel.getVisibility() != View.VISIBLE) emojiPanel.rebuild();
        clipPanel.setVisibility(panel == 1 ? View.VISIBLE : View.GONE);
        emojiPanel.setVisibility(panel == 2 ? View.VISIBLE : View.GONE);
        kv.setClipsOpen(panel == 1);
        kv.setRowsHidden(panel != 0);
    }

    @Override
    public void onClipsToggle() {
        showPanel(clipPanel != null && clipPanel.getVisibility() == View.VISIBLE ? 0 : 1);
    }

    @Override
    public void onEmoji() {
        showPanel(2);
    }

    @Override
    public void onClipPick(String text) {
        InputConnection ic = getCurrentInputConnection();
        if (ic != null) ic.commitText(text, 1);
        if (kv != null) kv.postDelayed(() -> showPanel(0), 200);
    }

    private String readClip() {
        try {
            ClipboardManager cm = getSystemService(ClipboardManager.class);
            if (cm == null) return null;
            ClipData cd = cm.getPrimaryClip();
            if (cd != null && cd.getItemCount() > 0) {
                CharSequence t = cd.getItemAt(0).coerceToText(this);
                if (t != null && t.length() > 0) return t.toString();
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    // ---------------------------------------------------------------- Listener

    @Override
    public void onText(String text) {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        if (text.length() == 1 && ".,!?;:)".indexOf(text.charAt(0)) >= 0) {
            ic.beginBatchEdit();
            finishWord(ic);
            String fixedOrig = acOriginal;
            ic.commitText(text, 1);
            ic.endBatchEdit();
            acOriginal = fixedOrig;
            acSuffix = text;
            return;
        }
        acOriginal = null;
        ic.commitText(text, 1);
    }

    @Override
    public void onSpace() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        // двойной пробел → точка
        ic.beginBatchEdit();
        finishWord(ic);
        String fixedOrig = acOriginal;
        ic.endBatchEdit();
        CharSequence before = ic.getTextBeforeCursor(2, 0);
        if (before != null && before.length() == 2 && before.charAt(1) == ' '
                && Character.isLetterOrDigit(before.charAt(0))) {
            ic.beginBatchEdit();
            ic.deleteSurroundingText(1, 0);
            ic.commitText(". ", 1);
            ic.endBatchEdit();
        } else {
            ic.commitText(" ", 1);
        }
        acOriginal = fixedOrig;
        acSuffix = " ";
    }

    @Override
    public void onDelete() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        // Backspace сразу после автоисправления — возвращаем как было написано
        if (acOriginal != null && acFixed != null && acSuffix != null) {
            String done = acFixed + acSuffix;
            CharSequence b = ic.getTextBeforeCursor(done.length(), 0);
            String orig = acOriginal;
            acOriginal = null;
            if (b != null && b.toString().equals(done)) {
                ic.beginBatchEdit();
                ic.deleteSurroundingText(done.length(), 0);
                ic.commitText(orig, 1);
                ic.endBatchEdit();
                // запоминаем слово, чтобы больше его не исправлять
                learn(orig);
                learn(orig);
                return;
            }
        }
        CharSequence sel = ic.getSelectedText(0);
        if (sel != null && sel.length() > 0) {
            ic.commitText("", 1);
        } else {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL);
        }
    }

    @Override
    public void onEnter() {
        InputConnection ic = getCurrentInputConnection();
        EditorInfo ei = getCurrentInputEditorInfo();
        if (ic == null || ei == null) return;
        acOriginal = null;
        int action = ei.imeOptions & EditorInfo.IME_MASK_ACTION;
        boolean noAction = (ei.imeOptions & EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0;
        if (!noAction && action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
            ic.performEditorAction(action);
        } else if ((ei.inputType & InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0) {
            ic.commitText("\n", 1);
        } else {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER);
        }
    }

    @Override
    public void onCursor(int dir) {
        acOriginal = null;
        sendDownUpKeyEvents(dir < 0 ? KeyEvent.KEYCODE_DPAD_LEFT : KeyEvent.KEYCODE_DPAD_RIGHT);
    }

    @Override
    public void onLanguageChanged(boolean russian) {
        prefs().edit().putBoolean("lang_ru", russian).apply();
    }

    @Override
    public void onImePicker() {
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        if (imm != null) imm.showInputMethodPicker();
    }

    @Override
    public void onSettings() {
        Intent i = new Intent(this, SettingsActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
    }

    @Override
    public void onHide() {
        requestHideSelf(0);
    }

    @Override
    public void onPasteClip() {
        String clip = readClip();
        InputConnection ic = getCurrentInputConnection();
        if (clip != null && ic != null) ic.commitText(clip, 1);
    }
}
