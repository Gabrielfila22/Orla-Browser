package br.com.orla.browser;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Authenticated local snapshots. Never exports the key or falls back to plaintext. */
final class SecureStore {
    private static final String PROVIDER = "AndroidKeyStore";
    private static final String TRANSFORM = "AES/GCM/NoPadding";
    private static final String MIGRATED = "orla_encrypted_v1";
    private static final byte VERSION = 1;
    private static final int IV_BYTES = 12, TAG_BYTES = 16, HEADER = 1 + IV_BYTES;
    private static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final Object TABS_LOCK = new Object(), BOOKMARKS_LOCK = new Object();

    private final Object lock;
    private final AtomicFile file;
    private final String alias;
    private final byte[] purpose;
    private final SharedPreferences legacy;
    private final boolean tabs;
    private boolean opened;
    private byte[] lastHash;

    SecureStore(Context context, String category) {
        this(category, new File(context.getNoBackupFilesDir(), category + ".gcm"),
                context.getSharedPreferences("tabs".equals(category) ? "orla" : category,
                        Context.MODE_PRIVATE), context.getPackageName() + "." + category + ".v1");
    }

    // Instrumentation uses isolated files, aliases and legacy preferences.
    SecureStore(String category, File path, SharedPreferences legacy, String alias) {
        tabs = "tabs".equals(category);
        if (!tabs && !"bookmarks".equals(category)) throw new IllegalArgumentException("Unknown store");
        lock = tabs ? TABS_LOCK : BOOKMARKS_LOCK;
        file = new AtomicFile(path);
        this.legacy = legacy;
        this.alias = alias;
        purpose = ("Orla/v1/" + category).getBytes(StandardCharsets.UTF_8);
    }

    JSONObject read() throws IOException {
        synchronized (lock) {
            opened = false;
            try {
                byte[] existing = bytes();
                JSONObject value;
                if (existing != null) {
                    value = decrypt(existing);
                    lastHash = hash(existing);
                    retireLegacy();
                } else {
                    if (legacy.contains(MIGRATED) || lastHash != null)
                        throw new IOException("Encrypted snapshot missing");
                    value = importLegacy();
                    if (value != null) commit(value, true);
                    else value = new JSONObject().put(tabs ? "tabs" : "bookmarks", new JSONArray());
                }
                opened = true;
                return value;
            } catch (GeneralSecurityException | JSONException | RuntimeException e) {
                throw new IOException("Unable to authenticate local data", e);
            }
        }
    }

    void write(JSONObject value) throws IOException {
        synchronized (lock) {
            if (!opened) throw new IOException("Read the protected store first");
            try {
                // Do not overwrite a corrupted file or newer write from another Activity.
                byte[] existing = bytes();
                if (existing == null ? lastHash != null : !MessageDigest.isEqual(hash(existing), lastHash))
                    throw new IOException("Snapshot changed since read");
                commit(value, existing == null);
            } catch (GeneralSecurityException | JSONException | RuntimeException e) {
                throw new IOException("Unable to encrypt local data", e);
            }
        }
    }

    private static byte[] hash(byte[] bytes) throws GeneralSecurityException {
        return MessageDigest.getInstance("SHA-256").digest(bytes);
    }

    private byte[] bytes() throws IOException {
        try (FileInputStream in = file.openRead()) {
            long size = in.getChannel().size();
            if (size < HEADER + TAG_BYTES || size > MAX_BYTES + HEADER + TAG_BYTES)
                throw new IOException("Invalid snapshot length");
            byte[] result = new byte[(int) size];
            new DataInputStream(in).readFully(result);
            if (in.read() != -1) throw new IOException("Snapshot grew while reading");
            return result;
        } catch (FileNotFoundException e) {
            if (file.getBaseFile().exists()) throw e;
            return null;
        }
    }

