package com.antigravity.remote;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Custom aurora gradient progress bar with smooth animated progress interpolation
 * and a flowing specular shimmer highlight.
 */
public class AuroraProgressBar extends View {

    private static final int[] GRADIENT_COLORS = new int[]{
            0xFF38BDF8,
            0xFF4C8DF6,
            0xFF8B5CF6,
            0xFF38BDF8
    };

    private static final int[] SHIMMER_COLORS = new int[]{
            0x00FFFFFF,
            0x66FFFFFF,
            0x00FFFFFF
    };

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shimmerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF trackRect = new RectF();
    private final RectF fillRect = new RectF();
    private final Matrix barMatrix = new Matrix();
    private final Matrix shimmerMatrix = new Matrix();

    private LinearGradient barGradient;
    private LinearGradient shimmerGradient;

    private float displayProgress = 0f;
    private int targetProgress = 0;
    private float shimmerPhase = 0f;
    private boolean rounded = false;

    private ValueAnimator progressAnimator;
    private ValueAnimator shimmerAnimator;

    public AuroraProgressBar(@NonNull Context context) {
        this(context, null);
    }

    public AuroraProgressBar(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public AuroraProgressBar(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        trackPaint.setColor(0xFF151E31);
    }

    public void setRounded(boolean rounded) {
        this.rounded = rounded;
        invalidate();
    }

    public void setProgress(int progress) {
        int clamped = Math.max(0, Math.min(100, progress));
        if (clamped == targetProgress && progressAnimator != null && progressAnimator.isRunning()) {
            return;
        }
        targetProgress = clamped;

        if (progressAnimator != null) {
            progressAnimator.cancel();
        }
        if (clamped < displayProgress) {
            displayProgress = clamped;
            invalidate();
        } else {
            progressAnimator = ValueAnimator.ofFloat(displayProgress, clamped);
            progressAnimator.setDuration(180L);
            progressAnimator.setInterpolator(new DecelerateInterpolator());
            progressAnimator.addUpdateListener(anim -> {
                displayProgress = (float) anim.getAnimatedValue();
                invalidate();
            });
            progressAnimator.start();
        }

        if (getVisibility() == VISIBLE && clamped > 0 && clamped < 100) {
            startShimmerIfNeeded();
        } else if (clamped >= 100 || clamped == 0) {
            stopShimmer();
        }
    }

    private void startShimmerIfNeeded() {
        if (shimmerAnimator != null && shimmerAnimator.isRunning()) {
            return;
        }
        shimmerAnimator = ValueAnimator.ofFloat(0f, 1f);
        shimmerAnimator.setDuration(1300L);
        shimmerAnimator.setRepeatCount(ValueAnimator.INFINITE);
        shimmerAnimator.setRepeatMode(ValueAnimator.RESTART);
        shimmerAnimator.setInterpolator(new LinearInterpolator());
        shimmerAnimator.addUpdateListener(anim -> {
            shimmerPhase = (float) anim.getAnimatedValue();
            invalidate();
        });
        shimmerAnimator.start();
    }

    public void stopShimmer() {
        if (shimmerAnimator != null) {
            shimmerAnimator.cancel();
            shimmerAnimator = null;
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0) {
            return;
        }
        barGradient = new LinearGradient(0f, 0f, w, 0f, GRADIENT_COLORS, null, Shader.TileMode.REPEAT);
        barPaint.setShader(barGradient);

        float shimmerWidth = Math.max(40f, w * 0.35f);
        shimmerGradient = new LinearGradient(0f, 0f, shimmerWidth, 0f, SHIMMER_COLORS, null, Shader.TileMode.CLAMP);
        shimmerPaint.setShader(shimmerGradient);
    }

    @Override
    protected void onVisibilityChanged(@NonNull View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility != VISIBLE) {
            stopShimmer();
        } else if (targetProgress > 0 && targetProgress < 100) {
            startShimmerIfNeeded();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        if (progressAnimator != null) {
            progressAnimator.cancel();
            progressAnimator = null;
        }
        stopShimmer();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }

        float radius = rounded ? h * 0.5f : 0f;
        trackRect.set(0f, 0f, w, h);
        canvas.drawRoundRect(trackRect, radius, radius, trackPaint);

        if (displayProgress <= 0f) {
            return;
        }

        float fillWidth = Math.max(h * 0.8f, w * (displayProgress / 100f));
        fillRect.set(0f, 0f, Math.min(w, fillWidth), h);

        if (barGradient != null) {
            barMatrix.setTranslate(shimmerPhase * w, 0f);
            barGradient.setLocalMatrix(barMatrix);
        }
        canvas.drawRoundRect(fillRect, radius, radius, barPaint);

        if (shimmerGradient != null && shimmerAnimator != null && shimmerAnimator.isRunning()) {
            float shimmerW = Math.max(40f, w * 0.35f);
            float tx = -shimmerW + shimmerPhase * (fillRect.width() + shimmerW * 1.4f);
            shimmerMatrix.setTranslate(tx, 0f);
            shimmerGradient.setLocalMatrix(shimmerMatrix);
            canvas.save();
            canvas.clipRect(fillRect);
            canvas.drawRoundRect(fillRect, radius, radius, shimmerPaint);
            canvas.restore();
        }
    }
}
