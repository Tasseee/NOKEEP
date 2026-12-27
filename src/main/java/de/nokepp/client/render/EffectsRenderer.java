package de.nokepp.client.render;

import de.nokepp.client.NokeppClient;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.entity.Entity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.Vec3d;

import java.util.*;

/** Clientseitige Effekte: Treffer, Damage-Zahlen, Kill-Animation, Radar und Item-ESP. */
public final class EffectsRenderer {
    private static final double KILL_TIME = 1.4;

    private record Spark(Vec3d origin, Vec3d velocity, double born, double life, int color) {}
    private record Number(Vec3d pos, String text, double born) {}
    private record Kill(Vec3d pos, double width, double height, double born, String name, int streak) {}
    private record Ring(Vec3d pos, double born) {}
    private record Point(Vec3d pos, double born) {}

    private final Random random = new Random();
    private final List<Spark> sparks = new ArrayList<>();
    private final List<Number> numbers = new ArrayList<>();
    private final List<Kill> kills = new ArrayList<>();
    private final List<Ring> rings = new ArrayList<>();
    private final Deque<Point> trail = new ArrayDeque<>();

    private Object world;
    private LivingEntity target;
    private float lastHealth, shownHealth = 1f;
    private double lastAttack = -100, hitMarker = -100, lastKill = -100;
    private int streak;
    private boolean wasOnGround;

    private static NokeppClient.Config config() { return NokeppClient.INSTANCE.config; }

    private void reset() {
        sparks.clear(); numbers.clear(); kills.clear(); rings.clear(); trail.clear();
        target = null; streak = 0; wasOnGround = false;
        lastAttack = hitMarker = -100;
    }

    /** Wird bei einem eigenen Angriff aufgerufen. */
    public void attack(Entity entity) {
        if (!(entity instanceof LivingEntity living) || living.isDead()) return;
        double now = RenderUtils.time();
        if (living != target) shownHealth = living.getHealth() / Math.max(1f, living.getMaxHealth());
        target = living;
        lastHealth = living.getHealth();
        lastAttack = hitMarker = now;
        if (!config().fx.hitParticles) return;
        Vec3d center = new Vec3d(living.getX(), living.getY() + living.getHeight() * 0.6, living.getZ());
        burst(center, 12, 2.6, 0.55, config().themeColor());
    }

    private void burst(Vec3d origin, int count, double speed, double life, int color) {
        double now = RenderUtils.time();
        for (int i = 0; i < count && sparks.size() < 240; i++) {
            double yaw = random.nextDouble() * Math.PI * 2;
            double up = random.nextDouble() * 1.4 - 0.4;
            double s = speed * (0.5 + random.nextDouble() * 0.5);
            sparks.add(new Spark(origin,
                    new Vec3d(Math.cos(yaw) * s, up * s, Math.sin(yaw) * s),
                    now, life, RenderUtils.mix(color, 0xFFFFFFFF, random.nextFloat() * 0.5f)));
        }
    }

