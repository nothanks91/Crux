package com.crux.launcher;

import android.annotation.TargetApi;
import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.RecordingCanvas;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.os.Build;
import android.view.View;

/**
 * Live GPU glass for Cristal (Android 12+). Kept in a separate class so RenderNode, RenderEffect,
 * and RuntimeShader are only loaded behind SDK_INT checks.
 */
@TargetApi(31)
final class CristalLive {
    private CristalLive() { }

    /** Records what the map draws. */
    static Object record(Cristal.Stage v, Object old) {
        RenderNode n = old instanceof RenderNode ? (RenderNode) old : new RenderNode("map");
        n.setPosition(0, 0, v.getWidth(), v.getHeight());
        RecordingCanvas c = n.beginRecording();
        try { v.kids(c); } finally { n.endRecording(); }
        return n;
    }

    static void draw(Canvas c, Object node) { c.drawRenderNode((RenderNode) node); }

    private static final float Q = 0.5f;      // glass computed at half resolution

    /** Per-glass cache: RenderNode and blur effect, rebuilt only when size/mode changes. */
    private static final class Holder {
        final RenderNode n = new RenderNode("glass");
        int w = -1, h = -1;
        boolean light;
    }

    /** Draws blurred map onto c (already clipped to glass); (dx, dy) is map origin from this view. */
    static Object glass(Canvas c, Object old, Object stage, float dx, float dy, int w, int h, float radius, float s, boolean light) {
        Holder o = old instanceof Holder ? (Holder) old : new Holder();
        int pad = Math.round(20 * s), nw = Math.round((w + 2 * pad) * Q), nh = Math.round((h + 2 * pad) * Q);
        if (o.w != w || o.h != h || o.light != light) {
            o.w = w; o.h = h; o.light = light;
            o.n.setPosition(0, 0, nw, nh);
            o.n.setRenderEffect(effect(nw, nh, pad * Q, radius * Q, s * Q));
        }
        RecordingCanvas r = o.n.beginRecording();
        try {
            r.scale(Q, Q);
            r.translate(pad + dx, pad + dy);
            r.drawRenderNode((RenderNode) stage);
        } finally { o.n.endRecording(); }
        c.save();
        c.translate(-pad, -pad);
        c.scale(1 / Q, 1 / Q);
        c.drawRenderNode(o.n);
        c.restore();
        return o;
    }

    private static RenderEffect effect(int w, int h, float pad, float radius, float k) {
        RenderEffect blur = RenderEffect.createBlurEffect(20 * k, 20 * k, Shader.TileMode.CLAMP);
        RenderEffect body = RenderEffect.createColorFilterEffect(Cristal.vivid(), blur);
        if (Build.VERSION.SDK_INT < 33) return body;
        try {
            return RenderEffect.createBlendModeEffect(body, lens(w, h, pad, radius, k), BlendMode.SRC_OVER);
        } catch (Throwable e) {
            Guard.log("Cristal: lens: " + e);
            return body;
        }
    }

    /** Edge refraction lens on Android 13+: bends the map inward slightly near glass edges. */
    private static final String LENS =
        "uniform shader content;\n"
        + "uniform float2 size;\n"
        + "uniform float pad;\n"
        + "uniform float rad;\n"
        + "uniform float band;\n"
        + "float sd(float2 p) {\n"
        + "  float2 q = abs(p) - (size * 0.5 - pad) + rad;\n"
        + "  return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - rad;\n"
        + "}\n"
        + "half4 main(float2 xy) {\n"
        + "  float2 p = xy - size * 0.5;\n"
        + "  float d = -sd(p);\n"
        + "  if (d < 0.0 || d > band) return half4(0.0);\n"
        + "  float2 n = float2(sd(p + float2(1.0, 0.0)) - sd(p - float2(1.0, 0.0)), sd(p + float2(0.0, 1.0)) - sd(p - float2(0.0, 1.0)));\n"
        + "  n = n / max(length(n), 0.001);\n"
        + "  float t = 1.0 - d / band;\n"
        + "  float bend = 1.0 - sqrt(max(0.0, 1.0 - t * t));\n"
        + "  half4 c = content.eval(xy - n * bend * band * 2.2);\n"
        + "  float a = t * t * 0.62;\n"
        + "  return half4(c.rgb * a, a);\n"
        + "}\n";

    @TargetApi(33)
    private static RenderEffect lens(int w, int h, float pad, float radius, float k) {
        RuntimeShader sh = new RuntimeShader(LENS);
        sh.setFloatUniform("size", (float) w, (float) h);
        sh.setFloatUniform("pad", pad);
        sh.setFloatUniform("rad", Math.min(radius, Math.min(w, h) * 0.5f - pad));
        sh.setFloatUniform("band", Math.min(16 * k, Math.min(w, h) * 0.25f));
        return RenderEffect.createRuntimeShaderEffect(sh, "content");
    }

    /** Transient blur during Cristal tab switches (0 = sharp). */
    static void fog(View v, float px) {
        v.setRenderEffect(px < 0.5f ? null : RenderEffect.createBlurEffect(px, px, Shader.TileMode.DECAL));
    }
}
