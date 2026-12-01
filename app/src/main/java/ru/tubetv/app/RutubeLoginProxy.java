package ru.tubetv.app;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;

import androidx.webkit.ProxyConfig;
import androidx.webkit.ProxyController;
import androidx.webkit.WebViewFeature;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.util.Locale;

/** WebView has its own network stack and does not use NetworkProxy's ProxySelector. */
final class RutubeLoginProxy {
    private static final String PREFS = "rutube_login_proxy";
    private static final String USE_COMMON_PROXY = "use_common_proxy";
    private static final String PASSWORD = "password_v1";
    enum Mode { DIRECT, SHARED, HTTP }
    interface FailureHandler { void onFailure(String message); }

    private boolean overrideRequested;

    void prepare(Activity activity, Runnable ready, FailureHandler failure) {
        NetworkProxy.Config config = config(activity);
        boolean useProxy = config.type != Proxy.Type.DIRECT;
        if (mode(activity) == Mode.HTTP && !useProxy) {
            failure.onFailure("Сначала настройте HTTP-прокси для входа RUTUBE.");
            return;
        }
        if (useProxy && config.type == Proxy.Type.SOCKS && !config.user.isEmpty()) {
            failure.onFailure("WebView не поддерживает вход через SOCKS5 с логином. "
                    + "Используйте HTTP-прокси или системный прокси для страницы входа.");
            return;
        }
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            if (useProxy) failure.onFailure("WebView на этом устройстве не поддерживает прокси. "
                    + "Для входа настройте системный прокси или обновите Android WebView.");
            else ready.run();
            return;
        }
        try {
            ProxyController controller = ProxyController.getInstance();
            if (!useProxy) {
                overrideRequested = false;
                controller.clearProxyOverride(activity::runOnUiThread, ready);
                return;
            }
            ProxyConfig proxy = new ProxyConfig.Builder()
                    .addProxyRule(proxyRule(config)).build();
            overrideRequested = true;
            // The override affects all WebViews in this process. Load only after it is applied.
            controller.setProxyOverride(proxy, activity::runOnUiThread, ready);
        } catch (RuntimeException error) {
            overrideRequested = false;
            failure.onFailure("Не удалось настроить прокси для страницы входа RUTUBE: "
                    + error.getClass().getSimpleName());
        }
    }

    static Mode mode(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, 0);
        String value = prefs.getString("mode", null);
        if (value == null) return prefs.getBoolean(USE_COMMON_PROXY, false)
                ? Mode.SHARED : Mode.DIRECT;
        try { return Mode.valueOf(value); }
        catch (IllegalArgumentException ignored) { return Mode.DIRECT; }
    }

    static void setMode(Context context, Mode mode) {
        context.getSharedPreferences(PREFS, 0).edit()
                .putString("mode", mode.name()).remove(USE_COMMON_PROXY).apply();
    }

    static NetworkProxy.Config config(Context context) {
        Mode mode = mode(context);
        return selectConfig(mode,
                mode == Mode.SHARED ? NetworkProxy.load(context) : null,
                mode == Mode.HTTP ? httpConfig(context) : null,
                NetworkProxy.isSourceEnabled(context, "RUTUBE"));
    }

    static NetworkProxy.Config selectConfig(Mode mode, NetworkProxy.Config shared,
                                             NetworkProxy.Config http, boolean sourceEnabled) {
        if (mode == Mode.HTTP) return http;
        if (mode == Mode.SHARED && shouldUseCommonProxy(true, shared, sourceEnabled))
            return shared;
        return new NetworkProxy.Config(Proxy.Type.DIRECT, "", 0, "", "");
    }

    static HttpURLConnection openConnection(Context context, String address)
            throws IOException {
        NetworkProxy.Config config = config(context);
        if (mode(context) == Mode.HTTP && config.type == Proxy.Type.DIRECT)
            throw new IOException("HTTP-прокси входа не настроен");
        return NetworkProxy.openConnectionWithConfig(config, address);
    }

    static NetworkProxy.Config httpConfig(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, 0);
        String host = prefs.getString("host", "").trim();
        int port = prefs.getInt("port", 0);
        if (!validHost(host) || port < 1 || port > 65535)
            return new NetworkProxy.Config(Proxy.Type.DIRECT, "", 0, "", "");
        String encrypted = prefs.getString(PASSWORD, "");
        String password = "";
        if (!encrypted.isEmpty()) try { password = NetworkProxy.decryptPassword(encrypted); }
        catch (Exception ignored) { }
        return new NetworkProxy.Config(Proxy.Type.HTTP, host, port,
                prefs.getString("user", "").trim(), password);
    }

    static void saveHttpConfig(Context context, String host, int port,
                               String user, String password) {
        host = host.trim();
        if (!validHost(host) || port < 1 || port > 65535)
            throw new IllegalArgumentException("Укажите адрес и порт HTTP-прокси");
        String encrypted;
        try { encrypted = password.isEmpty() ? "" : NetworkProxy.encryptPassword(password); }
        catch (Exception error) {
            throw new IllegalStateException("Не удалось защитить пароль прокси", error);
        }
        context.getSharedPreferences(PREFS, 0).edit()
                .putString("host", host).putInt("port", port)
                .putString("user", user.trim()).putString(PASSWORD, encrypted).apply();
    }

    static boolean validHost(String host) {
        return host != null && host.matches("[A-Za-z0-9.:-]{1,255}");
    }

    static boolean shouldUseCommonProxy(boolean selected, NetworkProxy.Config config,
                                        boolean sourceEnabled) {
        return selected && sourceEnabled && config != null
                && config.type != Proxy.Type.DIRECT;
    }

    void clear(Activity activity) {
        if (!overrideRequested
                || !WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) return;
        overrideRequested = false;
        try {
            ProxyController.getInstance().clearProxyOverride(activity::runOnUiThread, () -> { });
        } catch (RuntimeException ignored) { }
    }

    static String proxyRule(NetworkProxy.Config config) {
        String scheme = config.type == Proxy.Type.SOCKS ? "socks://" : "http://";
        String host = config.host;
        if (host.contains(":") && !host.startsWith("[")) host = "[" + host + "]";
        return scheme + host + ":" + config.port;
    }

    static boolean matchesHttpProxyAuth(NetworkProxy.Config config, String host) {
        return config.type == Proxy.Type.HTTP && !config.user.isEmpty()
                && host != null && host.toLowerCase(Locale.ROOT)
                .equals(config.host.toLowerCase(Locale.ROOT));
    }
}
