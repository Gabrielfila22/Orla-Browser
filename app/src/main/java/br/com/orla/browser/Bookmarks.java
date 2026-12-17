package br.com.orla.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

final class Bookmarks {
    private static final int CREATE = 810, LINK = 811;
    private static final int ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION
            | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
    private static final String FILE = "linked_file";
    private static final String FORMAT = "orla/bookmarks-v1";
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final Executor IO = Executors.newSingleThreadExecutor();

    private final Activity activity;
    private final SecureStore store;
    private final Runnable onChange;
    private final Consumer<String> openUrl;
    private boolean busy;
    private volatile Set<String> visible = Collections.emptySet();
    private volatile String linked;

    Bookmarks(Activity activity, Runnable onChange, Consumer<String> openUrl) {
        this.activity = activity;
        this.onChange = onChange;
        this.openUrl = openUrl;
        store = new SecureStore(activity, "bookmarks");
        IO.execute(() -> {
            try {
                index(local());
            } catch (IOException | JSONException e) {
                message("Falha ao abrir os favoritos protegidos. Dados locais preservados.");
            }
        });
    }

    private static boolean valid(String url) {
        if (url == null || url.length() > 16384 || url.contains("\n") || url.contains("\r")) {
            return false;
        }
        Uri uri = Uri.parse(url);
        return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                && uri.getHost() != null && !uri.getHost().isEmpty() && uri.getUserInfo() == null;
    }

    boolean contains(String url) {
        return valid(url) && visible.contains(url);
    }

    void toggle(String url, String title) {
        if (!valid(url)) {
            message("Abra um site para adicioná-lo aos favoritos.");
            return;
        }
        IO.execute(() -> toggleLocal(url, title));
    }

    private void toggleLocal(String url, String title) {
        try {
            Map<String, JSONObject> items = local();
            JSONObject old = items.getOrDefault(url, new JSONObject());
            boolean remove = !old.optBoolean("deleted", true);
            String label = title == null ? "" : title.trim();
            long time = Math.max(System.currentTimeMillis(), old.optLong("modified") + 1);
            // Keep a deletion marker so a second device cannot restore a removed bookmark.
            JSONObject item = new JSONObject().put("url", url).put("modified", time)
                    .put("deleted", remove).put("title", remove ? "" : label.substring(0, Math.min(512, label.length())));
            items.put(url, item);
            persist(items, linked);
            message(remove ? "Favorito removido" : "Favorito adicionado");
        } catch (IOException | JSONException e) {
            message("Não foi possível salvar o favorito.");
        }
    }

    void show() {
        IO.execute(() -> {
            ArrayList<JSONObject> items = new ArrayList<>();
            try {
                for (JSONObject item : local().values()) {
                    if (!item.getBoolean("deleted")) items.add(item);
                }
                items.sort((a, b) -> Long.compare(b.optLong("modified"), a.optLong("modified")));
                activity.runOnUiThread(() -> showList(items));
            } catch (IOException | JSONException e) {
                message("Não foi possível ler os favoritos protegidos.");
            }
        });
    }

    private void showList(ArrayList<JSONObject> items) {
        if (activity.isDestroyed() || activity.isFinishing()) return;
        AlertDialog.Builder dialog = new AlertDialog.Builder(activity)
                .setTitle("Favoritos")
                .setNegativeButton("Fechar", null)
                .setPositiveButton("Sincronizar", (d, i) -> syncDialog());
        if (items.isEmpty()) {
            dialog.setMessage("Use a estrela para salvar uma página aqui.");
        } else {
            String[] labels = new String[items.size()];
            for (int i = 0; i < items.size(); i++) {
                JSONObject item = items.get(i);
                String title = item.optString("title");
                String url = item.optString("url");
                labels[i] = title.isEmpty() ? url : title + " · " + Uri.parse(url).getHost();
            }
            dialog.setItems(labels, (d, i) -> openUrl.accept(items.get(i).optString("url")));
        }
        dialog.show();
    }

    private void syncDialog() {
        if (busy) {
            message("Sincronização em andamento.");
            return;
        }
        AlertDialog.Builder dialog = new AlertDialog.Builder(activity)
                .setTitle("Sincronizar favoritos")
                .setNegativeButton("Cancelar", null);
        if (linked == null) {
            dialog.setMessage("Crie ou escolha um arquivo do Orla na nuvem pelo seletor do Android. "
                    + "A sincronização manual combina alterações e exclusões nos dois sentidos. "
                    + "O arquivo contém títulos e endereços, inclusive os removidos, sem criptografia.")
                    .setNeutralButton("Criar arquivo", (d, i) -> pick(CREATE))
                    .setPositiveButton("Abrir arquivo", (d, i) -> pick(LINK));
        } else {
            Uri uri = Uri.parse(linked);
            dialog.setMessage("O Orla vai combinar os favoritos deste dispositivo e do arquivo vinculado. "
                    + "Para cada endereço, vale a alteração mais recente, inclusive a exclusão.")
                    .setNeutralButton("Desvincular", (d, i) -> IO.execute(() -> unlink(uri)))
                    .setPositiveButton("Sincronizar agora", (d, i) -> sync(uri, false));
        }
        dialog.show();
    }

    private void unlink(Uri uri) {
        try {
            Map<String, JSONObject> items = local();
            if (!uri.toString().equals(linked)) return;
            persist(items, null);
            release(uri);
            message("Arquivo desvinculado. Favoritos mantidos.");
        } catch (IOException | JSONException e) {
            message("Não foi possível desvincular o arquivo.");
        }
    }

