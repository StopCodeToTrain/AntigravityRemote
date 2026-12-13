package com.antigravity.remote;

import android.text.TextUtils;
import android.util.Base64;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Validates user-supplied Clash/Mihomo YAML configs and builds a safe,
 * non-root Android runtime configuration with isolated loopback ports.
 */
public final class MihomoConfigProcessor {

    private static final Pattern TOP_LEVEL_KEY_PATTERN = Pattern.compile("^([A-Za-z0-9_.-]+)\\s*:.*$");

    private static final Set<String> STRIPPED_TOP_KEYS = new HashSet<>(Arrays.asList(
            "port",
            "socks-port",
            "redir-port",
            "tproxy-port",
            "mixed-port",
            "allow-lan",
            "bind-address",
            "external-controller",
            "external-controller-unix",
            "external-controller-tls",
            "external-ui",
            "secret",
            "tun",
            "ebpf",
            "geo-auto-update",
            "profile",
            "find-process-mode",
            "iptables",
            "log-level"
    ));

    private MihomoConfigProcessor() {
    }

    /**
     * Normalizes raw subscription/file text, decoding Base64 automatically if the
     * subscription returned a Base64-encoded Clash YAML document.
     */
    @NonNull
    public static String normalizeAndMaybeDecode(@Nullable String raw) {
        if (raw == null) {
            return "";
        }
        String text = raw.replace("\uFEFF", "").replace("\r\n", "\n").replace("\r", "\n").trim();
        if (text.isEmpty()) {
            return "";
        }
        if (!hasProxiesSection(text) && !text.contains("\n") && !text.contains(":") && text.length() > 32) {
            try {
                byte[] decoded = Base64.decode(text, Base64.DEFAULT);
                String candidate = new String(decoded, StandardCharsets.UTF_8)
                        .replace("\uFEFF", "")
                        .replace("\r\n", "\n")
                        .replace("\r", "\n")
                        .trim();
                if (hasProxiesSection(candidate)) {
                    return candidate;
                }
            } catch (IllegalArgumentException ignored) {
                // Not valid base64.
            }
        }
        return text;
    }

    /**
     * Returns null if valid, or a user-facing error detail if invalid.
     */
    @Nullable
    public static String validateYaml(@Nullable String raw) {
        String text = normalizeAndMaybeDecode(raw);
        if (TextUtils.isEmpty(text)) {
            return "Config is empty";
        }
        String lowerHead = text.substring(0, Math.min(256, text.length())).toLowerCase();
        if (lowerHead.contains("<!doctype") || lowerHead.contains("<html")) {
            return "Subscription returned an HTML page instead of Clash YAML";
        }
        if (!hasProxiesSection(text)) {
            return "Missing top-level 'proxies:' or 'proxy-providers:' section";
        }
        return null;
    }

    private static boolean hasProxiesSection(String text) {
        String[] lines = text.split("\n");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            if (!Character.isWhitespace(line.charAt(0))) {
                Matcher m = TOP_LEVEL_KEY_PATTERN.matcher(line);
                if (m.matches()) {
                    String key = m.group(1);
                    if ("proxies".equals(key) || "proxy-providers".equals(key)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    @NonNull
    public static String buildRuntimeConfig(@NonNull String userYaml, int mixedPort, int ctrlPort, @NonNull String secret) {
        String normalized = normalizeAndMaybeDecode(userYaml);
        String[] lines = normalized.split("\n", -1);

        StringBuilder body = new StringBuilder();
        boolean skippingBlock = false;
        boolean inDnsBlock = false;

        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                if (!skippingBlock) {
                    body.append('\n');
                }
                continue;
            }
            if (trimmed.startsWith("#")) {
                if (!skippingBlock) {
                    body.append(line).append('\n');
                }
                continue;
            }

            boolean isIndented = Character.isWhitespace(line.charAt(0)) || line.startsWith("-");
            if (!isIndented) {
                Matcher m = TOP_LEVEL_KEY_PATTERN.matcher(line);
                if (m.matches()) {
                    String key = m.group(1);
                    if (STRIPPED_TOP_KEYS.contains(key)) {
                        skippingBlock = true;
                        inDnsBlock = false;
                        continue;
                    }
                    skippingBlock = false;
                    inDnsBlock = "dns".equals(key);
                } else {
                    skippingBlock = false;
                    inDnsBlock = false;
                }
                body.append(line).append('\n');
            } else {
                if (skippingBlock) {
                    continue;
                }
                if (inDnsBlock && trimmed.startsWith("listen:")) {
                    continue;
                }
                body.append(line).append('\n');
            }
        }

        StringBuilder header = new StringBuilder();
        header.append("mixed-port: ").append(mixedPort).append('\n');
        header.append("allow-lan: false\n");
        header.append("bind-address: \"127.0.0.1\"\n");
        header.append("external-controller: \"127.0.0.1:").append(ctrlPort).append("\"\n");
        header.append("secret: \"").append(secret).append("\"\n");
        header.append("geo-auto-update: false\n");
        header.append("log-level: warning\n");
        header.append("find-process-mode: off\n");
        header.append("tun:\n");
        header.append("  enable: false\n");
        header.append("profile:\n");
        header.append("  store-selected: true\n");
        header.append("  store-fake-ip: false\n\n");

        return header.toString() + body.toString();
    }
}
