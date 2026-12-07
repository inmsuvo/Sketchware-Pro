package pro.sketchware.build;

import android.animation.LayoutTransition;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.bottomsheet.BottomSheetDialogFragment;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.io.File;
import java.util.Enumeration;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import mod.jbk.build.IncrementalBuildCache;
import mod.jbk.diagnostic.CompileErrorSaver;
import pro.sketchware.R;
import pro.sketchware.core.debug.RemoteDeviceTarget;
import pro.sketchware.utility.SketchwareUtil;
import pro.sketchware.utility.ThemeUtils;

/**
 * Full-screen Live Build Console BottomSheet with smooth animations, native vector icons
 * (zero emojis), isolated console log scrolling, live per-stage millisecond timers,
 * APK size + DEX count stats, and 1-tap Install / Share / Clean Rebuild / Copy Log actions.
 */
public class BuildMonitorBottomSheet extends BottomSheetDialogFragment implements BuildSessionManager.BuildListener {

    public static final String TAG = "BuildMonitorBottomSheet";
    private static final String ARG_SC_ID = "sc_id";

    public interface HostActions {
        void onRequestInstallBuiltApk();
        void onRequestCleanRebuild();
    }

    private final Handler timerHandler = new Handler(Looper.getMainLooper());
    private final Runnable timerTick = new Runnable() {
        @Override
        public void run() {
            if (!isAdded()) return;
            updateTimerAndStats();
            updateRunningStageTimer();
            if (BuildSessionManager.get().isRunning()) {
                timerHandler.postDelayed(this, 100);
            }
        }
    };

    private String scId = "";
    private TextView statusBadge;
    private TextView timerText;
    private TextView currentStepText;
    private LinearProgressIndicator progressIndicator;
    private LinearLayout stagesContainer;
    private TextView runningStageDurationView;
    private int runningStageIndex = -1;
    private ObjectAnimator activePulseAnimator;
    private ScrollView logScrollView;
    private TextView logTextView;
    private TextView metaFooterText;
    private MaterialButton btnStop;
    private MaterialButton btnInstall;
    private MaterialButton btnShare;
    private MaterialButton btnViewError;
    private MaterialButton btnCleanRebuild;
    private MaterialButton btnCopyLog;
    private MaterialButton btnClearCache;

    private String cachedApkStatsPath = "";
    private int cachedApkDexCount = -1;

    public static BuildMonitorBottomSheet newInstance(String scId) {
        BuildMonitorBottomSheet sheet = new BuildMonitorBottomSheet();
        Bundle args = new Bundle();
        args.putString(ARG_SC_ID, scId != null ? scId : "");
        sheet.setArguments(args);
        return sheet;
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (getArguments() != null) {
            scId = getArguments().getString(ARG_SC_ID, "");
        }
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        Context ctx = requireContext();
        int pad = dp(16);

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, dp(12), pad, dp(18));
        root.setBackgroundColor(ThemeUtils.getColor(ctx, R.attr.colorSurfaceContainerLow));
        root.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Header row: Title + Status Badge + Live Timer + Close Button
        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(header);

        TextView title = new TextView(ctx);
        title.setText("Build Monitor");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(ThemeUtils.getColor(ctx, R.attr.colorOnSurface));
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        statusBadge = new TextView(ctx);
        statusBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        statusBadge.setTypeface(Typeface.DEFAULT_BOLD);
        statusBadge.setPadding(dp(10), dp(4), dp(10), dp(4));
        header.addView(statusBadge);

        timerText = new TextView(ctx);
        timerText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        timerText.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        timerText.setTextColor(ThemeUtils.getColor(ctx, R.attr.colorOnSurfaceVariant));
        timerText.setPadding(dp(10), 0, dp(4), 0);
        header.addView(timerText);

