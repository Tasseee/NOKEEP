package de.nokepp.client.render;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;

/** Bildschirm-Elemente: Crosshair, Vignette, Watermark. */
public final class HudOverlayRenderer {
    private HudOverlayRenderer() {}

    public static void crosshair(DrawContext ctx, int accent) {
        var window = MinecraftClient.getInstance().getWindow();
        float cx = window.getScaledWidth() / 2f, cy = window.getScaledHeight() / 2f;
        float gap = 2.5f + RenderUtils.wave(3.0) * 1.5f, len = 4f;
        for (int pass = 0; pass < 2; pass++) {
            float w = pass == 0 ? 2f : 1f;
            int color = pass == 0 ? 0x90000000 : accent;
            RenderUtils.line(ctx, cx - gap - len, cy, cx - gap, cy, w, color);
            RenderUtils.line(ctx, cx + gap, cy, cx + gap + len, cy, w, color);
            RenderUtils.line(ctx, cx, cy - gap - len, cx, cy - gap, w, color);
            RenderUtils.line(ctx, cx, cy + gap, cx, cy + gap + len, w, color);
        }
        ctx.fill((int) cx - 1, (int) cy - 1, (int) cx + 1, (int) cy + 1, accent);
    }

    public static void vignette(DrawContext ctx, int color, int max, int depth) {
        var window = MinecraftClient.getInstance().getWindow();
        int w = window.getScaledWidth(), h = window.getScaledHeight();
        int rgb = color & 0x00FFFFFF;
        int safeDepth = Math.max(1, Math.min(depth, Math.min(w, h) / 2));
        for (int i = 0; i < safeDepth; i++) {
            float f = 1f - i / (float) safeDepth;
            int col = (Math.round(Math.max(0, Math.min(255, max)) * f * f) << 24) | rgb;
            ctx.fill(i, i, w - i, i + 1, col);
            ctx.fill(i, h - i - 1, w - i, h - i, col);
            ctx.fill(i, i + 1, i + 1, h - i - 1, col);
            ctx.fill(w - i - 1, i + 1, w - i, h - i - 1, col);
        }
    }

    public static void watermark(DrawContext ctx, String text, int accent) {
        var mc = MinecraftClient.getInstance();
        int textWidth = mc.textRenderer.getWidth(text);
        int x = (mc.getWindow().getScaledWidth() - textWidth) / 2;
        RenderUtils.panel(ctx, x - 7, 3, textWidth + 14, 15, 0);
        ctx.drawTextWithShadow(mc.textRenderer, text, x, 6,
                RenderUtils.mix(accent, 0xFFFFFFFF, RenderUtils.wave(1.6) * 0.6f));
        float shine = RenderUtils.wave(1.2) * Math.max(0, textWidth - 16);
        ctx.fill(x, 17, x + textWidth, 18, RenderUtils.alpha(accent, 0.35f));
        ctx.fill(x + (int) shine, 17, x + (int) shine + 16, 18, accent);
    }
}
