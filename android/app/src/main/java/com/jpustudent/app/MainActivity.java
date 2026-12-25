package com.jpustudent.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.content.pm.ActivityInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.media.ExifInterface;
import android.media.MediaPlayer;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.provider.MediaStore;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.MediaController;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * JPU Student — poori native app (WebView nahi).
 * Home / Course / Documents, calendar reminder, onboarding,
 * document photo pehchan, form-flow, Meri Details.
 * Backend wahi server hai; JPU website check backend me har 2 ghante
 * apne-aap hota hai (check ke time app me nahi dikhaye jate).
 */
public class MainActivity extends Activity {
    private static final int REQ_CAMERA = 201, REQ_GALLERY = 202, REQ_SLIP = 203,
            REQ_PAYSHOT = 204, REQ_RECEIPT = 205, REQ_SCANNER = 206;

    private Api api;
    private Store store;
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());

    private LinearLayout content;
    private ScrollView scroll;
    private TextView badge;
    private LinearLayout headerView;
    private LinearLayout navView;
    private TextView headerTitle;
    private TextView headerSub;
    private final List<Button> navBtns = new ArrayList<>();

    private JSONObject course;
    private final List<JSONObject> docs = new ArrayList<>();
    private JSONObject profile = new JSONObject();
    private JSONObject watch;
    private JSONObject flow;

    private String tab = "home";
    private String folder = null;
    private String subject = null;
    private String screen = "loading";
    private JSONObject currentDoc;
    private JSONObject currentLecture;
    private LectureVideoView videoView;
    private boolean landscape = false;

    private int obStep = 0;
    private JSONObject obData = new JSONObject();
    private boolean obEdit = false;

    private byte[] pendingBytes;
    private String pendingMime = "image/jpeg";
    private JSONObject pendingMeta = new JSONObject();
    private boolean pendingEdited = false;
    private Integer slipSemester = null;
    private byte[] payShotBytes; private String payShotMime = "image/jpeg";
    private byte[] receiptBytes; private String receiptMime = "image/jpeg";
    private Uri cameraUri;
    private File cameraFile;
    private boolean cameraHandled = true;
    private boolean driveRestoreOffer = false;
    private boolean pendingCropped = false;
    private boolean isAdmin = false;
    private boolean awaitingUpiReturn = false;
    // Crypto Learning Chapters
    private Integer cryptoWeek = null;
    private JSONArray cryptoData = null;
    private JSONObject cryptoChapter = null;
    private TextToSpeech tts = null;
    private boolean ttsReady = false;
    private boolean cryptoPlaying = false;
    private int cryptoPara = 0;
    private final List<TextView> cryptoParaViews = new ArrayList<>();
    private final List<String> cryptoParaTexts = new ArrayList<>();
    private Button cryptoPlayBtn = null;
    private boolean pendingReturnConfirm = false;

    private interface BgTask { void run() throws Exception; }

    private void async(BgTask task, Runnable done) { async(task, done, null); }

    /** Error par app band nahi hoga — OutOfMemoryError bhi pakda jata hai. */
    private void async(BgTask task, Runnable done, java.util.function.Consumer<Throwable> onError) {
        bg.execute(() -> {
            try { task.run(); }
            catch (Throwable e) {
                ui.post(() -> {
                    if (onError != null) onError.accept(e);
                    else toast(friendly(e));
                });
            }
            if (done != null) ui.post(done);
        });
    }

    private String friendly(Throwable e) {
        if (e instanceof Api.HttpError && ((Api.HttpError) e).code == 401)
            return "Login ki jaankari sahi nahi hai. Kripya dobara login karen.";
        if (e instanceof OutOfMemoryError)
            return "Photo bahut badi hai, phone ki memory kam pad gayi. Kripya chhoti photo chunen ya dobara photo khinchen.";
        // Sirf apne likhe hue Hindi message hi user ko dikhen — system ke
        // English technical error (jaise "cannot use a recycled source")
        // kabhi screen par nahi aane chahiye
        String m = e.getMessage();
        if (m != null && !m.isEmpty()) {
            String low = m.toLowerCase(Locale.US);
            if (low.contains("kripya") || low.contains("nahi") || low.contains("aap")
                    || m.matches(".*[\\u0900-\\u097F].*"))
                return m;
        }
        return "Kuch dikkat aa gayi hai. Kripya dobara prayas karen.";
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        api = new Api(this);
        store = new Store(this);
        String savedCam = api.prefs().getString("cameraUri", "");
        if (!savedCam.isEmpty()) cameraUri = Uri.parse(savedCam);
        String savedFile = api.prefs().getString("cameraFile", "");
        if (!savedFile.isEmpty()) cameraFile = new File(savedFile);
        // Camera khule rehne par kam RAM me app band ho gaya ho to photo file
        // me pada hoga. Result na aaya ho to wahi photo utha lo — photo
        // document me aana hi chahiye, gayab nahi hona chahiye.
        if (cameraFile != null && cameraFile.exists() && cameraFile.length() > 8192) {
            cameraHandled = false;
            ui.postDelayed(() -> {
                if (!cameraHandled && cameraFile != null && cameraFile.exists()
                        && cameraFile.length() > 8192) {
                    cameraHandled = true;
                    Uri u = PhotoProvider.uriFor(cameraFile);
                    cameraFile = null; cameraUri = null;
                    api.prefs().edit().remove("cameraUri").remove("cameraFile").apply();
                    handlePicked(u, null);
                }
            }, 2500);
        }
        Notify.schedule(this);
        if (Build.VERSION.SDK_INT >= 33) {
            try { requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 301); }
            catch (Exception ignored) {}
        }
        buildRoot();
        handleAuthIntent(getIntent());
        showLoading("JPU Student khul raha hai…",
                "Kripya pratiksha karen. Server jaag raha ho to 30-60 second lag sakte hain.");
        startLoad();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (handleAuthIntent(intent)) {
            toast("Google login ho gaya hai ✓");
            showLoading("JPU Student khul raha hai…", "Kripya pratiksha karen.");
            startLoad();
        }
    }

    /** Google login ke baad browser app ko jpustudent://auth?token=... par wapas bhejta hai. */
    private boolean handleAuthIntent(Intent intent) {
        try {
            Uri u = intent == null ? null : intent.getData();
            if (u != null && "jpustudent".equals(u.getScheme()) && "auth".equals(u.getHost())) {
                String t = u.getQueryParameter("token");
                if (t != null && t.length() >= 32) {
                    api.prefs().edit().putBoolean("loggedOut", false).apply();
                    api.setToken(t);
                    String email = u.getQueryParameter("email");
                    if (email != null && !email.isEmpty()) api.setGoogleEmail(email);
                    return true;
                }
            }
        } catch (Exception ignored) {}
        return false;
    }

    /** Downloads backup se token/profile/flow wapas (uninstall ke baad bhi).
        Token pehle se ho tab bhi profile merge hota hai — onboarding ek baar
        bhar diya to dobara kabhi nahi poochha jayega. */
    private void restoreManifest() {
        try {
            JSONObject m = store.readManifest();
            if (m == null) return;
            boolean loggedOut = api.prefs().getBoolean("loggedOut", false);
            if (api.token().isEmpty() && !loggedOut) {
                String t = m.optString("token");
                if (t.length() >= 32) api.setToken(t);
                if (!m.optString("googleEmail").isEmpty()) api.setGoogleEmail(m.optString("googleEmail"));
            }
            if (!m.optString("driveKey").isEmpty()
                    && api.prefs().getString("driveKey", "").isEmpty())
                api.prefs().edit().putString("driveKey", m.optString("driveKey")).apply();
            if (m.has("profile")) {
                JSONObject mp = m.optJSONObject("profile");
                String lp = api.prefs().getString("jpuProfile", "");
                JSONObject local = lp.isEmpty() ? new JSONObject() : new JSONObject(lp);
                boolean changed = false;
                JSONArray keys = mp == null ? null : mp.names();
                if (keys != null) for (int i = 0; i < keys.length(); i++) {
                    String k = keys.getString(i);
                    Object cur = local.opt(k);
                    boolean curEmpty = cur == null || JSONObject.NULL.equals(cur)
                            || "".equals(cur) || Integer.valueOf(0).equals(cur);
                    if (curEmpty && !mp.isNull(k)) { local.put(k, mp.get(k)); changed = true; }
                }
                if (changed || lp.isEmpty())
                    api.prefs().edit().putString("jpuProfile", local.toString()).apply();
            }
            if (m.has("flow") && api.prefs().getString("jpuFlow", "").isEmpty())
                api.prefs().edit().putString("jpuFlow", m.optJSONObject("flow").toString()).apply();
        } catch (Exception ignored) {}
    }

    /** Har badlav ke baad poora backup Downloads me taaza karen. */
    private void syncManifest() {
        try {
            JSONObject m = new JSONObject();
            m.put("token", api.token());
            m.put("googleEmail", api.googleEmail());
            m.put("profile", profile);
            if (flow != null) m.put("flow", flow);
            String dk = api.prefs().getString("driveKey", "");
            if (!dk.isEmpty()) m.put("driveKey", dk);
            JSONArray arr = new JSONArray();
            for (JSONObject d : docs) arr.put(d);
            m.put("documents", arr);
            m.put("savedAt", System.currentTimeMillis());
            store.writeManifest(m);
        } catch (Exception ignored) {}
    }

    private void buildRoot() {
        FrameLayout frame = new FrameLayout(this);
        frame.addView(new Ui.GlowBackground(this), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout root = Ui.col(this);
        frame.addView(root, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        headerView = Ui.row(this);
        headerView.setPadding(Ui.dp(this, 20), Ui.dp(this, 22), Ui.dp(this, 20), Ui.dp(this, 8));
        TextView logo = Ui.text(this, "🎓", 30, Color.WHITE, false);
        logo.setGravity(Gravity.CENTER);
        logo.setBackground(Ui.round(Color.parseColor("#2563EB"), 32, this));
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(Ui.dp(this, 64), Ui.dp(this, 64));
        llp.setMargins(0, 0, Ui.dp(this, 14), 0);
        logo.setLayoutParams(llp);
        headerView.addView(logo);
        LinearLayout titles = Ui.col(this);
        headerTitle = Ui.text(this, "JPU Student", 24, Color.WHITE, true);
        headerSub = Ui.text(this, "Padhai · Course · Documents", 14, Ui.MUT, false);
        titles.addView(headerTitle);
        titles.addView(headerSub);
        titles.setLayoutParams(Ui.weight());
        headerView.addView(titles);

        FrameLayout bellWrap = new FrameLayout(this);
        bellWrap.setClipChildren(false);
        bellWrap.setClipToPadding(false);
        TextView bell = Ui.text(this, "🗓️", 24, Color.WHITE, false);
        bell.setGravity(Gravity.CENTER);
        bell.setBackground(Ui.roundStroke(Ui.GLASS, Ui.LINE, 18, this));
        FrameLayout.LayoutParams bellLp = new FrameLayout.LayoutParams(Ui.dp(this, 52), Ui.dp(this, 52));
        bellLp.gravity = Gravity.BOTTOM | Gravity.START;
        bellWrap.addView(bell, bellLp);
        badge = Ui.text(this, "0", 11, Color.WHITE, true);
        badge.setGravity(Gravity.CENTER);
        badge.setPadding(Ui.dp(this, 4), 0, Ui.dp(this, 4), 0);
        badge.setBackground(Ui.round(Color.parseColor("#EF4444"), 11, this));
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                Ui.dp(this, 22), Ui.dp(this, 22));
        blp.gravity = Gravity.TOP | Gravity.END;
        badge.setLayoutParams(blp);
        badge.setVisibility(View.GONE);
        bellWrap.addView(badge);
        bellWrap.setOnClickListener(v -> { if ("main".equals(screen)) showReminders(); });
        headerView.addView(bellWrap, new LinearLayout.LayoutParams(Ui.dp(this, 60), Ui.dp(this, 60)));
        root.addView(headerView);

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        content = Ui.col(this);
        content.setPadding(Ui.dp(this, 20), Ui.dp(this, 10), Ui.dp(this, 20), Ui.dp(this, 24));
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Floating glass rounded bottom bar (mockup jaisa)
        LinearLayout navWrap = Ui.col(this);
        navWrap.setPadding(Ui.dp(this, 20), Ui.dp(this, 4), Ui.dp(this, 20), Ui.dp(this, 18));
        navView = Ui.row(this);
        navView.setBackground(Ui.roundStroke(Color.parseColor("#3A3F63"), Ui.LINE, 36, this));
        navView.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8));
        navView.setElevation(Ui.dp(this, 10));
        String[][] tabs = {{"home", "⌂\nHome"}, {"course", "▦\nCourse"}, {"crypto", "₿\nCrypto"}, {"docs", "🗂\nDocuments"}};
        for (String[] t : tabs) {
            Button b = new Button(this);
            b.setText(t[1]);
            b.setAllCaps(false);
            b.setTextSize(13);
            b.setBackgroundColor(Color.TRANSPARENT);
            b.setOnClickListener(v -> {
                tab = t[0]; folder = null; subject = null; cryptoWeek = null; screen = "main"; render();
            });
            navBtns.add(b);
            navView.addView(b, new LinearLayout.LayoutParams(0, Ui.dp(this, 58), 1f));
        }
        navWrap.addView(navView);
        root.addView(navWrap);
        setContentView(frame);
    }

    private void setHeader(String title, String sub, boolean showChrome) {
        if (headerTitle != null) headerTitle.setText(title);
        if (headerSub != null) headerSub.setText(sub);
        if (headerView != null) headerView.setVisibility(showChrome ? View.VISIBLE : View.GONE);
        if (navView != null && navView.getParent() instanceof View)
            ((View) navView.getParent()).setVisibility(showChrome ? View.VISIBLE : View.GONE);
    }

    private String firstName() {
        String name = profile.optString("name");
        if (name.isEmpty()) return "Student";
        return name.trim().split("\\s+")[0];
    }

    private int currentSemester() {
        int sem = profile.optInt("semester", 1);
        return sem >= 1 && sem <= 8 ? sem : 1;
    }

    private LinearLayout progressBar(int pct, int color) {
        LinearLayout track = Ui.row(this);
        track.setBackground(Ui.round(Color.WHITE, 6, this));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 10));
        tlp.setMargins(0, Ui.dp(this, 14), 0, Ui.dp(this, 6));
        track.setLayoutParams(tlp);
        int fill = Math.max(0, Math.min(100, pct));
        View f = new View(this);
        f.setBackground(Ui.round(color, 6, this));
        f.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(fill, 1)));
        track.addView(f);
        View rest = new View(this);
        rest.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(100 - fill, 1)));
        track.addView(rest);
        return track;
    }

    private void setNav() {
        String[] order = {"home", "course", "crypto", "docs"};
        for (int i = 0; i < navBtns.size(); i++) {
            boolean on = order[i].equals(tab) && "main".equals(screen);
            navBtns.get(i).setTextColor(on ? Color.WHITE : Ui.MUT);
            navBtns.get(i).setBackground(on
                    ? Ui.round(Ui.BLUE, 30, this) : null);
        }
    }

    private void clearContent() {
        stopVideo();
        stopCryptoSpeech();
        content.removeAllViews();
        scroll.scrollTo(0, 0);
        setNav();
        updateBadge();
    }

    private void showLoading(String title, String sub) {
        screen = "loading";
        setHeader("", "", false);
        clearContent();
        content.addView(Ui.spacer(this, 60));
        content.addView(new ProgressBar(this));
        TextView t = Ui.text(this, title, 20, Ui.NAVY, true);
        t.setGravity(Gravity.CENTER);
        content.addView(t);
        TextView s = Ui.text(this, sub, 14, Ui.MUT, false);
        s.setGravity(Gravity.CENTER);
        content.addView(s);
    }

    private void startLoad() {
        async(() -> {
            for (int i = 0; i < 18 && !api.healthOk(); i++) Thread.sleep(5000);
            loadCourse();
            restoreManifest();
            if (api.token().isEmpty()) { ui.post(() -> showLogin("")); return; }
            loadAll();
            ui.post(this::afterLoad);
        }, null);
    }

    private void loadCourse() {
        try {
            File cache = new File(getFilesDir(), "course.json");
            if (cache.exists()) course = new JSONObject(new String(Store.readFile(cache), "UTF-8"));
        } catch (Exception ignored) {}
        if (course == null) {
            try (InputStream in = getAssets().open("course.json")) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192]; int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                course = new JSONObject(out.toString("UTF-8"));
            } catch (Exception ignored) {}
        }
        try {
            byte[] b = api.getBytes("/course.json");
            course = new JSONObject(new String(b, "UTF-8"));
            try (FileOutputStream os = new FileOutputStream(new File(getFilesDir(), "course.json"))) {
                os.write(b);
            }
        } catch (Exception ignored) {}
        if (course == null) course = new JSONObject();
    }

    private void loadAll() throws Exception {
        JSONObject d = api.get("/api/documents");
        docs.clear();
        JSONArray arr = d.optJSONArray("documents");
        if (arr != null) for (int i = 0; i < arr.length(); i++) docs.add(arr.getJSONObject(i));
        profile = api.get("/api/profile");
        // Admin hai ya nahi, ye server batata hai (admin email env me hai).
        // Kisi aur user ko admin panel dikhega hi nahi.
        try { isAdmin = api.get("/api/auth/me").optBoolean("isAdmin"); }
        catch (Exception e) { isAdmin = false; }
        try {
            String lp = api.prefs().getString("jpuProfile", "");
            if (!lp.isEmpty()) {
                JSONObject local = new JSONObject(lp);
                JSONArray keys = local.names();
                boolean changed = false;
                if (keys != null) for (int i = 0; i < keys.length(); i++) {
                    String k = keys.getString(i);
                    if ("backPapers".equals(k)) continue; // neeche union hoga
                    Object cur = profile.opt(k);
                    boolean curEmpty = cur == null || JSONObject.NULL.equals(cur)
                            || "".equals(cur) || Integer.valueOf(0).equals(cur);
                    if (curEmpty && !local.isNull(k)) { profile.put(k, local.get(k)); changed = true; }
                }
                // Back-paper reminder: phone backup aur server dono ka union —
                // server reset/deploy par reminder phone se wapas server par chala jayega
                JSONArray union = unionBacks(profile.optJSONArray("backPapers"),
                        local.optJSONArray("backPapers"));
                if (union.length() > 0) {
                    JSONArray cur = profile.optJSONArray("backPapers");
                    if (cur == null || cur.length() != union.length()) changed = true;
                    profile.put("backPapers", union);
                }
                if (changed) { try { profile = api.put("/api/profile", profile); } catch (Exception ignored) {} }
            }
        } catch (Exception ignored) {}
        saveProfileLocal();
        try { flow = api.get("/api/form-flow"); } catch (Exception e) { flow = null; }
        // Google account bandha hai to Drive chaabi phone me rakho (server reset ke liye)
        try {
            JSONObject dk = api.get("/api/auth/drive-key");
            if (!dk.optString("refreshToken").isEmpty())
                api.prefs().edit().putString("driveKey", dk.optString("refreshToken")).apply();
        } catch (Exception ignored) {}
        // Server reset/deploy ke baad account khaali dikhe to Drive backup se wapas lao:
        // onboarding dobara nahi, documents gayab nahi.
        if (!api.googleEmail().isEmpty() && !profileDone() && docs.isEmpty()) {
            String key = api.prefs().getString("driveKey", "");
            if (!key.isEmpty()) {
                try {
                    JSONObject body = new JSONObject();
                    body.put("refreshToken", key);
                    body.put("linkToken", api.token());
                    JSONObject r = api.post("/api/auth/drive-restore", body);
                    if (!r.optString("token").isEmpty()) api.setToken(r.optString("token"));
                    JSONObject d2 = api.get("/api/documents");
                    docs.clear();
                    JSONArray a2 = d2.optJSONArray("documents");
                    if (a2 != null) for (int i = 0; i < a2.length(); i++) docs.add(a2.getJSONObject(i));
                    profile = api.get("/api/profile");
                    saveProfileLocal();
                    try { flow = api.get("/api/form-flow"); } catch (Exception ignored) {}
                } catch (Exception ignored) {}
            }
        }
        restoreFromPhone();
        try { watch = api.get("/api/watch"); } catch (Exception e) { watch = null; }
    }

    private void saveProfileLocal() {
        try { api.prefs().edit().putString("jpuProfile", profile.toString()).apply(); }
        catch (Exception ignored) {}
    }

    private void restoreFromPhone() {
        try {
            JSONArray local = store.backupMeta();
            // Uninstall ke baad: Downloads backup manifest se documents bhi wapas
            try {
                JSONObject man = store.readManifest();
                JSONArray mdocs = man == null ? null : man.optJSONArray("documents");
                if (mdocs != null) {
                    java.util.Set<String> have = new HashSet<>();
                    for (int i = 0; i < local.length(); i++)
                        have.add(local.getJSONObject(i).optString("clientId"));
                    for (int i = 0; i < mdocs.length(); i++) {
                        JSONObject d = mdocs.getJSONObject(i);
                        String cid = d.optString("clientId", d.optString("id"));
                        if (!cid.isEmpty() && !have.contains(cid)) {
                            JSONObject meta = new JSONObject(d.toString());
                            meta.put("clientId", cid);
                            local.put(meta);
                        }
                    }
                }
            } catch (Exception ignored) {}
            Set<String> serverIds = new HashSet<>();
            for (JSONObject d : docs) serverIds.add(d.optString("clientId", d.optString("id")));
            for (int i = 0; i < local.length(); i++) {
                JSONObject meta = local.getJSONObject(i);
                String cid = meta.optString("clientId");
                if (serverIds.contains(cid)) continue;
                byte[] bytes = store.backupBytes(meta);
                if (bytes == null) bytes = store.downloadBytes(cid, meta.optString("mime", "image/jpeg"));
                if (bytes == null) continue;
                JSONObject body = new JSONObject(meta.toString());
                body.remove("id"); body.remove("file");
                body.put("dataUrl", Store.dataUrl(meta.optString("mime", "image/jpeg"), bytes));
                try {
                    JSONObject nd = api.post("/api/documents", body);
                    docs.add(0, nd);
                    serverIds.add(cid);
                } catch (Exception ignored) {}
            }
            Set<String> localIds = new HashSet<>();
            for (int i = 0; i < local.length(); i++) localIds.add(local.getJSONObject(i).optString("clientId"));
            for (JSONObject d : new ArrayList<>(docs)) {
                String cid = d.optString("clientId", d.optString("id"));
                if (localIds.contains(cid)) continue;
                try {
                    byte[] bytes = api.getBytes("/api/documents/" + d.optString("id") + "/file");
                    JSONObject meta = new JSONObject(d.toString());
                    meta.put("clientId", cid);
                    store.backupDoc(meta, bytes);
                } catch (Exception ignored) {}
            }
        } catch (Exception ignored) {}
        try {
            String lf = api.prefs().getString("jpuFlow", "");
            if (!lf.isEmpty() && (flow == null || "not_started".equals(flow.optString("status")))) {
                JSONObject localFlow = new JSONObject(lf);
                if (!"not_started".equals(localFlow.optString("status"))) {
                    JSONObject body = new JSONObject();
                    body.put("flow", localFlow);
                    try { flow = api.post("/api/form-flow/restore", body); }
                    catch (Exception e) { flow = localFlow; }
                }
            }
            saveFlowLocal();
        } catch (Exception ignored) {}
    }

    private void saveFlowLocal() {
        try {
            if (flow != null && flow.has("status"))
                api.prefs().edit().putString("jpuFlow", flow.toString()).apply();
        } catch (Exception ignored) {}
    }

    private void afterLoad() {
        screen = "main";
        async(this::syncManifest, null);
        render();
        if (driveRestoreOffer && !profileDone() && docs.isEmpty()
                && !api.googleEmail().isEmpty()) {
            driveRestoreOffer = false;
            new AlertDialog.Builder(this)
                    .setTitle("Sir, aapka backup wapas layen?")
                    .setMessage("Aapke Google account me save profile aur documents "
                            + "wapas lane ke liye ek baar Google ki anumati chahiye. "
                            + "Ye app ke andar hi khulega, website par nahi jana padega.")
                    .setPositiveButton("Google anumati den", (dlg, w) -> openCustomTabLogin())
                    .setNegativeButton("Baad me", (dlg, w) -> {
                        if (!profileDone()) startOnboard(false);
                    })
                    .show();
            return;
        }
        driveRestoreOffer = false;
        if (!profileDone()) startOnboard(false);
        else maybeLinkPopup(false);
    }

    // ---------- Formal popup: fail reminder permission / link aaya ----------
    private void showFailPopup(List<String> labels, Integer sem) {
        String list = String.join(", ", labels);
        LinearLayout box = Ui.col(this);
        box.setPadding(Ui.dp(this, 24), Ui.dp(this, 24), Ui.dp(this, 24), Ui.dp(this, 20));
        TextView bang = Ui.text(this, "!", 34, Color.parseColor("#1A1207"), true);
        bang.setGravity(Gravity.CENTER);
        bang.setBackground(Ui.round(Ui.AMBER, 40, this));
        LinearLayout.LayoutParams blp2 = new LinearLayout.LayoutParams(Ui.dp(this, 76), Ui.dp(this, 76));
        blp2.gravity = Gravity.CENTER_HORIZONTAL;
        blp2.setMargins(0, 0, 0, Ui.dp(this, 16));
        bang.setLayoutParams(blp2);
        box.addView(bang);
        TextView title = Ui.text(this, "Sir, ek zaroori baat", 23, Color.WHITE, true);
        title.setGravity(Gravity.CENTER);
        box.addView(title);
        box.addView(Ui.spacer(this, 12));
        box.addView(Ui.text(this, "Aap " + list + " me fail hain. Aapko iska exam form "
                + "dobara bharna padega.", 17, Ui.MUT, false));
        box.addView(Ui.spacer(this, 10));
        box.addView(Ui.text(this, "Kya aap permission dete hain ki link aate hi main aapko "
                + "reminder kar dun?", 17, Ui.INK, false));
        AlertDialog dlg = new AlertDialog.Builder(this)
                .setView(box).setCancelable(false).create();
        LinearLayout row = Ui.row(this);
        row.setPadding(0, Ui.dp(this, 18), 0, 0);
        Button no = Ui.button(this, "No", false);
        no.setLayoutParams(new LinearLayout.LayoutParams(0, Ui.dp(this, 58), 1f));
        no.setOnClickListener(v -> { dlg.dismiss(); failConsent(false, labels, sem); });
        Button yes = Ui.button(this, "Yes", true);
        yes.setTextColor(Color.parseColor("#06281A"));
        yes.setBackground(Ui.round(Ui.GREEN, 30, this));
        LinearLayout.LayoutParams ylp = new LinearLayout.LayoutParams(0, Ui.dp(this, 58), 1f);
        ylp.setMargins(Ui.dp(this, 12), 0, 0, 0);
        yes.setLayoutParams(ylp);
        yes.setOnClickListener(v -> { dlg.dismiss(); failConsent(true, labels, sem); });
        row.addView(no);
        row.addView(yes);
        box.addView(row);
        dlg.show();
    }

    private void failConsent(boolean granted, List<String> labels, Integer sem) {
        async(() -> {
            JSONObject body = new JSONObject();
            body.put("granted", granted);
            JSONArray papers = new JSONArray();
            for (String label : labels) {
                JSONObject o = new JSONObject();
                o.put("paper", label);
                if (sem != null) o.put("semester", sem.intValue());
                papers.put(o);
            }
            body.put("papers", papers);
            JSONObject r = api.post("/api/reminder-consent", body);
            if (r.has("backPapers")) profile.put("backPapers", r.optJSONArray("backPapers"));
            saveProfileLocal();
            ui.post(() -> {
                updateBadge();
                toast(granted
                        ? "Dhanyavaad Sir ✓ Reminder save ho gaya hai. Link aate hi main aapko suchna dunga."
                        : "Theek hai Sir, reminder save nahi kiya gaya hai.");
            });
        }, null, e -> toast("Reminder save nahi hua: " + friendly(e)));
    }

    private void maybeLinkPopup(boolean force) {
        try {
            JSONArray notices = watch == null ? null : watch.optJSONArray("notices");
            if (notices == null) return;
            java.util.Set<String> seen = new HashSet<>(
                    api.prefs().getStringSet("linkPopupSeen", new HashSet<>()));
            for (int i = 0; i < notices.length(); i++) {
                JSONObject n = notices.optJSONObject(i);
                if (n == null || !n.optBoolean("isNew") || !n.optBoolean("matched")) continue;
                String url = n.optString("url");
                if (!force && seen.contains(url)) continue;
                seen.add(url);
                api.prefs().edit().putStringSet("linkPopupSeen", seen).apply();
                linkPopup(n);
                return;
            }
            if (force) showFormFlow();
        } catch (Exception ignored) {}
    }

    private void linkPopup(JSONObject n) {
        StringBuilder msg = new StringBuilder(n.optString("title"));
        if (!n.optString("source").isEmpty())
            msg.append("\n\nNotice kahan aaya: ").append(n.optString("source"));
        if (!n.optString("lastDate").isEmpty())
            msg.append("\nAakhri taareekh: ").append(n.optString("lastDate"));
        org.json.JSONArray docsArr = n.optJSONArray("documents");
        if (docsArr != null && docsArr.length() > 0) {
            msg.append("\n\nKya-kya paper/document lagega:");
            for (int i = 0; i < docsArr.length(); i++)
                msg.append("\n• ").append(docsArr.optString(i));
        }
        msg.append("\n\nForm main bhar dun ya aap bharenge?")
           .append("\n\nMain bharun to aapki saved details se form bhara jayega. ")
           .append("Login OTP / captcha aaye to wo aapka lagega — wo bypass nahi hoga.");
        new AlertDialog.Builder(this)
                .setTitle("Sir, aapka link aa chuka hai")
                .setMessage(msg.toString())
                .setCancelable(false)
                .setPositiveButton("Aap bhar dijiye", (dlg, w) -> linkChoice("company", n))
                .setNegativeButton("Main khud bharunga", (dlg, w) -> linkChoice("self", n))
                .show();
    }

    private void linkChoice(String choice, JSONObject n) {
        ackWatch();
        async(() -> {
            JSONObject body = new JSONObject();
            body.put("choice", choice);
            body.put("noticeUrl", n.optString("url"));
            flow = api.post("/api/form-flow/choice", body);
            saveFlowLocal();
            ui.post(() -> {
                updateBadge();
                if ("company".equals(choice)) nextFlowStep();
                else {
                    toast("Theek hai Sir, aap khud bhar lijiye. Details app me save hain.");
                    showHelper();
                }
            });
        }, null, e -> toast(friendly(e)));
    }

    /** Documents poore? -> print poochho -> scanner/payment. */
    private void nextFlowStep() {
        String status = flow == null ? "" : flow.optString("status");
        if ("documents_needed".equals(status)) missingDocsDialog();
        else if ("print_ask".equals(status)) printAskDialog();
        else paymentDialog();
    }

    private void missingDocsDialog() {
        StringBuilder msg = new StringBuilder();
        org.json.JSONArray saved = flow == null ? null : flow.optJSONArray("savedDocuments");
        org.json.JSONArray missing = flow == null ? null : flow.optJSONArray("missingDocuments");
        if (saved != null && saved.length() > 0) {
            msg.append("Ye pehle se save hai, dobara nahi chahiye:");
            for (int i = 0; i < saved.length(); i++)
                msg.append("\n✓ ").append(saved.optJSONObject(i).optString("label"));
            msg.append("\n\n");
        }
        msg.append("Sirf ye kam hai:");
        if (missing != null)
            for (int i = 0; i < missing.length(); i++)
                msg.append("\n• ").append(missing.optJSONObject(i).optString("label"));
        msg.append("\n\nDocuments wale hisse me upload karke phir aage badhen.");
        new AlertDialog.Builder(this)
                .setTitle("Sir, pehle ye document upload kijiye")
                .setMessage(msg.toString())
                .setPositiveButton("Document upload karen",
                        (dlg, w) -> { tab = "docs"; folder = null; screen = "main"; render(); })
                .setNegativeButton("Upload kar diya, aage badhen", (dlg, w) ->
                        flowCall("/api/form-flow/documents-done", new JSONObject(), null,
                                () -> nextFlowStep()))
                .show();
    }

    private void printAskDialog() {
        int pages = flow == null ? 4 : flow.optInt("printPages", 4);
        android.widget.EditText pagesIn = new android.widget.EditText(this);
        pagesIn.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        pagesIn.setText(String.valueOf(pages));
        pagesIn.setHint("Page kitne?");
        LinearLayout box = Ui.col(this);
        box.setPadding(Ui.dp(this, 20), Ui.dp(this, 8), Ui.dp(this, 20), Ui.dp(this, 4));
        box.addView(Ui.text(this,
                "Form bharne ke baad print college ke nazdeek wali shop par mil jayega. "
                        + "Xerox ka rate ₹5 per page hai. Kitne page print karne hain?",
                14, Ui.INK, false));
        box.addView(pagesIn);
        box.addView(Ui.text(this,
                "Print nahi chahiye to xerox ka paisa total me bilkul nahi judega.",
                12, Ui.MUT, false));
        new AlertDialog.Builder(this)
                .setTitle("Sir, print/paper chahiye kya?")
                .setView(box)
                .setPositiveButton("Haan, print chahiye", (dlg, w) -> {
                    int p = 4;
                    try { p = Math.max(1, Integer.parseInt(pagesIn.getText().toString().trim())); }
                    catch (Exception ignored) {}
                    JSONObject body = new JSONObject();
                    try { body.put("wanted", true); body.put("pages", p); } catch (Exception ignored) {}
                    flowCall("/api/form-flow/print", body, null, () -> paymentDialog());
                })
                .setNegativeButton("Nahi, print nahi chahiye", (dlg, w) -> {
                    JSONObject body = new JSONObject();
                    try { body.put("wanted", false); } catch (Exception ignored) {}
                    flowCall("/api/form-flow/print", body, null, () -> paymentDialog());
                })
                .show();
    }

    /** Payment screen: poora breakup + scanner. Print na ho to xerox nahi judta. */
    private void paymentDialog() {
        if (flow == null) return;
        screen = "payment";
        setHeader("", "", false);
        clearContent();
        int fee = flow.optInt("examFee", 600);
        int commission = flow.optInt("serviceCharge", 0);
        int xerox = flow.optInt("xeroxCharge", 0);
        int total = flow.optInt("total", 0);
        boolean printWanted = flow.optBoolean("printWanted");
        int pages = flow.optInt("printPages", 4);
        LinearLayout titleRow = Ui.row(this);
        TextView back = Ui.text(this, "<", 30, Color.WHITE, true);
        back.setPadding(0, 0, Ui.dp(this, 16), 0);
        back.setOnClickListener(v -> { screen = "main"; tab = "home"; render(); });
        titleRow.addView(back);
        titleRow.addView(Ui.text(this, "Payment", 32, Color.WHITE, true));
        content.addView(titleRow);
        content.addView(Ui.spacer(this, 8));
        content.addView(Ui.text(this, "Sir, form bharne ke liye kul itna lagega:",
                17, Ui.MUT, false));
        content.addView(Ui.spacer(this, 14));
        LinearLayout card = Ui.card(this);
        card.addView(breakupRow("University fee", "₹" + fee, false));
        if (printWanted)
            card.addView(breakupRow("Xerox print (" + pages + " page × ₹5)", "₹" + xerox, false));
        card.addView(breakupRow("Hamari service (30%)", "₹" + commission, false));
        View line = new View(this);
        line.setBackgroundColor(Ui.MUT);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 1));
        llp.setMargins(0, Ui.dp(this, 14), 0, Ui.dp(this, 14));
        line.setLayoutParams(llp);
        card.addView(line);
        LinearLayout totalRow = Ui.row(this);
        TextView kul = Ui.text(this, "Kul", 24, Color.WHITE, true);
        kul.setLayoutParams(Ui.weight());
        totalRow.addView(kul);
        totalRow.addView(Ui.text(this, "₹" + total, 34, Ui.LIME, true));
        card.addView(totalRow);
        if (printWanted)
            card.addView(Ui.text(this, "Print na chahiye to kul ₹"
                    + (fee + commission) + " lagega.", 14, Ui.MUT, false));
        content.addView(card);
        content.addView(Ui.spacer(this, 18));
        addScannerBox(content, total);
        content.addView(Ui.spacer(this, 10));
        if (payShotBytes != null)
            content.addView(Ui.text(this, "✓ Payment screenshot chuna gaya hai",
                    14, Ui.GREEN, true));
        Button shot = Ui.button(this, "📷 Payment screenshot lagayen", false);
        shot.setOnClickListener(v -> openGallery(REQ_PAYSHOT));
        content.addView(shot);
        Button paid = Ui.button(this, "Maine paisa daal diya", true);
        paid.setTextColor(Color.parseColor("#06281A"));
        paid.setBackground(Ui.round(Ui.GREEN, 34, this));
        paid.setTextSize(19);
        paid.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 68)));
        paid.setOnClickListener(v -> {
            JSONObject body = new JSONObject();
            try {
                if (payShotBytes != null) {
                    body.put("screenshotDataUrl", Store.dataUrl(payShotMime, payShotBytes));
                }
            } catch (Exception ignored) {}
            flowCall("/api/form-flow/payment", body, "Dhanyavaad Sir ✓ Paisa confirm ho raha hai. Admin confirm karega, tab form bhara jayega.");
        });
        content.addView(paid);
        content.addView(Ui.text(this,
                "Paisa dalne ke baad yahan confirm karen. Admin confirm karega, tab form aage badhega.",
                13, Ui.MUT, false));
    }

    private LinearLayout breakupRow(String label, String amount, boolean bold) {
        LinearLayout row = Ui.row(this);
        row.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
        TextView l = Ui.text(this, label, 17, Ui.MUT, bold);
        l.setLayoutParams(Ui.weight());
        row.addView(l);
        row.addView(Ui.text(this, amount, 19, Color.WHITE, true));
        return row;
    }

    private boolean profileDone() {
        if (profile.optBoolean("onboarded")
                && !profile.optString("course").isEmpty()
                && !profile.optString("college").isEmpty()) return true;
        return !profile.optString("course").isEmpty()
                && profile.optInt("semester", 0) > 0
                && !profile.optString("university").isEmpty()
                && !profile.optString("college").isEmpty();
    }

    /** Login screen: PIN nahi hai. Google se login karen, ya bina login ke chalen —
        data phone backup se bandha rehta hai, dobara dalna nahi padta. */
    private void showLogin(String error) {
        screen = "login";
        setHeader("", "", false);
        clearContent();
        content.addView(Ui.spacer(this, 54));
        TextView logo = Ui.text(this, "🎓", 52, Color.WHITE, false);
        logo.setGravity(Gravity.CENTER);
        logo.setBackground(Ui.round(Color.parseColor("#2563EB"), 60, this));
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(Ui.dp(this, 120), Ui.dp(this, 120));
        llp.gravity = Gravity.CENTER_HORIZONTAL;
        logo.setLayoutParams(llp);
        content.addView(logo);
        content.addView(Ui.spacer(this, 22));
        TextView title = Ui.text(this, "JPU Student", 38, Color.WHITE, true);
        title.setGravity(Gravity.CENTER);
        content.addView(title);
        TextView tag = Ui.text(this, "Padhai · Course · Documents", 17, Ui.CYAN, true);
        tag.setGravity(Gravity.CENTER);
        content.addView(tag);
        content.addView(Ui.spacer(this, 26));
        content.addView(Ui.text(this,
                "Sir, aapka saara kaam ek hi app me — documents, lectures aur exam form ka reminder.",
                17, Ui.MUT, false));
        if (error != null && !error.isEmpty()) {
            content.addView(Ui.spacer(this, 12));
            content.addView(Ui.banner(this, error, Ui.WARN_BG, Ui.AMBER));
        }
        content.addView(Ui.spacer(this, 20));
        LinearLayout card = Ui.card(this);
        card.addView(Ui.text(this, "Login karen", 24, Color.WHITE, true));
        card.addView(Ui.text(this,
                "Google account se login karne par aapka data usi account se bandh jayega.",
                15, Ui.MUT, false));
        Button g = Ui.button(this, "G  Google se login karen", true);
        g.setTextColor(Color.parseColor("#0D1B3E"));
        g.setBackground(Ui.round(Color.WHITE, 32, this));
        g.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 62)));
        g.setOnClickListener(v -> googleLogin());
        card.addView(g);
        content.addView(card);
        content.addView(Ui.spacer(this, 22));
        TextView skip = Ui.text(this, "Abhi bina login ke chalen  >", 17, Ui.MUT, true);
        skip.setGravity(Gravity.CENTER);
        skip.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
        skip.setOnClickListener(v -> {
            api.prefs().edit().putBoolean("loggedOut", false).apply();
            api.ensureToken();
            showLoading("JPU Student khul raha hai…", "Kripya pratiksha karen.");
            startLoad();
        });
        content.addView(skip);
        content.addView(Ui.spacer(this, 44));
        TextView foot = Ui.text(this, "Jai Prakash University, Chapra", 14, Ui.MUT, false);
        foot.setGravity(Gravity.CENTER);
        content.addView(foot);
    }

    private void googleLogin() {
        showLoading("Google login khul raha hai…", "Kripya pratiksha karen.");
        async(() -> {
            JSONObject cfg = api.get("/api/auth/config");
            if (!cfg.optBoolean("googleConfigured")) {
                ui.post(() -> showLogin(
                        "Google login ka ek baar ka setup abhi baki hai. Tab tak aap bina login ke chalen — aapka data phone backup me surakshit rahega, PIN nahi lagega."));
                return;
            }
            String clientId = cfg.optString("clientId");
            ui.post(() -> {
                // Pehle app ke andar wala native Google popup (account chunna yahin hoga,
                // Chrome/website nahi khulegi). Native na chale to wajah Hindi me
                // dikhegi; browser sirf user ke dabane par khulega, khud nahi.
                if (!tryNativeGoogle(clientId))
                    nativeGoogleFail("Is phone par app ke andar wala Google popup nahi khul paya"
                            + " (Android version ya Google seva ki wajah se).");
            });
        }, null, e -> showLogin("Server tak pahunch nahi hua. Kripya internet janchkar dobara prayas karen."));
    }

    /** Native Google sign-in popup (Credential Manager, Android 14+).
        Login dabate hi Google ka apna account popup app ke andar aata hai —
        app ka apna account sheet nahi hai (user order 21 Dec).
        Asli bug ye tha: Google wala data CredentialOption ke candidateQueryData
        me ja raha tha, jabki Google provider requestData padhta hai. Isliye
        filterByAuthorizedAccounts=false kabhi pahuncha hi nahi, default true
        raha, aur pehli baar login karne par TYPE_NO_CREDENTIAL aaya.
        Ab data requestData me jata hai. Phir bhi no-credential aaye to
        Sign-in-with-Google (SIWG) option se dobara — wo phone ke saare
        account + naya account jodne ka rasta dikhata hai, Chrome nahi khulta. */
    private boolean tryNativeGoogle(String clientId) {
        return tryNativeGoogle(clientId, false);
    }

    private boolean tryNativeGoogle(String clientId, boolean siwg) {
        if (Build.VERSION.SDK_INT < 34 || clientId == null || clientId.isEmpty()) return false;
        try {
            String type = "com.google.android.libraries.identity.googleid.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL";
            Bundle data = new Bundle();
            data.putString("com.google.android.libraries.identity.googleid.BUNDLE_KEY_SERVER_CLIENT_ID", clientId);
            // Phone ke SAARE Google account dikhen, sirf pehle authorized nahi.
            data.putBoolean("com.google.android.libraries.identity.googleid.BUNDLE_KEY_FILTER_BY_AUTHORIZED_ACCOUNTS", false);
            data.putBoolean("com.google.android.libraries.identity.googleid.BUNDLE_KEY_AUTO_SELECT_ENABLED", false);
            if (siwg) data.putString(
                    "com.google.android.libraries.identity.googleid.BUNDLE_KEY_GOOGLE_ID_TOKEN_SUBTYPE",
                    "com.google.android.libraries.identity.googleid.TYPE_GOOGLE_ID_TOKEN_SIWG_CREDENTIAL");
            byte[] nonceBytes = new byte[16];
            new java.security.SecureRandom().nextBytes(nonceBytes);
            StringBuilder nonce = new StringBuilder();
            for (byte b : nonceBytes) nonce.append(String.format("%02x", b));
            data.putString("com.google.android.libraries.identity.googleid.BUNDLE_KEY_NONCE",
                    nonce.toString());
            Class<?> optCls = Class.forName("android.credentials.CredentialOption");
            // CredentialOption.Builder(type, candidateQueryData, requestData):
            // Google ka data requestData (teesra) me jana chahiye.
            Object optBuilder = Class.forName("android.credentials.CredentialOption$Builder")
                    .getConstructor(String.class, Bundle.class, Bundle.class)
                    .newInstance(type, new Bundle(), data);
            Object option = optBuilder.getClass().getMethod("build").invoke(optBuilder);
            Class<?> reqCls = Class.forName("android.credentials.GetCredentialRequest");
            Object reqBuilder = Class.forName("android.credentials.GetCredentialRequest$Builder")
                    .getConstructor(Bundle.class).newInstance(new Bundle());
            reqBuilder.getClass().getMethod("addCredentialOption", optCls).invoke(reqBuilder, option);
            Object request = reqBuilder.getClass().getMethod("build").invoke(reqBuilder);
            Class<?> cmCls = Class.forName("android.credentials.CredentialManager");
            Object cm = getSystemService("credential");
            if (cm == null) return false;
            Class<?> receiverCls = Class.forName("android.os.OutcomeReceiver");
            Object receiver = java.lang.reflect.Proxy.newProxyInstance(
                    getClassLoader(), new Class<?>[]{receiverCls},
                    (proxy, method, args) -> {
                        if ("onResult".equals(method.getName()) && args != null && args.length > 0) {
                            try {
                                Object credential = args[0].getClass()
                                        .getMethod("getCredential").invoke(args[0]);
                                Bundle out = (Bundle) credential.getClass()
                                        .getMethod("getData").invoke(credential);
                                String idToken = out == null ? null : out.getString(
                                        "com.google.android.libraries.identity.googleid.BUNDLE_KEY_ID_TOKEN");
                                if (idToken != null && !idToken.isEmpty()) {
                                    nativeGoogleDone(idToken);
                                    return null;
                                }
                            } catch (Exception ignored) {}
                            nativeGoogleFail("Google se account ki pehchan nahi mili. Kripya dobara prayas karen.");
                        } else if ("onError".equals(method.getName())) {
                            String errType = "";
                            try {
                                Object ex = args != null && args.length > 0 ? args[0] : null;
                                if (ex != null) errType = String.valueOf(
                                        ex.getClass().getMethod("getType").invoke(ex));
                            } catch (Exception ignored) {}
                            if (errType.contains("USER_CANCELED") || errType.contains("USER_CANCELLED")) {
                                showLogin("Aapne Google login band kar diya. Dobara dabakar account chunein.");
                            } else if (!siwg && errType.contains("NO_CREDENTIAL")) {
                                // Saare account wala Sign-in-with-Google popup dobara kholo.
                                ui.post(() -> {
                                    if (!tryNativeGoogle(clientId, true))
                                        nativeGoogleFail("Is phone par Google account nahi mila."
                                                + " Pehle phone ki Settings me Google account joden,"
                                                + " phir dobara prayas karen.");
                                });
                            } else {
                                // Technical text user ko nahi — saaf Hindi wajah.
                                // Chrome khud nahi khulega, sirf user ke dabane par.
                                nativeGoogleFail("App ke andar wala Google popup nahi khul paya."
                                        + " Kripya dobara prayas karen, ya browser se login karen.");
                            }
                        }
                        return null;
                    });
            cmCls.getMethod("getCredential", Context.class, reqCls,
                            android.os.CancellationSignal.class,
                            java.util.concurrent.Executor.class, receiverCls)
                    .invoke(cm, this, request, new android.os.CancellationSignal(),
                            getMainExecutor(), receiver);
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    /** Native popup fail: asli wajah Hindi me, Chrome sirf user ke dabane par. */
    private void nativeGoogleFail(String reason) {
        ui.post(() -> {
            showLogin(reason);
            new AlertDialog.Builder(this)
                    .setTitle("Google login")
                    .setMessage(reason + "\n\nAap chahein to browser se login kar sakte hain,"
                            + " ya dobara koshish karen.")
                    .setPositiveButton("Browser se login karen", (dlg, w) -> openCustomTabLogin())
                    .setNegativeButton("Dobara koshish", (dlg, w) -> googleLogin())
                    .show();
        });
    }

    private void nativeGoogleDone(String idToken) {
        showLoading("Login ho raha hai…", "Kripya pratiksha karen.");
        async(() -> {
            JSONObject body = new JSONObject();
            body.put("idToken", idToken);
            if (!api.token().isEmpty()) body.put("linkToken", api.token());
            JSONObject r = api.post("/api/auth/google-token", body);
            api.prefs().edit().putBoolean("loggedOut", false).apply();
            api.setToken(r.optString("token"));
            if (!r.optString("email").isEmpty()) api.setGoogleEmail(r.optString("email"));
            // Account khaali hai aur Drive backup bandha nahi: anumati wala rasta offer hoga
            driveRestoreOffer = !r.optBoolean("driveLinked")
                    && r.optInt("documents", 0) == 0 && !r.optBoolean("profileDone");
            ui.post(() -> {
                toast("Google login ho gaya hai ✓");
                showLoading("JPU Student khul raha hai…", "Kripya pratiksha karen.");
                startLoad();
            });
        }, null, e -> showLogin("Login nahi ho paya. Wajah: " + e.getMessage()
                + " — kripya dobara prayas karen."));
    }

    /** Custom Tab login: Google account chunna app ke andar wale tab me hota hai,
        bahar browser/website par nahi jana padta. Isi raste se Drive backup bhi
        Google account se bandhta hai (anumati screen yahin aati hai). */
    private void openCustomTabLogin() {
        async(() -> {
            String url;
            if (!api.token().isEmpty())
                url = api.post("/api/auth/link-code", new JSONObject()).optString("url");
            else url = Api.BASE + "/auth/google/start";
            final String open = url;
            ui.post(() -> {
                openCustomTab(open);
                showLogin("App ke andar hi Google account chunein. Login hote hi aap khud app me wapas aa jayenge.");
            });
        }, null, e -> showLogin("Server tak pahunch nahi hua. Kripya internet janchkar dobara prayas karen."));
    }

    private void openCustomTab(String url) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            intent.putExtra("android.support.customtabs.extra.TITLE_VISIBILITY", 1);
            intent.putExtra("android.support.customtabs.extra.TOOLBAR_COLOR", Ui.BLUE);
            Bundle session = new Bundle();
            session.putBinder("android.support.customtabs.extra.SESSION", null);
            intent.putExtras(session);
            // Custom Tab wala browser dhundho (Chrome pehle)
            String pkg = null;
            List<ResolveInfo> services = getPackageManager().queryIntentServices(
                    new Intent("android.support.customtabs.action.CustomTabsService"), 0);
            for (ResolveInfo ri : services) {
                String pn = ri.serviceInfo.packageName;
                if (pkg == null) pkg = pn;
                if (pn.contains("chrome")) { pkg = pn; break; }
            }
            if (pkg != null) intent.setPackage(pkg);
            startActivity(intent);
        } catch (Exception e) { openUrl(url); }
    }

    /** Logout: sirf is phone se login hat-ta hai. Profile/documents Google
        account ke backup me surakshit rehte hain — dobara login par wapas. */
    private void logout() {
        new AlertDialog.Builder(this)
                .setTitle("Logout karen?")
                .setMessage("Sir, aapki profile aur documents aapke Google account me "
                        + "surakshit rahenge. Dobara login karte hi sab wapas aa jayega — "
                        + "onboarding dobara nahi bharna padega.")
                .setPositiveButton("Logout", (dlg, w) -> async(() -> {
                    syncManifest();
                    api.prefs().edit().putBoolean("loggedOut", true)
                            .remove("driveKey").apply();
                    api.setToken("");
                    api.setGoogleEmail("");
                    isAdmin = false;
                    docs.clear();
                    profile = new JSONObject();
                    flow = null;
                    ui.post(() -> showLogin("Logout ho gaya hai. Dobara login karne par aapka data wapas aa jayega."));
                }, null))
                .setNegativeButton("Nahi", null)
                .show();
    }

    // ---------- Chhote helpers ----------
    private List<JSONObject> lectures() {
        List<JSONObject> out = new ArrayList<>();
        JSONArray arr = course == null ? null : course.optJSONArray("lectures");
        if (arr != null) for (int i = 0; i < arr.length(); i++) out.add(arr.optJSONObject(i));
        return out;
    }

    private JSONObject lecProg() {
        try { return new JSONObject(api.prefs().getString("lecProg", "{}")); }
        catch (Exception e) { return new JSONObject(); }
    }

    private void saveLecProg(JSONObject p) {
        api.prefs().edit().putString("lecProg", p.toString()).apply();
    }

    private static String fmtDur(int s) { return (s / 60) + ":" + String.format(Locale.US, "%02d", s % 60); }

    private static String fmtTime(long t) {
        if (t <= 0) return "abhi nahi";
        return new SimpleDateFormat("d MMM, h:mm a", Locale.US).format(new Date(t));
    }

    private String basePaper(String paper) {
        return paper.replaceAll("(?i)\\s*\\((theory|practical)\\)\\s*$", "")
                .replaceAll("(?i)\\s+(theory|practical)$", "").trim().toLowerCase(Locale.ROOT);
    }

    private JSONArray unionBacks(JSONArray a, JSONArray b) throws Exception {
        JSONArray out = new JSONArray();
        for (JSONArray arr : new JSONArray[]{a, b}) {
            if (arr == null) continue;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null || o.optString("paper").isEmpty()) continue;
                boolean dup = false;
                for (int j = 0; j < out.length(); j++) {
                    JSONObject x = out.getJSONObject(j);
                    if (basePaper(x.optString("paper")).equals(basePaper(o.optString("paper")))
                            && x.optInt("semester", -1) == o.optInt("semester", -1)) {
                        dup = true;
                        // Phone backup se reminder permission wapas aaye to rakho
                        if (o.has("reminderPermission") && !o.isNull("reminderPermission"))
                            x.put("reminderPermission", o.optBoolean("reminderPermission"));
                        if (o.has("consentAt")) x.put("consentAt", o.optLong("consentAt"));
                    }
                }
                if (!dup) out.put(o);
            }
        }
        return out;
    }

    private List<String[]> backPapers() {
        List<String[]> out = new ArrayList<>();
        for (JSONObject d : docs) {
            if (!"Marksheet".equals(d.optString("docType"))) continue;
            JSONArray b = d.optJSONArray("backPapers");
            if (b != null) for (int i = 0; i < b.length(); i++) {
                String sem = d.isNull("semester") ? null : String.valueOf(d.optInt("semester"));
                String paper = b.optString(i);
                boolean dup = false;
                for (String[] x : out)
                    if (paper.equalsIgnoreCase(x[1]) && String.valueOf(sem).equals(String.valueOf(x[0]))) dup = true;
                if (!dup && !paper.isEmpty()) out.add(new String[]{sem, paper});
            }
        }
        JSONArray pb = profile.optJSONArray("backPapers");
        if (pb != null) for (int i = 0; i < pb.length(); i++) {
            JSONObject o = pb.optJSONObject(i);
            if (o == null) continue;
            String sem = o.isNull("semester") ? null : String.valueOf(o.optInt("semester"));
            String paper = o.optString("paper");
            boolean dup = false;
            for (String[] x : out) if (paper.equals(x[1]) && String.valueOf(sem).equals(String.valueOf(x[0]))) dup = true;
            if (!dup) out.add(new String[]{sem, paper});
        }
        return out;
    }

    private static class Rem {
        String icon, title, sub, act; int bg; boolean fresh;
        Rem(String icon, int bg, String title, String sub, String act, boolean fresh) {
            this.icon = icon; this.bg = bg; this.title = title; this.sub = sub; this.act = act; this.fresh = fresh;
        }
    }

    private List<Rem> reminders() {
        List<Rem> items = new ArrayList<>();
        String fs = flow == null ? "" : flow.optString("status", "");
        if ("payment_due".equals(fs)) items.add(new Rem("💰", Ui.WARN_BG, "Paisa dalna hai",
                "Aapki details save ho gayi hain. Kripya paisa dal dein, phir payment aur form submit hoga.", "form", true));
        else if ("payment_submitted".equals(fs)) items.add(new Rem("⏳", Ui.SOFT, "Paisa confirm ho raha hai",
                "Confirm hote hi payment aur form submit hoga.", "form", false));
        else if ("payment_confirmed".equals(fs)) items.add(new Rem("🧾", Ui.GREEN_BG, "Paisa mil gaya hai — payment aur submit baki hai",
                "Company ki taraf se payment karke form submit kiya jayega.", "form", false));
        else if ("submitted".equals(fs)) items.add(new Rem("📄", Ui.SOFT, "Form submit ho gaya hai — receipt add karni hai",
                "Receipt semester wale folder me add ki jayegi.", "form", false));
        else if ("document_added".equals(fs)) items.add(new Rem("🖨️", Ui.GREEN_BG, "Print chahiye kya?",
                "Document semester folder me add ho gaya hai. Print chahiye to din chunen.", "form", true));
        else if ("completed".equals(fs) && flow != null && flow.optJSONObject("print") != null
                && flow.optJSONObject("print").optBoolean("wanted"))
            items.add(new Rem("🖨️", Ui.SOFT, "Print taiyaar hoga",
                    "Din: " + flow.optJSONObject("print").optString("date") + " · College ke paas wali shop par mil jayega.", "form", false));

        List<String[]> backs = backPapers();
        JSONArray notices = watch == null ? null : watch.optJSONArray("notices");
        // Reminder backend me save hai — baar-baar app me nahi dikhaya jayega.
        // Sirf jab kaam ka link aa jaye tabhi calendar par naya kaam dikhega.
        if (notices != null) for (int i = 0; i < notices.length(); i++) {
            JSONObject n = notices.optJSONObject(i);
            if (n != null && n.optBoolean("isNew") && n.optBoolean("matched"))
                items.add(new Rem("📢", Ui.RED_BG, "Sir, aapka link aa chuka hai",
                        n.optString("title"), "link", true));
        }
        String[][] need = {{"name", "Naam"}, {"rollNumber", "Roll Number"},
                {"registrationNumber", "Registration Number"}, {"dob", "Date of Birth"},
                {"college", "College"}, {"subjects", "Subjects"}};
        List<String> missing = new ArrayList<>();
        for (String[] n : need) if (profile.optString(n[0]).isEmpty()) missing.add(n[1]);
        boolean freshAny = false;
        for (Rem r : items) if (r.fresh) freshAny = true;
        if (freshAny && !missing.isEmpty())
            items.add(new Rem("🪪", Ui.GREEN_BG, "Kuch details kam hain",
                    String.join(", ", missing) + " — kripya bhar dein, form me khud bhar jayega.", "details", false));
        if (!profileDone())
            items.add(new Rem("🎓", Ui.SOFT, "Apni profile poori karen",
                    "Course, semester, university aur college chunen.", "onboard", false));
        return items;
    }

    private void updateBadge() {
        if (badge == null) return;
        try {
            int n = reminders().size();
            badge.setText(n > 9 ? "9+" : String.valueOf(n));
            badge.setVisibility(n > 0 ? View.VISIBLE : View.GONE);
        } catch (Exception e) { badge.setVisibility(View.GONE); }
    }

    private void showReminders() {
        screen = "reminders";
        clearContent();
        content.addView(backBtn("← Wapas", () -> { screen = "main"; render(); }));
        content.addView(Ui.text(this, "🗓️ Reminder — kya-kya karna hai", 20, Ui.NAVY, true));
        List<Rem> items = reminders();
        if (items.isEmpty()) {
            LinearLayout card = Ui.card(this);
            card.addView(Ui.text(this, "Abhi kuch karna nahi hai 🎉", 16, Ui.NAVY, true));
            card.addView(Ui.text(this,
                    "Exam form ka link khulega ya koi kaam aayega to yahi calendar par dikhega.", 13, Ui.MUT, false));
            content.addView(card);
        }
        for (Rem r : items) {
            LinearLayout card = Ui.card(this);
            LinearLayout row = Ui.row(this);
            row.addView(Ui.iconBox(this, r.icon, r.bg, 48));
            LinearLayout mid = Ui.col(this);
            mid.addView(Ui.text(this, r.title + (r.fresh ? "  · Naya" : ""), 16, Ui.NAVY, true));
            mid.addView(Ui.text(this, r.sub, 13, Ui.MUT, false));
            mid.setLayoutParams(Ui.weight());
            row.addView(mid);
            row.addView(Ui.chevron(this, false));
            card.addView(row);
            card.setOnClickListener(v -> {
                if ("link".equals(r.act)) { maybeLinkPopup(true); }
                else if ("form".equals(r.act)) { ackWatch(); showFormFlow(); }
                else if ("helper".equals(r.act)) showHelper();
                else if ("details".equals(r.act)) showDetails();
                else if ("onboard".equals(r.act)) startOnboard(true);
            });
            content.addView(card);
        }
    }

    private void ackWatch() {
        async(() -> { try { api.post("/api/watch/ack", new JSONObject()); } catch (Exception ignored) {} }, null);
        if (watch != null) {
            JSONArray n = watch.optJSONArray("notices");
            if (n != null) for (int i = 0; i < n.length(); i++)
                try { n.getJSONObject(i).put("isNew", false); } catch (Exception ignored) {}
        }
        updateBadge();
    }

    private Button backBtn(String label, Runnable action) {
        Button b = Ui.button(this, label, false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, Ui.dp(this, 4), 0, Ui.dp(this, 8));
        b.setLayoutParams(lp);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    // ---------- Render ----------
    private void render() {
        if (!"main".equals(screen)) return;
        if ("home".equals(tab)) {
            String sub = (profile.optString("course").isEmpty() ? "B.Sc" : profile.optString("course"))
                    + " · Semester " + currentSemester()
                    + (profile.optString("college").isEmpty() ? ""
                        : " · " + profile.optString("college"));
            setHeader("Namaste, " + firstName(), sub, true);
        } else if ("course".equals(tab)) {
            setHeader("Course", "Semester " + currentSemester() + " · "
                    + (profile.optString("course").isEmpty() ? "B.Sc" : profile.optString("course")), true);
        } else if ("crypto".equals(tab)) {
            setHeader("Crypto Learning Chapters", "8 हफ़्ते · 30 lectures · funded account की तैयारी", true);
        } else {
            setHeader("Documents", "Sab save, sab surakshit", true);
        }
        clearContent();
        if ("home".equals(tab)) homeView();
        else if ("course".equals(tab)) courseView();
        else if ("crypto".equals(tab)) cryptoView();
        else docsView();
    }

    private LinearLayout rowCard(String icon, int iconBg, String title, String sub, Runnable action) {
        LinearLayout card = Ui.card(this);
        LinearLayout row = Ui.row(this);
        row.addView(Ui.iconBox(this, icon, iconBg, 48));
        LinearLayout mid = Ui.col(this);
        mid.addView(Ui.text(this, title, 16, Ui.NAVY, true));
        if (sub != null && !sub.isEmpty()) mid.addView(Ui.text(this, sub, 13, Ui.MUT, false));
        mid.setLayoutParams(Ui.weight());
        row.addView(mid);
        row.addView(Ui.chevron(this, false));
        card.addView(row);
        if (action != null) card.setOnClickListener(v -> action.run());
        return card;
    }

    private void homeView() {
        JSONObject p = lecProg();
        List<JSONObject> lecs = lectures();
        int done = 0;
        JSONObject next = null;
        for (JSONObject l : lecs) {
            JSONObject lp = p.optJSONObject(l.optString("id"));
            if (lp != null && lp.optBoolean("done")) done++;
            else if (next == null) next = l;
        }
        int pct = lecs.isEmpty() ? 0 : done * 100 / lecs.size();
        content.addView(Ui.text(this, "Aaj kya karna hai?", 30, Color.WHITE, true));
        content.addView(Ui.spacer(this, 8));

        // Aaj ki class card (mockup: COURSE pill, bada title, play gola)
        LinearLayout classCard = Ui.card(this);
        TextView pill = Ui.pill(this, "COURSE", Ui.LIME, Color.parseColor("#1A2E05"));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.setMargins(0, 0, 0, Ui.dp(this, 12));
        pill.setLayoutParams(plp);
        classCard.addView(pill);
        LinearLayout crow = Ui.row(this);
        LinearLayout cmid = Ui.col(this);
        if (next != null) {
            String subj = next.optString("subject").split(" ")[0];
            String unit = next.optString("unit");
            String topic = unit.contains("·") ? unit.substring(unit.indexOf('·') + 1).trim() : unit;
            cmid.addView(Ui.text(this, subj + " — " + topic, 27, Color.WHITE, true));
            cmid.addView(Ui.text(this, "Lecture " + next.optInt("n") + " · "
                    + Math.max(1, next.optInt("durationSec") / 60) + " minute", 15, Ui.MUT, false));
            cmid.addView(progressBar(pct, Ui.CYAN));
        } else {
            cmid.addView(Ui.text(this, "Saare lectures complete 🎉", 24, Color.WHITE, true));
            cmid.addView(Ui.text(this, "Revision ke liye Course kholen", 15, Ui.MUT, false));
            cmid.addView(progressBar(100, Ui.CYAN));
        }
        cmid.setLayoutParams(Ui.weight());
        crow.addView(cmid);
        TextView play = Ui.text(this, "▶", 26, Ui.BLUE, true);
        play.setGravity(Gravity.CENTER);
        play.setBackground(Ui.round(Color.WHITE, 36, this));
        LinearLayout.LayoutParams playLp = new LinearLayout.LayoutParams(Ui.dp(this, 68), Ui.dp(this, 68));
        playLp.setMargins(Ui.dp(this, 14), 0, 0, 0);
        play.setLayoutParams(playLp);
        crow.addView(play);
        classCard.addView(crow);
        final JSONObject nx = next;
        classCard.setOnClickListener(v -> {
            if (nx != null) playLecture(nx);
            else { tab = "course"; subject = null; render(); }
        });
        content.addView(classCard);

        // Do tile: Documents / Exam form
        LinearLayout tiles = Ui.row(this);
        LinearLayout docTile = Ui.card(this);
        TextView docDot = Ui.text(this, "", 10, Color.WHITE, false);
        docDot.setBackground(Ui.round(Ui.CYAN, 24, this));
        docDot.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 46), Ui.dp(this, 46)));
        docTile.addView(docDot);
        docTile.addView(Ui.spacer(this, 14));
        docTile.addView(Ui.text(this, "Documents", 21, Color.WHITE, true));
        docTile.addView(Ui.text(this, docs.size() + " save hain", 14, Ui.MUT, false));
        docTile.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        docTile.setOnClickListener(v -> { tab = "docs"; folder = null; render(); });
        tiles.addView(docTile);
        View gap = new View(this);
        gap.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 14), 1));
        tiles.addView(gap);
        LinearLayout formTile = Ui.card(this);
        TextView formDot = Ui.text(this, "", 10, Color.WHITE, false);
        formDot.setBackground(Ui.round(Ui.AMBER, 24, this));
        formDot.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 46), Ui.dp(this, 46)));
        formTile.addView(formDot);
        formTile.addView(Ui.spacer(this, 14));
        formTile.addView(Ui.text(this, "Exam form", 21, Color.WHITE, true));
        formTile.addView(Ui.text(this, "Link aate hi batayenge", 14, Ui.MUT, false));
        formTile.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        formTile.setOnClickListener(v -> showHelper());
        tiles.addView(formTile);
        content.addView(tiles);

        // Semester progress card
        LinearLayout progCard = Ui.card(this);
        progCard.addView(Ui.text(this, "Semester 1 progress", 16, Ui.MUT, true));
        progCard.addView(Ui.text(this, pct + "%  complete", 27, Color.WHITE, true));
        progCard.addView(progressBar(pct, Ui.LIME));
        progCard.setOnClickListener(v -> { tab = "course"; subject = null; render(); });
        content.addView(progCard);

        content.addView(rowCard("₿", Ui.WARN_BG, "Crypto Learning Chapters",
                "Week 1 से Week 8 तक · 30 lectures · आवाज़ के साथ सीखें",
                () -> { tab = "crypto"; cryptoWeek = null; render(); }));

        content.addView(Ui.spacer(this, 10));
        content.addView(Ui.text(this, "Bas itna hi — baaki sab apne section me hai.",
                15, Ui.MUT, false));

        // Zaroori raste neeche (mockup ke neeche, bheed nahi)
        content.addView(Ui.spacer(this, 18));
        if (profileDone()) {
            content.addView(rowCard("🎓", Ui.SOFT,
                    profile.optString("course") + " • Semester " + profile.optInt("semester"),
                    profile.optString("college") + "  ·  Badalne ke liye dabayen",
                    () -> startOnboard(true)));
        }
        String detSub = profile.optString("name").isEmpty()
                ? "Document dalen, aapki details khud save ho jayengi"
                : profile.optString("name") + " · Roll " + profile.optString("rollNumber", "—");
        content.addView(rowCard("🪪", Ui.GREEN_BG, "Meri Details", detSub, this::showDetails));
        String gEmail = api.googleEmail();
        content.addView(rowCard("🔐", Ui.SOFT,
                gEmail.isEmpty() ? "Google login joden" : "Google account bandha hai",
                gEmail.isEmpty()
                        ? "Login jodne se data aapke Google account se bandh jayega"
                        : gEmail + "  ·  Logout ke liye dabayen",
                gEmail.isEmpty() ? this::googleLogin : this::logout));
        if (isAdmin) {
            content.addView(rowCard("🛠️", Ui.WARN_BG, "Admin Panel",
                    "Website checking, logs, UPI scanner aur payment orders",
                    this::showAdmin));
        }
    }

    private void courseView() {
        JSONObject p = lecProg();
        if (subject == null) {
            if ((!profile.optString("course").isEmpty() && !"B.Sc".equals(profile.optString("course")))
                    || (profile.optInt("semester", 1) != 1)) {
                content.addView(Ui.banner(this,
                        "📚 Aap " + profile.optString("course") + " Semester " + profile.optInt("semester")
                                + " me hain. Uske lectures jald aayenge — abhi sirf B.Sc Semester 1 (Botany + Physics) ke lectures hain, wo neeche dekh sakte hain.",
                        Ui.WARN_BG, Ui.AMBER));
            }
            // Chips sirf current semester tak (mockup rule)
            LinearLayout chips = Ui.row(this);
            int cur = currentSemester();
            for (int n = 1; n <= cur; n++) {
                final int sem = n;
                Button chip = new Button(this);
                chip.setText("Sem " + n);
                chip.setAllCaps(false);
                chip.setTextSize(15);
                chip.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                boolean on = n == cur;
                chip.setTextColor(on ? Color.WHITE : Ui.MUT);
                chip.setBackground(on ? Ui.round(Ui.BLUE, 28, this)
                        : Ui.roundStroke(Ui.GLASS, Ui.LINE, 28, this));
                if (n != 1) chip.setOnClickListener(v ->
                        toast("Semester " + sem + " ka course baad me aayega."));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        0, Ui.dp(this, 52), 1f);
                lp.setMargins(0, Ui.dp(this, 6), Ui.dp(this, 10), Ui.dp(this, 10));
                chips.addView(chip, lp);
            }
            content.addView(chips);

            JSONArray subjects = course == null ? null : course.optJSONArray("subjects");
            JSONObject nextLec = null;
            if (subjects != null) for (int i = 0; i < subjects.length(); i++) {
                String subj = subjects.optString(i);
                List<JSONObject> ls = new ArrayList<>();
                for (JSONObject l : lectures()) if (subj.equals(l.optString("subject"))) ls.add(l);
                int d = 0;
                for (JSONObject l : ls) {
                    JSONObject lp = p.optJSONObject(l.optString("id"));
                    if (lp != null && lp.optBoolean("done")) d++;
                    else if (nextLec == null) nextLec = l;
                }
                int pct = ls.isEmpty() ? 0 : d * 100 / ls.size();
                boolean bot = subj.startsWith("Botany");
                LinearLayout card = Ui.card(this);
                LinearLayout row = Ui.row(this);
                TextView av = Ui.text(this, bot ? "B" : "P", 26,
                        Color.parseColor("#06281A"), true);
                av.setGravity(Gravity.CENTER);
                av.setBackground(Ui.round(bot ? Ui.GREEN
                        : Color.parseColor("#38BDF8"), 34, this));
                LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(Ui.dp(this, 68), Ui.dp(this, 68));
                alp.setMargins(0, 0, Ui.dp(this, 16), 0);
                av.setLayoutParams(alp);
                row.addView(av);
                LinearLayout mid = Ui.col(this);
                mid.addView(Ui.text(this, subj.split(" ")[0], 27, Color.WHITE, true));
                mid.addView(Ui.text(this, bot ? "MJC-1 · Phycology" : "MIC-1 · Mechanics",
                        15, Ui.MUT, false));
                mid.addView(Ui.text(this, ls.size() + " lectures", 14, Ui.MUT, false));
                mid.setLayoutParams(Ui.weight());
                row.addView(mid);
                card.addView(row);
                card.addView(progressBar(pct, bot ? Ui.GREEN : Color.parseColor("#38BDF8")));
                TextView pctT = Ui.text(this, pct + "%", 15, Ui.MUT, true);
                pctT.setGravity(Gravity.END);
                card.addView(pctT);
                card.setOnClickListener(v -> { subject = subj; render(); });
                content.addView(card);
            }
            LinearLayout cont = Ui.card(this);
            cont.addView(Ui.text(this, "Continue karen  >", 21, Color.WHITE, true));
            cont.addView(Ui.text(this, nextLec == null
                    ? "Saare lectures complete ho gaye hain"
                    : nextLec.optString("subject").split(" ")[0] + " Lecture "
                        + nextLec.optInt("n") + " se aage", 15, Ui.MUT, false));
            final JSONObject nx = nextLec;
            cont.setOnClickListener(v -> {
                if (nx != null) playLecture(nx);
                else toast("Saare lectures complete ho gaye hain 🎉");
            });
            content.addView(cont);
            return;
        }
        content.addView(backBtn("← Subject", () -> { subject = null; render(); }));
        content.addView(Ui.text(this, subject, 22, Color.WHITE, true));
        String lastUnit = "";
        for (JSONObject l : lectures()) {
            if (!subject.equals(l.optString("subject"))) continue;
            if (!l.optString("unit").equals(lastUnit)) {
                lastUnit = l.optString("unit");
                content.addView(Ui.text(this, lastUnit, 17, Color.WHITE, true));
            }
            JSONObject lp = p.optJSONObject(l.optString("id"));
            boolean done = lp != null && lp.optBoolean("done");
            final JSONObject lec = l;
            content.addView(rowCard(done ? "✓" : "▶", done ? Ui.GREEN_BG : Ui.SOFT,
                    "Lecture " + l.optInt("n") + ": " + l.optString("title"),
                    fmtDur(l.optInt("durationSec")) + " min" + (done ? " · Complete" : ""),
                    () -> playLecture(lec)));
        }
    }

    private void stopVideo() {
        if (videoView != null) {
            try { saveVideoPos(); videoView.stopPlayback(); } catch (Exception ignored) {}
            videoView = null;
        }
    }

    private void saveVideoPos() {
        if (videoView == null || currentLecture == null) return;
        try {
            int pos = videoView.getCurrentPosition();
            int dur = videoView.getDuration();
            JSONObject p = lecProg();
            String id = currentLecture.optString("id");
            JSONObject lp = p.optJSONObject(id);
            if (lp == null) lp = new JSONObject();
            lp.put("t", pos / 1000);
            if (dur > 0 && pos >= dur * 0.95) lp.put("done", true);
            p.put(id, lp);
            saveLecProg(p);
        } catch (Exception ignored) {}
    }

    // Lecture player ki haalat screen par dikhao: pehle video chup-chaap
    // kaali screen par atka rehta tha — na loading, na error, na retry.
    // Ab load hote waqt status dikhta hai, error par tap karke retry hota
    // hai, aur 30 second me taiyaar na ho to ek baar khud dobara koshish.
    private void attachPlayerStatus(final String url, final TextView status,
                                    final MediaController mc, final int resumeSec,
                                    final Runnable onComplete) {
        final LectureVideoView vv = videoView;
        final boolean[] prepared = {false};
        final boolean[] retried = {false};
        status.setText("⏳ Video load ho raha hai… internet slow ho to thoda ruko.");
        status.setVisibility(View.VISIBLE);
        vv.setOnPreparedListener(mp -> {
            prepared[0] = true;
            status.setVisibility(View.GONE);
            if (resumeSec > 5) vv.seekTo(resumeSec * 1000);
            vv.start();
            try { mc.show(3000); } catch (Exception ignored) {}
        });
        vv.setOnInfoListener((mp, what, extra) -> {
            if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START) {
                status.setText("⏳ Video ruk raha hai, load ho raha hai…");
                status.setVisibility(View.VISIBLE);
            } else if (what == MediaPlayer.MEDIA_INFO_BUFFERING_END
                    || what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                status.setVisibility(View.GONE);
            }
            return true;
        });
        vv.setOnCompletionListener(mp -> { if (onComplete != null) onComplete.run(); });
        vv.setOnErrorListener((mp, what, extra) -> {
            prepared[0] = false;
            status.setText("⚠️ Video nahi chala. Internet check karke yahan tap karo, dobara chalega.");
            status.setVisibility(View.VISIBLE);
            return true;
        });
        status.setOnClickListener(v -> {
            status.setText("⏳ Video dobara load ho raha hai…");
            try { vv.stopPlayback(); } catch (Exception ignored) {}
            vv.setVideoURI(Uri.parse(url));
        });
        ui.postDelayed(() -> {
            if (videoView == vv && !prepared[0] && !retried[0]) {
                retried[0] = true;
                status.setText("⏳ Video der se load ho raha hai, dobara koshish kar raha hu…");
                status.setVisibility(View.VISIBLE);
                try { vv.stopPlayback(); } catch (Exception ignored) {}
                vv.setVideoURI(Uri.parse(url));
            }
        }, 30000);
    }

    private void playLecture(JSONObject lec) {
        currentLecture = lec;
        subject = lec.optString("subject");
        screen = "lecture";
        clearContent();
        content.addView(backBtn("← Lectures", () -> {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
            landscape = false;
            screen = "main"; tab = "course"; render();
        }));
        content.addView(Ui.text(this, "Lecture " + lec.optInt("n") + ": " + lec.optString("title"),
                19, Ui.NAVY, true));
        videoView = new LectureVideoView(this);
        videoView.setBackgroundColor(Color.BLACK);
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 220));
        vlp.setMargins(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
        videoView.setLayoutParams(vlp);
        MediaController mc = new MediaController(this);
        mc.setAnchorView(videoView);
        videoView.setMediaController(mc);
        videoView.setVideoURI(Uri.parse(lec.optString("video")));
        JSONObject lp = lecProg().optJSONObject(lec.optString("id"));
        final int resumeSec = lp == null ? 0 : lp.optInt("t", 0);
        TextView vStatus = Ui.text(this, "", 14, Ui.MUT, false);
        attachPlayerStatus(lec.optString("video"), vStatus, mc, resumeSec, () -> {
            try {
                JSONObject p = lecProg();
                JSONObject o = p.optJSONObject(lec.optString("id"));
                if (o == null) o = new JSONObject();
                o.put("done", true);
                p.put(lec.optString("id"), o);
                saveLecProg(p);
            } catch (Exception ignored) {}
            toast("Lecture complete ho gaya hai ✓");
        });
        content.addView(videoView);
        content.addView(vStatus);
        content.addView(Ui.text(this, lec.optString("subject") + " · " + lec.optString("unit")
                + " · " + fmtDur(lec.optInt("durationSec")) + " min", 13, Ui.MUT, false));
        Button fs = Ui.button(this, landscape ? "Chhoti screen karen" : "Poori screen (landscape) karen", false);
        fs.setOnClickListener(v -> {
            landscape = !landscape;
            setRequestedOrientation(landscape
                    ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
            fs.setText(landscape ? "Chhoti screen karen" : "Poori screen (landscape) karen");
        });
        content.addView(fs);
        Button notes = Ui.button(this, "📄 Notes PDF download karen", false);
        notes.setOnClickListener(v -> openUrl(lec.optString("notes")));
        content.addView(notes);
        // Progress beech-beech me save hota rahe
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                if (videoView != null && "lecture".equals(screen)) {
                    saveVideoPos();
                    ui.postDelayed(this, 5000);
                }
            }
        }, 5000);
    }

    private void openUrl(String url) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
        catch (Exception e) { toast("Link nahi khula."); }
    }

    // ---------- Crypto Learning Chapters ----------
    private static final String[] CRYPTO_WEEKS = {
            "नींव", "Chart की भाषा", "Risk — सबसे ज़रूरी", "Strategy 1",
            "Strategy 2", "Funded account की तैयारी", "Demo challenge practice", "फ़ैसला"};

    // Lecture videos server (GitHub crypto-videos branch) par rehte hain.
    // App manifest.json se list/video URL uthata hai — naya lecture server par
    // upload karne se app me dikhega, naya APK nahi chahiye.
    private static final String CRYPTO_MANIFEST_URL =
            "https://raw.githubusercontent.com/jackwatson7070-pixel/jpu-student-app/crypto-videos/manifest.json";
    private boolean cryptoManifestTried = false;

    private JSONArray cryptoChapters() {
        if (cryptoData != null) return cryptoData;
        try (InputStream in = getAssets().open("crypto.json")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192]; int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            cryptoData = new JSONArray(out.toString("UTF-8"));
        } catch (Exception e) { cryptoData = new JSONArray(); }
        // Cache kiya hua server manifest turant lagao, phir background me fresh lao
        try {
            String cached = api.prefs().getString("cryptoManifest", "");
            if (!cached.isEmpty()) mergeCryptoManifest(new JSONObject(cached));
        } catch (Exception ignored) {}
        refreshCryptoManifest();
        return cryptoData;
    }

    private void mergeCryptoManifest(JSONObject manifest) {
        try {
            JSONArray list = manifest.optJSONArray("chapters");
            if (list == null) return;
            for (int i = 0; i < list.length(); i++) {
                JSONObject m = list.optJSONObject(i);
                JSONObject found = null;
                for (int j = 0; j < cryptoData.length(); j++)
                    if (cryptoData.optJSONObject(j).optInt("n") == m.optInt("n"))
                        found = cryptoData.optJSONObject(j);
                if (found == null) { found = new JSONObject(); cryptoData.put(found); }
                found.put("n", m.optInt("n"));
                if (m.has("week")) found.put("week", m.optInt("week"));
                if (!m.optString("title").isEmpty()) found.put("title", m.optString("title"));
                if (m.has("durationSec")) found.put("durationSec", m.optInt("durationSec"));
                if (!m.optString("video").isEmpty()) {
                    // Purana cached manifest raw.githubusercontent wala URL
                    // de sakta hai (wahi black screen ki jad thi) — use
                    // Botany jaisi Release hosting par badal do.
                    String v = m.optString("video").replace(
                        "https://raw.githubusercontent.com/jackwatson7070-pixel/jpu-student-app/crypto-videos/",
                        "https://github.com/jackwatson7070-pixel/jpu-student-app/releases/download/crypto-videos-v1/");
                    found.put("video", v);
                }
            }
        } catch (Exception ignored) {}
    }

    private void refreshCryptoManifest() {
        if (cryptoManifestTried) return;
        cryptoManifestTried = true;
        async(() -> {
            java.net.HttpURLConnection conn = (java.net.HttpURLConnection)
                    new java.net.URL(CRYPTO_MANIFEST_URL).openConnection();
            conn.setConnectTimeout(8000); conn.setReadTimeout(8000);
            try (InputStream in = conn.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192]; int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                String body = out.toString("UTF-8");
                JSONObject manifest = new JSONObject(body);
                api.prefs().edit().putString("cryptoManifest", body).apply();
                ui.post(() -> {
                    mergeCryptoManifest(manifest);
                    if ("main".equals(screen) && "crypto".equals(tab)) render();
                });
            }
        }, null);
    }

    private JSONObject cryptoProg() {
        try { return new JSONObject(api.prefs().getString("cryptoProg", "{}")); }
        catch (Exception e) { return new JSONObject(); }
    }

    private void saveCryptoProg(JSONObject p) {
        api.prefs().edit().putString("cryptoProg", p.toString()).apply();
    }

    private boolean cryptoDone(int n) {
        JSONObject o = cryptoProg().optJSONObject(String.valueOf(n));
        return o != null && o.optBoolean("done");
    }

    private void cryptoView() {
        JSONArray all = cryptoChapters();
        if (all.length() == 0) {
            content.addView(Ui.banner(this,
                    "Crypto lectures इस version में नहीं मिले। कृपया app update करें।",
                    Ui.WARN_BG, Ui.AMBER));
            return;
        }
        if (cryptoWeek == null) {
            int done = 0;
            for (int i = 0; i < all.length(); i++)
                if (cryptoDone(all.optJSONObject(i).optInt("n"))) done++;
            content.addView(Ui.text(this, "Crypto Learning Chapters", 28, Color.WHITE, true));
            content.addView(Ui.text(this,
                    "आप 2 महीने में basic सीखेंगे — रोज़ 1 video lecture देखें, फिर practice करें। "
                    + "कोई भी lecture मुनाफ़े की guarantee नहीं देता; असली पैसा demo practice के बाद ही।",
                    15, Ui.MUT, false));
            content.addView(Ui.spacer(this, 6));
            LinearLayout prog = Ui.card(this);
            prog.addView(Ui.text(this, done + " / " + all.length() + " lectures complete",
                    18, Color.WHITE, true));
            prog.addView(progressBar(all.length() == 0 ? 0 : done * 100 / all.length(), Ui.AMBER));
            content.addView(prog);
            content.addView(Ui.spacer(this, 8));
            // Week 1..8 boxes, 2 per row
            for (int w = 1; w <= 8; w += 2) {
                LinearLayout row = Ui.row(this);
                for (int k = 0; k < 2; k++) {
                    final int week = w + k;
                    int total = 0, d = 0;
                    for (int i = 0; i < all.length(); i++) {
                        JSONObject c = all.optJSONObject(i);
                        if (c.optInt("week") == week) {
                            total++;
                            if (cryptoDone(c.optInt("n"))) d++;
                        }
                    }
                    LinearLayout box = Ui.card(this);
                    TextView num = Ui.text(this, "Week " + week, 13, Ui.AMBER, true);
                    box.addView(num);
                    box.addView(Ui.text(this, CRYPTO_WEEKS[week - 1], 19, Color.WHITE, true));
                    box.addView(Ui.spacer(this, 6));
                    box.addView(Ui.text(this, total + " lectures"
                            + (d > 0 ? " · " + d + " complete ✓" : ""), 14, Ui.MUT, false));
                    box.addView(progressBar(total == 0 ? 0 : d * 100 / total, Ui.AMBER));
                    box.setLayoutParams(new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                    box.setOnClickListener(v -> { cryptoWeek = week; render(); });
                    row.addView(box);
                    if (k == 0) {
                        View gap = new View(this);
                        gap.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 12), 1));
                        row.addView(gap);
                    }
                }
                content.addView(row);
            }
            content.addView(Ui.spacer(this, 10));
            content.addView(Ui.banner(this,
                    "💬 किसी lecture में doubt हो तो chat में chapter number बताकर पूछें — "
                    + "जैसे \"Chapter 9 में 1% rule समझ नहीं आया\"।",
                    Ui.SOFT, Ui.INK));
            return;
        }
        // Ek week ke lectures
        content.addView(backBtn("← Week 1–8", () -> { cryptoWeek = null; render(); }));
        content.addView(Ui.text(this, "Week " + cryptoWeek + " — " + CRYPTO_WEEKS[cryptoWeek - 1],
                24, Color.WHITE, true));
        content.addView(Ui.text(this, "Lecture पर दबाएँ, lecture शुरू हो जाएगा।",
                14, Ui.MUT, false));
        content.addView(Ui.spacer(this, 8));
        for (int i = 0; i < all.length(); i++) {
            final JSONObject c = all.optJSONObject(i);
            if (c.optInt("week") != cryptoWeek) continue;
            boolean done = cryptoDone(c.optInt("n"));
            content.addView(rowCard(done ? "✓" : "▶", done ? Ui.GREEN_BG : Ui.WARN_BG,
                    "Lecture " + c.optInt("n") + ": " + c.optString("title"),
                    (c.optInt("durationSec") > 0
                            ? fmtDur(c.optInt("durationSec")) + " minute · video lecture"
                            : "करीब " + c.optInt("minutes", 6) + " minute · video lecture")
                            + (done ? " · Complete" : ""),
                    () -> playCryptoLecture(c)));
        }
    }

    private void playCryptoLecture(JSONObject c) {
        cryptoChapter = c;
        cryptoWeek = c.optInt("week");
        screen = "cryptoLecture";
        clearContent();
        setHeader("Crypto Learning Chapters",
                "Week " + c.optInt("week") + " · Lecture " + c.optInt("n"), true);
        content.addView(backBtn("← Lectures", () -> {
            stopCryptoSpeech();
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
            landscape = false;
            screen = "main"; tab = "crypto"; render();
        }));
        content.addView(Ui.text(this, "Lecture " + c.optInt("n") + ": " + c.optString("title"),
                23, Color.WHITE, true));
        content.addView(Ui.text(this, "Week " + c.optInt("week") + " — "
                + CRYPTO_WEEKS[c.optInt("week") - 1] + " · करीब "
                + c.optInt("minutes", 6) + " minute", 14, Ui.MUT, false));
        content.addView(Ui.spacer(this, 8));

        cryptoParaTexts.clear();
        cryptoParaViews.clear();
        JSONArray secs = c.optJSONArray("sections");
        // Video lecture (Botany jaisa): server se stream hota hai
        String videoUrl = c.optString("video");
        if (!videoUrl.isEmpty()) {
            videoView = new LectureVideoView(this);
            videoView.setBackgroundColor(Color.BLACK);
            LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 220));
            vlp.setMargins(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
            videoView.setLayoutParams(vlp);
            MediaController mc = new MediaController(this);
            mc.setAnchorView(videoView);
            videoView.setMediaController(mc);
            videoView.setVideoURI(Uri.parse(videoUrl));
            JSONObject savedV = cryptoProg().optJSONObject(String.valueOf(c.optInt("n")));
            final int resumeSec = savedV == null ? 0 : savedV.optInt("t", 0);
            TextView vStatus = Ui.text(this, "", 14, Ui.MUT, false);
            attachPlayerStatus(videoUrl, vStatus, mc, resumeSec, () -> {
                markCryptoDone(c.optInt("n"));
                toast("Lecture complete हो गया है ✓");
            });
            content.addView(videoView);
            content.addView(vStatus);
            Button fs = Ui.button(this, landscape ? "छोटी screen करें" : "पूरी screen (landscape) करें", false);
            fs.setOnClickListener(v -> {
                landscape = !landscape;
                setRequestedOrientation(landscape
                        ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                        : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
                fs.setText(landscape ? "छोटी screen करें" : "पूरी screen (landscape) करें");
            });
            content.addView(fs);
            ui.postDelayed(new Runnable() {
                @Override public void run() {
                    if (videoView != null && "cryptoLecture".equals(screen)) {
                        saveCryptoVideoPos();
                        ui.postDelayed(this, 5000);
                    }
                }
            }, 5000);
        } else {
            content.addView(Ui.banner(this,
                    "इस lecture का video server पर तैयार हो रहा है। "
                    + "तब तक नीचे लिखा lecture पढ़कर सीख सकते हैं।", Ui.WARN_BG, Ui.AMBER));
        }
        content.addView(Ui.text(this, "📄 Lecture के notes", 18, Color.WHITE, true));

        if (secs != null) for (int i = 0; i < secs.length(); i++) {
            JSONObject sec = secs.optJSONObject(i);
            LinearLayout card = Ui.card(this);
            card.addView(Ui.text(this, sec.optString("h"), 18, Ui.AMBER, true));
            TextView body = Ui.text(this, sec.optString("t"), 16, Ui.INK, false);
            body.setLineSpacing(0, 1.3f);
            card.addView(body);
            content.addView(card);
            cryptoParaTexts.add(sec.optString("h") + "। " + sec.optString("t"));
            cryptoParaViews.add(body);
        }
        if (cryptoPara >= cryptoParaTexts.size()) cryptoPara = 0;

        JSONArray kp = c.optJSONArray("keyPoints");
        if (kp != null && kp.length() > 0) {
            LinearLayout card = Ui.card(this);
            card.addView(Ui.text(this, "📌 याद रखने की बातें", 18, Ui.LIME, true));
            for (int i = 0; i < kp.length(); i++)
                card.addView(Ui.text(this, "•  " + kp.optString(i), 15, Ui.INK, false));
            content.addView(card);
        }
        JSONArray qs = c.optJSONArray("questions");
        if (qs != null && qs.length() > 0) {
            LinearLayout card = Ui.card(this);
            card.addView(Ui.text(this, "✏️ अपने आप से पूछें", 18, Ui.CYAN, true));
            for (int i = 0; i < qs.length(); i++)
                card.addView(Ui.text(this, (i + 1) + ". " + qs.optString(i), 15, Ui.INK, false));
            card.addView(Ui.spacer(this, 6));
            card.addView(Ui.text(this,
                    "जवाब न आए तो chat में chapter number बताकर doubt पूछें।",
                    14, Ui.MUT, false));
            content.addView(card);
        }
        Button doneBtn = Ui.button(this,
                cryptoDone(c.optInt("n")) ? "✓  Lecture complete है" : "✓  Lecture complete करें", false);
        doneBtn.setOnClickListener(v -> {
            markCryptoDone(c.optInt("n"));
            doneBtn.setText("✓  Lecture complete है");
            toast("Lecture " + c.optInt("n") + " complete हो गया है ✓");
        });
        content.addView(doneBtn);
        JSONObject next = null;
        JSONArray all = cryptoChapters();
        for (int i = 0; i < all.length(); i++)
            if (all.optJSONObject(i).optInt("n") == c.optInt("n") + 1) next = all.optJSONObject(i);
        if (next != null) {
            final JSONObject nx = next;
            Button nextBtn = Ui.button(this,
                    "अगला lecture: " + nx.optInt("n") + " — " + nx.optString("title") + "  ›", true);
            nextBtn.setOnClickListener(v -> { stopCryptoSpeech(); playCryptoLecture(nx); });
            content.addView(nextBtn);
        }
    }

    private void markCryptoDone(int n) {
        try {
            JSONObject p = cryptoProg();
            JSONObject o = p.optJSONObject(String.valueOf(n));
            if (o == null) o = new JSONObject();
            o.put("done", true);
            p.put(String.valueOf(n), o);
            saveCryptoProg(p);
        } catch (Exception ignored) {}
    }

    private void saveCryptoVideoPos() {
        if (videoView == null || cryptoChapter == null) return;
        try {
            int pos = videoView.getCurrentPosition();
            int dur = videoView.getDuration();
            JSONObject p = cryptoProg();
            String id = String.valueOf(cryptoChapter.optInt("n"));
            JSONObject o = p.optJSONObject(id);
            if (o == null) o = new JSONObject();
            o.put("t", pos / 1000);
            if (dur > 0 && pos >= dur * 0.95) o.put("done", true);
            p.put(id, o);
            saveCryptoProg(p);
        } catch (Exception ignored) {}
    }

    private void stopCryptoSpeech() {
        cryptoPlaying = false;
        if (tts != null) { try { tts.stop(); } catch (Exception ignored) {} }
        for (TextView tv : cryptoParaViews) tv.setBackground(null);
    }

    private void speakCryptoFrom(int idx) {
        if (cryptoChapter == null || cryptoParaTexts.isEmpty()) return;
        if (idx >= cryptoParaTexts.size()) idx = 0;
        cryptoPara = idx;
        if (tts == null) {
            toast("आवाज़ तैयार हो रही है…");
            tts = new TextToSpeech(this, status -> {
                if (status == TextToSpeech.SUCCESS) {
                    int r = tts.setLanguage(new Locale("hi", "IN"));
                    if (r == TextToSpeech.LANG_MISSING_DATA
                            || r == TextToSpeech.LANG_NOT_SUPPORTED)
                        tts.setLanguage(new Locale("en", "IN"));
                    tts.setSpeechRate(0.92f);
                    tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                        @Override public void onStart(String id) {}
                        @Override public void onError(String id) {
                            ui.post(() -> {
                                cryptoPlaying = false;
                                if (cryptoPlayBtn != null) cryptoPlayBtn.setText("▶  Lecture सुनें");
                                toast("आवाज़ नहीं आई। कृपया phone की आवाज़ (TTS) setting जाँचें, "
                                        + "या नीचे पढ़कर सीखें।");
                            });
                        }
                        @Override public void onDone(String id) {
                            ui.post(() -> {
                                if (!cryptoPlaying || cryptoChapter == null) return;
                                int nxt = cryptoPara + 1;
                                try {
                                    JSONObject p = cryptoProg();
                                    JSONObject o = p.optJSONObject(
                                            String.valueOf(cryptoChapter.optInt("n")));
                                    if (o == null) o = new JSONObject();
                                    o.put("para", nxt);
                                    if (nxt >= cryptoParaTexts.size()) o.put("done", true);
                                    p.put(String.valueOf(cryptoChapter.optInt("n")), o);
                                    saveCryptoProg(p);
                                } catch (Exception ignored) {}
                                if (nxt < cryptoParaTexts.size()) speakCryptoFrom(nxt);
                                else {
                                    cryptoPlaying = false;
                                    cryptoPara = 0;
                                    for (TextView tv : cryptoParaViews) tv.setBackground(null);
                                    if (cryptoPlayBtn != null)
                                        cryptoPlayBtn.setText("▶  फिर से सुनें");
                                    toast("Lecture complete हो गया है ✓");
                                }
                            });
                        }
                    });
                    ttsReady = true;
                    ui.post(() -> speakCryptoFrom(cryptoPara));
                } else {
                    ui.post(() -> toast("इस phone में आवाज़ (TTS) नहीं मिली। "
                            + "कृपया नीचे पढ़कर सीखें।"));
                }
            });
            return;
        }
        if (!ttsReady) { toast("आवाज़ तैयार हो रही है…"); return; }
        cryptoPlaying = true;
        if (cryptoPlayBtn != null) cryptoPlayBtn.setText("⏸  रोकें");
        for (int i = 0; i < cryptoParaViews.size(); i++)
            cryptoParaViews.get(i).setBackground(i == idx
                    ? Ui.round(Ui.SOFT, 12, this) : null);
        if (idx < cryptoParaViews.size()) {
            final TextView tv = cryptoParaViews.get(idx);
            tv.post(() -> {
                int[] loc = new int[2];
                tv.getLocationOnScreen(loc);
                int[] cloc = new int[2];
                content.getLocationOnScreen(cloc);
                scroll.smoothScrollTo(0, Math.max(0, loc[1] - cloc[1] - Ui.dp(this, 120)));
            });
        }
        tts.speak(cryptoParaTexts.get(idx), TextToSpeech.QUEUE_FLUSH, null,
                "crypto-" + cryptoChapter.optInt("n") + "-" + idx);
    }

    // ---------- Documents ----------
    private void docsView() {
        if (folder == null) {
            EditText q = Ui.input(this, "Document dhundhen...", "");
            content.addView(q);
            LinearLayout searchOut = Ui.col(this);
            content.addView(searchOut);
            q.addTextChangedListener(new android.text.TextWatcher() {
                public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
                public void onTextChanged(CharSequence s, int a, int b, int c) {}
                public void afterTextChanged(android.text.Editable e) {
                    searchOut.removeAllViews();
                    String query = e.toString().trim().toLowerCase(Locale.US);
                    if (query.isEmpty()) return;
                    int found = 0;
                    for (JSONObject d : docs) {
                        if (d.toString().toLowerCase(Locale.US).contains(query)) {
                            searchOut.addView(docRow(d));
                            found++;
                        }
                    }
                    if (found == 0) searchOut.addView(Ui.text(MainActivity.this,
                            "Kuch nahi mila.", 13, Ui.MUT, false));
                }
            });
            // Semester box sirf current semester tak + Personal (mockup rule)
            int[] folderColors = {Ui.CYAN, Ui.PURPLE, Ui.LIME, Ui.PINK,
                    Ui.AMBER, Ui.GREEN, Color.parseColor("#38BDF8"), Ui.PURPLE};
            int cur = currentSemester();
            for (int sem = 1; sem <= cur; sem++) {
                final int fs = sem;
                int count = 0;
                for (JSONObject d : docs)
                    if (!d.isNull("semester") && d.optInt("semester") == sem) count++;
                LinearLayout card = Ui.card(this);
                LinearLayout row = Ui.row(this);
                TextView icon = Ui.text(this, "🗂", 30, Color.parseColor("#0B1530"), false);
                icon.setGravity(Gravity.CENTER);
                icon.setBackground(Ui.round(folderColors[(sem - 1) % folderColors.length], 20, this));
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(Ui.dp(this, 74), Ui.dp(this, 74));
                ilp.setMargins(0, 0, Ui.dp(this, 16), 0);
                icon.setLayoutParams(ilp);
                row.addView(icon);
                LinearLayout mid = Ui.col(this);
                mid.addView(Ui.text(this, "Semester " + sem, 23, Color.WHITE, true));
                String sub = count > 0 ? count + " documents"
                        : (sem == cur ? "Abhi chal raha hai" : "Marksheet · Admit card");
                mid.addView(Ui.text(this, sub, 15, Ui.MUT, false));
                mid.setLayoutParams(Ui.weight());
                row.addView(mid);
                row.addView(Ui.text(this, ">", 24, Ui.MUT, true));
                card.addView(row);
                card.setOnClickListener(v -> { folder = String.valueOf(fs); render(); });
                content.addView(card);
            }
            int personal = 0;
            for (JSONObject d : docs) if ("personal".equals(d.optString("section"))) personal++;
            LinearLayout pcard = Ui.card(this);
            LinearLayout prow = Ui.row(this);
            TextView picon = Ui.text(this, "🗂", 30, Color.parseColor("#0B1530"), false);
            picon.setGravity(Gravity.CENTER);
            picon.setBackground(Ui.round(Ui.PINK, 20, this));
            LinearLayout.LayoutParams pilp = new LinearLayout.LayoutParams(Ui.dp(this, 74), Ui.dp(this, 74));
            pilp.setMargins(0, 0, Ui.dp(this, 16), 0);
            picon.setLayoutParams(pilp);
            prow.addView(picon);
            LinearLayout pmid = Ui.col(this);
            pmid.addView(Ui.text(this, "Personal", 23, Color.WHITE, true));
            pmid.addView(Ui.text(this, personal > 0
                    ? personal + " documents" : "Aadhaar · Photo · Sign", 15, Ui.MUT, false));
            pmid.setLayoutParams(Ui.weight());
            prow.addView(pmid);
            prow.addView(Ui.text(this, ">", 24, Ui.MUT, true));
            pcard.addView(prow);
            pcard.setOnClickListener(v -> { folder = "personal"; render(); });
            content.addView(pcard);

            LinearLayout up = Ui.row(this);
            Button cam = Ui.button(this, "Photo\nkhinchen", true);
            cam.setTextSize(19);
            cam.setLayoutParams(new LinearLayout.LayoutParams(0, Ui.dp(this, 78), 1f));
            cam.setOnClickListener(v -> { slipSemester = null; openCamera(); });
            Button gal = Ui.button(this, "Upload\nkaren", false);
            gal.setTextSize(19);
            LinearLayout.LayoutParams glp2 = new LinearLayout.LayoutParams(0, Ui.dp(this, 78), 1f);
            glp2.setMargins(Ui.dp(this, 14), 0, 0, 0);
            gal.setLayoutParams(glp2);
            gal.setOnClickListener(v -> { slipSemester = null; openGallery(REQ_GALLERY); });
            up.addView(cam);
            up.addView(gal);
            content.addView(up);
            content.addView(Ui.spacer(this, 12));
            content.addView(Ui.text(this,
                    "Photo khinchte hi document khud crop hokar sahi folder me save ho jayega.",
                    15, Ui.MUT, false));
            content.addView(Ui.spacer(this, 14));
            content.addView(rowCard("📝", Ui.SOFT, "Exam Form Helper",
                    "App form bharega — save, paisa, submit, print", this::showHelper));
            return;
        }
        content.addView(backBtn("← Folders", () -> { folder = null; render(); }));
        content.addView(Ui.text(this,
                "personal".equals(folder) ? "Personal Details" : "Semester " + folder,
                20, Ui.NAVY, true));
        Button add = Ui.button(this, "+ Document dalen", true);
        add.setOnClickListener(v -> uploadChoice());
        content.addView(add);
        int shown = 0;
        for (JSONObject d : docs) {
            boolean in = "personal".equals(folder)
                    ? "personal".equals(d.optString("section"))
                    : !d.isNull("semester") && folder.equals(String.valueOf(d.optInt("semester")));
            if (in) { content.addView(docRow(d)); shown++; }
        }
        if (shown == 0) content.addView(Ui.text(this,
                "Abhi koi document nahi hai. Upar wale button se photo upload karen.", 13, Ui.MUT, false));
    }

    private LinearLayout docRow(JSONObject d) {
        String sub = d.optString("docType")
                + (d.optString("session").isEmpty() ? "" : " · " + d.optString("session"))
                + (d.optString("rollNumber").isEmpty() ? "" : " · Roll " + d.optString("rollNumber"));
        JSONArray backs = d.optJSONArray("backPapers");
        if (backs != null && backs.length() > 0) sub += " · Back paper";
        boolean pdf = "application/pdf".equals(d.optString("mime"));
        return rowCard(pdf ? "📄" : "🖼️", Ui.SOFT, d.optString("title", "Document"), sub,
                () -> viewDoc(d));
    }

    private void uploadChoice() {
        new AlertDialog.Builder(this)
                .setTitle("Document dalen")
                .setMessage("Photo dalte hi app pehchanega ki kaun-sa document hai, semester padhega aur sahi folder me rakhega. Pehchan na ho paye to sirf kam detail maangi jayegi.")
                .setPositiveButton("📷 Photo khinchen", (dlg, w) -> { slipSemester = null; openCamera(); })
                .setNegativeButton("🖼️ Gallery se chunen", (dlg, w) -> { slipSemester = null; openGallery(REQ_GALLERY); })
                .setNeutralButton("Band karen", null)
                .show();
    }

    private void openCamera() {
        try {
            // ASLI BUG YAHI THA: photo MediaStore ke IS_PENDING item me
            // likhwai jati thi. Xiaomi/Redmi camera (khaaskar Document
            // mode) us pending item me photo likh hi nahi pata tha —
            // isliye photo document me aata hi nahi tha: na crop, na
            // save, na pehchan. Ab camera app ke apne cache file me
            // photo likhta hai (apna PhotoProvider + pakki grant).
            File dir = PhotoProvider.cameraDir(this);
            cameraFile = new File(dir, "jpu-doc-" + System.currentTimeMillis() + ".jpg");
            if (!cameraFile.exists()) cameraFile.createNewFile();
            cameraUri = PhotoProvider.uriFor(cameraFile);
            cameraHandled = false;
            // Camera khule rehne par kam RAM me app band ho jaye to bhi
            // photo ka rasta yaad rahe (onCreate me recovery hoti hai)
            api.prefs().edit()
                    .putString("cameraUri", cameraUri.toString())
                    .putString("cameraFile", cameraFile.getAbsolutePath())
                    .apply();
            Intent cam = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            cam.putExtra(MediaStore.EXTRA_OUTPUT, cameraUri);
            cam.setClipData(ClipData.newRawUri("jpu-doc", cameraUri));
            cam.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            try {
                for (ResolveInfo ri : getPackageManager().queryIntentActivities(cam, 0))
                    grantUriPermission(ri.activityInfo.packageName, cameraUri,
                            Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                                    | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {}
            startActivityForResult(cam, REQ_CAMERA);
        } catch (Exception e) {
            toast("Camera nahi khula. Kripya gallery se photo chunen.");
            openGallery(REQ_GALLERY);
        }
    }

    private void openGallery(int req) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "application/pdf"});
        try { startActivityForResult(i, req); }
        catch (Exception e) { toast("Gallery nahi khuli."); }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        try { onPicked(req, res, data); }
        catch (Throwable e) {
            toast(friendly(e));
            screen = "main"; tab = "docs"; render();
        }
    }

    private void onPicked(int req, int res, Intent data) {
        if (req == REQ_CAMERA) cameraHandled = true;
        long camSize = cameraFile != null && cameraFile.exists() ? cameraFile.length() : 0;
        if (res != RESULT_OK) {
            // Kuch camera (Document mode me khaaskar) photo save karke bhi
            // RESULT_CANCELED bhej dete hain — file me photo hai to use le
            // lo, photo gayab nahi hoga
            if (req == REQ_CAMERA && camSize > 8192) {
                res = RESULT_OK;
            } else {
                if (req == REQ_CAMERA) {
                    if (cameraFile != null) try { cameraFile.delete(); } catch (Exception ignored) {}
                    cameraFile = null; cameraUri = null;
                    api.prefs().edit().remove("cameraUri").remove("cameraFile").apply();
                }
                return;
            }
        }
        Uri uri = null;
        if (req == REQ_CAMERA) {
            if (camSize > 0 && cameraUri != null) uri = cameraUri;
            // Camera ne hamari file chhodkar apni jagah photo rakhi ho to
            // result wala Uri le lo — photo document me aana hi chahiye
            if (uri == null && data != null && data.getData() != null) uri = data.getData();
            if (uri == null && data != null && data.getExtras() != null
                    && data.getExtras().get("data") instanceof Bitmap) {
                uri = saveBitmapToMediaStore((Bitmap) data.getExtras().get("data"));
            }
            cameraFile = null; cameraUri = null;
            api.prefs().edit().remove("cameraUri").remove("cameraFile").apply();
        } else if (data != null) uri = data.getData();
        if (uri == null) {
            toast("Photo nahi mila. Kripya dobara photo khinchen, ya gallery se chunen.");
            screen = "main"; tab = "docs"; render();
            return;
        }
        final Uri picked = uri;
        if (req == REQ_SCANNER) {
            async(() -> {
                Bitmap bmp = decodeBounded(picked, 900);
                if (bmp == null) throw new Exception("Scanner photo nahi khula. Kripya dusri photo chunen.");
                byte[] bytes = jpegBytes(bmp, 88);
                bmp.recycle();
                JSONObject body = new JSONObject();
                body.put("dataUrl", Store.dataUrl("image/jpeg", bytes));
                flow = api.post("/api/scanner", body);
                syncManifest();
                saveFlowLocal();
                ui.post(() -> { toast("Scanner lag gaya hai ✓"); paymentDialog(); });
            }, null, e -> toast(friendly(e)));
            return;
        }
        if (req == REQ_PAYSHOT || req == REQ_RECEIPT) {
            async(() -> {
                String mime = getContentResolver().getType(picked);
                if (mime == null) mime = "image/jpeg";
                byte[] bytes;
                if (mime.startsWith("image/")) {
                    Bitmap bmp = decodeBounded(picked, 1280);
                    if (bmp == null) throw new Exception("Photo nahi khula. Kripya dusri photo chunen.");
                    bytes = jpegBytes(bmp, 82);
                    bmp.recycle();
                    mime = "image/jpeg";
                } else {
                    bytes = readUriLimited(picked, 15 * 1024 * 1024);
                }
                if (req == REQ_PAYSHOT) { payShotBytes = bytes; payShotMime = mime; }
                else { receiptBytes = bytes; receiptMime = mime; }
                ui.post(() -> {
                    toast("File chun li gayi hai ✓");
                    if (req == REQ_PAYSHOT && pendingReturnConfirm) {
                        pendingReturnConfirm = false;
                        paymentReturnDialog();
                    } else if ("form".equals(screen)) showFormFlow();
                });
            }, null, e -> toast(friendly(e)));
            return;
        }
        handlePicked(picked, req == REQ_SLIP ? slipSemester : null);
    }

    private long uriSize(Uri uri) {
        try (android.os.ParcelFileDescriptor fd = getContentResolver().openFileDescriptor(uri, "r")) {
            return fd == null ? 0 : fd.getStatSize();
        } catch (Exception e) { return 0; }
    }

    private void clearPending(Uri uri) {
        if (Build.VERSION.SDK_INT < 29) return;
        try {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Images.Media.IS_PENDING, 0);
            getContentResolver().update(uri, cv, null, null);
        } catch (Exception ignored) {}
    }

    private Uri saveBitmapToMediaStore(Bitmap bmp) {
        try {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Images.Media.DISPLAY_NAME, "jpu-doc-" + System.currentTimeMillis() + ".jpg");
            cv.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            if (Build.VERSION.SDK_INT >= 29)
                cv.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/JPUStudent");
            Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) return null;
            try (java.io.OutputStream os = getContentResolver().openOutputStream(uri)) {
                bmp.compress(Bitmap.CompressFormat.JPEG, 92, os);
            }
            return uri;
        } catch (Exception e) { return null; }
    }

    private byte[] readUriLimited(Uri uri, int maxBytes) throws Exception {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) throw new Exception("File nahi khuli. Kripya dobara prayas karen.");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192]; int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > maxBytes)
                    throw new Exception("File bahut badi hai. Kripya 15 MB se chhoti file chunen.");
            }
            return out.toByteArray();
        }
    }

    private void handlePicked(Uri uri, Integer forceSemester) {
        showLoading("Photo taiyaar ho raha hai…", "Paper cut aur saaf karke pehchan shuru hogi.");
        async(() -> {
            String mime = getContentResolver().getType(uri);
            if (mime == null) mime = "image/jpeg";
            if (!mime.startsWith("image/") && !"application/pdf".equals(mime))
                throw new Exception("Ye file type nahi chalegi. Kripya photo ya PDF chunen.");
            if ("application/pdf".equals(mime)) {
                pendingBytes = readUriLimited(uri, 15 * 1024 * 1024);
                pendingMime = mime;
                pendingMeta = new JSONObject();
                if (forceSemester != null) pendingMeta.put("docType", "Payment Slip");
                if (forceSemester != null) pendingMeta.put("semester", forceSemester.intValue());
                pendingMeta.put("title", "Document");
                ui.post(() -> confirmScreen(new JSONObject(), true, ""));
                return;
            }
            Bitmap bmp = decodeBounded(uri, 1280);
            if (bmp == null) throw new Exception("Photo nahi khula. Kripya dusri photo chunen.");
            Bitmap cropped = autoCrop(bmp);
            if (cropped != bmp) bmp.recycle();
            double blur = blurScore(cropped);
            Bitmap enhanced = enhance(cropped, blur);
            if (enhanced != cropped) cropped.recycle();
            pendingBytes = jpegBytes(enhanced, 82);
            pendingMime = "image/jpeg";
            pendingMeta = new JSONObject();
            if (forceSemester != null) pendingMeta.put("semester", forceSemester.intValue());
            Bitmap smallBmp = scaleTo(enhanced, 768);
            byte[] small = jpegBytes(smallBmp, 70);
            if (smallBmp != enhanced) smallBmp.recycle();
            // Preview bhi enhanced se hi banta hai — enhanced tab tak zinda
            // rehna chahiye. (Pehle scaleTo enhanced ko recycle kar deta tha,
            // phir preview banane par "recycled source" error aata tha.)
            final Bitmap preview = scaleTo(enhanced, 900);
            if (preview != enhanced) enhanced.recycle();
            if (blur < 8) {
                ui.post(() -> blurScreen(preview, small, forceSemester));
                return;
            }
            ui.post(() -> classifyFlow(preview, small, forceSemester));
        }, null, e -> {
            toast(friendly(e));
            screen = "main"; tab = "docs"; render();
        });
    }

    private Bitmap decodeBounded(Uri uri, int maxDim) throws Exception {
        try {
            return decodeBoundedInner(uri, maxDim);
        } catch (OutOfMemoryError oom) {
            System.gc();
            return decodeBoundedInner(uri, Math.min(768, maxDim));
        }
    }

    private Bitmap decodeBoundedInner(Uri uri, int maxDim) throws Exception {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) return null;
            BitmapFactory.decodeStream(in, null, bounds);
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
        int sample = 1;
        while (Math.max(bounds.outWidth, bounds.outHeight) / sample > maxDim * 3 / 2) sample *= 2;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        opts.inPreferredConfig = Bitmap.Config.RGB_565;
        Bitmap bmp;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) return null;
            bmp = BitmapFactory.decodeStream(in, null, opts);
        }
        if (bmp == null) return null;
        Bitmap scaled = scaleTo(bmp, maxDim);
        if (scaled != bmp) bmp.recycle();
        return rotateByExif(uri, scaled);
    }

    /** Camera photo tedha (sideways) aaye to seedha karen — pehchan sahi hogi. */
    private Bitmap rotateByExif(Uri uri, Bitmap bmp) {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) return bmp;
            int ori = new ExifInterface(in).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            int deg = ori == ExifInterface.ORIENTATION_ROTATE_90 ? 90
                    : ori == ExifInterface.ORIENTATION_ROTATE_180 ? 180
                    : ori == ExifInterface.ORIENTATION_ROTATE_270 ? 270 : 0;
            if (deg == 0) return bmp;
            Matrix m = new Matrix();
            m.postRotate(deg);
            Bitmap out = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
            if (out != bmp) bmp.recycle();
            return out;
        } catch (Throwable e) { return bmp; }
    }

    /**
     * Chhota bitmap banata hai. Dhyaan den: ye source ko recycle NAHI karta —
     * caller ko source aur result dono ka hisaab khud rakhna hai, kyunki ek hi
     * source se kai size ban sakte hain (pehchan wali photo + preview).
     * Source recycle karke dobara use karne se hi "cannot use a recycled
     * source in createBitmap" error aata tha.
     */
    private Bitmap scaleTo(Bitmap bmp, int maxDim) {
        int w = bmp.getWidth(), h = bmp.getHeight();
        int m = Math.max(w, h);
        if (m <= maxDim) return bmp;
        float s = (float) maxDim / m;
        return Bitmap.createScaledBitmap(bmp, Math.round(w * s), Math.round(h * s), true);
    }

    private byte[] jpegBytes(Bitmap bmp, int quality) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        bmp.compress(Bitmap.CompressFormat.JPEG, quality, out);
        return out.toByteArray();
    }

    /**
     * Document auto-crop: photo aate hi document ke chaar kone pehchankar
     * sirf document wala hissa kaat-ta hai aur tedha ho to seedha
     * (perspective) bhi karta hai — table/background add nahi hota.
     * Purana tareeka sirf "chamkile pixel ka chaukor" dekhta tha, isliye
     * halki table ya poora bhara paper ho to crop hota hi nahi tha.
     * Crop pakka na ho to asal photo jaisa hai waisa rehta hai (photo
     * kabhi gayab nahi hota) aur pendingCropped=false se screen par
     * sach bataya jata hai.
     */
    private Bitmap autoCrop(Bitmap src) {
        pendingCropped = false;
        try {
            double scale = 360.0 / Math.max(src.getWidth(), src.getHeight());
            int W = Math.max(8, (int) Math.round(src.getWidth() * scale));
            int H = Math.max(8, (int) Math.round(src.getHeight() * scale));
            Bitmap t = Bitmap.createScaledBitmap(src, W, H, true);
            int[] px = new int[W * H];
            t.getPixels(px, 0, W, 0, 0, W, H);
            if (t != src) t.recycle();
            int[] lum = new int[W * H];
            int[] hist = new int[256];
            for (int i = 0; i < px.length; i++) {
                int r = Color.red(px[i]), g = Color.green(px[i]), b = Color.blue(px[i]);
                lum[i] = (r + g + b) / 3;
                hist[lum[i]]++;
            }
            // Otsu: kagaz aur background ke beech ki seema khud nikalo
            long total = (long) W * H, sumAll = 0;
            for (int i = 0; i < 256; i++) sumAll += (long) i * hist[i];
            long sumB = 0, wB = 0; double maxVar = -1; int otsu = 127;
            for (int i = 0; i < 256; i++) {
                wB += hist[i];
                if (wB == 0) continue;
                long wF = total - wB;
                if (wF == 0) break;
                sumB += (long) i * hist[i];
                double mB = (double) sumB / wB, mF = (double) (sumAll - sumB) / wF;
                double var = (double) wB * wF * (mB - mF) * (mB - mF);
                if (var > maxVar) { maxVar = var; otsu = i; }
            }
            int thr = Math.max(100, otsu);
            boolean[] mask = new boolean[W * H];
            for (int i = 0; i < px.length; i++) {
                int r = Color.red(px[i]), g = Color.green(px[i]), b = Color.blue(px[i]);
                int sat = Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b));
                mask[i] = lum[i] > thr && sat < 90; // kagaz = chamkila, kam rang wala
            }
            // Sabse bada juda hua chamkila hissa = document (chhote chamkile
            // tukde, jaise table par roshni, isse alag ho jate hain)
            boolean[] seen = new boolean[W * H];
            int[] stack = new int[W * H];
            int bestStart = -1, bestSize = 0;
            int[] compId = new int[W * H];
            java.util.Arrays.fill(compId, -1);
            int compCount = 0;
            for (int s0 = 0; s0 < mask.length; s0++) {
                if (!mask[s0] || seen[s0]) continue;
                int sp = 0, size = 0;
                stack[sp++] = s0; seen[s0] = true;
                while (sp > 0) {
                    int i = stack[--sp]; size++; compId[i] = compCount;
                    int x = i % W, y = i / W;
                    if (x > 0 && mask[i - 1] && !seen[i - 1]) { seen[i - 1] = true; stack[sp++] = i - 1; }
                    if (x < W - 1 && mask[i + 1] && !seen[i + 1]) { seen[i + 1] = true; stack[sp++] = i + 1; }
                    if (y > 0 && mask[i - W] && !seen[i - W]) { seen[i - W] = true; stack[sp++] = i - W; }
                    if (y < H - 1 && mask[i + W] && !seen[i + W]) { seen[i + W] = true; stack[sp++] = i + W; }
                }
                if (size > bestSize) { bestSize = size; bestStart = compCount; }
                compCount++;
            }
            double frac = (double) bestSize / total;
            if (bestStart < 0 || frac < 0.12 || frac > 0.985) return src;
            // Chaar kone: document hisse ke sabse kone wale pixel
            int tl = -1, tr = -1, br = -1, bl = -1;
            int minSum = Integer.MAX_VALUE, maxSum = -1, maxDiff = Integer.MIN_VALUE, minDiff = Integer.MAX_VALUE;
            int bx0 = W, bx1 = 0, by0 = H, by1 = 0;
            for (int i = 0; i < mask.length; i++) {
                if (compId[i] != bestStart) continue;
                int x = i % W, y = i / W, sum = x + y, diff = x - y;
                if (sum < minSum) { minSum = sum; tl = i; }
                if (sum > maxSum) { maxSum = sum; br = i; }
                if (diff > maxDiff) { maxDiff = diff; tr = i; }
                if (diff < minDiff) { minDiff = diff; bl = i; }
                if (x < bx0) bx0 = x; if (x > bx1) bx1 = x;
                if (y < by0) by0 = y; if (y > by1) by1 = y;
            }
            float[] cx = {tl % W, tr % W, br % W, bl % W};
            float[] cy = {tl / W, tr / W, br / W, bl / W};
            // Chaukor ka kshetra aur bharaav jaancho — pakka ho tabhi kaato
            double quadArea = 0;
            for (int i = 0; i < 4; i++) {
                int j = (i + 1) % 4;
                quadArea += (double) cx[i] * cy[j] - (double) cx[j] * cy[i];
            }
            quadArea = Math.abs(quadArea) / 2;
            double fill = quadArea > 0 ? bestSize / quadArea : 0;
            double top = Math.hypot(cx[1] - cx[0], cy[1] - cy[0]);
            double bottom = Math.hypot(cx[2] - cx[3], cy[2] - cy[3]);
            double left = Math.hypot(cx[3] - cx[0], cy[3] - cy[0]);
            double right = Math.hypot(cx[2] - cx[1], cy[2] - cy[1]);
            boolean quadOk = quadArea / total > 0.12 && fill > 0.72
                    && top > W * 0.25 && bottom > W * 0.25 && left > H * 0.25 && right > H * 0.25
                    && Math.min(top, bottom) / Math.max(top, bottom) > 0.4
                    && Math.min(left, right) / Math.max(left, right) > 0.4;
            if (!quadOk) {
                // Kone pakke nahi: chaukor bounding-box crop hi kar do,
                // lekin poori photo bhari ho to asal photo rakho
                double bw = (double) (bx1 - bx0) / W, bh = (double) (by1 - by0) / H;
                if (bw > 0.97 && bh > 0.97) return src;
                int sx = Math.max(0, (int) ((bx0 - 2) / scale));
                int sy = Math.max(0, (int) ((by0 - 2) / scale));
                int sw = Math.min(src.getWidth() - sx, (int) ((bx1 - bx0 + 4) / scale));
                int sh = Math.min(src.getHeight() - sy, (int) ((by1 - by0 + 4) / scale));
                if (sw <= 0 || sh <= 0) return src;
                pendingCropped = true;
                return Bitmap.createBitmap(src, sx, sy, sw, sh);
            }
            // Kone thoda bahar khiskao taaki document ka kinara na kate
            float gx = (cx[0] + cx[1] + cx[2] + cx[3]) / 4;
            float gy = (cy[0] + cy[1] + cy[2] + cy[3]) / 4;
            float[] srcPts = new float[8];
            for (int i = 0; i < 4; i++) {
                srcPts[i * 2] = (float) ((gx + (cx[i] - gx) * 1.015) / scale);
                srcPts[i * 2 + 1] = (float) ((gy + (cy[i] - gy) * 1.015) / scale);
            }
            int dstW = Math.max(50, (int) Math.round((top + bottom) / 2 / scale));
            int dstH = Math.max(50, (int) Math.round((left + right) / 2 / scale));
            float[] dstPts = {0, 0, dstW - 1, 0, dstW - 1, dstH - 1, 0, dstH - 1};
            Matrix m = new Matrix();
            if (!m.setPolyToPoly(srcPts, 0, dstPts, 0, 4)) return src;
            Bitmap out = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(out);
            Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
            canvas.drawBitmap(src, m, paint);
            pendingCropped = true;
            return out;
        } catch (Throwable e) { pendingCropped = false; return src; }
    }

    private double blurScore(Bitmap src) {
        try {
            int W = 256, H = Math.max(1, 256 * src.getHeight() / src.getWidth());
            Bitmap t = Bitmap.createScaledBitmap(src, W, H, true);
            float[] g = new float[W * H];
            for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
                int px = t.getPixel(x, y);
                g[y * W + x] = (Color.red(px) + Color.green(px) + Color.blue(px)) / 3f;
            }
            if (t != src) t.recycle();
            double s = 0; int n = 0;
            for (int y = 1; y < H - 1; y++) for (int x = 1; x < W - 1; x++) {
                int i = y * W + x;
                double lap = g[i - 1] + g[i + 1] + g[i - W] + g[i + W] - 4.0 * g[i];
                s += lap * lap; n++;
            }
            return Math.sqrt(s / Math.max(1, n));
        } catch (Throwable e) { return 100; }
    }

    private Bitmap enhance(Bitmap src, double blur) {
        try {
            Bitmap out = Bitmap.createBitmap(src.getWidth(), src.getHeight(), Bitmap.Config.RGB_565);
            Canvas canvas = new Canvas(out);
            Paint paint = new Paint();
            float contrast = blur < 45 ? 1.12f : 1.05f;
            float translate = (-0.5f * contrast + 0.5f) * 255f + (blur < 45 ? 8f : 0f);
            ColorMatrix cm = new ColorMatrix(new float[]{
                    contrast, 0, 0, 0, translate,
                    0, contrast, 0, 0, translate,
                    0, 0, contrast, 0, translate,
                    0, 0, 0, 1, 0});
            paint.setColorFilter(new ColorMatrixColorFilter(cm));
            canvas.drawBitmap(src, 0, 0, paint);
            return out;
        } catch (Throwable e) { return src; }
    }

    private String cropNote() {
        return pendingCropped
                ? "✓ Document auto-crop ho gaya hai — sirf document wala hissa rakha gaya hai, aas-paas ka hissa hat gaya hai."
                : "Auto-crop pakka nahi hua, isliye aapki asal photo jaisi hai waisi rakhi gayi hai — photo gayab nahi hua hai.";
    }

    private void blurScreen(Bitmap preview, byte[] small, Integer forceSemester) {
        screen = "confirm";
        clearContent();
        content.addView(Ui.text(this, "Photo saaf nahi aaya hai", 20, Ui.NAVY, true));
        ImageView iv = new ImageView(this);
        iv.setImageBitmap(preview);
        iv.setAdjustViewBounds(true);
        content.addView(iv);
        content.addView(Ui.text(this, cropNote(), 13, Ui.MUT, false));
        content.addView(Ui.text(this,
                "Photo bahut blur hai — galat detail padhi ja sakti hai. Kripya roshni me, paper seedha rakhkar dobara photo khinchen.",
                14, Ui.INK, false));
        Button again = Ui.button(this, "Dobara photo len", true);
        again.setOnClickListener(v -> { slipSemester = forceSemester; openCamera(); });
        content.addView(again);
        Button anyway = Ui.button(this, "Phir bhi aage badhen", false);
        anyway.setOnClickListener(v -> classifyFlow(preview, small, forceSemester));
        content.addView(anyway);
    }

    private void classifyFlow(Bitmap preview, byte[] small, Integer forceSemester) {
        screen = "confirm";
        clearContent();
        TextView title = Ui.text(this, "Pehchan ho rahi hai… 0s", 20, Ui.NAVY, true);
        content.addView(title);
        ImageView iv = new ImageView(this);
        iv.setImageBitmap(preview);
        iv.setAdjustViewBounds(true);
        content.addView(iv);
        content.addView(Ui.text(this, cropNote(), 13, Ui.MUT, false));
        content.addView(Ui.text(this,
                "Pehchan me 10-20 second lag sakte hain, kripya pratiksha karen. Na ho paye to wajah likhkar aayegi.",
                13, Ui.MUT, false));
        final long t0 = System.currentTimeMillis();
        final boolean[] done = {false};
        Runnable tick = new Runnable() {
            @Override public void run() {
                if (done[0]) return;
                long sec = (System.currentTimeMillis() - t0) / 1000;
                title.setText("Pehchan ho rahi hai… " + sec + "s");
                if (sec >= 45) {
                    done[0] = true;
                    confirmScreen(new JSONObject(), true,
                            "Bahut der ho gayi hai — server jaag raha hoga. Jo detail kam hai sirf wahi bharen, ya dobara prayas karen.");
                    return;
                }
                ui.postDelayed(this, 500);
            }
        };
        ui.postDelayed(tick, 500);
        async(() -> {
            try {
                JSONObject body = new JSONObject();
                body.put("image", Store.dataUrl("image/jpeg", small));
                JSONObject meta = api.post("/api/classify", body);
                if (forceSemester != null) meta.put("semester", forceSemester.intValue());
                ui.post(() -> {
                    if (!done[0]) { done[0] = true; confirmScreen(meta, false, ""); }
                    else if (!pendingEdited) confirmScreen(meta, false, "");
                });
            } catch (Exception e) {
                ui.post(() -> {
                    if (!done[0]) {
                        done[0] = true;
                        if (e instanceof Api.HttpError && ((Api.HttpError) e).code == 401) {
                            showLogin("Login ki jaankari sahi nahi hai, isliye pehchan nahi hui. Kripya dobara login karke document upload karen.");
                        } else confirmScreen(new JSONObject(), true,
                                "Pehchan nahi hui: " + friendly(e) + " — jo detail kam hai sirf wahi bharen.");
                    }
                });
            }
        }, null);
    }

    private EditText field(String label, String value) {
        content.addView(Ui.label(this, label));
        EditText e = Ui.input(this, label, value == null ? "" : value);
        e.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(android.text.Editable ed) { pendingEdited = true; }
        });
        content.addView(e);
        return e;
    }

    /** Theory / Practical / Dono chunne wala radio group. Unknown ho to kuch nahi chuna jata. */
    private RadioGroup componentGroup(String component) {
        RadioGroup g = new RadioGroup(this);
        g.setOrientation(RadioGroup.HORIZONTAL);
        for (String opt : new String[]{"Theory", "Practical", "Dono"}) {
            RadioButton rb = new RadioButton(this);
            rb.setText(opt);
            rb.setTextSize(15);
            rb.setTag(opt);
            g.addView(rb);
            if (opt.equals(component) || ("Dono".equals(opt) && "Both".equals(component)))
                g.check(rb.getId());
        }
        return g;
    }

    private String chosenComponent(RadioGroup g) {
        int id = g.getCheckedRadioButtonId();
        if (id == -1) return null;
        RadioButton rb = g.findViewById(id);
        return rb == null ? null : String.valueOf(rb.getTag());
    }

    private void confirmScreen(JSONObject meta, boolean manual, String note) {
        screen = "confirm";
        pendingEdited = false;
        clearContent();
        JSONObject m = new JSONObject();
        try {
            JSONArray pk = pendingMeta.names();
            if (pk != null) for (int i = 0; i < pk.length(); i++) m.put(pk.getString(i), pendingMeta.get(pk.getString(i)));
            JSONArray mk = meta.names();
            if (mk != null) for (int i = 0; i < mk.length(); i++)
                if (!meta.isNull(mk.getString(i))) m.put(mk.getString(i), meta.get(mk.getString(i)));
        } catch (Exception ignored) {}
        pendingMeta = m;
        content.addView(Ui.text(this, manual
                ? "Jo detail kam hai, sirf wahi bharen"
                : "Pehchana gaya hai ✓ — aapki details yaad rakh li jayengi", 20, Ui.NAVY, true));
        if (note != null && !note.isEmpty())
            content.addView(Ui.banner(this, note, Ui.WARN_BG, Color.parseColor("#9A3412")));
        if (pendingBytes != null && pendingMime.startsWith("image")) {
            Bitmap bmp = decodeBytesBounded(pendingBytes, 900);
            if (bmp != null) {
                ImageView iv = new ImageView(this);
                iv.setImageBitmap(bmp);
                iv.setAdjustViewBounds(true);
                content.addView(iv);
            }
        }
        if (pendingBytes != null && pendingMime.startsWith("image"))
            content.addView(Ui.text(this, cropNote(), 13, Ui.MUT, false));
        String[] types = {"— Document type chunen —", "Admit Card", "Marksheet", "Registration Slip",
                "Fee Receipt", "Exam Form", "Payment Slip", "Aadhaar Card", "PAN Card",
                "Voter ID", "Birth Certificate", "Other"};
        content.addView(Ui.label(this, "Document type"));
        Spinner typeSpin = new Spinner(this);
        typeSpin.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, types));
        for (int i = 0; i < types.length; i++)
            if (types[i].equals(m.optString("docType"))) typeSpin.setSelection(i);
        content.addView(typeSpin);
        boolean personal = "Aadhaar Card".equals(m.optString("docType"))
                || "PAN Card".equals(m.optString("docType"))
                || "Voter ID".equals(m.optString("docType"))
                || "Birth Certificate".equals(m.optString("docType"));
        EditText sem = field("Semester (1-8; personal document ke liye khaali chhoden)",
                personal || m.isNull("semester") ? "" : String.valueOf(m.optInt("semester")));
        sem.setInputType(InputType.TYPE_CLASS_NUMBER);
        EditText title = field("Title", m.optString("title", m.optString("docType")));
        EditText session = field("Session", m.optString("session"));
        EditText roll = field("Roll Number", m.optString("rollNumber"));
        EditText reg = field("Registration Number", m.optString("registrationNumber"));
        EditText centre = field("Exam Centre", m.optString("examCentre"));
        EditText name = field("Naam (document se)",
                m.optString("name").isEmpty() ? profile.optString("name") : m.optString("name"));
        EditText college = field("College",
                m.optString("college").isEmpty() ? profile.optString("college") : m.optString("college"));
        String subjects = "";
        JSONArray subj = m.optJSONArray("subjects");
        if (subj != null) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < subj.length(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(subj.optString(i));
            }
            subjects = sb.toString();
        }
        EditText subjIn = field("Subjects", subjects);
        // Fail pehchan: Theory aur Practical ALAG-ALAG. Server failPapers me
        // subject + component (Theory/Practical/Both/Unknown) bhejta hai.
        // Aapko har fail subject ke saath Theory/Practical saaf dikhega aur
        // aap khud tick karke confirm karenge — confirm ke bina reminder
        // save nahi hoga, taaki galat paper ka form kabhi na bhare.
        final List<String[]> failEntries = new ArrayList<>(); // {subject, component, detail}
        JSONArray fp = m.optJSONArray("failPapers");
        if (fp != null) for (int i = 0; i < fp.length(); i++) {
            JSONObject o = fp.optJSONObject(i);
            if (o == null || o.optString("subject").trim().isEmpty()) continue;
            String detail = "";
            if (!o.optString("marks").isEmpty())
                detail = "Number: " + o.optString("marks")
                        + (o.optString("maxMarks").isEmpty() ? "" : " / " + o.optString("maxMarks"));
            if (!o.optString("grade").isEmpty())
                detail += (detail.isEmpty() ? "" : " · ") + "Grade: " + o.optString("grade");
            failEntries.add(new String[]{o.optString("subject").trim(),
                    o.optString("component", "Unknown"), detail});
        }
        if (failEntries.isEmpty()) {
            JSONArray bk = m.optJSONArray("backPapers");
            if (bk != null) for (int i = 0; i < bk.length(); i++) {
                String b = bk.optString(i).trim();
                if (b.isEmpty()) continue;
                java.util.regex.Matcher mm = java.util.regex.Pattern
                        .compile("^(.*?)\\s*\\((theory|practical)\\)\\s*$",
                                java.util.regex.Pattern.CASE_INSENSITIVE).matcher(b);
                if (mm.matches())
                    failEntries.add(new String[]{mm.group(1).trim(),
                            mm.group(2).substring(0, 1).toUpperCase(Locale.ROOT)
                                    + mm.group(2).substring(1).toLowerCase(Locale.ROOT), ""});
                else failEntries.add(new String[]{b, "Unknown", ""});
            }
        }
        StringBuilder backsSb = new StringBuilder();
        for (String[] e : failEntries) {
            if (backsSb.length() > 0) backsSb.append(", ");
            backsSb.append(e[0]);
        }
        EditText backIn = field("Back paper subject (marksheet me fail ho to, comma se alag karen)",
                backsSb.toString());
        boolean failSeen = !failEntries.isEmpty();
        boolean resultFail = "FAIL".equalsIgnoreCase(m.optString("result"));
        boolean clearRead = m.optBoolean("readable", true) && m.optDouble("confidence", 0) >= 0.7;
        final List<RadioGroup> failGroups = new ArrayList<>();
        CheckBox failConfirm = null;
        if (failSeen || resultFail) {
            String q = failSeen
                    ? "📝 Marksheet me fail dikh raha hai. Theory hai ya Practical, ye app ne marksheet ke column padhkar khud pehchana hai — neeche result dekhkar sirf tick karke confirm karen."
                    : "📝 Marksheet me result FAIL dikh raha hai, par fail subject saaf nahi padha gaya. Kripya fail subject upar wale khane me likhen aur neeche Theory/Practical chunen — tabhi reminder save hoga.";
            if (!clearRead) q += " Pehchan thodi dhundhli hai, isliye kripya khud jaanch karke hi confirm karen.";
            content.addView(Ui.banner(this, q, Ui.WARN_BG, Color.parseColor("#9A3412")));
            if (failSeen) {
                for (String[] e : failEntries) {
                    if ("Unknown".equals(e[1])) {
                        // Aakhri rasta: photo se saaf pata nahi chala, tabhi choose karna padega
                        String label = e[0] + " — Theory hai ya Practical, photo se saaf pata nahi chala. "
                                + "Kripya aap chunen (galat chuna to galat paper ka form bhar jayega):";
                        if (!e[2].isEmpty()) label += "\n" + e[2];
                        content.addView(Ui.text(this, label, 15, Ui.INK, true));
                        failGroups.add(componentGroup(e[1]));
                        content.addView(failGroups.get(failGroups.size() - 1));
                    } else {
                        // AUTOMATIC detect ho gaya (column-by-column padhkar):
                        // sirf result dikhega, choose nahi karna padega.
                        String comp = "Both".equals(e[1]) ? "Theory + Practical dono" : e[1];
                        String label = "✓ " + e[0] + " — " + comp + " me fail hai (app ne khud pehchana hai)";
                        if (!e[2].isEmpty()) label += "\n" + e[2];
                        content.addView(Ui.banner(this, label, Ui.GREEN_BG, Ui.INK));
                        failGroups.add(null); // automatic — chunav ki zaroorat nahi
                    }
                }
            } else {
                content.addView(Ui.text(this, "Fail Theory me hai ya Practical me?", 15, Ui.INK, true));
                failGroups.add(componentGroup("Unknown"));
                content.addView(failGroups.get(0));
            }
            failConfirm = new CheckBox(this);
            failConfirm.setText("Haan, upar wala fail sahi hai — back-paper reminder save karen");
            failConfirm.setTextSize(15);
            failConfirm.setChecked(false); // kabhi pehle se tick nahi — aap khud confirm karenge
            content.addView(failConfirm);
        } else {
            // Pehchan me fail nahi aaya, par aap haath se subject likhen to
            // Theory/Practical bhi aapko hi chunna hoga
            content.addView(Ui.text(this,
                    "Agar aap upar fail subject likhen, to ye bhi chunen — Theory, Practical, ya dono:",
                    13, Ui.MUT, false));
            failGroups.add(componentGroup("Unknown"));
            content.addView(failGroups.get(0));
        }
        final CheckBox fFailConfirm = failConfirm;
        Button save = Ui.button(this, "✓ Save karen", true);
        save.setOnClickListener(v -> {
            // Saari details pehle screen (main thread) se padh len — background
            // thread se screen chhune par app band ho sakta hai
            final String type = String.valueOf(typeSpin.getSelectedItem());
            if (type.startsWith("—")) {
                toast("Kripya pehle document type chunen — pehchan nahi hui hai, isliye app khud andaza nahi lagayega.");
                return;
            }
            String semText = sem.getText().toString().trim();
            Integer semParsed = null;
            if (!semText.isEmpty()) {
                try { semParsed = Integer.parseInt(semText); } catch (Exception ignored) {}
                if (semParsed == null || semParsed < 1 || semParsed > 8) {
                    toast("Semester 1 se 8 ke beech ka number dalen, ya personal document ke liye khaali chhoden.");
                    return;
                }
            }
            final Integer semVal = semParsed;
            final String fTitle = title.getText().toString().trim();
            final String fSession = session.getText().toString().trim();
            final String fRoll = roll.getText().toString().trim();
            final String fReg = reg.getText().toString().trim();
            final String fCentre = centre.getText().toString().trim();
            final String fName = name.getText().toString().trim();
            final String fCollege = college.getText().toString().trim();
            final String fSubj = subjIn.getText().toString();
            String backsTyped = backIn.getText().toString();
            // Reminder sirf marksheet par. Pehchana gaya fail tabhi save hoga
            // jab aapne khud tick karke confirm kiya ho AUR har subject ke
            // liye Theory/Practical chuna ho — galat paper ka form na bhare.
            List<String> backLabels = new ArrayList<>();
            if ("Marksheet".equals(type)) {
                boolean confirmed = fFailConfirm == null
                        ? !backsTyped.trim().isEmpty() : fFailConfirm.isChecked();
                if (confirmed && !backsTyped.trim().isEmpty()) {
                    List<String> typed = new ArrayList<>();
                    for (String part : backsTyped.split(",")) {
                        String t = part.trim();
                        if (!t.isEmpty()) typed.add(t);
                    }
                    if (!failEntries.isEmpty()) {
                        for (int i = 0; i < failEntries.size(); i++) {
                            String subject = failEntries.get(i)[0];
                            // Upar wale khane me subject badla ho to wahi naam lo
                            if (i < typed.size()) subject = typed.get(i)
                                    .replaceAll("(?i)\\s*\\((theory|practical)\\)\\s*$", "").trim();
                            RadioGroup grp = i < failGroups.size() ? failGroups.get(i) : null;
                            String comp = grp == null
                                    ? ("Both".equals(failEntries.get(i)[1]) ? "Dono" : failEntries.get(i)[1])
                                    : chosenComponent(grp);
                            if (comp == null || "Unknown".equals(comp)) {
                                toast("Kripya " + subject + " ke liye Theory hai ya Practical, ye chunen — galat form na bhare, isliye ye zaroori hai.");
                                return;
                            }
                            if ("Dono".equals(comp)) {
                                backLabels.add(subject + " (Theory)");
                                backLabels.add(subject + " (Practical)");
                            } else backLabels.add(subject + " (" + comp + ")");
                        }
                        for (int i = failEntries.size(); i < typed.size(); i++)
                            backLabels.add(typed.get(i)); // haath se joda gaya extra subject
                    } else {
                        String comp = failGroups.isEmpty() ? null : chosenComponent(failGroups.get(0));
                        for (String t : typed) {
                            if (t.matches("(?i).*\\((theory|practical)\\)\\s*$")) backLabels.add(t);
                            else if (comp == null) {
                                toast("Kripya fail ke liye Theory hai ya Practical, ye chunen — galat form na bhare, isliye ye zaroori hai.");
                                return;
                            } else if ("Dono".equals(comp)) {
                                backLabels.add(t + " (Theory)");
                                backLabels.add(t + " (Practical)");
                            } else backLabels.add(t + " (" + comp + ")");
                        }
                    }
                }
            }
            final String fBacks = String.join(", ", backLabels);
            final boolean reminderSaved = !backLabels.isEmpty();
            final byte[] fBytes = pendingBytes;
            final String fMime = pendingMime;
            if (fBytes == null) {
                toast("Photo nahi mila. Kripya dobara upload karen.");
                screen = "main"; tab = "docs"; render();
                return;
            }
            save.setEnabled(false);
            save.setText("Save ho raha hai…");
            async(() -> {
                String clientId = UUID.randomUUID().toString();
                JSONObject body = new JSONObject();
                body.put("clientId", clientId);
                body.put("dataUrl", Store.dataUrl(fMime, fBytes));
                body.put("docType", type);
                if (semVal != null) body.put("semester", semVal.intValue());
                body.put("section", semVal != null ? "semester" : "personal");
                body.put("title", fTitle.isEmpty() ? type : fTitle);
                putOrNull(body, "session", fSession);
                putOrNull(body, "rollNumber", fRoll);
                putOrNull(body, "registrationNumber", fReg);
                putOrNull(body, "examCentre", fCentre);
                putOrNull(body, "name", fName);
                putOrNull(body, "college", fCollege);
                if (!pendingMeta.optString("dob").isEmpty()) body.put("dob", pendingMeta.optString("dob"));
                if (!pendingMeta.optString("course").isEmpty()) body.put("course", pendingMeta.optString("course"));
                if (!pendingMeta.optString("result").isEmpty()) body.put("result", pendingMeta.optString("result"));
                body.put("subjects", splitList(fSubj));
                body.put("backPapers", splitList(fBacks));
                JSONArray fpArr = new JSONArray();
                for (String label : fBacks.isEmpty() ? new String[0] : fBacks.split(", ")) {
                    java.util.regex.Matcher mm = java.util.regex.Pattern
                            .compile("^(.*?)\\s*\\((theory|practical)\\)\\s*$",
                                    java.util.regex.Pattern.CASE_INSENSITIVE).matcher(label.trim());
                    JSONObject fo = new JSONObject();
                    if (mm.matches()) {
                        fo.put("subject", mm.group(1).trim());
                        fo.put("component", mm.group(2).substring(0, 1).toUpperCase(Locale.ROOT)
                                + mm.group(2).substring(1).toLowerCase(Locale.ROOT));
                    } else { fo.put("subject", label.trim()); fo.put("component", "Unknown"); }
                    fpArr.put(fo);
                }
                body.put("failPapers", fpArr);
                JSONObject d = api.post("/api/documents", body);
                try { profile = api.get("/api/profile"); saveProfileLocal(); } catch (Exception ignored) {}
                store.backupDoc(d, fBytes);
                docs.add(0, d);
                syncManifest();
                pendingBytes = null;
                final List<String> savedLabels = new ArrayList<>(backLabels);
                ui.post(() -> {
                    toast("Aapka document save ho gaya hai ✓");
                    screen = "main"; tab = "docs";
                    folder = semVal != null ? String.valueOf(semVal) : "personal";
                    render();
                    if (!savedLabels.isEmpty()) showFailPopup(savedLabels, semVal);
                });
            }, null, e -> {
                toast("Save nahi hua: " + friendly(e) + " Kripya dobara prayas karen.");
                save.setEnabled(true);
                save.setText("✓ Save karen");
            });
        });
        content.addView(save);
        Button cancel = Ui.button(this, "Cancel karen", false);
        cancel.setOnClickListener(v -> { screen = "main"; tab = "docs"; render(); });
        content.addView(cancel);
    }

    private void putOrNull(JSONObject body, String key, String v) throws Exception {
        if (v == null || v.isEmpty()) body.put(key, JSONObject.NULL);
        else body.put(key, v);
    }

    private JSONArray splitList(String s) {
        JSONArray arr = new JSONArray();
        for (String part : s.split(",")) {
            String t = part.trim();
            if (!t.isEmpty()) arr.put(t);
        }
        return arr;
    }

    private void viewDoc(JSONObject d) {
        currentDoc = d;
        screen = "docview";
        clearContent();
        content.addView(backBtn("← Wapas", () -> { screen = "main"; tab = "docs"; render(); }));
        content.addView(Ui.text(this, d.optString("title", "Document"), 20, Ui.NAVY, true));
        LinearLayout mediaBox = Ui.col(this);
        mediaBox.addView(Ui.text(this, "File khul rahi hai…", 13, Ui.MUT, false));
        content.addView(mediaBox);
        String[][] kv = {{"Type", d.optString("docType")},
                {"Semester", d.isNull("semester") ? "" : String.valueOf(d.optInt("semester"))},
                {"Session", d.optString("session")}, {"Naam", d.optString("name")},
                {"Roll Number", d.optString("rollNumber")},
                {"Registration", d.optString("registrationNumber")},
                {"Exam Centre", d.optString("examCentre")}};
        for (String[] pair : kv) {
            if (pair[1] == null || pair[1].isEmpty()) continue;
            LinearLayout row = Ui.row(this);
            TextView k = Ui.text(this, pair[0], 14, Ui.MUT, false);
            k.setLayoutParams(Ui.weight());
            row.addView(k);
            row.addView(Ui.text(this, pair[1], 14, Ui.INK, true));
            content.addView(row);
        }
        JSONArray backs = d.optJSONArray("backPapers");
        if (backs != null && backs.length() > 0) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < backs.length(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(backs.optString(i));
            }
            content.addView(Ui.banner(this, "📝 Back paper: " + sb, Ui.WARN_BG, Color.parseColor("#9A3412")));
        }
        Button dl = Ui.button(this, "⬇️ Download karen", false);
        dl.setOnClickListener(v -> async(() -> {
            byte[] bytes = docBytes(d);
            String name = d.optString("title", "document").replaceAll("[^A-Za-z0-9 _-]", "_")
                    + ("application/pdf".equals(d.optString("mime")) ? ".pdf" : ".jpg");
            boolean ok = store.saveToDownloads(name, d.optString("mime", "image/jpeg"), bytes);
            ui.post(() -> toast(ok ? "File Downloads me save ho gayi hai ✓"
                    : "Download nahi hua. Kripya dobara prayas karen."));
        }, null));
        content.addView(dl);
        Button edit = Ui.button(this, "✏️ Badlen", false);
        edit.setOnClickListener(v -> editDoc(d));
        content.addView(edit);
        Button del = Ui.button(this, "🗑️ Hatayen", false);
        del.setTextColor(Ui.RED);
        del.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("Document hatayen?")
                .setMessage("Kya aap ye document hatana chahte hain?")
                .setPositiveButton("Haan, hatayen", (dlg, w) -> async(() -> {
                    api.delete("/api/documents/" + d.optString("id"));
                    store.removeBackup(d.optString("clientId", d.optString("id")));
                    docs.remove(d);
                    ui.post(() -> { screen = "main"; tab = "docs"; render(); });
                }, null))
                .setNegativeButton("Nahi", null)
                .show());
        content.addView(del);

        async(() -> {
            byte[] bytes = docBytes(d);
            ui.post(() -> {
                mediaBox.removeAllViews();
                if ("application/pdf".equals(d.optString("mime"))) showPdf(mediaBox, bytes);
                else {
                    Bitmap bmp = decodeBytesBounded(bytes, 1600);
                    if (bmp == null) {
                        mediaBox.addView(Ui.text(this, "File nahi khuli.", 13, Ui.MUT, false));
                        return;
                    }
                    ZoomImageView iv = new ZoomImageView(this);
                    iv.setImageBitmap(bmp);
                    iv.setLayoutParams(new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 420)));
                    mediaBox.addView(iv);
                    mediaBox.addView(Ui.text(this, "Photo ko do ungliyon se bada karke dekh sakte hain.",
                            12, Ui.MUT, false));
                }
            });
        }, null);
    }

    private byte[] docBytes(JSONObject d) throws Exception {
        try {
            return api.getBytes("/api/documents/" + d.optString("id") + "/file");
        } catch (Exception e) {
            JSONArray local = store.backupMeta();
            String cid = d.optString("clientId", d.optString("id"));
            for (int i = 0; i < local.length(); i++) {
                JSONObject meta = local.getJSONObject(i);
                if (cid.equals(meta.optString("clientId"))) {
                    byte[] b = store.backupBytes(meta);
                    if (b != null) return b;
                }
            }
            throw e;
        }
    }

    private Bitmap decodeBytesBounded(byte[] bytes, int maxDim) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
        int sample = 1;
        while (Math.max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxDim) sample *= 2;
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        opts.inPreferredConfig = Bitmap.Config.RGB_565;
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
        Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
        if (bmp == null) return null;
        Bitmap scaled = scaleTo(bmp, maxDim);
        if (scaled != bmp) bmp.recycle();
        return scaled;
    }

    private void showPdf(LinearLayout box, byte[] bytes) {
        try {
            File tmp = new File(getCacheDir(), "view.pdf");
            try (FileOutputStream os = new FileOutputStream(tmp)) { os.write(bytes); }
            ParcelFileDescriptor fd = ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY);
            PdfRenderer renderer = new PdfRenderer(fd);
            int pages = renderer.getPageCount();
            ImageView iv = new ImageView(this);
            iv.setAdjustViewBounds(true);
            box.addView(iv);
            TextView pageInfo = Ui.text(this, "", 13, Ui.MUT, false);
            box.addView(pageInfo);
            final int[] page = {0};
            Runnable draw = () -> {
                try {
                    PdfRenderer.Page pg = renderer.openPage(page[0]);
                    int w = Math.min(1200, Math.max(600, pg.getWidth() * 2));
                    int h = w * pg.getHeight() / Math.max(1, pg.getWidth());
                    Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                    bmp.eraseColor(Color.WHITE);
                    pg.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                    pg.close();
                    iv.setImageBitmap(bmp);
                    pageInfo.setText("Page " + (page[0] + 1) + " / " + pages);
                } catch (Exception e) {
                    pageInfo.setText("PDF nahi khula.");
                }
            };
            draw.run();
            LinearLayout navRow = Ui.row(this);
            Button prev = Ui.button(this, "← Pichhla page", false);
            prev.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            prev.setOnClickListener(v -> { if (page[0] > 0) { page[0]--; draw.run(); } });
            Button next = Ui.button(this, "Agla page →", false);
            next.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            next.setOnClickListener(v -> { if (page[0] < pages - 1) { page[0]++; draw.run(); } });
            navRow.addView(prev);
            navRow.addView(next);
            box.addView(navRow);
        } catch (Exception e) {
            box.addView(Ui.text(this, "PDF nahi khula. Kripya Download karke dekhen.", 13, Ui.MUT, false));
        }
    }

    private void editDoc(JSONObject d) {
        screen = "confirm";
        clearContent();
        content.addView(backBtn("← Wapas", () -> viewDoc(d)));
        content.addView(Ui.text(this, "Document badlen", 20, Ui.NAVY, true));
        EditText title = field("Title", d.optString("title"));
        EditText type = field("Type", d.optString("docType"));
        EditText sem = field("Semester (1-8, personal ke liye khaali chhoden)",
                d.isNull("semester") ? "" : String.valueOf(d.optInt("semester")));
        sem.setInputType(InputType.TYPE_CLASS_NUMBER);
        String backs = "";
        JSONArray bk = d.optJSONArray("backPapers");
        if (bk != null) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < bk.length(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(bk.optString(i));
            }
            backs = sb.toString();
        }
        EditText backIn = field("Back papers (comma se alag karen)", backs);
        Button save = Ui.button(this, "Save karen", true);
        save.setOnClickListener(v -> async(() -> {
            JSONObject body = new JSONObject();
            body.put("title", title.getText().toString().trim());
            body.put("docType", type.getText().toString().trim());
            String st = sem.getText().toString().trim();
            if (st.isEmpty()) { body.put("semester", JSONObject.NULL); body.put("section", "personal"); }
            else { body.put("semester", Integer.parseInt(st)); body.put("section", "semester"); }
            body.put("backPapers", splitList(backIn.getText().toString()));
            JSONObject nd = api.put("/api/documents/" + d.optString("id"), body);
            for (int i = 0; i < docs.size(); i++)
                if (docs.get(i).optString("id").equals(d.optString("id"))) docs.set(i, nd);
            try {
                byte[] bytes = docBytes(nd);
                JSONObject meta = new JSONObject(nd.toString());
                meta.put("clientId", nd.optString("clientId", nd.optString("id")));
                store.backupDoc(meta, bytes);
            } catch (Exception ignored) {}
            ui.post(() -> { toast("Document badal diya gaya hai ✓"); viewDoc(nd); });
        }, null));
        content.addView(save);
    }

    // ---------- Onboarding ----------
    private static final String[] COLLEGES = {
            "Rajendra College, Chapra", "Ganga Singh College, Chapra", "Prabhunath College, Parsa",
            "Kamla Rai College, Gopalganj", "D.A.V. PG College, Siwan", "R.B.G.R. College, Maharajganj",
            "Ram Jaipal College, Chapra", "PC Vigyan College, Chapra", "Hotilal Ramnath College, Amnour",
            "Mahendra Mahila College, Gopalganj", "Vidya Bhawan Mahila College, Siwan",
            "Jagdam College, Chapra", "Jaglal Choudhary College, Chapra", "Yadu Nandan College, Dighwara",
            "Gopeshwar College, Hathwa", "Raja Singh College, Siwan", "Jai Prakash Mahila College, Chapra",
            "Nand Lal Singh College, Daudpur", "Bhola Prasad Singh College, Bhore",
            "Narayan College, Goriakothi", "Hari Ram College, Mairwa",
            "Purvottar Railway College, Sonpur", "Dr. P.N. Singh Degree College, Chapra",
            "Deshratna Rajendra Degree College, Ziradei", "M.S.P. Degree College, Thawe, Gopalganj",
            "Z.A. Islamia College, Siwan", "S.M.D Degree College, Jalalpur",
            "M.R.D.C.R. Degree College, Mairwa, Siwan", "Pandit Ujiwal K.M. College",
            "Daroga Prasad Rai Degree College, Siwan", "Sri Kant Babu Degree College, Gopalganj",
            "D.B.S.D. Degree College, Kadna, Saran", "Lok Mahavidyalaya, Hafizpur, Saran",
            "Mazharul Haq Degree College, Tarwara, Siwan", "B.D.S.M.M. College, Chapra",
            "Dr. Bhushan Prasaad Yadav Degree College, Garkha, Saran"};

    private void startOnboard(boolean edit) {
        obEdit = edit;
        obStep = 0;
        obData = new JSONObject();
        try {
            obData.put("course", profile.optString("course"));
            obData.put("semester", profile.optInt("semester", 0));
            obData.put("session", profile.optString("session"));
            obData.put("university", profile.optString("university").isEmpty()
                    ? "Jai Prakash University (JPU), Chapra" : profile.optString("university"));
            obData.put("college", profile.optString("college"));
        } catch (Exception ignored) {}
        renderOb();
    }

    private LinearLayout obOption(String icon, String title, String sub, boolean selected, Runnable action) {
        LinearLayout card = Ui.card(this);
        if (selected) card.setBackground(Ui.roundStroke(Color.parseColor("#EAF1FF"), Ui.BLUE, 18, this));
        LinearLayout row = Ui.row(this);
        if (icon != null) row.addView(Ui.iconBox(this, icon, Ui.SOFT, 52));
        LinearLayout mid = Ui.col(this);
        mid.addView(Ui.text(this, title, 17, Ui.NAVY, true));
        if (sub != null && !sub.isEmpty()) mid.addView(Ui.text(this, sub, 13, Ui.MUT, false));
        mid.setLayoutParams(Ui.weight());
        row.addView(mid);
        if (selected) row.addView(Ui.text(this, "✓", 20, Ui.BLUE, true));
        card.addView(row);
        card.setOnClickListener(v -> action.run());
        return card;
    }

    private void renderOb() {
        screen = "onboard";
        clearContent();
        String[] titles = {"Aap kaun-sa course kar rahe hain?", "Kaun-sa semester hai?",
                "University chunen", "Apna college chunen"};
        String[] subs = {"B.Sc, B.A, B.Com — jo aap padh rahe hain wo chunen",
                "Abhi jis semester me hain wo chunen",
                "JPU pehle se chuna hua hai",
                "List me khojkar apna college chunen"};
        content.addView(Ui.text(this, "Pehle thodi jaankari de dein", 14, Ui.MUT, false));
        LinearLayout prog = Ui.row(this);
        for (int i = 0; i < 4; i++) {
            View bar = new View(this);
            bar.setBackground(Ui.round(i <= obStep ? Ui.BLUE : Color.parseColor("#DBE5F7"), 6, this));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(this, 6), 1f);
            lp.setMargins(0, Ui.dp(this, 10), Ui.dp(this, 6), Ui.dp(this, 10));
            prog.addView(bar, lp);
        }
        content.addView(prog);
        content.addView(Ui.text(this, "Step " + (obStep + 1) + " / 4", 13, Ui.MUT, false));
        content.addView(Ui.text(this, titles[obStep], 26, Ui.NAVY, true));
        content.addView(Ui.text(this, subs[obStep], 14, Ui.MUT, false));

        if (obStep == 0) {
            String[][] courses = {{"B.Sc", "🔬", "Science"}, {"B.A", "📚", "Arts"},
                    {"B.Com", "💼", "Commerce"}, {"BCA", "💻", "Computer"}, {"BBA", "📈", "Business"}};
            for (String[] c : courses) {
                content.addView(obOption(c[1], c[0], c[2],
                        c[0].equals(obData.optString("course")),
                        () -> { putOb("course", c[0]); renderOb(); }));
            }
        } else if (obStep == 1) {
            GridLayout grid = new GridLayout(this);
            grid.setColumnCount(2);
            for (int n = 1; n <= 8; n++) {
                final int sem = n;
                LinearLayout opt = obOption(null, "Semester " + n, "",
                        obData.optInt("semester") == n,
                        () -> { putObInt("semester", sem); renderOb(); });
                GridLayout.LayoutParams glp = new GridLayout.LayoutParams();
                glp.width = 0;
                glp.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f);
                glp.setMargins(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
                opt.setLayoutParams(glp);
                grid.addView(opt);
            }
            content.addView(grid);
            content.addView(Ui.label(this, "Session (admission wala saal)"));
            LinearLayout chips = Ui.row(this);
            for (String s : new String[]{"2023-27", "2024-28", "2025-29", "2026-30"}) {
                Button chip = new Button(this);
                chip.setText(s);
                chip.setAllCaps(false);
                boolean on = s.equals(obData.optString("session"));
                chip.setTextColor(on ? Color.WHITE : Ui.INK);
                chip.setBackground(on ? Ui.round(Ui.BLUE, 12, this)
                        : Ui.roundStroke(Color.WHITE, Ui.LINE, 12, this));
                chip.setOnClickListener(v -> { putOb("session", s); renderOb(); });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.setMargins(0, Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6));
                chips.addView(chip, lp);
            }
            content.addView(chips);
            content.addView(Ui.text(this,
                    "Session se app samjhega ki kaun-sa form aapko bharna hai.", 13, Ui.MUT, false));
        } else if (obStep == 2) {
            boolean jpu = obData.optString("university").startsWith("Jai Prakash");
            content.addView(obOption("🎓", "Jai Prakash University (JPU)", "Chapra, Bihar", jpu,
                    () -> { putOb("university", "Jai Prakash University (JPU), Chapra"); renderOb(); }));
            content.addView(obOption("🏫", "Dusri University", "", !jpu,
                    () -> { putOb("university", ""); renderOb(); }));
            if (!jpu) {
                EditText uni = Ui.input(this, "University ka naam likhen", obData.optString("university"));
                uni.addTextChangedListener(simpleWatcher(s -> putOb("university", s.trim())));
                content.addView(uni);
            }
        } else {
            EditText search = Ui.input(this, "🔍 College khojen — jaise Ganga Singh", "");
            content.addView(search);
            LinearLayout listBox = Ui.col(this);
            content.addView(listBox);
            Runnable fillList = () -> {
                listBox.removeAllViews();
                String q = search.getText().toString().trim().toLowerCase(Locale.US);
                int shown = 0;
                for (String c : COLLEGES) {
                    if (!q.isEmpty() && !c.toLowerCase(Locale.US).contains(q)) continue;
                    contentCollegeRow(listBox, c);
                    shown++;
                }
                if (shown == 0) listBox.addView(Ui.text(this,
                        "Is naam ka college list me nahi mila — neeche naam likh dein.", 13, Ui.MUT, false));
            };
            search.addTextChangedListener(simpleWatcher(s -> fillList.run()));
            fillList.run();
            boolean inList = false;
            for (String c : COLLEGES) if (c.equals(obData.optString("college"))) inList = true;
            EditText other = Ui.input(this, "List me nahi hai? College ka naam yahan likhen",
                    inList ? "" : obData.optString("college"));
            other.addTextChangedListener(simpleWatcher(s -> putOb("college", s.trim())));
            content.addView(other);
        }

        LinearLayout navRow = Ui.row(this);
        if (obStep > 0) {
            Button back = Ui.button(this, "← Peeche", false);
            back.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            back.setOnClickListener(v -> { obStep--; renderOb(); });
            navRow.addView(back);
        }
        Button next = Ui.button(this, obStep == 3 ? "Save karen ✓" : "Aage →", true);
        next.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        next.setOnClickListener(v -> obNext());
        navRow.addView(next);
        content.addView(navRow);
        if (obEdit) {
            Button close = Ui.button(this, "Band karen", false);
            close.setOnClickListener(v -> { screen = "main"; render(); });
            content.addView(close);
        }
    }

    private void contentCollegeRow(LinearLayout box, String college) {
        boolean sel = college.equals(obData.optString("college"));
        box.addView(obOption(null, college, "", sel,
                () -> { putOb("college", college); renderOb(); }));
    }

    private android.text.TextWatcher simpleWatcher(java.util.function.Consumer<String> fn) {
        return new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(android.text.Editable e) { fn.accept(e.toString()); }
        };
    }

    private void putOb(String k, String v) {
        try { obData.put(k, v); } catch (Exception ignored) {}
    }

    private void putObInt(String k, int v) {
        try { obData.put(k, v); } catch (Exception ignored) {}
    }

    private boolean obValid() {
        switch (obStep) {
            case 0: return !obData.optString("course").isEmpty();
            case 1: return obData.optInt("semester", 0) > 0;
            case 2: return !obData.optString("university").trim().isEmpty();
            default: return !obData.optString("college").trim().isEmpty();
        }
    }

    private void obNext() {
        if (!obValid()) { toast("Kripya pehle chunav karen."); return; }
        if (obStep < 3) { obStep++; renderOb(); return; }
        async(() -> {
            JSONArray keys = obData.names();
            if (keys != null) for (int i = 0; i < keys.length(); i++)
                profile.put(keys.getString(i), obData.get(keys.getString(i)));
            profile.put("onboarded", true);
            saveProfileLocal();
            try { profile = api.put("/api/profile", profile); saveProfileLocal(); }
            catch (Exception ignored) {}
            syncManifest();
            ui.post(() -> {
                screen = "main";
                render();
                toast("Aapki profile save ho gayi hai ✓");
            });
        }, null);
    }

    // ---------- Meri Details ----------
    private void showDetails() {
        screen = "details";
        clearContent();
        content.addView(backBtn("← Wapas", () -> { screen = "main"; render(); }));
        content.addView(Ui.text(this, "🪪 Meri Details", 20, Ui.NAVY, true));
        content.addView(Ui.text(this,
                "Ye details aapke documents se khud save hui hain. Form bharte samay app yahi bharega, dobara nahi maangega. Galat ho to yahan sudhaar len.",
                13, Ui.MUT, false));
        String[][] fields = {{"name", "Naam"}, {"rollNumber", "Roll Number"},
                {"registrationNumber", "Registration Number"}, {"dob", "Date of Birth (DDMMYYYY)"},
                {"course", "Course"}, {"semester", "Semester"}, {"college", "College"},
                {"session", "Session"}, {"subjects", "Subjects"}, {"examCentre", "Exam Centre"}};
        List<EditText> inputs = new ArrayList<>();
        for (String[] f : fields) {
            String val = "semester".equals(f[0])
                    ? (profile.optInt("semester", 0) > 0 ? String.valueOf(profile.optInt("semester")) : "")
                    : profile.optString(f[0]);
            inputs.add(field(f[1], val));
        }
        Button save = Ui.button(this, "Save karen", true);
        save.setOnClickListener(v -> async(() -> {
            for (int i = 0; i < fields.length; i++) {
                String key = fields[i][0];
                String val = inputs.get(i).getText().toString().trim();
                if ("semester".equals(key)) {
                    if (!val.isEmpty()) profile.put(key, Integer.parseInt(val));
                } else if (val.isEmpty()) profile.put(key, JSONObject.NULL);
                else profile.put(key, val);
            }
            saveProfileLocal();
            profile = api.put("/api/profile", profile);
            saveProfileLocal();
            ui.post(() -> {
                toast("Aapki details save ho gayi hain ✓");
                screen = "main"; render();
            });
        }, null));
        content.addView(save);
    }

    // ---------- Exam Form Helper ----------
    private void showHelper() {
        screen = "helper";
        clearContent();
        content.addView(backBtn("← Wapas", () -> { screen = "main"; render(); }));
        content.addView(Ui.text(this, "📝 Exam Form Helper", 20, Ui.NAVY, true));
        List<String[]> backs = backPapers();
        if (!backs.isEmpty()) {
            StringBuilder sb = new StringBuilder("⚠️ Back paper: ");
            for (String[] b : backs) sb.append("Semester ").append(b[0] == null ? "?" : b[0])
                    .append(" — ").append(b[1]).append(", ");
            sb.append("Us semester ka form aane par ye bharna hoga.");
            content.addView(Ui.banner(this, sb.toString(), Ui.WARN_BG, Color.parseColor("#9A3412")));
        }
        StringBuilder watchText = new StringBuilder(
                "🔔 Sir, JPU website ki jaanch backend me hoti rahegi. ");
        if (watch != null) {
            JSONArray notices = watch.optJSONArray("notices");
            boolean any = false;
            if (notices != null) for (int i = 0; i < notices.length(); i++) {
                JSONObject n = notices.optJSONObject(i);
                if (n != null && n.optBoolean("matched")) {
                    any = true;
                    watchText.append("\n✓ ").append(n.optString("title"));
                    JSONArray reasons = n.optJSONArray("reasons");
                    if (reasons != null && reasons.length() > 0)
                        watchText.append(" — ").append(reasons.optString(0));
                }
            }
            if (!any) watchText.append("\nAbhi aapke kaam ka koi naya form notice nahi hai.");
        }
        watchText.append("\nSirf jo notice aapke course/semester/back-paper se match karega, usi ki soochna aayegi — baaki ki nahi.");
        content.addView(Ui.banner(this, watchText.toString(), Ui.SOFT, Ui.INK));
        Button recheck = Ui.button(this, "Abhi dobara check karen", false);
        recheck.setOnClickListener(v -> {
            toast("Check ho rahi hai, kripya pratiksha karen…");
            async(() -> {
                watch = api.get("/api/watch?force=1");
                ui.post(() -> { updateBadge(); if ("helper".equals(screen)) showHelper(); });
            }, null);
        });
        content.addView(recheck);
        Button flowBtn = Ui.button(this, "📝 Form flow kholen — save → paisa → submit → print", true);
        flowBtn.setOnClickListener(v -> showFormFlow());
        content.addView(flowBtn);

        content.addView(Ui.text(this, "Form bharna", 17, Ui.NAVY, true));
        content.addView(Ui.text(this,
                "Browser suraksha ke kaaran app dusri website ke andar khud type nahi kar sakta. Isiliye official site khulegi, yahan se ek-tap copy karke detail bharen. Captcha aur payment hamesha aap khud karenge — apna password/OTP kisi ko na dein.",
                13, Ui.MUT, false));
        Button consent = Ui.button(this, "Form bharen", true);
        consent.setOnClickListener(v -> showConsent());
        content.addView(consent);

        content.addView(Ui.text(this, "Payment ke baad", 17, Ui.NAVY, true));
        content.addView(Ui.text(this,
                "Payment slip / form PDF us semester ke folder me save karen, wahan se printout nikalega.",
                13, Ui.MUT, false));
        EditText slipSem = field("Semester",
                profile.optInt("semester", 0) > 0 ? String.valueOf(profile.optInt("semester")) : "");
        slipSem.setInputType(InputType.TYPE_CLASS_NUMBER);
        Button slip = Ui.button(this, "Slip / PDF upload karen", false);
        slip.setOnClickListener(v -> {
            String t = slipSem.getText().toString().trim();
            slipSemester = t.isEmpty() ? null : Integer.parseInt(t);
            openGallery(REQ_SLIP);
        });
        content.addView(slip);
    }

    private void showConsent() {
        screen = "helper";
        clearContent();
        content.addView(backBtn("← Wapas", this::showHelper));
        content.addView(Ui.text(this, "Anumati (Consent)", 20, Ui.NAVY, true));
        content.addView(Ui.text(this,
                "Official JPU / Bihar-UMS site khulegi. Aapki saved detail yahan se copy karke bharni hogi. Captcha aaye to aap bharenge, payment par app rukega — payment aap khud karenge.",
                14, Ui.INK, false));
        String[][] rows = {{"Naam", profile.optString("name")},
                {"Roll Number", profile.optString("rollNumber")},
                {"Registration", profile.optString("registrationNumber")},
                {"DOB (DDMMYYYY)", profile.optString("dob")},
                {"Semester", profile.optInt("semester", 0) > 0 ? String.valueOf(profile.optInt("semester")) : ""},
                {"Subjects", profile.optString("subjects")}};
        for (String[] r : rows) {
            if (r[1] == null || r[1].isEmpty()) continue;
            LinearLayout row = Ui.row(this);
            EditText e = Ui.input(this, r[0], r[1]);
            e.setEnabled(false);
            e.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(e);
            Button copy = Ui.button(this, r[0] + " copy karen", false);
            copy.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            final String val = r[1];
            copy.setOnClickListener(v -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(r[0], val));
                copy.setText("Copy ho gaya ✓");
            });
            row.addView(copy);
            content.addView(row);
        }
        Button ums = Ui.button(this, "UMS Exam Form site kholen", true);
        ums.setOnClickListener(v -> openUrl("https://jpv.bihar-ums.com/"));
        content.addView(ums);
        Button result = Ui.button(this, "Result dekhen (roll number se)", false);
        result.setOnClickListener(v -> openUrl("https://www.jpv.ac.in/exam-results"));
        content.addView(result);
        Button jpu = Ui.button(this, "JPU official site / notices kholen", false);
        jpu.setOnClickListener(v -> openUrl("https://www.jpv.ac.in/"));
        content.addView(jpu);
        content.addView(Ui.text(this,
                "Note: UMS se sirf result milta hai. Admit card / marksheet college se milti hai — app me photo upload karke rakhen.",
                13, Ui.MUT, false));
    }

    // ---------- Form flow ----------
    private static final String[] FLOW_STEPS = {"Details save ho gayi hain", "Paisa dalna hai",
            "Paisa mil gaya hai, confirm karen", "Payment + Submit",
            "Document semester folder me add ho gaya hai", "Print chahiye?"};

    private int flowStepNo() {
        String s = flow == null ? "not_started" : flow.optString("status", "not_started");
        switch (s) {
            case "payment_due": return 2;
            case "payment_submitted": return 3;
            case "payment_confirmed": return 4;
            case "submitted": return 5;
            case "document_added": return 6;
            case "completed": return 7;
            default: return 1;
        }
    }

    private void refreshFlow(Runnable done) {
        async(() -> {
            try { flow = api.get("/api/form-flow"); saveFlowLocal(); } catch (Exception ignored) {}
            ui.post(() -> { updateBadge(); if (done != null) done.run(); });
        }, null);
    }

    private void flowCall(String path, JSONObject body, String okMsg, Runnable done) {
        async(() -> {
            flow = api.post(path, body);
            saveFlowLocal();
            ui.post(() -> {
                updateBadge();
                if (okMsg != null) toast(okMsg);
                if (done != null) done.run();
            });
        }, null, e -> toast(friendly(e)));
    }

    private void flowCall(String path, JSONObject body, String okMsg) {
        async(() -> {
            flow = api.post(path, body);
            saveFlowLocal();
            try {
                JSONObject d = api.get("/api/documents");
                docs.clear();
                JSONArray arr = d.optJSONArray("documents");
                if (arr != null) for (int i = 0; i < arr.length(); i++) docs.add(arr.getJSONObject(i));
                restoreFromPhone();
            } catch (Exception ignored) {}
            ui.post(() -> {
                updateBadge();
                if (okMsg != null) toast(okMsg);
                showFormFlow();
            });
        }, null);
    }

    private void showFormFlow() {
        screen = "form";
        clearContent();
        content.addView(backBtn("← Wapas", () -> { screen = "main"; render(); }));
        content.addView(Ui.text(this, "📝 Exam Form — app bharega, aapko nahi bharna hai",
                20, Ui.NAVY, true));
        List<String[]> backs = backPapers();
        if (!backs.isEmpty()) {
            StringBuilder sb = new StringBuilder("Aapko back paper ka form bharna hai: ");
            for (String[] b : backs) sb.append("Semester ").append(b[0] == null ? "?" : b[0])
                    .append(" — ").append(b[1]).append(", ");
            content.addView(Ui.banner(this, sb.toString(), Ui.WARN_BG, Color.parseColor("#9A3412")));
        }
        content.addView(Ui.text(this,
                "Website check aur form bharna backend me hoga — details bhar kar save ki jayengi, phir aapko paisa dalne ko kaha jayega. Paisa confirm hote hi company ki taraf se payment karke form submit hoga.",
                13, Ui.MUT, false));
        int now = flowStepNo();
        for (int i = 0; i < FLOW_STEPS.length; i++) {
            int n = i + 1;
            LinearLayout card = Ui.card(this);
            if (n == now) card.setBackground(Ui.roundStroke(Color.parseColor("#EAF1FF"), Ui.BLUE, 14, this));
            LinearLayout row = Ui.row(this);
            TextView dot = Ui.text(this, n < now ? "✓" : String.valueOf(n), 15,
                    n < now || n == now ? Color.WHITE : Ui.BLUE, true);
            dot.setGravity(Gravity.CENTER);
            dot.setBackground(Ui.round(n < now ? Ui.GREEN : n == now ? Ui.BLUE : Ui.SOFT, 15, this));
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(Ui.dp(this, 30), Ui.dp(this, 30));
            dlp.setMargins(0, 0, Ui.dp(this, 12), 0);
            dot.setLayoutParams(dlp);
            row.addView(dot);
            LinearLayout mid = Ui.col(this);
            mid.addView(Ui.text(this, FLOW_STEPS[i], 15, Ui.NAVY, true));
            mid.addView(Ui.text(this, n == now ? "Abhi ye step chal raha hai"
                    : n < now ? "Ho gaya hai" : "Baad me hoga", 13, Ui.MUT, false));
            mid.setLayoutParams(Ui.weight());
            row.addView(mid);
            card.addView(row);
            content.addView(card);
        }

        String st = flow == null ? "not_started" : flow.optString("status", "not_started");
        content.addView(Ui.text(this, "1. Aapki details (documents se bhari hui hain)", 17, Ui.NAVY, true));
        String[][] need = {{"name", "Naam"}, {"rollNumber", "Roll Number"},
                {"registrationNumber", "Registration Number"}, {"dob", "Date of Birth (DDMMYYYY)"},
                {"college", "College"}, {"subjects", "Subjects"}};
        List<String> missing = new ArrayList<>();
        for (String[] n : need) if (profile.optString(n[0]).isEmpty()) missing.add(n[1]);
        content.addView(Ui.text(this, missing.isEmpty()
                ? "Saari details taiyaar hain."
                : "Sirf jo kam hai wahi bharen: " + String.join(", ", missing), 13, Ui.MUT, false));
        List<EditText> inputs = new ArrayList<>();
        for (String[] n : need) {
            boolean miss = profile.optString(n[0]).isEmpty();
            inputs.add(field(n[1] + (miss ? " — ye kam hai, kripya bharen" : ""), profile.optString(n[0])));
        }
        Button saveDetails = Ui.button(this,
                "not_started".equals(st) ? "Details save karen" : "Details dobara save karen", true);
        saveDetails.setOnClickListener(v -> {
            JSONObject details = new JSONObject();
            try {
                details.put("semester", profile.optInt("semester", 0));
                for (int i = 0; i < need.length; i++) {
                    String val = inputs.get(i).getText().toString().trim();
                    details.put(need[i][0], val.isEmpty() ? JSONObject.NULL : val);
                    if (!val.isEmpty()) profile.put(need[i][0], val);
                }
            } catch (Exception ignored) {}
            saveProfileLocal();
            JSONObject body = new JSONObject();
            try { body.put("details", details); } catch (Exception ignored) {}
            flowCall("/api/form-flow/save-details", body,
                    "Details save ho gayi hain ✓ Ab paisa dalna hai — calendar par bhi dikhega.");
        });
        content.addView(saveDetails);

        content.addView(Ui.text(this, "2. Paisa dalna hai", 17, Ui.NAVY, true));
        if ("not_started".equals(st)) {
            content.addView(Ui.text(this,
                    "Details save hote hi yahan paisa dalne ko kaha jayega.", 13, Ui.MUT, false));
        } else {
            int feeAmt = flow == null ? 600 : flow.optInt("examFee", 600);
            int svcAmt = flow == null ? 180 : flow.optInt("serviceCharge", Math.round(feeAmt * 0.30f));
            int totAmt = flow == null ? feeAmt + svcAmt : flow.optInt("total", feeAmt + svcAmt);
            content.addView(feeRow("Exam fee (university)", "₹" + feeAmt));
            content.addView(feeRow("Service charge (fee ka 30%)", "₹" + svcAmt));
            content.addView(feeRow("Kul dalna hai", "₹" + totAmt));
            addScannerBox(content, totAmt);
            if ("payment_due".equals(st)) {
                Button pick = Ui.button(this, payShotBytes != null
                        ? "✓ Payment screenshot chun liya gaya hai" : "Payment ka screenshot chunen (ho to)", false);
                pick.setOnClickListener(v -> openGallery(REQ_PAYSHOT));
                content.addView(pick);
                Button paid = Ui.button(this, "✓ Maine paisa daal diya hai", true);
                paid.setOnClickListener(v -> {
                    JSONObject body = new JSONObject();
                    try {
                        if (payShotBytes != null)
                            body.put("screenshotDataUrl", Store.dataUrl(payShotMime, payShotBytes));
                    } catch (Exception ignored) {}
                    flowCall("/api/form-flow/payment", body, "Theek hai ✓ Paisa confirm ho raha hai.");
                });
                content.addView(paid);
            }
            if ("payment_submitted".equals(st)) content.addView(Ui.banner(this,
                    "⏳ Paisa dal diya gaya hai — confirm ho raha hai. Company confirm kare tab payment aur submit hoga.",
                    Ui.SOFT, Ui.INK));
            if ("payment_confirmed".equals(st) || "submitted".equals(st)
                    || "document_added".equals(st) || "completed".equals(st))
                content.addView(Ui.text(this, "✓ Paisa mil gaya hai, confirm ho gaya hai.", 13, Ui.MUT, false));
        }

        content.addView(Ui.text(this, "3. Company confirm", 17, Ui.NAVY, true));
        content.addView(Ui.text(this, isAdmin
                ? "Aap admin hain — paisa milne par yahan se confirm karen, tabhi aage badhega."
                : "Paisa milne par company confirm karegi, tabhi aage badhega.",
                13, Ui.MUT, false));
        Button confirm = Ui.button(this, "Paisa confirm karen (company)", false);
        confirm.setVisibility(isAdmin ? View.VISIBLE : View.GONE);
        confirm.setOnClickListener(v -> flowCall("/api/form-flow/confirm-payment", new JSONObject(),
                "Paisa confirm ho gaya hai ✓ Ab payment aur submit hoga."));
        content.addView(confirm);
        Button fee = Ui.button(this, "Fee bharen (company)", false);
        fee.setVisibility(isAdmin ? View.VISIBLE : View.GONE);
        fee.setOnClickListener(v ->
                textPrompt("Exam fee (₹)", "Service charge iska 30% khud jud jayega", examFee -> {
                    JSONObject body = new JSONObject();
                    try { body.put("examFee", examFee); } catch (Exception ignored) {}
                    flowCall("/api/form-flow/fee", body, "Fee save ho gayi hai ✓ Service charge 30% jud gaya hai.");
                }));
        content.addView(fee);

        content.addView(Ui.text(this, "4. Payment + Submit", 17, Ui.NAVY, true));
        content.addView(Ui.banner(this,
                "Sach ye hai: asli JPU form site (jpv.bihar-ums.com) par login OTP / captcha aapka lagega — wo bypass nahi hoga. Backend me Chrome khulkar details pehle se bhari jayengi; OTP/captcha aaye to aapko soochna aayegi, aap sirf wo dalenge. Payment company ki taraf se hoga.",
                Ui.WARN_BG, Color.parseColor("#9A3412")));
        Button site = Ui.button(this, "JPU Exam Form site kholen", false);
        site.setOnClickListener(v -> openUrl("https://jpv.bihar-ums.com/"));
        content.addView(site);
        if (("payment_confirmed".equals(st) || "submitted".equals(st)) && !isAdmin) {
            content.addView(Ui.text(this,
                    "Company payment karke form submit karegi. Receipt yahin semester folder me dikhegi.",
                    13, Ui.MUT, false));
        } else if ("payment_confirmed".equals(st) || "submitted".equals(st)) {
            Button pick = Ui.button(this, receiptBytes != null
                    ? "✓ Receipt chun li gayi hai" : "Receipt / acknowledgement chunen (photo ya PDF)", false);
            pick.setOnClickListener(v -> openGallery(REQ_RECEIPT));
            content.addView(pick);
            Button submit = Ui.button(this, "Submit ho gaya hai — receipt semester folder me add karen", true);
            submit.setOnClickListener(v -> {
                if (receiptBytes == null) {
                    new AlertDialog.Builder(this)
                            .setTitle("Receipt nahi chuni gayi hai")
                            .setMessage("Kya sirf submit mark kar dein? Receipt baad me add ho jayegi.")
                            .setPositiveButton("Haan, mark karen", (dlg, w) ->
                                    flowCall("/api/form-flow/submit", new JSONObject(), "Submit mark ho gaya hai ✓"))
                            .setNegativeButton("Nahi", null)
                            .show();
                    return;
                }
                JSONObject body = new JSONObject();
                try { body.put("receiptDataUrl", Store.dataUrl(receiptMime, receiptBytes)); }
                catch (Exception ignored) {}
                flowCall("/api/form-flow/submit", body,
                        "Document semester folder me add ho gaya hai ✓ Ab batayen print chahiye kya?");
            });
            content.addView(submit);
        } else {
            content.addView(Ui.text(this, "Paisa confirm hone ke baad ye step khulega.", 13, Ui.MUT, false));
        }

        content.addView(Ui.text(this, "5. Document semester folder me", 17, Ui.NAVY, true));
        if (flow != null && !flow.optString("receiptDocId").isEmpty()) {
            int sem = flow.optInt("semester", profile.optInt("semester", 1));
            content.addView(Ui.text(this,
                    "✓ Receipt Semester " + sem + " wale folder me add ho gayi hai.", 13, Ui.MUT, false));
            Button openFolder = Ui.button(this, "Semester folder kholen", false);
            openFolder.setOnClickListener(v -> {
                screen = "main"; tab = "docs"; folder = String.valueOf(sem); render();
            });
            content.addView(openFolder);
        } else {
            content.addView(Ui.text(this,
                    "Submit ke baad jo document milega, wo khud usi semester wale section me add ho jayega.",
                    13, Ui.MUT, false));
        }

        content.addView(Ui.text(this, "6. Print chahiye?", 17, Ui.NAVY, true));
        JSONObject print = flow == null ? null : flow.optJSONObject("print");
        if (print != null) {
            content.addView(Ui.text(this, print.optBoolean("wanted")
                    ? "✓ Print chahiye — din: " + print.optString("date")
                    + ". College ke paas wali shop par mil jayega."
                    : "Print nahi chahiye — theek hai, document app me surakshit hai.", 13, Ui.MUT, false));
        }
        final String[] printDate = {print == null ? "" : print.optString("date")};
        Button dateBtn = Ui.button(this, printDate[0].isEmpty()
                ? "Print kis din chahiye? Din chunen" : "Print ka din: " + printDate[0], false);
        dateBtn.setOnClickListener(v -> {
            Calendar cal = Calendar.getInstance();
            new DatePickerDialog(this, (view, y, m, d) -> {
                printDate[0] = String.format(Locale.US, "%04d-%02d-%02d", y, m + 1, d);
                dateBtn.setText("Print ka din: " + printDate[0]);
            }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).show();
        });
        content.addView(dateBtn);
        content.addView(Ui.text(this,
                "Print college ke nazdeek wali shop par mil jayega. Shop jald add hogi — abhi shop chuni nahi gayi hai.",
                13, Ui.MUT, false));
        JSONArray shops = flow == null ? null : flow.optJSONArray("shops");
        if (shops != null) for (int i = 0; i < shops.length(); i++) {
            JSONObject s = shops.optJSONObject(i);
            if (s != null) content.addView(rowCard("🖨️", Ui.SOFT, s.optString("name"),
                    s.optString("area") + (s.optString("phone").isEmpty() ? "" : " · " + s.optString("phone")),
                    null));
        }
        LinearLayout printRow = Ui.row(this);
        Button yes = Ui.button(this, "Haan, print chahiye", true);
        yes.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        yes.setOnClickListener(v -> {
            if (printDate[0].isEmpty()) { toast("Print kis din chahiye, kripya pehle din chunen."); return; }
            JSONObject body = new JSONObject();
            try { body.put("wanted", true); body.put("date", printDate[0]); } catch (Exception ignored) {}
            flowCall("/api/form-flow/print", body,
                    "Print request save ho gayi hai ✓ College ke paas wali shop par mil jayega.");
        });
        Button no = Ui.button(this, "Nahi chahiye", false);
        no.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        no.setOnClickListener(v -> {
            JSONObject body = new JSONObject();
            try { body.put("wanted", false); } catch (Exception ignored) {}
            flowCall("/api/form-flow/print", body, "Theek hai, print nahi chahiye.");
        });
        printRow.addView(yes);
        printRow.addView(no);
        content.addView(printRow);
        Button addShop = Ui.button(this, "Print shop add karen (admin)", false);
        addShop.setVisibility(isAdmin ? View.VISIBLE : View.GONE);
        addShop.setOnClickListener(v ->
                textPrompt("Shop ka naam", "", name -> {
                    if (name.trim().isEmpty()) return;
                    textPrompt("Shop kahan hai (college ke paas ki jagah)", "", area ->
                            textPrompt("Shop ka number (ho to)", "", phone -> {
                                JSONObject body = new JSONObject();
                                try {
                                    body.put("name", name);
                                    body.put("area", area);
                                    body.put("phone", phone);
                                } catch (Exception ignored) {}
                                flowCall("/api/shops", body, "Shop add ho gayi hai ✓");
                            }));
                }));
        content.addView(addShop);
    }

    private LinearLayout feeRow(String label, String value) {
        LinearLayout row = Ui.row(this);
        TextView l = Ui.text(this, label, 15, Ui.INK, false);
        l.setLayoutParams(Ui.weight());
        row.addView(l);
        row.addView(Ui.text(this, value, 15, Ui.NAVY, true));
        return row;
    }

    private interface TextCallback { void onText(String s); }

    private void textPrompt(String title, String hint, TextCallback cb) {
        EditText e = new EditText(this);
        e.setHint(hint);
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(e)
                .setPositiveButton("Theek hai", (dlg, w) -> cb.onText(e.getText().toString().trim()))
                .setNegativeButton("Cancel karen", null)
                .show();
    }

    @Override public void onBackPressed() {
        if ("cryptoLecture".equals(screen)) {
            if (landscape) {
                landscape = false;
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
                return;
            }
            stopCryptoSpeech();
            screen = "main"; tab = "crypto"; render(); return;
        }
        if ("lecture".equals(screen)) {
            if (landscape) {
                landscape = false;
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
                return;
            }
            screen = "main"; tab = "course"; render();
            return;
        }
        if ("docview".equals(screen) || "confirm".equals(screen)) {
            screen = "main"; tab = "docs"; render();
            return;
        }
        if ("reminders".equals(screen) || "details".equals(screen)
                || "form".equals(screen) || "helper".equals(screen)
                || "admin".equals(screen)) {
            screen = "main"; render();
            return;
        }
        if ("onboard".equals(screen)) {
            if (obStep > 0) { obStep--; renderOb(); return; }
            if (obEdit) { screen = "main"; render(); return; }
        }
        if ("main".equals(screen)) {
            if ("docs".equals(tab) && folder != null) { folder = null; render(); return; }
            if ("course".equals(tab) && subject != null) { subject = null; render(); return; }
            if ("crypto".equals(tab) && cryptoWeek != null) { cryptoWeek = null; render(); return; }
        }
        super.onBackPressed();
    }

    @Override protected void onResume() {
        super.onResume();
        // UPI app se wapas aaye hain to status screen dikhao. Sach ye hai:
        // bina payment gateway ke app pakka nahi jaan sakta ki payment ho
        // gaya — isliye "paisa daal diya" confirm + screenshot ka rasta hai.
        boolean waiting = awaitingUpiReturn
                || api.prefs().getBoolean("awaitingUpiReturn", false);
        if (waiting && flow != null && ("main".equals(screen) || "form".equals(screen))) {
            awaitingUpiReturn = false;
            api.prefs().edit().putBoolean("awaitingUpiReturn", false).apply();
            ui.postDelayed(this::paymentReturnDialog, 600);
        }
    }

    private byte[] scannerBytes() {
        String scanner = flow == null ? "" : flow.optString("scannerDataUrl");
        if (scanner.isEmpty() || !scanner.contains(",")) return null;
        try {
            return android.util.Base64.decode(
                    scanner.substring(scanner.indexOf(',') + 1), android.util.Base64.DEFAULT);
        } catch (Exception e) { return null; }
    }

    /** Scanner photo + chhota download icon + UPI app kholne ka button. */
    private void addScannerBox(LinearLayout box, int total) {
        byte[] img = scannerBytes();
        Bitmap bmp = img == null ? null : BitmapFactory.decodeByteArray(img, 0, img.length);
        if (bmp == null) {
            box.addView(Ui.text(this, "▦  Scanner jald lagega", 17, Ui.NAVY, true));
            box.addView(Ui.text(this,
                    "Admin UPI ID lagayega to scanner yahin automatic ban jayega. "
                            + "Tab tak paisa mat dalen, jhootha scanner nahi dikhaya jayega.",
                    13, Ui.MUT, false));
            return;
        }
        ImageView iv = new ImageView(this);
        iv.setImageBitmap(bmp);
        iv.setAdjustViewBounds(true);
        box.addView(iv);
        LinearLayout row = Ui.row(this);
        TextView cap = Ui.text(this, "Scanner scan karke ₹" + total + " bhej dijiye",
                13, Ui.MUT, false);
        cap.setLayoutParams(Ui.weight());
        row.addView(cap);
        Button dl = new Button(this);
        dl.setText("⬇️");
        dl.setTextSize(17);
        dl.setAllCaps(false);
        dl.setBackground(Ui.roundStroke(Color.WHITE, Ui.LINE, 12, this));
        dl.setContentDescription("Scanner photo download karen");
        dl.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 44)));
        dl.setOnClickListener(v -> async(() -> {
            boolean ok = store.saveToDownloads("jpu-payment-scanner.png", "image/png", img);
            ui.post(() -> toast(ok ? "Scanner photo Downloads me save ho gayi hai ✓"
                    : "Download nahi hua. Kripya dobara prayas karen."));
        }, null));
        row.addView(dl);
        box.addView(row);
        String upiId = flow == null ? "" : flow.optString("upiId");
        if (!upiId.isEmpty())
            box.addView(Ui.text(this, "UPI ID: " + upiId, 13, Ui.NAVY, true));
        String upiUri = flow == null ? "" : flow.optString("upiUri");
        if (!upiUri.isEmpty()) {
            Button pay = Ui.button(this, "📱 UPI app se paisa bhejen (₹" + total + ")", true);
            pay.setOnClickListener(v -> openUpiApp(upiUri));
            box.addView(pay);
            box.addView(Ui.text(this,
                    "Phone me jo UPI/payment app hain, unme se chunen — amount aur UPI ID pehle se bhara milega.",
                    12, Ui.MUT, false));
        }
    }

    private void openUpiApp(String upiUri) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(upiUri));
            awaitingUpiReturn = true;
            api.prefs().edit().putBoolean("awaitingUpiReturn", true).apply();
            startActivity(Intent.createChooser(i, "UPI app chunen"));
        } catch (Exception e) {
            awaitingUpiReturn = false;
            api.prefs().edit().putBoolean("awaitingUpiReturn", false).apply();
            toast("Phone me koi UPI app nahi mila. Scanner download karke kisi UPI app se scan karen.");
        }
    }

    /** UPI app se wapas aane par status screen — jhootha "payment ho gaya"
        nahi dikhaya jata, admin confirm kare tab aage badhega. */
    private void paymentReturnDialog() {
        if (flow != null && !"payment_due".equals(flow.optString("status"))
                && !"payment_submitted".equals(flow.optString("status"))) {
            screen = "form";
            showFormFlow();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Payment app se wapas aa gaye hain")
                .setMessage("Kya aapne paisa daal diya hai?\n\n"
                        + "Sach ye hai: app khud pakka nahi jaan sakta ki payment ho gaya. "
                        + "Aap confirm karen aur ho sake to payment ka screenshot dalen — "
                        + "admin confirm kare tab form aage badhega.")
                .setPositiveButton("✓ Maine paisa daal diya hai", (dlg, w) -> {
                    JSONObject body = new JSONObject();
                    try {
                        if (payShotBytes != null)
                            body.put("screenshotDataUrl", Store.dataUrl(payShotMime, payShotBytes));
                    } catch (Exception ignored) {}
                    flowCall("/api/form-flow/payment", body,
                            "Theek hai ✓ Paisa confirm ho raha hai. Admin confirm kare tab form aage badhega.");
                })
                .setNeutralButton(payShotBytes != null
                        ? "✓ Screenshot chun liya gaya hai" : "Payment screenshot chunen", (dlg, w) -> {
                    pendingReturnConfirm = true;
                    openGallery(REQ_PAYSHOT);
                })
                .setNegativeButton("Abhi nahi dala", (dlg, w) -> {
                    screen = "form";
                    showFormFlow();
                })
                .show();
    }

    private String fmtDateTime(long t) {
        if (t <= 0) return "abhi nahi";
        return new SimpleDateFormat("d MMM, h:mm a", Locale.US).format(new Date(t));
    }

    private String statusHindi(String st) {
        switch (st == null ? "" : st) {
            case "payment_due": return "Paisa dalna hai";
            case "payment_submitted": return "Paisa dala gaya — confirm baki hai";
            case "payment_confirmed": return "Paisa confirm ho gaya";
            case "submitted": return "Form submit ho gaya";
            case "document_added": return "Receipt add ho gayi";
            case "completed": return "Poora ho gaya";
            case "documents_needed": return "Document kam hai";
            case "print_ask": return "Print poochhna hai";
            default: return st == null || st.isEmpty() ? "—" : st;
        }
    }

    // ---------- Admin Panel (sirf admin email par) ----------
    private void showAdmin() {
        screen = "admin";
        clearContent();
        content.addView(backBtn("← Wapas", () -> { screen = "main"; render(); }));
        content.addView(Ui.text(this, "🛠️ Admin Panel", 24, Ui.NAVY, true));
        content.addView(Ui.text(this, "Sirf aapko dikhta hai — checking, logs, UPI aur orders.",
                13, Ui.MUT, false));
        content.addView(Ui.text(this, "Jaankari aa rahi hai…", 14, Ui.MUT, false));
        async(() -> {
            JSONObject data = api.get("/api/admin/overview");
            ui.post(() -> renderAdmin(data));
        }, null, e -> {
            toast(friendly(e));
            ui.post(() -> {
                if (!"admin".equals(screen)) return;
                content.addView(Ui.banner(this,
                        "Admin jaankari nahi aayi. Kripya internet janchkar dobara kholen.",
                        Ui.WARN_BG, Color.parseColor("#9A3412")));
            });
        });
    }

    private void renderAdmin(JSONObject data) {
        if (!"admin".equals(screen)) return;
        clearContent();
        content.addView(backBtn("← Wapas", () -> { screen = "main"; render(); }));
        content.addView(Ui.text(this, "🛠️ Admin Panel", 24, Ui.NAVY, true));
        content.addView(Ui.text(this, "Kul Google user: " + data.optInt("users"), 13, Ui.MUT, false));

        // 1. Checking ki halat
        JSONObject watch = data.optJSONObject("watch");
        content.addView(Ui.text(this, "🌐 Website checking", 18, Ui.NAVY, true));
        LinearLayout wc = Ui.card(this);
        wc.addView(Ui.text(this, "Har 2 ghante JPU website, Samarth aur college site check hoti hai.",
                13, Ui.MUT, false));
        wc.addView(feeRow("Aakhri check", fmtDateTime(watch == null ? 0 : watch.optLong("checkedAt"))));
        wc.addView(feeRow("Agli check", fmtDateTime(watch == null ? 0 : watch.optLong("nextCheckAt"))));
        JSONArray sources = watch == null ? null : watch.optJSONArray("sources");
        if (sources != null) for (int i = 0; i < sources.length(); i++) {
            JSONObject src = sources.optJSONObject(i);
            if (src == null) continue;
            String halat = src.isNull("ok") ? "abhi check nahi hua"
                    : src.optBoolean("ok")
                        ? "✓ chal raha hai · " + src.optInt("noticesFound") + " notice mile"
                        : "✗ dikkat hai";
            wc.addView(feeRow(src.optString("source"), halat));
            if (!src.optString("error").isEmpty() && !src.optBoolean("ok"))
                wc.addView(Ui.text(this, src.optString("error"), 12, Ui.RED, false));
        }
        Button checkNow = Ui.button(this, "Abhi check karen", false);
        checkNow.setOnClickListener(v -> async(() -> {
            api.post("/api/admin/check-now", new JSONObject());
            ui.post(() -> { toast("Check ho gaya hai ✓"); showAdmin(); });
        }, null, e -> toast(friendly(e))));
        wc.addView(checkNow);
        content.addView(wc);

        JSONArray notices = watch == null ? null : watch.optJSONArray("notices");
        if (notices != null && notices.length() > 0) {
            content.addView(Ui.text(this, "Mile hue notice (" + notices.length() + ")",
                    16, Ui.NAVY, true));
            for (int i = 0; i < Math.min(notices.length(), 10); i++) {
                JSONObject n = notices.optJSONObject(i);
                if (n == null) continue;
                String sub = n.optString("source")
                        + (n.optString("lastDate").isEmpty() ? "" : " · Aakhri taareekh " + n.optString("lastDate"))
                        + (n.optInt("fee") > 0 ? " · Fee ₹" + n.optInt("fee") : "");
                content.addView(rowCard("📢", Ui.SOFT, n.optString("title"), sub,
                        () -> openUrl(n.optString("url"))));
            }
        }

        // 2. UPI setting
        JSONObject upi = data.optJSONObject("upi");
        content.addView(Ui.text(this, "💳 Payment UPI (scanner)", 18, Ui.NAVY, true));
        LinearLayout uc = Ui.card(this);
        uc.addView(Ui.text(this,
                "Aapki ek hi UPI ID rahegi. ID dalte hi payment page ka scanner "
                        + "automatic ban jayega, amount bhara hua. ID badlenge to scanner badal jayega.",
                13, Ui.MUT, false));
        String preview = upi == null ? "" : upi.optString("previewDataUrl");
        if (!preview.isEmpty() && preview.contains(",")) {
            try {
                byte[] img = android.util.Base64.decode(
                        preview.substring(preview.indexOf(',') + 1), android.util.Base64.DEFAULT);
                Bitmap bmp = BitmapFactory.decodeByteArray(img, 0, img.length);
                if (bmp != null) {
                    ImageView iv = new ImageView(this);
                    iv.setImageBitmap(bmp);
                    iv.setAdjustViewBounds(true);
                    uc.addView(iv);
                    uc.addView(Ui.text(this, "Abhi wala scanner (amount payment page par bharega)",
                            12, Ui.MUT, false));
                }
            } catch (Exception ignored) {}
        } else {
            uc.addView(Ui.banner(this, "Abhi UPI ID nahi lagi hai — payment page par scanner nahi dikh raha.",
                    Ui.WARN_BG, Color.parseColor("#9A3412")));
        }
        EditText upiIn = Ui.input(this, "UPI ID — jaise naam@okaxis",
                upi == null ? "" : upi.optString("upiId"));
        upiIn.setSingleLine(true);
        uc.addView(Ui.label(this, "UPI ID"));
        uc.addView(upiIn);
        EditText nameIn = Ui.input(this, "Naam jo payment par dikhe (ho to)",
                upi == null ? "" : upi.optString("upiName"));
        nameIn.setSingleLine(true);
        uc.addView(Ui.label(this, "Naam"));
        uc.addView(nameIn);
        Button saveUpi = Ui.button(this, "UPI save karen — scanner automatic banega", true);
        saveUpi.setOnClickListener(v -> async(() -> {
            JSONObject body = new JSONObject();
            body.put("upiId", upiIn.getText().toString().trim());
            body.put("upiName", nameIn.getText().toString().trim());
            api.post("/api/admin/upi", body);
            try { flow = api.get("/api/form-flow"); saveFlowLocal(); } catch (Exception ignored) {}
            ui.post(() -> { toast("UPI save ho gayi hai ✓ Scanner automatic ban gaya hai."); showAdmin(); });
        }, null, e -> toast(friendly(e))));
        uc.addView(saveUpi);
        content.addView(uc);

        // 3. Payment orders
        JSONArray orders = data.optJSONArray("orders");
        content.addView(Ui.text(this, "🧾 Payment orders ("
                + (orders == null ? 0 : orders.length()) + ")", 18, Ui.NAVY, true));
        if (orders == null || orders.length() == 0) {
            content.addView(Ui.text(this, "Abhi koi order nahi aaya hai.", 13, Ui.MUT, false));
        } else for (int i = 0; i < orders.length(); i++) {
            JSONObject o = orders.optJSONObject(i);
            if (o == null) continue;
            LinearLayout oc = Ui.card(this);
            oc.addView(Ui.text(this, o.optString("name", "Student"), 16, Ui.NAVY, true));
            oc.addView(Ui.text(this, o.optString("email") + "\n"
                    + o.optString("course") + " Semester " + o.optInt("semester")
                    + " · " + o.optString("college"), 13, Ui.MUT, false));
            JSONArray backs = o.optJSONArray("backPapers");
            if (backs != null && backs.length() > 0) {
                StringBuilder sb = new StringBuilder("Back paper: ");
                for (int j = 0; j < backs.length(); j++)
                    sb.append(j > 0 ? ", " : "").append(backs.optString(j));
                oc.addView(Ui.text(this, sb.toString(), 13, Ui.MUT, false));
            }
            JSONObject br = o.optJSONObject("breakup");
            if (br != null) {
                oc.addView(feeRow("University fee", "₹" + br.optInt("universityFee")));
                if (br.optInt("xerox") > 0)
                    oc.addView(feeRow("Xerox (" + br.optInt("printPages") + " page)",
                            "₹" + br.optInt("xerox")));
                oc.addView(feeRow("Commission (30%)", "₹" + br.optInt("commission")));
                oc.addView(feeRow("Kul", "₹" + br.optInt("total")));
            }
            oc.addView(feeRow("Haalat", statusHindi(o.optString("status"))));
            if (o.optLong("paidAt") > 0)
                oc.addView(feeRow("Paisa dala", fmtDateTime(o.optLong("paidAt"))));
            if (o.optBoolean("hasScreenshot")) {
                Button shot = Ui.button(this, "Payment screenshot dekhen", false);
                shot.setOnClickListener(v -> async(() -> {
                    byte[] bytes = api.getBytes(
                            "/api/admin/orders/" + o.optString("accountId") + "/screenshot");
                    Bitmap bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                    ui.post(() -> {
                        if (bmp == null) { toast("Screenshot nahi khula."); return; }
                        ImageView iv = new ImageView(this);
                        iv.setImageBitmap(bmp);
                        iv.setAdjustViewBounds(true);
                        new AlertDialog.Builder(this)
                                .setTitle("Payment screenshot")
                                .setView(iv)
                                .setPositiveButton("Band karen", null)
                                .show();
                    });
                }, null, e -> toast(friendly(e))));
                oc.addView(shot);
            }
            if ("payment_submitted".equals(o.optString("status"))) {
                Button conf = Ui.button(this, "✓ Paisa mil gaya — confirm karen", true);
                conf.setOnClickListener(v -> new AlertDialog.Builder(this)
                        .setTitle("Payment confirm karen?")
                        .setMessage(o.optString("name") + " ka ₹" + o.optInt("total")
                                + " mil gaya hai? Confirm karte hi form aage badhega.")
                        .setPositiveButton("Haan, confirm karen", (dlg, w) -> async(() -> {
                            api.post("/api/admin/orders/" + o.optString("accountId")
                                    + "/confirm-payment", new JSONObject());
                            ui.post(() -> { toast("Payment confirm ho gaya hai ✓"); showAdmin(); });
                        }, null, e -> toast(friendly(e))))
                        .setNegativeButton("Nahi", null)
                        .show());
                oc.addView(conf);
            }
            content.addView(oc);
        }

        // 4. Checking logs
        JSONArray logs = data.optJSONArray("logs");
        content.addView(Ui.text(this, "📜 Checking logs", 18, Ui.NAVY, true));
        content.addView(Ui.text(this, "Kis time par kya check hua, kya mila, koi error aaya to wo.",
                13, Ui.MUT, false));
        if (logs == null || logs.length() == 0) {
            content.addView(Ui.text(this, "Abhi koi log nahi hai — pehle check ke baad dikhega.",
                    13, Ui.MUT, false));
        } else for (int i = 0; i < logs.length(); i++) {
            JSONObject log = logs.optJSONObject(i);
            if (log == null) continue;
            boolean err = "error".equals(log.optString("level"));
            LinearLayout lc = Ui.card(this);
            lc.addView(Ui.text(this, fmtDateTime(log.optLong("at")) + " · "
                    + log.optString("source"), 12, Ui.MUT, true));
            lc.addView(Ui.text(this, log.optString("message"), 14,
                    err ? Ui.RED : Ui.INK, false));
            content.addView(lc);
        }
    }

    @Override protected void onPause() {
        super.onPause();
        saveVideoPos();
        if (cryptoPlaying) { stopCryptoSpeech(); if (cryptoPlayBtn != null) cryptoPlayBtn.setText("▶  Lecture सुनें"); }
    }

    @Override protected void onDestroy() {
        stopCryptoSpeech();
        if (tts != null) { try { tts.shutdown(); } catch (Exception ignored) {} tts = null; }
        super.onDestroy();
    }
}
