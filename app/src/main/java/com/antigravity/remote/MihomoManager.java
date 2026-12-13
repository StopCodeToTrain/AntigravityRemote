package com.antigravity.remote;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.webkit.ProxyConfig;
import androidx.webkit.ProxyController;
import androidx.webkit.WebViewFeature;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Process-wide manager for the embedded Clash/Mihomo core binary (libmihomo.so),
 * WebView ProxyController binding, orphan PID reaping, network-change socket flushing,
 * subscription fetching, and Mihomo REST controller calls.
 */
public class MihomoManager {

    private static final String PREFS_NAME = "hakimi_proxy_prefs";
    private static final String KEY_AUTO_START = "proxy_auto_start";
    private static final String KEY_PROXY_ENABLED = "proxy_enabled";
    private static final String KEY_SUB_URL = "proxy_sub_url";
    private static final String KEY_LAST_UPDATED = "proxy_last_updated";

    private static final String ASSET_COUNTRY_MMDB = "mihomo/Country.mmdb";
    private static final String ASSET_GEOIP_METADB = "mihomo/geoip.metadb";
    private static final String DELAY_TEST_URL = "https://www.gstatic.com/generate_204";
    private static final Pattern PROC_TOSTRING_PID_PATTERN = Pattern.compile("pid=(\\d+)");

    public static final class ProxyNodeInfo {
        public final String name;
        public final String type;
        public final int delayMs; // >0: ms, 0: untested, -1: timeout

        public ProxyNodeInfo(String name, String type, int delayMs) {
            this.name = name;
            this.type = type;
            this.delayMs = delayMs;
        }
    }

    public static final class ProxyGroupInfo {
        public final String name;
        public final String type;
        public final String current;
        public final List<ProxyNodeInfo> nodes;

        public ProxyGroupInfo(String name, String type, String current, List<ProxyNodeInfo> nodes) {
            this.name = name;
            this.type = type;
            this.current = current;
            this.nodes = nodes;
        }
    }

    public interface StartCallback {
        void onSuccess(int mixedPort, @Nullable String activeSummary);
        void onError(@NonNull String message);
    }

    public interface GroupsCallback {
        void onSuccess(@NonNull List<ProxyGroupInfo> groups);
        void onError(@NonNull String message);
    }

    public interface SimpleCallback {
        void onResult(boolean ok, @Nullable String error);
    }

    public interface DelayMapCallback {
        void onResult(@NonNull Map<String, Integer> delays, @Nullable String error);
    }

    private final Context appContext;
    private final SharedPreferences prefs;
    private final File workDir;
    private final File userConfigFile;
    private final File runtimeConfigFile;
    private final File pidFile;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final ExecutorService ioExecutor = Executors.newCachedThreadPool();

    private final LinkedList<String> logRing = new LinkedList<>();
    private final Object lock = new Object();
    private final AtomicLong lifecycleGen = new AtomicLong(0L);

    private Process process;
    private volatile int activeMixedPort = 0;
    private volatile int activeCtrlPort = 0;
    private volatile String activeSecret = "";
    private volatile boolean starting = false;
    private volatile boolean shuttingDown = false;
    private volatile Network currentNetwork = null;

    public MihomoManager(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
        this.prefs = this.appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        this.workDir = new File(this.appContext.getFilesDir(), "mihomo");
        if (!this.workDir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            this.workDir.mkdirs();
        }
        this.userConfigFile = new File(this.workDir, "user_config.yaml");
        this.runtimeConfigFile = new File(this.workDir, "runtime_config.yaml");
        this.pidFile = new File(this.workDir, "mihomo.pid");
        registerNetworkCallback();
    }

