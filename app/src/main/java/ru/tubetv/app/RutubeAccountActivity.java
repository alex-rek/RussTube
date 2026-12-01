package ru.tubetv.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.HttpAuthHandler;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceError;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/** The account owner signs in on RUTUBE's own page; RussTube never reads credentials. */
public final class RutubeAccountActivity extends Activity {
    private static final String ACCOUNT_PAGE = "https://rutube.ru/my/";
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final RutubeLoginProxy loginProxy = new RutubeLoginProxy();
    private WebView web;
    private TextView status;
    private TextView site;
    private TextView check;
    private TextView signOut;
    private TextView openPage;
    private TextView proxyMode;
    private TextView httpProxySettings;
    private boolean editingWebInput;

    @Override protected void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(TvAppearancePreferences.background(this));
        root.setPadding(dp(12), dp(12), dp(12), dp(8));

        TextView title = label("Аккаунт RUTUBE", 22);
        root.addView(title);
        status = label("Откройте страницу входа RUTUBE и войдите в аккаунт.", 15);
        status.setTextColor(TvAppearancePreferences.secondary(this));
        root.addView(status);
        site = label("Сайт: rutube.ru", 13);
        site.setTextColor(TvAppearancePreferences.secondary(this));
        root.addView(site);

        LinearLayout actions = new LinearLayout(this);
        if (!BuildConfig.MOBILE_VARIANT) {
            openPage = action("Управлять входом", this::focusAccountPage);
            actions.addView(openPage, new LinearLayout.LayoutParams(0, dp(52), 1));
        }
        check = action("Проверить вход", () -> verify(true));
        actions.addView(check, new LinearLayout.LayoutParams(0, dp(52), 1));
        signOut = action("Выйти", this::confirmSignOut);
        actions.addView(signOut, new LinearLayout.LayoutParams(0, dp(52), 1));
        TextView close = action("Закрыть", this::finish);
        actions.addView(close, new LinearLayout.LayoutParams(0, dp(52), 1));
        root.addView(actions);
        proxyMode = action("", this::chooseProxyMode);
        root.addView(proxyMode, new LinearLayout.LayoutParams(-1, dp(44)));
        httpProxySettings = action("Настроить HTTP-прокси для входа  ›", this::editHttpProxy);
        root.addView(httpProxySettings, new LinearLayout.LayoutParams(-1, dp(44)));
        TextView proxyHint = label("Прокси для поиска, подборок и видео RUTUBE настраивается отдельно в разделе «Сеть».", 12);
        proxyHint.setTextColor(TvAppearancePreferences.secondary(this));
        root.addView(proxyHint);
        if (!BuildConfig.MOBILE_VARIANT) {
            TextView hint = label("Пульт: «Управлять входом» → стрелки для выбора, OK для открытия и ввода, Назад для возврата к кнопкам.", 12);
            hint.setTextColor(TvAppearancePreferences.secondary(this));
            root.addView(hint);
        }
        updateProxyControls();
        updateStatus();

