package com.bratan.bouncekeys;

import android.content.Context;

import org.json.JSONArray;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** История скопированного (новые сверху), хранится в файле приложения. */
final class ClipHistory {

    private static final int MAX_ITEMS = 50;
    private static final int MAX_LEN = 5000;

    private final File file;
    final List<String> items = new ArrayList<>();

    ClipHistory(Context ctx) {
        file = new File(ctx.getFilesDir(), "clip_history.json");
        load();
    }

    /** true — если запись новая или поднялась наверх. */
    boolean add(String text) {
        if (text == null) return false;
        if (text.length() > MAX_LEN) text = text.substring(0, MAX_LEN);
        if (text.trim().isEmpty()) return false;
        if (!items.isEmpty() && items.get(0).equals(text)) return false;
        items.remove(text);
        items.add(0, text);
        while (items.size() > MAX_ITEMS) items.remove(items.size() - 1);
        save();
        return true;
    }

    void remove(String text) {
        if (items.remove(text)) save();
    }

    void clear() {
        items.clear();
        save();
    }

    private void load() {
        if (!file.exists()) return;
        try (InputStream in = new FileInputStream(file)) {
            byte[] b = new byte[(int) file.length()];
            int off = 0, n;
            while (off < b.length && (n = in.read(b, off, b.length - off)) > 0) off += n;
            JSONArray a = new JSONArray(new String(b, 0, off, StandardCharsets.UTF_8));
            for (int i = 0; i < a.length(); i++) items.add(a.getString(i));
        } catch (Exception ignored) {
        }
    }

    private void save() {
        try (OutputStream os = new FileOutputStream(file)) {
            JSONArray a = new JSONArray();
            for (String s : items) a.put(s);
            os.write(a.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
    }
}
