/*
 * NOKEPP CLIENT — Fabric Mod, Java 1.21.x
 * Build: Fabric (Loader + Fabric API), Mod-ID "nokepp", Main: de.nokepp.client.NokeppClient
 * Menü: Rechts-Shift (umbelegbar). Config: .minecraft/config/nokepp.json (Auto-Save alle 30s)
 *
 * Module:
 *  - Player ESP   (Eckakzent-Boxen + Outline, Health-Bar, Pill-Namen, Distanz, Bézier-Tracer)
 *  - Entity ESP   (Boxen, Pill-Namen, Distanz)
 *  - Block ESP    (Lager-/Redstone-/Deko-Blöcke, respektiert Fake-Filter)
 *  - Sus Chunk Finder (Kern): Scan geladener Chunks, Score-Färbung, pulsierendes Chunk-Overlay,
 *    Anticheat-Fallback (Player-Activity + Licht-/Block-Updates),
 *    Fake-Filter: Layout-Hash, Rotation, 50-Block-Regel, Doppelbasis (Fake über Echt),
 *    Hopper-Richtung, Zeit-Verdacht ("FLÜCHTIG"),
 *    Base-Alert: neuer Sus-Chunk -> Chat + Sound. Fakes werden nie angezeigt.
 *  - Freecam, Slow Swing, Swing-Animation, Free-Look durch Blöcke
 *
 * Visuels: Glow/Chams, Smooth-Tracer, Tiefen-Fade, animierter Crosshair, Hit-Shake,
 *          Outline-Boxen, Pill-Labels, animiertes Watermark, pulsierendes Overlay, Themes,
 *          3D-Shrink: abgebaute Blöcke schrumpfen animiert zur Mitte.
 */
package de.nokepp.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.Click;
import net.minecraft.text.Text;
import net.minecraft.client.render.RenderTickCounter;
import net.minecraft.client.render.Camera;
import net.minecraft.sound.SoundCategory;
import net.minecraft.util.Identifier;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector4f;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.chunk.WorldChunk;
import org.lwjgl.glfw.GLFW;

import java.io.File;
import java.nio.file.Files;
import java.util.*;

public class NokeppClient implements ClientModInitializer {
    public static final String NAME = "NOKEPP";
    public static NokeppClient INSTANCE;
    public final MinecraftClient mc = MinecraftClient.getInstance();
    public final List<Module> modules = new ArrayList<>();
    public Config config = new Config();
    public SusChunkFinder susChunk = new SusChunkFinder();
    public AntiVanish antiVanish = new AntiVanish();
    public StaffList staffList = new StaffList();
    public ClickGui gui;
    public KeyBinding menuKey, freecamKey, slowSwingKey, freeLookKey, staffKey;
    public KeyBinding hudEditorKey, waypointAddKey, waypointRemoveKey;
    public boolean freecam = false, slowSwing = false, freeLook = false;
    // 3D-Shrink: Blockposition -> Start-Tick des Schrumpfens
    public final Map<BlockPos, Long> shrink = new HashMap<>();
    private BlockPos lastTargetedBlock = null;
    private final Map<UUID, Integer> lastHealth = new HashMap<>();
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
    private final File configFile = new File("config", "nokepp.json");
    private int autoSaveTimer = 0;

    @Override
    public void onInitializeClient() {
        INSTANCE = this;
        loadConfig();
        modules.add(new PlayerEsp());
        modules.add(new EntityEsp());
        modules.add(new BlockEsp());
        KeyBinding.Category category = KeyBinding.Category.create(Identifier.of("nokepp", "general"));
        modules.add(susChunk);
        modules.add(antiVanish);
        modules.add(staffList);
        menuKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.nokepp.menu", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_SHIFT, category));
        freecamKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.nokepp.freecam", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_F7, category));
        slowSwingKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.nokepp.slowswing", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_G, category));
        freeLookKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.nokepp.freelook", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_V, category));
        staffKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.nokepp.staff", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_CONTROL, category));
        hudEditorKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.nokepp.hud_editor", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_F6, category));
        waypointAddKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.nokepp.waypoint_add", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_F8, category));
        waypointRemoveKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.nokepp.waypoint_remove", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_F9, category));
        ClientTickEvents.END_CLIENT_TICK.register(c -> {
            while (menuKey.wasPressed()) { if (gui == null) gui = new ClickGui(); mc.setScreen(gui); }
            while (freecamKey.wasPressed()) freecam = !freecam;
            while (slowSwingKey.wasPressed()) slowSwing = !slowSwing;
            while (freeLookKey.wasPressed()) freeLook = !freeLook;
            while (staffKey.wasPressed()) { config.staff.visible = !config.staff.visible; saveConfig(); }
            while (hudEditorKey.wasPressed()) mc.setScreen(new HudEditorScreen());
            while (waypointAddKey.wasPressed()) addWaypoint();
            while (waypointRemoveKey.wasPressed()) removeLastWaypoint();
            susChunk.tick();
            antiVanish.tick();
            staffList.tick();
            tickKillEffects();
            // Abbau-Erkennung: zuletzt anvisierter Block wird entfernt -> 3D-Shrink starten.
            if (mc.player != null && mc.world != null) {
                BlockPos currentTarget = mc.crosshairTarget instanceof BlockHitResult hit
                        ? hit.getBlockPos() : null;
                if (lastTargetedBlock != null
                        && !lastTargetedBlock.equals(currentTarget)
                        && mc.world.getBlockState(lastTargetedBlock).isAir()) {
                    shrink.put(lastTargetedBlock, mc.world.getTime());
                }
                lastTargetedBlock = currentTarget == null ? null
                        : new BlockPos(currentTarget.getX(), currentTarget.getY(), currentTarget.getZ());
            } else {
                lastTargetedBlock = null;
            }
            // Auto-Speichern: alle 30 Sekunden (600 Ticks)
            if (++autoSaveTimer >= 600) { autoSaveTimer = 0; saveConfig(); }
        });
        HudRenderCallback.EVENT.register(this::render);
    }

