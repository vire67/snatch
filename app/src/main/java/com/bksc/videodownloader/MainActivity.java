package com.bksc.videodownloader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {
    // ---------- palette ----------
    int BG, CARD, CARD2, GOLD, TEXT, MUTED, LINE, SELECTED, ON_GOLD, DANGER;
    static final String UA_MOBILE = "Mozilla/5.0 (Linux; Android 14; SM-S928B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";
    static final String[] COBALT_INSTANCES = {
            "https://rue-cobalt.xenon.zone",
            "https://cobaltapi.cjs.nz",
            "https://api.cobalt.liubquanti.click"
    };

    final ExecutorService exec = Executors.newSingleThreadExecutor();
    EditText urlInput, updateUrlInput;
    TextView statusText, titleText, metaText, historyTitle, updateBannerText, updateStatus;
    TextView[] platformChips;
    ImageView thumbView;
    LinearLayout resultCard, qualityList, historyList, updateBanner, splash;
    View homePage, historyPage, toolsPage, settingsPage;
    LinearLayout resultPlaceholder;
    EditText historySearch;
    String histQuery = "";
    int histSort = 0; // 0 newest, 1 oldest, 2 platform
    // adaptive layout state (v4: phone / foldable / tablet / Chromebook / TV)
    int winWdp = 360, winHdp = 640;
    boolean isTv = false, isWide = false, isExpanded = false, uiBuiltOnce = false;
    float textScale = 1f;
    Button[] navBtns;
    int currentPage = 0;
    ProgressBar progress;
    Button fetchBtn, bestBtn, audioBtn, checkUpdateBtn;
    Button noMusicBtn, musicOnlyBtn, applyVideoBtn, pickFileBtn;
    TextView modelStatusText;
    MediaInfo current;
    int selectedQuality = 0;
    boolean busy = false;
    // vocal separation state
    int pendingSepMode = -1; // 0 vocals, 1 instrumental, 2 apply to video
    final AtomicBoolean sepCancel = new AtomicBoolean(false);
    MediaPlayer previewPlayer;
    File sepPreviewFile, sepSourceFile;

    static class Quality {
        String label, detail, url, audioUrl, ext, mime;
        long size = -1;
        int height = 0; // short side (720 for 1280x720), for sorting/notes
        int kind; // 0 direct, 1 mux video+audio, 2 audio direct, 3 audio extract from video, 4 cobalt audio, 5 HLS fMP4 video+audio playlists
        Quality(String label, String detail, String url, String ext, String mime, int kind) {
            this.label = label; this.detail = detail; this.url = url; this.ext = ext; this.mime = mime; this.kind = kind;
        }
    }
    static class MediaInfo {
        String platform, title, thumb, sourceUrl, note;
        long durationSec = -1;
        List<Quality> qualities = new ArrayList<>();
        Quality audio;
    }
    interface ProgressCb { void on(long done, long total, String stage); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().getDecorView().setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        loadTheme();
        buildUi();
        renderHistory();
        handleIntent(getIntent());
        if (prefs().getBoolean("autoUpdate", true)) {
            getWindow().getDecorView().postDelayed(() -> checkUpdate(false), 1200);
        }
    }
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); handleIntent(i); }
    @Override public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        rebuildUiPreserving();
    }
    // Rebuilds the whole view tree for the new window size / orientation /
    // font scale / TV mode while keeping the link, result and current page.
    void rebuildUiPreserving() {
        String url = urlInput == null ? "" : urlInput.getText().toString();
        int page = currentPage;
        loadTheme();
        buildUi();
        if (urlInput != null) urlInput.setText(url);
        updatePlatformChips(detectPlatform(url));
        renderHistory();
        if (current != null) renderResult();
        showPage(page);
    }
    void computeLayout() {
        Configuration c = getResources().getConfiguration();
        winWdp = c.screenWidthDp > 0 ? c.screenWidthDp : 360;
        winHdp = c.screenHeightDp > 0 ? c.screenHeightDp : 640;
        isTv = (c.uiMode & Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION;
        isWide = isTv || winWdp >= 600;
        isExpanded = isTv || winWdp >= 840;
        String fs = prefs().getString("fontSize", "normal");
        textScale = ("xlarge".equals(fs) ? 1.3f : "large".equals(fs) ? 1.15f : 1f) * (isTv ? 1.25f : 1f);
    }
    int touchDp() { return isTv ? 58 : 48; }
    void handleIntent(Intent i) {
        if (i != null && Intent.ACTION_SEND.equals(i.getAction())) {
            Uri stream = i.getParcelableExtra(Intent.EXTRA_STREAM);
            if (stream != null) {
                showPage(0);
                importPickedFile(stream, 0);
                return;
            }
            String t = i.getStringExtra(Intent.EXTRA_TEXT);
            if (t != null) {
                String u = extractUrl(t);
                if (u != null) { showPage(0); urlInput.setText(u); fetch(); }
            }
        }
    }
    @Override protected void onDestroy() {
        stopPreview();
        super.onDestroy();
    }
    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == 41 && res == RESULT_OK && data != null && data.getData() != null) {
            importPickedFile(data.getData(), 0);
        }
    }

    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }
    GradientDrawable round(int color, int radius, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color); g.setCornerRadius(dp(radius));
        if (stroke != 0) g.setStroke(dp(1), stroke);
        return g;
    }
    TextView tv(String s, int size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(TypedValue.COMPLEX_UNIT_SP, size * textScale); t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLineSpacing(dp(2), 1f);
        return t;
    }
    GradientDrawable roundStroke(int color, int radius, int strokeColor, int strokeDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color); g.setCornerRadius(dp(radius));
        if (strokeColor != 0) g.setStroke(dp(strokeDp), strokeColor);
        return g;
    }
    // Visible D-pad / keyboard focus ring on every interactive surface (TV).
    StateListDrawable focusBg(int color, int radius, int idleStroke) {
        StateListDrawable st = new StateListDrawable();
        st.addState(new int[]{android.R.attr.state_focused}, roundStroke(color, radius, GOLD, 3));
        st.addState(new int[]{android.R.attr.state_pressed}, roundStroke(color, radius, GOLD, 2));
        st.addState(new int[]{-android.R.attr.state_enabled}, round(CARD2, radius, LINE));
        st.addState(new int[]{}, round(color, radius, idleStroke));
        return st;
    }
    Button btn(String s, boolean primary) {
        Button b = new Button(this);
        b.setText(s); b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15 * textScale); b.setAllCaps(false);
        b.setTextColor(primary ? ON_GOLD : TEXT);
        b.setBackground(focusBg(primary ? GOLD : CARD2, 14, primary ? 0 : LINE));
        b.setPadding(dp(14), dp(10), dp(14), dp(10));
        b.setMinHeight(dp(touchDp()));
        b.setFocusable(true);
        return b;
    }
    LinearLayout.LayoutParams lp(int w, int h, int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.topMargin = dp(top); return p;
    }

    // ---------- theme ----------
    void loadTheme() {
        String mode = prefs().getString("theme", "system");
        boolean dark;
        if ("dark".equals(mode)) dark = true;
        else if ("light".equals(mode)) dark = false;
        else dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        if (dark) {
            BG = 0xFF0E0F13; CARD = 0xFF16181F; CARD2 = 0xFF1D2029; GOLD = 0xFFC9A86A;
            TEXT = 0xFFF2EDE3; MUTED = 0xFF9A958A; LINE = 0xFF2A2D38; SELECTED = 0xFF2A2418; ON_GOLD = 0xFF14100A; DANGER = 0xFFF2B8B5;
        } else {
            BG = 0xFFF5F1E8; CARD = 0xFFFFFDF8; CARD2 = 0xFFEFE9DC; GOLD = 0xFF85652B; // AA contrast on light surfaces
            TEXT = 0xFF1C1A15; MUTED = 0xFF6E675A; LINE = 0xFFE2DAC8; SELECTED = 0xFFF3EAD3; ON_GOLD = 0xFFFFFFFF; DANGER = 0xFFB3261E;
        }
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
    }
    SharedPreferences prefs() { return getSharedPreferences("settings", MODE_PRIVATE); }
    boolean animEnabled() {
        try {
            return Settings.Global.getFloat(getContentResolver(),
                    Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f;
        } catch (Exception e) { return true; }
    }
    void fadeIn(View v) {
        if (!animEnabled()) return;
        v.setAlpha(0f); v.setTranslationY(dp(10));
        v.animate().alpha(1f).translationY(0).setDuration(240)
                .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
    }
    TextView chip(String s, boolean active) {
        TextView t = tv(s, 12, active ? ON_GOLD : MUTED, active);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(8), dp(7), dp(8), dp(7));
        t.setBackground(round(active ? GOLD : CARD2, 999, active ? 0 : LINE));
        return t;
    }
    LinearLayout cardBox() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(round(CARD, 20, LINE));
        c.setPadding(dp(16), dp(16), dp(16), dp(16));
        return c;
    }
    ScrollView pageScroll(LinearLayout content) {
        ScrollView s = new ScrollView(this);
        s.setBackgroundColor(BG);
        s.setFillViewport(true);
        content.setOrientation(LinearLayout.VERTICAL);
        int padH = isTv ? 48 : isWide ? 28 : 20;
        content.setPadding(dp(padH), dp(isTv ? 36 : 24), dp(padH), dp(32));
        // Cap the reading width on tablet/Chromebook/TV instead of stretching.
        int maxW = isTv ? 1240 : isExpanded ? 1180 : isWide ? 900 : 0;
        FrameLayout wrap = new FrameLayout(this);
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(
                maxW > 0 ? Math.min(dp(maxW), -1) : -1, -2);
        if (maxW > 0) cp.width = dp(maxW);
        cp.gravity = Gravity.CENTER_HORIZONTAL;
        wrap.addView(content, cp);
        s.addView(wrap, new FrameLayout.LayoutParams(-1, -2));
        return s;
    }
    // Two columns on wide windows, one stacked column on phones.
    LinearLayout columns(LinearLayout a, LinearLayout b, float weightB) {
        boolean two = winWdp >= 720 || isTv;
        LinearLayout cols = new LinearLayout(this);
        cols.setOrientation(two ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        a.setOrientation(LinearLayout.VERTICAL);
        b.setOrientation(LinearLayout.VERTICAL);
        if (two) {
            cols.addView(a, new LinearLayout.LayoutParams(0, -2, 1f));
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, -2, weightB);
            bp.setMarginStart(dp(18));
            cols.addView(b, bp);
        } else {
            cols.addView(a, new LinearLayout.LayoutParams(-1, -2));
            cols.addView(b, lp(-1, -2, 0));
        }
        return cols;
    }

    void buildUi() {
        computeLayout();
        FrameLayout all = new FrameLayout(this);
        all.setBackgroundColor(BG);
        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(isWide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        all.addView(shell, new FrameLayout.LayoutParams(-1, -1));

        String[] icons = {"", "", "", ""}; // text-only nav: no glyph that can render as tofu
        String[] names = {"الرئيسية", "السجل", "الأدوات", "الإعدادات"};
        navBtns = new Button[4];

        if (isWide) {
            // Navigation rail (foldable / tablet / Chromebook) or side menu (TV).
            LinearLayout rail = new LinearLayout(this);
            rail.setOrientation(LinearLayout.VERTICAL);
            rail.setBackgroundColor(CARD);
            rail.setPadding(dp(12), dp(isTv ? 36 : 20), dp(12), dp(16));
            TextView mark = tv("S", isExpanded ? 22 : 18, ON_GOLD, true);
            mark.setGravity(Gravity.CENTER);
            mark.setBackground(round(GOLD, 18, 0));
            LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(dp(52), dp(52));
            mp.gravity = Gravity.CENTER_HORIZONTAL;
            rail.addView(mark, mp);
            if (isExpanded) {
                TextView appName = tv("Snatch", 17, TEXT, true);
                appName.setGravity(Gravity.CENTER);
                rail.addView(appName, lp(-1, -2, 10));
                TextView appSub = tv("اخطف مقطعك بسرعة", 11, MUTED, false);
                appSub.setGravity(Gravity.CENTER);
                rail.addView(appSub, lp(-1, -2, 2));
            }
            for (int i = 0; i < 4; i++) {
                Button b = new Button(this);
                b.setText(names[i]);
                b.setTextSize(TypedValue.COMPLEX_UNIT_SP, (isExpanded ? 15 : 11) * textScale);
                b.setAllCaps(false);
                b.setGravity(isExpanded ? Gravity.CENTER_VERTICAL | Gravity.START : Gravity.CENTER);
                b.setMinHeight(dp(isTv ? 62 : 56));
                b.setFocusable(true);
                final int idx = i;
                b.setOnClickListener(v -> showPage(idx));
                navBtns[i] = b;
                rail.addView(b, lp(-1, -2, i == 0 ? 22 : 8));
            }
            View spacer = new View(this);
            rail.addView(spacer, new LinearLayout.LayoutParams(-1, 0, 1f));
            TextView ver = chip("v" + currentVersionName(), false);
            ver.setGravity(Gravity.CENTER);
            rail.addView(ver, lp(-1, -2, 8));
            shell.addView(rail, new LinearLayout.LayoutParams(dp(isExpanded ? 224 : 96), -1));
        }

        FrameLayout pages = new FrameLayout(this);
        shell.addView(pages, new LinearLayout.LayoutParams(isWide ? 0 : -1, isWide ? -1 : 0, 1f));
        homePage = buildHomePage();
        historyPage = buildHistoryPage();
        toolsPage = buildToolsPage();
        settingsPage = buildSettingsPage();
        pages.addView(homePage, new FrameLayout.LayoutParams(-1, -1));
        pages.addView(historyPage, new FrameLayout.LayoutParams(-1, -1));
        pages.addView(toolsPage, new FrameLayout.LayoutParams(-1, -1));
        pages.addView(settingsPage, new FrameLayout.LayoutParams(-1, -1));

        if (!isWide) {
            LinearLayout nav = new LinearLayout(this);
            nav.setOrientation(LinearLayout.HORIZONTAL);
            nav.setBackgroundColor(CARD);
            nav.setPadding(dp(10), dp(8), dp(10), dp(10));
            for (int i = 0; i < 4; i++) {
                Button b = new Button(this);
                b.setText(names[i]);
                b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f * textScale);
                b.setAllCaps(false);
                b.setLineSpacing(dp(1), 1f);
                b.setMinHeight(dp(56));
                b.setFocusable(true);
                final int idx = i;
                b.setOnClickListener(v -> showPage(idx));
                navBtns[i] = b;
                LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(0, -2, 1f);
                if (i > 0) pp.setMarginStart(dp(6));
                nav.addView(b, pp);
            }
            shell.addView(nav, new LinearLayout.LayoutParams(-1, -2));
        }

        if (!uiBuiltOnce) {
            splash = new LinearLayout(this);
            splash.setOrientation(LinearLayout.VERTICAL);
            splash.setGravity(Gravity.CENTER);
            splash.setBackgroundColor(BG);
            TextView mark = tv("S", 40, ON_GOLD, true);
            mark.setGravity(Gravity.CENTER);
            mark.setBackground(round(GOLD, 28, 0));
            splash.addView(mark, new LinearLayout.LayoutParams(dp(84), dp(84)));
            TextView st = tv("Snatch", 24, TEXT, true);
            st.setGravity(Gravity.CENTER);
            splash.addView(st, lp(-1, -2, 16));
            TextView ss = tv("اخطف مقطعك بأعلى جودة وبدون علامة مائية", 13, MUTED, false);
            ss.setGravity(Gravity.CENTER);
            splash.addView(ss, lp(-1, -2, 4));
            all.addView(splash, new FrameLayout.LayoutParams(-1, -1));
        }

        setContentView(all);
        showPage(currentPage);
        if (!uiBuiltOnce) {
            uiBuiltOnce = true;
            splash.postDelayed(() -> {
                if (animEnabled()) splash.animate().alpha(0f).setDuration(240)
                        .withEndAction(() -> splash.setVisibility(View.GONE)).start();
                else splash.setVisibility(View.GONE);
            }, animEnabled() ? 650 : 60);
        }
        if (isTv && fetchBtn != null) fetchBtn.postDelayed(() -> fetchBtn.requestFocus(), 700);
    }

    void showPage(int idx) {
        currentPage = idx;
        View[] ps = {homePage, historyPage, toolsPage, settingsPage};
        for (int i = 0; i < 4; i++) {
            if (ps[i] == null) continue;
            ps[i].setVisibility(i == idx ? View.VISIBLE : View.GONE);
            navBtns[i].setTextColor(i == idx ? ON_GOLD : MUTED);
            navBtns[i].setBackground(focusBg(i == idx ? GOLD : CARD, 14, 0));
        }
        if (idx == 1) renderHistory();
        if (idx == 2) refreshModelStatus();
        fadeIn(ps[idx]);
    }

    View buildHomePage() {
        LinearLayout root = new LinearLayout(this);
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.addView(tv("Snatch", 28, TEXT, true));
        titles.addView(tv("اخطف مقطعك بأعلى جودة وبدون علامة مائية", 13, GOLD, false), lp(-1, -2, 3));
        head.addView(titles, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView ver = chip("v" + currentVersionName(), false);
        head.addView(ver);
        root.addView(head);

        updateBanner = cardBox();
        updateBanner.setBackground(round(SELECTED, 18, GOLD));
        updateBannerText = tv("", 14, TEXT, true);
        updateBanner.addView(updateBannerText);
        Button updBtn = btn("عرض التحديث وتثبيته", true);
        updBtn.setOnClickListener(v -> { if (pendingUpdate != null) showUpdateDialog(pendingUpdate); });
        updateBanner.addView(updBtn, lp(-1, -2, 10));
        updateBanner.setVisibility(View.GONE);
        root.addView(updateBanner, lp(-1, -2, 16));

        LinearLayout colA = new LinearLayout(this);
        LinearLayout colB = new LinearLayout(this);

        LinearLayout pasteCard = cardBox();
        pasteCard.addView(tv("رابط المقطع", 15, TEXT, true));
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        String[] plats = {"TikTok", "Instagram", "X", "YouTube"};
        platformChips = new TextView[4];
        for (int i = 0; i < 4; i++) {
            platformChips[i] = chip(plats[i], false);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1f);
            if (i > 0) p.setMarginStart(dp(6));
            chips.addView(platformChips[i], p);
        }
        pasteCard.addView(chips, lp(-1, -2, 10));

        urlInput = new EditText(this);
        urlInput.setHint("الصق رابط المقطع هنا…");
        urlInput.setHintTextColor(MUTED);
        urlInput.setTextColor(TEXT);
        urlInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15 * textScale);
        urlInput.setSingleLine(false);
        urlInput.setMinLines(2);
        urlInput.setGravity(Gravity.TOP | Gravity.START);
        urlInput.setBackground(round(CARD2, 16, LINE));
        urlInput.setPadding(dp(16), dp(14), dp(16), dp(14));
        urlInput.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        urlInput.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        pasteCard.addView(urlInput, lp(-1, -2, 12));
        urlInput.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {
                updatePlatformChips(detectPlatform(s.toString()));
            }
            public void afterTextChanged(Editable s) {}
        });

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button pasteBtn = btn("لصق من الحافظة", false);
        pasteBtn.setOnClickListener(v -> pasteFromClipboard());
        Button clearBtn = btn("مسح", false);
        clearBtn.setOnClickListener(v -> { urlInput.setText(""); current = null; resultCard.setVisibility(View.GONE); if (resultPlaceholder != null) resultPlaceholder.setVisibility(View.VISIBLE); statusText.setText(""); });
        row.addView(pasteBtn, new LinearLayout.LayoutParams(0, -2, 2f));
        LinearLayout.LayoutParams pc = new LinearLayout.LayoutParams(0, -2, 1f);
        pc.setMarginStart(dp(10));
        row.addView(clearBtn, pc);
        pasteCard.addView(row, lp(-1, -2, 10));

        fetchBtn = btn("جلب المقطع", true);
        fetchBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16 * textScale);
        fetchBtn.setOnClickListener(v -> fetch());
        pasteCard.addView(fetchBtn, lp(-1, -2, 10));
        colA.addView(pasteCard, lp(-1, -2, 18));

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100); progress.setVisibility(View.GONE);
        colA.addView(progress, lp(-1, dp(6), 16));
        statusText = tv("", 13, MUTED, false);
        colA.addView(statusText, lp(-1, -2, 6));

        resultPlaceholder = cardBox();
        TextView phMark = tv("S", 26, GOLD, true);
        phMark.setGravity(Gravity.CENTER);
        resultPlaceholder.addView(phMark);
        TextView phTitle = tv("النتيجة بتظهر هنا", 16, TEXT, true);
        phTitle.setGravity(Gravity.CENTER);
        resultPlaceholder.addView(phTitle, lp(-1, -2, 8));
        TextView phDesc = tv("الصق رابطًا من TikTok أو Instagram أو X أو YouTube، وبتظهر الصورة والجودات الحقيقية وأزرار التحميل وحذف الموسيقى.", 13, MUTED, false);
        phDesc.setGravity(Gravity.CENTER);
        resultPlaceholder.addView(phDesc, lp(-1, -2, 6));
        colB.addView(resultPlaceholder, lp(-1, -2, 18));

        resultCard = cardBox();
        resultCard.setVisibility(View.GONE);
        thumbView = new ImageView(this);
        thumbView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumbView.setBackground(round(CARD2, 14, 0));
        thumbView.setClipToOutline(true);
        resultCard.addView(thumbView, new LinearLayout.LayoutParams(-1, dp(isWide ? 280 : 200)));
        titleText = tv("", 16, TEXT, true);
        titleText.setMaxLines(3);
        resultCard.addView(titleText, lp(-1, -2, 12));
        metaText = tv("", 13, MUTED, false);
        resultCard.addView(metaText, lp(-1, -2, 4));
        resultCard.addView(tv("اختر الجودة", 14, TEXT, true), lp(-1, -2, 14));
        qualityList = new LinearLayout(this);
        qualityList.setOrientation(LinearLayout.VERTICAL);
        resultCard.addView(qualityList, lp(-1, -2, 8));
        bestBtn = btn("تحميل أعلى جودة", true);
        bestBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16 * textScale);
        bestBtn.setOnClickListener(v -> { if (current != null && !current.qualities.isEmpty()) download(current.qualities.get(Math.min(selectedQuality, current.qualities.size() - 1))); });
        resultCard.addView(bestBtn, lp(-1, -2, 14));
        audioBtn = btn("الصوت فقط", false);
        audioBtn.setOnClickListener(v -> { if (current != null && current.audio != null) download(current.audio); });
        resultCard.addView(audioBtn, lp(-1, -2, 10));
        resultCard.addView(tv("حذف الموسيقى بالذكاء الاصطناعي — على جهازك بس، بدون رفع الملف لأي خادم", 13, GOLD, true), lp(-1, -2, 16));
        resultCard.addView(tv("الزر الذهبي يطلع لك مقطع فيديو بصوت نظيف وينحفظ في المعرض. الزرين اللي تحته صوت فقط وينحفظون في الموسيقى.", 12, MUTED, false), lp(-1, -2, 6));
        applyVideoBtn = btn("فيديو بدون موسيقى", true);
        applyVideoBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16 * textScale);
        applyVideoBtn.setOnClickListener(v -> startSeparation(2, null, null));
        resultCard.addView(applyVideoBtn, lp(-1, -2, 10));
        LinearLayout sepRow = new LinearLayout(this);
        sepRow.setOrientation(LinearLayout.HORIZONTAL);
        noMusicBtn = btn("صوت فقط بدون موسيقى", false);
        noMusicBtn.setOnClickListener(v -> startSeparation(0, null, null));
        musicOnlyBtn = btn("موسيقى فقط (صوت)", false);
        musicOnlyBtn.setOnClickListener(v -> startSeparation(1, null, null));
        sepRow.addView(noMusicBtn, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams smp = new LinearLayout.LayoutParams(0, -2, 1f);
        smp.setMarginStart(dp(10));
        sepRow.addView(musicOnlyBtn, smp);
        resultCard.addView(sepRow, lp(-1, -2, 10));
        colB.addView(resultCard, lp(-1, -2, 18));

        LinearLayout toolsCard = cardBox();
        toolsCard.addView(tv("أدوات المقطع", 16, TEXT, true));
        toolsCard.addView(tv("حذف الموسيقى من ملف عندك، إدارة نموذج الذكاء الاصطناعي، وصيغة الصوت الناتج — كلها في صفحة الأدوات.", 13, MUTED, false), lp(-1, -2, 4));
        Button goTools = btn("فتح الأدوات", false);
        goTools.setOnClickListener(v -> showPage(2));
        toolsCard.addView(goTools, lp(-1, -2, 12));
        colA.addView(toolsCard, lp(-1, -2, 14));

        root.addView(columns(colA, colB, 1.15f));
        TextView foot = tv("الملفات تنحفظ في المعرض (Movies/Snatch) والصوت في Music. تقدر بعد تشارك الرابط للتطبيق من أي تطبيق ثاني. المحتوى الخاص أو المحذوف أو المدفوع ما يتحمّل.", 12, MUTED, false);
        root.addView(foot, lp(-1, -2, 20));
        return pageScroll(root);
    }

    void updatePlatformChips(String detected) {
        if (platformChips == null) return;
        String[] plats = {"TikTok", "Instagram", "X", "YouTube"};
        for (int i = 0; i < 4; i++) {
            boolean active = plats[i].equals(detected);
            platformChips[i].setTextColor(active ? ON_GOLD : MUTED);
            platformChips[i].setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            platformChips[i].setBackground(round(active ? GOLD : CARD2, 999, active ? 0 : LINE));
        }
    }
    void pasteFromClipboard() {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null && cm.hasPrimaryClip()) {
            ClipData cd = cm.getPrimaryClip();
            if (cd != null && cd.getItemCount() > 0) {
                CharSequence t = cd.getItemAt(0).coerceToText(this);
                String u = t == null ? null : extractUrl(t.toString());
                urlInput.setText(u != null ? u : (t == null ? "" : t.toString()));
                if (u != null) fetch();
                return;
            }
        }
        toast("الحافظة فاضية");
    }

    View buildHistoryPage() {
        LinearLayout root = new LinearLayout(this);
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        historyTitle = tv("السجل الخاص", 24, TEXT, true);
        head.addView(historyTitle, new LinearLayout.LayoutParams(0, -2, 1f));
        Button clearBtn = btn("مسح الكل", false);
        clearBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12 * textScale);
        clearBtn.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("مسح السجل؟")
                .setMessage("بينمسح سجل الروابط من التطبيق بس، والملفات اللي حمّلتها تبقى في المعرض.")
                .setPositiveButton("مسح", (d, w) -> {
                    getSharedPreferences("hist", MODE_PRIVATE).edit().clear().apply();
                    renderHistory(); toast("انمسح السجل");
                })
                .setNegativeButton("إلغاء", null).show());
        head.addView(clearBtn);
        root.addView(head);
        root.addView(tv("آخر المقاطع اللي جلبتها، محفوظة على جهازك بس.", 13, MUTED, false), lp(-1, -2, 4));

        historySearch = new EditText(this);
        historySearch.setHint("ابحث بالعنوان أو المنصة…");
        historySearch.setHintTextColor(MUTED);
        historySearch.setTextColor(TEXT);
        historySearch.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14 * textScale);
        historySearch.setSingleLine(true);
        historySearch.setBackground(focusBg(CARD2, 14, LINE));
        historySearch.setPadding(dp(16), dp(12), dp(16), dp(12));
        historySearch.setMinHeight(dp(touchDp()));
        if (!histQuery.isEmpty()) historySearch.setText(histQuery);
        historySearch.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence cs, int a, int b, int c) {}
            public void onTextChanged(CharSequence cs, int a, int b, int c) {
                histQuery = cs.toString().trim();
                renderHistory();
            }
            public void afterTextChanged(Editable e) {}
        });
        root.addView(historySearch, lp(-1, -2, 14));
        root.addView(segmented(new String[]{"الأحدث", "الأقدم", "حسب المنصة"}, histSort, i -> {
            histSort = i;
            renderHistory();
        }), lp(-1, -2, 10));
        historyList = new LinearLayout(this);
        historyList.setOrientation(LinearLayout.VERTICAL);
        root.addView(historyList, lp(-1, -2, 16));
        return pageScroll(root);
    }

    // segmented control helper: returns row; onPick receives index
    interface PickCb { void onPick(int i); }
    LinearLayout segmented(String[] options, int selected, PickCb cb) {
        LinearLayout rowL = new LinearLayout(this);
        rowL.setOrientation(LinearLayout.HORIZONTAL);
        Button[] bs = new Button[options.length];
        for (int i = 0; i < options.length; i++) {
            Button b = new Button(this);
            b.setText(options[i]); b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13 * textScale); b.setAllCaps(false);
            b.setPadding(dp(6), dp(9), dp(6), dp(9));
            b.setMinHeight(dp(touchDp()));
            b.setFocusable(true);
            final int idx = i;
            b.setOnClickListener(v -> {
                for (int j = 0; j < bs.length; j++) {
                    bs[j].setTextColor(j == idx ? ON_GOLD : MUTED);
                    bs[j].setBackground(focusBg(j == idx ? GOLD : CARD2, 12, j == idx ? 0 : LINE));
                }
                cb.onPick(idx);
            });
            bs[i] = b;
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1f);
            if (i > 0) p.setMarginStart(dp(6));
            rowL.addView(b, p);
        }
        for (int j = 0; j < bs.length; j++) {
            bs[j].setTextColor(j == selected ? ON_GOLD : MUTED);
            bs[j].setBackground(focusBg(j == selected ? GOLD : CARD2, 12, j == selected ? 0 : LINE));
        }
        return rowL;
    }
    LinearLayout settingCard(String title, String desc) {
        LinearLayout c = cardBox();
        c.addView(tv(title, 15, TEXT, true));
        if (desc != null) c.addView(tv(desc, 12, MUTED, false), lp(-1, -2, 3));
        return c;
    }


    View buildToolsPage() {
        LinearLayout root = new LinearLayout(this);
        root.addView(tv("الأدوات", 24, TEXT, true));
        root.addView(tv("معالجة على جهازك بس، بدون رفع ملفاتك لأي خادم.", 13, MUTED, false), lp(-1, -2, 4));
        LinearLayout tcolA = new LinearLayout(this);
        LinearLayout tcolB = new LinearLayout(this);

        LinearLayout sepCard = cardBox();
        sepCard.addView(tv("حذف الموسيقى من ملف عندك", 16, TEXT, true));
        sepCard.addView(tv("اختر أي مقطع صوت أو فيديو من جهازك. إذا كان فيديو، الخيار الأول والأبرز يطلع لك مقطع فيديو بدون موسيقى وينحفظ في المعرض، وتقدر بعد تطلع صوت فقط أو موسيقى فقط. ينعزل الصوت البشري عن الموسيقى بجودة ممتازة على الجهاز نفسه وبدون اتصال بعد تجهيز النموذج. أول مرة بينزّل نموذج الذكاء الاصطناعي مرة واحدة (66.8 MB) ويتحقق من بصمته. الصدى والريفيرب والكورال قد يبقى منها أثر بسيط حسب المقطع.", 13, MUTED, false), lp(-1, -2, 6));
        pickFileBtn = btn("اختيار ملف من الجهاز", true);
        pickFileBtn.setOnClickListener(v -> pickFile());
        sepCard.addView(pickFileBtn, lp(-1, -2, 14));
        tcolA.addView(sepCard, lp(-1, -2, 16));

        LinearLayout saveCard = cardBox();
        saveCard.addView(tv("أماكن الحفظ", 16, TEXT, true));
        saveCard.addView(tv("الفيديو ينحفظ في المعرض داخل Movies/Snatch، والصوت في Music/Snatch. تقدر بعد تشارك أي رابط أو ملف للتطبيق من التطبيقات الثانية.", 13, MUTED, false), lp(-1, -2, 6));
        Button galleryBtn = btn("فتح المعرض", false);
        galleryBtn.setOnClickListener(v -> {
            try {
                Intent gi = new Intent(Intent.ACTION_VIEW,
                        android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
                startActivity(gi);
            } catch (Exception e) { toast("ما لقيت تطبيق معرض يفتح"); }
        });
        saveCard.addView(galleryBtn, lp(-1, -2, 12));
        tcolA.addView(saveCard, lp(-1, -2, 12));

        // vocal separation model
        LinearLayout mCard = settingCard("نموذج حذف الموسيقى",
                "نموذج UVR-MDX-NET Voc FT يشتغل على جهازك بس، والمعالجة خاصة وبدون اتصال بعد تنزيله مرة واحدة (66.8 MB) مع تحقق من بصمته SHA-256.");
        modelStatusText = tv("", 13, TEXT, false);
        mCard.addView(modelStatusText, lp(-1, -2, 10));
        LinearLayout mRow = new LinearLayout(this);
        mRow.setOrientation(LinearLayout.HORIZONTAL);
        Button modelDlBtn = btn("تنزيل النموذج الحين", true);
        modelDlBtn.setOnClickListener(v -> downloadModelFromSettings());
        Button modelDelBtn = btn("حذف النموذج", false);
        modelDelBtn.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("حذف النموذج؟")
                .setMessage("بتستعيد 66.8 MB، وميزة حذف الموسيقى بتحتاج تنزيله من جديد أول استخدام.")
                .setPositiveButton("حذف", (d, w) -> {
                    AudioEngine.deleteModel(this);
                    refreshModelStatus();
                    toast("انحذف النموذج");
                })
                .setNegativeButton("إلغاء", null).show());
        mRow.addView(modelDlBtn, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams mdp = new LinearLayout.LayoutParams(0, -2, 1f);
        mdp.setMarginStart(dp(8));
        mRow.addView(modelDelBtn, mdp);
        mCard.addView(mRow, lp(-1, -2, 10));
        mCard.addView(tv("صيغة ملف الصوت الناتج", 13, TEXT, true), lp(-1, -2, 14));
        String[] fOpts = {"M4A عالي الجودة", "WAV بدون ضغط"};
        String[] fVals = {"m4a", "wav"};
        int fSel = "wav".equals(prefs().getString("sepFormat", "m4a")) ? 1 : 0;
        mCard.addView(segmented(fOpts, fSel, i -> {
            prefs().edit().putString("sepFormat", fVals[i]).apply();
            toast("صيغة الناتج: " + fOpts[i]);
        }), lp(-1, -2, 8));
        tcolB.addView(mCard, lp(-1, -2, 12));
        refreshModelStatus();


        root.addView(columns(tcolA, tcolB, 1f));
        return pageScroll(root);
    }

    View buildSettingsPage() {
        LinearLayout root = new LinearLayout(this);
        root.addView(tv("الإعدادات", 24, TEXT, true));
        root.addView(tv("تفضيلاتك محفوظة على جهازك بس.", 13, MUTED, false), lp(-1, -2, 4));
        LinearLayout scolA = new LinearLayout(this);
        LinearLayout scolB = new LinearLayout(this);

        // default quality
        LinearLayout qCard = settingCard("الجودة الافتراضية", "الجودة اللي تنختار تلقائيًا أول ما ينجلب المقطع.");
        String[] qOpts = {"الأعلى", "1080p", "720p", "480p"};
        String[] qVals = {"best", "1080", "720", "480"};
        int qSel = 0;
        String qCur = prefs().getString("defaultQuality", "best");
        for (int i = 0; i < qVals.length; i++) if (qVals[i].equals(qCur)) qSel = i;
        qCard.addView(segmented(qOpts, qSel, i -> {
            prefs().edit().putString("defaultQuality", qVals[i]).apply();
            toast("الجودة الافتراضية: " + qOpts[i]);
        }), lp(-1, -2, 12));
        scolA.addView(qCard, lp(-1, -2, 16));

        // theme
        LinearLayout tCard = settingCard("المظهر", "فاتح أو داكن أو حسب نظام الجهاز.");
        String[] tOpts = {"حسب النظام", "داكن", "فاتح"};
        String[] tVals = {"system", "dark", "light"};
        int tSel = 0;
        String tCur = prefs().getString("theme", "system");
        for (int i = 0; i < tVals.length; i++) if (tVals[i].equals(tCur)) tSel = i;
        tCard.addView(segmented(tOpts, tSel, i -> {
            prefs().edit().putString("theme", tVals[i]).apply();
            rebuildUiPreserving();
        }), lp(-1, -2, 12));
        scolA.addView(tCard, lp(-1, -2, 12));

        LinearLayout fCard = settingCard("حجم الخط", "يكبّر نصوص التطبيق فوق حجم خط النظام، ويفيد الشاشات الكبيرة والتلفزيون.");
        String[] fsOpts = {"عادي", "كبير", "أكبر"};
        String[] fsVals = {"normal", "large", "xlarge"};
        int fsSel = 0;
        String fsCur = prefs().getString("fontSize", "normal");
        for (int i = 0; i < fsVals.length; i++) if (fsVals[i].equals(fsCur)) fsSel = i;
        fCard.addView(segmented(fsOpts, fsSel, i -> {
            prefs().edit().putString("fontSize", fsVals[i]).apply();
            rebuildUiPreserving();
        }), lp(-1, -2, 12));
        scolA.addView(fCard, lp(-1, -2, 12));

        // updates
        LinearLayout uCard = settingCard("تحديثات التطبيق",
                "التطبيق يفحص إصدارات GitHub للمشروع، وينزّل النسخة الجديدة داخليًا ويتحقق من بصمتها ويثبّتها فوق الحالية بدون حذف وبدون فقدان السجل أو الإعدادات، دون ما تحمّل شيء يدويًا من GitHub. أندرويد يطلب منك ضغطة تأكيد واحدة عند التثبيت، وما يقدر أي تطبيق عادي يتجاوزها.");
        LinearLayout autoRow = new LinearLayout(this);
        autoRow.setOrientation(LinearLayout.HORIZONTAL);
        autoRow.setGravity(Gravity.CENTER_VERTICAL);
        autoRow.addView(tv("فحص التحديثات تلقائيًا عند الفتح", 14, TEXT, false),
                new LinearLayout.LayoutParams(0, -2, 1f));
        Button autoBtn = btn(prefs().getBoolean("autoUpdate", true) ? "مفعّل" : "موقّف", false);
        autoBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13 * textScale);
        autoBtn.setOnClickListener(v -> {
            boolean now = !prefs().getBoolean("autoUpdate", true);
            prefs().edit().putBoolean("autoUpdate", now).apply();
            autoBtn.setText(now ? "مفعّل" : "موقّف");
        });
        autoRow.addView(autoBtn);
        uCard.addView(autoRow, lp(-1, -2, 12));

        uCard.addView(tv("رابط مصدر التحديث (GitHub Releases)", 13, TEXT, true), lp(-1, -2, 14));
        updateUrlInput = new EditText(this);
        updateUrlInput.setText(updateSourceUrl());
        updateUrlInput.setTextColor(TEXT); updateUrlInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13 * textScale);
        updateUrlInput.setSingleLine(true);
        updateUrlInput.setBackground(round(CARD2, 12, LINE));
        updateUrlInput.setPadding(dp(12), dp(10), dp(12), dp(10));
        updateUrlInput.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        updateUrlInput.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        uCard.addView(updateUrlInput, lp(-1, -2, 8));
        LinearLayout urlRow = new LinearLayout(this);
        urlRow.setOrientation(LinearLayout.HORIZONTAL);
        Button saveUrl = btn("حفظ الرابط", false);
        saveUrl.setOnClickListener(v -> {
            String u = updateUrlInput.getText().toString().trim();
            if (!u.startsWith("https://")) { toast("الرابط لازم يبدأ بـ https://"); return; }
            prefs().edit().putString("updateUrl", u).apply();
            toast("انحفظ رابط مصدر التحديث");
        });
        Button resetUrl = btn("الافتراضي", false);
        resetUrl.setOnClickListener(v -> {
            prefs().edit().putString("updateUrl", DEFAULT_UPDATE_URL).apply();
            updateUrlInput.setText(DEFAULT_UPDATE_URL);
            toast("رجع الرابط الافتراضي");
        });
        urlRow.addView(saveUrl, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams pr = new LinearLayout.LayoutParams(0, -2, 1f);
        pr.setMarginStart(dp(8));
        urlRow.addView(resetUrl, pr);
        uCard.addView(urlRow, lp(-1, -2, 8));

        checkUpdateBtn = btn("فحص التحديثات الحين", true);
        checkUpdateBtn.setOnClickListener(v -> checkUpdate(true));
        uCard.addView(checkUpdateBtn, lp(-1, -2, 12));
        updateStatus = tv("نسختك الحالية: " + currentVersionName() + " (" + currentVersionCode() + ")", 12, MUTED, false);
        uCard.addView(updateStatus, lp(-1, -2, 8));
        scolB.addView(uCard, lp(-1, -2, 16));

        // about
        LinearLayout aCard = settingCard("عن التطبيق",
                "Snatch v" + currentVersionName() + " — اخطف مقطعك بأعلى جودة وبدون علامة مائية.\n"
                + "TikTok بنسخة نظيفة بدون علامة مائية، وInstagram وX وYouTube بأعلى جودة متاحة مع خيار الصوت فقط.\n"
                + "حذف الموسيقى بنموذج UVR-MDX-NET Voc FT على الجهاز نفسه: من الفيديو يطلع مقطع فيديو بدون موسيقى افتراضيًا وينحفظ في المعرض، أو صوت فقط بدون موسيقى، أو موسيقى فقط.\n"
                + "واجهة مخصصة لكل جهاز: جوال وقابل للطي وتابلت وكروم بوك وتلفزيون أندرويد، مع تنقل بالريموت.\n"
                + "السجل والإعدادات على جهازك بس، وما فيه حسابات ولا تتبع.");
        scolB.addView(aCard, lp(-1, -2, 12));
        root.addView(columns(scolA, scolB, 1f));
        return pageScroll(root);
    }

    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
    void setStatus(String s) { runOnUiThread(() -> statusText.setText(s)); }
    void setBusy(boolean b, String s) {
        busy = b;
        runOnUiThread(() -> {
            fetchBtn.setEnabled(!b); bestBtn.setEnabled(!b); audioBtn.setEnabled(!b);
            if (noMusicBtn != null) noMusicBtn.setEnabled(!b);
            if (musicOnlyBtn != null) musicOnlyBtn.setEnabled(!b);
            if (applyVideoBtn != null) applyVideoBtn.setEnabled(!b);
            if (pickFileBtn != null) pickFileBtn.setEnabled(!b);
            progress.setVisibility(b ? View.VISIBLE : View.GONE);
            if (b) progress.setProgress(0);
            fetchBtn.setText(b ? "جارٍ العمل…" : "جلب المقطع");
            if (s != null) {
                statusText.setText(s);
                boolean err = s.startsWith("تعذر") || s.startsWith("فشل") || s.startsWith("توقف");
                statusText.setTextColor(err ? DANGER : MUTED);
            }
        });
    }

    static String extractUrl(String t) {
        Matcher m = Pattern.compile("https?://[^\\s]+").matcher(t == null ? "" : t);
        return m.find() ? m.group().replaceAll("[)\\]}>\"']+$", "") : null;
    }
    static String detectPlatform(String u) {
        if (u == null) return null;
        String s = u.toLowerCase(Locale.US);
        if (s.contains("tiktok.com")) return "TikTok";
        if (s.contains("instagram.com")) return "Instagram";
        if (s.contains("x.com/") || s.contains("twitter.com")) return "X";
        if (s.contains("youtube.com") || s.contains("youtu.be")) return "YouTube";
        return null;
    }

    void fetch() {
        if (busy) return;
        String raw = urlInput.getText().toString().trim();
        String url = extractUrl(raw);
        if (url == null) { toast("الصق رابط صحيح أول"); return; }
        String platform = detectPlatform(url);
        if (platform == null) { toast("الرابط مو من TikTok أو Instagram أو X أو YouTube"); return; }
        setBusy(true, "أجلب بيانات المقطع من " + platform + "…");
        exec.execute(() -> {
            try {
                MediaInfo info;
                switch (platform) {
                    case "TikTok": info = fetchTikTok(url); break;
                    case "X": info = fetchX(url); break;
                    case "YouTube": info = fetchYouTube(url); break;
                    default: info = fetchInstagram(url);
                }
                if (info.qualities.isEmpty()) throw new Exception("ما لقيت نسخة فيديو قابلة للتحميل في هذا الرابط.");
                current = info; selectedQuality = defaultQualityIndex(info);
                addHistory(info);
                runOnUiThread(() -> { renderResult(); renderHistory(); });
                setBusy(false, selectedQuality == 0 ? "جاهز. أعلى جودة مختارة افتراضيًا." : "جاهز. انختارت جودتك الافتراضية من الإعدادات.");
                if (pendingSepMode >= 0) {
                    int mode = pendingSepMode;
                    pendingSepMode = -1;
                    runOnUiThread(() -> startSeparation(mode, null, null));
                }
            } catch (Exception e) {
                setBusy(false, "تعذر الجلب: " + friendly(e));
            }
        });
    }

    String friendly(Exception e) {
        String m = e.getMessage() == null ? e.toString() : e.getMessage();
        if (m.contains("401") || m.contains("403")) return "المنصة رفضت الوصول. غالبًا المحتوى خاص أو يحتاج تسجيل دخول، أو صار حد مؤقت. جرّب بعد شوي.";
        if (m.contains("404")) return "الرابط غير موجود أو المقطع محذوف.";
        if (m.toLowerCase(Locale.US).contains("timeout") || m.contains("timed out")) return "انتهت مهلة الاتصال. تحقق من النت وجرّب مرة ثانية.";
        return m;
    }

    int defaultQualityIndex(MediaInfo info) {
        String pref = prefs().getString("defaultQuality", "best");
        if ("best".equals(pref) || info.qualities.isEmpty()) return 0;
        int cap = parseLong(pref) > 0 ? (int) parseLong(pref) : 0;
        if (cap == 0) return 0;
        for (int i = 0; i < info.qualities.size(); i++) {
            int h = qualityHeight(info.qualities.get(i));
            if (h > 0 && h <= cap) return i;
        }
        return info.qualities.size() - 1;
    }
    static int qualityHeight(Quality q) {
        String s = (q.label + " " + (q.detail == null ? "" : q.detail));
        if (s.contains("4K") || s.contains("2160")) return 2160;
        Matcher m = Pattern.compile("(\\d{3,4})p").matcher(s);
        if (m.find()) return Integer.parseInt(m.group(1));
        Matcher d = Pattern.compile("(\\d+)×(\\d+)").matcher(s);
        if (d.find()) return Math.min(Integer.parseInt(d.group(1)), Integer.parseInt(d.group(2)));
        if (s.contains("HD")) return 1080;
        return -1;
    }

    void renderResult() {
        if (resultPlaceholder != null) resultPlaceholder.setVisibility(View.GONE);
        resultCard.setVisibility(View.VISIBLE);
        fadeIn(resultCard);
        titleText.setText(current.title == null || current.title.isEmpty() ? "بدون عنوان" : current.title);
        StringBuilder meta = new StringBuilder(current.platform);
        if (current.durationSec > 0) meta.append(" · ").append(fmtDur(current.durationSec));
        if (current.note != null) meta.append("\n").append(current.note);
        metaText.setText(meta.toString());
        thumbView.setImageBitmap(null);
        if (current.thumb != null) loadThumb(current.thumb, thumbView);
        qualityList.removeAllViews();
        for (int i = 0; i < current.qualities.size(); i++) {
            Quality q = current.qualities.get(i);
            boolean sel = i == selectedQuality;
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setBackground(focusBg(sel ? SELECTED : CARD2, 16, sel ? GOLD : LINE));
            card.setPadding(dp(14), dp(12), dp(14), dp(12));
            card.setMinimumHeight(dp(touchDp()));
            card.setFocusable(true);
            card.setClickable(true);
            TextView radio = tv(sel ? "●" : "○", 16, sel ? GOLD : MUTED, true);
            card.addView(radio);
            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            LinearLayout labelRow = new LinearLayout(this);
            labelRow.setOrientation(LinearLayout.HORIZONTAL);
            labelRow.setGravity(Gravity.CENTER_VERTICAL);
            labelRow.addView(tv(q.label, 15, TEXT, true));
            if (i == 0) {
                TextView b = chip("الأعلى", true);
                b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10 * textScale); b.setPadding(dp(7), dp(3), dp(7), dp(3));
                LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, -2);
                bp.setMarginStart(dp(8));
                labelRow.addView(b, bp);
            }
            if (q.label.contains("بدون علامة")) {
                TextView b = chip("بدون علامة مائية", false);
                b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10 * textScale); b.setPadding(dp(7), dp(3), dp(7), dp(3));
                LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, -2);
                bp.setMarginStart(dp(6));
                labelRow.addView(b, bp);
            }
            texts.addView(labelRow);
            StringBuilder detail = new StringBuilder();
            if (q.detail != null && !q.detail.isEmpty()) detail.append(q.detail);
            if (q.size > 0) {
                if (detail.length() > 0) detail.append(" · ");
                detail.append(fmtSize(q.size));
            }
            if (detail.length() > 0) texts.addView(tv(detail.toString(), 12, MUTED, false), lp(-1, -2, 2));
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, -2, 1f);
            tp.setMarginStart(dp(10));
            card.addView(texts, tp);
            final int idx = i;
            card.setOnClickListener(v -> { selectedQuality = idx; renderResult(); });
            qualityList.addView(card, lp(-1, -2, i == 0 ? 0 : 8));
        }
        bestBtn.setText(selectedQuality == 0 ? "تحميل أعلى جودة"
                : "تحميل: " + current.qualities.get(selectedQuality).label);
        audioBtn.setVisibility(current.audio != null ? View.VISIBLE : View.GONE);
        if (current.audio != null) audioBtn.setText("الصوت فقط" + (current.audio.size > 0 ? " · " + fmtSize(current.audio.size) : ""));
    }

    final Map<String, Bitmap> thumbCache = new HashMap<>();
    void loadThumb(String url, ImageView into) {
        Bitmap cached = thumbCache.get(url);
        if (cached != null) { into.setImageBitmap(cached); return; }
        exec.execute(() -> {
            try {
                Bitmap bm = BitmapFactory.decodeStream(open(url, null).getInputStream());
                if (bm != null) {
                    thumbCache.put(url, bm);
                    runOnUiThread(() -> into.setImageBitmap(bm));
                }
            } catch (Exception ignored) {}
        });
    }

    static String fmtSize(long b) {
        if (b < 1024) return b + " B";
        if (b < 1024 * 1024) return String.format(Locale.US, "%.0f KB", b / 1024.0);
        if (b < 1024L * 1024 * 1024) return String.format(Locale.US, "%.1f MB", b / 1048576.0);
        return String.format(Locale.US, "%.2f GB", b / 1073741824.0);
    }
    static String fmtDur(long s) {
        long h = s / 3600, m = (s % 3600) / 60, sec = s % 60;
        return h > 0 ? String.format(Locale.US, "%d:%02d:%02d", h, m, sec)
                     : String.format(Locale.US, "%d:%02d", m, sec);
    }

    // ---------- history ----------
    void addHistory(MediaInfo info) {
        try {
            SharedPreferences sp = getSharedPreferences("hist", MODE_PRIVATE);
            JSONArray arr = new JSONArray(sp.getString("items", "[]"));
            JSONArray out = new JSONArray();
            JSONObject o = new JSONObject();
            o.put("url", info.sourceUrl); o.put("title", info.title == null ? "" : info.title);
            o.put("platform", info.platform); o.put("time", System.currentTimeMillis());
            if (info.thumb != null) o.put("thumb", info.thumb);
            if (info.durationSec > 0) o.put("duration", info.durationSec);
            out.put(o);
            for (int i = 0; i < arr.length() && out.length() < 30; i++) {
                JSONObject x = arr.getJSONObject(i);
                if (!x.optString("url").equals(info.sourceUrl)) out.put(x);
            }
            sp.edit().putString("items", out.toString()).apply();
        } catch (Exception ignored) {}
    }
    void renderHistory() {
        if (historyList == null) return;
        historyList.removeAllViews();
        try {
            JSONArray arr = new JSONArray(getSharedPreferences("hist", MODE_PRIVATE).getString("items", "[]"));
            if (arr.length() == 0) {
                LinearLayout empty = cardBox();
                empty.addView(tv("لسا ما فيه شيء هنا", 15, TEXT, true));
                empty.addView(tv("أول مقطع تجلبه بيظهر في سجلك الخاص مع صورته، وتقدر تعيد تحميله بضغطة.", 13, MUTED, false), lp(-1, -2, 4));
                historyList.addView(empty);
                return;
            }
            // filter + sort a view of the stored list, keeping original indexes
            List<int[]> order = new ArrayList<>();
            String q = histQuery.toLowerCase(Locale.US);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                if (!q.isEmpty()) {
                    String hay = (o.optString("title") + " " + o.optString("platform") + " "
                            + o.optString("url")).toLowerCase(Locale.US);
                    if (!hay.contains(q)) continue;
                }
                order.add(new int[]{i});
            }
            if (histSort == 1) Collections.reverse(order);
            else if (histSort == 2) {
                order.sort((a, b) -> {
                    try {
                        int c = arr.getJSONObject(a[0]).optString("platform")
                                .compareTo(arr.getJSONObject(b[0]).optString("platform"));
                        return c != 0 ? c : Integer.compare(a[0], b[0]);
                    } catch (Exception e) { return 0; }
                });
            }
            if (order.isEmpty()) {
                LinearLayout empty = cardBox();
                empty.addView(tv("ما فيه نتائج مطابقة", 15, TEXT, true));
                empty.addView(tv("جرّب كلمة ثانية، أو امسح البحث عشان يظهر سجلك كامل.", 13, MUTED, false), lp(-1, -2, 4));
                historyList.addView(empty);
                return;
            }
            int cols = isExpanded ? 3 : winWdp >= 600 ? 2 : 1;
            LinearLayout rowL = null;
            for (int n = 0; n < order.size(); n++) {
                int i = order.get(n)[0];
                JSONObject o = arr.getJSONObject(i);
                if (n % cols == 0) {
                    rowL = new LinearLayout(this);
                    rowL.setOrientation(LinearLayout.HORIZONTAL);
                    historyList.addView(rowL, lp(-1, -2, n == 0 ? 0 : 12));
                }
                View card = historyCard(o, i, cols > 1);
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0, -2, 1f);
                if (n % cols > 0) cp.setMarginStart(dp(12));
                rowL.addView(card, cp);
                if (n == order.size() - 1 && order.size() % cols != 0) {
                    for (int k = order.size() % cols; k < cols; k++) {
                        View filler = new View(this);
                        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(0, 1, 1f);
                        fp.setMarginStart(dp(12));
                        rowL.addView(filler, fp);
                    }
                }
            }
        } catch (Exception e) {
            historyList.addView(tv("تعذر قراءة السجل", 13, MUTED, false));
        }
    }

    View historyCard(JSONObject o, int idx, boolean grid) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(grid ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        if (!grid) card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(focusBg(CARD, 16, LINE));
        card.setPadding(dp(12), dp(12), dp(12), dp(12));
        card.setFocusable(true);

        ImageView th = new ImageView(this);
        th.setScaleType(ImageView.ScaleType.CENTER_CROP);
        th.setBackground(round(CARD2, 12, 0));
        th.setClipToOutline(true);
        if (grid) card.addView(th, new LinearLayout.LayoutParams(-1, dp(130)));
        else card.addView(th, new LinearLayout.LayoutParams(dp(84), dp(64)));
        String thumb = o.optString("thumb", "");
        if (!thumb.isEmpty()) loadThumb(thumb, th);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        String t = o.optString("title");
        TextView label = tv(t.isEmpty() ? o.optString("url") : t, 13, TEXT, true);
        label.setMaxLines(2);
        texts.addView(label);
        StringBuilder meta = new StringBuilder(o.optString("platform"));
        long dur = o.optLong("duration", -1);
        if (dur > 0) meta.append(" · ").append(fmtDur(dur));
        texts.addView(tv(meta.toString(), 11, GOLD, false), lp(-1, -2, 3));
        if (grid) card.addView(texts, lp(-1, -2, 10));
        else {
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, -2, 1f);
            tp.setMarginStart(dp(12));
            card.addView(texts, tp);
        }

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(grid ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        Button again = btn("إعادة تحميل", true);
        again.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11 * textScale);
        again.setPadding(dp(8), dp(6), dp(8), dp(6));
        again.setOnClickListener(v -> {
            showPage(0);
            urlInput.setText(o.optString("url"));
            fetch();
        });
        Button sepHist = btn("بدون موسيقى", false);
        sepHist.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11 * textScale);
        sepHist.setPadding(dp(8), dp(6), dp(8), dp(6));
        sepHist.setOnClickListener(v -> {
            pendingSepMode = 2;
            showPage(0);
            urlInput.setText(o.optString("url"));
            fetch();
        });
        Button del = btn("حذف", false);
        del.setTextColor(DANGER);
        del.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11 * textScale);
        del.setPadding(dp(8), dp(6), dp(8), dp(6));
        del.setOnClickListener(v -> {
            try {
                JSONArray a = new JSONArray(getSharedPreferences("hist", MODE_PRIVATE).getString("items", "[]"));
                JSONArray n = new JSONArray();
                for (int j = 0; j < a.length(); j++) if (j != idx) n.put(a.get(j));
                getSharedPreferences("hist", MODE_PRIVATE).edit().putString("items", n.toString()).apply();
            } catch (Exception ignored) {}
            renderHistory();
        });
        if (o.optString("url").isEmpty()) { again.setVisibility(View.GONE); sepHist.setVisibility(View.GONE); }
        if (grid) {
            actions.addView(again, new LinearLayout.LayoutParams(0, -2, 1.2f));
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, -2, 1.2f);
            sp.setMarginStart(dp(6));
            actions.addView(sepHist, sp);
            LinearLayout.LayoutParams dp2 = new LinearLayout.LayoutParams(0, -2, 0.8f);
            dp2.setMarginStart(dp(6));
            actions.addView(del, dp2);
            card.addView(actions, lp(-1, -2, 10));
        } else {
            actions.addView(again);
            actions.addView(sepHist, lp(-1, -2, 6));
            actions.addView(del, lp(-1, -2, 6));
            LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(-2, -2);
            ap.setMarginStart(dp(10));
            card.addView(actions, ap);
        }
        return card;
    }

    // ---------- vocal separation (حذف الموسيقى) ----------
    void refreshModelStatus() {
        if (modelStatusText == null) return;
        modelStatusText.setText(AudioEngine.modelReady(this)
                ? "النموذج جاهز على جهازك (66.8 MB) — المعالجة تشتغل دون اتصال."
                : "النموذج مو منزل بعد. أول استخدام بينزّله مرة واحدة (66.8 MB).");
    }
    void downloadModelFromSettings() {
        if (busy) return;
        if (AudioEngine.modelReady(this)) { toast("النموذج جاهز أصلًا"); return; }
        sepCancel.set(false);
        setBusy(true, "أنزّل نموذج حذف الموسيقى…");
        exec.execute(() -> {
            try {
                AudioEngine.ensureModel(this, (done, total, stage) -> runOnUiThread(() -> {
                    if (total > 0) progress.setProgress((int) (done * 100 / total));
                    statusText.setText(stage + " " + fmtSize(done) + " / " + fmtSize(total));
                    if (modelStatusText != null)
                        modelStatusText.setText(stage + " " + fmtSize(done) + " / " + fmtSize(total));
                }), sepCancel);
                setBusy(false, "نموذج حذف الموسيقى جاهز ✓");
                runOnUiThread(this::refreshModelStatus);
            } catch (Exception e) {
                setBusy(false, "تعذر تنزيل النموذج: " + friendly(e));
                runOnUiThread(this::refreshModelStatus);
            }
        });
    }
    void pickFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"audio/*", "video/*"});
        try { startActivityForResult(i, 41); }
        catch (Exception e) { toast("ما لقيت تطبيق ملفات يفتح الاختيار"); }
    }
    void importPickedFile(Uri uri, int ignored) {
        if (busy) return;
        setBusy(true, "أستورد الملف…");
        exec.execute(() -> {
            try {
                String name = "ملف";
                try (android.database.Cursor c = getContentResolver().query(uri, null, null, null, null)) {
                    if (c != null && c.moveToFirst()) {
                        int idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                        if (idx >= 0 && c.getString(idx) != null) name = c.getString(idx);
                    }
                } catch (Exception ignored2) {}
                String ext = "";
                int dot = name.lastIndexOf('.');
                if (dot > 0) ext = name.substring(dot);
                File dest = new File(getCacheDir(), "pick_" + System.currentTimeMillis() + ext);
                try (InputStream in = getContentResolver().openInputStream(uri);
                     OutputStream out = new FileOutputStream(dest)) {
                    if (in == null) throw new Exception("ما قدرت أقرأ الملف");
                    byte[] buf = new byte[262144];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                String title = dot > 0 ? name.substring(0, dot) : name;
                boolean hasVideo = AudioEngine.hasVideoTrack(dest);
                setBusy(false, "اختر وش تبي تسوي بالملف");
                runOnUiThread(() -> {
                    String[] opts = hasVideo
                            ? new String[]{"فيديو بدون موسيقى (مقطع — ينحفظ في المعرض)", "صوت فقط بدون موسيقى (ينحفظ في الموسيقى)", "موسيقى فقط (صوت — ينحفظ في الموسيقى)"}
                            : new String[]{"صوت فقط بدون موسيقى (ينحفظ في الموسيقى)", "موسيقى فقط (صوت — ينحفظ في الموسيقى)"};
                    int[] modes = hasVideo ? new int[]{2, 0, 1} : new int[]{0, 1};
                    new AlertDialog.Builder(this)
                            .setTitle(title)
                            .setItems(opts, (d, w) -> startSeparation(modes[w], dest, title))
                            .setNegativeButton("إلغاء", (d, w) -> dest.delete())
                            .show();
                });
            } catch (Exception e) {
                setBusy(false, "تعذر استيراد الملف: " + friendly(e));
            }
        });
    }

    void startSeparation(int mode, File sourceFile, String sourceTitle) {
        if (busy) return;
        if (sourceFile == null && current == null) { toast("اجلب مقطع أول أو اختر ملف من جهازك"); return; }
        if (!AudioEngine.modelReady(this)) {
            new AlertDialog.Builder(this)
                    .setTitle("تنزيل نموذج حذف الموسيقى")
                    .setMessage("أول مرة بس: بينزّل نموذج ذكاء اصطناعي حجمه 66.8 MB ويتحقق من بصمته، وبعدها المعالجة كلها على جهازك وبدون اتصال وبدون رفع ملفاتك لأي خادم.")
                    .setPositiveButton("نزّله وكمل", (d, w) -> runSeparation(mode, sourceFile, sourceTitle))
                    .setNegativeButton("إلغاء", null)
                    .show();
            return;
        }
        runSeparation(mode, sourceFile, sourceTitle);
    }

    void runSeparation(int mode, File sourceFile, String sourceTitle) {
        sepCancel.set(false);
        stopPreview();
        String modeLabel = mode == 0 ? "صوت فقط بدون موسيقى" : mode == 1 ? "موسيقى فقط" : "فيديو بدون موسيقى";
        // dialog UI
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(16), dp(20), dp(8));
        TextView st = tv("أجهّز…", 14, TEXT, false);
        box.addView(st);
        TextView resultInfo = tv("", 13, GOLD, true);
        resultInfo.setVisibility(View.GONE);
        box.addView(resultInfo, lp(-1, -2, 10));
        VideoView videoPreview = new VideoView(this);
        videoPreview.setVisibility(View.GONE);
        videoPreview.setBackground(round(CARD2, 14, 0));
        videoPreview.setOnClickListener(v -> {
            if (videoPreview.isPlaying()) videoPreview.pause();
            else { stopPreview(); videoPreview.start(); }
        });
        box.addView(videoPreview, new LinearLayout.LayoutParams(-1, dp(240)));
        ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(100);
        box.addView(pb, lp(-1, dp(6), 12));
        LinearLayout prevRow = new LinearLayout(this);
        prevRow.setOrientation(LinearLayout.HORIZONTAL);
        Button prevBefore = btn("▶  سماع قبل", false);
        Button prevAfter = btn("▶  سماع بعد", true);
        prevRow.addView(prevBefore, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams pap = new LinearLayout.LayoutParams(0, -2, 1f);
        pap.setMarginStart(dp(10));
        prevRow.addView(prevAfter, pap);
        prevRow.setVisibility(View.GONE);
        box.addView(prevRow, lp(-1, -2, 14));
        Button saveBtn = btn("حفظ النتيجة", true);
        saveBtn.setVisibility(View.GONE);
        box.addView(saveBtn, lp(-1, -2, 10));
        Button cancelBtn = btn("إلغاء المعالجة", false);
        box.addView(cancelBtn, lp(-1, -2, 10));
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("حذف الموسيقى — " + modeLabel)
                .setView(box)
                .setCancelable(false)
                .create();
        dialog.show();
        final File[] tempFiles = new File[6];
        final boolean[] saved = {false};
        cancelBtn.setOnClickListener(v -> {
            if (saveBtn.getVisibility() == View.VISIBLE || st.getText().toString().startsWith("خلصت")
                    || st.getText().toString().startsWith("تعذر") || st.getText().toString().startsWith("أُلغيت")) {
                stopPreview();
                try { videoPreview.stopPlayback(); } catch (Exception ignored) {}
                dialog.dismiss();
                for (File f : tempFiles) if (f != null) f.delete();
            } else {
                sepCancel.set(true);
                st.setText("ألغي…");
            }
        });
        setBusy(true, "حذف الموسيقى: " + modeLabel + "…");
        MediaInfo info = current;
        exec.execute(() -> {
            File src = sourceFile;
            try {
                AudioEngine.Progress prog = (done, total, stage) -> runOnUiThread(() -> {
                    if (total > 0) pb.setProgress((int) Math.min(100, done * 100 / total));
                    boolean bytes = stage.startsWith("أنزّل") || stage.startsWith("أحمّل");
                    st.setText(stage + (total > 0 && bytes
                            ? " " + fmtSize(done) + " / " + fmtSize(total)
                            : total > 0 ? " " + Math.min(100, done * 100 / total) + "%" : ""));
                });
                if (!AudioEngine.modelReady(this)) {
                    AudioEngine.ensureModel(this, prog, sepCancel);
                    runOnUiThread(this::refreshModelStatus);
                }
                String title = sourceTitle;
                if (src == null) {
                    Quality q = info.qualities.get(Math.min(selectedQuality, info.qualities.size() - 1));
                    runOnUiThread(() -> st.setText("أحمّل المقطع بجودته المختارة…"));
                    src = downloadQualityToTemp(q, info, prog);
                    tempFiles[0] = src;
                    title = info.title == null ? "مقطع" : info.title;
                }
                sepSourceFile = src;
                if (mode == 2 && !AudioEngine.hasVideoTrack(src))
                    throw new Exception("هذا الملف ما فيه فيديو. اختر «صوت فقط بدون موسيقى».");
                long t0 = System.currentTimeMillis();
                File rawIn = new File(getCacheDir(), "sep_in_" + t0 + ".raw");
                File rawOut = new File(getCacheDir(), "sep_out_" + t0 + ".raw");
                tempFiles[1] = rawIn; tempFiles[2] = rawOut;
                long frames = AudioEngine.decodeToRaw(src, rawIn, prog, sepCancel);
                double peak;
                try (AudioEngine.RawWriter writer = new AudioEngine.RawWriter(rawOut)) {
                    MdxCore.separate(AudioEngine.modelFile(this), frames,
                            AudioEngine.rawReader(rawIn), writer, mode == 1,
                            (chunk, total) -> runOnUiThread(() -> {
                                pb.setProgress(total > 0 ? chunk * 100 / total : 0);
                                st.setText("أعزل الصوت عن الموسيقى على جهازك… جزء " + chunk + " من " + total);
                            }), sepCancel);
                    peak = writer.peak;
                }
                File m4a = new File(getCacheDir(), "sep_" + t0 + ".m4a");
                tempFiles[3] = m4a;
                AudioEngine.encodeM4a(rawOut, frames, peak, m4a, prog, sepCancel);
                sepPreviewFile = m4a;
                String base = safeName((info != null && sourceFile == null ? info.platform + "-" : "") + title);
                if (base.length() > 50) base = base.substring(0, 50);
                final File saveFile;
                final String saveName, saveMime;
                final boolean saveIsVideo;
                if (mode == 2) {
                    File outVideo = new File(getCacheDir(), "sep_video_" + t0 + ".mp4");
                    tempFiles[4] = outVideo;
                    AudioEngine.muxVideoWithAudio(src, m4a, outVideo, prog, sepCancel);
                    saveFile = outVideo;
                    saveName = base + " - بدون موسيقى.mp4";
                    saveMime = "video/mp4";
                    saveIsVideo = true;
                } else if ("wav".equals(prefs().getString("sepFormat", "m4a"))) {
                    File wav = new File(getCacheDir(), "sep_" + t0 + ".wav");
                    tempFiles[4] = wav;
                    AudioEngine.encodeWav(rawOut, frames, peak, wav, prog, sepCancel);
                    saveFile = wav;
                    saveName = base + " - " + modeLabel + ".wav";
                    saveMime = "audio/wav";
                    saveIsVideo = false;
                } else {
                    saveFile = m4a;
                    saveName = base + " - " + modeLabel + ".m4a";
                    saveMime = "audio/mp4";
                    saveIsVideo = false;
                }
                long secs = (System.currentTimeMillis() - t0) / 1000;
                setBusy(false, "خلص حذف الموسيقى ✓");
                final String finalTitle = title;
                runOnUiThread(() -> {
                    pb.setProgress(100);
                    st.setText("خلصت المعالجة في " + secs + " ثانية على جهازك. عاين قبل وبعد، وإذا عجبتك احفظها."
                            + "\nتنبيه: الصدى والريفيرب والكورال قد يبقى منها أثر بسيط حسب المقطع.");
                    resultInfo.setVisibility(View.VISIBLE);
                    if (saveIsVideo) {
                        resultInfo.setText("الناتج: مقطع فيديو بدون موسيقى — بينحفظ في المعرض (Movies/Snatch) باسم: " + saveName + "\nاضغط الفيديو للتشغيل والإيقاف.");
                        videoPreview.setVisibility(View.VISIBLE);
                        try {
                            videoPreview.setVideoPath(saveFile.getAbsolutePath());
                            videoPreview.seekTo(1);
                        } catch (Exception ignored) {}
                        saveBtn.setText("حفظ الفيديو في المعرض");
                    } else {
                        resultInfo.setText("الناتج: ملف صوت فقط — بينحفظ في الموسيقى (Music/Snatch) باسم: " + saveName);
                        saveBtn.setText("حفظ الصوت في الموسيقى");
                    }
                    prevRow.setVisibility(View.VISIBLE);
                    saveBtn.setVisibility(View.VISIBLE);
                    cancelBtn.setText("إغلاق");
                    prevBefore.setOnClickListener(v -> playPreview(sepSourceFile, prevBefore));
                    prevAfter.setOnClickListener(v -> playPreview(sepPreviewFile, prevAfter));
                    saveBtn.setOnClickListener(v -> {
                        if (saved[0]) { toast("انحفظت أصلًا"); return; }
                        saveBtn.setEnabled(false);
                        exec.execute(() -> {
                            try {
                                saveToMediaStore(saveFile, saveName, saveMime, saveIsVideo);
                                saved[0] = true;
                                addHistorySep(finalTitle + " — " + modeLabel,
                                        sourceFile == null && info != null ? info.sourceUrl : "");
                                runOnUiThread(() -> {
                                    renderHistory();
                                    saveBtn.setText("انحفظت ✓ " + saveName);
                                    toast("انحفظت في " + (saveIsVideo ? "المعرض" : "الموسيقى"));
                                });
                            } catch (Exception e) {
                                runOnUiThread(() -> {
                                    saveBtn.setEnabled(true);
                                    toast("تعذر الحفظ: " + friendly(e));
                                });
                            }
                        });
                    });
                });
            } catch (MdxCore.Cancelled c) {
                setBusy(false, "أُلغيت المعالجة");
                runOnUiThread(() -> {
                    st.setText("أُلغيت المعالجة. ما انحفظ شيء.");
                    cancelBtn.setText("إغلاق");
                });
            } catch (Exception e) {
                setBusy(false, "تعذر حذف الموسيقى: " + friendly(e));
                runOnUiThread(() -> {
                    st.setText("تعذر حذف الموسيقى: " + friendly(e));
                    cancelBtn.setText("إغلاق");
                });
            }
        });
    }

    void addHistorySep(String title, String url) {
        try {
            SharedPreferences sp = getSharedPreferences("hist", MODE_PRIVATE);
            JSONArray arr = new JSONArray(sp.getString("items", "[]"));
            JSONArray out = new JSONArray();
            JSONObject o = new JSONObject();
            o.put("url", url == null ? "" : url);
            o.put("title", title);
            o.put("platform", "حذف الموسيقى");
            o.put("time", System.currentTimeMillis());
            out.put(o);
            for (int i = 0; i < arr.length() && out.length() < 30; i++) out.put(arr.get(i));
            sp.edit().putString("items", out.toString()).apply();
        } catch (Exception ignored) {}
    }

    void stopPreview() {
        if (previewPlayer != null) {
            try { previewPlayer.stop(); } catch (Exception ignored) {}
            previewPlayer.release();
            previewPlayer = null;
        }
    }
    void playPreview(File f, Button btn) {
        if (f == null || !f.exists()) { toast("الملف مو جاهز للسماع"); return; }
        boolean wasPlaying = previewPlayer != null && previewPlayer.isPlaying();
        stopPreview();
        if (wasPlaying) return;
        try {
            previewPlayer = new MediaPlayer();
            previewPlayer.setDataSource(f.getAbsolutePath());
            previewPlayer.setOnCompletionListener(mp -> stopPreview());
            previewPlayer.prepare();
            previewPlayer.start();
            toast("يشتغل… اضغط مرة ثانية للإيقاف");
        } catch (Exception e) {
            toast("تعذر تشغيل المعاينة: " + friendly(e));
        }
    }

    // Download a quality into a temp file (no MediaStore save). Caller deletes.
    File downloadQualityToTemp(Quality q, MediaInfo info, AudioEngine.Progress prog) throws Exception {
        ProgressCb cb = (done, total, stage) -> { if (prog != null) prog.on(done, total, stage); };
        long t = System.currentTimeMillis();
        if (q.kind == 5 && "m4a".equals(q.ext)) {
            File f = new File(getCacheDir(), "sepaud_" + t + ".m4a");
            downloadHlsToFile(q.audioUrl != null ? q.audioUrl : q.url, f,
                    (d, tt, st) -> cb.on(d, tt, "أحمّل الصوت (HLS)"));
            return f;
        } else if (q.kind == 5) {
            File v = new File(getCacheDir(), "sepv_" + t + ".mp4");
            File a = new File(getCacheDir(), "sepa_" + t + ".m4a");
            File out = new File(getCacheDir(), "sepmux_" + t + "." + q.ext);
            try {
                downloadHlsToFile(q.url, v, (d, tt, st) -> cb.on(d, tt, "أحمّل الفيديو (HLS)"));
                if (q.audioUrl != null) {
                    downloadHlsToFile(q.audioUrl, a, (d, tt, st) -> cb.on(d, tt, "أحمّل الصوت (HLS)"));
                    mux(v, a, out, q.ext);
                    return out;
                }
                return v;
            } finally { if (q.audioUrl != null) v.delete(); a.delete(); }
        } else if (q.kind == 1) {
            File v = new File(getCacheDir(), "sepv_" + t + ".mp4");
            File a = new File(getCacheDir(), "sepa_" + t + ".m4a");
            File out = new File(getCacheDir(), "sepmux_" + t + "." + q.ext);
            try {
                downloadToFile(q.url, v, (d, tt, s) -> cb.on(d, tt, "أحمّل الفيديو"));
                downloadToFile(q.audioUrl, a, (d, tt, s) -> cb.on(d, tt, "أحمّل الصوت"));
                mux(v, a, out, q.ext);
                return out;
            } finally { v.delete(); a.delete(); }
        } else if (q.kind == 4) {
            String direct = cobaltResolve(info.sourceUrl, true);
            File f = new File(getCacheDir(), "sepaud_" + t + ".mp3");
            downloadToFile(direct, f, (d, tt, s) -> cb.on(d, tt, "أحمّل الصوت"));
            return f;
        } else {
            File f = new File(getCacheDir(), "sepdl_" + t + "." + q.ext);
            downloadToFile(q.url, f, (d, tt, s) -> cb.on(d, tt, "أحمّل المقطع"));
            if (f.length() < 1024) throw new Exception("الملف اللي وصل صغير جدًا، غالبًا المنصة حجبته.");
            return f;
        }
    }

    // ---------- self update ----------
    // Self-update source: GitHub Releases of the public repo (no manual
    // downloading from GitHub needed; the app checks, downloads, verifies
    // the SHA-256 digest when GitHub provides one, and installs over itself).
    static final String DEFAULT_UPDATE_URL =
            "https://api.github.com/repos/vire67/snatch/releases/latest";
    static final String LEGACY_UPDATE_URL = "https://dl.bksc.qzz.io/update.json";
    String updateSourceUrl() {
        String u = prefs().getString("updateUrl", DEFAULT_UPDATE_URL);
        // Migrate installs that still point at the never-published server.
        if (u == null || u.trim().isEmpty() || LEGACY_UPDATE_URL.equals(u.trim()))
            return DEFAULT_UPDATE_URL;
        return u.trim();
    }
    static int[] parseSemver(String v) {
        if (v == null) return new int[]{0, 0, 0};
        String t = v.trim();
        if (t.startsWith("v") || t.startsWith("V")) t = t.substring(1);
        int dash = t.indexOf('-'); if (dash >= 0) t = t.substring(0, dash);
        String[] parts = t.split("\\.");
        int[] out = new int[]{0, 0, 0};
        for (int i = 0; i < Math.min(3, parts.length); i++) {
            try { out[i] = Integer.parseInt(parts[i].replaceAll("[^0-9]", "")); }
            catch (Exception e) { out[i] = 0; }
        }
        return out;
    }
    static int compareSemver(String a, String b) {
        int[] x = parseSemver(a), y = parseSemver(b);
        for (int i = 0; i < 3; i++) if (x[i] != y[i]) return Integer.compare(x[i], y[i]);
        return 0;
    }
    // Normalizes a GitHub release JSON into the internal update manifest:
    // {versionName, notes, size, apkUrl, sha256}. Picks the universal APK
    // asset, else an APK matching this device's ABI.
    JSONObject normalizeGithubRelease(JSONObject rel) throws Exception {
        String tag = rel.optString("tag_name", "");
        JSONArray assets = rel.optJSONArray("assets");
        JSONObject best = null;
        int bestScore = -1;
        if (assets != null) {
            for (int i = 0; i < assets.length(); i++) {
                JSONObject a = assets.getJSONObject(i);
                String name = a.optString("name", "").toLowerCase(Locale.US);
                if (!name.endsWith(".apk")) continue;
                int score = 0;
                if (name.matches("snatch-.*-android\\.apk") || name.equals("video-downloader-android.apk")) score = 100;
                else if (name.contains("android") && name.contains("universal")) score = 90;
                else if (!name.contains("arm64") && !name.contains("armeabi")
                        && !name.contains("x86")) score = 80;
                else {
                    for (String abi : Build.SUPPORTED_ABIS)
                        if (name.contains(abi)) { score = 70; break; }
                }
                if (score > bestScore) { bestScore = score; best = a; }
            }
        }
        if (best == null) throw new Exception("ما فيه ملف APK في أحدث إصدار على GitHub بعد.");
        JSONObject m = new JSONObject();
        String ver = tag.startsWith("v") ? tag.substring(1) : tag;
        m.put("versionName", ver);
        m.put("notes", rel.optString("body", ""));
        m.put("size", best.optLong("size", 0));
        m.put("apkUrl", best.optString("browser_download_url", ""));
        String digest = best.optString("digest", "");
        m.put("sha256", digest.startsWith("sha256:") ? digest.substring(7) : "");
        return m;
    }
    JSONObject pendingUpdate;
    File pendingInstallFile;
    boolean checkingUpdate = false;

    long currentVersionCode() {
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
        } catch (Exception e) { return 2; }
    }
    String currentVersionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) { return "2.0"; }
    }
    void setUpdateStatus(String s) {
        runOnUiThread(() -> { if (updateStatus != null) updateStatus.setText(s); });
    }
    void checkUpdate(boolean manual) {
        if (checkingUpdate) return;
        checkingUpdate = true;
        String url = updateSourceUrl();
        if (manual) setUpdateStatus("أفحص أحدث إصدار…");
        exec.execute(() -> {
            try {
                Map<String, String> headers = new HashMap<>();
                headers.put("Accept", "application/vnd.github+json");
                headers.put("User-Agent", "video-downloader-android");
                JSONObject raw = new JSONObject(httpGet(url, headers));
                boolean github = url.contains("api.github.com") || raw.has("tag_name");
                JSONObject m = github ? normalizeGithubRelease(raw) : raw;
                boolean newer = github
                        ? compareSemver(m.optString("versionName", "0"), currentVersionName()) > 0
                        : m.optLong("versionCode", -1) > currentVersionCode();
                checkingUpdate = false;
                if (newer) {
                    pendingUpdate = m;
                    runOnUiThread(() -> {
                        updateBannerText.setText("فيه تحديث جديد: النسخة " + m.optString("versionName", "")
                                + (m.optLong("size", 0) > 0 ? " · " + fmtSize(m.optLong("size")) : ""));
                        updateBanner.setVisibility(View.VISIBLE);
                        fadeIn(updateBanner);
                        setUpdateStatus("فيه تحديث جديد: " + m.optString("versionName", "")
                                + " — اضغط «فحص التحديثات» أو الشريط في الرئيسية لتثبيته.");
                        if (manual) showUpdateDialog(m);
                    });
                } else {
                    pendingUpdate = null;
                    runOnUiThread(() -> updateBanner.setVisibility(View.GONE));
                    if (manual) setUpdateStatus("نسختك محدّثة. الحالية: " + currentVersionName()
                            + " (" + currentVersionCode() + ")");
                }
            } catch (Exception e) {
                checkingUpdate = false;
                if (manual) setUpdateStatus("تعذر فحص التحديثات: " + friendly(e)
                        + "\nتأكد من اتصالك بالنت، أو جرّب بعد شوي.");
            }
        });
    }
    void showUpdateDialog(JSONObject m) {
        String notes = m.optString("notes", "");
        StringBuilder msg = new StringBuilder();
        msg.append("النسخة الجديدة: ").append(m.optString("versionName", ""));
        if (m.optLong("size", 0) > 0) msg.append("\nالحجم: ").append(fmtSize(m.optLong("size")));
        if (!notes.isEmpty()) msg.append("\n\nوش الجديد:\n").append(notes);
        msg.append("\n\nبينزّل التحديث داخل التطبيق ويتحقق من بصمته، ثم يثبّت فوق نسختك الحالية بدون حذف وبدون فقدان السجل أو الإعدادات. أندرويد بيطلب منك ضغطة تأكيد واحدة عند التثبيت.");
        new AlertDialog.Builder(this)
                .setTitle("تحديث جديد متوفر")
                .setMessage(msg.toString())
                .setPositiveButton("نزّل وثبّت", (d, w) -> downloadUpdate(m))
                .setNegativeButton("بعدين", null)
                .show();
    }
    void downloadUpdate(JSONObject m) {
        String apkUrl = m.optString("apkUrl", "");
        String sha = m.optString("sha256", "").toLowerCase(Locale.US);
        if (apkUrl.isEmpty()) {
            toast("بيانات التحديث ناقصة من مصدر الإصدار");
            return;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(10), dp(22), dp(6));
        TextView label = tv("أنزّل التحديث…", 14, TEXT, false);
        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        box.addView(label);
        box.addView(bar, lp(-1, dp(8), 12));
        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("تحديث التطبيق")
                .setView(box)
                .setCancelable(false)
                .create();
        dlg.show();
        exec.execute(() -> {
            try {
                File dest = new File(getCacheDir(), "update.apk");
                downloadToFile(apkUrl, dest, (done, total, stage) -> runOnUiThread(() -> {
                    if (total > 0) bar.setProgress((int) (done * 100 / total));
                    label.setText("أنزّل التحديث… " + fmtSize(done)
                            + (total > 0 ? " / " + fmtSize(total) : ""));
                }));
                runOnUiThread(() -> label.setText(sha.isEmpty()
                        ? "أجهّز التثبيت…" : "أتحقق من بصمة الملف…"));
                String actual = sha.isEmpty() ? sha : sha256Hex(dest);
                if (!actual.equals(sha)) {
                    dest.delete();
                    runOnUiThread(() -> {
                        dlg.dismiss();
                        new AlertDialog.Builder(this)
                                .setTitle("توقف التحديث")
                                .setMessage("بصمة ملف التحديث ما طابقت البصمة المعلنة، فما ثبّتّ شيء حفاظًا على جهازك. جرّب مرة ثانية لاحقًا.")
                                .setPositiveButton("تمام", null).show();
                    });
                    return;
                }
                runOnUiThread(() -> { dlg.dismiss(); installApk(dest); });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    dlg.dismiss();
                    toast("تعذر تنزيل التحديث: " + friendly(e));
                });
            }
        });
    }
    static String sha256Hex(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[65536]; int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format(Locale.US, "%02x", b));
        return sb.toString();
    }
    void installApk(File apk) {
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            pendingInstallFile = apk;
            new AlertDialog.Builder(this)
                    .setTitle("اسمح بالتثبيت من التطبيق")
                    .setMessage("عشان يثبّت التحديث فوق النسخة الحالية، أندرويد يحتاج تسمح لـ«Snatch» بتثبيت التطبيقات. بتفتح لك صفحة الإعدادات: فعّل السماح ثم ارجع، وبيكمل التثبيت.")
                    .setPositiveButton("افتح الإعدادات", (d, w) -> {
                        Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + getPackageName()));
                        startActivity(i);
                    })
                    .setNegativeButton("إلغاء", (d, w) -> pendingInstallFile = null)
                    .show();
            return;
        }
        pendingInstallFile = null;
        Uri uri = Uri.parse("content://com.bksc.videodownloader.files/update.apk");
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(uri, "application/vnd.android.package-archive");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(i);
        } catch (Exception e) {
            toast("تعذر فتح مثبّت أندرويد: " + e.getMessage());
        }
    }
    @Override protected void onResume() {
        super.onResume();
        if (pendingInstallFile != null && pendingInstallFile.exists()
                && (Build.VERSION.SDK_INT < 26 || getPackageManager().canRequestPackageInstalls())) {
            File f = pendingInstallFile;
            pendingInstallFile = null;
            installApk(f);
        }
    }

    // ---------- download engine ----------
    void download(Quality q) {
        if (busy || current == null) return;
        setBusy(true, "أبدأ التحميل…");
        MediaInfo info = current;
        exec.execute(() -> {
            File tmp1 = null, tmp2 = null, outFile = null;
            try {
                ProgressCb cb = (done, total, stage) -> runOnUiThread(() -> {
                    if (total > 0) progress.setProgress((int) (done * 100 / total));
                    statusText.setText(stage + (total > 0 ? " " + fmtSize(done) + " / " + fmtSize(total) : " " + fmtSize(done)));
                });
                String base = safeName(info.platform + "-" + (info.title == null ? "video" : info.title));
                if (base.length() > 60) base = base.substring(0, 60);
                String fileName;
                if (q.kind == 5 && "m4a".equals(q.ext)) { // audio-only from HLS audio playlist
                    tmp1 = new File(getCacheDir(), "aud_" + System.currentTimeMillis() + ".m4a");
                    downloadHlsToFile(q.audioUrl != null ? q.audioUrl : q.url, tmp1,
                            (d, t, st) -> cb.on(d, t, "أحمّل الصوت (HLS)"));
                    fileName = base + ".m4a";
                    saveToMediaStore(tmp1, fileName, "audio/mp4", false);
                } else if (q.kind == 5) { // HLS fMP4 segments + mux, no re-encode
                    tmp1 = new File(getCacheDir(), "v_" + System.currentTimeMillis() + ".mp4");
                    downloadHlsToFile(q.url, tmp1, (d, t, st) -> cb.on(d, t, "أحمّل الفيديو (HLS)"));
                    if (q.audioUrl != null) {
                        tmp2 = new File(getCacheDir(), "a_" + System.currentTimeMillis() + ".m4a");
                        downloadHlsToFile(q.audioUrl, tmp2, (d, t, st) -> cb.on(d, t, "أحمّل الصوت (HLS)"));
                        setStatus("أدمج الصوت مع الفيديو في ملف واحد…");
                        outFile = new File(getCacheDir(), "out_" + System.currentTimeMillis() + "." + q.ext);
                        mux(tmp1, tmp2, outFile, q.ext);
                        fileName = base + "." + q.ext;
                        saveToMediaStore(outFile, fileName, q.mime, true);
                    } else {
                        fileName = base + "." + q.ext;
                        saveToMediaStore(tmp1, fileName, q.mime, true);
                    }
                } else if (q.kind == 1) { // mux
                    tmp1 = new File(getCacheDir(), "v_" + System.currentTimeMillis() + ".mp4");
                    tmp2 = new File(getCacheDir(), "a_" + System.currentTimeMillis() + ".m4a");
                    downloadToFile(q.url, tmp1, (d, t, s) -> cb.on(d, t, "أحمّل الفيديو"));
                    downloadToFile(q.audioUrl, tmp2, (d, t, s) -> cb.on(d, t, "أحمّل الصوت"));
                    setStatus("أدمج الصوت مع الفيديو في ملف واحد…");
                    outFile = new File(getCacheDir(), "out_" + System.currentTimeMillis() + "." + q.ext);
                    mux(tmp1, tmp2, outFile, q.ext);
                    fileName = base + "." + q.ext;
                    saveToMediaStore(outFile, fileName, q.mime, true);
                } else if (q.kind == 3) { // extract audio from video
                    tmp1 = new File(getCacheDir(), "src_" + System.currentTimeMillis() + ".mp4");
                    downloadToFile(q.url, tmp1, (d, t, s) -> cb.on(d, t, "أحمّل المقطع لاستخراج الصوت"));
                    setStatus("أستخرج الصوت…");
                    outFile = new File(getCacheDir(), "out_" + System.currentTimeMillis() + ".m4a");
                    extractAudio(tmp1, outFile);
                    fileName = base + ".m4a";
                    saveToMediaStore(outFile, fileName, "audio/mp4", false);
                } else if (q.kind == 4) { // cobalt audio
                    String direct = cobaltResolve(info.sourceUrl, true);
                    tmp1 = new File(getCacheDir(), "aud_" + System.currentTimeMillis() + ".mp3");
                    downloadToFile(direct, tmp1, (d, t, s) -> cb.on(d, t, "أحمّل الصوت"));
                    fileName = base + ".mp3";
                    saveToMediaStore(tmp1, fileName, "audio/mpeg", false);
                } else { // direct video or audio
                    boolean isVideo = q.kind == 0;
                    tmp1 = new File(getCacheDir(), "dl_" + System.currentTimeMillis() + "." + q.ext);
                    downloadToFile(q.url, tmp1, (d, t, s) -> cb.on(d, t, isVideo ? "أحمّل الفيديو" : "أحمّل الصوت"));
                    if (tmp1.length() < 1024) throw new Exception("الملف اللي وصل صغير جدًا، غالبًا المنصة حجبته. جرّب مرة ثانية.");
                    fileName = base + "." + q.ext;
                    saveToMediaStore(tmp1, fileName, q.mime, isVideo);
                }
                setBusy(false, "تم التحميل وحُفظ في " + (q.kind == 0 || q.kind == 1 || (q.kind == 5 && !"m4a".equals(q.ext)) ? "المعرض" : "الموسيقى") + ": " + fileName);
                runOnUiThread(() -> toast("تم التحميل ✓"));
            } catch (Exception e) {
                setBusy(false, "تعذر التحميل: " + friendly(e));
            } finally {
                if (tmp1 != null) tmp1.delete();
                if (tmp2 != null) tmp2.delete();
                if (outFile != null) outFile.delete();
            }
        });
    }

    static String safeName(String s) {
        String r = s.replaceAll("[\\\\/:*?\"<>|\\n\\r\\t]", " ").replaceAll("\\s+", " ").trim();
        return r.isEmpty() ? "video" : r;
    }

    void downloadToFile(String url, File dest, ProgressCb cb) throws Exception {
        HttpURLConnection c = open(url, null);
        int code = c.getResponseCode();
        if (code >= 400) throw new Exception("HTTP " + code + " من مصدر الملف");
        long total = c.getContentLengthLong();
        try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(dest)) {
            byte[] buf = new byte[65536];
            long done = 0; int n; long last = 0;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n); done += n;
                if (done - last > 262144) { last = done; cb.on(done, total, ""); }
            }
            cb.on(done, total, "");
            if (done == 0) throw new Exception("وصل ملف فاضي من المصدر");
        } finally { c.disconnect(); }
    }

    // Download an HLS media playlist (fMP4: EXT-X-MAP init segment, then
    // .m4s segments in order) into one concatenated file that MediaExtractor
    // can read for mux(). Each segment is retried a few times on flaky nets.
    void downloadHlsToFile(String playlistUrl, File dest, ProgressCb cb) throws Exception {
        String text = httpGet(playlistUrl, null);
        List<String> parts = new ArrayList<>();
        for (String raw : text.split("\\r?\\n")) {
            String line = raw.trim();
            if (line.startsWith("#EXT-X-MAP:")) {
                Map<String, String> a = hlsAttrs(line.substring("#EXT-X-MAP:".length()));
                if (a.get("URI") != null) parts.add(new URL(new URL(playlistUrl), a.get("URI")).toString());
            } else if (!line.isEmpty() && !line.startsWith("#")) {
                parts.add(new URL(new URL(playlistUrl), line).toString());
            }
        }
        if (parts.isEmpty()) throw new Exception("قائمة HLS فاضية من X");
        long done = 0;
        try (OutputStream out = new FileOutputStream(dest)) {
            for (int i = 0; i < parts.size(); i++) {
                byte[] seg = null; Exception last = null;
                for (int attempt = 0; attempt < 4 && seg == null; attempt++) {
                    try { seg = httpGetBytes(parts.get(i)); }
                    catch (Exception e) {
                        last = e;
                        try { Thread.sleep(1000L * (attempt + 1)); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); throw ie; }
                    }
                }
                if (seg == null) throw last != null ? last : new Exception("تعذر تحميل مقطع HLS");
                out.write(seg); done += seg.length;
                cb.on(done, done * parts.size() / (i + 1), "");
            }
        }
        if (done == 0) throw new Exception("وصل بث HLS فاضي من X");
    }
    byte[] httpGetBytes(String url) throws Exception {
        HttpURLConnection c = open(url, null);
        int code = c.getResponseCode();
        if (code >= 400) { c.disconnect(); throw new Exception("HTTP " + code + " من مقطع HLS"); }
        try (InputStream in = c.getInputStream(); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[65536]; int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            if (bos.size() == 0) throw new Exception("مقطع HLS فاضي");
            return bos.toByteArray();
        } finally { c.disconnect(); }
    }
    static Map<String, String> hlsAttrs(String s) {
        Map<String, String> o = new LinkedHashMap<>();
        Matcher m = Pattern.compile("([A-Z0-9-]+)=(\"[^\"]*\"|[^,]*)").matcher(s);
        while (m.find()) o.put(m.group(1), m.group(2).replaceAll("^\"|\"$", ""));
        return o;
    }

    void saveToMediaStore(File src, String name, String mime, boolean isVideo) throws Exception {
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        Uri collection;
        if (Build.VERSION.SDK_INT >= 29) {
            if (isVideo) {
                collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Snatch");
            } else {
                collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/Snatch");
            }
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        } else {
            collection = isVideo ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI : MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
        }
        Uri uri = getContentResolver().insert(collection, v);
        if (uri == null) throw new Exception("ما قدرت أنشئ ملف في المعرض");
        try (InputStream in = new FileInputStream(src); OutputStream out = getContentResolver().openOutputStream(uri)) {
            if (out == null) throw new Exception("ما قدرت أكتب في المعرض");
            byte[] buf = new byte[65536]; int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            getContentResolver().update(uri, done, null, null);
        }
    }

    // Mux one video track + one audio track without re-encoding.
    void mux(File videoFile, File audioFile, File out, String ext) throws Exception {
        MediaExtractor ve = new MediaExtractor(), ae = new MediaExtractor();
        ve.setDataSource(videoFile.getAbsolutePath());
        ae.setDataSource(audioFile.getAbsolutePath());
        int vTrack = -1, aTrack = -1;
        MediaFormat vFmt = null, aFmt = null;
        for (int i = 0; i < ve.getTrackCount(); i++) {
            MediaFormat f = ve.getTrackFormat(i);
            if (f.getString(MediaFormat.KEY_MIME).startsWith("video/")) { vTrack = i; vFmt = f; break; }
        }
        for (int i = 0; i < ae.getTrackCount(); i++) {
            MediaFormat f = ae.getTrackFormat(i);
            if (f.getString(MediaFormat.KEY_MIME).startsWith("audio/")) { aTrack = i; aFmt = f; break; }
        }
        if (vTrack < 0 || aTrack < 0) throw new Exception("ما لقيت تراكات صالحة للدمج");
        ve.selectTrack(vTrack); ae.selectTrack(aTrack);
        int format = "webm".equals(ext) ? MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
                                        : MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4;
        MediaMuxer muxer = new MediaMuxer(out.getAbsolutePath(), format);
        int vOut, aOut;
        try {
            vOut = muxer.addTrack(vFmt);
            aOut = muxer.addTrack(aFmt);
        } catch (Exception e) {
            muxer.release();
            throw new Exception("جهازك ما يدعم دمج هذا الكودك (" + vFmt.getString(MediaFormat.KEY_MIME) + "). اختر جودة H.264 أقل.");
        }
        muxer.start();
        copyTrack(ve, muxer, vOut);
        copyTrack(ae, muxer, aOut);
        muxer.stop(); muxer.release(); ve.release(); ae.release();
    }
    void extractAudio(File src, File out) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        ex.setDataSource(src.getAbsolutePath());
        int aTrack = -1; MediaFormat aFmt = null;
        for (int i = 0; i < ex.getTrackCount(); i++) {
            MediaFormat f = ex.getTrackFormat(i);
            if (f.getString(MediaFormat.KEY_MIME).startsWith("audio/")) { aTrack = i; aFmt = f; break; }
        }
        if (aTrack < 0) throw new Exception("المقطع ما فيه صوت");
        ex.selectTrack(aTrack);
        MediaMuxer muxer = new MediaMuxer(out.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        int aOut = muxer.addTrack(aFmt);
        muxer.start();
        copyTrack(ex, muxer, aOut);
        muxer.stop(); muxer.release(); ex.release();
    }
    void copyTrack(MediaExtractor ex, MediaMuxer muxer, int outTrack) {
        ByteBuffer buf = ByteBuffer.allocate(8 * 1024 * 1024);
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        while (true) {
            int size = ex.readSampleData(buf, 0);
            if (size < 0) break;
            info.offset = 0; info.size = size;
            info.presentationTimeUs = ex.getSampleTime();
            info.flags = (ex.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                    ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
            muxer.writeSampleData(outTrack, buf, info);
            ex.advance();
        }
    }

    // ---------- HTTP ----------
    HttpURLConnection open(String url, Map<String, String> headers) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(20000); c.setReadTimeout(60000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", UA_MOBILE);
        c.setRequestProperty("Accept-Language", "ar,en;q=0.8");
        if (headers != null) for (Map.Entry<String, String> e : headers.entrySet()) c.setRequestProperty(e.getKey(), e.getValue());
        return c;
    }
    String httpGet(String url, Map<String, String> headers) throws Exception {
        return httpGet(url, headers, 0);
    }
    String httpGet(String url, Map<String, String> headers, int timeoutMs) throws Exception {
        HttpURLConnection c = open(url, headers);
        if (timeoutMs > 0) { c.setConnectTimeout(timeoutMs); c.setReadTimeout(timeoutMs); }
        int code = c.getResponseCode();
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        String body = readAll(in);
        c.disconnect();
        if (code >= 400) throw new Exception("HTTP " + code);
        return body;
    }
    String httpPost(String url, String body, String contentType, Map<String, String> headers) throws Exception {
        HttpURLConnection c = open(url, headers);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", contentType);
        byte[] data = body.getBytes("UTF-8");
        c.setFixedLengthStreamingMode(data.length);
        try (OutputStream out = c.getOutputStream()) { out.write(data); }
        int code = c.getResponseCode();
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        String resp = readAll(in);
        c.disconnect();
        if (code >= 400) throw new Exception("HTTP " + code + " " + resp.substring(0, Math.min(160, resp.length())));
        return resp;
    }
    String readAll(InputStream in) throws Exception {
        if (in == null) return "";
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[16384]; int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        return bos.toString("UTF-8");
    }
    long headSize(String url) {
        try {
            HttpURLConnection c = open(url, null);
            c.setRequestMethod("HEAD");
            long len = c.getContentLengthLong();
            c.disconnect();
            return len;
        } catch (Exception e) { return -1; }
    }
    String resolveRedirect(String url) {
        try {
            HttpURLConnection c = open(url, null);
            c.setInstanceFollowRedirects(false);
            int code = c.getResponseCode();
            String loc = c.getHeaderField("Location");
            c.disconnect();
            if ((code == 301 || code == 302 || code == 303 || code == 307 || code == 308) && loc != null) {
                if (loc.startsWith("/")) loc = new URL(new URL(url), loc).toString();
                return resolveRedirect(loc);
            }
        } catch (Exception ignored) {}
        return url;
    }

    // ---------- TikTok (tikwm: clean HD without watermark) ----------
    MediaInfo fetchTikTok(String url) throws Exception {
        String resolved = resolveRedirect(url);
        String api = "https://www.tikwm.com/api/?hd=1&url=" + URLEncoder.encode(resolved, "UTF-8");
        JSONObject j = new JSONObject(httpGet(api, null, 30000));
        if (j.optInt("code", -1) != 0) throw new Exception("تيك توك: " + j.optString("msg", "تعذر جلب المقطع، يمكن خاص أو محذوف"));
        JSONObject d = j.getJSONObject("data");
        MediaInfo info = new MediaInfo();
        info.platform = "TikTok"; info.sourceUrl = url;
        info.title = d.optString("title");
        info.thumb = d.optString("cover", null);
        info.durationSec = d.optLong("duration", -1);
        String hd = d.optString("hdplay", "");
        String play = d.optString("play", "");
        if (!hd.isEmpty()) {
            Quality q = new Quality("HD نظيف بدون علامة مائية", "أعلى نسخة", hd, "mp4", "video/mp4", 0);
            q.size = d.optLong("hd_size", -1);
            info.qualities.add(q);
        }
        if (!play.isEmpty() && !play.equals(hd)) {
            Quality q = new Quality("نسخة عادية بدون علامة مائية", "", play, "mp4", "video/mp4", 0);
            q.size = d.optLong("size", -1);
            info.qualities.add(q);
        }
        String music = d.optString("music", "");
        if (!music.isEmpty()) {
            Quality a = new Quality("الصوت", "", music, "mp3", "audio/mpeg", 2);
            info.audio = a;
        }
        info.note = "النسخة النظيفة من مصدر تيك توك نفسه، بدون علامة مائية.";
        return info;
    }

    // ---------- X (syndication, then fxTwitter, then vxTwitter fallbacks) ----------
    // Syndication started returning 403 for public posts (verified 2026-12-19),
    // so fxTwitter (full mp4 variant list) and vxTwitter back it up.
    static String xToken(String id) {
        double x = (Double.parseDouble(id) / 1e15) * Math.PI;
        String digits = "0123456789abcdefghijklmnopqrstuvwxyz";
        long ip = (long) x;
        double frac = x - ip;
        StringBuilder sb = new StringBuilder();
        if (ip == 0) sb.append('0');
        StringBuilder rev = new StringBuilder();
        long n = ip;
        while (n > 0) { rev.append(digits.charAt((int) (n % 36))); n /= 36; }
        sb.append(rev.reverse());
        if (frac > 0) {
            sb.append('.');
            for (int i = 0; i < 30 && frac > 1e-12; i++) {
                frac *= 36;
                int dgt = (int) frac;
                sb.append(digits.charAt(dgt));
                frac -= dgt;
            }
        }
        return sb.toString().replaceAll("0+|\\.", "");
    }
    static String xLabel(int h, int vidIndex) {
        return (h >= 2160 ? "4K" : h >= 1440 ? "1440p" : h >= 1080 ? "1080p" : h >= 720 ? "720p" : h >= 480 ? "480p" : h > 0 ? h + "p" : "فيديو")
                + (vidIndex > 1 ? " · فيديو " + vidIndex : "");
    }
    Quality xQuality(String vurl, long bitrate, long durationSec, int vidIndex) {
        Matcher dm = Pattern.compile("/(\\d+)x(\\d+)/").matcher(vurl);
        String dim = ""; int h = 0;
        if (dm.find()) {
            dim = dm.group(1) + "×" + dm.group(2);
            h = Math.min(Integer.parseInt(dm.group(1)), Integer.parseInt(dm.group(2)));
        }
        Quality q = new Quality(xLabel(h, vidIndex), dim, vurl, "mp4", "video/mp4", 0);
        q.height = h;
        if (bitrate > 0 && durationSec > 0) q.size = bitrate / 8 * durationSec;
        return q;
    }
    // X stores some clips (Premium uploads) only as HLS above the mp4
    // ladder: mp4 variants cap at 720p while the master playlist may carry
    // a real 1080p fMP4 variant + separate audio. Surface it (kind=5) only
    // when it truly beats the best mp4 of the same video. Any failure here
    // just leaves the mp4 ladder as-is.
    Quality xHlsQuality(String masterUrl, int maxMp4Short, long durationSec, int vidIndex) {
        try {
            String text = httpGet(masterUrl, null, 10000);
            String[] lines = text.split("\\r?\\n");
            int bestW = 0, bestH = 0, bestShort = 0; long bestBw = 0; String bestUrl = null;
            String bestAudioUrl = null; long bestAudioBr = -1;
            for (int i = 0; i < lines.length; i++) {
                String line = lines[i].trim();
                if (line.startsWith("#EXT-X-MEDIA:")) {
                    Map<String, String> a = hlsAttrs(line.substring("#EXT-X-MEDIA:".length()));
                    if ("AUDIO".equals(a.get("TYPE")) && a.get("URI") != null) {
                        long br = 0;
                        Matcher bm = Pattern.compile("(\\d{4,})").matcher(a.getOrDefault("GROUP-ID", ""));
                        if (bm.find()) br = Long.parseLong(bm.group(1));
                        if (br > bestAudioBr) {
                            bestAudioBr = br;
                            bestAudioUrl = new URL(new URL(masterUrl), a.get("URI")).toString();
                        }
                    }
                } else if (line.startsWith("#EXT-X-STREAM-INF:")) {
                    Map<String, String> a = hlsAttrs(line.substring("#EXT-X-STREAM-INF:".length()));
                    String uri = null;
                    for (int k = i + 1; k < lines.length; k++) {
                        String t = lines[k].trim();
                        if (t.isEmpty()) continue;
                        if (!t.startsWith("#")) uri = t;
                        break;
                    }
                    if (uri == null) continue;
                    Matcher rm = Pattern.compile("(\\d+)x(\\d+)").matcher(a.getOrDefault("RESOLUTION", ""));
                    int w = 0, h = 0;
                    if (rm.find()) { w = Integer.parseInt(rm.group(1)); h = Integer.parseInt(rm.group(2)); }
                    int sh = Math.min(w, h);
                    long bw = 0;
                    try { bw = Long.parseLong(a.getOrDefault("AVERAGE-BANDWIDTH", a.getOrDefault("BANDWIDTH", "0"))); }
                    catch (Exception ignored) {}
                    if (sh > bestShort || (sh == bestShort && bw > bestBw)) {
                        bestShort = sh; bestW = w; bestH = h; bestBw = bw;
                        bestUrl = new URL(new URL(masterUrl), uri).toString();
                    }
                }
            }
            if (bestUrl == null || bestShort == 0 || bestShort <= maxMp4Short) return null;
            Quality q = new Quality(xLabel(bestShort, vidIndex),
                    bestW + "×" + bestH + " · HLS", bestUrl, "mp4", "video/mp4", 5);
            q.height = bestShort;
            q.audioUrl = bestAudioUrl;
            if (bestBw > 0 && durationSec > 0) q.size = bestBw / 8 * durationSec;
            return q;
        } catch (Exception e) { return null; }
    }
    static void xSort(List<Quality> qs) {
        Collections.sort(qs, (a, b) -> a.height != b.height
                ? Integer.compare(b.height, a.height) : Long.compare(b.size, a.size));
    }
    // Honest note when the upload source is bigger than anything X stored:
    // e.g. a 2560x1440 source that X only keeps at 1280x720.
    void xSourceNote(MediaInfo info, int srcW, int srcH, List<Quality> qs) {
        if (srcW <= 0 || srcH <= 0 || qs.isEmpty()) return;
        Quality best = qs.get(0);
        if (Math.min(srcW, srcH) <= best.height) return;
        String dim = best.detail == null ? "" : best.detail.split(" ")[0];
        info.note = "مصدر المقطع " + srcW + "×" + srcH + "، لكن X خزّنه بحد أقصى "
                + (dim.isEmpty() ? best.label : dim) + " (" + best.label + ") — المعروض أعلى نسخة عند X فعليًا، "
                + "ولا توجد نسخة " + Math.min(srcW, srcH) + "p عند X لهذا المقطع.";
    }
    MediaInfo xFinish(MediaInfo info) {
        Quality smallestMp4 = null;
        for (Quality q : info.qualities) if (q.kind == 0) smallestMp4 = q;
        if (smallestMp4 != null) {
            info.audio = new Quality("الصوت", "استخراج من المقطع", smallestMp4.url, "m4a", "audio/mp4", 3);
        } else if (!info.qualities.isEmpty() && info.qualities.get(0).kind == 5
                && info.qualities.get(0).audioUrl != null) {
            info.audio = new Quality("الصوت", "من بث HLS", info.qualities.get(0).url, "m4a", "audio/mp4", 5);
            info.audio.audioUrl = info.qualities.get(0).audioUrl;
        }
        return info;
    }
    MediaInfo fetchXSyndication(String id, String url) throws Exception {
        String api = "https://cdn.syndication.twimg.com/tweet-result?id=" + id + "&lang=ar&token=" + xToken(id);
        JSONObject j = new JSONObject(httpGet(api, null, 8000));
        MediaInfo info = new MediaInfo();
        info.platform = "X"; info.sourceUrl = url;
        info.title = j.optString("text");
        JSONArray media = j.optJSONArray("mediaDetails");
        if (media == null) throw new Exception("المنشور ما فيه فيديو");
        int vidIndex = 0;
        for (int i = 0; i < media.length(); i++) {
            JSONObject md = media.getJSONObject(i);
            JSONObject vi = md.optJSONObject("video_info");
            if (vi == null) continue;
            vidIndex++;
            if (info.thumb == null) info.thumb = md.optString("media_url_https", null);
            if (info.durationSec < 0) info.durationSec = vi.optLong("duration_millis", -1000) / 1000;
            JSONArray variants = vi.optJSONArray("variants");
            if (variants == null) continue;
            List<Quality> qs = new ArrayList<>();
            List<String> masters = new ArrayList<>();
            for (int k = 0; k < variants.length(); k++) {
                JSONObject v = variants.getJSONObject(k);
                if ("video/mp4".equals(v.optString("content_type")))
                    qs.add(xQuality(v.optString("url"), v.optLong("bitrate", 0), info.durationSec, vidIndex));
                else if ("application/x-mpegURL".equals(v.optString("content_type"))
                        && !v.optString("url").isEmpty()) masters.add(v.optString("url"));
            }
            int maxMp4 = 0;
            for (Quality q : qs) maxMp4 = Math.max(maxMp4, q.height);
            for (String master : masters) {
                Quality hq = xHlsQuality(master, maxMp4, info.durationSec, vidIndex);
                if (hq != null) qs.add(hq);
            }
            xSort(qs);
            JSONObject oi = md.optJSONObject("original_info");
            xSourceNote(info, oi != null ? oi.optInt("width", 0) : md.optInt("width", 0),
                    oi != null ? oi.optInt("height", 0) : md.optInt("height", 0), qs);
            info.qualities.addAll(qs);
        }
        if (info.qualities.isEmpty()) throw new Exception("المنشور ما فيه فيديو");
        return xFinish(info);
    }
    MediaInfo fetchXFx(String user, String id, String url) throws Exception {
        JSONObject j = new JSONObject(httpGet("https://api.fxtwitter.com/" + user + "/status/" + id, null, 12000));
        JSONObject t = j.optJSONObject("tweet");
        if (t == null) throw new Exception("fxTwitter: " + j.optString("message", "لا توجد بيانات"));
        MediaInfo info = new MediaInfo();
        info.platform = "X"; info.sourceUrl = url;
        info.title = t.optString("text");
        JSONObject media = t.optJSONObject("media");
        JSONArray vids = media == null ? null : media.optJSONArray("videos");
        if (vids == null && media != null) {
            JSONArray all = media.optJSONArray("all");
            vids = new JSONArray();
            if (all != null) for (int i = 0; i < all.length(); i++) {
                JSONObject m = all.getJSONObject(i);
                if ("video".equals(m.optString("type"))) vids.put(m);
            }
        }
        int vidIndex = 0;
        if (vids != null) for (int i = 0; i < vids.length(); i++) {
            JSONObject m = vids.getJSONObject(i);
            vidIndex++;
            if (info.thumb == null) info.thumb = m.optString("thumbnail_url", null);
            if (info.durationSec < 0 && m.optDouble("duration", 0) > 0)
                info.durationSec = (long) m.optDouble("duration");
            JSONArray formats = m.optJSONArray("formats");
            List<Quality> qs = new ArrayList<>();
            List<String> masters = new ArrayList<>();
            if (formats != null) for (int k = 0; k < formats.length(); k++) {
                JSONObject f = formats.getJSONObject(k);
                if (f.optString("url").isEmpty()) continue;
                if ("mp4".equals(f.optString("container")))
                    qs.add(xQuality(f.optString("url"), f.optLong("bitrate", 0), info.durationSec, vidIndex));
                else if ("m3u8".equals(f.optString("container")) || f.optString("url").contains(".m3u8"))
                    masters.add(f.optString("url"));
            }
            JSONArray variants = m.optJSONArray("variants");
            if (variants != null) for (int k = 0; k < variants.length(); k++) {
                JSONObject v = variants.getJSONObject(k);
                if ("application/x-mpegURL".equals(v.optString("content_type"))
                        && !v.optString("url").isEmpty() && !masters.contains(v.optString("url")))
                    masters.add(v.optString("url"));
            }
            if (qs.isEmpty() && !m.optString("url").isEmpty() && !m.optString("url").contains(".m3u8"))
                qs.add(xQuality(m.optString("url"), 0, info.durationSec, vidIndex));
            int maxMp4 = 0;
            for (Quality q : qs) maxMp4 = Math.max(maxMp4, q.height);
            for (String master : masters) {
                Quality hq = xHlsQuality(master, maxMp4, info.durationSec, vidIndex);
                if (hq != null) qs.add(hq);
            }
            xSort(qs);
            xSourceNote(info, m.optInt("width", 0), m.optInt("height", 0), qs);
            info.qualities.addAll(qs);
        }
        if (info.qualities.isEmpty()) throw new Exception("المنشور ما فيه فيديو");
        return xFinish(info);
    }
    MediaInfo fetchXVx(String user, String id, String url) throws Exception {
        JSONObject j = new JSONObject(httpGet("https://api.vxtwitter.com/" + user + "/status/" + id, null, 8000));
        MediaInfo info = new MediaInfo();
        info.platform = "X"; info.sourceUrl = url;
        info.title = j.optString("text");
        JSONArray ext = j.optJSONArray("media_extended");
        int vidIndex = 0;
        if (ext != null) for (int i = 0; i < ext.length(); i++) {
            JSONObject m = ext.getJSONObject(i);
            String type = m.optString("type");
            if (!"video".equals(type) && !"gif".equals(type)) continue;
            vidIndex++;
            if (info.thumb == null) info.thumb = m.optString("thumbnail_url", null);
            if (info.durationSec < 0 && m.optLong("duration_millis", 0) > 0)
                info.durationSec = m.optLong("duration_millis") / 1000;
            if (!m.optString("url").isEmpty())
                info.qualities.add(xQuality(m.optString("url"), 0, info.durationSec, vidIndex));
        }
        if (info.qualities.isEmpty()) throw new Exception("المنشور ما فيه فيديو");
        return xFinish(info);
    }

    // Last resort: vx/fx embed pages. Their api.* hosts sometimes sit behind
    // a Cloudflare challenge (verified 2026-12-23 on a public 1080p post),
    // but the embed page served to link-preview bots still carries og:video
    // with the best mp4 X stored. Needs a bot UA; browser UA gets a stub.
    static String metaContent(String html, String prop) {
        Matcher m = Pattern.compile("<meta[^>]+(?:property|name)=\"" + Pattern.quote(prop)
                + "\"[^>]+content=\"([^\"]*)\"").matcher(html == null ? "" : html);
        if (!m.find()) return null;
        return m.group(1).replace("&amp;", "&").replace("&quot;", "\"")
                .replace("&#39;", "'").replace("&apos;", "'")
                .replace("&lt;", "<").replace("&gt;", ">");
    }
    MediaInfo fetchXEmbed(String user, String id, String url) throws Exception {
        Map<String, String> h = new HashMap<>();
        h.put("User-Agent", "Twitterbot/1.0");
        Exception last = null;
        for (String host : new String[]{"vxtwitter.com", "fixupx.com"}) {
            try {
                String html = httpGet("https://" + host + "/" + user + "/status/" + id, h, 8000);
                String vurl = metaContent(html, "og:video:secure_url");
                if (vurl == null) vurl = metaContent(html, "og:video");
                if (vurl == null || !vurl.contains(".mp4"))
                    throw new Exception("المنشور ما فيه فيديو");
                MediaInfo info = new MediaInfo();
                info.platform = "X"; info.sourceUrl = url;
                String desc = metaContent(html, "og:description");
                info.title = desc == null ? "" : desc;
                info.thumb = metaContent(html, "og:image");
                info.qualities.add(xQuality(vurl, 0, -1, 1));
                return xFinish(info);
            } catch (Exception e) { last = e; }
        }
        throw last != null ? last : new Exception("المنشور ما فيه فيديو");
    }
    MediaInfo fetchX(String url) throws Exception {
        Pattern pat = Pattern.compile("([A-Za-z0-9_]{1,15})/status(?:es)?/(\\d+)");
        Matcher m = pat.matcher(url);
        boolean found = m.find();
        if (!found) { m = pat.matcher(resolveRedirect(url)); found = m.find(); }
        if (!found) throw new Exception("ما لقيت رقم المنشور في رابط X");
        String user = m.group(1), id = m.group(2);
        StringBuilder errors = new StringBuilder();
        try { return fetchXSyndication(id, url); }
        catch (Exception e) { errors.append(e.getMessage()).append(" | "); }
        try { return fetchXFx(user, id, url); }
        catch (Exception e) { errors.append(e.getMessage()).append(" | "); }
        try { return fetchXEmbed(user, id, url); }
        catch (Exception e) { errors.append(e.getMessage()).append(" | "); }
        try { return fetchXVx(user, id, url); }
        catch (Exception e) { errors.append(e.getMessage()); }
        String joined = errors.toString();
        if (joined.contains("ما فيه فيديو")) throw new Exception("المنشور ما فيه فيديو قابل للتحميل.");
        if (joined.contains("404") || joined.toLowerCase(Locale.US).contains("not found"))
            throw new Exception("منشور X غير موجود أو محذوف، أو الحساب محمي.");
        if (joined.contains("429")) throw new Exception("X حدّد الطلبات مؤقتًا. جرّب بعد شوي.");
        throw new Exception("تعذر جلب منشور X من كل المسارات. افتح الرابط في X وتأكد إنه عام وفيه فيديو، وجرّب بعد شوي؛ وإذا نسختك قديمة حدّث التطبيق من الإعدادات.");
    }

    // ---------- YouTube (InnerTube VISIONOS + visitorData, mux on device) ----------
    MediaInfo fetchYouTube(String url) throws Exception {
        String vid = null;
        Matcher m = Pattern.compile("(?:v=|youtu\\.be/|shorts/|live/|embed/)([A-Za-z0-9_-]{11})").matcher(url);
        if (m.find()) vid = m.group(1);
        if (vid == null) throw new Exception("ما لقيت معرف فيديو يوتيوب في الرابط");
        String ua = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15";
        Map<String, String> webH = new HashMap<>();
        webH.put("User-Agent", ua);
        String visitor = null;
        try {
            String html = httpGet("https://www.youtube.com/watch?v=" + vid, webH);
            Matcher vm = Pattern.compile("\"VISITOR_DATA\":\"([^\"]+)\"").matcher(html);
            if (vm.find()) visitor = vm.group(1);
        } catch (Exception ignored) {}

        JSONObject player = ytPlayer(vid, visitor, ua, false);
        String status = player.optJSONObject("playabilityStatus") == null ? ""
                : player.getJSONObject("playabilityStatus").optString("status");
        if (!"OK".equals(status)) {
            player = ytPlayer(vid, visitor, ua, true);
            status = player.optJSONObject("playabilityStatus") == null ? ""
                    : player.getJSONObject("playabilityStatus").optString("status");
        }
        if (!"OK".equals(status)) {
            String reason = player.optJSONObject("playabilityStatus") == null ? status
                    : player.getJSONObject("playabilityStatus").optString("reason", status);
            throw new Exception("يوتيوب رفض التشغيل (" + status + "): " + reason + ". يمكن الفيديو خاص أو مقيد بالعمر أو المنطقة.");
        }
        JSONObject details = player.optJSONObject("videoDetails");
        MediaInfo info = new MediaInfo();
        info.platform = "YouTube"; info.sourceUrl = url;
        if (details != null) {
            info.title = details.optString("title");
            info.durationSec = details.optLong("lengthSeconds", -1);
            JSONArray thumbs = details.optJSONObject("thumbnail") == null ? null
                    : details.getJSONObject("thumbnail").optJSONArray("thumbnails");
            if (thumbs != null && thumbs.length() > 0)
                info.thumb = thumbs.getJSONObject(thumbs.length() - 1).optString("url", null);
        }
        JSONObject sd = player.optJSONObject("streamingData");
        if (sd == null) throw new Exception("يوتيوب ما أعطى روابط تحميل لهذا الفيديو");
        JSONArray adaptive = sd.optJSONArray("adaptiveFormats");
        if (adaptive == null) throw new Exception("ما فيه صيغ تحميل متاحة");

        // best audio per container
        JSONObject bestAac = null, bestOpus = null;
        Set<Integer> seenItag = new HashSet<>();
        List<JSONObject> videos = new ArrayList<>();
        for (int i = 0; i < adaptive.length(); i++) {
            JSONObject f = adaptive.getJSONObject(i);
            if (!f.has("url")) continue;
            int itag = f.optInt("itag");
            String mime = f.optString("mimeType");
            if (mime.startsWith("audio/")) {
                if (mime.contains("mp4a")) { if (bestAac == null || f.optLong("bitrate") > bestAac.optLong("bitrate")) bestAac = f; }
                else if (mime.contains("opus")) { if (bestOpus == null || f.optLong("bitrate") > bestOpus.optLong("bitrate")) bestOpus = f; }
            } else if (mime.startsWith("video/")) {
                if (seenItag.add(itag)) videos.add(f);
            }
        }
        // per height: prefer avc1 (mux-safe), then av01, then vp9
        Map<Integer, JSONObject> byHeight = new HashMap<>();
        for (JSONObject f : videos) {
            int h = f.optInt("height");
            if (h <= 0) continue;
            JSONObject cur = byHeight.get(h);
            if (cur == null || codecRank(f) < codecRank(cur)
                    || (codecRank(f) == codecRank(cur) && f.optLong("bitrate") > cur.optLong("bitrate"))) {
                byHeight.put(h, f);
            }
        }
        List<Integer> heights = new ArrayList<>(byHeight.keySet());
        Collections.sort(heights, Collections.reverseOrder());
        for (int h : heights) {
            JSONObject f = byHeight.get(h);
            String mime = f.optString("mimeType");
            boolean webm = mime.contains("vp9") || mime.contains("webm");
            JSONObject audioF = webm ? (bestOpus != null ? bestOpus : bestAac) : bestAac;
            if (audioF == null) continue;
            String codec = mime.contains("avc1") ? "H.264" : mime.contains("av01") ? "AV1" : "VP9";
            String label = f.optString("qualityLabel", h + "p");
            Quality q = new Quality(label, f.optInt("width") + "×" + h + " · " + codec + " · دمج صوت",
                    f.optString("url"), webm ? "webm" : "mp4", webm ? "video/webm" : "video/mp4", 1);
            q.audioUrl = audioF.optString("url");
            long vs = parseLong(f.optString("contentLength", "-1"));
            long as = parseLong(audioF.optString("contentLength", "-1"));
            if (vs > 0 && as > 0) q.size = vs + as;
            info.qualities.add(q);
        }
        // progressive formats as fallback options
        JSONArray prog = sd.optJSONArray("formats");
        if (prog != null) {
            for (int i = 0; i < prog.length(); i++) {
                JSONObject f = prog.getJSONObject(i);
                if (!f.has("url")) continue;
                Quality q = new Quality(f.optString("qualityLabel", "جودة جاهزة"), "ملف واحد جاهز",
                        f.optString("url"), "mp4", "video/mp4", 0);
                q.size = parseLong(f.optString("contentLength", "-1"));
                info.qualities.add(q);
            }
        }
        if (bestAac != null) {
            Quality a = new Quality("الصوت", "AAC", bestAac.optString("url"), "m4a", "audio/mp4", 2);
            a.size = parseLong(bestAac.optString("contentLength", "-1"));
            info.audio = a;
        }
        info.note = "الصوت والفيديو منفصلين في يوتيوب، والتطبيق يدمجهم على جهازك بدون إعادة ضغط. جودات AV1/VP9 العالية تعتمد على دعم جهازك للدمج.";
        return info;
    }
    static int codecRank(JSONObject f) {
        String mime = f.optString("mimeType");
        if (mime.contains("avc1")) return 0;
        if (mime.contains("av01")) return 1;
        return 2;
    }
    static long parseLong(String s) { try { return Long.parseLong(s); } catch (Exception e) { return -1; } }
    JSONObject ytPlayer(String vid, String visitor, String ua, boolean androidVr) throws Exception {
        JSONObject client = new JSONObject();
        Map<String, String> h = new HashMap<>();
        if (!androidVr) {
            client.put("clientName", "VISIONOS"); client.put("clientVersion", "1.02");
            client.put("deviceMake", "Apple"); client.put("deviceModel", "RealityDevice17,1");
            client.put("osName", "visionOS"); client.put("osVersion", "26.5.23O471");
            h.put("User-Agent", ua);
            h.put("X-YouTube-Client-Name", "101");
            h.put("X-YouTube-Client-Version", "1.02");
        } else {
            client.put("clientName", "ANDROID_VR"); client.put("clientVersion", "1.65.10");
            client.put("deviceMake", "Oculus"); client.put("deviceModel", "Quest 3");
            client.put("androidSdkVersion", 32); client.put("osName", "Android"); client.put("osVersion", "12L");
            h.put("User-Agent", "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip");
            h.put("X-YouTube-Client-Name", "28");
            h.put("X-YouTube-Client-Version", "1.65.10");
        }
        client.put("hl", "ar"); client.put("gl", "SA");
        if (visitor != null) { client.put("visitorData", visitor); h.put("X-Goog-Visitor-Id", visitor); }
        JSONObject body = new JSONObject();
        body.put("videoId", vid);
        body.put("context", new JSONObject().put("client", client));
        h.put("Origin", "https://www.youtube.com");
        String resp = httpPost("https://www.youtube.com/youtubei/v1/player?prettyPrint=false",
                body.toString(), "application/json", h);
        return new JSONObject(resp);
    }

    // ---------- Instagram (oEmbed metadata + cobalt community instances) ----------
    MediaInfo fetchInstagram(String url) throws Exception {
        MediaInfo info = new MediaInfo();
        info.platform = "Instagram"; info.sourceUrl = url;
        try {
            String o = httpGet("https://www.instagram.com/api/v1/oembed/?url=" + URLEncoder.encode(url, "UTF-8"), null);
            JSONObject oj = new JSONObject(o);
            info.title = oj.optString("title");
            if (info.title == null || info.title.isEmpty()) info.title = oj.optString("author_name");
            info.thumb = oj.optString("thumbnail_url", null);
        } catch (Exception ignored) {}
        String direct = cobaltResolve(url, false);
        Quality q = new Quality("أعلى جودة متاحة", "نسخة المصدر", direct, "mp4", "video/mp4", 0);
        q.size = headSize(direct);
        info.qualities.add(q);
        Quality a = new Quality("الصوت", "MP3", url, "mp3", "audio/mpeg", 4);
        info.audio = a;
        if (info.title == null || info.title.isEmpty()) info.title = "مقطع إنستغرام";
        info.note = "إنستغرام يقفل الجلب المباشر بدون حساب، فالتطبيق يستخدم خوادم Cobalt المجتمعية للوصول لنسخة المصدر. إذا تعطلت، جرّب بعد شوي.";
        return info;
    }
    String cobaltResolve(String url, boolean audio) throws Exception {
        Exception last = null;
        for (String inst : COBALT_INSTANCES) {
            try {
                JSONObject payload = new JSONObject();
                payload.put("url", url);
                if (audio) { payload.put("downloadMode", "audio"); payload.put("audioFormat", "mp3"); }
                else payload.put("videoQuality", "max");
                Map<String, String> h = new HashMap<>();
                h.put("Accept", "application/json");
                String resp = httpPost(inst + "/", payload.toString(), "application/json", h);
                JSONObject j = new JSONObject(resp);
                String status = j.optString("status");
                if (("redirect".equals(status) || "tunnel".equals(status)) && j.has("url")) return j.getString("url");
                if ("picker".equals(status)) {
                    JSONArray picker = j.optJSONArray("picker");
                    if (picker != null) {
                        for (int i = 0; i < picker.length(); i++) {
                            JSONObject item = picker.getJSONObject(i);
                            if ("video".equals(item.optString("type")) && item.has("url")) return item.getString("url");
                        }
                        if (picker.length() > 0 && picker.getJSONObject(0).has("url"))
                            return picker.getJSONObject(0).getString("url");
                    }
                }
                String code = j.optJSONObject("error") == null ? status : j.getJSONObject("error").optString("code", status);
                last = new Exception(code);
            } catch (Exception e) { last = e; }
        }
        throw new Exception("خوادم جلب إنستغرام ما ردت الحين" + (last == null ? "" : " (" + last.getMessage() + ")")
                + ". يمكن المحتوى خاص أو محذوف، أو الخوادم مشغولة. جرّب بعد شوي.");
    }
}
