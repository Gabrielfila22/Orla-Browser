package br.com.orla.browser;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.UUID;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public final class SecureStoreTest {
    private static final String URL = "https://example.invalid/private?token=orla-test-only";
    private static final String URI = "content://provider.invalid/records/private-file";
    private String scope;
    private Context context;
    private File file;
    private SharedPreferences legacy;
    private KeyStore keystore;

    @Before public void setUp() throws Exception {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        scope = "orla-test-" + UUID.randomUUID();
        file = new File(context.getCacheDir(), scope);
        legacy = context.getSharedPreferences(scope, Context.MODE_PRIVATE);
        keystore = KeyStore.getInstance("AndroidKeyStore");
        keystore.load(null);
    }

    @After public void cleanUp() throws Exception {
        context.deleteSharedPreferences(scope);
        if (keystore.containsAlias(scope)) keystore.deleteEntry(scope);
        new android.util.AtomicFile(file).delete();
    }

    private SecureStore store(String type) {
        return new SecureStore(type, file, legacy, scope);
    }

    private JSONObject sample() throws Exception {
        JSONObject tab = new JSONObject().put("url", URL).put("title", "classified").put("desktop", true);
        return new JSONObject().put("tabs", new JSONArray().put(tab)).put("position", 0);
    }

    private SecureStore populated() throws Exception {
        SecureStore s = store("tabs");
        assertEquals(0, s.read().getJSONArray("tabs").length());
        s.write(sample());
        return s;
    }

    private interface Operation { void run() throws IOException; }
    private static void rejected(Operation op) {
        try {
            op.run();
            fail("An invalid or stale snapshot was accepted");
        } catch (IOException expected) { /* expected */ }
    }

    @Test public void migratesTabsAndPreservesUnrelatedPreferences() throws Exception {
        assertTrue(legacy.edit().putString("tabs", sample().getJSONArray("tabs").toString())
                .putInt("position", 0).putInt("theme", 2).commit());
        JSONObject migrated = store("tabs").read();
        assertEquals(URL, migrated.getJSONArray("tabs").getJSONObject(0).getString("url"));
        assertFalse(legacy.contains("tabs"));
        assertFalse(legacy.contains("position"));
        assertEquals(2, legacy.getInt("theme", -1));
        assertNull(keystore.getKey(scope, null).getEncoded());
        assertEquals(migrated.toString(), store("tabs").read().toString());
        String raw = new String(Files.readAllBytes(file.toPath()), StandardCharsets.ISO_8859_1);
        assertFalse(raw.contains("orla-test-only"));
        assertFalse(raw.contains("classified"));
    }

    @Test public void migratesUrlKeysTombstonesAndProviderUri() throws Exception {
        JSONObject bookmark = new JSONObject().put("url", URL).put("title", "")
                .put("deleted", true).put("modified", System.currentTimeMillis());
        assertTrue(legacy.edit().putString(URL, bookmark.toString()).putString("linked_file", URI).commit());
        store("bookmarks").read();
        assertFalse(legacy.contains(URL));
        assertFalse(legacy.contains("linked_file"));
        JSONObject restored = store("bookmarks").read();
        JSONObject first = restored.getJSONArray("bookmarks").getJSONObject(0);
        assertTrue(first.getBoolean("deleted"));
        assertEquals(URL, first.getString("url"));
        assertEquals(URI, restored.getString("linked_file"));
        String raw = new String(Files.readAllBytes(file.toPath()), StandardCharsets.ISO_8859_1);
        assertFalse(raw.contains("orla-test-only"));
        assertFalse(raw.contains("private-file"));
    }

    @Test public void malformedLegacyDataSurvivesFailedMigration() {
        assertTrue(legacy.edit().putString("tabs", "{").commit());
        SecureStore s = store("tabs");
        rejected(s::read);
        rejected(() -> s.write(new JSONObject()));
        assertEquals("{", legacy.getString("tabs", null));
        assertFalse(file.exists());
    }

    @Test public void everySaveUsesFreshIvAndPurposeIsAuthenticated() throws Exception {
        SecureStore s = populated();
        byte[] before = Files.readAllBytes(file.toPath());
        s.write(sample());
        byte[] after = Files.readAllBytes(file.toPath());
        assertFalse(Arrays.equals(Arrays.copyOfRange(before, 1, 13), Arrays.copyOfRange(after, 1, 13)));
        // Even deliberately reusing the key, the other store cannot open a tabs record.
        rejected(store("bookmarks")::read);
        assertEquals(URL, s.read().getJSONArray("tabs").getJSONObject(0).getString("url"));
    }

    @Test public void alteredTagCannotBeOverwrittenOrReplacedWithPlaintext() throws Exception {
        SecureStore s = populated();
        byte[] corrupted = Files.readAllBytes(file.toPath());
        corrupted[corrupted.length - 1] ^= 1;
        Files.write(file.toPath(), corrupted);
        assertTrue(legacy.edit().putString("tabs", "[]").commit());
        rejected(() -> s.write(new JSONObject()));
        rejected(s::read);
        rejected(() -> s.write(new JSONObject()));
        assertArrayEquals(corrupted, Files.readAllBytes(file.toPath()));
        assertTrue(legacy.contains("tabs"));
    }

    @Test public void losingKeystoreKeyDoesNotResetOrReplaceData() throws Exception {
        SecureStore s = populated();
        byte[] original = Files.readAllBytes(file.toPath());
        keystore.deleteEntry(scope);
        rejected(() -> s.write(new JSONObject()));
        rejected(s::read);
        assertFalse(keystore.containsAlias(scope));
        assertArrayEquals(original, Files.readAllBytes(file.toPath()));
    }

    @Test public void rejectTruncatedOrMissingSnapshotAfterMigration() throws Exception {
        populated();
        Files.write(file.toPath(), new byte[]{1, 2});
        rejected(store("tabs")::read);
        Files.delete(file.toPath());
        rejected(store("tabs")::read);
    }

    @Test public void staleActivityCannotOverwriteNewerSnapshot() throws Exception {
        SecureStore stale = populated();
        SecureStore other = store("tabs");
        JSONObject value = other.read().put("tabs", new JSONArray());
        other.write(value);
        rejected(() -> stale.write(new JSONObject()));
        assertEquals(0, stale.read().getJSONArray("tabs").length());
    }
}
