package com.antigravity.remote;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.PathInterpolator;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.JavascriptInterface;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.os.LocaleListCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Main fullscreen immersive WebView activity wrapping https://antigravity.google.com/remote
 * with Hakimi startup connecting animation, draggable Hakimi control orb,
 * glassmorphic bottom control sheet, SPA-aware pull-to-refresh, Chrome Custom Tabs fallback,
 * and file upload/download support.
 */
public class MainActivity extends AppCompatActivity {

    private static final String HOME_URL = "https://antigravity.google.com/remote";
    private static final String PREFS_NAME = "antigravity_prefs";
    private static final String KEY_PULL_TO_REFRESH = "pull_to_refresh_enabled";
    private static final String KEY_ORB_Y = "hakimi_orb_y";
    private static final String KEY_ORB_Y_RATIO = "hakimi_orb_y_ratio";
    private static final String KEY_WEB_SCALE = "web_display_scale";
    private static final String KEY_APP_LANGUAGE = "app_language";
    private static final String KEY_WEB_TRANSLATE = "web_translate_enabled";
    private static final String KEY_PENDING_TOAST = "pending_toast_msg";

    private static final String LANG_SYSTEM = "system";
    private static final String LANG_ZH = "zh-CN";
    private static final String LANG_EN = "en";

    private static final long SPLASH_MIN_DURATION_MS = 1050L;
    private static final long SPLASH_MAX_TIMEOUT_MS = 9500L;

    private static final Set<String> IN_APP_HOSTS = new HashSet<>(Arrays.asList(
            "antigravity.google.com",
            "accounts.google.com",
            "accounts.youtube.com",
            "myaccount.google.com",
            "consent.google.com",
            "gds.google.com",
            "workspace.google.com",
            "apis.google.com",
            "g.co",
            "ssl.gstatic.com"
    ));

    private FrameLayout rootContainer;
    private WebSwipeRefreshLayout swipeRefreshLayout;
    private WebView webView;
    private AuroraProgressBar topProgressBar;
    private FrameLayout btnHakimiOrb;
    private LinearLayout authBanner;
    private LinearLayout hakimiToast;
    private TextView hakimiToastText;

    private View sheetScrim;
    private LinearLayout controlSheet;
    private LinearLayout proxyConfigSheet;
    private LinearLayout proxyNodesSheet;
    private View handleControlSheet;
    private View handleConfigSheet;
    private View handleNodesSheet;
    private ScrollView controlSheetScroll;
    private ScrollView configSheetScroll;
    private ScrollView nodesSheetScroll;
    private TextView sheetStatusText;
    private TextView proxyStatusText;
    private TextView badgeProxyToggle;
    private TextView badgePullRefresh;
    private TextView badgeWebTranslate;
    private TextView btnLangSystem;
    private TextView btnLangZh;
    private TextView btnLangEn;
    private TextView btnScale80;
    private TextView btnScale90;
    private TextView btnScale100;
    private TextView btnScale110;

    private EditText inputSubUrl;
    private TextView btnFetchSub;
    private EditText inputRawYaml;
    private TextView badgeProxyAutostart;
    private TextView proxyConfigLog;

    private LinearLayout proxyGroupsContainer;
    private LinearLayout proxyNodesContainer;
    private TextView btnTestDelayText;

    private LinearLayout splashOverlay;
    private LinearLayout splashContent;
    private LinearLayout splashTextGroup;
    private TextView splashTitle;
    private HakimiSplashView hakimiSplashView;
    private TextView splashStatusText;
    private AuroraProgressBar splashProgress;

    private LinearLayout errorView;
    private TextView errorDetail;

    private BlobDownloadBridge blobBridge;
    private WebTranslateBridge webTranslateBridge;
    private MihomoManager mihomoManager;
    private SharedPreferences prefs;

    private ValueCallback<Uri[]> filePathCallback;
    private ActivityResultLauncher<Intent> fileChooserLauncher;
    private ActivityResultLauncher<Intent> yamlFilePickerLauncher;
    private ActivityResultLauncher<String> storagePermissionLauncher;

    private PendingDownload pendingDownload;
    private boolean authBannerDismissed = false;
    private boolean isSideDrawerMode = false;
    @Nullable
    private View activeSheet = null;
    private long lastBackPressTime = 0L;
    @Nullable
    private String lastProxySummary = null;
    private List<MihomoManager.ProxyGroupInfo> currentProxyGroups = new ArrayList<>();
    private String selectedGroupName = null;
    private boolean isTestingDelay = false;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private long splashShownAtMs = 0L;
    private boolean splashDismissed = false;
    private boolean splashDismissScheduled = false;
    private boolean pageCommitVisible = false;
    private int splashPhaseIndex = 1;
    private int splashDotStep = 0;
    private int latestProgress = 0;

    private final Runnable splashDotsRunnable = new Runnable() {
        @Override
        public void run() {
            if (splashDismissed || splashOverlay.getVisibility() != View.VISIBLE) {
                return;
            }
            splashDotStep = (splashDotStep + 1) % 4;
            updateSplashStatusText();
            uiHandler.postDelayed(this, 380L);
        }
    };

    private final Runnable splashTimeoutRunnable = this::dismissSplashAnimated;
    private final Runnable hideToastRunnable = this::hideGlassToast;

    private static final class PendingDownload {
        final String url;
        final String userAgent;
        final String contentDisposition;
        final String mimeType;

        PendingDownload(String url, String userAgent, String contentDisposition, String mimeType) {
            this.url = url;
            this.userAgent = userAgent;
            this.contentDisposition = contentDisposition;
            this.mimeType = mimeType;
        }
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        applySavedAppLocaleIfNeeded();
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        blobBridge = new BlobDownloadBridge(this);
        mihomoManager = AntigravityApp.getMihomoManager(this);

        bindViews();
        setupSystemBarsAndInsets();
        applyResponsiveLayout(getResources().getConfiguration());
        registerActivityLaunchers();
        setupSwipeRefresh();
        setupWebView();
        setupHakimiOrb();
        setupControlSheet();
        setupProxyConfigSheet();
        setupProxyNodesSheet();
        setupErrorAndBannerActions();
        setupBackNavigation();

        String pendingToast = prefs.getString(KEY_PENDING_TOAST, null);
        if (!TextUtils.isEmpty(pendingToast)) {
            prefs.edit().remove(KEY_PENDING_TOAST).apply();
            uiHandler.postDelayed(() -> showGlassToast(pendingToast), 260L);
        }

        if (savedInstanceState != null) {
            dismissSplashImmediately();
            webView.restoreState(savedInstanceState);
            uiHandler.post(() -> installOrUpdateWebTranslator(webView, webView.getUrl()));
            mihomoManager.verifyHealthAndRecover(new MihomoManager.StartCallback() {
                @Override
                public void onSuccess(int mixedPort, @Nullable String activeSummary) {
                    lastProxySummary = activeSummary;
                    updateProxyCardUi();
                }

                @Override
                public void onError(@NonNull String message) {
                    updateProxyCardUi();
                }
            });
        } else {
            startSplashAnimation();
            if (mihomoManager.hasUserConfig() && mihomoManager.isAutoStartEnabled() && mihomoManager.isProxyEnabled()) {
                splashPhaseIndex = 0;
                updateSplashStatusText();
                mihomoManager.startAsync(new MihomoManager.StartCallback() {
                    @Override
                    public void onSuccess(int mixedPort, @Nullable String activeSummary) {
                        lastProxySummary = activeSummary;
                        updateProxyCardUi();
                        if (!splashDismissed) {
                            splashPhaseIndex = 1;
                            updateSplashStatusText();
                        }
                        if (webView != null) {
                            webView.loadUrl(HOME_URL, getLanguageHeaders());
                        }
                    }

                    @Override
                    public void onError(@NonNull String message) {
                        updateProxyCardUi();
                        showGlassToast(getString(R.string.proxy_start_failed, message));
                        if (webView != null) {
                            webView.loadUrl(HOME_URL, getLanguageHeaders());
                        }
                    }
                });
            } else {
                webView.loadUrl(HOME_URL, getLanguageHeaders());
            }
        }
    }

