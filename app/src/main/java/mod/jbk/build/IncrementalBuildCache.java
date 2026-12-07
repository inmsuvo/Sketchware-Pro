package mod.jbk.build;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import a.a.a.Jp;
import a.a.a.ProjectBuilder;
import a.a.a.yq;
import mod.hey.studios.build.BuildSettings;
import mod.hey.studios.project.ProjectSettings;
import mod.hey.studios.project.stringfog.StringfogHandler;
import mod.jbk.util.LogUtil;
import pro.sketchware.SketchApplication;
import pro.sketchware.build.BuildSessionManager;
import pro.sketchware.utility.FileUtil;

/**
 * Multi-stage incremental build cache stored outside {@code bin/} (in {@code <projectMyscPath>/.inc_cache})
 * so {@link yq#f()} never wipes it between builds:
 *  1) AAPT2 resource compile + link + optimize cache
 *  2) Kotlin compiler incremental cache directory
 *  3) ECJ full-skip + per-file incremental Java compilation cache
 *  4) D8 DEX compilation cache
 */
public final class IncrementalBuildCache {

    private static final String TAG = "IncrementalBuildCache";
    private static final Gson GSON = new Gson();
    private static final Type MAP_TYPE = new TypeToken<HashMap<String, String>>() {}.getType();

    private IncrementalBuildCache() {
    }

    public static File getCacheRoot(yq workspace) {
        return getCacheRootForProject(workspace.sc_id);
    }

    public static File getCacheRootForProject(String scId) {
        String safeId = (scId == null || scId.isEmpty()) ? "default" : scId;
        File base = new File(SketchApplication.getContext().getCacheDir(), "inc_build_cache");
        File dir = new File(base, safeId);
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    public static long getCacheSizeBytes(String scId) {
        if (scId == null || scId.isEmpty()) return 0L;
        File base = new File(SketchApplication.getContext().getCacheDir(), "inc_build_cache");
        File dir = new File(base, scId);
        return dir.exists() ? folderSize(dir) : 0L;
    }

    public static long clearCache(String scId) {
        if (scId == null || scId.isEmpty()) return 0L;
        File base = new File(SketchApplication.getContext().getCacheDir(), "inc_build_cache");
        File dir = new File(base, scId);
        long size = dir.exists() ? folderSize(dir) : 0L;
        if (dir.exists()) {
            FileUtil.deleteFile(dir.getAbsolutePath());
        }
        return size;
    }

    private static long folderSize(File f) {
        if (f == null || !f.exists()) return 0L;
        if (f.isFile()) return f.length();
        long sum = 0L;
        File[] children = f.listFiles();
        if (children != null) {
            for (File c : children) sum += folderSize(c);
        }
        return sum;
    }

    public static File getKotlinCacheDir(yq workspace) {
        File dir = new File(getCacheRoot(workspace), "kotlin");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    // ------------------------------------------------------------------
    // 1. AAPT2 Resource Cache (resources.ap_ + aapt_rules.pro + gen/ R.java)
    // ------------------------------------------------------------------
    public static String computeAapt2Fingerprint(ProjectBuilder builder, boolean buildAppBundle) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            feed(md, "aapt2-v1;aab=" + buildAppBundle);
            feed(md, ";minSdk=" + builder.settings.getMinSdkVersion());
            feed(md, ";targetSdk=" + builder.settings.getValue(ProjectSettings.SETTING_TARGET_SDK_VERSION, "28"));
            feed(md, ";verCode=" + builder.yq.versionCode + ";verName=" + builder.yq.versionName);
            feed(md, ";resMinify=" + (builder.proguard != null && builder.proguard.isResMinifyEnabled()));

            // Manifest
            hashFileContent(md, new File(builder.yq.androidManifestPath));
            // Generated res & assets
            hashDirectoryContents(md, new File(builder.yq.resDirectoryPath));
            hashDirectoryContents(md, new File(builder.yq.assetsPath));
            // Imported res & assets
            hashDirectoryContents(md, new File(builder.fpu.getPathResource(builder.yq.sc_id)));
            hashDirectoryContents(md, new File(builder.fpu.getPathAssets(builder.yq.sc_id)));
            // Built-in library names
            List<String> builtInNames = new ArrayList<>();
            for (Jp lib : builder.builtInLibraryManager.getLibraries()) {
                builtInNames.add(lib.getName() + ":" + lib.hasResources() + ":" + lib.hasAssets());
            }
            Collections.sort(builtInNames);
            for (String s : builtInNames) feed(md, ";bil=" + s);
            // Local library res/assets paths & mtimes
            for (String resDir : builder.mll.getResLocalLibrary()) {
                hashDirectoryMetadata(md, new File(resDir));
            }
            return toHex(md.digest());
        } catch (Exception e) {
            return "";
        }
    }