        ImageButton btnClose = new ImageButton(ctx);
        btnClose.setImageResource(R.drawable.ic_close_x_white_48dp);
        btnClose.setColorFilter(ThemeUtils.getColor(ctx, R.attr.colorOnSurfaceVariant));
        btnClose.setBackgroundColor(Color.TRANSPARENT);
        btnClose.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        btnClose.setPadding(dp(6), dp(6), dp(6), dp(6));
        btnClose.setContentDescription("Close");
        btnClose.setOnClickListener(v -> dismiss());
        header.addView(btnClose, new LinearLayout.LayoutParams(dp(34), dp(34)));

        // Current step text + Progress bar
        currentStepText = new TextView(ctx);
        currentStepText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        currentStepText.setTextColor(ThemeUtils.getColor(ctx, R.attr.colorOnSurfaceVariant));
        currentStepText.setPadding(0, dp(8), 0, dp(6));
        root.addView(currentStepText);

        progressIndicator = new LinearProgressIndicator(ctx);
        progressIndicator.setMax(100);
        LinearLayout.LayoutParams progLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        progLp.bottomMargin = dp(12);
        root.addView(progressIndicator, progLp);

        // 8-Stage Pipeline Card with smooth LayoutTransition
        stagesContainer = new LinearLayout(ctx);
        stagesContainer.setOrientation(LinearLayout.VERTICAL);
        stagesContainer.setPadding(dp(12), dp(10), dp(12), dp(10));
        stagesContainer.setLayoutTransition(new LayoutTransition());
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setCornerRadius(dp(14));
        cardBg.setColor(ThemeUtils.getColor(ctx, R.attr.colorSurfaceContainer));
        stagesContainer.setBackground(cardBg);
        LinearLayout.LayoutParams stagesLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stagesLp.bottomMargin = dp(12);
        root.addView(stagesContainer, stagesLp);

