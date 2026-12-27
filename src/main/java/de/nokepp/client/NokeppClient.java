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

import de.nokepp.client.render.*;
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
    public final EffectsRenderer effects = new EffectsRenderer();
    public ItemEsp itemEsp;
    public FxModule fxModule;
    public KeyBinding menuKey, freecamKey, slowSwingKey, freeLookKey, staffKey;
    public KeyBinding hudEditorKey, waypointAddKey, waypointRemoveKey;
    public boolean freecam = false, slowSwing = false, freeLook = false;
    // 3D-Shrink: Blockposition -> Start-Tick des Schrumpfens
    public final Map<BlockPos, Long> shrink = new HashMap<>();
    private BlockPos lastTargetedBlock = null;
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
        modules.add(itemEsp = new ItemEsp());
        modules.add(fxModule = new FxModule());
        net.fabricmc.fabric.api.event.player.AttackEntityCallback.EVENT.register((player, world, hand, entity, hit) -> {
            if (world.isClient() && player == mc.player) {
                if (fxModule.enabled) effects.attack(entity);
                onHit();
            }
            return net.minecraft.util.ActionResult.PASS;
        });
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
            effects.tick();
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
        ProjectionUtils.begin(mc);
        int accent = config.themeColor();

        if (config.visuals.screenVignette) HudOverlayRenderer.vignette(ctx, accent, 38, 14);
        if (config.visuals.blockOverlay) renderBlockSelection(ctx);
        if (config.visuals.shrink3d) renderShrink(ctx);
        if (config.visuals.selfChams || config.visuals.handChams) renderSelfChams(ctx);

        for (Module m : modules) if (m.enabled && m.hud && m != staffList) m.render(ctx, tick);
        if (config.visuals.nametagTags) renderNametagTags(ctx);
        staffList.render(ctx, tick);
        if (config.hud.keystrokes) renderKeystrokes(ctx);
        if (config.hud.armor) renderArmorHud(ctx);
        if (config.hud.cooldown) renderCooldownHud(ctx);
        if (config.hud.waypoints) renderWaypoints(ctx);
        renderModuleList(ctx);
        if (config.visuals.watermark) HudOverlayRenderer.watermark(ctx, NAME + " v1.3", accent);
        if (config.visuals.crosshair) HudOverlayRenderer.crosshair(ctx, accent);
        if (config.visuals.hitShake && hitPulse > 0) {
            HudOverlayRenderer.vignette(ctx, 0xFFFF2222, hitPulse * 14, 22);
            hitPulse--;
        }
    }

    private void renderModuleList(DrawContext ctx) {
        List<String> rows = new ArrayList<>();
        for (Module m : modules) if (m.enabled) rows.add(m.name);
        if (freecam) rows.add("Freecam");
        if (slowSwing) rows.add("Slow Swing");
        if (freeLook) rows.add("Free Look");
        rows.sort(Comparator.comparingInt((String row) -> mc.textRenderer.getWidth(row)).reversed());
        int y = 4;
        RenderUtils.panel(ctx, 4, y, mc.textRenderer.getWidth("§l" + NAME) + 14, 14, config.themeColor());
        ctx.drawTextWithShadow(mc.textRenderer, "§l" + NAME, 11, y + 3, 0xFFFFFFFF);
        y += 17;
        for (String row : rows) {
            RenderUtils.panel(ctx, 4, y, mc.textRenderer.getWidth(row) + 12, 12, config.themeColor());
            ctx.drawTextWithShadow(mc.textRenderer, row, 10, y + 2, 0xFFE5E7EB);
            y += 13;
        }
    }

    private final Map<String, Float> keyFade = new HashMap<>();

    private void drawHudKey(DrawContext ctx, String label, int x, int y, int w, boolean pressed) {
        float f = keyFade.getOrDefault(label, 0f);
        float step = Math.min(1f, mc.getRenderTickCounter().getDynamicDeltaTicks() * 0.6f);
        f += ((pressed ? 1f : 0f) - f) * step;
        keyFade.put(label, f);
        RenderUtils.round(ctx, x, y, x + w, y + 16,
                RenderUtils.mix(0xB80E0F16, config.themeColor(), f));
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
        RenderUtils.panel(ctx, x, y, 108, 28, config.themeColor());
        EquipmentSlot[] armorSlots = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
        for (int slot = 0; slot < armorSlots.length; slot++) {
            var stack = mc.player.getEquippedStack(armorSlots[slot]);
            int sx = x + 6 + slot * 25;
            if (!stack.isEmpty()) {
                ctx.drawItem(stack, sx, y + 3);
                if (stack.isDamageable()) {
                    float durability = 1.0f - stack.getDamage() / (float) Math.max(1, stack.getMaxDamage());
                    int bar = Math.max(0, Math.min(16, Math.round(16 * durability)));
                    ctx.fill(sx, y + 22, sx + 16, y + 24, 0x60000000);
                    ctx.fill(sx, y + 22, sx + bar, y + 24,
                            durability > 0.25f ? 0xFF22C55E : 0xFFEF4444);
                }
            } else RenderUtils.round(ctx, sx + 5, y + 8, sx + 11, y + 14, 0x40FFFFFF);
        }
    }

    private void renderCooldownHud(DrawContext ctx) {
        int x = config.hud.cooldownX, y = config.hud.cooldownY;
        float progress = Math.max(0f, Math.min(1f, mc.player.getAttackCooldownProgress(0f)));
        RenderUtils.panel(ctx, x, y, 98, 23, config.themeColor());
        ctx.drawTextWithShadow(mc.textRenderer, "Attack " + Math.round(progress * 100) + "%", x + 6, y + 4, 0xFFFFFFFF);
        ctx.fill(x + 6, y + 16, x + 92, y + 19, 0x40FFFFFF);
        ctx.fill(x + 6, y + 16, x + 6 + Math.round(86 * progress), y + 19,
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
            float[] screen = ProjectionUtils.point(worldPos);
            if (screen == null) continue;
            double distance = mc.player.getEntityPos().distanceTo(worldPos);
            WorldOverlayRenderer.pill(ctx, waypoint.name + " §7" + Math.round(distance) + "m",
                    screen[0], screen[1] - 6, config.themeColor());
            RenderUtils.round(ctx, (int) screen[0] - 3, (int) screen[1] - 3,
                    (int) screen[0] + 3, (int) screen[1] + 3, config.themeColor());
        }
    }

    private void renderBlockSelection(DrawContext ctx) {
        if (!(mc.crosshairTarget instanceof BlockHitResult hit)
                || hit.getType() != net.minecraft.util.hit.HitResult.Type.BLOCK) return;
        BlockPos pos = hit.getBlockPos();
        int color = RenderUtils.alpha(config.themeColor(), 0.6f + 0.4f * RenderUtils.wave(3.2));
        WorldOverlayRenderer.box(ctx, WorldOverlayRenderer.corners(
                new Vec3d(pos.getX(), pos.getY(), pos.getZ()), 1, 1, 1), color, false);
    }

    private void renderShrink(DrawContext ctx) {
        float delta = mc.getRenderTickCounter().getTickProgress(false);
        Iterator<Map.Entry<BlockPos, Long>> it = shrink.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<BlockPos, Long> entry = it.next();
            float age = mc.world.getTime() - entry.getValue() + delta;
            if (age >= config.visuals.shrinkTicks || age < 0) { it.remove(); continue; }
            float progress = age / Math.max(1, config.visuals.shrinkTicks);
            float left = 1f - progress;
            double size = 1.0 - progress * progress;
            Vec3d origin = entry.getKey().toCenterPos().add(-size * 0.5, -size * 0.5, -size * 0.5);
            var corners = WorldOverlayRenderer.corners(origin, size, size, size);
            WorldOverlayRenderer.fill(ctx, corners, RenderUtils.alpha(config.themeColor(), 0.3f * left));
            WorldOverlayRenderer.box(ctx, corners, RenderUtils.alpha(config.themeColor(), left), false);
        }
    }

    /** Projizierte Silhouette in Third-Person; echtes Material-Chams benötigt einen Entity-Render-Layer. */
    private void renderSelfChams(DrawContext ctx) {
        if (mc.gameRenderer.getCamera().getCameraPos().squaredDistanceTo(mc.player.getEyePos()) < 0.01) return;
        if (!config.visuals.selfChams) return;
        Vec3d pos = mc.player.getLerpedPos(mc.getRenderTickCounter().getTickProgress(false));
        var corners = WorldOverlayRenderer.corners(pos.add(-0.3, 0, -0.3),
                0.6, mc.player.getHeight(), 0.6);
        WorldOverlayRenderer.shape(ctx, corners, config.themeColor(), true, false);
    }

    private void renderNametagTags(DrawContext ctx) {
        if (mc.world == null || mc.player == null) return;
        for (PlayerEntity player : mc.world.getPlayers()) {
            if (player == mc.player || player.distanceTo(mc.player) > config.esp.range) continue;
            String name = player.getName().getString();
            String tag = "";
            if (antiVanish.isVanished(name)) tag = "§cVANISH";
            else if (staffList.enabled) {
                String rank = staffList.rankOf(name);
                if (rank != null) tag = "§6" + rank.toUpperCase(Locale.ROOT);
            }
            if (tag.isEmpty()) continue;
            float[] pos = ProjectionUtils.point(player.getLerpedPos(mc.getRenderTickCounter().getTickProgress(false))
                    .add(0, player.getHeight() + 0.35, 0));
            if (pos == null) continue;
            WorldOverlayRenderer.pill(ctx, tag, pos[0], pos[1] - 28, config.themeColor());
        }
    }

    /** Legacy helper für die noch bestehenden HUD-/Modul-Renderpfade. */
    private void drawScreenLine(DrawContext ctx, int x1, int y1, int x2, int y2, int color) {
        RenderUtils.line(ctx, x1, y1, x2, y2, Math.max(1, Math.min(4, config.esp.lineWidth)), color);
    }

    private boolean projectBox(DrawContext ctx, Vec3d origin, double w, double h, double d,
                               int color, boolean cornersOnly) {
        var c = WorldOverlayRenderer.corners(origin, w, h, d);
        WorldOverlayRenderer.box(ctx, c, color, cornersOnly);
        return true;
    }

    private Vec3d projectToScreen(Vec3d worldPos) {
        float[] p = ProjectionUtils.point(worldPos);
        return p == null ? new Vec3d(Double.NaN, Double.NaN, Double.NaN)
                : new Vec3d(p[0], p[1], 0);
    }

    private int blend(int a, int b, float t) { return RenderUtils.mix(a, b, t); }

    private int hitPulse = 0;
    public void onHit() { if (config.visuals.hitShake) hitPulse = 8; }

    // ---------- Config ----------
    public void loadConfig() {
        try { if (configFile.exists()) config = gson.fromJson(Files.readString(configFile.toPath()), Config.class); }
        catch (Exception e) { config = new Config(); }
        if (config == null) config = new Config();
        if (config.colors == null) config.colors = new Config.Colors();
        if (config.sus == null) config.sus = new Config.Sus();
        if (config.fx == null) config.fx = new Config.Fx();
        if (config.esp == null) config.esp = new Config.Esp();
        if (config.visuals == null) config.visuals = new Config.Visuals();
        if (config.antiVanish == null) config.antiVanish = new Config.AntiVanishCfg();
        if (config.staff == null) config.staff = new Config.StaffCfg();
        if (config.hud == null) config.hud = new Config.HudCfg();
        if (config.waypoints == null) config.waypoints = new ArrayList<>();
        config.visuals.clamp();
        if (config.esp.animation == null) config.esp.animation = "pulse";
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
        public Fx fx = new Fx();
        public static class Fx {
            public boolean hitParticles = true, hitMarker = true, damageNumbers = true, targetHud = true;
            public boolean jumpCircle = true, trail = false, chinaHat = false, radar = true;
        }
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
            public float lineThickness = 1.0f;
            public float glowIntensity = 1.0f;
            public float glowAlpha = 0.14f;
            public float cornerLength = 0.24f;
            public float outlineStrength = 0.65f;
            public float tracerCurvature = 0.08f;
            public float tracerAlpha = 0.9f;
            public float chunkAlpha = 0.16f;
            public int renderDistance = 192;

            void clamp() {
                lineThickness = range(lineThickness, 0.5f, 4f);
                glowIntensity = range(glowIntensity, 0f, 2f);
                glowAlpha = range(glowAlpha, 0f, 0.5f);
                cornerLength = range(cornerLength, 0.08f, 0.5f);
                outlineStrength = range(outlineStrength, 0f, 1f);
                tracerCurvature = range(tracerCurvature, 0f, 0.25f);
                tracerAlpha = range(tracerAlpha, 0.1f, 1f);
                chunkAlpha = range(chunkAlpha, 0f, 0.5f);
                renderDistance = Math.max(16, Math.min(512, renderDistance));
                shrinkTicks = Math.max(8, Math.min(14, shrinkTicks));
            }
            private static float range(float value, float min, float max) {
                return Float.isFinite(value) ? Math.max(min, Math.min(max, value)) : min;
            }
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
            int full = base | 0xFF000000;
            double time = RenderUtils.time();
            return switch (config.esp.animation == null ? "pulse" : config.esp.animation) {
                case "pulse" -> RenderUtils.mix(full, 0xFFFFFFFF, RenderUtils.wave(2.0) * 0.35f);
                case "fade" -> RenderUtils.alpha(full, 0.55f + 0.45f * RenderUtils.wave(1.5));
                case "rainbow" -> java.awt.Color.HSBtoRGB((float) (time / 8.0 % 1.0), 0.65f, 1f);
                case "smooth" -> RenderUtils.mix(full, config.themeColor(), RenderUtils.wave(1.0));
                default -> full;
            };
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
        /** Gemeinsames Layout für Player-, Entity- und Vanish-ESP. */
        protected void target(DrawContext ctx, Vec3d pos, double width, double height, int color,
                              String name, double distance, float health) {
            var c = WorldOverlayRenderer.corners(pos.add(-width / 2, 0, -width / 2), width, height, width);
            WorldOverlayRenderer.shape(ctx, c, color, config.esp.boxes, config.esp.corners);
            float[] bounds = WorldOverlayRenderer.bounds(c);
            if (bounds == null) return;
            if (bounds[2] < 0 || bounds[0] > mc.getWindow().getScaledWidth()
                    || bounds[3] < 0 || bounds[1] > mc.getWindow().getScaledHeight()) return;
            float center = (bounds[0] + bounds[2]) / 2f, y = bounds[1] - 3;
            if (config.esp.distance) {
                WorldOverlayRenderer.pill(ctx, "§7" + Math.round(distance) + "m", center, y, color);
                y -= 13;
            }
            if (config.esp.names) WorldOverlayRenderer.pill(ctx, name, center, y, color);
            if (config.esp.healthBar && health >= 0) WorldOverlayRenderer.healthBar(ctx, bounds, health);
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
            float delta = mc.getRenderTickCounter().getTickProgress(false);
            for (Entity entity : mc.world.getEntities()) {
                if (!(entity instanceof PlayerEntity player) || player == mc.player) continue;
                double dist = mc.player.distanceTo(entity);
                if (dist > config.visuals.renderDistance) continue;
                Vec3d pos = entity.getLerpedPos(delta);
                int col = depthFade(color, dist);
                if (config.esp.lines) WorldOverlayRenderer.tracer(ctx,
                        pos.add(0, entity.getHeight() / 2.0, 0), col);
                target(ctx, pos, entity.getWidth(), entity.getHeight(), col,
                        player.getName().getString(), dist,
                        player.getHealth() / Math.max(1f, player.getMaxHealth()));
            }
        }
    }

    // ---------- Entity ESP ----------
    public class EntityEsp extends Module {
        public EntityEsp() { super("Entity ESP"); }
        public void render(DrawContext ctx, int tick) {
            int color = animColor(config.colors.entity, tick);
            float delta = mc.getRenderTickCounter().getTickProgress(false);
            for (Entity entity : mc.world.getEntities()) {
                if (entity instanceof PlayerEntity || entity.isPlayer() || entity == mc.player) continue;
                if (itemEsp != null && itemEsp.enabled && entity instanceof net.minecraft.entity.ItemEntity) continue;
                if (!entity.isAlive()) continue;
                double dist = mc.player.distanceTo(entity);
                if (dist > 64) continue;
                target(ctx, entity.getLerpedPos(delta), entity.getWidth(), entity.getHeight(),
                        depthFade(color, dist), entity.getType().getName().getString(), dist, -1f);
            }
        }
    }

    // ---------- Block ESP: periodischer Scan mit Distanzsortierung ----------
    public class BlockEsp extends Module {
        public BlockEsp() { super("Block ESP"); }
        private final List<BlockPos> found = new ArrayList<>();
        private long lastScan = Long.MIN_VALUE;
        private Object scannedWorld;

        private void refresh() {
            long now = mc.world.getTime();
            if (scannedWorld == mc.world && now >= lastScan && now - lastScan < 10) return;
            scannedWorld = mc.world;
            lastScan = now;
            found.clear();
            BlockPos center = mc.player.getBlockPos();
            for (BlockPos pos : BlockPos.iterate(center.add(-32, -16, -32), center.add(32, 16, 32))) {
                var state = mc.world.getBlockState(pos);
                if (!SusChunkFinder.STORAGE.contains(state.getBlock())
                        && !SusChunkFinder.REDSTONE.contains(state.getBlock())) continue;
                if (susChunk.isFakeAt(pos)) continue;
                found.add(pos.toImmutable());
            }
            found.sort(Comparator.comparingDouble(pos -> pos.getSquaredDistance(center)));
            if (found.size() > 120) found.subList(120, found.size()).clear();
        }

        public void render(DrawContext ctx, int tick) {
            refresh();
            int color = animColor(config.colors.block, tick);
            int tracers = 0;
            for (BlockPos pos : found) {
                Vec3d center = pos.toCenterPos();
                int col = depthFade(color, mc.player.getEntityPos().distanceTo(center));
                var c = WorldOverlayRenderer.corners(new Vec3d(pos.getX(), pos.getY(), pos.getZ()), 1, 1, 1);
                WorldOverlayRenderer.shape(ctx, c, col, config.esp.boxes, config.esp.corners);
                if (config.esp.lines && tracers++ < 6) WorldOverlayRenderer.tracer(ctx, center, col);
            }
        }
    }

    public class ItemEsp extends Module {
        public ItemEsp() { super("Item ESP"); }
        public void render(DrawContext ctx, int tick) { effects.renderItems(ctx); }
    }

    public class FxModule extends Module {
        public FxModule() { super("Visual FX"); }
        public void render(DrawContext ctx, int tick) { effects.render(ctx); }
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
                // Chunk#getSection erwartet einen Array-Index (0..sectionCount-1), keine absolute Section-Y-Koordinate.
                // Die Welt-Unterkante liefert die passende Block-Y-Koordinate für Index 0.
                int bottomY = mc.world.getBottomY();
                net.minecraft.world.chunk.ChunkSection[] sections = ch.getSectionArray();
                for (int sectionIndex = 0; sectionIndex < sections.length; sectionIndex++) {
                    net.minecraft.world.chunk.ChunkSection sec = sections[sectionIndex];
                    if (sec == null || sec.isEmpty()) continue;
                    int sectionY = bottomY + (sectionIndex << 4);
                    for (BlockPos p : BlockPos.iterate(new BlockPos(cx*16, sectionY, cz*16), new BlockPos(cx*16+15, sectionY+15, cz*16+15))) {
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
            // Auch hier echte Section-Array-Indizes verwenden; negative Welt-Section-Y-Werte sind keine Indizes.
            int bottomY = mc.world.getBottomY();
            net.minecraft.world.chunk.ChunkSection[] sections = ch.getSectionArray();
            for (int sectionIndex = 0; sectionIndex < sections.length; sectionIndex++) {
                net.minecraft.world.chunk.ChunkSection sec = sections[sectionIndex];
                if (sec == null || sec.isEmpty()) continue;
                int sectionY = bottomY + (sectionIndex << 4);
                for (BlockPos p : BlockPos.iterate(new BlockPos(s.chunk.x*16, sectionY, s.chunk.z*16), new BlockPos(s.chunk.x*16+15, sectionY+15, s.chunk.z*16+15))) {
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
            for (Sus result : results) {
                if (result.fake || result.chunk == null) continue;
                int color = animColor(scoreColor(result.score), tick);
                double x = result.chunk.x * 16.0, z = result.chunk.z * 16.0;
                Vec3d center = new Vec3d(x + 8, 68, z + 8);
                if (config.sus.overlay) {
                    float pulse = config.visuals.pulseOverlay
                            ? 0.7f + 0.3f * RenderUtils.wave(2.4) : 1f;
                    var top = WorldOverlayRenderer.corners(new Vec3d(x, 68, z), 16, 0.02, 16);
                    WorldOverlayRenderer.fill(ctx, top,
                            RenderUtils.alpha(color, config.visuals.chunkAlpha * pulse));
                    var volume = WorldOverlayRenderer.corners(new Vec3d(x, 60, z), 16, 8, 16);
                    WorldOverlayRenderer.box(ctx, volume, color, config.esp.corners);
                }
                if (config.esp.lines) WorldOverlayRenderer.tracer(ctx, center, color);
                float[] screen = ProjectionUtils.point(center);
                if (screen == null) continue;
                String tag = result.doubled ? "DOPP " : (result.fleeting ? "FLÜCHTIG " : "SUS ");
                WorldOverlayRenderer.pill(ctx,
                        "§7" + (result.chunk.x * 16 + 8) + " / " + (result.chunk.z * 16 + 8),
                        screen[0], screen[1] - 4, color);
                WorldOverlayRenderer.pill(ctx,
                        tag + result.score + " (" + result.blocks + ")",
                        screen[0], screen[1] - 17, color);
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
            if (!config.antiVanish.ghost || mc.player == null) return;
            int color = animColor(0xFFA855F7, tick);
            for (var entry : vanished.entrySet()) {
                Vec3d pos = entry.getValue();
                if (pos == null) continue;
                double distance = mc.player.getEntityPos().distanceTo(pos);
                if (distance > config.antiVanish.range) continue;
                target(ctx, pos, 0.6, 1.8, depthFade(color, distance),
                        "§8[§5VANISHED§8] §f" + entry.getKey(), distance, -1f);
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
        private static final String[] ANIMS = {"pulse", "rainbow", "fade", "smooth", "off"};
        public ClickGui() { super(Text.literal(NAME + " Menü"));
            for (Module m : modules) {
                Panel p = new Panel(); p.m = m;
                p.x = 20 + (panels.size() % 4) * 126;
                p.y = 20 + (panels.size() / 4) * 160;
                panels.add(p);
            }
        }
        protected void init() { super.init(); }
        public void render(DrawContext ctx, int mx, int my, float dt) {
            ctx.fill(0, 0, width, height, 0x90000000);
            for (Panel p : panels) {
                int h = p.open ? 150 : 24;
                RenderUtils.panel(ctx, p.x, p.y, 120, h, p.m.enabled ? config.themeColor() : 0xFF4B5563);
                ctx.drawTextWithShadow(mc.textRenderer, p.m.name, p.x + 4, p.y + 5, 0xFFFFFFFF);
                ctx.drawTextWithShadow(mc.textRenderer, p.m.enabled ? "AN" : "AUS", p.x + 4, p.y + 14,
                        p.m.enabled ? 0xFF22C55E : 0xFFEF4444);
                if (p.open && p.m == fxModule) {
                    int y = p.y + 26;
                    String[] rows = {
                            "Kill-Animation: " + on(config.visuals.killEffects),
                            "Hit-Partikel: " + on(config.fx.hitParticles),
                            "Hit-Marker: " + on(config.fx.hitMarker),
                            "Schadenszahlen: " + on(config.fx.damageNumbers),
                            "Target-HUD: " + on(config.fx.targetHud),
                            "Jump-Circle: " + on(config.fx.jumpCircle),
                            "Trail: " + on(config.fx.trail),
                            "China-Hat: " + on(config.fx.chinaHat),
                            "Radar: " + on(config.fx.radar)
                    };
                    for (String row : rows) {
                        ctx.drawTextWithShadow(mc.textRenderer, row, p.x + 6, y, 0xFFCCCCCC);
                        y += 11;
                    }
                } else if (p.open) {
                    int y = p.y + 26;
                    ctx.drawTextWithShadow(mc.textRenderer,"Animation: " + config.esp.animation, p.x + 4, y, 0xFFCCCCCC); y += 11;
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
                        if (p.m == fxModule) {
                            int row = my >= y ? (int) ((my - y) / 11) : -1;
                            switch (row) {
                                case 0 -> config.visuals.killEffects = !config.visuals.killEffects;
                                case 1 -> config.fx.hitParticles = !config.fx.hitParticles;
                                case 2 -> config.fx.hitMarker = !config.fx.hitMarker;
                                case 3 -> config.fx.damageNumbers = !config.fx.damageNumbers;
                                case 4 -> config.fx.targetHud = !config.fx.targetHud;
                                case 5 -> config.fx.jumpCircle = !config.fx.jumpCircle;
                                case 6 -> config.fx.trail = !config.fx.trail;
                                case 7 -> config.fx.chinaHat = !config.fx.chinaHat;
                                case 8 -> config.fx.radar = !config.fx.radar;
                                default -> { }
                            }
                        } else if (p.m == susChunk) {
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