    public static boolean tryRestoreAapt2(ProjectBuilder builder, String fingerprint) {
        if (fingerprint == null || fingerprint.isEmpty()) return false;
        File dir = new File(getCacheRoot(builder.yq), "aapt2");
        File fpFile = new File(dir, "fingerprint.txt");
        File cachedApk = new File(dir, "resources.ap_");
        File cachedRules = new File(dir, "aapt_rules.pro");
        File cachedGen = new File(dir, "gen");

        if (!fpFile.exists() || !cachedApk.exists() || cachedApk.length() == 0 || !cachedGen.isDirectory()) {
            return false;
        }
        if (!fingerprint.equals(FileUtil.readFile(fpFile.getAbsolutePath()).trim())) {
            return false;
        }
        try {
            copyFile(cachedApk, new File(builder.yq.resourcesApkPath));
            if (cachedRules.exists()) {
                copyFile(cachedRules, new File(builder.yq.proguardAaptRules));
            }
            copyDirectory(cachedGen, new File(builder.yq.rJavaDirectoryPath));
            LogUtil.d(TAG, "AAPT2 cache HIT: skipped resource compile & link!");
            BuildSessionManager.get().markStageCached(BuildSessionManager.STAGE_AAPT2, "⚡ AAPT2 cache HIT — skipped resource compile & link!");
            return true;
        } catch (IOException e) {
            LogUtil.w(TAG, "AAPT2 cache restore failed, will rebuild: " + e.getMessage());
            return false;
        }
    }

