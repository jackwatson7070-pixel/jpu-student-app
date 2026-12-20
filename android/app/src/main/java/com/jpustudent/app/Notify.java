package com.jpustudent.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.Executors;

/**
 * Background automatic kaam (phone par, halka):
 * JobScheduler har ~6 ghante me ek baar server se poochhta hai ki koi naya
 * exam-form notice / pending kaam aaya kya. Aaya ho to notification.
 * Koi hamesha chalne wali service nahi — battery/RAM par bojh nahi.
 * Asli JPU website check server par hota hai (12:10/6:10 AM/PM IST),
 * app band ho tab bhi.
 */
public class Notify {
    private static final int JOB_ID = 4210;
    private static final String CHANNEL = "jpu_reminders";

    public static void schedule(Context ctx) {
        try {
            JobScheduler js = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js == null) return;
            JobInfo job = new JobInfo.Builder(JOB_ID,
                    new ComponentName(ctx, CheckJobService.class))
                    .setPeriodic(6 * 60 * 60 * 1000L, 60 * 60 * 1000L)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true)
                    .build();
            js.schedule(job);
        } catch (Exception ignored) {}
    }

    static void checkAndNotify(Context ctx) {
        Api api = new Api(ctx);
        if (api.accessKey().isEmpty()) return;
        SharedPreferences p = api.prefs();
        try {
            JSONObject watch = api.get("/api/watch");
            JSONArray notices = watch.optJSONArray("notices");
            StringBuilder sig = new StringBuilder();
            int fresh = 0;
            String freshTitle = "";
            if (notices != null) {
                for (int i = 0; i < notices.length(); i++) {
                    JSONObject n = notices.getJSONObject(i);
                    if (n.optBoolean("matched")) {
                        sig.append(n.optString("url")).append(';');
                        if (n.optBoolean("isNew")) { fresh++; freshTitle = n.optString("title"); }
                    }
                }
            }
            String flowStatus = "";
            try { flowStatus = api.get("/api/form-flow").optString("status", ""); } catch (Exception ignored) {}
            sig.append('|').append(flowStatus);
            String old = p.getString("notifySig", "");
            if (!sig.toString().equals(old)) {
                p.edit().putString("notifySig", sig.toString()).apply();
                if (!old.isEmpty()) { // pehli baar purana kaam notification nahi banega
                    if (fresh > 0) {
                        show(ctx, "Exam form ka link khul gaya hai",
                                "Aapke kaam ka naya JPU notice aaya hai. App kholkar calendar dekhen.");
                    } else if ("payment_due".equals(flowStatus)) {
                        show(ctx, "Paisa dalna hai",
                                "Aapki details save ho gayi hain. Kripya paisa dal dein, phir payment aur form submit hoga.");
                    } else if ("document_added".equals(flowStatus)) {
                        show(ctx, "Document add ho gaya hai",
                                "Aapka document semester folder me add ho gaya hai. Print chahiye to app me din chunen.");
                    }
                }
            }
        } catch (Exception ignored) {
            // server so raha ho / net na ho — agle check me phir try hoga
        }
    }

    private static void show(Context ctx, String title, String body) {
        try {
            NotificationManager nm = (NotificationManager)
                    ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(CHANNEL,
                        "JPU Student reminder", NotificationManager.IMPORTANCE_DEFAULT);
                nm.createNotificationChannel(ch);
            }
            Intent open = new Intent(ctx, MainActivity.class);
            open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT
                    | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
            PendingIntent pi = PendingIntent.getActivity(ctx, 0, open, flags);
            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(ctx, CHANNEL)
                    : new Notification.Builder(ctx);
            b.setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle(title)
                    .setContentText(body)
                    .setStyle(new Notification.BigTextStyle().bigText(body))
                    .setContentIntent(pi)
                    .setAutoCancel(true);
            nm.notify(1001, b.build());
        } catch (Exception ignored) {}
    }

    public static class CheckJobService extends JobService {
        @Override public boolean onStartJob(JobParameters params) {
            Executors.newSingleThreadExecutor().execute(() -> {
                checkAndNotify(getApplicationContext());
                jobFinished(params, false);
            });
            return true;
        }
        @Override public boolean onStopJob(JobParameters params) { return true; }
    }

    public static class BootReceiver extends BroadcastReceiver {
        @Override public void onReceive(Context ctx, Intent intent) {
            schedule(ctx);
        }
    }
}