    public void tick() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world != world) { world = mc.world; reset(); }
        if (mc.player == null || mc.world == null) return;
        double now = RenderUtils.time();

        if (target != null) {
            if (target.isRemoved()) {
                target = null;
            } else {
                float health = target.getHealth();
                if (health < lastHealth - 0.05f && now - lastAttack < 2 && config().fx.damageNumbers) {
                    Vec3d p = new Vec3d(target.getX() + random.nextDouble() * 0.6 - 0.3,
                            target.getY() + target.getHeight(), target.getZ() + random.nextDouble() * 0.6 - 0.3);
                    numbers.add(new Number(p, String.format(Locale.ROOT, "-%.1f", lastHealth - health), now));
                    if (numbers.size() > 40) numbers.remove(0);
                }
                lastHealth = health;
                if (target.isDead() && now - lastAttack < 5) {
                    onKill(target, now);
                    target = null;
                } else if (now - lastAttack > 5 || !target.isAlive()) {
                    target = null;
                }
            }
        }

        boolean onGround = mc.player.isOnGround();
        if (config().fx.jumpCircle && wasOnGround && !onGround && mc.player.getVelocity().y > 0) {
            rings.add(new Ring(new Vec3d(mc.player.getX(), mc.player.getY() + 0.02, mc.player.getZ()), now));
        }
        wasOnGround = onGround;

        if (config().fx.trail) {
            Vec3d p = new Vec3d(mc.player.getX(), mc.player.getY() + 0.1, mc.player.getZ());
            Point last = trail.peekLast();
            if (last == null || last.pos().squaredDistanceTo(p) > 0.01) trail.addLast(new Point(p, now));
        }
        while (!trail.isEmpty() && (now - trail.peekFirst().born() > 1.2 || trail.size() > 30)) trail.removeFirst();
    }

    private void onKill(LivingEntity victim, double now) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (!config().visuals.killEffects) return;
        streak = now - lastKill < 15 ? streak + 1 : 1;
        lastKill = now;
        Vec3d pos = new Vec3d(victim.getX(), victim.getY(), victim.getZ());
        kills.add(new Kill(pos, victim.getWidth(), victim.getHeight(), now,
                victim.getName().getString(), streak));
        if (kills.size() > 8) kills.remove(0);
        burst(pos.add(0, victim.getHeight() * 0.5, 0), 70, 5.0, 1.2, config().themeColor());
        mc.world.playSound(mc.player, pos.x, pos.y, pos.z, SoundEvents.ENTITY_PLAYER_LEVELUP,
                net.minecraft.sound.SoundCategory.PLAYERS, 0.65f, 1.25f);
    }

    private static void circle(DrawContext ctx, Vec3d center, double radius, float width, int color) {
        var prev = ProjectionUtils.view(center.add(radius, 0, 0));
        for (int i = 1; i <= 32; i++) {
            double a = i * Math.PI / 16;
            var next = ProjectionUtils.view(center.add(Math.cos(a) * radius, 0, Math.sin(a) * radius));
            float[] s = ProjectionUtils.segment(prev, next);
            if (s != null) RenderUtils.line(ctx, s[0], s[1], s[2], s[3], width, color);
            prev = next;
        }
    }

    private static void worldLine(DrawContext ctx, Vec3d a, Vec3d b, float width, int color) {
        float[] s = ProjectionUtils.segment(ProjectionUtils.view(a), ProjectionUtils.view(b));
        if (s != null) RenderUtils.line(ctx, s[0], s[1], s[2], s[3], width, color);
    }

    private static void glowCircle(DrawContext ctx, Vec3d center, double radius, int color) {
        circle(ctx, center, radius, 5f, RenderUtils.alpha(color, 0.18f));
        circle(ctx, center, radius, 1.4f, color);
    }

    public void render(DrawContext ctx) {
        MinecraftClient mc = MinecraftClient.getInstance();
        var fx = config().fx;
        double now = RenderUtils.time();
        int accent = config().themeColor();
        sparks.removeIf(s -> now - s.born() > s.life());
        numbers.removeIf(n -> now - n.born() > 1.0);
        kills.removeIf(k -> now - k.born() > KILL_TIME);
        rings.removeIf(r -> now - r.born() > 0.8);

        Vec3d previous = null;
        for (Point p : trail) {
            float fade = (float) Math.max(0, 1 - (now - p.born()) / 1.2);
            if (previous != null && fx.trail)
                worldLine(ctx, previous, p.pos(), 1f + 2f * fade, RenderUtils.alpha(accent, fade));
            previous = p.pos();
        }
        for (Ring r : rings) {
            float t = (float) ((now - r.born()) / 0.8);
            glowCircle(ctx, r.pos(), 0.3 + 1.1 * (1 - Math.pow(1 - t, 3)),
                    RenderUtils.alpha(accent, 1 - t));
        }
        if (fx.chinaHat) renderHat(ctx, accent);
        for (Kill k : kills) renderKill(ctx, k, now, accent);

        for (Spark s : sparks) {
            double t = now - s.born();
            Vec3d a = sparkPos(s, t), b = sparkPos(s, Math.max(0, t - 0.06));
            float fade = (float) Math.max(0, 1 - t / s.life());
            worldLine(ctx, b, a, 1.6f, RenderUtils.alpha(s.color(), fade));
        }
        for (Number n : numbers) {
            float t = (float) (now - n.born());
            float[] p = ProjectionUtils.point(n.pos().add(0, t * 0.9, 0));
            if (p != null) ctx.drawTextWithShadow(mc.textRenderer, n.text(), (int) p[0] - 8, (int) p[1],
                    RenderUtils.alpha(0xFFFF6B6B, Math.max(0.05f, 1 - t)));
        }

        renderHitMarker(ctx, now);
        if (fx.targetHud && target != null && target.isAlive()) renderTargetHud(ctx);
        if (fx.radar) renderRadar(ctx, accent);
    }

    private static Vec3d sparkPos(Spark s, double t) {
        return s.origin().add(s.velocity().x * t,
                s.velocity().y * t - 4.0 * t * t, s.velocity().z * t);
    }

    private void renderKill(DrawContext ctx, Kill k, double now, int accent) {
        MinecraftClient mc = MinecraftClient.getInstance();
        float t = (float) ((now - k.born()) / KILL_TIME), fade = 1 - t;
        float ease = (float) (1 - Math.pow(1 - t, 3));
        int color = RenderUtils.alpha(accent, fade);

        glowCircle(ctx, k.pos().add(0, 0.05, 0), 0.3 + ease * 3.0, color);
        if (t > 0.15f) glowCircle(ctx, k.pos().add(0, 0.05, 0),
                0.2 + (ease - 0.3) * 2.2, color);
        for (int i = 0; i < 3; i++)
            glowCircle(ctx, k.pos().add(0, ease * (1.2 + i * 0.8), 0), 0.7 - i * 0.15, color);

        Vec3d top = k.pos().add(0, 2 + ease * 6, 0);
        worldLine(ctx, k.pos(), top, 12f * fade + 1f, RenderUtils.alpha(accent, 0.15f * fade));
        worldLine(ctx, k.pos(), top, 5f * fade + 0.5f, RenderUtils.alpha(accent, 0.35f * fade));
        worldLine(ctx, k.pos(), top, 1.5f, RenderUtils.alpha(0xFFFFFFFF, fade));

        double w = k.width() * (1 - t * 0.7), h = k.height() * (1 - t * 0.5);
        var soul = WorldOverlayRenderer.corners(k.pos().add(-w / 2, ease * 1.8, -w / 2), w, h, w);
        WorldOverlayRenderer.fill(ctx, soul, RenderUtils.alpha(accent, 0.3f * fade));
        WorldOverlayRenderer.box(ctx, soul, color, true);

        if (kills.isEmpty() || k != kills.get(kills.size() - 1)) return;
        float in = Math.min(1f, t * 8f), alpha = Math.min(1f, fade * 3f);
        String text = "§lELIMINIERT§r  " + k.name() + (k.streak() > 1 ? "  x" + k.streak() : "");
        int textWidth = mc.textRenderer.getWidth(text);
        int cx = mc.getWindow().getScaledWidth() / 2;
        int y = (int) (mc.getWindow().getScaledHeight() * 0.68f + (1 - in) * 14);
        int half = (int) ((textWidth / 2f + 10) * in);
        RenderUtils.round(ctx, cx - half, y - 4, cx + half, y + 12,
                RenderUtils.alpha(0xCC0E0F16, alpha));
        ctx.fill(cx - half, y + 12, cx + half, y + 13, RenderUtils.alpha(accent, alpha));
        if (in >= 1f) ctx.drawTextWithShadow(mc.textRenderer, text, cx - textWidth / 2, y,
                RenderUtils.alpha(0xFFFFFFFF, Math.max(0.05f, alpha)));
        if (t < 0.25f) HudOverlayRenderer.vignette(ctx, accent, (int) (110 * (1 - t * 4)), 20);
    }

    private void renderHitMarker(DrawContext ctx, double now) {
        float t = (float) ((now - hitMarker) / 0.25);
        if (!config().fx.hitMarker || t < 0f || t >= 1f) return;
        var window = MinecraftClient.getInstance().getWindow();
        float cx = window.getScaledWidth() / 2f, cy = window.getScaledHeight() / 2f;
        float inner = 4f + t * 3f, outer = inner + 4f;
        int color = RenderUtils.alpha(0xFFFFFFFF, 1f - t);
        for (int x = -1; x <= 1; x += 2) for (int y = -1; y <= 1; y += 2)
            RenderUtils.line(ctx, cx + x * inner, cy + y * inner,
                    cx + x * outer, cy + y * outer, 1.2f, color);
    }

    private void renderTargetHud(DrawContext ctx) {
        MinecraftClient mc = MinecraftClient.getInstance();
        float health = Math.max(0f, Math.min(1f, target.getHealth() / Math.max(1f, target.getMaxHealth())));
        shownHealth += (health - shownHealth) * Math.min(1f,
                mc.getRenderTickCounter().getDynamicDeltaTicks() * 0.25f);
        int x = mc.getWindow().getScaledWidth() / 2 + 14;
        int y = mc.getWindow().getScaledHeight() / 2 + 14;
        RenderUtils.panel(ctx, x, y, 120, 34, config().themeColor());
        ctx.drawTextWithShadow(mc.textRenderer, target.getName().getString(), x + 8, y + 5, 0xFFFFFFFF);
        ctx.drawTextWithShadow(mc.textRenderer,
                String.format(Locale.ROOT, "§7%.1f HP  %.1fm", target.getHealth(), mc.player.distanceTo(target)),
                x + 8, y + 16, 0xFFFFFFFF);
        ctx.fill(x + 8, y + 28, x + 112, y + 31, 0x40FFFFFF);
        ctx.fill(x + 8, y + 28, x + 8 + Math.round(104 * shownHealth), y + 31, 0xFFFFFFFF);
        ctx.fill(x + 8, y + 28, x + 8 + Math.round(104 * health), y + 31,
                RenderUtils.mix(0xFFEF4444, 0xFF22C55E, health));
    }

    private void renderHat(DrawContext ctx, int accent) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.gameRenderer.getCamera().getCameraPos().squaredDistanceTo(mc.player.getEyePos()) < 0.25) return;
        Vec3d p = mc.player.getLerpedPos(mc.getRenderTickCounter().getTickProgress(false));
        Vec3d base = p.add(0, mc.player.getHeight() + 0.02, 0), tip = base.add(0, 0.3, 0);
        double spin = RenderUtils.time();
        for (int i = 0; i < 24; i++) {
            double a = spin + i * Math.PI / 12;
            worldLine(ctx, base.add(Math.cos(a) * 0.55, 0, Math.sin(a) * 0.55),
                    tip, 1f, RenderUtils.alpha(accent, 0.55f));
        }
        glowCircle(ctx, base, 0.55, accent);
    }

    private void renderRadar(DrawContext ctx, int accent) {
        MinecraftClient mc = MinecraftClient.getInstance();
        int size = 76, x = mc.getWindow().getScaledWidth() - size - 6, y = 6;
        int cx = x + size / 2, cy = y + size / 2;
        RenderUtils.panel(ctx, x, y, size, size, 0);
        ctx.fill(cx, y + 4, cx + 1, y + size - 4, 0x28FFFFFF);
        ctx.fill(x + 4, cy, x + size - 4, cy + 1, 0x28FFFFFF);
        var rotation = mc.gameRenderer.getCamera().getRotation();
        var right = new org.joml.Quaternionf(rotation).transform(new org.joml.Vector3f(1f, 0f, 0f));
        double len = Math.hypot(right.x, right.z);
        if (len < 0.001) return;
        double rx = right.x / len, rz = right.z / len;
        for (PlayerEntity p : mc.world.getPlayers()) {
            if (p == mc.player) continue;
            double dx = p.getX() - mc.player.getX(), dz = p.getZ() - mc.player.getZ();
            double side = dx * rx + dz * rz, ahead = dx * rz - dz * rx;
            double scale = (size / 2.0 - 5) / 64.0;
            int px = (int) Math.max(x + 4, Math.min(x + size - 4, cx + side * scale));
            int py = (int) Math.max(y + 4, Math.min(y + size - 4, cy - ahead * scale));
            RenderUtils.round(ctx, px - 2, py - 2, px + 2, py + 2, config().colors.player | 0xFF000000);
        }
        ctx.fill(cx - 1, cy - 1, cx + 2, cy + 2, accent);
    }

    /** Item-ESP mit Raritätsfarbe, kleiner 3D-Box und Label. */
    public void renderItems(DrawContext ctx) {
        MinecraftClient mc = MinecraftClient.getInstance();
        float delta = mc.getRenderTickCounter().getTickProgress(false);
        int drawn = 0;
        for (Entity e : mc.world.getEntities()) {
            if (!(e instanceof ItemEntity item) || mc.player.distanceTo(e) > 48) continue;
            var stack = item.getStack();
            if (stack.isEmpty()) continue;
            Vec3d pos = e.getLerpedPos(delta);
            float[] p = ProjectionUtils.point(pos.add(0, 0.65, 0));
            var window = mc.getWindow();
            if (p == null || p[0] < -40 || p[0] > window.getScaledWidth() + 40
                    || p[1] < -40 || p[1] > window.getScaledHeight() + 40) continue;
            if (++drawn > 40) break;
            int color = switch (stack.getRarity()) {
                case UNCOMMON -> 0xFFFACC15;
                case RARE -> 0xFF22D3EE;
                case EPIC -> 0xFFE879F9;
                default -> 0xFFE5E7EB;
            };
            float pulse = RenderUtils.wave(3.0);
            glowCircle(ctx, pos.add(0, 0.05, 0), 0.28 + pulse * 0.08, color);
            double s = 0.3;
            var box = WorldOverlayRenderer.corners(pos.add(-s / 2, 0.08, -s / 2), s, s, s);
            WorldOverlayRenderer.fill(ctx, box, RenderUtils.alpha(color, 0.12f + 0.12f * pulse));
            WorldOverlayRenderer.box(ctx, box, color, false);
            String text = stack.getName().getString() + (stack.getCount() > 1 ? " §7x" + stack.getCount() : "");
            WorldOverlayRenderer.pill(ctx, text, p[0], p[1], color);
        }
    }
}
