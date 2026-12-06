package com.alliance.shieldpet;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.ConsoleMessage;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.net.URLEncoder;

public class MainActivity extends Activity {
    public static String laptopBaseUrl = "http://192.168.0.5:7788";

    private FrameLayout rootContainer;
    private LinearLayout contentContainer;
    private WebView webView;
    private ScrollView blockerScrollView;

    // Local embedded asset HTTP server for 100% offline Becoming WebView
    private ServerSocket localAssetServer;
    private int localServerPort = 0;

    // Top Navigation Bar
    private LinearLayout topShieldBar;
    private Button tabHabitsBtn;
    private Button tabBlockerBtn;
    private Button quickBlurBtn;
    private Button quickPanicBtn;
    private TextView statusIndicatorText;

    private static final int TAB_HABITS = 0;
    private static final int TAB_BLOCKER = 1;
    private int currentTab = TAB_HABITS;

    // Blocker UI components
    private LinearLayout lockOverlayLayout;
    private TextView lockReasonView;
    private TextView lockTimerView;
    private TextView lockAffirmationView;
    private TextView lockBreathView;
    private TextView accStatusText;
    private TextView batteryStatusText;
    private TextView strikeStatusText;
    private TextView debugLogText;
    private TextView customKwListText;
    private EditText newKwInput;
    private Button petToggleDashboardBtn;
    private Button blurToggleDashboardBtn;
    private Button blurTurnOffBtn;
    private Button blurTurnOnBtn;

    // Floating Shield Pet
    private LinearLayout floatingPetWrapper;
    private LinearLayout floatingPetExpanded;
    private TextView floatingPetOrb;
    private boolean isPetVisible = true;

    private final Handler timerHandler = new Handler(Looper.getMainLooper());
    private int affIndex = 0;
    private int breathStep = 0;
    private boolean wasLockedLastTick = false;

    private static final String[] AFFIRMATIONS = new String[]{
        "\"I am in full command of my mind, my energy, and my future.\"",
        "\"This urge is just a temporary chemical wave. It will peak and pass—I remain in control.\"",
        "\"I choose self-respect over regret. Tomorrow's version of me is thanking me right now.\"",
        "\"My attention is my most valuable currency. I refuse to give it away to pixels.\"",
        "\"Stand up, take 5 deep breaths, and drink cold water. You have already won.\""
    };

    private static final String[] WHY_REASONS = new String[]{
        "✦ To reclaim my mental sharpness, deep focus, and relentless ambition.",
        "✦ To live with 100% integrity—the same person in private as I am in public.",
        "✦ To protect my dopamine baseline, confidence, and real-world relationships.",
        "✦ Because every urge I defeat makes me stronger, calmer, and more unstoppable."
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // One-time clean reset on upgrade to v36.0
        SharedPreferences prefs = getSharedPreferences("guardian_prefs", Context.MODE_PRIVATE);
        if (prefs.getInt("reset_version", 0) < 36) {
            prefs.edit()
                .putLong("lock_until", 0)
                .putInt("auto_strike_count", 0)
                .putBoolean("pause_protection", false)
                .putString("laptop_url", laptopBaseUrl)
                .putString("lock_reason", "GUARDIAN SHIELD LOCKED")
                .putString("last_debug_log", "v36.0 Becoming Habit Tracker + Blur Toggle Active")
                .putInt("reset_version", 36)
                .apply();
        }

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        try {
            startService(new Intent(this, GuardianMonitorService.class));
        } catch (Exception ignored) {}

        rootContainer = new FrameLayout(this);
        rootContainer.setBackgroundColor(Color.parseColor("#070707"));

        // Content container holds Top Bar and the active view
        contentContainer = new LinearLayout(this);
        contentContainer.setOrientation(LinearLayout.VERTICAL);
        contentContainer.setBackgroundColor(Color.parseColor("#070707"));
        contentContainer.setLayoutParams(new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT));

        buildTopShieldBar();
        buildBecomingWebView();
        buildBlockerDashboard();

        contentContainer.addView(topShieldBar);
        contentContainer.addView(webView);
        contentContainer.addView(blockerScrollView);

        rootContainer.addView(contentContainer);

        buildFloatingCircularPet();
        buildFullScreenLockOverlay();

        setContentView(rootContainer);

