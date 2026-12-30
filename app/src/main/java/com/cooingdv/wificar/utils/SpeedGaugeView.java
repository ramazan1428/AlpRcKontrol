package com.cooingdv.wificar.utils;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

/**
 * Glowing green speedometer dial for Alp RC kontrol.
 * Displays real-time throttle intensity (0..100%), speed gear limit, and drive direction.
 */
public class SpeedGaugeView extends View {

    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint activeArcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowArcPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint needlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hubPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint valueTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arcRect = new RectF();

    private float targetPct = 0f;    // 0 .. 100
    private float displayPct = 0f;   // smoothly animated
    private int direction = 0;       // 1 = forward, -1 = reverse, 0 = neutral
    private int gearMaxPct = 100;    // 30, 60, 100
    private boolean gyroActive = false;

    public SpeedGaugeView(Context context) {
        super(context);
        initPaints();
    }

    private void initPaints() {
        bgPaint.setStyle(Paint.Style.FILL);
        bgPaint.setColor(0xAA06140E);

        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setColor(0xAA22C55E);
        borderPaint.setStrokeWidth(3f);

        trackPaint.setStyle(Paint.Style.STROKE);
        trackPaint.setStrokeCap(Paint.Cap.ROUND);
        trackPaint.setColor(0x4416A34A);

        glowArcPaint.setStyle(Paint.Style.STROKE);
        glowArcPaint.setStrokeCap(Paint.Cap.ROUND);
        glowArcPaint.setColor(0x444ADE80);

        activeArcPaint.setStyle(Paint.Style.STROKE);
        activeArcPaint.setStrokeCap(Paint.Cap.ROUND);
        activeArcPaint.setColor(0xFF22C55E);

        tickPaint.setStyle(Paint.Style.STROKE);
        tickPaint.setColor(0xCC4ADE80);

        needlePaint.setStyle(Paint.Style.STROKE);
        needlePaint.setStrokeCap(Paint.Cap.ROUND);
        needlePaint.setColor(0xFF86EFAC);

        hubPaint.setStyle(Paint.Style.FILL);
        hubPaint.setColor(0xFF22C55E);

        valueTextPaint.setColor(0xFF4ADE80);
        valueTextPaint.setTextAlign(Paint.Align.CENTER);
        valueTextPaint.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));

        subTextPaint.setColor(0xFF86EFAC);
        subTextPaint.setTextAlign(Paint.Align.CENTER);
        subTextPaint.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
    }

    public void updateState(int throttleByte, int gearMaxPct, boolean gyroActive) {
        this.gearMaxPct = gearMaxPct;
        this.gyroActive = gyroActive;
        int diff = throttleByte - 128;
        if (Math.abs(diff) <= 3) {
            this.direction = 0;
            this.targetPct = 0f;
        } else {
            this.direction = diff > 0 ? 1 : -1;
            this.targetPct = Math.min(100f, (Math.abs(diff) / 127f) * 100f);
        }
        postInvalidateOnAnimation();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);

        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        // Smooth needle animation
        float delta = targetPct - displayPct;
        if (Math.abs(delta) > 0.4f) {
            displayPct += delta * 0.28f;
            postInvalidateOnAnimation();
        } else {
            displayPct = targetPct;
        }

        float cx = w * 0.5f;
        float cy = h * 0.54f;
        float radius = Math.min(w, h) * 0.44f;

        // Dial background circle
        canvas.drawCircle(cx, cy, radius * 1.04f, bgPaint);
        canvas.drawCircle(cx, cy, radius * 1.04f, borderPaint);

        float stroke = Math.max(6f, radius * 0.13f);
        trackPaint.setStrokeWidth(stroke);
        activeArcPaint.setStrokeWidth(stroke);
        glowArcPaint.setStrokeWidth(stroke * 1.8f);

        float arcR = radius * 0.80f;
        arcRect.set(cx - arcR, cy - arcR, cx + arcR, cy + arcR);

        float startAngle = 150f;
        float totalSweep = 240f;

        // Background track arc
        canvas.drawArc(arcRect, startAngle, totalSweep, false, trackPaint);

        // Active glowing green arc
        float activeSweep = (displayPct / 100f) * totalSweep;
        if (activeSweep > 0.5f) {
            activeArcPaint.setColor(direction < 0 ? 0xFF84CC16 : 0xFF22C55E);
            canvas.drawArc(arcRect, startAngle, activeSweep, false, glowArcPaint);
            canvas.drawArc(arcRect, startAngle, activeSweep, false, activeArcPaint);
        }

        // Tick marks (0..100 in 10 steps)
        for (int i = 0; i <= 10; i++) {
            double deg = startAngle + (totalSweep * i / 10.0);
            double rad = Math.toRadians(deg);
            boolean major = (i % 2 == 0);
            float inner = arcR - (major ? stroke * 1.15f : stroke * 0.85f);
            float outer = arcR - stroke * 0.45f;
            tickPaint.setStrokeWidth(major ? 3f : 1.6f);
            tickPaint.setColor((i * 10 <= gearMaxPct) ? 0xEE4ADE80 : 0x554ADE80);
            canvas.drawLine(
                    cx + (float) Math.cos(rad) * inner,
                    cy + (float) Math.sin(rad) * inner,
                    cx + (float) Math.cos(rad) * outer,
                    cy + (float) Math.sin(rad) * outer,
                    tickPaint
            );
        }

        // Needle
        double needleDeg = startAngle + (displayPct / 100.0) * totalSweep;
        double needleRad = Math.toRadians(needleDeg);
        needlePaint.setStrokeWidth(Math.max(3f, radius * 0.045f));
        float needleLen = arcR * 0.72f;
        canvas.drawLine(
                cx, cy,
                cx + (float) Math.cos(needleRad) * needleLen,
                cy + (float) Math.sin(needleRad) * needleLen,
                needlePaint
        );
        canvas.drawCircle(cx, cy, Math.max(5f, radius * 0.08f), hubPaint);

        // Digital percentage text
        valueTextPaint.setTextSize(radius * 0.36f);
        String pctText = Math.round(displayPct) + "%";
        canvas.drawText(pctText, cx, cy + radius * 0.48f, valueTextPaint);

        // Direction & mode label
        subTextPaint.setTextSize(radius * 0.19f);
        String dirLabel;
        if (direction > 0) dirLabel = "▲ İLERİ";
        else if (direction < 0) dirLabel = "▼ GERİ";
        else dirLabel = gyroActive ? "JİRO HAZIR" : "MAX %" + gearMaxPct;
        subTextPaint.setColor(direction == 0 ? 0xCC86EFAC : Color.parseColor("#4ADE80"));
        canvas.drawText(dirLabel, cx, cy + radius * 0.74f, subTextPaint);
    }
}
