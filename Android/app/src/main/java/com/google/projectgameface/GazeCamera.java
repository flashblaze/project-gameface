package com.google.projectgameface;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Size;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.resolutionselector.ResolutionSelector;
import androidx.camera.core.resolutionselector.ResolutionStrategy;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.LifecycleOwner;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.mediapipe.framework.image.BitmapImageBuilder;
import com.google.mediapipe.framework.image.MPImage;
import com.google.mediapipe.tasks.components.containers.Category;
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark;
import com.google.mediapipe.tasks.core.BaseOptions;
import com.google.mediapipe.tasks.vision.core.ImageProcessingOptions;
import com.google.mediapipe.tasks.vision.core.RunningMode;
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker;
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarkerResult;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Front camera to gaze features: runs the Face Landmarker on each frame and reports one
 * {@link GazeFeatures} vector per frame that has a face in it.
 */
final class GazeCamera {

    interface Listener {
        /** Called on the main thread. {@code timeMs} is the frame's {@code uptimeMillis}. */
        void onSample(long timeMs, float[] features, float distanceCm, long inferenceMs);
    }

    /** Enough pixels on the iris to see it move; Gameface's own 213x160 input is far too coarse. */
    private static final Size ANALYSIS_SIZE = new Size(640, 480);

    private final Context context;
    private final Listener listener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final ImageAnalysis imageAnalysis;

    // Main thread only.
    private ProcessCameraProvider provider;
    private boolean closed;

    // Camera thread only.
    private FaceLandmarker landmarker;
    private int[] blendshapeIndex;
    private final float[] xs = new float[GazeFeatures.LANDMARK_COUNT];
    private final float[] ys = new float[GazeFeatures.LANDMARK_COUNT];
    private final float[] blendshapes = new float[GazeFeatures.BLENDSHAPES.length];

    /** Starts the camera whenever {@code owner} is started, until {@link #close}. */
    GazeCamera(Context context, LifecycleOwner owner, Listener listener) {
        this.context = context;
        this.listener = listener;
        executor.execute(this::createLandmarker);
        imageAnalysis = new ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .setResolutionSelector(new ResolutionSelector.Builder()
                .setResolutionStrategy(new ResolutionStrategy(
                    ANALYSIS_SIZE, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                .build())
            .build();
        imageAnalysis.setAnalyzer(executor, this::analyze);

        ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(context);
        future.addListener(() -> {
            if (closed) {
                return;
            }
            try {
                provider = future.get();
            } catch (ExecutionException | InterruptedException e) {
                throw new IllegalStateException("Camera could not start", e);
            }
            provider.bindToLifecycle(owner, CameraSelector.DEFAULT_FRONT_CAMERA, imageAnalysis);
        }, ContextCompat.getMainExecutor(context));
    }

    /** Releases the camera and the face model. Call on the main thread. */
    void close() {
        closed = true;
        imageAnalysis.clearAnalyzer();
        if (provider != null) {
            provider.unbind(imageAnalysis);
        }
        executor.execute(() -> landmarker.close());
        executor.shutdown();
    }

    private void createLandmarker() {
        landmarker = FaceLandmarker.createFromOptions(context,
            FaceLandmarker.FaceLandmarkerOptions.builder()
                .setBaseOptions(
                    BaseOptions.builder().setModelAssetPath("face_landmarker.task").build())
                .setRunningMode(RunningMode.VIDEO)
                .setNumFaces(1)
                .setOutputFaceBlendshapes(true)
                .setOutputFacialTransformationMatrixes(true)
                .build());
    }

    private void analyze(ImageProxy frame) {
        long frameMs = SystemClock.uptimeMillis();
        Bitmap bitmap = frame.toBitmap();
        int rotation = frame.getImageInfo().getRotationDegrees();
        frame.close();
        boolean sideways = rotation % 180 != 0;
        int width = sideways ? bitmap.getHeight() : bitmap.getWidth();
        int height = sideways ? bitmap.getWidth() : bitmap.getHeight();

        MPImage image = new BitmapImageBuilder(bitmap).build();
        FaceLandmarkerResult result = landmarker.detectForVideo(image,
            ImageProcessingOptions.builder().setRotationDegrees(rotation).build(), frameMs);
        image.close();
        long inferenceMs = SystemClock.uptimeMillis() - frameMs;
        if (result.faceLandmarks().isEmpty()) {
            return;
        }

        List<NormalizedLandmark> landmarks = result.faceLandmarks().get(0);
        for (int i = 0; i < GazeFeatures.LANDMARK_COUNT; i++) {
            NormalizedLandmark landmark = landmarks.get(i);
            xs[i] = landmark.x() * width;
            ys[i] = landmark.y() * height;
        }
        List<Category> scores = result.faceBlendshapes().get().get(0);
        if (blendshapeIndex == null) {
            blendshapeIndex = findBlendshapes(scores);
        }
        for (int i = 0; i < blendshapes.length; i++) {
            blendshapes[i] = scores.get(blendshapeIndex[i]).score();
        }
        float[] transform = result.facialTransformationMatrixes().get().get(0);
        float[] features = new float[GazeFeatures.COUNT];
        GazeFeatures.extract(xs, ys, width, height, transform, rotation, blendshapes, features);
        // Translation is the last column; the face sits on the camera's negative z axis, in cm.
        float distanceCm = -transform[14];
        mainHandler.post(() -> {
            if (!closed) {
                listener.onSample(frameMs, features, distanceCm, inferenceMs);
            }
        });
    }

    private static int[] findBlendshapes(List<Category> scores) {
        int[] index = new int[GazeFeatures.BLENDSHAPES.length];
        for (int i = 0; i < index.length; i++) {
            index[i] = -1;
            for (int k = 0; k < scores.size(); k++) {
                if (GazeFeatures.BLENDSHAPES[i].equals(scores.get(k).categoryName())) {
                    index[i] = k;
                }
            }
            if (index[i] < 0) {
                throw new IllegalStateException(
                    "Face model has no blendshape " + GazeFeatures.BLENDSHAPES[i]);
            }
        }
        return index;
    }
}
