package com.bratan.bouncekeys;

import android.app.Dialog;
import android.content.ClipData;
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

public class BounceIME extends InputMethodService implements KeyboardView.Listener {

    static final String PREFS = "bounce";

    private KeyboardView kv;

    SharedPreferences prefs() {
        return getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    @Override
    public View onCreateInputView() {
        kv = new KeyboardView(this);
        kv.setListener(this);
        kv.setRussian(prefs().getBoolean("lang_ru", true));
        applyPrefs();
        return kv;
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
        kv.setClip(readClip());
        updateShift();
        applyBlur();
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
        updateShift();
    }

    private void updateShift() {
        if (kv == null) return;
        InputConnection ic = getCurrentInputConnection();
        EditorInfo ei = getCurrentInputEditorInfo();
        boolean caps = false;
        if (ic != null && ei != null
                && (ei.inputType & InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_TEXT) {
            caps = ic.getCursorCapsMode(ei.inputType) != 0;
        }
        kv.setAutoShift(caps);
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
        if (ic != null) ic.commitText(text, 1);
    }

    @Override
    public void onSpace() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        // двойной пробел → точка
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
    }

    @Override
    public void onDelete() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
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