    private SecretKey key(boolean allowCreate) throws GeneralSecurityException, IOException {
        KeyStore store = KeyStore.getInstance(PROVIDER);
        store.load(null);
        SecretKey existing = (SecretKey) store.getKey(alias, null);
        if (existing != null) return existing;
        if (!allowCreate || store.containsAlias(alias))
            throw new GeneralSecurityException("Keystore key unavailable");
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER);
        generator.init(new KeyGenParameterSpec.Builder(alias,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true).build());
        return generator.generateKey();
    }

    private byte[] encrypt(JSONObject value, boolean initial)
            throws GeneralSecurityException, IOException {
        Cipher cipher = Cipher.getInstance(TRANSFORM);
        cipher.init(Cipher.ENCRYPT_MODE, key(initial));
        // The Android Keystore provider generates a fresh IV for every encryption.
        byte[] iv = cipher.getIV();
        if (iv == null || iv.length != IV_BYTES) throw new GeneralSecurityException("Invalid IV");
        cipher.updateAAD(purpose);
        byte[] plain = value.toString().getBytes(StandardCharsets.UTF_8);
        try {
            if (plain.length > MAX_BYTES) throw new IOException("Snapshot too large");
            byte[] encrypted = cipher.doFinal(plain);
            return ByteBuffer.allocate(HEADER + encrypted.length)
                    .put(VERSION).put(iv).put(encrypted).array();
        } finally {
            Arrays.fill(plain, (byte) 0);
        }
    }

    private JSONObject decrypt(byte[] data) throws GeneralSecurityException, JSONException, IOException {
        if (data[0] != VERSION) throw new IOException("Unsupported snapshot version");
        Cipher cipher = Cipher.getInstance(TRANSFORM);
        cipher.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(TAG_BYTES * 8, data, 1, IV_BYTES));
        cipher.updateAAD(purpose);
        byte[] plain = cipher.doFinal(data, HEADER, data.length - HEADER);
        try {
            return new JSONObject(new String(plain, StandardCharsets.UTF_8));
        } finally {
            Arrays.fill(plain, (byte) 0);
        }
    }

    private void commit(JSONObject value, boolean initial)
            throws GeneralSecurityException, JSONException, IOException {
        byte[] encrypted = encrypt(value, initial);
        FileOutputStream stream = file.startWrite();
        try {
            stream.write(encrypted);
            file.finishWrite(stream);
        } catch (IOException | RuntimeException e) {
            file.failWrite(stream);
            throw e;
        }
        byte[] persisted = bytes();
        if (!Arrays.equals(encrypted, persisted)) throw new IOException("Snapshot did not persist");
        if (initial) decrypt(persisted);
        lastHash = hash(encrypted);
        retireLegacy();
    }

    private JSONObject importLegacy() throws JSONException {
        if (tabs) {
            if (!legacy.contains("tabs")) return null;
            return new JSONObject().put("tabs", new JSONArray(legacy.getString("tabs", "[]")))
                    .put("position", legacy.getInt("position", 0));
        }
        Map<String, ?> values = legacy.getAll();
        if (values.isEmpty()) return null;
        JSONObject result = new JSONObject();
        JSONArray rows = new JSONArray();
        for (Map.Entry<String, ?> entry : values.entrySet()) {
            String raw = (String) entry.getValue();
            if ("linked_file".equals(entry.getKey())) {
                result.put("linked_file", raw);
            } else {
                JSONObject row = new JSONObject(raw);
                if (!entry.getKey().equals(row.getString("url"))) throw new JSONException("Invalid bookmark");
                rows.put(row);
            }
        }
        return result.put("bookmarks", rows);
    }

    // Safe to repeat if interrupted between authenticating the new file and this commit.
    private void retireLegacy() throws IOException {
        if (legacy.getBoolean(MIGRATED, false)) return;
        SharedPreferences.Editor editor = legacy.edit();
        if (tabs) editor.remove("tabs").remove("position");
        else editor.clear();
        if (!editor.putBoolean(MIGRATED, true).commit()) throw new IOException("Migration incomplete");
    }
}
