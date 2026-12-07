package pro.sketchware.git;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.Base64;
import android.util.TypedValue;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import a.a.a.MapUtils;
import a.a.a.jC;
import a.a.a.lC;
import a.a.a.yq;
import mod.hey.studios.project.ProjectSettings;
import pro.sketchware.utility.SketchwareUtil;

/**
 * 1-Click GitHub Push & Gradle Exporter for Sketchware Pro.
 * Exports the active project as a clean Android Studio Gradle project and pushes
 * all sources, resources, assets, manifest, and Gradle files via the GitHub Git Data API.
 */
public final class GitHubSyncManager {

    private static final String PREFS = "sw_github_sync";
    private static final Gson GSON = new Gson();

    private GitHubSyncManager() {
    }

    public static void showPushDialog(Activity activity, String scId, yq workspace) {
        if (activity == null || activity.isFinishing() || scId == null) return;
        SharedPreferences prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);

        int pad = dp(activity, 18);
        LinearLayout layout = new LinearLayout(activity);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(pad, dp(activity, 8), pad, 0);

        TextView info = new TextView(activity);
        info.setText("Exports this project as an Android Studio Gradle project and pushes directly to GitHub.");
        info.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        info.setPadding(0, 0, 0, dp(activity, 8));
        layout.addView(info);

        EditText etRepo = new EditText(activity);
        etRepo.setHint("owner/repo (or full GitHub URL)");
        etRepo.setSingleLine(true);
        etRepo.setText(prefs.getString("repo_" + scId, ""));
        layout.addView(etRepo);

        EditText etBranch = new EditText(activity);
        etBranch.setHint("Branch (default: main)");
        etBranch.setSingleLine(true);
        etBranch.setText(prefs.getString("branch_" + scId, "main"));
        layout.addView(etBranch);

        EditText etToken = new EditText(activity);
        etToken.setHint("GitHub Personal Access Token (repo scope)");
        etToken.setSingleLine(true);
        etToken.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        etToken.setText(prefs.getString("pat", ""));
        layout.addView(etToken);

        EditText etMsg = new EditText(activity);
        etMsg.setHint("Commit message");
        etMsg.setSingleLine(true);
        etMsg.setText("Update from Sketchware Pro");
        layout.addView(etMsg);

