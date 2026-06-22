package com.autodialer;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.telephony.TelephonyManager;
import android.util.Log;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import java.util.ArrayList;
import java.util.List;

public class DialerService extends Service {

    static final String ACTION_STATUS   = "com.autodialer.STATUS";
    static final String EXTRA_STATUS    = "status";
    static final String EXTRA_RESPONSE  = "response";
    static final String EXTRA_COUNT     = "count";
    static final String EXTRA_CODES     = "codes";
    static final String EXTRA_INTERVAL  = "interval";
    static final String EXTRA_SUB_ID    = "sub_id";
    static final String EXTRA_FAILED    = "failed";

    private static final String TAG        = "DialerService";
    private static final String CHANNEL_ID = "dialer_channel";
    private static final int    NOTIF_ID   = 1;
    private static final int    MIN_INTERVAL_MS = 5_000;

    private HandlerThread workerThread;
    private Handler workerHandler;
    private List<String> codes = new ArrayList<>();
    private int intervalMs = 30_000;
    private int subscriptionId = -1;
    private int currentIndex = 0;
    private int dialCount = 0;
    private volatile boolean running = false;

    private final Runnable dialRunnable = this::dialNext;

    @Override
    public void onCreate() {
        super.onCreate();
        workerThread = new HandlerThread("DialerWorker");
        workerThread.start();
        workerHandler = new Handler(workerThread.getLooper());
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        ArrayList<String> extraCodes = intent.getStringArrayListExtra(EXTRA_CODES);
        if (extraCodes != null) codes = new ArrayList<>(extraCodes);
        int secs = intent.getIntExtra(EXTRA_INTERVAL, 30);
        intervalMs = Math.max(secs * 1000, MIN_INTERVAL_MS);
        subscriptionId = intent.getIntExtra(EXTRA_SUB_ID, -1);

        currentIndex = 0;
        dialCount = 0;
        running = true;

        Notification notif = buildNotification("Auto-dialing " + codes.size() + " USSD code(s)…");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIF_ID, notif);
        }

        broadcastStatus("Running");
        workerHandler.post(dialRunnable);
        return START_NOT_STICKY;
    }

    private void dialNext() {
        if (!running || codes.isEmpty()) return;

        String code = codes.get(currentIndex % codes.size());
        currentIndex++;
        dialCount++;

        Log.d(TAG, "Dialing USSD: " + code + " [#" + dialCount + "]");
        updateNotification("Dialing: " + code + "  [" + dialCount + "]");
        broadcastStatus("Dialing: " + code);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            dialViaApi(code);
        } else {
            dialViaIntent(code);
            scheduleNext();
        }
    }

    private void dialViaApi(String code) {
        try {
            TelephonyManager tm = (TelephonyManager) getSystemService(TELEPHONY_SERVICE);
            if (tm == null) {
                broadcastResponse("TelephonyManager unavailable");
                scheduleNext();
                return;
            }
            if (subscriptionId >= 0) {
                tm = tm.createForSubscriptionId(subscriptionId);
            }
            tm.sendUssdRequest(code, new TelephonyManager.UssdResponseCallback() {
                @Override
                public void onReceiveUssdResponse(TelephonyManager tm, String request, CharSequence response) {
                    String resp = response != null ? response.toString().trim() : "(empty)";
                    Log.d(TAG, "USSD response: " + resp);
                    broadcastResponse(resp);
                    scheduleNext();
                }

                @Override
                public void onReceiveUssdResponseFailed(TelephonyManager tm, String request, int failureCode) {
                    Log.d(TAG, "USSD API failed (code " + failureCode + ")");
                    broadcastFailure("USSD failed (code " + failureCode + ")");
                    scheduleNext();
                }
            }, workerHandler);
        } catch (SecurityException e) {
            Log.e(TAG, "Permission denied", e);
            broadcastResponse("Permission denied — grant CALL_PHONE");
            scheduleNext();
        } catch (Exception e) {
            Log.e(TAG, "Error dialing USSD", e);
            broadcastResponse("Error: " + e.getMessage());
            scheduleNext();
        }
    }

    private void dialViaIntent(String code) {
        try {
            Intent callIntent = new Intent(Intent.ACTION_CALL);
            callIntent.setData(Uri.parse("tel:" + Uri.encode(code)));
            callIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(callIntent);
            broadcastResponse("Dialed via phone app");
        } catch (SecurityException e) {
            broadcastResponse("Permission denied — grant CALL_PHONE");
        } catch (Exception e) {
            broadcastResponse("Error: " + e.getMessage());
        }
    }

    private void scheduleNext() {
        if (running) {
            workerHandler.postDelayed(dialRunnable, intervalMs);
        }
    }

    @Override
    public void onDestroy() {
        running = false;
        workerHandler.removeCallbacks(dialRunnable);
        workerThread.quitSafely();
        broadcastStatus("Stopped");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } else {
            stopForeground(true);
        }
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) { return null; }

    private void broadcastStatus(String status) {
        Intent i = new Intent(ACTION_STATUS);
        i.putExtra(EXTRA_STATUS, status);
        i.putExtra(EXTRA_COUNT, dialCount);
        sendBroadcast(i);
    }

    private void broadcastResponse(String response) {
        Intent i = new Intent(ACTION_STATUS);
        i.putExtra(EXTRA_RESPONSE, response);
        i.putExtra(EXTRA_COUNT, dialCount);
        sendBroadcast(i);
    }

    private void broadcastFailure(String response) {
        Intent i = new Intent(ACTION_STATUS);
        i.putExtra(EXTRA_RESPONSE, response);
        i.putExtra(EXTRA_FAILED, true);
        i.putExtra(EXTRA_COUNT, dialCount);
        sendBroadcast(i);
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "Auto USSD Dialer", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Foreground service for USSD auto-dialing");
            getSystemService(NotificationManager.class).createNotificationChannel(ch);
        }
    }

    private Notification buildNotification(String text) {
        PendingIntent pi = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Auto USSD Dialer")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_menu_call)
                .setContentIntent(pi)
                .setOngoing(true)
                .setSilent(true)
                .build();
    }

    private void updateNotification(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(NOTIF_ID, buildNotification(text));
    }
}
