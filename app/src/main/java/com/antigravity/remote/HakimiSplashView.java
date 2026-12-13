package com.antigravity.remote;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Custom animated startup view featuring the levitating Gemini Hakimi avatar,
 * dual counter-rotating anti-gravity orbital rings, expanding connection ripples,
 * breathing aurora halo, ambient starfield, and twinkling Gemini 4-point sparkles.
 */
public class HakimiSplashView extends View {

    private static final float TWO_PI = (float) (Math.PI * 2.0);

    private static final int[] AURORA_COLORS = new int[]{
            0xFF38BDF8,
            0xFF4C8DF6,
            0xFF8B5CF6,
            0xFFF472B6,
            0xFF38BDF8
    };

    private static final int[] SPARKLE_COLORS = new int[]{
            0xFF7DD3FC,
            0xFF60A5FA,
            0xFFA78BFA,
            0xFF34D399,
            0xFFF472B6,
            0xFF38BDF8
    };

    private final Bitmap avatarBitmap;
    private BitmapShader avatarShader;
    private SweepGradient rimGradient;
    private RadialGradient haloGradient;

    private final Matrix shaderMatrix = new Matrix();
    private final Matrix rimMatrix = new Matrix();

    private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ripplePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint outerOrbitPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint innerOrbitPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cometPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint satelliteGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint satelliteCorePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint avatarPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sparklePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint starDotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF outerOrbitRect = new RectF();
    private final RectF innerOrbitRect = new RectF();
    private final Path starPath = new Path();

    private final float density;
    private float cx;
    private float cy;
    private float avatarRadius;

    private ValueAnimator animator;
    private float phase = 0f;

    public HakimiSplashView(@NonNull Context context) {
        this(context, null);
    }

