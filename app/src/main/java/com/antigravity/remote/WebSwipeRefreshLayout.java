package com.antigravity.remote;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.webkit.WebView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

/**
 * SwipeRefreshLayout aware of nested scrollable DOM containers inside a SPA WebView.
 * Prevents pull-to-refresh from hijacking downward drags when the touched conversation
 * or panel can still scroll upward.
 */
public class WebSwipeRefreshLayout extends SwipeRefreshLayout {

    private WebView webView;
    private final int touchSlop;
    private float downX;
    private float downY;
    private boolean horizontalDrag = false;
    private boolean isProcessingActionDown = false;

    private volatile boolean scrollHookInstalled = false;
    private volatile boolean jsRespondedForGesture = false;
    private volatile boolean domCanScrollUp = false;

    public WebSwipeRefreshLayout(@NonNull Context context) {
        this(context, null);
    }

    public WebSwipeRefreshLayout(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
    }

    public void attachWebView(@Nullable WebView webView) {
        this.webView = webView;
    }

    public void setScrollHookInstalled(boolean installed) {
        this.scrollHookInstalled = installed;
    }

    public void reportTouchStart(boolean canScrollUp) {
        this.domCanScrollUp = canScrollUp;
        this.jsRespondedForGesture = true;
    }

    public void onDomScrolled() {
        this.domCanScrollUp = true;
        this.jsRespondedForGesture = true;
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (ev.getPointerCount() > 0 && ev.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE) {
            return false;
        }
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = ev.getX();
                downY = ev.getY();
                horizontalDrag = false;
                jsRespondedForGesture = false;
                domCanScrollUp = false;
                isProcessingActionDown = true;
                try {
                    return super.onInterceptTouchEvent(ev);
                } finally {
                    isProcessingActionDown = false;
                }

            case MotionEvent.ACTION_MOVE:
                float dx = Math.abs(ev.getX() - downX);
                float dy = ev.getY() - downY;
                if (horizontalDrag) {
                    return false;
                }
                if (dx > touchSlop && dx > Math.abs(dy)) {
                    horizontalDrag = true;
                    return false;
                }
                if (dy <= 0) {
                    return false;
                }
                return super.onInterceptTouchEvent(ev);

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                horizontalDrag = false;
                return super.onInterceptTouchEvent(ev);

            default:
                return super.onInterceptTouchEvent(ev);
        }
    }

    @Override
    public boolean canChildScrollUp() {
        if (isProcessingActionDown) {
            return false;
        }
        if (webView == null) {
            return super.canChildScrollUp();
        }
        if (webView.canScrollVertically(-1) || webView.getScrollY() > 0) {
            return true;
        }
        if (scrollHookInstalled) {
            return !jsRespondedForGesture || domCanScrollUp;
        }
        return getHeight() > 0 && downY > getHeight() * 0.35f;
    }
}