        startLocalAssetServer();
        switchTab(TAB_HABITS);
        startTickLoop();
    }

    private void startLocalAssetServer() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    // Bind to local loopback 127.0.0.1 on a deterministic fixed port so localStorage origin NEVER changes across launches
                    int targetPort = 28931;
                    try {
                        localAssetServer = new ServerSocket(targetPort, 50, InetAddress.getByName("127.0.0.1"));
                    } catch (Exception e1) {
                        try {
                            localAssetServer = new ServerSocket(targetPort + 1, 50, InetAddress.getByName("127.0.0.1"));
                        } catch (Exception e2) {
                            localAssetServer = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
                        }
                    }
                    localServerPort = localAssetServer.getLocalPort();
                    android.util.Log.d("BecomingAssetServer", "Deterministic loopback asset server running on port " + localServerPort);

                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (webView != null) {
                                webView.loadUrl("http://127.0.0.1:" + localServerPort + "/");
                            }
                        }
                    });

                    while (localAssetServer != null && !localAssetServer.isClosed()) {
                        final Socket client = localAssetServer.accept();
                        new Thread(new Runnable() {
                            @Override
                            public void run() {
                                handleLocalClient(client);
                            }
                        }).start();
                    }
                } catch (Exception e) {
                    android.util.Log.e("BecomingAssetServer", "Error in local asset server", e);
                }
            }
        }).start();
    }

    private void handleLocalClient(Socket socket) {
        try {
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();
            BufferedReader reader = new BufferedReader(new InputStreamReader(in));
            String reqLine = reader.readLine();
            if (reqLine == null || reqLine.isEmpty()) {
                socket.close();
                return;
            }

            String[] parts = reqLine.split(" ");
            if (parts.length < 2) {
                socket.close();
                return;
            }

            String rawPath = parts[1];
            String path = rawPath.split("\\?")[0];
            if (path.equals("/") || path.equals("/index.html") || path.equals("/becoming") || path.equals("/becoming/")) {
                path = "index.html";
            } else if (path.startsWith("/becoming/")) {
                path = path.substring("/becoming/".length());
            }
            if (path.startsWith("/")) {
                path = path.substring(1);
            }

            String assetPath = "becoming/" + path;
            InputStream assetStream = null;
            try {
                assetStream = getAssets().open(assetPath);
            } catch (IOException e1) {
                try {
                    assetStream = getAssets().open(assetPath.replace('/', '\\'));
                } catch (IOException e2) {
                    // SPA Fallback: If route without extension and not in assets/_expo, serve index.html
                    if (!path.startsWith("assets/") && !path.startsWith("_expo/") && !path.contains(".")) {
                        try {
                            assetStream = getAssets().open("becoming/index.html");
                        } catch (IOException ignored) {}
                    }
                }
            }

            if (assetStream != null) {
                byte[] buffer = new byte[8192];
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                int n;
                while ((n = assetStream.read(buffer)) > 0) {
                    baos.write(buffer, 0, n);
                }
                assetStream.close();
                byte[] fileBytes = baos.toByteArray();

                String mime = getMimeType(path);
                String headers = "HTTP/1.1 200 OK\r\n"
                    + "Content-Type: " + mime + "\r\n"
                    + "Content-Length: " + fileBytes.length + "\r\n"
                    + "Access-Control-Allow-Origin: *\r\n"
                    + "Cache-Control: no-cache\r\n"
                    + "Connection: close\r\n\r\n";
                out.write(headers.getBytes("UTF-8"));
                out.write(fileBytes);
                out.flush();
            } else {
                String notFound = "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n";
                out.write(notFound.getBytes("UTF-8"));
                out.flush();
            }
            socket.close();
        } catch (Exception ignored) {
            try { socket.close(); } catch (Exception ignored2) {}
        }
    }

    private void buildTopShieldBar() {
        topShieldBar = new LinearLayout(this);
        topShieldBar.setOrientation(LinearLayout.VERTICAL);
        topShieldBar.setBackgroundColor(Color.parseColor("#0C0C0E"));
        topShieldBar.setPadding(dp(10), dp(8), dp(10), dp(8));
        topShieldBar.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT));

        // ROW 1: Huge 50% / 50% Equal-Width Tab Switcher (Impossible to miss on mobile!)
        LinearLayout tabsRow = new LinearLayout(this);
        tabsRow.setOrientation(LinearLayout.HORIZONTAL);
        tabsRow.setWeightSum(2f);
        tabsRow.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT));

        tabHabitsBtn = new Button(this);
        tabHabitsBtn.setText("🌱 Becoming");
        tabHabitsBtn.setTextSize(14);
        tabHabitsBtn.setAllCaps(false);
        tabHabitsBtn.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(0, dp(46), 1f);
        hLp.setMargins(0, 0, dp(5), 0);
        tabHabitsBtn.setLayoutParams(hLp);
        tabHabitsBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchTab(TAB_HABITS);
            }
        });

        tabBlockerBtn = new Button(this);
        tabBlockerBtn.setText("🛡 Shield Blocker");
        tabBlockerBtn.setTextSize(14);
        tabBlockerBtn.setAllCaps(false);
        tabBlockerBtn.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(0, dp(46), 1f);
        bLp.setMargins(dp(5), 0, 0, 0);
        tabBlockerBtn.setLayoutParams(bLp);
        tabBlockerBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchTab(TAB_BLOCKER);
            }
        });

        tabsRow.addView(tabHabitsBtn);
        tabsRow.addView(tabBlockerBtn);
        topShieldBar.addView(tabsRow);

        View rowSpacer = new View(this);
        rowSpacer.setLayoutParams(new LinearLayout.LayoutParams(1, dp(6)));
        topShieldBar.addView(rowSpacer);

        // ROW 2: 3 Large Equal-Width Quick Control Buttons (Activate Blocker | Blur Toggle | Panic Lock)
        LinearLayout actionsRow = new LinearLayout(this);
        actionsRow.setOrientation(LinearLayout.HORIZONTAL);
        actionsRow.setWeightSum(3f);
        actionsRow.setGravity(Gravity.CENTER_VERTICAL);
        actionsRow.setLayoutParams(new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT));

        statusIndicatorText = new Button(this);
        statusIndicatorText.setText("● Active (Blocker)");
        statusIndicatorText.setTextSize(12);
        statusIndicatorText.setTextColor(Color.parseColor("#F59E0B"));
        statusIndicatorText.setTypeface(Typeface.DEFAULT_BOLD);
        statusIndicatorText.setGravity(Gravity.CENTER);
        GradientDrawable actBg = new GradientDrawable();
        actBg.setColor(Color.parseColor("#18181B"));
        actBg.setCornerRadius(dp(10));
        actBg.setStroke(dp(1), Color.parseColor("#D97706"));
        statusIndicatorText.setBackground(actBg);
        LinearLayout.LayoutParams actLp = new LinearLayout.LayoutParams(0, dp(42), 1.1f);
        actLp.setMargins(0, 0, dp(4), 0);
        statusIndicatorText.setLayoutParams(actLp);
        statusIndicatorText.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchTab(TAB_BLOCKER);
                boolean accOn = false;
                try {
                    String s = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
                    if (!TextUtils.isEmpty(s) && s.contains(getPackageName())) accOn = true;
                } catch (Exception ignored) {}
                if (!accOn) {
                    try {
                        startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                    } catch (Exception ignored) {}
                }
            }
        });
        actionsRow.addView(statusIndicatorText);

        quickBlurBtn = new Button(this);
        quickBlurBtn.setText("🌫 Blur: ON");
        quickBlurBtn.setTextSize(12);
        quickBlurBtn.setTextColor(Color.WHITE);
        quickBlurBtn.setTypeface(Typeface.DEFAULT_BOLD);
        quickBlurBtn.setAllCaps(false);
        GradientDrawable bBg = new GradientDrawable();
        bBg.setColor(Color.parseColor("#065F46"));
        bBg.setCornerRadius(dp(10));
        bBg.setStroke(dp(1), Color.parseColor("#10B981"));
        quickBlurBtn.setBackground(bBg);
        LinearLayout.LayoutParams blurLp = new LinearLayout.LayoutParams(0, dp(42), 0.95f);
        blurLp.setMargins(dp(2), 0, dp(4), 0);
        quickBlurBtn.setLayoutParams(blurLp);
        quickBlurBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                SharedPreferences p = getSharedPreferences("guardian_prefs", Context.MODE_PRIVATE);
                boolean cur = p.getBoolean("enable_blur", true);
                setBlurShieldState(!cur);
            }
        });
        actionsRow.addView(quickBlurBtn);

        quickPanicBtn = new Button(this);
        quickPanicBtn.setText("⚡ Panic");
        quickPanicBtn.setTextSize(12);
        quickPanicBtn.setTextColor(Color.WHITE);
        quickPanicBtn.setTypeface(Typeface.DEFAULT_BOLD);
        quickPanicBtn.setAllCaps(false);
        GradientDrawable pBg = new GradientDrawable();
        pBg.setColor(Color.parseColor("#991B1B"));
        pBg.setCornerRadius(dp(10));
        pBg.setStroke(dp(1), Color.parseColor("#EF4444"));
        quickPanicBtn.setBackground(pBg);
        LinearLayout.LayoutParams panicLp = new LinearLayout.LayoutParams(0, dp(42), 0.95f);
        panicLp.setMargins(dp(2), 0, 0, 0);
        quickPanicBtn.setLayoutParams(panicLp);
        quickPanicBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showQuickPanicDialog();
            }
        });
        actionsRow.addView(quickPanicBtn);
        topShieldBar.addView(actionsRow);
    }

    private void switchTab(int tab) {
        currentTab = tab;
        if (tab == TAB_HABITS) {
            webView.setVisibility(View.VISIBLE);
            blockerScrollView.setVisibility(View.GONE);

            // Active Habits tab style (Amber gold theme)
            GradientDrawable hBg = new GradientDrawable();
            hBg.setColor(Color.parseColor("#D97706"));
            hBg.setCornerRadius(dp(8));
            tabHabitsBtn.setBackground(hBg);
            tabHabitsBtn.setTextColor(Color.WHITE);

            // Inactive Blocker tab style
            GradientDrawable bBg = new GradientDrawable();
            bBg.setColor(Color.parseColor("#18181B"));
            bBg.setCornerRadius(dp(8));
            bBg.setStroke(dp(1), Color.parseColor("#27272A"));
            tabBlockerBtn.setBackground(bBg);
            tabBlockerBtn.setTextColor(Color.parseColor("#A1A1AA"));

            if (localServerPort > 0 && (webView.getUrl() == null || !webView.getUrl().contains("127.0.0.1"))) {
                webView.loadUrl("http://127.0.0.1:" + localServerPort + "/");
            }
        } else {
            webView.setVisibility(View.GONE);
            blockerScrollView.setVisibility(View.VISIBLE);
            updatePermissionsStatus();

            // Inactive Habits tab style
            GradientDrawable hBg = new GradientDrawable();
            hBg.setColor(Color.parseColor("#18181B"));
            hBg.setCornerRadius(dp(8));
            hBg.setStroke(dp(1), Color.parseColor("#27272A"));
            tabHabitsBtn.setBackground(hBg);
            tabHabitsBtn.setTextColor(Color.parseColor("#A1A1AA"));

            // Active Blocker tab style
            GradientDrawable bBg = new GradientDrawable();
            bBg.setColor(Color.parseColor("#27272A"));
            bBg.setCornerRadius(dp(8));
            bBg.setStroke(dp(1), Color.parseColor("#D97706"));
            tabBlockerBtn.setBackground(bBg);
            tabBlockerBtn.setTextColor(Color.parseColor("#F59E0B"));
        }
    }

    private void showQuickPanicDialog() {
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("⚡ Instant Panic Shield");
        builder.setMessage("Select lock duration to immediately blackout distractions on phone & laptop:");
        builder.setPositiveButton("🔒 30 Min", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                triggerPanicLock(30, "Quick Panic 30m Lock");
            }
        });
        builder.setNeutralButton("🛡 15 Min", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                triggerPanicLock(15, "Quick Panic 15m Lock");
            }
        });
        builder.setNegativeButton("⚡ 5 Min", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                triggerPanicLock(5, "Quick Panic 5m Lock");
            }
        });
        builder.show();
    }

    private void buildBecomingWebView() {
        webView = new WebView(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f);
        webView.setLayoutParams(lp);
        webView.setBackgroundColor(Color.parseColor("#070707"));

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(true);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null);

        webView.addJavascriptInterface(new Object() {
            @JavascriptInterface
            public void triggerPanic(final int minutes, final String reason) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        triggerPanicLock(minutes, reason != null ? reason : "Triggered from Habit Tracker");
                    }
                });
            }

            @JavascriptInterface
            public boolean isLocked() {
                return isCurrentlyLocked();
            }

            @JavascriptInterface
            public void saveJourney(final String json) {
                if (json != null && json.length() > 10) {
                    SharedPreferences p = getSharedPreferences("becoming_storage", Context.MODE_PRIVATE);
                    p.edit().putString("@becoming/journey/v1", json).apply();
                }
            }

            @JavascriptInterface
            public String getJourney() {
                SharedPreferences p = getSharedPreferences("becoming_storage", Context.MODE_PRIVATE);
                String saved = p.getString("@becoming/journey/v1", "");
                if (saved != null && saved.length() > 10) {
                    return saved;
                }
                // Pre-seed with Champion profile so user is NEVER forced into blank onboarding
                String seed = getSeedJourneyJson();
                p.edit().putString("@becoming/journey/v1", seed).apply();
                return seed;
            }
        }, "AllianceShield");

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage consoleMessage) {
                android.util.Log.d("BecomingApp", consoleMessage.message() + " -- Line "
                    + consoleMessage.lineNumber() + " of "
                    + consoleMessage.sourceId());
                return true;
            }
        });

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onReceivedError(WebView view, int errorCode, String description, String failingUrl) {
                if (localServerPort > 0 && failingUrl != null && !failingUrl.startsWith("http://127.0.0.1:" + localServerPort)) {
                    view.loadUrl("http://127.0.0.1:" + localServerPort + "/");
                }
            }
        });
    }

    private String getMimeType(String path) {
        String lower = path.toLowerCase();
        if (lower.endsWith(".html") || lower.endsWith(".htm")) return "text/html; charset=utf-8";
        if (lower.endsWith(".js") || lower.endsWith(".mjs")) return "application/javascript; charset=utf-8";
        if (lower.endsWith(".css")) return "text/css; charset=utf-8";
        if (lower.endsWith(".json")) return "application/json; charset=utf-8";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".svg")) return "image/svg+xml";
        if (lower.endsWith(".ico")) return "image/x-icon";
        if (lower.endsWith(".woff")) return "font/woff";
        if (lower.endsWith(".woff2")) return "font/woff2";
        if (lower.endsWith(".ttf")) return "font/ttf";
        if (lower.endsWith(".otf")) return "font/otf";
        if (lower.endsWith(".mp3")) return "audio/mpeg";
        if (lower.endsWith(".wav")) return "audio/wav";
        return "application/octet-stream";
    }

    private String getSeedJourneyJson() {
        String today = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(new java.util.Date());
        return "{\"version\":2,\"user\":{\"id\":\"user-champion\",\"name\":\"Champion\",\"createdAt\":\"" + today + "\"},"
            + "\"habits\":["
            + "{\"id\":\"habit-1\",\"name\":\"Morning Movement & Pushups\",\"icon\":\"barbell-outline\",\"category\":\"Fitness\",\"frequency\":[0,1,2,3,4,5,6],\"priority\":\"high\",\"durationMinutes\":20,\"createdAt\":\"" + today + "\",\"schedules\":[{\"effectiveFrom\":\"" + today + "\",\"frequency\":[0,1,2,3,4,5,6]}],\"unit\":\"reps\",\"target\":20},"
            + "{\"id\":\"habit-2\",\"name\":\"Deep Focus & Coding\",\"icon\":\"flash-outline\",\"category\":\"Skills\",\"frequency\":[0,1,2,3,4,5,6],\"priority\":\"high\",\"durationMinutes\":45,\"createdAt\":\"" + today + "\",\"schedules\":[{\"effectiveFrom\":\"" + today + "\",\"frequency\":[0,1,2,3,4,5,6]}],\"unit\":\"min\",\"target\":45},"
            + "{\"id\":\"habit-3\",\"name\":\"Hydrate & Cold Water Reset\",\"icon\":\"sunny-outline\",\"category\":\"Health\",\"frequency\":[0,1,2,3,4,5,6],\"priority\":\"medium\",\"durationMinutes\":10,\"createdAt\":\"" + today + "\",\"schedules\":[{\"effectiveFrom\":\"" + today + "\",\"frequency\":[0,1,2,3,4,5,6]}],\"unit\":\"glasses\",\"target\":8},"
            + "{\"id\":\"habit-4\",\"name\":\"Daily Reflection & Journal\",\"icon\":\"book-outline\",\"category\":\"Mind\",\"frequency\":[0,1,2,3,4,5,6],\"priority\":\"medium\",\"durationMinutes\":15,\"createdAt\":\"" + today + "\",\"schedules\":[{\"effectiveFrom\":\"" + today + "\",\"frequency\":[0,1,2,3,4,5,6]}]}"
            + "],\"completions\":[],\"journal\":[],"
            + "\"goals\":[{\"id\":\"goal-1\",\"title\":\"Unbreakable Self-Mastery\",\"category\":\"Mind\",\"startDate\":\"" + today + "\",\"targetDate\":\"2026-12-31\",\"target\":50,\"linkedHabitIds\":[\"habit-1\",\"habit-2\"]}],"
            + "\"milestones\":[],\"weeklyTargets\":[],"
            + "\"affirmations\":[{\"id\":\"affirmation-1\",\"text\":\"I am in full command of my mind, my energy, and my future.\",\"active\":true}],"
            + "\"moments\":[],\"voiceReflections\":[],\"growth\":{},"
            + "\"settings\":{\"haptics\":true,\"motion\":true,\"reminders\":false},"
            + "\"demo\":false}";
    }

    private void buildBlockerDashboard() {
        blockerScrollView = new ScrollView(this);
        blockerScrollView.setFillViewport(true);
        blockerScrollView.setBackgroundColor(Color.parseColor("#070707"));
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f);
        blockerScrollView.setLayoutParams(bLp);

        LinearLayout mainCol = new LinearLayout(this);
        mainCol.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(18);
        mainCol.setPadding(pad, dp(18), pad, dp(110));

        // Header
        mainCol.addView(makeText("● BECOMING SHIELD & RELAPSE DEFENSE", 11, "#F59E0B", true));
        TextView header = makeText("🛡 Guardian Shield Pet", 24, "#F4F4F5", true);
        header.setPadding(0, dp(4), 0, dp(4));
        mainCol.addView(header);
        TextView sub = makeText("Works 100% Offline on Your Phone + Optional Cloud Sync: Automatically blocks restricted searches in <2ms on Pinterest, YouTube, Chrome & Google.", 12, "#71717A", false);
        sub.setPadding(0, 0, 0, dp(14));
        mainCol.addView(sub);

        // Card 1 (TOP OF SCREEN): Large One-Tap Accessibility & Battery Activation Card
        LinearLayout permCard = makeCard("#121214", "#D97706");
        permCard.addView(makeText("🟢 ACTIVATE KEYWORD BLOCKER (TAP BELOW)", 13, "#F59E0B", true));

        accStatusText = makeText("1. Accessibility (Browser Keyword Detector): Checking...", 14, "#FDE047", true);
        accStatusText.setPadding(0, dp(8), 0, dp(4));
        permCard.addView(accStatusText);

        batteryStatusText = makeText("2. Battery (Always Run in Background): Checking...", 13, "#FDE047", true);
        batteryStatusText.setPadding(0, 0, 0, dp(12));
        permCard.addView(batteryStatusText);

        Button btnAcc = makeActionButton("🟢 TAP HERE TO ACTIVATE KEYWORD BLOCKER ➔", "#D97706", "#FFFFFF");
        btnAcc.setTextSize(15);
        LinearLayout.LayoutParams bigAccLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(58));
        btnAcc.setLayoutParams(bigAccLp);
        btnAcc.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    Intent i = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
                    startActivity(i);
                } catch (Exception ignored) {}
            }
        });
        permCard.addView(btnAcc);

        addSpacer(permCard, 10);

        Button btnBattery = makeActionButton("🔋 Step 2: Allow Unrestricted Battery ➔", "#27272A", "#F59E0B");
        btnBattery.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                    i.setData(Uri.parse("package:" + getPackageName()));
                    startActivity(i);
                } catch (Exception e) {
                    try {
                        Intent i2 = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                        i2.setData(Uri.parse("package:" + getPackageName()));
                        startActivity(i2);
                    } catch (Exception ignored) {}
                }
            }
        });
        permCard.addView(btnBattery);

        addSpacer(permCard, 8);

        Button btnRestricted = makeActionButton("⚙ Step 3: Turn ON Display & Usage Access ➔", "#18181B", "#E4E4E7");
        btnRestricted.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    Intent i = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
                    startActivity(i);
                } catch (Exception ignored) {}
            }
        });
        permCard.addView(btnRestricted);
        mainCol.addView(permCard);

        // Card 2: Instant Panic Buttons (5m / 15m / 30m)
        LinearLayout panicCard = makeCard("#121214", "#27272A");
        panicCard.addView(makeText("⚡ INSTANT PANIC SHIELD (LOCKS PHONE & LAPTOP)", 12, "#FCA5A5", true));
        TextView panicDesc = makeText("Feeling an urge? Tap 5m, 15m, or 30m below (or tap your floating Shield Pet) to immediately blackout distractions:", 13, "#E4E4E7", false);
        panicDesc.setPadding(0, dp(4), 0, dp(12));
        panicCard.addView(panicDesc);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setWeightSum(3f);
        btnRow.addView(makePanicButton("⚡ 5 Min", "#7F1D1D", 5));
        btnRow.addView(makePanicButton("🛡 15 Min", "#991B1B", 15));
        btnRow.addView(makePanicButton("🔒 30 Min", "#581C1C", 30));
        panicCard.addView(btnRow);
        mainCol.addView(panicCard);

        // Card 2: Floating Pet Visibility Controller
        LinearLayout petControlCard = makeCard("#121214", "#27272A");
        petControlCard.addView(makeText("🐾 FLOATING CIRCULAR PET ON SCREEN", 12, "#F59E0B", true));
        TextView petDesc = makeText("Keep the floating circular pet on your screen for instant panic lock, or hide it when recording videos or taking screenshots:", 13, "#E4E4E7", false);
        petDesc.setPadding(0, dp(4), 0, dp(10));
        petControlCard.addView(petDesc);

        petToggleDashboardBtn = makeActionButton("🐾 Floating Pet: VISIBLE (Tap to Hide)", "#18181B", "#F59E0B");
        petToggleDashboardBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                isPetVisible = !isPetVisible;
                updatePetVisibility();
            }
        });
        petControlCard.addView(petToggleDashboardBtn);
        mainCol.addView(petControlCard);

        // Card 2B: AI Image Blur Controller (Turn OFF / Turn ON Blur on Laptop & Phone)
        LinearLayout blurControlCard = makeCard("#121214", "#10B981");
        blurControlCard.addView(makeText("🌫 AI REVEALING IMAGE BLUR SHIELD (REMOTE CONTROL)", 12, "#34D399", true));
        TextView blurDesc = makeText("Instantly Turn OFF or Turn ON the live AI image blur shield on your laptop & browser directly from your phone:", 13, "#E4E4E7", false);
        blurDesc.setPadding(0, dp(4), 0, dp(10));
        blurControlCard.addView(blurDesc);

        blurToggleDashboardBtn = makeActionButton("🌫 AI Blur Shield: ACTIVE (Tap to Turn OFF)", "#065F46", "#FFFFFF");
        blurToggleDashboardBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                SharedPreferences p = getSharedPreferences("guardian_prefs", Context.MODE_PRIVATE);
                boolean cur = p.getBoolean("enable_blur", true);
                setBlurShieldState(!cur);
            }
        });
        blurControlCard.addView(blurToggleDashboardBtn);

        addSpacer(blurControlCard, 8);

        LinearLayout blurBtnRow = new LinearLayout(this);
        blurBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        blurBtnRow.setWeightSum(2f);

        blurTurnOffBtn = new Button(this);
        blurTurnOffBtn.setText("🚫 Turn OFF Blur");
        blurTurnOffBtn.setTextSize(13);
        blurTurnOffBtn.setTextColor(Color.WHITE);
        blurTurnOffBtn.setTypeface(Typeface.DEFAULT_BOLD);
        blurTurnOffBtn.setAllCaps(false);
        GradientDrawable offBg = new GradientDrawable();
        offBg.setColor(Color.parseColor("#991B1B"));
        offBg.setCornerRadius(dp(10));
        offBg.setStroke(dp(1), Color.parseColor("#EF4444"));
        blurTurnOffBtn.setBackground(offBg);
        LinearLayout.LayoutParams offLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        offLp.setMargins(0, 0, dp(6), 0);
        blurTurnOffBtn.setLayoutParams(offLp);
        blurTurnOffBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setBlurShieldState(false);
            }
        });

        blurTurnOnBtn = new Button(this);
        blurTurnOnBtn.setText("✅ Turn ON Blur");
        blurTurnOnBtn.setTextSize(13);
        blurTurnOnBtn.setTextColor(Color.WHITE);
        blurTurnOnBtn.setTypeface(Typeface.DEFAULT_BOLD);
        blurTurnOnBtn.setAllCaps(false);
        GradientDrawable onBg = new GradientDrawable();
        onBg.setColor(Color.parseColor("#065F46"));
        onBg.setCornerRadius(dp(10));
        onBg.setStroke(dp(1), Color.parseColor("#10B981"));
        blurTurnOnBtn.setBackground(onBg);
        LinearLayout.LayoutParams onLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        onLp.setMargins(dp(6), 0, 0, 0);
        blurTurnOnBtn.setLayoutParams(onLp);
        blurTurnOnBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setBlurShieldState(true);
            }
        });

        blurBtnRow.addView(blurTurnOffBtn);
        blurBtnRow.addView(blurTurnOnBtn);
        blurControlCard.addView(blurBtnRow);
        mainCol.addView(blurControlCard);

        // Card 3: Progressive Escalation Status & Custom Keyword Manager
        LinearLayout kwCard = makeCard("#121214", "#27272A");
        kwCard.addView(makeText("🎯 AUTOMATIC BROWSER DETECTOR (15m ➔ 30m ESCALATION)", 12, "#D97706", true));

        strikeStatusText = makeText("Current Escalation Level: 1st Detection = 15 Min Lock | 2nd Detection = 30 Min Lock", 12, "#F59E0B", true);
        strikeStatusText.setPadding(0, dp(6), 0, dp(4));
        kwCard.addView(strikeStatusText);

        debugLogText = makeText("Last Event: None yet", 11, "#71717A", false);
        debugLogText.setPadding(0, 0, 0, dp(10));
        kwCard.addView(debugLogText);

        customKwListText = makeText("58+ Core Adult & Suggestive Keywords Active", 12, "#E4E4E7", false);
        customKwListText.setPadding(0, 0, 0, dp(8));
        kwCard.addView(customKwListText);

        newKwInput = new EditText(this);
        newKwInput.setHint("Add extra trigger keyword (min 3 chars)...");
        newKwInput.setHintTextColor(Color.parseColor("#71717A"));
        newKwInput.setTextColor(Color.WHITE);
        newKwInput.setTextSize(13);
        newKwInput.setSingleLine(true);
        int ip = dp(10);
        newKwInput.setPadding(ip, ip, ip, ip);
        GradientDrawable inBg = new GradientDrawable();
        inBg.setColor(Color.parseColor("#0A0A0C"));
        inBg.setCornerRadius(dp(8));
        inBg.setStroke(dp(1), Color.parseColor("#27272A"));
        newKwInput.setBackground(inBg);
        kwCard.addView(newKwInput);

        addSpacer(kwCard, 8);

        Button addKwBtn = makeActionButton("+ Add Custom Trigger Keyword", "#D97706", "#FFFFFF");
        addKwBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final String kw = newKwInput.getText().toString().trim().toLowerCase();
                if (kw.length() < 3) {
                    Toast.makeText(MainActivity.this, "Enter at least 3 characters", Toast.LENGTH_SHORT).show();
                    return;
                }
                SharedPreferences p = getSharedPreferences("guardian_prefs", Context.MODE_PRIVATE);
                String existing = p.getString("custom_keywords", "");
                final String updated = existing.isEmpty() ? kw : existing + "," + kw;
                p.edit().putString("custom_keywords", updated).apply();
                newKwInput.setText("");
                updatePermissionsStatus();
                Toast.makeText(MainActivity.this, "Added \"" + kw + "\" to Active Protection!", Toast.LENGTH_SHORT).show();

                // 2-Way Sync: Immediately broadcast new keyword to Laptop and Cloud Relay
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            String u = laptopBaseUrl + "/api/phone-command?action=add_keyword&kw=" + URLEncoder.encode(kw, "UTF-8");
                            HttpURLConnection conn = (HttpURLConnection) new URL(u).openConnection();
                            conn.setRequestMethod("GET");
                            conn.setConnectTimeout(2500);
                            conn.getResponseCode();
                            conn.disconnect();
                        } catch (Exception ignored) {}

                        try {
                            String payload = "SYNC|UNLOCK=0|PAUSE=0|FIRST=15|SECOND=30|LOCK_TOK=0|LOCK_MINS=15|KWS=" + updated;
                            HttpURLConnection c2 = (HttpURLConnection) new URL("https://ntfy.sh/alliance_shield_guardian_9c467628").openConnection();
                            c2.setRequestMethod("POST");
                            c2.setDoOutput(true);
                            c2.getOutputStream().write(payload.getBytes("UTF-8"));
                            c2.setConnectTimeout(2500);
                            c2.getResponseCode();
                            c2.disconnect();
                        } catch (Exception ignored) {}
                    }
                }).start();
            }
        });
        kwCard.addView(addKwBtn);

        addSpacer(kwCard, 6);

        Button clearKwBtn = makeActionButton("Clear Custom Keywords", "#18181B", "#A1A1AA");
        clearKwBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                SharedPreferences p = getSharedPreferences("guardian_prefs", Context.MODE_PRIVATE);
                p.edit().putString("custom_keywords", "").apply();
                updatePermissionsStatus();
                Toast.makeText(MainActivity.this, "Cleared custom keywords.", Toast.LENGTH_SHORT).show();
            }
        });
        kwCard.addView(clearKwBtn);
        mainCol.addView(kwCard);

        // Card 5: Identity & Why I Started
        LinearLayout idCard = makeCard("#121214", "#D97706");
        idCard.addView(makeText("👑 REMEMBER WHO YOU ARE", 12, "#F59E0B", true));
        TextView idText = makeText("I am in full command of my mind, my energy, and my future. I do not trade my long-term purpose, self-respect, and clarity for a hollow, temporary distraction.", 15, "#F4F4F5", true);
        idText.setPadding(0, dp(6), 0, dp(14));
        idCard.addView(idText);

        idCard.addView(makeText("WHY YOU STARTED THIS JOURNEY", 12, "#D97706", true));
        for (String w : WHY_REASONS) {
            TextView wv = makeText(w, 13, "#E4E4E7", false);
            wv.setPadding(0, dp(6), 0, 0);
            idCard.addView(wv);
        }
        mainCol.addView(idCard);

        blockerScrollView.addView(mainCol);
    }

    private void setBlurShieldState(final boolean enabled) {
        final SharedPreferences p = getSharedPreferences("guardian_prefs", Context.MODE_PRIVATE);
        p.edit().putBoolean("enable_blur", enabled).apply();
        updateBlurUi(enabled);
        Toast.makeText(
            MainActivity.this,
            enabled ? "🌫 AI Image Blur Turned ON!" : "🚫 AI Image Blur Turned OFF!",
            Toast.LENGTH_SHORT
        ).show();

        final String kws = p.getString("custom_keywords", "");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String action = enabled ? "blur_on" : "blur_off";
                    String u = laptopBaseUrl + "/api/phone-command?action=" + action;
                    HttpURLConnection conn = (HttpURLConnection) new URL(u).openConnection();
                    conn.setRequestMethod("GET");
                    conn.setConnectTimeout(2500);
                    conn.getResponseCode();
                    conn.disconnect();
                } catch (Exception ignored) {}

                try {
                    String payload = "SYNC|UNLOCK=0|PAUSE=0|BLUR=" + (enabled ? "1" : "0") + "|FIRST=15|SECOND=30|LOCK_TOK=0|LOCK_MINS=15|KWS=" + kws;
                    HttpURLConnection c2 = (HttpURLConnection) new URL("https://ntfy.sh/alliance_shield_guardian_9c467628").openConnection();
                    c2.setRequestMethod("POST");
                    c2.setDoOutput(true);
                    c2.getOutputStream().write(payload.getBytes("UTF-8"));
                    c2.setConnectTimeout(2500);
                    c2.getResponseCode();
                    c2.disconnect();
                } catch (Exception ignored) {}
            }
        }).start();
    }

    private void updateBlurUi(boolean enabled) {
        if (quickBlurBtn != null) {
            quickBlurBtn.setText(enabled ? "🌫 Blur: ON" : "🚫 Blur: OFF");
            GradientDrawable bBg = new GradientDrawable();
            bBg.setColor(Color.parseColor(enabled ? "#065F46" : "#3F3F46"));
            bBg.setCornerRadius(dp(8));
            bBg.setStroke(dp(1), Color.parseColor(enabled ? "#10B981" : "#71717A"));
            quickBlurBtn.setBackground(bBg);
        }
        if (blurToggleDashboardBtn != null) {
            blurToggleDashboardBtn.setText(enabled
                ? "🌫 AI Blur Shield: ACTIVE (Tap to Turn OFF)"
                : "🚫 AI Blur Shield: TURNED OFF (Tap to Turn ON)");
            GradientDrawable dBg = new GradientDrawable();
            dBg.setColor(Color.parseColor(enabled ? "#065F46" : "#27272A"));
            dBg.setCornerRadius(dp(10));
            dBg.setStroke(dp(1), Color.parseColor(enabled ? "#10B981" : "#EF4444"));
            blurToggleDashboardBtn.setBackground(dBg);
            blurToggleDashboardBtn.setTextColor(Color.parseColor(enabled ? "#FFFFFF" : "#FCA5A5"));
        }
    }

    private void updatePetVisibility() {
        if (isPetVisible) {
            floatingPetWrapper.setVisibility(View.VISIBLE);
            floatingPetOrb.setVisibility(View.VISIBLE);
            floatingPetExpanded.setVisibility(View.GONE);
            if (petToggleDashboardBtn != null) {
                petToggleDashboardBtn.setText("🐾 Floating Pet: VISIBLE (Tap to Hide)");
                petToggleDashboardBtn.setTextColor(Color.parseColor("#F59E0B"));
            }
        } else {
            floatingPetWrapper.setVisibility(View.GONE);
            floatingPetExpanded.setVisibility(View.GONE);
            if (petToggleDashboardBtn != null) {
                petToggleDashboardBtn.setText("🙈 Floating Pet: HIDDEN (Tap to Show)");
                petToggleDashboardBtn.setTextColor(Color.parseColor("#FCA5A5"));
            }
        }
    }

    private void addSpacer(LinearLayout parent, int dpHeight) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(dpHeight)));
        parent.addView(v);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        updatePermissionsStatus();
        updateLockUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        updatePermissionsStatus();
        updateLockUi();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (isCurrentlyLocked()) {
            try {
                ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
                if (am != null) {
                    am.moveTaskToFront(getTaskId(), 0);
                }
            } catch (Exception ignored) {}
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (localAssetServer != null) {
            try { localAssetServer.close(); } catch (Exception ignored) {}
        }
    }

    @Override
    public void onBackPressed() {
        if (isCurrentlyLocked()) {
            return;
        }
        if (currentTab == TAB_HABITS && webView != null && webView.canGoBack()) {
            webView.goBack();
            return;
        }
        if (currentTab == TAB_BLOCKER) {
            switchTab(TAB_HABITS);
            return;
        }
        super.onBackPressed();
    }

    private void updatePermissionsStatus() {
        SharedPreferences prefs = getSharedPreferences("guardian_prefs", Context.MODE_PRIVATE);
        updateBlurUi(prefs.getBoolean("enable_blur", true));
        boolean paused = prefs.getBoolean("pause_protection", false);
        int strikes = prefs.getInt("auto_strike_count", 0);
        int firstM = prefs.getInt("first_strike_mins", 15);
        int secondM = prefs.getInt("second_strike_mins", 30);
        if (paused) {
            strikeStatusText.setText("⏸ Auto-Keyword Detection PAUSED from Laptop (Manual 5m/15m/30m Only)");
            strikeStatusText.setTextColor(Color.parseColor("#FDE047"));
        } else if (strikes == 0) {
            strikeStatusText.setText("✓ Auto-Detect Active: 1st Keyword = " + firstM + "m Lock ➔ Repeat = " + secondM + "m Lock");
            strikeStatusText.setTextColor(Color.parseColor("#F59E0B"));
        } else {
            strikeStatusText.setText("⚠ Strike #" + strikes + " Recorded: Next Browser Keyword will Lock for " + secondM + " MINUTES!");
            strikeStatusText.setTextColor(Color.parseColor("#EF4444"));
        }

        String lastDebug = prefs.getString("last_debug_log", "No auto-triggers recorded yet.");
        debugLogText.setText("Last Trigger Log: " + lastDebug);

        String customKw = prefs.getString("custom_keywords", "");
        if (customKw == null || customKw.trim().isEmpty()) {
            customKwListText.setText("Active Rules: 110+ Built-in Protection Rules (Safe Search & Relapse Defense Active)");
        } else {
            String[] parts = customKw.split(",");
            customKwListText.setText("Active Rules: 110+ Built-in + " + parts.length + " Custom:\n" + customKw.replace(",", ", "));
        }

        boolean accEnabled = false;
        try {
            String enabledServices = Settings.Secure.getString(
                getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (!TextUtils.isEmpty(enabledServices) && enabledServices.contains(getPackageName())) {
                accEnabled = true;
            }
        } catch (Exception ignored) {}

        if (accEnabled) {
            accStatusText.setText("✓ 1. Accessibility (Browser Keyword Detector): ACTIVE!");
            accStatusText.setTextColor(Color.parseColor("#34D399"));
            if (statusIndicatorText != null) {
                statusIndicatorText.setText("● Blocker: ON");
                statusIndicatorText.setTextColor(Color.parseColor("#34D399"));
            }
        } else {
            accStatusText.setText("⚠ 1. Accessibility: Tap GREEN button below to turn ON");
            accStatusText.setTextColor(Color.parseColor("#FDE047"));
            if (statusIndicatorText != null) {
                statusIndicatorText.setText("⚠ Activate Blocker");
                statusIndicatorText.setTextColor(Color.parseColor("#FDE047"));
            }
        }

        boolean batteryUnrestricted = false;
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null && pm.isIgnoringBatteryOptimizations(getPackageName())) {
                batteryUnrestricted = true;
            }
        } catch (Exception ignored) {}

        if (batteryUnrestricted) {
            batteryStatusText.setText("✓ 2. Battery (Always-On Background): UNRESTRICTED!");
            batteryStatusText.setTextColor(Color.parseColor("#F59E0B"));
        } else {
            batteryStatusText.setText("⚠ 2. Battery: Tap Step 3 below to allow background protection");
            batteryStatusText.setTextColor(Color.parseColor("#FDE047"));
        }
    }

    private void buildFloatingCircularPet() {
        FrameLayout.LayoutParams wrapParams = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM | Gravity.RIGHT);
        wrapParams.setMargins(dp(16), dp(16), dp(16), dp(18));

        floatingPetWrapper = new LinearLayout(this);
        floatingPetWrapper.setOrientation(LinearLayout.VERTICAL);
        floatingPetWrapper.setGravity(Gravity.RIGHT);
        floatingPetWrapper.setLayoutParams(wrapParams);

        floatingPetOrb = new TextView(this);
        floatingPetOrb.setText("🛡");
        floatingPetOrb.setTextSize(28);
        floatingPetOrb.setGravity(Gravity.CENTER);
        GradientDrawable orbBg = new GradientDrawable();
        orbBg.setShape(GradientDrawable.OVAL);
        orbBg.setColor(Color.parseColor("#141416"));
        orbBg.setStroke(dp(3), Color.parseColor("#D97706"));
        floatingPetOrb.setBackground(orbBg);
        LinearLayout.LayoutParams orbParams = new LinearLayout.LayoutParams(dp(66), dp(66));
        floatingPetOrb.setLayoutParams(orbParams);

        floatingPetExpanded = makeCard("#121214", "#D97706");
        floatingPetExpanded.setVisibility(View.GONE);
        LinearLayout.LayoutParams expParams = new LinearLayout.LayoutParams(dp(290), ViewGroup.LayoutParams.WRAP_CONTENT);
        floatingPetExpanded.setLayoutParams(expParams);

        LinearLayout topHeader = new LinearLayout(this);
        topHeader.setOrientation(LinearLayout.HORIZONTAL);
        topHeader.setGravity(Gravity.CENTER_VERTICAL);
        TextView petTitle = makeText("🛡 SHIELD PET", 11, "#F59E0B", true);
        LinearLayout.LayoutParams ptParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        petTitle.setLayoutParams(ptParams);
        topHeader.addView(petTitle);

        TextView hidePetBtn = makeText("🙈 Hide Pet", 11, "#FCA5A5", true);
        hidePetBtn.setPadding(dp(8), dp(4), dp(8), dp(4));
        hidePetBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                isPetVisible = false;
                updatePetVisibility();
                Toast.makeText(MainActivity.this, "Pet hidden! Turn back on in Blocker tab anytime.", Toast.LENGTH_SHORT).show();
            }
        });
        topHeader.addView(hidePetBtn);

        TextView offBlurPetBtn = makeText("🚫 Blur OFF", 11, "#34D399", true);
        offBlurPetBtn.setPadding(dp(8), dp(4), dp(8), dp(4));
        offBlurPetBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                setBlurShieldState(false);
            }
        });
        topHeader.addView(offBlurPetBtn);

        TextView closeBtn = makeText("—", 14, "#A1A1AA", true);
        closeBtn.setPadding(dp(8), dp(2), dp(4), dp(2));
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                floatingPetExpanded.setVisibility(View.GONE);
                floatingPetOrb.setVisibility(View.VISIBLE);
            }
        });
        topHeader.addView(closeBtn);
        floatingPetExpanded.addView(topHeader);

        LinearLayout expBtnRow = new LinearLayout(this);
        expBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        expBtnRow.setWeightSum(3f);
        expBtnRow.setPadding(0, dp(8), 0, 0);
        expBtnRow.addView(makePanicButton("⚡ 5m", "#7F1D1D", 5));
        expBtnRow.addView(makePanicButton("🛡 15m", "#991B1B", 15));
        expBtnRow.addView(makePanicButton("🔒 30m", "#581C1C", 30));
        floatingPetExpanded.addView(expBtnRow);

        floatingPetOrb.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                floatingPetOrb.setVisibility(View.GONE);
                floatingPetExpanded.setVisibility(View.VISIBLE);
            }
        });

        floatingPetWrapper.addView(floatingPetExpanded);
        floatingPetWrapper.addView(floatingPetOrb);
        rootContainer.addView(floatingPetWrapper);
    }

    private void buildFullScreenLockOverlay() {
        lockOverlayLayout = new LinearLayout(this);
        lockOverlayLayout.setOrientation(LinearLayout.VERTICAL);
        lockOverlayLayout.setBackgroundColor(Color.parseColor("#070707"));
        lockOverlayLayout.setPadding(dp(20), dp(28), dp(20), dp(24));
        lockOverlayLayout.setVisibility(View.GONE);
        lockOverlayLayout.setClickable(true);
        lockOverlayLayout.setFocusable(true);

        lockReasonView = makeText("🛡 GUARDIAN SHIELD ENGAGED — PHONE LOCKED", 13, "#FCA5A5", true);
        lockReasonView.setGravity(Gravity.CENTER);
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setCornerRadius(dp(12));
        badgeBg.setColor(Color.parseColor("#18181B"));
        badgeBg.setStroke(dp(1), Color.parseColor("#7F1D1D"));
        lockReasonView.setBackground(badgeBg);
        lockReasonView.setPadding(dp(14), dp(12), dp(14), dp(12));
        lockOverlayLayout.addView(lockReasonView);

        lockTimerView = makeText("15:00", 68, "#F4F4F5", true);
        lockTimerView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        lockTimerView.setGravity(Gravity.CENTER);
        lockTimerView.setPadding(0, dp(12), 0, dp(6));
        lockOverlayLayout.addView(lockTimerView);

        lockBreathView = makeText("🫁 Box Breath: Inhale Slowly Through Nose... (4s)", 14, "#F59E0B", true);
        lockBreathView.setGravity(Gravity.CENTER);
        lockBreathView.setPadding(0, 0, 0, dp(16));
        lockOverlayLayout.addView(lockBreathView);

        LinearLayout affCard = makeCard("#121214", "#D97706");
        affCard.addView(makeText("LOOK AT YOURSELF & SPEAK OUT LOUD:", 11, "#F59E0B", true));
        lockAffirmationView = makeText(AFFIRMATIONS[0], 17, "#F4F4F5", true);
        lockAffirmationView.setPadding(0, dp(8), 0, dp(12));
        affCard.addView(lockAffirmationView);

        Button nextAffBtn = makeActionButton("✓ I Spoke This Out Loud — Next Affirmation ➔", "#D97706", "#FFFFFF");
        nextAffBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                affIndex = (affIndex + 1) % AFFIRMATIONS.length;
                lockAffirmationView.setText(AFFIRMATIONS[affIndex]);
            }
        });
        affCard.addView(nextAffBtn);
        lockOverlayLayout.addView(affCard);

        LinearLayout chalCard = makeCard("#121214", "#27272A");
        chalCard.addView(makeText("IMMEDIATE PHYSICAL RESET", 11, "#D97706", true));
        TextView chalText = makeText("Put the phone down on the desk, stand up right now, do 20 pushups, and drink a full glass of water.", 14, "#E4E4E7", false);
        chalText.setPadding(0, dp(6), 0, 0);
        chalCard.addView(chalText);
        lockOverlayLayout.addView(chalCard);

        Button extBtn = makeActionButton("+5 Minutes Extra Protection", "#18181B", "#A1A1AA");
        extBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                triggerPanicLock(5, "Extended +5m Protection");
            }
        });
        lockOverlayLayout.addView(extBtn);

        addSpacer(lockOverlayLayout, 10);

        TextView strictLockNote = makeText("🔒 STRICT LOCK ACTIVE — Phone stays locked until timer reaches 00:00 (or unlocked via Laptop Wi-Fi Sync)", 12, "#94A3B8", true);
        strictLockNote.setGravity(Gravity.CENTER);
        strictLockNote.setPadding(dp(10), dp(10), dp(10), dp(10));
        lockOverlayLayout.addView(strictLockNote);

        rootContainer.addView(lockOverlayLayout, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT));
    }

    public void triggerPanicLock(final int minutes, final String reason) {
        SharedPreferences prefs = getSharedPreferences("guardian_prefs", Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();
        long currentUntil = prefs.getLong("lock_until", 0);
        long baseTime = Math.max(now, currentUntil);
        long newUntil = baseTime + (minutes * 60L * 1000L);

        prefs.edit()
            .putLong("lock_until", newUntil)
            .putString("lock_reason", reason)
            .apply();

        if (floatingPetExpanded != null) floatingPetExpanded.setVisibility(View.GONE);
        if (floatingPetOrb != null && isPetVisible) floatingPetOrb.setVisibility(View.VISIBLE);

        try { startLockTask(); } catch (Exception ignored) {}
        updateLockUi();

        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String u = laptopBaseUrl + "/api/trigger?minutes=" + minutes
                        + "&reason=" + URLEncoder.encode(reason, "UTF-8");
                    HttpURLConnection conn = (HttpURLConnection) new URL(u).openConnection();
                    conn.setRequestMethod("POST");
                    conn.setConnectTimeout(2000);
                    conn.getResponseCode();
                    conn.disconnect();
                } catch (Exception ignored) {}
            }
        }).start();
    }

    private boolean isCurrentlyLocked() {
        SharedPreferences prefs = getSharedPreferences("guardian_prefs", Context.MODE_PRIVATE);
        return System.currentTimeMillis() < prefs.getLong("lock_until", 0);
    }

    private void updateLockUi() {
        SharedPreferences prefs = getSharedPreferences("guardian_prefs", Context.MODE_PRIVATE);
        long lockUntil = prefs.getLong("lock_until", 0);
        long remMs = lockUntil - System.currentTimeMillis();

        if (remMs > 0) {
            wasLockedLastTick = true;
            lockOverlayLayout.setVisibility(View.VISIBLE);
            lockOverlayLayout.bringToFront();
            long totalSec = remMs / 1000;
            long mins = totalSec / 60;
            long secs = totalSec % 60;
            lockTimerView.setText(String.format("%02d:%02d", mins, secs));
            String r = prefs.getString("lock_reason", "GUARDIAN SHIELD LOCKED");
            lockReasonView.setText("🛡 " + r.toUpperCase());
        } else {
            if (wasLockedLastTick || lockOverlayLayout.getVisibility() == View.VISIBLE) {
                wasLockedLastTick = false;
                prefs.edit()
                    .putLong("lock_until", 0)
                    .putLong("last_unlock_time", System.currentTimeMillis())
                    .apply();
                try { stopLockTask(); } catch (Exception ignored) {}
                lockOverlayLayout.setVisibility(View.GONE);
                updatePermissionsStatus();
            }
        }
    }

    private void startTickLoop() {
        timerHandler.postDelayed(new Runnable() {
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
                lockBreathView.setText(phases[phase]);
                updateLockUi();
                timerHandler.postDelayed(this, 1000);
            }
        }, 1000);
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

    private Button makePanicButton(String label, String bgHex, final int minutes) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(14);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setAllCaps(false);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(bgHex));
        gd.setCornerRadius(dp(12));
        b.setBackground(gd);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(48), 1f);
        lp.setMargins(dp(4), 0, dp(4), 0);
        b.setLayoutParams(lp);
        b.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                triggerPanicLock(minutes, "Manual " + minutes + "-Min Panic Button");
            }
        });
        return b;
    }

    private Button makeActionButton(String label, String bgHex, String textHex) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(Color.parseColor(textHex));
        b.setTextSize(14);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setAllCaps(false);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(bgHex));
        gd.setCornerRadius(dp(12));
        b.setBackground(gd);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(52));
        b.setLayoutParams(lp);
        return b;
    }

    private int dp(int v) {
        float density = getResources().getDisplayMetrics().density;
        return Math.round(v * density);
    }
}