    public HakimiSplashView(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public HakimiSplashView(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        density = getResources().getDisplayMetrics().density;
        avatarBitmap = BitmapFactory.decodeResource(getResources(), R.drawable.img_hakimi_avatar);

        ripplePaint.setStyle(Paint.Style.STROKE);

        outerOrbitPaint.setStyle(Paint.Style.STROKE);
        outerOrbitPaint.setStrokeWidth(1.5f * density);
        outerOrbitPaint.setColor(0x384C8DF6);

        innerOrbitPaint.setStyle(Paint.Style.STROKE);
        innerOrbitPaint.setStrokeWidth(1.2f * density);
        innerOrbitPaint.setColor(0x408B5CF6);
        innerOrbitPaint.setPathEffect(new DashPathEffect(new float[]{5f * density, 6f * density}, 0f));

        cometPaint.setStyle(Paint.Style.STROKE);
        cometPaint.setStrokeWidth(2.6f * density);
        cometPaint.setStrokeCap(Paint.Cap.ROUND);
        cometPaint.setColor(0xCC38BDF8);

        satelliteGlowPaint.setStyle(Paint.Style.FILL);
        satelliteGlowPaint.setColor(0x5538BDF8);

        satelliteCorePaint.setStyle(Paint.Style.FILL);
        satelliteCorePaint.setColor(Color.WHITE);

        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setStrokeWidth(2.6f * density);

        sparklePaint.setStyle(Paint.Style.FILL);
        starDotPaint.setStyle(Paint.Style.FILL);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        cx = w * 0.5f;
        cy = h * 0.5f;
        float minDim = Math.min(w, h);
        avatarRadius = minDim * 0.235f;

        if (avatarBitmap != null) {
            avatarShader = new BitmapShader(avatarBitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            avatarPaint.setShader(avatarShader);
        }

        rimGradient = new SweepGradient(0f, 0f, AURORA_COLORS, null);
        rimPaint.setShader(rimGradient);

        haloGradient = new RadialGradient(
                0f, 0f,
                Math.max(1f, avatarRadius * 1.95f),
                new int[]{0x524C8DF6, 0x268B5CF6, 0x000A0E17},
                new float[]{0f, 0.55f, 1f},
                Shader.TileMode.CLAMP
        );
        haloPaint.setShader(haloGradient);
    }

    public void startAnimation() {
        if (animator != null && animator.isRunning()) {
            return;
        }
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(4800L);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setRepeatMode(ValueAnimator.RESTART);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(anim -> {
            phase = (float) anim.getAnimatedValue();
            invalidate();
        });
        animator.start();
    }

    public void stopAnimation() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAnimation();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        if (avatarRadius <= 0f) {
            return;
        }

        float bobY = (float) Math.sin(phase * TWO_PI * 2.0) * (10f * density);
        float tiltDeg = (float) Math.sin(phase * TWO_PI) * 4.2f;
        float breathScale = 1.0f + 0.025f * (float) Math.sin(phase * TWO_PI * 2.0);
        float centerY = cy + bobY;

        drawAmbientStarfield(canvas);
        drawConnectionRipples(canvas, centerY);
        drawBreathingHalo(canvas, centerY);
        drawOrbitRings(canvas, centerY);
        drawAvatarWithRim(canvas, centerY, tiltDeg, breathScale);
        drawGeminiSparkles(canvas, centerY);
    }

    private void drawAmbientStarfield(Canvas canvas) {
        for (int i = 0; i < 12; i++) {
            double angle = i * 2.399963 + phase * 0.45;
            float dist = avatarRadius * (1.38f + (i % 4) * 0.19f);
            float sx = cx + (float) Math.cos(angle) * dist;
            float sy = cy + (float) Math.sin(angle) * dist;
            float pulse = 0.5f + 0.5f * (float) Math.sin(phase * TWO_PI * 3.0 + i * 1.1);
            int alpha = (int) ((0.18f + 0.52f * pulse) * 255f);
            starDotPaint.setColor((alpha << 24) | 0x7DD3FC);
            float r = (1.1f + (i % 3) * 0.45f) * density * (0.75f + 0.35f * pulse);
            canvas.drawCircle(sx, sy, r, starDotPaint);
        }
    }

    private void drawConnectionRipples(Canvas canvas, float centerY) {
        for (int i = 0; i < 2; i++) {
            float p = (phase + i * 0.5f) % 1.0f;
            float eased = 1.0f - (float) Math.pow(1.0f - p, 2.2);
            float r = avatarRadius * (1.02f + eased * 1.22f);
            float fade = (1.0f - eased);
            int alpha = (int) (fade * fade * 135f);
            if (alpha > 1) {
                ripplePaint.setStrokeWidth((2.2f - 1.2f * eased) * density);
                int rgb = (i == 0) ? 0x38BDF8 : 0x8B5CF6;
                ripplePaint.setColor((alpha << 24) | rgb);
                canvas.drawCircle(cx, centerY, r, ripplePaint);
            }
        }
    }

    private void drawBreathingHalo(Canvas canvas, float centerY) {
        float haloScale = 0.94f + 0.12f * (0.5f + 0.5f * (float) Math.sin(phase * TWO_PI * 2.0));
        canvas.save();
        canvas.translate(cx, centerY);
        canvas.scale(haloScale, haloScale);
        canvas.drawCircle(0f, 0f, avatarRadius * 1.95f, haloPaint);
        canvas.restore();
    }

    private void drawOrbitRings(Canvas canvas, float centerY) {
        // Outer tilted orbital ring with comet + satellite orb
        float outerRx = avatarRadius * 1.58f;
        float outerRy = avatarRadius * 0.56f;
        outerOrbitRect.set(-outerRx, -outerRy, outerRx, outerRy);

        canvas.save();
        canvas.translate(cx, centerY);
        canvas.rotate(-20f);
        canvas.drawOval(outerOrbitRect, outerOrbitPaint);

        float deg1 = phase * 360f;
        canvas.drawArc(outerOrbitRect, deg1 - 48f, 48f, false, cometPaint);

        double rad1 = Math.toRadians(deg1);
        float satX1 = outerRx * (float) Math.cos(rad1);
        float satY1 = outerRy * (float) Math.sin(rad1);
        satelliteGlowPaint.setColor(0x6638BDF8);
        canvas.drawCircle(satX1, satY1, 6.2f * density, satelliteGlowPaint);
        canvas.drawCircle(satX1, satY1, 2.7f * density, satelliteCorePaint);
        canvas.restore();

        // Inner counter-rotating dashed orbit + violet satellite dot
        float innerRx = avatarRadius * 1.36f;
        float innerRy = avatarRadius * 0.44f;
        innerOrbitRect.set(-innerRx, -innerRy, innerRx, innerRy);

        canvas.save();
        canvas.translate(cx, centerY);
        canvas.rotate(18f);
        canvas.drawOval(innerOrbitRect, innerOrbitPaint);

        float deg2 = -phase * 360f + 140f;
        double rad2 = Math.toRadians(deg2);
        float satX2 = innerRx * (float) Math.cos(rad2);
        float satY2 = innerRy * (float) Math.sin(rad2);
        satelliteGlowPaint.setColor(0x66A78BFA);
        canvas.drawCircle(satX2, satY2, 4.8f * density, satelliteGlowPaint);
        canvas.drawCircle(satX2, satY2, 2.0f * density, satelliteCorePaint);
        canvas.restore();
    }

    private void drawAvatarWithRim(Canvas canvas, float centerY, float tiltDeg, float breathScale) {
        canvas.save();
        canvas.translate(cx, centerY);
        canvas.rotate(tiltDeg);
        canvas.scale(breathScale, breathScale);

        if (avatarShader != null && avatarBitmap != null) {
            float scale = (avatarRadius * 2f) / Math.min(avatarBitmap.getWidth(), avatarBitmap.getHeight());
            shaderMatrix.reset();
            shaderMatrix.setScale(scale, scale);
            shaderMatrix.postTranslate(-avatarBitmap.getWidth() * scale * 0.5f, -avatarBitmap.getHeight() * scale * 0.5f);
            avatarShader.setLocalMatrix(shaderMatrix);
            canvas.drawCircle(0f, 0f, avatarRadius, avatarPaint);
        }

        if (rimGradient != null) {
            rimMatrix.reset();
            rimMatrix.setRotate(phase * 360f);
            rimGradient.setLocalMatrix(rimMatrix);
        }
        canvas.drawCircle(0f, 0f, avatarRadius, rimPaint);
        canvas.restore();
    }

    private void drawGeminiSparkles(Canvas canvas, float centerY) {
        final float[] anglesDeg = new float[]{-132f, -45f, 18f, 152f, -92f, 82f};
        final float[] distFactor = new float[]{1.46f, 1.38f, 1.62f, 1.48f, 1.68f, 1.54f};
        final float[] baseSizesDp = new float[]{8.5f, 10.5f, 6.5f, 7.5f, 6.0f, 7.0f};

        for (int i = 0; i < anglesDeg.length; i++) {
            float pulse = 0.5f + 0.5f * (float) Math.sin(phase * TWO_PI * 2.0 + i * 1.05);
            float scale = 0.52f + 0.66f * pulse;
            int alpha = (int) ((0.32f + 0.68f * pulse) * 255f);

            double rad = Math.toRadians(anglesDeg[i]);
            float dist = avatarRadius * distFactor[i];
            float sx = cx + (float) Math.cos(rad) * dist;
            float sy = centerY + (float) Math.sin(rad) * dist - pulse * (3.5f * density);
            float size = baseSizesDp[i] * density * scale;

            sparklePaint.setColor((alpha << 24) | (SPARKLE_COLORS[i] & 0x00FFFFFF));
            buildFourPointStarPath(starPath, sx, sy, size);
            canvas.drawPath(starPath, sparklePaint);
        }
    }

    private static void buildFourPointStarPath(Path out, float x, float y, float r) {
        float inner = r * 0.28f;
        out.reset();
        out.moveTo(x, y - r);
        out.quadTo(x + inner * 0.45f, y - inner * 0.45f, x + r, y);
        out.quadTo(x + inner * 0.45f, y + inner * 0.45f, x, y + r);
        out.quadTo(x - inner * 0.45f, y + inner * 0.45f, x - r, y);
        out.quadTo(x - inner * 0.45f, y - inner * 0.45f, x, y - r);
        out.close();
    }
}
