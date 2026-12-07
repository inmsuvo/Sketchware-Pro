package pro.sketchware.git;

import android.app.Activity;
import android.content.Context;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.gson.Gson;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import a.a.a.wq;
import mod.hey.studios.project.ProjectSettings;
import mod.hey.studios.project.backup.BackupFactory;
import mod.hilal.saif.android_manifest.AndroidManifestInjector;
import pro.sketchware.utility.FileUtil;
import pro.sketchware.utility.SketchwareUtil;

/**
 * Imports any standard Android Studio Gradle project (.zip) or clones a GitHub repository
 * directly into a runnable Sketchware Pro project (Java, Kotlin, Jetpack Compose, XML,
 * Resources, Assets, and AndroidManifest.xml).
 */
public final class AndroidStudioProjectImporter {

    public interface ImportCallback {
        void onImportSuccess(String scId, String projectName);
        void onImportError(String errorMessage);
    }

    private AndroidStudioProjectImporter() {
    }

    public static void showGitCloneDialog(Activity activity, ImportCallback callback) {
        if (activity == null || activity.isFinishing()) return;

        int pad = dp(activity, 18);
        LinearLayout layout = new LinearLayout(activity);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(pad, dp(activity, 8), pad, 0);

        TextView hint = new TextView(activity);
        hint.setText("Enter a GitHub repository URL (e.g. https://github.com/user/MyApp) or user/repo");
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        hint.setPadding(0, 0, 0, dp(activity, 8));
        layout.addView(hint);

        EditText etUrl = new EditText(activity);
        etUrl.setHint("https://github.com/owner/repo");
        etUrl.setSingleLine(true);
        layout.addView(etUrl);

        EditText etBranch = new EditText(activity);
        etBranch.setHint("Branch (optional, auto-detects main/master)");
        etBranch.setSingleLine(true);
        layout.addView(etBranch);

        EditText etToken = new EditText(activity);
        etToken.setHint("GitHub Token (optional, for private repos)");
        etToken.setSingleLine(true);
        etToken.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        String savedToken = activity.getSharedPreferences("sw_github_sync", Context.MODE_PRIVATE)
                .getString("pat", "");
        if (!savedToken.isEmpty()) etToken.setText(savedToken);
        layout.addView(etToken);

        new MaterialAlertDialogBuilder(activity)
                .setTitle("Clone from GitHub")
                .setView(layout)
                .setPositiveButton("Clone & Import", (d, w) -> {
                    String rawUrl = etUrl.getText().toString().trim();
                    String branch = etBranch.getText().toString().trim();
                    String token = etToken.getText().toString().trim();
                    if (rawUrl.isEmpty()) {
                        SketchwareUtil.toastError("Enter a repository URL");
                        return;
                    }
                    if (!token.isEmpty()) {
                        activity.getSharedPreferences("sw_github_sync", Context.MODE_PRIVATE)
                                .edit().putString("pat", token).apply();
                    }
                    cloneFromGitHub(activity, rawUrl, branch, token, callback);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    public static void cloneFromGitHub(
            Activity activity,
            String repoUrlOrSlug,
            String branch,
            String token,
            ImportCallback callback
    ) {
        AlertDialog progressDlg = new MaterialAlertDialogBuilder(activity)
                .setTitle("Cloning Repository")
                .setMessage("Downloading repository archive from GitHub...")
                .setCancelable(false)
                .show();

        new Thread(() -> {
            File tempZip = null;
            try {
                String slug = parseGitHubSlug(repoUrlOrSlug);
                if (slug == null) {
                    throw new IllegalArgumentException("Invalid GitHub URL or owner/repo: " + repoUrlOrSlug);
                }

                List<String> branchesToTry = new ArrayList<>();
                if (branch != null && !branch.isEmpty()) {
                    branchesToTry.add(branch);
                } else {
                    branchesToTry.add("main");
                    branchesToTry.add("master");
                }

                tempZip = new File(activity.getCacheDir(), "gh_clone_" + System.currentTimeMillis() + ".zip");
                boolean downloaded = false;
                String lastErr = "";

                for (String br : branchesToTry) {
                    String apiZipUrl = "https://api.github.com/repos/" + slug + "/zipball/" + br;
                    String codeloadUrl = "https://codeload.github.com/" + slug + "/zip/refs/heads/" + br;
                    String targetUrl = (token != null && !token.isEmpty()) ? apiZipUrl : codeloadUrl;

                    HttpURLConnection conn = (HttpURLConnection) new URL(targetUrl).openConnection();
                    conn.setConnectTimeout(20000);
                    conn.setReadTimeout(60000);
                    conn.setInstanceFollowRedirects(true);
                    conn.setRequestProperty("User-Agent", "SketchwarePro-GitImporter/1.0");
                    if (token != null && !token.isEmpty()) {
                        conn.setRequestProperty("Authorization", "Bearer " + token);
                        conn.setRequestProperty("Accept", "application/vnd.github+json");
                    }

                    int code = conn.getResponseCode();
                    if (code >= 200 && code < 300) {
                        try (InputStream in = conn.getInputStream();
                             FileOutputStream fos = new FileOutputStream(tempZip)) {
                            byte[] buf = new byte[16384];
                            int n;
                            while ((n = in.read(buf)) > 0) {
                                fos.write(buf, 0, n);
                            }
                        }
                        downloaded = true;
                        break;
                    } else {
                        lastErr = "HTTP " + code + " (" + br + ")";
                    }
                }

                if (!downloaded || !tempZip.exists() || tempZip.length() == 0) {
                    throw new IllegalStateException("Failed to download repo: " + lastErr);
                }

                String repoName = slug.contains("/") ? slug.substring(slug.indexOf('/') + 1) : slug;
                Result res = importZipInternal(activity, tempZip, repoName);

                new Handler(Looper.getMainLooper()).post(() -> {
                    if (!activity.isFinishing() && progressDlg.isShowing()) progressDlg.dismiss();
                    if (callback != null) callback.onImportSuccess(res.scId, res.projectName);
                });
            } catch (Exception e) {
                new Handler(Looper.getMainLooper()).post(() -> {
                    if (!activity.isFinishing() && progressDlg.isShowing()) progressDlg.dismiss();
                    if (callback != null) callback.onImportError(e.getMessage());
                });
            } finally {
                if (tempZip != null && tempZip.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    tempZip.delete();
                }
            }
        }).start();
    }

    public static void importZipWithDialog(Activity activity, File zipFile, ImportCallback callback) {
        if (activity == null || zipFile == null || !zipFile.exists()) return;
        AlertDialog progressDlg = new MaterialAlertDialogBuilder(activity)
                .setTitle("Importing Android Studio Project")
                .setMessage("Extracting sources, resources, and manifest...")
                .setCancelable(false)
                .show();

        new Thread(() -> {
            try {
                String fallbackName = FileUtil.getFileNameNoExtension(zipFile.getName());
                Result res = importZipInternal(activity, zipFile, fallbackName);
                new Handler(Looper.getMainLooper()).post(() -> {
                    if (!activity.isFinishing() && progressDlg.isShowing()) progressDlg.dismiss();
                    if (callback != null) callback.onImportSuccess(res.scId, res.projectName);
                });
            } catch (Exception e) {
                new Handler(Looper.getMainLooper()).post(() -> {
                    if (!activity.isFinishing() && progressDlg.isShowing()) progressDlg.dismiss();
                    if (callback != null) callback.onImportError(e.getMessage());
                });
            }
        }).start();
    }

    private static final class Result {
        final String scId;
        final String projectName;

        Result(String scId, String projectName) {
            this.scId = scId;
            this.projectName = projectName;
        }
    }

    private static Result importZipInternal(Context context, File zipFile, String fallbackName) throws Exception {
        File staging = new File(context.getCacheDir(), "as_import_" + System.currentTimeMillis());
        if (staging.exists()) FileUtil.deleteFile(staging.getAbsolutePath());
        staging.mkdirs();

        try {
            // 1. Unzip safely with zip-slip protection
            String canonicalBase = staging.getCanonicalPath() + File.separator;
            try (ZipInputStream zis = new ZipInputStream(new FileInputStream(zipFile))) {
                byte[] buf = new byte[16384];
                ZipEntry entry;
                while ((entry = zis.getNextEntry()) != null) {
                    String name = entry.getName().replace('\\', '/');
                    if (name.isEmpty() || name.contains("..")) {
                        zis.closeEntry();
                        continue;
                    }
                    File out = new File(staging, name);
                    if (!out.getCanonicalPath().startsWith(canonicalBase)) {
                        zis.closeEntry();
                        continue;
                    }
                    if (entry.isDirectory()) {
                        out.mkdirs();
                    } else {
                        File parent = out.getParentFile();
                        if (parent != null && !parent.exists()) parent.mkdirs();
                        try (FileOutputStream fos = new FileOutputStream(out)) {
                            int n;
                            while ((n = zis.read(buf)) > 0) {
                                fos.write(buf, 0, n);
                            }
                        }
                    }
                    zis.closeEntry();
                }
            }

            // 2. Locate src/main directory (supports app/src/main, <repo>/app/src/main, src/main)
            File srcMain = findSrcMain(staging);
            if (srcMain == null) {
                throw new IllegalStateException("No Android module (src/main/) found in archive.");
            }
            File moduleDir = srcMain.getParentFile() != null ? srcMain.getParentFile().getParentFile() : staging;

            // 3. Parse AndroidManifest.xml + build.gradle(.kts)
            File manifestFile = new File(srcMain, "AndroidManifest.xml");
            String manifestText = manifestFile.exists() ? FileUtil.readFile(manifestFile.getAbsolutePath()) : "";

            File gradleGroovy = moduleDir != null ? new File(moduleDir, "build.gradle") : null;
            File gradleKts = moduleDir != null ? new File(moduleDir, "build.gradle.kts") : null;
            String gradleText = "";
            if (gradleGroovy != null && gradleGroovy.exists()) {
                gradleText = FileUtil.readFile(gradleGroovy.getAbsolutePath());
            } else if (gradleKts != null && gradleKts.exists()) {
                gradleText = FileUtil.readFile(gradleKts.getAbsolutePath());
            }

            String pkg = extractRegex(gradleText, "applicationId\\s*=\\s*[\"']([^\"']+)[\"']");
            if (pkg.isEmpty()) pkg = extractRegex(gradleText, "applicationId\\s+[\"']([^\"']+)[\"']");
            if (pkg.isEmpty()) pkg = extractRegex(gradleText, "namespace\\s*=\\s*[\"']([^\"']+)[\"']");
            if (pkg.isEmpty()) pkg = extractRegex(gradleText, "namespace\\s+[\"']([^\"']+)[\"']");
            if (pkg.isEmpty()) pkg = extractRegex(manifestText, "package\\s*=\\s*[\"']([^\"']+)[\"']");
            if (pkg.isEmpty()) pkg = "com.imported." + sanitizePkgPart(fallbackName);

            String appName = extractRegex(manifestText, "android:label\\s*=\\s*[\"']([^\"'@]+)[\"']");
            if (appName.isEmpty()) {
                // Try strings.xml app_name
                File stringsXml = new File(srcMain, "res/values/strings.xml");
                if (stringsXml.exists()) {
                    appName = extractRegex(FileUtil.readFile(stringsXml.getAbsolutePath()),
                            "<string[^>]*name=[\"']app_name[\"'][^>]*>([^<]+)</string>");
                }
            }
            if (appName.isEmpty()) appName = fallbackName.replaceAll("[-_]+", " ").trim();
            if (appName.isEmpty()) appName = "Imported App";

            String minSdk = extractRegex(gradleText, "minSdk(?:Version)?\\s*(?:=|\\s)\\s*(\\d+)");
            if (minSdk.isEmpty()) minSdk = "24";
            String targetSdk = extractRegex(gradleText, "targetSdk(?:Version)?\\s*(?:=|\\s)\\s*(\\d+)");
            if (targetSdk.isEmpty()) targetSdk = "34";
            String verCode = extractRegex(gradleText, "versionCode\\s*(?:=|\\s)\\s*(\\d+)");
            if (verCode.isEmpty()) verCode = "1";
            String verName = extractRegex(gradleText, "versionName\\s*(?:=|\\s)\\s*[\"']([^\"']+)[\"']");
            if (verName.isEmpty()) verName = "1.0";

            // 4. Allocate new Sketchware scId & initialize data/ + mysc/list/
            String scId = BackupFactory.getNewScId();
            File baseExt = Environment.getExternalStorageDirectory();
            File myscDir = new File(baseExt, ".sketchware/mysc/list/" + scId);
            File dataDir = new File(baseExt, ".sketchware/data/" + scId);
            File filesDir = new File(dataDir, "files");
            File javaDestRoot = new File(filesDir, "java");
            File resDestRoot = new File(filesDir, "resource");
            File assetsDestRoot = new File(filesDir, "assets");
            myscDir.mkdirs();
            javaDestRoot.mkdirs();
            resDestRoot.mkdirs();
            assetsDestRoot.mkdirs();

            // Write encrypted Sketchware project metadata
            HashMap<String, Object> projMeta = new HashMap<>();
            projMeta.put("sc_id", scId);
            projMeta.put("my_app_name", appName);
            projMeta.put("my_ws_name", appName);
            projMeta.put("my_sc_pkg_name", pkg);
            projMeta.put("sc_ver_code", verCode);
            projMeta.put("sc_ver_name", verName);
            projMeta.put("sketchware_ver", "1");
            projMeta.put("color_primary", "#FF3F51B5");
            projMeta.put("color_primary_dark", "#FF303F9F");
            projMeta.put("color_accent", "#FFFF4081");
            projMeta.put("color_control_highlight", "#20000000");
            projMeta.put("color_control_normal", "#FF57708A");
            projMeta.put("my_sc_reg_dt", String.valueOf(System.currentTimeMillis()));
            projMeta.put("custom_icon", false);
            writeEncrypted(new File(myscDir, "project"), new Gson().toJson(projMeta));

            // 5. Copy Java + Kotlin sources into files/java/
            boolean hasKotlin = false;
            boolean hasCompose = gradleText.toLowerCase(Locale.US).contains("compose");
            for (String srcDirName : new String[]{"java", "kotlin"}) {
                File srcDir = new File(srcMain, srcDirName);
                if (srcDir.isDirectory()) {
                    boolean[] flags = copySources(srcDir, javaDestRoot);
                    if (flags[0]) hasKotlin = true;
                    if (flags[1]) hasCompose = true;
                }
            }

            // 6. Copy res/ and assets/
            File srcRes = new File(srcMain, "res");
            if (srcRes.isDirectory()) {
                copyDir(srcRes, resDestRoot);
            }
            File srcAssets = new File(srcMain, "assets");
            if (srcAssets.isDirectory()) {
                copyDir(srcAssets, assetsDestRoot);
            }

            // 7. Save custom AndroidManifest.xml into AndroidManifestInjector if present
            if (!manifestText.isEmpty()) {
                if (!manifestText.contains("package=\"") && !pkg.isEmpty()) {
                    manifestText = manifestText.replaceFirst("<manifest", "<manifest package=\"" + pkg + "\"");
                }
                File customManifest = new File(dataDir, "AndroidManifest.xml");
                FileUtil.writeFile(customManifest.getAbsolutePath(), manifestText);
                // Also ensure direct manifest edit flag is readable
                AndroidManifestInjector.getAppAttrs(scId);
            }

            // 8. Initialize minimal empty Sketchware data files so DesignActivity opens cleanly
            FileUtil.writeFile(new File(dataDir, "file").getAbsolutePath(), "");
            FileUtil.writeFile(new File(dataDir, "logic").getAbsolutePath(), "");
            FileUtil.writeFile(new File(dataDir, "view").getAbsolutePath(), "");
            FileUtil.writeFile(new File(dataDir, "resource").getAbsolutePath(), "");

            // Enable AppCompat/Material3 by default
            String libJson = "{\"compat\":{\"useYn\":\"Y\",\"data\":\"\"}}";
            FileUtil.writeFile(new File(dataDir, "library").getAbsolutePath(), libJson);

            // 9. Configure ProjectSettings (Kotlin, Compose, minSdk, targetSdk)
            ProjectSettings ps = new ProjectSettings(scId);
            ps.setValues(
                    ProjectSettings.SETTING_MINIMUM_SDK_VERSION, minSdk,
                    ProjectSettings.SETTING_TARGET_SDK_VERSION, targetSdk,
                    ProjectSettings.SETTING_ENABLE_KOTLIN, hasKotlin ? "true" : "false",
                    ProjectSettings.SETTING_ENABLE_COMPOSE, hasCompose ? "true" : "false"
            );

            return new Result(scId, appName);
        } finally {
            FileUtil.deleteFile(staging.getAbsolutePath());
        }
    }

    private static boolean[] copySources(File srcDir, File destRoot) throws Exception {
        boolean hasKt = false;
        boolean hasCompose = false;
        File[] list = srcDir.listFiles();
        if (list == null) return new boolean[]{false, false};
        for (File f : list) {
            if (f.isDirectory()) {
                File subDest = new File(destRoot, f.getName());
                subDest.mkdirs();
                boolean[] sub = copySources(f, subDest);
                hasKt |= sub[0];
                hasCompose |= sub[1];
            } else {
                String n = f.getName().toLowerCase(Locale.US);
                if (n.endsWith(".kt")) {
                    hasKt = true;
                    String content = FileUtil.readFile(f.getAbsolutePath());
                    if (content.contains("@Composable") || content.contains("androidx.compose.")) {
                        hasCompose = true;
                    }
                }
                copyFile(f, new File(destRoot, f.getName()));
            }
        }
        return new boolean[]{hasKt, hasCompose};
    }

    private static File findSrcMain(File root) {
        // Check standard locations first
        File direct = new File(root, "app/src/main");
        if (direct.isDirectory()) return direct;
        File directSrc = new File(root, "src/main");
        if (directSrc.isDirectory()) return directSrc;

        // Check 1-2 levels deep (GitHub zipballs wrap in <repo>-<sha>/...)
        File[] children = root.listFiles();
        if (children != null) {
            for (File c : children) {
                if (!c.isDirectory()) continue;
                File appMain = new File(c, "app/src/main");
                if (appMain.isDirectory()) return appMain;
                File modMain = new File(c, "src/main");
                if (modMain.isDirectory()) return modMain;
                File[] grand = c.listFiles();
                if (grand != null) {
                    for (File g : grand) {
                        if (g.isDirectory()) {
                            File gm = new File(g, "src/main");
                            if (gm.isDirectory()) return gm;
                        }
                    }
                }
            }
        }
        return null;
    }

    private static String parseGitHubSlug(String raw) {
        String s = raw.trim();
        if (s.endsWith(".git")) s = s.substring(0, s.length() - 4);
        if (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        if (s.contains("github.com/")) {
            s = s.substring(s.indexOf("github.com/") + "github.com/".length());
        }
        String[] parts = s.split("/");
        if (parts.length >= 2 && !parts[0].isEmpty() && !parts[1].isEmpty()) {
            return parts[0] + "/" + parts[1];
        }
        return null;
    }

    private static String extractRegex(String text, String pattern) {
        if (text == null || text.isEmpty()) return "";
        Matcher m = Pattern.compile(pattern).matcher(text);
        return m.find() && m.groupCount() >= 1 ? m.group(1).trim() : "";
    }

    private static String sanitizePkgPart(String s) {
        String clean = s.toLowerCase(Locale.US).replaceAll("[^a-z0-9]", "");
        return clean.isEmpty() ? "app" : clean;
    }

    private static void copyDir(File src, File dst) throws Exception {
        if (!src.isDirectory()) return;
        if (!dst.exists()) dst.mkdirs();
        File[] children = src.listFiles();
        if (children == null) return;
        for (File c : children) {
            if (c.isDirectory()) {
                copyDir(c, new File(dst, c.getName()));
            } else {
                copyFile(c, new File(dst, c.getName()));
            }
        }
    }

    private static void copyFile(File src, File dst) throws Exception {
        File p = dst.getParentFile();
        if (p != null && !p.exists()) p.mkdirs();
        try (FileInputStream in = new FileInputStream(src); FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }

    private static boolean writeEncrypted(File file, String content) {
        try {
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            byte[] key = "sketchwaresecure".getBytes(StandardCharsets.UTF_8);
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(key));
            byte[] encrypted = cipher.doFinal(content.trim().getBytes(StandardCharsets.UTF_8));
            try (RandomAccessFile raf = new RandomAccessFile(file.getAbsolutePath(), "rw")) {
                raf.setLength(0);
                raf.write(encrypted);
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static int dp(Context ctx, int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }
}