    private void pick(int code) {
        Intent intent = new Intent(code == CREATE ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).addFlags(ACCESS | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
                .setType(code == CREATE ? "application/json" : "*/*");
        if (code == CREATE) intent.putExtra(Intent.EXTRA_TITLE, "orla-favoritos.json");
        try {
            activity.startActivityForResult(intent, code);
        } catch (android.content.ActivityNotFoundException e) {
            message("Seletor de arquivos indisponível.");
        }
    }

    void onActivityResult(int requestCode, int resultCode, Intent data) {
        if ((requestCode != CREATE && requestCode != LINK) || resultCode != Activity.RESULT_OK
                || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (!"content".equals(uri.getScheme()) || (data.getFlags() & ACCESS) != ACCESS) {
            message("Escolha um arquivo com acesso de leitura e gravação.");
            return;
        }
        try {
            activity.getContentResolver().takePersistableUriPermission(uri, ACCESS);
            sync(uri, requestCode == CREATE);
        } catch (SecurityException e) {
            message("O provedor não permitiu vincular o arquivo.");
        }
    }

    private void release(Uri uri) {
        try {
            activity.getContentResolver().releasePersistableUriPermission(uri, ACCESS);
        } catch (SecurityException ignored) {
            // The provider may have already revoked this grant.
        }
    }

    // Reads and writes share IO's single queue, including changes made during sync.
    private Map<String, JSONObject> local() throws IOException, JSONException {
        JSONObject snapshot = store.read();
        linked = snapshot.has(FILE) ? snapshot.getString(FILE) : null;
        JSONArray rows = snapshot.getJSONArray("bookmarks");
        Map<String, JSONObject> items = new HashMap<>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            String url = row.getString("url");
            if (!valid(url)) throw new JSONException("Invalid bookmark");
            items.put(url, row);
        }
        return items;
    }

    private void index(Map<String, JSONObject> items) throws JSONException {
        Set<String> active = new HashSet<>();
        for (Map.Entry<String, JSONObject> entry : items.entrySet()) {
            if (!entry.getValue().getBoolean("deleted")) active.add(entry.getKey());
        }
        visible = active;
    }

    private void persist(Map<String, JSONObject> items, String uri) throws IOException, JSONException {
        store.write(new JSONObject().put("bookmarks", new JSONArray(items.values())).put(FILE, uri));
        linked = uri;
        index(items);
        activity.runOnUiThread(() -> {
            if (!activity.isDestroyed() && !activity.isFinishing()) onChange.run();
        });
    }

    private static void merge(Map<String, JSONObject> items, JSONObject item) throws JSONException {
        String url = item.getString("url");
        long time = item.getLong("modified");
        String title = item.getString("title");
        boolean deleted = item.getBoolean("deleted");
        if (!valid(url) || title.length() > 512 || time <= 0 || time > System.currentTimeMillis() + 86400000L) {
            throw new JSONException("Invalid bookmark");
        }
        JSONObject old = items.get(url);
        if (old != null) {
            long previous = old.getLong("modified");
            if (previous > time) return;
            if (previous == time) {
                boolean wasDeleted = old.getBoolean("deleted");
                if (wasDeleted || (!deleted && old.getString("title").compareTo(title) >= 0)) return;
            }
        }
        items.put(url, new JSONObject().put("url", url).put("modified", time)
                .put("title", deleted ? "" : title).put("deleted", deleted));
    }

    private static void read(ContentResolver resolver, Uri uri, Map<String, JSONObject> items)
            throws IOException, JSONException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (InputStream input = resolver.openInputStream(uri)) {
            if (input == null) throw new IOException();
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                if (bytes.size() + count > MAX_BYTES) throw new JSONException("File too large");
                bytes.write(buffer, 0, count);
            }
        }
        JSONObject data = new JSONObject(bytes.toString("UTF-8"));
        if (!FORMAT.equals(data.getString("format"))) throw new JSONException("Unknown format");
        JSONArray rows = data.getJSONArray("bookmarks");
        for (int i = 0; i < rows.length(); i++) merge(items, rows.getJSONObject(i));
    }

    private void sync(Uri uri, boolean create) {
        if (busy) return;
        busy = true;
        message("Sincronizando favoritos…");
        IO.execute(() -> {
            Map<String, JSONObject> items;
            try {
                ContentResolver resolver = activity.getContentResolver();
                items = local();
                if (!create) read(resolver, uri, items);
                byte[] bytes = new JSONObject().put("format", FORMAT)
                        .put("bookmarks", new JSONArray(items.values()))
                        .toString().getBytes(StandardCharsets.UTF_8);
                if (bytes.length > MAX_BYTES) throw new JSONException("File too large");
                try (OutputStream output = resolver.openOutputStream(uri, "wt")) {
                    if (output == null) throw new IOException();
                    output.write(bytes);
                }
                persist(items, uri.toString());
                message("Favoritos sincronizados");
            } catch (JSONException | IOException | RuntimeException e) {
                if (!uri.toString().equals(linked)) release(uri);
                message(e instanceof JSONException ? "Escolha um arquivo de favoritos do Orla de até 4 MB."
                        : "Falha ao sincronizar. Confira o acesso ao arquivo e ao armazenamento local.");
            } finally {
                activity.runOnUiThread(() -> busy = false);
            }
        });
    }

    private void message(String text) {
        activity.runOnUiThread(() ->
                Toast.makeText(activity.getApplicationContext(), text, Toast.LENGTH_SHORT).show());
    }
}
