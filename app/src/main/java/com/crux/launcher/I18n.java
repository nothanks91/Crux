package com.crux.launcher;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Internationalization for Crux (English base + 15 translated languages).
 * Source strings in Java are written in English and translated on display via assets/i18n/LANG.txt.
 *
 * File format: one entry per line, "english<TAB>translation". "\n" represents a line break.
 * "{}" defines a wildcard pattern: "Saved: {}<TAB>Guardado: {}". Captured parts are recursively translated.
 */
public class I18n {
    static final String[] CODES = {"en", "es", "ar", "ur", "id", "hi", "ru", "zh", "fr", "de", "it", "pt", "ms", "tr", "hu", "pl", "ja"};
    static final String[] NAMES = {
        "English", "Español", "العربية", "اردو", "Bahasa Indonesia", "हिन्दी",
        "Русский", "中文", "Français", "Deutsch", "Italiano", "Português", "Melayu", "Türkçe", "Magyar", "Polski", "日本語"
    };

    static String lang = "en";
    static Locale loc = Locale.US;
    /** Digit locale: Latin digits (0-9) are kept for Arabic/Urdu gauges and clocks. */
    static Locale num = loc;
    private static final HashMap<String, String> map = new HashMap<String, String>();
    private static final List<Pat> pats = new ArrayList<Pat>();
    private static final HashMap<String, String> cache = new HashMap<String, String>();
    /** Solo en StradaOS Prueba: anota en el logcat (StradaI18n) cada texto que quedó sin traducir. */
    private static boolean audit;
    private static final java.util.HashSet<String> missed = new java.util.HashSet<String>();
    private static final java.util.regex.Pattern WORD = java.util.regex.Pattern.compile("[a-záéíóúñ]{3,}");

    private static class Pat {
        Pattern re;
        String out;
        int lit;
    }

    /** Saved language preference ("auto", "en", "es", "ar", etc.). */
    static String pref(SharedPreferences p) {
        String v = p.getString("lang", null);
        if (v == null) {
            v = "auto";
            p.edit().putString("lang", v).apply();
        }
        return v;
    }

    static String system() {
        String l = Locale.getDefault().getLanguage();
        for (String c : CODES) if (c.equals(l)) return l;
        return "en";
    }

    static void init(Context c, SharedPreferences p) {
        String v = pref(p);
        set(c, "auto".equals(v) ? system() : v);
    }