        // Live Console Terminal Box — fills remaining vertical space & blocks BottomSheet drag while scrolling
        logScrollView = new ScrollView(ctx);
        GradientDrawable termBg = new GradientDrawable();
        termBg.setCornerRadius(dp(12));
        termBg.setColor(Color.parseColor("#0D1117"));
        logScrollView.setBackground(termBg);
        logScrollView.setPadding(dp(12), dp(10), dp(12), dp(10));
        logScrollView.setVerticalScrollBarEnabled(true);
        logScrollView.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
                v.getParent().requestDisallowInterceptTouchEvent(true);
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                v.getParent().requestDisallowInterceptTouchEvent(false);
            }
            return false;
        });
        LinearLayout.LayoutParams logLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        logLp.bottomMargin = dp(10);
        root.addView(logScrollView, logLp);

        logTextView = new TextView(ctx);
        logTextView.setTypeface(Typeface.MONOSPACE);
        logTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        logTextView.setTextColor(Color.parseColor("#E6EDF3"));
        logTextView.setLineSpacing(dp(2), 1.0f);
        logTextView.setTextIsSelectable(true);
        logScrollView.addView(logTextView);

        // Meta Footer (APK size + DEX count + Cache size)
        metaFooterText = new TextView(ctx);
        metaFooterText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        metaFooterText.setTextColor(ThemeUtils.getColor(ctx, R.attr.colorOnSurfaceVariant));
        metaFooterText.setPadding(dp(2), 0, dp(2), dp(10));
        root.addView(metaFooterText);

        // Row 1: Stop / Install / Share / View Error
        LinearLayout row1 = new LinearLayout(ctx);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(row1);

        btnStop = makeActionButton(ctx, "Stop Build", true);
        btnStop.setOnClickListener(v -> ApkBuildService.cancelBuild(requireContext()));
        row1.addView(btnStop, weightLp(dp(6)));

        btnInstall = makeActionButton(ctx, "Install APK", false);
        btnInstall.setOnClickListener(v -> {
            if (getActivity() instanceof HostActions) {
                ((HostActions) getActivity()).onRequestInstallBuiltApk();
            }
            dismiss();
        });
        row1.addView(btnInstall, weightLp(dp(6)));

        btnShare = makeActionButton(ctx, "Share APK", false);
        btnShare.setOnClickListener(v -> shareBuiltApk());
        row1.addView(btnShare, weightLp(dp(6)));

        btnViewError = makeActionButton(ctx, "Full Error", true);
        btnViewError.setOnClickListener(v -> {
            String targetScId = !scId.isEmpty() ? scId : BuildSessionManager.get().getScId();
            new CompileErrorSaver(targetScId).showLastErrors(requireContext());
        });
        row1.addView(btnViewError, weightLp(0));

        // Row 2: Clean & Rebuild / Copy Log / Clear Cache
        LinearLayout row2 = new LinearLayout(ctx);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams r2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        r2Lp.topMargin = dp(6);
        root.addView(row2, r2Lp);

        btnCleanRebuild = makeActionButton(ctx, "Clean Rebuild", false);
        btnCleanRebuild.setOnClickListener(v -> {
            if (getActivity() instanceof HostActions) {
                ((HostActions) getActivity()).onRequestCleanRebuild();
            }
        });
        row2.addView(btnCleanRebuild, weightLp(dp(6)));

        btnCopyLog = makeActionButton(ctx, "Copy Log", false);
        btnCopyLog.setOnClickListener(v -> copyLogs());
        row2.addView(btnCopyLog, weightLp(dp(6)));

        btnClearCache = makeActionButton(ctx, "Clear Cache", false);
        btnClearCache.setOnClickListener(v -> clearCache());
        row2.addView(btnClearCache, weightLp(0));

        return root;
    }

    @Override
    public void onStart() {
        super.onStart();
        if (getDialog() instanceof BottomSheetDialog) {
            BottomSheetDialog dialog = (BottomSheetDialog) getDialog();
            FrameLayout bottomSheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if (bottomSheet != null) {
                ViewGroup.LayoutParams lp = bottomSheet.getLayoutParams();
                lp.height = ViewGroup.LayoutParams.MATCH_PARENT;
                bottomSheet.setLayoutParams(lp);
                BottomSheetBehavior<FrameLayout> behavior = BottomSheetBehavior.from(bottomSheet);
                behavior.setSkipCollapsed(true);
                behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
            }
        }
        BuildSessionManager.get().addListener(this);
        renderAll();
        if (BuildSessionManager.get().isRunning()) {
            timerHandler.post(timerTick);
        }
    }

    @Override
    public void onStop() {
        super.onStop();
        timerHandler.removeCallbacks(timerTick);
        if (activePulseAnimator != null) {
            activePulseAnimator.cancel();
            activePulseAnimator = null;
        }
        BuildSessionManager.get().removeListener(this);
    }

    @Override
    public void onStateChanged(BuildSessionManager session) {
        if (!isAdded()) return;
        renderAll();
        if (session.isRunning()) {
            timerHandler.removeCallbacks(timerTick);
            timerHandler.post(timerTick);
        }
    }

    @Override
    public void onProgressUpdated(BuildSessionManager session, String message, int step) {
        if (!isAdded()) return;
        currentStepText.setText(message);
        if (step < 0) {
            progressIndicator.setIndeterminate(true);
        } else {
            progressIndicator.setIndeterminate(false);
            progressIndicator.setProgress((step * 100) / 20, true);
        }
        renderLogs(session);
    }

    @Override
    public void onLogAdded(BuildSessionManager session, BuildSessionManager.LogEntry entry) {
        if (!isAdded()) return;
        renderLogs(session);
    }

    @Override
    public void onBuildSuccess(BuildSessionManager session, String apkPath, RemoteDeviceTarget target) {
        if (isAdded()) renderAll();
    }

    @Override
    public void onBuildFailed(BuildSessionManager session, String errorLog, mod.jbk.diagnostic.MissingFileException missingFile) {
        if (isAdded()) renderAll();
    }

    @Override
    public void onBuildCanceled(BuildSessionManager session) {
        if (isAdded()) renderAll();
    }

    private void renderAll() {
        BuildSessionManager session = BuildSessionManager.get();
        BuildSessionManager.State st = session.getState();

        int bgColor;
        switch (st) {
            case RUNNING:
                bgColor = Color.parseColor("#2563EB");
                break;
            case SUCCESS:
                bgColor = Color.parseColor("#16A34A");
                break;
            case FAILED:
                bgColor = Color.parseColor("#DC2626");
                break;
            case CANCELED:
                bgColor = Color.parseColor("#D97706");
                break;
            default:
                bgColor = Color.parseColor("#475569");
                break;
        }
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setCornerRadius(dp(99));
        badgeBg.setColor(bgColor);
        statusBadge.setBackground(badgeBg);
        statusBadge.setTextColor(Color.WHITE);
        statusBadge.setText(st.name());

        currentStepText.setText(session.getCurrentMessage().isEmpty() ? "Ready to build" : session.getCurrentMessage());
        int step = session.getCurrentStep();
        progressIndicator.setIndeterminate(st == BuildSessionManager.State.RUNNING && step < 0);
        if (step >= 0) {
            progressIndicator.setProgress(Math.min(100, (step * 100) / 20), true);
        }

        renderStages(session);
        renderLogs(session);
        updateTimerAndStats();

        boolean running = st == BuildSessionManager.State.RUNNING;
        boolean failed = st == BuildSessionManager.State.FAILED;
        boolean hasApk = !session.getApkPath().isEmpty() && new File(session.getApkPath()).exists();

        btnStop.setVisibility(running ? View.VISIBLE : View.GONE);
        btnInstall.setVisibility(!running && hasApk ? View.VISIBLE : View.GONE);
        btnShare.setVisibility(!running && hasApk ? View.VISIBLE : View.GONE);
        btnViewError.setVisibility(!running && failed ? View.VISIBLE : View.GONE);
        btnCleanRebuild.setEnabled(!running);
        btnClearCache.setEnabled(!running);
    }

    private void renderStages(BuildSessionManager session) {
        Context ctx = getContext();
        if (ctx == null) return;
        if (activePulseAnimator != null) {
            activePulseAnimator.cancel();
            activePulseAnimator = null;
        }
        stagesContainer.removeAllViews();
        runningStageDurationView = null;
        runningStageIndex = -1;

        for (BuildSessionManager.StageInfo s : session.getStages()) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(4), 0, dp(4));

            ImageView iconView = new ImageView(ctx);
            iconView.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(16), dp(16));
            iconLp.setMarginEnd(dp(10));

            switch (s.status) {
                case DONE:
                    iconView.setImageResource(R.drawable.ic_check_24);
                    iconView.setColorFilter(Color.parseColor("#16A34A"));
                    break;
                case CACHED:
                    iconView.setImageResource(R.drawable.flash_on_96);
                    iconView.setColorFilter(Color.parseColor("#0D9488"));
                    break;
                case RUNNING:
                    iconView.setImageResource(R.drawable.ic_mtrl_run);
                    iconView.setColorFilter(Color.parseColor("#2563EB"));
                    activePulseAnimator = ObjectAnimator.ofFloat(iconView, View.ALPHA, 1f, 0.3f);
                    activePulseAnimator.setDuration(550);
                    activePulseAnimator.setRepeatMode(ValueAnimator.REVERSE);
                    activePulseAnimator.setRepeatCount(ValueAnimator.INFINITE);
                    activePulseAnimator.start();
                    break;
                case FAILED:
                    iconView.setImageResource(R.drawable.ic_close_x_white_48dp);
                    iconView.setColorFilter(Color.parseColor("#DC2626"));
                    break;
                default:
                    GradientDrawable ring = new GradientDrawable();
                    ring.setShape(GradientDrawable.OVAL);
                    ring.setStroke(dp(2), ThemeUtils.getColor(ctx, R.attr.colorOutline));
                    ring.setColor(Color.TRANSPARENT);
                    iconView.setImageDrawable(ring);
                    break;
            }
            row.addView(iconView, iconLp);

            TextView name = new TextView(ctx);
            name.setText(s.name);
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            name.setTextColor(s.status == BuildSessionManager.StageStatus.RUNNING
                    ? ThemeUtils.getColor(ctx, R.attr.colorPrimary)
                    : ThemeUtils.getColor(ctx, R.attr.colorOnSurface));
            if (s.status == BuildSessionManager.StageStatus.RUNNING) {
                name.setTypeface(Typeface.DEFAULT_BOLD);
            }
            row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView dur = new TextView(ctx);
            dur.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            dur.setTypeface(Typeface.MONOSPACE);
            if (s.status == BuildSessionManager.StageStatus.CACHED) {
                dur.setText("CACHED • " + BuildSessionManager.formatDuration(s.durationMs));
                dur.setTextColor(Color.parseColor("#0D9488"));
            } else if (s.status == BuildSessionManager.StageStatus.RUNNING && s.startMs > 0) {
                dur.setText(BuildSessionManager.formatDuration(Math.max(1L, System.currentTimeMillis() - s.startMs)));
                dur.setTextColor(Color.parseColor("#2563EB"));
                runningStageDurationView = dur;
                runningStageIndex = s.index;
            } else if (s.durationMs > 0) {
                dur.setText(BuildSessionManager.formatDuration(s.durationMs));
                dur.setTextColor(ThemeUtils.getColor(ctx, R.attr.colorOnSurfaceVariant));
            } else {
                dur.setText("--");
                dur.setTextColor(ThemeUtils.getColor(ctx, R.attr.colorOutline));
            }
            row.addView(dur);
            stagesContainer.addView(row);
        }
    }

    private void updateRunningStageTimer() {
        if (runningStageDurationView == null || runningStageIndex < 0) return;
        BuildSessionManager.StageInfo[] stages = BuildSessionManager.get().getStages();
        if (runningStageIndex < stages.length) {
            BuildSessionManager.StageInfo s = stages[runningStageIndex];
            if (s.status == BuildSessionManager.StageStatus.RUNNING && s.startMs > 0) {
                runningStageDurationView.setText(
                        BuildSessionManager.formatDuration(Math.max(1L, System.currentTimeMillis() - s.startMs)));
            }
        }
    }

    private void renderLogs(BuildSessionManager session) {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        for (BuildSessionManager.LogEntry e : session.getLogsSnapshot()) {
            int start = sb.length();
            sb.append("[").append(BuildSessionManager.formatTimestamp(e.elapsedMs)).append("] ");
            sb.setSpan(new ForegroundColorSpan(Color.parseColor("#6E7681")), start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);

            int msgStart = sb.length();
            sb.append(e.message).append("\n");
            int color;
            switch (e.level) {
                case CACHE:
                    color = Color.parseColor("#3FB950");
                    break;
                case SUCCESS:
                    color = Color.parseColor("#58A6FF");
                    break;
                case ERROR:
                    color = Color.parseColor("#F85149");
                    break;
                default:
                    color = Color.parseColor("#E6EDF3");
                    break;
            }
            sb.setSpan(new ForegroundColorSpan(color), msgStart, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        if (sb.length() == 0) {
            sb.append("No build logs yet. Tap Run to start a build.");
        }
        logTextView.setText(sb);
        logScrollView.post(() -> logScrollView.fullScroll(View.FOCUS_DOWN));
    }

    private void updateTimerAndStats() {
        if (!isAdded()) return;
        BuildSessionManager session = BuildSessionManager.get();
        timerText.setText(BuildSessionManager.formatTimestamp(session.getElapsedMs()));
        String targetScId = !scId.isEmpty() ? scId : session.getScId();
        long cacheBytes = IncrementalBuildCache.getCacheSizeBytes(targetScId);

        StringBuilder meta = new StringBuilder();
        if (session.getApkSizeBytes() > 0 && !session.getApkPath().isEmpty()) {
            int dexCount = countDexFilesInApk(session.getApkPath());
            meta.append("APK: ").append(BuildSessionManager.formatSize(session.getApkSizeBytes()));
            if (dexCount > 0) {
                meta.append(" (").append(dexCount).append(" DEX)");
            }
            meta.append("  •  ");
        }
        meta.append("Cache: ").append(BuildSessionManager.formatSize(cacheBytes));
        java.util.List<BuildSessionManager.HistoryEntry> hist = session.getHistorySnapshot();
        if (!hist.isEmpty()) {
            meta.append("\nRecent: ");
            for (int i = 0; i < Math.min(3, hist.size()); i++) {
                BuildSessionManager.HistoryEntry h = hist.get(i);
                if (i > 0) meta.append("  |  ");
                meta.append(h.state == BuildSessionManager.State.SUCCESS ? "OK " : "FAIL ")
                        .append(BuildSessionManager.formatDuration(h.durationMs));
                if (h.cachedStages > 0) meta.append(" (").append(h.cachedStages).append(" cached)");
            }
        }
        metaFooterText.setText(meta.toString());
    }

    private int countDexFilesInApk(String apkPath) {
        if (apkPath.equals(cachedApkStatsPath) && cachedApkDexCount >= 0) {
            return cachedApkDexCount;
        }
        File f = new File(apkPath);
        if (!f.exists()) return 0;
        int count = 0;
        try (ZipFile zf = new ZipFile(f)) {
            Enumeration<? extends ZipEntry> entries = zf.entries();
            while (entries.hasMoreElements()) {
                String name = entries.nextElement().getName();
                if (name.startsWith("classes") && name.endsWith(".dex") && !name.contains("/")) {
                    count++;
                }
            }
            cachedApkStatsPath = apkPath;
            cachedApkDexCount = count;
        } catch (Exception ignored) {
            return 0;
        }
        return count;
    }

    private void shareBuiltApk() {
        BuildSessionManager session = BuildSessionManager.get();
        File apk = new File(session.getApkPath());
        if (!apk.exists()) {
            SketchwareUtil.toastError("Built APK not found.");
            return;
        }
        try {
            Context ctx = requireContext();
            Uri uri = FileProvider.getUriForFile(ctx, ctx.getPackageName() + ".provider", apk);
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("application/vnd.android.package-archive");
            share.putExtra(Intent.EXTRA_STREAM, uri);
            share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(share, "Share APK"));
        } catch (Exception e) {
            SketchwareUtil.toastError("Share failed: " + e.getMessage());
        }
    }

    private void copyLogs() {
        Context ctx = requireContext();
        ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("Build Log", BuildSessionManager.get().getFormattedReport()));
            SketchwareUtil.toast("Build report copied to clipboard");
        }
    }

    private void clearCache() {
        String targetScId = !scId.isEmpty() ? scId : BuildSessionManager.get().getScId();
        long freed = IncrementalBuildCache.clearCache(targetScId);
        SketchwareUtil.toast("Cleared " + BuildSessionManager.formatSize(freed) + " build cache");
        updateTimerAndStats();
    }

    private MaterialButton makeActionButton(Context ctx, String label, boolean errorStyle) {
        MaterialButton btn = new MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
        btn.setText(label);
        btn.setAllCaps(false);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        btn.setPadding(dp(6), dp(4), dp(6), dp(4));
        if (errorStyle) {
            btn.setTextColor(Color.parseColor("#DC2626"));
        }
        return btn;
    }

    private LinearLayout.LayoutParams weightLp(int endMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMarginEnd(endMargin);
        return lp;
    }

    private int dp(int v) {
        return Math.round(v * requireContext().getResources().getDisplayMetrics().density);
    }
}
