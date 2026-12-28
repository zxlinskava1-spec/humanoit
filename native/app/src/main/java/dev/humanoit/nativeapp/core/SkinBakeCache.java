package dev.humanoit.nativeapp.core;

/**
 * Melanin/haemoglobin map cache. Maps are baked only when their input value changes or when the
 * tier's texture cap changes. Texture sizes are capped per tier by TierGovernor.
 */
public final class SkinBakeCache {
    private final TierGovernor governor;
    private float melanin = 0.45f;
    private float hemoglobin = 0.35f;
    private int size;
    private float[] melaninMap;
    private float[] hemoglobinMap;
    private int melaninBakes;
    private int hemoglobinBakes;
    private boolean hasMelanin;
    private boolean hasHemoglobin;

    public SkinBakeCache(TierGovernor governor) {
        this.governor = governor;
        this.size = governor.sssTextureCap();
    }

    /** Call when settings or tier change. Only changed maps are rebuilt. */
    public void update(float newMelanin, float newHemoglobin) {
        if (!Float.isFinite(newMelanin)) newMelanin = melanin;
        if (!Float.isFinite(newHemoglobin)) newHemoglobin = hemoglobin;
        newMelanin = Math.max(0f, Math.min(1f, newMelanin));
        newHemoglobin = Math.max(0f, Math.min(1f, newHemoglobin));
        int cap = governor.sssTextureCap();
        boolean capChanged = cap != size || melaninMap == null || hemoglobinMap == null;
        if (capChanged) {
            size = cap;
            melaninMap = null;
            hemoglobinMap = null;
            hasMelanin = false;
            hasHemoglobin = false;
        }
        if (!hasMelanin || Math.abs(newMelanin - melanin) > 1e-4f) {
            melanin = newMelanin;
            melaninMap = bake(melanin, 0.55f);
            melaninBakes++;
            hasMelanin = true;
        }
        if (!hasHemoglobin || Math.abs(newHemoglobin - hemoglobin) > 1e-4f) {
            hemoglobin = newHemoglobin;
            hemoglobinMap = bake(hemoglobin, 0.35f);
            hemoglobinBakes++;
            hasHemoglobin = true;
        }
    }

    private float[] bake(float value, float falloff) {
        float[] map = new float[size * size];
        float inv = size > 1 ? 1f / (size - 1) : 1f;
        for (int y = 0; y < size; y++) {
            float v = y * inv - 0.5f;
            for (int x = 0; x < size; x++) {
                float u = x * inv - 0.5f;
                float r = (float) Math.sqrt(u * u + v * v) * 2f;
                float g = (float) Math.exp(-r * r * falloff * 3f);
                map[y * size + x] = value * g;
            }
        }
        return map;
    }

    public float[] melaninMap() { return melaninMap; }
    public float[] hemoglobinMap() { return hemoglobinMap; }
    public int size() { return size; }
    public int melaninBakes() { return melaninBakes; }
    public int hemoglobinBakes() { return hemoglobinBakes; }
}
