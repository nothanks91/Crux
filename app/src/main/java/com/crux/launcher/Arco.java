package com.crux.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;

/**
 * Tema gratis «Arco» (2.55, a partir del boceto de marcellomazzini en el issue #88, reestructurado con Andrés).
 * Arriba: la hora (del color de acento), la fecha, el clima, el saludo, Wi-Fi, Bluetooth y Ajustes. Una sola barra de
 * apps a un costado. En el centro, el velocímetro grande en arco; debajo, los mantenimientos (los más próximos
 * primero, se pasan con flechas) y el reproductor con la carátula y la línea de tiempo en ola. A la derecha, Android
 * Auto y CarPlay, el volumen y la foto del vehículo.
 *
 * La tarjeta del velocímetro se desliza: el mapa se abre en círculo desde la esquina donde queda el velocímetro chico
 * (que se puede arrastrar y cambiar de tamaño). Es el mismo LiveMapView, debajo de una máscara con un hueco que crece
 * (Cockpit.Mask), como en Sport Cockpit: nada se rearma mientras se anima.
 *
 * Android 4.1: sin clipPath ni desenfoques; los brillos son trazos y círculos con transparencia.
 */
final class Arco {
    private Arco() { }

    static final String ID = "arco";

    // ── colores (oscuro / claro) ──
    static int base(boolean l) { return l ? 0xFFEEF1F5 : 0xFF030405; }
    static int glass(boolean l) { return l ? 0xFFFFFFFF : 0xFF0E1115; }
    static int glassEdge(boolean l) { return l ? 0xFFD8DDE4 : 0xFF1D232B; }
    static int pill(boolean l) { return glass(l); }
    static int pillEdge(boolean l) { return glassEdge(l); }
    static int pillIcon(boolean l) { return l ? 0xFF1C2127 : 0xFFE9ECF0; }
    static int soft(boolean l) { return l ? 0x0F000000 : 0x14FFFFFF; }
    static int tile(boolean l) { return l ? 0xFFE7EBF0 : 0xFF1A1F26; }
    static int track(boolean l) { return l ? 0xFFDDE2E8 : 0xFF1E242C; }

    /** Fondo liso (como el boceto): todo el color lo pone el acento. */
    static void paint(Canvas c, float w, float h, boolean light, int accent) { c.drawColor(base(light)); }

    /** Texto oscuro sobre el acento cuando el acento es claro (amarillo, verde, turquesa, gris). */
    static int onAccent(int accent) {
        int r = (accent >> 16) & 255, g = (accent >> 8) & 255, b = accent & 255;
        return 0.299 * r + 0.587 * g + 0.114 * b > 150 ? 0xFF0B0D10 : 0xFFFFFFFF;
    }

    static int a(int c, float al) { return Aurora.a(c, Math.max(0f, Math.min(1f, al))); }

    // ── velocímetro ──

    /** Tamaño del dibujo (unidades del boceto): el arco, el número y las marcas caben en 572 × 250. */
    static final float GW = 572, GH = 250;
    /** Centro de la caja del velocímetro (lo que se ve cuando queda chico sobre el mapa) y su tamaño. */
    static final float BOX_CY = 127, BOX_W = 350, BOX_H = 245;

    /**
     * El velocímetro en arco (200°): la parte recorrida del color de acento; al acelerar, una estela de luz detrás de la
     * punta (al frenar, delante), más larga cuanto más brusco es el cambio; cada 20 km/h sale un anillo y el número da
     * un saltito; las marcas se encienden al pasar la punta. Se anima solo mientras algo se mueve.
     */
    static final class Gauge extends View {
        private int accent = 0xFF2F7CF6, text = 0xFFF2F4F7, muted = 0xFF8C95A3, track = 0xFF1E242C;
        private boolean light, mph, ok = true;
        private float target, v, acc, max = 200, g = 1;
        private int limit;
        private long last;
        private final float[] ringF = new float[8], ringAge = new float[8];
        private int ringN;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        private final Paint up = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        private final RectF oval = new RectF();
        private RadialGradient halo;
        private int haloKey = -1;
        private static final float[] TC = new float[21], TS = new float[21];
        static {
            for (int k = 0; k <= 20; k++) {
                double an = Math.toRadians(190 - 200 * k / 20.0);
                TC[k] = (float) Math.cos(an);
                TS[k] = (float) Math.sin(an);
            }
        }

