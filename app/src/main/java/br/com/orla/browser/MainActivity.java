package br.com.orla.browser;

import android.app.*;
import android.content.*;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.*;
import android.text.TextUtils;
import android.view.View;
import android.widget.Toast;
import org.json.*;
import org.mozilla.geckoview.*;
import java.util.*;

public final class MainActivity extends Activity {
    static GeckoRuntime runtime;
    SharedPreferences prefs;
    final ArrayList<Tab> tabs = new ArrayList<>();
    Tab current;
    Toolbar ui;
    GeckoView web;
    Addons addons;
    Bookmarks bookmarks;
    WebPrompts prompts;
    boolean dark, fullscreen;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences("orla", MODE_PRIVATE);
        dark = isDark();
        setTheme(dark ? R.style.OrlaDark : R.style.Orla);
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0, this::back);
        }
        prompts = new WebPrompts(this);
        bookmarks = new Bookmarks(this, this::refresh, this::navigate);
        ui = new Toolbar(this);
        restore();
        if (saved == null && external(getIntent())) return;
        if (tabs.isEmpty()) newTab("");
        else select(tabs.get(Math.max(0, Math.min(tabs.size()-1, prefs.getInt("position", 0)))));
        // Draw the native start page before warming Gecko. A real navigation never waits for idle.
        if (web == null) ui.root.postOnAnimation(() -> ui.root.post(() -> {
            if (!isDestroyed() && !isFinishing()) ensureEngine();
        }));
    }

    void ensureEngine() {
        if (web != null) return;
        if (runtime == null) {
            runtime = GeckoRuntime.create(getApplicationContext(), new GeckoRuntimeSettings.Builder()
                    .preferredColorScheme(scheme()).remoteDebuggingEnabled(prefs.getBoolean("debug", false))
                    .build());
        }
        web = new GeckoView(this);
        web.setVisibility(View.GONE);
        ui.attachWeb();
        addons = new Addons(this, runtime, () -> current == null ? null : current.session,
                this::pendingSession, this::closeSession);
    }

    void extensions() { ensureEngine(); addons.show(); }

    boolean isDark() {
        int theme = prefs.getInt("theme", 0);
        return theme == 2 || theme == 0 && (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }
    int scheme() {
        return dark ? GeckoRuntimeSettings.COLOR_SCHEME_DARK : GeckoRuntimeSettings.COLOR_SCHEME_LIGHT;
    }
    void applyTheme() {
        if (dark == isDark()) return;
        dark = isDark();
        setTheme(dark ? R.style.OrlaDark : R.style.Orla);
        if (runtime != null) runtime.getSettings().setPreferredColorScheme(scheme());
        if (web != null) ((android.view.ViewGroup) web.getParent()).removeView(web);
        ui = new Toolbar(this);
        ui.renderTabs();
        refresh();
    }
    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        applyTheme();
        ui.renderTabs();
    }
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        external(intent);
    }
    private boolean external(Intent intent) {
        if (!Intent.ACTION_VIEW.equals(intent.getAction()) || !site(intent.getDataString())) return false;
        newTab(intent.getDataString());
        return true;
    }
    static boolean site(String url) {
        if (url == null) return false;
        Uri uri = Uri.parse(url);
        return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                && !TextUtils.isEmpty(uri.getHost());
    }
    static String destination(String value) {
        String q = value.trim();
        if (site(q) && !q.contains(" ")) return q;
        if (!q.matches(".*\\s.*") && q.matches("(?i)(localhost|[^/?#:]+\\.[^/?#:]+|\\[[0-9a-f:]+\\])(:[0-9]+)?([/?#].*)?"))
            return "https://" + q;
        return "https://duckduckgo.com/?q=" + Uri.encode(q);
    }
    void navigate(String url) {
        if (!site(url)) return;
        ensureEngine();
        ui.endInput();
        Tab tab = current;
        tab.setUrl(url);
        tab.title = "";
        tab.secure = false;
        tab.loading = true;
        if (tab.session == null || !tab.session.isOpen()) {
            tab.init();
            tab.session.open(runtime);
            attach(tab);
        }
        refresh();
        tab.session.loadUri(url);
    }
    void newTab(String url) {
        Tab tab = new Tab();
        tab.setUrl(url);
        tabs.add(tab);
        select(tab);
    }
    private GeckoSession pendingSession() {
        Tab tab = new Tab();
        tabs.add(tab);
        tab.init();
        // Gecko opens new-window sessions after receiving the delegate result.
        web.post(() -> {
            if (tabs.contains(tab) && tab.session != null && tab.session.isOpen()) select(tab);
            else if (tabs.remove(tab)) ui.renderTabs();
        });
        return tab.session;
    }
    private void closeSession(GeckoSession s) {
        for (Tab tab : tabs) if (tab.session == s) { close(tab); return; }
    }
    void close(Tab tab) {
        int index = tabs.indexOf(tab);
        if (index < 0) return;
        tabs.remove(index);
        if (current == tab) {
            if (tabs.isEmpty()) newTab("");
            else select(tabs.get(Math.min(index, tabs.size()-1)));
        } else ui.renderTabs();
        if (tab.session != null && tab.session.isOpen()) tab.session.close();
    }
    void select(Tab tab) {
        ui.endInput();
        if (current != null && current != tab && current.session != null && current.session.isOpen()) {
            current.session.setActive(false);
            runtime.getWebExtensionController().setTabActive(current.session, false);
        }
        current = tab;
        ui.renderTabs();
        if (!tab.url.isEmpty() && (tab.session == null || !tab.session.isOpen())) {
            navigate(tab.url);
            return;
        }
        attach(tab);
        refresh();
    }
    private void attach(Tab tab) {
        if (tab.session == null) {
            if (web != null) web.releaseSession();
        }
        else {
            web.setSession(tab.session);
            tab.session.setActive(true);
            runtime.getWebExtensionController().setTabActive(tab.session, true);
        }
        prompts.active(tab.session);
    }
    void reload() {
        if (current.session == null || !current.session.isOpen()) {
            if (!current.url.isEmpty()) navigate(current.url);
        } else if (current.loading) current.session.stop();
        else current.session.reload();
    }
    void toggleDesktop() {
        current.desktop = !current.desktop;
        if (current.session != null) {
            current.session.getSettings().setUserAgentMode(current.ua());
            current.session.getSettings().setViewportMode(current.viewport());
            current.session.reload();
        }
        refresh();
    }
    void refresh() { if (current != null) ui.update(); }
    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
    @Override public void onBackPressed() { back(); }
    void back() {
        if (ui.editing()) ui.endInput();
        else if (fullscreen) current.session.exitFullScreen();
        else if (current.back && current.session != null) current.session.goBack();
        else if (tabs.size() > 1) close(current);
        else moveTaskToBack(true);
    }
    private void restore() {
        try {
            JSONArray a = new JSONArray(prefs.getString("tabs", "[]"));
            for (int i=0; i<a.length(); i++) {
                JSONObject item = a.getJSONObject(i);
                Tab tab = new Tab();
                tab.setUrl(item.optString("url"));
                if (!site(tab.url) && !tab.url.isEmpty()) continue;
                tab.title = item.optString("title");
                tab.desktop = item.optBoolean("desktop", true);
                tabs.add(tab);
            }
        } catch (JSONException ignored) { tabs.clear(); }
    }
    private void save() {
        JSONArray a = new JSONArray();
        int selected = 0;
        for (Tab tab : tabs) {
            if (!site(tab.url) && !tab.url.isEmpty()) continue;
            if (tab == current) selected = a.length();
            try {
                a.put(new JSONObject().put("url", tab.url).put("title", tab.title).put("desktop", tab.desktop));
            } catch (JSONException ignored) { }
        }
        prefs.edit().putString("tabs", a.toString()).putInt("position", selected).apply();
    }
    @Override protected void onPause() { save(); super.onPause(); }
    @Override protected void onDestroy() {
        if (addons != null) addons.destroy();
        prompts.destroy();
        if (web != null) web.releaseSession();
        for (Tab t : tabs) if (t.session != null && t.session.isOpen()) t.session.close();
        tabs.clear();
        super.onDestroy();
    }
    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code >= 810 && code < 820) bookmarks.onActivityResult(code, result, data);
        else prompts.onActivityResult(code, result, data);
    }
    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] result) {
        super.onRequestPermissionsResult(code, perms, result);
        prompts.onRequestPermissionsResult(code, perms, result);
    }

    final class Tab implements GeckoSession.NavigationDelegate, GeckoSession.ProgressDelegate,
            GeckoSession.ContentDelegate {
        GeckoSession session;
        boolean desktop = true, back, forward, loading, secure, failed;
        String title = "", url = "";
        int progress;
        android.widget.TextView label;

        void setUrl(String value) { url = value == null ? "" : value; }
        String caption() {
            if (!title.trim().isEmpty()) return title;
            if (url.isEmpty()) return "Nova aba";
            String host = Uri.parse(url).getHost();
            return host == null ? "Orla" : host;
        }
        int ua() { return desktop ? GeckoSessionSettings.USER_AGENT_MODE_DESKTOP : GeckoSessionSettings.USER_AGENT_MODE_MOBILE; }
        int viewport() { return desktop ? GeckoSessionSettings.VIEWPORT_MODE_DESKTOP : GeckoSessionSettings.VIEWPORT_MODE_MOBILE; }
        void init() {
            session = new GeckoSession(new GeckoSessionSettings.Builder().userAgentMode(ua())
                    .viewportMode(viewport()).build());
            session.setNavigationDelegate(this);
            session.setContentDelegate(this);
            session.setProgressDelegate(this);
            prompts.bind(session);
            addons.bind(session);
        }
        void change() {
            if (label != null) label.setText(caption());
            if (this == current) refresh();
        }
        @Override public void onTitleChange(GeckoSession s, String text) {
            title = text == null ? "" : text;
            change();
        }
        @Override public void onLocationChange(GeckoSession s, String value,
                List<GeckoSession.PermissionDelegate.ContentPermission> permissions, Boolean gesture) {
            if (value != null) setUrl(value);
            change();
        }
        @Override public void onCanGoBack(GeckoSession s, boolean can) { back=can; change(); }
        @Override public void onCanGoForward(GeckoSession s, boolean can) { forward=can; change(); }
        @Override public GeckoResult<GeckoSession> onNewSession(GeckoSession s, String uri) {
            return GeckoResult.fromValue(pendingSession());
        }
        @Override public void onPageStart(GeckoSession s, String value) {
            setUrl(value);
            progress = 5;
            loading = true;
            failed = secure = false;
            change();
        }
        @Override public void onPageStop(GeckoSession s, boolean success) {
            loading = false;
            change();
        }
        @Override public void onSecurityChange(GeckoSession s, SecurityInformation info) {
            secure = info.isSecure;
            change();
        }
        @Override public void onProgressChange(GeckoSession s, int value) {
            progress = value;
            if (this == current) ui.progress.setProgress(value);
        }
        @Override public GeckoResult<String> onLoadError(GeckoSession s, String value, WebRequestError error) {
            setUrl(value);
            secure = loading = false;
            failed = true;
            title = "Falha ao abrir";
            change();
            return GeckoResult.fromValue("data:text/html;charset=utf-8," + Uri.encode(
                "<meta name=viewport content='width=device-width'><style>body{font:18px sans-serif;margin:14% 8%;color-scheme:light dark}</style>"
                + "<h2>Não foi possível abrir o site</h2><p>Verifique o endereço, a conexão e o certificado do site antes de recarregar.</p>"));
        }
        @Override public void onFullScreen(GeckoSession s, boolean on) {
            if (this != current) return;
            fullscreen = on;
            ui.header.setVisibility(on ? View.GONE : View.VISIBLE);
        }
        @Override public void onExternalResponse(GeckoSession s, WebResponse r) { prompts.download(s,r); }
        @Override public void onCloseRequest(GeckoSession s) { closeSession(s); }
        @Override public void onCrash(GeckoSession s) {
            session = null;
            back = forward = loading = false;
            if (this == current) {
                web.releaseSession();
                toast("A aba parou. Toque em recarregar.");
                refresh();
            }
        }
        @Override public void onKill(GeckoSession s) { onCrash(s); }
    }
}