        new MaterialAlertDialogBuilder(activity)
                .setTitle("1-Click GitHub Push")
                .setView(layout)
                .setPositiveButton("Push Now", (d, w) -> {
                    String slug = parseSlug(etRepo.getText().toString().trim());
                    String branch = etBranch.getText().toString().trim();
                    if (branch.isEmpty()) branch = "main";
                    String token = etToken.getText().toString().trim();
                    String msg = etMsg.getText().toString().trim();
                    if (msg.isEmpty()) msg = "Update from Sketchware Pro";

                    if (slug == null) {
                        SketchwareUtil.toastError("Enter valid owner/repo");
                        return;
                    }
                    if (token.isEmpty()) {
                        SketchwareUtil.toastError("GitHub Token is required to push");
                        return;
                    }

                    prefs.edit()
                            .putString("pat", token)
                            .putString("repo_" + scId, slug)
                            .putString("branch_" + scId, branch)
                            .apply();

                    pushProject(activity, scId, workspace, slug, branch, token, msg);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private static void pushProject(
            Activity activity,
            String scId,
            yq workspace,
            String slug,
            String branch,
            String token,
            String commitMsg
    ) {
        AlertDialog dlg = new MaterialAlertDialogBuilder(activity)
                .setTitle("Pushing to GitHub")
                .setMessage("Preparing project files for " + slug + " (" + branch + ")...")
                .setCancelable(false)
                .show();

        Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            try {
                // 1. Ensure generated sources/manifest exist
                if (workspace != null) {
                    try {
                        workspace.c(activity.getApplicationContext());
                        workspace.a();
                        workspace.a(jC.c(scId), jC.b(scId), jC.a(scId));
                        workspace.f();
                        workspace.e();
                    } catch (Exception ignored) {
                    }
                }

                // 2. Collect Android Studio Gradle project files
                Map<String, byte[]> files = collectAndroidStudioFiles(scId, workspace);
                if (files.isEmpty()) {
                    throw new IllegalStateException("No project files found to push.");
                }

                main.post(() -> {
                    if (dlg.isShowing()) dlg.setMessage("Checking branch " + branch + " on GitHub...");
                });

                // 3. Get branch HEAD commit (initialize repo if empty)
                String headCommitSha = getOrInitBranchHead(slug, branch, token);
                JsonObject commitObj = apiGetJson("https://api.github.com/repos/" + slug + "/git/commits/" + headCommitSha, token);
                String baseTreeSha = commitObj.getAsJsonObject("tree").get("sha").getAsString();

                // 4. Upload blobs
                JsonArray treeEntries = new JsonArray();
                int count = 0;
                int total = files.size();
                for (Map.Entry<String, byte[]> e : files.entrySet()) {
                    count++;
                    final int cur = count;
                    final String path = e.getKey();
                    if (cur == 1 || cur % 5 == 0 || cur == total) {
                        main.post(() -> {
                            if (dlg.isShowing()) {
                                dlg.setMessage("Uploading " + cur + "/" + total + ": " + path);
                            }
                        });
                    }
                    JsonObject blobReq = new JsonObject();
                    blobReq.addProperty("content", Base64.encodeToString(e.getValue(), Base64.NO_WRAP));
                    blobReq.addProperty("encoding", "base64");
                    JsonObject blobRes = apiPostJson("https://api.github.com/repos/" + slug + "/git/blobs", token, blobReq);
                    String blobSha = blobRes.get("sha").getAsString();

                    JsonObject entry = new JsonObject();
                    entry.addProperty("path", path);
                    entry.addProperty("mode", "100644");
                    entry.addProperty("type", "blob");
                    entry.addProperty("sha", blobSha);
                    treeEntries.add(entry);
                }

                // 5. Create tree -> commit -> update ref
                main.post(() -> {
                    if (dlg.isShowing()) dlg.setMessage("Creating commit on " + branch + "...");
                });
                JsonObject treeReq = new JsonObject();
                treeReq.addProperty("base_tree", baseTreeSha);
                treeReq.add("tree", treeEntries);
                JsonObject treeRes = apiPostJson("https://api.github.com/repos/" + slug + "/git/trees", token, treeReq);
                String newTreeSha = treeRes.get("sha").getAsString();

                JsonObject commitReq = new JsonObject();
                commitReq.addProperty("message", commitMsg);
                commitReq.addProperty("tree", newTreeSha);
                JsonArray parents = new JsonArray();
                parents.add(headCommitSha);
                commitReq.add("parents", parents);
                JsonObject newCommit = apiPostJson("https://api.github.com/repos/" + slug + "/git/commits", token, commitReq);
                String newCommitSha = newCommit.get("sha").getAsString();

                JsonObject refReq = new JsonObject();
                refReq.addProperty("sha", newCommitSha);
                refReq.addProperty("force", false);
                apiRequest("PATCH", "https://api.github.com/repos/" + slug + "/git/refs/heads/" + branch, token, GSON.toJson(refReq));

                main.post(() -> {
                    if (!activity.isFinishing() && dlg.isShowing()) dlg.dismiss();
                    SketchwareUtil.toast("Pushed " + total + " files to " + slug + " (" + branch + ")");
                });
            } catch (Exception e) {
                main.post(() -> {
                    if (!activity.isFinishing() && dlg.isShowing()) dlg.dismiss();
                    new MaterialAlertDialogBuilder(activity)
                            .setTitle("GitHub Push Failed")
                            .setMessage(e.getMessage())
                            .setPositiveButton("OK", null)
                            .show();
                });
            }
        }).start();
    }