        Gauge(Context c) {
            super(c);
            p.setStrokeCap(Paint.Cap.ROUND);
            tp.setTextAlign(Paint.Align.CENTER);
            tp.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            up.setTextAlign(Paint.Align.CENTER);
            up.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        }

        void setTheme(boolean light, int accent, int text, int muted, int track) {
            this.light = light; this.accent = accent; this.text = text; this.muted = muted; this.track = track;
            halo = null;
            invalidate();
        }

        void setUnit(boolean mph) { this.mph = mph; max = mph ? 130 : 200; invalidate(); }

        void setSpeed(float val, boolean ok) {
            this.ok = ok;
            target = ok ? Math.max(0, val) : 0;
            invalidate();
        }

        void setLimit(int l) { if (l != limit) { limit = l; invalidate(); } }

        /** Escala con la que se ve (1 = grande): chico sobre el mapa, la unidad crece para seguir leyéndose. */
        void setDisplayScale(float k) { if (Math.abs(k - g) > 0.001f) { g = Math.max(0.2f, k); invalidate(); } }

        /** Pruebas: la velocidad que se dibuja en este momento. */
        float shown() { return v; }

        private float px(float f, float r) { return 286 + r * (float) Math.cos(Math.toRadians(190 - 200 * f)); }
        private float py(float f, float r) { return 180 - r * (float) Math.sin(Math.toRadians(190 - 200 * f)); }

