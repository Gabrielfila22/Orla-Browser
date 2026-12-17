package br.com.orla.browser;

import android.app.*;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.Build;
import android.text.TextUtils;
import android.text.InputType;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import org.mozilla.geckoview.GeckoSession;
import static android.view.View.*;
import static android.view.ViewGroup.LayoutParams.*;
import static br.com.orla.browser.Glyph.*;

final class Toolbar {
    private final MainActivity a;
    private final Bitmap fox;
    private final int fg, muted, surface, rail, field, accent, tint, page;
    final LinearLayout header, root, strip;
    private final HorizontalScrollView scroll;
    private final EditText address;
    private final ImageButton back, next, reload, security;
    private final View home;
    private final FrameLayout body;
    final ProgressBar progress;
    private boolean input;

    Toolbar(MainActivity a) {
        this.a = a;
        // Share one bitmap across all tabs, sampled for its largest on-screen use.
        BitmapFactory.Options image = new BitmapFactory.Options();
        image.inJustDecodeBounds=true;
        BitmapFactory.decodeResource(a.getResources(),R.drawable.fox,image);
        image.inJustDecodeBounds=false;
        image.inSampleSize=Math.max(1,Integer.highestOneBit(image.outWidth/Math.max(1,dp(56))));
        fox=BitmapFactory.decodeResource(a.getResources(),R.drawable.fox,image);
        boolean dark = a.dark;
        fg = dark ? 0xffedf4f3 : 0xff1c2928;
        muted = dark ? 0xffa9bbb9 : 0xff51645f;
        surface = dark ? 0xff222c2c : Color.WHITE;
        rail = dark ? 0xff101919 : 0xffddebe6;
        field = dark ? 0xff34403f : 0xffeef3f1;
        tint = dark ? 0xff194b40 : 0xffcff2e5;
        accent = dark ? 0xff85f0d0 : 0xff006452;
        page = dark ? 0xff151c1d : 0xfff9fbfa;
        root = box(true);
        root.setFocusableInTouchMode(true);
        root.setBackgroundColor(rail);
        root.setOnApplyWindowInsetsListener((v, i) -> {
            v.setPadding(i.getSystemWindowInsetLeft(),i.getSystemWindowInsetTop(),
                    i.getSystemWindowInsetRight(),i.getSystemWindowInsetBottom());
            return i.consumeSystemWindowInsets();
        });
        Window w = a.getWindow();
        if (Build.VERSION.SDK_INT >= 30) w.setDecorFitsSystemWindows(false);
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(rail);
        w.getDecorView().setSystemUiVisibility(dark ? 0 :
                SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        header = box(true);
        root.addView(header, MATCH_PARENT, WRAP_CONTENT);
        LinearLayout row = box(false);
        row.setPadding(dp(5),dp(5),dp(4),0);
        header.addView(row, MATCH_PARENT,dp(46));
        scroll = new HorizontalScrollView(a);
        scroll.setHorizontalScrollBarEnabled(false);
        strip = box(false);
        scroll.addView(strip,WRAP_CONTENT,MATCH_PARENT);
        row.addView(scroll,new LinearLayout.LayoutParams(0,MATCH_PARENT,1));
        row.addView(button(PLUS,"Nova aba",() -> a.newTab("",a.current.incognito),42));
        row.addView(button(ADDON,"Extensões",a::extensions,42));

        LinearLayout nav = box(false);
        nav.setBackgroundColor(surface);
        nav.setPadding(dp(2),0,dp(2),0);
        header.addView(nav,MATCH_PARENT,dp(54));
        back = button(BACK,"Voltar",() -> a.current.session.goBack(),40);
        next = button(NEXT,"Avançar",() -> a.current.session.goForward(),40);
        reload = button(REFRESH,"Recarregar",a::reload,40);
        nav.addView(back);
        nav.addView(next);
        nav.addView(reload);
        LinearLayout omni = box(false);
        omni.setBackground(pill(field,22));
        nav.addView(omni,new LinearLayout.LayoutParams(0,dp(40),1));
        security = button(SLIDERS,"Informações do site",this::siteInfo,38);
        omni.addView(security);
        address = new EditText(a);
        address.setBackground(null);
        address.setSingleLine(true);
        address.setPadding(0,0,dp(10),0);
        address.setHint("Pesquisar ou digitar URL");
        address.setContentDescription("Barra de endereço");
        address.setTextSize(15);
        address.setTextColor(fg);
        address.setHintTextColor(muted);
        address.setTextDirection(TEXT_DIRECTION_LTR);
        address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        address.setImeOptions(EditorInfo.IME_ACTION_GO | EditorInfo.IME_FLAG_NO_EXTRACT_UI |
                EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        address.setImportantForAutofill(IMPORTANT_FOR_AUTOFILL_NO);
        address.setSaveEnabled(false);
        address.setSelectAllOnFocus(true);
        address.setOnFocusChangeListener((v, focused) -> {
            input = focused;
            int visible = focused ? GONE : VISIBLE;
            back.setVisibility(visible);
            next.setVisibility(visible);
            reload.setVisibility(visible);
            if (a.current != null) {
                if (focused) {
                    address.setText(a.current.url);
                    address.selectAll();
                } else update();
            }
        });
        address.setOnEditorActionListener((v, id, event) -> {
            if (id == EditorInfo.IME_ACTION_GO || id == EditorInfo.IME_ACTION_DONE
                    || event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER && event.getAction()==KeyEvent.ACTION_DOWN) {
                String q = address.getText().toString().trim();
                if (!q.isEmpty()) a.navigate(MainActivity.destination(q));
                return true;
            }
            return false;
        });
        omni.addView(address,new LinearLayout.LayoutParams(0,MATCH_PARENT,1));
        nav.addView(button(MORE,"Menu",this::menu,42));
        progress = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        progress.setProgressTintList(ColorStateList.valueOf(accent));
        progress.setProgressBackgroundTintList(ColorStateList.valueOf(field));
        header.addView(progress,MATCH_PARENT,dp(2));

        body = new FrameLayout(a);
        body.setBackgroundColor(page);
        root.addView(body,new LinearLayout.LayoutParams(MATCH_PARENT,0,1));
        if (a.web != null) attachWeb();
        home = startPage();
        body.addView(home,MATCH_PARENT,MATCH_PARENT);
        a.setContentView(root);
        root.requestFocus();
    }

    void attachWeb() {
        body.addView(a.web,0,new FrameLayout.LayoutParams(MATCH_PARENT,MATCH_PARENT));
    }

    private int dp(int value) { return Math.round(value*a.getResources().getDisplayMetrics().density); }
    private LinearLayout box(boolean vertical) {
        LinearLayout b = new LinearLayout(a);
        b.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        b.setGravity(vertical ? Gravity.CENTER_HORIZONTAL : Gravity.CENTER_VERTICAL);
        return b;
    }
    private TextView text(String value,int size,int color) {
        TextView v = new TextView(a);
        v.setText(value);
        v.setTextSize(size);
        v.setTextColor(color);
        v.setSingleLine(true);
        v.setEllipsize(TextUtils.TruncateAt.END);
        v.setGravity(Gravity.CENTER_VERTICAL);
        return v;
    }
    private GradientDrawable pill(int color,int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }
    private Drawable touch() {
        return new RippleDrawable(ColorStateList.valueOf(0x33889999),null,pill(Color.WHITE,28));
    }
    private ImageButton button(String shape,String desc,Runnable action,int size) {
        ImageButton v = new ImageButton(a);
        v.setContentDescription(desc);
        v.setImageDrawable(new Glyph(shape,fg));
        v.setBackground(touch());
        v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int p = dp((size - (size<37 ? 17 : 21))/2);
        v.setPadding(p,p,p,p);
        v.setOnClickListener(x -> action.run());
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(size),dp(size)));
        return v;
    }
    private void focus() {
        address.requestFocus();
        address.selectAll();
        address.post(() -> a.getSystemService(InputMethodManager.class).showSoftInput(address,0));
    }
    boolean editing() { return input; }
    void endInput() {
        if (!input) return;
        a.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(address.getWindowToken(),0);
        root.requestFocus();
    }
    private View startPage() {
        ScrollView screen = new ScrollView(a);
        screen.setBackgroundColor(page);
        screen.setFillViewport(true);
        LinearLayout wrap = box(true);
        wrap.setGravity(Gravity.CENTER);
        wrap.setPadding(dp(20),dp(36),dp(20),dp(98));
        screen.addView(wrap,MATCH_PARENT,WRAP_CONTENT);
        LinearLayout word = box(false);
        ImageView brand = new ImageView(a);
        brand.setImageBitmap(fox);
        brand.setScaleType(ImageView.ScaleType.CENTER_CROP);
        word.addView(brand,dp(56),dp(56));
        TextView logo = text("Orla",46,fg);
        logo.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        logo.setLetterSpacing(-0.045f);
        logo.setPadding(dp(13),0,0,0);
        word.addView(logo);
        wrap.addView(word,WRAP_CONTENT,dp(70));
        LinearLayout search = box(false);
        search.setBackground(pill(surface,30));
        search.setElevation(dp(2));
        search.setOnClickListener(v -> focus());
        search.setContentDescription("Pesquisar ou abrir endereço");
        search.setForeground(touch());
        search.setPadding(dp(7),0,dp(15),0);
        search.addView(button(SEARCH,"Pesquisar",this::focus,46));
        search.addView(text("Pesquisar ou digitar URL",16,muted));
        int screenWidth = a.getResources().getConfiguration().screenWidthDp;
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(Math.min(screenWidth-40,560)),dp(56));
        lp.setMargins(0,dp(26),0,dp(26));
        wrap.addView(search,lp);
        LinearLayout links = box(false);
        links.setGravity(Gravity.CENTER);
        shortcut(links,STAR,"Favoritos",a.bookmarks::show);
        shortcut(links,ADDON,"Extensões",a::extensions);
        shortcut(links,MOON,"Tema",this::theme);
        wrap.addView(links,WRAP_CONTENT,WRAP_CONTENT);
        return screen;
    }
    private void shortcut(LinearLayout row,String shape,String title,Runnable r) {
        LinearLayout tile = box(true);
        ImageButton icon = button(shape,title,r,48);
        icon.setImageDrawable(new Glyph(shape,accent));
        icon.setBackground(pill(tint,25));
        tile.addView(icon);
        TextView label = text(title,13,fg);
        label.setGravity(Gravity.CENTER);
        label.setPadding(0,dp(8),0,0);
        tile.addView(label);
        tile.setOnClickListener(v -> r.run());
        row.addView(tile,dp(92),WRAP_CONTENT);
    }

    void renderTabs() {
        strip.removeAllViews();
        for (MainActivity.Tab t : a.tabs) {
            boolean selected = t == a.current;
            LinearLayout item = box(false);
            item.setPadding(dp(12),0,dp(4),0);
            if (selected) {
                GradientDrawable tab = pill(surface,0);
                float r = dp(15);
                tab.setCornerRadii(new float[]{r,r,r,r,0,0,0,0});
                item.setBackground(tab);
            }
            item.setOnClickListener(v -> a.select(t));
            item.setForeground(touch());
            ImageView mark = new ImageView(a);
            mark.setImageBitmap(fox);
            mark.setAlpha(selected ? 1f : 0.75f);
            item.addView(mark,dp(20),dp(20));
            t.label = text(t.caption(),14,selected ? fg : muted);
            t.label.setPadding(dp(8),0,0,0);
            item.addView(t.label, new LinearLayout.LayoutParams(0,MATCH_PARENT,1));
            item.addView(button(CLOSE,"Fechar aba",() -> a.close(t),34));
            int width = a.getResources().getConfiguration().screenWidthDp;
            strip.addView(item,dp(Math.max(135,Math.min(220, (width-94)/Math.min(a.tabs.size(),2)))),MATCH_PARENT);
            if (selected) scroll.post(() -> {
                if (item.getLeft() < scroll.getScrollX()) scroll.scrollTo(item.getLeft(),0);
                else if (item.getRight() > scroll.getScrollX()+scroll.getWidth())
                    scroll.scrollTo(item.getRight()-scroll.getWidth(),0);
            });
        }
    }
    void update() {
        MainActivity.Tab tab = a.current;
        boolean blank = tab.url.isEmpty() && tab.session == null;
        home.setVisibility(blank ? VISIBLE : GONE);
        if (a.web != null) a.web.setVisibility(blank ? GONE : VISIBLE);
        if (!input) {
            String value = tab.url;
            if (tab.secure && value.startsWith("https://")) value = value.substring(8);
            if (!value.contentEquals(address.getText())) {
                address.setText(value);
                address.setSelection(0);
                address.scrollTo(0,0);
            }
        }
        back.setEnabled(tab.back);
        next.setEnabled(tab.forward);
        back.setAlpha(tab.back ? 1f : .35f);
        next.setAlpha(tab.forward ? 1f : .35f);
        reload.setEnabled(!blank);
        reload.setAlpha(blank ? .35f : 1f);
        reload.setContentDescription(tab.loading ? "Parar" : "Recarregar");
        reload.setImageDrawable(new Glyph(tab.loading ? CLOSE : REFRESH,fg));
        security.setImageDrawable(new Glyph(blank ? SEARCH : tab.secure ? SLIDERS : WARN,
                tab.secure || blank ? muted : (a.dark ? 0xffffc16c : 0xff924700)));
        progress.setVisibility(tab.loading ? VISIBLE : INVISIBLE);
        progress.setProgress(tab.progress);
    }

    private void siteInfo() {
        if (a.current.url.isEmpty()) { focus(); return; }
        new AlertDialog.Builder(a).setTitle(a.current.secure ? "Conexão segura" : "Conexão não verificada")
                .setMessage(a.current.url).setPositiveButton("Fechar",null)
                .setNeutralButton("Copiar endereço",(d,w) -> a.getSystemService(ClipboardManager.class)
                        .setPrimaryClip(ClipData.newPlainText("URL",a.current.url))).show();
    }
    private void theme() {
        new AlertDialog.Builder(a).setTitle("Tema").setSingleChoiceItems(
                new String[]{"Usar tema do sistema","Claro","Escuro"},a.prefs.getInt("theme",0),
                (d,i) -> {
                    d.dismiss();
                    a.prefs.edit().putInt("theme",i).apply();
                    a.applyTheme();
                }).show();
    }
    private void debug() {
        a.ensureEngine();
        boolean on = a.prefs.getBoolean("debug",false);
        new AlertDialog.Builder(a).setTitle("DevTools · Firefox")
                .setMessage("Em um computador autorizado pelo ADB, abra about:debugging no Firefox e selecione o dispositivo. A depuração dá acesso ao conteúdo das páginas. Desative ao terminar.")
                .setPositiveButton(on ? "Desativar" : "Ativar",(d,w) -> {
                    MainActivity.runtime.getSettings().setRemoteDebuggingEnabled(!on);
                    a.prefs.edit().putBoolean("debug", !on).apply();
                    a.toast(on ? "DevTools desativado" : "DevTools ativo");
                }).setNegativeButton("Cancelar",null).show();
    }
    private void find() {
        GeckoSession session = a.current.session;
        EditText term = new EditText(a);
        term.setHint("Texto na página");
        term.setSingleLine();
        AlertDialog dialog = new AlertDialog.Builder(a).setTitle("Localizar na página").setView(term)
                .setPositiveButton("Próximo",null).setNegativeButton("Fechar",null).create();
        dialog.setOnDismissListener(d -> session.getFinder().clear());
        dialog.show();
        dialog.getButton(-1).setOnClickListener(v -> session.getFinder().find(term.getText().toString(),0)
                .accept(r -> dialog.setTitle(r.found ? r.current + " de " + r.total : "Nenhum resultado")));
    }
    private void entry(PopupWindow window,LinearLayout list,String glyph,String label,Runnable action) {
        LinearLayout row = box(false);
        row.setBackground(touch());
        ImageView icon = new ImageView(a);
        icon.setImageDrawable(new Glyph(glyph,fg));
        row.addView(icon,dp(21),dp(21));
        TextView name = text(label,15,fg);
        name.setPadding(dp(15),0,0,0);
        row.addView(name,WRAP_CONTENT,MATCH_PARENT);
        row.setPadding(dp(16),0,dp(8),0);
        row.setOnClickListener(v -> {window.dismiss(); action.run();});
        list.addView(row,MATCH_PARENT,dp(48));
    }
    private void menu() {
        endInput();
        MainActivity.Tab t = a.current;
        LinearLayout list = box(true);
        list.setPadding(dp(4),dp(8),dp(4),dp(8));
        ScrollView outer = new ScrollView(a);
        outer.addView(list);
        PopupWindow window = new PopupWindow(outer,dp(276),WRAP_CONTENT,true);
        window.setBackgroundDrawable(pill(surface,20));
        window.setElevation(dp(12));
        window.setOutsideTouchable(true);
        entry(window,list,PLUS,"Nova aba",() -> a.newTab(""));
        entry(window,list,LOCK,"Nova aba anônima",() -> a.newTab("",true));
        if (MainActivity.site(t.url)) {
            if (!t.incognito) entry(window,list,STAR,a.bookmarks.contains(t.url) ? "Remover dos favoritos" : "Adicionar aos favoritos",
                    () -> a.bookmarks.toggle(t.url,t.caption()));
            entry(window,list,SLIDERS,"Permissões do site",a.privacy::permissions);
            entry(window,list,SHARE,"Compartilhar",() -> a.startActivity(Intent.createChooser(
                    new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,t.url),null)));
        }
        entry(window,list,STAR,"Favoritos e sincronização",a.bookmarks::show);
        entry(window,list,ADDON,"Extensões",a::extensions);
        if (t.session != null) entry(window,list,SEARCH,"Localizar na página",this::find);
        entry(window,list,DESKTOP,"Modo desktop  " + (t.desktop ? "✓" : ""),a::toggleDesktop);
        entry(window,list,MOON,"Tema",this::theme);
        entry(window,list,LOCK,"DNS seguro",a.privacy::dns);
        if (BuildConfig.DEBUG) entry(window,list,CODE,"DevTools" + (a.prefs.getBoolean("debug",false) ? "  ✓" : ""),this::debug);
        window.showAsDropDown(header,-dp(6),-dp(12),Gravity.END);
    }
}
