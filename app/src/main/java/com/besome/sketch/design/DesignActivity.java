package com.besome.sketch.design;

import android.app.Activity;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.util.Pair;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.widget.Toolbar;
import androidx.coordinatorlayout.widget.CoordinatorLayout;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.core.view.GravityCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentPagerAdapter;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.transition.AutoTransition;
import androidx.transition.TransitionManager;
import androidx.viewpager.widget.ViewPager;

import com.besome.sketch.adapters.JavaFileAdapter;
import com.besome.sketch.beans.ProjectFileBean;
import com.besome.sketch.common.SrcViewerActivity;
import com.besome.sketch.editor.manage.ManageCollectionActivity;
import com.besome.sketch.editor.manage.ViewSelectorActivity;
import com.besome.sketch.editor.manage.font.ManageFontActivity;
import com.besome.sketch.editor.manage.image.ManageImageActivity;
import com.besome.sketch.editor.manage.library.ManageLibraryActivity;
import com.besome.sketch.editor.manage.sound.ManageSoundActivity;
import com.besome.sketch.editor.manage.view.ManageViewActivity;
import com.besome.sketch.lib.base.BaseAppCompatActivity;
import com.besome.sketch.lib.ui.CustomViewPager;
import com.besome.sketch.tools.CompileLogActivity;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.snackbar.Snackbar;
import com.google.firebase.crashlytics.FirebaseCrashlytics;
import pro.sketchware.utility.AnalyticsHelper;
import com.topjohnwu.superuser.Shell;

import java.io.File;
import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import a.a.a.DB;
import a.a.a.DeviceUtils;
import a.a.a.Ox;
import a.a.a.ProjectBuilder;
import a.a.a.ViewEditorFragment;
import a.a.a.bB;
import a.a.a.bC;
import a.a.a.br;
import a.a.a.cC;
import a.a.a.eC;
import a.a.a.jC;
import a.a.a.kC;
import a.a.a.lC;
import a.a.a.UiUtils;
import a.a.a.rs;
import a.a.a.wq;
import a.a.a.MapUtils;
import a.a.a.yq;
import a.a.a.zy;
import dev.chrisbanes.insetter.Insetter;
import mod.agus.jcoderz.editor.manage.permission.ManagePermissionActivity;
import mod.agus.jcoderz.editor.manage.resource.ManageResourceActivity;
import mod.bobur.FloatingProgressWindow;
import mod.hey.studios.activity.managers.assets.ManageAssetsActivity;
import mod.hey.studios.activity.managers.java.ManageJavaActivity;
import mod.hey.studios.compiler.kotlin.KotlinCompilerBridge;
import mod.hey.studios.project.custom_blocks.CustomBlocksDialog;
import pro.sketchware.activities.settings.CodeShrinkingActivity;
import pro.sketchware.mcp.McpManagerActivity;
import mod.hey.studios.project.proguard.ProguardHandler;
import mod.hey.studios.project.stringfog.StringfogHandler;
import mod.hey.studios.util.Helper;
import mod.hey.studios.util.SystemLogPrinter;
import mod.hilal.saif.activities.android_manifest.AndroidManifestInjection;
import mod.hilal.saif.activities.tools.ConfigActivity;
import mod.jbk.build.BuildProgressReceiver;
import mod.jbk.build.BuiltInLibraries;
import mod.jbk.build.IncrementalBuildCache;
import pro.sketchware.build.ApkBuildService;
import pro.sketchware.build.BuildMonitorBottomSheet;
import pro.sketchware.build.BuildSessionManager;
import pro.sketchware.git.GitHubSyncManager;
import pro.sketchware.build.ProjectInspectorDialog;
import mod.jbk.diagnostic.CompileErrorSaver;
import mod.jbk.diagnostic.MissingFileException;
import mod.jbk.util.LogUtil;
import mod.khaled.logcat.LogReaderActivity;
import pro.sketchware.R;
import pro.sketchware.activities.debug.RemoteDebugActivity;
import pro.sketchware.core.debug.RemoteDebugManager;
import pro.sketchware.core.debug.RemoteDebugSettings;
import pro.sketchware.core.debug.RemoteDeviceTarget;
import pro.sketchware.activities.appcompat.ManageAppCompatActivity;
import pro.sketchware.activities.editor.command.ManageXMLCommandActivity;
import pro.sketchware.activities.editor.view.CodeViewerActivity;
import pro.sketchware.activities.editor.view.ViewCodeEditorActivity;
import pro.sketchware.activities.resourceseditor.ResourcesEditorActivity;
import pro.sketchware.databinding.DesignBinding;
import pro.sketchware.databinding.FileSelectorPopupSelectJavaBinding;
import pro.sketchware.dialogs.BuildSettingsBottomSheet;
import pro.sketchware.utility.FileUtil;
import pro.sketchware.utility.SketchwareUtil;
import pro.sketchware.utility.ThemeUtils;
import pro.sketchware.utility.apk.ApkSignatures;