        @Override protected void onDraw(Canvas c) {
            float W = getWidth(), H = getHeight();
            if (W <= 0 || H <= 0) return;
            long now = SystemClock.uptimeMillis();
            float dt = last == 0 ? 0 : Math.min(0.1f, (now - last) / 1000f);
            last = now;
            float prev = v;
            v += (target - v) * Math.min(1f, dt * 3.2f);
            if (Math.abs(target - v) < 0.05f) v = target;
            float aNow = dt > 0 ? (v - prev) / dt : 0;
            acc = acc * 0.86f + aNow * 0.14f;
            if (Math.abs(acc) < 0.05f) acc = 0;
            // anillos: envejecen y sale uno al pasar cada 20 km/h subiendo
            int n = 0;
            for (int i = 0; i < ringN; i++) {
                float ag = ringAge[i] + dt / 0.85f;
                if (ag < 1) { ringF[n] = ringF[i]; ringAge[n] = ag; n++; }
            }
            ringN = n;
            if ((int) (v / 20) > (int) (prev / 20) && v > 1 && ringN < ringF.length) {
                ringF[ringN] = Math.min(1f, (int) (v / 20) * 20 / max);
                ringAge[ringN] = 0;
                ringN++;
            }

            float k = Math.min(W / GW, H / GH);
            c.save();
            c.translate((W - GW * k) / 2, (H - GH * k) / 2);
            c.scale(k, k);
            float cx = 286, cy = 180, R = 150, f = Math.max(0f, Math.min(1f, v / max));
            // halo del acento detrás del número (más fuerte cuanto más rápido)
            int hk = Math.round(f * 20);
            if (halo == null || hk != haloKey) {
                halo = new RadialGradient(cx, 176, 138, new int[]{a(accent, (light ? 0.05f : 0.07f) + 0.26f * hk / 20f), a(accent, 0)},
                    null, Shader.TileMode.CLAMP);
                haloKey = hk;
            }
            p.setStyle(Paint.Style.FILL);
            p.setShader(halo);
            c.drawCircle(cx, 176, 138, p);
            p.setShader(null);
            // marcas
            p.setStyle(Paint.Style.STROKE);
            for (int i = 0; i <= 20; i++) {
                float fk = i / 20f, near = Math.max(0f, 1 - Math.abs(fk - f) * 14);
                boolean lit = fk <= f + 0.0001f;
                float r1 = R + 15, r2 = R + (i % 2 == 0 ? 25 : 21);
                p.setStrokeWidth(i % 2 == 0 ? 3 : 2);
                p.setColor(lit ? a(accent, 0.6f + 0.4f * near) : a(muted, 0.28f + 0.3f * near));
                c.drawLine(cx + r1 * TC[i], cy - r1 * TS[i], cx + r2 * TC[i], cy - r2 * TS[i], p);
            }
            // pista y recorrido
            oval.set(cx - R, cy - R, cx + R, cy + R);
            p.setStrokeWidth(18);
            p.setColor(track);
            c.drawArc(oval, 170, 200, false, p);
            if (f > 0.002f) {
                p.setColor(a(accent, 0.92f));
                c.drawArc(oval, 170, 200 * f, false, p);
            }
            // estela: detrás de la punta al acelerar, delante al frenar
            float mag = Math.min(1f, Math.abs(acc) / 10f);
            if (Math.abs(acc) > 0.6f && v > 0.5f) {
                float len = 0.015f + 0.11f * mag, from = acc > 0 ? f - len : f;
                p.setStrokeCap(Paint.Cap.BUTT);
                for (int i = 0; i < 8; i++) {
                    float fa = Math.max(0f, from + len * i / 8f), fb = Math.min(1f, from + len * (i + 1) / 8f);
                    if (fb - fa < 0.0005f) continue;
                    float toHead = acc > 0 ? (i + 1) / 8f : 1 - i / 8f;
                    float op = 0.12f + 0.75f * toHead * toHead * (0.4f + 0.6f * mag);
                    float st = 170 + 200 * fa, sw = 200 * (fb - fa);
                    p.setStrokeWidth(36); p.setColor(a(accent, op * 0.16f)); c.drawArc(oval, st, sw, false, p);
                    p.setStrokeWidth(26); p.setColor(a(accent, op * 0.32f)); c.drawArc(oval, st, sw, false, p);
                    p.setStrokeWidth(6); p.setColor(a(light ? accent : 0xFFFFFFFF, op)); c.drawArc(oval, st, sw, false, p);
                }
                p.setStrokeCap(Paint.Cap.ROUND);
            }
            // anillos
            p.setStrokeWidth(3);
            float lastAge = -1;
            for (int i = 0; i < ringN; i++) {
                p.setColor(a(accent, (1 - ringAge[i]) * 0.85f));
                c.drawCircle(px(ringF[i], R), py(ringF[i], R), 11 + ringAge[i] * 40, p);
                lastAge = ringAge[i];
            }
            // la punta
            float hx = px(f, R), hy = py(f, R), gr = 12 + 10 * mag + 6 * f, go = 0.45f + 0.4f * f;
            p.setStyle(Paint.Style.FILL);
            p.setColor(a(accent, go * 0.22f)); c.drawCircle(hx, hy, gr, p);
            p.setColor(a(accent, go * 0.38f)); c.drawCircle(hx, hy, gr * 0.7f, p);
            p.setColor(a(accent, go * 0.6f)); c.drawCircle(hx, hy, gr * 0.48f, p);
            p.setColor(0xFFFFFFFF);
            c.drawCircle(hx, hy, 8, p);
            // número y unidad
            String t = ok ? String.valueOf(Math.round(v < 0.5f ? 0 : v)) : "--";
            float sc = lastAge >= 0 ? 1 + 0.07f * (1 - lastAge) : 1;
            tp.setTextSize(Math.max(108, 30 / g));
            tp.setColor(ok ? text : muted);
            c.save();
            c.scale(sc, sc, cx, 168);
            c.drawText(t, cx, 204, tp);
            c.restore();
            up.setTextSize(Math.max(24, 13 / g));
            up.setColor(muted);
            c.drawText(mph ? "mph" : "km/h", cx, 242, up);
            // límite de la vía
            if (limit > 0) {
                float lx = cx + 116, ly = 222, lr = 20;
                boolean over = ok && v > limit + 0.5f;
                p.setStyle(Paint.Style.FILL);
                p.setColor(over ? 0xFFD92B2B : 0xFFFDFDFE);
                c.drawCircle(lx, ly, lr, p);
                if (!over) {
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(4);
                    p.setColor(0xFFD92B2B);
                    c.drawCircle(lx, ly, lr - 2, p);
                }
                up.setTextSize(limit >= 100 ? 15 : 17);
                up.setColor(over ? 0xFFFFFFFF : 0xFF15171B);
                up.setFakeBoldText(true);
                c.drawText(String.valueOf(limit), lx, ly + 6, up);
                up.setFakeBoldText(false);
            }
            c.restore();
            boolean busy = Math.abs(target - v) > 0.05f || Math.abs(acc) > 0.3f || ringN > 0;
            if (busy && isShown()) {
                if (Build.VERSION.SDK_INT >= 21) postInvalidateOnAnimation(); else postInvalidateDelayed(33);
            } else last = 0;
        }
    }

