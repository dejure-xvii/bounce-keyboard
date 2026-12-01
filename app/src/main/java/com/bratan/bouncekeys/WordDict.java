package com.bratan.bouncekeys;

import android.content.Context;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Map;

/** Частотный словарь (слова отсортированы по алфавиту) + поиск подсказок по началу слова. */
final class WordDict {

    /** Сколько «очков» даёт каждое использование слова пользователем. */
    static final long USER_BOOST = 50000;

    private String[] words = new String[0];
    private int[] freqs = new int[0];
    private volatile boolean ready;

    void load(Context ctx, String asset) {
        ArrayList<String> w = new ArrayList<>(50000);
        int[] f = new int[1024];
        int n = 0;
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(ctx.getAssets().open(asset), StandardCharsets.UTF_8), 1 << 16)) {
            String line;
            while ((line = br.readLine()) != null) {
                int t = line.indexOf('\t');
                if (t <= 0) continue;
                if (n == f.length) f = Arrays.copyOf(f, n * 2);
                w.add(line.substring(0, t));
                f[n++] = Integer.parseInt(line.substring(t + 1).trim());
            }
        } catch (Exception ignored) {
        }
        words = w.toArray(new String[0]);
        freqs = Arrays.copyOf(f, n);
        ready = true;
    }

    boolean contains(String word) {
        return ready && Arrays.binarySearch(words, word) >= 0;
    }

    /** Лучшие кандидаты по убыванию очков. */
    static final class Top {
        final String[] w;
        final long[] s;
        int count;

        Top(int n) {
            w = new String[n];
            s = new long[n];
        }

        void add(String word, long score) {
            for (int i = 0; i < count; i++) {
                if (w[i].equals(word)) {
                    if (score <= s[i]) return;
                    for (int k = i; k < count - 1; k++) {
                        w[k] = w[k + 1];
                        s[k] = s[k + 1];
                    }
                    count--;
                    break;
                }
            }
            int pos = count;
            while (pos > 0 && s[pos - 1] < score) pos--;
            if (pos >= w.length) return;
            int last = Math.min(count, w.length - 1);
            for (int k = last; k > pos; k--) {
                w[k] = w[k - 1];
                s[k] = s[k - 1];
            }
            w[pos] = word;
            s[pos] = score;
            if (count < w.length) count++;
        }
    }

    private static long boost(Map<String, Integer> user, String w) {
        Integer c = user.get(w);
        return c == null ? 0 : c * USER_BOOST;
    }

    void suggest(String prefix, Top top, Map<String, Integer> user) {
        if (!ready || prefix.isEmpty()) return;
        String[] ws = words;
        int[] fs = freqs;
        int i = Arrays.binarySearch(ws, prefix);
        if (i < 0) i = -i - 1;
        for (; i < ws.length && ws[i].startsWith(prefix); i++) {
            top.add(ws[i], fs[i] + boost(user, ws[i]));
        }
        // если точных совпадений мало — исправляем опечатку (1 ошибка)
        if (top.count < top.w.length && prefix.length() >= 3) fuzzy(prefix, top, user);
    }

    private void fuzzy(String prefix, Top top, Map<String, Integer> user) {
        String[] ws = words;
        int[] fs = freqs;
        char c0 = prefix.charAt(0);
        int i = Arrays.binarySearch(ws, String.valueOf(c0));
        if (i < 0) i = -i - 1;
        int len = prefix.length();
        for (; i < ws.length && ws[i].charAt(0) == c0; i++) {
            String w = ws[i];
            if (w.length() < len - 1) continue;
            if (prefixDistance(prefix, w) <= 1) {
                top.add(w, (fs[i] + boost(user, w)) / 8);
            }
        }
    }

    /** Минимальное расстояние Левенштейна между a и каким-либо началом слова w. */
    static int prefixDistance(String a, String w) {
        int la = a.length();
        int m = Math.min(w.length(), la + 1);
        int[] prev = new int[m + 1];
        int[] cur = new int[m + 1];
        for (int j = 0; j <= m; j++) prev[j] = j;
        for (int i = 1; i <= la; i++) {
            cur[0] = i;
            int rowMin = i;
            char ca = a.charAt(i - 1);
            for (int j = 1; j <= m; j++) {
                int cost = ca == w.charAt(j - 1) ? 0 : 1;
                int v = Math.min(Math.min(prev[j] + 1, cur[j - 1] + 1), prev[j - 1] + cost);
                cur[j] = v;
                if (v < rowMin) rowMin = v;
            }
            if (rowMin > 1) return 2;
            int[] t = prev;
            prev = cur;
            cur = t;
        }
        int best = Integer.MAX_VALUE;
        for (int j = Math.max(0, la - 1); j <= m; j++) best = Math.min(best, prev[j]);
        return best;
    }
}
