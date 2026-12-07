package pro.sketchware.build;

import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;

import a.a.a.yq;
import mod.jbk.diagnostic.MissingFileException;
import pro.sketchware.core.debug.RemoteDeviceTarget;

/**
 * Thread-safe singleton holding live state, per-stage timings, and console logs for
 * {@link ApkBuildService}. Survives Activity recreation so {@code DesignActivity} and
 * {@link BuildMonitorBottomSheet} can attach/detach cleanly at any time.
 */
public final class BuildSessionManager {

    public static final int STAGE_PREPARE = 0;
    public static final int STAGE_LIBS = 1;
    public static final int STAGE_AAPT2 = 2;
    public static final int STAGE_VIEWBINDING = 3;
    public static final int STAGE_KOTLIN = 4;
    public static final int STAGE_ECJ = 5;
    public static final int STAGE_D8 = 6;
    public static final int STAGE_PACKAGE = 7;

    public static final String[] STAGE_NAMES = {
            "Prepare & Source Gen",
            "Built-in Libraries",
            "AAPT2 Resources",
            "ViewBinding",
            "Kotlin Compiler",
            "Java Compiler (ECJ)",
            "DEX Compiler (D8)",
            "Package & Sign APK"
    };

    public enum State {
        IDLE, RUNNING, SUCCESS, FAILED, CANCELED
    }

    public enum StageStatus {
        PENDING, RUNNING, DONE, CACHED, FAILED
    }

    public enum LogLevel {
        INFO, CACHE, SUCCESS, ERROR
    }

    public static final class StageInfo {
        public final int index;
        public final String name;
        public volatile StageStatus status = StageStatus.PENDING;
        public volatile long startMs;
        public volatile long durationMs;
        public volatile boolean cacheHit;

        StageInfo(int index, String name) {
            this.index = index;
            this.name = name;
        }
    }

    public static final class HistoryEntry {
        public final State state;
        public final long durationMs;
        public final int cachedStages;

        HistoryEntry(State state, long durationMs, int cachedStages) {
            this.state = state;
            this.durationMs = durationMs;
            this.cachedStages = cachedStages;
        }
    }

    public static final class LogEntry {
        public final long elapsedMs;
        public final LogLevel level;
        public final String message;

        LogEntry(long elapsedMs, LogLevel level, String message) {
            this.elapsedMs = elapsedMs;
            this.level = level;
            this.message = message;
        }
    }

    public interface BuildListener {
        default void onStateChanged(BuildSessionManager session) {}
        default void onProgressUpdated(BuildSessionManager session, String message, int step) {}
        default void onLogAdded(BuildSessionManager session, LogEntry entry) {}
        default void onBuildSuccess(BuildSessionManager session, String apkPath, RemoteDeviceTarget target) {}
        default void onBuildFailed(BuildSessionManager session, String errorLog, MissingFileException missingFile) {}
        default void onBuildCanceled(BuildSessionManager session) {}
    }

    private static final int MAX_LOGS = 300;
    private static final BuildSessionManager INSTANCE = new BuildSessionManager();

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<BuildListener> listeners = new CopyOnWriteArrayList<>();
    private final List<LogEntry> logs = Collections.synchronizedList(new ArrayList<>());
    private final List<HistoryEntry> history = Collections.synchronizedList(new ArrayList<>());
    private final StageInfo[] stages = new StageInfo[STAGE_NAMES.length];

    private volatile State state = State.IDLE;
    private volatile String scId = "";
    private volatile yq workspace;
    private volatile RemoteDeviceTarget runTarget;
    private volatile long startTimeMs;
    private volatile long endTimeMs;
    private volatile int currentStep;
    private volatile String currentMessage = "";
    private volatile boolean canceled;
    private volatile String apkPath = "";
    private volatile long apkSizeBytes;
    private volatile String errorLog = "";
    private volatile MissingFileException missingFileException;
    private volatile boolean resultDeliveredToActivity;

    private BuildSessionManager() {
        resetStages();
    }

    public static BuildSessionManager get() {
        return INSTANCE;
    }

    private void resetStages() {
        for (int i = 0; i < STAGE_NAMES.length; i++) {
            stages[i] = new StageInfo(i, STAGE_NAMES[i]);
        }
    }

