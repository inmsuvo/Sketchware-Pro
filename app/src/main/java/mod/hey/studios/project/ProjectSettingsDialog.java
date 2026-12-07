package mod.hey.studios.project;

import static com.besome.sketch.Config.VAR_DEFAULT_MIN_SDK_VERSION;
import static com.besome.sketch.Config.VAR_DEFAULT_TARGET_SDK_VERSION;

import android.app.Activity;
import android.view.View;

import androidx.appcompat.app.AlertDialog;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.bottomsheet.BottomSheetDialog;

import mod.hey.studios.compiler.kotlin.ComposeDependencyManager;
import pro.sketchware.databinding.DialogProjectSettingsBinding;
import pro.sketchware.utility.SketchwareUtil;

public class ProjectSettingsDialog {

    private final Activity activity;
    private final ProjectSettings settings;

    public ProjectSettingsDialog(Activity activity, String sc_id) {
        this.activity = activity;
        settings = new ProjectSettings(sc_id);
    }

    public void show() {
        BottomSheetDialog dialog = new BottomSheetDialog(activity);
        DialogProjectSettingsBinding binding = DialogProjectSettingsBinding.inflate(activity.getLayoutInflater());

        dialog.setOnShowListener(bsd -> {
            var b = (BottomSheetDialog) bsd;
            var parent = b.findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if (parent != null) {
                BottomSheetBehavior<View> behavior = BottomSheetBehavior.from(parent);
                behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
                behavior.setSkipCollapsed(true);
            }
        });

        binding.etMinimumSdkVersion.setText(settings.getValue(ProjectSettings.SETTING_MINIMUM_SDK_VERSION, String.valueOf(VAR_DEFAULT_MIN_SDK_VERSION)));
        binding.etTargetSdkVersion.setText(settings.getValue(ProjectSettings.SETTING_TARGET_SDK_VERSION, String.valueOf(VAR_DEFAULT_TARGET_SDK_VERSION)));
        binding.etApplicationClassName.setText(settings.getValue(ProjectSettings.SETTING_APPLICATION_CLASS, ".SketchApplication"));

        boolean wasComposeEnabled = settings.getValue(ProjectSettings.SETTING_ENABLE_COMPOSE, "false").equals("true");
        binding.cbEnableViewbinding.setChecked(
                settings.getValue(ProjectSettings.SETTING_ENABLE_VIEWBINDING, "false").equals("true"));
        binding.cbEnableCompose.setChecked(wasComposeEnabled);
        binding.cbRemoveOldMethods.setChecked(
                settings.getValue(ProjectSettings.SETTING_DISABLE_OLD_METHODS, "true").equals("true"));
        binding.cbUseNewMaterialComponentsAppTheme.setChecked(
                settings.getValue(ProjectSettings.SETTING_ENABLE_BRIDGELESS_THEMES, "false").equals("true"));

        binding.enableViewbinding.setOnClickListener(v -> binding.cbEnableViewbinding.performClick());
        binding.enableCompose.setOnClickListener(v -> binding.cbEnableCompose.performClick());
        binding.removeOldMethods.setOnClickListener(v -> binding.cbRemoveOldMethods.performClick());
        binding.useNewMaterialComponentsAppTheme.setOnClickListener(v -> binding.cbUseNewMaterialComponentsAppTheme.performClick());

        binding.etMinimumSdkVersion.setTag(ProjectSettings.SETTING_MINIMUM_SDK_VERSION);
        binding.etTargetSdkVersion.setTag(ProjectSettings.SETTING_TARGET_SDK_VERSION);
        binding.etApplicationClassName.setTag(ProjectSettings.SETTING_APPLICATION_CLASS);
        binding.cbEnableViewbinding.setTag(ProjectSettings.SETTING_ENABLE_VIEWBINDING);
        binding.cbEnableCompose.setTag(ProjectSettings.SETTING_ENABLE_COMPOSE);
        binding.cbRemoveOldMethods.setTag(ProjectSettings.SETTING_DISABLE_OLD_METHODS);
        binding.cbUseNewMaterialComponentsAppTheme.setTag(ProjectSettings.SETTING_ENABLE_BRIDGELESS_THEMES);

        dialog.setContentView(binding.getRoot());

        View[] preferences = {
                binding.etMinimumSdkVersion,
                binding.etTargetSdkVersion,
                binding.etApplicationClassName,
                binding.cbEnableViewbinding,
                binding.cbEnableCompose,
                binding.cbRemoveOldMethods,
                binding.cbUseNewMaterialComponentsAppTheme
        };

        binding.save.setOnClickListener(v -> {
            boolean nowComposeEnabled = binding.cbEnableCompose.isChecked();
            settings.setValues(preferences);
            dialog.dismiss();
            if (nowComposeEnabled && !ComposeDependencyManager.isComposeReady(settings.sc_id)) {
                AlertDialog progressDialog = new MaterialAlertDialogBuilder(activity)
                        .setTitle("Setting up Jetpack Compose")
                        .setMessage("Preparing Compose compiler plugin & Android libraries...")
                        .setCancelable(false)
                        .show();
                ComposeDependencyManager.setupComposeForProject(settings.sc_id, new ComposeDependencyManager.ProgressCallback() {
                    @Override
                    public void onStatus(String message) {
                        activity.runOnUiThread(() -> {
                            if (!activity.isFinishing() && progressDialog.isShowing()) {
                                progressDialog.setMessage(message);
                            }
                        });
                    }

                    @Override
                    public void onComplete(boolean success, String summary) {
                        activity.runOnUiThread(() -> {
                            if (progressDialog.isShowing()) progressDialog.dismiss();
                            if (success) SketchwareUtil.toast(summary);
                            else SketchwareUtil.toastError(summary);
                        });
                    }
                });
            }
        });
        binding.cancel.setOnClickListener(v -> dialog.dismiss());

        dialog.show();
    }
}
