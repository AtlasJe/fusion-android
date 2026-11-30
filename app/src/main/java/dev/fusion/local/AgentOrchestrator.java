package dev.fusion.local;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Single-lane coordinator: one specialist runs at a time, and its result becomes
 * the next specialist's input. The demo runner below intentionally does not load
 * model weights; a real local runtime can implement this same boundary later.
 */
public final class AgentOrchestrator {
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

    public void run(String task, Uri imageUri, List<String> roles, Listener listener) {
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

                    // Only this specialist receives the current turn. Its output is
                    // returned before another specialist can begin.
                    String result = PrototypeAnalyzer.analyze(
                            appContext, role, task, handoffContext, imageUri);
                    completed.add(new StepResult(role, result));
                    handoffContext = "Original request:\n" + task
                            + "\n\nPrevious specialist's result:\n" + result;
                    String finalHandoffContext = handoffContext;
                    post(() -> listener.onStepFinished(role, result, step, roles.size()));
                }
                List<StepResult> snapshot = new ArrayList<>(completed);
                post(() -> listener.onCompleted(snapshot));
            } catch (Throwable error) {
                String message = error.getMessage() == null
                        ? "An error occurred while running the local workflow."
                        : error.getMessage();
                post(() -> listener.onFailed(message));
            } finally {
                active.set(false);
            }
        });
    }

    private void post(Runnable action) {
        mainHandler.post(action);
    }

    public void shutdown() {
        singleLane.shutdownNow();
    }
}
