package br.com.orla.browser;

import android.app.*;
import android.content.*;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.*;
import android.view.View;
import android.widget.Toast;
import org.json.*;
import org.mozilla.geckoview.*;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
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
    Privacy privacy;
    private SecureStore vault;
    private int position;
    private final ExecutorService writer = Executors.newSingleThreadExecutor();
    private final Handler idle = new Handler(Looper.getMainLooper());
    private boolean lowRam;
    private final Runnable sweep = new Runnable() {
        @Override public void run() {
            trim(false);
            idle.postDelayed(this,60_000);
        }
    };

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences("orla", MODE_PRIVATE);
        if (!BuildConfig.DEBUG) prefs.edit().remove("debug").apply();
        privacy = new Privacy(this);
        vault = new SecureStore(this,"tabs");
        ActivityManager am = getSystemService(ActivityManager.class);
        lowRam = am.isLowRamDevice() || am.getMemoryClass() <= 192;
        idle.postDelayed(sweep,60_000);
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
        else select(tabs.get(Math.max(0, Math.min(tabs.size()-1, position))));
        // Draw the native start page before warming Gecko. A real navigation never waits for idle.
        if (web == null) ui.root.postOnAnimation(() -> ui.root.post(() -> {
            if (!isDestroyed() && !isFinishing()) ensureEngine();
        }));
    }

    void ensureEngine() {
        if (web != null) return;
        if (runtime == null) {
            runtime = GeckoRuntime.create(getApplicationContext(), Privacy.settings(this,prefs,scheme()));
            runtime.notifyTelemetryPrefChanged(false);
        }
        web = new GeckoView(this);
        web.setVisibility(View.GONE);
        ui.attachWeb();
        addons = new Addons(this, runtime, () -> current == null ? null : current.session,
                () -> pendingSession(current != null && current.incognito), this::closeSession);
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
        return OrlaCore.origin(url)!=null;
    }
    static String destination(String value) {
        String q = value.trim();
        if (q.regionMatches(true,0,"https:",0,6) || q.regionMatches(true,0,"http:",0,5))
            return site(q) ? q : "";
        if (q.contains("@") && q.contains(":")) return "";
        if (!q.matches(".*\\s.*") && q.matches("(?i)(localhost|[^/?#:]+\\.[^/?#:]+|\\[[0-9a-f:]+\\])(:[0-9]+)?([/?#].*)?"))
            return "https://" + q;
        return "https://duckduckgo.com/?q=" + Uri.encode(q);
    }
    void navigate(String url) {
        if (!site(url)) { toast("Endereço bloqueado. Confira o domínio e remova credenciais."); return; }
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
        newTab(url,false);
    }
    void newTab(String url, boolean incognito) {
        Tab tab = new Tab();
        tab.incognito = incognito;
        tab.setUrl(url);
        tabs.add(tab);
        select(tab);
    }
    private GeckoSession pendingSession(boolean incognito) {
        Tab tab = new Tab();
        tab.incognito = incognito;
        tabs.add(tab);
        tab.init();
        // Gecko opens new-window sessions after receiving the delegate result.
        tab.pending = true;
        idle.postDelayed(() -> {
            if (!tab.pending || !tabs.contains(tab)) return;
            if (tab.session != null && tab.session.isOpen()) select(tab);
            else close(tab);
        }, 1200);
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
        if (tab.incognito) {
            prompts.forget(tab.session);
            if (runtime != null && tab.context!=null) runtime.getStorageController().clearDataForSessionContext(tab.context);
            if (tabs.stream().noneMatch(t->t.incognito)) privacy.privateBlocks = new JSONObject();
        }
    }
    void select(Tab tab) {
        ui.endInput();
        if (current!=tab && addons!=null) addons.dismissPopup();
        if (current != null && current != tab && current.session != null && current.session.isOpen()) {
            current.hiddenAt = SystemClock.elapsedRealtime();
            current.session.setActive(false);
            runtime.getWebExtensionController().setTabActive(current.session, false);
        }
        current = tab;
        tab.pending = false;
        int secure = android.view.WindowManager.LayoutParams.FLAG_SECURE;
        if (tab.incognito) getWindow().addFlags(secure); else getWindow().clearFlags(secure);
        ui.renderTabs();
        if (tab.sleeping != null) {
            GeckoSession.SessionState state=tab.sleeping;
            tab.sleeping=null;
            tab.init();
            tab.session.open(runtime);
            attach(tab);
            tab.session.restoreState(state);
            refresh();
            return;
        }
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
            JSONObject snapshot = vault.read();
            position = snapshot.optInt("position",0);
            privacy.blocks = snapshot.optJSONObject("blocks");
            if (privacy.blocks==null) privacy.blocks=new JSONObject();
            JSONArray a = snapshot.getJSONArray("tabs");
            for (int i=0; i<a.length(); i++) {
                JSONObject item = a.getJSONObject(i);
                Tab tab = new Tab();
                tab.setUrl(item.optString("url"));
                if (!site(tab.url) && !tab.url.isEmpty()) continue;
                tab.title = item.optString("title");
                tab.desktop = item.optBoolean("desktop", true);
                tabs.add(tab);
            }
        } catch (IOException | JSONException ex) {
            tabs.clear();
            privacy.locked=true;
            toast("Não foi possível ler as abas protegidas. O arquivo foi preservado.");
        }
    }
    JSONObject snapshot() throws JSONException {
        JSONArray a = new JSONArray();
        int selected = 0;
        for (Tab tab : tabs) {
            if (tab.incognito) continue;
            if (!site(tab.url) && !tab.url.isEmpty()) continue;
            if (tab == current) selected = a.length();
            a.put(new JSONObject().put("url", tab.url).put("title", tab.title).put("desktop", tab.desktop));
        }
        return new JSONObject().put("tabs",a).put("position",selected)
                .put("blocks",new JSONObject(privacy.blocks.toString()));
    }
    void save() {
        if (privacy.locked || writer.isShutdown()) return;
        try {
            JSONObject data = snapshot();
            writer.execute(()->{
                try { vault.write(data); }
                catch (IOException ex) {
                    runOnUiThread(()->{
                        privacy.locked=true;
                        if(!isDestroyed()) toast("Falha ao gravar abas. Dados anteriores preservados.");
                    });
                }
            });
        } catch (JSONException ex) { toast("Não foi possível preparar as abas."); }
    }
    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (memoryPressure(level)) trim(true);
    }
    static boolean memoryPressure(int level) {
        return level>=TRIM_MEMORY_RUNNING_LOW && level!=TRIM_MEMORY_UI_HIDDEN;
    }
    void trim(boolean pressure) {
        if (prompts.busy()) return;
        int live=0;
        for(Tab t:tabs) if(t.session!=null && t.session.isOpen()) live++;
        long now=SystemClock.elapsedRealtime();
        ArrayList<Tab> order=new ArrayList<>(tabs);
        order.sort(Comparator.comparingLong(t->t.hiddenAt));
        for(Tab t:order) {
            if(t.session==null || !t.session.isOpen()) continue;
            boolean keep=t==current || t.incognito || t.loading || t.media || t.recording ||
                    t.pending || t.hiddenAt==0 || t.lastState==null || t.failed || !site(t.url);
            if(OrlaCore.shouldSuspend(keep?1:0,now-t.hiddenAt,live,pressure?2:lowRam?1:0)==0) continue;
            if(t.lastState.isEmpty()) continue;
            int index=t.lastState.getCurrentIndex();
            if(index<0 || index>=t.lastState.size() || !t.url.equals(t.lastState.get(index).getUri())) continue;
            String state=t.lastState.toString();
            if(state==null || state.contains("\"formdata\"") || state.length()>524288) continue;
            t.sleeping=GeckoSession.SessionState.fromString(state);
            if(t.sleeping==null) continue;
            GeckoSession old=t.session;
            t.session=null;
            t.lastState=null;
            old.close();
            live--;
        }
    }
    @Override protected void onPause() { save(); super.onPause(); }
    @Override protected void onDestroy() {
        idle.removeCallbacksAndMessages(null);
        writer.shutdown();
        if (addons != null) addons.destroy();
        prompts.destroy();
        if (web != null) web.releaseSession();
        for (Tab t : tabs) {
            if (t.session != null && t.session.isOpen()) t.session.close();
            if (t.incognito && runtime!=null && t.context!=null) {
                prompts.forget(t.session);
                runtime.getStorageController().clearDataForSessionContext(t.context);
            }
        }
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
            GeckoSession.ContentDelegate, MediaSession.Delegate, GeckoSession.MediaDelegate {
        GeckoSession session;
        boolean incognito, pending, media, recording;
        String context;
        long hiddenAt;
        GeckoSession.SessionState lastState, sleeping;
        boolean desktop = true, back, forward, loading, secure, failed;
        String title = "", url = "";
        int progress;
        android.widget.TextView label;

        void setUrl(String value) { url = value == null ? "" : value; }
        String caption() {
            if (incognito) return "Aba anônima";
            if (!title.trim().isEmpty()) return title;
            if (url.isEmpty()) return "Nova aba";
            String host = Uri.parse(url).getHost();
            return host == null ? "Orla" : host;
        }
        int ua() { return desktop ? GeckoSessionSettings.USER_AGENT_MODE_DESKTOP : GeckoSessionSettings.USER_AGENT_MODE_MOBILE; }
        int viewport() { return desktop ? GeckoSessionSettings.VIEWPORT_MODE_DESKTOP : GeckoSessionSettings.VIEWPORT_MODE_MOBILE; }
        private GeckoSessionSettings.Builder sessionSettings() {
            GeckoSessionSettings.Builder builder = new GeckoSessionSettings.Builder()
                    .useTrackingProtection(true).usePrivateMode(incognito);
            if (incognito) {
                if (context==null) context=UUID.randomUUID().toString();
                builder.contextId(context);
            }
            return builder;
        }
        GeckoSessionSettings popupSettings() { return sessionSettings().build(); }
        void init() {
            session = new GeckoSession(sessionSettings().userAgentMode(ua()).viewportMode(viewport()).build());
            session.setMediaSessionDelegate(this);
            session.setMediaDelegate(this);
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
            return GeckoResult.fromValue(pendingSession(incognito));
        }
        @Override public GeckoResult<AllowOrDeny> onLoadRequest(GeckoSession s, LoadRequest request) {
            String scheme=Uri.parse(request.uri).getScheme();
            if (("https".equalsIgnoreCase(scheme)||"http".equalsIgnoreCase(scheme)) && !site(request.uri))
                return GeckoResult.deny();
            return null;
        }
        @Override public void onSessionStateChange(GeckoSession s, GeckoSession.SessionState state) {
            if (s==session && !incognito) lastState=state;
        }
        @Override public void onActivated(GeckoSession s,MediaSession m) { media=true; }
        @Override public void onDeactivated(GeckoSession s,MediaSession m) { media=false; }
        @Override public void onRecordingStatusChanged(GeckoSession s,RecordingDevice[] devices) {
            recording=false;
            for(RecordingDevice d:devices) recording |= d.status==RecordingDevice.Status.RECORDING;
        }
        @Override public void onPageStart(GeckoSession s, String value) {
            if (pending && tabs.contains(this)) select(this);
            lastState=null;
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
            if (session!=s) return;
            prompts.forget(s);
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
