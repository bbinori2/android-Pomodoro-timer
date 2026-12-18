package com.example.pomodoro;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.camera.core.CameraInfoUnavailableException;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.Preview;
import androidx.camera.core.UseCase;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.mlkit.vision.MlKitAnalyzer;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.mlkit.vision.face.Face;
import com.google.mlkit.vision.face.FaceDetection;
import com.google.mlkit.vision.face.FaceDetector;
import com.google.mlkit.vision.face.FaceDetectorOptions;
import com.google.mlkit.vision.interfaces.Detector;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 前鏡頭＋ML Kit 臉部偵測。只負責「開關相機」和「回報每一幀的結果」，
 * 不判斷分心（那是 DistractionDetector 的工作）。
 *
 * 影像只在記憶體中分析，分析完就丟掉，不儲存也不上傳；預覽畫面也只顯示在螢幕上。
 * 所有 public 方法都要在主執行緒呼叫；Listener 也一定在主執行緒被呼叫。
 */
public class FocusCamera {

    public interface Listener {
        /**
         * 每分析完一幀呼叫一次。沒有臉時 faceFound = false，yawDeg、pitchDeg 沒有意義。
         * yawDeg：左右轉角（HeadEulerAngleY）；pitchDeg：上下角度，低頭為負（HeadEulerAngleX）
         */
        void onFaceResult(long nowMs, boolean faceFound, float yawDeg, float pitchDeg);

        /** 相機無法使用（找不到前鏡頭、被其他 App 占用等） */
        void onCameraError(String message);
    }

    private static final String TAG = "FocusCamera";

    private final Context appContext;
    private final LifecycleOwner owner;
    private final PreviewView previewView;   // 可以是 null（不顯示預覽）
    private final Listener listener;
    private final Executor mainExecutor;
    /** 分析器在背景執行緒跑，避免卡住畫面 */
    private final ExecutorService analysisExecutor = Executors.newSingleThreadExecutor();
    private final FaceDetector faceDetector;

    private ProcessCameraProvider provider;  // 非同步取得，取得前是 null
    private ImageAnalysis analysis;
    private Preview preview;
    private boolean providerRequested = false;
    private boolean wanted = false;          // 呼叫端目前「想要」相機開著
    private boolean released = false;

    /**
     * @param previewView 顯示鏡頭畫面的小視窗；傳 null 就只分析、不顯示
     */
    public FocusCamera(Context context, LifecycleOwner owner, PreviewView previewView,
                       Listener listener) {
        this.appContext = context.getApplicationContext();
        this.owner = owner;
        this.previewView = previewView;
        this.listener = listener;
        this.mainExecutor = ContextCompat.getMainExecutor(appContext);

        // 只需要「有沒有臉」和「頭轉的角度」，五官、表情都不開，省電
        FaceDetectorOptions options = new FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .setMinFaceSize(0.15f)   // 太小的臉（背景的人）不偵測
                .build();
        faceDetector = FaceDetection.getClient(options);
    }

    /** 開始偵測。可以重複呼叫，已經開著就不會再開一次。 */
    public void start() {
        if (released) {
            return;
        }
        wanted = true;
        if (provider != null) {
            bind();
        } else {
            requestProvider();
        }
    }

    /** 停止偵測（關閉相機）。可以重複呼叫。 */
    public void stop() {
        wanted = false;
        if (provider != null) {
            if (analysis != null) {
                provider.unbind(analysis);
            }
            if (preview != null) {
                provider.unbind(preview);
            }
        }
        analysis = null;
        preview = null;
    }

    /** Activity 結束時呼叫，之後這個物件不能再用 */
    public void release() {
        stop();
        released = true;
        faceDetector.close();
        analysisExecutor.shutdown();
    }

    private void requestProvider() {
        if (providerRequested) {
            return;   // 已經在等了，結果回來時會看 wanted 決定要不要開
        }
        providerRequested = true;
        ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(appContext);
        future.addListener(() -> {
            try {
                provider = future.get();
            } catch (ExecutionException | InterruptedException e) {
                Log.e(TAG, "取得相機失敗", e);
                listener.onCameraError("無法使用相機");
                return;
            }
            // 等待期間可能已經呼叫過 stop()（例如使用者馬上暫停），這時就不要開
            if (wanted && !released) {
                bind();
            }
        }, mainExecutor);
    }

    private void bind() {
        if (owner.getLifecycle().getCurrentState() == Lifecycle.State.DESTROYED) {
            return;
        }
        if (analysis != null && provider.isBound(analysis)) {
            return;   // 已經開著
        }
        try {
            if (!provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) {
                listener.onCameraError("找不到前鏡頭");
                return;
            }
        } catch (CameraInfoUnavailableException e) {
            listener.onCameraError("找不到前鏡頭");
            return;
        }

        analysis = new ImageAnalysis.Builder()
                // 分析跟不上時只留最新的一幀，舊的直接丟，不會越積越多
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build();
        List<Detector<?>> detectors = Collections.singletonList(faceDetector);
        analysis.setAnalyzer(analysisExecutor, new MlKitAnalyzer(detectors,
                ImageAnalysis.COORDINATE_SYSTEM_ORIGINAL, mainExecutor, this::onResult));

        // 分析和預覽共用同一個前鏡頭，要在同一次 bindToLifecycle 一起綁
        List<UseCase> useCases = new ArrayList<>();
        useCases.add(analysis);
        if (previewView != null) {
            preview = new Preview.Builder().build();
            preview.setSurfaceProvider(previewView.getSurfaceProvider());
            useCases.add(preview);
        }

        try {
            // 綁定 Activity 的生命週期：Activity onStop 時 CameraX 會自動關相機，onStart 自動再開
            provider.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA,
                    useCases.toArray(new UseCase[0]));
        } catch (IllegalStateException | IllegalArgumentException e) {
            Log.e(TAG, "開啟相機失敗", e);
            analysis = null;
            preview = null;
            listener.onCameraError("無法開啟相機");
        }
    }

    /** 由 MlKitAnalyzer 在主執行緒呼叫 */
    private void onResult(@NonNull MlKitAnalyzer.Result result) {
        if (!wanted || released) {
            return;   // stop() 之後還在路上的結果，直接丟掉
        }
        List<Face> faces = result.getValue(faceDetector);
        if (faces == null) {
            // 這一幀分析失敗：跳過，不能當成「沒有臉」，否則會誤判成分心
            Log.w(TAG, "分析失敗", result.getThrowable(faceDetector));
            return;
        }
        long now = SystemClock.elapsedRealtime();
        Face face = largest(faces);
        if (face == null) {
            listener.onFaceResult(now, false, 0f, 0f);
        } else {
            listener.onFaceResult(now, true, face.getHeadEulerAngleY(), face.getHeadEulerAngleX());
        }
    }

    /** 畫面裡有好幾張臉時，取最大的那張（離鏡頭最近，通常是使用者本人） */
    private static Face largest(List<Face> faces) {
        Face best = null;
        long bestArea = -1;
        for (Face f : faces) {
            long area = (long) f.getBoundingBox().width() * f.getBoundingBox().height();
            if (area > bestArea) {
                bestArea = area;
                best = f;
            }
        }
        return best;
    }
}