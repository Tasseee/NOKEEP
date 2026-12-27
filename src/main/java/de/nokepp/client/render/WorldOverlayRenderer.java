package de.nokepp.client.render;

import de.nokepp.client.NokeppClient;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.util.math.Vec3d;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** 3D-Projektion und 2D-Zeichnung für Boxen, Glow, Tracer und Labels. */
public final class WorldOverlayRenderer {
    private static final int[][] EDGES = {{0,1},{2,3},{4,5},{6,7},{0,2},{1,3},{4,6},{5,7},{0,4},{1,5},{2,6},{3,7}};
    private WorldOverlayRenderer() {}

    private static NokeppClient.Config config() { return NokeppClient.INSTANCE.config; }

    public static float thickness() {
        var c = config();
        return Math.max(c.visuals.lineThickness, c.esp.lineWidth > 1 ? c.esp.lineWidth : 0f);
    }

    public static Vector3f[] corners(Vec3d min, double w, double h, double d) {
        Vector3f[] out = new Vector3f[8];
        int i = 0;
        for (int x = 0; x <= 1; x++) for (int y = 0; y <= 1; y++) for (int z = 0; z <= 1; z++)
            out[i++] = ProjectionUtils.view(new Vec3d(min.x + x * w, min.y + y * h, min.z + z * d));
        return out;
    }

    /** Bildschirmpunkte inkl. Near-Plane-Schnittpunkten einer Box. */
    private static List<float[]> screenHullPoints(Vector3f[] c) {
        List<float[]> pts = new ArrayList<>(20);
        for (Vector3f v : c) {
            float[] p = ProjectionUtils.pointView(v);
            if (p != null) pts.add(p);
        }
        for (int[] edge : EDGES) {
            Vector3f a = c[edge[0]], b = c[edge[1]];
            boolean af = ProjectionUtils.inFront(a), bf = ProjectionUtils.inFront(b);
            if (af == bf) continue;
            Vector3f front = af ? a : b, back = af ? b : a;
            float[] p = ProjectionUtils.pointView(ProjectionUtils.cut(front, back));
            if (p != null) pts.add(p);
        }
        return pts;
    }

