package pro.sketchware.build;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import com.besome.sketch.design.DesignActivity;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import a.a.a.MapUtils;
import a.a.a.ProjectBuilder;
import a.a.a.jC;
import a.a.a.kC;
import a.a.a.lC;
import a.a.a.wq;
import a.a.a.yq;
import a.a.a.zy;
import mod.hey.studios.compiler.kotlin.KotlinCompilerBridge;
import mod.hey.studios.project.proguard.ProguardHandler;
import mod.hey.studios.project.stringfog.StringfogHandler;
import mod.hey.studios.util.Helper;
import mod.jbk.build.BuildProgressReceiver;
import mod.jbk.build.BuiltInLibraries;
import mod.jbk.diagnostic.CompileErrorSaver;
import mod.jbk.diagnostic.MissingFileException;
import mod.jbk.util.LogUtil;
import pro.sketchware.R;
import pro.sketchware.core.debug.RemoteDeviceTarget;
import pro.sketchware.utility.AnalyticsHelper;
import pro.sketchware.utility.FileUtil;

/**
 * Foreground Service executing APK builds independently of {@link DesignActivity}'s lifecycle.
 * Survives app switching, screen lock, and Activity recreation while streaming live progress,
 * stage timings, and console output through {@link BuildSessionManager}.
 */
public class ApkBuildService extends Service implements BuildProgressReceiver {

    public static final String ACTION_START = "pro.sketchware.build.ACTION_START";
    public static final String ACTION_CANCEL = "pro.sketchware.build.ACTION_CANCEL";

    private static final String CHANNEL_ID = "build_service_channel";
    private static final int NOTIFICATION_ID = 4201;
    private static final int RESULT_NOTIFICATION_ID = 4202;
    private static final int TOTAL_STEPS = 20;

    private static final AtomicBoolean IS_EXECUTING = new AtomicBoolean(false);
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private NotificationManager notificationManager;

    public static void startBuild(Context context, String scId, yq workspace, @Nullable RemoteDeviceTarget runTarget) {
        BuildSessionManager session = BuildSessionManager.get();
        if (session.isRunning()) {
            return;
        }
        session.prepareRun(scId, workspace, runTarget);
        Intent intent = new Intent(context.getApplicationContext(), ApkBuildService.class);
        intent.setAction(ACTION_START);
        ContextCompat.startForegroundService(context.getApplicationContext(), intent);
    }

    public static void cancelBuild(Context context) {
        BuildSessionManager.get().requestCancel();
        Intent intent = new Intent(context.getApplicationContext(), ApkBuildService.class);
        intent.setAction(ACTION_CANCEL);
        context.getApplicationContext().startService(intent);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        notificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        createChannel();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_CANCEL.equals(action)) {
            if (!BuildSessionManager.get().isRunning()) {
                stopSelf();
                return START_NOT_STICKY;
            }
            BuildSessionManager.get().requestCancel();
            updateNotification("Canceling build...", -1);
            return START_NOT_STICKY;
        }

