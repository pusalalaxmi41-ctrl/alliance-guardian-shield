package com.alliance.shieldpet;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.Vibrator;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class GuardianAccessibilityService extends AccessibilityService {

    // Core + Girl/Female/Body/Clothing + Visual/Image + Soft-Trigger Relapse Keywords
    public static final String[] BUILT_IN_KEYWORDS = new String[]{
        "hentai", "porn", "russian sex", "russiansex", "xxx",
        "pornhub", "xvideos", "xnxx", "xhamster", "redtube", "youporn",
        "spankbang", "onlyfans", "chaturbate", "stripchat", "nhentai",
        "hanime", "rule34", "erome", "beeg", "brazzers", "eporner",
        "hqporner", "sexvideo", "sex video", "adult video", "nude",
        "naked", "topless", "boobs", "breast", "breasts", "camgirl", "milf", "javhd",
        "missav", "sxyprn", "fapello", "motherless", "tnaflix",
        "nsfw", "uncensored", "ecchi", "nudity", "pornstar",
        // Girl / Woman / Body / Clothing / Search-trigger keywords (Pinterest, YouTube, Chrome, Google)
        "girl", "girls", "woman", "women", "female", "females", "lady", "ladies",
        "babe", "babes", "chick", "chicks", "baddie", "waifu", "aunty", "bhabhi",
        "full body", "full-body", "fullbody",
        "full body girl", "full-body girl", "fullbody girl",
        "girl full body", "girl full-body", "girl fullbody",
        "woman full body", "woman full-body", "full body woman", "full-body woman",
        "see girl", "see girls", "see woman", "see women", "watch girl", "watch girls",
        "woman girl", "girl photo", "girl photos", "girls photo", "girls photos",
        "girl pic", "girl pics", "girls pic", "girls pics",
        "girl image", "girl images", "girls image", "girls images",
        "girl body", "girls body", "woman body", "women body", "female body",
        "girl figure", "girl posing", "girl poses", "girl pose", "girl photoshoot",
        "cute girl", "cute girls", "pretty girl", "pretty girls", "beautiful girl", "beautiful girls",
        "desi girl", "korean girl", "russian girl", "college girl", "school girl",
        "crop top", "mini skirt", "short dress", "tight dress", "bodycon", "backless",
        "strapless", "off shoulder", "low cut", "deep neck", "short shorts", "booty shorts",
        "yoga pants", "leggings", "gym girl", "fitness girl", "thighs", "thick thighs",
        "hips", "waist", "navel", "belly", "midriff", "abs girl",
        "bikini", "lingerie", "swimsuit", "swimwear", "thong", "cleavage",
        "boudoir", "gravure", "playboy", "maxim", "fansly", "stripper",
        "striptease", "lapdance", "underboob", "sideboob", "booty",
        "twerk", "twerking", "panties", "bra", "underwear", "babydoll", "fishnet", "corset",
        "see through", "seethrough", "try on haul", "haul bikini", "beach girl",
        "hot girl", "hot girls", "hot woman", "hot women", "hot model", "hot actress",
        "sexy", "sexy girl", "sexy women", "sexy model", "sexy actress", "sexy video", "sexy dance",
        "bold scene", "bed scene", "hot scene", "kissing scene", "intimate scene", "item song",
        "seductive", "sensual", "thirst trap", "insta baddie", "curvy", "curvy girl", "thick girl",
        "wet saree", "desi hot", "bikini girl", "swimsuit girl", "lingerie girl",
        "crop top girl", "mini skirt girl", "tight dress girl", "yoga pants girl",
        "girl selfie", "girl mirror", "girl in bed", "girl wallpaper",
        "actress hot", "actress photo", "model photo", "model pose", "pinup"
    };

    private static final String[] BLOCKER_NOTICE_PHRASES = new String[]{
        "adult content blocked",
        "pornography is blocked",
        "blocked by blockerx",
        "this adult site is blocked",
        "adult website blocked"
    };

    private static final String[] BROWSER_PACKAGES = new String[]{
        "com.android.chrome", "chrome", "emmx", "brave", "firefox", "opera", "sbrowser",
        "vivo.browser", "browser", "duckduckgo", "ucmobile", "vivaldi", "kiwi", "yandex",
        "bing", "googlequicksearchbox", "velvet", "search",
        "pinterest", "youtube", "twitter", "instagram", "reddit", "snapchat", "facebook",
        "tiktok", "musically", "webview"
    };

    private WindowManager windowManager;
    private LinearLayout hardwareLockOverlay;
    private WindowManager.LayoutParams overlayParams;
    private boolean isOverlayAttached = false;

    private TextView overlayReasonView;
    private TextView overlayTimerView;
    private TextView overlayBreathView;
    private TextView overlayAffirmationView;

    private final Handler serviceHandler = new Handler(Looper.getMainLooper());
    private int affIndex = 0;
    private int breathStep = 0;
    private long lastTriggerTime = 0;
    private long lastTreeScanTime = 0;
    private String lastActiveAppPackage = "";

    // Cached keyword list in RAM for <0.1ms lookup without GC churn
    private List<String> cachedKeywords = null;
    private String lastCustomKeywordsRaw = null;

    private static final String[] AFFIRMATIONS = new String[]{
        "\"I am in full command of my mind, my energy, and my future.\"",
        "\"This urge is just a temporary chemical wave. It will peak and pass—I remain in control.\"",
        "\"I choose self-respect over regret. Tomorrow's version of me is thanking me right now.\"",
        "\"My attention is my most valuable currency. I refuse to give it away to pixels.\"",
        "\"Stand up, take 5 deep breaths, and drink cold water. You have already won.\""
    };

    private int syncPollCounter = 0;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        windowManager = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        prebuildHardwareLockOverlay();
        syncOverlayState();
        startOverlayTickLoop();
    }

    private void prebuildHardwareLockOverlay() {
        overlayParams = new WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_FULLSCREEN
                | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.OPAQUE);
        overlayParams.gravity = Gravity.TOP | Gravity.LEFT;

        hardwareLockOverlay = new LinearLayout(this);
        hardwareLockOverlay.setOrientation(LinearLayout.VERTICAL);
        hardwareLockOverlay.setBackgroundColor(Color.parseColor("#050811"));
        hardwareLockOverlay.setPadding(dp(20), dp(36), dp(20), dp(24));
        hardwareLockOverlay.setClickable(true);
        hardwareLockOverlay.setFocusable(true);

        overlayReasonView = makeText("🛡 INSTANT BLACKOUT SHIELD — PHONE LOCKED", 13, "#FCA5A5", true);
        overlayReasonView.setGravity(Gravity.CENTER);
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setCornerRadius(dp(12));
        badgeBg.setColor(Color.parseColor("#2A1215"));
        badgeBg.setStroke(dp(1), Color.parseColor("#EF4444"));
        overlayReasonView.setBackground(badgeBg);
        overlayReasonView.setPadding(dp(14), dp(12), dp(14), dp(12));
        hardwareLockOverlay.addView(overlayReasonView);

        overlayTimerView = makeText("15:00", 72, "#FFFFFF", true);
        overlayTimerView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        overlayTimerView.setGravity(Gravity.CENTER);
        overlayTimerView.setPadding(0, dp(14), 0, dp(6));
        hardwareLockOverlay.addView(overlayTimerView);

        overlayBreathView = makeText("🫁 Box Breath: Inhale Slowly Through Nose... (4s)", 14, "#38BDF8", true);
        overlayBreathView.setGravity(Gravity.CENTER);
        overlayBreathView.setPadding(0, 0, 0, dp(18));
        hardwareLockOverlay.addView(overlayBreathView);

        LinearLayout affCard = makeCard("#0F172A", "#10B981");
        affCard.addView(makeText("LOOK AT YOURSELF & SPEAK OUT LOUD:", 11, "#34D399", true));
        overlayAffirmationView = makeText(AFFIRMATIONS[0], 17, "#FFFFFF", true);
        overlayAffirmationView.setPadding(0, dp(8), 0, dp(12));
        affCard.addView(overlayAffirmationView);

        Button nextAffBtn = makeActionButton("✓ I Spoke This Out Loud — Next Affirmation ➔", "#059669", "#FFFFFF");
        nextAffBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                affIndex = (affIndex + 1) % AFFIRMATIONS.length;
                overlayAffirmationView.setText(AFFIRMATIONS[affIndex]);
            }
        });
        affCard.addView(nextAffBtn);
        hardwareLockOverlay.addView(affCard);

        LinearLayout chalCard = makeCard("#0B211D", "#065F46");
        chalCard.addView(makeText("IMMEDIATE PHYSICAL RESET", 11, "#F59E0B", true));
        TextView chalText = makeText("Your screen was blacked out in <2ms to protect your eyes and dopamine. Put the phone down, do 20 pushups, and drink cold water.", 14, "#ECFDF5", false);
        chalText.setPadding(0, dp(6), 0, 0);
        chalCard.addView(chalText);
        hardwareLockOverlay.addView(chalCard);

        Button extBtn = makeActionButton("+5 Minutes Extra Protection", "#1E293B", "#CBD5E1");
        extBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                SharedPreferences prefs = getSharedPreferences("guardian_prefs", Context.MODE_PRIVATE);
                long cur = Math.max(System.currentTimeMillis(), prefs.getLong("lock_until", 0));
                prefs.edit().putLong("lock_until", cur + 5L * 60L * 1000L).apply();
                syncOverlayState();
            }
        });
        hardwareLockOverlay.addView(extBtn);

        View spacer = new View(this);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(1, dp(10)));
        hardwareLockOverlay.addView(spacer);

        TextView strictLockNote = makeText("🔒 STRICT LOCK ACTIVE — Phone stays locked until timer reaches 00:00 (or unlocked via Laptop Wi-Fi Sync)", 12, "#94A3B8", true);
        strictLockNote.setGravity(Gravity.CENTER);
        strictLockNote.setPadding(dp(10), dp(10), dp(10), dp(10));
        hardwareLockOverlay.addView(strictLockNote);
    }

    private void showInstantHardwareLockOverlay() {
        if (windowManager == null || hardwareLockOverlay == null) return;
        if (!isOverlayAttached) {
            try {
                windowManager.addView(hardwareLockOverlay, overlayParams);
                isOverlayAttached = true;
            } catch (Exception ignored) {}
        }
        hardwareLockOverlay.setVisibility(View.VISIBLE);
    }

    private void hideInstantHardwareLockOverlay() {
        if (windowManager == null || hardwareLockOverlay == null) return;
        if (isOverlayAttached) {
            try {
                windowManager.removeViewImmediate(hardwareLockOverlay);
            } catch (Exception ignored) {}
            isOverlayAttached = false;
        }
    }

    private void startOverlayTickLoop() {
        serviceHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                breathStep = (breathStep + 1) % 16;
                int phase = breathStep / 4;
                int secLeft = 4 - (breathStep % 4);
                String[] phases = new String[]{
                    "🫁 Box Breath: Inhale Slowly Through Nose... (" + secLeft + "s)",
                    "🫁 Box Breath: Hold Gently... (" + secLeft + "s)",
                    "🫁 Box Breath: Exhale Completely... (" + secLeft + "s)",
                    "🫁 Box Breath: Stay Grounded... (" + secLeft + "s)"
                };
                if (overlayBreathView != null) {
                    overlayBreathView.setText(phases[phase]);
                }
                syncOverlayState();
                serviceHandler.postDelayed(this, 400);
            }
        }, 400);
    }

    private void syncOverlayState() {
        SharedPreferences prefs = getSharedPreferences("guardian_prefs", Context.MODE_PRIVATE);
        long lockUntil = prefs.getLong("lock_until", 0);
        long remMs = lockUntil - System.currentTimeMillis();

        if (remMs > 0) {
            showInstantHardwareLockOverlay();
            long totalSec = remMs / 1000;
            long mins = totalSec / 60;
            long secs = totalSec % 60;
            if (overlayTimerView != null) {
                overlayTimerView.setText(String.format(Locale.US, "%02d:%02d", mins, secs));
            }
            if (overlayReasonView != null) {
                String r = prefs.getString("lock_reason", "GUARDIAN SHIELD LOCKED");
                overlayReasonView.setText("🛡 " + r.toUpperCase(Locale.ROOT));
            }
            syncPollCounter++;
            if (syncPollCounter % 6 == 0) {
                pollLaptopUnlockWhileLocked();
            }
        } else if (isOverlayAttached) {
            prefs.edit()
                .putLong("lock_until", 0)
                .putLong("last_unlock_time", System.currentTimeMillis())
                .apply();
            hideInstantHardwareLockOverlay();
        }
    }

    private void pollLaptopUnlockWhileLocked() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                String[] urls = new String[]{
                    MainActivity.laptopBaseUrl + "/api/phone-sync",
                    "http://192.168.0.5:7788/api/phone-sync",
                    "https://ntfy.sh/alliance_shield_guardian_9c467628/raw?poll=1&since=45s"
                };
                for (String u : urls) {
                    try {
                        HttpURLConnection conn = (HttpURLConnection) new URL(u).openConnection();
                        conn.setRequestMethod("GET");
                        conn.setConnectTimeout(1200);
                        conn.setReadTimeout(1200);
                        if (conn.getResponseCode() == 200) {
                            java.io.BufferedReader br = new java.io.BufferedReader(
                                new java.io.InputStreamReader(conn.getInputStream()));
                            String line;
                            String lastSync = null;
                            while ((line = br.readLine()) != null) {
                                if (line.trim().startsWith("SYNC|")) {
                                    lastSync = line.trim();
                                }
                            }
                            br.close();
                            conn.disconnect();
                            if (lastSync != null) {
                                checkSyncUnlockToken(lastSync);
                                break;
                            }
                        } else {
                            conn.disconnect();
                        }
                    } catch (Exception ignored) {}
                }
            }
        }).start();
    }

    private void checkSyncUnlockToken(String syncLine) {
        try {
            SharedPreferences prefs = getSharedPreferences("guardian_prefs", Context.MODE_PRIVATE);
            String[] parts = syncLine.split("\\|");
            for (String part : parts) {
                int eq = part.indexOf('=');
                if (eq <= 0) continue;
                String k = part.substring(0, eq).trim();
                String v = part.substring(eq + 1).trim();
                if (k.equals("UNLOCK")) {
                    long token = Long.parseLong(v);
                    long lastSeen = prefs.getLong("last_unlock_token", 0);
                    if (token > 0 && token != lastSeen) {
                        prefs.edit()
                            .putLong("last_unlock_token", token)
                            .putLong("lock_until", 0)
                            .putInt("auto_strike_count", 0)
                            .putLong("last_unlock_time", System.currentTimeMillis())
                            .putString("last_debug_log", "✓ Remotely Unlocked from Laptop (Wi-Fi / Cloud)")
                            .apply();
                        serviceHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                hideInstantHardwareLockOverlay();
                            }
                        });
                    }
                }
            }
        } catch (Exception ignored) {}
    }

    private boolean isKeyboardPackage(String pkg) {
        return pkg.contains("inputmethod")
            || pkg.contains("latinime")
            || pkg.contains("gboard")
            || pkg.contains("honeyboard")
            || pkg.contains("swiftkey")
            || pkg.contains("keyboard");
    }

    private boolean isSafeWhitelistedText(String lowerText) {
        return lowerText.isEmpty()
            || lowerText.contains("catbox.moe")
            || lowerText.contains("gofile.io")
            || lowerText.contains("192.168.")
            || lowerText.contains("10.207.")
            || lowerText.contains("ntfy.sh")
            || lowerText.contains("allianceshield")
            || lowerText.contains("alliance shield");
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;

        SharedPreferences prefs = getSharedPreferences("guardian_prefs", Context.MODE_PRIVATE);
        long lockUntil = prefs.getLong("lock_until", 0);
        long now = System.currentTimeMillis();

        // 1. If currently locked, keep hardware blackout overlay covering the screen!
        if (now < lockUntil) {
            showInstantHardwareLockOverlay();
            return;
        }

        // Check if remote Pause Protection was toggled from Laptop Command Center
        if (prefs.getBoolean("pause_protection", false)) {
            return;
        }

        CharSequence pkgCs = event.getPackageName();
        String pkgName = pkgCs != null ? pkgCs.toString().toLowerCase(Locale.ROOT) : "";
        if (pkgName.isEmpty()) return;

        // Track the active foreground app (ignoring soft keyboard & system UI)
        boolean fromKeyboard = isKeyboardPackage(pkgName);
        if (!fromKeyboard && !pkgName.contains("systemui")) {
            lastActiveAppPackage = pkgName;
        }

        // Never trigger inside our own app, Settings, PackageInstaller, or Launcher
        String effectivePkg = fromKeyboard ? lastActiveAppPackage : pkgName;
        if (effectivePkg.isEmpty()
                || effectivePkg.equals("com.alliance.shieldpet")
                || effectivePkg.contains("android.settings")
                || effectivePkg.contains("permissioncontroller")
                || effectivePkg.contains("permissionmanager")
                || effectivePkg.contains("packageinstaller")
                || effectivePkg.contains("systemui")
                || effectivePkg.contains("launcher")) {
            return;
        }

        // Only inspect Browser / Search / Pinterest / YouTube / Social / Blocker packages!
        if (!isBrowserOrBlockerPackage(effectivePkg)) {
            return;
        }

        // 6-second grace period right after a timer finishes so user can close old tab
        long lastUnlockTime = prefs.getLong("last_unlock_time", 0);
        if (now - lastUnlockTime < 6000) {
            return;
        }

        int eventType = event.getEventType();
        List<String> allKeywords = getAllKeywords(prefs);

        // =========================================================================
        // STEP 1 (<0.2ms ZERO-IPC FAST PATH): Direct Event Text Inspection
        // Catches typing in Chrome, Pinterest, YouTube, Google search bars, WebViews,
        // Gboard composing suggestions, and clicking autocomplete suggestions!
        // =========================================================================
        boolean isDirectTextOrClickEvent =
            (eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED)
            || (eventType == AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED)
            || (eventType == AccessibilityEvent.TYPE_VIEW_CLICKED)
            || (eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED);

        if (isDirectTextOrClickEvent) {
            StringBuilder fastBuf = new StringBuilder(128);
            List<CharSequence> eventTexts = event.getText();
            if (eventTexts != null) {
                for (CharSequence t : eventTexts) {
                    if (t != null) fastBuf.append(t).append(" ");
                }
            }
            if (eventType == AccessibilityEvent.TYPE_VIEW_CLICKED && event.getContentDescription() != null) {
                fastBuf.append(event.getContentDescription()).append(" ");
            }
            String fastStr = fastBuf.toString().trim().toLowerCase(Locale.ROOT);
            if (!isSafeWhitelistedText(fastStr)) {
                for (int i = 0, n = allKeywords.size(); i < n; i++) {
                    String kw = allKeywords.get(i);
                    if (containsKeywordWithBoundary(fastStr, kw)) {
                        if (now - lastTriggerTime > 1500) {
                            lastTriggerTime = now;
                            AccessibilityNodeInfo root = getActiveBrowserRoot();
                            clearBrowserEditText(root);
                            triggerInstantBlackoutLock(prefs, "Restricted Search / Click Blocked", effectivePkg);
                        }
                        return;
                    }
                }
            }
        }

        // =========================================================================
        // STEP 2 (THROTTLED <1.5ms TREE SCAN): Inspect Active Window Search Bar & Viewport
        // Throttled to 180ms on scroll/content events so the Accessibility queue NEVER lags!
        // =========================================================================
        boolean isHighFreqEvent =
            (eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED)
            || (eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);

        if (isHighFreqEvent && (now - lastTreeScanTime < 180)) {
            return;
        }
        lastTreeScanTime = now;

        AccessibilityNodeInfo root = getActiveBrowserRoot();
        if (root == null) return;

        int screenHeight = getResources().getDisplayMetrics().heightPixels;
        if (screenHeight <= 0) screenHeight = 2400;

        StringBuilder searchBarBuffer = new StringBuilder(256);
        StringBuilder viewportBuffer = new StringBuilder(1024);
        int[] visitedCount = new int[]{0};

        collectWindowSignals(root, effectivePkg, screenHeight, searchBarBuffer, viewportBuffer, 0, visitedCount);

        // 2A. Check Search Bar / Editable / Query Header Text (1 keyword match = instant lock!)
        String searchStr = searchBarBuffer.toString().trim().toLowerCase(Locale.ROOT);
        if (!isSafeWhitelistedText(searchStr)) {
            for (int i = 0, n = allKeywords.size(); i < n; i++) {
                String kw = allKeywords.get(i);
                if (containsKeywordWithBoundary(searchStr, kw)) {
                    if (now - lastTriggerTime > 1500) {
                        lastTriggerTime = now;
                        clearBrowserEditText(root);
                        triggerInstantBlackoutLock(prefs, "Restricted Search Bar Query Blocked", effectivePkg);
                    }
                    return;
                }
            }
        }

        // 2B. Check Viewport Text
        String combined = viewportBuffer.toString().trim().toLowerCase(Locale.ROOT);
        if (isSafeWhitelistedText(combined)) {
            return;
        }

        // In Pinterest (app or web), 1 match anywhere in pins/search results triggers immediately!
        boolean isPinterest = effectivePkg.contains("pinterest") || combined.contains("pinterest");
        int requiredMatches = isPinterest ? 1 : 2;

        // For Instagram/Twitter feed scrolling, only block via Search Bar / Click (Step 1 & 2A)
        if (!isPinterest && (effectivePkg.contains("instagram") || effectivePkg.contains("twitter"))) {
            return;
        }
        // For YouTube, Search Bar & Search Results (Step 1 & 2A) already block on 1 match;
        // on general YouTube feed, require 2 matches so normal videos don't false-trigger.

        List<String> matchedOnScreen = new ArrayList<String>(4);
        for (int i = 0, n = allKeywords.size(); i < n; i++) {
            String kw = allKeywords.get(i);
            if (containsKeywordWithBoundary(combined, kw)) {
                if (!matchedOnScreen.contains(kw)) {
                    matchedOnScreen.add(kw);
                }
                if (matchedOnScreen.size() >= requiredMatches) {
                    if (now - lastTriggerTime > 1500) {
                        lastTriggerTime = now;
                        triggerInstantBlackoutLock(prefs, "Restricted Content Blocked", effectivePkg);
                    }
                    return;
                }
            }
        }

        for (String phrase : BLOCKER_NOTICE_PHRASES) {
            if (combined.contains(phrase)) {
                if (now - lastTriggerTime > 1500) {
                    lastTriggerTime = now;
                    triggerInstantBlackoutLock(prefs, "Adult Blocker Notice Detected", effectivePkg);
                }
                return;
            }
        }
    }

    // Finds the active browser/app window even when Gboard / Soft Keyboard is open on top!
    private AccessibilityNodeInfo getActiveBrowserRoot() {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root != null) {
                CharSequence p = root.getPackageName();
                String pkg = p != null ? p.toString().toLowerCase(Locale.ROOT) : "";
                if (!pkg.isEmpty() && !isKeyboardPackage(pkg) && !pkg.equals("com.alliance.shieldpet")) {
                    return root;
                }
            }
            if (Build.VERSION.SDK_INT >= 21) {
                List<AccessibilityWindowInfo> windows = getWindows();
                if (windows != null) {
                    for (AccessibilityWindowInfo w : windows) {
                        AccessibilityNodeInfo wRoot = w.getRoot();
                        if (wRoot != null && wRoot.getPackageName() != null) {
                            String wPkg = wRoot.getPackageName().toString().toLowerCase(Locale.ROOT);
                            if (isBrowserOrBlockerPackage(wPkg) && !isKeyboardPackage(wPkg)) {
                                return wRoot;
                            }
                        }
                    }
                }
            }
            return root;
        } catch (Exception e) {
            return null;
        }
    }

    private void collectWindowSignals(
            AccessibilityNodeInfo node,
            String pkgName,
            int screenHeight,
            StringBuilder searchBarSb,
            StringBuilder viewportSb,
            int depth,
            int[] visitedCount) {
        if (node == null || depth > 8 || visitedCount[0] > 75) return;
        visitedCount[0]++;

        CharSequence nodePkg = node.getPackageName();
        if (nodePkg != null && "com.alliance.shieldpet".equals(nodePkg.toString())) {
            return;
        }

        CharSequence textCs = node.getText();
        CharSequence descCs = node.getContentDescription();
        if (textCs != null || descCs != null) {
            boolean isSearchOrInputNode = node.isEditable() || node.isFocused();
            if (!isSearchOrInputNode) {
                CharSequence clsCs = node.getClassName();
                if (clsCs != null) {
                    String cls = clsCs.toString().toLowerCase(Locale.ROOT);
                    if (cls.contains("edittext") || cls.contains("autocomplete") || cls.contains("search")) {
                        isSearchOrInputNode = true;
                    }
                }
            }
            if (!isSearchOrInputNode) {
                String viewId = node.getViewIdResourceName();
                if (viewId != null) {
                    String vid = viewId.toLowerCase(Locale.ROOT);
                    if (vid.contains("search") || vid.contains("url") || vid.contains("omnibox")
                            || vid.contains("query") || vid.contains("edit") || vid.contains("input")
                            || vid.contains("suggestion") || vid.contains("typeahead")) {
                        isSearchOrInputNode = true;
                    }
                }
            }
            // In Pinterest, Chrome, and Google search app, the top 18% of the screen holds the active search bar / query pill
            if (!isSearchOrInputNode && (pkgName.contains("pinterest") || pkgName.contains("chrome") || pkgName.contains("google"))) {
                Rect bounds = new Rect();
                node.getBoundsInScreen(bounds);
                if (bounds.top >= 0 && bounds.bottom > 0 && bounds.bottom <= (int) (screenHeight * 0.18f)) {
                    isSearchOrInputNode = true;
                }
            }

            if (textCs != null) {
                if (isSearchOrInputNode && searchBarSb.length() < 400) {
                    searchBarSb.append(textCs).append(" ");
                }
                if (viewportSb.length() < 1800) {
                    viewportSb.append(textCs).append(" ");
                }
            }
            if (descCs != null) {
                if (isSearchOrInputNode && searchBarSb.length() < 400) {
                    searchBarSb.append(descCs).append(" ");
                }
                if (viewportSb.length() < 1800) {
                    viewportSb.append(descCs).append(" ");
                }
            }
        }

        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            if (visitedCount[0] > 75) break;
            collectWindowSignals(node.getChild(i), pkgName, screenHeight, searchBarSb, viewportSb, depth + 1, visitedCount);
        }
    }

    private void clearBrowserEditText(AccessibilityNodeInfo node) {
        if (node == null) return;
        try {
            if (node.isEditable()) {
                android.os.Bundle args = new android.os.Bundle();
                args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "");
                node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
            }
            int count = node.getChildCount();
            for (int i = 0; i < count; i++) {
                clearBrowserEditText(node.getChild(i));
            }
        } catch (Exception ignored) {}
    }

    private void triggerInstantBlackoutLock(SharedPreferences prefs, final String reason, String pkgName) {
        long now = System.currentTimeMillis();
        long lastStrikeTime = prefs.getLong("last_strike_time", 0);
        int strikes = prefs.getInt("auto_strike_count", 0);

        if (now - lastStrikeTime > 12L * 3600L * 1000L) {
            strikes = 0;
        }
        strikes++;

        int firstStrikeMins = prefs.getInt("first_strike_mins", 15);
        int secondStrikeMins = prefs.getInt("second_strike_mins", 30);
        final int lockMinutes = (strikes >= 2) ? secondStrikeMins : firstStrikeMins;
        final String fullReason = (strikes >= 2)
            ? "Escalated " + secondStrikeMins + "m Lock (Strike #" + strikes + ") — " + reason
            : firstStrikeMins + "m Instant Lock (Strike #1) — " + reason;

        long lockUntil = now + (lockMinutes * 60L * 1000L);
        String timeStr = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date(now));
        String debugEntry = "[" + timeStr + "] " + fullReason + " (" + pkgName + ")";

        prefs.edit()
            .putLong("lock_until", lockUntil)
            .putString("lock_reason", fullReason)
            .putInt("auto_strike_count", strikes)
            .putLong("last_strike_time", now)
            .putString("last_debug_log", debugEntry)
            .apply();

        // STEP 1 (<2ms): IMMEDIATELY ATTACH HARDWARE BLACKOUT OVERLAY SO USER CANNOT SEE ANY IMAGES!
        serviceHandler.post(new Runnable() {
            @Override
            public void run() {
                showInstantHardwareLockOverlay();
                syncOverlayState();
            }
        });

        try {
            Vibrator vib = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (vib != null) vib.vibrate(250);
        } catch (Exception ignored) {}

        // STEP 2: Behind the blackout shield, back out of the browser page and go Home
        performGlobalAction(GLOBAL_ACTION_BACK);
        performGlobalAction(GLOBAL_ACTION_HOME);

        // STEP 3: Sync lock with Laptop
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String u = MainActivity.laptopBaseUrl + "/api/trigger?minutes=" + lockMinutes
                        + "&reason=" + URLEncoder.encode(fullReason, "UTF-8");
                    HttpURLConnection conn = (HttpURLConnection) new URL(u).openConnection();
                    conn.setRequestMethod("POST");
                    conn.setConnectTimeout(2500);
                    conn.getResponseCode();
                    conn.disconnect();
                } catch (Exception ignored) {}
            }
        }).start();
    }

    private boolean isBrowserOrSearchPackage(String pkg) {
        for (String b : BROWSER_PACKAGES) {
            if (pkg.contains(b)) return true;
        }
        return false;
    }

    private boolean isBrowserOrBlockerPackage(String pkg) {
        if (isBrowserOrSearchPackage(pkg)) return true;
        return pkg.contains("blocker") || pkg.contains("blocksite") || pkg.contains("detox");
    }

    private List<String> getAllKeywords(SharedPreferences prefs) {
        String customRaw = prefs.getString("custom_keywords", "");
        if (customRaw == null) customRaw = "";
        if (cachedKeywords != null && customRaw.equals(lastCustomKeywordsRaw)) {
            return cachedKeywords;
        }
        List<String> list = new ArrayList<String>(BUILT_IN_KEYWORDS.length + 32);
        list.addAll(Arrays.asList(BUILT_IN_KEYWORDS));
        if (!customRaw.isEmpty()) {
            String[] parts = customRaw.split(",");
            for (String p : parts) {
                String clean = p.trim().toLowerCase(Locale.ROOT);
                if (clean.length() >= 3 && !list.contains(clean)) {
                    list.add(clean);
                }
            }
        }
        lastCustomKeywordsRaw = customRaw;
        cachedKeywords = list;
        return list;
    }

    public static boolean containsKeywordWithBoundary(String text, String keyword) {
        if (text == null || keyword == null || keyword.length() < 3) return false;
        if (checkBoundaryMatch(text, keyword)) return true;
        if (text.contains("-") || text.contains("_") || keyword.contains("-") || keyword.contains("_")) {
            String normText = text.replace('-', ' ').replace('_', ' ');
            String normKw = keyword.replace('-', ' ').replace('_', ' ');
            if (checkBoundaryMatch(normText, normKw)) return true;
        }
        return false;
    }

    private static boolean checkBoundaryMatch(String text, String keyword) {
        int idx = text.indexOf(keyword);
        while (idx != -1) {
            boolean leftOk = (idx == 0) || !Character.isLetterOrDigit(text.charAt(idx - 1));
            int rightPos = idx + keyword.length();
            boolean rightOk = (rightPos >= text.length())
                || !Character.isLetterOrDigit(text.charAt(rightPos))
                || keyword.equals("porn");
            if (leftOk && rightOk) {
                return true;
            }
            idx = text.indexOf(keyword, idx + 1);
        }
        return false;
    }

    private TextView makeText(String text, int sp, String hexColor, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(sp);
        tv.setTextColor(Color.parseColor(hexColor));
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    private LinearLayout makeCard(String bgHex, String borderHex) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        int p = dp(16);
        card.setPadding(p, p, p, p);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(bgHex));
        gd.setCornerRadius(dp(16));
        gd.setStroke(dp(1), Color.parseColor(borderHex));
        card.setBackground(gd);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(14));
        card.setLayoutParams(lp);
        return card;
    }

    private Button makeActionButton(String label, String bgHex, String textHex) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(Color.parseColor(textHex));
        b.setTextSize(13);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setAllCaps(false);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(bgHex));
        gd.setCornerRadius(dp(10));
        b.setBackground(gd);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(46));
        b.setLayoutParams(lp);
        return b;
    }

    private int dp(int v) {
        float density = getResources().getDisplayMetrics().density;
        return Math.round(v * density);
    }

    @Override
    public void onInterrupt() {}
}