    public void addListener(BuildListener listener) {
        if (listener != null && !listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    public void removeListener(BuildListener listener) {
        listeners.remove(listener);
    }

    public boolean hasListeners() {
        return !listeners.isEmpty();
    }

    public synchronized void prepareRun(String scId, yq workspace, RemoteDeviceTarget target) {
        this.scId = scId != null ? scId : "";
        this.workspace = workspace;
        this.runTarget = target;
        this.state = State.RUNNING;
        this.canceled = false;
        this.startTimeMs = System.currentTimeMillis();
        this.endTimeMs = 0L;
        this.currentStep = 0;
        this.currentMessage = "Starting build service...";
        this.apkPath = "";
        this.apkSizeBytes = 0L;
        this.errorLog = "";
        this.missingFileException = null;
        this.resultDeliveredToActivity = false;
        this.logs.clear();
        resetStages();
        addLogInternal(LogLevel.INFO, "Build started in background service for project #" + this.scId);
        notifyStateChanged();
    }

    public void beginStage(int index) {
        if (index < 0 || index >= stages.length) return;
        StageInfo s = stages[index];
        s.status = StageStatus.RUNNING;
        s.startMs = System.currentTimeMillis();
        s.durationMs = 0L;
        s.cacheHit = false;
        notifyStateChanged();
    }

    public void completeStage(int index) {
        if (index < 0 || index >= stages.length) return;
        StageInfo s = stages[index];
        if (s.startMs > 0) {
            s.durationMs = Math.max(1L, System.currentTimeMillis() - s.startMs);
        }
        s.status = s.cacheHit ? StageStatus.CACHED : StageStatus.DONE;
        notifyStateChanged();
    }

    public void markStageCached(int index, String detail) {
        if (index >= 0 && index < stages.length) {
            stages[index].cacheHit = true;
        }
        if (detail != null && !detail.isEmpty()) {
            log(LogLevel.CACHE, detail);
        }
        notifyStateChanged();
    }

    public void failCurrentStage() {
        for (StageInfo s : stages) {
            if (s.status == StageStatus.RUNNING) {
                s.status = StageStatus.FAILED;
                if (s.startMs > 0) {
                    s.durationMs = Math.max(1L, System.currentTimeMillis() - s.startMs);
                }
            }
        }
        notifyStateChanged();
    }

    public void updateProgress(String message, int step) {
        this.currentMessage = message != null ? message : "";
        if (step >= 0) {
            this.currentStep = step;
        }
        if (message != null && !message.isEmpty()) {
            addLogInternal(LogLevel.INFO, message);
        }
        final String msgCopy = this.currentMessage;
        mainHandler.post(() -> {
            for (BuildListener l : listeners) {
                l.onProgressUpdated(this, msgCopy, step);
            }
        });
    }

    public void log(LogLevel level, String message) {
        if (message == null || message.isEmpty()) return;
        LogEntry entry = addLogInternal(level, message);
        mainHandler.post(() -> {
            for (BuildListener l : listeners) {
                l.onLogAdded(this, entry);
            }
        });
    }

    private LogEntry addLogInternal(LogLevel level, String message) {
        long elapsed = startTimeMs > 0 ? Math.max(0L, System.currentTimeMillis() - startTimeMs) : 0L;
        LogEntry entry = new LogEntry(elapsed, level, message);
        synchronized (logs) {
            if (logs.size() >= MAX_LOGS) {
                logs.remove(0);
            }
            logs.add(entry);
        }
        return entry;
    }

    public void requestCancel() {
        this.canceled = true;
        this.currentMessage = "Canceling build...";
        log(LogLevel.ERROR, "Cancel requested by user.");
        notifyStateChanged();
    }

    private void recordHistory(State finalState) {
        int cached = 0;
        for (StageInfo s : stages) {
            if (s.cacheHit) cached++;
        }
        synchronized (history) {
            history.add(0, new HistoryEntry(finalState, getElapsedMs(), cached));
            if (history.size() > 5) history.remove(history.size() - 1);
        }
    }

    public List<HistoryEntry> getHistorySnapshot() {
        synchronized (history) {
            return new ArrayList<>(history);
        }
    }

    public void finishSuccess(String apkPath) {
        this.endTimeMs = System.currentTimeMillis();
        this.state = State.SUCCESS;
        recordHistory(State.SUCCESS);
        this.currentStep = 20;
        this.apkPath = apkPath != null ? apkPath : "";
        File f = new File(this.apkPath);
        this.apkSizeBytes = f.exists() ? f.length() : 0L;
        this.currentMessage = "Build succeeded in " + formatDuration(getElapsedMs());
        log(LogLevel.SUCCESS, "APK ready (" + formatSize(apkSizeBytes) + ") in " + formatDuration(getElapsedMs()));
        final String pathCopy = this.apkPath;
        final RemoteDeviceTarget targetCopy = this.runTarget;
        mainHandler.post(() -> {
            for (BuildListener l : listeners) {
                l.onStateChanged(this);
                l.onBuildSuccess(this, pathCopy, targetCopy);
            }
        });
    }

    public void finishFailure(String errorLog, MissingFileException missingFile) {
        failCurrentStage();
        this.endTimeMs = System.currentTimeMillis();
        this.state = State.FAILED;
        recordHistory(State.FAILED);
        this.errorLog = errorLog != null ? errorLog : "";
        this.missingFileException = missingFile;
        this.currentMessage = "Build failed after " + formatDuration(getElapsedMs());
        if (missingFile != null) {
            log(LogLevel.ERROR, "Missing file: " + missingFile.getMissingFile().getAbsolutePath());
        } else if (!this.errorLog.isEmpty()) {
            String firstLine = this.errorLog.split("\n")[0];
            log(LogLevel.ERROR, firstLine);
        }
        final String errCopy = this.errorLog;
        mainHandler.post(() -> {
            for (BuildListener l : listeners) {
                l.onStateChanged(this);
                l.onBuildFailed(this, errCopy, missingFile);
            }
        });
    }

    public void finishCanceled() {
        this.endTimeMs = System.currentTimeMillis();
        this.state = State.CANCELED;
        this.currentMessage = "Build canceled";
        log(LogLevel.ERROR, "Build stopped.");
        mainHandler.post(() -> {
            for (BuildListener l : listeners) {
                l.onStateChanged(this);
                l.onBuildCanceled(this);
            }
        });
    }

    private void notifyStateChanged() {
        mainHandler.post(() -> {
            for (BuildListener l : listeners) {
                l.onStateChanged(this);
            }
        });
    }

    public State getState() { return state; }
    public boolean isRunning() { return state == State.RUNNING; }
    public boolean isRunningFor(String id) { return state == State.RUNNING && scId.equals(id); }
    public boolean isCanceled() { return canceled; }
    public String getScId() { return scId; }
    public yq getWorkspace() { return workspace; }
    public RemoteDeviceTarget getRunTarget() { return runTarget; }
    public int getCurrentStep() { return currentStep; }
    public String getCurrentMessage() { return currentMessage; }
    public String getApkPath() { return apkPath; }
    public long getApkSizeBytes() { return apkSizeBytes; }
    public String getErrorLog() { return errorLog; }
    public MissingFileException getMissingFileException() { return missingFileException; }
    public StageInfo[] getStages() { return stages; }

    public boolean consumeResultDelivered() {
        if (resultDeliveredToActivity) return false;
        resultDeliveredToActivity = true;
        return true;
    }

    public List<LogEntry> getLogsSnapshot() {
        synchronized (logs) {
            return new ArrayList<>(logs);
        }
    }

    public long getElapsedMs() {
        if (startTimeMs <= 0) return 0L;
        long end = (state == State.RUNNING || endTimeMs <= 0) ? System.currentTimeMillis() : endTimeMs;
        return Math.max(0L, end - startTimeMs);
    }

    public String getFormattedReport() {
        StringBuilder sb = new StringBuilder();
        sb.append("=== Sketchware Pro Build Report (#").append(scId).append(") ===\n");
        sb.append("Status: ").append(state.name())
                .append(" | Total: ").append(formatDuration(getElapsedMs()));
        if (apkSizeBytes > 0) {
            sb.append(" | APK: ").append(formatSize(apkSizeBytes));
        }
        sb.append("\n\n--- Stages ---\n");
        for (StageInfo s : stages) {
            sb.append(String.format(Locale.US, "[%-7s] %-22s %s\n",
                    s.status.name(), s.name, s.durationMs > 0 ? formatDuration(s.durationMs) : "-"));
        }
        sb.append("\n--- Live Log ---\n");
        for (LogEntry e : getLogsSnapshot()) {
            sb.append("[").append(formatTimestamp(e.elapsedMs)).append("] ")
                    .append(e.message).append("\n");
        }
        if (!errorLog.isEmpty()) {
            sb.append("\n--- Error Details ---\n").append(errorLog).append("\n");
        }
        return sb.toString();
    }

    public static String formatTimestamp(long ms) {
        long totalSec = ms / 1000L;
        long mins = totalSec / 60L;
        long secs = totalSec % 60L;
        long tenths = (ms % 1000L) / 100L;
        return String.format(Locale.US, "%02d:%02d.%d", mins, secs, tenths);
    }

    public static String formatDuration(long ms) {
        if (ms < 1000L) return ms + " ms";
        return String.format(Locale.US, "%.2fs", ms / 1000.0);
    }

    public static String formatSize(long bytes) {
        if (bytes <= 0) return "0 B";
        if (bytes < 1024L) return bytes + " B";
        if (bytes < 1024L * 1024L) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0));
    }
}
