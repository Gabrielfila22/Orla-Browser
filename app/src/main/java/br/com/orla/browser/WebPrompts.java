package br.com.orla.browser;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.webkit.URLUtil;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import org.mozilla.geckoview.AllowOrDeny;
import org.mozilla.geckoview.GeckoResult;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.WebResponse;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Supplier;

final class WebPrompts implements GeckoSession.PromptDelegate, GeckoSession.PermissionDelegate {
    private static final int UPLOAD = 820, SAVE = 821, PERMISSION = 822;
    private static final Executor IO = Executors.newFixedThreadPool(3);
    private final Activity activity;
    private final File uploads;
    private GeckoSession selected;
    private boolean tracking;
    private Callback pendingPermission;
    private GeckoSession permissionSession;
    private String permissionOrigin;
    private String[] permissionNames;
    private final java.util.Map<GeckoSession,File> privateUploads = new java.util.WeakHashMap<>();
    private Consumer<Intent> pendingFile;
    private InputStream pendingDownload;

    WebPrompts(Activity activity) {
        this.activity = activity;
        uploads = new File(activity.getCacheDir(), "uploads");
        IO.execute(() -> {
            File[] dirs = uploads.listFiles();
            if (dirs == null) return;
            long expired = System.currentTimeMillis() - 86_400_000L;
            for (File dir : dirs) {
                if (dir.lastModified() >= expired && !dir.getName().startsWith("private-")) continue;
                removeUploadDir(dir);
            }
        });
    }

    private static void removeUploadDir(File dir) {
        File[] files=dir.listFiles();
        if(files!=null) for(File file:files) {
            if(file.isDirectory()) removeUploadDir(file);
            else file.delete();
        }
        dir.delete();
    }

    void forget(GeckoSession session) {
        File directory=privateUploads.remove(session);
        if(directory!=null) IO.execute(()->removeUploadDir(directory));
    }

    boolean busy() { return pendingFile!=null || pendingPermission!=null || pendingDownload!=null; }

    void bind(GeckoSession session) {
        session.setPromptDelegate(this);
        session.setPermissionDelegate(this);
    }

    void active(GeckoSession session) {
        tracking = true;
        selected = session;
    }

    void destroy() {
        active(null);
        if (pendingDownload != null) close(pendingDownload);
        if (pendingFile != null) pendingFile.accept(null);
        if (pendingPermission != null) pendingPermission.reject();
        pendingDownload = null;
        pendingFile = null;
        pendingPermission = null;
    }

    private boolean visible(GeckoSession session) {
        return (!tracking || selected == session) && session.isOpen()
                && !activity.isFinishing() && !activity.isDestroyed();
    }

    private AlertDialog.Builder dialog(String title) {
        return new AlertDialog.Builder(activity).setTitle(title);
    }

    private GeckoResult<PromptResponse> ask(GeckoSession session, BasePrompt p,
            AlertDialog.Builder builder, String accept, Supplier<PromptResponse> confirm) {
        return ask(session, p, builder, accept, confirm, p::dismiss);
    }

    private GeckoResult<PromptResponse> ask(GeckoSession session, BasePrompt p,
            AlertDialog.Builder builder, String accept, Supplier<PromptResponse> confirm,
            Supplier<PromptResponse> decline) {
        if (!visible(session)) return GeckoResult.fromValue(p.dismiss());
        GeckoResult<PromptResponse> result = new GeckoResult<>();
        builder.setPositiveButton(accept, (d, i) -> {
            if (!p.isComplete()) result.complete(visible(session) ? confirm.get() : decline.get());
        });
        AlertDialog d = builder.create();
        d.setOnDismissListener(ignored -> {
            if (!p.isComplete()) result.complete(decline.get());
        });
        p.setDelegate(new PromptInstanceDelegate() {
            @Override public void onPromptDismiss(BasePrompt prompt) { d.dismiss(); }
            @Override public void onPromptUpdate(BasePrompt prompt) { d.dismiss(); }
        });
        d.show();
        return result;
    }

