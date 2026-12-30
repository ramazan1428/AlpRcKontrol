package com.cooingdv.wificar.utils;

import android.content.Context;
import android.content.SharedPreferences;

public class AppSettings {
    private static final String PREFS_NAME = "alp_rc_kontrol_prefs";

    public static final int STORAGE_GALLERY = 0;   // Pictures / Movies
    public static final int STORAGE_DCIM = 1;      // DCIM
    public static final int STORAGE_DOWNLOADS = 2; // Download
    public static final int STORAGE_CUSTOM_URI = 3;// SAF Tree URI

    private final SharedPreferences prefs;

    public int buttonSizePx;       // 120 .. 340
    public int buttonGapPx;        // 4 .. 40
    public int buttonAlphaPct;     // 25 .. 95
    public boolean swapPads;       // false: Left=Drive, Right=Steer; true: swapped

    // Custom dragged positions (-1 means default anchored)
    public float drivePadX;
    public float drivePadY;
    public float steerPadX;
    public float steerPadY;
    public float gaugeX;
    public float gaugeY;
    public boolean showSpeedGauge;

    // Gyroscope / tilt control settings
    public int gyroSensitivityPct; // 30 .. 150 (default 100)
    public boolean gyroSteerOnly;  // false = full (steer + throttle), true = steer only

    // Storage settings
    public int storageMode;
    public String subfolderName;
    public String customTreeUri;

    // Headlight settings
    public int lightFlagBit;       // default 0x01
    public boolean lightMomentary; // false = hold flag while ON, true = 600ms pulse on toggle

    public AppSettings(Context ctx) {
        this.prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        load();
    }

    public void load() {
        buttonSizePx = prefs.getInt("buttonSizePx", 190);
        buttonGapPx = prefs.getInt("buttonGapPx", 12);
        buttonAlphaPct = prefs.getInt("buttonAlphaPct", 55);
        swapPads = prefs.getBoolean("swapPads", false);

        drivePadX = prefs.getFloat("drivePadX", -1f);
        drivePadY = prefs.getFloat("drivePadY", -1f);
        steerPadX = prefs.getFloat("steerPadX", -1f);
        steerPadY = prefs.getFloat("steerPadY", -1f);
        gaugeX = prefs.getFloat("gaugeX", -1f);
        gaugeY = prefs.getFloat("gaugeY", -1f);
        showSpeedGauge = prefs.getBoolean("showSpeedGauge", true);

        gyroSensitivityPct = prefs.getInt("gyroSensitivityPct", 100);
        gyroSteerOnly = prefs.getBoolean("gyroSteerOnly", false);

        storageMode = prefs.getInt("storageMode", STORAGE_GALLERY);
        subfolderName = prefs.getString("subfolderName", "AlpRcKontrol");
        if (subfolderName == null || subfolderName.trim().isEmpty()) {
            subfolderName = "AlpRcKontrol";
        }
        customTreeUri = prefs.getString("customTreeUri", "");

        lightFlagBit = prefs.getInt("lightFlagBit", 0x01);
        lightMomentary = prefs.getBoolean("lightMomentary", false);
    }

    public void save() {
        prefs.edit()
                .putInt("buttonSizePx", buttonSizePx)
                .putInt("buttonGapPx", buttonGapPx)
                .putInt("buttonAlphaPct", buttonAlphaPct)
                .putBoolean("swapPads", swapPads)
                .putFloat("drivePadX", drivePadX)
                .putFloat("drivePadY", drivePadY)
                .putFloat("steerPadX", steerPadX)
                .putFloat("steerPadY", steerPadY)
                .putFloat("gaugeX", gaugeX)
                .putFloat("gaugeY", gaugeY)
                .putBoolean("showSpeedGauge", showSpeedGauge)
                .putInt("gyroSensitivityPct", gyroSensitivityPct)
                .putBoolean("gyroSteerOnly", gyroSteerOnly)
                .putInt("storageMode", storageMode)
                .putString("subfolderName", sanitizeFolderName(subfolderName))
                .putString("customTreeUri", customTreeUri == null ? "" : customTreeUri)
                .putInt("lightFlagBit", lightFlagBit)
                .putBoolean("lightMomentary", lightMomentary)
                .apply();
    }

    public void resetPadPositions() {
        drivePadX = -1f;
        drivePadY = -1f;
        steerPadX = -1f;
        steerPadY = -1f;
        gaugeX = -1f;
        gaugeY = -1f;
        save();
    }

    public void resetLayoutDefaults() {
        buttonSizePx = 190;
        buttonGapPx = 12;
        buttonAlphaPct = 55;
        swapPads = false;
        showSpeedGauge = true;
        resetPadPositions();
    }

    public static String sanitizeFolderName(String raw) {
        if (raw == null) return "AlpRcKontrol";
        String cleaned = raw.trim().replaceAll("[^a-zA-Z0-9_\\- ]", "");
        return cleaned.isEmpty() ? "AlpRcKontrol" : cleaned;
    }
}
