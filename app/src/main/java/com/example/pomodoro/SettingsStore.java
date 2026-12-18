package com.example.pomodoro;

import android.content.Context;
import android.content.SharedPreferences;

/** 保存上次設定的專注／休息分鐘數、通知權限詢問紀錄、鏡頭專注偵測開關。 */
public class SettingsStore {

    private static final String PREFS_NAME = "settings";
    private static final String KEY_FOCUS = "focus_minutes";
    private static final String KEY_REST = "rest_minutes";
    private static final String KEY_ASKED_NOTIFICATION = "asked_notification_permission";
    private static final String KEY_FOCUS_DETECTION = "focus_detection_enabled";
    public static final int DEFAULT_FOCUS = 25;
    public static final int DEFAULT_REST = 5;

    private final SharedPreferences prefs;

    public SettingsStore(Context context) {
        prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public int getFocusMinutes() {
        return valid(prefs.getInt(KEY_FOCUS, DEFAULT_FOCUS), 1, 60, DEFAULT_FOCUS);
    }

    public int getRestMinutes() {
        return valid(prefs.getInt(KEY_REST, DEFAULT_REST), 1, 30, DEFAULT_REST);
    }

    public void save(int focusMinutes, int restMinutes) {
        prefs.edit()
                .putInt(KEY_FOCUS, focusMinutes)
                .putInt(KEY_REST, restMinutes)
                .apply();
    }

    /** 是否已經詢問過通知權限（不論同意或拒絕，都只問一次） */
    public boolean hasAskedNotificationPermission() {
        return prefs.getBoolean(KEY_ASKED_NOTIFICATION, false);
    }

    public void markAskedNotificationPermission() {
        prefs.edit().putBoolean(KEY_ASKED_NOTIFICATION, true).apply();
    }

    /**
     * 使用者是否打開了鏡頭專注偵測（預設關閉）。
     * 注意：這只是「使用者的選擇」，真正能不能用還要另外檢查相機權限。
     */
    public boolean isFocusDetectionEnabled() {
        return prefs.getBoolean(KEY_FOCUS_DETECTION, false);
    }

    public void setFocusDetectionEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_FOCUS_DETECTION, enabled).apply();
    }

    private static int valid(int value, int min, int max, int fallback) {
        return (value < min || value > max) ? fallback : value;
    }
}