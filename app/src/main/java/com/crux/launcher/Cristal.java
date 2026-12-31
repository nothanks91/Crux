package com.crux.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;

import java.util.ArrayList;
import java.util.List;

/**
 * Tema de pago «Cristal» (2.53): el mapa a pantalla completa y, flotando encima, vidrio líquido. Una barra de apps como
 * la del Android Auto nuevo, un panel grande con cinco pestañas (reproductor, mantenimientos, clima, accesos directos y
 * velocímetro con los datos del motor) que pasa de lado o se esconde, y un velocímetro de rayas sobre el mapa.
 *
 * El vidrio necesita el mapa desenfocado. En Android 12+ se hace en vivo con la tarjeta gráfica ({@link CristalLive}: el
 * mapa se graba una vez por cuadro y cada vidrio dibuja su pedazo con el efecto). En las pantallas anteriores, {@link Stage}
 * le toma al mapa una foto muy chica varias veces por segundo (o menos, si la pantalla es lenta), la desenfoca y cada
 * vidrio pinta su parte: cuesta unos pocos milisegundos porque la foto tiene 1/8 del tamaño.
 */
final class Cristal {
    private Cristal() { }

    static final String ID = "cristal";

    // ── colores ──
    static int base(boolean l) { return l ? 0xFFE3E8EE : 0xFF0B1320; }
    static int text(boolean l) { return l ? 0xFF0C1118 : 0xFFF4F6FB; }
    static int muted(boolean l) { return l ? 0xC80E141E : 0xC4E2E9F5; }
    /** Lo apagado: las rayas sin llenar, el resto de la línea de tiempo, las barras de los mantenimientos. */
    static int off(boolean l) { return l ? 0x2E0E141E : 0x3DE2E9F5; }

    /** El velo del vidrio. Con el mapa en otro modo que la interfaz (claro debajo de vidrio oscuro) va más cargado. */
    static int veil(boolean l, boolean mapLight) {
        boolean cross = l != mapLight;
        return l ? (cross ? 0xB8FFFFFF : 0x73FFFFFF) : (cross ? 0xB8121826 : 0x99121826);
    }

    /** Verde de la tarjeta de la guía. */
    static final int NAV = 0xC716965A;

    /** Color del círculo de cada función en la barra y en los accesos (el de la música es el acento). */
    static int tint(String fn, int accent) {
        if ("nav".equals(fn) || "nav_home".equals(fn)) return 0xFF1AA25B;
        if ("music".equals(fn)) return accent | 0xFF000000;
        if ("radio".equals(fn)) return 0xFFF2A516;
        if ("bt".equals(fn)) return 0xFF2F7CF6;
        if ("cam".equals(fn)) return 0xFFE0457B;
        if ("web".equals(fn)) return 0xFF3B82F6;
        if ("files".equals(fn)) return 0xFF0EA5A4;
        if ("phone".equals(fn)) return 0xFF8B5CF6;
        if ("aa".equals(fn)) return 0xFF1A73E8;
        if ("carplay".equals(fn)) return 0xFF22A447;
        if ("obd".equals(fn)) return 0xFFEF6C2E;
        if ("nav_work".equals(fn)) return 0xFF6D5DF6;
        return 0xFF64748B;
    }

    /** cubic-bezier(.22,1.12,.36,1) del diseño: llega rápido, se pasa un poquito y vuelve (PathInterpolator es de API 21). */
    static final class Spring implements android.view.animation.Interpolator {
        private static float b(float a, float c, float t) { float u = 1 - t; return 3 * u * u * t * a + 3 * u * t * t * c + t * t * t; }
        @Override public float getInterpolation(float x) {
            if (x <= 0) return 0;
            if (x >= 1) return 1;
            float lo = 0, hi = 1, t = x;
            for (int i = 0; i < 18; i++) {
                float v = b(0.22f, 0.36f, t);
                if (Math.abs(v - x) < 0.0005f) break;
                if (v < x) lo = t; else hi = t;
                t = (lo + hi) / 2;
            }
            return b(1.12f, 1f, t);
        }
    }

    // ── el mapa debajo del vidrio ──

    /** Lleva el mapa (y su dibujo de adorno) y les da a los vidrios lo que hay detrás, ya desenfocado. */
    static final class Stage extends FrameLayout {
        private static final int Q = 8;   // la foto chica: 1/8 de la pantalla
        final boolean live;
        private Object node;              // RenderNode (API 31+)
        private Bitmap photo;
        private final List<Glass> glasses = new ArrayList<Glass>();
        private final float s;
        private final int fallback;
        private int seq = -1;
        private long photoAt, cost = 8;
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);

        Stage(Context c, float s, boolean live, int fallback) {
            super(c);
            this.s = s;
            this.live = live;
            this.fallback = fallback;
        }

        void add(Glass g) { if (!glasses.contains(g)) glasses.add(g); }

        void kids(Canvas c) { super.dispatchDraw(c); }

        Object node() { return node; }
        Bitmap photo() { return photo != null && !photo.isRecycled() ? photo : null; }

