package br.com.orla.browser;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;
import org.mozilla.geckoview.ContentBlocking;
import org.mozilla.geckoview.GeckoRuntimeSettings;

/** Runtime-wide engine preferences and per-origin, deny-only rules. */
final class Privacy {
    private static final String[] DNS = {"","https://cloudflare-dns.com/dns-query","https://dns.quad9.net/dns-query"};
    private static final String[] LABELS = {"Localização","Câmera","Microfone","Armazenamento persistente","Conteúdo protegido"};
    private final MainActivity activity;
    JSONObject blocks = new JSONObject();
    JSONObject privateBlocks = new JSONObject();
    boolean locked;

    Privacy(MainActivity activity) { this.activity=activity; }

    // The runtime loads this immutable set of application preferences once. Never accept a path,
    // YAML, arguments or preference names from intents, third-party extensions or a public file.
    private static String config(Context context) {
        AtomicFile file = new AtomicFile(new File(context.getNoBackupFilesDir(),"gecko-policy.yaml"));
        String prefs = """
                prefs:
                  datareporting.healthreport.uploadEnabled: false
                  datareporting.policy.dataSubmissionEnabled: false
                  toolkit.telemetry.enabled: false
                  toolkit.telemetry.unified: false
                  toolkit.telemetry.archive.enabled: false
                  browser.ping-centre.telemetry: false
                  app.shield.optoutstudies.enabled: false
                  media.peerconnection.ice.default_address_only: true
                  media.peerconnection.ice.no_host: true
                  media.peerconnection.ice.obfuscate_host_addresses: true
                  media.peerconnection.ice.proxy_only_if_behind_proxy: true
                  network.dns.disablePrefetch: true
                  network.prefetch-next: false
                  network.trr.strict_native_fallback: true
                """;
        FileOutputStream out = null;
        try {
            out=file.startWrite();
            out.write(prefs.getBytes(StandardCharsets.UTF_8));
            file.finishWrite(out);
            return file.getBaseFile().getAbsolutePath();
        } catch (IOException e) {
            if (out!=null) file.failWrite(out);
            throw new IllegalStateException("Falha ao aplicar a política local",e);
        }
    }
    static GeckoRuntimeSettings settings(Context context, SharedPreferences prefs, int scheme) {
        ContentBlocking.Settings cb = new ContentBlocking.Settings.Builder()
                .antiTracking(ContentBlocking.AntiTracking.DEFAULT | ContentBlocking.AntiTracking.CRYPTOMINING
                        | ContentBlocking.AntiTracking.FINGERPRINTING)
                .cookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS)
                .cookieBehaviorPrivateMode(ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS)
                .enhancedTrackingProtectionLevel(ContentBlocking.EtpLevel.DEFAULT)
                .safeBrowsing(ContentBlocking.SafeBrowsing.DEFAULT)
                .emailTrackerBlockingPrivateMode(true).build();
        GeckoRuntimeSettings settings = new GeckoRuntimeSettings.Builder()
                .preferredColorScheme(scheme).globalPrivacyControlEnabled(true)
                .allowInsecureConnections(GeckoRuntimeSettings.HTTPS_ONLY_PRIVATE)
                .debugLogging(false).consoleOutput(false).configFilePath(config(context))
                .remoteDebuggingEnabled(BuildConfig.DEBUG && prefs.getBoolean("debug", false))
                .contentBlocking(cb).build();
        settings.setFingerprintingProtection(true);
        settings.setFingerprintingProtectionPrivateBrowsing(true);
        applyDns(settings,prefs.getInt("doh",0));
        return settings;
    }
    static void applyDns(GeckoRuntimeSettings s,int selection) {
        if (selection>0 && selection<DNS.length) {
            s.setTrustedRecursiveResolverUri(DNS[selection]);
            s.setTrustedRecursiveResolverMode(GeckoRuntimeSettings.TRR_MODE_ONLY);
        } else {
            s.setTrustedRecursiveResolverMode(GeckoRuntimeSettings.TRR_MODE_OFF);
            s.setTrustedRecursiveResolverUri("");
        }
    }
    void dns() {
        new AlertDialog.Builder(activity).setTitle("DNS seguro")
                .setSingleChoiceItems(new String[]{"Padrão do motor e do Android","Somente HTTPS · Cloudflare",
                        "Somente HTTPS · Quad9"},activity.prefs.getInt("doh",0),(d,i)->{
                    activity.ensureEngine();
                    applyDns(MainActivity.runtime.getSettings(),i);
                    activity.prefs.edit().putInt("doh",i).apply();
                    d.dismiss();
                    activity.toast("DNS atualizado. Reabra o site para uma nova conexão.");
                }).setNegativeButton("Cancelar",null).show();
    }

    boolean prompt(org.mozilla.geckoview.GeckoSession session,String site,int kind) {
        MainActivity.Tab current = activity.current;
        if (site==null || current==null || session==null || locked) return false;
        int context = (current.session==session && !activity.isFinishing() && !activity.isDestroyed() ? 1 : 0)
                | (current.secure && site.startsWith("https://") ? 2 : 0)
                | (site.equals(OrlaCore.origin(current.url)) ? 4 : 0);
        int mask = blocks.optInt(site,0) | (current.incognito ? privateBlocks.optInt(site,0) : 0);
        return OrlaCore.authorize(kind,context,mask)==1;
    }
    void permissions() {
        MainActivity.Tab t=activity.current;
        String site=OrlaCore.origin(t.url);
        if (site==null || !site.startsWith("https://") || locked) {
            activity.toast("Abra um site HTTPS para ajustar permissões."); return;
        }
        JSONObject target=t.incognito ? privateBlocks : blocks;
        int inherited=t.incognito ? blocks.optInt(site,0) : 0;
        int mask=target.optInt(site,0) | inherited;
        String[] labels=LABELS.clone();
        boolean[] checks=new boolean[LABELS.length];
        for (int j=0;j<checks.length;j++) {
            checks[j]=(mask & (1<<j))!=0;
            if ((inherited & (1<<j))!=0) labels[j]+=" (bloqueado na aba normal)";
        }
        new AlertDialog.Builder(activity).setTitle("Bloquear novos pedidos em\n"+site)
                .setMultiChoiceItems(labels,checks,(d,j,checked)->{
                    checks[j]=checked || (inherited & (1<<j))!=0;
                    if (checks[j]!=checked) ((AlertDialog)d).getListView().setItemChecked(j,true);
                })
                .setNegativeButton("Cancelar",null).setPositiveButton("Salvar",(d,w)->{
                    if(t!=activity.current || !site.equals(OrlaCore.origin(t.url))) return;
                    int flags=0;
                    for (int j=0;j<checks.length;j++) if(checks[j]) flags |= 1<<j;
                    flags=(flags & ~inherited) | (target.optInt(site,0) & inherited);
                    try {
                        if(flags==0) target.remove(site); else target.put(site,flags);
                        if(!t.incognito) activity.save();
                        activity.toast("Regras atualizadas para novos pedidos.");
                    } catch (org.json.JSONException e) { activity.toast("Falha ao salvar regras."); }
                }).show();
    }
}
