package dev.fusion.local;

import android.app.DownloadManager;
import android.content.Context;
import android.database.Cursor;
import android.os.Handler;
import android.os.Looper;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Single-lane coordinator: one local specialist runs at a time, and its result
 * becomes the next specialist's input. Models are loaded and released per turn.
 */
public final class AgentOrchestrator {
    private static final ConcurrentMap<String, String> VERIFIED_MODEL_DIGESTS = new ConcurrentHashMap<>();

    public interface Listener {
        void onBusyRejected();
        void onStepStarted(String role, int index, int count);
        void onStepFinished(String role, String result, int index, int count);
        void onCompleted(List<StepResult> results);
        void onFailed(String message);
    }

    public static final class StepResult {
        public final String role;
        public final String result;

        StepResult(String role, String result) {
            this.role = role;
            this.result = result;
        }
    }

    private final Context appContext;
    private final ExecutorService singleLane = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "fusion-specialist-lane");
        thread.setPriority(Thread.NORM_PRIORITY - 1);
        return thread;
    });
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean active = new AtomicBoolean(false);

    public AgentOrchestrator(Context context) {
        appContext = context.getApplicationContext();
    }

    public boolean isActive() {
        return active.get();
    }

    public void run(String task, List<String> roles, String conversationContext,
                    String imageUri, String imageName, Listener listener) {
        if (roles == null || roles.isEmpty()) {
            listener.onFailed("Choose at least one specialist.");
            return;
        }
        if (!active.compareAndSet(false, true)) {
            listener.onBusyRejected();
            return;
        }

        singleLane.execute(() -> {
            List<StepResult> completed = new ArrayList<>();
            String handoffContext = "";
            try {
                for (int i = 0; i < roles.size(); i++) {
                    String role = roles.get(i);
                    int step = i + 1;
                    post(() -> listener.onStepStarted(role, step, roles.size()));

                    ModelRegistry.ModelItem model = findReadyModel(role);
                    if (model == null) {
                        throw new IllegalStateException(noModelMessage(role));
                    }

                    String result;
                    if ("vision".equals(role)) {
                        if (imageUri == null || imageUri.trim().isEmpty()) {
                            throw new IllegalStateException("Attach an image before starting the Vision specialist.");
                        }
                        verifyExpectedSha256(model);
                        result = generateVisionLocally(model.filePath, imageUri, imageName, task,
                                conversationContext == null ? "" : conversationContext, handoffContext);
                    } else {
                        result = generateLocally(model.filePath, role, task,
                                conversationContext == null ? "" : conversationContext, handoffContext);
                    }
                    if (result == null || result.trim().isEmpty()) {
                        throw new IllegalStateException("The local model returned an empty response.");
                    }

                    completed.add(new StepResult(role, result));
                    handoffContext = "Original request:\n" + task
                            + "\n\nPrevious specialist's result:\n" + result;
                    post(() -> listener.onStepFinished(role, result, step, roles.size()));
                }
                List<StepResult> snapshot = new ArrayList<>(completed);
                post(() -> listener.onCompleted(snapshot));
            } catch (Throwable error) {
                Throwable cause = error instanceof InvocationTargetException && error.getCause() != null
                        ? error.getCause() : error;
                String message = cause.getMessage() == null
                        ? "An error occurred while running the local workflow."
                        : cause.getMessage();
                post(() -> listener.onFailed(message));
            } finally {
                active.set(false);
            }
        });
    }

    private String noModelMessage(String role) {
        if ("vision".equals(role)) {
            return "No completed .litertlm Vision model is available. Open Agents and add a Vision bundle first.";
        }
        return "No completed .gguf model is available. Open Agents and add a Text or Code model first.";
    }

    private ModelRegistry.ModelItem findReadyModel(String role) {
        List<ModelRegistry.ModelItem> models = ModelRegistry.getAll(appContext);
        String expectedFormat = ModelRegistry.formatForRole(role);
        for (int i = models.size() - 1; i >= 0; i--) {
            ModelRegistry.ModelItem item = models.get(i);
            if (role.equals(item.role) && expectedFormat.equals(item.format) && isReady(item)) return item;
        }
        if ("text".equals(role) || "code".equals(role)) {
            for (int i = models.size() - 1; i >= 0; i--) {
                ModelRegistry.ModelItem item = models.get(i);
                if (("text".equals(item.role) || "code".equals(item.role))
                        && "gguf".equals(item.format) && isReady(item)) return item;
            }
        }
        return null;
    }

    private boolean isReady(ModelRegistry.ModelItem item) {
        if (item == null || item.filePath == null || item.filePath.trim().isEmpty()) return false;
        String expectedFormat = ModelRegistry.formatForRole(item.role);
        if (!expectedFormat.equals(item.format)) return false;
        String fileName = item.fileName == null ? "" : item.fileName.toLowerCase(Locale.ROOT);
        String requiredSuffix = "litertlm".equals(expectedFormat) ? ".litertlm" : ".gguf";
        if (!fileName.endsWith(requiredSuffix)) return false;
        File file = new File(item.filePath);
        if (!file.isFile() || file.length() < 1024L * 1024L || item.downloadId < 0) return false;
        if (item.expectedBytes > 0 && file.length() != item.expectedBytes) return false;
        DownloadManager manager = (DownloadManager) appContext.getSystemService(Context.DOWNLOAD_SERVICE);
        if (manager == null) return false;
        Cursor cursor = null;
        try {
            cursor = manager.query(new DownloadManager.Query().setFilterById(item.downloadId));
            if (cursor == null || !cursor.moveToFirst()) return false;
            int statusColumn = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS);
            return statusColumn >= 0 && cursor.getInt(statusColumn) == DownloadManager.STATUS_SUCCESSFUL;
        } catch (Exception ignored) {
            return false;
        } finally {
            if (cursor != null) cursor.close();
        }
    }

    private void verifyExpectedSha256(ModelRegistry.ModelItem item) throws Exception {
        String expected = item.expectedSha256 == null ? "" : item.expectedSha256.trim().toLowerCase(Locale.ROOT);
        if (expected.isEmpty()) return;
        File file = new File(item.filePath);
        if (item.expectedBytes > 0 && file.length() != item.expectedBytes) {
            throw new IllegalStateException("The pinned .litertlm file has the wrong size. Remove it in Agents and download it again.");
        }
        String cacheKey = file.getAbsolutePath() + "|" + file.length() + "|" + file.lastModified();
        if (expected.equals(VERIFIED_MODEL_DIGESTS.get(cacheKey))) return;

        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (BufferedInputStream input = new BufferedInputStream(new FileInputStream(file))) {
            byte[] buffer = new byte[64 * 1024];
            int count;
            while ((count = input.read(buffer)) != -1) digest.update(buffer, 0, count);
        }
        String actual = toHex(digest.digest());
        if (!expected.equals(actual)) {
            throw new IllegalStateException("The downloaded .litertlm bundle failed its SHA-256 check. Remove it in Agents and download it again.");
        }
        VERIFIED_MODEL_DIGESTS.put(cacheKey, expected);
    }

    private String toHex(byte[] bytes) {
        StringBuilder result = new StringBuilder(bytes.length * 2);
        final char[] hex = "0123456789abcdef".toCharArray();
        for (byte value : bytes) {
            int unsigned = value & 0xff;
            result.append(hex[unsigned >>> 4]).append(hex[unsigned & 0x0f]);
        }
        return result.toString();
    }

    /** Resolve the Kotlin/native GGUF runtime only when requested by the user. */
    private String generateLocally(String modelPath, String role, String task,
                                   String conversationContext, String handoffContext) throws Exception {
        try {
            Class<?> runtime = Class.forName("dev.fusion.local.LocalAiRuntime");
            Method generate = runtime.getMethod("generate", String.class, String.class,
                    String.class, String.class, String.class);
            return (String) generate.invoke(null, modelPath, role, task,
                    conversationContext, handoffContext);
        } catch (InvocationTargetException error) {
            throw unwrapInvocation(error, "Local inference failed.");
        } catch (ClassNotFoundException error) {
            throw new IllegalStateException("The GGUF inference runtime is not included in this build.", error);
        }
    }

    /** Resolve the separate LiteRT-LM runtime only for .litertlm image turns. */
    private String generateVisionLocally(String modelPath, String imageUri, String imageName, String task,
                                         String conversationContext, String handoffContext) throws Exception {
        try {
            Class<?> runtime = Class.forName("dev.fusion.local.LiteRtVisionRuntime");
            Method generate = runtime.getMethod("generateVision", Context.class, String.class,
                    String.class, String.class, String.class, String.class, String.class);
            return (String) generate.invoke(null, appContext, modelPath, imageUri, imageName,
                    task, conversationContext, handoffContext);
        } catch (InvocationTargetException error) {
            throw unwrapInvocation(error, "Local Vision inference failed.");
        } catch (ClassNotFoundException error) {
            throw new IllegalStateException("The LiteRT-LM Vision runtime is not included in this build.", error);
        }
    }

    private Exception unwrapInvocation(InvocationTargetException error, String fallback) {
        Throwable cause = error.getCause();
        if (cause instanceof Exception) return (Exception) cause;
        return new IllegalStateException(cause == null || cause.getMessage() == null ? fallback : cause.getMessage(), cause);
    }

    private void post(Runnable action) {
        mainHandler.post(action);
    }

    public void shutdown() {
        singleLane.shutdownNow();
    }
}