public class DesignActivity extends BaseAppCompatActivity implements View.OnClickListener, BuildMonitorBottomSheet.HostActions {
    public static String sc_id;
    public DesignBinding binding;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final FirebaseCrashlytics crashlytics = FirebaseCrashlytics.getInstance();
    private ImageView xmlLayoutOrientation;
    private boolean B;
    private int currentTabNumber;
    private CustomViewPager viewPager;
    private CoordinatorLayout coordinatorLayout;
    private DrawerLayout drawer;
    private yq q;
    private DB r;
    private DB t;
    private Menu bottomMenu;
    private PopupMenu bottomPopupMenu;
    private MaterialButton btnRun;
    private MaterialButton btnOptions;
    private ProjectFileBean projectFile;
    private TextView fileName;
    private String currentJavaFileName;
    private ViewEditorFragment viewTabAdapter;
    private FloatingProgressWindow fProgress;
    private boolean buildCancelReceiverRegistered;
    private final ActivityResultLauncher<Intent> openCollectionManager = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
        if (result.getResultCode() == RESULT_OK) {
            if (viewTabAdapter != null) {
                viewTabAdapter.j();
            }
        }
    });
    private final ActivityResultLauncher<Intent> openResourcesManager = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
        if (result.getResultCode() == RESULT_OK) {
            if (viewTabAdapter != null && viewPager.getCurrentItem() == 0) {
                viewTabAdapter.i();
                refreshViewTabAdapter();
            }
        }
    });
    private final ActivityResultLauncher<Intent> openViewCodeEditor = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
        if (result.getResultCode() == RESULT_OK) {
            if (viewTabAdapter != null) {
                viewTabAdapter.i();
            }
        }
    });
    private rs eventTabAdapter;
    private br componentTabAdapter;
    private final ActivityResultLauncher<Intent> openImageManager = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
        if (result.getResultCode() == RESULT_OK) {
            refresh();
        }
    });
    public final ActivityResultLauncher<Intent> changeOpenFile = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
        if (result.getResultCode() == Activity.RESULT_OK) {
            assert result.getData() != null;
            projectFile = result.getData().getParcelableExtra("project_file");
            refresh();
        }
    });
    private final ActivityResultLauncher<Intent> openLibraryManager = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
        if (result.getResultCode() == RESULT_OK) {
            refresh();
            if (viewTabAdapter != null) {
                viewTabAdapter.n();
            }
        }
    });
    private final ActivityResultLauncher<Intent> openViewManager = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
        if (result.getResultCode() == RESULT_OK) {
            refresh();
        }
    });
    private final BroadcastReceiver buildCancelReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (ApkBuildService.ACTION_CANCEL.equals(intent.getAction())) {
                ApkBuildService.cancelBuild(context);
            }
        }
    };

    private final BuildSessionManager.BuildListener serviceBuildListener = new BuildSessionManager.BuildListener() {
        @Override
        public void onStateChanged(BuildSessionManager session) {
            syncBuildServiceUi();
        }

        @Override
        public void onProgressUpdated(BuildSessionManager session, String message, int step) {
            if (isDestroyed() || binding == null) return;
            binding.progressContainer.setVisibility(View.VISIBLE);
            binding.progress.setIndeterminate(step < 0);
            binding.progressText.setText(message);
            if (step >= 0) {
                binding.progress.setProgress(Math.min(100, (step * 100) / 20), true);
            }
            if (fProgress != null) {
                fProgress.updateProgress(step);
            }
        }

        @Override
        public void onBuildSuccess(BuildSessionManager session, String apkPath, RemoteDeviceTarget target) {
            syncBuildServiceUi();
            if (fProgress != null) fProgress.stop();
            if (!isFinishing() && !isDestroyed() && session.consumeResultDelivered()) {
                updateBottomMenu();
                installBuiltApk(target);
            }
        }

        @Override
        public void onBuildFailed(BuildSessionManager session, String errorLog, MissingFileException missingFile) {
            syncBuildServiceUi();
            if (fProgress != null) fProgress.stop();
            if (isFinishing() || isDestroyed() || !session.consumeResultDelivered()) return;
            updateBottomMenu();
            if (missingFile != null) {
                boolean isMissingDirectory = missingFile.isMissingDirectory();
                MaterialAlertDialogBuilder dialog = new MaterialAlertDialogBuilder(DesignActivity.this);
                if (isMissingDirectory) {
                    dialog.setTitle(R.string.title_missing_directory_detected);
                    dialog.setMessage(Helper.getResString(R.string.design_missing_directory_message, missingFile.getMissingFile().getAbsolutePath()));
                    dialog.setNeutralButton(R.string.common_word_create, (v, which) -> {
                        v.dismiss();
                        if (!missingFile.getMissingFile().mkdirs()) {
                            SketchwareUtil.toastError(Helper.getResString(R.string.design_failed_to_create_directories));
                        }
                    });
                } else {
                    dialog.setTitle(R.string.title_missing_file_detected);
                    dialog.setMessage(Helper.getResString(R.string.design_missing_file_message, missingFile.getMissingFile().getAbsolutePath()));
                }
                dialog.setPositiveButton(R.string.common_word_dismiss, null);
                dialog.show();
            } else {
                showCompileErrorSnackbar();
            }
        }

        @Override
        public void onBuildCanceled(BuildSessionManager session) {
            syncBuildServiceUi();
            if (fProgress != null) fProgress.stop();
            updateBottomMenu();
        }
    };

    private void syncBuildServiceUi() {
        if (isDestroyed() || binding == null || btnRun == null) return;
        BuildSessionManager session = BuildSessionManager.get();
        boolean running = session.isRunning();
        btnRun.setEnabled(!running || !session.isCanceled());
        btnRun.setBackgroundTintList(ColorStateList.valueOf(ThemeUtils.getColor(this, running ? R.attr.colorErrorContainer : R.attr.colorPrimary)));
        btnRun.setIcon(ContextCompat.getDrawable(this, running ? R.drawable.ic_mtrl_stop : R.drawable.ic_mtrl_run));
        btnRun.setIconTint(ColorStateList.valueOf(ThemeUtils.getColor(this, running ? R.attr.colorOnErrorContainer : R.attr.colorSurfaceContainerLowest)));
        btnRun.setTextColor(ColorStateList.valueOf(ThemeUtils.getColor(this, running ? R.attr.colorOnErrorContainer : R.attr.colorSurfaceContainerLowest)));
        btnRun.setText(running ? R.string.design_stop : R.string.common_word_run);
        if (btnOptions != null) {
            btnOptions.setEnabled(!running);
        }
        int targetVis = running ? View.VISIBLE : View.GONE;
        if (binding.progressContainer.getVisibility() != targetVis) {
            if (binding.progressContainer.getParent() instanceof ViewGroup) {
                AutoTransition tr = new AutoTransition();
                tr.setDuration(220);
                TransitionManager.beginDelayedTransition((ViewGroup) binding.progressContainer.getParent(), tr);
            }
            binding.progressContainer.setVisibility(targetVis);
        }
        if (running) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            binding.progressText.setText(session.getCurrentMessage());
            int step = session.getCurrentStep();
            binding.progress.setIndeterminate(step < 0);
            if (step >= 0) {
                binding.progress.setProgress(Math.min(100, (step * 100) / 20), true);
            }
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    private void openBuildMonitorSheet() {
        if (isFinishing() || isDestroyed()) return;
        if (getSupportFragmentManager().findFragmentByTag(BuildMonitorBottomSheet.TAG) != null) return;
        BuildMonitorBottomSheet.newInstance(sc_id).show(getSupportFragmentManager(), BuildMonitorBottomSheet.TAG);
    }

    private void setupProgressConsoleGesture() {
        if (binding == null) return;
        final float thresholdPx = 24f * getResources().getDisplayMetrics().density;
        final float[] downY = new float[1];
        final boolean[] openedOnSwipe = new boolean[1];
        binding.progressContainer.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downY[0] = event.getRawY();
                    openedOnSwipe[0] = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (!openedOnSwipe[0] && (downY[0] - event.getRawY()) > thresholdPx) {
                        openedOnSwipe[0] = true;
                        openBuildMonitorSheet();
                        return true;
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (!openedOnSwipe[0]) {
                        v.performClick();
                        openBuildMonitorSheet();
                    }
                    return true;
                default:
                    return false;
            }
        });
    }

    @Override
    public void onRequestInstallBuiltApk() {
        installBuiltApk();
    }

    @Override
    public void onRequestCleanRebuild() {
        if (BuildSessionManager.get().isRunning()) return;
        new Thread(() -> {
            FileUtil.deleteFile(q.projectMyscPath);
            IncrementalBuildCache.clearCache(sc_id);
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed()) {
                    r.a("P1I10", true);
                    ApkBuildService.startBuild(this, sc_id, q, null);
                }
            });
        }).start();
    }

    @Override
    protected void onStart() {
        super.onStart();
        BuildSessionManager session = BuildSessionManager.get();
        session.addListener(serviceBuildListener);
        syncBuildServiceUi();
        // Deliver completion if build finished while activity was stopped
        if (session.getState() == BuildSessionManager.State.SUCCESS
                && sc_id != null && sc_id.equals(session.getScId())
                && session.consumeResultDelivered()) {
            updateBottomMenu();
            installBuiltApk(session.getRunTarget());
        } else if (session.getState() == BuildSessionManager.State.FAILED
                && sc_id != null && sc_id.equals(session.getScId())
                && session.consumeResultDelivered()) {
            updateBottomMenu();
            showCompileErrorSnackbar();
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        BuildSessionManager.get().removeListener(serviceBuildListener);
    }

    /**
     * Saves the app's version information to the currently opened Sketchware project file.
     */
    private void saveVersionCodeInformationToProject() {
        HashMap<String, Object> projectMetadata = lC.b(sc_id);
        if (projectMetadata != null) {
            projectMetadata.put("sketchware_ver", DeviceUtils.d(getApplicationContext()));
            lC.b(sc_id, projectMetadata);
        }
    }

    private void loadProject(boolean haveSavedState) {
        projectFile = getDefaultProjectFile();
        jC.a(sc_id, haveSavedState);
        jC.b(sc_id, haveSavedState);
        kC var2 = jC.d(sc_id, haveSavedState);
        jC.c(sc_id, haveSavedState);
        cC.c(sc_id);
        bC.d(sc_id);
        if (!haveSavedState) {
            var2.f();
            var2.g();
            var2.e();
        }
    }

    private ProjectFileBean getDefaultProjectFile() {
        return jC.b(sc_id).b(ProjectFileBean.DEFAULT_XML_NAME);
    }

    private void refreshFileSelector() {
        if (projectFile == null) {
            projectFile = getDefaultProjectFile();
        }

        String javaFileName = projectFile.getJavaName();
        String xmlFileName = projectFile.getXmlName();

        if (!javaFileName.isEmpty()) {
            currentJavaFileName = javaFileName;
        }

        if (viewPager.getCurrentItem() == 0) {
            if (!ProjectFileBean.DEFAULT_XML_NAME.equals(xmlFileName) && jC.b(sc_id).b(xmlFileName) == null) {
                projectFile = getDefaultProjectFile();
                xmlFileName = ProjectFileBean.DEFAULT_XML_NAME;
            }
            fileName.setText(xmlFileName);
        } else {
            if (!ProjectFileBean.DEFAULT_JAVA_NAME.equals(currentJavaFileName) && jC.b(sc_id).a(currentJavaFileName) == null) {
                projectFile = getDefaultProjectFile();
                currentJavaFileName = ProjectFileBean.DEFAULT_JAVA_NAME;
            }
            fileName.setText(currentJavaFileName);
        }
    }

    private void refreshViewTabAdapter() {
        if (viewTabAdapter != null && projectFile != null) {
            int orientation = projectFile.orientation;
            if (orientation == ProjectFileBean.ORIENTATION_PORTRAIT) {
                xmlLayoutOrientation.setImageResource(R.drawable.ic_screen_portrait_grey600_24dp);
            } else if (orientation == ProjectFileBean.ORIENTATION_LANDSCAPE) {
                xmlLayoutOrientation.setImageResource(R.drawable.ic_screen_landscape_grey600_24dp);
            } else {
                xmlLayoutOrientation.setImageResource(R.drawable.ic_screen_rotation_grey600_24dp);
            }
            viewTabAdapter.initialize(projectFile);
        }
    }

    private void refreshEventTabAdapter() {
        if (eventTabAdapter != null && projectFile != null) {
            eventTabAdapter.setCurrentActivity(projectFile);
            eventTabAdapter.refreshEvents();
        }
    }

    private void refreshComponentTabAdapter() {
        if (componentTabAdapter != null && projectFile != null) {
            componentTabAdapter.setProjectFile(projectFile);
            componentTabAdapter.refreshData();
        }
    }

    private void refresh() {
        refreshFileSelector();
        if (viewPager.getCurrentItem() == 0) {
            refreshViewTabAdapter();
        } else {
            refreshEventTabAdapter();
            refreshComponentTabAdapter();
        }
    }

    public void setTouchEventEnabled(boolean touchEventEnabled) {
        if (touchEventEnabled) {
            viewPager.enableTouchEvent();
        } else {
            viewPager.disableTouchEvent();
        }
    }

    /**
     * Shows a Snackbar indicating that a problem occurred while compiling. The user can click on "SHOW" to get to {@link CompileLogActivity}.
     *
     * @param error The error, to be later displayed as text in {@link CompileLogActivity}
     */
    private void saveCompileLog(String error) {
        new CompileErrorSaver(sc_id).writeLogsToFile(error);
    }

    private void showCompileErrorSnackbar() {
        Snackbar snackbar = Snackbar.make(coordinatorLayout, R.string.design_show_compile_log, Snackbar.LENGTH_INDEFINITE);
        snackbar.setAction(Helper.getResString(R.string.common_word_show), v -> {
            if (!UiUtils.a()) {
                snackbar.dismiss();
                Intent intent = new Intent(getApplicationContext(), CompileLogActivity.class);
                intent.putExtra("sc_id", sc_id);
                intent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
                startActivity(intent);
            }
        });
        snackbar.show();
    }

    @Override
    public void finish() {
        jC.a();
        cC.a();
        bC.a();
        setResult(RESULT_CANCELED, getIntent());
        super.finish();
    }

    private void checkForUnsavedProjectData() {
        if (jC.c(sc_id).g() || jC.b(sc_id).g() || jC.d(sc_id).q() || jC.a(sc_id).d() || jC.a(sc_id).c()) {
            askIfToRestoreOldUnsavedProjectData();
        }
    }

    /**
     * Opens the debug APK to install.
     */
    private void installBuiltApk() {
        RemoteDebugSettings settings = new RemoteDebugSettings(this);
        if (settings.isRemote(sc_id)) {
            try {
                installBuiltApk(settings.getTarget());
            } catch (IllegalArgumentException missingDevice) {
                SketchwareUtil.toast(getString(R.string.remote_debug_configure));
                toRemoteDebug();
            }
        } else installBuiltApk(null);
    }

    private void installBuiltApk(RemoteDeviceTarget runTarget) {
        if (runTarget != null) {
            if (!RemoteDebugManager.get(this).deploy(runTarget, new File(q.finalToInstallApkPath), q.packageName)) {
                SketchwareUtil.toast(getString(R.string.remote_debug_busy));
            }
            toRemoteDebug();
            return;
        }
        if (!ConfigActivity.isSettingEnabled(ConfigActivity.SETTING_ROOT_AUTO_INSTALL_PROJECTS)) {
            requestPackageInstallerInstall();
        } else {
            File apkUri = new File(q.finalToInstallApkPath);
            long length = apkUri.length();
            Shell.getShell(shell -> {
                if (shell.isRoot()) {
                    List<String> stdout = new LinkedList<>();
                    List<String> stderr = new LinkedList<>();

                    Shell.cmd("cat " + apkUri + " | pm install -S " + length).to(stdout, stderr).submit(result -> {
                        if (result.isSuccess()) {
                            SketchwareUtil.toast(Helper.getResString(R.string.design_package_installed));
                            if (ConfigActivity.isSettingEnabled(ConfigActivity.SETTING_ROOT_AUTO_OPEN_AFTER_INSTALLING)) {
                                Intent launcher = getPackageManager().getLaunchIntentForPackage(q.packageName);
                                if (launcher != null) {
                                    startActivity(launcher);
                                } else {
                                    SketchwareUtil.toastError(Helper.getResString(R.string.design_couldnt_launch_project));
                                }
                            }
                        } else {
                            String sharedErrorMessage = "Failed to install package, result code: " + result.getCode() + ". ";
                            String toastMessage = Helper.getResString(R.string.design_install_failed_result_code, result.getCode());
                            if (new ProguardHandler(sc_id).isDebugModeEnabled()) {
                                String debugLogsHint = "Logs: /Internal storage/.sketchware/debug.txt";
                                sharedErrorMessage += debugLogsHint;
                                toastMessage += " " + debugLogsHint;
                            }
                            SketchwareUtil.toastError(toastMessage, Toast.LENGTH_LONG);
                            LogUtil.e("DesignActivity", sharedErrorMessage + "stdout: " + stdout + ", stderr: " + stderr);
                        }
                    });
                } else {
                    SketchwareUtil.toastError(Helper.getResString(R.string.design_no_root_access));
                    requestPackageInstallerInstall();
                }
            });
        }
    }

    private void requestPackageInstallerInstall() {
        Intent intent = new Intent(Intent.ACTION_VIEW);
        Uri apkUri = FileProvider.getUriForFile(getApplicationContext(), getApplicationContext().getPackageName() + ".provider", new File(q.finalToInstallApkPath));
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        intent.addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        intent.setDataAndType(apkUri, "application/vnd.android.package-archive");

        startActivity(intent);

        Snackbar.make(coordinatorLayout, R.string.design_install_prompt_launched, Snackbar.LENGTH_INDEFINITE)
                .setAction(R.string.design_open_app, v -> {
                    Intent launchIntent = getPackageManager().getLaunchIntentForPackage(q.packageName);
                    if (launchIntent != null) {
                        startActivity(launchIntent);
                    } else {
                        SketchwareUtil.toast(Helper.getResString(R.string.design_app_not_installed_or_no_launcher));
                    }
                })
                .show();
    }

    public void hideViewPropertyView() {
        viewTabAdapter.a(false);
    }

    private void saveChangesAndCloseProject() {
        k();
        SaveChangesProjectCloser saveChangesProjectCloser = new SaveChangesProjectCloser(this);
        saveChangesProjectCloser.execute();
    }

    private void saveProject() {
        k();
        ProjectSaver projectSaver = new ProjectSaver(this);
        projectSaver.execute();
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        enableEdgeToEdgeNoContrast();
        super.onCreate(savedInstanceState);
        binding = DesignBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        if (!isStoragePermissionGranted()) {
            finish();
            return;
        }

        if (savedInstanceState == null) {
            sc_id = getIntent().getStringExtra("sc_id");
        } else {
            sc_id = savedInstanceState.getString("sc_id");
        }
        if (sc_id == null || sc_id.isEmpty()) {
            String fallbackId = BuildSessionManager.get().getScId();
            if (fallbackId != null && !fallbackId.isEmpty()) {
                sc_id = fallbackId;
            } else {
                finish();
                return;
            }
        }

        r = new DB(getApplicationContext(), "P1");
        t = new DB(getApplicationContext(), "P12");

        Toolbar toolbar = binding.toolbar;
        toolbar.setSubtitle(sc_id);
        setSupportActionBar(toolbar);
        toolbar.setNavigationOnClickListener(v -> getOnBackPressedDispatcher().onBackPressed());

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (drawer.isDrawerOpen(GravityCompat.END)) {
                    drawer.closeDrawer(GravityCompat.END);
                } else if (viewTabAdapter.isPropertyViewVisible()) {
                    hideViewPropertyView();
                } else {
                    if (currentTabNumber > 0) {
                        currentTabNumber--;
                        viewPager.setCurrentItem(currentTabNumber);
                    } else if (t.c("P12I2")) {
                        k();
                        saveChangesAndCloseProject();
                    } else {
                        showSaveBeforeQuittingDialog();
                    }
                }
            }
        });

        drawer = binding.drawerLayout;
        drawer.setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED);

        Insetter.builder().margin(WindowInsetsCompat.Type.navigationBars()).applyToView(binding.container);

        coordinatorLayout = binding.layoutCoordinator;
        fileName = binding.fileName;

        binding.fileNameContainer.setOnClickListener(this);

        setupProgressConsoleGesture();

        btnRun = binding.btnRun;
        btnRun.setOnClickListener(v -> {
            if (BuildSessionManager.get().isRunning()) {
                ApkBuildService.cancelBuild(this);
                return;
            }

            RemoteDeviceTarget runTarget = null;
            RemoteDebugSettings settings = new RemoteDebugSettings(this);
            if (settings.isRemote(sc_id)) {
                if (RemoteDebugManager.get(this).isBusy()) {
                    SketchwareUtil.toast(getString(R.string.remote_debug_busy));
                    return;
                }
                try {
                    runTarget = settings.getTarget();
                } catch (IllegalArgumentException missingDevice) {
                    SketchwareUtil.toast(getString(R.string.remote_debug_configure));
                    toRemoteDebug();
                    return;
                }
            }
            r.a("P1I10", true);
            ApkBuildService.startBuild(this, sc_id, q, runTarget);
        });

        btnOptions = binding.btnOptions;
        btnOptions.setOnClickListener(v -> bottomPopupMenu.show());

        bottomPopupMenu = new PopupMenu(this, btnOptions);
        bottomMenu = bottomPopupMenu.getMenu();
        bottomMenu.add(Menu.NONE, 9, Menu.NONE, getString(R.string.remote_debug_title)).setOnMenuItemClickListener(item -> {
            toRemoteDebug();
            return true;
        });
        bottomMenu.add(Menu.NONE, 1, Menu.NONE, R.string.common_word_build_settings).setOnMenuItemClickListener(item -> {
            BuildSettingsBottomSheet sheet = BuildSettingsBottomSheet.newInstance(sc_id);
            sheet.show(getSupportFragmentManager(), BuildSettingsBottomSheet.TAG);
            return true;
        });
        bottomMenu.add(Menu.NONE, 10, Menu.NONE, "Live Build Console").setOnMenuItemClickListener(item -> {
            openBuildMonitorSheet();
            return true;
        });
        bottomMenu.add(Menu.NONE, 11, Menu.NONE, "Project & APK Inspector").setOnMenuItemClickListener(item -> {
            ProjectInspectorDialog.show(this, sc_id, q);
            return true;
        });
        bottomMenu.add(Menu.NONE, 2, Menu.NONE, R.string.design_clean_temp_files).setVisible(false).setOnMenuItemClickListener(item -> {
            new Thread(() -> {
                FileUtil.deleteFile(q.projectMyscPath);
                IncrementalBuildCache.clearCache(sc_id);
                updateBottomMenu();
                runOnUiThread(() -> SketchwareUtil.toast(Helper.getResString(R.string.design_done_cleaning_temp_files)));
            }).start();
            return true;
        });
        bottomMenu.add(Menu.NONE, 3, Menu.NONE, R.string.design_show_last_compile_error).setOnMenuItemClickListener(item -> {
            new CompileErrorSaver(sc_id).showLastErrors(this);
            return true;
        });
        bottomMenu.add(Menu.NONE, 5, Menu.NONE, R.string.design_show_source_code).setOnMenuItemClickListener(item -> {
            showCurrentActivitySrcCode();
            return true;
        });
        bottomMenu.add(Menu.NONE, 4, Menu.NONE, R.string.design_install_last_built_apk).setVisible(false).setOnMenuItemClickListener(item -> {
            if (FileUtil.isExistFile(q.finalToInstallApkPath)) {
                installBuiltApk();
            } else SketchwareUtil.toast(Helper.getResString(R.string.design_apk_doesnt_exist));
            return true;
        });
        bottomMenu.add(Menu.NONE, 6, Menu.NONE, R.string.design_show_apk_signatures).setVisible(false).setOnMenuItemClickListener(item -> {
            ApkSignatures apkSignatures = new ApkSignatures(this, q.finalToInstallApkPath);
            apkSignatures.showSignaturesDialog();
            return true;
        });
        bottomMenu.add(Menu.NONE, 7, Menu.NONE, R.string.design_direct_xml_editor).setOnMenuItemClickListener(item -> {
            toViewCodeEditor();
            return true;
        });
        bottomPopupMenu.setOnDismissListener(menu -> btnOptions.setChecked(false));

        xmlLayoutOrientation = binding.imgOrientation;
        viewPager = binding.viewpager;
        viewPager.setAdapter(new ViewPagerAdapter(getSupportFragmentManager()));
        viewPager.setOffscreenPageLimit(3);
        viewPager.addOnPageChangeListener(new ViewPager.OnPageChangeListener() {

            @Override
            public void onPageScrollStateChanged(int state) {
            }

            @Override
            public void onPageScrolled(int position, float positionOffset, int positionOffsetPixels) {
            }

            @Override
            public void onPageSelected(int position) {
                if (currentTabNumber == 1) {
                    if (eventTabAdapter != null) {
                        eventTabAdapter.c();
                    }
                } else if (currentTabNumber == 2 && componentTabAdapter != null) {
                    componentTabAdapter.unselectAll();
                }
                if (position == 0) {
                    bottomMenu.findItem(7).setVisible(true);
                    if (viewTabAdapter != null) {
                        viewTabAdapter.showHidePropertyView(true);
                        xmlLayoutOrientation.setImageResource(R.drawable.ic_mtrl_screen);
                    }
                } else if (position == 1) {
                    bottomMenu.findItem(7).setVisible(false);
                    if (viewTabAdapter != null) {
                        xmlLayoutOrientation.setImageResource(R.drawable.ic_mtrl_code);
                        viewTabAdapter.showHidePropertyView(false);
                        if (eventTabAdapter != null) {
                            eventTabAdapter.refreshEvents();
                        }
                    }
                } else {
                    bottomMenu.findItem(7).setVisible(false);
                    if (viewTabAdapter != null) {
                        xmlLayoutOrientation.setImageResource(R.drawable.ic_mtrl_code);
                        viewTabAdapter.showHidePropertyView(false);
                        if (componentTabAdapter != null) {
                            componentTabAdapter.refreshData();
                        }
                    }
                }
                refresh();
                currentTabNumber = position;
                if (position != 1 && eventTabAdapter != null) {
                    eventTabAdapter.hideSearchKeyboard();
                }
                invalidateOptionsMenu();
            }
        });
        viewPager.getAdapter().notifyDataSetChanged();
        binding.tabLayout.setupWithViewPager(viewPager);

        IntentFilter filter = new IntentFilter(ApkBuildService.ACTION_CANCEL);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(buildCancelReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(buildCancelReceiver, filter);
        }
        buildCancelReceiverRegistered = true;

        fProgress = new FloatingProgressWindow();
    }

    private boolean isDebugApkExists() {
        if (q != null) {
            return FileUtil.isExistFile(q.finalToInstallApkPath);
        }
        return false;
    }

    private void updateBottomMenu() {
        if (bottomMenu != null) {
            handler.post(() -> {
                bottomMenu.findItem(2).setVisible(q != null && FileUtil.isExistFile(q.projectMyscPath));
                var isDebugApkExists = isDebugApkExists();
                bottomMenu.findItem(4).setVisible(isDebugApkExists);
                bottomMenu.findItem(6).setVisible(isDebugApkExists);
            });
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (buildCancelReceiverRegistered) {
            unregisterReceiver(buildCancelReceiver);
            buildCancelReceiverRegistered = false;
        }
        if (fProgress != null) {
            fProgress.exit();
        }
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        maybeShowFloatingBuildProgress();
    }

    private void maybeShowFloatingBuildProgress() {
        if (BuildSessionManager.get().isRunning()
                && !BuildSessionManager.get().isCanceled()
                && ConfigActivity.isSettingEnabled(ConfigActivity.SETTING_BACKGROUND_BUILDING)
                && Settings.canDrawOverlays(getApplicationContext())) {
            fProgress.start(getApplicationContext());
        }
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.design_menu, menu);
        MenuItem searchItem = menu.findItem(R.id.design_option_menu_search);
        if (searchItem != null) {
            searchItem.setVisible(currentTabNumber == 1);
        }
        return true;
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        MenuItem searchItem = menu.findItem(R.id.design_option_menu_search);
        if (searchItem != null) {
            searchItem.setVisible(currentTabNumber == 1);
            updateSearchMenuItem(searchItem);
        }
        return super.onPrepareOptionsMenu(menu);
    }

    private void updateSearchMenuItem(MenuItem item) {
        boolean expanded = eventTabAdapter != null && eventTabAdapter.isSearchBarVisible();
        item.setIcon(expanded ? R.drawable.ic_mtrl_close : R.drawable.ic_mtrl_search);
        item.setTitle(expanded ? R.string.common_word_close : R.string.logic_search_events);
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        int itemId = item.getItemId();
        if (itemId == R.id.design_actionbar_titleopen_drawer) {
            if (!drawer.isDrawerOpen(GravityCompat.END)) {
                drawer.openDrawer(GravityCompat.END);
            }
        } else if (itemId == R.id.design_option_menu_title_save_project) {
            saveProject();
        } else if (itemId == R.id.design_option_menu_search) {
            if (eventTabAdapter != null) {
                eventTabAdapter.toggleSearchBar();
                updateSearchMenuItem(item);
                invalidateOptionsMenu();
            }
            return true;
        }

        return super.onOptionsItemSelected(item);
    }

    @Override
    public void onPostCreate(Bundle savedInstanceState) {
        super.onPostCreate(savedInstanceState);
        k();

        HashMap<String, Object> projectInfo = lC.b(sc_id);
        getSupportActionBar().setTitle(MapUtils.c(projectInfo, "my_ws_name"));
        q = new yq(getApplicationContext(), wq.d(sc_id), projectInfo);

        try {
            ProjectLoader projectLoader = new ProjectLoader(this, savedInstanceState);
            projectLoader.execute();
        } catch (Exception e) {
            crashlytics.log("ProjectLoader failed");
            crashlytics.recordException(e);
        } finally {
            SystemLogPrinter.stop();
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (!isStoragePermissionGranted()) {
            finish();
            return;
        }

        long freeMegabytes = DeviceUtils.c();
        if (freeMegabytes < 100L && freeMegabytes > 0L) {
            warnAboutInsufficientStorageSpace();
        }

        if (fProgress != null) {
            fProgress.stop();
        }
    }

    @Override
    public void onSaveInstanceState(Bundle outState) {
        outState.putString("sc_id", sc_id);
        super.onSaveInstanceState(outState);
        if (!isStoragePermissionGranted()) {
            finish();
            return;
        }

        if (!B) {
            UnsavedChangesSaver unsavedChangesSaver = new UnsavedChangesSaver(this);
            unsavedChangesSaver.execute();
        }
    }

    @Override
    public void onClick(View view) {
        if (view.getId() == R.id.file_name_container) {
            if (viewPager.getCurrentItem() == 0) {
                showAvailableViews();
            } else {
                showAvailableJavaFiles();
            }
        }
    }

    /**
     * Show a dialog asking about saving the project before quitting.
     */
    private void showSaveBeforeQuittingDialog() {
        MaterialAlertDialogBuilder dialog = new MaterialAlertDialogBuilder(this);
        dialog.setTitle(R.string.design_quit_title_exit_projet);
        dialog.setIcon(R.drawable.ic_mtrl_exit);
        dialog.setMessage(R.string.design_quit_message_confirm_save);
        dialog.setPositiveButton(R.string.design_quit_button_save_and_exit, (v, which) -> {
            if (!UiUtils.a()) {
                v.dismiss();
                try {
                    saveChangesAndCloseProject();
                } catch (Exception e) {
                    crashlytics.recordException(e);
                    h();
                }
            }
        });
        dialog.setNegativeButton(R.string.common_word_exit, (v, which) -> {
            if (!UiUtils.a()) {
                v.dismiss();
                try {
                    k();
                    DiscardChangesProjectCloser discardChangesProjectCloser = new DiscardChangesProjectCloser(this);
                    discardChangesProjectCloser.execute();
                } catch (Exception e) {
                    crashlytics.recordException(e);
                    h();
                }
            }
        });
        dialog.setNeutralButton(R.string.common_word_cancel, null);
        dialog.show();
    }

    /**
     * Show a dialog warning the user about low free space.
     */
    private void warnAboutInsufficientStorageSpace() {
        MaterialAlertDialogBuilder dialog = new MaterialAlertDialogBuilder(this);
        dialog.setTitle(R.string.common_word_warning);
        dialog.setIcon(R.drawable.break_warning_96_red);
        dialog.setMessage(R.string.common_message_insufficient_storage_space);
        dialog.setPositiveButton(R.string.common_word_ok, null);
        dialog.show();
    }

    private void askIfToRestoreOldUnsavedProjectData() {
        B = true;
        MaterialAlertDialogBuilder dialog = new MaterialAlertDialogBuilder(this);
        dialog.setIcon(R.drawable.ic_mtrl_history);
        dialog.setTitle(R.string.design_restore_data_title);
        dialog.setMessage(R.string.design_restore_data_message_confirm);
        dialog.setPositiveButton(R.string.common_word_restore, (v, which) -> {
            if (!UiUtils.a()) {
                boolean g = jC.c(sc_id).g();
                boolean g2 = jC.b(sc_id).g();
                boolean q = jC.d(sc_id).q();
                boolean d = jC.a(sc_id).d();
                boolean c = jC.a(sc_id).c();
                if (g) {
                    jC.c(sc_id).h();
                }
                if (g2) {
                    jC.b(sc_id).h();
                }
                if (q) {
                    jC.d(sc_id).r();
                }
                if (d) {
                    jC.a(sc_id).h();
                }
                if (c) {
                    jC.a(sc_id).f();
                }
                if (g) {
                    jC.b(sc_id).a(jC.c(sc_id));
                    jC.a(sc_id).a(jC.c(sc_id).d());
                }
                if (g2 || g) {
                    jC.a(sc_id).a(jC.b(sc_id));
                }
                if (q) {
                    jC.a(sc_id).c(jC.d(sc_id));
                    jC.a(sc_id).a(jC.d(sc_id));
                }
                refresh();
                B = false;
                v.dismiss();
            }
        });
        dialog.setNegativeButton(R.string.common_word_no, (v, which) -> {
            B = false;
            v.dismiss();
        });
        dialog.setCancelable(false);
        dialog.show();
    }

    private void showCurrentActivitySrcCode() {
        if (projectFile == null) return;
        k();
        new Thread(() -> {
            var filename = Helper.getText(fileName);
            var code = new yq(getApplicationContext(), sc_id).getFileSrc(filename, jC.b(sc_id), jC.a(sc_id), jC.c(sc_id));
            runOnUiThread(() -> {
                if (isFinishing()) return;
                h();
                if (code.isEmpty()) {
                    SketchwareUtil.toast(Helper.getResString(R.string.design_failed_to_generate_source));
                    return;
                }
                var scheme = filename.endsWith(".xml") ? CodeViewerActivity.SCHEME_XML : CodeViewerActivity.SCHEME_JAVA;
                launchActivity(CodeViewerActivity.class, null, new Pair<>("code", code), new Pair<>("sc_id", sc_id), new Pair<>("scheme", scheme));
            });
        }).start();
    }

    private void showAvailableJavaFiles() {
        var dialog = new MaterialAlertDialogBuilder(this).create();
        dialog.setTitle(R.string.design_file_selector_title_java);
        dialog.setIcon(R.drawable.ic_mtrl_java);
        FileSelectorPopupSelectJavaBinding popupBinding = FileSelectorPopupSelectJavaBinding.inflate(getLayoutInflater());
        RecyclerView recyclerView = popupBinding.fileList;
        recyclerView.setLayoutManager(new LinearLayoutManager(getApplicationContext(), RecyclerView.VERTICAL, false));
        var adapter = new JavaFileAdapter(sc_id);
        adapter.setOnItemClickListener(projectFileBean -> {
            projectFile = projectFileBean;
            refreshFileSelector();
            refreshEventTabAdapter();
            refreshComponentTabAdapter();
            dialog.dismiss();
        });
        recyclerView.setAdapter(adapter);
        dialog.setView(popupBinding.getRoot());
        dialog.show();
    }

    private void showAvailableViews() {
        Intent intent = new Intent(getApplicationContext(), ViewSelectorActivity.class);
        intent.putExtra("sc_id", sc_id);
        intent.putExtra("current_xml", projectFile.getXmlName());
        intent.putExtra("is_custom_view", projectFile.fileType == 1 || projectFile.fileType == 2);
        changeOpenFile.launch(intent);
    }

    /**
     * Opens {@link ViewCodeEditorActivity}.
     */
    void toViewCodeEditor() {
        if (projectFile == null) return;
        k();
        new Thread(() -> {
            String filename = Helper.getText(fileName);
            // var yq = new yq(getApplicationContext(), sc_id);
            var xmlGenerator = new Ox(q.N, projectFile);
            var projectDataManager = jC.a(sc_id);
            var viewBeans = projectDataManager.d(filename);
            var viewFab = projectDataManager.h(filename);
            xmlGenerator.setExcludeAppCompat(true);
            xmlGenerator.a(eC.a(viewBeans), viewFab);
            String content = xmlGenerator.b();
            runOnUiThread(() -> {
                if (isFinishing()) return;
                h();
                launchActivity(ViewCodeEditorActivity.class, openViewCodeEditor, new Pair<>("title", filename), new Pair<>("content", content));
            });
        }).start();
    }

    /**
     * Opens {@link LogReaderActivity}.
     */
    void toLogReader() {
        Intent intent = new Intent(getApplicationContext(), LogReaderActivity.class);
        intent.putExtra(LogReaderActivity.EXTRA_REMOTE, new RemoteDebugSettings(this).isRemote(sc_id));
        intent.putExtra("package_name", q.packageName);
        intent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        intent.putExtra("sc_id", sc_id);
        startActivity(intent);
    }

    private void toRemoteDebug() {
        Intent intent = new Intent(this, RemoteDebugActivity.class);
        intent.putExtra("sc_id", sc_id);
        intent.putExtra("package_name", q.packageName);
        startActivity(intent);
    }

    /**
     * Opens {@link ManageCollectionActivity}.
     */
    void toCollectionManager() {
        launchActivity(ManageCollectionActivity.class, openCollectionManager);
    }

    /**
     * Opens {@link AndroidManifestInjection}.
     */
    void toAndroidManifestManager() {
        if (projectFile == null) return;
        launchActivity(AndroidManifestInjection.class, null, new Pair<>("file_name", currentJavaFileName));
    }

    /**
     * Opens {@link ManageAppCompatActivity}.
     */
    void toAppCompatInjectionManager() {
        if (projectFile == null) return;
        launchActivity(ManageAppCompatActivity.class, null, new Pair<>("file_name", projectFile.getXmlName()));
    }

    /**
     * Opens {@link ManageAssetsActivity}.
     */
    void toAssetManager() {
        launchActivity(ManageAssetsActivity.class, null);
    }

    /**
     * Shows a {@link CustomBlocksDialog}.
     */
    void toCustomBlocksViewer() {
        new CustomBlocksDialog().show(this, sc_id);
    }

    /**
     * Opens {@link ManageJavaActivity}.
     */
    void toJavaManager() {
        launchActivity(ManageJavaActivity.class, null, new Pair<>("pkgName", q.packageName));
    }

    /**
     * Opens {@link ManagePermissionActivity}.
     */
    void toPermissionManager() {
        launchActivity(ManagePermissionActivity.class, null);
    }

    /**
     * Opens the unified code shrinking and obfuscation screen.
     */
    void toCodeShrinkingManager() {
        launchActivity(CodeShrinkingActivity.class, null);
    }

    void toGitHubSync() {
        GitHubSyncManager.showPushDialog(this, sc_id, q);
    }

    void toMcpManager() {
        launchActivity(McpManagerActivity.class, null);
    }

    /**
     * Opens {@link ManageResourceActivity}.
     */
    void toResourceManager() {
        launchActivity(ManageResourceActivity.class, openResourcesManager);
    }

    /**
     * Opens {@link ResourcesEditorActivity}.
     */
    void toResourceEditor() {
        launchActivity(ResourcesEditorActivity.class, openResourcesManager);
    }

    /**
     * Opens {@link ManageFontActivity}.
     */
    void toFontManager() {
        launchActivity(ManageFontActivity.class, null);
    }

    /**
     * Opens {@link ManageImageActivity}.
     */
    void toImageManager() {
        launchActivity(ManageImageActivity.class, openImageManager);
    }

    /**
     * Opens {@link ManageLibraryActivity}.
     */
    void toLibraryManager() {
        launchActivity(ManageLibraryActivity.class, openLibraryManager);
    }

    /**
     * Opens {@link ManageViewActivity}.
     */
    void toViewManager() {
        launchActivity(ManageViewActivity.class, openViewManager);
    }

    /**
     * Opens {@link ManageSoundActivity}.
     */
    void toSoundManager() {
        launchActivity(ManageSoundActivity.class, null);
    }

    /**
     * Opens {@link SrcViewerActivity}.
     */
    void toSourceCodeViewer() {
        launchActivity(SrcViewerActivity.class, null, new Pair<>("current", Helper.getText(fileName)));
    }

    /**
     * Opens {@link ManageXMLCommandActivity}.
     */
    void toXMLCommandManager() {
        launchActivity(ManageXMLCommandActivity.class, null);
    }

    @SafeVarargs
    private void launchActivity(Class<? extends Activity> toLaunch, ActivityResultLauncher<Intent> optionalLauncher, Pair<String, String>... extras) {
        Intent intent = new Intent(getApplicationContext(), toLaunch);
        intent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        intent.putExtra("sc_id", sc_id);
        for (Pair<String, String> extra : extras) {
            intent.putExtra(extra.first, extra.second);
        }

        if (optionalLauncher == null) {
            startActivity(intent);
        } else {
            optionalLauncher.launch(intent);
        }
    }

    private abstract static class BaseTask {
        protected final WeakReference<DesignActivity> activityRef;

        protected BaseTask(DesignActivity activity) {
            activityRef = new WeakReference<>(activity);
        }

        protected DesignActivity getActivity() {
            return activityRef.get();
        }
    }

    private static class ProjectLoader extends BaseTask {
        private final Bundle savedInstanceState;
        private final ExecutorService executorService = Executors.newSingleThreadExecutor();

        public ProjectLoader(DesignActivity activity, Bundle savedInstanceState) {
            super(activity);
            this.savedInstanceState = savedInstanceState;
        }

        public void execute() {
            getActivity().k();
            executorService.execute(this::doInBackground);
        }

        private void doInBackground() {
            DesignActivity activity = getActivity();
            if (activity != null) {
                activity.loadProject(savedInstanceState != null);
                activity.runOnUiThread(() -> {
                    activity.updateBottomMenu();
                    activity.refresh();
                    activity.h();
                    if (savedInstanceState == null) {
                        activity.checkForUnsavedProjectData();
                    }
                });
            }
        }
    }

    private static class DiscardChangesProjectCloser extends BaseTask {
        private final ExecutorService executorService = Executors.newSingleThreadExecutor();

        public DiscardChangesProjectCloser(DesignActivity activity) {
            super(activity);
        }

        public void execute() {
            getActivity().k();
            executorService.execute(this::doInBackground);
        }

        private void doInBackground() {
            DesignActivity activity = getActivity();
            if (activity != null) {
                var sc_id = DesignActivity.sc_id;
                jC.d(sc_id).v();
                jC.d(sc_id).w();
                jC.d(sc_id).u();
                activity.runOnUiThread(() -> {
                    activity.h();
                    activity.finish();
                });
            }
        }
    }

    private static class ProjectSaver extends BaseTask {
        private final ExecutorService executorService = Executors.newSingleThreadExecutor();

        public ProjectSaver(DesignActivity activity) {
            super(activity);
        }

        public void execute() {
            getActivity().k();
            executorService.execute(this::doInBackground);
        }

        private void doInBackground() {
            DesignActivity activity = getActivity();
            if (activity != null) {
                var sc_id = DesignActivity.sc_id;
                jC.d(sc_id).a();
                jC.b(sc_id).m();
                jC.a(sc_id).j();
                jC.d(sc_id).x();
                activity.saveVersionCodeInformationToProject();
                jC.d(sc_id).f();
                jC.d(sc_id).g();
                jC.d(sc_id).e();
                activity.runOnUiThread(() -> {
                    bB.a(activity.getApplicationContext(), Helper.getResString(R.string.common_message_complete_save), bB.TOAST_NORMAL).show();
                    activity.h();
                });
            }
        }
    }

    private static class SaveChangesProjectCloser extends BaseTask {
        private final ExecutorService executorService = Executors.newSingleThreadExecutor();

        public SaveChangesProjectCloser(DesignActivity activity) {
            super(activity);
        }

        public void execute() {
            getActivity().k();
            executorService.execute(this::doInBackground);
        }

        private void doInBackground() {
            DesignActivity activity = getActivity();
            if (activity != null) {
                var sc_id = DesignActivity.sc_id;
                jC.d(sc_id).a();
                jC.b(sc_id).m();
                jC.a(sc_id).j();
                jC.d(sc_id).x();
                jC.c(sc_id).l();
                jC.d(sc_id).h();
                activity.saveVersionCodeInformationToProject();
                activity.runOnUiThread(() -> {
                    bB.a(activity.getApplicationContext(), Helper.getResString(R.string.common_message_complete_save), bB.TOAST_NORMAL).show();
                    activity.h();
                    activity.finish();
                });
            }
        }
    }

    private static class UnsavedChangesSaver extends BaseTask {
        private final ExecutorService executorService = Executors.newSingleThreadExecutor();

        public UnsavedChangesSaver(DesignActivity activity) {
            super(activity);
        }

        public void execute() {
            executorService.execute(this::doInBackground);
        }

        private void doInBackground() {
            DesignActivity activity = getActivity();
            if (activity != null) {
                eC ecInstance = jC.a(sc_id);
                synchronized (ecInstance) {
                    ecInstance.k();
                }
            }
        }
    }

    private class ViewPagerAdapter extends FragmentPagerAdapter {
        private final String[] labels;

        public ViewPagerAdapter(FragmentManager fragmentManager) {
            super(fragmentManager);
            labels = new String[]{
                    Helper.getResString(R.string.common_word_view),
                    Helper.getResString(R.string.property_group_event),
                    Helper.getResString(R.string.common_word_component)};
        }

        @Override
        public int getCount() {
            return 3;
        }

        @Override
        public CharSequence getPageTitle(int position) {
            return labels[position];
        }

        @Override
        @NonNull
        public Object instantiateItem(@NonNull ViewGroup container, int position) {
            Fragment fragment = (Fragment) super.instantiateItem(container, position);
            if (position == 0) {
                viewTabAdapter = (ViewEditorFragment) fragment;
            } else if (position == 1) {
                eventTabAdapter = (rs) fragment;
            } else {
                componentTabAdapter = (br) fragment;
            }

            return fragment;
        }

        @Override
        @NonNull
        public Fragment getItem(int position) {
            if (position == 0) {
                return new ViewEditorFragment();
            } else {
                return position == 1 ? new rs() : new br();
            }
        }
    }
}