        Notification initial = buildProgressNotification(
                Helper.getResString(R.string.design_starting_build), 0);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, initial, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIFICATION_ID, initial);
        }

        if (IS_EXECUTING.compareAndSet(false, true)) {
            executor.execute(() -> {
                try {
                    runBuildPipeline();
                } finally {
                    IS_EXECUTING.set(false);
                }
            });
        }
        return START_NOT_STICKY;
    }

    private void runBuildPipeline() {
        BuildSessionManager session = BuildSessionManager.get();
        String scId = session.getScId();
        yq q = session.getWorkspace();

        if (q == null || scId.isEmpty()) {
            session.finishFailure("Build workspace was not initialized.", null);
            finishService();
            return;
        }

        try {
            // Stage 0: Prepare & Source Gen
            session.beginStage(BuildSessionManager.STAGE_PREPARE);
            onProgress(Helper.getResString(R.string.design_progress_deleting_temp_files), 1);
            FileUtil.deleteFile(q.projectMyscPath);

            q.c(getApplicationContext());
            q.a();
            q.a(getApplicationContext(), wq.e("600"));
            if (MapUtils.a(lC.b(scId), "custom_icon")) {
                q.aa(wq.e() + File.separator + scId + File.separator + "mipmaps");
                if (MapUtils.a(lC.b(scId), "isIconAdaptive", false)) {
                    q.createLauncherIconXml("""
                            <?xml version="1.0" encoding="utf-8"?>
                            <adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android" >
                            <background android:drawable="@mipmap/ic_launcher_background"/>
                            <foreground android:drawable="@mipmap/ic_launcher_foreground"/>
                            <monochrome android:drawable="@mipmap/ic_launcher_monochrome"/>
                            </adaptive-icon>""");
                } else {
                    q.a(wq.e() + File.separator + scId + File.separator + "icon.png");
                }
            }

            onProgress(Helper.getResString(R.string.design_progress_generating_source), 2);
            kC kC = jC.d(scId);
            kC.b(q.resDirectoryPath + File.separator + "drawable-xhdpi");
            kC = jC.d(scId);
            kC.c(q.resDirectoryPath + File.separator + "raw");
            kC = jC.d(scId);
            kC.a(q.assetsPath + File.separator + "fonts");

            ProjectBuilder builder = new ProjectBuilder(this, getApplicationContext(), q);
            var fileManager = jC.b(scId);
            var dataManager = jC.a(scId);
            var libraryManager = jC.c(scId);
            q.a(libraryManager, fileManager, dataManager);
            builder.buildBuiltInLibraryInformation();
            q.b(fileManager, dataManager, libraryManager, builder.getBuiltInLibraryManager());
            q.f();
            q.e();
            session.completeStage(BuildSessionManager.STAGE_PREPARE);
            if (session.isCanceled()) { session.finishCanceled(); return; }

            // Stage 1: Built-in Libraries & AAPT2 binary
            session.beginStage(BuildSessionManager.STAGE_LIBS);
            builder.maybeExtractAapt2();
            if (session.isCanceled()) { session.finishCanceled(); return; }
            onProgress(Helper.getResString(R.string.design_progress_extracting_builtin_libs), 3);
            BuiltInLibraries.extractCompileAssets(this);
            session.completeStage(BuildSessionManager.STAGE_LIBS);
            if (session.isCanceled()) { session.finishCanceled(); return; }

            // Stage 2: AAPT2 Resources
            session.beginStage(BuildSessionManager.STAGE_AAPT2);
            onProgress(Helper.getResString(R.string.design_progress_aapt2_running), 8);
            builder.compileResources();
            session.completeStage(BuildSessionManager.STAGE_AAPT2);
            if (session.isCanceled()) { session.finishCanceled(); return; }

            // Stage 3: ViewBinding
            session.beginStage(BuildSessionManager.STAGE_VIEWBINDING);
            onProgress(Helper.getResString(R.string.design_progress_generating_view_binding), 11);
            builder.generateViewBinding();
            session.completeStage(BuildSessionManager.STAGE_VIEWBINDING);
            if (session.isCanceled()) { session.finishCanceled(); return; }

            // Stage 4: Kotlin Compiler
            session.beginStage(BuildSessionManager.STAGE_KOTLIN);
            KotlinCompilerBridge.compileKotlinCodeIfPossible(this, builder);
            session.completeStage(BuildSessionManager.STAGE_KOTLIN);
            if (session.isCanceled()) { session.finishCanceled(); return; }

            // Stage 5: Java Compiler (ECJ) + StringFog + ProGuard
            session.beginStage(BuildSessionManager.STAGE_ECJ);
            onProgress(Helper.getResString(R.string.design_progress_java_compiling), 13);
            builder.compileJavaCode();
            if (session.isCanceled()) { session.finishCanceled(); return; }

            StringfogHandler stringfogHandler = new StringfogHandler(scId);
            stringfogHandler.start(this, builder);
            if (session.isCanceled()) { session.finishCanceled(); return; }

            ProguardHandler proguardHandler = new ProguardHandler(scId);
            proguardHandler.start(this, builder);
            session.completeStage(BuildSessionManager.STAGE_ECJ);
            if (session.isCanceled()) { session.finishCanceled(); return; }

            // Stage 6: DEX Compiler (D8) & Merge
            session.beginStage(BuildSessionManager.STAGE_D8);
            onProgress(builder.getDxRunningText(), 17);
            builder.createDexFilesFromClasses();
            if (session.isCanceled()) { session.finishCanceled(); return; }
            onProgress(Helper.getResString(R.string.design_progress_merging_dex), 18);
            builder.getDexFilesReady();
            session.completeStage(BuildSessionManager.STAGE_D8);
            if (session.isCanceled()) { session.finishCanceled(); return; }

            // Stage 7: Package & Sign APK
            session.beginStage(BuildSessionManager.STAGE_PACKAGE);
            onProgress(Helper.getResString(R.string.design_progress_building_apk), 19);
            builder.buildApk();
            if (session.isCanceled()) { session.finishCanceled(); return; }
            onProgress(Helper.getResString(R.string.design_progress_signing_apk), 20);
            builder.signDebugApk();
            session.completeStage(BuildSessionManager.STAGE_PACKAGE);
            if (session.isCanceled()) { session.finishCanceled(); return; }

            AnalyticsHelper.logExportProject(getApplicationContext(), "debug_apk", scId, true);
            session.finishSuccess(q.finalToInstallApkPath);
            if (!session.hasListeners()) {
                postResultNotification(true,
                        "Built in " + BuildSessionManager.formatDuration(session.getElapsedMs())
                                + " • " + BuildSessionManager.formatSize(session.getApkSizeBytes()));
            }
        } catch (MissingFileException e) {
            AnalyticsHelper.logExportProject(getApplicationContext(), "debug_apk", scId, false);
            session.finishFailure(e.getMessage(), e);
            if (!session.hasListeners()) {
                postResultNotification(false, "Missing file: " + e.getMissingFile().getName());
            }
        } catch (zy e) {
            AnalyticsHelper.logExportProject(getApplicationContext(), "debug_apk", scId, false);
            new CompileErrorSaver(scId).writeLogsToFile(e.getMessage());
            session.finishFailure(e.getMessage(), null);
            if (!session.hasListeners()) {
                postResultNotification(false, "Compile error — tap to inspect logs");
            }
        } catch (Throwable tr) {
            AnalyticsHelper.logExportProject(getApplicationContext(), "debug_apk", scId, false);
            LogUtil.e("ApkBuildService", "Failed to build project", tr);
            String stack = Log.getStackTraceString(tr);
            new CompileErrorSaver(scId).writeLogsToFile(stack);
            session.finishFailure(stack, null);
            if (!session.hasListeners()) {
                postResultNotification(false, "Build failed — tap to inspect logs");
            }
        } finally {
            finishService();
        }
    }

    @Override
    public void onProgress(String progress, int step) {
        BuildSessionManager session = BuildSessionManager.get();
        session.updateProgress(progress, step);
        if (!session.isCanceled()) {
            updateNotification(progress, step);
        }
    }

    private void finishService() {
        try {
            pro.sketchware.mcp.SketchwareMcpServer.getInstance().ensureAlive();
        } catch (Throwable ignored) {
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } else {
            stopForeground(true);
        }
        stopSelf();
    }

    private void updateNotification(String progress, int step) {
        if (notificationManager != null) {
            notificationManager.notify(NOTIFICATION_ID, buildProgressNotification(progress, step));
        }
    }

    private Notification buildProgressNotification(String progress, int step) {
        Intent cancelIntent = new Intent(this, ApkBuildService.class);
        cancelIntent.setAction(ACTION_CANCEL);
        PendingIntent cancelPi = PendingIntent.getService(
                this, 0, cancelIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent openIntent = new Intent(this, DesignActivity.class);
        String activeId = BuildSessionManager.get().getScId();
        if (activeId != null && !activeId.isEmpty()) {
            openIntent.putExtra("sc_id", activeId);
        }
        openIntent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPi = PendingIntent.getActivity(
                this, 1, openIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        boolean indeterminate = step < 0;
        int clamped = Math.max(0, Math.min(step, TOTAL_STEPS));
        String contentText = indeterminate ? progress : progress + " (" + clamped + "/" + TOTAL_STEPS + ")";

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_mtrl_code)
                .setContentTitle(Helper.getResString(R.string.design_building_project))
                .setContentText(contentText)
                .setContentIntent(openPi)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setProgress(TOTAL_STEPS, clamped, indeterminate)
                .addAction(R.drawable.ic_cancel_white_96dp, Helper.getResString(R.string.design_cancel_build), cancelPi)
                .build();
    }

    private void postResultNotification(boolean success, String text) {
        if (notificationManager == null) return;
        Intent openIntent = new Intent(this, DesignActivity.class);
        String activeId = BuildSessionManager.get().getScId();
        if (activeId != null && !activeId.isEmpty()) {
            openIntent.putExtra("sc_id", activeId);
        }
        openIntent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPi = PendingIntent.getActivity(
                this, 2, openIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification n = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_mtrl_code)
                .setContentTitle(success ? "APK Build Complete" : "APK Build Failed")
                .setContentText(text)
                .setContentIntent(openPi)
                .setAutoCancel(true)
                .build();
        notificationManager.notify(RESULT_NOTIFICATION_ID, n);
    }

    private void createChannel() {
        if (notificationManager == null) return;
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID,
                Helper.getResString(R.string.design_build_notifications),
                NotificationManager.IMPORTANCE_LOW
        );
        ch.setDescription(Helper.getResString(R.string.design_build_notifications_description));
        notificationManager.createNotificationChannel(ch);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
    }
}
