package com.crux.launcher;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Crux flagship modular themes (v3.7.0):
 *  - Horizon Glass (horizon): Full-bleed live map with floating frosted-glass cards (default)
 *  - Apex Cockpit  (apex):    3-column obsidian driver cockpit (ADAS | Map+OBD | Music+Quick)
 *  - Bento Grid    (bento):   Scandinavian 2x2 rounded tile grid with left vertical dock rail
 *
 * Every slot on every theme is long-press editable to swap between ADAS, Map, OBD, Digital Cluster,
 * Music, Faith Companion, Weather & Clock, Quick Actions, or Vehicle Card.
 */
final class CruxThemes {
    private CruxThemes() { }

    static final String HORIZON = "horizon";
    static final String APEX = "apex";
    static final String BENTO = "bento";

    static boolean isCrux(String id) {
        return HORIZON.equals(id) || APEX.equals(id) || BENTO.equals(id);
    }

    static final String[] MODULE_KEYS = {"adas", "map", "obd", "cluster", "music", "faith", "weather", "quick", "car"};
    static final String[] MODULE_NAMES = {
        "ADAS Vision (Camera / 3D Road)",
        "Live Navigation Map",
        "OBD-II Live Telemetry",
        "Digital Speed & OBD Cluster",
        "Now Playing Music",
        "Faith Companion",
        "Weather & Clock",
        "Quick Launch Tiles",
        "Vehicle Card"
    };

    static String moduleName(String key) {
        if ("none".equals(key)) return "None (Expand top widget)";
        for (int i = 0; i < MODULE_KEYS.length; i++) if (MODULE_KEYS[i].equals(key)) return MODULE_NAMES[i];
        return MODULE_NAMES[0];
    }

    static String[] defaultSlots(String themeId) {
        if (APEX.equals(themeId)) return new String[]{"adas", "map", "obd", "music", "quick"};
        if (BENTO.equals(themeId)) return new String[]{"map", "adas", "obd", "music"};
        return new String[]{"adas", "cluster", "music"}; // HORIZON (map is full-bleed background)
    }

    static String[] slotLabels(String themeId) {
        if (APEX.equals(themeId)) return new String[]{"Left column", "Center top", "Center bottom", "Right top", "Right bottom"};
        if (BENTO.equals(themeId)) return new String[]{"Top-left tile", "Top-right tile", "Bottom-left tile", "Bottom-right tile"};
        return new String[]{"Left top card", "Left bottom card", "Bottom-right card"};
    }

    static String getSlot(SharedPreferences prefs, String themeId, int idx) {
        String[] defs = defaultSlots(themeId);
        String def = idx >= 0 && idx < defs.length ? defs[idx] : "obd";
        return prefs.getString("crux_slot_" + themeId + "_" + idx, def);
    }

    static void setSlot(SharedPreferences prefs, String themeId, int idx, String mod) {
        prefs.edit().putString("crux_slot_" + themeId + "_" + idx, mod).apply();
    }

    static void resetSlots(SharedPreferences prefs, String themeId) {
        SharedPreferences.Editor e = prefs.edit();
        String[] defs = defaultSlots(themeId);
        for (int i = 0; i < defs.length; i++) e.remove("crux_slot_" + themeId + "_" + i);
        e.apply();
    }

    static int base(String id, boolean light) {
        if (light) return 0xFFEEF1F6;
        if (APEX.equals(id)) return 0xFF0B0E14;
        if (BENTO.equals(id)) return 0xFF101318;
        return 0xFF0D1117;
    }

