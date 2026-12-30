package com.cooingdv.wificar;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.drawable.GradientDrawable;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.net.ConnectivityManager;
import android.net.DhcpInfo;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import com.cooingdv.wificar.interfaces.OnStreamListener;
import com.cooingdv.wificar.utils.AppSettings;
import com.cooingdv.wificar.utils.RtspMjpegClient;
import com.cooingdv.wificar.utils.SpeedGaugeView;
import com.cooingdv.wificar.utils.StreamClient;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class MainActivity extends Activity implements OnStreamListener, SensorEventListener {

    private static final int REQ_PICK_FOLDER = 1001;
    private static final int[] LIGHT_FLAG_OPTIONS = {0x01, 0x02, 0x04, 0x08, 0x10, 0x20, 0x40, 0x80};

    private AppSettings settings;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private FrameLayout rootLayout;
    private ImageView cameraView;
    private TextView statusText;
    private HorizontalScrollView topBarScroll;
    private LinearLayout editModeBar;
    private FrameLayout settingsOverlay;

    private Button btnSpeed;
    private Button btnRecord;
    private Button btnRotate;
    private Button btnLight;
    private Button btnGyro;

    private LinearLayout drivePad;
    private LinearLayout steerPad;
    private SpeedGaugeView speedGauge;
    private Button btnForward;
    private Button btnBackward;
    private Button btnLeft;
    private Button btnRight;

    // Settings UI references updated dynamically
    private TextView tvStorageSummary;
    private TextView tvSizeValue;
    private TextView tvGapValue;
    private TextView tvAlphaValue;
    private TextView tvGyroSensValue;
    private Button btnSwapPads;
    private Button btnToggleGauge;
    private Button btnGyroModeOpt;
    private Button btnLightFlagOpt;
    private Button btnLightModeOpt;
    private Button btnStoreGallery;
    private Button btnStoreDcim;
    private Button btnStoreDownloads;
    private EditText etSubfolder;

    // Sensor (Gyroscope / Gravity tilt control)
    private SensorManager sensorManager;
    private Sensor tiltSensor;
    private volatile boolean isGyroEnabled = false;
    private boolean gyroCalibrated = false;
    private float gyroZeroX = 0f;
    private float gyroZeroY = 0f;
    private float smoothTiltX = 0f;
    private float smoothTiltY = 0f;
    private volatile boolean manualThrottleHeld = false;
    private volatile boolean manualSteerHeld = false;

    private ScheduledExecutorService commandTimer;
    private ConnectivityManager.NetworkCallback wifiCallback;

    private volatile boolean streamStarted = false;
    private volatile boolean useRtspMode = false;
    private RtspMjpegClient rtspClient = null;
    private String activeGatewayIp = null;

    // 128 (0x80) = Nötr Merkez
    private volatile int steering = 128; // 1 = Sol, 255 = Sağ
    private volatile int throttle = 128; // 255 = İleri, 0 = Geri
    private volatile int flags = 0;

    // Araç far / ışık durumu
    private volatile boolean isLightOn = false;
    private volatile long lightPulseUntilMs = 0L;

    // Tuş düzenleme (sürükle-bırak) modu
    private volatile boolean isEditLayoutMode = false;

    // Hız kademeleri: %30, %60, %100
    private final int[] speedSteps = {30, 60, 100};
    private int speedIndex = 2; // Varsayılan %100

    // Ekran döndürme: 0°, 90°, 180°, 270°
    private volatile int rotationDegrees = 0;

    // Fotoğraf ve MJPEG Video Kayıt durumu
    private volatile byte[] latestJpeg = null;
    private volatile boolean isRecording = false;
    private OutputStream videoOutStream = null;
    private int recordedFrames = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        settings = new AppSettings(this);
        initSensors();
        buildLayout();
        applyKeypadLayout();
        refreshSpeedGauge();
        bindWifiAndStart();
        startCommandLoop();
    }

    private void initSensors() {
        sensorManager = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        if (sensorManager != null) {
            tiltSensor = sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY);
            if (tiltSensor == null) {
                tiltSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            }
        }
    }

    private void buildLayout() {
        rootLayout = new FrameLayout(this);
        rootLayout.setBackgroundColor(Color.BLACK);

        // Tam ekran kamera görüntüsü
        cameraView = new ImageView(this);
        cameraView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        rootLayout.addView(cameraView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        // Üst Araç Çubuğu
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER);
        topBar.setBackground(makeRoundedBg(0x990F172A, 0x6638BDF8, 18, 2));
        topBar.setPadding(12, 8, 12, 8);

        Button btnPhoto = makeTopBtn("📷 FOTO", this::capturePhoto);
        btnRecord = makeTopBtn("⏺ KAYIT", this::toggleRecording);
        btnLight = makeTopBtn("💡 IŞIK", this::toggleLight);
        btnGyro = makeTopBtn("🧭 JİRO", this::toggleGyro);
        btnSpeed = makeTopBtn("⚡ %100", this::cycleSpeed);
        btnRotate = makeTopBtn("🔄 0°", this::cycleRotation);
        Button btnReconnect = makeTopBtn("📡 BAĞLAN", this::manualReconnect);
        Button btnSettings = makeTopBtn("⚙️ AYAR", this::openSettingsOverlay);

        topBar.addView(btnPhoto);
        topBar.addView(btnRecord);
        topBar.addView(btnLight);
        topBar.addView(btnGyro);
        topBar.addView(btnSpeed);
        topBar.addView(btnRotate);
        topBar.addView(btnReconnect);
        topBar.addView(btnSettings);

        topBarScroll = new HorizontalScrollView(this);
        topBarScroll.setHorizontalScrollBarEnabled(false);
        topBarScroll.addView(topBar);

        FrameLayout.LayoutParams topBarLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        topBarLp.topMargin = 14;
        rootLayout.addView(topBarScroll, topBarLp);

        // Düzenleme Modu Üst Çubuğu (varsayılan gizli)
        editModeBar = new LinearLayout(this);
        editModeBar.setOrientation(LinearLayout.HORIZONTAL);
        editModeBar.setGravity(Gravity.CENTER);
        editModeBar.setBackground(makeRoundedBg(0xE678350F, 0xFFF59E0B, 18, 3));
        editModeBar.setPadding(16, 10, 16, 10);
        editModeBar.setVisibility(View.GONE);

        TextView editHint = new TextView(this);
        editHint.setText("✋ Tuşları ve kadranı sürükle");
        editHint.setTextColor(Color.WHITE);
        editHint.setTextSize(13f);
        editHint.setPadding(0, 0, 14, 0);

        Button btnSmaller = makeEditBarBtn("➖ Küçült", 0xFF334155, () -> adjustButtonSize(-15));
        Button btnBigger = makeEditBarBtn("➕ Büyüt", 0xFF334155, () -> adjustButtonSize(15));
        Button btnSwapEdit = makeEditBarBtn("⇄ Yer Değiştir", 0xFF334155, () -> {
            settings.swapPads = !settings.swapPads;
            settings.resetPadPositions();
            applyKeypadLayout();
        });
        Button btnResetEdit = makeEditBarBtn("↺ Sıfırla", 0xFF991B1B, () -> {
            settings.resetLayoutDefaults();
            applyKeypadLayout();
            Toast.makeText(this, "Tuş ve kadran yerleşimi sıfırlandı", Toast.LENGTH_SHORT).show();
        });
        Button btnDoneEdit = makeEditBarBtn("✅ KAYDET", 0xFF15803D, this::exitEditLayoutMode);

        editModeBar.addView(editHint);
        editModeBar.addView(btnSmaller);
        editModeBar.addView(btnBigger);
        editModeBar.addView(btnSwapEdit);
        editModeBar.addView(btnResetEdit);
        editModeBar.addView(btnDoneEdit);

        FrameLayout.LayoutParams editBarLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        editBarLp.topMargin = 14;
        rootLayout.addView(editModeBar, editBarLp);

        // Bağlantı Durum Bilgisi
        statusText = new TextView(this);
        statusText.setText("Araç Wi-Fi Ağına Bağlanın...");
        statusText.setTextColor(Color.CYAN);
        statusText.setBackgroundColor(0xAA000000);
        statusText.setPadding(24, 10, 24, 10);
        FrameLayout.LayoutParams statusLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        statusLp.topMargin = 122;
        rootLayout.addView(statusText, statusLp);

        // Yeşil Hız Kadranı
        speedGauge = new SpeedGaugeView(this);
        attachGaugeDragSupport(speedGauge);
        rootLayout.addView(speedGauge);

        // İleri / Geri Kontrol Pad
        drivePad = new LinearLayout(this);
        drivePad.setOrientation(LinearLayout.VERTICAL);
        drivePad.setPadding(10, 10, 10, 10);
        btnForward = makeDriveBtn("▲\nİLERİ", () -> {
            manualThrottleHeld = true;
            throttle = computeThrottle(1);
            refreshSpeedGauge();
        }, () -> {
            manualThrottleHeld = false;
            throttle = 128;
            refreshSpeedGauge();
        });
        btnBackward = makeDriveBtn("▼\nGERİ", () -> {
            manualThrottleHeld = true;
            throttle = computeThrottle(-1);
            refreshSpeedGauge();
        }, () -> {
            manualThrottleHeld = false;
            throttle = 128;
            refreshSpeedGauge();
        });
        drivePad.addView(btnForward);
        drivePad.addView(btnBackward);
        attachDragSupport(drivePad, true);
        rootLayout.addView(drivePad);

        // Sol / Sağ Kontrol Pad
        steerPad = new LinearLayout(this);
        steerPad.setOrientation(LinearLayout.HORIZONTAL);
        steerPad.setPadding(10, 10, 10, 10);
        btnLeft = makeDriveBtn("◀\nSOL", () -> {
            manualSteerHeld = true;
            steering = 1;
        }, () -> {
            manualSteerHeld = false;
            steering = 128;
        });
        btnRight = makeDriveBtn("▶\nSAĞ", () -> {
            manualSteerHeld = true;
            steering = 255;
        }, () -> {
            manualSteerHeld = false;
            steering = 128;
        });
        steerPad.addView(btnLeft);
        steerPad.addView(btnRight);
        attachDragSupport(steerPad, false);
        rootLayout.addView(steerPad);

        // Ayarlar Paneli (Overlay)
        buildSettingsOverlay();
        rootLayout.addView(settingsOverlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        setContentView(rootLayout);
    }

    private void buildSettingsOverlay() {
        settingsOverlay = new FrameLayout(this);
        settingsOverlay.setBackgroundColor(0xBB000000);
        settingsOverlay.setVisibility(View.GONE);
        settingsOverlay.setClickable(true);
        settingsOverlay.setOnClickListener(v -> closeSettingsOverlay());

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(makeRoundedBg(0xF50F172A, 0xFF22C55E, 24, 3));
        card.setPadding(30, 22, 30, 22);
        card.setClickable(true);

        // Başlık satırı
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText("⚙️ Alp RC kontrol — Ayarlar");
        title.setTextColor(Color.WHITE);
        title.setTextSize(17f);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        header.addView(title, titleLp);

        Button btnClose = makeActionBtn("✕ KAPAT", 0xFF334155, this::closeSettingsOverlay);
        header.addView(btnClose);
        card.addView(header);

        // Kaydırılabilir içerik
        ScrollView scroll = new ScrollView(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, 14, 0, 8);

        // --- BÖLÜM 1: TUŞ TAKIMI & HIZ KADRANI ---
        content.addView(makeSectionHeader("🎮 Tuş Takımı ve Yeşil Hız Kadranı"));

        tvSizeValue = makeLabel("Tuş Boyutu: " + settings.buttonSizePx + " px");
        content.addView(tvSizeValue);
        SeekBar sbSize = new SeekBar(this);
        sbSize.setMax(220); // 120 .. 340
        sbSize.setProgress(Math.max(0, Math.min(220, settings.buttonSizePx - 120)));
        sbSize.setOnSeekBarChangeListener(new SimpleSeekListener(p -> {
            settings.buttonSizePx = 120 + p;
            tvSizeValue.setText("Tuş Boyutu: " + settings.buttonSizePx + " px");
            settings.save();
            applyKeypadLayout();
        }));
        content.addView(sbSize);

        tvGapValue = makeLabel("Tuş Aralığı: " + settings.buttonGapPx + " px");
        content.addView(tvGapValue);
        SeekBar sbGap = new SeekBar(this);
        sbGap.setMax(36); // 4 .. 40
        sbGap.setProgress(Math.max(0, Math.min(36, settings.buttonGapPx - 4)));
        sbGap.setOnSeekBarChangeListener(new SimpleSeekListener(p -> {
            settings.buttonGapPx = 4 + p;
            tvGapValue.setText("Tuş Aralığı: " + settings.buttonGapPx + " px");
            settings.save();
            applyKeypadLayout();
        }));
        content.addView(sbGap);

        tvAlphaValue = makeLabel("Tuş Görünürlüğü: %" + settings.buttonAlphaPct);
        content.addView(tvAlphaValue);
        SeekBar sbAlpha = new SeekBar(this);
        sbAlpha.setMax(70); // 25 .. 95
        sbAlpha.setProgress(Math.max(0, Math.min(70, settings.buttonAlphaPct - 25)));
        sbAlpha.setOnSeekBarChangeListener(new SimpleSeekListener(p -> {
            settings.buttonAlphaPct = 25 + p;
            tvAlphaValue.setText("Tuş Görünürlüğü: %" + settings.buttonAlphaPct);
            settings.save();
            applyKeypadLayout();
        }));
        content.addView(sbAlpha);

        LinearLayout padRow = new LinearLayout(this);
        padRow.setOrientation(LinearLayout.HORIZONTAL);
        padRow.setPadding(0, 12, 0, 8);

        Button btnDragMode = makeActionBtn("✋ Ekranda Sürükleyip Yerleştir", 0xFF0284C7, () -> {
            closeSettingsOverlay();
            enterEditLayoutMode();
        });
        btnSwapPads = makeActionBtn("", 0xFF334155, () -> {
            settings.swapPads = !settings.swapPads;
            settings.resetPadPositions();
            applyKeypadLayout();
            refreshSettingsLabels();
        });
        btnToggleGauge = makeActionBtn("", 0xFF15803D, () -> {
            settings.showSpeedGauge = !settings.showSpeedGauge;
            settings.save();
            applyKeypadLayout();
            refreshSettingsLabels();
        });
        Button btnResetPads = makeActionBtn("↺ Sıfırla", 0xFF7F1D1D, () -> {
            settings.resetLayoutDefaults();
            sbSize.setProgress(settings.buttonSizePx - 120);
            sbGap.setProgress(settings.buttonGapPx - 4);
            sbAlpha.setProgress(settings.buttonAlphaPct - 25);
            applyKeypadLayout();
            refreshSettingsLabels();
            Toast.makeText(this, "Tuş ve kadran ayarları sıfırlandı", Toast.LENGTH_SHORT).show();
        });

        padRow.addView(btnDragMode);
        padRow.addView(btnSwapPads);
        padRow.addView(btnToggleGauge);
        padRow.addView(btnResetPads);
        HorizontalScrollView padScroll = new HorizontalScrollView(this);
        padScroll.setHorizontalScrollBarEnabled(false);
        padScroll.addView(padRow);
        content.addView(padScroll);

        // --- BÖLÜM 2: JİROSKOP / EĞİM KONTROLÜ ---
        content.addView(makeSectionHeader("🧭 Jiroskop (Eğim ile Sürüş) Ayarları"));

        tvGyroSensValue = makeLabel("Jiroskop Hassasiyeti: %" + settings.gyroSensitivityPct);
        content.addView(tvGyroSensValue);
        SeekBar sbGyro = new SeekBar(this);
        sbGyro.setMax(120); // 30 .. 150
        sbGyro.setProgress(Math.max(0, Math.min(120, settings.gyroSensitivityPct - 30)));
        sbGyro.setOnSeekBarChangeListener(new SimpleSeekListener(p -> {
            settings.gyroSensitivityPct = 30 + p;
            tvGyroSensValue.setText("Jiroskop Hassasiyeti: %" + settings.gyroSensitivityPct);
            settings.save();
        }));
        content.addView(sbGyro);

        LinearLayout gyroRow = new LinearLayout(this);
        gyroRow.setOrientation(LinearLayout.HORIZONTAL);
        gyroRow.setPadding(0, 8, 0, 6);

        btnGyroModeOpt = makeActionBtn("", 0xFF334155, () -> {
            settings.gyroSteerOnly = !settings.gyroSteerOnly;
            settings.save();
            refreshSettingsLabels();
        });
        Button btnRecalibrate = makeActionBtn("🎯 Sıfır Açısını Kalibre Et", 0xFF0F766E, () -> {
            gyroCalibrated = false;
            Toast.makeText(this, "Jiroskop mevcut tutuş açısına göre sıfırlandı", Toast.LENGTH_SHORT).show();
        });

        gyroRow.addView(btnGyroModeOpt);
        gyroRow.addView(btnRecalibrate);
        content.addView(gyroRow);

        // --- BÖLÜM 3: FOTOĞRAF & VİDEO KAYIT YERİ ---
        content.addView(makeSectionHeader("💾 Fotoğraf ve Video Kayıt Konumu"));

        tvStorageSummary = makeLabel("");
        tvStorageSummary.setTextColor(0xFF38BDF8);
        content.addView(tvStorageSummary);

        LinearLayout storeModeRow = new LinearLayout(this);
        storeModeRow.setOrientation(LinearLayout.HORIZONTAL);
        storeModeRow.setPadding(0, 8, 0, 8);

        btnStoreGallery = makeActionBtn("🖼️ Galeri (Pictures/Movies)", 0xFF1E293B, () -> {
            settings.storageMode = AppSettings.STORAGE_GALLERY;
            settings.save();
            refreshSettingsLabels();
        });
        btnStoreDcim = makeActionBtn("📷 DCIM", 0xFF1E293B, () -> {
            settings.storageMode = AppSettings.STORAGE_DCIM;
            settings.save();
            refreshSettingsLabels();
        });
        btnStoreDownloads = makeActionBtn("⬇️ İndirilenler", 0xFF1E293B, () -> {
            settings.storageMode = AppSettings.STORAGE_DOWNLOADS;
            settings.save();
            refreshSettingsLabels();
        });
        Button btnPickFolder = makeActionBtn("📂 Özel Klasör Seç (Hafıza/SD)", 0xFF0F766E, this::launchFolderPicker);

        storeModeRow.addView(btnStoreGallery);
        storeModeRow.addView(btnStoreDcim);
        storeModeRow.addView(btnStoreDownloads);
        storeModeRow.addView(btnPickFolder);
        HorizontalScrollView storeScroll = new HorizontalScrollView(this);
        storeScroll.setHorizontalScrollBarEnabled(false);
        storeScroll.addView(storeModeRow);
        content.addView(storeScroll);

        LinearLayout folderNameRow = new LinearLayout(this);
        folderNameRow.setOrientation(LinearLayout.HORIZONTAL);
        folderNameRow.setGravity(Gravity.CENTER_VERTICAL);
        folderNameRow.setPadding(0, 4, 0, 8);

        TextView lblSub = makeLabel("Alt Klasör Adı: ");
        etSubfolder = new EditText(this);
        etSubfolder.setText(settings.subfolderName);
        etSubfolder.setTextColor(Color.WHITE);
        etSubfolder.setHintTextColor(0xFF94A3B8);
        etSubfolder.setSingleLine(true);
        etSubfolder.setBackground(makeRoundedBg(0xFF1E293B, 0xFF475569, 10, 2));
        etSubfolder.setPadding(18, 10, 18, 10);
        LinearLayout.LayoutParams etLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        etLp.setMargins(8, 0, 12, 0);

        Button btnSaveFolder = makeActionBtn("Kaydet", 0xFF2563EB, () -> {
            settings.subfolderName = AppSettings.sanitizeFolderName(etSubfolder.getText().toString());
            etSubfolder.setText(settings.subfolderName);
            settings.save();
            refreshSettingsLabels();
            Toast.makeText(this, "Kayıt klasörü güncellendi: " + settings.subfolderName, Toast.LENGTH_SHORT).show();
        });

        folderNameRow.addView(lblSub);
        folderNameRow.addView(etSubfolder, etLp);
        folderNameRow.addView(btnSaveFolder);
        content.addView(folderNameRow);

        // --- BÖLÜM 4: ARAÇ IŞIK (FAR) AYARI ---
        content.addView(makeSectionHeader("💡 Araç Işıkları (Far) Komut Ayarı"));

        LinearLayout lightRow = new LinearLayout(this);
        lightRow.setOrientation(LinearLayout.HORIZONTAL);
        lightRow.setPadding(0, 6, 0, 6);

        btnLightFlagOpt = makeActionBtn("", 0xFF334155, () -> {
            int idx = 0;
            for (int i = 0; i < LIGHT_FLAG_OPTIONS.length; i++) {
                if (LIGHT_FLAG_OPTIONS[i] == settings.lightFlagBit) {
                    idx = i;
                    break;
                }
            }
            settings.lightFlagBit = LIGHT_FLAG_OPTIONS[(idx + 1) % LIGHT_FLAG_OPTIONS.length];
            settings.save();
            updateLightFlagState();
            refreshSettingsLabels();
        });
        btnLightModeOpt = makeActionBtn("", 0xFF334155, () -> {
            settings.lightMomentary = !settings.lightMomentary;
            settings.save();
            updateLightFlagState();
            refreshSettingsLabels();
        });

        lightRow.addView(btnLightFlagOpt);
        lightRow.addView(btnLightModeOpt);
        content.addView(lightRow);

        TextView lightNote = makeLabel("Not: Işık tuşu aracında tepki vermezse buradan farklı sinyal kodu (0x01..0x80) veya Anlık/Sabit modu deneyebilirsin.");
        lightNote.setTextColor(0xFF94A3B8);
        lightNote.setTextSize(11f);
        content.addView(lightNote);

        scroll.addView(content);
        card.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
        cardLp.setMargins(70, 32, 70, 32);
        settingsOverlay.addView(card, cardLp);

        refreshSettingsLabels();
    }

    private void refreshSettingsLabels() {
        if (tvSizeValue != null) tvSizeValue.setText("Tuş Boyutu: " + settings.buttonSizePx + " px");
        if (tvGapValue != null) tvGapValue.setText("Tuş Aralığı: " + settings.buttonGapPx + " px");
        if (tvAlphaValue != null) tvAlphaValue.setText("Tuş Görünürlüğü: %" + settings.buttonAlphaPct);
        if (tvGyroSensValue != null) tvGyroSensValue.setText("Jiroskop Hassasiyeti: %" + settings.gyroSensitivityPct);
        if (btnSwapPads != null) {
            btnSwapPads.setText(settings.swapPads
                    ? "⇄ Sol: Yön • Sağ: Gaz"
                    : "⇄ Sol: Gaz • Sağ: Yön");
        }
        if (btnToggleGauge != null) {
            btnToggleGauge.setText(settings.showSpeedGauge
                    ? "🟢 Kadran: AÇIK"
                    : "⚪ Kadran: GİZLİ");
            btnToggleGauge.setBackground(makeRoundedBg(
                    settings.showSpeedGauge ? 0xFF15803D : 0xFF334155,
                    0xFF64748B, 12, 2));
        }
        if (btnGyroModeOpt != null) {
            btnGyroModeOpt.setText(settings.gyroSteerOnly
                    ? "Mod: Sadece Direksiyon (Sol/Sağ)"
                    : "Mod: Tam Kontrol (Gaz + Yön)");
        }
        if (tvStorageSummary != null) {
            tvStorageSummary.setText("Aktif Kayıt Yeri: " + getStorageDisplaySummary());
        }
        if (btnStoreGallery != null) {
            btnStoreGallery.setBackground(makeRoundedBg(
                    settings.storageMode == AppSettings.STORAGE_GALLERY ? 0xFF2563EB : 0xFF1E293B,
                    0xFF64748B, 12, 2));
        }
        if (btnStoreDcim != null) {
            btnStoreDcim.setBackground(makeRoundedBg(
                    settings.storageMode == AppSettings.STORAGE_DCIM ? 0xFF2563EB : 0xFF1E293B,
                    0xFF64748B, 12, 2));
        }
        if (btnStoreDownloads != null) {
            btnStoreDownloads.setBackground(makeRoundedBg(
                    settings.storageMode == AppSettings.STORAGE_DOWNLOADS ? 0xFF2563EB : 0xFF1E293B,
                    0xFF64748B, 12, 2));
        }
        if (btnLightFlagOpt != null) {
            btnLightFlagOpt.setText(String.format(Locale.US, "Işık Kodu: 0x%02X", settings.lightFlagBit));
        }
        if (btnLightModeOpt != null) {
            btnLightModeOpt.setText(settings.lightMomentary
                    ? "Mod: Anlık Tetik (600ms)"
                    : "Mod: Sabit (Açık Tut)");
        }
    }

    private String getStorageDisplaySummary() {
        String sub = AppSettings.sanitizeFolderName(settings.subfolderName);
        switch (settings.storageMode) {
            case AppSettings.STORAGE_DCIM:
                return "DCIM/" + sub + " (Fotoğraf ve Video)";
            case AppSettings.STORAGE_DOWNLOADS:
                return "Download/" + sub + " (Fotoğraf ve Video)";
            case AppSettings.STORAGE_CUSTOM_URI:
                if (settings.customTreeUri != null && !settings.customTreeUri.isEmpty()) {
                    try {
                        Uri u = Uri.parse(settings.customTreeUri);
                        String docId = DocumentsContract.getTreeDocumentId(u);
                        return "Özel Klasör: " + docId;
                    } catch (Exception e) {
                        return "Özel Klasör (Seçili)";
                    }
                }
                return "Pictures/" + sub + " & Movies/" + sub;
            case AppSettings.STORAGE_GALLERY:
            default:
                return "Pictures/" + sub + " & Movies/" + sub;
        }
    }

    private void launchFolderPicker() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            try {
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                startActivityForResult(intent, REQ_PICK_FOLDER);
            } catch (Exception e) {
                Toast.makeText(this, "Klasör seçici açılamadı: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        } else {
            Toast.makeText(this, "Bu özellik Android 5.0+ gerektirir", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_FOLDER && resultCode == RESULT_OK && data != null) {
            Uri treeUri = data.getData();
            if (treeUri != null) {
                try {
                    int flagsMask = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
                    getContentResolver().takePersistableUriPermission(treeUri, flagsMask);
                } catch (Exception ignored) {
                }
                settings.customTreeUri = treeUri.toString();
                settings.storageMode = AppSettings.STORAGE_CUSTOM_URI;
                settings.save();
                refreshSettingsLabels();
                Toast.makeText(this, "Kayıt klasörü seçildi!", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void openSettingsOverlay() {
        if (isEditLayoutMode) exitEditLayoutMode();
        etSubfolder.setText(settings.subfolderName);
        refreshSettingsLabels();
        settingsOverlay.setVisibility(View.VISIBLE);
    }

    private void closeSettingsOverlay() {
        settings.subfolderName = AppSettings.sanitizeFolderName(etSubfolder.getText().toString());
        settings.save();
        settingsOverlay.setVisibility(View.GONE);
    }

    private void enterEditLayoutMode() {
        isEditLayoutMode = true;
        throttle = 128;
        steering = 128;
        refreshSpeedGauge();
        topBarScroll.setVisibility(View.GONE);
        editModeBar.setVisibility(View.VISIBLE);
        applyKeypadLayout();
        Toast.makeText(this, "Düzenleme modu: Tuşları ve kadranı sürükleyip boyutunu ayarla", Toast.LENGTH_SHORT).show();
    }

    private void exitEditLayoutMode() {
        isEditLayoutMode = false;
        settings.save();
        editModeBar.setVisibility(View.GONE);
        topBarScroll.setVisibility(View.VISIBLE);
        applyKeypadLayout();
        Toast.makeText(this, "Ekran düzeni kaydedildi", Toast.LENGTH_SHORT).show();
    }

    private void adjustButtonSize(int delta) {
        settings.buttonSizePx = Math.max(120, Math.min(340, settings.buttonSizePx + delta));
        settings.save();
        applyKeypadLayout();
    }

    private void applyKeypadLayout() {
        int size = settings.buttonSizePx;
        int gap = settings.buttonGapPx;
        float textSp = Math.max(11f, Math.min(24f, size / 11.5f));
        int alphaByte = Math.max(40, Math.min(245, (int) Math.round(settings.buttonAlphaPct * 2.55)));
        int normalBg = (alphaByte << 24) | 0x001E293B;
        int borderColor = isEditLayoutMode ? 0xFFF59E0B : 0x6694A3B8;

        Button[] allBtns = {btnForward, btnBackward, btnLeft, btnRight};
        for (Button b : allBtns) {
            if (b == null) continue;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
            lp.setMargins(gap, gap, gap, gap);
            b.setLayoutParams(lp);
            b.setTextSize(textSp);
            b.setBackground(makeRoundedBg(normalBg, borderColor, 22, isEditLayoutMode ? 4 : 2));
        }

        if (isEditLayoutMode) {
            drivePad.setBackground(makeRoundedBg(0x44F59E0B, 0xFFF59E0B, 26, 3));
            steerPad.setBackground(makeRoundedBg(0x4438BDF8, 0xFF38BDF8, 26, 3));
            speedGauge.setBackground(makeRoundedBg(0x3322C55E, 0xFF4ADE80, 999, 3));
        } else {
            drivePad.setBackground(null);
            steerPad.setBackground(null);
            speedGauge.setBackground(null);
        }

        // İleri/Geri Pad yerleşimi
        if (settings.drivePadX >= 0 && settings.drivePadY >= 0) {
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.START);
            lp.leftMargin = Math.round(settings.drivePadX);
            lp.topMargin = Math.round(settings.drivePadY);
            drivePad.setLayoutParams(lp);
        } else {
            int gravity = settings.swapPads ? (Gravity.BOTTOM | Gravity.END) : (Gravity.BOTTOM | Gravity.START);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    gravity);
            lp.setMargins(44, 0, 44, 38);
            drivePad.setLayoutParams(lp);
        }

        // Sol/Sağ Pad yerleşimi
        if (settings.steerPadX >= 0 && settings.steerPadY >= 0) {
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.START);
            lp.leftMargin = Math.round(settings.steerPadX);
            lp.topMargin = Math.round(settings.steerPadY);
            steerPad.setLayoutParams(lp);
        } else {
            int gravity = settings.swapPads ? (Gravity.BOTTOM | Gravity.START) : (Gravity.BOTTOM | Gravity.END);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    gravity);
            lp.setMargins(44, 0, 44, 38);
            steerPad.setLayoutParams(lp);
        }

        // Yeşil Hız Kadranı yerleşimi ve boyutu
        if (speedGauge != null) {
            speedGauge.setVisibility(settings.showSpeedGauge ? View.VISIBLE : View.GONE);
            int gaugeSize = Math.max(210, Math.min(340, (int) Math.round(size * 1.28)));
            if (settings.gaugeX >= 0 && settings.gaugeY >= 0) {
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                        gaugeSize, gaugeSize, Gravity.TOP | Gravity.START);
                lp.leftMargin = Math.round(settings.gaugeX);
                lp.topMargin = Math.round(settings.gaugeY);
                speedGauge.setLayoutParams(lp);
            } else {
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                        gaugeSize, gaugeSize, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
                lp.bottomMargin = 28;
                speedGauge.setLayoutParams(lp);
            }
        }
    }

    private void attachDragSupport(LinearLayout pad, boolean isDrivePad) {
        final float[] dragState = new float[4];

        pad.setOnTouchListener((v, e) -> {
            if (!isEditLayoutMode) return false;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    dragState[0] = e.getRawX();
                    dragState[1] = e.getRawY();
                    dragState[2] = pad.getX();
                    dragState[3] = pad.getY();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float newX = dragState[2] + (e.getRawX() - dragState[0]);
                    float newY = dragState[3] + (e.getRawY() - dragState[1]);
                    int maxW = Math.max(0, rootLayout.getWidth() - pad.getWidth());
                    int maxH = Math.max(0, rootLayout.getHeight() - pad.getHeight());
                    newX = Math.max(0f, Math.min(maxW, newX));
                    newY = Math.max(90f, Math.min(maxH, newY));

                    FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.WRAP_CONTENT,
                            FrameLayout.LayoutParams.WRAP_CONTENT,
                            Gravity.TOP | Gravity.START);
                    lp.leftMargin = Math.round(newX);
                    lp.topMargin = Math.round(newY);
                    pad.setLayoutParams(lp);

                    if (isDrivePad) {
                        settings.drivePadX = newX;
                        settings.drivePadY = newY;
                    } else {
                        settings.steerPadX = newX;
                        settings.steerPadY = newY;
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    settings.save();
                    return true;
            }
            return false;
        });
    }

    private void attachGaugeDragSupport(SpeedGaugeView gauge) {
        final float[] dragState = new float[4];

        gauge.setOnTouchListener((v, e) -> {
            if (!isEditLayoutMode) return false;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    dragState[0] = e.getRawX();
                    dragState[1] = e.getRawY();
                    dragState[2] = gauge.getX();
                    dragState[3] = gauge.getY();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float newX = dragState[2] + (e.getRawX() - dragState[0]);
                    float newY = dragState[3] + (e.getRawY() - dragState[1]);
                    int maxW = Math.max(0, rootLayout.getWidth() - gauge.getWidth());
                    int maxH = Math.max(0, rootLayout.getHeight() - gauge.getHeight());
                    newX = Math.max(0f, Math.min(maxW, newX));
                    newY = Math.max(90f, Math.min(maxH, newY));

                    FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                            gauge.getWidth(), gauge.getHeight(), Gravity.TOP | Gravity.START);
                    lp.leftMargin = Math.round(newX);
                    lp.topMargin = Math.round(newY);
                    gauge.setLayoutParams(lp);

                    settings.gaugeX = newX;
                    settings.gaugeY = newY;
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    settings.save();
                    return true;
            }
            return false;
        });
    }

    // --- JİROSKOP / EĞİM KONTROLÜ ---

    private void toggleGyro() {
        if (sensorManager == null || tiltSensor == null) {
            Toast.makeText(this, "Bu cihazda eğim/jiroskop sensörü bulunamadı", Toast.LENGTH_SHORT).show();
            return;
        }
        isGyroEnabled = !isGyroEnabled;
        if (isGyroEnabled) {
            gyroCalibrated = false;
            smoothTiltX = 0f;
            smoothTiltY = 0f;
            sensorManager.registerListener(this, tiltSensor, SensorManager.SENSOR_DELAY_GAME);
            btnGyro.setText("🧭 JİRO: AÇIK");
            btnGyro.setBackground(makeRoundedBg(0xE615803D, 0xFF4ADE80, 14, 2));
            String modeDesc = settings.gyroSteerOnly
                    ? "Jiroskop AÇIK (Sadece Direksiyon — telefonu sola/sağa eğ)"
                    : "Jiroskop AÇIK (Tam Kontrol — ileri/geri ve sola/sağa eğ)";
            Toast.makeText(this, modeDesc, Toast.LENGTH_SHORT).show();
        } else {
            disableGyroSafe();
            Toast.makeText(this, "Jiroskop KAPALI (Manuel tuş modu)", Toast.LENGTH_SHORT).show();
        }
        refreshSpeedGauge();
    }

    private void disableGyroSafe() {
        isGyroEnabled = false;
        if (sensorManager != null) {
            sensorManager.unregisterListener(this);
        }
        if (!manualThrottleHeld) throttle = 128;
        if (!manualSteerHeld) steering = 128;
        if (btnGyro != null) {
            btnGyro.setText("🧭 JİRO");
            btnGyro.setBackground(makeRoundedBg(0xAA1E293B, 0x4494A3B8, 14, 2));
        }
        refreshSpeedGauge();
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        if (!isGyroEnabled || isEditLayoutMode) return;
        if (settingsOverlay != null && settingsOverlay.getVisibility() == View.VISIBLE) return;

        float rawX = event.values[0];
        float rawY = event.values[1];

        // Landscape yönüne göre eksen hizalama (ROTATION_90 vs ROTATION_270)
        int rotation = Surface.ROTATION_90;
        try {
            rotation = getWindowManager().getDefaultDisplay().getRotation();
        } catch (Exception ignored) {
        }

        // pitchAxis: telefonu ileri/geri eğme, rollAxis: telefonu sola/sağa eğme
        float pitchAxis;
        float rollAxis;
        if (rotation == Surface.ROTATION_270) {
            pitchAxis = -rawX;
            rollAxis = -rawY;
        } else {
            pitchAxis = rawX;
            rollAxis = rawY;
        }

        // İlk okumada mevcut tutuş açısını sıfır noktası (nötr) olarak kalibre et
        if (!gyroCalibrated) {
            gyroZeroX = pitchAxis;
            gyroZeroY = rollAxis;
            smoothTiltX = 0f;
            smoothTiltY = 0f;
            gyroCalibrated = true;
            return;
        }

        float dx = pitchAxis - gyroZeroX;
        float dy = rollAxis - gyroZeroY;

        // Yumuşak alçak geçiren filtre (titremeyi önler)
        smoothTiltX = smoothTiltX * 0.65f + dx * 0.35f;
        smoothTiltY = smoothTiltY * 0.65f + dy * 0.35f;

        float sens = settings.gyroSensitivityPct / 100f;
        float deadzone = 1.15f;
        float maxRange = Math.max(2.2f, 4.8f / Math.max(0.3f, sens));

        // Direksiyon (Sol / Sağ) — kullanıcı manuel yön tuşuna basmıyorsa
        if (!manualSteerHeld) {
            if (Math.abs(smoothTiltY) < deadzone) {
                steering = 128;
            } else {
                float norm = (Math.abs(smoothTiltY) - deadzone) / (maxRange - deadzone);
                norm = Math.max(0f, Math.min(1f, norm));
                int delta = Math.round(norm * 127f);
                steering = (smoothTiltY > 0)
                        ? Math.min(255, 128 + delta)
                        : Math.max(1, 128 - delta);
            }
        }

        // Gaz (İleri / Geri) — Tam Kontrol modundaysa ve manuel gaz tuşu basılı değilse
        if (!settings.gyroSteerOnly && !manualThrottleHeld) {
            // Telefonu öne eğmek pitchAxis'i azaltır (negatif dx -> ileri)
            float forwardTilt = -smoothTiltX;
            if (Math.abs(forwardTilt) < deadzone) {
                throttle = 128;
            } else {
                float norm = (Math.abs(forwardTilt) - deadzone) / (maxRange - deadzone);
                norm = Math.max(0f, Math.min(1f, norm));
                int maxDelta = (int) Math.round(127.0 * (speedSteps[speedIndex] / 100.0));
                int delta = Math.round(norm * maxDelta);
                throttle = (forwardTilt > 0)
                        ? Math.min(255, 128 + delta)
                        : Math.max(0, 128 - delta);
            }
            refreshSpeedGauge();
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
    }

    private void refreshSpeedGauge() {
        if (speedGauge != null) {
            speedGauge.updateState(throttle, speedSteps[speedIndex], isGyroEnabled);
        }
    }

    // --- ARAÇ FAR / IŞIK ---

    private void toggleLight() {
        isLightOn = !isLightOn;
        if (settings.lightMomentary) {
            lightPulseUntilMs = System.currentTimeMillis() + 600L;
        }
        updateLightFlagState();
        updateLightButtonVisual();
        Toast.makeText(this, isLightOn ? "Araç ışıkları AÇIK" : "Araç ışıkları KAPALI", Toast.LENGTH_SHORT).show();
    }

    private void updateLightFlagState() {
        if (settings.lightMomentary) {
            flags = (System.currentTimeMillis() < lightPulseUntilMs) ? settings.lightFlagBit : 0;
        } else {
            flags = isLightOn ? settings.lightFlagBit : 0;
        }
    }

    private void updateLightButtonVisual() {
        if (btnLight == null) return;
        if (isLightOn) {
            btnLight.setText("💡 AÇIK");
            btnLight.setBackground(makeRoundedBg(0xE6D97706, 0xFFFDE047, 14, 2));
            btnLight.setTextColor(Color.WHITE);
        } else {
            btnLight.setText("💡 IŞIK");
            btnLight.setBackground(makeRoundedBg(0xAA1E293B, 0x4494A3B8, 14, 2));
            btnLight.setTextColor(Color.WHITE);
        }
    }

    // --- WI-FI VE KAMERA BAĞLANTISI ---

    private void manualReconnect() {
        boolean bound = bindExistingWifiSync();
        if (bound) {
            restartStreamForCurrentWifi();
            Toast.makeText(this, "Wi-Fi bağlandı, kamera aranıyor...", Toast.LENGTH_SHORT).show();
        } else {
            updateStatus("Wi-Fi bulunamadı! Telefonu aracın Wi-Fi ağına bağlayın.");
            Toast.makeText(this, "Önce aracın Wi-Fi ağına bağlanın", Toast.LENGTH_SHORT).show();
        }
    }

    private void bindWifiAndStart() {
        if (bindExistingWifiSync()) {
            startStreamForCurrentWifi();
        }

        ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            NetworkRequest req = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build();

            wifiCallback = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    bindNetwork(cm, network);
                    startStreamForCurrentWifi();
                }

                @Override
                public void onLost(Network network) {
                    updateStatus("Wi-Fi bağlantısı koptu. Tekrar aracın ağına bağlanın...");
                }
            };

            try {
                cm.registerNetworkCallback(req, wifiCallback);
            } catch (Exception e) {
                updateStatus("Wi-Fi izleme hatası: " + e.getMessage());
            }
        }
    }

    private boolean bindExistingWifiSync() {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            Network[] networks = cm.getAllNetworks();
            if (networks != null) {
                for (Network net : networks) {
                    NetworkCapabilities caps = cm.getNetworkCapabilities(net);
                    if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                        bindNetwork(cm, net);
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private void bindNetwork(ConnectivityManager cm, Network network) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            cm.bindProcessToNetwork(network);
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            ConnectivityManager.setProcessDefaultNetwork(network);
        }
    }

    private String getWifiGatewayIp() {
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                DhcpInfo dhcp = wm.getDhcpInfo();
                if (dhcp != null && dhcp.gateway != 0) {
                    return formatIp(dhcp.gateway);
                }
            }
        } catch (Exception ignored) {
        }
        return "192.168.1.1";
    }

    private String getWifiLocalIp() {
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                DhcpInfo dhcp = wm.getDhcpInfo();
                if (dhcp != null && dhcp.ipAddress != 0) {
                    return formatIp(dhcp.ipAddress);
                }
            }
        } catch (Exception ignored) {
        }
        return "?";
    }

    private String formatIp(int ip) {
        return (ip & 0xFF) + "." + ((ip >> 8) & 0xFF) + "." + ((ip >> 16) & 0xFF) + "." + ((ip >> 24) & 0xFF);
    }

    private synchronized void restartStreamForCurrentWifi() {
        if (rtspClient != null) {
            rtspClient.stop();
            rtspClient = null;
        }
        streamStarted = false;
        startStreamForCurrentWifi();
    }

    private synchronized void startStreamForCurrentWifi() {
        String gw = getWifiGatewayIp();
        String localIp = getWifiLocalIp();

        if (streamStarted && gw.equals(activeGatewayIp)) {
            return;
        }

        if (rtspClient != null) {
            rtspClient.stop();
            rtspClient = null;
        }

        activeGatewayIp = gw;

        if ("192.168.169.1".equals(gw)) {
            useRtspMode = false;
            updateStatus("Wi-Fi (" + localIp + " → " + gw + ":8800) - Kamera bekleniyor...");
            try {
                StreamClient client = StreamClient.getInstance();
                client.setOnStreamListener(this);
                client.startServer();
                streamStarted = true;
            } catch (Throwable t) {
                updateStatus("Kamera kütüphanesi hatası: " + t.getMessage());
            }
        } else {
            useRtspMode = true;
            updateStatus("Wi-Fi (" + localIp + " → " + gw + ") RTSP 7070 + UDP 7099 bağlanıyor...");
            rtspClient = new RtspMjpegClient(gw, 7070, 7099, this, this::updateStatus);
            rtspClient.start();
            streamStarted = true;
        }
    }

    private void updateStatus(String msg) {
        runOnUiThread(() -> {
            if (statusText != null) {
                statusText.setVisibility(View.VISIBLE);
                statusText.setText(msg);
            }
        });
    }

    private int computeThrottle(int direction) {
        int pct = speedSteps[speedIndex];
        int delta = (int) Math.round(127.0 * (pct / 100.0));
        if (direction > 0) {
            return Math.min(255, 128 + delta);
        } else {
            return Math.max(0, 128 - delta);
        }
    }

    private void cycleSpeed() {
        speedIndex = (speedIndex + 1) % speedSteps.length;
        int pct = speedSteps[speedIndex];
        btnSpeed.setText("⚡ %" + pct);
        if (throttle > 128) throttle = computeThrottle(1);
        else if (throttle < 128) throttle = computeThrottle(-1);
        refreshSpeedGauge();
    }

    private void cycleRotation() {
        rotationDegrees = (rotationDegrees + 90) % 360;
        btnRotate.setText("🔄 " + rotationDegrees + "°");
        Toast.makeText(this, "Ekran açısı: " + rotationDegrees + "°", Toast.LENGTH_SHORT).show();
    }

    private void capturePhoto() {
        byte[] data = latestJpeg;
        if (data == null) {
            Toast.makeText(this, "Henüz kamera görüntüsü yok", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            Bitmap bmp = BitmapFactory.decodeByteArray(data, 0, data.length);
            if (bmp != null && rotationDegrees != 0) {
                bmp = rotateBitmap(bmp, rotationDegrees);
            }
            String fileName = "ALP_IMG_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".jpg";
            OutputStream os = openMediaOutputStream(fileName, "image/jpeg", true);
            if (os != null) {
                if (bmp != null) {
                    bmp.compress(Bitmap.CompressFormat.JPEG, 95, os);
                } else {
                    os.write(data);
                }
                os.flush();
                os.close();
                Toast.makeText(this, "Fotoğraf kaydedildi (" + getStorageDisplaySummary() + ")", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "Kayıt klasörüne erişilemedi, Ayarlar'dan klasör seçin", Toast.LENGTH_LONG).show();
            }
        } catch (Exception e) {
            Toast.makeText(this, "Fotoğraf hatası: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private synchronized void toggleRecording() {
        if (!isRecording) {
            if (latestJpeg == null) {
                Toast.makeText(this, "Kayıt için kamera yayını bekleniyor", Toast.LENGTH_SHORT).show();
                return;
            }
            try {
                String fileName = "ALP_VID_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".mjpeg";
                OutputStream rawOs = openMediaOutputStream(fileName, "video/x-motion-jpeg", false);
                if (rawOs != null) {
                    videoOutStream = new BufferedOutputStream(rawOs, 65536);
                    recordedFrames = 0;
                    isRecording = true;
                    btnRecord.setText("⏹ DURDUR");
                    btnRecord.setBackground(makeRoundedBg(0xCCDC2626, 0xFFFCA5A5, 14, 2));
                    Toast.makeText(this, "Video kaydı başladı (" + getStorageDisplaySummary() + ")", Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, "Kayıt klasörüne erişilemedi, Ayarlar'dan klasör seçin", Toast.LENGTH_LONG).show();
                }
            } catch (Exception e) {
                Toast.makeText(this, "Kayıt başlatılamadı: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            }
        } else {
            stopRecordingInternal();
        }
    }

    private synchronized void stopRecordingInternal() {
        isRecording = false;
        if (videoOutStream != null) {
            try {
                videoOutStream.flush();
                videoOutStream.close();
            } catch (Exception ignored) {
            }
            videoOutStream = null;
        }
        runOnUiThread(() -> {
            btnRecord.setText("⏺ KAYIT");
            btnRecord.setBackground(makeRoundedBg(0xAA1E293B, 0x4494A3B8, 14, 2));
            Toast.makeText(this, "Video kaydedildi (" + recordedFrames + " kare)", Toast.LENGTH_SHORT).show();
        });
    }

    private OutputStream openMediaOutputStream(String fileName, String mimeType, boolean isImage) throws Exception {
        if (settings.storageMode == AppSettings.STORAGE_CUSTOM_URI
                && settings.customTreeUri != null && !settings.customTreeUri.isEmpty()
                && Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            ContentResolver cr = getContentResolver();
            Uri treeUri = Uri.parse(settings.customTreeUri);
            Uri parentDocUri = DocumentsContract.buildDocumentUriUsingTree(
                    treeUri, DocumentsContract.getTreeDocumentId(treeUri));
            Uri createdUri = DocumentsContract.createDocument(cr, parentDocUri, mimeType, fileName);
            if (createdUri != null) {
                return cr.openOutputStream(createdUri);
            }
        }

        String sub = AppSettings.sanitizeFolderName(settings.subfolderName);
        String publicDir;
        if (settings.storageMode == AppSettings.STORAGE_DCIM) {
            publicDir = Environment.DIRECTORY_DCIM;
        } else if (settings.storageMode == AppSettings.STORAGE_DOWNLOADS) {
            publicDir = Environment.DIRECTORY_DOWNLOADS;
        } else {
            publicDir = isImage ? Environment.DIRECTORY_PICTURES : Environment.DIRECTORY_MOVIES;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
            values.put(MediaStore.MediaColumns.MIME_TYPE, mimeType);
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, publicDir + "/" + sub);

            Uri collection;
            if (settings.storageMode == AppSettings.STORAGE_DOWNLOADS) {
                collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
            } else {
                collection = isImage
                        ? MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                        : MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
            }
            Uri itemUri = getContentResolver().insert(collection, values);
            return itemUri != null ? getContentResolver().openOutputStream(itemUri) : null;
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(publicDir), sub);
            if (!dir.exists()) dir.mkdirs();
            return new FileOutputStream(new File(dir, fileName));
        }
    }

    private Bitmap rotateBitmap(Bitmap src, int degrees) {
        Matrix m = new Matrix();
        m.postRotate((float) degrees);
        return Bitmap.createBitmap(src, 0, 0, src.getWidth(), src.getHeight(), m, true);
    }

    private GradientDrawable makeRoundedBg(int fillColor, int strokeColor, float radiusPx, int strokeWidthPx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fillColor);
        gd.setCornerRadius(radiusPx);
        if (strokeWidthPx > 0) {
            gd.setStroke(strokeWidthPx, strokeColor);
        }
        return gd;
    }

    private Button makeTopBtn(String label, Runnable onClick) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(12f);
        b.setAllCaps(false);
        b.setBackground(makeRoundedBg(0xAA1E293B, 0x4494A3B8, 14, 2));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(5, 0, 5, 0);
        b.setLayoutParams(lp);
        b.setPadding(18, 10, 18, 10);
        b.setOnClickListener(v -> onClick.run());
        return b;
    }

    private Button makeEditBarBtn(String label, int bgColor, Runnable onClick) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(12f);
        b.setAllCaps(false);
        b.setBackground(makeRoundedBg(bgColor, 0x66FFFFFF, 14, 2));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(6, 0, 6, 0);
        b.setLayoutParams(lp);
        b.setPadding(18, 8, 18, 8);
        b.setOnClickListener(v -> onClick.run());
        return b;
    }

    private Button makeActionBtn(String label, int bgColor, Runnable onClick) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(12f);
        b.setAllCaps(false);
        b.setBackground(makeRoundedBg(bgColor, 0xFF64748B, 12, 2));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 12, 0);
        b.setLayoutParams(lp);
        b.setPadding(20, 10, 20, 10);
        b.setOnClickListener(v -> onClick.run());
        return b;
    }

    private TextView makeSectionHeader(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(0xFFF8FAFC);
        tv.setTextSize(14f);
        tv.setPadding(0, 16, 0, 6);
        return tv;
    }

    private TextView makeLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(0xFFCBD5E1);
        tv.setTextSize(12.5f);
        tv.setPadding(0, 4, 0, 2);
        return tv;
    }

    private Button makeDriveBtn(String label, Runnable down, Runnable up) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setAllCaps(false);
        b.setOnTouchListener((v, e) -> {
            if (isEditLayoutMode) {
                View parent = (View) v.getParent();
                if (parent != null) {
                    return parent.onTouchEvent(e);
                }
                return false;
            }
            int alphaByte = Math.max(40, Math.min(245, (int) Math.round(settings.buttonAlphaPct * 2.55)));
            int normalBg = (alphaByte << 24) | 0x001E293B;
            if (e.getAction() == MotionEvent.ACTION_DOWN) {
                v.setBackground(makeRoundedBg(0xCC22C55E, 0xFF86EFAC, 22, 3));
                down.run();
            } else if (e.getAction() == MotionEvent.ACTION_UP || e.getAction() == MotionEvent.ACTION_CANCEL) {
                v.setBackground(makeRoundedBg(normalBg, 0x6694A3B8, 22, 2));
                up.run();
            }
            return true;
        });
        return b;
    }

    private void startCommandLoop() {
        commandTimer = Executors.newSingleThreadScheduledExecutor();
        commandTimer.scheduleAtFixedRate(() -> {
            if (!streamStarted) return;
            updateLightFlagState();
            int curFlags = flags;

            if (useRtspMode) {
                RtspMjpegClient rc = rtspClient;
                if (rc != null && rc.isActive()) {
                    rc.sendDrivePacket(steering, throttle, curFlags);
                }
            } else {
                StreamClient client = StreamClient.getInstance();
                if (client.isActive()) {
                    byte[] packet = new byte[]{
                            (byte) 0x33,
                            (byte) steering,
                            (byte) throttle,
                            (byte) curFlags,
                            (byte) 0x88
                    };
                    client.sendCommand(packet, 0);
                }
            }
        }, 100, 50, TimeUnit.MILLISECONDS);
    }

    @Override
    public void onVideo(byte[] jpegData) {
        latestJpeg = jpegData;

        if (isRecording && videoOutStream != null) {
            synchronized (this) {
                if (isRecording && videoOutStream != null) {
                    try {
                        videoOutStream.write(jpegData);
                        recordedFrames++;
                    } catch (Exception ignored) {
                    }
                }
            }
        }

        Bitmap bmp = BitmapFactory.decodeByteArray(jpegData, 0, jpegData.length);
        if (bmp != null) {
            final int deg = rotationDegrees;
            final Bitmap displayBmp = (deg != 0) ? rotateBitmap(bmp, deg) : bmp;
            runOnUiThread(() -> {
                cameraView.setImageBitmap(displayBmp);
                if (statusText.getVisibility() == View.VISIBLE) {
                    statusText.setVisibility(View.GONE);
                }
            });
        }
    }

    @Override
    public void onReceiver(int message) {
        updateStatus("Araç Mesajı: " + message);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (isGyroEnabled) {
            disableGyroSafe();
        }
    }

    @Override
    public void onBackPressed() {
        if (settingsOverlay != null && settingsOverlay.getVisibility() == View.VISIBLE) {
            closeSettingsOverlay();
            return;
        }
        if (isEditLayoutMode) {
            exitEditLayoutMode();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mainHandler.removeCallbacksAndMessages(null);
        disableGyroSafe();
        if (isRecording) stopRecordingInternal();
        if (commandTimer != null) commandTimer.shutdownNow();
        if (wifiCallback != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            try {
                ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
                if (cm != null) cm.unregisterNetworkCallback(wifiCallback);
            } catch (Exception ignored) {
            }
        }
        if (rtspClient != null) {
            rtspClient.stop();
            rtspClient = null;
        }
        if (streamStarted && !useRtspMode) {
            StreamClient.getInstance().stopServer();
        }
    }

    private static class SimpleSeekListener implements SeekBar.OnSeekBarChangeListener {
        interface IntConsumer {
            void accept(int val);
        }

        private final IntConsumer onChange;

        SimpleSeekListener(IntConsumer onChange) {
            this.onChange = onChange;
        }

        @Override
        public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
            if (fromUser) onChange.accept(progress);
        }

        @Override
        public void onStartTrackingTouch(SeekBar seekBar) {}

        @Override
        public void onStopTrackingTouch(SeekBar seekBar) {}
    }
}
