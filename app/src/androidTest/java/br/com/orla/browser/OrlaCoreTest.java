package br.com.orla.browser;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.ComponentCallbacks2;
import android.os.SystemClock;
import android.view.WindowManager;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mozilla.geckoview.ContentBlocking;
import org.mozilla.geckoview.GeckoRuntimeSettings;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public final class OrlaCoreTest {
    @Test public void androidPermissionsAreMappedBeforePrompting() {
        assertEquals(0,WebPrompts.permissionMask(null));
        assertEquals(0,WebPrompts.permissionMask(new String[]{}));
        assertEquals(0,WebPrompts.permissionMask(new String[]{"android.permission.CAMERA","unknown"}));
        int av=WebPrompts.permissionMask(new String[]{"android.permission.CAMERA","android.permission.RECORD_AUDIO"});
        assertEquals(OrlaCore.CAMERA|OrlaCore.MIC,av);
        assertEquals(0,OrlaCore.authorize(av,7,OrlaCore.MIC));
        assertEquals(0,OrlaCore.authorize(av,7,OrlaCore.CAMERA));
        assertEquals(OrlaCore.LOCATION,WebPrompts.permissionMask(new String[]{
                "android.permission.ACCESS_FINE_LOCATION","android.permission.ACCESS_COARSE_LOCATION"}));
    }

    @Test public void leavingTheAppDoesNotSignalPressure() {
        assertFalse(MainActivity.memoryPressure(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN));
        assertFalse(MainActivity.memoryPressure(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE));
        assertTrue(MainActivity.memoryPressure(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW));
        assertTrue(MainActivity.memoryPressure(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL));
    }

    @Test public void nativePolicyEnforcesBoundaries() {
        assertEquals(1,OrlaCore.authorize(6,7,0));
        assertEquals(0,OrlaCore.authorize(2,5,0));
        assertEquals(0,OrlaCore.authorize(6,7,4));
        assertEquals(0,OrlaCore.authorize(-1,7,0));
        assertEquals(0,OrlaCore.shouldSuspend(1,Long.MAX_VALUE,8,2));
        assertEquals(1,OrlaCore.shouldSuspend(0,30000,2,2));
        assertEquals(0,OrlaCore.shouldSuspend(0,29999,2,2));
    }

    @Test public void stopAmbiguousAuthorityAndNeverSearchCredentials() {
        for(String invalid:new String[]{"https://good.test@wrong.test","https://x%40y.test/",
                "https://a.test\\@b.test","http://127.0.0.1:70000","file:///x",
                "https://a.test:0","https://a.test:","https://a.test:\t443","javascript:alert(1)"})
            assertFalse(invalid,MainActivity.site(invalid));
        assertEquals("",MainActivity.destination("https://user:secret@site.test"));
        assertEquals("https://example.org",OrlaCore.origin("HTTPS://Example.Org:443/test?q=x"));
        assertEquals("https://example.org:8443",OrlaCore.origin("https://example.org:8443/a#b"));
        assertEquals("http://[::1]",OrlaCore.origin("http://[::1]:80/"));
        assertTrue(MainActivity.site("https://café.example/olá"));
    }

    @Test public void engineSettingsAndDnsModes() {
        Context c=InstrumentationRegistry.getInstrumentation().getTargetContext();
        SharedPreferences p=c.getSharedPreferences("test-policy",Context.MODE_PRIVATE);
        GeckoRuntimeSettings s=Privacy.settings(c,p,GeckoRuntimeSettings.COLOR_SCHEME_SYSTEM);
        assertFalse(s.getRemoteDebuggingEnabled());
        assertTrue(s.getGlobalPrivacyControl());
        assertEquals(Boolean.TRUE,s.getFingerprintingProtection());
        assertEquals(Boolean.TRUE,s.getFingerprintingProtectionPrivateBrowsing());
        assertEquals(ContentBlocking.SafeBrowsing.DEFAULT, s.getContentBlocking().getSafeBrowsingCategories());
        assertTrue((s.getContentBlocking().getAntiTrackingCategories() & ContentBlocking.AntiTracking.FINGERPRINTING)!=0);
        Privacy.applyDns(s,2);
        assertEquals(GeckoRuntimeSettings.TRR_MODE_ONLY,s.getTrustedRecusiveResolverMode());
        assertEquals("https://dns.quad9.net/dns-query",s.getTrustedRecursiveResolverUri());
        Privacy.applyDns(s,0);
        assertEquals(GeckoRuntimeSettings.TRR_MODE_OFF,s.getTrustedRecusiveResolverMode());
    }

    @Test public void privateModeNeverEntersSnapshot() {
        try (ActivityScenario<MainActivity> scenario=ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                activity.ensureEngine();
                activity.newTab("",false);
                MainActivity.Tab regular=activity.current;
                activity.newTab("",true);
                MainActivity.Tab first=activity.current;
                first.setUrl("https://secret.invalid/");
                first.init();
                assertTrue(first.session.getSettings().getUsePrivateMode());
                assertTrue(first.session.getSettings().getUseTrackingProtection());
                assertTrue(first.popupSettings().getUsePrivateMode());
                assertEquals(first.context,first.popupSettings().getContextId());
                assertFalse(regular.popupSettings().getUsePrivateMode());
                first.secure=true;
                String site="https://secret.invalid";
                assertTrue(activity.privacy.prompt(first.session,site,OrlaCore.CAMERA));
                assertFalse(activity.privacy.prompt(first.session,"https://other.invalid",OrlaCore.CAMERA));
                try {
                    activity.privacy.privateBlocks.put(site,OrlaCore.CAMERA);
                } catch (org.json.JSONException e) { throw new AssertionError(e); }
                assertFalse(activity.privacy.prompt(first.session,site,OrlaCore.CAMERA));
                assertTrue((activity.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE)!=0);
                activity.newTab("",true);
                MainActivity.Tab other=activity.current;
                other.init();
                assertNotEquals(first.context,other.context);
                try {
                    assertFalse(activity.snapshot().toString().contains("secret.invalid"));
                } catch (org.json.JSONException e) { throw new AssertionError(e); }
                activity.select(regular);
                activity.close(other);
                activity.close(first);
                assertEquals(0,activity.privacy.privateBlocks.length());
                assertEquals(0,activity.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE);
            });
        }
    }

    @Test public void restoreInactivePageFromGeckoAfterMemoryPressure() throws Exception {
        try (ServerSocket server=new ServerSocket(0,4,InetAddress.getByName("127.0.0.1"));
             ActivityScenario<MainActivity> scenario=ActivityScenario.launch(MainActivity.class)) {
            Thread responder=new Thread(()->{
                while(!server.isClosed()) {
                    try (Socket socket=server.accept()) {
                        socket.setSoTimeout(3000);
                        byte[] buffer=new byte[4096];
                        if(socket.getInputStream().read(buffer)<0) continue;
                        socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\n"+
                                "Connection: close\r\n\r\n<title>OrlaLocal</title><p>Teste local</p>")
                                .getBytes(StandardCharsets.US_ASCII));
                    } catch(java.io.IOException ignored) { /* closed server or cancelled request */ }
                }
            });
            responder.setDaemon(true);
            responder.start();
            String url="http://127.0.0.1:"+server.getLocalPort()+"/test";
            scenario.onActivity(a->a.newTab(url));
            awaitPage(scenario,url);
            scenario.onActivity(a->{
                MainActivity.Tab page=a.current;
                a.newTab(url+"2");
                MainActivity.Tab visible=a.current;
                page.hiddenAt=SystemClock.elapsedRealtime()-35_000;
                page.recording=true;
                a.trim(true);
                assertTrue(page.session.isOpen());
                page.recording=false;
                a.trim(true);
                assertNull(page.session);
                assertNotNull(page.sleeping);
                assertTrue(visible.session.isOpen());
                page.title="";
                a.select(page);
                a.close(visible);
            });
            awaitPage(scenario,url);
            scenario.onActivity(a->a.close(a.current));
        }
    }

    private static void awaitPage(ActivityScenario<MainActivity> scenario,String url) {
        AtomicBoolean ready=new AtomicBoolean();
        long end=SystemClock.elapsedRealtime()+20_000;
        while(!ready.get() && SystemClock.elapsedRealtime()<end) {
            SystemClock.sleep(100);
            scenario.onActivity(a->{
                MainActivity.Tab t=a.current;
                ready.set(t.session!=null && t.session.isOpen() && !t.loading && !t.failed &&
                        url.equals(t.url) && "OrlaLocal".equals(t.title) &&
                        t.lastState!=null && !t.lastState.isEmpty());
            });
        }
        assertTrue("Local page did not reach a restorable state",ready.get());
    }
}
