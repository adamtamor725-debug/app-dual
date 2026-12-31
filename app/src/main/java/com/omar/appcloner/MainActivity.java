package com.omar.appcloner;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Process;
import android.os.SystemClock;
import android.os.UserHandle;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.Switch;
import android.widget.TextView;

import com.omar.appcloner.profile.ProfileSetup;
import com.omar.appcloner.profile.WorkProfile;

import java.io.File;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public class MainActivity extends Activity {
    private static final int MAX_COPIES = 20, REQ_PROFILE = 1, REQ_IMAGE = 2;
    private static final long RETURN_GRACE_MS = 180_000;
    private static final int[] COLORS = {0xFFD3212C, 0xFFE8590C, 0xFFF2B705, 0xFF2B8A3E, 0xFF0B7A66, 0xFF1098AD,
            0xFF1C6DD0, 0xFF3B3BB3, 0xFF7B2CBF, 0xFFD6336C, 0xFF7A4B2A, 0xFF343A40};
    private static final String[] COLOR_NAMES = {"أحمر", "برتقالي", "أصفر", "أخضر", "أخضر مزرق", "سماوي",
            "أزرق", "نيلي", "بنفسجي", "وردي", "بني", "رمادي داكن"};

    /** Lock state lives as long as the process, so a theme change does not ask again. */
    private static boolean unlocked, working;
    private boolean expectReturn, visible;
    private long leftAt;
    private Consumer<Bitmap> onPicture;

    private static final class Row {
        String title, sub, pkg;
        Drawable icon;
        ApplicationInfo app;      // source app, or the installed copy
        UserHandle user;          // set for work-profile copies
        boolean copy;
    }

    /** One worker: copies are built and installed strictly one after another. */
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private final ExecutorService loader = Executors.newSingleThreadExecutor();

    private final List<Row> apps = new ArrayList<>(), copies = new ArrayList<>(), shown = new ArrayList<>();
    private boolean copiesTab, loaded;
    private TextView tabApps, tabCopies, empty;
    private EditText search;
    private final Adapter adapter = new Adapter();
    private AlertDialog progress;
    private TextView progressText;

    /** The interface is Arabic even when the phone's language is not, so dialogs must be right-to-left too. */
    @Override protected void attachBaseContext(Context base) {
        Configuration conf = new Configuration();
        conf.setLocale(new Locale("ar"));
        int theme = prefs(base).getInt("theme", 0);
        if (theme != 0) conf.uiMode = theme == 1 ? Configuration.UI_MODE_NIGHT_NO : Configuration.UI_MODE_NIGHT_YES;
        super.attachBaseContext(base.createConfigurationContext(conf));
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (WorkProfile.isInside(this)) {
            ProfileSetup.run(this); // re-applies settings after an app update
            showProfileNotice();
            return;
        }
        hideFromRecents(prefs(this).getBoolean("lock", false));
        // Only on a real opening, not when the screen is rebuilt for a new theme or lock.
        if (state == null && prefs(this).getBoolean("intro", true) && ValueAnimator.areAnimatorsEnabled()) showIntro();
        else enter();
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("settings", 0); }

    @Override protected void onStart() {
        super.onStart();
        visible = true;
        boolean late = expectReturn && SystemClock.elapsedRealtime() - leftAt > RETURN_GRACE_MS;
        if (search != null && prefs(this).getBoolean("lock", false) && (!unlocked || late)) {
            unlocked = false;
            recreate(); // also closes any open dialog
        }
    }

    @Override protected void onResume() {
        super.onResume();
        expectReturn = false;
        if (search != null) reload();
    }

    @Override protected void onStop() {
        super.onStop();
        visible = false;
        leftAt = SystemClock.elapsedRealtime();
        if (!isChangingConfigurations() && !expectReturn && !working && !AppLock.asking) unlocked = false;
    }

    // ---- opening, lock, settings ----

    private void showIntro() {
        List<Bitmap[]> icons = new ArrayList<>();
        PackageManager pm = getPackageManager();
        Set<String> sites = new HashSet<>();
        for (String pkg : WebSites.packages()) {
            if (icons.size() == 3) break;
            try {
                Drawable d = pm.getApplicationIcon(pkg);
                if (sites.add(WebSites.forPackage(pkg).url)) icons.add(introIcons(IconMaker.render(d, "", new IconMaker.Look(), 0)));
            } catch (PackageManager.NameNotFoundException ignored) { /* not installed */ }
        }
        for (int i = 0; icons.size() < 3; i++) icons.add(introIcons(IntroView.sample(i)));

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(getColor(R.color.bg));
        applyInsets(root);
        IntroView film = new IntroView(this, icons, () -> { if (!isDestroyed()) enter(); });
        root.addView(film, new FrameLayout.LayoutParams(-1, -1));
        TextView skip = text("تخطي", 15, R.color.sub);
        skip.setGravity(Gravity.CENTER);
        skip.setOnClickListener(v -> film.finish());
        root.addView(skip, new FrameLayout.LayoutParams(dp(88), dp(48), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
        setContentView(root);
    }

    private Bitmap[] introIcons(Bitmap full) {
        Bitmap[] out = new Bitmap[4];
        IconMaker.Look same = new IconMaker.Look();
        same.image = full;
        for (int n = 0; n < 4; n++) out[n] = IconMaker.masked(IconMaker.render(null, "", same, n), dp(64));
        return out;
    }

    /** Lock screen when the lock is on, otherwise the app itself. */
    private void enter() {
        // Without a phone screen lock nothing can be checked; whoever removed it knew the PIN.
        if (prefs(this).getBoolean("lock", false) && !unlocked && AppLock.available(this)) {
            showLock();
            return;
        }
        unlocked = true; // otherwise onStart would rebuild the screen again and again
        buildUi();
        reload();
    }

    private void showLock() {
        LinearLayout box = column(32);
        box.setGravity(Gravity.CENTER);
        box.setBackgroundColor(getColor(R.color.bg));
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.mipmap.ic_launcher);
        box.addView(logo, new LinearLayout.LayoutParams(dp(88), dp(88)));
        TextView t = text("التطبيق مقفل", 22, R.color.text);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(20), 0, dp(20));
        box.addView(t, new LinearLayout.LayoutParams(-2, -2));
        TextView b = pill("فتح القفل", true);
        b.setMinHeight(dp(48));
        Runnable ask = () -> AppLock.ask(this, "افتح القفل ببصمتك أو وجهك", () -> {
            unlocked = true;
            enter();
        });
        b.setOnClickListener(v -> ask.run());
        b.setPadding(dp(32), 0, dp(32), 0);
        b.setDefaultFocusHighlightEnabled(false);
        box.addView(b, new LinearLayout.LayoutParams(-2, -2));
        setContentView(box);
        ask.run();
    }

    private void setLock(boolean on, Switch s) {
        if (!AppLock.available(this)) {
            s.setChecked(false);
            new AlertDialog.Builder(this).setTitle("قفل التطبيق")
                    .setMessage("أضف أولًا قفل شاشة لهاتفك مع البصمة أو الوجه من إعدادات الأمان، ثم فعّل القفل هنا.")
                    .setPositiveButton("فتح الإعدادات", (d, w) -> startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS)))
                    .setNegativeButton("إلغاء", null).show();
            return;
        }
        s.setChecked(!on); // changes only after the check succeeds
        AppLock.ask(this, on ? "تفعيل قفل التطبيق" : "إلغاء قفل التطبيق", () -> {
            unlocked = true;
            prefs(this).edit().putBoolean("lock", on).apply();
            hideFromRecents(on);
            s.setChecked(on);
        });
    }

    private void hideFromRecents(boolean hide) {
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(!hide);
        else if (hide) getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }

    private void showSettings() {
        LinearLayout box = column(20);
        TextView head = text("المظهر", 14, R.color.sub);
        head.setPadding(0, dp(8), 0, 0);
        box.addView(head);
        RadioGroup g = new RadioGroup(this);
        String[] names = {"حسب إعداد الهاتف", "نهاري", "ليلي"};
        int now = prefs(this).getInt("theme", 0);
        for (int i = 0; i < names.length; i++) {
            RadioButton b = new RadioButton(this);
            b.setId(i + 1);
            b.setText(names[i]);
            b.setTextSize(16);
            b.setMinHeight(dp(48));
            g.addView(b, new RadioGroup.LayoutParams(-1, -2));
        }
        g.check(now + 1);
        box.addView(g);
        Switch lock = toggle("قفل التطبيق بالبصمة أو الوجه", prefs(this).getBoolean("lock", false));
        lock.setOnClickListener(v -> setLock(lock.isChecked(), lock));
        box.addView(lock);
        Switch intro = toggle("فيديو البداية عند فتح التطبيق", prefs(this).getBoolean("intro", true));
        intro.setOnClickListener(v -> prefs(this).edit().putBoolean("intro", intro.isChecked()).apply());
        box.addView(intro);
        AlertDialog d = new AlertDialog.Builder(this).setTitle("الإعدادات").setView(scroll(box))
                .setPositiveButton("تم", null).show();
        g.setOnCheckedChangeListener((x, id) -> {
            prefs(this).edit().putInt("theme", id - 1).apply();
            d.dismiss();
            recreate();
        });
    }

    private Switch toggle(String label, boolean on) {
        Switch s = new Switch(this);
        s.setText(label);
        s.setTextSize(16);
        s.setTextColor(getColor(R.color.text));
        s.setMinHeight(dp(56));
        s.setChecked(on);
        return s;
    }

    // ---- look of a copy ----

    private void pickPicture(Consumer<Bitmap> then) {
        onPicture = then;
        expectReturn = true;
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("image/*"), REQ_IMAGE);
    }

    /** Name, picture and colour choices with a live preview; the choices go into look. */
    private View lookEditor(Drawable icon, String title, IconMaker.Look look, int n) {
        LinearLayout box = column(0);
        TextView head = text("الاسم والأيقونة", 16, R.color.text);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        head.setPadding(0, dp(12), 0, dp(4));
        box.addView(head);

        EditText name = field("اسم النسخة: " + title + " (" + n + ")", InputType.TYPE_CLASS_TEXT);
        name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(60)});
        if (look.name != null) name.setText(look.name);
        name.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable e) {
                String s = e.toString().trim();
                look.name = s.isEmpty() ? null : s;
            }
        });
        box.addView(name, new LinearLayout.LayoutParams(-1, dp(52)));

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(8), 0, dp(8));
        ImageView preview = new ImageView(this);
        preview.setContentDescription("معاينة الأيقونة");
        row.addView(preview, new LinearLayout.LayoutParams(dp(72), dp(72)));
        Runnable draw = () -> preview.setImageBitmap(IconMaker.masked(IconMaker.render(icon, title, look, n), dp(72)));
        LinearLayout buttons = column(0);
        buttons.setPadding(dp(16), 0, dp(16), 0);
        TextView pick = pill("اختيار صورة", true), reset = pill("الأيقونة الأصلية", false);
        reset.setTextSize(14);
        pick.setMinHeight(dp(44));
        reset.setMinHeight(dp(44));
        buttons.addView(pick, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams under = new LinearLayout.LayoutParams(-1, -2);
        under.topMargin = dp(8);
        buttons.addView(reset, under);
        row.addView(buttons, new LinearLayout.LayoutParams(0, -2, 1));
        box.addView(row);

        box.addView(text("لون الأيقونة", 14, R.color.sub));
        LinearLayout colors = new LinearLayout(this);
        List<View> dots = new ArrayList<>();
        Runnable mark = () -> {
            for (int i = 0; i < dots.size(); i++) {
                boolean on = look.color == (i == 0 ? 0 : COLORS[i - 1]);
                dots.get(i).setSelected(on);
                dots.get(i).setBackground(dot(i == 0 ? getColor(R.color.bg) : COLORS[i - 1], on));
            }
            draw.run();
        };
        for (int i = 0; i <= COLORS.length; i++) {
            TextView d = text(i == 0 ? "✕" : "", 16, R.color.sub);
            d.setGravity(Gravity.CENTER);
            d.setContentDescription(i == 0 ? "اللون الأصلي" : COLOR_NAMES[i - 1]);
            int color = i == 0 ? 0 : COLORS[i - 1];
            d.setOnClickListener(v -> { look.color = color; mark.run(); });
            dots.add(d);
            colors.addView(d, new LinearLayout.LayoutParams(dp(48), dp(48)));
        }
        // A new picture starts in its own colours.
        pick.setOnClickListener(v -> pickPicture(b -> { look.image = b; look.color = 0; mark.run(); }));
        reset.setOnClickListener(v -> { look.image = null; look.color = 0; mark.run(); });
        HorizontalScrollView strip = new HorizontalScrollView(this);
        strip.addView(colors);
        box.addView(strip);

        TextView place = text("مكان الرقم", 14, R.color.sub);
        place.setPadding(0, dp(8), 0, dp(6));
        box.addView(place);
        LinearLayout corners = new LinearLayout(this);
        String[] names = {"أسفل اليمين", "أسفل اليسار", "أعلى اليمين", "أعلى اليسار"};
        TextView[] places = new TextView[names.length];
        Runnable markPlace = () -> {
            for (int i = 0; i < places.length; i++) {
                boolean on = look.corner == i;
                places[i].setSelected(on);
                places[i].setBackground(round(on ? R.color.accent : R.color.bg, 12));
                places[i].setTextColor(getColor(on ? R.color.on_accent : R.color.text));
            }
            draw.run();
        };
        for (int i = 0; i < names.length; i++) {
            int corner = i;
            places[i] = text(names[i], 13, R.color.text);
            places[i].setGravity(Gravity.CENTER);
            places[i].setOnClickListener(v -> { look.corner = corner; markPlace.run(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(52), 1);
            if (i > 0) lp.setMarginStart(dp(6));
            corners.addView(places[i], lp);
        }
        box.addView(corners);
        markPlace.run();
        mark.run();
        return box;
    }

    private Drawable dot(int color, boolean on) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        g.setStroke(dp(on ? 3 : 1), getColor(on ? R.color.text : R.color.sub));
        return new InsetDrawable(g, dp(on ? 4 : 7));
    }

    private void editCopy(Row r) {
        IconMaker.Look look = IconMaker.Look.load(this, r.pkg);
        if (look.name == null) look.name = r.title;
        LinearLayout box = column(20);
        box.addView(lookEditor(sourceIcon(r), sourceTitle(r), look, ApkCloner.numberOf(r.pkg)));
        TextView note = text("ستُثبَّت النسخة من جديد بالشكل الجديد، وتبقى بياناتها كما هي.", 13, R.color.sub);
        note.setPadding(0, dp(12), 0, 0);
        box.addView(note);
        new AlertDialog.Builder(this).setTitle("تعديل " + r.title).setView(scroll(box))
                .setPositiveButton("حفظ", (d, w) -> updateCopy(r, look))
                .setNegativeButton("إلغاء", null).show();
    }

    private static String sourcePackage(Row r) {
        String base = ApkCloner.originalOf(r.pkg);
        return WebSites.isWebCopy(base) ? base.substring(WebSites.SHELL_PKG.length() + 1) : base;
    }

    /** Icon of the app a copy was made from, or null when it is not installed. */
    private Drawable sourceIcon(Row r) {
        try {
            return getPackageManager().getApplicationIcon(sourcePackage(r));
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    private String sourceTitle(Row r) {
        PackageManager pm = getPackageManager();
        try {
            return pm.getApplicationInfo(sourcePackage(r), 0).loadLabel(pm).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return r.title.replaceFirst(" \\(\\d+\\)$", "");
        }
    }

    @Override protected void onDestroy() {
        if (progress != null) progress.dismiss();
        loader.shutdown();
        super.onDestroy();
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        if (code == REQ_PROFILE && result == RESULT_OK) {
            alert("ملف العمل", "تم إنشاء ملف العمل. اختر الآن أي تطبيق ثم «نسخة أصلية في ملف العمل».");
        }
        if (code == REQ_IMAGE && result == RESULT_OK && data != null && data.getData() != null && onPicture != null) {
            try {
                onPicture.accept(IconMaker.fromPicture(this, data.getData()));
            } catch (java.io.IOException | RuntimeException e) {
                alert("اختيار صورة", "تعذر فتح هذه الصورة. جرّب صورة أخرى.");
            }
        }
    }

    // ---- data ----

    private void reload() {
        loader.execute(() -> {
            List<Row> a = new ArrayList<>(), c = new ArrayList<>();
            load(a, c);
            runOnUiThread(() -> {
                apps.clear();
                apps.addAll(a);
                copies.clear();
                copies.addAll(c);
                loaded = true;
                refresh();
            });
        });
    }

    private void load(List<Row> outApps, List<Row> outCopies) {
        PackageManager pm = getPackageManager();
        Set<String> seen = new HashSet<>();
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo ri : pm.queryIntentActivities(launcher, 0)) {
            ApplicationInfo ai = ri.activityInfo.applicationInfo;
            if (ai.packageName.equals(getPackageName()) || !seen.add(ai.packageName)) continue;
            Row r = new Row();
            r.app = ai;
            r.pkg = ai.packageName;
            r.title = ai.loadLabel(pm).toString();
            r.icon = ai.loadIcon(pm);
            r.copy = ApkCloner.originalOf(r.pkg) != null;
            if (!r.copy) {
                r.sub = r.pkg;
                outApps.add(r);
            } else {
                r.sub = WebSites.isWebCopy(r.pkg) ? "نسخة ويب" : "نسخة مستقلة";
                outCopies.add(r);
            }
        }
        for (LauncherActivityInfo i : WorkProfile.apps(this)) {
            if (!seen.add("work:" + i.getComponentName().getPackageName())) continue;
            Row r = new Row();
            r.copy = true;
            r.user = i.getUser();
            r.pkg = i.getComponentName().getPackageName();
            r.app = i.getApplicationInfo();
            r.title = i.getLabel().toString();
            r.icon = i.getBadgedIcon(0);
            r.sub = "نسخة أصلية في ملف العمل";
            outCopies.add(r);
        }
        Collator col = Collator.getInstance();
        outCopies.sort((x, y) -> col.compare(x.title, y.title));
        // Messaging/social apps first, then alphabetical.
        outApps.sort((x, y) -> {
            boolean wx = WebSites.forPackage(x.pkg) != null, wy = WebSites.forPackage(y.pkg) != null;
            return wx != wy ? (wx ? -1 : 1) : col.compare(x.title, y.title);
        });
    }

    private void refresh() {
        String q = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        shown.clear();
        for (Row r : copiesTab ? copies : apps) {
            if (q.isEmpty() || r.title.toLowerCase(Locale.ROOT).contains(q) || r.pkg.contains(q)) shown.add(r);
        }
        styleTab(tabApps, !copiesTab, "التطبيقات (" + apps.size() + ")");
        styleTab(tabCopies, copiesTab, "النسخ (" + copies.size() + ")");
        empty.setText(!loaded ? "جارٍ التحميل…" : !q.isEmpty() ? "لا توجد نتائج"
                : "لا توجد نسخ بعد.\nاختر تطبيقًا واضغط «استنساخ»، وستظهر النسخة بين تطبيقات هاتفك.");
        empty.setVisibility(shown.isEmpty() ? View.VISIBLE : View.GONE);
        adapter.notifyDataSetChanged();
    }

    // ---- cloning ----

    private void askClone(Row r) {
        WebSites.Site site = WebSites.forPackage(r.pkg);
        boolean whatsapp = WebSites.isWhatsApp(r.pkg);
        LinearLayout box = column(20);

        RadioGroup group = new RadioGroup(this);
        RadioButton web = site == null ? null : radio(group, "نسخة ويب",
                whatsapp ? "أي عدد من النسخ. تربطها برقم مسجل في واتساب الأصلي، كجهاز مرتبط. لا تصل إشعارات والنسخة مغلقة."
                        : "أي عدد من النسخ، كل نسخة بحساب منفصل عبر الموقع الرسمي. لا تصل إشعارات والنسخة مغلقة.");
        RadioButton work = radio(group, "نسخة أصلية في ملف العمل",
                "نسخة واحدة من التطبيق الأصلي نفسه بإشعارات كاملة. الأكثر أمانًا للحساب.");
        RadioButton own = whatsapp ? null : radio(group, "نسخة مستقلة",
                "أي عدد من النسخ من التطبيق نفسه. قد لا تعمل مع البنوك والتطبيقات التي تتحقق من توقيعها"
                        + (site != null ? "، وغالبًا يرفض هذا التطبيق تسجيل الدخول منها." : "."));
        box.addView(group);

        if (whatsapp) {
            TextView tip = text("واتساب يرفض التسجيل من نسخة معدّلة وقد يحظر الرقم، لذلك لا تتوفر هنا «نسخة مستقلة». "
                    + "لأرقام إضافية بتطبيق أصلي: أضف حسابًا ثانيًا من إعدادات واتساب، ثم استخدم نسخة ملف العمل، وواتساب للأعمال.", 13, R.color.sub);
            tip.setPadding(0, dp(12), 0, 0);
            box.addView(tip);
        }

        int[] count = {1};
        LinearLayout stepper = new LinearLayout(this);
        stepper.setGravity(Gravity.CENTER_VERTICAL);
        stepper.setPadding(0, dp(16), 0, 0);
        TextView num = text("1", 20, R.color.text);
        num.setGravity(Gravity.CENTER);
        TextView minus = pill("−", false), plus = pill("+", false);
        minus.setContentDescription("تقليل العدد");
        plus.setContentDescription("زيادة العدد");
        minus.setOnClickListener(v -> num.setText(String.valueOf(count[0] = Math.max(1, count[0] - 1))));
        plus.setOnClickListener(v -> num.setText(String.valueOf(count[0] = Math.min(MAX_COPIES, count[0] + 1))));
        stepper.addView(text("عدد النسخ", 16, R.color.text), new LinearLayout.LayoutParams(0, -2, 1));
        stepper.addView(minus);
        stepper.addView(num, new LinearLayout.LayoutParams(dp(48), -2));
        stepper.addView(plus);
        box.addView(stepper);
        IconMaker.Look look = new IconMaker.Look();
        View editor = lookEditor(r.icon, r.title, look, 1);
        box.addView(editor);

        group.setOnCheckedChangeListener((g, id) -> {
            int v = id == work.getId() ? View.GONE : View.VISIBLE; // a work-profile copy is the untouched original
            stepper.setVisibility(v);
            editor.setVisibility(v);
        });
        group.check((web != null ? web : own != null ? own : work).getId());

        new AlertDialog.Builder(this).setTitle("استنساخ " + r.title).setIcon(r.icon).setView(scroll(box))
                .setPositiveButton("استنساخ", (d, w) -> {
                    int id = group.getCheckedRadioButtonId();
                    if (id == work.getId()) cloneToProfile(r);
                    else if (web != null && id == web.getId()) {
                        cloneWeb(WebSites.basePackage(r.pkg), r.title, r.icon, site, count[0], look);
                    } else cloneOwn(r, count[0], look);
                })
                .setNegativeButton("إلغاء", null).show();
    }

    private boolean canInstall() {
        if (getPackageManager().canRequestPackageInstalls()) return true;
        new AlertDialog.Builder(this).setTitle("إذن التثبيت")
                .setMessage("لكي تظهر النسخ بين تطبيقات هاتفك، اسمح لهذا التطبيق بتثبيت التطبيقات، ثم ارجع وأعد المحاولة.")
                .setPositiveButton("فتح الإعدادات", (d, w) -> {
                    expectReturn = true;
                    startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:" + getPackageName())));
                })
                .setNegativeButton("إلغاء", null).show();
        return false;
    }

    private interface Builder { List<File> build(int n, File dir) throws Exception; }

    /** A chosen name gets the number too when several copies are made at once. */
    private static String label(String title, IconMaker.Look look, int n, int count) {
        if (look.name != null && count == 1) return look.name;
        return (look.name != null ? look.name : title) + " (" + n + ")";
    }

    private void cloneOwn(Row r, int count, IconMaker.Look look) {
        runJob(r.title, r.pkg, count, 0, look, (n, dir) -> ApkCloner.build(this, r.app, n, label(r.title, look, n, count),
                IconMaker.png(IconMaker.render(r.icon, r.title, look, n)), dir, this::step));
    }

    private void cloneWeb(String basePkg, String title, Drawable icon, WebSites.Site site, int count, IconMaker.Look look) {
        runJob(title, basePkg, count, 0, look, (n, dir) -> {
            step("تجهيز النسخة");
            return Collections.singletonList(ApkCloner.buildWeb(this, basePkg, n, label(title, look, n, count),
                    IconMaker.png(IconMaker.render(icon, title, look, n)), site, dir));
        });
    }

    /** Rebuilds a copy with the given look, from the current version of the original; the copy keeps its data. */
    private void updateCopy(Row r, IconMaker.Look look) {
        String base = ApkCloner.originalOf(r.pkg), title = sourceTitle(r);
        int number = ApkCloner.numberOf(r.pkg);
        Drawable icon = sourceIcon(r);
        if (WebSites.isWebCopy(r.pkg)) {
            runJob(r.title, base, 1, number, look, (n, dir) -> Collections.singletonList(ApkCloner.buildWeb(this, base, n,
                    label(title, look, n, 1), IconMaker.png(IconMaker.render(icon, title, look, n)), ApkCloner.siteOf(r.app), dir)));
            return;
        }
        try {
            ApplicationInfo src = getPackageManager().getApplicationInfo(base, 0);
            runJob(r.title, base, 1, number, look, (n, dir) -> ApkCloner.build(this, src, n, label(title, look, n, 1),
                    IconMaker.png(IconMaker.render(icon, title, look, n)), dir, this::step));
        } catch (PackageManager.NameNotFoundException e) {
            alert(r.title, "التطبيق الأصلي غير مثبت، لذلك لا يمكن تعديل النسخة أو تحديثها.");
        }
    }
    /** @param fixed copy number to rebuild, or 0 to take the next free numbers */
    private void runJob(String title, String basePkg, int count, int fixed, IconMaker.Look look, Builder builder) {
        if (!canInstall()) return;
        working = true;
        showProgress(title);
        WORKER.execute(() -> {
            String error = null;
            int done = 0;
            File dir = new File(getCacheDir(), "build");
            for (; done < count && error == null; done++) {
                try {
                    deleteAll(dir);
                    if (!dir.mkdirs()) throw new java.io.IOException("تعذر إنشاء مجلد مؤقت");
                    int n = fixed > 0 ? fixed : ApkCloner.nextFree(getPackageManager(), basePkg);
                    prefix = count > 1 ? "نسخة " + (done + 1) + " من " + count + "\n" : "";
                    List<File> apks = builder.build(n, dir);
                    step("وافق على التثبيت عند ظهور النافذة.\nإن ظهر تنبيه Play Protect فسببه أن توقيع النسخة جديد: اختر Install without scanning، أو More details ثم Install anyway.");
                    String pkg = basePkg + ApkCloner.suffix(n);
                    error = Installer.install(getApplicationContext(), pkg, apks);
                    if (error == null) {
                        IconMaker.Look saved = new IconMaker.Look();
                        saved.image = look.image;
                        saved.color = look.color;
                        saved.corner = look.corner;
                        saved.name = look.name == null ? null : label(title, look, n, count);
                        saved.save(this, pkg);
                    }
                } catch (Exception | OutOfMemoryError e) {
                    android.util.Log.e("AppCloner", "clone failed", e);
                    error = e.getMessage() == null ? e.toString() : e.getMessage();
                }
                if (error != null) break;
            }
            deleteAll(dir);
            String err = error;
            int ok = done;
            runOnUiThread(() -> {
                working = false;
                if (!visible) unlocked = false;
                if (isDestroyed()) return;
                hideProgress();
                if (ok > 0) copiesTab = true;
                reload();
                if (err != null) alert(title, (ok > 0 ? "تم تثبيت " + ok + " من " + count + ".\n" : "") + err);
                else alert(title, fixed > 0 ? "تم تحديث النسخة." : "تم التثبيت (العدد: " + ok + "). ستجد النسخ بين تطبيقات هاتفك.");
            });
        });
    }

    private void cloneToProfile(Row r) {
        if (WorkProfile.find(this) != null) {
            expectReturn = true;
            WorkProfile.install(this, r.pkg, ApkCloner.apkPaths(r.app));
        } else if (WorkProfile.canCreate(this)) {
            new AlertDialog.Builder(this).setTitle("إنشاء ملف العمل")
                    .setMessage("سينشئ أندرويد مساحة معزولة على هاتفك لمرة واحدة. بعد انتهائها اختر التطبيق مرة أخرى.")
                    .setPositiveButton("متابعة", (d, w) -> {
                        expectReturn = true;
                        WorkProfile.create(this, REQ_PROFILE);
                    })
                    .setNegativeButton("إلغاء", null).show();
        } else {
            alert("ملف العمل", "لا يمكن إنشاء ملف عمل على هذا الجهاز. قد يوجد ملف عمل آخر، أو أن الشركة المصنعة لا تدعمه.");
        }
    }

    private void askSite() {
        LinearLayout box = column(20);
        EditText url = field("https://example.com", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        EditText name = field("اسم النسخة", InputType.TYPE_CLASS_TEXT);
        box.addView(url);
        box.addView(name);
        new AlertDialog.Builder(this).setTitle("نسخة من موقع").setView(box)
                .setPositiveButton("إضافة", (d, w) -> {
                    String s = url.getText().toString().trim();
                    if (!s.contains("://")) s = "https://" + s;
                    Uri u = Uri.parse(s);
                    if (u.getHost() == null || !u.getHost().contains(".") || !"https".equals(u.getScheme())) {
                        alert("نسخة من موقع", "اكتب عنوانًا صحيحًا يبدأ بـ https");
                        return;
                    }
                    String n = name.getText().toString().trim();
                    cloneWeb(WebSites.basePackage(u), n.isEmpty() ? u.getHost() : n, null, new WebSites.Site(s, false), 1, new IconMaker.Look());
                })
                .setNegativeButton("إلغاء", null).show();
    }

    private static void deleteAll(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteAll(k);
        f.delete();
    }

    // ---- managing copies ----

    private void open(Row r) {
        if (r.user != null) {
            LauncherApps la = getSystemService(LauncherApps.class);
            List<LauncherActivityInfo> l = la.getActivityList(r.pkg, r.user);
            if (!l.isEmpty()) la.startMainActivity(l.get(0).getComponentName(), r.user, null, null);
            return;
        }
        Intent i = getPackageManager().getLaunchIntentForPackage(r.pkg);
        if (i != null) startActivity(i);
    }

    private void copyMenu(View anchor, Row r) {
        PopupMenu m = new PopupMenu(this, anchor);
        m.getMenu().add("فتح").setOnMenuItemClickListener(x -> { open(r); return true; });
        if (r.user == null) {
            m.getMenu().add("تغيير الاسم والأيقونة").setOnMenuItemClickListener(x -> { editCopy(r); return true; });
        }
        if (r.user == null && !WebSites.isWebCopy(r.pkg)) {
            m.getMenu().add("تحديث من الأصل").setOnMenuItemClickListener(x -> {
                updateCopy(r, IconMaker.Look.load(this, r.pkg));
                return true;
            });
        }
        m.getMenu().add("معلومات التطبيق").setOnMenuItemClickListener(x -> { details(r); return true; });
        if (r.user == null) {
            m.getMenu().add("حذف النسخة").setOnMenuItemClickListener(x -> {
                expectReturn = true;
                startActivity(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + r.pkg)));
                return true;
            });
        }
        m.show();
    }

    private void details(Row r) {
        UserHandle u = r.user != null ? r.user : Process.myUserHandle();
        LauncherApps la = getSystemService(LauncherApps.class);
        List<LauncherActivityInfo> l = la.getActivityList(r.pkg, u);
        if (!l.isEmpty()) la.startAppDetailsActivity(l.get(0).getComponentName(), u, null, null);
    }

    // ---- progress ----

    private volatile String prefix = "";

    private void step(String s) {
        String t = prefix + s;
        runOnUiThread(() -> { if (progressText != null) progressText.setText(t); });
    }

    private void showProgress(String title) {
        LinearLayout box = new LinearLayout(this);
        box.setPadding(dp(24), dp(16), dp(24), dp(16));
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.addView(new ProgressBar(this));
        progressText = text("جارٍ التجهيز", 16, R.color.text);
        progressText.setPadding(dp(16), 0, dp(16), 0);
        box.addView(progressText);
        progress = new AlertDialog.Builder(this).setTitle(title).setView(box).setCancelable(false).show();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private void hideProgress() {
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (progress != null) progress.dismiss();
        progress = null;
        progressText = null;
    }

    private void alert(String title, String msg) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(msg).setPositiveButton("حسنًا", null).show();
    }

    // ---- views ----

    private void buildUi() {
        LinearLayout root = column(0);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        root.setBackgroundColor(getColor(R.color.bg));
        applyInsets(root);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(20), dp(16), dp(12), dp(12));
        TextView title = text(getString(R.string.app_name), 24, R.color.text);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        ImageView gear = new ImageView(this);
        gear.setImageResource(R.drawable.ic_settings);
        gear.setScaleType(ImageView.ScaleType.CENTER);
        gear.setContentDescription("الإعدادات");
        gear.setOnClickListener(v -> showSettings());
        head.addView(gear, new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView more = text("⋮", 26, R.color.text);
        more.setGravity(Gravity.CENTER);
        more.setContentDescription("خيارات");
        more.setOnClickListener(v -> {
            PopupMenu m = new PopupMenu(this, v);
            m.getMenu().add("نسخة من موقع").setOnMenuItemClickListener(x -> { askSite(); return true; });
            if (WorkProfile.find(this) != null) {
                m.getMenu().add("حذف ملف العمل").setOnMenuItemClickListener(x -> { WorkProfile.remove(this); return true; });
            }
            m.show();
        });
        head.addView(more, new LinearLayout.LayoutParams(dp(48), dp(48)));
        root.addView(head);

        LinearLayout tabs = new LinearLayout(this);
        tabs.setPadding(dp(16), 0, dp(16), dp(12));
        tabApps = tab(false);
        tabCopies = tab(true);
        LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(0, dp(48), 1);
        gap.setMarginStart(dp(8));
        tabs.addView(tabApps, new LinearLayout.LayoutParams(0, dp(48), 1));
        tabs.addView(tabCopies, gap);
        root.addView(tabs);

        search = field("بحث", InputType.TYPE_CLASS_TEXT);
        search.setBackground(round(R.color.card, 12));
        search.setPadding(dp(16), 0, dp(16), 0);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable e) { refresh(); }
        });
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, dp(48));
        sp.setMargins(dp(16), 0, dp(16), dp(8));
        root.addView(search, sp);

        empty = text("", 16, R.color.sub);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(32), dp(64), dp(32), 0);
        root.addView(empty);

        ListView list = new ListView(this);
        list.setDivider(null);
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, i, id) -> {
            Row r = shown.get(i);
            if (r.copy) open(r); else askClone(r);
        });
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        root.setFocusableInTouchMode(true);
        root.requestFocus(); // keep the keyboard closed at start
        refresh();
    }

    private void showProfileNotice() {
        LinearLayout box = column(32);
        box.setGravity(Gravity.CENTER);
        box.setBackgroundColor(getColor(R.color.bg));
        TextView t = text("هذه نسخة ملف العمل، وتعمل في الخلفية فقط.\nافتح «App Dual» من تطبيقاتك الشخصية.", 17, R.color.text);
        t.setGravity(Gravity.CENTER);
        box.addView(t);
        setContentView(box);
    }

    private final class Adapter extends BaseAdapter {
        @Override public int getCount() { return shown.size(); }
        @Override public Object getItem(int i) { return shown.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View v, ViewGroup parent) {
            if (v == null) v = newRow();
            Row r = shown.get(i);
            LinearLayout card = (LinearLayout) ((ViewGroup) v).getChildAt(0);
            ((ImageView) card.getChildAt(0)).setImageDrawable(r.icon);
            LinearLayout names = (LinearLayout) card.getChildAt(1);
            ((TextView) names.getChildAt(0)).setText(r.title);
            ((TextView) names.getChildAt(1)).setText(r.sub);
            TextView b = (TextView) card.getChildAt(2);
            b.setText(r.copy ? "إدارة" : "استنساخ");
            b.setOnClickListener(x -> { if (r.copy) copyMenu(x, r); else askClone(r); });
            return v;
        }

        private View newRow() {
            LinearLayout outer = column(0);
            outer.setPadding(dp(16), dp(4), dp(16), dp(4));
            LinearLayout card = new LinearLayout(MainActivity.this);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setBackground(round(R.color.card, 14));
            card.setPadding(dp(12), dp(10), dp(12), dp(10));
            card.addView(new ImageView(MainActivity.this), new LinearLayout.LayoutParams(dp(44), dp(44)));
            LinearLayout names = column(0);
            names.setPadding(dp(12), 0, dp(8), 0);
            TextView t = text("", 16, R.color.text), s = text("", 13, R.color.sub);
            for (TextView x : new TextView[]{t, s}) {
                x.setSingleLine();
                x.setEllipsize(TextUtils.TruncateAt.END);
                x.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
                names.addView(x, new LinearLayout.LayoutParams(-1, -2));
            }
            card.addView(names, new LinearLayout.LayoutParams(0, -2, 1));
            TextView b = pill("", true);
            b.setFocusable(false); // otherwise the row itself stops being clickable
            card.addView(b);
            outer.addView(card);
            return outer;
        }
    }

    private TextView tab(boolean copiesSide) {
        TextView t = text("", 15, R.color.text);
        t.setGravity(Gravity.CENTER);
        t.setOnClickListener(v -> { copiesTab = copiesSide; refresh(); });
        return t;
    }

    private void styleTab(TextView t, boolean on, String label) {
        t.setText(label);
        t.setSelected(on);
        t.setBackground(round(on ? R.color.accent : R.color.card, 12));
        t.setTextColor(getColor(on ? R.color.on_accent : R.color.text));
    }

    private RadioButton radio(RadioGroup g, String title, String desc) {
        RadioButton b = new RadioButton(this);
        b.setId(View.generateViewId());
        b.setText(title);
        b.setTextSize(16);
        g.addView(b, new RadioGroup.LayoutParams(-1, -2));
        TextView d = text(desc, 13, R.color.sub);
        d.setPaddingRelative(dp(32), 0, 0, dp(8));
        d.setOnClickListener(v -> g.check(b.getId()));
        g.addView(d);
        return b;
    }

    private TextView pill(String s, boolean filled) {
        TextView t = text(s, filled ? 14 : 22, filled ? R.color.on_accent : R.color.text);
        t.setGravity(Gravity.CENTER);
        t.setMinWidth(dp(48));
        t.setMinHeight(dp(filled ? 40 : 48));
        t.setPadding(dp(14), 0, dp(14), 0);
        t.setBackground(round(filled ? R.color.accent : R.color.bg, 20));
        return t;
    }

    private EditText field(String hint, int type) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setInputType(type);
        e.setSingleLine();
        e.setTextSize(16);
        e.setTextColor(getColor(R.color.text));
        e.setHintTextColor(getColor(R.color.sub));
        return e;
    }

    private TextView text(String s, int size, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(getColor(color));
        return t;
    }

    private LinearLayout column(int pad) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(pad), dp(pad / 2), dp(pad), dp(pad / 2));
        l.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        return l;
    }

    private View scroll(View v) {
        android.widget.ScrollView s = new android.widget.ScrollView(this);
        s.addView(v);
        return s;
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(getColor(color));
        g.setCornerRadius(dp(radius));
        return g;
    }

    private static void applyInsets(View root) {
        root.setOnApplyWindowInsetsListener((v, in) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets b = in.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(b.left, b.top, b.right, b.bottom);
            } else {
                v.setPadding(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(),
                        in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom());
            }
            return in;
        });
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