    @Override public GeckoResult<PromptResponse> onAlertPrompt(GeckoSession session, AlertPrompt p) {
        return ask(session, p, dialog("Mensagem do site").setMessage(p.message), "OK", p::dismiss);
    }

    @Override public GeckoResult<PromptResponse> onButtonPrompt(GeckoSession session, ButtonPrompt p) {
        return ask(session, p, dialog("Confirmação do site").setMessage(p.message)
                .setNegativeButton("Cancelar", null), "OK", () -> p.confirm(ButtonPrompt.Type.POSITIVE),
                () -> p.confirm(ButtonPrompt.Type.NEGATIVE));
    }

    @Override public GeckoResult<PromptResponse> onTextPrompt(GeckoSession session, TextPrompt p) {
        EditText text = new EditText(activity);
        text.setSingleLine();
        text.setText(p.defaultValue);
        text.selectAll();
        return ask(session, p, dialog("Pergunta do site").setMessage(p.message).setView(text)
                .setNegativeButton("Cancelar", null), "OK", () -> p.confirm(text.getText().toString()));
    }

    @Override public GeckoResult<PromptResponse> onBeforeUnloadPrompt(GeckoSession session, BeforeUnloadPrompt p) {
        return ask(session, p, dialog("Sair da página?").setMessage("Alterações não salvas podem ser perdidas.")
                .setNegativeButton("Ficar", null), "Sair", () -> p.confirm(AllowOrDeny.ALLOW),
                () -> p.confirm(AllowOrDeny.DENY));
    }

    @Override public GeckoResult<PromptResponse> onRepostConfirmPrompt(GeckoSession session, RepostConfirmPrompt p) {
        return ask(session, p, dialog("Reenviar os dados do formulário?")
                .setNegativeButton("Cancelar", null), "Reenviar", () -> p.confirm(AllowOrDeny.ALLOW),
                () -> p.confirm(AllowOrDeny.DENY));
    }

    private static String origin(String value) {
        if (value == null) return null;
        String site=OrlaCore.origin(value);
        return site!=null && site.startsWith("https://") ? site : null;
    }
    private boolean allowed(GeckoSession session, String site, int kind) {
        return visible(session) && ((MainActivity)activity).privacy.prompt(session,site,kind);
    }

    @Override public GeckoResult<PromptResponse> onAuthPrompt(GeckoSession session, AuthPrompt p) {
        AuthPrompt.AuthOptions options = p.authOptions;
        String site = origin(options.uri);
        if (site == null || (options.flags & AuthPrompt.AuthOptions.Flags.CROSS_ORIGIN_SUB_RESOURCE) != 0) {
            return GeckoResult.fromValue(p.dismiss());
        }
        boolean onlyPassword = (options.flags & AuthPrompt.AuthOptions.Flags.ONLY_PASSWORD) != 0;
        EditText user = new EditText(activity);
        user.setSingleLine();
        user.setHint("Usuário");
        user.setText(options.username);
        EditText password = new EditText(activity);
        password.setSaveEnabled(false);
        password.setSingleLine();
        password.setHint("Senha");
        password.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        LinearLayout fields = new LinearLayout(activity);
        fields.setOrientation(LinearLayout.VERTICAL);
        if (!onlyPassword) fields.addView(user);
        fields.addView(password);
        return ask(session, p, dialog("Entrar em " + site).setView(fields)
                .setNegativeButton("Cancelar", null), "Entrar", () -> {
            if (!site.equals(origin(((MainActivity)activity).current.url))) return p.dismiss();
            String pass = password.getText().toString();
            password.getText().clear();
            return onlyPassword ? p.confirm(pass) : p.confirm(user.getText().toString(), pass);
        });
    }