    /** {minX,minY,maxX,maxY}; funktioniert auch, wenn die Box die Near Plane schneidet. */
    public static float[] bounds(Vector3f[] c) {
        List<float[]> pts = screenHullPoints(c);
        if (pts.size() < 3) return null;
        float[] b = {Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
        for (float[] p : pts) {
            b[0] = Math.min(b[0], p[0]); b[1] = Math.min(b[1], p[1]);
            b[2] = Math.max(b[2], p[0]); b[3] = Math.max(b[3], p[1]);
        }
        return b;
    }

    private static void edges(DrawContext ctx, Vector3f[] c, float width, int color, boolean cornersOnly) {
        float k = Math.max(0.05f, Math.min(0.5f, config().visuals.cornerLength));
        for (int[] e : EDGES) {
            Vector3f a = c[e[0]], b = c[e[1]];
            if (cornersOnly) {
                draw(ctx, a, new Vector3f(a).lerp(b, k), width, color);
                draw(ctx, b, new Vector3f(b).lerp(a, k), width, color);
            } else draw(ctx, a, b, width, color);
        }
    }

    private static void draw(DrawContext ctx, Vector3f a, Vector3f b, float width, int color) {
        float[] s = ProjectionUtils.segment(a, b);
        if (s != null) RenderUtils.line(ctx, s[0], s[1], s[2], s[3], width, color);
    }

    public static void box(DrawContext ctx, Vector3f[] c, int color, boolean cornersOnly) {
        var v = config().visuals;
        float t = thickness();
        if (v.glow && v.glowIntensity > 0f) {
            float g = v.glowIntensity * (0.8f + 0.2f * RenderUtils.wave(2.2));
            edges(ctx, c, t + 6f, RenderUtils.alpha(color, 0.05f * g), cornersOnly);
            edges(ctx, c, t + 3.5f, RenderUtils.alpha(color, 0.11f * g), cornersOnly);
            edges(ctx, c, t + 1.8f, RenderUtils.alpha(color, 0.24f * g), cornersOnly);
        }
        if (v.outline) edges(ctx, c, t + 1.2f, RenderUtils.alpha(0xFF080B12, v.outlineStrength), cornersOnly);
        edges(ctx, c, t, color, cornersOnly);
    }

    public static void fill(DrawContext ctx, Vector3f[] c, int color) {
        if ((color >>> 24) == 0) return;
        List<float[]> hull = hull(screenHullPoints(c));
        if (hull.size() < 3) return;

        float minY = Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        for (float[] p : hull) { minY = Math.min(minY, p[1]); maxY = Math.max(maxY, p[1]); }
        var window = MinecraftClient.getInstance().getWindow();
        int from = Math.max(0, Math.round(minY)), to = Math.min(window.getScaledHeight(), Math.round(maxY));
        if (to <= from) return;
        int step = Math.max(1, (to - from + 15) / 16); // höchstens ca. 16 Füllstreifen pro Box
        for (int y = from; y < to; y += step) {
            int bottom = Math.min(to, y + step);
            float scan = (y + bottom) * 0.5f, left = Float.MAX_VALUE, right = -Float.MAX_VALUE;
            for (int i = 0; i < hull.size(); i++) {
                float[] a = hull.get(i), b = hull.get((i + 1) % hull.size());
                if (scan < Math.min(a[1], b[1]) || scan > Math.max(a[1], b[1]) || Math.abs(a[1] - b[1]) < 1.0e-5f) continue;
                float x = a[0] + (scan - a[1]) / (b[1] - a[1]) * (b[0] - a[0]);
                left = Math.min(left, x); right = Math.max(right, x);
            }
            if (!Float.isFinite(left) || !Float.isFinite(right)) continue;
            int x1 = Math.max(0, Math.round(left)), x2 = Math.min(window.getScaledWidth(), Math.round(right));
            if (x2 > x1) ctx.fill(x1, y, x2, bottom, color);
        }
    }

    private static List<float[]> hull(List<float[]> pts) {
        if (pts.size() < 3) return pts;
        pts.sort(Comparator.<float[]>comparingDouble(p -> p[0]).thenComparingDouble(p -> p[1]));
        float[][] h = new float[pts.size() * 2][];
        int k = 0;
        for (float[] p : pts) {
            while (k >= 2 && cross(h[k - 2], h[k - 1], p) <= 0) k--;
            h[k++] = p;
        }
        for (int i = pts.size() - 2, low = k + 1; i >= 0; i--) {
            float[] p = pts.get(i);
            while (k >= low && cross(h[k - 2], h[k - 1], p) <= 0) k--;
            h[k++] = p;
        }
        List<float[]> out = new ArrayList<>(k);
        for (int i = 0; i < k - 1; i++) out.add(h[i]);
        return out;
    }

    private static float cross(float[] o, float[] a, float[] b) {
        return (a[0] - o[0]) * (b[1] - o[1]) - (a[1] - o[1]) * (b[0] - o[0]);
    }

    public static void shape(DrawContext ctx, Vector3f[] c, int color, boolean drawBox, boolean cornersOnly) {
        var v = config().visuals;
        if (v.glow && v.glowAlpha > 0f && v.glowIntensity > 0f)
            fill(ctx, c, RenderUtils.alpha(color, v.glowAlpha * v.glowIntensity));
        if (drawBox) box(ctx, c, color, cornersOnly);
    }

    public static void tracer(DrawContext ctx, Vec3d target, int color) {
        float[] end = ProjectionUtils.point(target);
        if (end == null) return;
        var window = MinecraftClient.getInstance().getWindow();
        int sw = window.getScaledWidth(), sh = window.getScaledHeight();
        if (end[0] < 0 || end[0] > sw || end[1] < 0 || end[1] > sh) return;
        var v = config().visuals;
        float x0 = sw * 0.5f, y0 = sh - 2f, dx = end[0] - x0, dy = end[1] - y0;
        float len = (float) Math.hypot(dx, dy);
        if (len < 2f) return;
        float bend = v.smoothTracers ? Math.min(40f, len * v.tracerCurvature) : 0f;
        float side = Math.max(-1f, Math.min(1f, dx / 40f));
        float cx = x0 + dx * 0.5f - dy / len * bend * -side;
        float cy = y0 + dy * 0.5f + dx / len * bend * -side;
        int segments = Math.max(20, Math.min(32, (int) (len / 8f)));
        float px = x0, py = y0;
        for (int i = 1; i <= segments; i++) {
            float t = i / (float) segments, u = 1f - t;
            float nx = u*u*x0 + 2f*u*t*cx + t*t*end[0];
            float ny = u*u*y0 + 2f*u*t*cy + t*t*end[1];
            int col = RenderUtils.alpha(RenderUtils.mix(color, color | 0x00FFFFFF, (1f - t) * 0.25f),
                    v.tracerAlpha * (0.2f + 0.8f * t));
            RenderUtils.line(ctx, px, py, nx, ny, thickness(), col);
            px = nx; py = ny;
        }
    }

    public static void pill(DrawContext ctx, String text, float centerX, float y, int accent) {
        var font = MinecraftClient.getInstance().textRenderer;
        int w = font.getWidth(text);
        int x = Math.round(centerX - w / 2f), top = Math.round(y) - 12;
        if (config().visuals.pillLabels) {
            RenderUtils.round(ctx, x - 4, top, x + w + 4, top + 12, 0xA60E0F16);
            ctx.fill(x - 1, top + 11, x + w + 1, top + 12, RenderUtils.alpha(accent, 0.8f));
        }
        ctx.drawTextWithShadow(font, text, x, top + 2, 0xFFFFFFFF);
    }

    public static void healthBar(DrawContext ctx, float[] b, float fraction) {
        fraction = Math.max(0f, Math.min(1f, fraction));
        int x = Math.round(b[2]) + 3, top = Math.round(b[1]), bottom = Math.round(b[3]);
        if (bottom - top < 4) return;
        int color = fraction < 0.5f ? RenderUtils.mix(0xFFEF4444, 0xFFFACC15, fraction * 2f)
                : RenderUtils.mix(0xFFFACC15, 0xFF22C55E, (fraction - 0.5f) * 2f);
        ctx.fill(x - 1, top - 1, x + 3, bottom + 1, 0xA0000000);
        ctx.fill(x, bottom - Math.round((bottom - top) * fraction), x + 2, bottom, color);
    }
}