    private void bindViews() {
        rootContainer = findViewById(R.id.root_container);
        swipeRefreshLayout = findViewById(R.id.swipe_refresh);
        webView = findViewById(R.id.webview);
        topProgressBar = findViewById(R.id.top_progress_bar);
        btnHakimiOrb = findViewById(R.id.btn_hakimi_orb);
        authBanner = findViewById(R.id.auth_banner);
        hakimiToast = findViewById(R.id.hakimi_toast);
        hakimiToastText = findViewById(R.id.hakimi_toast_text);

        sheetScrim = findViewById(R.id.sheet_scrim);
        controlSheet = findViewById(R.id.control_sheet);
        proxyConfigSheet = findViewById(R.id.proxy_config_sheet);
        proxyNodesSheet = findViewById(R.id.proxy_nodes_sheet);
        handleControlSheet = findViewById(R.id.handle_control_sheet);
        handleConfigSheet = findViewById(R.id.handle_config_sheet);
        handleNodesSheet = findViewById(R.id.handle_nodes_sheet);
        controlSheetScroll = findViewById(R.id.control_sheet_scroll);
        configSheetScroll = findViewById(R.id.config_sheet_scroll);
        nodesSheetScroll = findViewById(R.id.nodes_sheet_scroll);
        sheetStatusText = findViewById(R.id.sheet_status_text);
        proxyStatusText = findViewById(R.id.proxy_status_text);
        badgeProxyToggle = findViewById(R.id.badge_proxy_toggle);
        badgePullRefresh = findViewById(R.id.badge_pull_refresh);
        badgeWebTranslate = findViewById(R.id.badge_web_translate);
        btnLangSystem = findViewById(R.id.btn_lang_system);
        btnLangZh = findViewById(R.id.btn_lang_zh);
        btnLangEn = findViewById(R.id.btn_lang_en);
        btnScale80 = findViewById(R.id.btn_scale_80);
        btnScale90 = findViewById(R.id.btn_scale_90);
        btnScale100 = findViewById(R.id.btn_scale_100);
        btnScale110 = findViewById(R.id.btn_scale_110);

        inputSubUrl = findViewById(R.id.input_sub_url);
        btnFetchSub = findViewById(R.id.btn_fetch_sub);
        inputRawYaml = findViewById(R.id.input_raw_yaml);
        badgeProxyAutostart = findViewById(R.id.badge_proxy_autostart);
        proxyConfigLog = findViewById(R.id.proxy_config_log);

        proxyGroupsContainer = findViewById(R.id.proxy_groups_container);
        proxyNodesContainer = findViewById(R.id.proxy_nodes_container);
        btnTestDelayText = findViewById(R.id.btn_test_delay_text);

        splashOverlay = findViewById(R.id.splash_overlay);
        splashContent = findViewById(R.id.splash_content);
        splashTextGroup = findViewById(R.id.splash_text_group);
        splashTitle = findViewById(R.id.splash_title);
        hakimiSplashView = findViewById(R.id.hakimi_splash_view);
        splashStatusText = findViewById(R.id.splash_status_text);
        splashProgress = findViewById(R.id.splash_progress);

        errorView = findViewById(R.id.error_view);
        errorDetail = findViewById(R.id.error_detail);
    }

    private void setupSystemBarsAndInsets() {
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(lp);
        }
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(getWindow(), rootContainer);
        if (controller != null) {
            controller.setAppearanceLightStatusBars(false);
            controller.setAppearanceLightNavigationBars(false);
        }