    /** La onda del color de acento que barre la tarjeta mientras se abre o se cierra el mapa. */
    static final class Ring extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float cx, cy, r, al;
        private final int accent;
        private final float k;

        Ring(Context c, float s, int accent) {
            super(c);
            k = s;
            this.accent = accent;
            p.setStyle(Paint.Style.STROKE);
        }

        void set(float cx, float cy, float r, float al) {
            this.cx = cx; this.cy = cy; this.r = r; this.al = al;
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            if (al <= 0.01f || r <= 1) return;
            p.setStrokeWidth(16 * k); p.setColor(a(accent, al * 0.10f)); c.drawCircle(cx, cy, r, p);
            p.setStrokeWidth(8 * k); p.setColor(a(accent, al * 0.25f)); c.drawCircle(cx, cy, r, p);
            p.setStrokeWidth(3 * k); p.setColor(a(accent, al * 0.9f)); c.drawCircle(cx, cy, r, p);
        }
    }

    /**
     * El fondo del velocímetro chico sobre el mapa: vidrio oscuro (o claro) con los puntitos para moverlo arriba a la
     * derecha y la agarradera para cambiarle el tamaño abajo a la derecha.
     */
    static final class Mini extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final boolean light;
        private final int accent, muted;
        private final float k;

        Mini(Context c, float s, boolean light, int accent, int muted) {
            super(c);
            k = s;
            this.light = light;
            this.accent = accent;
            this.muted = muted;
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float rad = 20 * k;
            p.setStyle(Paint.Style.FILL);
            if (light) {
                for (int i = 3; i >= 0; i--) {
                    float gg = (i + 1) * 1.4f * k;
                    p.setColor(a(0xFF1C2230, 0.03f + (3 - i) * 0.01f));
                    r.set(gg * 0.2f, gg * 0.6f, w - gg * 0.2f, h);
                    c.drawRoundRect(r, rad, rad, p);
                }
            }
            r.set(4 * k, 2 * k, w - 4 * k, h - 6 * k);
            p.setColor(light ? 0xEEFFFFFF : 0xE00A0C0F);
            c.drawRoundRect(r, rad, rad, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, k));
            p.setColor(light ? 0xFFD8DDE4 : 0xFF262C35);
            c.drawRoundRect(r, rad, rad, p);
            // puntitos para moverlo
            p.setStyle(Paint.Style.FILL);
            p.setColor(a(muted, 0.9f));
            float gx = r.right - 18 * k, gy = r.top + 12 * k;
            for (int i = 0; i < 2; i++) for (int j = 0; j < 3; j++) c.drawCircle(gx + i * 6 * k, gy + j * 6 * k, 1.6f * k, p);
            // agarradera del tamaño: un círculo del acento con dos flechitas en diagonal
            float hr = 13 * k, hx = r.right - hr - 3 * k, hy = r.bottom - hr - 3 * k;
            p.setColor(a(accent, light ? 0.16f : 0.22f));
            c.drawCircle(hx, hy, hr, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2.2f * k);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(accent);
            float d = 5 * k;
            c.drawLine(hx - d, hy + d, hx + d, hy - d, p);
            c.drawLine(hx + d, hy - d, hx + d - 4 * k, hy - d, p);
            c.drawLine(hx + d, hy - d, hx + d, hy - d + 4 * k, p);
            c.drawLine(hx - d, hy + d, hx - d + 4 * k, hy + d, p);
            c.drawLine(hx - d, hy + d, hx - d, hy + d - 4 * k, p);
        }

        /** ¿El toque (px de esta vista) cae en la agarradera del tamaño? */
        boolean onGrip(float x, float y) { return x > getWidth() - 40 * k && y > getHeight() - 40 * k; }
    }

    /**
     * La foto de Tu vehículo (o, sin foto, el carro de Carbono acostado) con un brillo del acento debajo. Se pinta una
     * vez al tamaño de la vista.
     */
    static final class Car extends View {
        private final Bitmap photo;
        private final boolean cut, light;
        private final String color;
        private final int accent;
        private Bitmap frame;

        Car(Context c, Bitmap photo, boolean cut, String carbColor, boolean light, int accent) {
            super(c);
            this.photo = photo;
            this.cut = cut;
            this.color = carbColor;
            this.light = light;
            this.accent = accent;
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            if (frame != null) { frame.recycle(); frame = null; }
            if (w <= 0 || h <= 0) return;
            try {
                frame = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                Canvas cv = new Canvas(frame);
                Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
                RectF box = new RectF();
                if (photo == null) {
                    // el carro de Carbono visto desde arriba, acostado con el frente a la derecha
                    float L = Math.min(w * 0.94f, h * 0.86f / 0.52f), S = L * 0.52f;
                    Bitmap car = Carbono.carBitmap(getContext(), color, Math.round(S), Math.round(L));
                    box.set((w - L) / 2, (h - S) / 2, (w + L) / 2, (h + S) / 2);
                    glow(cv, p, box);
                    p.setColor(0xFFFFFFFF);   // glow deja el pincel casi transparente: el carro va entero
                    if (car != null) {
                        Matrix m = new Matrix();
                        m.postRotate(90, car.getWidth() / 2f, car.getHeight() / 2f);
                        m.postTranslate(w / 2f - car.getWidth() / 2f, h / 2f - car.getHeight() / 2f);
                        cv.drawBitmap(car, m, p);
                    }
                } else {
                    float sc = Math.min(w / (float) photo.getWidth(), h / (float) photo.getHeight());
                    float pw = photo.getWidth() * sc, ph = photo.getHeight() * sc;
                    box.set((w - pw) / 2, (h - ph) / 2, (w + pw) / 2, (h + ph) / 2);
                    if (cut) glow(cv, p, box);
                    p.setColor(0xFFFFFFFF);
                    cv.drawBitmap(photo, null, box, p);
                }
            } catch (Throwable e) {
                frame = null;
            }
        }

        /** Brillo (oscuro) o sombra (claro) debajo del carro: óvalos cada vez más chicos y más fuertes. */
        private void glow(Canvas cv, Paint p, RectF box) {
            int col = light ? 0xFF1C2230 : accent;
            RectF o = new RectF();
            for (int i = 0; i < 7; i++) {
                float t = i / 6f, gx = box.width() * (0.56f - 0.16f * t), gy = box.height() * (0.26f - 0.1f * t);
                float cy = box.bottom - box.height() * 0.08f;
                o.set(box.centerX() - gx, cy - gy, box.centerX() + gx, cy + gy);
                p.setColor(a(col, (light ? 0.03f : 0.035f) + t * (light ? 0.02f : 0.025f)));
                cv.drawOval(o, p);
            }
        }

        @Override protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            if (frame != null) { frame.recycle(); frame = null; }
        }

        @Override protected void onDraw(Canvas c) { if (frame != null) c.drawBitmap(frame, 0, 0, null); }
    }

    /** Barrita (volumen y mantenimientos). */
    static final class Bar extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private int trackC, fillC;
        private float f;

        Bar(Context c, int track, int fill) { super(c); trackC = track; fillC = fill; }

        void set(float v) { v = Math.max(0f, Math.min(1f, v)); if (Math.abs(v - f) > 0.001f) { f = v; invalidate(); } }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), rad = h / 2;
            p.setColor(trackC);
            r.set(0, 0, w, h);
            c.drawRoundRect(r, rad, rad, p);
            if (f > 0) {
                p.setColor(fillC);
                r.set(0, 0, Math.max(h, w * f), h);
                c.drawRoundRect(r, rad, rad, p);
            }
        }
    }

    /** Miniatura para Personalización. */
    static final class Thumb extends View {
        final boolean portrait, light;
        boolean selected;
        private final float s;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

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

        private void rr(Canvas c, float l, float t, float rt, float b, float rad, int color) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(color);
            r.set(l, t, rt, b);
            c.drawRoundRect(r, rad, rad, p);
        }

        @Override protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float u = portrait ? w : h, rad = u * 0.06f, crad = u * 0.03f;
            rr(c, 0, 0, w, h, rad, base(light));
            int text = light ? 0xFF15171B : 0xFFF2F3F5, muted = light ? 0xFF7A7F88 : 0xFF7E838C, acc = Main.RED, card = glass(light);
            float pad = u * 0.035f, gap = u * 0.028f, topH = u * 0.07f;
            // barra de arriba: la hora del acento a la izquierda, íconos a la derecha
            rr(c, pad, pad + topH * 0.15f, pad + u * 0.12f, pad + topH * 0.8f, topH * 0.2f, acc);
            rr(c, pad + u * 0.15f, pad + topH * 0.35f, pad + u * 0.27f, pad + topH * 0.6f, topH * 0.12f, a(muted, 0.8f));
            for (int i = 0; i < 3; i++) {
                p.setColor(a(muted, 0.9f));
                c.drawCircle(w - pad - u * 0.02f - i * u * 0.05f, pad + topH * 0.5f, u * 0.012f, p);
            }
            float top = pad + topH + gap * 0.5f, bottom = h - pad, x0 = pad, x1 = w - pad;
            if (!portrait) {
                float rw = u * 0.12f;
                rr(c, pad, top, pad + rw, bottom, rw / 2, card);
                for (int i = 0; i < 6; i++) {
                    p.setColor(i == 0 ? acc : a(text, 0.6f));
                    c.drawCircle(pad + rw / 2, top + (bottom - top) * (i + 0.5f) / 6f, rw * 0.14f, p);
                }
                x0 = pad + rw + gap;
                float colW = (x1 - x0) * 0.34f, cx1 = x1 - colW - gap;
                center(c, x0, top, cx1, bottom, crad, text, muted, acc, card);
                right(c, cx1 + gap, top, x1, bottom, crad, text, muted, acc, card);
            } else {
                float dockH = u * 0.12f;
                rr(c, pad, bottom - dockH, x1, bottom, crad, card);
                for (int i = 0; i < 6; i++) {
                    p.setColor(i == 0 ? acc : a(text, 0.6f));
                    c.drawCircle(pad + (x1 - pad) * (i + 0.5f) / 6f, bottom - dockH / 2, dockH * 0.16f, p);
                }
                float b2 = bottom - dockH - gap, split = top + (b2 - top) * 0.7f;
                center(c, x0, top, x1, split, crad, text, muted, acc, card);
                right(c, x0, split + gap, x1, b2, crad, text, muted, acc, card);
            }
            if (selected) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(2.5f * s);
                p.setColor(Main.RED);
                r.set(1.25f * s, 1.25f * s, w - 1.25f * s, h - 1.25f * s);
                c.drawRoundRect(r, rad, rad, p);
                p.setStyle(Paint.Style.FILL);
            }
        }

        /** El velocímetro en arco, dos mantenimientos y el reproductor. */
        private void center(Canvas c, float l, float t, float rt, float b, float rad, int text, int muted, int acc, int card) {
            float hh = b - t, gh = hh * 0.5f, cx = (l + rt) / 2, R = Math.min(gh * 0.62f, (rt - l) * 0.28f), cy = t + gh * 0.7f;
            r.set(cx - R, cy - R, cx + R, cy + R);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(Math.max(2f, R * 0.12f));
            p.setColor(track(light));
            c.drawArc(r, 170, 200, false, p);
            p.setColor(acc);
            c.drawArc(r, 170, 80, false, p);
            p.setStyle(Paint.Style.FILL);
            rr(c, cx - R * 0.32f, cy - R * 0.32f, cx + R * 0.32f, cy + R * 0.08f, R * 0.06f, text);
            float my = t + gh + hh * 0.04f, mh = hh * 0.16f, aw = mh * 0.45f;
            p.setColor(a(muted, 0.7f));
            c.drawCircle(l + aw / 2, my + mh / 2, aw / 2, p);
            c.drawCircle(rt - aw / 2, my + mh / 2, aw / 2, p);
            float cl = l + aw + mh * 0.2f, cr = rt - aw - mh * 0.2f, cw = (cr - cl - mh * 0.2f) / 2;
            for (int i = 0; i < 2; i++) {
                float x = cl + i * (cw + mh * 0.2f);
                rr(c, x, my, x + cw, my + mh, rad, card);
                rr(c, x + cw * 0.1f, my + mh * 0.25f, x + cw * 0.6f, my + mh * 0.4f, mh * 0.06f, a(text, 0.8f));
                rr(c, x + cw * 0.1f, my + mh * 0.52f, x + cw * 0.45f, my + mh * 0.7f, mh * 0.06f, acc);
            }
            float py = my + mh + hh * 0.04f;
            rr(c, l, py, rt, b, rad, card);
            float ph = b - py, d = ph * 0.6f;
            rr(c, l + ph * 0.15f, py + (ph - d) / 2, l + ph * 0.15f + d, py + (ph + d) / 2, d * 0.18f, acc);
            float tx = l + ph * 0.3f + d;
            rr(c, tx, py + ph * 0.25f, tx + (rt - tx) * 0.35f, py + ph * 0.38f, ph * 0.05f, a(text, 0.9f));
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1.5f, ph * 0.04f));
            p.setColor(acc);
            float wy = py + ph * 0.68f, ww = (rt - tx) * 0.5f;
            android.graphics.Path wave = new android.graphics.Path();
            for (int i = 0; i <= 24; i++) {
                float x = tx + ww * i / 24f, y = wy + ph * 0.05f * (float) Math.sin(i * Math.PI / 3);
                if (i == 0) wave.moveTo(x, y); else wave.lineTo(x, y);
            }
            c.drawPath(wave, p);
            p.setColor(a(muted, 0.5f));
            c.drawLine(tx + ww, wy, rt - ph * 0.15f, wy, p);
            p.setStyle(Paint.Style.FILL);
        }

        /** Android Auto (del acento), el volumen y el carro. */
        private void right(Canvas c, float l, float t, float rt, float b, float rad, int text, int muted, int acc, int card) {
            float hh = b - t, ch = hh * 0.3f;
            rr(c, l, t, rt, t + ch, rad, card);
            float bh = ch * 0.3f;
            rr(c, l + ch * 0.1f, t + ch * 0.22f, rt - ch * 0.1f, t + ch * 0.22f + bh, bh * 0.3f, acc);
            rr(c, l + ch * 0.1f, t + ch * 0.6f, rt - ch * 0.1f, t + ch * 0.6f + bh, bh * 0.3f, tile(light));
            float vy = t + ch + hh * 0.04f, vh = hh * 0.1f;
            rr(c, l, vy, rt, vy + vh, rad, card);
            rr(c, l + vh * 0.8f, vy + vh * 0.42f, rt - vh * 0.8f, vy + vh * 0.58f, vh * 0.1f, track(light));
            rr(c, l + vh * 0.8f, vy + vh * 0.42f, l + (rt - l) * 0.5f, vy + vh * 0.58f, vh * 0.1f, acc);
            float cy0 = vy + vh + hh * 0.04f;
            rr(c, l, cy0, rt, b, rad, card);
            float cw = (rt - l) * 0.7f, chh = (b - cy0) * 0.32f, ccx = (l + rt) / 2, ccy = cy0 + (b - cy0) * 0.58f;
            p.setColor(a(acc, 0.18f));
            r.set(ccx - cw * 0.55f, ccy + chh * 0.1f, ccx + cw * 0.55f, ccy + chh * 0.8f);
            c.drawOval(r, p);
            rr(c, ccx - cw / 2, ccy - chh / 2, ccx + cw / 2, ccy + chh / 2, chh * 0.45f, light ? 0xFFB9BEC6 : 0xFFC9CDD3);
            rr(c, ccx - cw * 0.12f, ccy - chh * 0.36f, ccx + cw * 0.22f, ccy + chh * 0.36f, chh * 0.2f, 0xFF2A2E35);
        }
    }
}