    static void paintBg(Canvas c, int w, int h, String id, boolean light, int accent) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        int top = light ? 0xFFF4F6FA : APEX.equals(id) ? 0xFF0B0E14 : BENTO.equals(id) ? 0xFF101318 : 0xFF0D1117;
        int bot = light ? 0xFFE5E9F0 : APEX.equals(id) ? 0xFF111622 : BENTO.equals(id) ? 0xFF151A22 : 0xFF121822;
        p.setShader(new LinearGradient(0, 0, w, h, top, bot, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
    }

    /** Bridge back to Main so CruxThemes stays modular while reusing live Map, ADAS, Music, OBD & Faith. */
    interface Host {
        View createMapView(float w, float h);
        void setMapViewport(float l, float t, float r, float b, float H);
        View createAdasView(boolean seamless, boolean glass, int stageBg, boolean topSpeed);
        View createMusicView(boolean compact, float h);
        View createCarView();
        void openAdasFullscreen();
        void openObdPanel();
        void openFaithPanel();
        void openNav();
        void openDrawer();
        void openSettings();
        void onSlotChanged();
        Faith.Snapshot faithSnapshot();
        ImageView icon(String name, float dp);
        boolean useMph();
        float speedKmh();
        boolean speedOk();
        int speedLimitKmh();
        String clockText();
        String dateText();
        String weatherText();
        String weatherSummary();
        String cityText();
        String userName();
    }

    /** Live dashboard controller attached to Main.board for Horizon, Apex, and Bento. */
    static final class Dashboard implements Obd.Listener {
        private final Context ctx;
        private final SharedPreferences prefs;
        private final String themeId;
        private final float s;
        private final boolean light;
        private final Host host;

        private TextView topClockTv, topInfoTv, horizonGreetTv;
        private TextView clusterSpeedTv, clusterUnitTv, clusterLimitTv, clusterMetricsTv;
        private RpmBar clusterRpmBar;
        private final TextView[] obdValTvs = new TextView[4];
        private final TextView[] obdLblTvs = new TextView[4];
        private TextView weatherClockTv, weatherTempTv, weatherCityTv;
        private TextView faithTitleTv, faithCalTv, faithCountdownTv, faithSubTv;
        private LinearLayout faithRowsBox;
        private float faithCardW;

        Dashboard(Context ctx, SharedPreferences prefs, String themeId, float scale, boolean light, Host host) {
            this.ctx = ctx;
            this.prefs = prefs;
            this.themeId = themeId;
            this.s = scale;
            this.light = light;
            this.host = host;
        }

        void build(FrameLayout board, float W, float H) {
            Obd.loadEconUnit(ctx);
            if (APEX.equals(themeId)) buildApex(board, W, H);
            else if (BENTO.equals(themeId)) buildBento(board, W, H);
            else buildHorizon(board, W, H);
            refreshAll();
        }

        void start() { Obd.addListener(this); refreshAll(); }
        void stop() { Obd.removeListener(this); }

        @Override public void onObd() { refreshTelemetry(); }

        void refreshAll() {
            refreshClock();
            refreshSpeed();
            refreshTelemetry();
            refreshFaith();
        }

        void refreshClock() {
            String clk = host.clockText();
            String wx = host.weatherText();
            if (topClockTv != null) topClockTv.setText(clk);
            if (horizonGreetTv != null) {
                int hr = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
                String tod = I18n.t(hr >= 5 && hr < 12 ? "Good morning"
                        : hr >= 12 && hr < 17 ? "Good afternoon"
                        : hr >= 17 && hr < 21 ? "Good evening" : "Good night");
                String nm = host.userName();
                StringBuilder g = new StringBuilder();
                if (nm != null && nm.length() > 0) g.append(I18n.t("Hi")).append(" ").append(nm).append("  ·  ");
                g.append(tod);
                String ws = host.weatherSummary();
                if (ws != null && ws.length() > 0) g.append("  ·  ").append(ws);
                horizonGreetTv.setText(g.toString());
            }
            if (topInfoTv != null) {
                if (HORIZON.equals(themeId)) {
                    if (Obd.running() && Obd.status == Obd.LIVE) {
                        StringBuilder ob = new StringBuilder();
                        java.util.List<String> keys = ObdBar.chosen(prefs);
                        for (int k = 0; k < keys.size() && k < 2; k++) {
                            String kv = ObdBar.value(keys.get(k));
                            if ("—".equals(kv)) continue;
                            if (ob.length() > 0) ob.append(" · ");
                            ob.append(kv).append(' ').append(ObdBar.unitOf(keys.get(k)));
                        }
                        if (ob.length() == 0) {
                            if (Obd.COOLANT.has()) ob.append(Obd.COOLANT.full());
                            if (Obd.VOLT.has()) {
                                if (ob.length() > 0) ob.append(" · ");
                                ob.append(Obd.VOLT.full());
                            }
                        }
                        if (ob.length() == 0) ob.append("OBD");
                        topInfoTv.setText(ob.toString());
                        topInfoTv.setVisibility(View.VISIBLE);
                    } else {
                        topInfoTv.setVisibility(View.GONE);
                    }
                } else {
                    String info = wx != null && wx.length() > 0 ? wx : host.dateText();
                    if (Obd.running() && Obd.status == Obd.LIVE) info = info + "  ·  OBD";
                    topInfoTv.setText(info);
                    topInfoTv.setVisibility(View.VISIBLE);
                }
            }
            if (weatherClockTv != null) weatherClockTv.setText(clk);
            if (weatherTempTv != null) weatherTempTv.setText(wx != null && wx.length() > 0 ? wx : "--°");
            if (weatherCityTv != null) weatherCityTv.setText(host.cityText() + " · " + host.dateText());
        }

        void refreshSpeed() {
            boolean mph = host.useMph();
            boolean ok = host.speedOk();
            float kmh = host.speedKmh();
            float v = mph ? kmh * 0.621371f : kmh;
            if (clusterSpeedTv != null) clusterSpeedTv.setText(ok ? String.valueOf(Math.round(kmh < 2 ? 0 : v)) : "--");
            if (clusterUnitTv != null) clusterUnitTv.setText(mph ? "mph" : "km/h");
            if (clusterLimitTv != null) {
                int lim = host.speedLimitKmh();
                if (lim > 0) {
                    int lv = mph ? Math.max(5, (int) (Math.round((lim / 1.60934) / 5.0) * 5)) : lim;
                    clusterLimitTv.setText(String.valueOf(lv));
                    clusterLimitTv.setVisibility(View.VISIBLE);
                } else {
                    clusterLimitTv.setVisibility(View.GONE);
                }
            }
        }

        void refreshTelemetry() {
            if (clusterRpmBar != null) {
                float rpm = Obd.RPM.has() ? Obd.RPM.value : 0f;
                clusterRpmBar.setRpm(rpm);
            }
            if (clusterMetricsTv != null) {
                String c = Obd.COOLANT.has() ? Obd.COOLANT.full() : "--" + Obd.COOLANT.dunit();
                String v = Obd.VOLT.has() ? Obd.VOLT.full() : "--V";
                String e = Obd.CONSUMPTION.has() ? Obd.CONSUMPTION.full()
                    : Obd.BOOST.has() ? Obd.BOOST.full() : "-- " + Obd.CONSUMPTION.dunit();
                clusterMetricsTv.setText(c + "   ·   " + v + "   ·   " + e);
            }
            Obd.Sensor[] m4 = {Obd.COOLANT, Obd.VOLT, Obd.CONSUMPTION, Obd.BOOST};
            for (int i = 0; i < 4; i++) {
                if (obdValTvs[i] != null) {
                    Obd.Sensor sn = m4[i];
                    obdValTvs[i].setText(sn.full());
                    obdValTvs[i].setTextColor(sn.level == Obd.CRIT ? ObdDialogs.DANGER : sn.level == Obd.WARN ? ObdDialogs.AMBER : Main.TEXT);
                }
                if (obdLblTvs[i] != null) obdLblTvs[i].setText(I18n.t(m4[i].label));
            }
            refreshClock();
        }

        void refreshFaith() {
            if (faithTitleTv == null) return;
            String mode = Faith.mode(prefs);
            if (!Faith.isEnabled(prefs)) {
                faithTitleTv.setText(I18n.t("Faith Companion"));
                if (faithCalTv != null) faithCalTv.setText("");
                faithCountdownTv.setText(I18n.t("Tap to enable"));
                faithSubTv.setText(I18n.t("Islam, Christianity, Judaism, Hinduism, Sikhism"));
                faithSubTv.setVisibility(View.VISIBLE);
                if (faithRowsBox != null) faithRowsBox.setVisibility(View.GONE);
                return;
            }
            Faith.Snapshot sn = host.faithSnapshot();
            if (sn == null) {
                faithTitleTv.setText(Faith.modeDisplayName(mode));
                if (faithCalTv != null) faithCalTv.setText("");
                faithCountdownTv.setText(I18n.t("Waiting for location"));
                faithSubTv.setText(I18n.t("Tap to open schedule & compass"));
                faithSubTv.setVisibility(View.VISIBLE);
                if (faithRowsBox != null) faithRowsBox.setVisibility(View.GONE);
                return;
            }
            faithTitleTv.setText(sn.badge != null ? sn.badge : Faith.modeDisplayName(mode));
            if (faithCalTv != null) faithCalTv.setText(sn.calendarLine != null ? sn.calendarLine : "");
            String next = sn.nextTitle != null ? sn.nextTitle : Faith.modeDisplayName(mode);
            if (sn.countdown != null && sn.countdown.length() > 0) next = next + "  ·  " + sn.countdown;
            faithCountdownTv.setText(next);
            if (faithRowsBox != null && sn.rows != null && !sn.rows.isEmpty()) {
                faithSubTv.setVisibility(View.GONE);
                faithRowsBox.setVisibility(View.VISIBLE);
                faithRowsBox.removeAllViews();
                int max = Math.min(6, sn.rows.size());
                boolean singleRow = max <= 5 || faithCardW <= 0f || faithCardW >= 310f;
                if (singleRow) {
                    faithRowsBox.setOrientation(LinearLayout.HORIZONTAL);
                    float lblSp = max >= 6 ? 9.5f : 10.5f;
                    float tmSp = max >= 6 ? 11.5f : 12.5f;
                    for (int i = 0; i < max; i++) {
                        LinearLayout col = makeFaithCell(sn.rows.get(i), lblSp, tmSp, max >= 6 ? 2 : 4);
                        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, -2, 1);
                        if (i > 0) clp.leftMargin = px(max >= 6 ? 2 : 4);
                        faithRowsBox.addView(col, clp);
                    }
                } else {
                    faithRowsBox.setOrientation(LinearLayout.VERTICAL);
                    for (int rowIdx = 0; rowIdx < 2; rowIdx++) {
                        LinearLayout row = new LinearLayout(ctx);
                        for (int c = 0; c < 3; c++) {
                            int idx = rowIdx * 3 + c;
                            if (idx >= max) break;
                            LinearLayout col = makeFaithCell(sn.rows.get(idx), 9.5f, 11.5f, 3);
                            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, -2, 1);
                            if (c > 0) clp.leftMargin = px(4);
                            row.addView(col, clp);
                        }
                        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
                        if (rowIdx > 0) rlp.topMargin = px(4);
                        faithRowsBox.addView(row, rlp);
                    }
                }
            } else {
                faithSubTv.setVisibility(View.VISIBLE);
                faithSubTv.setText(sn.footerNote != null ? sn.footerNote : I18n.t("Tap to open schedule & compass"));
                if (faithRowsBox != null) faithRowsBox.setVisibility(View.GONE);
            }
        }