    private void choices(ChoicePrompt.Choice[] items, List<ChoicePrompt.Choice> out) {
        for (ChoicePrompt.Choice item : items) {
            if (item.separator || item.disabled) continue;
            if (item.items != null) choices(item.items, out);
            else out.add(item);
        }
    }

    @Override public GeckoResult<PromptResponse> onChoicePrompt(GeckoSession session, ChoicePrompt p) {
        List<ChoicePrompt.Choice> options = new ArrayList<>();
        choices(p.choices, options);
        if (options.isEmpty()) return GeckoResult.fromValue(p.dismiss());
        AlertDialog.Builder builder = dialog("Selecionar").setNegativeButton("Cancelar", null);
        String[] labels = new String[options.size()];
        boolean[] checks = new boolean[labels.length];
        int[] current = {-1};
        for (int i = 0; i < labels.length; i++) {
            labels[i] = options.get(i).label;
            checks[i] = options.get(i).selected;
            if (checks[i]) current[0] = i;
        }
        if (p.type == ChoicePrompt.Type.MULTIPLE) {
            builder.setMultiChoiceItems(labels, checks, (d, i, checked) -> checks[i] = checked);
            return ask(session, p, builder, "OK", () -> {
                List<String> ids = new ArrayList<>();
                for (int i = 0; i < checks.length; i++) if (checks[i]) ids.add(options.get(i).id);
                return p.confirm(ids.toArray(new String[0]));
            });
        }
        builder.setSingleChoiceItems(labels, current[0], (d, i) -> current[0] = i);
        return ask(session, p, builder, "OK", () -> current[0] < 0 ? p.dismiss() : p.confirm(options.get(current[0])));
    }

    @androidx.annotation.OptIn(markerClass = org.mozilla.geckoview.ExperimentalGeckoViewApi.class)
    @Override public GeckoResult<Integer> onContentPermissionRequest(GeckoSession session, ContentPermission p) {
        if (p.permission == PERMISSION_AUTOPLAY_INAUDIBLE)
            return GeckoResult.fromValue(ContentPermission.VALUE_ALLOW);
        String site = origin(p.uri);
        String request = switch (p.permission) {
            case PERMISSION_GEOLOCATION -> "acessar sua localização";
            case PERMISSION_PERSISTENT_STORAGE -> "manter dados permanentemente no aparelho";
            case PERMISSION_MEDIA_KEY_SYSTEM_ACCESS -> "reproduzir conteúdo protegido";
            default -> null;
        };
        if (request == null) return GeckoResult.fromValue(ContentPermission.VALUE_PROMPT);
        int kind = p.permission==PERMISSION_GEOLOCATION ? OrlaCore.LOCATION :
                p.permission==PERMISSION_PERSISTENT_STORAGE ? OrlaCore.STORAGE : OrlaCore.DRM;
        if (!allowed(session,site,kind)) {
            // Refuse this request without saving a permanent denial in the engine.
            return GeckoResult.fromValue(ContentPermission.VALUE_PROMPT);
        }
        GeckoResult<Integer> result = new GeckoResult<>();
        dialog("Permissão do site").setMessage(site + " quer " + request + ".")
                .setPositiveButton("Permitir", (d, i) -> result.complete(allowed(session,site,kind)
                        ? ContentPermission.VALUE_ALLOW : ContentPermission.VALUE_PROMPT))
                .setNegativeButton("Negar", (d, i) -> result.complete(ContentPermission.VALUE_DENY))
                .setOnCancelListener(d -> result.complete(ContentPermission.VALUE_PROMPT)).show();
        p.notifyShown();
        return result;
    }