    private static Map<String, byte[]> collectAndroidStudioFiles(String scId, yq workspace) throws Exception {
        Map<String, byte[]> map = new LinkedHashMap<>();
        Map<String, Object> meta = lC.b(scId);
        String appName = MapUtils.c(meta, "my_app_name");
        if (appName.isEmpty()) appName = "SketchwareApp";
        String pkg = MapUtils.c(meta, "my_sc_pkg_name");
        if (pkg.isEmpty()) pkg = "com.my.app";
        String verCode = MapUtils.c(meta, "sc_ver_code");
        if (verCode.isEmpty()) verCode = "1";
        String verName = MapUtils.c(meta, "sc_ver_name");
        if (verName.isEmpty()) verName = "1.0";

        ProjectSettings ps = new ProjectSettings(scId);
        String minSdk = ps.getValue(ProjectSettings.SETTING_MINIMUM_SDK_VERSION, "24");
        String targetSdk = ps.getValue(ProjectSettings.SETTING_TARGET_SDK_VERSION, "34");
        boolean kotlin = "true".equals(ps.getValue(ProjectSettings.SETTING_ENABLE_COMPOSE, "false")) || hasKtFiles(new File(Environment.getExternalStorageDirectory(), ".sketchware/data/" + scId + "/files/java"));
        boolean compose = "true".equals(ps.getValue(ProjectSettings.SETTING_ENABLE_COMPOSE, "false"));

        // Gradle files
        map.put("settings.gradle", ("rootProject.name = \"" + appName.replace("\"", "") + "\"\ninclude ':app'\n").getBytes(StandardCharsets.UTF_8));
        map.put("build.gradle", (
                "plugins {\n"
                        + "    id 'com.android.application' version '8.5.2' apply false\n"
                        + (kotlin ? "    id 'org.jetbrains.kotlin.android' version '2.0.21' apply false\n" : "")
                        + "}\n"
        ).getBytes(StandardCharsets.UTF_8));

        StringBuilder appGradle = new StringBuilder();
        appGradle.append("plugins {\n    id 'com.android.application'\n");
        if (kotlin) appGradle.append("    id 'org.jetbrains.kotlin.android'\n");
        appGradle.append("}\n\nandroid {\n")
                .append("    namespace '").append(pkg).append("'\n")
                .append("    compileSdk ").append(targetSdk).append("\n\n")
                .append("    defaultConfig {\n")
                .append("        applicationId '").append(pkg).append("'\n")
                .append("        minSdk ").append(minSdk).append("\n")
                .append("        targetSdk ").append(targetSdk).append("\n")
                .append("        versionCode ").append(verCode).append("\n")
                .append("        versionName '").append(verName).append("'\n")
                .append("    }\n");
        if (compose) {
            appGradle.append("    buildFeatures {\n        compose true\n    }\n");
        }
        appGradle.append("}\n\ndependencies {\n")
                .append("    implementation 'androidx.appcompat:appcompat:1.7.0'\n")
                .append("    implementation 'com.google.android.material:material:1.12.0'\n");
        if (compose) {
            appGradle.append("    implementation 'androidx.activity:activity-compose:1.9.3'\n")
                    .append("    implementation 'androidx.compose.material3:material3:1.3.1'\n");
        }
        appGradle.append("}\n");
        map.put("app/build.gradle", appGradle.toString().getBytes(StandardCharsets.UTF_8));

        File dataFiles = new File(Environment.getExternalStorageDirectory(), ".sketchware/data/" + scId + "/files");
        if (workspace != null && workspace.androidManifestPath != null && new File(workspace.androidManifestPath).isFile()) {
            map.put("app/src/main/AndroidManifest.xml", readBytes(new File(workspace.androidManifestPath)));
        }
        if (workspace != null && workspace.javaFilesPath != null) {
            collectDir(new File(workspace.javaFilesPath), "app/src/main/java", map);
        }
        collectDir(new File(dataFiles, "java"), "app/src/main/java", map);
        if (workspace != null && workspace.resDirectoryPath != null) {
            collectDir(new File(workspace.resDirectoryPath), "app/src/main/res", map);
        }
        collectDir(new File(dataFiles, "resource"), "app/src/main/res", map);
        if (workspace != null && workspace.assetsPath != null) {
            collectDir(new File(workspace.assetsPath), "app/src/main/assets", map);
        }
        collectDir(new File(dataFiles, "assets"), "app/src/main/assets", map);

        return map;
    }