        @Override protected void dispatchDraw(Canvas c) {
            if (live && c.isHardwareAccelerated()) {
                try {
                    boolean first = node == null;
                    node = CristalLive.record(this, node);
                    CristalLive.draw(c, node);
                    if (first) for (Glass g : glasses) g.invalidate();
                    return;
                } catch (Throwable e) { Guard.log("Cristal: vidrio en vivo: " + e); node = null; }
            }
            super.dispatchDraw(c);
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (!live) post(shoot);
        }

        @Override protected void onDetachedFromWindow() {
            removeCallbacks(shoot);
            super.onDetachedFromWindow();
        }

        /** Cada cuánto se renueva la foto: rápido si sale barata, más despacio en las pantallas lentas. */
        private long every() { return Math.max(Build.VERSION.SDK_INT < 21 ? 700 : 350, Math.min(3000, cost * 30)); }

        private final Runnable shoot = new Runnable() { public void run() {
            try { if (isShown()) take(false); }
            catch (Throwable e) { Guard.log("Cristal: foto del mapa: " + e); }
            postDelayed(this, every());
        }};

        /** La foto del mapa, solo si cambió desde la última (o si se pide). */
        void take(boolean force) {
            int w = getWidth(), h = getHeight();
            if (live || w <= 0 || h <= 0) return;
            LiveMapView map = null;
            for (int i = 0; i < getChildCount(); i++) if (getChildAt(i) instanceof LiveMapView) map = (LiveMapView) getChildAt(i);
            boolean seen = map != null && map.getVisibility() == VISIBLE;
            int now = seen ? map.drawSeq : -2;
            if (!force && photo != null && now == seq) return;
            long t0 = SystemClock.uptimeMillis();
            int bw = Math.max(16, w / Q), bh = Math.max(16, h / Q);
            Bitmap raw = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(raw);
            c.drawColor(fallback);
            c.scale(bw / (float) w, bh / (float) h);
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                if (v.getVisibility() != VISIBLE) continue;
                if (v instanceof LiveMapView) ((LiveMapView) v).snapshot(c);
                else v.draw(c);
            }
            Mirage.boxBlur(raw, Math.max(2, Math.round(9 * s / Q)), 3);
            // colores más vivos, como el vidrio de verdad
            Bitmap out = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            paint.setColorFilter(vivid());
            new Canvas(out).drawBitmap(raw, 0, 0, paint);
            raw.recycle();
            photo = out;                 // la anterior la suelta el recolector: un vidrio puede estar usándola todavía
            seq = now;
            long dt = SystemClock.uptimeMillis() - t0;
            cost = (cost * 3 + dt) / 4;
            photoAt = t0;
            for (Glass g : glasses) g.invalidate();
        }

        /** Para el diagnóstico: cómo se está haciendo el vidrio. */
        String info() { return live ? "en vivo" : "foto cada " + every() + " ms (" + cost + " ms)"; }
    }

    static ColorMatrixColorFilter vivid() {
        ColorMatrix m = new ColorMatrix();
        m.setSaturation(1.8f);
        return new ColorMatrixColorFilter(m);
    }

    // ── vidrio ──

    /**
     * Una pieza de vidrio: el mapa desenfocado detrás, el velo, un brillo arriba a la izquierda y el borde de luz, que
     * cambia según dónde está la pieza (al mover el panel, el brillo corre por el borde). La sombra se dibuja por fuera:
     * su contenedor no recorta a sus hijos.
     */
    static class Glass extends FrameLayout {
        final float s, radius;
        final boolean light;
        private final Stage stage;
        private int veil;
        private boolean shadow = true;
        private Object node;
        private Bitmap shade;
        private int shadeW, shadeH;
        private final Paint pBack = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint pVeil = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pGlow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pRim = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pLine = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pShade = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final RectF r = new RectF();
        private final Path clip = new Path();
        private final Matrix m = new Matrix();
        private final int[] la = new int[2], lb = new int[2];
        private Bitmap shaderOf;
        private float gw = -1, gh = -1, rimAt = Float.NaN;

        Glass(Context c, float s, float radiusDp, boolean light, int veil, Stage stage) {
            super(c);
            this.s = s;
            this.light = light;
            this.veil = veil;
            this.stage = stage;
            radius = radiusDp * s;
            setWillNotDraw(false);
            pRim.setStyle(Paint.Style.STROKE);
            pRim.setStrokeWidth(Math.max(1f, 1.4f * s));
            pLine.setStyle(Paint.Style.STROKE);
            pLine.setStrokeWidth(Math.max(1f, 0.8f * s));
            pLine.setColor(light ? 0x99FFFFFF : 0x24FFFFFF);
            if (stage != null) stage.add(this);
        }

        Glass flat() { shadow = false; return this; }
        void setVeil(int v) { if (v != veil) { veil = v; invalidate(); } }

        private float rad() { return Math.min(radius, Math.min(getWidth(), getHeight()) / 2f); }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            clip.reset();
            r.set(0, 0, w, h);
            clip.addRoundRect(r, rad(), rad(), Path.Direction.CW);
        }

        @Override protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float k = rad();
            if (shadow) drawShadow(c, w, h, k);
            getLocationInWindow(la);
            if (!back(c, w, h, k)) {
                pVeil.setColor(base(light));
                r.set(0, 0, w, h);
                c.drawRoundRect(r, k, k, pVeil);
            }
            r.set(0, 0, w, h);
            pVeil.setColor(veil);
            c.drawRoundRect(r, k, k, pVeil);
            if (w != gw || h != gh) {
                gw = w; gh = h;
                rimAt = Float.NaN;
                // brillo que entra por arriba a la izquierda y se apaga antes de la mitad
                pGlow.setShader(new LinearGradient(0, 0, Math.min(w, h) * 0.35f, h * 0.5f, light ? 0x59FFFFFF : 0x2EFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
            }
            c.drawRoundRect(r, k, k, pGlow);
            float e = pLine.getStrokeWidth() / 2 + pRim.getStrokeWidth() * 0.6f;
            r.set(e, e, w - e, h - e);
            c.drawRoundRect(r, k - e, k - e, pLine);
            rim(w, h);
            e = pRim.getStrokeWidth() / 2;
            r.set(e, e, w - e, h - e);
            c.drawRoundRect(r, k - e, k - e, pRim);
        }

        /** El borde de luz: fuerte arriba a la izquierda y abajo a la derecha; la luz viene de un punto fijo de la pantalla. */
        private void rim(float w, float h) {
            View root = getRootView();
            float W = root != null && root.getWidth() > 0 ? root.getWidth() : w;
            float at = Math.round((la[0] + w / 2) / W * 24) / 24f;
            if (at == rimAt) return;
            rimAt = at;
            double a = Math.toRadians(118 + 44 * Math.max(-0.2f, Math.min(1.2f, at)));   // 118° a la izquierda … 162° a la derecha
            float vx = (float) Math.sin(a), vy = (float) -Math.cos(a), len = Math.abs(w * vx) + Math.abs(h * vy);
            float x0 = w / 2 - vx * len / 2, y0 = h / 2 - vy * len / 2;
            pRim.setShader(new LinearGradient(x0, y0, x0 + vx * len, y0 + vy * len,
                new int[]{light ? 0xFFFFFFFF : 0xE6FFFFFF, light ? 0x80FFFFFF : 0x30FFFFFF, light ? 0x40FFFFFF : 0x08FFFFFF, light ? 0xE6FFFFFF : 0x80FFFFFF},
                new float[]{0f, 0.28f, 0.6f, 1f}, Shader.TileMode.CLAMP));
        }

        /** El mapa desenfocado detrás de la pieza. false si todavía no hay mapa. */
        private boolean back(Canvas c, int w, int h, float k) {
            if (stage == null || stage.getWidth() <= 0) return false;
            stage.getLocationInWindow(lb);
            float dx = lb[0] - la[0], dy = lb[1] - la[1];
            if (stage.live && c.isHardwareAccelerated()) {
                if (stage.node() == null) return false;
                try {
                    c.save();
                    c.clipPath(clip);
                    node = CristalLive.glass(c, node, stage.node(), dx, dy, w, h, k, s, light);
                    c.restore();
                    return true;
                } catch (Throwable e) { Guard.log("Cristal: pieza en vivo: " + e); return false; }
            }
            Bitmap b = stage.photo();
            if (b == null) return false;
            if (b != shaderOf) {
                pBack.setShader(new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
                shaderOf = b;
            }
            m.setScale(stage.getWidth() / (float) b.getWidth(), stage.getHeight() / (float) b.getHeight());
            m.postTranslate(dx, dy);
            pBack.getShader().setLocalMatrix(m);
            r.set(0, 0, w, h);
            c.drawRoundRect(r, k, k, pBack);
            return true;
        }

        private void drawShadow(Canvas c, int w, int h, float k) {
            float pad = 34 * s, q = 0.16f;
            if (shade == null || shadeW != w || shadeH != h) {
                shadeW = w; shadeH = h;
                int bw = Math.max(8, Math.round((w + 2 * pad) * q)), bh = Math.max(8, Math.round((h + 2 * pad) * q));
                try { shade = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888); } catch (Throwable e) { shade = null; return; }
                Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
                p.setColor(light ? 0x47283C5A : 0x80000000);
                r.set(pad * q, pad * q, (pad + w) * q, (pad + h) * q);
                new Canvas(shade).drawRoundRect(r, k * q, k * q, p);
                Mirage.boxBlur(shade, Math.max(1, Math.round(10 * s * q)), 3);
            }
            r.set(-pad, -pad + 10 * s, w + pad, h + pad + 10 * s);
            c.drawBitmap(shade, null, r, pShade);
        }

        // ── deslizar el dedo de lado (el panel): se esconde hacia su lado o pasa al otro ──
        interface Swipe { void to(boolean right); }
        private Swipe swipe;
        private float x0, y0;
        private boolean sliding;
        void setSwipe(Swipe sw) { swipe = sw; }

        @Override public boolean onInterceptTouchEvent(MotionEvent e) {
            if (swipe == null) return false;
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) { x0 = e.getX(); y0 = e.getY(); sliding = false; }
            else if (a == MotionEvent.ACTION_MOVE && !sliding) {
                float dx = e.getX() - x0, dy = e.getY() - y0;
                if (Math.abs(dx) > Math.max(22 * s, ViewConfiguration.get(getContext()).getScaledTouchSlop()) && Math.abs(dx) > 1.8f * Math.abs(dy)) sliding = true;
            }
            return sliding;
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (swipe == null) return super.onTouchEvent(e);
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) { x0 = e.getX(); y0 = e.getY(); return true; }   // lo que cae en el vidrio no llega al mapa
            if (a == MotionEvent.ACTION_UP) {
                float dx = e.getX() - x0;
                if (Math.abs(dx) > 46 * s && Math.abs(dx) > 1.5f * Math.abs(e.getY() - y0)) swipe.to(dx > 0);
                sliding = false;
            }
            return true;
        }
    }

    /** Vidrio chico dentro del panel (botones, casillas): un velo claro con su borde de luz, sin desenfocar otra vez. */
    static final class Pane extends Drawable {
        private final float radius, s;
        private final int fill;
        private final boolean light;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), rim = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private int w = -1, h = -1;

        Pane(float s, float radiusDp, int fill, boolean light) {
            this.s = s;
            this.fill = fill;
            this.light = light;
            radius = radiusDp * s;
            rim.setStyle(Paint.Style.STROKE);
            rim.setStrokeWidth(Math.max(1f, s));
        }

        static Pane soft(float s, float radiusDp, boolean light) { return new Pane(s, radiusDp, light ? 0x66FFFFFF : 0x1FFFFFFF, light); }

        @Override public void draw(Canvas c) {
            android.graphics.Rect b = getBounds();
            if (b.width() <= 0 || b.height() <= 0) return;
            float k = Math.min(radius, Math.min(b.width(), b.height()) / 2f);
            if (b.width() != w || b.height() != h) {
                w = b.width(); h = b.height();
                rim.setShader(new LinearGradient(b.left, b.top, b.left + w * 0.6f, b.bottom, new int[]{light ? 0xFFFFFFFF : 0x99FFFFFF, light ? 0x66FFFFFF : 0x1AFFFFFF, light ? 0xCCFFFFFF : 0x4DFFFFFF},
                    new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
            }
            r.set(b);
            p.setColor(fill);
            c.drawRoundRect(r, k, k, p);
            float e = rim.getStrokeWidth() / 2;
            r.inset(e, e);
            c.drawRoundRect(r, k - e, k - e, rim);
        }

        @Override public void setAlpha(int a) { }
        @Override public void setColorFilter(ColorFilter cf) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    // ── reproductor ──

    /** Carátula grande con esquinas redondas. Sin carátula: un atardecer con montañas en el color de acento. */
    static final class Cover extends PlayerArt {
        private final float radius;
        private final int accent;
        private Bitmap art, own;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG), edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final Matrix m = new Matrix();
        private Runnable onArt;

        Cover(Context c, float s, float radiusDp, int accent) {
            super(c, s, null);
            radius = radiusDp * s;
            this.accent = accent;
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(Math.max(1f, s));
            edge.setColor(0x40FFFFFF);
        }

        void onArt(Runnable r) { onArt = r; }
        Bitmap shown() { return art != null && !art.isRecycled() ? art : null; }

        @Override public void setArt(Bitmap b) {
            if (b == art) return;
            art = b;
            invalidate();
            if (onArt != null) onArt.run();
        }
        @Override public void setProgress(float v) { }

        @Override protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            Bitmap b = shown();
            if (b == null) {
                if (own == null || own.getWidth() != Math.min(w, 320)) own = sunset(Math.min(w, 320), accent);
                b = own;
            }
            BitmapShader sh = new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            float k = Math.max(w / (float) b.getWidth(), h / (float) b.getHeight());
            m.setScale(k, k);
            m.postTranslate((w - b.getWidth() * k) / 2f, (h - b.getHeight() * k) / 2f);
            sh.setLocalMatrix(m);
            p.setShader(sh);
            r.set(0, 0, w, h);
            float rr = Math.min(radius, Math.min(w, h) / 2f);
            c.drawRoundRect(r, rr, rr, p);
            float e = edge.getStrokeWidth() / 2;
            r.inset(e, e);
            c.drawRoundRect(r, rr - e, rr - e, edge);
        }
    }

    /** El dibujo propio del tema cuando la canción no trae carátula. */
    static Bitmap sunset(int size, int accent) {
        int n = Math.max(24, size);
        Bitmap b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.scale(n / 228f, n / 228f);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        p.setShader(new LinearGradient(0, 0, 0, 228, new int[]{0xFF2B0F4A, accent | 0xFF000000, 0xFFFFB36B}, new float[]{0, 0.55f, 1}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, 228, 228, p);
        p.setShader(null);
        p.setColor(0xE6FFD9A1);
        c.drawCircle(114, 132, 46, p);
        Path t = new Path();
        t.moveTo(0, 150); t.lineTo(70, 118); t.lineTo(120, 140); t.lineTo(170, 110); t.lineTo(228, 138); t.lineTo(228, 228); t.lineTo(0, 228); t.close();
        p.setColor(0xFF1A0B2C);
        c.drawPath(t, p);
        t.reset();
        t.moveTo(100, 228); t.lineTo(112, 150); t.lineTo(116, 150); t.lineTo(128, 228); t.close();
        p.setColor(0x8CFFD9A1);
        c.drawPath(t, p);
        return b;
    }

    /** La línea de tiempo en ola: lo que ya sonó ondula con el color de acento (quieta en pausa) y lo que falta es recto. */
    static final class Wave extends View {
        private final float k;
        private final int accent, track, knob;
        private float progress = -1, phase;
        private boolean playing;
        private long last;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private float pathW = -1, pathAmp = -1;

        Wave(Context c, float s, int accent, int track, boolean light) {
            super(c);
            k = s;
            this.accent = accent;
            this.track = track;
            knob = 0xFFFFFFFF;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            dot.setColor(knob);
        }

        void set(float f) { if (Math.abs(f - progress) > 0.0005f) { progress = f; invalidate(); } }
        /** 2.55 (Arco): en pausa la ola se aplana poco a poco (como Android Auto). Cristal la deja quieta (de fábrica). */
        private boolean flatten;
        private float ampK = 1;
        void setFlatten(boolean on) { flatten = on; invalidate(); }
        void setPlaying(boolean on) {
            if (on == playing) return;
            playing = on;
            last = 0;
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || progress < 0) return;
            float per = 22 * k, amp = 3.8f * k, y = h / 2f, kr = 8 * k;
            float useAmp = flatten ? amp * ampK : amp;
            if (pathW != w || pathAmp != useAmp) {
                pathW = w;
                pathAmp = useAmp;
                path.reset();
                path.moveTo(-per, y);
                for (float x = -per; x <= w + per; x += 2 * k) path.lineTo(x, y + useAmp * (float) Math.sin(2 * Math.PI * x / per));
            }
            long now = SystemClock.uptimeMillis();
            boolean settling = false;
            if (flatten) {
                float to = playing ? 1f : 0f, step = (last > 0 ? Math.min(100, now - last) : 16) / 260f;
                ampK = ampK < to ? Math.min(to, ampK + step) : Math.max(to, ampK - step);
                settling = ampK != to;
                if (!playing) last = settling ? now : 0;
            }
            if (playing) {
                if (last > 0) phase = (phase + Math.min(100, now - last) / 1100f) % 1f;
                last = now;
            }
            float x0 = kr, x1 = w - kr, x = x0 + (x1 - x0) * Math.max(0, Math.min(1, progress));
            p.setStrokeWidth(5 * k);
            p.setColor(track);
            if (x < x1) c.drawLine(x, y, x1, y, p);
            p.setColor(accent);
            c.save();
            c.clipRect(0, 0, x, h);
            c.translate(-per * phase, 0);
            c.drawPath(path, p);
            c.restore();
            dot.setColor(0x40000000);
            c.drawCircle(x, y + 1.5f * k, kr + 0.6f * k, dot);
            dot.setColor(knob);
            c.drawCircle(x, y, kr, dot);
            if ((playing || settling) && isShown()) postInvalidateDelayed(Build.VERSION.SDK_INT < 21 ? 60 : 33);
        }
    }

    /** Las tres barritas de música de la pestañita (quietas en pausa). */
    static final class Eq extends View {
        private final float k;
        private boolean playing;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        Eq(Context c, float s, int accent) { super(c); k = s; p.setColor(accent); }
        void setPlaying(boolean on) { if (on != playing) { playing = on; invalidate(); } }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), bw = 4 * k, gap = (w - 3 * bw) / 2f;
            float[] full = {0.66f, 1f, 0.48f};
            long now = SystemClock.uptimeMillis();
            for (int i = 0; i < 3; i++) {
                float a = playing ? 0.35f + 0.65f * (0.5f + 0.5f * (float) Math.sin(now / 900.0 * Math.PI + i * 1.9)) : 0.6f;
                float bh = Math.max(bw, h * full[i] * a);
                r.set(i * (bw + gap), h - bh, i * (bw + gap) + bw, h);
                c.drawRoundRect(r, bw / 2, bw / 2, p);
            }
            if (playing && isShown()) postInvalidateDelayed(60);
        }
    }

    // ── velocímetro de rayas ──

    /**
     * La velocidad en rayas que se llenan; la blanca (oscura en claro) marca la de ahora. strip: la tarjeta de abajo del
     * mapa (número a la izquierda, rayas y el límite a la derecha); si no, el grande del panel (número arriba). La escala
     * llega a 120 km/h (80 mph) y se estira sola si se va más rápido.
     */
    static final class Speed extends View {
        private static final float TAU = 0.35f;
        private final float k;
        private final boolean strip, light;
        private final int accent, text, muted, off;
        private boolean mph, ok;
        private int limit;
        private boolean over;
        private float target, val, scale;
        private long last;
        private final Paint big = new Paint(Paint.ANTI_ALIAS_FLAG), small = new Paint(Paint.ANTI_ALIAS_FLAG), tick = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final Tach tach = new Tach();

        Speed(Context c, float s, boolean strip, boolean light, int accent) {
            super(c);
            k = s;
            this.strip = strip;
            this.light = light;
            this.accent = accent | 0xFF000000;
            text = Cristal.text(light);
            muted = Cristal.muted(light);
            off = Cristal.off(light);
            big.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            small.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        }

        void setUnit(boolean isMph) { mph = isMph; scale = 0; invalidate(); }
        void setLimit(int v, boolean isOver) { if (v != limit || isOver != over) { limit = v; over = isOver; invalidate(); } }
        void setRpm(float rpm) { if (tach.set(rpm)) postInvalidateOnAnimation(); }
        void setSpeed(float v, boolean hasFix) {
            float t = hasFix ? Math.max(0, v) : 0;
            if (t == target && hasFix == ok) return;
            ok = hasFix;
            target = t;
            if (last == 0) last = SystemClock.uptimeMillis() - 16;
            postInvalidateOnAnimation();
        }

        private boolean step() {
            float top = mph ? 80 : 120, goal = target > top * 0.97f ? (mph ? 140 : 220) : top;
            if (scale == 0) scale = goal;
            long now = SystemClock.uptimeMillis();
            float dt = Math.min(0.25f, Math.max(0, (now - last) / 1000f));
            last = now;
            float a = 1f - (float) Math.exp(-dt / TAU);
            val += (target - val) * a;
            scale += (goal - scale) * a;
            if (Math.abs(target - val) < 0.05f) val = target;
            if (Math.abs(goal - scale) < 0.2f) scale = goal;
            return val != target || scale != goal;
        }

        private void ticks(Canvas c, float x, float y, float w, float h) {
            int n = Math.max(16, Math.min(56, Math.round(w / (6.1f * k))));
            float bw = 3 * k, gap = (w - bw) / (n - 1), u = h / 44f;
            float edge = ok ? Math.max(0, Math.min(n - 1, val / scale * (n - 1))) : -1;
            for (int i = 0; i < n; i++) {
                float d = edge - i;                              // cuánto le falta a esta raya para ser la de ahora
                boolean on = ok && d >= -0.5f;
                float head = ok ? Math.max(0, 1 - Math.abs(d)) : 0;   // 1 en la raya de la velocidad; se reparte entre dos al moverse
                float hh = on ? Math.max(16, 30 - Math.max(0, d) * 0.5f) : 14;
                hh += (40 - hh) * head;
                int col;
                if (!on) col = off;
                else col = Aurora.a(accent, 0.45f + 0.55f * Math.min(1, i / Math.max(1f, edge)));
                tick.setColor(col);
                r.set(x + i * gap, y + (h - hh * u) / 2, x + i * gap + bw, y + (h + hh * u) / 2);
                c.drawRoundRect(r, bw / 2, bw / 2, tick);
                if (head > 0.02f) {
                    tick.setColor(Aurora.a(light ? 0xFF0C1118 : 0xFFFFFFFF, head));
                    c.drawRoundRect(r, bw / 2, bw / 2, tick);
                }
            }
        }

        private void sign(Canvas c, float cx, float cy, float rr) {
            tick.setColor(over ? 0xFFD92B2B : 0xFFFFFFFF);
            c.drawCircle(cx, cy, rr, tick);
            if (!over) {
                tick.setStyle(Paint.Style.STROKE);
                tick.setStrokeWidth(rr * 0.2f);
                tick.setColor(0xFFE5322B);
                c.drawCircle(cx, cy, rr * 0.9f, tick);
                tick.setStyle(Paint.Style.FILL);
            }
            small.setTextAlign(Paint.Align.CENTER);
            small.setTextSize(rr * (limit > 99 ? 0.66f : 0.78f));
            small.setColor(over ? 0xFFFFFFFF : 0xFF111111);
            c.drawText(String.valueOf(limit), cx, cy + small.getTextSize() * 0.36f, small);
        }

        @Override protected void onDraw(Canvas c) {
            boolean moving = step();
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            String num = ok ? String.valueOf(Math.round(val)) : "--", unit = mph ? "mph" : "km/h";
            if (tach.step()) moving = true;
            if (strip) {
                float p = 16 * k, nw = 70 * k, fs = h * 0.42f;
                big.setTextAlign(Paint.Align.CENTER);
                big.setTextSize(fs);
                big.setColor(text);
                c.drawText(num, p + nw / 2, h * 0.53f, big);
                small.setTextAlign(Paint.Align.CENTER);
                small.setTextSize(h * 0.155f);
                small.setColor(muted);
                c.drawText(unit, p + nw / 2, h * 0.76f, small);
                float right = w - p, rr = h * 0.27f;
                if (limit > 0) { sign(c, right - rr, h / 2, rr); right -= 2 * rr + 14 * k; }
                if (tach.visible()) {   // las revoluciones del motor, si se pidieron junto al velocímetro
                    float tr = h * 0.31f;
                    tach.draw(c, right - tr, h / 2, tr, 0xFFE5332A, text, muted);
                    right -= 2 * tr + 14 * k;
                }
                float x = p + nw + 14 * k;
                if (right - x > 60 * k) ticks(c, x, h / 2 - 22 * k * h / (74 * k), right - x, 44 * k * h / (74 * k));
            } else {
                float tk = Math.min(44 * k, h * 0.34f), top = h - tk - 12 * k, fs = Math.min(top * 1.28f, w * 0.36f);
                big.setTextAlign(Paint.Align.LEFT);
                big.setTextSize(fs);
                big.setColor(text);
                float by = top * 0.5f + fs * 0.36f;
                c.drawText(num, 0, by, big);
                float nw = big.measureText(num);
                small.setTextAlign(Paint.Align.LEFT);
                small.setTextSize(Math.max(13 * k, fs * 0.21f));
                small.setColor(muted);
                c.drawText(unit, nw + 8 * k, by, small);
                float rr = Math.min(26 * k, top * 0.36f);
                if (limit > 0) sign(c, w - rr, top * 0.5f, rr);
                else if (tach.visible()) tach.draw(c, w - rr, top * 0.5f, rr, 0xFFE5332A, text, muted);
                ticks(c, 0, h - tk, w, tk);
            }
            if (moving) postInvalidateDelayed(Build.VERSION.SDK_INT < 21 ? 33 : 16);
        }
    }

    // ── miniatura para la galería de temas ──

    static final class Thumb extends View {
        final boolean portrait, light;
        boolean selected;
        private final float s;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private Bitmap bmp, cover;

        Thumb(Context c, float s, boolean portrait, boolean light) {
            super(c);
            this.s = s;
            this.portrait = portrait;
            this.light = light;
        }

        @Override protected void onMeasure(int wSpec, int hSpec) {
            int w = MeasureSpec.getSize(wSpec);
            setMeasuredDimension(w, (int) (w * (portrait ? 1.42f : 0.586f)));
        }

        private void rr(Canvas c, float l, float t, float w, float h, float k, int col) {
            p.setShader(null);
            p.setStyle(Paint.Style.FILL);
            p.setColor(col);
            r.set(l, t, l + w, t + h);
            c.drawRoundRect(r, k, k, p);
        }

        private void glass(Canvas c, float l, float t, float w, float h, float k) {
            rr(c, l, t + h * 0.02f, w, h, k, light ? 0x1F283C5A : 0x40000000);
            rr(c, l, t, w, h, k, light ? 0xD9F4F7FB : 0xC2283248);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, s * 0.7f));
            p.setShader(new LinearGradient(l, t, l + w, t + h, light ? 0xFFFFFFFF : 0xB3FFFFFF, light ? 0x80FFFFFF : 0x1AFFFFFF, Shader.TileMode.CLAMP));
            c.drawRoundRect(r, k, k, p);
            p.setShader(null);
            p.setStyle(Paint.Style.FILL);
        }

        /** Todo va a una imagen y se pinta con esquinas redondas (clipPath no sirve con la GPU antes de Android 4.3). */
        private void paint(Canvas c, int w, int h) {
            float u = portrait ? w / 600f : h / 600f;
            c.drawColor(base(light));
            int road = light ? 0xFFFFFFFF : 0xFF1F2D42, main = light ? 0xFFF7DDA8 : 0xFF2C3F5C, water = light ? 0xFFB3D0EA : 0xFF0A1C30;
            p.setStyle(Paint.Style.FILL);
            p.setColor(water);
            Path wt = new Path();
            wt.moveTo(0, h * 0.8f); wt.cubicTo(w * 0.25f, h * 0.68f, w * 0.4f, h * 0.9f, w * 0.65f, h * 0.76f); wt.lineTo(w, h * 0.72f); wt.lineTo(w, h); wt.lineTo(0, h); wt.close();
            c.drawPath(wt, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setColor(road);
            p.setStrokeWidth(7 * u);
            for (int i = 1; i < 8; i++) { c.drawLine(0, h * i / 8f, w, h * i / 8f, p); c.drawLine(w * i / 8f, 0, w * i / 8f, h, p); }
            p.setColor(main);
            p.setStrokeWidth(14 * u);
            c.drawLine(0, h * 0.42f, w, h * 0.42f, p);
            float cx = portrait ? w * 0.5f : w * 0.7f;
            c.drawLine(cx, 0, cx, h, p);
            int acc = Main.RED | 0xFF000000;
            p.setColor(acc);
            p.setStrokeWidth(9 * u);
            Path rt = new Path();
            rt.moveTo(cx, h * (portrait ? 0.36f : 0.62f)); rt.lineTo(cx, h * (portrait ? 0.2f : 0.42f)); rt.lineTo(cx - 150 * u, h * (portrait ? 0.2f : 0.42f)); rt.lineTo(cx - 150 * u, h * 0.1f);
            c.drawPath(rt, p);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFFFFFFFF);
            c.drawCircle(cx, h * (portrait ? 0.36f : 0.62f), 17 * u, p);
            p.setColor(acc);
            c.drawCircle(cx, h * (portrait ? 0.36f : 0.62f), 11 * u, p);
            int txt = text(light);
            int[] cols = {0xFF1AA25B, acc, 0xFF2F7CF6, 0xFFF2A516, 0xFF8B5CF6};
            if (cover == null) cover = sunset(160, acc);
            if (!portrait) {
                glass(c, 10 * u, 14 * u, 66 * u, h - 28 * u, 33 * u);
                rr(c, 24 * u, 36 * u, 38 * u, 11 * u, 5 * u, txt);
                for (int i = 0; i < 5; i++) { p.setColor(cols[i]); c.drawCircle(43 * u, (112 + 58 * i) * u, 22 * u, p); }
                p.setColor(off(light)); c.drawCircle(43 * u, h - 95 * u, 22 * u, p);
                glass(c, 86 * u, 14 * u, 330 * u, h - 28 * u, 34 * u);
                cov(c, 150 * u, 76 * u, 252 * u, 30 * u);
                rr(c, 150 * u, 352 * u, 190 * u, 17 * u, 8 * u, txt);
                rr(c, 150 * u, 382 * u, 120 * u, 11 * u, 5 * u, muted(light));
                wave(c, 150 * u, 424 * u, 252 * u, u, acc);
                play(c, 276 * u, 512 * u, u, acc);
                for (int i = 0; i < 5; i++) { p.setColor(i == 0 ? txt : muted(light)); c.drawCircle(118 * u, (102 + 54 * i) * u, 8 * u, p); }
                float sx = (430 * u + w - 14 * u) / 2 - 190 * u;
                glass(c, sx, 512 * u, 380 * u, 74 * u, 26 * u);
                bars(c, sx + 24 * u, 549 * u, 330 * u, u, acc, txt);
            } else {
                float ph = 376 * u, py = h - 84 * u - ph - 12 * u;
                glass(c, 14 * u, h - 84 * u, w - 28 * u, 72 * u, 36 * u);
                for (int i = 0; i < 5; i++) { p.setColor(cols[i]); c.drawCircle(w / 2 + (i - 2) * 72 * u, h - 48 * u, 25 * u, p); }
                glass(c, 14 * u, py, w - 28 * u, ph, 34 * u);
                cov(c, 34 * u, py + 76 * u, 160 * u, 24 * u);
                rr(c, 214 * u, py + 120 * u, 230 * u, 18 * u, 9 * u, txt);
                rr(c, 214 * u, py + 152 * u, 150 * u, 12 * u, 6 * u, muted(light));
                wave(c, 34 * u, py + 262 * u, w - 68 * u, u, acc);
                play(c, w / 2, py + 322 * u, u * 0.8f, acc);
                glass(c, w / 2 - 190 * u, py - 88 * u, 380 * u, 74 * u, 26 * u);
                bars(c, w / 2 - 166 * u, py - 51 * u, 330 * u, u, acc, txt);
            }
        }

        private void cov(Canvas c, float l, float t, float sz, float k) {
            BitmapShader sh = new BitmapShader(cover, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            Matrix m = new Matrix();
            m.setScale(sz / cover.getWidth(), sz / cover.getHeight());
            m.postTranslate(l, t);
            sh.setLocalMatrix(m);
            p.setShader(sh);
            r.set(l, t, l + sz, t + sz);
            c.drawRoundRect(r, k, k, p);
            p.setShader(null);
        }

        private void wave(Canvas c, float l, float y, float w, float u, int acc) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(6 * u);
            p.setColor(off(light));
            c.drawLine(l + w * 0.45f, y, l + w, y, p);
            p.setColor(acc);
            Path t = new Path();
            t.moveTo(l, y);
            for (float x = 0; x <= w * 0.45f; x += 3 * u) t.lineTo(l + x, y + 5 * u * (float) Math.sin(x / (22 * u) * 2 * Math.PI));
            c.drawPath(t, p);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFFFFFFFF);
            c.drawCircle(l + w * 0.45f, y, 9 * u, p);
        }

        private void play(Canvas c, float x, float y, float u, int acc) {
            p.setColor(acc);
            c.drawCircle(x, y, 40 * u, p);
            p.setColor(light ? 0x99FFFFFF : 0x33FFFFFF);
            c.drawCircle(x - 88 * u, y, 30 * u, p);
            c.drawCircle(x + 88 * u, y, 30 * u, p);
            p.setColor(0xFFFFFFFF);
            c.drawRect(x - 12 * u, y - 15 * u, x - 4 * u, y + 15 * u, p);
            c.drawRect(x + 4 * u, y - 15 * u, x + 12 * u, y + 15 * u, p);
        }

        private void bars(Canvas c, float l, float y, float w, float u, int acc, int txt) {
            int n = 24;
            for (int i = 0; i < n; i++) {
                float hh = (i == 13 ? 40 : i < 13 ? 26 : 14) * u, bw = 5 * u, x = l + i * (w - bw) / (n - 1);
                rr(c, x, y - hh / 2, bw, hh, bw / 2, i == 13 ? txt : i < 13 ? acc : off(light));
            }
        }

        @Override protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            if (bmp == null || bmp.getWidth() != w || bmp.getHeight() != h) {
                try { bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); } catch (Throwable e) { c.drawColor(base(light)); return; }
                paint(new Canvas(bmp), w, h);
            }
            float k = Math.min(w, h) * 0.06f;
            p.setShader(new BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFFFFFFFF);
            r.set(0, 0, w, h);
            c.drawRoundRect(r, k, k, p);
            p.setShader(null);
            if (selected) {
                float e = 1.5f * s;
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(3 * s);
                p.setColor(Main.RED);
                r.inset(e, e);
                c.drawRoundRect(r, k, k, p);
                p.setStyle(Paint.Style.FILL);
            }
        }
    }
}
