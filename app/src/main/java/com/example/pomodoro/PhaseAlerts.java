package com.example.pomodoro;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.util.Log;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

/** B2：階段結束的通知、震動與鬧鐘預約。 */
public final class PhaseAlerts {

    private static final String TAG = "PhaseAlerts";
    private static final String CHANNEL_ID = "phase_end";
    private static final int NOTIFICATION_ID = 1;
    private static final int ALARM_REQUEST_CODE = 100;
    /** 等 0 毫秒 → 震 300 → 停 200 → 震 300 */
    private static final long[] VIBRATION_PATTERN = {0, 300, 200, 300};

    static final String EXTRA_PHASE = "phase";
    static final String EXTRA_ROUND = "round";

    private PhaseAlerts() { }   // 只有 static 方法，不需要建立物件

    /** Android 8.0 以上必須先建立通知頻道。重複呼叫不會有副作用。 */
    public static void createChannel(Context ctx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                ctx.getString(R.string.notif_channel_name), NotificationManager.IMPORTANCE_HIGH);
        channel.setSound(null, null);          // 只震動，不發出聲音（圖書館、教室情境）
        channel.enableVibration(true);
        channel.setVibrationPattern(VIBRATION_PATTERN);
        ctx.getSystemService(NotificationManager.class).createNotificationChannel(channel);
    }

    /** 離開倒數畫面時呼叫：在 triggerElapsed（elapsedRealtime）提醒 endingPhase 結束。 */
    public static void scheduleAlarm(Context ctx, long triggerElapsed,
                                     PomodoroTimer.Phase endingPhase, int round) {
        AlarmManager am = ctx.getSystemService(AlarmManager.class);
        PendingIntent pi = alarmIntent(ctx, endingPhase, round);
        boolean canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                || am.canScheduleExactAlarms();
        if (canExact) {
            am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerElapsed, pi);
        } else {
            // 沒有準時鬧鐘權限：改用一般鬧鐘，可能延遲幾分鐘
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerElapsed, pi);
        }
        Log.d(TAG, "預約鬧鐘：" + endingPhase + " 第 " + round + " 輪，準時=" + canExact);
    }

    /** 回到倒數畫面或中斷時呼叫。 */
    public static void cancelAlarm(Context ctx) {
        // PendingIntent 是用「同一個 receiver＋同一個 request code」來比對，extras 不影響
        ctx.getSystemService(AlarmManager.class)
                .cancel(alarmIntent(ctx, PomodoroTimer.Phase.FOCUS, 0));
    }

    private static PendingIntent alarmIntent(Context ctx, PomodoroTimer.Phase phase, int round) {
        Intent i = new Intent(ctx, PhaseAlarmReceiver.class);
        i.putExtra(EXTRA_PHASE, phase.name());
        i.putExtra(EXTRA_ROUND, round);
        return PendingIntent.getBroadcast(ctx, ALARM_REQUEST_CODE, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** 鬧鐘時間到時由 PhaseAlarmReceiver 呼叫。 */
    @SuppressLint("MissingPermission")   // Android 13 以上的權限已在下方檢查
    public static void showPhaseEnd(Context ctx, PomodoroTimer.Phase endedPhase, int round) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            Log.d(TAG, "沒有通知權限，不發通知");
            return;
        }
        createChannel(ctx);   // App 可能是被鬧鐘冷啟動的，先確保頻道存在

        String title;
        String text;
        if (endedPhase == PomodoroTimer.Phase.FOCUS) {
            title = ctx.getString(R.string.notif_focus_done_title, round);
            text = ctx.getString(R.string.notif_focus_done_text);
        } else {
            title = ctx.getString(R.string.notif_rest_done_title);
            text = ctx.getString(R.string.notif_rest_done_text);
        }

        // 點擊通知：把整個 App 叫回前景（和點桌面圖示一樣），不直接開 TimerActivity，
        // 避免 App 被回收時建立新的計時器、從頭開始倒數
        PendingIntent content = null;
        Intent open = ctx.getPackageManager().getLaunchIntentForPackage(ctx.getPackageName());
        if (open != null) {
            open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            content = PendingIntent.getActivity(ctx, 0, open,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        }

        NotificationCompat.Builder builder = new NotificationCompat.Builder(ctx, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle(title)
                .setContentText(text)
                .setPriority(NotificationCompat.PRIORITY_HIGH)  // Android 7.x 沒有頻道，靠這兩行
                .setVibrate(VIBRATION_PATTERN)
                .setAutoCancel(true)                            // 點擊後自動消失
                .setContentIntent(content);
        NotificationManagerCompat.from(ctx).notify(NOTIFICATION_ID, builder.build());
        Log.d(TAG, "發出通知：" + title);
    }

    /** 回到畫面時清除已經過時的通知。 */
    public static void cancelNotification(Context ctx) {
        NotificationManagerCompat.from(ctx).cancel(NOTIFICATION_ID);
    }

    /** 使用者正在看倒數畫面時，階段切換只震動一下。 */
    @SuppressWarnings("deprecation")
    public static void vibrateOnce(Context ctx) {
        Vibrator vibrator;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            VibratorManager vm = ctx.getSystemService(VibratorManager.class);
            vibrator = (vm == null) ? null : vm.getDefaultVibrator();
        } else {
            vibrator = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
        }
        if (vibrator == null || !vibrator.hasVibrator()) {
            Log.d(TAG, "裝置沒有震動器");
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createWaveform(VIBRATION_PATTERN, -1));
        } else {
            vibrator.vibrate(VIBRATION_PATTERN, -1);   // Android 7.x 只有這個舊方法
        }
        Log.d(TAG, "震動");
    }
}