        ViewCompat.setOnApplyWindowInsetsListener(rootContainer, (view, windowInsets) -> {
            Insets insets = windowInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars()
                            | WindowInsetsCompat.Type.displayCutout()
                            | WindowInsetsCompat.Type.ime()
            );
            view.setPadding(insets.left, insets.top, insets.right, insets.bottom);
            return WindowInsetsCompat.CONSUMED;
        });
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applyResponsiveLayout(newConfig);
        rootContainer.post(this::clampOrbToBounds);
    }

    private void applyResponsiveLayout(@NonNull Configuration config) {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int screenWidthPx = dm.widthPixels;
        int screenHeightPx = dm.heightPixels;
        int widthDp = config.screenWidthDp > 0 ? config.screenWidthDp : Math.round(screenWidthPx / dm.density);
        int heightDp = config.screenHeightDp > 0 ? config.screenHeightDp : Math.round(screenHeightPx / dm.density);

        boolean isLandscape = widthDp > heightDp;
        isSideDrawerMode = isLandscape && widthDp >= 640;

        int drawerWidth = Math.min(dpToPx(420), Math.round(screenWidthPx * 0.45f));
        int compactLandscapeWidth = Math.min(dpToPx(480), screenWidthPx);

        configureSheetLayout(controlSheet, handleControlSheet, controlSheetScroll, false, drawerWidth, compactLandscapeWidth, isLandscape);
        configureSheetLayout(proxyConfigSheet, handleConfigSheet, configSheetScroll, false, drawerWidth, compactLandscapeWidth, isLandscape);
        configureSheetLayout(proxyNodesSheet, handleNodesSheet, nodesSheetScroll, true, drawerWidth, compactLandscapeWidth, isLandscape);

        if (activeSheet != null) {
            activeSheet.animate().cancel();
            activeSheet.setTranslationX(0f);
            activeSheet.setTranslationY(0f);
            activeSheet.setAlpha(1f);
        }

        configureSplashLayout(isLandscape, isSideDrawerMode);
    }

    private void configureSheetLayout(@NonNull LinearLayout sheet,
                                      @NonNull View handle,
                                      @NonNull ScrollView scrollView,
                                      boolean isNodesSheet,
                                      int drawerWidth,
                                      int compactLandscapeWidth,
                                      boolean isLandscape) {
        FrameLayout.LayoutParams sheetLp = (FrameLayout.LayoutParams) sheet.getLayoutParams();
        LinearLayout.LayoutParams scrollLp = (LinearLayout.LayoutParams) scrollView.getLayoutParams();

        if (isSideDrawerMode) {
            sheetLp.width = drawerWidth;
            sheetLp.height = ViewGroup.LayoutParams.MATCH_PARENT;
            sheetLp.gravity = Gravity.END | Gravity.TOP;
            sheet.setBackgroundResource(R.drawable.bg_drawer_container);
            sheet.setPadding(dpToPx(20), dpToPx(20), dpToPx(20), dpToPx(24));
            handle.setVisibility(View.GONE);
            scrollLp.height = 0;
            scrollLp.weight = 1f;
        } else {
            sheetLp.width = isLandscape ? compactLandscapeWidth : ViewGroup.LayoutParams.MATCH_PARENT;
            sheetLp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            sheetLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            sheet.setBackgroundResource(R.drawable.bg_sheet_container);
            sheet.setPadding(dpToPx(20), dpToPx(12), dpToPx(20), dpToPx(22));
            handle.setVisibility(View.VISIBLE);
            scrollLp.height = isNodesSheet
                    ? dpToPx(isLandscape ? 200 : 340)
                    : ViewGroup.LayoutParams.WRAP_CONTENT;
            scrollLp.weight = 0f;
        }

        sheet.setLayoutParams(sheetLp);
        scrollView.setLayoutParams(scrollLp);
    }

    private void configureSplashLayout(boolean isLandscape, boolean isTabletWide) {
        LinearLayout.LayoutParams animLp = (LinearLayout.LayoutParams) hakimiSplashView.getLayoutParams();
        LinearLayout.LayoutParams textLp = (LinearLayout.LayoutParams) splashTextGroup.getLayoutParams();
        LinearLayout.LayoutParams progLp = (LinearLayout.LayoutParams) splashProgress.getLayoutParams();

        if (isLandscape) {
            splashContent.setOrientation(LinearLayout.HORIZONTAL);
            int animSize = dpToPx(isTabletWide ? 256 : 168);
            animLp.width = animSize;
            animLp.height = animSize;

            splashTextGroup.setGravity(Gravity.START);
            textLp.topMargin = 0;
            textLp.setMarginStart(dpToPx(isTabletWide ? 32 : 20));
            splashTitle.setTextSize(isTabletWide ? 26f : 20f);
            progLp.width = dpToPx(isTabletWide ? 240 : 180);
        } else {
            splashContent.setOrientation(LinearLayout.VERTICAL);
            int animSize = dpToPx(268);
            animLp.width = animSize;
            animLp.height = animSize;

            splashTextGroup.setGravity(Gravity.CENTER_HORIZONTAL);
            textLp.topMargin = dpToPx(4);
            textLp.setMarginStart(0);
            splashTitle.setTextSize(22f);
            progLp.width = dpToPx(184);
        }

        hakimiSplashView.setLayoutParams(animLp);
        splashTextGroup.setLayoutParams(textLp);
        splashProgress.setLayoutParams(progLp);
    }

    private void startSplashAnimation() {
        splashShownAtMs = System.currentTimeMillis();
        splashDismissed = false;
        splashDismissScheduled = false;
        pageCommitVisible = false;
        splashPhaseIndex = 1;
        splashDotStep = 0;

        splashOverlay.setVisibility(View.VISIBLE);
        splashOverlay.setAlpha(1f);
        splashOverlay.setScaleX(1f);
        splashOverlay.setScaleY(1f);
        splashOverlay.setTranslationY(0f);

        splashProgress.setRounded(true);
        splashProgress.setProgress(12);
        updateSplashStatusText();
        hakimiSplashView.startAnimation();

        uiHandler.postDelayed(splashDotsRunnable, 380L);
        uiHandler.postDelayed(splashTimeoutRunnable, SPLASH_MAX_TIMEOUT_MS);
    }

    private void updateSplashStatusText() {
        int resId;
        if (splashPhaseIndex == 0) {
            resId = R.string.splash_phase_proxy;
        } else if (splashPhaseIndex >= 3) {
            resId = R.string.splash_phase_3;
        } else if (splashPhaseIndex == 2) {
            resId = R.string.splash_phase_2;
        } else {
            resId = R.string.splash_phase_1;
        }
        StringBuilder sb = new StringBuilder(getString(resId));
        for (int i = 0; i < splashDotStep; i++) {
            sb.append('.');
        }
        splashStatusText.setText(sb.toString());
    }

    private void scheduleDismissSplash() {
        if (splashDismissed || splashDismissScheduled) {
            return;
        }
        splashDismissScheduled = true;
        long elapsed = System.currentTimeMillis() - splashShownAtMs;
        long delay = Math.max(0L, SPLASH_MIN_DURATION_MS - elapsed);
        uiHandler.postDelayed(this::dismissSplashAnimated, delay);
    }

    private void dismissSplashAnimated() {
        if (splashDismissed) {
            return;
        }
        splashDismissed = true;
        uiHandler.removeCallbacks(splashDotsRunnable);
        uiHandler.removeCallbacks(splashTimeoutRunnable);

        if (splashOverlay.getVisibility() != View.VISIBLE) {
            hakimiSplashView.stopAnimation();
            splashProgress.stopShimmer();
            return;
        }

        splashProgress.setProgress(100);
        splashOverlay.animate()
                .alpha(0f)
                .scaleX(1.06f)
                .scaleY(1.06f)
                .translationY(-dpToPx(16))
                .setDuration(360L)
                .setInterpolator(new PathInterpolator(0.22f, 1f, 0.36f, 1f))
                .withEndAction(() -> {
                    hakimiSplashView.stopAnimation();
                    splashProgress.stopShimmer();
                    splashOverlay.setVisibility(View.GONE);
                })
                .start();
    }

    private void dismissSplashImmediately() {
        splashDismissed = true;
        uiHandler.removeCallbacks(splashDotsRunnable);
        uiHandler.removeCallbacks(splashTimeoutRunnable);
        hakimiSplashView.stopAnimation();
        splashProgress.stopShimmer();
        splashOverlay.setVisibility(View.GONE);
    }

    private void registerActivityLaunchers() {
        fileChooserLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (filePathCallback == null) {
                        return;
                    }
                    Uri[] results = parseFileChooserResult(result.getResultCode(), result.getData());
                    filePathCallback.onReceiveValue(results);
                    filePathCallback = null;
                }
        );

        storagePermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(),
                granted -> {
                    if (granted && pendingDownload != null) {
                        enqueueSystemDownload(
                                pendingDownload.url,
                                pendingDownload.userAgent,
                                pendingDownload.contentDisposition,
                                pendingDownload.mimeType
                        );
                    } else if (!granted) {
                        showGlassToast(getString(R.string.storage_permission_required));
                    }
                    pendingDownload = null;
                }
        );

        yamlFilePickerLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    if (result.getResultCode() != Activity.RESULT_OK || result.getData() == null) {
                        return;
                    }
                    Uri uri = result.getData().getData();
                    if (uri != null) {
                        importYamlFromUri(uri);
                    }
                }
        );
    }

    @Nullable
    private Uri[] parseFileChooserResult(int resultCode, @Nullable Intent data) {
        if (resultCode != Activity.RESULT_OK || data == null) {
            return null;
        }
        ClipData clipData = data.getClipData();
        if (clipData != null && clipData.getItemCount() > 0) {
            List<Uri> uris = new ArrayList<>();
            for (int i = 0; i < clipData.getItemCount(); i++) {
                Uri uri = clipData.getItemAt(i).getUri();
                if (uri != null) {
                    uris.add(uri);
                }
            }
            return uris.isEmpty() ? null : uris.toArray(new Uri[0]);
        }
        Uri singleUri = data.getData();
        return singleUri != null ? new Uri[]{singleUri} : null;
    }

    private void setupSwipeRefresh() {
        swipeRefreshLayout.setProgressBackgroundColorSchemeColor(Color.parseColor("#121826"));
        swipeRefreshLayout.setColorSchemeColors(
                Color.parseColor("#38BDF8"),
                Color.parseColor("#4C8DF6"),
                Color.parseColor("#8B5CF6"),
                Color.parseColor("#34D399")
        );
        swipeRefreshLayout.setDistanceToTriggerSync(dpToPx(110));
        swipeRefreshLayout.setEnabled(prefs.getBoolean(KEY_PULL_TO_REFRESH, true));
        swipeRefreshLayout.attachWebView(webView);
        swipeRefreshLayout.setOnRefreshListener(() -> webView.reload());
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void setupWebView() {
        webView.setBackgroundColor(Color.parseColor("#0A0E17"));

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(true);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setJavaScriptCanOpenWindowsAutomatically(true);
        settings.setSupportMultipleWindows(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        settings.setTextZoom(prefs.getInt(KEY_WEB_SCALE, 100));

        CookieManager cookieManager = CookieManager.getInstance();
        cookieManager.setAcceptCookie(true);
        cookieManager.setAcceptThirdPartyCookies(webView, true);

        webTranslateBridge = new WebTranslateBridge(this, webView, mihomoManager::getActiveProxyPort);
        webView.addJavascriptInterface(blobBridge, "AndroidBlobBridge");
        webView.addJavascriptInterface(new ScrollBridge(), "AndroidScrollBridge");
        webView.addJavascriptInterface(webTranslateBridge, "AndroidTranslateBridge");
        webView.setWebViewClient(new AntigravityWebViewClient());
        webView.setWebChromeClient(new AntigravityWebChromeClient());
        webView.setDownloadListener(new AntigravityDownloadListener());
    }

    @SuppressLint("ClickableViewAccessibility")
    private void setupHakimiOrb() {
        final int touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();

        rootContainer.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if ((bottom - top) != (oldBottom - oldTop) || (right - left) != (oldRight - oldLeft)) {
                clampOrbToBounds();
            }
        });
        rootContainer.post(this::clampOrbToBounds);

        btnHakimiOrb.setOnClickListener(v -> openControlSheet());
        btnHakimiOrb.setOnTouchListener(new View.OnTouchListener() {
            private float downRawY;
            private float startTranslationY;
            private boolean isDragging;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawY = event.getRawY();
                        startTranslationY = v.getTranslationY();
                        isDragging = false;
                        v.animate().scaleX(0.92f).scaleY(0.92f).alpha(1f).setDuration(110L).start();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dy = event.getRawY() - downRawY;
                        if (!isDragging && Math.abs(dy) > touchSlop) {
                            isDragging = true;
                        }
                        if (isDragging) {
                            int maxTranslation = Math.max(0, rootContainer.getHeight() - v.getHeight() - dpToPx(28));
                            float nextY = Math.max(0f, Math.min(maxTranslation, startTranslationY + dy));
                            v.setTranslationY(nextY);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        v.animate().scaleX(1f).scaleY(1f).alpha(0.86f).setDuration(140L).start();
                        if (isDragging) {
                            int maxTranslation = Math.max(1, rootContainer.getHeight() - v.getHeight() - dpToPx(28));
                            float ratio = Math.max(0f, Math.min(1f, v.getTranslationY() / (float) maxTranslation));
                            prefs.edit()
                                    .putFloat(KEY_ORB_Y, v.getTranslationY())
                                    .putFloat(KEY_ORB_Y_RATIO, ratio)
                                    .apply();
                        } else {
                            v.performClick();
                        }
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        v.animate().scaleX(1f).scaleY(1f).alpha(0.86f).setDuration(140L).start();
                        return true;
                    default:
                        return false;
                }
            }
        });
    }

    private void clampOrbToBounds() {
        if (rootContainer == null || btnHakimiOrb == null) {
            return;
        }
        int availH = rootContainer.getHeight();
        int orbH = btnHakimiOrb.getHeight();
        if (availH <= 0 || orbH <= 0) {
            return;
        }
        int maxTranslation = Math.max(0, availH - orbH - dpToPx(28));
        float ratio = prefs.getFloat(KEY_ORB_Y_RATIO, -1f);
        if (ratio >= 0f) {
            btnHakimiOrb.setTranslationY(Math.max(0f, Math.min(maxTranslation, ratio * maxTranslation)));
        } else {
            float savedY = prefs.getFloat(KEY_ORB_Y, -1f);
            if (savedY >= 0f) {
                btnHakimiOrb.setTranslationY(Math.max(0f, Math.min(maxTranslation, savedY)));
            }
        }
    }

    private void setupControlSheet() {
        updateProxyCardUi();
        updatePullRefreshBadge();
        updateWebTranslateBadge();
        updateLanguageButtons();

        sheetScrim.setOnClickListener(v -> closeActiveSheet());
        findViewById(R.id.btn_sheet_close).setOnClickListener(v -> closeActiveSheet());

        findViewById(R.id.row_proxy_header).setOnClickListener(v -> toggleBuiltInProxy());
        findViewById(R.id.btn_proxy_config).setOnClickListener(v -> openProxyConfigSheet());
        findViewById(R.id.btn_proxy_nodes).setOnClickListener(v -> openProxyNodesSheet());

        findViewById(R.id.tile_chrome).setOnClickListener(v -> {
            closeActiveSheet();
            CustomTabsHelper.openUrl(this, getCurrentUrlOrHome());
        });

        findViewById(R.id.tile_home).setOnClickListener(v -> {
            closeActiveSheet();
            errorView.setVisibility(View.GONE);
            webView.loadUrl(HOME_URL, getLanguageHeaders());
        });

        findViewById(R.id.tile_reload).setOnClickListener(v -> {
            closeActiveSheet();
            errorView.setVisibility(View.GONE);
            webView.reload();
        });

        findViewById(R.id.tile_cache).setOnClickListener(v -> {
            closeActiveSheet();
            webView.clearCache(true);
            errorView.setVisibility(View.GONE);
            webView.reload();
            showGlassToast(getString(R.string.cache_cleared));
        });

        findViewById(R.id.row_pull_refresh).setOnClickListener(v -> {
            boolean next = !swipeRefreshLayout.isEnabled();
            swipeRefreshLayout.setEnabled(next);
            prefs.edit().putBoolean(KEY_PULL_TO_REFRESH, next).apply();
            updatePullRefreshBadge();
            showGlassToast(getString(next ? R.string.menu_pull_refresh_on : R.string.menu_pull_refresh_off));
        });

        findViewById(R.id.row_web_translate).setOnClickListener(v -> {
            boolean next = !prefs.getBoolean(KEY_WEB_TRANSLATE, true);
            prefs.edit().putBoolean(KEY_WEB_TRANSLATE, next).apply();
            updateWebTranslateBadge();
            installOrUpdateWebTranslator(webView, webView.getUrl());
            showGlassToast(getString(next ? R.string.web_translate_on : R.string.web_translate_off));
        });

        btnLangSystem.setOnClickListener(v -> selectLanguage(LANG_SYSTEM));
        btnLangZh.setOnClickListener(v -> selectLanguage(LANG_ZH));
        btnLangEn.setOnClickListener(v -> selectLanguage(LANG_EN));

        btnScale80.setOnClickListener(v -> selectWebScale(80));
        btnScale90.setOnClickListener(v -> selectWebScale(90));
        btnScale100.setOnClickListener(v -> selectWebScale(100));
        btnScale110.setOnClickListener(v -> selectWebScale(110));
        updateScaleButtons();
    }

    private void setupProxyConfigSheet() {
        findViewById(R.id.btn_config_close).setOnClickListener(v -> closeActiveSheet());

        btnFetchSub.setOnClickListener(v -> {
            String url = inputSubUrl.getText().toString().trim();
            if (TextUtils.isEmpty(url)) {
                showConfigError("Please enter subscription URL");
                return;
            }
            proxyConfigLog.setVisibility(View.GONE);
            btnFetchSub.setEnabled(false);
            btnFetchSub.setText(R.string.proxy_btn_fetching);
            mihomoManager.downloadAndSaveSubscription(url, new MihomoManager.StartCallback() {
                @Override
                public void onSuccess(int mixedPort, @Nullable String activeSummary) {
                    btnFetchSub.setEnabled(true);
                    btnFetchSub.setText(R.string.proxy_btn_fetch_sub);
                    lastProxySummary = activeSummary;
                    inputRawYaml.setText("");
                    updateProxyCardUi();
                    closeActiveSheet();
                    showGlassToast(getString(R.string.proxy_config_saved));
                    errorView.setVisibility(View.GONE);
                    webView.reload();
                }

                @Override
                public void onError(@NonNull String message) {
                    btnFetchSub.setEnabled(true);
                    btnFetchSub.setText(R.string.proxy_btn_fetch_sub);
                    updateProxyCardUi();
                    showConfigError(message);
                }
            });
        });

        findViewById(R.id.btn_import_yaml_file).setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            try {
                yamlFilePickerLauncher.launch(intent);
            } catch (ActivityNotFoundException e) {
                showGlassToast(getString(R.string.no_file_app_found));
            }
        });

        findViewById(R.id.btn_save_raw_yaml).setOnClickListener(v -> {
            String yaml = inputRawYaml.getText().toString();
            proxyConfigLog.setVisibility(View.GONE);
            proxyStatusText.setText(R.string.proxy_status_starting);
            mihomoManager.saveUserConfigAsync(yaml, new MihomoManager.StartCallback() {
                @Override
                public void onSuccess(int mixedPort, @Nullable String activeSummary) {
                    lastProxySummary = activeSummary;
                    inputRawYaml.setText("");
                    updateProxyCardUi();
                    closeActiveSheet();
                    String label = !TextUtils.isEmpty(activeSummary) ? activeSummary : ("127.0.0.1:" + mixedPort);
                    showGlassToast(getString(R.string.proxy_started_toast, label));
                    if (webView != null) {
                        errorView.setVisibility(View.GONE);
                        webView.reload();
                    }
                }

                @Override
                public void onError(@NonNull String message) {
                    updateProxyCardUi();
                    showConfigError(message);
                }
            });
        });

        findViewById(R.id.row_proxy_autostart).setOnClickListener(v -> {
            boolean next = !mihomoManager.isAutoStartEnabled();
            mihomoManager.setAutoStartEnabled(next);
            updateProxyAutostartBadge();
        });
    }

    private void setupProxyNodesSheet() {
        findViewById(R.id.btn_nodes_close).setOnClickListener(v -> closeActiveSheet());
        findViewById(R.id.btn_test_delay).setOnClickListener(v -> testSelectedGroupDelay());
    }

    private void importYamlFromUri(@NonNull Uri uri) {
        new Thread(() -> {
            try (InputStream is = getContentResolver().openInputStream(uri)) {
                if (is == null) {
                    uiHandler.post(() -> showConfigError("Cannot open selected file"));
                    return;
                }
                BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
                StringBuilder sb = new StringBuilder();
                String line;
                int maxChars = 4 * 1024 * 1024;
                while ((line = br.readLine()) != null && sb.length() < maxChars) {
                    sb.append(line).append('\n');
                }
                final String raw = sb.toString();
                mihomoManager.saveUserConfigAsync(raw, new MihomoManager.StartCallback() {
                    @Override
                    public void onSuccess(int mixedPort, @Nullable String activeSummary) {
                        lastProxySummary = activeSummary;
                        inputRawYaml.setText("");
                        updateProxyCardUi();
                        closeActiveSheet();
                        String label = !TextUtils.isEmpty(activeSummary) ? activeSummary : ("127.0.0.1:" + mixedPort);
                        showGlassToast(getString(R.string.proxy_started_toast, label));
                        if (webView != null) {
                            errorView.setVisibility(View.GONE);
                            webView.reload();
                        }
                    }

                    @Override
                    public void onError(@NonNull String message) {
                        updateProxyCardUi();
                        showConfigError(message);
                    }
                });
            } catch (Exception e) {
                String msg = e.getMessage() != null ? e.getMessage() : "File read failed";
                uiHandler.post(() -> showConfigError(msg));
            }
        }, "YamlImportThread").start();
    }

    private void showConfigError(@NonNull String message) {
        proxyConfigLog.setTextColor(Color.parseColor("#F87171"));
        proxyConfigLog.setText(message);
        proxyConfigLog.setVisibility(View.VISIBLE);
    }

    private void showConfigInfo(@NonNull String message) {
        proxyConfigLog.setTextColor(Color.parseColor("#94A3B8"));
        proxyConfigLog.setText(message);
        proxyConfigLog.setVisibility(View.VISIBLE);
    }

    private void toggleBuiltInProxy() {
        if (!mihomoManager.hasUserConfig()) {
            showGlassToast(getString(R.string.proxy_need_config_first));
            openProxyConfigSheet();
            return;
        }
        if (mihomoManager.isStarting()) {
            return;
        }
        if (mihomoManager.isRunning()) {
            mihomoManager.setProxyEnabled(false);
            mihomoManager.stopAsync(() -> {
                updateProxyCardUi();
                showGlassToast(getString(R.string.proxy_stopped_toast));
            });
        } else {
            mihomoManager.setProxyEnabled(true);
            startProxyAndRefreshUi(true);
        }
    }

    private void startProxyAndRefreshUi(boolean reloadWebViewOnSuccess) {
        proxyStatusText.setText(R.string.proxy_status_starting);
        mihomoManager.startAsync(new MihomoManager.StartCallback() {
            @Override
            public void onSuccess(int mixedPort, @Nullable String activeSummary) {
                lastProxySummary = activeSummary;
                updateProxyCardUi();
                String label = !TextUtils.isEmpty(activeSummary) ? activeSummary : ("127.0.0.1:" + mixedPort);
                showGlassToast(getString(R.string.proxy_started_toast, label));
                if (reloadWebViewOnSuccess && webView != null) {
                    errorView.setVisibility(View.GONE);
                    webView.reload();
                }
            }

            @Override
            public void onError(@NonNull String message) {
                updateProxyCardUi();
                showGlassToast(getString(R.string.proxy_start_failed, message));
            }
        });
    }

    private void updateProxyCardUi() {
        if (proxyStatusText == null || badgeProxyToggle == null) {
            return;
        }
        if (!mihomoManager.hasUserConfig()) {
            proxyStatusText.setText(R.string.proxy_status_unconfigured);
            badgeProxyToggle.setText(R.string.switch_off);
            badgeProxyToggle.setBackgroundResource(R.drawable.bg_switch_off);
            badgeProxyToggle.setTextColor(Color.parseColor("#94A3B8"));
            return;
        }
        if (mihomoManager.isStarting()) {
            proxyStatusText.setText(R.string.proxy_status_starting);
            badgeProxyToggle.setText(R.string.switch_on);
            badgeProxyToggle.setBackgroundResource(R.drawable.bg_switch_on);
            badgeProxyToggle.setTextColor(Color.WHITE);
            return;
        }
        if (mihomoManager.isRunning()) {
            if (!TextUtils.isEmpty(lastProxySummary)) {
                proxyStatusText.setText(getString(R.string.proxy_status_running, lastProxySummary));
            } else {
                proxyStatusText.setText(getString(R.string.proxy_status_running_port, mihomoManager.getActiveProxyPort()));
            }
            badgeProxyToggle.setText(R.string.switch_on);
            badgeProxyToggle.setBackgroundResource(R.drawable.bg_switch_on);
            badgeProxyToggle.setTextColor(Color.WHITE);
        } else {
            proxyStatusText.setText(R.string.proxy_status_paused);
            badgeProxyToggle.setText(R.string.switch_off);
            badgeProxyToggle.setBackgroundResource(R.drawable.bg_switch_off);
            badgeProxyToggle.setTextColor(Color.parseColor("#94A3B8"));
        }
    }

    private void updateProxyAutostartBadge() {
        boolean enabled = mihomoManager.isAutoStartEnabled();
        badgeProxyAutostart.setText(enabled ? R.string.switch_on : R.string.switch_off);
        badgeProxyAutostart.setBackgroundResource(enabled ? R.drawable.bg_switch_on : R.drawable.bg_switch_off);
        badgeProxyAutostart.setTextColor(enabled ? Color.WHITE : Color.parseColor("#94A3B8"));
    }

    private void openProxyConfigSheet() {
        inputSubUrl.setText(mihomoManager.getSubscriptionUrl());
        inputRawYaml.setText("");
        if (mihomoManager.hasUserConfig()) {
            long kb = Math.max(1L, (mihomoManager.getUserConfigSizeBytes() + 1023L) / 1024L);
            showConfigInfo(getString(R.string.proxy_config_saved_summary, (int) kb));
        } else {
            proxyConfigLog.setVisibility(View.GONE);
        }
        updateProxyAutostartBadge();
        openSheet(proxyConfigSheet);
    }

    private void openProxyNodesSheet() {
        if (!mihomoManager.hasUserConfig()) {
            showGlassToast(getString(R.string.proxy_need_config_first));
            openProxyConfigSheet();
            return;
        }
        if (!mihomoManager.isRunning()) {
            showGlassToast(getString(R.string.proxy_need_running_first));
            return;
        }
        openSheet(proxyNodesSheet);
        loadAndRenderProxyGroups();
    }

    private void loadAndRenderProxyGroups() {
        proxyGroupsContainer.removeAllViews();
        proxyNodesContainer.removeAllViews();
        TextView loadingTv = new TextView(this);
        loadingTv.setText(R.string.loading);
        loadingTv.setTextColor(Color.parseColor("#94A3B8"));
        loadingTv.setPadding(dpToPx(8), dpToPx(24), dpToPx(8), dpToPx(24));
        loadingTv.setGravity(Gravity.CENTER);
        proxyNodesContainer.addView(loadingTv);

        mihomoManager.fetchProxyGroups(new MihomoManager.GroupsCallback() {
            @Override
            public void onSuccess(@NonNull List<MihomoManager.ProxyGroupInfo> groups) {
                currentProxyGroups = groups;
                if (groups.isEmpty()) {
                    proxyNodesContainer.removeAllViews();
                    TextView emptyTv = new TextView(MainActivity.this);
                    emptyTv.setText(R.string.proxy_no_groups);
                    emptyTv.setTextColor(Color.parseColor("#94A3B8"));
                    emptyTv.setPadding(dpToPx(8), dpToPx(24), dpToPx(8), dpToPx(24));
                    emptyTv.setGravity(Gravity.CENTER);
                    proxyNodesContainer.addView(emptyTv);
                    return;
                }
                boolean found = false;
                if (selectedGroupName != null) {
                    for (MihomoManager.ProxyGroupInfo g : groups) {
                        if (selectedGroupName.equals(g.name)) {
                            found = true;
                            break;
                        }
                    }
                }
                if (!found) {
                    selectedGroupName = groups.get(0).name;
                }
                renderProxyGroupTabs();
                renderNodesForSelectedGroup();
            }

            @Override
            public void onError(@NonNull String message) {
                proxyNodesContainer.removeAllViews();
                showGlassToast(message);
            }
        });
    }

    private void renderProxyGroupTabs() {
        proxyGroupsContainer.removeAllViews();
        for (MihomoManager.ProxyGroupInfo g : currentProxyGroups) {
            boolean selected = g.name.equals(selectedGroupName);
            TextView chip = new TextView(this);
            chip.setText(g.name);
            chip.setTextSize(12f);
            chip.setTypeface(null, Typeface.BOLD);
            chip.setPadding(dpToPx(14), dpToPx(7), dpToPx(14), dpToPx(7));
            chip.setBackgroundResource(selected ? R.drawable.bg_switch_on : R.drawable.bg_switch_off);
            chip.setTextColor(selected ? Color.WHITE : Color.parseColor("#94A3B8"));

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            );
            lp.setMarginEnd(dpToPx(8));
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> {
                selectedGroupName = g.name;
                renderProxyGroupTabs();
                renderNodesForSelectedGroup();
            });
            proxyGroupsContainer.addView(chip);
        }
    }

    private void renderNodesForSelectedGroup() {
        proxyNodesContainer.removeAllViews();
        MihomoManager.ProxyGroupInfo group = findSelectedGroup();
        if (group == null) {
            return;
        }
        boolean canSelect = "Selector".equals(group.type);
        for (MihomoManager.ProxyNodeInfo node : group.nodes) {
            boolean isCurrent = node.name.equals(group.current);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dpToPx(14), dpToPx(11), dpToPx(14), dpToPx(11));
            row.setBackgroundResource(isCurrent ? R.drawable.bg_node_selected : R.drawable.bg_sheet_tile);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            );
            rowLp.bottomMargin = dpToPx(8);
            row.setLayoutParams(rowLp);

            LinearLayout left = new LinearLayout(this);
            left.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            leftLp.setMarginEnd(dpToPx(10));
            left.setLayoutParams(leftLp);

            TextView nameTv = new TextView(this);
            nameTv.setText(node.name);
            nameTv.setTextColor(Color.parseColor("#F1F5F9"));
            nameTv.setTextSize(13f);
            nameTv.setTypeface(null, isCurrent ? Typeface.BOLD : Typeface.NORMAL);
            left.addView(nameTv);

            String sub = isCurrent
                    ? getString(R.string.proxy_node_current) + (TextUtils.isEmpty(node.type) ? "" : " · " + node.type)
                    : node.type;
            if (!TextUtils.isEmpty(sub)) {
                TextView typeTv = new TextView(this);
                typeTv.setText(sub);
                typeTv.setTextColor(isCurrent ? Color.parseColor("#7DD3FC") : Color.parseColor("#64748B"));
                typeTv.setTextSize(11f);
                left.addView(typeTv);
            }
            row.addView(left);

            if (node.delayMs > 0) {
                TextView delayTv = new TextView(this);
                delayTv.setText(node.delayMs + " ms");
                delayTv.setTextSize(11f);
                delayTv.setTypeface(null, Typeface.BOLD);
                delayTv.setPadding(dpToPx(9), dpToPx(4), dpToPx(9), dpToPx(4));
                if (node.delayMs < 200) {
                    delayTv.setBackgroundResource(R.drawable.bg_delay_good);
                    delayTv.setTextColor(Color.parseColor("#34D399"));
                } else if (node.delayMs < 550) {
                    delayTv.setBackgroundResource(R.drawable.bg_delay_medium);
                    delayTv.setTextColor(Color.parseColor("#FBBF24"));
                } else {
                    delayTv.setBackgroundResource(R.drawable.bg_delay_bad);
                    delayTv.setTextColor(Color.parseColor("#F87171"));
                }
                row.addView(delayTv);
            } else if (node.delayMs == -1) {
                TextView delayTv = new TextView(this);
                delayTv.setText(R.string.proxy_delay_timeout);
                delayTv.setTextSize(11f);
                delayTv.setTypeface(null, Typeface.BOLD);
                delayTv.setPadding(dpToPx(9), dpToPx(4), dpToPx(9), dpToPx(4));
                delayTv.setBackgroundResource(R.drawable.bg_delay_bad);
                delayTv.setTextColor(Color.parseColor("#F87171"));
                row.addView(delayTv);
            }

            if (canSelect) {
                row.setClickable(true);
                row.setFocusable(true);
                row.setOnClickListener(v -> mihomoManager.selectNode(group.name, node.name, (ok, error) -> {
                    if (ok) {
                        lastProxySummary = node.name;
                        updateProxyCardUi();
                        showGlassToast(getString(R.string.proxy_node_switched, node.name));
                        loadAndRenderProxyGroups();
                    } else if (error != null) {
                        showGlassToast(error);
                    }
                }));
            }
            proxyNodesContainer.addView(row);
        }
    }

    @Nullable
    private MihomoManager.ProxyGroupInfo findSelectedGroup() {
        if (selectedGroupName == null) {
            return null;
        }
        for (MihomoManager.ProxyGroupInfo g : currentProxyGroups) {
            if (selectedGroupName.equals(g.name)) {
                return g;
            }
        }
        return null;
    }

    private void testSelectedGroupDelay() {
        if (isTestingDelay) {
            return;
        }
        MihomoManager.ProxyGroupInfo group = findSelectedGroup();
        if (group == null) {
            return;
        }
        isTestingDelay = true;
        btnTestDelayText.setText(R.string.proxy_testing_delay);
        mihomoManager.testGroupDelay(group.name, (delays, error) -> {
            isTestingDelay = false;
            btnTestDelayText.setText(R.string.proxy_btn_test_delay);
            if (error != null && delays.isEmpty()) {
                showGlassToast(error);
                return;
            }
            List<MihomoManager.ProxyNodeInfo> updated = new ArrayList<>();
            for (MihomoManager.ProxyNodeInfo old : group.nodes) {
                Integer d = delays.get(old.name);
                int ms = d != null ? d : -1;
                updated.add(new MihomoManager.ProxyNodeInfo(old.name, old.type, ms));
            }
            int idx = currentProxyGroups.indexOf(group);
            if (idx >= 0) {
                currentProxyGroups.set(idx, new MihomoManager.ProxyGroupInfo(
                        group.name, group.type, group.current, updated
                ));
            }
            renderNodesForSelectedGroup();
        });
    }

    private void applySavedAppLocaleIfNeeded() {
        String langPref = prefs.getString(KEY_APP_LANGUAGE, LANG_SYSTEM);
        LocaleListCompat target = toLocaleList(langPref);
        if (!target.equals(AppCompatDelegate.getApplicationLocales())) {
            AppCompatDelegate.setApplicationLocales(target);
        }
    }

    private LocaleListCompat toLocaleList(String langPref) {
        if (LANG_ZH.equals(langPref)) {
            return LocaleListCompat.forLanguageTags("zh-CN");
        }
        if (LANG_EN.equals(langPref)) {
            return LocaleListCompat.forLanguageTags("en");
        }
        return LocaleListCompat.getEmptyLocaleList();
    }

    private boolean isEffectiveChinese() {
        String langPref = prefs.getString(KEY_APP_LANGUAGE, LANG_SYSTEM);
        if (LANG_ZH.equals(langPref)) {
            return true;
        }
        if (LANG_EN.equals(langPref)) {
            return false;
        }
        Locale sysLocale = android.content.res.Resources.getSystem().getConfiguration().getLocales().get(0);
        return sysLocale != null && "zh".equalsIgnoreCase(sysLocale.getLanguage());
    }

    private boolean shouldTranslateWebUi() {
        return isEffectiveChinese() && prefs.getBoolean(KEY_WEB_TRANSLATE, true);
    }

    private Map<String, String> getLanguageHeaders() {
        Map<String, String> headers = new HashMap<>();
        headers.put("Accept-Language", isEffectiveChinese() ? "zh-CN,zh;q=0.9,en;q=0.5" : "en-US,en;q=0.9");
        return headers;
    }

    private void selectLanguage(String langPref) {
        String prev = prefs.getString(KEY_APP_LANGUAGE, LANG_SYSTEM);
        prefs.edit().putString(KEY_APP_LANGUAGE, langPref).apply();
        updateLanguageButtons();
        installOrUpdateWebTranslator(webView, webView.getUrl());

        int toastRes = LANG_ZH.equals(langPref)
                ? R.string.lang_switched_zh
                : (LANG_EN.equals(langPref) ? R.string.lang_switched_en : R.string.lang_switched_system);
        String toastMsg = getString(toastRes);

        LocaleListCompat target = toLocaleList(langPref);
        if (!target.equals(AppCompatDelegate.getApplicationLocales())) {
            closeActiveSheet();
            prefs.edit().putString(KEY_PENDING_TOAST, toastMsg).apply();
            AppCompatDelegate.setApplicationLocales(target);
        } else {
            showGlassToast(toastMsg);
        }
    }

    private void updateWebTranslateBadge() {
        boolean enabled = prefs.getBoolean(KEY_WEB_TRANSLATE, true);
        badgeWebTranslate.setText(enabled ? R.string.switch_on : R.string.switch_off);
        badgeWebTranslate.setBackgroundResource(enabled ? R.drawable.bg_switch_on : R.drawable.bg_switch_off);
        badgeWebTranslate.setTextColor(enabled ? Color.WHITE : Color.parseColor("#94A3B8"));
    }

    private void updateLanguageButtons() {
        String current = prefs.getString(KEY_APP_LANGUAGE, LANG_SYSTEM);
        styleLangButton(btnLangSystem, LANG_SYSTEM.equals(current));
        styleLangButton(btnLangZh, LANG_ZH.equals(current));
        styleLangButton(btnLangEn, LANG_EN.equals(current));
    }

    private void selectWebScale(int scale) {
        prefs.edit().putInt(KEY_WEB_SCALE, scale).apply();
        if (webView != null) {
            webView.getSettings().setTextZoom(scale);
        }
        updateScaleButtons();
        showGlassToast(getString(R.string.scale_changed, scale));
    }

    private void updateScaleButtons() {
        int current = prefs.getInt(KEY_WEB_SCALE, 100);
        styleLangButton(btnScale80, current == 80);
        styleLangButton(btnScale90, current == 90);
        styleLangButton(btnScale100, current == 100);
        styleLangButton(btnScale110, current == 110);
    }

    private void styleLangButton(TextView button, boolean selected) {
        button.setBackgroundResource(selected ? R.drawable.bg_switch_on : R.drawable.bg_switch_off);
        button.setTextColor(selected ? Color.WHITE : Color.parseColor("#94A3B8"));
    }

    private void updatePullRefreshBadge() {
        boolean enabled = swipeRefreshLayout.isEnabled();
        badgePullRefresh.setText(enabled ? R.string.switch_on : R.string.switch_off);
        badgePullRefresh.setBackgroundResource(enabled ? R.drawable.bg_switch_on : R.drawable.bg_switch_off);
        badgePullRefresh.setTextColor(enabled ? Color.WHITE : Color.parseColor("#94A3B8"));
    }

    private void openControlSheet() {
        updateProxyCardUi();
        updatePullRefreshBadge();
        updateWebTranslateBadge();
        updateLanguageButtons();
        updateScaleButtons();

        String currentUrl = getCurrentUrlOrHome();
        String host = Uri.parse(currentUrl).getHost();
        if (latestProgress > 0 && latestProgress < 100) {
            sheetStatusText.setText(getString(R.string.sheet_status_loading));
        } else if (!TextUtils.isEmpty(host)) {
            sheetStatusText.setText(getString(R.string.sheet_status_connected) + " · " + host);
        } else {
            sheetStatusText.setText(getString(R.string.sheet_status_connected));
        }

        openSheet(controlSheet);
    }

    private void openSheet(@NonNull View targetSheet) {
        if (activeSheet == targetSheet) {
            return;
        }
        if (activeSheet != null) {
            View previous = activeSheet;
            previous.animate().cancel();
            previous.setTranslationX(0f);
            previous.setTranslationY(0f);
            previous.setVisibility(View.GONE);
        } else {
            sheetScrim.setVisibility(View.VISIBLE);
            sheetScrim.setAlpha(0f);
            sheetScrim.animate().alpha(1f).setDuration(220L).start();
        }

        activeSheet = targetSheet;
        targetSheet.setVisibility(View.VISIBLE);
        targetSheet.post(() -> {
            if (isSideDrawerMode) {
                float startX = Math.max(dpToPx(320), targetSheet.getWidth());
                targetSheet.setTranslationY(0f);
                targetSheet.setTranslationX(startX);
                targetSheet.setAlpha(0.9f);
                targetSheet.animate()
                        .translationX(0f)
                        .alpha(1f)
                        .setDuration(260L)
                        .setInterpolator(new PathInterpolator(0.22f, 1f, 0.36f, 1f))
                        .start();
            } else {
                float startY = Math.max(dpToPx(240), targetSheet.getHeight());
                targetSheet.setTranslationX(0f);
                targetSheet.setTranslationY(startY);
                targetSheet.setAlpha(0.85f);
                targetSheet.animate()
                        .translationY(0f)
                        .alpha(1f)
                        .setDuration(260L)
                        .setInterpolator(new PathInterpolator(0.22f, 1f, 0.36f, 1f))
                        .start();
            }
        });
    }

    private void closeActiveSheet() {
        if (activeSheet == null) {
            return;
        }
        View closing = activeSheet;
        activeSheet = null;

        sheetScrim.animate()
                .alpha(0f)
                .setDuration(180L)
                .withEndAction(() -> sheetScrim.setVisibility(View.GONE))
                .start();

        if (isSideDrawerMode) {
            float targetX = Math.max(dpToPx(320), closing.getWidth());
            closing.animate()
                    .translationX(targetX)
                    .alpha(0f)
                    .setDuration(200L)
                    .setInterpolator(new AccelerateInterpolator())
                    .withEndAction(() -> {
                        closing.setTranslationX(0f);
                        closing.setVisibility(View.GONE);
                    })
                    .start();
        } else {
            float targetY = Math.max(dpToPx(240), closing.getHeight());
            closing.animate()
                    .translationY(targetY)
                    .alpha(0f)
                    .setDuration(200L)
                    .setInterpolator(new AccelerateInterpolator())
                    .withEndAction(() -> {
                        closing.setTranslationY(0f);
                        closing.setVisibility(View.GONE);
                    })
                    .start();
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            int keyCode = event.getKeyCode();
            if (keyCode == KeyEvent.KEYCODE_ESCAPE && activeSheet != null) {
                closeActiveSheet();
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_F5 || (event.isCtrlPressed() && keyCode == KeyEvent.KEYCODE_R)) {
                if (webView != null) {
                    errorView.setVisibility(View.GONE);
                    webView.reload();
                }
                return true;
            }
            if (event.isAltPressed() && keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                if (webView != null && webView.canGoBack()) {
                    webView.goBack();
                }
                return true;
            }
            if (event.isAltPressed() && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (webView != null && webView.canGoForward()) {
                    webView.goForward();
                }
                return true;
            }
            if (event.isCtrlPressed() && (keyCode == KeyEvent.KEYCODE_M || keyCode == KeyEvent.KEYCODE_COMMA)) {
                if (activeSheet != null) {
                    closeActiveSheet();
                } else {
                    openControlSheet();
                }
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    private void showGlassToast(@NonNull String message) {
        uiHandler.removeCallbacks(hideToastRunnable);
        hakimiToastText.setText(message);
        if (hakimiToast.getVisibility() != View.VISIBLE) {
            hakimiToast.setVisibility(View.VISIBLE);
            hakimiToast.setAlpha(0f);
            hakimiToast.setTranslationY(dpToPx(14));
            hakimiToast.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(220L)
                    .setInterpolator(new DecelerateInterpolator())
                    .start();
        } else {
            hakimiToast.animate().alpha(1f).translationY(0f).setDuration(120L).start();
        }
        uiHandler.postDelayed(hideToastRunnable, 2100L);
    }

    private void hideGlassToast() {
        if (hakimiToast.getVisibility() != View.VISIBLE) {
            return;
        }
        hakimiToast.animate()
                .alpha(0f)
                .translationY(dpToPx(10))
                .setDuration(180L)
                .withEndAction(() -> hakimiToast.setVisibility(View.GONE))
                .start();
    }

    private void setupErrorAndBannerActions() {
        findViewById(R.id.btn_banner_chrome).setOnClickListener(v ->
                CustomTabsHelper.openUrl(this, getCurrentUrlOrHome())
        );
        findViewById(R.id.btn_banner_dismiss).setOnClickListener(v -> {
            authBannerDismissed = true;
            hideAuthBanner();
        });
        findViewById(R.id.btn_retry).setOnClickListener(v -> {
            errorView.setVisibility(View.GONE);
            if (mihomoManager != null && mihomoManager.hasUserConfig() && mihomoManager.isProxyEnabled() && !mihomoManager.isRunning()) {
                startProxyAndRefreshUi(true);
            } else {
                webView.reload();
            }
        });
        findViewById(R.id.btn_error_chrome).setOnClickListener(v ->
                CustomTabsHelper.openUrl(this, getCurrentUrlOrHome())
        );
    }

    private void showAuthBanner() {
        if (authBanner.getVisibility() == View.VISIBLE) {
            return;
        }
        authBanner.setVisibility(View.VISIBLE);
        authBanner.setAlpha(0f);
        authBanner.setTranslationY(dpToPx(16));
        authBanner.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(240L)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    private void hideAuthBanner() {
        if (authBanner.getVisibility() != View.VISIBLE) {
            return;
        }
        authBanner.animate()
                .alpha(0f)
                .translationY(dpToPx(12))
                .setDuration(180L)
                .withEndAction(() -> authBanner.setVisibility(View.GONE))
                .start();
    }

    private void setupBackNavigation() {
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (activeSheet != null) {
                    closeActiveSheet();
                    return;
                }
                if (errorView.getVisibility() == View.VISIBLE && webView.canGoBack()) {
                    errorView.setVisibility(View.GONE);
                    webView.goBack();
                    return;
                }
                if (webView.canGoBack()) {
                    webView.goBack();
                    return;
                }
                long now = System.currentTimeMillis();
                if (now - lastBackPressTime < 2000L) {
                    finish();
                } else {
                    lastBackPressTime = now;
                    showGlassToast(getString(R.string.press_back_again));
                }
            }
        });
    }

    private String getCurrentUrlOrHome() {
        String current = webView != null ? webView.getUrl() : null;
        if (!TextUtils.isEmpty(current) && (current.startsWith("https://") || current.startsWith("http://"))) {
            return current;
        }
        return HOME_URL;
    }

    private boolean isInAppHost(@Nullable String host) {
        if (TextUtils.isEmpty(host)) {
            return false;
        }
        String lower = host.toLowerCase(Locale.US);
        if (IN_APP_HOSTS.contains(lower)) {
            return true;
        }
        return lower.endsWith(".antigravity.google.com")
                || lower.endsWith(".accounts.google.com")
                || lower.endsWith(".googleusercontent.com");
    }

    private void updateAuthBannerVisibility(@Nullable String url) {
        if (TextUtils.isEmpty(url)) {
            return;
        }
        Uri uri = Uri.parse(url);
        String host = uri.getHost();
        if (host == null) {
            return;
        }
        String lower = host.toLowerCase(Locale.US);
        if (lower.equals("accounts.google.com") || lower.endsWith(".accounts.google.com")) {
            if (!authBannerDismissed) {
                showAuthBanner();
            }
        } else if (lower.equals("antigravity.google.com") || lower.endsWith(".antigravity.google.com")) {
            authBannerDismissed = false;
            hideAuthBanner();
        }
    }

    private boolean handleExternalOrSchemeUrl(@NonNull Uri uri) {
        String scheme = uri.getScheme();
        if (scheme == null) {
            return false;
        }
        String lowerScheme = scheme.toLowerCase(Locale.US);
        String url = uri.toString();

        if ("http".equals(lowerScheme) || "https".equals(lowerScheme)) {
            if (isInAppHost(uri.getHost())) {
                return false;
            }
            CustomTabsHelper.openUrl(this, url);
            return true;
        }

        if ("intent".equals(lowerScheme)) {
            try {
                Intent intent = Intent.parseUri(url, Intent.URI_INTENT_SCHEME);
                intent.addCategory(Intent.CATEGORY_BROWSABLE);
                intent.setComponent(null);
                intent.setSelector(null);
                try {
                    startActivity(intent);
                    return true;
                } catch (ActivityNotFoundException e) {
                    String fallbackUrl = intent.getStringExtra("browser_fallback_url");
                    if (!TextUtils.isEmpty(fallbackUrl)) {
                        CustomTabsHelper.openUrl(this, fallbackUrl);
                        return true;
                    }
                }
            } catch (URISyntaxException ignored) {
                // Ignore malformed intent URI.
            }
            return true;
        }

        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, uri);
            intent.addCategory(Intent.CATEGORY_BROWSABLE);
            startActivity(intent);
        } catch (ActivityNotFoundException ignored) {
            // No handler available for custom scheme.
        }
        return true;
    }

    private class ScrollBridge {
        @JavascriptInterface
        public void onScrollHookReady() {
            swipeRefreshLayout.setScrollHookInstalled(true);
        }

        @JavascriptInterface
        public void reportTouchStart(boolean canScrollUp) {
            swipeRefreshLayout.reportTouchStart(canScrollUp);
        }

        @JavascriptInterface
        public void onDomScrolled() {
            swipeRefreshLayout.onDomScrolled();
        }
    }

    private void installScrollDetectorJs(@NonNull WebView view) {
        String js = "(function(){"
                + "if(window.__agScrollHooked){"
                + "if(window.AndroidScrollBridge){window.AndroidScrollBridge.onScrollHookReady();}"
                + "return;"
                + "}"
                + "window.__agScrollHooked=true;"
                + "function canElementScrollUp(el){"
                + "if(!el||el.nodeType!==1)return false;"
                + "var tag=el.tagName;"
                + "if(tag==='TEXTAREA'||tag==='INPUT'||tag==='SELECT'||el.isContentEditable)return true;"
                + "if(el.scrollHeight<=el.clientHeight+2)return false;"
                + "var style=window.getComputedStyle(el);"
                + "if(!style)return false;"
                + "var oy=style.overflowY;"
                + "var isScrollable=(oy==='auto'||oy==='scroll'||oy==='overlay');"
                + "if(!isScrollable&&el!==document.documentElement&&el!==document.body){"
                + "return el.scrollTop!==0;"
                + "}"
                + "if(style.flexDirection==='column-reverse'){"
                + "return Math.abs(el.scrollTop)<(el.scrollHeight-el.clientHeight-2);"
                + "}"
                + "return el.scrollTop>1;"
                + "}"
                + "function checkTouchTarget(e){"
                + "if(!window.AndroidScrollBridge)return;"
                + "var rootTop=window.scrollY||(document.documentElement?document.documentElement.scrollTop:0)||(document.body?document.body.scrollTop:0)||0;"
                + "if(rootTop>1){window.AndroidScrollBridge.reportTouchStart(true);return;}"
                + "var canScrollUp=false;"
                + "var path=e.composedPath?e.composedPath():null;"
                + "if(path&&path.length){"
                + "for(var i=0;i<path.length;i++){"
                + "if(canElementScrollUp(path[i])){canScrollUp=true;break;}"
                + "}"
                + "}else{"
                + "var node=e.target;"
                + "while(node){"
                + "if(canElementScrollUp(node)){canScrollUp=true;break;}"
                + "node=node.parentElement||(node.getRootNode&&node.getRootNode().host)||null;"
                + "}"
                + "}"
                + "window.AndroidScrollBridge.reportTouchStart(canScrollUp);"
                + "}"
                + "document.addEventListener('touchstart',checkTouchTarget,{capture:true,passive:true});"
                + "document.addEventListener('scroll',function(){"
                + "if(window.AndroidScrollBridge){window.AndroidScrollBridge.onDomScrolled();}"
                + "},{capture:true,passive:true});"
                + "if(window.AndroidScrollBridge){window.AndroidScrollBridge.onScrollHookReady();}"
                + "})();";
        view.evaluateJavascript(js, null);
    }

    private void installOrUpdateWebTranslator(@Nullable WebView view, @Nullable String url) {
        if (view == null) {
            return;
        }
        if (url != null && url.contains("accounts.google.com")) {
            return;
        }
        view.evaluateJavascript(WebTranslateBridge.buildTranslatorJs(shouldTranslateWebUi()), null);
    }

    private class AntigravityWebViewClient extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            return handleExternalOrSchemeUrl(request.getUrl());
        }

        @Override
        public void onPageStarted(WebView view, String url, Bitmap favicon) {
            super.onPageStarted(view, url, favicon);
            swipeRefreshLayout.setScrollHookInstalled(false);
            errorView.setVisibility(View.GONE);
            updateAuthBannerVisibility(url);
        }

        @Override
        public void onPageCommitVisible(WebView view, String url) {
            super.onPageCommitVisible(view, url);
            pageCommitVisible = true;
            if (!splashDismissed) {
                splashPhaseIndex = 3;
                updateSplashStatusText();
            }
            installScrollDetectorJs(view);
            installOrUpdateWebTranslator(view, url);
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            super.onPageFinished(view, url);
            swipeRefreshLayout.setRefreshing(false);
            installScrollDetectorJs(view);
            installOrUpdateWebTranslator(view, url);
            updateAuthBannerVisibility(url);
            scheduleDismissSplash();
            CookieManager.getInstance().flush();
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            super.onReceivedError(view, request, error);
            if (!request.isForMainFrame()) {
                return;
            }
            CharSequence desc = error.getDescription();
            if (desc != null && desc.toString().contains("ERR_ABORTED")) {
                return;
            }
            dismissSplashImmediately();
            swipeRefreshLayout.setRefreshing(false);
            String msg = desc != null ? desc.toString() : "";
            errorDetail.setText(msg);
            errorView.setVisibility(View.VISIBLE);
        }
    }

    private class AntigravityWebChromeClient extends WebChromeClient {
        @Override
        public void onProgressChanged(WebView view, int newProgress) {
            latestProgress = newProgress;

            if (!splashDismissed) {
                splashProgress.setProgress(Math.max(12, newProgress));
                if (newProgress >= 75 && splashPhaseIndex < 3) {
                    splashPhaseIndex = 3;
                    updateSplashStatusText();
                } else if (newProgress >= 35 && splashPhaseIndex < 2) {
                    splashPhaseIndex = 2;
                    updateSplashStatusText();
                }
                if (pageCommitVisible && newProgress >= 85) {
                    scheduleDismissSplash();
                }
            }

            if (newProgress < 100) {
                if (splashDismissed && topProgressBar.getVisibility() != View.VISIBLE) {
                    topProgressBar.setVisibility(View.VISIBLE);
                }
                topProgressBar.setProgress(newProgress);
            } else {
                topProgressBar.setProgress(100);
                topProgressBar.setVisibility(View.GONE);
                swipeRefreshLayout.setRefreshing(false);
            }
        }

        @Override
        public boolean onShowFileChooser(WebView webView,
                                         ValueCallback<Uri[]> filePathCallback,
                                         FileChooserParams fileChooserParams) {
            if (MainActivity.this.filePathCallback != null) {
                MainActivity.this.filePathCallback.onReceiveValue(null);
                MainActivity.this.filePathCallback = null;
            }
            MainActivity.this.filePathCallback = filePathCallback;

            Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");

            if (fileChooserParams != null) {
                if (fileChooserParams.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE) {
                    intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                }
                String[] acceptTypes = fileChooserParams.getAcceptTypes();
                List<String> validTypes = new ArrayList<>();
                if (acceptTypes != null) {
                    for (String type : acceptTypes) {
                        if (!TextUtils.isEmpty(type) && type.contains("/")) {
                            validTypes.add(type.trim());
                        }
                    }
                }
                if (validTypes.size() == 1) {
                    intent.setType(validTypes.get(0));
                } else if (validTypes.size() > 1) {
                    intent.putExtra(Intent.EXTRA_MIME_TYPES, validTypes.toArray(new String[0]));
                }
            }

            try {
                fileChooserLauncher.launch(Intent.createChooser(intent, null));
                return true;
            } catch (ActivityNotFoundException e) {
                MainActivity.this.filePathCallback = null;
                showGlassToast(getString(R.string.no_file_app_found));
                return false;
            }
        }

        @Override
        public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, android.os.Message resultMsg) {
            WebView transportWebView = new WebView(MainActivity.this);
            transportWebView.setWebViewClient(new WebViewClient() {
                @Override
                public boolean shouldOverrideUrlLoading(WebView popupView, WebResourceRequest request) {
                    Uri target = request.getUrl();
                    String url = target.toString();
                    if (isInAppHost(target.getHost())) {
                        MainActivity.this.webView.loadUrl(url);
                    } else {
                        CustomTabsHelper.openUrl(MainActivity.this, url);
                    }
                    popupView.destroy();
                    return true;
                }
            });
            WebView.WebViewTransport transport = (WebView.WebViewTransport) resultMsg.obj;
            transport.setWebView(transportWebView);
            resultMsg.sendToTarget();
            return true;
        }
    }

    private class AntigravityDownloadListener implements DownloadListener {
        @Override
        public void onDownloadStart(String url, String userAgent, String contentDisposition, String mimeType, long contentLength) {
            if (TextUtils.isEmpty(url)) {
                return;
            }
            String guessedName = URLUtil.guessFileName(url, contentDisposition, mimeType);

            if (url.startsWith("blob:")) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                        && ContextCompat.checkSelfPermission(MainActivity.this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        != PackageManager.PERMISSION_GRANTED) {
                    storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE);
                    return;
                }
                String js = BlobDownloadBridge.buildFetchBlobJs(url, mimeType, guessedName);
                webView.evaluateJavascript(js, null);
                showGlassToast(getString(R.string.download_started, guessedName));
                return;
            }

            if (url.startsWith("data:")) {
                blobBridge.saveBase64File(url, mimeType, guessedName);
                return;
            }

            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                    && ContextCompat.checkSelfPermission(MainActivity.this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    != PackageManager.PERMISSION_GRANTED) {
                pendingDownload = new PendingDownload(url, userAgent, contentDisposition, mimeType);
                storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE);
                return;
            }

            enqueueSystemDownload(url, userAgent, contentDisposition, mimeType);
        }
    }

    private void enqueueSystemDownload(String url, String userAgent, String contentDisposition, String mimeType) {
        try {
            DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url));
            String fileName = URLUtil.guessFileName(url, contentDisposition, mimeType);
            request.setMimeType(mimeType);
            String cookies = CookieManager.getInstance().getCookie(url);
            if (!TextUtils.isEmpty(cookies)) {
                request.addRequestHeader("Cookie", cookies);
            }
            if (!TextUtils.isEmpty(userAgent)) {
                request.addRequestHeader("User-Agent", userAgent);
            }
            request.setTitle(fileName);
            request.setDescription(getString(R.string.app_name));
            request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName);

            DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm != null) {
                dm.enqueue(request);
                showGlassToast(getString(R.string.download_started, fileName));
            }
        } catch (Exception e) {
            showGlassToast(getString(R.string.download_failed, e.getMessage()));
        }
    }

    private int dpToPx(int dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) {
            webView.onResume();
        }
        if (mihomoManager != null) {
            mihomoManager.verifyHealthAndRecover(new MihomoManager.StartCallback() {
                @Override
                public void onSuccess(int mixedPort, @Nullable String activeSummary) {
                    lastProxySummary = activeSummary;
                    updateProxyCardUi();
                }

                @Override
                public void onError(@NonNull String message) {
                    updateProxyCardUi();
                }
            });
        }
    }

    @Override
    protected void onPause() {
        if (webView != null) {
            webView.onPause();
        }
        CookieManager.getInstance().flush();
        super.onPause();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (webView != null) {
            webView.saveState(outState);
        }
    }

    @Override
    protected void onDestroy() {
        uiHandler.removeCallbacksAndMessages(null);
        if (mihomoManager != null && isFinishing() && !isChangingConfigurations()) {
            mihomoManager.stopAsync(null);
        }
        if (webTranslateBridge != null) {
            webTranslateBridge.shutdown();
        }
        if (hakimiSplashView != null) {
            hakimiSplashView.stopAnimation();
        }
        if (topProgressBar != null) {
            topProgressBar.stopShimmer();
        }
        if (splashProgress != null) {
            splashProgress.stopShimmer();
        }
        if (webView != null) {
            ViewGroup parent = (ViewGroup) webView.getParent();
            if (parent != null) {
                parent.removeView(webView);
            }
            webView.stopLoading();
            webView.setWebChromeClient(null);
            webView.setWebViewClient(null);
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
