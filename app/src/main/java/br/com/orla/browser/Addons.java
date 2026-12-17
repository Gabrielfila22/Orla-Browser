package br.com.orla.browser;

import android.app.AlertDialog;
import android.net.Uri;
import android.text.InputType;
import android.widget.EditText;
import android.widget.Toast;

import org.mozilla.geckoview.AllowOrDeny;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoSessionSettings;
import org.mozilla.geckoview.GeckoView;
import org.mozilla.geckoview.WebExtension;
import org.mozilla.geckoview.WebExtensionController;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import java.util.function.Supplier;

final class Addons implements WebExtensionController.PromptDelegate,
        WebExtension.ActionDelegate, WebExtension.TabDelegate, WebExtension.SessionTabDelegate {
    private static final String[][] CATALOG = {
            {"uBlock Origin", "ublock-origin", "uBlock0@raymondhill.net"},
            {"Dark Reader", "darkreader", "addon@darkreader.org"},
            {"ClearURLs", "clearurls", "{74145f27-f039-47ce-a470-a662b129930a}"},
            {"Bitwarden", "bitwarden-password-manager", "{446900e4-71c2-419f-a6a7-df9c091e268b}"}
    };

    private final MainActivity activity;
    private final GeckoRuntime runtime;
    private final WebExtensionController controller;
    private final Supplier<GeckoSession> current, newTab;
    private final Consumer<GeckoSession> closeTab;
    private final Map<String, WebExtension> installed = new LinkedHashMap<>();
    private final Map<String, WebExtension.Action> defaults = new HashMap<>();
    private final Map<GeckoSession, Map<String, WebExtension.Action>> overrides = new WeakHashMap<>();
    private AlertDialog popup;

    Addons(MainActivity activity, GeckoRuntime runtime, Supplier<GeckoSession> current,
           Supplier<GeckoSession> newTab, Consumer<GeckoSession> closeTab) {
        this.activity = activity;
        this.runtime = runtime;
        this.controller = runtime.getWebExtensionController();
        this.current = current;
        this.newTab = newTab;
        this.closeTab = closeTab;
        controller.setPromptDelegate(this);
        controller.list().accept(this::refresh, this::error);
    }

    private boolean available() {
        return !activity.isDestroyed() && !activity.isFinishing();
    }

    private boolean canAccessTab(WebExtension ext) {
        MainActivity.Tab tab=activity.current;
        return available() && tab!=null && (!tab.incognito ||
                (ext.metaData!=null && ext.metaData.allowedInPrivateBrowsing));
    }

    void dismissPopup() {
        if (popup!=null) popup.dismiss();
    }

    private void notifyUser(String text) {
        if (available()) Toast.makeText(activity, text, Toast.LENGTH_LONG).show();
    }

    private void error(Throwable error) {
        if (error instanceof WebExtension.InstallException) {
            int code = ((WebExtension.InstallException) error).code;
            if (code == WebExtension.InstallException.ErrorCodes.ERROR_USER_CANCELED) return;
            if (code == WebExtension.InstallException.ErrorCodes.ERROR_INCOMPATIBLE) {
                notifyUser("Extensão incompatível com esta versão para Android.");
                return;
            }
            notifyUser("Falha ao instalar a extensão (" + code + ").");
        } else {
            notifyUser("Não foi possível concluir a operação com a extensão.");
        }
    }

    private static String name(WebExtension extension) {
        return extension.metaData.name != null ? extension.metaData.name : extension.id;
    }

    private void refresh(List<WebExtension> extensions) {
        if (!available()) return;
        installed.clear();
        for (WebExtension extension : extensions) register(extension);
    }

    private void register(WebExtension extension) {
        if (extension.isBuiltIn || !available()) return;
        installed.put(extension.id, extension);
        extension.setActionDelegate(this);
        extension.setTabDelegate(this);
        for (GeckoSession session : overrides.keySet()) attach(session, extension);
    }

    void destroy() {
        if (popup != null) popup.dismiss();
        if (controller.getPromptDelegate() == this) controller.setPromptDelegate(null);
        for (WebExtension ext : installed.values()) {
            if (ext.getTabDelegate() != this) continue;
            ext.setTabDelegate(null);
            ext.setActionDelegate(null);
        }
        overrides.clear();
        installed.clear();
    }

    void bind(GeckoSession session) {
        overrides.put(session, new HashMap<>());
        for (WebExtension extension : installed.values()) attach(session, extension);
    }

    private void attach(GeckoSession session, WebExtension extension) {
        session.getWebExtensionController().setActionDelegate(extension, this);
        session.getWebExtensionController().setTabDelegate(extension, this);
    }

    private void menu(String title, Map<String, Runnable> items) {
        if (!available()) return;
        String[] labels = items.keySet().toArray(new String[0]);
        new AlertDialog.Builder(activity).setTitle(title)
                .setItems(labels, (dialog, i) -> items.get(labels[i]).run())
                .setNegativeButton("Fechar", null).show();
    }

    void show() {
        controller.list().accept(list -> {
            refresh(list);
            Map<String, Runnable> items = new LinkedHashMap<>();
            for (WebExtension ext : installed.values()) {
                String label = name(ext) + (ext.metaData.enabled ? "" : " · Desativada");
                items.put(items.containsKey(label) ? label + " · " + ext.id : label, () -> manage(ext));
            }
            for (String[] entry : CATALOG) {
                if (!installed.containsKey(entry[2])) {
                    items.put("Adicionar " + entry[0], () -> install(entry[1]));
                }
            }
            items.put("Adicionar por link da Mozilla", this::custom);
            menu("Extensões", items);
        }, this::error);
    }

    private void custom() {
        EditText field = new EditText(activity);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        field.setHint("https://addons.mozilla.org/…");
        field.setSingleLine();
        new AlertDialog.Builder(activity).setTitle("Link da extensão")
                .setMessage("Cole o link da página da extensão ou digite seu identificador, como darkreader.")
                .setView(field).setNegativeButton("Cancelar", null)
                .setPositiveButton("Continuar", (dialog, which) -> {
                    String slug = field.getText().toString().trim();
                    Uri uri = Uri.parse(slug);
                    if ("addons.mozilla.org".equalsIgnoreCase(uri.getHost())) {
                        List<String> parts = uri.getPathSegments();
                        int index = parts.indexOf("addon");
                        if (index >= 0 && parts.size() > index + 1) slug = parts.get(index + 1);
                    }
                    if (slug.matches("[a-zA-Z0-9_-]{1,128}")) install(slug);
                    else notifyUser("Link ou identificador inválido.");
                }).show();
    }

    private void install(String slug) {
        notifyUser("Baixando extensão da Mozilla…");
        String uri = "https://addons.mozilla.org/firefox/downloads/latest/" + slug + "/latest.xpi";
        controller.install(uri, WebExtensionController.INSTALLATION_METHOD_MANAGER)
                .accept(ext -> {
                    register(ext);
                    notifyUser(name(ext) + " instalada. Recarregue as abas abertas.");
                }, this::error);
    }

    private void manage(WebExtension ext) {
        Map<String, Runnable> items = new LinkedHashMap<>();
        if (ext.metaData.enabled && canAccessTab(ext)) {
            WebExtension.Action action = actionFor("browser:" + ext.id);
            if (action != null && !Boolean.FALSE.equals(action.enabled)) {
                items.put("Abrir extensão", () -> { if (canAccessTab(ext)) action.click(); });
            }
            WebExtension.Action page = actionFor("page:" + ext.id);
            if (page != null && Boolean.TRUE.equals(page.enabled)) {
                items.put("Ação da página", () -> { if (canAccessTab(ext)) page.click(); });
            }
            if (ext.metaData.optionsPageUrl != null && !ext.metaData.optionsPageUrl.isEmpty()) {
                items.put("Configurações", () -> onOpenOptionsPage(ext));
            }
        }
        items.put(ext.metaData.enabled ? "Desativar" : "Ativar", () -> {
            int source = WebExtensionController.EnableSource.USER;
            (ext.metaData.enabled ? controller.disable(ext, source) : controller.enable(ext, source))
                    .accept(updated -> show(), this::error);
        });
        items.put("Verificar atualização", () -> controller.update(ext).accept(updated -> {
            notifyUser(updated == null ? "Nenhuma atualização disponível." : "Extensão atualizada.");
            show();
        }, this::error));
        items.put("Remover", () -> new AlertDialog.Builder(activity)
                .setTitle("Remover " + name(ext) + "?").setNegativeButton("Cancelar", null)
                .setPositiveButton("Remover", (dialog, which) -> controller.uninstall(ext).accept(v -> {
                    for (String key : new String[]{"browser:" + ext.id, "page:" + ext.id}) {
                        defaults.remove(key);
                        for (Map<String, WebExtension.Action> tab : overrides.values()) tab.remove(key);
                    }
                    show();
                }, this::error)).show());
        menu(name(ext) + " · " + ext.metaData.version, items);
    }

    private GeckoResult<AllowOrDeny> confirm(WebExtension ext, String verb, String[] permissions,
                                             String[] origins, String[] data) {
        if (!available()) return GeckoResult.deny();
        StringBuilder message = new StringBuilder(name(ext)).append(" · ").append(ext.metaData.version);
        if (permissions != null && permissions.length > 0)
            message.append("\n\nPermissões\n").append(String.join(", ", permissions));
        if (origins != null && origins.length > 0)
            message.append("\n\nAcesso a sites\n").append(String.join("\n", origins));
        if (data != null && data.length > 0)
            message.append("\n\nColeta de dados\n").append(String.join(", ", data));
        GeckoResult<AllowOrDeny> decision = new GeckoResult<>();
        new AlertDialog.Builder(activity).setTitle(verb + " extensão?").setMessage(message)
                .setPositiveButton(verb, (d, i) -> decision.complete(AllowOrDeny.ALLOW))
                .setNegativeButton("Cancelar", (d, i) -> decision.complete(AllowOrDeny.DENY))
                .setOnCancelListener(d -> decision.complete(AllowOrDeny.DENY)).show();
        return decision;
    }

    @Override public GeckoResult<WebExtension.PermissionPromptResponse> onInstallPromptRequest(
            WebExtension ext, String[] permissions, String[] origins, String[] data) {
        return confirm(ext, "Instalar", permissions, origins, data).map(answer ->
                new WebExtension.PermissionPromptResponse(answer == AllowOrDeny.ALLOW, false, false));
    }

    @Override public GeckoResult<AllowOrDeny> onUpdatePrompt(WebExtension ext, String[] permissions,
            String[] origins, String[] data) {
        return confirm(ext, "Atualizar", permissions, origins, data);
    }

    @Override public GeckoResult<AllowOrDeny> onOptionalPrompt(WebExtension ext, String[] permissions,
            String[] origins, String[] data) {
        return confirm(ext, "Autorizar", permissions, origins, data);
    }

    private Map<String, WebExtension.Action> actions(GeckoSession session) {
        return session == null ? defaults : overrides.computeIfAbsent(session, s -> new HashMap<>());
    }

    @Override public void onBrowserAction(WebExtension ext, GeckoSession tab, WebExtension.Action action) {
        actions(tab).put("browser:" + ext.id, action);
    }

    @Override public void onPageAction(WebExtension ext, GeckoSession tab, WebExtension.Action action) {
        actions(tab).put("page:" + ext.id, action);
    }

    private WebExtension.Action actionFor(String key) {
        WebExtension.Action base = defaults.get(key);
        WebExtension.Action tab = actions(current.get()).get(key);
        if (base != null && tab != null) return tab.withDefault(base);
        return tab != null ? tab : base;
    }

    @Override public GeckoResult<GeckoSession> onTogglePopup(WebExtension ext, WebExtension.Action action) {
        if (popup == null) return onOpenPopup(ext, action);
        popup.dismiss();
        return null;
    }

    @Override public GeckoResult<GeckoSession> onOpenPopup(WebExtension ext, WebExtension.Action action) {
        if (!canAccessTab(ext)) return null;
        if (popup != null) popup.dismiss();
        MainActivity.Tab owner=activity.current;
        GeckoSession session = new GeckoSession(owner.popupSettings());
        GeckoView view = new GeckoView(activity);
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle(name(ext)).setView(view)
                .setNegativeButton("Fechar", null).create();
        session.setContentDelegate(new GeckoSession.ContentDelegate() {
            @Override public void onCloseRequest(GeckoSession ignored) { dialog.dismiss(); }
        });
        session.setNavigationDelegate(new GeckoSession.NavigationDelegate() {
            @Override public GeckoResult<GeckoSession> onNewSession(GeckoSession source, String uri) {
                dialog.dismiss();
                if (owner!=activity.current || !canAccessTab(ext)) return null;
                return GeckoResult.fromValue(newTab.get());
            }
        });
        session.open(runtime);
        view.setSession(session);
        popup = dialog;
        dialog.setOnDismissListener(d -> {
            view.releaseSession();
            if (session.isOpen()) session.close();
            if (popup == dialog) popup = null;
        });
        if (owner.incognito) dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        dialog.show();
        int height = activity.getWindow().getDecorView().getHeight();
        if (height > 0) dialog.getWindow().setLayout(-1, (int) (height * 0.90));
        return GeckoResult.fromValue(session);
    }

    @Override public GeckoResult<GeckoSession> onNewTab(WebExtension ext, WebExtension.CreateTabDetails details) {
        if (!canAccessTab(ext)) return null;
        if (popup != null) popup.dismiss();
        // O GeckoView abre a sessão e carrega o destino.
        return GeckoResult.fromValue(newTab.get());
    }

    @Override public void onOpenOptionsPage(WebExtension ext) {
        if (!canAccessTab(ext) || ext.metaData.optionsPageUrl == null) return;
        if (popup != null) popup.dismiss();
        GeckoSession session = newTab.get();
        if (!session.isOpen()) session.open(runtime);
        session.loadUri(ext.metaData.optionsPageUrl);
    }

    @Override public GeckoResult<AllowOrDeny> onUpdateTab(WebExtension ext, GeckoSession session,
            WebExtension.UpdateTabDetails details) {
        return GeckoResult.allow();
    }

    @Override public GeckoResult<AllowOrDeny> onCloseTab(WebExtension ext, GeckoSession session) {
        if (!available()) return GeckoResult.deny();
        activity.getWindow().getDecorView().post(() -> closeTab.accept(session));
        return GeckoResult.allow();
    }
}