    static synchronized void set(Context c, String code) {
        if (code == null) code = "en";
        lang = code;
        audit = c != null && c.getPackageName().endsWith(".debug");
        missed.clear();
        loc = "es".equals(code) ? new Locale("es", "CO")
            : "pt".equals(code) ? new Locale("pt", "BR")
            : "it".equals(code) ? Locale.ITALY
            : "de".equals(code) ? Locale.GERMANY
            : "fr".equals(code) ? Locale.FRANCE
            : "ms".equals(code) ? new Locale("ms", "MY")
            : "id".equals(code) ? new Locale("in", "ID")
            : "ar".equals(code) ? new Locale("ar")
            : "ur".equals(code) ? new Locale("ur", "PK")
            : "hi".equals(code) ? new Locale("hi", "IN")
            : "ru".equals(code) ? new Locale("ru", "RU")
            : "zh".equals(code) ? Locale.SIMPLIFIED_CHINESE
            : "tr".equals(code) ? new Locale("tr", "TR")
            : "hu".equals(code) ? new Locale("hu", "HU")
            : "pl".equals(code) ? new Locale("pl", "PL")
            : "ja".equals(code) ? Locale.JAPAN
            : Locale.US;
        num = ("ar".equals(code) || "ur".equals(code)) ? Locale.US : loc;
        map.clear();
        pats.clear();
        cache.clear();
        if ("en".equals(code)) return;
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(c.getAssets().open("i18n/" + code + ".txt"), "UTF-8"));
            String line;
            while ((line = r.readLine()) != null) {
                if (line.length() == 0 || line.startsWith("#")) continue;
                int tab = line.indexOf('\t');
                if (tab <= 0) continue;
                String k = line.substring(0, tab).replace("\\n", "\n");
                String t = line.substring(tab + 1).replace("\\n", "\n");
                if (k.contains("{}") && k.contains("{1}")) map.put(k, t);
                else if (k.contains("{}")) addPattern(k, t);
                else map.put(k, t);
            }
            r.close();
        } catch (Throwable e) {
            Guard.log("Failed to load language " + code + ": " + e);
        }
        java.util.Collections.sort(pats, new java.util.Comparator<Pat>() {
            public int compare(Pat a, Pat b) { return b.lit - a.lit; }
        });
    }

    private static void addPattern(String k, String t) {
        StringBuilder re = new StringBuilder("^");
        String[] parts = k.split("\\{\\}", -1);
        int lit = 0;
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) re.append("(.+?)");
            re.append(Pattern.quote(parts[i]));
            lit += parts[i].length();
        }
        re.append("$");
        Pat p = new Pat();
        p.re = Pattern.compile(re.toString(), Pattern.DOTALL);
        p.out = t;
        p.lit = lit;
        pats.add(p);
    }

    static String t(CharSequence cs) {
        if (cs == null) return null;
        String s = cs.toString();
        if ("en".equals(lang) || s.length() == 0) return s;
        return tr(s, 0);
    }

    /** Whether an exact or pattern translation exists in the current language (always true for English). */
    static synchronized boolean has(String s) {
        if ("en".equals(lang) || s != null && map.containsKey(s)) return true;
        return s != null && !tr(s, 0).equals(s);
    }

    /** Multi-line text (diagnostics): translates each line separately. */
    static String lines(String s) {
        if (s == null || "en".equals(lang)) return s;
        String[] ls = s.split("\n", -1);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < ls.length; i++) {
            if (i > 0) b.append('\n');
            String l = ls[i];
            boolean timed = l.length() > 9 && l.charAt(2) == ':' && l.charAt(5) == ':' && l.charAt(8) == ' ' && Character.isDigit(l.charAt(0));
            b.append(l.length() == 0 ? "" : timed ? l.substring(0, 9) + t(l.substring(9)) : t(l));
        }
        return b.toString();
    }

    static String f(String en, Object... args) {
        return String.format(num, t(en), args);
    }

    private static synchronized String tr(String s, int depth) {
        String hit = map.get(s);
        if (hit != null) return hit;
        if (depth > 3 || s.length() > 600) return s;
        String c = cache.get(s);
        if (c != null) return c;
        String out = s;
        String trim = s.trim();
        if (trim.length() != s.length() && trim.length() > 0) {
            String in = tr(trim, depth + 1);
            if (!in.equals(trim)) out = s.replace(trim, in);
        }
        if (out == s) {
            for (Pat p : pats) {
                Matcher m = p.re.matcher(s);
                if (!m.matches()) continue;
                String r = p.out;
                int seq = 0;
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < r.length(); i++) {
                    char ch = r.charAt(i);
                    if (ch == '{' && i + 1 < r.length()) {
                        int close = r.indexOf('}', i);
                        if (close > i) {
                            String inner = r.substring(i + 1, close);
                            int g = -1;
                            if (inner.length() == 0) g = ++seq;
                            else try { g = Integer.parseInt(inner); } catch (NumberFormatException ignored) { }
                            if (g >= 1 && g <= m.groupCount()) {
                                sb.append(tr(m.group(g), depth + 1));
                                i = close;
                                continue;
                            }
                        }
                    }
                    sb.append(ch);
                }
                out = sb.toString();
                break;
            }
        }
        if (audit && out.equals(s) && missed.size() < 3000 && WORD.matcher(s).find() && missed.add(s))
            android.util.Log.w("StradaI18n", lang + "\t" + s.replace("\n", "\\n"));
        if (cache.size() > 3000) cache.clear();
        cache.put(s, out);
        return out;
    }

    static String integer(long v) {
        return java.text.NumberFormat.getIntegerInstance(num).format(v);
    }

    static java.text.DateFormat latin(java.text.DateFormat df) {
        if (num != loc) {
            java.text.NumberFormat nf = java.text.NumberFormat.getIntegerInstance(num);
            nf.setGroupingUsed(false);
            df.setNumberFormat(nf);
        }
        return df;
    }

    static java.text.SimpleDateFormat sdf(String pattern) {
        return (java.text.SimpleDateFormat) latin(new java.text.SimpleDateFormat(pattern, loc));
    }

    static String datePattern() {
        if ("en".equals(lang)) return "EEEE, MMMM d";
        if ("zh".equals(lang)) return "M月d日 EEEE";
        if ("it".equals(lang) || "fr".equals(lang) || "hi".equals(lang)) return "EEEE d MMMM";
        if ("de".equals(lang)) return "EEEE, d. MMMM";
        if ("ms".equals(lang) || "id".equals(lang) || "tr".equals(lang) || "ru".equals(lang) || "ur".equals(lang)) return "EEEE, d MMMM";
        if ("ar".equals(lang)) return "EEEE، d MMMM";
        if ("zh".equals(lang)) return "EEEE, M月d日";
        if ("hu".equals(lang)) return "MMMM d., EEEE";
        if ("pl".equals(lang) || "ru".equals(lang)) return "EEEE, d MMMM";
        if ("ja".equals(lang)) return "M月d日 EEEE";
        return "EEEE, d 'de' MMMM";
    }
}