    private static boolean hasKtFiles(File dir) {
        if (!dir.isDirectory()) return false;
        File[] list = dir.listFiles();
        if (list == null) return false;
        for (File f : list) {
            if (f.isDirectory() && hasKtFiles(f)) return true;
            if (f.getName().endsWith(".kt")) return true;
        }
        return false;
    }

    private static void collectDir(File dir, String prefix, Map<String, byte[]> out) throws Exception {
        if (!dir.isDirectory()) return;
        File[] list = dir.listFiles();
        if (list == null) return;
        for (File f : list) {
            String path = prefix + "/" + f.getName();
            if (f.isDirectory()) {
                collectDir(f, path, out);
            } else if (f.length() <= 5 * 1024 * 1024) {
                out.put(path, readBytes(f));
            }
        }
    }

    private static String getOrInitBranchHead(String slug, String branch, String token) throws Exception {
        try {
            JsonObject ref = apiGetJson("https://api.github.com/repos/" + slug + "/git/refs/heads/" + branch, token);
            return ref.getAsJsonObject("object").get("sha").getAsString();
        } catch (Exception e) {
            // If repo is empty or branch doesn't exist, initialize via Contents API
            JsonObject initReq = new JsonObject();
            initReq.addProperty("message", "Initialize repository from Sketchware Pro");
            initReq.addProperty("content", Base64.encodeToString("# Sketchware Pro Project\n".getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP));
            initReq.addProperty("branch", branch);
            String res = apiRequest("PUT", "https://api.github.com/repos/" + slug + "/contents/README.md", token, GSON.toJson(initReq));
            JsonObject obj = JsonParser.parseString(res).getAsJsonObject();
            return obj.getAsJsonObject("commit").get("sha").getAsString();
        }
    }

    private static JsonObject apiGetJson(String url, String token) throws Exception {
        String body = apiRequest("GET", url, token, null);
        return JsonParser.parseString(body).getAsJsonObject();
    }

    private static JsonObject apiPostJson(String url, String token, JsonObject payload) throws Exception {
        String body = apiRequest("POST", url, token, GSON.toJson(payload));
        return JsonParser.parseString(body).getAsJsonObject();
    }

    private static String apiRequest(String method, String url, String token, String jsonBody) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod(method);
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(30000);
        conn.setRequestProperty("User-Agent", "SketchwarePro-GitSync/1.0");
        conn.setRequestProperty("Accept", "application/vnd.github+json");
        conn.setRequestProperty("Authorization", "Bearer " + token);
        if (jsonBody != null) {
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            try (OutputStream os = conn.getOutputStream()) {
                os.write(jsonBody.getBytes(StandardCharsets.UTF_8));
            }
        }
        int code = conn.getResponseCode();
        InputStream stream = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
        String resp = stream != null ? new String(readStream(stream), StandardCharsets.UTF_8) : "";
        if (code < 200 || code >= 300) {
            throw new IllegalStateException("GitHub API " + code + ": " + resp);
        }
        return resp;
    }

    private static byte[] readBytes(File f) throws Exception {
        try (FileInputStream fis = new FileInputStream(f)) {
            return readStream(fis);
        }
    }

    private static byte[] readStream(InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        return bos.toByteArray();
    }

    private static String parseSlug(String raw) {
        if (raw.endsWith(".git")) raw = raw.substring(0, raw.length() - 4);
        if (raw.endsWith("/")) raw = raw.substring(0, raw.length() - 1);
        if (raw.contains("github.com/")) {
            raw = raw.substring(raw.indexOf("github.com/") + "github.com/".length());
        }
        String[] parts = raw.split("/");
        return (parts.length >= 2 && !parts[0].isEmpty() && !parts[1].isEmpty()) ? parts[0] + "/" + parts[1] : null;
    }

    private static int dp(Context ctx, int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }
}
