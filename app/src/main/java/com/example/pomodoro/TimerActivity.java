package com.example.pomodoro;

import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.view.PreviewView;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.content.ContextCompat;
import java.util.Locale;

public class TimerActivity extends AppCompatActivity {

    public static final String EXTRA_FOCUS_MINUTES = "focus_minutes";
    public static final String EXTRA_REST_MINUTES = "rest_minutes";
    public static final String EXTRA_FOCUS_DETECTION = "focus_detection";

    private static final String TAG = "TimerActivity";
    private static final long TICK_MS = 200;

    // onSaveInstanceState 用的 key
    private static final String KEY_PHASE = "phase";
    private static final String KEY_ROUND = "round";
    private static final String KEY_PAUSED = "paused";
    private static final String KEY_END_TIME = "end_time";
    private static final String KEY_REMAINING = "remaining_when_paused";
    private static final String KEY_FOCUS_START_WALL = "focus_start_wall";
    private static final String KEY_DETECTION_ENABLED = "detection_enabled";
    private static final String KEY_DISTRACTIONS = "distractions";

    private SessionRepository repository;
    private PomodoroTimer timer;
    private long focusMs;
    /** 這一輪專注開始的真實時間（currentTimeMillis），寫紀錄時當作 start_time 和日期 */
    private long focusStartWallMs;
    private View root;
    private boolean vibrateOnPhaseEnd = false;
    private TextView tvPhase;
    private TextView tvTime;
    private TextView tvRound;
    private TextView tvDistraction;
    private View cardPreview;   // 小預覽視窗（外框），控制顯示／隱藏