        try { web = new WebView(this); }
        catch (RuntimeException unavailable) {
            status.setText("На устройстве нет компонента для входа через сайт RUTUBE.");
            setContentView(root);
            return;
        }
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        CookieManager.getInstance().setAcceptCookie(true);
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                if (!BuildConfig.MOBILE_VARIANT) {
                    editingWebInput = false;
                    view.evaluateJavascript(RutubeTvWebNavigation.FOCUS_STYLE, null);
                    if (view.hasFocus()) view.evaluateJavascript(
                            RutubeTvWebNavigation.focusFirst(), null);
                }
            }
            @Override public void onPageStarted(WebView view, String url,
                                                android.graphics.Bitmap favicon) {
                String host = Uri.parse(url).getHost();
                site.setText("Сайт: " + (host == null ? "" : host));
            }
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return !"https".equalsIgnoreCase(request.getUrl().getScheme());
            }
            @Override public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return !url.startsWith("https://");
            }
            @Override public void onReceivedHttpAuthRequest(WebView view, HttpAuthHandler handler,
                                                            String host, String realm) {
                NetworkProxy.Config proxy = RutubeLoginProxy.config(RutubeAccountActivity.this);
                if (RutubeLoginProxy.matchesHttpProxyAuth(proxy, host)) {
                    handler.proceed(proxy.user, proxy.password);
                } else handler.cancel();
            }
            @Override public void onReceivedError(WebView view, WebResourceRequest request,
                                                  WebResourceError error) {
                if (!request.isForMainFrame()) return;
                status.setText("Страница входа не загрузилась: "
                        + error.getDescription() + ". Проверьте соединение и прокси входа.");
            }
        });
        if (!BuildConfig.MOBILE_VARIANT) {
            web.setFocusable(true);
            web.setFocusableInTouchMode(true);
        }
        root.addView(web, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        loadAccountPage();
        if (openPage != null) openPage.requestFocus();
        else check.requestFocus();
    }

    private void focusAccountPage() {
        if (web == null) return;
        editingWebInput = false;
        web.requestFocus();
        web.evaluateJavascript(RutubeTvWebNavigation.focusFirst(), null);
    }

    private void moveAccountPageFocus(int keyCode) {
        if (web == null) return;
        web.evaluateJavascript(RutubeTvWebNavigation.move(keyCode), result -> {
            if (web == null || !web.hasFocus()) return;
            if ("\"exit\"".equals(result)) {
                if (openPage != null) openPage.requestFocus();
            } else if ("\"scrollDown\"".equals(result)) {
                web.scrollBy(0, dp(220));
            } else if ("\"scrollUp\"".equals(result)) {
                web.scrollBy(0, -dp(220));
            }
        });
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (!BuildConfig.MOBILE_VARIANT && web != null && web.hasFocus()
                && !editingWebInput) {
            if (RutubeTvWebNavigation.isDirection(event.getKeyCode())) {
                if (event.getAction() == KeyEvent.ACTION_DOWN)
                    moveAccountPageFocus(event.getKeyCode());
                return true;
            }
            if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_CENTER
                    || event.getKeyCode() == KeyEvent.KEYCODE_ENTER) {
                if (event.getAction() == KeyEvent.ACTION_DOWN) {
                    web.evaluateJavascript(RutubeTvWebNavigation.activate(),
                            this::activateWebElement);
                }
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    private void activateWebElement(String result) {
        if (web == null || !web.hasFocus() || result == null || !result.startsWith("{"))
            return;
        try {
            JSONObject target = new JSONObject(result);
            if (!"input".equals(target.optString("kind"))) return;
            double x = target.getDouble("x"), y = target.getDouble("y");
            if (!Double.isFinite(x) || !Double.isFinite(y)
                    || x < 0 || x > 1 || y < 0 || y > 1) return;
            WebView page = web;
            page.requestFocusFromTouch();
            long now = android.os.SystemClock.uptimeMillis();
            float touchX = (float) (x * page.getWidth());
            float touchY = (float) (y * page.getHeight());
            MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN,
                    touchX, touchY, 0);
            MotionEvent up = MotionEvent.obtain(now, now + 40, MotionEvent.ACTION_UP,
                    touchX, touchY, 0);
            page.dispatchTouchEvent(down);
            page.dispatchTouchEvent(up);
            down.recycle();
            up.recycle();
            editingWebInput = true;
            page.postDelayed(() -> {
                if (web == page && page.hasFocus())
                    ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                            .showSoftInput(page, InputMethodManager.SHOW_IMPLICIT);
            }, 120);
        } catch (Exception ignored) {
            // The page may have changed between focus and activation.
        }
    }

    private void loadAccountPage() {
        loginProxy.prepare(this, () -> {
            if (!isFinishing() && !isDestroyed() && web != null) web.loadUrl(ACCOUNT_PAGE);
        }, message -> status.setText(message));
    }

    private void updateProxyControls() {
        RutubeLoginProxy.Mode mode = RutubeLoginProxy.mode(this);
        proxyMode.setText("Прокси входа: " + (mode == RutubeLoginProxy.Mode.DIRECT
                ? "без прокси" : mode == RutubeLoginProxy.Mode.SHARED
                ? "общий" : "отдельный HTTP") + "  ›");
        httpProxySettings.setVisibility(mode == RutubeLoginProxy.Mode.HTTP
                ? View.VISIBLE : View.GONE);
    }

    private void chooseProxyMode() {
        String[] choices = {"Без прокси", "Общий прокси из раздела «Сеть»",
                "Отдельный HTTP-прокси"};
        new AlertDialog.Builder(this).setTitle("Прокси для входа RUTUBE")
                .setSingleChoiceItems(choices, RutubeLoginProxy.mode(this).ordinal(),
                        (dialog, which) -> {
                            dialog.dismiss();
                            RutubeLoginProxy.Mode selected = RutubeLoginProxy.Mode.values()[which];
                            if (selected == RutubeLoginProxy.Mode.HTTP
                                    && RutubeLoginProxy.httpConfig(this).type
                                    == java.net.Proxy.Type.DIRECT) {
                                editHttpProxy();
                                return;
                            }
                            RutubeLoginProxy.setMode(this, selected);
                            updateProxyControls();
                            if (web != null) loadAccountPage();
                        })
                .setNegativeButton("Отмена", null).show();
    }

    private void editHttpProxy() {
        NetworkProxy.Config current = RutubeLoginProxy.httpConfig(this);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(8), dp(20), dp(8));
        EditText host = proxyInput("Адрес", current.host, InputType.TYPE_CLASS_TEXT);
        EditText port = proxyInput("Порт", current.port == 0 ? "" : String.valueOf(current.port),
                InputType.TYPE_CLASS_NUMBER);
        EditText user = proxyInput("Логин", current.user, InputType.TYPE_CLASS_TEXT);
        EditText password = proxyInput("Пароль", current.password,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        for (EditText field : new EditText[]{host, port, user, password})
            form.addView(field, new LinearLayout.LayoutParams(-1, dp(52)));
        new AlertDialog.Builder(this).setTitle("HTTP-прокси только для входа")
                .setView(form).setNegativeButton("Отмена", null)
                .setPositiveButton("Сохранить", (dialog, which) -> {
                    try {
                        RutubeLoginProxy.saveHttpConfig(this, host.getText().toString(),
                                Integer.parseInt(port.getText().toString().trim()),
                                user.getText().toString(), password.getText().toString());
                        RutubeLoginProxy.setMode(this, RutubeLoginProxy.Mode.HTTP);
                        updateProxyControls();
                        if (web != null) loadAccountPage();
                    } catch (Exception error) {
                        status.setText("Не удалось сохранить HTTP-прокси: " + error.getMessage());
                    }
                }).show();
    }

    private EditText proxyInput(String hint, String value, int type) {
        EditText field = new EditText(this);
        field.setSingleLine(true);
        field.setHint(hint);
        field.setInputType(type);
        field.setText(value);
        return field;
    }

    private void verify(boolean closeOnSuccess) {
        check.setEnabled(false);
        status.setText("Проверяем вход на RUTUBE…");
        worker.execute(() -> {
            String name = null;
            String error = null;
            try { name = RutubeAccountSession.verify(this); }
            catch (Exception failure) { error = failure.getMessage(); }
            String profileName = name;
            String message = error;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                check.setEnabled(true);
                if (message != null) status.setText("Не удалось проверить вход: " + message);
                else if (profileName == null || profileName.isEmpty())
                    status.setText("Вход ещё не завершён. Войдите на странице RUTUBE ниже.");
                else {
                    updateStatus();
                    Toast.makeText(this, "Вход выполнен: " + profileName, Toast.LENGTH_SHORT).show();
                    if (closeOnSuccess) finish();
                }
            });
        });
    }

    private void confirmSignOut() {
        new AlertDialog.Builder(this).setTitle("Выйти из RUTUBE?")
                .setMessage("Локальные подписки и избранное RussTube сохранятся.")
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Выйти", (dialog, which) -> {
                    if (web != null) {
                        web.loadUrl("about:blank");
                        web.clearHistory();
                        web.clearCache(true);
                    }
                    RutubeAccountSession.signOut(this, () -> runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        updateStatus();
                        if (web != null) web.loadUrl(ACCOUNT_PAGE);
                    }));
                }).show();
    }

    private void updateStatus() {
        String name = RutubeAccountSession.savedName(this);
        status.setText(name.isEmpty() ? "Войдите на странице RUTUBE и нажмите «Проверить вход»."
                : "Вход выполнен: " + name);
        signOut.setVisibility(name.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private TextView action(String text, Runnable click) {
        TextView row = label(text, 15);
        row.setGravity(Gravity.CENTER);
        row.setFocusable(true);
        row.setBackgroundColor(TvAppearancePreferences.panelSurface(this));
        row.setOnClickListener(v -> click.run());
        row.setOnFocusChangeListener((v, focused) -> row.setBackgroundColor(focused
                ? TvAppearancePreferences.focus(this) : TvAppearancePreferences.panelSurface(this)));
        return row;
    }

    private TextView label(String text, int size) {
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextSize(size);
        label.setTextColor(TvAppearancePreferences.text(this));
        label.setPadding(dp(8), dp(5), dp(8), dp(5));
        return label;
    }

    @Override public void onBackPressed() {
        if (!BuildConfig.MOBILE_VARIANT && web != null && web.hasFocus()
                && openPage != null) {
            editingWebInput = false;
            ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                    .hideSoftInputFromWindow(web.getWindowToken(), 0);
            openPage.requestFocus();
        } else if (web != null && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    @Override protected void onDestroy() {
        worker.shutdownNow();
        if (web != null) {
            web.stopLoading();
            web.destroy();
            web = null;
        }
        loginProxy.clear(this);
        super.onDestroy();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