    public static void saveAapt2(ProjectBuilder builder, String fingerprint) {
        if (fingerprint == null || fingerprint.isEmpty()) return;
        File dir = new File(getCacheRoot(builder.yq), "aapt2");
        try {
            deleteRecursively(dir);
            dir.mkdirs();
            File resApk = new File(builder.yq.resourcesApkPath);
            if (!resApk.exists() || resApk.length() == 0) return;
            copyFile(resApk, new File(dir, "resources.ap_"));
            File rules = new File(builder.yq.proguardAaptRules);
            if (rules.exists()) {
                copyFile(rules, new File(dir, "aapt_rules.pro"));
            }
            File genDir = new File(builder.yq.rJavaDirectoryPath);
            if (genDir.isDirectory()) {
                copyDirectory(genDir, new File(dir, "gen"));
            }
            FileUtil.writeFile(new File(dir, "fingerprint.txt").getAbsolutePath(), fingerprint);
        } catch (IOException e) {
            LogUtil.w(TAG, "Failed to save AAPT2 cache: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------
    // 2. ECJ Java Cache (Full Skip + Per-File Incremental Java Compile)
    // ------------------------------------------------------------------
    public static final class EcjPlan {
        public final boolean fullCacheHit;
        public final boolean canIncrementalCompile;
        public final List<File> changedJavaFiles;
        public final String envFingerprint;
        public final Map<String, String> currentFileHashes;

        EcjPlan(boolean fullCacheHit, boolean canIncrementalCompile, List<File> changedJavaFiles,
                String envFingerprint, Map<String, String> currentFileHashes) {
            this.fullCacheHit = fullCacheHit;
            this.canIncrementalCompile = canIncrementalCompile;
            this.changedJavaFiles = changedJavaFiles;
            this.envFingerprint = envFingerprint;
            this.currentFileHashes = currentFileHashes;
        }
    }

    public static EcjPlan planEcjBuild(ProjectBuilder builder, List<File> sourceRoots) {
        File dir = new File(getCacheRoot(builder.yq), "ecj");
        File classesCache = new File(dir, "classes");
        File envFile = new File(dir, "env_fingerprint.txt");
        File hashesFile = new File(dir, "file_hashes.json");

        String envFp = computeEcjEnvFingerprint(builder);
        Map<String, String> currentHashes = collectJavaFileHashes(sourceRoots);

        if (!classesCache.isDirectory() || !envFile.exists() || !hashesFile.exists()) {
            return new EcjPlan(false, false, Collections.emptyList(), envFp, currentHashes);
        }
        String savedEnv = FileUtil.readFile(envFile.getAbsolutePath()).trim();
        if (!envFp.equals(savedEnv)) {
            return new EcjPlan(false, false, Collections.emptyList(), envFp, currentHashes);
        }

        HashMap<String, String> prevHashes;
        try {
            prevHashes = GSON.fromJson(FileUtil.readFile(hashesFile.getAbsolutePath()), MAP_TYPE);
            if (prevHashes == null) {
                return new EcjPlan(false, false, Collections.emptyList(), envFp, currentHashes);
            }
        } catch (Exception e) {
            return new EcjPlan(false, false, Collections.emptyList(), envFp, currentHashes);
        }

        // Check if any file was deleted (deletions require full recompile so stale .class files don't linger)
        for (String oldPath : prevHashes.keySet()) {
            if (!currentHashes.containsKey(oldPath)) {
                return new EcjPlan(false, false, Collections.emptyList(), envFp, currentHashes);
            }
        }

        List<File> changed = new ArrayList<>();
        boolean rJavaChanged = false;
        for (Map.Entry<String, String> entry : currentHashes.entrySet()) {
            String prev = prevHashes.get(entry.getKey());
            if (!entry.getValue().equals(prev)) {
                File f = new File(entry.getKey());
                changed.add(f);
                if (f.getName().equals("R.java")) {
                    rJavaChanged = true;
                }
            }
        }

        if (changed.isEmpty()) {
            return new EcjPlan(true, false, Collections.emptyList(), envFp, currentHashes);
        }

        // Per-file incremental ECJ is safe when R.java didn't change and only a subset of files changed
        boolean canIncremental = !rJavaChanged && changed.size() < currentHashes.size();
        return new EcjPlan(false, canIncremental, changed, envFp, currentHashes);
    }

    public static boolean restoreEcjClasses(ProjectBuilder builder) {
        File classesCache = new File(new File(getCacheRoot(builder.yq), "ecj"), "classes");
        if (!classesCache.isDirectory()) return false;
        try {
            copyDirectory(classesCache, new File(builder.yq.compiledClassesPath));
            BuildSessionManager.get().markStageCached(BuildSessionManager.STAGE_ECJ, "⚡ ECJ cache HIT — restored compiled classes!");
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    public static void saveEcjCache(ProjectBuilder builder, EcjPlan plan) {
        if (plan == null) return;
        File dir = new File(getCacheRoot(builder.yq), "ecj");
        File classesCache = new File(dir, "classes");
        try {
            deleteRecursively(classesCache);
            classesCache.mkdirs();
            copyDirectory(new File(builder.yq.compiledClassesPath), classesCache);
            FileUtil.writeFile(new File(dir, "env_fingerprint.txt").getAbsolutePath(), plan.envFingerprint);
            FileUtil.writeFile(new File(dir, "file_hashes.json").getAbsolutePath(), GSON.toJson(plan.currentFileHashes));
        } catch (IOException e) {
            LogUtil.w(TAG, "Failed to save ECJ cache: " + e.getMessage());
        }
    }

    private static String computeEcjEnvFingerprint(ProjectBuilder builder) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            feed(md, "ecj-v1;java=" + builder.build_settings.getValue(
                    BuildSettings.SETTING_JAVA_VERSION, BuildSettings.SETTING_JAVA_VERSION_1_8));
            feed(md, ";noWarn=" + builder.build_settings.getValue(
                    BuildSettings.SETTING_NO_WARNINGS, BuildSettings.SETTING_GENERIC_VALUE_TRUE));
            feed(md, ";sf=" + new StringfogHandler(builder.yq.sc_id).isStringfogEnabled());
            // Hash classpath jars (excluding compiledClassesPath itself)
            String cp = builder.getClasspath();
            if (cp != null) {
                for (String entry : cp.split(File.pathSeparator)) {
                    if (entry.isEmpty() || entry.equals(builder.yq.compiledClassesPath)) continue;
                    File f = new File(entry);
                    feed(md, ";cp=" + f.getAbsolutePath() + ":" + f.length() + ":" + f.lastModified());
                }
            }
            // Hash content of any pre-existing Kotlin .class files (not mtime, since bin/ is recreated each build)
            hashDirectoryContents(md, new File(builder.yq.compiledClassesPath));
            return toHex(md.digest());
        } catch (Exception e) {
            return "";
        }
    }

    private static Map<String, String> collectJavaFileHashes(List<File> roots) {
        Map<String, String> map = new HashMap<>();
        List<File> all = new ArrayList<>();
        for (File root : roots) {
            collectFilesByExt(root, ".java", all);
        }
        for (File f : all) {
            try {
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                hashFileContent(md, f);
                map.put(f.getAbsolutePath(), toHex(md.digest()));
            } catch (Exception ignored) {
            }
        }
        return map;
    }

    // ------------------------------------------------------------------
    // 3. D8 DEX Cache
    // ------------------------------------------------------------------
    public static String computeD8Fingerprint(ProjectBuilder builder) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            feed(md, "d8-v1;minSdk=" + builder.settings.getMinSdkVersion());
            feed(md, ";dexer=" + builder.build_settings.getValue(
                    BuildSettings.SETTING_DEXER, BuildSettings.SETTING_DEXER_D8));
            feed(md, ";pg=" + (builder.proguard != null && builder.proguard.isShrinkingEnabled())
                    + ";skipped=" + builder.shrinkerSkipped);
            File classesDir = new File(builder.yq.compiledClassesPath);
            hashDirectoryContents(md, classesDir);
            File pgJar = new File(builder.yq.proguardClassesPath);
            if (pgJar.exists()) {
                hashFileContent(md, pgJar);
            }
            return toHex(md.digest());
        } catch (Exception e) {
            return "";
        }
    }

    public static boolean tryRestoreD8(ProjectBuilder builder, String fingerprint) {
        if (fingerprint == null || fingerprint.isEmpty()) return false;
        File dir = new File(getCacheRoot(builder.yq), "d8");
        File fpFile = new File(dir, "fingerprint.txt");
        File cachedDexDir = new File(dir, "dex");
        if (!fpFile.exists() || !cachedDexDir.isDirectory()) return false;
        String[] dexFiles = cachedDexDir.list((d, name) -> name.endsWith(".dex"));
        if (dexFiles == null || dexFiles.length == 0) return false;
        if (!fingerprint.equals(FileUtil.readFile(fpFile.getAbsolutePath()).trim())) return false;
        try {
            copyDirectory(cachedDexDir, new File(builder.yq.binDirectoryPath, "dex"));
            LogUtil.d(TAG, "D8 cache HIT: skipped DEX compilation!");
            BuildSessionManager.get().markStageCached(BuildSessionManager.STAGE_D8, "⚡ D8 cache HIT — skipped DEX compilation!");
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    public static void saveD8(ProjectBuilder builder, String fingerprint) {
        if (fingerprint == null || fingerprint.isEmpty()) return;
        File dir = new File(getCacheRoot(builder.yq), "d8");
        File cachedDexDir = new File(dir, "dex");
        File srcDexDir = new File(builder.yq.binDirectoryPath, "dex");
        if (!srcDexDir.isDirectory()) return;
        try {
            deleteRecursively(dir);
            cachedDexDir.mkdirs();
            copyDirectory(srcDexDir, cachedDexDir);
            FileUtil.writeFile(new File(dir, "fingerprint.txt").getAbsolutePath(), fingerprint);
        } catch (IOException e) {
            LogUtil.w(TAG, "Failed to save D8 cache: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------
    // Low-level File & Hash Helpers
    // ------------------------------------------------------------------
    private static void collectFilesByExt(File dir, String ext, List<File> out) {
        if (dir == null || !dir.exists()) return;
        if (dir.isFile()) {
            if (dir.getName().endsWith(ext)) out.add(dir);
            return;
        }
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File c : children) {
            if (c.isDirectory()) collectFilesByExt(c, ext, out);
            else if (c.getName().endsWith(ext)) out.add(c);
        }
    }

    private static void hashDirectoryContents(MessageDigest md, File dir) {
        if (dir == null || !dir.exists()) return;
        List<File> files = new ArrayList<>();
        collectAllFiles(dir, files);
        Collections.sort(files);
        for (File f : files) {
            feed(md, "|F:" + f.getAbsolutePath().substring(dir.getAbsolutePath().length()) + ":");
            hashFileContent(md, f);
        }
    }

    private static void hashDirectoryMetadata(MessageDigest md, File dir) {
        if (dir == null || !dir.exists()) return;
        List<File> files = new ArrayList<>();
        collectAllFiles(dir, files);
        Collections.sort(files);
        for (File f : files) {
            feed(md, "|M:" + f.getAbsolutePath() + ":" + f.length() + ":" + f.lastModified());
        }
    }

    private static void collectAllFiles(File dir, List<File> out) {
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File c : children) {
            if (c.isDirectory()) collectAllFiles(c, out);
            else out.add(c);
        }
    }

    private static void hashFileContent(MessageDigest md, File file) {
        if (file == null || !file.isFile()) return;
        byte[] buf = new byte[8192];
        try (FileInputStream fis = new FileInputStream(file)) {
            int n;
            while ((n = fis.read(buf)) > 0) {
                md.update(buf, 0, n);
            }
        } catch (IOException ignored) {
        }
    }

    private static void feed(MessageDigest md, String s) {
        md.update(s.getBytes(StandardCharsets.UTF_8));
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    public static void copyDirectory(File src, File dst) throws IOException {
        if (!src.exists()) return;
        if (src.isDirectory()) {
            if (!dst.exists()) dst.mkdirs();
            File[] children = src.listFiles();
            if (children != null) {
                for (File child : children) {
                    copyDirectory(child, new File(dst, child.getName()));
                }
            }
        } else {
            copyFile(src, dst);
        }
    }

    public static void copyFile(File src, File dst) throws IOException {
        File parent = dst.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        byte[] buf = new byte[16384];
        try (FileInputStream in = new FileInputStream(src); FileOutputStream out = new FileOutputStream(dst)) {
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
        }
    }

    private static void deleteRecursively(File file) {
        if (file == null || !file.exists()) return;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File c : children) deleteRecursively(c);
            }
        }
        file.delete();
    }
}