    private void registerNetworkCallback() {
        try {
            ConnectivityManager cm = (ConnectivityManager) appContext.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) {
                return;
            }
            NetworkRequest req = new NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build();
            cm.registerNetworkCallback(req, new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(@NonNull Network network) {
                    Network prev = currentNetwork;
                    currentNetwork = network;
                    if (prev != null && !prev.equals(network) && isRunning()) {
                        closeAllConnectionsAsync();
                    }
                }

                @Override
                public void onLost(@NonNull Network network) {
                    if (network.equals(currentNetwork) && isRunning()) {
                        closeAllConnectionsAsync();
                    }
                }
            });
        } catch (Exception ignored) {
            // Safe fallback if system refuses callback registration.
        }
    }

    public boolean hasUserConfig() {
        return userConfigFile.exists() && userConfigFile.length() > 0;
    }

    public long getUserConfigSizeBytes() {
        return userConfigFile.exists() ? userConfigFile.length() : 0L;
    }

    public boolean isAutoStartEnabled() {
        return prefs.getBoolean(KEY_AUTO_START, true);
    }

    public void setAutoStartEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_AUTO_START, enabled).apply();
    }

    public boolean isProxyEnabled() {
        return prefs.getBoolean(KEY_PROXY_ENABLED, true);
    }

    public void setProxyEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_PROXY_ENABLED, enabled).apply();
    }

    @NonNull
    public String getSubscriptionUrl() {
        return prefs.getString(KEY_SUB_URL, "");
    }

    public long getLastUpdatedMs() {
        return prefs.getLong(KEY_LAST_UPDATED, 0L);
    }

    @NonNull
    public String getDiagnosticSummary() {
        if (isRunning()) {
            return "127.0.0.1:" + activeMixedPort;
        }
        return getRecentLogError();
    }

    @NonNull
    public String getUserConfigText() {
        if (!userConfigFile.exists()) {
            return "";
        }
        try (FileInputStream fis = new FileInputStream(userConfigFile);
             BufferedReader br = new BufferedReader(new InputStreamReader(fis, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
            return sb.toString();
        } catch (IOException e) {
            return "";
        }
    }

    @Nullable
    public String saveUserConfig(@Nullable String rawYaml) {
        String normalized = MihomoConfigProcessor.normalizeAndMaybeDecode(rawYaml);
        String err = MihomoConfigProcessor.validateYaml(normalized);
        if (err != null) {
            return err;
        }
        try {
            writeUtf8File(userConfigFile, normalized);
            prefs.edit()
                    .putBoolean(KEY_PROXY_ENABLED, true)
                    .putLong(KEY_LAST_UPDATED, System.currentTimeMillis())
                    .apply();
            return null;
        } catch (IOException e) {
            return "Failed to save config: " + e.getMessage();
        }
    }

    public void saveUserConfigAsync(@Nullable String rawYaml, @NonNull StartCallback cb) {
        ioExecutor.execute(() -> {
            String err = saveUserConfig(rawYaml);
            if (err != null) {
                postError(cb, err);
                return;
            }
            startAsync(cb);
        });
    }

    public boolean isRunning() {
        Process p = process;
        return p != null && p.isAlive() && activeMixedPort > 0 && activeCtrlPort > 0;
    }

    public boolean isStarting() {
        return starting;
    }

    public int getActiveProxyPort() {
        return isRunning() ? activeMixedPort : 0;
    }

    public void verifyHealthAndRecover(@Nullable StartCallback cb) {
        if (shuttingDown || !hasUserConfig() || !isProxyEnabled() || starting) {
            return;
        }
        if (!isRunning()) {
            startAsync(cb);
            return;
        }
        final int ctrlPort = activeCtrlPort;
        final String secret = activeSecret;
        ioExecutor.execute(() -> {
            boolean healthy = false;
            try {
                String ver = controllerRequest("GET", ctrlPort, secret, "/version", null);
                healthy = !TextUtils.isEmpty(ver);
            } catch (Exception ignored) {
            }
            if (!healthy && !shuttingDown && hasUserConfig() && isProxyEnabled() && !starting) {
                startAsync(cb);
            }
        });
    }

    public void startAsync(@Nullable StartCallback cb) {
        if (shuttingDown) {
            if (cb != null) {
                mainHandler.post(() -> cb.onError("Shutting down"));
            }
            return;
        }
        final long gen = lifecycleGen.incrementAndGet();
        executor.execute(() -> {
            if (shuttingDown || gen != lifecycleGen.get()) {
                return;
            }
            if (!hasUserConfig()) {
                postError(cb, "No proxy config imported");
                return;
            }
            starting = true;
            try {
                stopProcessInternal();
                reapStaleProcessFromPidFile();
                copyGeoAssetsIfMissing();

                if (gen != lifecycleGen.get()) {
                    return;
                }

                String userYaml = getUserConfigText();
                String validationErr = MihomoConfigProcessor.validateYaml(userYaml);
                if (validationErr != null) {
                    postError(cb, validationErr);
                    return;
                }

                int mixedPort = allocateFreeLoopbackPort();
                int ctrlPort = allocateFreeLoopbackPort();
                if (ctrlPort == mixedPort) {
                    ctrlPort = allocateFreeLoopbackPort();
                }
                String secret = UUID.randomUUID().toString().replace("-", "").substring(0, 16);

                String runtimeYaml = MihomoConfigProcessor.buildRuntimeConfig(userYaml, mixedPort, ctrlPort, secret);
                writeUtf8File(runtimeConfigFile, runtimeYaml);

                String nativeLibDir = appContext.getApplicationInfo().nativeLibraryDir;
                File bin = new File(nativeLibDir, "libmihomo.so");
                if (!bin.exists()) {
                    postError(cb, "libmihomo.so missing in " + nativeLibDir);
                    return;
                }

                synchronized (logRing) {
                    logRing.clear();
                }

                ProcessBuilder pb = new ProcessBuilder(
                        bin.getAbsolutePath(),
                        "-d", workDir.getAbsolutePath(),
                        "-f", runtimeConfigFile.getAbsolutePath()
                );
                pb.directory(workDir);
                pb.redirectErrorStream(true);
                pb.environment().put("GOMEMLIMIT", "48MiB");
                pb.environment().put("GOGC", "50");

                Process launched = pb.start();
                synchronized (lock) {
                    process = launched;
                }
                writePidFile(launched);
                startLogReader(launched);

                boolean ready = waitForCoreReady(launched, mixedPort, ctrlPort, secret, gen);
                if (gen != lifecycleGen.get()) {
                    stopProcessInternal();
                    return;
                }
                if (!ready) {
                    String errDetail = getRecentLogError();
                    stopProcessInternal();
                    clearWebViewProxySync();
                    postError(cb, TextUtils.isEmpty(errDetail) ? "Mihomo core failed to start" : errDetail);
                    return;
                }

                final int finalMixedPort = mixedPort;
                final int finalCtrlPort = ctrlPort;
                activeMixedPort = finalMixedPort;
                activeCtrlPort = finalCtrlPort;
                activeSecret = secret;
                setProxyEnabled(true);

                final String summary = fetchActiveNodeSummaryInternal(finalCtrlPort, secret);
                applyWebViewProxy(finalMixedPort, () -> {
                    if (gen != lifecycleGen.get()) {
                        return;
                    }
                    if (cb != null) {
                        cb.onSuccess(finalMixedPort, summary);
                    }
                });
            } catch (Exception e) {
                stopProcessInternal();
                clearWebViewProxySync();
                postError(cb, e.getMessage() != null ? e.getMessage() : "Start failed");
            } finally {
                starting = false;
            }
        });
    }

    public void stopAsync(@Nullable Runnable onStopped) {
        lifecycleGen.incrementAndGet();
        executor.execute(() -> {
            stopProcessInternal();
            reapStaleProcessFromPidFile();
            clearWebViewProxy(() -> {
                if (onStopped != null) {
                    onStopped.run();
                }
            });
        });
    }

    public void shutdown() {
        shuttingDown = true;
        lifecycleGen.incrementAndGet();
        stopProcessInternal();
        reapStaleProcessFromPidFile();
        clearWebViewProxySync();
        executor.shutdownNow();
        ioExecutor.shutdownNow();
    }

    public void closeAllConnectionsAsync() {
        if (!isRunning()) {
            return;
        }
        final int ctrlPort = activeCtrlPort;
        final String secret = activeSecret;
        ioExecutor.execute(() -> {
            try {
                controllerRequest("DELETE", ctrlPort, secret, "/connections", null);
            } catch (Exception ignored) {
            }
        });
    }

    public void downloadAndSaveSubscription(@NonNull String rawUrl, @NonNull StartCallback cb) {
        String trimmedUrl = rawUrl.trim();
        if (!trimmedUrl.startsWith("http://") && !trimmedUrl.startsWith("https://")) {
            mainHandler.post(() -> cb.onError("Invalid URL (must start with http:// or https://)"));
            return;
        }
        ioExecutor.execute(() -> {
            String downloaded = null;
            String lastErr = null;
            int proxyPort = getActiveProxyPort();

            if (proxyPort > 0) {
                try {
                    downloaded = httpGetText(trimmedUrl, proxyPort);
                } catch (Exception e) {
                    lastErr = e.getMessage();
                }
            }
            if (downloaded == null) {
                try {
                    downloaded = httpGetText(trimmedUrl, 0);
                } catch (Exception e) {
                    lastErr = e.getMessage();
                }
            }

            if (downloaded == null) {
                String msg = TextUtils.isEmpty(lastErr) ? "Failed to download subscription" : lastErr;
                mainHandler.post(() -> cb.onError(msg));
                return;
            }

            String saveErr = saveUserConfig(downloaded);
            if (saveErr != null) {
                mainHandler.post(() -> cb.onError(saveErr));
                return;
            }
            prefs.edit().putString(KEY_SUB_URL, trimmedUrl).apply();
            startAsync(cb);
        });
    }

    public void fetchProxyGroups(@NonNull GroupsCallback cb) {
        if (!isRunning()) {
            mainHandler.post(() -> cb.onError("Proxy is not running"));
            return;
        }
        final int ctrlPort = activeCtrlPort;
        final String secret = activeSecret;
        ioExecutor.execute(() -> {
            try {
                String json = controllerRequest("GET", ctrlPort, secret, "/proxies", null);
                JSONObject root = new JSONObject(json);
                JSONObject proxiesObj = root.optJSONObject("proxies");
                if (proxiesObj == null) {
                    mainHandler.post(() -> cb.onSuccess(Collections.emptyList()));
                    return;
                }

                List<ProxyGroupInfo> selectors = new ArrayList<>();
                List<ProxyGroupInfo> others = new ArrayList<>();
                ProxyGroupInfo globalGroup = null;

                Iterator<String> keys = proxiesObj.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    JSONObject obj = proxiesObj.optJSONObject(key);
                    if (obj == null) {
                        continue;
                    }
                    String type = obj.optString("type", "");
                    if (!"Selector".equals(type)
                            && !"URLTest".equals(type)
                            && !"Fallback".equals(type)
                            && !"LoadBalance".equals(type)) {
                        continue;
                    }
                    JSONArray allArr = obj.optJSONArray("all");
                    if (allArr == null || allArr.length() == 0) {
                        continue;
                    }
                    String now = obj.optString("now", "");
                    List<ProxyNodeInfo> nodeList = new ArrayList<>();
                    for (int i = 0; i < allArr.length(); i++) {
                        String nodeName = allArr.optString(i, "");
                        if (nodeName.isEmpty()) {
                            continue;
                        }
                        JSONObject nodeObj = proxiesObj.optJSONObject(nodeName);
                        String nodeType = nodeObj != null ? nodeObj.optString("type", "") : "";
                        int delay = extractLatestDelay(nodeObj);
                        nodeList.add(new ProxyNodeInfo(nodeName, nodeType, delay));
                    }
                    ProxyGroupInfo info = new ProxyGroupInfo(key, type, now, nodeList);
                    if ("GLOBAL".equals(key)) {
                        globalGroup = info;
                    } else if ("Selector".equals(type)) {
                        selectors.add(info);
                    } else {
                        others.add(info);
                    }
                }

                List<ProxyGroupInfo> ordered = new ArrayList<>(selectors);
                ordered.addAll(others);
                if (globalGroup != null) {
                    ordered.add(globalGroup);
                }
                mainHandler.post(() -> cb.onSuccess(ordered));
            } catch (Exception e) {
                String msg = e.getMessage() != null ? e.getMessage() : "Failed to load proxy groups";
                mainHandler.post(() -> cb.onError(msg));
            }
        });
    }

    public void selectNode(@NonNull String groupName, @NonNull String nodeName, @NonNull SimpleCallback cb) {
        if (!isRunning()) {
            mainHandler.post(() -> cb.onResult(false, "Proxy is not running"));
            return;
        }
        final int ctrlPort = activeCtrlPort;
        final String secret = activeSecret;
        ioExecutor.execute(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("name", nodeName);
                String path = "/proxies/" + encodePathSegment(groupName);
                controllerRequest("PUT", ctrlPort, secret, path, body.toString());
                try {
                    controllerRequest("DELETE", ctrlPort, secret, "/connections", null);
                } catch (Exception ignored) {
                }
                mainHandler.post(() -> cb.onResult(true, null));
            } catch (Exception e) {
                mainHandler.post(() -> cb.onResult(false, e.getMessage()));
            }
        });
    }

    public void testGroupDelay(@NonNull String groupName, @NonNull DelayMapCallback cb) {
        if (!isRunning()) {
            mainHandler.post(() -> cb.onResult(Collections.emptyMap(), "Proxy is not running"));
            return;
        }
        final int ctrlPort = activeCtrlPort;
        final String secret = activeSecret;
        ioExecutor.execute(() -> {
            try {
                String path = "/group/" + encodePathSegment(groupName)
                        + "/delay?timeout=5000&url=" + URLEncoder.encode(DELAY_TEST_URL, "UTF-8");
                String resp = controllerRequest("GET", ctrlPort, secret, path, null);
                JSONObject obj = new JSONObject(resp);
                Map<String, Integer> result = new HashMap<>();
                Iterator<String> keys = obj.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    int val = obj.optInt(k, -1);
                    result.put(k, val > 0 ? val : -1);
                }
                mainHandler.post(() -> cb.onResult(result, null));
            } catch (Exception e) {
                mainHandler.post(() -> cb.onResult(Collections.emptyMap(), e.getMessage()));
            }
        });
    }

    @Nullable
    private String fetchActiveNodeSummaryInternal(int ctrlPort, String secret) {
        try {
            String json = controllerRequest("GET", ctrlPort, secret, "/proxies", null);
            JSONObject root = new JSONObject(json);
            JSONObject proxiesObj = root.optJSONObject("proxies");
            if (proxiesObj == null) {
                return null;
            }
            Iterator<String> keys = proxiesObj.keys();
            String fallbackNow = null;
            while (keys.hasNext()) {
                String key = keys.next();
                if ("GLOBAL".equals(key)) {
                    continue;
                }
                JSONObject obj = proxiesObj.optJSONObject(key);
                if (obj != null && "Selector".equals(obj.optString("type", ""))) {
                    String now = obj.optString("now", "");
                    if (!TextUtils.isEmpty(now)) {
                        return now;
                    }
                }
                if (fallbackNow == null && obj != null && "URLTest".equals(obj.optString("type", ""))) {
                    String now = obj.optString("now", "");
                    if (!TextUtils.isEmpty(now)) {
                        fallbackNow = now;
                    }
                }
            }
            return fallbackNow;
        } catch (Exception e) {
            return null;
        }
    }

    private static int extractLatestDelay(@Nullable JSONObject nodeObj) {
        if (nodeObj == null) {
            return 0;
        }
        JSONArray history = nodeObj.optJSONArray("history");
        if (history == null || history.length() == 0) {
            return 0; // untested
        }
        JSONObject last = history.optJSONObject(history.length() - 1);
        if (last == null) {
            return 0;
        }
        int delay = last.optInt("delay", 0);
        return delay > 0 ? delay : -1;
    }

    private void applyWebViewProxy(int port, @NonNull Runnable onApplied) {
        mainHandler.post(() -> {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
                ProxyConfig config = new ProxyConfig.Builder()
                        .addProxyRule("http://127.0.0.1:" + port)
                        .addBypassRule("localhost")
                        .addBypassRule("127.0.0.1")
                        .addBypassRule("<local>")
                        .build();
                ProxyController.getInstance().setProxyOverride(
                        config,
                        ContextCompat.getMainExecutor(appContext),
                        onApplied
                );
            } else {
                onApplied.run();
            }
        });
    }

    private void clearWebViewProxy(@NonNull Runnable onCleared) {
        mainHandler.post(() -> {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
                ProxyController.getInstance().clearProxyOverride(
                        ContextCompat.getMainExecutor(appContext),
                        onCleared
                );
            } else {
                onCleared.run();
            }
        });
    }

    private void clearWebViewProxySync() {
        mainHandler.post(() -> {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
                ProxyController.getInstance().clearProxyOverride(
                        ContextCompat.getMainExecutor(appContext),
                        () -> {}
                );
            }
        });
    }

    private void stopProcessInternal() {
        activeMixedPort = 0;
        activeCtrlPort = 0;
        activeSecret = "";
        Process p;
        synchronized (lock) {
            p = process;
            process = null;
        }
        if (p != null) {
            try {
                p.destroy();
                Thread.sleep(120L);
            } catch (Exception ignored) {
            }
            if (p.isAlive()) {
                try {
                    p.destroyForcibly();
                } catch (Exception ignored) {
                }
            }
        }
        if (pidFile.exists()) {
            //noinspection ResultOfMethodCallIgnored
            pidFile.delete();
        }
    }

    private void writePidFile(@NonNull Process launched) {
        int pid = extractPid(launched);
        if (pid > 0) {
            try {
                writeUtf8File(pidFile, String.valueOf(pid));
            } catch (IOException ignored) {
            }
        }
    }

    private static int extractPid(@NonNull Process p) {
        try {
            Field f = p.getClass().getDeclaredField("pid");
            f.setAccessible(true);
            return f.getInt(p);
        } catch (Exception ignored) {
        }
        Matcher m = PROC_TOSTRING_PID_PATTERN.matcher(p.toString());
        if (m.find()) {
            try {
                return Integer.parseInt(m.group(1));
            } catch (NumberFormatException ignored) {
            }
        }
        return -1;
    }

    private void reapStaleProcessFromPidFile() {
        if (!pidFile.exists()) {
            return;
        }
        try {
            String raw = readSmallFileUtf8(pidFile).trim();
            int pid = Integer.parseInt(raw);
            if (pid > 0 && isPidMihomo(pid)) {
                android.os.Process.sendSignal(pid, 15); // SIGTERM
                long waitUntil = System.currentTimeMillis() + 260L;
                while (System.currentTimeMillis() < waitUntil && isPidMihomo(pid)) {
                    try {
                        Thread.sleep(40L);
                    } catch (InterruptedException ignored) {
                        break;
                    }
                }
                if (isPidMihomo(pid)) {
                    android.os.Process.sendSignal(pid, 9); // SIGKILL
                }
            }
        } catch (Exception ignored) {
        } finally {
            //noinspection ResultOfMethodCallIgnored
            pidFile.delete();
        }
    }

    private static boolean isPidMihomo(int pid) {
        File cmdline = new File("/proc/" + pid + "/cmdline");
        if (!cmdline.exists()) {
            return false;
        }
        try {
            String cmd = readSmallFileUtf8(cmdline);
            return cmd.contains("libmihomo.so");
        } catch (IOException e) {
            return false;
        }
    }

    private static String readSmallFileUtf8(File file) throws IOException {
        try (FileInputStream fis = new FileInputStream(file)) {
            byte[] buf = new byte[256];
            int n = fis.read(buf);
            return n > 0 ? new String(buf, 0, n, StandardCharsets.UTF_8) : "";
        }
    }

    private boolean waitForCoreReady(Process launched, int mixedPort, int ctrlPort, String secret, long gen) {
        long deadline = System.currentTimeMillis() + 5500L;
        while (System.currentTimeMillis() < deadline && !shuttingDown && gen == lifecycleGen.get()) {
            if (!launched.isAlive()) {
                return false;
            }
            if (isTcpOpen(mixedPort)) {
                try {
                    String ver = controllerRequest("GET", ctrlPort, secret, "/version", null);
                    if (!TextUtils.isEmpty(ver)) {
                        return true;
                    }
                } catch (Exception ignored) {
                }
            }
            try {
                Thread.sleep(80L);
            } catch (InterruptedException e) {
                return false;
            }
        }
        return false;
    }

    private static boolean isTcpOpen(int port) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", port), 150);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private void startLogReader(Process launched) {
        Thread t = new Thread(() -> {
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(launched.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    synchronized (logRing) {
                        if (logRing.size() >= 25) {
                            logRing.removeFirst();
                        }
                        logRing.addLast(line);
                    }
                }
            } catch (IOException ignored) {
            }
        }, "MihomoLogReader");
        t.setDaemon(true);
        t.start();
    }

    private String getRecentLogError() {
        synchronized (logRing) {
            for (int i = logRing.size() - 1; i >= 0; i--) {
                String line = logRing.get(i);
                String low = line.toLowerCase();
                if (low.contains("error") || low.contains("fatal") || low.contains("failed")) {
                    return line;
                }
            }
            return logRing.isEmpty() ? "" : logRing.getLast();
        }
    }

    private void copyGeoAssetsIfMissing() throws IOException {
        copyAssetIfMissing(ASSET_COUNTRY_MMDB, new File(workDir, "Country.mmdb"));
        copyAssetIfMissing(ASSET_GEOIP_METADB, new File(workDir, "geoip.metadb"));
    }

    private void copyAssetIfMissing(String assetPath, File dst) throws IOException {
        if (dst.exists() && dst.length() > 0) {
            return;
        }
        try (InputStream in = appContext.getAssets().open(assetPath);
             OutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            out.flush();
        }
    }

    private static int allocateFreeLoopbackPort() throws IOException {
        try (ServerSocket ss = new ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))) {
            ss.setReuseAddress(true);
            return ss.getLocalPort();
        }
    }

    private static void writeUtf8File(File file, String content) throws IOException {
        try (FileOutputStream fos = new FileOutputStream(file)) {
            fos.write(content.getBytes(StandardCharsets.UTF_8));
            fos.flush();
        }
    }

    private String httpGetText(String urlStr, int proxyPort) throws IOException {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            if (proxyPort > 0) {
                Proxy p = new Proxy(Proxy.Type.HTTP, new InetSocketAddress("127.0.0.1", proxyPort));
                conn = (HttpURLConnection) url.openConnection(p);
            } else {
                conn = (HttpURLConnection) url.openConnection();
            }
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "clash.meta/1.19.34");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code);
            }
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    sb.append(line).append('\n');
                }
            }
            return sb.toString();
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private String controllerRequest(String method, int ctrlPort, String secret, String path, @Nullable String jsonBody)
            throws IOException {
        HttpURLConnection conn = null;
        try {
            URL url = new URL("http://127.0.0.1:" + ctrlPort + path);
            conn = (HttpURLConnection) url.openConnection(Proxy.NO_PROXY);
            conn.setRequestMethod(method);
            conn.setConnectTimeout(3000);
            conn.setReadTimeout(8000);
            conn.setRequestProperty("Authorization", "Bearer " + secret);
            if (jsonBody != null) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json");
                byte[] bytes = jsonBody.getBytes(StandardCharsets.UTF_8);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(bytes);
                    os.flush();
                }
            }
            int code = conn.getResponseCode();
            InputStream stream = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            StringBuilder sb = new StringBuilder();
            if (stream != null) {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        sb.append(line);
                    }
                }
            }
            if (code < 200 || code >= 300) {
                throw new IOException("Controller HTTP " + code + (sb.length() > 0 ? (": " + sb) : ""));
            }
            return sb.toString();
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static String encodePathSegment(String raw) {
        try {
            return URLEncoder.encode(raw, "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            return raw;
        }
    }

    private void postError(@Nullable StartCallback cb, @NonNull String message) {
        if (cb != null) {
            mainHandler.post(() -> cb.onError(message));
        }
    }
}
