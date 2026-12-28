package dev.humanoit.nativeapp;

import android.app.Activity;
import android.content.SharedPreferences;
import android.opengl.GLSurfaceView;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;

import dev.humanoit.nativeapp.core.SoftTissueSettings;
import dev.humanoit.nativeapp.core.TierGovernor;
import dev.humanoit.nativeapp.data.PresetData;
import dev.humanoit.nativeapp.render.BodyRenderer;

/** Single native activity: programmatic controls + GLSurfaceView. No WebView is used. */
public final class MainActivity extends Activity {
    private static final String PREFS = "humanoit_native_prefs";
    private SoftTissueSettings settings;
    private SharedPreferences prefs;
    private BodyRenderer renderer;
    private GLSurfaceView glView;
    private TextView softValue, statusText, settleButtonLabel;
    private Button settleButton;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable statusTick = new Runnable() {
        @Override public void run() {
            updateStatus();
            handler.postDelayed(this, 350L);
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        settings = SoftTissueSettings.defaults();
        java.util.Map<String, Object> saved = new java.util.HashMap<>();
        if (prefs.contains(SoftTissueSettings.KEY_SOFT_TISSUE)) saved.put(SoftTissueSettings.KEY_SOFT_TISSUE, prefs.getBoolean(SoftTissueSettings.KEY_SOFT_TISSUE, true));
        if (prefs.contains(SoftTissueSettings.KEY_SOFTNESS)) saved.put(SoftTissueSettings.KEY_SOFTNESS, prefs.getInt(SoftTissueSettings.KEY_SOFTNESS, 65));
        if (prefs.contains(SoftTissueSettings.KEY_PRESET)) saved.put(SoftTissueSettings.KEY_PRESET, prefs.getString(SoftTissueSettings.KEY_PRESET, "neutral"));
        if (prefs.contains(SoftTissueSettings.KEY_SETTLE_MODE)) saved.put(SoftTissueSettings.KEY_SETTLE_MODE, prefs.getString(SoftTissueSettings.KEY_SETTLE_MODE, TierGovernor.MODE_HERO_SETTLE));
        settings.load(saved);

        renderer = new BodyRenderer(this, settings);
        renderer.setPreset(settings.presetId);
        renderer.governor().setMode(settings.settleMode);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF101418);
        root.setPadding(24, 24, 24, 12);

        // Row 1: Style > Scene > Soft tissue controls, kept intact for A/B tests.
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        row1.setGravity(Gravity.CENTER_VERTICAL);
        TextView softLabel = label("Style > Scene > Soft tissue");
        row1.addView(softLabel, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.2f));
        final Switch softSwitch = new Switch(this);
        softSwitch.setText("On");
        softSwitch.setChecked(settings.softTissue);
        row1.addView(softSwitch);
        final SeekBar softSeek = new SeekBar(this);
        softSeek.setMax(100);
        softSeek.setProgress(settings.softnessPercent);
        row1.addView(softSeek, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.1f));
        softValue = label(settings.softnessPercent + "%");
        softValue.setPadding(8, 0, 8, 0);
        row1.addView(softValue);
        root.addView(row1);

        // Row 2: body profile + Smooth Orbit / Hero Settle toggle.
        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setGravity(Gravity.CENTER_VERTICAL);
        row2.setPadding(0, 8, 0, 8);
        row2.addView(label("Body profile "));
        final Spinner presetSpinner = new Spinner(this);
        final String[] presetIds = PresetData.ids();
        final String[] presetLabels = {"Male preset", "Female preset", "Neutral"};
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, presetLabels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        presetSpinner.setAdapter(adapter);
        int selected = 2;
        for (int i = 0; i < presetIds.length; i++) if (presetIds[i].equals(settings.presetId)) selected = i;
        presetSpinner.setSelection(selected);
        row2.addView(presetSpinner, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        settleButton = new Button(this);
        settleButtonLabel = label(settings.settleMode.equals(TierGovernor.MODE_SMOOTH_ORBIT) ? "Smooth Orbit" : "Hero Settle");
        settleButton.setText(settleButtonLabel.getText());
        row2.addView(settleButton);
        root.addView(row2);

        // GL surface, native renderer only.
        glView = new GLSurfaceView(this);
        glView.setEGLContextClientVersion(3);
        glView.setEGLConfigChooser(8, 8, 8, 8, 16, 0);
        glView.setRenderer(renderer);
        glView.setRenderMode(GLSurfaceView.RENDERMODE_CONTINUOUSLY);
        glView.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent event) {
                return renderer.onTouchEvent(event);
            }
        });
        root.addView(glView, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        statusText = label("Booting native skeleton...");
        statusText.setPadding(0, 8, 0, 0);
        root.addView(statusText);
        setContentView(root);

        softSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            settings.softTissue = isChecked;
            persist();
        });
        softSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                settings.setSoftness(progress);
                softValue.setText(progress + "%");
                if (fromUser) persist();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) { persist(); }
        });
        presetSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                settings.setPreset(presetIds[position]);
                renderer.setPreset(settings.presetId);
                persist();
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
        settleButton.setOnClickListener(v -> {
            renderer.toggleSettleMode();
            settleButton.setText(TierGovernor.MODE_SMOOTH_ORBIT.equals(settings.settleMode) ? "Smooth Orbit" : "Hero Settle");
            persist();
        });
    }

    private float lastX, lastY;

    private TextView label(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(0xFFE6EEF2);
        tv.setTextSize(13f);
        return tv;
    }

    private void persist() {
        prefs.edit()
                .putBoolean(SoftTissueSettings.KEY_SOFT_TISSUE, settings.softTissue)
                .putInt(SoftTissueSettings.KEY_SOFTNESS, settings.softnessPercent)
                .putString(SoftTissueSettings.KEY_PRESET, settings.presetId)
                .putString(SoftTissueSettings.KEY_SETTLE_MODE, settings.settleMode)
                .apply();
    }

    private void updateStatus() {
        TierGovernor g = renderer.governor();
        statusText.setText(String.format(java.util.Locale.US,
                "Tier: %s | DPR %.2f (cap %.2f) | post-FX %s | Soft tissue %s %d%% | %s | %s | drag to orbit",
                g.tier(), g.effectiveDpr(), g.dprCap(), g.postFxEnabled() ? "on" : "off",
                settings.softTissue ? "on" : "off", settings.softnessPercent,
                settings.presetId, settings.settleMode.equals(TierGovernor.MODE_SMOOTH_ORBIT) ? "Smooth Orbit" : "Hero Settle"));
    }

    @Override protected void onResume() {
        super.onResume();
        if (glView != null) glView.onResume();
        handler.post(statusTick);
    }

    @Override protected void onPause() {
        handler.removeCallbacks(statusTick);
        persist();
        if (glView != null) glView.onPause();
        super.onPause();
    }
}
