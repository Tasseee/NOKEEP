package de.nokepp.client.render;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;

/** 2D-Grundformen: Linien, Panels und Farboperationen. */
public final class RenderUtils {
    private static final float SUB = 8.0f;

    private RenderUtils() {}

    public static int alpha(int color, float a) {
        int base = color >>> 24;
        int out = Math.max(0, Math.min(255, Math.round(base * Math.max(0f, Math.min(1f, a)))));
        return (color & 0x00FFFFFF) | (out << 24);
    }

    public static int mix(int a, int b, float t) {
        t = Math.max(0f, Math.min(1f, t));
        int out = 0;
        for (int s = 0; s <= 24; s += 8) {
            int ca = (a >>> s) & 255, cb = (b >>> s) & 255;
            out |= (Math.round(ca + (cb - ca) * t) & 255) << s;
        }
        return out;
    }

    public static double time() {
        return (System.nanoTime() % 3_600_000_000_000L) / 1.0e9;
    }

    public static float wave(double speed) {
        return (float) (0.5 + 0.5 * Math.sin(time() * speed));
    }

    /** Zeichnet eine dünne, gedrehte GUI-Fläche mit Subpixel-Auflösung. */
    public static void line(DrawContext ctx, float x1, float y1, float x2, float y2, float width, int color) {
        float dx = x2 - x1, dy = y2 - y1;
        float len = (float) Math.hypot(dx, dy);
        if (!(len > 0.05f) || len > 8192f || (color >>> 24) == 0) return;

        double scale = Math.max(1.0, MinecraftClient.getInstance().getWindow().getScaleFactor());
        int h = Math.max(1, Math.round(Math.max(0.5f, width) * SUB));
        int l = Math.max(1, Math.round(len * SUB));
        int feather = Math.max(1, (int) Math.round(SUB / scale));
        int cap = h / 4;

        var matrices = ctx.getMatrices();
        matrices.pushMatrix();
        try {
            matrices.translate(x1, y1);
            matrices.rotate((float) Math.atan2(dy, dx));
            matrices.scale(1f / SUB, 1f / SUB);
            int top = -h / 2;
            ctx.fill(-cap, top, l + cap, top + h, color);
            int soft = alpha(color, 0.35f);
            ctx.fill(-cap, top - feather, l + cap, top, soft);
            ctx.fill(-cap, top + h, l + cap, top + h + feather, soft);
        } finally {
            matrices.popMatrix();
        }
    }

    public static void round(DrawContext ctx, int x1, int y1, int x2, int y2, int color) {
        if (x2 <= x1 || y2 <= y1) return;
        if (x2 - x1 < 5 || y2 - y1 < 5) { ctx.fill(x1, y1, x2, y2, color); return; }
        ctx.fill(x1 + 2, y1, x2 - 2, y1 + 1, color);
        ctx.fill(x1 + 1, y1 + 1, x2 - 1, y1 + 2, color);
        ctx.fill(x1, y1 + 2, x2, y2 - 2, color);
        ctx.fill(x1 + 1, y2 - 2, x2 - 1, y2 - 1, color);
        ctx.fill(x1 + 2, y2 - 1, x2 - 2, y2, color);
    }

    public static void panel(DrawContext ctx, int x, int y, int w, int h, int accent) {
        if (w <= 0 || h <= 0) return;
        round(ctx, x - 1, y, x + w + 1, y + h + 2, 0x30000000);
        round(ctx, x, y, x + w, y + h, 0xB80E0F16);
        if (accent != 0 && h > 6) ctx.fill(x, y + 3, x + 2, y + h - 3, accent);
    }
}
