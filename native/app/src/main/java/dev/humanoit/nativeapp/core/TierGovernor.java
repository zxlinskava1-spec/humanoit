package dev.humanoit.nativeapp.core;

import dev.humanoit.nativeapp.math.Vec3;

/**
 * Tier and orbit/settle governor.
 * Tier comes from viewport pixels, memory hints and rolling frame time. Drag temporarily drops
 * DPR and heavy post-FX, then restores the tier after 150-250 ms idle.
 */
public final class TierGovernor {
    public enum Tier { LOW, MID, HIGH }

    public static final String MODE_SMOOTH_ORBIT = "smooth_orbit";
    public static final String MODE_HERO_SETTLE = "hero_settle";
    public static final int SETTLE_IDLE_MS = 200;
    public static final float DRAG_DPR = 0.80f;

    public final class TextureCaps {
        public final int albedo, normal, sss;
        TextureCaps(int albedo, int normal, int sss) {
            this.albedo = albedo; this.normal = normal; this.sss = sss;
        }
    }

    private Tier tier = Tier.MID;
    private float dprCap = 1.4f;
    private float baseDpr = 1.0f;
    private float effectiveDpr = 1.0f;
    private boolean postFxEnabled = true;
    private boolean postFxAllowed = true;
    private boolean dragging;
    private boolean dragWindow;
    private long lastDragMs = -1L;
    private String mode = MODE_HERO_SETTLE;
    private float rollingFrameMs = 12f;
    private final float[] frameSamples = new float[] {12f, 12f, 12f, 12f, 12f, 12f, 12f, 12f};
    private int sampleIndex = 0;

    public static Tier classify(long viewportPixels, int memoryClassMb, float rollingFrameMs) {
        boolean lowMemory = memoryClassMb > 0 && memoryClassMb <= 128;
        boolean smallViewport = viewportPixels <= 600_000L;
        boolean slowFrames = rollingFrameMs > 28f;
        if (lowMemory || smallViewport || slowFrames) return Tier.LOW;
        boolean highViewport = viewportPixels >= 2_000_000L;
        boolean enoughMemory = memoryClassMb <= 0 || memoryClassMb >= 384;
        boolean fastFrames = rollingFrameMs <= 18f;
        if (highViewport && enoughMemory && fastFrames) return Tier.HIGH;
        return Tier.MID;
    }

    public static float dprCapFor(Tier tier) {
        if (tier == Tier.LOW) return 1.0f;
        if (tier == Tier.HIGH) return 2.0f;
        return 1.4f; // mid: 1.25-1.5
    }

    public static TextureCaps textureCapsFor(Tier tier) {
        if (tier == Tier.LOW) return null; // replaced by instance helper below
        return null;
    }

    public TextureCaps textureCaps() {
        if (tier == Tier.LOW) return new TextureCaps(256, 128, 64);
        if (tier == Tier.HIGH) return new TextureCaps(1024, 512, 256);
        return new TextureCaps(512, 256, 128);
    }

    public void configure(long viewportPixels, int memoryClassMb, float baseDpr) {
        this.tier = classify(viewportPixels, memoryClassMb, rollingFrameMs);
        this.dprCap = dprCapFor(tier);
        this.baseDpr = Float.isFinite(baseDpr) && baseDpr > 0f ? baseDpr : 1f;
        this.postFxAllowed = tier != Tier.LOW;
        apply();
    }

    public void addFrameTime(float ms) {
        if (!Float.isFinite(ms) || ms <= 0f) return;
        frameSamples[sampleIndex] = ms;
        sampleIndex = (sampleIndex + 1) % frameSamples.length;
        float sum = 0f;
        for (float s : frameSamples) sum += s;
        rollingFrameMs = sum / frameSamples.length;
    }

    public float rollingFrameMs() { return rollingFrameMs; }

    public void beginDrag(long nowMs) {
        dragging = true;
        dragWindow = true;
        lastDragMs = nowMs;
        apply();
    }

    /** Pointer released. Keep drag quality until the 200 ms idle window expires. */
    public void endDrag(long nowMs) {
        dragging = false;
        lastDragMs = nowMs;
        apply();
    }

    public void tick(long nowMs) {
        if (lastDragMs >= 0L && !dragging && nowMs - lastDragMs >= SETTLE_IDLE_MS) {
            dragWindow = false;
            lastDragMs = -1L;
        }
        apply();
    }

    private void apply() {
        boolean lowQuality = dragging || dragWindow;
        float target;
        if (lowQuality) {
            target = Math.min(baseDpr, DRAG_DPR);
            target = Vec3.clamp(target, 0.75f, 1.0f);
        } else {
            target = Math.min(baseDpr, dprCap);
        }
        effectiveDpr = Vec3.clamp(target, 0.75f, 2.0f);
        postFxEnabled = postFxAllowed && !lowQuality;
    }

    public Tier tier() { return tier; }
    public float dprCap() { return dprCap; }
    public float effectiveDpr() { return effectiveDpr; }
    public boolean postFxEnabled() { return postFxEnabled; }
    public boolean dragging() { return dragging; }
    public int sssTextureCap() { return textureCaps().sss; }
    public void setMode(String mode) {
        if (MODE_SMOOTH_ORBIT.equals(mode) || MODE_HERO_SETTLE.equals(mode)) this.mode = mode;
    }
    public String mode() { return mode; }
    public void toggleSettleMode() {
        mode = MODE_HERO_SETTLE.equals(mode) ? MODE_SMOOTH_ORBIT : MODE_HERO_SETTLE;
    }
    public boolean restoredAfterIdle() {
        return !dragging && !dragWindow;
    }
}