    // ===== 鏡頭專注偵測 =====
    /** 這次倒數有沒有開偵測。相機出錯時會改成 false，之後的紀錄都存 null */
    private boolean detectionEnabled;
    /** 相機目前是不是開著、而且結果有交給 detector（只在 updateDetection 裡改） */
    private boolean detecting = false;
    private DistractionDetector detector;   // detectionEnabled 一開始是 false 時為 null
    private FocusCamera focusCamera;        // 同上
    private long lastDebugLogMs = 0;        // 【除錯用，錄 demo 前刪掉】

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            tick();
            handler.postDelayed(this, TICK_MS);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_timer);

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        int focusMinutes = getIntent().getIntExtra(EXTRA_FOCUS_MINUTES, 25);
        if (focusMinutes < 1 || focusMinutes > 60) {
            focusMinutes = 25;
        }
        int restMinutes = getIntent().getIntExtra(EXTRA_REST_MINUTES, 5);
        if (restMinutes < 1 || restMinutes > 30) {
            restMinutes = 5;
        }
        focusMs = focusMinutes * 60_000L;
        long restMs = restMinutes * 60_000L;

        tvPhase = findViewById(R.id.tvPhase);
        tvTime = findViewById(R.id.tvTime);
        tvRound = findViewById(R.id.tvRound);
        tvDistraction = findViewById(R.id.tvDistraction);
        cardPreview = findViewById(R.id.cardPreview);
        PreviewView previewView = findViewById(R.id.previewView);

        repository = new SessionRepository(this);

        // 還原時以保存的值為準：相機出錯而關掉偵測的話，重建後也要維持關閉
        detectionEnabled = getIntent().getBooleanExtra(EXTRA_FOCUS_DETECTION, false);
        if (savedInstanceState != null) {
            detectionEnabled = savedInstanceState.getBoolean(KEY_DETECTION_ENABLED, detectionEnabled);
        }
        // 再檢查一次權限（理論上首頁已經檢查過，這裡是保險）
        if (detectionEnabled && ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            detectionEnabled = false;
        }
        Log.d(TAG, "鏡頭偵測：" + (detectionEnabled ? "開" : "關"));

        if (savedInstanceState != null && savedInstanceState.containsKey(KEY_PHASE)) {
            timer = PomodoroTimer.restore(focusMs, restMs, readState(savedInstanceState));
            focusStartWallMs = savedInstanceState.getLong(KEY_FOCUS_START_WALL);
            Log.d(TAG, "從保存的狀態還原");
        } else {
            focusStartWallMs = System.currentTimeMillis();
            int startRound = repository.countByDate(SessionRepository.toDate(focusStartWallMs)) + 1;
            timer = new PomodoroTimer(focusMs, restMs, startRound, SystemClock.elapsedRealtime());
        }

        if (detectionEnabled) {
            detector = new DistractionDetector();
            if (savedInstanceState != null) {
                detector.restoreCount(savedInstanceState.getInt(KEY_DISTRACTIONS, 0));
            }
            focusCamera = new FocusCamera(this, this, previewView, new FocusCamera.Listener() {
                @Override
                public void onFaceResult(long nowMs, boolean faceFound, float yawDeg, float pitchDeg) {
                    onCameraFrame(nowMs, faceFound, yawDeg, pitchDeg);
                }

                @Override
                public void onCameraError(String message) {
                    onDetectionError(message);
                }
            });
        }

        root = findViewById(R.id.main);
        root.setOnClickListener(v -> onTap());
        root.setOnLongClickListener(v -> {
            interruptAndExit();
            return true; // true = 已處理，不會再觸發點擊
        });

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                interruptAndExit();
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        PhaseAlerts.cancelAlarm(this);         // 回到畫面，改由 Handler 處理
        PhaseAlerts.cancelNotification(this);  // 清除已經過時的通知

        vibrateOnPhaseEnd = false;
        tick();                                // 處理離開期間發生的事件；使用者剛回來，不震動
        vibrateOnPhaseEnd = true;              // （tick 裡的 updateDetection 會在需要時打開相機）
        handler.postDelayed(ticker, TICK_MS);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(ticker);
        vibrateOnPhaseEnd = false;
        // 離開畫面一定關相機：不依賴 CameraX 的自動處理，回來時才不會在 tick 之前就收到舊階段的畫面
        stopDetection();

        // 暫時離開（不是中斷）而且沒有暫停：預約這個階段結束時的提醒
        if (!isFinishing() && !timer.isPaused()) {
            long now = SystemClock.elapsedRealtime();
            PhaseAlerts.scheduleAlarm(this, now + timer.getRemainingMs(now),
                    timer.getPhase(), timer.getRound());
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (focusCamera != null) {
            focusCamera.release();
        }
        repository.close();
    }

    private void tick() {
        long now = SystemClock.elapsedRealtime();
        handleEvent(timer.update(now));
        updateDetection();
        render(now);
    }

    /** 點擊畫面：先 update，再切換暫停 */
    private void onTap() {
        long now = SystemClock.elapsedRealtime();
        handleEvent(timer.update(now));
        timer.togglePause(now);
        updateDetection();
        render(now);
    }

    /** 長按或返回鍵：先 update，再中斷並回首頁 */
    private void interruptAndExit() {
        if (isFinishing()) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        handleEvent(timer.update(now));
        long focusedMs = timer.interrupt(now);
        if (focusedMs >= 0) {
            int plannedSeconds = (int) (focusMs / 1000);
            int actualSeconds = (int) (focusedMs / 1000);
            long id = repository.insert(focusStartWallMs, timer.getRound(), plannedSeconds,
                    actualSeconds, SessionRecord.STATUS_INTERRUPTED, currentDistractions());
            Log.d(TAG, "中斷：第 " + timer.getRound() + " 輪，已專注 " + actualSeconds
                    + " 秒，分心 " + currentDistractions() + "，id=" + id);
        } else {
            Log.d(TAG, "休息中中斷，不寫紀錄");
        }
        PhaseAlerts.cancelAlarm(this);
        stopDetection();
        finish();
    }

    private void handleEvent(PomodoroTimer.Event event) {
        switch (event) {
            case FOCUS_COMPLETED: {
                int plannedSeconds = (int) (focusMs / 1000);
                long id = repository.insert(focusStartWallMs, timer.getRound(), plannedSeconds,
                        plannedSeconds, SessionRecord.STATUS_COMPLETED,  // 完成時實際時間 = 設定時間
                        currentDistractions());
                Log.d(TAG, "完成：第 " + timer.getRound() + " 輪，分心 " + currentDistractions()
                        + "，id=" + id);
                Toast.makeText(this, getString(R.string.round_completed, timer.getRound()),
                        Toast.LENGTH_SHORT).show();
                if (vibrateOnPhaseEnd) {
                    PhaseAlerts.vibrateOnce(this);
                }
                break;
            }
            case REST_COMPLETED: {
                focusStartWallMs = System.currentTimeMillis();
                // 依照新一輪開始那天的筆數重算輪數；跨過午夜時會變回第 1 輪
                int round = repository.countByDate(SessionRepository.toDate(focusStartWallMs)) + 1;
                timer.setRound(round);
                if (detector != null) {
                    detector.startNewRound();   // 分心次數是「每一輪」的，新一輪歸零
                }
                Log.d(TAG, "休息結束，開始第 " + round + " 輪");
                if (vibrateOnPhaseEnd) {
                    PhaseAlerts.vibrateOnce(this);
                }
                break;
            }
            case NONE:
            default:
                break;
        }
    }

    // ===================== 鏡頭專注偵測 =====================

    /** 寫進資料庫的分心次數：沒開偵測（或相機出錯）時是 null */
    private Integer currentDistractions() {
        return detectionEnabled ? detector.getCount() : null;
    }

    /** 現在是不是應該偵測：有開偵測、專注中、沒有暫停、畫面在前景 */
    private boolean shouldDetect() {
        return detectionEnabled
                && timer.getPhase() == PomodoroTimer.Phase.FOCUS
                && !timer.isPaused()
                && !isFinishing();
    }

    /**
     * 依照目前狀態開關相機。tick 每 200ms 都會呼叫，所以只在「該不該偵測」改變時才動作。
     * 只能在畫面在前景時呼叫（tick、onTap 都是）。
     */
    private void updateDetection() {
        boolean should = shouldDetect();
        if (should == detecting) {
            return;
        }
        if (should) {
            detector.reset();   // 時間有斷層（暫停、離開、上一輪）：進行中的離開作廢
            focusCamera.start();
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            detecting = true;
            Log.d(TAG, "開始偵測");
        } else {
            stopDetection();
        }
    }

    /** 關相機、取消螢幕常亮。可以重複呼叫 */
    private void stopDetection() {
        if (!detecting) {
            return;
        }
        detecting = false;
        focusCamera.stop();
        detector.reset();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        Log.d(TAG, "停止偵測");
    }

    /** FocusCamera 每分析完一幀呼叫（主執行緒） */
    private void onCameraFrame(long nowMs, boolean faceFound, float yawDeg, float pitchDeg) {
        if (!detecting) {
            return;   // 保險：已經停止偵測，就不再計算
        }
        if (detector.onFrame(nowMs, faceFound, yawDeg, pitchDeg)) {
            Log.d(TAG, "分心 +1，目前 " + detector.getCount() + " 次");
            render(SystemClock.elapsedRealtime());
        }
        // 【除錯用，錄 demo 前刪掉】每秒印一次這一幀的判斷結果
        if (nowMs - lastDebugLogMs >= 1000) {
            lastDebugLogMs = nowMs;
            Log.d("FocusDebug", String.format(Locale.US,
                    "face=%b yaw=%.1f pitch=%.1f pose=%s state=%s count=%d",
                    faceFound, yawDeg, pitchDeg,
                    detector.classify(faceFound, yawDeg, pitchDeg),
                    detector.getState(), detector.getCount()));
        }
    }

    /** 相機不能用：這次倒數剩下的時間都不偵測，紀錄存 null（不存一個不可信的次數） */
    private void onDetectionError(String message) {
        if (!detectionEnabled) {
            return;
        }
        Log.w(TAG, "相機錯誤：" + message);
        stopDetection();
        detectionEnabled = false;
        Toast.makeText(this, R.string.toast_camera_unavailable, Toast.LENGTH_LONG).show();
        render(SystemClock.elapsedRealtime());
    }

    // ===================== 畫面 =====================

    private void render(long now) {
        int phaseText;
        int bgColor;
        int textColor;
        if (timer.isPaused()) {
            phaseText = R.string.phase_paused;
            bgColor = R.color.phase_paused_bg;
            textColor = R.color.phase_paused_text;
        } else if (timer.getPhase() == PomodoroTimer.Phase.FOCUS) {
            phaseText = R.string.phase_focus;
            bgColor = R.color.phase_focus_bg;
            textColor = R.color.phase_focus_text;
        } else {
            phaseText = R.string.phase_rest;
            bgColor = R.color.phase_rest_bg;
            textColor = R.color.phase_rest_text;
        }
        tvPhase.setText(phaseText);
        tvPhase.setTextColor(ContextCompat.getColor(this, textColor));
        root.setBackgroundColor(ContextCompat.getColor(this, bgColor));

        long totalSeconds = (timer.getRemainingMs(now) + 999) / 1000; // 無條件進位
        tvTime.setText(String.format(Locale.US, "%02d:%02d", totalSeconds / 60, totalSeconds % 60));
        tvRound.setText(getString(R.string.round_format, timer.getRound()));

        // 分心次數：沒開偵測 → 完全不佔位置；休息中 → 隱藏但保留位置，避免倒數數字上下跳動
        if (!detectionEnabled) {
            tvDistraction.setVisibility(View.GONE);
        } else if (timer.getPhase() == PomodoroTimer.Phase.FOCUS) {
            tvDistraction.setVisibility(View.VISIBLE);
            tvDistraction.setText(getString(R.string.distraction_count, detector.getCount()));
        } else {
            tvDistraction.setVisibility(View.INVISIBLE);
        }

        // 小預覽：沒開偵測 → 不顯示；相機開著 → 顯示；暫停、休息（相機關著）→ 隱藏，不顯示黑畫面
        if (!detectionEnabled) {
            cardPreview.setVisibility(View.GONE);
        } else {
            cardPreview.setVisibility(detecting ? View.VISIBLE : View.INVISIBLE);
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        PomodoroTimer.State s = timer.getState();
        outState.putString(KEY_PHASE, s.phase.name());
        outState.putInt(KEY_ROUND, s.round);
        outState.putBoolean(KEY_PAUSED, s.paused);
        outState.putLong(KEY_END_TIME, s.endTime);
        outState.putLong(KEY_REMAINING, s.remainingWhenPaused);
        outState.putLong(KEY_FOCUS_START_WALL, focusStartWallMs);
        outState.putBoolean(KEY_DETECTION_ENABLED, detectionEnabled);
        if (detector != null) {
            outState.putInt(KEY_DISTRACTIONS, detector.getCount());
        }
    }

    private PomodoroTimer.State readState(Bundle b) {
        return new PomodoroTimer.State(
                PomodoroTimer.Phase.valueOf(b.getString(KEY_PHASE)),
                b.getInt(KEY_ROUND),
                b.getBoolean(KEY_PAUSED),
                b.getLong(KEY_END_TIME),
                b.getLong(KEY_REMAINING));
    }
}