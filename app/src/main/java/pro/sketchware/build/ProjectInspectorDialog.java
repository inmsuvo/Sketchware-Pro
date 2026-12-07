package pro.sketchware.build;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import androidx.core.content.FileProvider;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import a.a.a.wq;
import a.a.a.yq;
import mod.jbk.build.IncrementalBuildCache;
import pro.sketchware.utility.FileUtil;
import pro.sketchware.utility.SketchwareUtil;

/**
 * Instant Project & APK Inspector dialog showing source file metrics, DEX breakdown,
 * resources/assets/native ABI sizes, and incremental build cache usage.
 */
public final class ProjectInspectorDialog {

    private ProjectInspectorDialog() {
    }

    public static void show(Context context, String scId, yq workspace) {
        if (context == null || scId == null) return;

        new Thread(() -> {
            String report = buildReport(scId, workspace);
            boolean hasApk = workspace != null && workspace.finalToInstallApkPath != null
                    && new File(workspace.finalToInstallApkPath).exists();

            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                MaterialAlertDialogBuilder dlg = new MaterialAlertDialogBuilder(context)
                        .setTitle("Project & APK Inspector (#" + scId + ")")
                        .setMessage(report)
                        .setPositiveButton("Close", null)
                        .setNeutralButton("Clear Cache", (d, w) -> {
                            long freed = IncrementalBuildCache.clearCache(scId);
                            SketchwareUtil.toast("Cleared " + BuildSessionManager.formatSize(freed) + " build cache");
                        });

                if (hasApk) {
                    dlg.setNegativeButton("Share APK", (d, w) -> shareApk(context, new File(workspace.finalToInstallApkPath)));
                }
                dlg.show();
            });
        }).start();
    }

    private static String buildReport(String scId, yq workspace) {
        StringBuilder sb = new StringBuilder();
        File dataDir = new File(wq.e(), scId);
        File filesDir = new File(dataDir, "files");

        int[] javaStats = countFilesAndLines(new File(filesDir, "java"), ".java");
        int[] ktStats = countFilesAndLines(new File(filesDir, "java"), ".kt");
        int[] xmlStats = countFilesAndLines(new File(filesDir, "resource"), ".xml");
        int assetCount = countAllFiles(new File(filesDir, "assets"));

        sb.append("SOURCE FILES\n");
        sb.append(String.format(Locale.US, "  Java files: %d (%d lines)\n", javaStats[0], javaStats[1]));
        sb.append(String.format(Locale.US, "  Kotlin files: %d (%d lines)\n", ktStats[0], ktStats[1]));
        sb.append(String.format(Locale.US, "  Custom XML files: %d (%d lines)\n", xmlStats[0], xmlStats[1]));
        sb.append(String.format(Locale.US, "  Asset files: %d\n", assetCount));

        long cacheBytes = IncrementalBuildCache.getCacheSizeBytes(scId);
        sb.append("  Incremental Cache: ").append(BuildSessionManager.formatSize(cacheBytes)).append("\n\n");

        File apkFile = (workspace != null && workspace.finalToInstallApkPath != null)
                ? new File(workspace.finalToInstallApkPath) : null;

        sb.append("BUILT APK BREAKDOWN\n");
        if (apkFile == null || !apkFile.exists()) {
            sb.append("  No built APK yet. Run the project once to inspect APK internals.");
        } else {
            long totalApk = apkFile.length();
            long dexBytes = 0, resBytes = 0, assetsBytes = 0, libBytes = 0, otherBytes = 0;
            List<String> dexList = new ArrayList<>();
            Set<String> abis = new LinkedHashSet<>();

            try (ZipFile zf = new ZipFile(apkFile)) {
                Enumeration<? extends ZipEntry> entries = zf.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry e = entries.nextElement();
                    if (e.isDirectory()) continue;
                    String name = e.getName();
                    long sz = Math.max(0L, e.getCompressedSize());
                    if (name.startsWith("classes") && name.endsWith(".dex") && !name.contains("/")) {
                        dexBytes += sz;
                        dexList.add(name + " (" + BuildSessionManager.formatSize(e.getSize()) + ")");
                    } else if (name.equals("resources.arsc") || name.startsWith("res/")) {
                        resBytes += sz;
                    } else if (name.startsWith("assets/")) {
                        assetsBytes += sz;
                    } else if (name.startsWith("lib/")) {
                        libBytes += sz;
                        String[] parts = name.split("/");
                        if (parts.length >= 2) abis.add(parts[1]);
                    } else {
                        otherBytes += sz;
                    }
                }
            } catch (Exception e) {
                sb.append("  Failed to inspect APK: ").append(e.getMessage());
                return sb.toString();
            }

            Collections.sort(dexList);
            sb.append("  Total APK Size: ").append(BuildSessionManager.formatSize(totalApk)).append("\n");
            sb.append("  DEX Code (").append(dexList.size()).append("): ").append(BuildSessionManager.formatSize(dexBytes)).append("\n");
            for (String d : dexList) {
                sb.append("    - ").append(d).append("\n");
            }
            sb.append("  Resources (res + arsc): ").append(BuildSessionManager.formatSize(resBytes)).append("\n");
            sb.append("  Assets: ").append(BuildSessionManager.formatSize(assetsBytes)).append("\n");
            sb.append("  Native Libs (.so): ").append(BuildSessionManager.formatSize(libBytes));
            if (!abis.isEmpty()) {
                sb.append(" [").append(String.join(", ", abis)).append("]");
            }
            sb.append("\n");
            sb.append("  Other / Manifest / Certs: ").append(BuildSessionManager.formatSize(otherBytes));
        }
        return sb.toString();
    }

    private static int[] countFilesAndLines(File dir, String ext) {
        int[] stats = new int[2];
        walkCount(dir, ext, stats);
        return stats;
    }

    private static void walkCount(File dir, String ext, int[] stats) {
        if (dir == null || !dir.exists()) return;
        File[] list = dir.listFiles();
        if (list == null) return;
        for (File f : list) {
            if (f.isDirectory()) {
                walkCount(f, ext, stats);
            } else if (f.getName().endsWith(ext)) {
                stats[0]++;
                String content = FileUtil.readFile(f.getAbsolutePath());
                if (content != null && !content.isEmpty()) {
                    stats[1] += content.split("\n", -1).length;
                }
            }
        }
    }

    private static int countAllFiles(File dir) {
        if (dir == null || !dir.exists()) return 0;
        File[] list = dir.listFiles();
        if (list == null) return 0;
        int count = 0;
        for (File f : list) {
            count += f.isDirectory() ? countAllFiles(f) : 1;
        }
        return count;
    }

    private static void shareApk(Context context, File apk) {
        try {
            Uri uri = FileProvider.getUriForFile(context, context.getPackageName() + ".provider", apk);
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("application/vnd.android.package-archive");
            share.putExtra(Intent.EXTRA_STREAM, uri);
            share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            context.startActivity(Intent.createChooser(share, "Share APK"));
        } catch (Exception e) {
            SketchwareUtil.toastError("Share failed: " + e.getMessage());
        }
    }
}