    @Override public void onMediaPermissionRequest(GeckoSession session, String uri,
            MediaSource[] videos, MediaSource[] audios, MediaCallback callback) {
        String site = origin(uri);
        int kind=(videos!=null ? OrlaCore.CAMERA : 0) | (audios!=null ? OrlaCore.MIC : 0);
        if (!allowed(session,site,kind) || (videos == null && audios == null)
                || (videos != null && (videos.length == 0 || videos[0].source != MediaSource.SOURCE_CAMERA))
                || (audios != null && (audios.length == 0 || audios[0].source != MediaSource.SOURCE_MICROPHONE))) {
            callback.reject();
            return;
        }
        String what = videos == null ? "o microfone" : audios == null ? "a câmera" : "a câmera e o microfone";
        dialog("Permissão do site").setMessage(site + " quer usar " + what + ".")
                .setPositiveButton("Permitir", (d, i) -> {
                    if (!allowed(session,site,kind)) callback.reject();
                    else callback.grant(videos == null ? null : videos[0], audios == null ? null : audios[0]);
                })
                .setNegativeButton("Negar", (d, i) -> callback.reject())
                .setOnCancelListener(d -> callback.reject()).show();
    }

    static int permissionMask(String[] names) {
        if (names==null) return 0;
        int mask=0;
        for (String name:names) {
            if (name==null) return 0;
            switch (name) {
                case android.Manifest.permission.ACCESS_COARSE_LOCATION,
                     android.Manifest.permission.ACCESS_FINE_LOCATION -> mask |= OrlaCore.LOCATION;
                case android.Manifest.permission.CAMERA -> mask |= OrlaCore.CAMERA;
                case android.Manifest.permission.RECORD_AUDIO -> mask |= OrlaCore.MIC;
                default -> { return 0; }
            }
        }
        return mask;
    }

    @Override public void onAndroidPermissionsRequest(GeckoSession session, String[] permissions, Callback cb) {
        MainActivity.Tab tab=((MainActivity)activity).current;
        String site=tab==null ? null : origin(tab.url);
        if (pendingPermission != null || !allowed(session,site,permissionMask(permissions))) {
            cb.reject();
            return;
        }
        pendingPermission = cb;
        permissionSession=session;
        permissionOrigin=site;
        permissionNames=permissions.clone();
        activity.requestPermissions(permissions, PERMISSION);
    }

