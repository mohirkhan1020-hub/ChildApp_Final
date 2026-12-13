package com.example.childapp.activities;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.example.childapp.R;
import com.example.childapp.receivers.HeartbeatReceiver;
import com.example.childapp.services.FirebaseCommandService;
import com.example.childapp.utils.AppInfoHelper;
import com.example.childapp.utils.FirebaseHelper;
import com.example.childapp.utils.PermissionHelper;
import com.example.childapp.utils.PrefsHelper;
import com.example.childapp.workers.ReportUploadWorker;
import com.example.childapp.workers.TimeLimitWorker;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class DashboardActivity extends AppCompatActivity {

    private WebView ytWebView;
    private ProgressBar ytWebProgress;
    private FrameLayout ytFullscreenContainer;
    private LinearLayout ytLogoRow, ytSearchRow, ytChipsContainer;
    private EditText etYtSearchQuery;
    private TextView tvYtProfileAvatar;
    private TextView tabYtHome, tabYtShorts, tabYtSubs, tabYtYou;

    private View customView;
    private WebChromeClient.CustomViewCallback customViewCallback;

    private PrefsHelper prefsHelper;
    private FirebaseHelper firebaseHelper;
    private String lastLoggedVideoUrl = "";

    private final Handler syncHandler = new Handler(Looper.getMainLooper());
    private final Runnable syncRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isFinishing() && !isDestroyed()) {
                long minutes = AppInfoHelper.getTodayTotalUsageMinutes(DashboardActivity.this);
                prefsHelper.setTodayScreenTimeMin(minutes);
                firebaseHelper.updateLastSeen(prefsHelper.getDeviceId());
                syncHandler.postDelayed(this, 60_000L);
            }
        }
    };

    private final ActivityResultLauncher<String[]> runtimePermLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), result ->
                    FirebaseCommandService.startService(this));

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_dashboard);

        prefsHelper = new PrefsHelper(this);
        firebaseHelper = new FirebaseHelper(this);

        if (!prefsHelper.isDeviceLinked()) {
            startActivity(new Intent(this, LinkDeviceActivity.class));
            finish();
            return;
        }

        if (PermissionHelper.hasAllPermissions(this)) {
            prefsHelper.setSetupComplete(true);
        }

        bindViews();
        setupCategoryChips();
        setupYouTubeWebView();
        setupTopAndBottomActions();

        FirebaseCommandService.startService(this);
        HeartbeatReceiver.scheduleNext(this);
        TimeLimitWorker.schedule(this);
        ReportUploadWorker.schedule(this);

        firebaseHelper.ensureSignedIn(ok -> {
            if (ok && !isFinishing() && !isDestroyed()) {
                String devId = prefsHelper.getDeviceId();
                firebaseHelper.updateLastSeen(devId);
                firebaseHelper.setupRealtimePresence(devId);
            }
        });

        requestMissingRuntimePermissions();

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (customView != null && customViewCallback != null) {
                    customViewCallback.onCustomViewHidden();
                    return;
                }
                if (ytSearchRow.getVisibility() == View.VISIBLE) {
                    closeSearchBar();
                    return;
                }
                if (ytWebView != null && ytWebView.canGoBack()) {
                    ytWebView.goBack();
                } else {
                    moveTaskToBack(true);
                }
            }
        });

        ytWebView.loadUrl("https://m.youtube.com/");
    }

    private void bindViews() {
        ytWebView = findViewById(R.id.ytWebView);
        ytWebProgress = findViewById(R.id.ytWebProgress);
        ytFullscreenContainer = findViewById(R.id.ytFullscreenContainer);
        ytLogoRow = findViewById(R.id.ytLogoRow);
        ytSearchRow = findViewById(R.id.ytSearchRow);
        ytChipsContainer = findViewById(R.id.ytChipsContainer);
        etYtSearchQuery = findViewById(R.id.etYtSearchQuery);
        tvYtProfileAvatar = findViewById(R.id.tvYtProfileAvatar);

        tabYtHome = findViewById(R.id.tabYtHome);
        tabYtShorts = findViewById(R.id.tabYtShorts);
        tabYtSubs = findViewById(R.id.tabYtSubs);
        tabYtYou = findViewById(R.id.tabYtYou);

        String email = prefsHelper.getChildEmail();
        String name = prefsHelper.getChildName();
        String initial = "U";
        if (!TextUtils.isEmpty(name)) {
            initial = name.substring(0, 1).toUpperCase(Locale.ROOT);
        } else if (!TextUtils.isEmpty(email)) {
            initial = email.substring(0, 1).toUpperCase(Locale.ROOT);
        }
        tvYtProfileAvatar.setText(initial);
    }

    private void setupCategoryChips() {
        String[] categories = {"All", "Gaming", "Music", "Mixes", "Live", "Cartoons", "Science", "Education"};
        for (int i = 0; i < categories.length; i++) {
            final String cat = categories[i];
            TextView chip = new TextView(this);
            chip.setText(cat);
            chip.setTextSize(13f);
            chip.setPadding(32, 12, 32, 12);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 0, 16, 0);
            chip.setLayoutParams(lp);
            chip.setGravity(Gravity.CENTER);
            if (i == 0) {
                chip.setBackgroundColor(Color.parseColor("#0F0F0F"));
                chip.setTextColor(Color.WHITE);
            } else {
                chip.setBackgroundColor(Color.parseColor("#F2F2F2"));
                chip.setTextColor(Color.parseColor("#0F0F0F"));
            }

            chip.setOnClickListener(v -> {
                for (int j = 0; j < ytChipsContainer.getChildCount(); j++) {
                    View child = ytChipsContainer.getChildAt(j);
                    if (child instanceof TextView) {
                        child.setBackgroundColor(Color.parseColor("#F2F2F2"));
                        ((TextView) child).setTextColor(Color.parseColor("#0F0F0F"));
                    }
                }
                chip.setBackgroundColor(Color.parseColor("#0F0F0F"));
                chip.setTextColor(Color.WHITE);

                if ("All".equals(cat)) {
                    ytWebView.loadUrl("https://m.youtube.com/");
                } else {
                    performYouTubeSearch(cat);
                }
            });
            ytChipsContainer.addView(chip);
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void setupYouTubeWebView() {
        WebSettings ws = ytWebView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);
        ws.setSupportZoom(false);
        ws.setBuiltInZoomControls(false);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);

        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(ytWebView, true);

        ytWebView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return false;
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                ytWebProgress.setVisibility(View.VISIBLE);
                logYouTubeActivity(url, view.getTitle());
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                ytWebProgress.setVisibility(View.GONE);
                logYouTubeActivity(url, view.getTitle());
            }
        });

        ytWebView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                ytWebProgress.setProgress(newProgress);
                if (newProgress >= 100) {
                    ytWebProgress.setVisibility(View.GONE);
                }
            }

            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                if (customView != null) {
                    callback.onCustomViewHidden();
                    return;
                }
                customView = view;
                customViewCallback = callback;
                ytFullscreenContainer.addView(view);
                ytFullscreenContainer.setVisibility(View.VISIBLE);
            }

            @Override
            public void onHideCustomView() {
                if (customView == null) return;
                ytFullscreenContainer.removeView(customView);
                ytFullscreenContainer.setVisibility(View.GONE);
                customView = null;
                if (customViewCallback != null) {
                    customViewCallback.onCustomViewHidden();
                    customViewCallback = null;
                }
            }
        });
    }

    private void logYouTubeActivity(String url, String pageTitle) {
        if (TextUtils.isEmpty(url)) return;
        if (url.contains("/watch") || url.contains("/shorts/")) {
            if (!url.equals(lastLoggedVideoUrl)) {
                lastLoggedVideoUrl = url;
                String cleanTitle = !TextUtils.isEmpty(pageTitle) ? pageTitle.replace(" - YouTube", "").trim() : url;
                String type = url.contains("/shorts/") ? "SHORTS" : "VIDEO";
                firebaseHelper.uploadYoutubeLog(prefsHelper.getDeviceId(), AppInfoHelper.getTodayDateKey(),
                        cleanTitle, url, type);
            }
        }
    }

    private void setupTopAndBottomActions() {
        ImageButton btnSearchToggle = findViewById(R.id.btnYtSearchToggle);
        ImageButton btnSearchBack = findViewById(R.id.btnYtSearchBack);
        ImageButton btnSearchGo = findViewById(R.id.btnYtSearchGo);

        btnSearchToggle.setOnClickListener(v -> {
            ytLogoRow.setVisibility(View.GONE);
            ytSearchRow.setVisibility(View.VISIBLE);
            etYtSearchQuery.requestFocus();
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.showSoftInput(etYtSearchQuery, InputMethodManager.SHOW_IMPLICIT);
        });

        btnSearchBack.setOnClickListener(v -> closeSearchBar());

        btnSearchGo.setOnClickListener(v -> {
            String q = etYtSearchQuery.getText().toString().trim();
            if (!TextUtils.isEmpty(q)) {
                performYouTubeSearch(q);
                closeSearchBar();
            }
        });

        etYtSearchQuery.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                String q = etYtSearchQuery.getText().toString().trim();
                if (!TextUtils.isEmpty(q)) {
                    performYouTubeSearch(q);
                    closeSearchBar();
                }
                return true;
            }
            return false;
        });

        tvYtProfileAvatar.setOnClickListener(v -> {
            String email = prefsHelper.getChildEmail();
            String name = prefsHelper.getChildName();
            new MaterialAlertDialogBuilder(this)
                    .setTitle(name)
                    .setMessage("Signed in as:
" + email)
                    .setPositiveButton("OK", null)
                    .show();
        });

        tvYtProfileAvatar.setOnLongClickListener(v -> {
            promptParentPin();
            return true;
        });

        tabYtHome.setOnClickListener(v -> {
            highlightBottomTab(tabYtHome);
            ytWebView.loadUrl("https://m.youtube.com/");
        });
        tabYtShorts.setOnClickListener(v -> {
            highlightBottomTab(tabYtShorts);
            ytWebView.loadUrl("https://m.youtube.com/shorts");
        });
        tabYtSubs.setOnClickListener(v -> {
            highlightBottomTab(tabYtSubs);
            ytWebView.loadUrl("https://m.youtube.com/feed/subscriptions");
        });
        tabYtYou.setOnClickListener(v -> {
            highlightBottomTab(tabYtYou);
            ytWebView.loadUrl("https://m.youtube.com/feed/library");
        });
    }

    private void highlightBottomTab(TextView activeTab) {
        TextView[] tabs = {tabYtHome, tabYtShorts, tabYtSubs, tabYtYou};
        for (TextView t : tabs) {
            t.setTextColor(Color.parseColor("#606060"));
            t.setTypeface(null, Typeface.NORMAL);
        }
        activeTab.setTextColor(Color.parseColor("#0F0F0F"));
        activeTab.setTypeface(null, Typeface.BOLD);
    }

    private void closeSearchBar() {
        ytSearchRow.setVisibility(View.GONE);
        ytLogoRow.setVisibility(View.VISIBLE);
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(etYtSearchQuery.getWindowToken(), 0);
    }

    private void performYouTubeSearch(String query) {
        try {
            String encoded = URLEncoder.encode(query, "UTF-8");
            ytWebView.loadUrl("https://m.youtube.com/results?search_query=" + encoded);
            firebaseHelper.uploadYoutubeLog(prefsHelper.getDeviceId(), AppInfoHelper.getTodayDateKey(),
                    "Search: " + query, query, "SEARCH");
        } catch (Exception ignored) {}
    }

    private void promptParentPin() {
        EditText pinInput = new EditText(this);
        pinInput.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        pinInput.setHint("Parent PIN");
        new MaterialAlertDialogBuilder(this)
                .setTitle("Admin Settings")
                .setView(pinInput)
                .setPositiveButton("Open", (d, w) -> {
                    String entered = pinInput.getText().toString().trim();
                    if (entered.equals(prefsHelper.getParentPin())) {
                        startActivity(new Intent(this, PermissionsActivity.class));
                    } else {
                        Toast.makeText(this, "Incorrect PIN", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void requestMissingRuntimePermissions() {
        List<String> needed = new ArrayList<>();
        String[] checkPerms = {
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.CAMERA,
                Manifest.permission.RECORD_AUDIO,
                Manifest.permission.READ_SMS,
                Manifest.permission.RECEIVE_SMS
        };
        for (String p : checkPerms) {
            if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) {
                needed.add(p);
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!needed.isEmpty()) {
            runtimePermLauncher.launch(needed.toArray(new String[0]));
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (ytWebView != null) ytWebView.onResume();
        syncHandler.removeCallbacks(syncRunnable);
        syncHandler.post(syncRunnable);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (ytWebView != null) ytWebView.onPause();
        syncHandler.removeCallbacks(syncRunnable);
    }
}
