package com.example.childapp.activities;

import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Patterns;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import com.example.childapp.R;
import com.example.childapp.receivers.HeartbeatReceiver;
import com.example.childapp.services.FirebaseCommandService;
import com.example.childapp.utils.AppInfoHelper;
import com.example.childapp.utils.FirebaseHelper;
import com.example.childapp.utils.PrefsHelper;
import com.example.childapp.workers.ReportUploadWorker;
import com.example.childapp.workers.TimeLimitWorker;
import com.google.android.gms.auth.api.signin.GoogleSignIn;
import com.google.android.gms.auth.api.signin.GoogleSignInAccount;
import com.google.android.gms.auth.api.signin.GoogleSignInClient;
import com.google.android.gms.auth.api.signin.GoogleSignInOptions;
import com.google.android.gms.common.api.ApiException;
import com.google.android.gms.tasks.Task;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.google.firebase.auth.AuthCredential;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.GoogleAuthProvider;

import java.util.Map;

public class LinkDeviceActivity extends AppCompatActivity {

    public static final String ACTION_DEVICE_LINKED = "com.example.childapp.ACTION_DEVICE_LINKED";

    private TextInputLayout tilGmailInput;
    private TextInputEditText etChildGmail;
    private MaterialButton btnGoogleSignIn, btnManualGmailContinue;
    private ProgressBar progressLinking;

    private PrefsHelper prefsHelper;
    private FirebaseHelper firebaseHelper;
    private GoogleSignInClient googleSignInClient;

    private final ActivityResultLauncher<Intent> googleSignInLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                Task<GoogleSignInAccount> task = GoogleSignIn.getSignedInAccountFromIntent(result.getData());
                try {
                    GoogleSignInAccount account = task.getResult(ApiException.class);
                    if (account != null && !TextUtils.isEmpty(account.getEmail())) {
                        completeGmailLogin(account.getEmail(), account.getDisplayName(), account.getIdToken());
                    } else {
                        setLoading(false);
                        Toast.makeText(this, "Could not read Gmail account", Toast.LENGTH_SHORT).show();
                    }
                } catch (ApiException e) {
                    setLoading(false);
                    Toast.makeText(this, "Google Sign-In cancelled or needs SHA-1 (" + e.getStatusCode() + "). Enter Gmail below.", Toast.LENGTH_LONG).show();
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_link_device);

        prefsHelper = new PrefsHelper(this);
        firebaseHelper = new FirebaseHelper(this);

        if (prefsHelper.isDeviceLinked()) {
            openDashboardAndClearStack();
            return;
        }

        tilGmailInput = findViewById(R.id.tilGmailInput);
        etChildGmail = findViewById(R.id.etChildGmail);
        btnGoogleSignIn = findViewById(R.id.btnGoogleSignIn);
        btnManualGmailContinue = findViewById(R.id.btnManualGmailContinue);
        progressLinking = findViewById(R.id.progressLinking);

        GoogleSignInOptions.Builder gsoBuilder = new GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
                .requestEmail();
        try {
            int webClientResId = getResources().getIdentifier("default_web_client_id", "string", getPackageName());
            if (webClientResId != 0) {
                gsoBuilder.requestIdToken(getString(webClientResId));
            }
        } catch (Exception ignored) {}

        googleSignInClient = GoogleSignIn.getClient(this, gsoBuilder.build());

        btnGoogleSignIn.setOnClickListener(v -> {
            setLoading(true);
            try {
                googleSignInClient.signOut().addOnCompleteListener(t ->
                        googleSignInLauncher.launch(googleSignInClient.getSignInIntent()));
            } catch (Exception e) {
                googleSignInLauncher.launch(googleSignInClient.getSignInIntent());
            }
        });

        btnManualGmailContinue.setOnClickListener(v -> {
            tilGmailInput.setError(null);
            String email = etChildGmail.getText() != null ? etChildGmail.getText().toString().trim() : "";
            if (TextUtils.isEmpty(email) || !Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
                tilGmailInput.setError("Please enter a valid Gmail address");
                return;
            }
            setLoading(true);
            completeGmailLogin(email, null, null);
        });
    }

    private void completeGmailLogin(String email, String displayName, String idToken) {
        if (!TextUtils.isEmpty(idToken)) {
            AuthCredential credential = GoogleAuthProvider.getCredential(idToken, null);
            FirebaseAuth.getInstance().signInWithCredential(credential)
                    .addOnSuccessListener(r -> registerDeviceInFirebase(email, displayName))
                    .addOnFailureListener(e -> fallbackAnonAuthAndRegister(email, displayName));
        } else {
            fallbackAnonAuthAndRegister(email, displayName);
        }
    }

    private void fallbackAnonAuthAndRegister(String email, String displayName) {
        firebaseHelper.ensureSignedIn(authSuccess -> {
            if (isFinishing() || isDestroyed()) return;
            if (!authSuccess) {
                setLoading(false);
                Toast.makeText(this, R.string.error_auth_failed, Toast.LENGTH_LONG).show();
                return;
            }
            registerDeviceInFirebase(email, displayName);
        });
    }

    private void registerDeviceInFirebase(String email, String displayName) {
        firebaseHelper.linkWithGmailAccount(email, displayName, AppInfoHelper.getDeviceName(), new FirebaseHelper.LinkCallback() {
            @Override
            public void onSuccess(String deviceId) {
                prefsHelper.setDeviceId(deviceId);
                prefsHelper.setChildEmail(email);
                if (!TextUtils.isEmpty(displayName)) {
                    prefsHelper.setChildName(displayName);
                } else {
                    prefsHelper.setChildName(email.split("@")[0]);
                }
                prefsHelper.setOnboardingDone(true);
                prefsHelper.setSetupComplete(true);
                prefsHelper.setLastSyncTime(System.currentTimeMillis());

                new Thread(() -> {
                    Map<String, String> apps = AppInfoHelper.getInstalledApps(getApplicationContext());
                    firebaseHelper.uploadInstalledApps(deviceId, apps);
                }).start();

                Intent linkedIntent = new Intent(ACTION_DEVICE_LINKED);
                linkedIntent.setPackage(getPackageName());
                sendBroadcast(linkedIntent);

                FirebaseCommandService.startService(getApplicationContext());
                HeartbeatReceiver.scheduleNext(getApplicationContext());
                TimeLimitWorker.schedule(getApplicationContext());
                ReportUploadWorker.schedule(getApplicationContext());

                if (isFinishing() || isDestroyed()) return;
                setLoading(false);
                openDashboardAndClearStack();
            }

            @Override
            public void onFailure(String errorMessage) {
                if (isFinishing() || isDestroyed()) return;
                setLoading(false);
                Toast.makeText(LinkDeviceActivity.this, errorMessage, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void openDashboardAndClearStack() {
        Intent intent = new Intent(LinkDeviceActivity.this, DashboardActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(intent);
        finish();
    }

    private void setLoading(boolean loading) {
        progressLinking.setVisibility(loading ? View.VISIBLE : View.GONE);
        btnGoogleSignIn.setEnabled(!loading);
        btnManualGmailContinue.setEnabled(!loading);
        etChildGmail.setEnabled(!loading);
    }
}
