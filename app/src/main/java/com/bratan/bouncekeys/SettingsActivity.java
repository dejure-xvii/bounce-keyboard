package com.bratan.bouncekeys;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

public class SettingsActivity extends Activity {

    private TextView status;
    private TextView updStatus;
    private Button updBtn;
    private Updater updater;
    private SharedPreferences sp;
    private float dp;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        dp = getResources().getDisplayMetrics().density;
        sp = getSharedPreferences(BounceIME.PREFS, MODE_PRIVATE);

        ScrollView sv = new ScrollView(this);
        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * dp);
        ll.setPadding(pad, pad, pad, pad);
        sv.addView(ll);

        TextView title = new TextView(this);
        title.setText("Bounce Keyboard");
        title.setTextSize(28);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        ll.addView(title);

        TextView sub = new TextView(this);
        sub.setText("Клавиатура с прыгающими буквами");
        sub.setTextSize(15);
        sub.setAlpha(0.7f);
        ll.addView(sub);

        status = new TextView(this);
        status.setTextSize(15);
        status.setPadding(0, (int) (16 * dp), 0, (int) (8 * dp));
        ll.addView(status);

        // ---- обновления
        addHeader(ll, "Обновление");
        TextView ver = new TextView(this);
        ver.setText("Версия " + Updater.localVersionName(this));
        ver.setTextSize(14);
        ver.setAlpha(0.7f);
        ll.addView(ver);
        updStatus = new TextView(this);
        updStatus.setTextSize(15);
        updStatus.setPadding(0, (int) (6 * dp), 0, (int) (6 * dp));
        ll.addView(updStatus);
        updBtn = new Button(this);
        updBtn.setText("Обновить");
        ll.addView(updBtn);
        updater = new Updater(this, new Updater.Ui() {
            @Override
            public void status(String text) {
                updStatus.setText(text);
            }

            @Override
            public void done(boolean available) {
                updBtn.setText(available ? "Скачать и установить" : "Обновить");
            }
        });
        updBtn.setOnClickListener(v -> updater.update());
        updater.check();

        addHeader(ll, "Подключение");
        Button enable = new Button(this);
        enable.setText("1. Включить клавиатуру");
        enable.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)));
        ll.addView(enable);

        Button pick = new Button(this);
        pick.setText("2. Выбрать Bounce Keyboard");
        pick.setOnClickListener(v -> {
            InputMethodManager imm = getSystemService(InputMethodManager.class);
            if (imm != null) imm.showInputMethodPicker();
        });
        ll.addView(pick);

        addHeader(ll, "Настройки");
        addSwitch(ll, "Подсказки слов сверху", "suggest", true);
        addSwitch(ll, "Автоисправление (Т9)", "autocorrect", true);
        addSwitch(ll, "Заглавная буква в начале предложения", "autocaps", true);
        addSwitch(ll, "Вибрация при нажатии", "vibrate", true);
        addSwitch(ll, "Звук клавиш", "sound", false);
        addSwitch(ll, "Размытие фона (Android 12+)", "blur", true);

        TextView bl = new TextView(this);
        bl.setText("Высота прыжка буквы");
        bl.setTextSize(16);
        bl.setPadding(0, (int) (14 * dp), 0, (int) (4 * dp));
        ll.addView(bl);

        SeekBar bounce = new SeekBar(this);
        bounce.setMax(100);
        bounce.setProgress(sp.getInt("bounce", 60));
        bounce.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int progress, boolean fromUser) {
                if (fromUser) sp.edit().putInt("bounce", progress).apply();
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar s) {
            }
        });
        ll.addView(bounce);

        addHeader(ll, "Проверка");
        EditText test = new EditText(this);
        test.setHint("Попробуй напечатать тут…");
        test.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        test.setMinLines(3);
        test.setGravity(Gravity.TOP | Gravity.START);
        ll.addView(test);

        TextView tips = new TextView(this);
        tips.setText("Подсказки:\n"
                + "• Долгое нажатие на букву — цифры и символы (ё на «е», ъ на «ь»)\n"
                + "• Двойное нажатие на ⇧ — Caps Lock\n"
                + "• Свайп по пробелу влево/вправо — смена языка RU/EN\n"
                + "• Долгое нажатие на пробел и вести палец — двигать курсор\n"
                + "• Двойной пробел — точка\n"
                + "• Сверху — подсказки слов (запоминает твои слова)\n"
                + "• Значок списка рядом с шестерёнкой — всё скопированное\n"
                + "• Долгое нажатие на запятую — эмодзи\n"
                + "• Т9 исправляет опечатку при пробеле; Backspace сразу после — вернуть как было\n"
                + "• Долгое нажатие на шестерёнку — выбор другой клавиатуры");
        tips.setTextSize(14);
        tips.setAlpha(0.75f);
        tips.setPadding(0, (int) (16 * dp), 0, 0);
        ll.addView(tips);

        setContentView(sv);
    }

    private void addHeader(LinearLayout ll, String s) {
        TextView h = new TextView(this);
        h.setText(s);
        h.setTextSize(18);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        h.setPadding(0, (int) (24 * dp), 0, (int) (6 * dp));
        ll.addView(h);
    }

    private void addSwitch(LinearLayout ll, String label, String key, boolean def) {
        Switch sw = new Switch(this);
        sw.setText(label);
        sw.setTextSize(16);
        sw.setChecked(sp.getBoolean(key, def));
        sw.setPadding(0, (int) (10 * dp), 0, (int) (10 * dp));
        sw.setOnCheckedChangeListener((b, checked) -> sp.edit().putBoolean(key, checked).apply());
        ll.addView(sw);
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateStatus();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) updateStatus();
    }

    private void updateStatus() {
        boolean enabled = false;
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        if (imm != null) {
            for (InputMethodInfo i : imm.getEnabledInputMethodList()) {
                if (i.getPackageName().equals(getPackageName())) {
                    enabled = true;
                    break;
                }
            }
        }
        String cur = Settings.Secure.getString(getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
        boolean selected = cur != null && cur.startsWith(getPackageName() + "/");
        status.setText((enabled ? "✅ Клавиатура включена" : "❌ Клавиатура не включена") + "\n"
                + (selected ? "✅ Выбрана по умолчанию" : "❌ Не выбрана по умолчанию"));
    }
}