    void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        if (code != PERMISSION || pendingPermission == null) return;
        Callback cb = pendingPermission;
        pendingPermission = null;
        boolean granted = results.length > 0 && results.length == permissions.length &&
                java.util.Arrays.equals(permissionNames,permissions) &&
                allowed(permissionSession,permissionOrigin,permissionMask(permissions));
        permissionSession=null;
        permissionOrigin=null;
        permissionNames=null;
        for (int result : results) granted &= result == PackageManager.PERMISSION_GRANTED;
        if (granted) cb.grant();
        else cb.reject();
    }

    @Override public GeckoResult<PromptResponse> onFilePrompt(GeckoSession session, FilePrompt p) {
        if (!visible(session) || pendingFile != null || p.type == FilePrompt.Type.FOLDER) {
            return GeckoResult.fromValue(p.dismiss());
        }
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, p.type == FilePrompt.Type.MULTIPLE);
        if (p.mimeTypes != null && p.mimeTypes.length > 0) pick.putExtra(Intent.EXTRA_MIME_TYPES, p.mimeTypes);
        GeckoResult<PromptResponse> result = new GeckoResult<>();
        p.setDelegate(new PromptInstanceDelegate() {
            @Override public void onPromptDismiss(BasePrompt ignored) {
                if (!p.isComplete()) result.complete(p.dismiss());
            }
        });
        pendingFile = data -> {
            if (p.isComplete()) return;
            if (data == null || !visible(session)) {
                result.complete(p.dismiss());
                return;
            }
            File destination=session.getSettings().getUsePrivateMode()
                    ? privateUploads.computeIfAbsent(session,k->new File(uploads,"private-"+UUID.randomUUID()))
                    : uploads;
            IO.execute(() -> {
                List<Uri> files = new ArrayList<>();
                try {
                    ClipData clip = data.getClipData();
                    if (clip == null) files.add(stage(data.getData(),destination));
                    else for (int i = 0; i < clip.getItemCount(); i++) {
                        files.add(stage(clip.getItemAt(i).getUri(),destination));
                        if (p.type == FilePrompt.Type.SINGLE) break;
                    }
                } catch (IOException | RuntimeException e) {
                    files.clear();
                    toast("Não foi possível ler o arquivo.");
                }
                activity.runOnUiThread(() -> {
                    if (destination!=uploads && !privateUploads.containsKey(session))
                        IO.execute(()->removeUploadDir(destination));
                    if (!p.isComplete()) result.complete(files.isEmpty() || !visible(session)
                            ? p.dismiss() : p.confirm(activity, files.toArray(new Uri[0])));
                });
            });
        };
        try {
            activity.startActivityForResult(pick, UPLOAD);
        } catch (RuntimeException e) {
            pendingFile = null;
            result.complete(p.dismiss());
        }
        return result;
    }

    // GeckoView's file prompt needs a local path, including for cloud documents.
    private Uri stage(Uri uri, File destination) throws IOException {
        if (uri == null || !"content".equals(uri.getScheme())) throw new IOException();
        String name = "arquivo";
        try (Cursor c = activity.getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && !c.isNull(0)) name = safeName(c.getString(0));
        }
        File dir = new File(destination, UUID.randomUUID().toString());
        if (!dir.mkdirs()) throw new IOException();
        File file = new File(dir, name);
        try (InputStream in = activity.getContentResolver().openInputStream(uri);
             OutputStream out = new FileOutputStream(file)) {
            copy(in, out);
        }
        return Uri.fromFile(file);
    }

    private static String safeName(String raw) {
        String name = raw.replaceAll("[\\\\/\\p{Cc}\\p{Cf}]", "_").trim();
        return name.isEmpty() || name.equals(".") || name.equals("..") ? "arquivo" : name;
    }

    void download(GeckoSession session, WebResponse response) {
        InputStream stream = response.body;
        if (stream == null) return;
        if (!visible(session) || pendingDownload != null) {
            close(stream);
            return;
        }
        try {
            String type = response.headers.getOrDefault("Content-Type", "application/octet-stream")
                    .split(";", 2)[0].trim();
            String name = URLUtil.guessFileName(response.uri, response.headers.get("Content-Disposition"), type);
            Intent save = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(type).putExtra(Intent.EXTRA_TITLE, safeName(name));
            pendingDownload = stream;
            activity.startActivityForResult(save, SAVE);
        } catch (RuntimeException e) {
            pendingDownload = null;
            close(stream);
            toast("Não foi possível iniciar o download.");
        }
    }

    void onActivityResult(int code, int result, Intent data) {
        if (code == UPLOAD && pendingFile != null) {
            Consumer<Intent> receiver = pendingFile;
            pendingFile = null;
            receiver.accept(result == Activity.RESULT_OK ? data : null);
        }
        if (code != SAVE || pendingDownload == null) return;
        InputStream stream = pendingDownload;
        pendingDownload = null;
        Uri target = result == Activity.RESULT_OK && data != null ? data.getData() : null;
        if (target == null || !"content".equals(target.getScheme())) {
            close(stream);
            return;
        }
        IO.execute(() -> {
            try (InputStream in = stream; OutputStream out = activity.getContentResolver().openOutputStream(target)) {
                copy(in, out);
            } catch (IOException | RuntimeException e) {
                toast("Falha ao salvar o download.");
                return;
            }
            toast("Download concluído.");
        });
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        if (in == null || out == null) throw new IOException();
        byte[] buffer = new byte[65536];
        int length;
        while ((length = in.read(buffer)) != -1) out.write(buffer, 0, length);
    }

    private static void close(InputStream stream) {
        IO.execute(() -> {
            try { stream.close(); } catch (IOException ignored) {}
        });
    }

    private void toast(String message) {
        activity.runOnUiThread(() -> Toast.makeText(activity.getApplicationContext(), message, Toast.LENGTH_SHORT).show());
    }
}
