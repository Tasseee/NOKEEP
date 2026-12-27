package de.nokepp.client.render;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.Camera;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector4f;

/** Welt-zu-Bildschirm-Projektion mit Near-Plane- und Bildschirm-Clipping. */
public final class ProjectionUtils {
    private static final float NEAR = 0.05f;
    private static Matrix4f projection = new Matrix4f();
    private static Quaternionf inverse = new Quaternionf();
    private static Vec3d cameraPos = Vec3d.ZERO;
    private static int width, height;

    private ProjectionUtils() {}

    public static void begin(MinecraftClient mc) {
        Camera camera = mc.gameRenderer.getCamera();
        float delta = mc.getRenderTickCounter().getTickProgress(false);
        cameraPos = camera.getCameraPos();
        inverse = new Quaternionf(camera.getRotation()).conjugate();
        float fov = mc.options.getFov().getValue().floatValue();
        projection = new Matrix4f(mc.gameRenderer.getBasicProjectionMatrix(fov));
        width = mc.getWindow().getScaledWidth();
        height = mc.getWindow().getScaledHeight();
    }

    public static Vector3f view(Vec3d world) {
        Vector3f v = new Vector3f((float) (world.x - cameraPos.x),
                (float) (world.y - cameraPos.y), (float) (world.z - cameraPos.z));
        return inverse.transform(v);
    }

    public static boolean inFront(Vector3f v) {
        return Float.isFinite(v.z) && v.z < -NEAR;
    }

    private static float[] toScreen(Vector3f v) {
        Vector4f clip = projection.transform(new Vector4f(v.x, v.y, v.z, 1f));
        if (!(clip.w > 0.001f) || !Float.isFinite(clip.x) || !Float.isFinite(clip.y)) return null;
        float sx = (clip.x / clip.w * 0.5f + 0.5f) * width;
        float sy = (0.5f - clip.y / clip.w * 0.5f) * height;
        return Float.isFinite(sx) && Float.isFinite(sy) ? new float[]{sx, sy} : null;
    }

    public static float[] point(Vec3d world) {
        Vector3f v = view(world);
        return inFront(v) ? toScreen(v) : null;
    }

    public static float[] pointView(Vector3f v) {
        return inFront(v) ? toScreen(v) : null;
    }

    public static float[] segment(Vector3f a, Vector3f b) {
        boolean aFront = inFront(a), bFront = inFront(b);
        if (!aFront && !bFront) return null;
        if (!aFront) a = cut(b, a);
        if (!bFront) b = cut(a, b);
        float[] p = toScreen(a), q = toScreen(b);
        if (p == null || q == null) return null;
        return clip2d(p[0], p[1], q[0], q[1]);
    }

    public static Vector3f cut(Vector3f front, Vector3f back) {
        float denominator = back.z - front.z;
        if (Math.abs(denominator) < 1.0e-6f) return new Vector3f(front);
        float t = (-NEAR * 1.01f - front.z) / denominator;
        return new Vector3f(front).lerp(back, Math.max(0f, Math.min(1f, t)));
    }

    private static float[] clip2d(float x1, float y1, float x2, float y2) {
        float dx = x2 - x1, dy = y2 - y1, t0 = 0f, t1 = 1f, margin = 8f;
        float[] p = {-dx, dx, -dy, dy};
        float[] q = {x1 + margin, width + margin - x1, y1 + margin, height + margin - y1};
        for (int i = 0; i < 4; i++) {
            if (Math.abs(p[i]) < 1.0e-7f) { if (q[i] < 0f) return null; continue; }
            float r = q[i] / p[i];
            if (p[i] < 0f) t0 = Math.max(t0, r); else t1 = Math.min(t1, r);
            if (t0 > t1) return null;
        }
        return new float[]{x1 + dx * t0, y1 + dy * t0, x1 + dx * t1, y1 + dy * t1};
    }
}
