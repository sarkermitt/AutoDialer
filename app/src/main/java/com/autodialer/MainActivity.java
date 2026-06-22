package com.autodialer;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;
import android.text.TextUtils;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import com.google.android.material.tabs.TabLayout;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public class MainActivity extends AppCompatActivity {

    private static final int POLL_INTERVAL_MS = 5_000;

    private static final String BASE_URL = "https://familyb2b.com";
    private static final String API_SECRET = "3c9061ef79ee7f97202e5d6571b98f77";

    private Spinner spinnerSim, spinnerTask;
    private TextView tvStatus, tvLastResponse, tvApiResult;
    private TextView tvLogTitle, tvLogEmpty, tvSmsTitle, tvSmsEmpty;
    private Button btnFetchDial, btnSmsPost;
    private View statusDot;
    private LinearLayout llLogList, llSmsList;
    private View tabDialLog, tabNagadSms;
    private final List<Integer> simSubIds = new ArrayList<>();
    private final List<Integer> taskIds = new ArrayList<>();

    private final Handler pollHandler = new Handler(Looper.getMainLooper());
    private final Handler smsHandler = new Handler(Looper.getMainLooper());
    private boolean polling = false;
    private boolean smsPostingActive = false;
    private boolean dialInProgress = false;
    private String pendingUssd = null;
    private int pendingRechargeId = -1;

    private DialLogDbHelper dbHelper;
    private long lastPostedSmsTimestamp = 0;

    private final ActivityResultLauncher<String[]> permissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), result -> {
                Boolean callGranted = result.get(Manifest.permission.CALL_PHONE);
                if (Boolean.TRUE.equals(callGranted) && pendingUssd != null) {
                    dialUssdAndContinue(pendingUssd, pendingRechargeId);
                } else if (!Boolean.TRUE.equals(callGranted)) {
                    Toast.makeText(this, getString(R.string.perm_call_phone), Toast.LENGTH_LONG).show();
                    dialInProgress = false;
                    scheduleNextPoll();
                }
            });

    private final ActivityResultLauncher<String> smsPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) {
                    loadNagadSms();
                } else {
                    if (!ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.READ_SMS)) {
                        showSmsSettingsDialog();
                    } else {
                        Toast.makeText(this, "SMS permission is required to read NAGAD messages", Toast.LENGTH_LONG).show();
                    }
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        dbHelper = new DialLogDbHelper(this);

        Toolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);

        tvStatus       = findViewById(R.id.tvStatus);
        tvLastResponse = findViewById(R.id.tvLastResponse);
        statusDot      = findViewById(R.id.statusDot);
        spinnerSim     = findViewById(R.id.spinnerSim);
        spinnerTask    = findViewById(R.id.spinnerTask);
        tvApiResult    = findViewById(R.id.tvApiResult);
        btnFetchDial   = findViewById(R.id.btnFetchDial);
        btnSmsPost     = findViewById(R.id.btnSmsPost);
        tvLogTitle     = findViewById(R.id.tvLogTitle);
        tvLogEmpty     = findViewById(R.id.tvLogEmpty);
        llLogList      = findViewById(R.id.llLogList);
        tvSmsTitle     = findViewById(R.id.tvSmsTitle);
        tvSmsEmpty     = findViewById(R.id.tvSmsEmpty);
        llSmsList      = findViewById(R.id.llSmsList);
        tabDialLog     = findViewById(R.id.tabDialLog);
        tabNagadSms    = findViewById(R.id.tabNagadSms);

        TabLayout tabLayout = findViewById(R.id.tabLayout);
        tabLayout.addTab(tabLayout.newTab().setText("Dial Log"));
        tabLayout.addTab(tabLayout.newTab().setText("NAGAD SMS"));
        tabLayout.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                if (tab.getPosition() == 0) {
                    tabDialLog.setVisibility(View.VISIBLE);
                    tabNagadSms.setVisibility(View.GONE);
                } else {
                    tabDialLog.setVisibility(View.GONE);
                    tabNagadSms.setVisibility(View.VISIBLE);
                }
            }
            @Override public void onTabUnselected(TabLayout.Tab tab) {}
            @Override public void onTabReselected(TabLayout.Tab tab) {}
        });

        loadSimCards();
        loadTasks();
        loadDialLogs();

        btnFetchDial.setOnClickListener(v -> togglePolling());
        btnSmsPost.setOnClickListener(v -> toggleSmsPosting());

        if (hasPermission(Manifest.permission.READ_SMS)) {
            loadNagadSms();
        } else {
            requestSmsPermission();
        }
    }

    private void loadTasks() {
        taskIds.clear();
        List<String> taskNames = new ArrayList<>();
        taskNames.add("Loading tasks…");
        taskIds.add(-1);

        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, taskNames);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerTask.setAdapter(adapter);

        new Thread(() -> {
            try {
                URL url = new URL(BASE_URL + "/api/tasks");
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(10_000);
                conn.setReadTimeout(10_000);
                conn.setRequestProperty("API-SECRET", API_SECRET);

                int code = conn.getResponseCode();
                if (code != 200) {
                    runOnUiThread(() -> Toast.makeText(this, "Failed to load tasks (HTTP " + code + ")", Toast.LENGTH_SHORT).show());
                    return;
                }

                BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) sb.append(line);
                reader.close();
                conn.disconnect();

                JSONObject json = new JSONObject(sb.toString());
                JSONArray data = json.getJSONArray("data");

                List<String> names = new ArrayList<>();
                List<Integer> ids = new ArrayList<>();
                for (int i = 0; i < data.length(); i++) {
                    JSONObject task = data.getJSONObject(i);
                    ids.add(task.getInt("id"));
                    String title = task.getString("title");
                    JSONArray ops = task.getJSONArray("operators");
                    StringBuilder opNames = new StringBuilder();
                    for (int j = 0; j < ops.length(); j++) {
                        if (j > 0) opNames.append(", ");
                        opNames.append(ops.getJSONObject(j).getString("name"));
                    }
                    names.add(title + " (" + opNames + ")");
                }

                runOnUiThread(() -> {
                    taskIds.clear();
                    taskIds.addAll(ids);
                    ArrayAdapter<String> taskAdapter = new ArrayAdapter<>(
                            this, android.R.layout.simple_spinner_item, names);
                    taskAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
                    spinnerTask.setAdapter(taskAdapter);
                });

            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "Error loading tasks: " + e.getMessage(), Toast.LENGTH_SHORT).show());
            }
        }).start();
    }

    private int getSelectedTaskId() {
        int pos = spinnerTask.getSelectedItemPosition();
        if (pos >= 0 && pos < taskIds.size()) {
            return taskIds.get(pos);
        }
        return -1;
    }

    private void toggleSmsPosting() {
        if (smsPostingActive) {
            stopSmsPosting();
        } else {
            startSmsPosting();
        }
    }

    private void startSmsPosting() {
        if (!hasPermission(Manifest.permission.READ_SMS)) {
            requestSmsPermission();
            return;
        }
        smsPostingActive = true;
        btnSmsPost.setText("Stop SMS Post");
        smsHandler.post(smsPostRunnable);
    }

    private void stopSmsPosting() {
        smsPostingActive = false;
        smsHandler.removeCallbacks(smsPostRunnable);
        btnSmsPost.setText("Start SMS Post");
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadSimCards();
        loadDialLogs();
        if (hasPermission(Manifest.permission.READ_SMS)) {
            loadNagadSms();
        }
    }

    @Override
    protected void onDestroy() {
        stopPolling();
        stopSmsPosting();
        dbHelper.close();
        super.onDestroy();
    }

    private void togglePolling() {
        if (polling) {
            stopPolling();
        } else {
            startPolling();
        }
    }

    private void startPolling() {
        int taskId = getSelectedTaskId();
        if (taskId < 0) {
            Toast.makeText(this, "Please select a task first", Toast.LENGTH_SHORT).show();
            return;
        }

        List<String> needed = new ArrayList<>();
        if (!hasPermission(Manifest.permission.CALL_PHONE))
            needed.add(Manifest.permission.CALL_PHONE);
        if (!hasPermission(Manifest.permission.READ_PHONE_STATE))
            needed.add(Manifest.permission.READ_PHONE_STATE);
        if (!needed.isEmpty()) {
            permissionLauncher.launch(needed.toArray(new String[0]));
            return;
        }

        polling = true;
        dialInProgress = false;
        btnFetchDial.setText("Stop Auto Dial");
        tvApiResult.setVisibility(View.VISIBLE);
        tvApiResult.setText("Polling task recharges…");
        pollHandler.post(pollRunnable);
    }

    private void stopPolling() {
        polling = false;
        pollHandler.removeCallbacks(pollRunnable);
        btnFetchDial.setText("Start Auto Dial");
        tvApiResult.setText("Stopped");
    }

    private final Runnable pollRunnable = new Runnable() {
        @Override
        public void run() {
            if (!polling) return;
            if (dialInProgress) {
                pollHandler.postDelayed(this, POLL_INTERVAL_MS);
                return;
            }
            fetchPendingRecharges();
        }
    };

    private final Runnable smsPostRunnable = new Runnable() {
        @Override
        public void run() {
            if (!smsPostingActive) return;
            postLatestSms();
            smsHandler.postDelayed(this, POLL_INTERVAL_MS);
        }
    };

    private void fetchPendingRecharges() {
        int taskId = getSelectedTaskId();
        if (taskId < 0) {
            runOnUiThread(() -> tvApiResult.setText("No task selected"));
            scheduleNextPoll();
            return;
        }

        new Thread(() -> {
            try {
                URL url = new URL(BASE_URL + "/api/task/" + taskId + "/pending-recharges");
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(10_000);
                conn.setReadTimeout(10_000);
                conn.setRequestProperty("API-SECRET", API_SECRET);

                int code = conn.getResponseCode();
                if (code != 200) {
                    runOnUiThread(() -> tvApiResult.setText("HTTP " + code + " — retrying…"));
                    scheduleNextPoll();
                    return;
                }

                BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) sb.append(line);
                reader.close();
                conn.disconnect();

                JSONObject json = new JSONObject(sb.toString());
                JSONArray data = json.getJSONArray("data");
                if (data.length() == 0) {
                    runOnUiThread(() -> tvApiResult.setText("No pending recharges — waiting…"));
                    scheduleNextPoll();
                    return;
                }

                Set<Integer> dialedIds = dbHelper.getDialedIds();

                JSONObject target = null;
                for (int i = 0; i < data.length(); i++) {
                    JSONObject item = data.getJSONObject(i);
                    int id = item.getInt("id");
                    if (!dialedIds.contains(id)) {
                        target = item;
                        break;
                    }
                }

                if (target == null) {
                    runOnUiThread(() -> tvApiResult.setText("All recharges already dialed — waiting…"));
                    scheduleNextPoll();
                    return;
                }

                int rechargeId = target.getInt("id");
                String ussd = target.getString("ussd");
                String user = target.optString("user", "");
                String phone = target.optString("phone_number", "");
                String amount = target.optString("amount", "");

                dbHelper.insertLog(rechargeId, user, phone, amount, ussd);

                runOnUiThread(() -> {
                    tvApiResult.setText("Dialing: " + user + " | " + phone + " | ৳" + amount);
                    loadDialLogs();
                    dialInProgress = true;
                    dialUssdAndContinue(ussd, rechargeId);
                });

            } catch (Exception e) {
                runOnUiThread(() -> tvApiResult.setText("Error: " + e.getMessage() + " — retrying…"));
                scheduleNextPoll();
            }
        }).start();
    }

    private void markDialedOnServer(int rechargeId) {
        new Thread(() -> {
            try {
                URL url = new URL(BASE_URL + "/api/recharge/" + rechargeId + "/dialed");
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(10_000);
                conn.setReadTimeout(10_000);
                conn.setRequestProperty("API-SECRET", API_SECRET);
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setDoOutput(true);
                try (OutputStream os = conn.getOutputStream()) {
                    os.write("{}".getBytes(StandardCharsets.UTF_8));
                }
                conn.getResponseCode();
                conn.disconnect();
            } catch (Exception ignored) {}
        }).start();
    }

    private void dialUssdAndContinue(String ussdCode, int rechargeId) {
        if (TextUtils.isEmpty(ussdCode)) {
            dialInProgress = false;
            scheduleNextPoll();
            return;
        }

        if (!hasPermission(Manifest.permission.CALL_PHONE)) {
            pendingUssd = ussdCode;
            pendingRechargeId = rechargeId;
            permissionLauncher.launch(new String[]{Manifest.permission.CALL_PHONE});
            return;
        }

        setStatus("Dialing…");

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                TelephonyManager tm = (TelephonyManager) getSystemService(TELEPHONY_SERVICE);
                if (tm != null) {
                    int subId = getSelectedSubId();
                    if (subId >= 0) {
                        tm = tm.createForSubscriptionId(subId);
                    }
                    tm.sendUssdRequest(ussdCode, new TelephonyManager.UssdResponseCallback() {
                        @Override
                        public void onReceiveUssdResponse(TelephonyManager telephonyManager,
                                                          String request, CharSequence response) {
                            String resp = response != null ? response.toString().trim() : "(empty)";
                            dbHelper.updateResponse(rechargeId, resp, "success");
                            markDialedOnServer(rechargeId);
                            runOnUiThread(() -> {
                                tvLastResponse.setText("Last response: " + resp);
                                setStatus("Idle");
                                loadDialLogs();
                                dialInProgress = false;
                                scheduleNextPoll();
                            });
                        }

                        @Override
                        public void onReceiveUssdResponseFailed(TelephonyManager telephonyManager,
                                                                String request, int failureCode) {
                            String resp = "Failed (code " + failureCode + ")";
                            dbHelper.updateResponse(rechargeId, resp, "failed");
                            markDialedOnServer(rechargeId);
                            runOnUiThread(() -> {
                                tvLastResponse.setText("Last response: " + resp);
                                setStatus("Idle");
                                loadDialLogs();
                                dialInProgress = false;
                                scheduleNextPoll();
                            });
                        }
                    }, null);
                }
            } catch (SecurityException e) {
                dbHelper.updateResponse(rechargeId, "Permission denied", "failed");
                markDialedOnServer(rechargeId);
                Toast.makeText(this, "Permission denied", Toast.LENGTH_SHORT).show();
                setStatus("Idle");
                loadDialLogs();
                dialInProgress = false;
                scheduleNextPoll();
            }
        } else {
            try {
                android.content.Intent intent = new android.content.Intent(android.content.Intent.ACTION_CALL);
                intent.setData(Uri.parse("tel:" + Uri.encode(ussdCode)));
                startActivity(intent);
                dbHelper.updateResponse(rechargeId, "Dialed via phone app", "success");
                markDialedOnServer(rechargeId);
            } catch (SecurityException e) {
                dbHelper.updateResponse(rechargeId, "Permission denied", "failed");
                markDialedOnServer(rechargeId);
                Toast.makeText(this, "Permission denied", Toast.LENGTH_SHORT).show();
            }
            setStatus("Idle");
            loadDialLogs();
            dialInProgress = false;
            scheduleNextPoll();
        }
    }

    private void scheduleNextPoll() {
        if (polling) {
            pollHandler.postDelayed(pollRunnable, POLL_INTERVAL_MS);
        }
    }

    private void loadDialLogs() {
        llLogList.removeAllViews();
        List<DialLogDbHelper.DialLogEntry> logs = dbHelper.getRecentLogs(50);
        tvLogTitle.setText("DIAL LOG (" + logs.size() + ")");
        tvLogEmpty.setVisibility(logs.isEmpty() ? View.VISIBLE : View.GONE);

        for (DialLogDbHelper.DialLogEntry entry : logs) {
            View item = getLayoutInflater().inflate(R.layout.item_dial_log, llLogList, false);

            ((TextView) item.findViewById(R.id.tvLogUser)).setText(entry.user);
            ((TextView) item.findViewById(R.id.tvLogPhone)).setText(entry.phone);
            ((TextView) item.findViewById(R.id.tvLogAmount)).setText("৳" + entry.amount);
            ((TextView) item.findViewById(R.id.tvLogTime)).setText(entry.dialedAt);

            String responseText = entry.response != null ? entry.response : "Dialing…";
            ((TextView) item.findViewById(R.id.tvLogResponse)).setText(responseText);

            View dot = item.findViewById(R.id.tvLogStatus);
            if (dot.getBackground() instanceof GradientDrawable) {
                int color;
                if ("success".equals(entry.status)) {
                    color = ContextCompat.getColor(this, R.color.status_running);
                } else if ("failed".equals(entry.status)) {
                    color = ContextCompat.getColor(this, R.color.delete_red);
                } else {
                    color = ContextCompat.getColor(this, R.color.status_idle);
                }
                ((GradientDrawable) dot.getBackground()).setColor(color);
            }

            llLogList.addView(item);
        }
    }

    private void loadNagadSms() {
        llSmsList.removeAllViews();
        int count = 0;
        java.text.SimpleDateFormat sdf =
                new java.text.SimpleDateFormat("dd MMM yyyy, hh:mm a", java.util.Locale.getDefault());
        try {
            Cursor cursor = getContentResolver().query(
                    Uri.parse("content://sms/inbox"),
                    new String[]{"body", "date"},
                    "address LIKE ? AND body LIKE ?",
                    new String[]{"%NAGAD%", "%Mobile Recharge Request Received%"},
                    "date DESC");
            if (cursor != null) {
                while (cursor.moveToNext()) {
                    String body = cursor.getString(cursor.getColumnIndexOrThrow("body"));
                    long date = cursor.getLong(cursor.getColumnIndexOrThrow("date"));

                    View item = getLayoutInflater().inflate(R.layout.item_sms, llSmsList, false);
                    ((TextView) item.findViewById(R.id.tvSmsTime)).setText(sdf.format(new java.util.Date(date)));
                    ((TextView) item.findViewById(R.id.tvSmsBody)).setText(body);
                    llSmsList.addView(item);
                    count++;
                }
                cursor.close();
            }
        } catch (Exception ignored) {}
        tvSmsTitle.setText("NAGAD Mobile Recharge (" + count + ")");
        tvSmsEmpty.setVisibility(count == 0 ? View.VISIBLE : View.GONE);
    }

    private void postLatestSms() {
        if (!hasPermission(Manifest.permission.READ_SMS)) return;

        String smsBody = null;
        long smsDate = 0;
        try {
            Cursor cursor = getContentResolver().query(
                    Uri.parse("content://sms/inbox"),
                    new String[]{"body", "date"},
                    "address LIKE ? AND body LIKE ?",
                    new String[]{"%NAGAD%", "%Mobile Recharge Request Received%"},
                    "date DESC");
            if (cursor != null) {
                if (cursor.moveToFirst()) {
                    smsBody = cursor.getString(cursor.getColumnIndexOrThrow("body"));
                    smsDate = cursor.getLong(cursor.getColumnIndexOrThrow("date"));
                }
                cursor.close();
            }
        } catch (Exception ignored) {}

        if (smsBody == null || smsDate <= lastPostedSmsTimestamp) return;
        lastPostedSmsTimestamp = smsDate;

        String postUrl = BASE_URL + "/api/process-recharge";

        String body = smsBody;
        runOnUiThread(() -> tvLastResponse.setText("SMS POST: sending…"));
        new Thread(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("message", body);

                URL url = new URL(postUrl);
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(10_000);
                conn.setReadTimeout(10_000);
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setRequestProperty("API-SECRET", API_SECRET);
                conn.setDoOutput(true);

                try (OutputStream os = conn.getOutputStream()) {
                    os.write(payload.toString().getBytes(StandardCharsets.UTF_8));
                }

                int code = conn.getResponseCode();
                BufferedReader reader = new BufferedReader(new InputStreamReader(
                        code >= 200 && code < 400 ? conn.getInputStream() : conn.getErrorStream()));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) sb.append(line);
                reader.close();
                conn.disconnect();

                JSONObject respJson = new JSONObject(sb.toString());
                String msg = respJson.optString("message", "No message");
                runOnUiThread(() -> {
                    tvLastResponse.setText(msg);
                    loadNagadSms();
                });
            } catch (Exception e) {
                runOnUiThread(() -> tvLastResponse.setText("SMS POST failed: " + e.getMessage()));
            }
        }).start();
    }

    private void setStatus(String status) {
        tvStatus.setText(status);
        boolean active = status.contains("Dialing");
        int colorRes = active ? R.color.status_running : R.color.status_idle;
        int color = ContextCompat.getColor(this, colorRes);
        if (statusDot.getBackground() instanceof GradientDrawable) {
            ((GradientDrawable) statusDot.getBackground()).setColor(color);
        }
    }

    private void loadSimCards() {
        List<String> simNames = new ArrayList<>();
        simSubIds.clear();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1
                && hasPermission(Manifest.permission.READ_PHONE_STATE)) {
            SubscriptionManager sm = SubscriptionManager.from(this);
            try {
                List<SubscriptionInfo> subs = sm.getActiveSubscriptionInfoList();
                if (subs != null) {
                    for (int i = 0; i < subs.size(); i++) {
                        SubscriptionInfo info = subs.get(i);
                        String name = info.getDisplayName() != null
                                ? info.getDisplayName().toString() : "SIM";
                        String carrier = info.getCarrierName() != null
                                ? info.getCarrierName().toString() : "";
                        String label = "SIM " + (info.getSimSlotIndex() + 1);
                        if (!name.isEmpty()) label += " - " + name;
                        if (!carrier.isEmpty() && !carrier.equals(name)) label += " (" + carrier + ")";
                        simNames.add(label);
                        simSubIds.add(info.getSubscriptionId());
                    }
                }
            } catch (SecurityException ignored) {}
        }

        if (simNames.isEmpty()) {
            simNames.add("Default SIM");
            simSubIds.add(-1);
        }

        ArrayAdapter<String> simAdapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, simNames);
        simAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerSim.setAdapter(simAdapter);
    }

    private int getSelectedSubId() {
        int pos = spinnerSim.getSelectedItemPosition();
        if (pos >= 0 && pos < simSubIds.size()) {
            return simSubIds.get(pos);
        }
        return -1;
    }

    private void requestSmsPermission() {
        if (ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.READ_SMS)) {
            new AlertDialog.Builder(this)
                    .setTitle("SMS Permission Required")
                    .setMessage("This app needs SMS access to read NAGAD recharge messages. Please grant the permission.")
                    .setPositiveButton("Grant", (d, w) -> smsPermissionLauncher.launch(Manifest.permission.READ_SMS))
                    .setNegativeButton("Cancel", null)
                    .show();
        } else if (hasPermission(Manifest.permission.READ_SMS)) {
            loadNagadSms();
        } else {
            smsPermissionLauncher.launch(Manifest.permission.READ_SMS);
        }
    }

    private void showSmsSettingsDialog() {
        new AlertDialog.Builder(this)
                .setTitle("SMS Permission Denied")
                .setMessage("SMS permission was denied. Please enable it manually from App Settings to read NAGAD messages.")
                .setPositiveButton("Open Settings", (d, w) -> {
                    Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                    intent.setData(Uri.fromParts("package", getPackageName(), null));
                    startActivity(intent);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private boolean hasPermission(String perm) {
        return ActivityCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED;
    }
}
