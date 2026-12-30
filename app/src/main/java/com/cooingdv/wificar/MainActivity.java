package com.cooingdv.wificar;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Matrix;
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
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.cooingdv.wificar.interfaces.OnStreamListener;
import com.cooingdv.wificar.utils.RtspMjpegClient;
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

public class MainActivity extends Activity implements OnStreamListener {

    private ImageView cameraView;
    private TextView statusText;
    private Button btnSpeed;
    private Button btnRecord;
    private Button btnRotate;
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
        buildLayout();
        bindWifiAndStart();
        startCommandLoop();
    }

    private void buildLayout() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        // Tam ekran kamera görüntüsü
        cameraView = new ImageView(this);
        cameraView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        root.addView(cameraView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        // Üst Araç Çubuğu
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER);
        topBar.setBackgroundColor(0x880F172A);
        topBar.setPadding(16, 10, 16, 10);

        Button btnPhoto = makeTopBtn("📷 FOTO", this::capturePhoto);
        btnRecord = makeTopBtn("⏺ KAYIT", this::toggleRecording);
        btnSpeed = makeTopBtn("⚡ HIZ: %100", this::cycleSpeed);
        btnRotate = makeTopBtn("🔄 0°", this::cycleRotation);
        Button btnReconnect = makeTopBtn("📡 BAĞLAN", this::manualReconnect);

        topBar.addView(btnPhoto);
        topBar.addView(btnRecord);
        topBar.addView(btnSpeed);
        topBar.addView(btnRotate);
        topBar.addView(btnReconnect);

        FrameLayout.LayoutParams topBarLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        topBarLp.topMargin = 16;
        root.addView(topBar, topBarLp);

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
        statusLp.topMargin = 125;
        root.addView(statusText, statusLp);

        // Sol Kontrol Pad: İleri / Geri (Hız oranına göre ölçeklenir)
        LinearLayout leftPad = new LinearLayout(this);
        leftPad.setOrientation(LinearLayout.VERTICAL);
        leftPad.addView(makeDriveBtn("▲\nİLERİ", () -> throttle = computeThrottle(1), () -> throttle = 128));
        leftPad.addView(makeDriveBtn("▼\nGERİ", () -> throttle = computeThrottle(-1), () -> throttle = 128));

        FrameLayout.LayoutParams leftLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.START);
        leftLp.setMargins(52, 0, 0, 48);
        root.addView(leftPad, leftLp);

        // Sağ Kontrol Pad: Sol / Sağ
        LinearLayout rightPad = new LinearLayout(this);
        rightPad.setOrientation(LinearLayout.HORIZONTAL);
        rightPad.addView(makeDriveBtn("◀\nSOL", () -> steering = 1, () -> steering = 128));
        rightPad.addView(makeDriveBtn("▶\nSAĞ", () -> steering = 255, () -> steering = 128));

        FrameLayout.LayoutParams rightLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.END);
        rightLp.setMargins(0, 0, 52, 48);
        root.addView(rightPad, rightLp);

        setContentView(root);
    }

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
            // FLOW-UFO / BL60x ailesi: libmjpeg_jni.so (UDP 8800)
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
            // CooingDV RTSP ailesi: rtsp://<gw>:7070/webcam + UDP <gw>:7099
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
        btnSpeed.setText("⚡ HIZ: %" + pct);
        if (throttle > 128) throttle = computeThrottle(1);
        else if (throttle < 128) throttle = computeThrottle(-1);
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
            String fileName = "RC_IMG_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".jpg";
            OutputStream os = openMediaOutputStream(fileName, "image/jpeg", Environment.DIRECTORY_PICTURES);
            if (os != null) {
                if (bmp != null) {
                    bmp.compress(Bitmap.CompressFormat.JPEG, 95, os);
                } else {
                    os.write(data);
                }
                os.flush();
                os.close();
                Toast.makeText(this, "Fotoğraf kaydedildi: " + fileName, Toast.LENGTH_SHORT).show();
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
                String fileName = "RC_VID_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".mjpeg";
                OutputStream rawOs = openMediaOutputStream(fileName, "video/x-motion-jpeg", Environment.DIRECTORY_MOVIES);
                if (rawOs != null) {
                    videoOutStream = new BufferedOutputStream(rawOs, 65536);
                    recordedFrames = 0;
                    isRecording = true;
                    btnRecord.setText("⏹ DURDUR");
                    btnRecord.setBackgroundColor(0xCCDC2626);
                    Toast.makeText(this, "Video kaydı başladı: " + fileName, Toast.LENGTH_SHORT).show();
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
            btnRecord.setBackgroundColor(0xAA1E293B);
            Toast.makeText(this, "Video kaydedildi (" + recordedFrames + " kare)", Toast.LENGTH_SHORT).show();
        });
    }

    private OutputStream openMediaOutputStream(String fileName, String mimeType, String publicDir) throws Exception {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
            values.put(MediaStore.MediaColumns.MIME_TYPE, mimeType);
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, publicDir + "/AlpRcKontrol");
            Uri collection = mimeType.startsWith("image/")
                    ? MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    : MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
            Uri itemUri = getContentResolver().insert(collection, values);
            return itemUri != null ? getContentResolver().openOutputStream(itemUri) : null;
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(publicDir), "AlpRcKontrol");
            if (!dir.exists()) dir.mkdirs();
            return new FileOutputStream(new File(dir, fileName));
        }
    }

    private Bitmap rotateBitmap(Bitmap src, int degrees) {
        Matrix m = new Matrix();
        m.postRotate((float) degrees);
        return Bitmap.createBitmap(src, 0, 0, src.getWidth(), src.getHeight(), m, true);
    }

    private Button makeTopBtn(String label, Runnable onClick) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(12f);
        b.setBackgroundColor(0xAA1E293B);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(8, 0, 8, 0);
        b.setLayoutParams(lp);
        b.setPadding(22, 12, 22, 12);
        b.setOnClickListener(v -> onClick.run());
        return b;
    }

    private Button makeDriveBtn(String label, Runnable down, Runnable up) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setBackgroundColor(0x661E293B);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(190, 190);
        lp.setMargins(12, 12, 12, 12);
        b.setLayoutParams(lp);
        b.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) {
                v.setBackgroundColor(0xAA2563EB);
                down.run();
            } else if (e.getAction() == MotionEvent.ACTION_UP || e.getAction() == MotionEvent.ACTION_CANCEL) {
                v.setBackgroundColor(0x661E293B);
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
            if (useRtspMode) {
                RtspMjpegClient rc = rtspClient;
                if (rc != null && rc.isActive()) {
                    rc.sendDrivePacket(steering, throttle, flags);
                }
            } else {
                StreamClient client = StreamClient.getInstance();
                if (client.isActive()) {
                    byte[] packet = new byte[]{
                            (byte) 0x33,
                            (byte) steering,
                            (byte) throttle,
                            (byte) flags,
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
    protected void onDestroy() {
        super.onDestroy();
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
}
