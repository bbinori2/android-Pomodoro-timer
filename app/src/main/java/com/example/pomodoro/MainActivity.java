package com.example.pomodoro;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.NumberPicker;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.core.content.ContextCompat;

import com.google.android.material.materialswitch.MaterialSwitch;

public class MainActivity extends AppCompatActivity {

    private NumberPicker npMinutes;
    private NumberPicker npRestMinutes;
    private TextView tvTodayRounds;
    private TextView tvTodayFocus;
    private MaterialSwitch swDetection;

    /**
     * true = 現在是「程式自己」在改開關，listener 不要處理。
     * 不加這個的話：程式改開關 → 觸發 listener → listener 又改開關……
     */
    private boolean updatingSwitch = false;

    private SettingsStore settings;
    private SessionRepository repository;

    /** 詢問通知權限；不論使用者同意或拒絕，都繼續進入倒數畫面 */
    private final ActivityResultLauncher<String> notificationPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(),
                    granted -> startTimer());

    /** 詢問相機權限；結果由 onCameraPermissionResult 處理 */
    private final ActivityResultLauncher<String> cameraPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(),
                    this::onCameraPermissionResult);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_main);

        View root = findViewById(R.id.main);
        int baseLeft = root.getPaddingLeft();
        int baseTop = root.getPaddingTop();
        int baseRight = root.getPaddingRight();
        int baseBottom = root.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(baseLeft + bars.left, baseTop + bars.top,
                    baseRight + bars.right, baseBottom + bars.bottom);
            return insets;
        });

        settings = new SettingsStore(this);
        PhaseAlerts.createChannel(this);
        repository = new SessionRepository(this);

        npMinutes = findViewById(R.id.npMinutes);
        npMinutes.setMinValue(1);
        npMinutes.setMaxValue(60);
        npMinutes.setValue(settings.getFocusMinutes());   // 上次的設定
        npMinutes.setWrapSelectorWheel(false);

        npRestMinutes = findViewById(R.id.npRestMinutes);
        npRestMinutes.setMinValue(1);
        npRestMinutes.setMaxValue(30);
        npRestMinutes.setValue(settings.getRestMinutes());
        npRestMinutes.setWrapSelectorWheel(false);

        tvTodayRounds = findViewById(R.id.tvTodayRounds);
        tvTodayFocus = findViewById(R.id.tvTodayFocus);

        // 開關的初始狀態在 onResume 設定（每次回到首頁都要重新檢查權限）
        swDetection = findViewById(R.id.swDetection);
        swDetection.setOnCheckedChangeListener((button, isChecked) -> {
            if (!updatingSwitch) {
                onDetectionSwitchChanged(isChecked);
            }
        });

        findViewById(R.id.btnExit).setOnClickListener(v -> finish());

        findViewById(R.id.btnHistory).setOnClickListener(v ->
                startActivity(new Intent(this, HistoryActivity.class)));

        findViewById(R.id.btnStart).setOnClickListener(v -> onStartClicked());
    }

    /** 第一次按開始時詢問通知權限（Android 13 以上），之後不再詢問 */
    private void onStartClicked() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
                && !settings.hasAskedNotificationPermission()) {
            settings.markAskedNotificationPermission();
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
            // 使用者回應後，會由 launcher 的 callback 呼叫 startTimer()
        } else {
            startTimer();
        }
    }

    private void startTimer() {
        Intent intent = new Intent(this, TimerActivity.class);
        intent.putExtra(TimerActivity.EXTRA_FOCUS_MINUTES, npMinutes.getValue());
        intent.putExtra(TimerActivity.EXTRA_REST_MINUTES, npRestMinutes.getValue());
        // 開始倒數時決定這一輪要不要偵測，倒數途中不會改變；開關開著但沒有權限 = 不偵測
        intent.putExtra(TimerActivity.EXTRA_FOCUS_DETECTION,
                settings.isFocusDetectionEnabled() && hasCameraPermission());
        startActivity(intent);
    }

    // ===================== 鏡頭專注偵測開關 =====================

    private boolean hasCameraPermission() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** 使用者手動切換開關 */
    private void onDetectionSwitchChanged(boolean isChecked) {
        if (!isChecked) {
            settings.setFocusDetectionEnabled(false);   // 關掉不需要權限，也不會收回權限
            return;
        }
        if (hasCameraPermission()) {
            settings.setFocusDetectionEnabled(true);
            return;
        }
        // 還沒有權限：開關先退回「關」，使用者同意後才真正打開
        setSwitchSilently(false);
        cameraPermissionLauncher.launch(Manifest.permission.CAMERA);
    }

    private void onCameraPermissionResult(boolean granted) {
        if (granted) {
            settings.setFocusDetectionEnabled(true);
            setSwitchSilently(true);
            return;
        }
        settings.setFocusDetectionEnabled(false);
        setSwitchSilently(false);
        // 拒絕後系統還願意再問 → 一般提示；不願意再問（拒絕兩次或勾了不再詢問）→ 引導到系統設定
        if (shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
            Toast.makeText(this, R.string.toast_camera_denied, Toast.LENGTH_SHORT).show();
        } else {
            Toast.makeText(this, R.string.toast_camera_denied_forever, Toast.LENGTH_LONG).show();
        }
    }

    /** 依照設定和目前的權限，同步開關的顯示 */
    private void syncDetectionSwitch() {
        boolean enabled = settings.isFocusDetectionEnabled();
        if (enabled && !hasCameraPermission()) {
            // 使用者跑去系統設定把相機權限收回了：設定也跟著關掉，避免畫面顯示「開」卻不能用
            enabled = false;
            settings.setFocusDetectionEnabled(false);
        }
        setSwitchSilently(enabled);
    }

    /** 由程式改變開關，不觸發 listener */
    private void setSwitchSilently(boolean checked) {
        updatingSwitch = true;
        swDetection.setChecked(checked);
        updatingSwitch = false;
    }

    // ===================== 生命週期 =====================

    @Override
    protected void onResume() {
        super.onResume();
        syncDetectionSwitch();

        // 每次回到首頁都重新查詢：完成一輪、或在紀錄畫面切換狀態後，數字都會更新
        String today = SessionRepository.toDate(System.currentTimeMillis());
        SessionRepository.DayStats stats = repository.getCompletedStatsByDate(today);
        tvTodayRounds.setText(getString(R.string.today_rounds, stats.completedRounds));
        tvTodayFocus.setText(getString(R.string.today_focus, stats.completedSeconds / 60));
    }

    @Override
    protected void onPause() {
        super.onPause();
        // 不論接下來是開始、紀錄、離開或按 Home，都會經過這裡，所以設定不會漏存
        settings.save(npMinutes.getValue(), npRestMinutes.getValue());
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        repository.close();
    }
}