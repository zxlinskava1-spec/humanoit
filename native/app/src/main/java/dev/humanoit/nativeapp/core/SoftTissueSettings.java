package dev.humanoit.nativeapp.core;

import dev.humanoit.nativeapp.data.PresetData;
import dev.humanoit.nativeapp.math.Vec3;

import java.util.HashMap;
import java.util.Map;

/**
 * Fresh-install defaults and preference persistence.
 * Saved values are never reset: load only fills keys that are absent.
 */
public final class SoftTissueSettings {
    public static final String KEY_SOFT_TISSUE = "softTissue";
    public static final String KEY_SOFTNESS = "muscleSoftness";
    public static final String KEY_PRESET = "softTissuePreset";
    public static final String KEY_SETTLE_MODE = "settleMode";

    public boolean softTissue = true;       // default ON
    public int softnessPercent = 65;        // default 65%
    public String presetId = "neutral";
    public String settleMode = TierGovernor.MODE_HERO_SETTLE;
    public float spineFlexRad = 0.10f;
    public float forearmRollRad = 0.06f;
    public float calfRollRad = 0.04f;

    public static SoftTissueSettings defaults() {
        return new SoftTissueSettings();
    }

    public SoftTissueSettings copy() {
        SoftTissueSettings c = new SoftTissueSettings();
        c.softTissue = softTissue;
        c.softnessPercent = softnessPercent;
        c.presetId = presetId;
        c.settleMode = settleMode;
        c.spineFlexRad = spineFlexRad;
        c.forearmRollRad = forearmRollRad;
        c.calfRollRad = calfRollRad;
        return c;
    }

    /** Load saved preferences. Missing keys keep fresh-install defaults; saved keys win. */
    public void load(Map<String, ?> saved) {
        if (saved == null) return;
        Object st = saved.get(KEY_SOFT_TISSUE);
        if (st instanceof Boolean) softTissue = (Boolean) st;
        else if (st instanceof String && ("true".equalsIgnoreCase((String) st) || "false".equalsIgnoreCase((String) st))) {
            softTissue = Boolean.parseBoolean((String) st);
        }
        Object so = saved.get(KEY_SOFTNESS);
        if (so instanceof Number) {
            softnessPercent = (int) Vec3.clamp(((Number) so).floatValue(), 0f, 100f);
        } else if (so instanceof String) {
            try {
                softnessPercent = (int) Vec3.clamp(Float.parseFloat((String) so), 0f, 100f);
            } catch (NumberFormatException ignored) { /* keep default */ }
        }
        Object pr = saved.get(KEY_PRESET);
        if (pr instanceof String) {
            for (String id : PresetData.ids()) {
                if (id.equals(pr)) { presetId = id; break; }
            }
        }
        Object sm = saved.get(KEY_SETTLE_MODE);
        if (TierGovernor.MODE_HERO_SETTLE.equals(sm) || TierGovernor.MODE_SMOOTH_ORBIT.equals(sm)) {
            settleMode = (String) sm;
        }
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new HashMap<>();
        m.put(KEY_SOFT_TISSUE, softTissue);
        m.put(KEY_SOFTNESS, softnessPercent);
        m.put(KEY_PRESET, presetId);
        m.put(KEY_SETTLE_MODE, settleMode);
        return m;
    }

    public void setSoftness(int percent) { softnessPercent = (int) Vec3.clamp(percent, 0, 100); }
    public void setPreset(String id) {
        for (String valid : PresetData.ids()) if (valid.equals(id)) { presetId = valid; return; }
        presetId = "neutral";
    }
}
