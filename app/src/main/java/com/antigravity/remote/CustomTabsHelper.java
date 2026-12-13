package com.antigravity.remote;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.browser.customtabs.CustomTabColorSchemeParams;
import androidx.browser.customtabs.CustomTabsClient;
import androidx.browser.customtabs.CustomTabsIntent;

import java.util.Arrays;
import java.util.List;

/**
 * Helper to open URLs in Chrome Custom Tabs with a dark theme matching the app,
 * falling back to the system browser when no Custom Tabs provider is available.
 */
public final class CustomTabsHelper {

    private static final List<String> PREFERRED_PACKAGES = Arrays.asList(
            "com.android.chrome",
            "com.chrome.beta",
            "com.chrome.dev",
            "com.microsoft.emmx",
            "com.brave.browser"
    );

    private CustomTabsHelper() {
    }

    public static void openUrl(@NonNull Context context, @NonNull String url) {
        Uri uri = Uri.parse(url);

        int darkBg = Color.parseColor("#0B0D12");
        CustomTabColorSchemeParams darkParams = new CustomTabColorSchemeParams.Builder()
                .setToolbarColor(darkBg)
                .setNavigationBarColor(darkBg)
                .build();

        CustomTabsIntent customTabsIntent = new CustomTabsIntent.Builder()
                .setColorScheme(CustomTabsIntent.COLOR_SCHEME_DARK)
                .setDefaultColorSchemeParams(darkParams)
                .setShowTitle(true)
                .setUrlBarHidingEnabled(true)
                .build();

        String packageName = CustomTabsClient.getPackageName(context, PREFERRED_PACKAGES);
        if (packageName == null) {
            packageName = CustomTabsClient.getPackageName(context, null);
        }

        if (packageName != null) {
            customTabsIntent.intent.setPackage(packageName);
            try {
                customTabsIntent.launchUrl(context, uri);
                return;
            } catch (ActivityNotFoundException ignored) {
                // Fall through to generic ACTION_VIEW.
            }
        }

        try {
            Intent fallbackIntent = new Intent(Intent.ACTION_VIEW, uri);
            fallbackIntent.addCategory(Intent.CATEGORY_BROWSABLE);
            context.startActivity(fallbackIntent);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(context, R.string.no_browser_found, Toast.LENGTH_SHORT).show();
        }
    }
}