    // ---------- Rendering ----------
    private void render(DrawContext ctx, RenderTickCounter tickCounter) {
        if (mc.player == null || mc.world == null) return;
        int tick = (int) (mc.world.getTime() & 0x7FFFFFFF);
        for (Module m : modules) if (m.enabled && m.hud && m != staffList) m.render(ctx, tick);
        // Staff HUD bleibt über die separate Sichtbarkeits-Taste steuerbar.
        staffList.render(ctx, tick);
        if (config.hud.keystrokes) renderKeystrokes(ctx);
        if (config.hud.armor) renderArmorHud(ctx);
        if (config.hud.cooldown) renderCooldownHud(ctx);
        if (config.hud.waypoints) renderWaypoints(ctx);
        // HUD: Client-Name + aktive Module
        int y = 4;
        ctx.drawTextWithShadow(mc.textRenderer,"§f§l" + NAME + " §7v1.3", 4, y, 0xFFFFFF); y += 12;
        for (Module m : modules) if (m.enabled) {
            ctx.drawTextWithShadow(mc.textRenderer," §8» §f" + m.name, 4, y, 0xFFFFFF); y += 11;
        }
        // Status: aktive Visuels
        List<String> vis = new ArrayList<>();
        if (freecam) vis.add("Freecam");
        if (slowSwing) vis.add("SlowSwing");
        if (freeLook) vis.add("FreeLook");
        if (config.visuals.glow) vis.add("Glow");
        if (config.visuals.smoothTracers) vis.add("SmoothTracers");
        if (config.visuals.outline) vis.add("Outline");
        if (config.visuals.killEffects) vis.add("KillFX");
        if (config.visuals.blockOverlay) vis.add("BlockFocus");
        if (!vis.isEmpty()) {
            ctx.drawTextWithShadow(mc.textRenderer,"§7" + String.join(" §8| §7", vis), 4, y, 0xFFFFFF);
        }
        // Animiertes Watermark: Oben mittig, Farbverlauf wandert
        if (config.visuals.watermark) {
            String text = NAME + " v1.3";
            int w = mc.textRenderer.getWidth(text);
            int wx = (mc.getWindow().getScaledWidth() - w) / 2, wy = 4;
            int base = config.themeColor();
            float t = (float)(Math.sin(tick * 0.06) + 1) / 2;
            int col = blend(base, 0xFFFFFFFF, t * 0.6f);
            ctx.fill(wx - 4, wy - 2, wx + w + 4, wy + 11, 0x60000000);
            ctx.drawTextWithShadow(mc.textRenderer,text, wx, wy, col);
        }
        // Eigener animierter Crosshair: pulsierende Arme + Theme-Akzent
        if (config.visuals.crosshair) {
            int cx = mc.getWindow().getScaledWidth() / 2, cy = mc.getWindow().getScaledHeight() / 2;
            float pulse = (float)(Math.sin(tick * 0.15) + 1) / 2;
            int gap = 3 + (int)(pulse * 2);
            int col = config.themeColor();
            ctx.fill(cx - gap - 4, cy, cx - gap, cy + 1, col);
            ctx.fill(cx + gap, cy, cx + gap + 4, cy + 1, col);
            ctx.fill(cx, cy - gap - 4, cx + 1, cy - gap, col);
            ctx.fill(cx, cy + gap, cx + 1, cy + gap + 4, col);
            ctx.fill(cx, cy, cx + 1, cy + 1, col);
        }
        // Shrink-Indikator in Bildschirmkoordinaten (HUD-Matrix ist 2D).
        if (config.visuals.shrink3d && mc.world != null) {
            Iterator<Map.Entry<BlockPos, Long>> it = shrink.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<BlockPos, Long> entry = it.next();
                long age = mc.world.getTime() - entry.getValue();
                if (age > config.visuals.shrinkTicks) { it.remove(); continue; }
                float progress = age / (float) Math.max(1, config.visuals.shrinkTicks);
                double size = Math.max(0.02, 1.0 - progress);
                Vec3d center = entry.getKey().toCenterPos();
                Vec3d origin = center.add(-size * 0.5, -size * 0.5, -size * 0.5);
                int alpha = Math.max(0, Math.min(190, Math.round(190 * (1.0f - progress))));
                int color = (config.themeColor() & 0x00FFFFFF) | (alpha << 24);
                projectBox(ctx, origin, size, size, size, color, true);
            }
        }
        // Hit-Shake: kurzer Puls-Rand beim Treffer
        if (config.visuals.screenVignette) renderVignette(ctx);
        if (config.visuals.blockOverlay) renderBlockSelection(ctx, tick);
        if (config.visuals.selfChams) renderSelfChams(ctx);
        if (config.visuals.nametagTags) renderNametagTags(ctx);
        if (config.visuals.hitShake && hitPulse > 0) {
            int a = (int)(hitPulse * 90);
            int col = (a << 24) | 0xFF2222;
            int screenWidth = mc.getWindow().getScaledWidth();
            int screenHeight = mc.getWindow().getScaledHeight();
            ctx.fill(0, 0, screenWidth, 3, col); ctx.fill(0, screenHeight - 3, screenWidth, screenHeight, col);
            ctx.fill(0, 0, 3, screenHeight, col); ctx.fill(screenWidth - 3, 0, screenWidth, screenHeight, col);
            hitPulse--;
        }
    }
    private void drawHudKey(DrawContext ctx, String label, int x, int y, int w, boolean pressed) {
        ctx.fill(x, y, x + w, y + 16, pressed ? config.themeColor() : 0xB0101018);
        int tx = x + (w - mc.textRenderer.getWidth(label)) / 2;
        ctx.drawTextWithShadow(mc.textRenderer, label, tx, y + 4, 0xFFFFFFFF);
    }

    private void renderKeystrokes(DrawContext ctx) {
        int x = config.hud.keystrokesX, y = config.hud.keystrokesY;
        drawHudKey(ctx, "W", x + 20, y, 18, mc.options.forwardKey.isPressed());
        drawHudKey(ctx, "A", x, y + 18, 18, mc.options.leftKey.isPressed());
        drawHudKey(ctx, "S", x + 20, y + 18, 18, mc.options.backKey.isPressed());
        drawHudKey(ctx, "D", x + 40, y + 18, 18, mc.options.rightKey.isPressed());
        drawHudKey(ctx, "SPACE", x, y + 36, 58, mc.options.jumpKey.isPressed());
    }

    private void renderArmorHud(DrawContext ctx) {
        int x = config.hud.armorX, y = config.hud.armorY;
        ctx.fill(x, y, x + 108, y + 28, 0x90101018);
        EquipmentSlot[] armorSlots = {
                EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET
        };
        for (int slot = 0; slot < armorSlots.length; slot++) {
            var stack = mc.player.getEquippedStack(armorSlots[slot]);
            int sx = x + 4 + slot * 25;
            if (!stack.isEmpty()) {
                ctx.drawItem(stack, sx, y + 2);
                if (stack.isDamageable()) {
                    float durability = 1.0f - stack.getDamage() / (float) Math.max(1, stack.getMaxDamage());
                    int bar = Math.max(0, Math.min(18, Math.round(18 * durability)));
                    ctx.fill(sx, y + 22, sx + 18, y + 24, 0xFF333333);
                    ctx.fill(sx, y + 22, sx + bar, y + 24, durability > 0.25f ? 0xFF22C55E : 0xFFEF4444);
                }
            } else {
                ctx.fill(sx + 7, y + 10, sx + 11, y + 14, 0xFF555555);
            }
        }
    }

    private void renderCooldownHud(DrawContext ctx) {
        int x = config.hud.cooldownX, y = config.hud.cooldownY;
        float progress = Math.max(0.0f, Math.min(1.0f, mc.player.getAttackCooldownProgress(0.0f)));
        ctx.fill(x, y, x + 98, y + 23, 0x90101018);
        ctx.drawTextWithShadow(mc.textRenderer, "Attack " + Math.round(progress * 100) + "%", x + 4, y + 3, 0xFFFFFFFF);
        ctx.fill(x + 4, y + 14, x + 94, y + 19, 0xFF303038);
        ctx.fill(x + 4, y + 14, x + 4 + Math.round(90 * progress), y + 19,
                progress >= 0.99f ? 0xFF22C55E : config.themeColor());
    }

    private String currentDimension() {
        return mc.world == null ? "" : mc.world.getRegistryKey().getValue().toString();
    }

    private void addWaypoint() {
        if (mc.player == null || mc.world == null) return;
        if (config.waypoints.size() >= 32) config.waypoints.remove(0);
        BlockPos pos = mc.player.getBlockPos();
        String name = "WP-" + (config.waypoints.size() + 1);
        config.waypoints.add(new Config.Waypoint(name, currentDimension(),
                pos.getX(), pos.getY(), pos.getZ()));
        mc.player.sendMessage(Text.literal("§b[NOKEPP] §fWegpunkt gespeichert: " + name), false);
        saveConfig();
    }

    private void removeLastWaypoint() {
        if (mc.player == null) return;
        if (config.waypoints.isEmpty()) {
            mc.player.sendMessage(Text.literal("§7[NOKEPP] Keine Wegpunkte gespeichert."), false);
            return;
        }
        Config.Waypoint removed = config.waypoints.remove(config.waypoints.size() - 1);
        mc.player.sendMessage(Text.literal("§7[NOKEPP] Wegpunkt entfernt: " + removed.name), false);
        saveConfig();
    }

    private void renderWaypoints(DrawContext ctx) {
        if (mc.player == null || mc.world == null) return;
        String dimension = currentDimension();
        for (Config.Waypoint waypoint : config.waypoints) {
            if (waypoint == null || !dimension.equals(waypoint.dimension)) continue;
            Vec3d worldPos = new Vec3d(waypoint.x + 0.5, waypoint.y + 0.5, waypoint.z + 0.5);
            Vec3d screen = projectToScreen(worldPos);
            if (!Double.isFinite(screen.x) || !Double.isFinite(screen.y)
                    || screen.z < -1.0 || screen.z > 1.0) continue;
            double distance = mc.player.getEntityPos().distanceTo(worldPos);
            String text = waypoint.name + " §7" + Math.round(distance) + "m";
            int sx = (int) screen.x, sy = (int) screen.y;
            ctx.fill(sx - 3, sy - 3, sx + 4, sy + 4, config.themeColor());
            ctx.drawTextWithShadow(mc.textRenderer, text, sx + 6, sy - 4, 0xFFFFFFFF);
        }
    }

    private void drawScreenLine(DrawContext ctx, int x1, int y1, int x2, int y2, int color) {
        long rawDx = (long) x2 - x1, rawDy = (long) y2 - y1;
        if (Math.abs(rawDx) > 8192 || Math.abs(rawDy) > 8192) return;
        int dx = (int) Math.abs(rawDx), sx = x1 < x2 ? 1 : -1;
        int dy = -(int) Math.abs(rawDy), sy = y1 < y2 ? 1 : -1;
        int err = dx + dy;
        int thickness = Math.max(1, Math.min(4, config.esp.lineWidth));
        int offset = (thickness - 1) / 2;
        int guard = 0;
        while (guard++ < 8193) {
            ctx.fill(x1 - offset, y1 - offset, x1 - offset + thickness, y1 - offset + thickness, color);
            if (x1 == x2 && y1 == y2) break;
            int e2 = 2 * err;
            if (e2 >= dy) { err += dy; x1 += sx; }
            if (e2 <= dx) { err += dx; y1 += sy; }
        }
    }

    private boolean projectBox(DrawContext ctx, Vec3d origin, double w, double h, double d,
                               int color, boolean cornersOnly) {
        Vec3d[] points = new Vec3d[8];
        int i = 0;
        for (int dx = 0; dx <= 1; dx++) for (int dy = 0; dy <= 1; dy++) for (int dz = 0; dz <= 1; dz++) {
            points[i++] = projectToScreen(origin.add(dx * w, dy * h, dz * d));
        }
        int[][] edges = {{0,1},{2,3},{4,5},{6,7},{0,2},{1,3},{4,6},{5,7},{0,4},{1,5},{2,6},{3,7}};
        for (int[] edge : edges) {
            Vec3d a = points[edge[0]], b = points[edge[1]];
            if (!Double.isFinite(a.x) || !Double.isFinite(a.y) || !Double.isFinite(b.x) || !Double.isFinite(b.y)) continue;
            if (cornersOnly) {
                int dx = (int) b.x - (int) a.x, dy = (int) b.y - (int) a.y;
                int length = Math.max(1, Math.max(Math.abs(dx), Math.abs(dy)));
                int cut = Math.min(5, length);
                drawScreenLine(ctx, (int) a.x, (int) a.y,
                        (int) a.x + dx * cut / length, (int) a.y + dy * cut / length, color);
                drawScreenLine(ctx, (int) b.x, (int) b.y,
                        (int) b.x - dx * cut / length, (int) b.y - dy * cut / length, color);
            } else {
                drawScreenLine(ctx, (int) a.x, (int) a.y, (int) b.x, (int) b.y, color);
            }
        }
        return true;
    }

    private void renderVignette(DrawContext ctx) {
        int w = mc.getWindow().getScaledWidth(), h = mc.getWindow().getScaledHeight();
        int rgb = config.themeColor() & 0x00FFFFFF;
        int[] alphas = {10, 16, 23, 31};
        for (int i = 0; i < alphas.length; i++) {
            int inset = i * 2;
            int col = (alphas[i] << 24) | rgb;
            ctx.fill(inset, inset, w - inset, inset + 1, col);
            ctx.fill(inset, h - inset - 1, w - inset, h - inset, col);
            ctx.fill(inset, inset, inset + 1, h - inset, col);
            ctx.fill(w - inset - 1, inset, w - inset, h - inset, col);
        }
    }

    private void renderBlockSelection(DrawContext ctx, int tick) {
        if (!(mc.crosshairTarget instanceof BlockHitResult hit)) return;
        BlockPos pos = hit.getBlockPos();
        float pulse = (float) (0.5 + 0.5 * Math.sin(tick * 0.16));
        int alpha = 150 + Math.round(pulse * 90);
        int color = (config.themeColor() & 0x00FFFFFF) | (alpha << 24);
        projectBox(ctx, new Vec3d(pos.getX(), pos.getY(), pos.getZ()), 1, 1, 1, color, false);
    }

    private void renderSelfChams(DrawContext ctx) {
        boolean firstPerson = mc.gameRenderer.getCamera().getCameraPos().squaredDistanceTo(mc.player.getEyePos()) < 0.01;
        if (firstPerson) {
            if (config.visuals.handChams) {
                int w = mc.getWindow().getScaledWidth(), h = mc.getWindow().getScaledHeight();
                int x = (int) (w * 0.72), y = (int) (h * 0.62);
                int color = config.themeColor();
                ctx.fill(x, y, x + 34, y + 34, (color & 0x00FFFFFF) | 0x38000000);
                drawScreenLine(ctx, x, y, x + 34, y, color);
                drawScreenLine(ctx, x, y + 34, x + 34, y + 34, color);
                drawScreenLine(ctx, x, y, x, y + 34, color);
                drawScreenLine(ctx, x + 34, y, x + 34, y + 34, color);
            }
            return;
        }
        Vec3d pos = mc.player.getLerpedPos(1.0f);
        projectBox(ctx, new Vec3d(pos.x - 0.3, pos.y, pos.z - 0.3),
                0.6, mc.player.getHeight(), 0.6, config.themeColor(), false);
    }

    private void renderNametagTags(DrawContext ctx) {
        if (mc.world == null || mc.player == null) return;
        for (PlayerEntity player : mc.world.getPlayers()) {
            if (player == mc.player) continue;
            double distance = player.distanceTo(mc.player);
            if (distance > config.esp.range) continue;
            String name = player.getName().getString();
            String tag = "";
            if (antiVanish.isVanished(name)) tag = "§cVANISH";
            else if (staffList.enabled) {
                String rank = staffList.rankOf(name);
                if (rank != null) tag = "§6" + rank.toUpperCase(Locale.ROOT);
            }
            if (tag.isEmpty()) continue;
            Vec3d pos = projectToScreen(player.getLerpedPos(1.0f).add(0, player.getHeight() + 0.35, 0));
            if (!Double.isFinite(pos.x) || !Double.isFinite(pos.y)) continue;
            int x = (int) pos.x;
            int y = (int) pos.y - 10;
            int textWidth = mc.textRenderer.getWidth(tag);
            ctx.fill(x - textWidth / 2 - 3, y - 2, x + textWidth / 2 + 3, y + 9, 0xB0101018);
            ctx.drawTextWithShadow(mc.textRenderer, tag, x - textWidth / 2, y, 0xFFFFFFFF);
        }
    }

    private void tickKillEffects() {
        if (!config.visuals.killEffects || mc.player == null || mc.world == null) {
            lastHealth.clear();
            return;
        }
        for (Entity entity : mc.world.getEntities()) {
            if (!(entity instanceof PlayerEntity player) || player == mc.player) continue;
            if (player.distanceTo(mc.player) > 8) continue;
            int health = Math.max(0, Math.round(player.getHealth()));
            Integer previous = lastHealth.put(player.getUuid(), health);
            if (previous != null && previous > 0 && health == 0) {
                for (int i = 0; i < 18; i++) {
                    double angle = i * (Math.PI * 2.0 / 18.0);
                    double vx = Math.cos(angle) * 0.08;
                    double vz = Math.sin(angle) * 0.08;
                    mc.world.addParticle(ParticleTypes.END_ROD, true, true,
                            player.getX(), player.getY() + 0.9, player.getZ(), vx, 0.07, vz);
                }
                mc.world.playSound(mc.player, player.getX(), player.getY(), player.getZ(),
                        SoundEvents.ENTITY_PLAYER_LEVELUP, SoundCategory.PLAYERS, 0.65f, 1.25f);
            }
        }
        if (lastHealth.size() > 128) lastHealth.clear();
    }

    private int hitPulse = 0;
    private Vec3d projectToScreen(Vec3d worldPos) {
        Camera camera = mc.gameRenderer.getCamera();
        Vec3d cameraPos = camera.getCameraPos();
        Vector3f cameraSpace = new Vector3f(
                (float) (worldPos.x - cameraPos.x),
                (float) (worldPos.y - cameraPos.y),
                (float) (worldPos.z - cameraPos.z));
        new Quaternionf(camera.getRotation()).conjugate().transform(cameraSpace);
        Vector4f clip = new Vector4f(cameraSpace, 1.0f);
        mc.gameRenderer.getBasicProjectionMatrix(70.0f).transform(clip);
        if (clip.w <= 0.001f) return new Vec3d(Double.NaN, Double.NaN, Double.NaN);
        double ndcX = clip.x / clip.w, ndcY = clip.y / clip.w;
        double sx = (ndcX * 0.5 + 0.5) * mc.getWindow().getScaledWidth();
        double sy = (0.5 - ndcY * 0.5) * mc.getWindow().getScaledHeight();
        return new Vec3d(sx, sy, clip.z / clip.w);
    }
    private int blend(int a, int b, float t) {
        int ar=(a>>>16)&255, ag=(a>>>8)&255, ab=a&255, br=(b>>>16)&255, bg=(b>>>8)&255, bb=b&255;
        return ((int)(ar+(br-ar)*t)<<16) | ((int)(ag+(bg-ag)*t)<<8) | (int)(ab+(bb-ab)*t);
    }
    public void onHit() { if (config.visuals.hitShake) hitPulse = 8; }

    // ---------- Config ----------
    public void loadConfig() {
        try { if (configFile.exists()) config = gson.fromJson(Files.readString(configFile.toPath()), Config.class); }
        catch (Exception e) { config = new Config(); }
        if (config == null) config = new Config();
        if (config.colors == null) config.colors = new Config.Colors();
        if (config.sus == null) config.sus = new Config.Sus();
        if (config.esp == null) config.esp = new Config.Esp();
        if (config.visuals == null) config.visuals = new Config.Visuals();
        if (config.antiVanish == null) config.antiVanish = new Config.AntiVanishCfg();
        if (config.staff == null) config.staff = new Config.StaffCfg();
        if (config.hud == null) config.hud = new Config.HudCfg();
        if (config.waypoints == null) config.waypoints = new ArrayList<>();
    }
    public void saveConfig() {
        try { configFile.getParentFile().mkdirs(); Files.writeString(configFile.toPath(), gson.toJson(config)); }
        catch (Exception ignored) {}
    }

    public static class Config {
        public Colors colors = new Colors();
        public Sus sus = new Sus();
        public Esp esp = new Esp();
        public Visuals visuals = new Visuals();
        public AntiVanishCfg antiVanish = new AntiVanishCfg();
        public StaffCfg staff = new StaffCfg();
        public HudCfg hud = new HudCfg();
        public List<Waypoint> waypoints = new ArrayList<>();
        public static class HudCfg {
            public boolean keystrokes = true, armor = true, cooldown = true, waypoints = true;
            public int keystrokesX = 8, keystrokesY = 154;
            public int armorX = 8, armorY = 218;
            public int cooldownX = 8, cooldownY = 252;
        }
        public static class Waypoint {
            public String name = "Waypoint";
            public String dimension = "minecraft:overworld";
            public double x, y, z;
            public Waypoint() {}
            public Waypoint(String name, String dimension, double x, double y, double z) {
                this.name = name; this.dimension = dimension; this.x = x; this.y = y; this.z = z;
            }
        }
        public static class StaffCfg {
            public boolean visible = true;   // Staff-Liste ein-/ausblenden
            public int x = 8, y = 120;       // Position auf dem Bildschirm (per Drag)
        }
        public static class AntiVanishCfg {
            public boolean ghost = true;   // Geister-ESP: gefüllte Silhouette + Box durch Wände
            public boolean alert = true;   // Chat-Alert bei neuem vanished Spieler
            public int range = 64;         // Reichweite in Blöcken
        }
        public static class Colors {
            public int player = 0xFF3B82F6, entity = 0xFFF59E0B, block = 0xFF22C55E, sus = 0xFFEF4444;
        }
        public static class Esp {
            public int lineWidth = 1;
            public boolean lines = true, boxes = true, names = true, distance = true, healthBar = true, corners = true;
            public int range = 64;
            public String animation = "pulse"; // pulse | rainbow | fade | off
        }
        public static class Sus {
            public int scanInterval = 40;      // Ticks zwischen Scans
            public int radiusChunks = 8;       // nur geladene Chunks
            public int minScore = 3;           // ab hier als sus anzeigen
            public boolean fakeHash = true;     // gleiche Anordnung mehrfach -> fake
            public boolean fakeRotate = true;   // rotierte/gespiegelte Anordnung -> fake
            public boolean fakeDistance = true; // 50-Block-Regel
            public int fakeDistanceBlocks = 50;
            public boolean fakeStack = true;    // Fake direkt über echter Basis -> beide zeigen, nur echt zählt
            public boolean fakeHopper = true;    // Hopper-Richtung: einzelner Hopper ohne Ziel -> fake
            public boolean fakeTime = true;      // Zeit-Verdacht: Chunk taucht auf und verschwindet -> "FLÜCHTIG"
            // Stimmungs-Check (isoliert stehen) entfernt auf Wunsch — war zu unzuverlässig
            public int activityRadius = 8;      // Spieler in dieser Nähe zählt als Aktivität
            public boolean overlay = true;      // Chunk-Overlay zeichnen
            public boolean baseAlert = true;    // neuer Sus-Chunk -> Chat + Sound
        }
        public static class Visuals {
            public boolean slowSwing = true;    // Slow-Swing-Animation
            public boolean swingAnim = true;     // Abbaue-Animation (Schwingung beim Abbau)
            public boolean freeLook = true;      // Free-Look durch Blöcke
            public float slowSwingSpeed = 0.35f; // Slow-Swing-Geschwindigkeit
            public boolean glow = true;          // Glow/Chams: gefüllte, halbtransparente Silhouette durch Wänden
            public boolean smoothTracers = true; // gebogene Tracer-Linien statt gerader Linie
            public boolean depthFade = true;      // ESP verblasset mit Entfernung (Tiefen-Fade)
            public boolean crosshair = true;      // eigener animierter Fadenkreuz-Crosshair
            public boolean hitShake = true;       // Screen-Puls beim Treffer
            public boolean outline = true;        // Outline-Boxen: doppelter Umriss, zweiter schwächer
            public boolean pillLabels = true;     // Pill-Hintergrund hinter ESP-Namen
            public boolean watermark = true;      // animiertes Watermark oben mittig
            public boolean pulseOverlay = true;   // Sus-Chunk-Overlay pulsiert
            public int theme = 0;                // Theme-Index (Akzentfarbe)
            public boolean screenVignette = true;
            public boolean blockOverlay = true;
            public boolean killEffects = true;
            public boolean selfChams = false;
            public boolean handChams = false;
            public boolean nametagTags = true;
            public boolean shrink3d = true;      // abgebaute Blöcke schrumpfen 3D zur Mitte
            public int shrinkTicks = 12;         // Dauer der Shrink-Animation in Ticks
        }
        // Theme-Akzente: 0 = Blau, 1 = Violett, 2 = Cyan, 3 = Grün, 4 = Orange
        public static final int[] THEMES = {0xFF3B82F6, 0xFF8B5CF6, 0xFF06B6D4, 0xFF22C55E, 0xFFF97316};
        public int themeColor() { return THEMES[Math.floorMod(visuals.theme, Config.THEMES.length)]; }
    }

    // ---------- Modul-Basis ----------
    public abstract class Module {
        public final String name; public boolean enabled = true; public boolean hud = true;
        protected Module(String name) { this.name = name; }
        public abstract void render(DrawContext ctx, int tick);
        protected int animColor(int base, int tick) {
            String a = config.esp.animation;
            if (a.equals("off")) return base;
            if (a.equals("pulse")) { float t = (float)(Math.sin(tick * 0.1) + 1) / 2; return blend(base, 0xFFFFFFFF, t * 0.5f); }
            if (a.equals("fade"))  { float t = (float)(Math.sin(tick * 0.05) + 1) / 2; return blend(base, 0x000000, t * 0.4f); }
            if (a.equals("rainbow")) { float h = (tick % 360) / 360f; return java.awt.Color.HSBtoRGB(h, 0.8f, 1f) | 0xFF000000; }
            return base;
        }
        protected int blend(int a, int b, float t) {
            int ar=(a>>16)&255, ag=(a>>8)&255, ab=a&255, br=(b>>16)&255, bg=(b>>8)&255, bb=b&255;
            return ((int)(ar+(br-ar)*t)<<16) | ((int)(ag+(bg-ag)*t)<<8) | (int)(ab+(bb-ab)*t);
        }
        protected void line(DrawContext ctx, int x1, int y1, int x2, int y2, int color) {
            NokeppClient.this.drawScreenLine(ctx, x1, y1, x2, y2, color);
        }
        // Eckakzente: nur 2px-Ecken, sieht schärfer aus als volle Box
        protected void corners(DrawContext ctx, BlockPos p, double w, double h, double d, int color) {
            var cam = mc.gameRenderer.getCamera();
            double[][] pts = new double[8][2];
            int i = 0;
            for (int dx = 0; dx <= 1; dx++) for (int dy = 0; dy <= 1; dy++) for (int dz = 0; dz <= 1; dz++) {
                var v = projectToScreen(new Vec3d(p.getX()+dx*w, p.getY()+dy*h, p.getZ()+dz*d));
                pts[i][0] = v.x; pts[i][1] = v.y; i++;
            }
            int[][] edges = {{0,1},{2,3},{4,5},{6,7},{0,2},{1,3},{4,6},{5,7},{0,4},{1,5},{2,6},{3,7}};
            for (int[] e : edges) {
                int x1=(int)pts[e[0]][0], y1=(int)pts[e[0]][1], x2=(int)pts[e[1]][0], y2=(int)pts[e[1]][1];
                // nur die ersten 3px jeder Kante zeichnen -> Eck-Look
                int dx = x2-x1, dy = y2-y1; int len = Math.max(1, Math.max(Math.abs(dx), Math.abs(dy)));
                int cut = Math.min(len, 3);
                line(ctx, x1, y1, x1 + dx*cut/len, y1 + dy*cut/len, color);
                line(ctx, x2, y2, x2 - dx*cut/len, y2 - dy*cut/len, color);
            }
        }
        protected void box(DrawContext ctx, BlockPos p, double w, double h, double d, int color) {
            if (config.esp.corners) { corners(ctx, p, w, h, d, color); return; }
            var cam = mc.gameRenderer.getCamera();
            double[] c = new double[16]; int i = 0;
            for (int dx = 0; dx <= 1; dx++) for (int dy = 0; dy <= 1; dy++) for (int dz = 0; dz <= 1; dz++) {
                var v = projectToScreen(new Vec3d(p.getX()+dx*w, p.getY()+dy*h, p.getZ()+dz*d));
                c[i++] = v.x; c[i++] = v.y;
            }
            int[][] edges = {{0,1},{2,3},{4,5},{6,7},{0,2},{1,3},{4,6},{5,7},{0,4},{1,5},{2,6},{3,7}};
            for (int[] e : edges) line(ctx, (int)c[e[0]*2], (int)c[e[0]*2+1], (int)c[e[1]*2], (int)c[e[1]*2+1], color);
        }
        // Outline-Box: doppelter Umriss, zweiter leicht größer und schwächer
        protected void outlineBox(DrawContext ctx, BlockPos p, double w, double h, double d, int color) {
            if (!config.visuals.outline) return;
            var cam = mc.gameRenderer.getCamera();
            double[][] pts = new double[8][2];
            int i = 0;
            for (int dx = 0; dx <= 1; dx++) for (int dy = 0; dy <= 1; dy++) for (int dz = 0; dz <= 1; dz++) {
                var v = projectToScreen(new Vec3d(p.getX()+dx*w, p.getY()+dy*h, p.getZ()+dz*d));
                pts[i][0] = v.x; pts[i][1] = v.y; i++;
            }
            int[][] edges = {{0,1},{2,3},{4,5},{6,7},{0,2},{1,3},{4,6},{5,7},{0,4},{1,5},{2,6},{3,7}};
            for (int[] e : edges) {
                int x1=(int)pts[e[0]][0], y1=(int)pts[e[0]][1], x2=(int)pts[e[1]][0], y2=(int)pts[e[1]][1];
                line(ctx, x1, y1, x2, y2, color);
                int mx = (x1+x2)/2, my = (y1+y2)/2;
                int dx = x2-x1, dy = y2-y1;
                line(ctx, x1-1, y1-1, x2-1, y2-1, (color & 0xFFFFFF) | 0x40000000);
                line(ctx, x1+1, y1+1, x2+1, y2+1, (color & 0xFFFFFF) | 0x40000000);
            }
        }
        protected void label(DrawContext ctx, String text, int x, int y, int color) {
            if (config.visuals.pillLabels) {
                int w = mc.textRenderer.getWidth(text);
                ctx.fill(x - 2, y - 1, x + w + 2, y + 9, 0x70000000);
            }
            ctx.drawTextWithShadow(mc.textRenderer,text, x, y, color);
        }
        protected Vec3d screenOf(Vec3d pos) { return projectToScreen(pos); }
        // Tiefen-Fade: Alpha sinkt mit der Entfernung, damit nahes ESP dominant wirkt
        protected int depthFade(int color, double dist) {
            if (!config.visuals.depthFade) return color;
            float t = (float)Math.max(0.15, 1 - dist / 96.0);
            return (color & 0xFFFFFF) | ((int)(t * 255) << 24);
        }
        // Gebogene Tracer-Linie (Bézier mit seitlich versetztem Kontrollpunkt)
        protected void curveLine(DrawContext ctx, int x1, int y1, int x2, int y2, int color) {
            if (!config.visuals.smoothTracers) { line(ctx, x1, y1, x2, y2, color); return; }
            int mx = (x1 + x2) / 2, my = (y1 + y2) / 2;
            int dx = x2 - x1, dy = y2 - y1;
            int len = Math.max(1, (int)Math.sqrt(dx * dx + dy * dy));
            int cx = mx - dy * 18 / len, cy = my + dx * 18 / len; // Kontrollpunkt seitlich
            int px = x1, py = y1;
            for (int i = 1; i <= 16; i++) {
                float t = i / 16f, u = 1 - t;
                int nx = (int)(u*u*x1 + 2*u*t*cx + t*t*x2);
                int ny = (int)(u*u*y1 + 2*u*t*cy + t*t*y2);
                line(ctx, px, py, nx, ny, color);
                px = nx; py = ny;
            }
        }
        // Glow/Chams: gefüllte, halbtransparente Silhouette des Ziel-Quaders
        protected void glowFill(DrawContext ctx, BlockPos p, double w, double h, double d, int color) {
            var cam = mc.gameRenderer.getCamera();
            int[] xs = new int[4], ys = new int[4];
            int i = 0;
            for (int dx = 0; dx <= 1; dx++) for (int dy = 0; dy <= 1; dy++) {
                var v = projectToScreen(new Vec3d(p.getX()+dx*w, p.getY()+dy*h, p.getZ()));
                xs[i] = (int)v.x; ys[i] = (int)v.y; i++;
            }
            int minX = Math.min(xs[0], Math.min(xs[1], Math.min(xs[2], xs[3])));
            int maxX = Math.max(xs[0], Math.max(xs[1], Math.max(xs[2], xs[3])));
            int minY = Math.min(ys[0], Math.min(ys[1], Math.min(ys[2], ys[3])));
            int maxY = Math.max(ys[0], Math.max(ys[1], Math.max(ys[2], ys[3])));
            int fill = (color & 0xFFFFFF) | 0x50000000; // halbtransparent
            ctx.fill(minX, minY, maxX + 1, maxY + 1, fill);
        }
    }

    // ---------- Player ESP ----------
    public class PlayerEsp extends Module {
        public PlayerEsp() { super("Player ESP"); }
        public void render(DrawContext ctx, int tick) {
            int color = animColor(config.colors.player, tick);
            for (Entity e : mc.world.getEntities()) {
                if (!(e instanceof PlayerEntity p) || p == mc.player) continue;
                var pos = e.getLerpedPos(mc.getRenderTickCounter().getTickProgress(false));
                var top = screenOf(pos.add(0, e.getHeight() + 0.3, 0));
                double dist = mc.player.distanceTo(e);
                int col = depthFade(color, dist);
                if (config.visuals.glow) glowFill(ctx, new BlockPos((int)pos.x, (int)pos.y, (int)pos.z), 0.6, e.getHeight(), 0.6, col);
                if (config.esp.boxes) { box(ctx, new BlockPos((int)pos.x, (int)pos.y, (int)pos.z), 0.6, e.getHeight(), 0.6, col); outlineBox(ctx, new BlockPos((int)pos.x, (int)pos.y, (int)pos.z), 0.6, e.getHeight(), 0.6, col); }
                if (config.esp.lines) {
                    var ps = screenOf(mc.player.getLerpedPos(mc.getRenderTickCounter().getTickProgress(false)).add(0, 1.4, 0));
                    curveLine(ctx, (int)ps.x, (int)ps.y, (int)top.x, (int)top.y, col);
                }
                if (config.esp.names) label(ctx, p.getName().getString(), (int)top.x - 10, (int)top.y - 10, col);
                if (config.esp.distance) label(ctx, String.format("%.0fm", dist), (int)top.x - 8, (int)top.y, col);
                if (config.esp.healthBar && p.getHealth() < p.getMaxHealth()) {
                    float frac = p.getHealth() / p.getMaxHealth();
                    int bx = (int)top.x + 4, by = (int)top.y - 8;
                    ctx.fill(bx, by, bx + 2, by + 12, 0x80000000);
                    ctx.fill(bx, by + (int)(12 * (1 - frac)), bx + 2, by + 12, blend(0xFF0000, 0xFF22C55E, frac));
                }
            }
        }
    }

    // ---------- Entity ESP ----------
    public class EntityEsp extends Module {
        public EntityEsp() { super("Entity ESP"); }
        public void render(DrawContext ctx, int tick) {
            int color = animColor(config.colors.entity, tick);
            for (Entity e : mc.world.getEntities()) {
                if (e instanceof PlayerEntity || e.isPlayer() || e == mc.player) continue;
                if (!e.isAlive() || e.distanceTo(mc.player) > 64) continue;
                var pos = e.getLerpedPos(mc.getRenderTickCounter().getTickProgress(false));
                var top = screenOf(pos.add(0, e.getHeight() + 0.2, 0));
                double dist = mc.player.distanceTo(e);
                int col = depthFade(color, dist);
                if (config.visuals.glow) glowFill(ctx, new BlockPos((int)pos.x, (int)pos.y, (int)pos.z), 0.7, e.getHeight(), 0.7, col);
                if (config.esp.boxes) { box(ctx, new BlockPos((int)pos.x, (int)pos.y, (int)pos.z), 0.7, e.getHeight(), 0.7, col); outlineBox(ctx, new BlockPos((int)pos.x, (int)pos.y, (int)pos.z), 0.7, e.getHeight(), 0.7, col); }
                if (config.esp.names) label(ctx, e.getType().getName().getString(), (int)top.x - 12, (int)top.y - 10, col);
                if (config.esp.distance) label(ctx, String.format("%.0fm", dist), (int)top.x - 8, (int)top.y, col);
            }
        }
    }

    // ---------- Block ESP (Lager-Signatur, respektiert Fake-Filter) ----------
    public class BlockEsp extends Module {
        public BlockEsp() { super("Block ESP"); }
        public void render(DrawContext ctx, int tick) {
            int color = animColor(config.colors.block, tick);
            BlockPos center = mc.player.getBlockPos();
            for (BlockPos p : BlockPos.iterate(center.add(-32, -16, -32), center.add(32, 16, 32))) {
                var st = mc.world.getBlockState(p);
                if (!SusChunkFinder.STORAGE.contains(st.getBlock()) && !SusChunkFinder.REDSTONE.contains(st.getBlock())) continue;
                if (susChunk.isFakeAt(p)) continue; // Fake-Basen bleiben unsichtbar
                var sc = screenOf(p.toCenterPos());
                if (config.esp.boxes) box(ctx, p, 1, 1, 1, color);
                if (config.esp.lines && config.esp.distance) {
                    var ps = screenOf(mc.player.getEntityPos());
                    line(ctx, (int)ps.x, (int)ps.y, (int)sc.x, (int)sc.y, color);
                }
            }
        }
    }

    // ---------- Sus Chunk Finder (Kernstück) ----------
    public class SusChunkFinder extends Module {
        public static final Set<net.minecraft.block.Block> STORAGE = Set.of(
                net.minecraft.block.Blocks.CHEST, net.minecraft.block.Blocks.BARREL,
                net.minecraft.block.Blocks.HOPPER, net.minecraft.block.Blocks.DISPENSER,
                net.minecraft.block.Blocks.DROPPER, net.minecraft.block.Blocks.SHULKER_BOX,
                net.minecraft.block.Blocks.FURNACE, net.minecraft.block.Blocks.BLAST_FURNACE,
                net.minecraft.block.Blocks.SMOKER);
        public static final Set<net.minecraft.block.Block> REDSTONE = Set.of(
                net.minecraft.block.Blocks.OBSERVER, net.minecraft.block.Blocks.PISTON,
                net.minecraft.block.Blocks.STICKY_PISTON, net.minecraft.block.Blocks.REDSTONE_LAMP,
                net.minecraft.block.Blocks.COMPARATOR, net.minecraft.block.Blocks.REPEATER,
                net.minecraft.block.Blocks.TARGET, net.minecraft.block.Blocks.TRIPWIRE_HOOK,
                net.minecraft.block.Blocks.REDSTONE_BLOCK);
        public static final Set<net.minecraft.block.Block> DECOR = Set.of(
                net.minecraft.block.Blocks.LECTERN, net.minecraft.block.Blocks.BELL);
        // Armor Stands und Item Frames sind Entities, keine Blöcke — sie werden über das Entity-ESP abgedeckt.

        public static class Sus {
            public ChunkPos chunk; public int score; public int blocks; public String hash; public boolean fake; public boolean doubled;
            public boolean isolated;   // Stimmungs-Check: isoliert stehen
            public boolean hopperBad;  // Hopper-Richtung: einzelner Hopper ohne Ziel
            public boolean fleeting;   // Zeit-Verdacht: taucht auf und verschwindet
        }
        private final List<Sus> results = new ArrayList<>();
        private final Map<String, Integer> hashCount = new HashMap<>();
        private final Map<String, Integer> rotCount = new HashMap<>();
        private final Map<BlockPos, Long> activity = new HashMap<>();      // pos -> tick der Aktivität
        private final Map<BlockPos, Long> lightUpdates = new HashMap<>();  // pos -> tick des Licht-Updates
        private final Map<ChunkPos, Long> chunkSeen = new HashMap<>();    // chunk -> tick des ersten Sehens
        private final Map<ChunkPos, Long> chunkGone = new HashMap<>();   // chunk -> tick des letzten Sehens
        private final Set<ChunkPos> alerted = new HashSet<>();            // bereits gemeldete Chunks
        private int timer;

        public SusChunkFinder() { super("Sus Chunk Finder"); }

        public void tick() {
            if (mc.world == null || mc.player == null) return;
            if (++timer < config.sus.scanInterval) return;
            timer = 0;
            scan();
        }

        private void scan() {
            results.clear();
            long now = mc.world.getTime();
            // Player-Activity: Positionen aller Spieler merken
            for (var e : mc.world.getEntities()) {
                if (!(e instanceof PlayerEntity p) || p == mc.player) continue;
                activity.put(p.getBlockPos(), now);
            }
            // Licht-/Block-Updates: helle Blöcke im Umkreis als Aktivität werten
            for (BlockPos p : BlockPos.iterate(mc.player.getBlockPos().add(-48, -24, -48), mc.player.getBlockPos().add(48, 24, 48))) {
                var st = mc.world.getBlockState(p);
                if (st.contains(net.minecraft.state.property.Properties.LIT) && st.get(net.minecraft.state.property.Properties.LIT)) lightUpdates.put(p, now);
            }
            // Performance: alte Aktivitäts-/Licht-Einträge verwerfen, damit die Maps nicht wachsen
            activity.values().removeIf(t -> now - t > 200);
            lightUpdates.values().removeIf(t -> now - t > 200);
            hashCount.clear(); rotCount.clear();
            ChunkPos pc = new ChunkPos(mc.player.getBlockPos());
            int r = config.sus.radiusChunks;
            for (int cx = pc.x - r; cx <= pc.x + r; cx++) for (int cz = pc.z - r; cz <= pc.z + r; cz++) {
                if (!mc.world.getChunkManager().isChunkLoaded(cx, cz)) continue;
                WorldChunk ch = mc.world.getChunk(cx, cz);
                if (ch == null) continue;
                int score = 0, blocks = 0;
                StringBuilder sig = new StringBuilder();
                // Performance: nur geladene Sektionen des Chunks scannen, kein volles 384-hohes Gitter
                for (int sy = -4; sy <= 20; sy++) {
                    net.minecraft.world.chunk.ChunkSection sec = ch.getSection(sy);
                    if (sec == null || sec.isEmpty()) continue;
                    for (BlockPos p : BlockPos.iterate(new BlockPos(cx*16, sy*16, cz*16), new BlockPos(cx*16+15, sy*16+15, cz*16+15))) {
                        var b = mc.world.getBlockState(p).getBlock();
                        if (STORAGE.contains(b)) { score += 3; blocks++; sig.append('C'); }
                        else if (REDSTONE.contains(b)) { score += 2; blocks++; sig.append('R'); }
                        else if (DECOR.contains(b)) { score += 1; blocks++; sig.append('D'); }
                        if (blocks > 200) break;
                    }
                    if (blocks > 200) break;
                }
                // Anticheat-Fallback: Aktivität + Licht-Updates im Chunk
                score += activityInChunk(cx, cz);
                if (score < config.sus.minScore) continue;
                Sus s = new Sus();
                s.chunk = new ChunkPos(cx, cz); s.score = score; s.blocks = blocks;
                s.hash = hash(sig.toString());
                s.fake = isFake(s, cx, cz);
                s.doubled = isDoubled(s);
                hashCount.merge(s.hash, 1, Integer::sum);
                rotCount.merge(rotated(s.hash), 1, Integer::sum);
                results.add(s);
                // Zeit-Verdacht: Chunk merken
                chunkSeen.put(s.chunk, now);
                chunkGone.put(s.chunk, now);
            }
            // Nachtrag: gleiche Hashes -> fake
            for (Sus s : results) {
                if (config.sus.fakeHash && hashCount.getOrDefault(s.hash, 0) > 1) s.fake = true;
                if (config.sus.fakeRotate && rotCount.getOrDefault(rotated(s.hash), 0) > 1) s.fake = true;
            }
            // Doppelbasis-Regel: Fake direkt über echter Basis -> beide zeigen, nur die echte zählt
            if (config.sus.fakeStack) for (Sus s : results) if (!s.fake) for (Sus o : results) {
                if (o.fake && o.chunk.x == s.chunk.x && o.chunk.z == s.chunk.z) { o.fake = false; s.doubled = true; break; }
            }
            // Hopper-Richtung: einzelner Hopper ohne Ziel -> fake
            if (config.sus.fakeHopper) for (Sus s : results) {
                if (s.fake) continue;
                s.hopperBad = hasBadHopper(s);
                if (s.hopperBad) s.fake = true;
            }
            // Zeit-Verdacht: Chunk taucht auf und verschwindet -> "FLÜCHTIG"
            if (config.sus.fakeTime) for (Sus s : results) {
                if (s.fake) continue;
                Long seen = chunkSeen.get(s.chunk);
                Long gone = chunkGone.get(s.chunk);
                if (seen != null && gone != null && gone - seen < 200) { s.fleeting = true; }
            }
            // Base-Alert: neuer, nicht-faker Sus-Chunk -> Chat + Sound
            if (config.sus.baseAlert) for (Sus s : results) {
                if (s.fake || alerted.contains(s.chunk)) continue;
                alerted.add(s.chunk);
                mc.player.sendMessage(net.minecraft.text.Text.literal(
                        "§c[NOKEPP] §7Sus Chunk §f" + s.chunk.x + " §f| §f" + s.chunk.z + " §8(Score " + s.score + ", " + s.blocks + " Blöcke)"), false);
                mc.world.playSound(mc.player, s.chunk.x * 16 + 8.0, 64.0, s.chunk.z * 16 + 8.0,
                        SoundEvents.BLOCK_NOTE_BLOCK_PLING, SoundCategory.MASTER, 0.6f, 1.4f);
            }
        }

        private int activityInChunk(int cx, int cz) {
            int n = 0; long now = mc.world.getTime();
            for (var e : activity.entrySet()) {
                BlockPos p = e.getKey();
                if (p.getX() >> 4 == cx && p.getZ() >> 4 == cz && now - e.getValue() < 200) n += 2;
            }
            return n;
        }

        // Fake-Base-Logik
        private boolean isFake(Sus s, int cx, int cz) {
            // 50-Block-Regel: weit weg + Kisten/Hopper per Block-Update ohne Spieler in Nähe
            if (config.sus.fakeDistance) {
                BlockPos c = new BlockPos(cx*16+8, 64, cz*16+8);
                if (mc.player.getBlockPos().getSquaredDistance(c) > config.sus.fakeDistanceBlocks * config.sus.fakeDistanceBlocks) {
                    boolean playerNear = false;
                    for (PlayerEntity p : mc.world.getPlayers())
                        if (p.getBlockPos().getSquaredDistance(c) < config.sus.activityRadius * config.sus.activityRadius) playerNear = true;
                    if (!playerNear && hasFreshUpdates(c)) return true;
                }
            }
            return false;
        }
        private boolean hasFreshUpdates(BlockPos c) {
            long now = mc.world.getTime();
            for (var e : activity.entrySet())
                if (e.getKey().getSquaredDistance(c) < 4096 && now - e.getValue() < 100) return true;
            return false;
        }
        // Hopper-Richtung: echte Lager haben Hopper-Ketten, die in eine Truhe laufen. Fakes haben einzelne Hopper ohne Ziel.
        private boolean hasBadHopper(Sus s) {
            int hoppers = 0, chests = 0;
            WorldChunk ch = mc.world.getChunk(s.chunk.x, s.chunk.z);
            if (ch == null) return false;
            for (int sy = -4; sy <= 20; sy++) {
                net.minecraft.world.chunk.ChunkSection sec = ch.getSection(sy);
                if (sec == null || sec.isEmpty()) continue;
                for (BlockPos p : BlockPos.iterate(new BlockPos(s.chunk.x*16, sy*16, s.chunk.z*16), new BlockPos(s.chunk.x*16+15, sy*16+15, s.chunk.z*16+15))) {
                    var b = mc.world.getBlockState(p).getBlock();
                    if (b == net.minecraft.block.Blocks.HOPPER) hoppers++;
                    if (b == net.minecraft.block.Blocks.CHEST) chests++;
                }
            }
            return hoppers > 0 && chests == 0;
        }
        // Doppelbasis-Check: liegt eine Fake-Base direkt über einer echten (gleicher Chunk), wird die Fake-Markierung aufgehoben
        private boolean isDoubled(Sus s) {
            for (Sus o : results) if (o != s && !o.fake && o.chunk.equals(s.chunk)) return true;
            return false;
        }
        public boolean isFakeAt(BlockPos p) {
            for (Sus s : results) if (s.fake && p.getX() >> 4 == s.chunk.x && p.getZ() >> 4 == s.chunk.z) return true;
            return false;
        }
        private String hash(String s) { return Integer.toHexString(s.hashCode()); }
        private String rotated(String s) {
            // Rotations-Normalisierung: Sortierung + Spiegeln
            char[] a = s.toCharArray(); Arrays.sort(a);
            String r1 = new String(a);
            String reversed = new StringBuilder(r1).reverse().toString();
            return r1 + "|" + reversed;
        }

        public void render(DrawContext ctx, int tick) {
            for (Sus s : results) {
                if (s.fake) continue; // Fakes: kein Sus-Chunk, kein ESP, nichts
                // Score-Färbung: grün (niedrig) -> rot (hoch)
                int color = animColor(scoreColor(s.score), tick);
                BlockPos c = new BlockPos(s.chunk.x * 16 + 8, 64, s.chunk.z * 16 + 8);
                var screen = screenOf(c.toCenterPos());
                if (config.sus.overlay) {
                    // Heatmap-Look: halbtransparente Füllung + Eckakzente, Intensität nach Score
                    int alpha = 40 + scoreColor(s.score) % 60;
                    if (config.visuals.pulseOverlay) alpha += (int)((Math.sin(tick * 0.08) + 1) * 25); // Pulsieren
                    int fill = (color & 0xFFFFFF) | (Math.min(120, alpha) << 24);
                    var cam = mc.gameRenderer.getCamera();
                    var v1 = projectToScreen(new Vec3d(s.chunk.x*16, 68, s.chunk.z*16));
                    var v2 = projectToScreen(new Vec3d(s.chunk.x*16+16, 68, s.chunk.z*16+16));
                    ctx.fill((int)v1.x, (int)v1.y, (int)v2.x, (int)v2.y, fill);
                    box(ctx, new BlockPos(s.chunk.x*16, 60, s.chunk.z*16), 16, 8, 16, color);
                }
                if (config.esp.lines) {
                    var ps = screenOf(mc.player.getEntityPos());
                    line(ctx, (int)ps.x, (int)ps.y, (int)screen.x, (int)screen.y, color);
                }
                String tag = s.doubled ? "DOPP " : (s.fleeting ? "FLÜCHTIG " : "SUS ");
                // Doppelbasis: Fake über echter Basis -> beide zeigen, nur die echte zählt
                label(ctx, tag + s.score + " (" + s.blocks + ")", (int)screen.x - 14, (int)screen.y - 12, color);
            }
        }
        private int scoreColor(int score) {
            float t = Math.min(1.0f, score / 12.0f);
            return blend(0xFF22C55E, config.colors.sus, t);
        }
    }

    // ---------- AntiVanish (Anubis-Stil: Ghost-Chunk-Scan + Render-Override) ----------
    public class AntiVanish extends Module {
        public AntiVanish() { super("AntiVanish"); }
        public boolean isVanished(String name) { return vanished.containsKey(name); }
        // Erkannte vanished Spieler: Name -> letzte bekannte Position
        private final Map<String, Vec3d> vanished = new HashMap<>();
        private final Set<String> alerted = new HashSet<>();
        private int timer;
        public void tick() {
            if (mc.world == null || mc.player == null) return;
            if (++timer < 10) return; timer = 0;
            vanished.clear();
            // 1) Invisible-Entity-Erkennung: Spieler mit Unsichtbarkeitseffekt oder unsichtbar für uns
            for (PlayerEntity p : mc.world.getPlayers()) {
                if (p == mc.player) continue;
                if (p.isInvisible() || p.isInvisibleTo(mc.player)) vanished.put(p.getName().getString(), p.getEntityPos());
            }
            // 2) Tab-Abgleich: im Client vorhanden, aber nicht in der Tab-Liste -> vanished
            for (PlayerEntity p : mc.world.getPlayers()) {
                if (p == mc.player) continue;
                boolean inTab = false;
                if (mc.getNetworkHandler() != null) for (var entry : mc.getNetworkHandler().getPlayerList())
                    if (entry.getProfile().name().equals(p.getName().getString())) { inTab = true; break; }
                if (!inTab) vanished.put(p.getName().getString(), p.getEntityPos());
            }
            // 3) Staff-Live-Alert: neuer vanished Spieler in der Nähe -> Chat + Sound
            if (config.antiVanish.alert) for (String n : vanished.keySet()) {
                if (alerted.contains(n)) continue;
                alerted.add(n);
                mc.player.sendMessage(net.minecraft.text.Text.literal("§5[NOKEPP] §7Vanish erkannt: §f" + n), false);
                mc.world.playSound(mc.player, mc.player.getX(), mc.player.getY(), mc.player.getZ(),
                        SoundEvents.ENTITY_EXPERIENCE_ORB_PICKUP, SoundCategory.MASTER, 0.5f, 1.2f);
            }
            if (alerted.size() > 64) alerted.clear();
        }
        public void render(DrawContext ctx, int tick) {
            if (!config.antiVanish.ghost) return;
            int color = animColor(0xFFA855F7, tick); // Violett-Geisterlook
            for (var en : vanished.entrySet()) {
                Vec3d pos = en.getValue();
                if (pos == null) continue;
                double dist = mc.player.getEntityPos().distanceTo(pos);
                if (dist > config.antiVanish.range) continue;
                BlockPos bp = new BlockPos((int)pos.x, (int)pos.y, (int)pos.z);
                int col = depthFade(color, dist);
                // Full-Bright-Geist: gefüllte Silhouette durch Wände (kein Culling)
                if (config.visuals.glow) glowFill(ctx, bp, 0.6, 1.8, 0.6, col);
                // Hitbox-Tracking: farbiger Rand um die unsichtbare Box
                if (config.esp.boxes) { box(ctx, bp, 0.6, 1.8, 0.6, col); outlineBox(ctx, bp, 0.6, 1.8, 0.6, col); }
                if (config.esp.names) label(ctx, "§8[§5VANISHED§8] §f" + en.getKey(), (int)screenOf(pos.add(0, 2.1, 0)).x - 14, (int)screenOf(pos.add(0, 2.1, 0)).y - 10, col);
                if (config.esp.distance) label(ctx, String.format("%.0fm", dist), (int)screenOf(pos.add(0, 2.1, 0)).x - 8, (int)screenOf(pos.add(0, 2.1, 0)).y, col);
            }
        }
    }

    // ---------- Staff List (verschiebbar, füllt sich automatisch) ----------
    public class StaffList extends Module {
        public StaffList() { super("Staff List"); }
        // Rang -> Farbe
        private static final String[] RANKS = {"Owner", "Admin", "Mod", "Helper", "Dev", "Builder", "Booster"};
        private static final int[] RANK_COLORS = {0xFFEF4444, 0xFFF97316, 0xFFEAB308, 0xFF22C55E, 0xFF06B6D4, 0xFF3B82F6, 0xFF8B5CF6};
        private final List<String[]> entries = new ArrayList<>(); // [name, rang]
        private int x = 8, y = 80; boolean drag;
        public void tick() {
            x = config.staff.x; y = config.staff.y;
            if (mc.world == null) return;
            // Automatisch: alle Spieler mit Rang im Tab-Overlay einsammeln
            if (mc.getNetworkHandler() == null) return;
            entries.clear();
            for (var entry : mc.getNetworkHandler().getPlayerList()) {
                String name = entry.getProfile().name();
                String rank = rankOf(name);
                if (rank != null) entries.add(new String[]{name, rank});
            }
            entries.sort(Comparator.comparingInt(a -> rankIndex(a[1])));
        }
        private String rankOf(String name) {
            String n = name.toLowerCase();
            if (n.contains("owner")) return "Owner";
            if (n.contains("admin")) return "Admin";
            if (n.contains("mod")) return "Mod";
            if (n.contains("helper") || n.contains("helfer")) return "Helper";
            if (n.contains("dev")) return "Dev";
            if (n.contains("builder")) return "Builder";
            if (n.contains("boost")) return "Booster";
            return null;
        }
        private int rankIndex(String r) { for (int i = 0; i < RANKS.length; i++) if (RANKS[i].equals(r)) return i; return 99; }
        public void render(DrawContext ctx, int tick) {
            if (!config.staff.visible || entries.isEmpty()) return;
            int w = 90, h = 12 + entries.size() * 11;
            ctx.fill(x, y, x + w, y + h, 0x90101018);
            ctx.fill(x, y, x + w, y + 2, config.themeColor());
            ctx.drawTextWithShadow(mc.textRenderer,"§f§lStaff", x + 4, y + 4, 0xFFFFFF);
            int ty = y + 15;
            for (String[] e : entries) {
                int col = RANK_COLORS[rankIndex(e[1]) % RANK_COLORS.length];
                ctx.drawTextWithShadow(mc.textRenderer,"§7" + e[1] + " §8» §f" + e[0], x + 4, ty, col);
                ty += 11;
            }
        }
        public boolean mouseClicked(double mx, double my, int btn) {
            if (mx >= x && mx <= x + 90 && my >= y && my <= y + 12 + entries.size() * 11) { drag = true; return true; }
            return false;
        }
        public boolean mouseDragged(double mx, double my, int btn, double dx, double dy) {
            if (drag) { x = (int)mx - 45; y = (int)my - 6; return true; }
            return false;
        }
        public boolean mouseReleased(double mx, double my, int btn) {
            if (drag) { drag = false; config.staff.x = x; config.staff.y = y; NokeppClient.INSTANCE.saveConfig(); }
            return false;
        }
    }

    // ---------- HUD Editor (F6) ----------
    public class HudEditorScreen extends Screen {
        private String dragging;
        public HudEditorScreen() { super(Text.literal("NOKEPP HUD Editor")); }

        private void widget(DrawContext ctx, String label, int x, int y, int w, int h, boolean enabled) {
            int bg = enabled ? 0xB0101018 : 0x90505050;
            ctx.fill(x, y, x + w, y + h, bg);
            ctx.fill(x, y, x + w, y + 2, config.themeColor());
            ctx.drawTextWithShadow(mc.textRenderer, label + (enabled ? "" : " §c(AUS)"), x + 4, y + 5, 0xFFFFFFFF);
        }

        public void render(DrawContext ctx, int mx, int my, float dt) {
            ctx.fill(0, 0, width, height, 0xA0000000);
            ctx.drawTextWithShadow(mc.textRenderer, "HUD EDITOR", 8, 8, 0xFFFFFFFF);
            ctx.drawTextWithShadow(mc.textRenderer, "Linksklick + ziehen: verschieben | Rechtsklick: ein/aus | ESC: speichern", 8, 21, 0xFFCCCCCC);
            widget(ctx, "Keystrokes", config.hud.keystrokesX, config.hud.keystrokesY, 60, 54, config.hud.keystrokes);
            widget(ctx, "Armor HUD", config.hud.armorX, config.hud.armorY, 108, 28, config.hud.armor);
            widget(ctx, "Cooldown", config.hud.cooldownX, config.hud.cooldownY, 98, 23, config.hud.cooldown);
            ctx.drawTextWithShadow(mc.textRenderer, "Waypoints: F8 speichern | F9 letzten entfernen", 8, height - 20, 0xFFCCCCCC);
        }

        public boolean mouseClicked(Click click, boolean doubleClick) {
            int mx = (int) click.x(), my = (int) click.y();
            boolean right = click.button() == 1;
            if (inside(mx, my, config.hud.keystrokesX, config.hud.keystrokesY, 60, 54)) {
                if (right) config.hud.keystrokes = !config.hud.keystrokes; else dragging = "keys";
            } else if (inside(mx, my, config.hud.armorX, config.hud.armorY, 108, 28)) {
                if (right) config.hud.armor = !config.hud.armor; else dragging = "armor";
            } else if (inside(mx, my, config.hud.cooldownX, config.hud.cooldownY, 98, 23)) {
                if (right) config.hud.cooldown = !config.hud.cooldown; else dragging = "cooldown";
            } else return super.mouseClicked(click, doubleClick);
            saveConfig();
            return true;
        }

        private boolean inside(int mx, int my, int x, int y, int w, int h) {
            return mx >= x && mx <= x + w && my >= y && my <= y + h;
        }

        public boolean mouseDragged(Click click, double dx, double dy) {
            if (dragging == null) return super.mouseDragged(click, dx, dy);
            int moveX = (int) Math.round(dx), moveY = (int) Math.round(dy);
            if (dragging.equals("keys")) {
                config.hud.keystrokesX = Math.max(0, Math.min(width - 60, config.hud.keystrokesX + moveX));
                config.hud.keystrokesY = Math.max(0, Math.min(height - 54, config.hud.keystrokesY + moveY));
            } else if (dragging.equals("armor")) {
                config.hud.armorX = Math.max(0, Math.min(width - 108, config.hud.armorX + moveX));
                config.hud.armorY = Math.max(0, Math.min(height - 28, config.hud.armorY + moveY));
            } else if (dragging.equals("cooldown")) {
                config.hud.cooldownX = Math.max(0, Math.min(width - 98, config.hud.cooldownX + moveX));
                config.hud.cooldownY = Math.max(0, Math.min(height - 23, config.hud.cooldownY + moveY));
            }
            return true;
        }

        public boolean mouseReleased(Click click) {
            if (dragging != null) {
                dragging = null;
                saveConfig();
                return true;
            }
            return super.mouseReleased(click);
        }

        public void close() { saveConfig(); super.close(); }
    }

    // ---------- ClickGui (Rechts-Shift) ----------
    public class ClickGui extends Screen {
        private static class Panel { Module m; int x, y; boolean drag, open; int ox, oy; }
        private final List<Panel> panels = new ArrayList<>();
        private static final String[] ANIMS = {"pulse", "rainbow", "fade", "off"};
        public ClickGui() { super(Text.literal(NAME + " Menü")); int x = 20;
            for (Module m : modules) { Panel p = new Panel(); p.m = m; p.x = x; p.y = 20; panels.add(p); x += 130; } }
        protected void init() { super.init(); }
        public void render(DrawContext ctx, int mx, int my, float dt) {
            ctx.fill(0, 0, width, height, 0x90000000);
            for (Panel p : panels) {
                int h = p.open ? 150 : 24;
                ctx.fill(p.x, p.y, p.x + 120, p.y + h, 0xDD101018);
                ctx.fill(p.x, p.y, p.x + 120, p.y + 3, p.m.enabled ? 0xFF22C55E : 0xFFEF4444);
                ctx.drawTextWithShadow(mc.textRenderer,p.m.name, p.x + 4, p.y + 5, 0xFFFFFF);
                ctx.drawTextWithShadow(mc.textRenderer,p.m.enabled ? "AN" : "AUS", p.x + 4, p.y + 14, p.m.enabled ? 0xFF22C55E : 0xFFEF4444);
                if (p.open) {
                    int y = p.y + 26;
                    ctx.drawTextWithShadow(mc.textRenderer,"Animation: " + config.esp.animation, p.x + 4, y, 0xCCCCCC); y += 11;
                    ctx.drawTextWithShadow(mc.textRenderer,"Linien: " + on(config.esp.lines), p.x + 4, y, 0xCCCCCC); y += 11;
                    ctx.drawTextWithShadow(mc.textRenderer,"Boxen: " + on(config.esp.boxes), p.x + 4, y, 0xCCCCCC); y += 11;
                    ctx.drawTextWithShadow(mc.textRenderer,"Namen: " + on(config.esp.names), p.x + 4, y, 0xCCCCCC); y += 11;
                    ctx.drawTextWithShadow(mc.textRenderer,"Distanz: " + on(config.esp.distance), p.x + 4, y, 0xCCCCCC); y += 11;
                    ctx.drawTextWithShadow(mc.textRenderer,"Outline: " + on(config.visuals.outline), p.x + 4, y, 0xCCCCCC); y += 11;
                    ctx.drawTextWithShadow(mc.textRenderer,"Theme: " + (config.visuals.theme + 1) + "/" + Config.THEMES.length, p.x + 4, y, 0xCCCCCC); y += 11;
                    if (p.m == susChunk) {
                        ctx.drawTextWithShadow(mc.textRenderer,"Radius: " + config.sus.radiusChunks + " Chunks", p.x + 4, y, 0xCCCCCC); y += 11;
                        ctx.drawTextWithShadow(mc.textRenderer,"Min-Score: " + config.sus.minScore, p.x + 4, y, 0xCCCCCC); y += 11;
                        ctx.drawTextWithShadow(mc.textRenderer,"Base-Alert: " + on(config.sus.baseAlert), p.x + 4, y, 0xCCCCCC); y += 11;
                        String fakeRules = "Fake-Regeln: " + (config.sus.fakeHash ? "H " : "") + (config.sus.fakeRotate ? "R " : "") + (config.sus.fakeDistance ? "D " : "") + (config.sus.fakeStack ? "S " : "") + (config.sus.fakeHopper ? "K " : "") + (config.sus.fakeTime ? "Z" : "");
                        ctx.drawTextWithShadow(mc.textRenderer, fakeRules, p.x + 4, y, 0xCCCCCC);
                    }
                }
            }
            ctx.drawTextWithShadow(mc.textRenderer,"Klick: aufklappen | Rechtsklick: an/aus | Ziehen: verschieben | ESC: schließen", 8, height - 14, 0xCCCCCC);
        }
        private String on(boolean b) { return b ? "AN" : "AUS"; }
        public boolean mouseClicked(Click click, boolean doubleClick) {
            double mx = click.x(), my = click.y(); int btn = click.button();
            if (staffList.mouseClicked(mx, my, btn)) return true;
            for (Panel p : panels) if (mx >= p.x && mx <= p.x + 120 && my >= p.y && my <= p.y + (p.open ? 150 : 24)) {
                if (btn == 1) { p.m.enabled = !p.m.enabled; saveConfig(); }
                else if (btn == 0) {
                    // Klick auf den Header klappt auf/zu; im offenen Bereich schaltet es Optionen
                    if (my < p.y + 24) p.open = !p.open;
                    else {
                        int y = p.y + 26;
                        if (p.m == susChunk) {
                            if (my >= y && my < y + 11) { config.sus.radiusChunks = (config.sus.radiusChunks % 16) + 1; }
                            else if (my >= y + 11 && my < y + 22) { config.sus.minScore = (config.sus.minScore % 10) + 1; }
                            else if (my >= y + 22 && my < y + 33) { config.sus.baseAlert = !config.sus.baseAlert; }
                            else if (my >= y + 33 && my < y + 44) { config.sus.fakeHash = !config.sus.fakeHash; }
                            else if (my >= y + 44 && my < y + 55) { config.sus.fakeRotate = !config.sus.fakeRotate; }
                            else if (my >= y + 55 && my < y + 66) { config.sus.fakeDistance = !config.sus.fakeDistance; }
                            else if (my >= y + 66 && my < y + 77) { config.sus.fakeStack = !config.sus.fakeStack; }
                            else if (my >= y + 77 && my < y + 88) { config.sus.fakeHopper = !config.sus.fakeHopper; }
                            else if (my >= y + 88 && my < y + 99) { config.sus.fakeTime = !config.sus.fakeTime; }
                        } else {
                            if (my >= y && my < y + 11) { config.esp.animation = ANIMS[(Arrays.asList(ANIMS).indexOf(config.esp.animation) + 1) % ANIMS.length]; }
                            else if (my >= y + 11 && my < y + 22) { config.esp.lines = !config.esp.lines; }
                            else if (my >= y + 22 && my < y + 33) { config.esp.boxes = !config.esp.boxes; }
                            else if (my >= y + 33 && my < y + 44) { config.esp.names = !config.esp.names; }
                            else if (my >= y + 44 && my < y + 55) { config.esp.distance = !config.esp.distance; }
                            else if (my >= y + 55 && my < y + 66) { config.visuals.outline = !config.visuals.outline; }
                            else if (my >= y + 66 && my < y + 77) { config.visuals.theme = (config.visuals.theme + 1) % Config.THEMES.length; }
                        }
                        saveConfig();
                    }
                }
                p.drag = true; p.ox = (int)mx - p.x; p.oy = (int)my - p.y; return true;
            }
            return super.mouseClicked(click, doubleClick);
        }
        public boolean mouseDragged(Click click, double dx, double dy) {
            double mx = click.x(), my = click.y(); int btn = click.button();
            if (staffList.mouseDragged(mx, my, btn, dx, dy)) return true;
            for (Panel p : panels) if (p.drag) { p.x += (int) dx; p.y += (int) dy; }
            return super.mouseDragged(click, dx, dy);
        }
        public boolean mouseReleased(Click click) {
            if (staffList.mouseReleased(click.x(), click.y(), click.button())) return true;
            for (Panel p : panels) p.drag = false;
            return super.mouseReleased(click);
        }
        public void close() { saveConfig(); super.close(); }
    }
}