        private LinearLayout makeFaithCell(Faith.Row r, float lblSp, float tmSp, int padH) {
            LinearLayout col = new LinearLayout(ctx);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER);
            col.setPadding(px(padH), px(4), px(padH), px(4));
            if (r.active) col.setBackground(round(Main.RED_DARK, 10));
            TextView lb = tv(r.label, lblSp, r.active ? Main.RED : Main.MUTED, r.active);
            lb.setGravity(Gravity.CENTER);
            lb.setSingleLine(true);
            lb.setEllipsize(TextUtils.TruncateAt.END);
            TextView tm = tv(r.time, tmSp, r.active ? Main.RED : Main.TEXT, true);
            tm.setGravity(Gravity.CENTER);
            tm.setSingleLine(true);
            tm.setPadding(0, px(2), 0, 0);
            col.addView(lb, new LinearLayout.LayoutParams(-2, -2));
            col.addView(tm, new LinearLayout.LayoutParams(-2, -2));
            return col;
        }

        // ── CONCEPT C: HORIZON GLASS (Full-bleed Map + Floating Glass) ──
        private void buildHorizon(FrameLayout board, float W, float H) {
            View map = host.createMapView(W, H);
            if (map != null) place(board, map, 0, 0, W, H);

            float pad = 14;
            float leftW = Math.min(370, Math.max(290, W * 0.34f));
            float sideH = H - pad * 2;
            float dockH = 54;
            float musH = 96;
            float rightStackH = musH + 10 + dockH;
            String topMod = getSlot(prefs, themeId, 0);
            String botMod = getSlot(prefs, themeId, 1);

            LinearLayout sidebar = new LinearLayout(ctx);
            sidebar.setOrientation(LinearLayout.VERTICAL);
            boolean hasAdas = "adas".equals(topMod) || "adas".equals(botMod);
            sidebar.setBackground(hasAdas ? cardBgGlassAdas(20) : cardBg(true, 20));
            if (android.os.Build.VERSION.SDK_INT >= 21) sidebar.setClipToOutline(true);

            if ("none".equals(botMod)) {
                FrameLayout single = makeSlotShell(0, topMod, leftW, sideH, null, false);
                sidebar.addView(single, new LinearLayout.LayoutParams(-1, -1));
            } else {
                boolean compactBot = "faith".equals(botMod) || "obd".equals(botMod)
                        || "cluster".equals(botMod) || "weather".equals(botMod) || "music".equals(botMod);
                float botH = compactBot ? rightStackH : Math.min(245f, sideH * 0.44f);
                float topH = sideH - botH - 1f;

                FrameLayout topZone = makeSlotShell(0, topMod, leftW, topH, null, false);
                sidebar.addView(topZone, new LinearLayout.LayoutParams(-1, 0, 1f));

                View divider = new View(ctx);
                divider.setBackgroundColor(light ? 0x1A000000 : 0x24FFFFFF);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, Math.max(1, px(1)));
                dlp.leftMargin = px(14);
                dlp.rightMargin = px(14);
                sidebar.addView(divider, dlp);

                FrameLayout botZone = makeSlotShell(1, botMod, leftW, botH, null, false);
                sidebar.addView(botZone, new LinearLayout.LayoutParams(-1, px(botH)));
            }
            place(board, sidebar, pad, pad, leftW, sideH);

            float rightX = pad * 2 + leftW;
            float rightW = W - rightX - pad;

            LinearLayout topRow = new LinearLayout(ctx);
            topRow.setGravity(Gravity.CENTER_VERTICAL);

            FrameLayout greetWrap = new FrameLayout(ctx);
            LinearLayout greetPill = new LinearLayout(ctx);
            greetPill.setGravity(Gravity.CENTER);
            greetPill.setPadding(px(14), px(6), px(14), px(6));
            greetPill.setBackground(cardBg(true, 18));
            horizonGreetTv = tv("", 12.5f, Main.TEXT, true);
            horizonGreetTv.setSingleLine(true);
            horizonGreetTv.setEllipsize(TextUtils.TruncateAt.END);
            horizonGreetTv.setGravity(Gravity.CENTER);
            greetPill.addView(horizonGreetTv);
            greetPill.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { host.openSettings(); } });
            greetWrap.addView(greetPill, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
            topRow.addView(greetWrap, new LinearLayout.LayoutParams(0, -2, 1f));

            LinearLayout statusPill = new LinearLayout(ctx);
            statusPill.setGravity(Gravity.CENTER_VERTICAL);
            statusPill.setPadding(px(12), px(6), px(12), px(6));
            statusPill.setBackground(cardBg(true, 18));
            topClockTv = tv("", 14.5f, Main.TEXT, true);
            topInfoTv = tv("", 12f, Main.SOFT, false);
            topInfoTv.setPadding(px(8), 0, 0, 0);
            statusPill.addView(topClockTv);
            statusPill.addView(topInfoTv);
            statusPill.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { showLayoutEditor(); } });
            statusPill.setOnLongClickListener(new View.OnLongClickListener() { public boolean onLongClick(View v) { host.openObdPanel(); return true; } });
            LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(-2, -2);
            stLp.leftMargin = px(8);
            topRow.addView(statusPill, stLp);
            place(board, topRow, rightX, pad, rightW, 38);

            host.setMapViewport(rightX, pad + 42, W - pad, H - pad - dockH - 10 - musH - 8, H);
            placeSlot(board, 2, rightX, H - pad - dockH - 10 - musH, rightW, musH, true);
            buildFloatingDock(board, rightX, H - pad - dockH, rightW, dockH, true);
        }

        // ── CONCEPT A: APEX COCKPIT (3-column Obsidian Split) ──
        private void buildApex(FrameLayout board, float W, float H) {
            float pad = 12, topBarH = 38;
            buildTopBar(board, pad, 6, W - pad * 2, topBarH);
            float y0 = topBarH + 10;
            float bodyH = H - y0 - pad;
            float col1W = (W - pad * 4) * 0.32f;
            float col2W = (W - pad * 4) * 0.42f;
            float col3W = (W - pad * 4) - col1W - col2W;

            placeSlot(board, 0, pad, y0, col1W, bodyH, false);

            float c2TopH = (bodyH - pad) * 0.74f;
            float c2BotH = (bodyH - pad) - c2TopH;
            float x2 = pad * 2 + col1W;
            placeSlot(board, 1, x2, y0, col2W, c2TopH, false);
            placeSlot(board, 2, x2, y0 + c2TopH + pad, col2W, c2BotH, false);

            float c3TopH = (bodyH - pad) * 0.56f;
            float c3BotH = (bodyH - pad) - c3TopH;
            float x3 = x2 + col2W + pad;
            placeSlot(board, 3, x3, y0, col3W, c3TopH, false);
            placeSlot(board, 4, x3, y0 + c3TopH + pad, col3W, c3BotH, false);
        }

        // ── CONCEPT B: BENTO GRID (Left Vertical Rail + 2x2 Rounded Grid) ──
        private void buildBento(FrameLayout board, float W, float H) {
            float pad = 12, railW = 64;
            buildLeftRail(board, pad, pad, railW, H - pad * 2);

            float gx = pad * 2 + railW;
            float gw = W - gx - pad;
            float gh = H - pad * 2;
            float topH = (gh - pad) * 0.58f;
            float botH = (gh - pad) - topH;
            float leftW = (gw - pad) * 0.55f;
            float rightW = (gw - pad) - leftW;

            placeSlot(board, 0, gx, pad, leftW, topH, false);
            placeSlot(board, 1, gx + leftW + pad, pad, rightW, topH, false);
            placeSlot(board, 2, gx, pad * 2 + topH, leftW, botH, false);
            placeSlot(board, 3, gx + leftW + pad, pad * 2 + topH, rightW, botH, false);
        }

        private void buildTopBar(FrameLayout board, float x, float y, float w, float h) {
            LinearLayout bar = new LinearLayout(ctx);
            bar.setGravity(Gravity.CENTER_VERTICAL);
            bar.setPadding(px(12), 0, px(12), 0);
            topClockTv = tv("", 16, Main.TEXT, true);
            bar.addView(topClockTv);
            topInfoTv = tv("", 13, Main.SOFT, false);
            topInfoTv.setPadding(px(14), 0, 0, 0);
            bar.addView(topInfoTv, new LinearLayout.LayoutParams(0, -2, 1));
            TextView editBtn = tv("✎ " + I18n.t("Edit layout"), 12, Main.RED, true);
            editBtn.setPadding(px(10), px(4), px(10), px(4));
            editBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { showLayoutEditor(); } });
            bar.addView(editBtn);
            place(board, bar, x, y, w, h);
        }

        private void buildLeftRail(FrameLayout board, float x, float y, float w, float h) {
            M3Theme.Palette pal = M3Theme.fromSeed(Main.RED, light);
            LinearLayout rail = new LinearLayout(ctx);
            rail.setOrientation(LinearLayout.VERTICAL);
            rail.setGravity(Gravity.CENTER_HORIZONTAL);
            rail.setPadding(0, px(14), 0, px(12));
            rail.setBackground(M3Theme.cardDrawable(pal.surfaceLow, M3Theme.withAlpha(pal.outlineVariant, 0x45), px(24), Math.max(1, px(1))));
            topClockTv = tv("", 14, pal.onSurface, true);
            topClockTv.setGravity(Gravity.CENTER);
            rail.addView(topClockTv, new LinearLayout.LayoutParams(-1, -2));

            String[][] btns = {
                {"map", "nav"}, {"photo_camera", "adas"}, {"directions_car", "obd"},
                {"apps", "apps"}, {"tune", "settings"}
            };
            for (int i = 0; i < btns.length; i++) {
                final String[] b = btns[i];
                boolean active = i == 0;
                ImageView ic = host.icon(b[0], 22);
                ic.setColorFilter(active ? pal.onSecondaryContainer : pal.onSurfaceVariant);
                FrameLayout cell = new FrameLayout(ctx);
                FrameLayout pill = new FrameLayout(ctx);
                if (active) pill.setBackground(M3Theme.pillDrawable(pal.secondaryContainer, 0, 0));
                pill.addView(ic, new FrameLayout.LayoutParams(px(22), px(22), Gravity.CENTER));
                cell.addView(pill, new FrameLayout.LayoutParams(px(48), px(32), Gravity.CENTER));
                cell.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { runAction(b[1]); } });
                cell.setOnLongClickListener(new View.OnLongClickListener() { public boolean onLongClick(View v) { showLayoutEditor(); return true; } });
                rail.addView(cell, new LinearLayout.LayoutParams(-1, 0, 1));
            }
            place(board, rail, x, y, w, h);
        }

        private void buildFloatingDock(FrameLayout board, float x, float y, float w, float h, boolean glass) {
            M3Theme.Palette pal = M3Theme.fromSeed(Main.RED, light);
            LinearLayout dock = new LinearLayout(ctx);
            dock.setGravity(Gravity.CENTER_VERTICAL);
            if (glass) {
                dock.setBackground(cardBg(true, 28));
            } else {
                dock.setBackground(M3Theme.cardDrawable(pal.surfaceContainer, M3Theme.withAlpha(pal.outlineVariant, 0x45), px(28), Math.max(1, px(1))));
            }
            dock.setPadding(px(12), 0, px(12), 0);
            String[][] btns = {
                {"map", "nav"}, {"photo_camera", "adas"}, {"directions_car", "obd"},
                {"apps", "apps"}, {"tune", "settings"}
            };
            for (int i = 0; i < btns.length; i++) {
                final String[] b = btns[i];
                boolean active = i == 0;
                ImageView ic = host.icon(b[0], 21);
                ic.setColorFilter(active ? pal.onSecondaryContainer : pal.onSurfaceVariant);
                FrameLayout cell = new FrameLayout(ctx);
                FrameLayout pill = new FrameLayout(ctx);
                if (active) pill.setBackground(M3Theme.pillDrawable(pal.secondaryContainer, 0, 0));
                pill.addView(ic, new FrameLayout.LayoutParams(px(21), px(21), Gravity.CENTER));
                cell.addView(pill, new FrameLayout.LayoutParams(px(48), px(32), Gravity.CENTER));
                cell.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { runAction(b[1]); } });
                cell.setOnLongClickListener(new View.OnLongClickListener() { public boolean onLongClick(View v) { showLayoutEditor(); return true; } });
                dock.addView(cell, new LinearLayout.LayoutParams(0, -1, 1));
            }
            place(board, dock, x, y, w, h);
        }

        private void runAction(String act) {
            if ("adas".equals(act)) host.openAdasFullscreen();
            else if ("obd".equals(act)) host.openObdPanel();
            else if ("nav".equals(act)) host.openNav();
            else if ("apps".equals(act)) host.openDrawer();
            else if ("settings".equals(act)) host.openSettings();
        }

        private FrameLayout makeSlotShell(final int slotIdx, String mod, float w, float h, GradientDrawable bg, boolean clip) {
            FrameLayout wrap = new FrameLayout(ctx);
            wrap.setBackground(bg);
            if (android.os.Build.VERSION.SDK_INT >= 21 && clip && bg != null) wrap.setClipToOutline(true);

            View content = buildModuleView(mod, w, h, slotIdx);
            if (content != null) wrap.addView(content, new FrameLayout.LayoutParams(-1, -1));

            TextView swap = tv("⋮", 15, Main.MUTED, true);
            swap.setGravity(Gravity.CENTER);
            swap.setPadding(px(8), px(4), px(8), px(4));
            swap.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { pickModuleForSlot(slotIdx); } });
            FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.RIGHT);
            slp.topMargin = px(4); slp.rightMargin = px(4);
            wrap.addView(swap, slp);

            wrap.setOnLongClickListener(new View.OnLongClickListener() {
                public boolean onLongClick(View v) { pickModuleForSlot(slotIdx); return true; }
            });
            return wrap;
        }

        private void placeSlot(FrameLayout board, final int slotIdx, float x, float y, float w, float h, boolean glass) {
            String mod = getSlot(prefs, themeId, slotIdx);
            boolean borderlessApex = APEX.equals(themeId) && slotIdx == 0 && "adas".equals(mod);
            GradientDrawable bg = borderlessApex ? null : (glass && "adas".equals(mod) ? cardBgGlassAdas(20) : cardBg(glass, 20));
            FrameLayout wrap = makeSlotShell(slotIdx, mod, w, h, bg, !borderlessApex);
            place(board, wrap, x, y, w, h);
        }

        private View buildModuleView(String mod, float w, float h, int slotIdx) {
            if ("adas".equals(mod)) {
                boolean glass = HORIZON.equals(themeId);
                boolean topSpeed = APEX.equals(themeId) && slotIdx == 0;
                int stageBg = light ? (APEX.equals(themeId) ? 0xFFEEF1F6 : 0xFFFFFFFF) : (APEX.equals(themeId) ? 0xFF0B0E14 : 0xFF1A1F28);
                View v = host.createAdasView(true, glass, stageBg, topSpeed);
                if (v != null) return v;
            }
            if ("map".equals(mod)) {
                View v = host.createMapView(w, h);
                if (v != null) return v;
            }
            if ("music".equals(mod)) {
                View v = host.createMusicView(h < 160 || w > h * 1.45f, h);
                if (v != null) return v;
            }
            if ("car".equals(mod)) {
                View v = host.createCarView();
                if (v != null) return v;
            }
            if ("cluster".equals(mod)) return buildClusterCard();
            if ("obd".equals(mod)) return buildObdCard(w > h * 1.8f);
            if ("faith".equals(mod)) return buildFaithCard(w);
            if ("weather".equals(mod)) return buildWeatherCard();
            if ("quick".equals(mod)) return buildQuickGrid();
            return buildObdCard(w > h * 1.8f);
        }

        private View buildClusterCard() {
            LinearLayout box = new LinearLayout(ctx);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setGravity(Gravity.CENTER_VERTICAL);
            box.setPadding(px(16), px(12), px(16), px(12));

            LinearLayout top = new LinearLayout(ctx);
            top.setGravity(Gravity.CENTER_VERTICAL);
            top.setPadding(0, 0, px(22), 0);
            clusterSpeedTv = tv("--", 48, Main.TEXT, true);
            top.addView(clusterSpeedTv);
            clusterUnitTv = tv(host.useMph() ? "mph" : "km/h", 14, Main.MUTED, true);
            clusterUnitTv.setPadding(px(6), px(16), 0, 0);
            top.addView(clusterUnitTv, new LinearLayout.LayoutParams(0, -2, 1));

            clusterLimitTv = tv("", 15, 0xFF181A1F, true);
            clusterLimitTv.setGravity(Gravity.CENTER);
            GradientDrawable sg = new GradientDrawable();
            sg.setShape(GradientDrawable.OVAL);
            sg.setColor(0xFFFDFDFE);
            sg.setStroke(Math.max(2, px(3)), 0xFFD92B2B);
            clusterLimitTv.setBackground(sg);
            clusterLimitTv.setVisibility(View.GONE);
            top.addView(clusterLimitTv, new LinearLayout.LayoutParams(px(40), px(40)));
            box.addView(top);

            clusterRpmBar = new RpmBar(ctx, s);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, px(10));
            rlp.topMargin = px(8); rlp.bottomMargin = px(10);
            box.addView(clusterRpmBar, rlp);

            clusterMetricsTv = tv("--°C  ·  --V  ·  --", 12.5f, Main.SOFT, true);
            clusterMetricsTv.setGravity(Gravity.CENTER_VERTICAL);
            clusterMetricsTv.setSingleLine(true);
            clusterMetricsTv.setEllipsize(TextUtils.TruncateAt.END);
            box.addView(clusterMetricsTv);

            box.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { host.openObdPanel(); } });
            return box;
        }

        private View buildObdCard(boolean wideStrip) {
            LinearLayout box = new LinearLayout(ctx);
            box.setOrientation(wideStrip ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
            box.setGravity(Gravity.CENTER);
            box.setPadding(px(10), px(10), px(wideStrip ? 26 : 12), px(10));
            if (wideStrip) {
                for (int i = 0; i < 4; i++) {
                    LinearLayout col = obdCell(i);
                    box.addView(col, new LinearLayout.LayoutParams(0, -2, 1));
                }
            } else {
                TextView hdr = tv(I18n.t("OBD-II TELEMETRY"), 10.5f, Main.MUTED, true);
                hdr.setGravity(Gravity.CENTER);
                hdr.setPadding(px(2), 0, px(18), px(6));
                box.addView(hdr, new LinearLayout.LayoutParams(-1, -2));
                LinearLayout r1 = new LinearLayout(ctx);
                r1.addView(obdCell(0), new LinearLayout.LayoutParams(0, -2, 1));
                r1.addView(obdCell(1), new LinearLayout.LayoutParams(0, -2, 1));
                box.addView(r1, new LinearLayout.LayoutParams(-1, 0, 1));
                LinearLayout r2 = new LinearLayout(ctx);
                r2.addView(obdCell(2), new LinearLayout.LayoutParams(0, -2, 1));
                r2.addView(obdCell(3), new LinearLayout.LayoutParams(0, -2, 1));
                box.addView(r2, new LinearLayout.LayoutParams(-1, 0, 1));
            }
            box.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { host.openObdPanel(); } });
            return box;
        }

        private LinearLayout obdCell(int i) {
            LinearLayout c = new LinearLayout(ctx);
            c.setOrientation(LinearLayout.VERTICAL);
            c.setGravity(Gravity.CENTER);
            c.setPadding(px(4), px(2), px(4), px(2));
            obdLblTvs[i] = tv("", 10.5f, Main.MUTED, false);
            obdLblTvs[i].setGravity(Gravity.CENTER);
            obdLblTvs[i].setSingleLine(true);
            obdLblTvs[i].setEllipsize(TextUtils.TruncateAt.END);
            obdValTvs[i] = tv("—", 16.5f, Main.TEXT, true);
            obdValTvs[i].setGravity(Gravity.CENTER);
            obdValTvs[i].setSingleLine(true);
            c.addView(obdLblTvs[i], new LinearLayout.LayoutParams(-2, -2));
            c.addView(obdValTvs[i], new LinearLayout.LayoutParams(-2, -2));
            return c;
        }

        private View buildFaithCard(float w) {
            faithCardW = w;
            LinearLayout box = new LinearLayout(ctx);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setGravity(Gravity.CENTER_VERTICAL);
            box.setPadding(px(14), px(10), px(14), px(10));

            LinearLayout hdr = new LinearLayout(ctx);
            hdr.setGravity(Gravity.CENTER_VERTICAL);
            hdr.setPadding(0, 0, px(22), 0);
            faithTitleTv = tv(I18n.t("Faith Companion"), 11.5f, Main.RED, true);
            faithTitleTv.setSingleLine(true);
            hdr.addView(faithTitleTv);
            faithCalTv = tv("", 11, Main.MUTED, false);
            faithCalTv.setGravity(Gravity.RIGHT);
            faithCalTv.setSingleLine(true);
            faithCalTv.setEllipsize(TextUtils.TruncateAt.END);
            faithCalTv.setPadding(px(8), 0, 0, 0);
            hdr.addView(faithCalTv, new LinearLayout.LayoutParams(0, -2, 1));
            box.addView(hdr, new LinearLayout.LayoutParams(-1, -2));

            faithCountdownTv = tv("", 18, Main.TEXT, true);
            faithCountdownTv.setSingleLine(true);
            faithCountdownTv.setEllipsize(TextUtils.TruncateAt.END);
            faithCountdownTv.setPadding(0, px(5), px(14), px(6));
            box.addView(faithCountdownTv, new LinearLayout.LayoutParams(-1, -2));

            faithSubTv = tv("", 12, Main.SOFT, false);
            faithSubTv.setSingleLine(true);
            faithSubTv.setEllipsize(TextUtils.TruncateAt.END);
            box.addView(faithSubTv, new LinearLayout.LayoutParams(-1, -2));

            faithRowsBox = new LinearLayout(ctx);
            faithRowsBox.setGravity(Gravity.CENTER_VERTICAL);
            faithRowsBox.setVisibility(View.GONE);
            box.addView(faithRowsBox, new LinearLayout.LayoutParams(-1, -2));

            box.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { host.openFaithPanel(); } });
            return box;
        }

        private View buildWeatherCard() {
            LinearLayout box = new LinearLayout(ctx);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setGravity(Gravity.CENTER);
            box.setPadding(px(16), px(12), px(16), px(12));
            weatherClockTv = tv("", 34, Main.TEXT, true);
            weatherClockTv.setGravity(Gravity.CENTER);
            weatherTempTv = tv("", 20, Main.RED, true);
            weatherTempTv.setGravity(Gravity.CENTER);
            weatherCityTv = tv("", 12.5f, Main.SOFT, false);
            weatherCityTv.setGravity(Gravity.CENTER);
            box.addView(weatherClockTv, new LinearLayout.LayoutParams(-2, -2));
            box.addView(weatherTempTv, new LinearLayout.LayoutParams(-2, -2));
            box.addView(weatherCityTv, new LinearLayout.LayoutParams(-2, -2));
            return box;
        }

        private View buildQuickGrid() {
            LinearLayout box = new LinearLayout(ctx);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(px(10), px(22), px(10), px(10));
            String[][][] grid = {
                {{"directions_car", "OBD", "obd"}, {"photo_camera", "ADAS", "adas"}},
                {{"apps", "Apps", "apps"}, {"tune", "Settings", "settings"}}
            };
            for (int r = 0; r < 2; r++) {
                LinearLayout row = new LinearLayout(ctx);
                for (int c = 0; c < 2; c++) {
                    final String[] it = grid[r][c];
                    LinearLayout tile = new LinearLayout(ctx);
                    tile.setOrientation(LinearLayout.VERTICAL);
                    tile.setGravity(Gravity.CENTER);
                    tile.setBackground(round(light ? 0x10000000 : 0x14FFFFFF, 14));
                    ImageView ic = host.icon(it[0], 22);
                    ic.setColorFilter(Main.TEXT);
                    tile.addView(ic, new LinearLayout.LayoutParams(px(22), px(22)));
                    TextView l = tv(I18n.t(it[1]), 11.5f, Main.SOFT, true);
                    l.setGravity(Gravity.CENTER);
                    l.setPadding(0, px(5), 0, 0);
                    tile.addView(l, new LinearLayout.LayoutParams(-2, -2));
                    tile.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { runAction(it[2]); } });
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1);
                    if (c > 0) lp.leftMargin = px(8);
                    row.addView(tile, lp);
                }
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, 0, 1);
                if (r > 0) rlp.topMargin = px(8);
                box.addView(row, rlp);
            }
            return box;
        }

        void pickModuleForSlot(final int slotIdx) {
            String cur = getSlot(prefs, themeId, slotIdx);
            boolean allowNone = HORIZON.equals(themeId) && slotIdx == 1;
            int n = MODULE_KEYS.length + (allowNone ? 1 : 0);
            final String[] keys = new String[n];
            String[] items = new String[n];
            int sel = 0;
            for (int i = 0; i < MODULE_KEYS.length; i++) {
                keys[i] = MODULE_KEYS[i];
                items[i] = I18n.t(MODULE_NAMES[i]);
                if (MODULE_KEYS[i].equals(cur)) sel = i;
            }
            if (allowNone) {
                keys[n - 1] = "none";
                items[n - 1] = I18n.t("None (Expand top widget)");
                if ("none".equals(cur)) sel = n - 1;
            }
            String[] labels = slotLabels(themeId);
            String title = slotIdx < labels.length ? I18n.t(labels[slotIdx]) : I18n.t("Widget slot");
            new AlertDialog.Builder(ctx)
                .setTitle(title)
                .setSingleChoiceItems(items, sel, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        d.dismiss();
                        setSlot(prefs, themeId, slotIdx, keys[w]);
                        host.onSlotChanged();
                    }
                })
                .setNeutralButton(I18n.t("Reset layout"), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        resetSlots(prefs, themeId);
                        host.onSlotChanged();
                    }
                })
                .setNegativeButton(I18n.t("Cancel"), null)
                .show();
        }

        void showLayoutEditor() {
            String[] labels = slotLabels(themeId);
            String[] items = new String[labels.length];
            for (int i = 0; i < labels.length; i++) {
                items[i] = I18n.t(labels[i]) + "  →  " + I18n.t(moduleName(getSlot(prefs, themeId, i)));
            }
            new AlertDialog.Builder(ctx)
                .setTitle(I18n.t("Customize dashboard widgets"))
                .setItems(items, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { pickModuleForSlot(w); }
                })
                .setNeutralButton(I18n.t("Reset defaults"), new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) { resetSlots(prefs, themeId); host.onSlotChanged(); }
                })
                .setNegativeButton(I18n.t("Close"), null)
                .show();
        }

        private GradientDrawable cardBgGlassAdas(float r) {
            GradientDrawable d = new GradientDrawable();
            d.setColor(light ? 0x8CFFFFFF : 0x6E0B111C);
            d.setCornerRadius(px(r));
            d.setStroke(Math.max(1, px(1)), light ? 0x1E000000 : 0x28FFFFFF);
            return d;
        }

        private GradientDrawable cardBg(boolean glass, float r) {
            GradientDrawable d = new GradientDrawable();
            int fill = glass
                ? (light ? 0xD9FFFFFF : 0xCC111622)
                : (light ? 0xFFFFFFFF : APEX.equals(themeId) ? 0xFF141923 : 0xFF1A1F28);
            d.setColor(fill);
            d.setCornerRadius(px(r));
            d.setStroke(Math.max(1, px(1)), light ? 0x1A000000 : 0x22FFFFFF);
            return d;
        }

        private GradientDrawable round(int color, float r) {
            GradientDrawable d = new GradientDrawable();
            d.setColor(color);
            d.setCornerRadius(px(r));
            return d;
        }

        private TextView tv(String text, float size, int col, boolean bold) {
            TextView t = new TextView(ctx);
            t.setText(text);
            t.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * s * Main.FONT);
            t.setTextColor(col);
            t.setIncludeFontPadding(false);
            if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
            return t;
        }

        private int px(float v) { return Math.round(v * s); }

        private void place(FrameLayout parent, View v, float x, float y, float w, float h) {
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Math.max(1, px(w)), Math.max(1, px(h)));
            lp.leftMargin = px(x);
            lp.topMargin = px(y);
            parent.addView(v, lp);
        }

        private void placeWrap(FrameLayout parent, View v, float x, float y) {
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2);
            lp.leftMargin = Math.max(0, px(x));
            lp.topMargin = Math.max(0, px(y));
            parent.addView(v, lp);
        }
    }

    /** Crisp horizontal RPM progress bar for Digital Cluster card. */
    private static final class RpmBar extends View {
        private final float s;
        private float rpm;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        RpmBar(Context c, float s) { super(c); this.s = s; }
        void setRpm(float v) { if (Math.abs(v - rpm) > 30f) { rpm = v; invalidate(); } }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), rad = h / 2f;
            r.set(0, 0, w, h);
            p.setColor(Main.LIGHT ? 0x1A000000 : 0x24FFFFFF);
            c.drawRoundRect(r, rad, rad, p);
            float f = Math.max(0f, Math.min(1f, rpm / 7000f));
            if (f > 0.01f) {
                r.set(0, 0, w * f, h);
                p.setColor(rpm >= 5800 ? ObdDialogs.DANGER : rpm >= 4800 ? ObdDialogs.AMBER : Main.RED);
                c.drawRoundRect(r, rad, rad, p);
            }
        }
    }

    /** Vector preview thumbnail for Themes Gallery. */
    static final class Thumb extends View {
        private final String id;
        private final float s;
        private final boolean light;
        boolean selected;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        Thumb(Context c, String id, float s, boolean light) {
            super(c);
            this.id = id;
            this.s = s;
            this.light = light;
        }

        @Override protected void onMeasure(int ws, int hs) {
            int w = MeasureSpec.getSize(ws);
            setMeasuredDimension(w, Math.round(w * 9f / 16f));
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), pad = 4 * s;
            r.set(0, 0, w, h);
            p.setColor(base(id, light));
            c.drawRoundRect(r, 10 * s, 10 * s, p);
            int card = light ? 0xE6FFFFFF : 0xCC1B2230;
            int mapCol = light ? 0xFFDCE5F2 : 0xFF15202E;
            if (HORIZON.equals(id)) {
                p.setColor(mapCol); c.drawRoundRect(r, 10 * s, 10 * s, p);
                p.setColor(card);
                r.set(pad, pad, w * 0.36f, h - pad); c.drawRoundRect(r, 6 * s, 6 * s, p);
                p.setColor(light ? 0x22000000 : 0x33FFFFFF);
                c.drawRect(pad * 2, h * 0.64f, w * 0.36f - pad, h * 0.64f + Math.max(1f, s), p);
                p.setColor(card);
                r.set(w * 0.40f, h * 0.64f, w - pad, h * 0.84f); c.drawRoundRect(r, 6 * s, 6 * s, p);
                p.setColor(Main.RED);
                r.set(w * 0.40f, h * 0.87f, w - pad, h - pad); c.drawRoundRect(r, 6 * s, 6 * s, p);
            } else if (APEX.equals(id)) {
                p.setColor(card);
                r.set(pad, pad * 2.5f, w * 0.32f, h - pad); c.drawRoundRect(r, 6 * s, 6 * s, p);
                p.setColor(mapCol);
                r.set(w * 0.35f, pad * 2.5f, w * 0.72f, h * 0.72f); c.drawRoundRect(r, 6 * s, 6 * s, p);
                p.setColor(card);
                r.set(w * 0.35f, h * 0.76f, w * 0.72f, h - pad); c.drawRoundRect(r, 6 * s, 6 * s, p);
                r.set(w * 0.75f, pad * 2.5f, w - pad, h * 0.58f); c.drawRoundRect(r, 6 * s, 6 * s, p);
                r.set(w * 0.75f, h * 0.62f, w - pad, h - pad); c.drawRoundRect(r, 6 * s, 6 * s, p);
            } else {
                p.setColor(card);
                r.set(pad, pad, w * 0.11f, h - pad); c.drawRoundRect(r, 5 * s, 5 * s, p);
                p.setColor(mapCol);
                r.set(w * 0.14f, pad, w * 0.58f, h * 0.56f); c.drawRoundRect(r, 6 * s, 6 * s, p);
                p.setColor(card);
                r.set(w * 0.61f, pad, w - pad, h * 0.56f); c.drawRoundRect(r, 6 * s, 6 * s, p);
                r.set(w * 0.14f, h * 0.60f, w * 0.58f, h - pad); c.drawRoundRect(r, 6 * s, 6 * s, p);
                r.set(w * 0.61f, h * 0.60f, w - pad, h - pad); c.drawRoundRect(r, 6 * s, 6 * s, p);
            }
            if (selected) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(2.5f * s);
                p.setColor(Main.RED);
                r.set(1.5f * s, 1.5f * s, w - 1.5f * s, h - 1.5f * s);
                c.drawRoundRect(r, 10 * s, 10 * s, p);
                p.setStyle(Paint.Style.FILL);
            }
        }
    }
}
