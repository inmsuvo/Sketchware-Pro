package mod.hey.studios.compiler.kotlin

import a.a.a.ProjectBuilder
import mod.hey.studios.build.BuildSettings
import mod.hey.studios.compiler.kotlin.KotlinCompilerUtil.*
import mod.hey.studios.project.ProjectSettings
import mod.jbk.build.IncrementalBuildCache
import mod.jbk.util.LogUtil
import org.jetbrains.kotlin.cli.common.arguments.K2JVMCompilerArguments
import org.jetbrains.kotlin.cli.jvm.K2JVMCompiler
import org.jetbrains.kotlin.config.Services
import java.io.File
import java.security.MessageDigest
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Stabilized Android Kotlin compiler wrapper for Sketchware Pro:
 * - Fixes `-cp` CLICompiler.parseArguments crash by using `-classpath` as separate list elements
 *   and omitting it completely when empty.
 * - Enforces Kotlin stdlib / Compose plugin version compatibility checks.
 * - Sets proper jvmTarget matching BuildSettings (1.8 / 11).
 * - Isolates compiler execution on a dedicated 8MB-stack thread with OutOfMemoryError protection.
 * - Supports incremental compilation via SHA-256 source/classpath/plugin fingerprinting.
 * - Cleans stale Kotlin outputs before recompiling and strips META-INF/.kotlin_module for D8.
 * - Automatically attaches Jetpack Compose compiler plugin when enabled in ProjectSettings.
 */
class KotlinCompiler(
    private val builder: ProjectBuilder
) {
    private val workspace = builder.yq

    @Throws(Throwable::class)
    fun compile() {
        val timeMillis = System.currentTimeMillis()

        val filesToCompile = getFilesToCompile(workspace)
        val ktFiles = filesToCompile.filter { it.name.endsWith(".kt") }
        if (ktFiles.isEmpty()) {
            LogUtil.d(TAG, "No Kotlin (.kt) source files found, skipping kotlinc")
            return
        }

        val mKotlinHome = File(KotlinCompilerBridge.getKotlinHome(workspace)).apply { mkdirs() }
        val mClassOutput = File(workspace.compiledClassesPath).apply { mkdirs() }
        val persistentKtRoot = IncrementalBuildCache.getKotlinCacheDir(workspace)
        val mKotlinCacheDir = File(persistentKtRoot, "classes")
        val fingerprintFile = File(persistentKtRoot, "fingerprint.txt")

        // 1. Build clean, deduplicated classpath (only existing files/dirs)
        val cleanClasspathEntries = buildCleanClasspathEntries()
        val cleanClasspath = cleanClasspathEntries.joinToString(File.pathSeparator)

        // 2. Collect compiler plugins (including Jetpack Compose compiler plugin if enabled)
        val plugins = collectCompilerPlugins()
        val jvmTargetStr = resolveJvmTarget()

        // 3. Version consistency check (compiler vs stdlib & plugins)
        verifyKotlinVersionConsistency(cleanClasspathEntries, plugins)

        // 4. Incremental compilation check
        val currentFingerprint = computeFingerprint(filesToCompile, cleanClasspathEntries, plugins, jvmTargetStr)
        if (mKotlinCacheDir.exists()
            && fingerprintFile.exists()
            && fingerprintFile.readText().trim() == currentFingerprint
            && hasAnyClassFiles(mKotlinCacheDir)
        ) {
            LogUtil.d(TAG, "Incremental Kotlin build: no .kt/.java/classpath changes detected, reusing cached classes")
            copyDirectoryContents(mKotlinCacheDir, mClassOutput)
            return
        }

        // 5. Clean stale Kotlin outputs before compiling fresh
        if (mKotlinCacheDir.exists()) {
            mKotlinCacheDir.deleteRecursively()
        }
        mKotlinCacheDir.mkdirs()

        // 6. Populate K2JVMCompilerArguments directly (bypassing CLICompiler.parseArguments reflection
        //    which breaks under R8 minification when @Argument annotations are stripped)
        val sourcePaths = filesToCompile.map { it.absolutePath }
        val args = K2JVMCompilerArguments().apply {
            compileJava = false
            includeRuntime = false
            noJdk = true
            noReflect = true
            noStdlib = true
            jvmTarget = jvmTargetStr
            kotlinHome = mKotlinHome.absolutePath
            destination = mKotlinCacheDir.absolutePath
            freeArgs = sourcePaths
            if (cleanClasspath.isNotEmpty()) {
                classpath = cleanClasspath
            }
            if (plugins.isNotEmpty()) {
                pluginClasspaths = plugins.map(File::getAbsolutePath).toTypedArray()
            }
        }

        if (builder.proguard != null && builder.proguard.isDebugModeEnabled()) {
            LogUtil.d(
                TAG,
                "kotlinc final args: kotlinVersion=${KotlinVersion.CURRENT}, jvmTarget=$jvmTargetStr, " +
                    "ktFiles=${ktFiles.size}, totalSources=${filesToCompile.size}, " +
                    "classpathEntries=${cleanClasspathEntries.size}, plugins=${plugins.map { it.name }}"
            )
            LogUtil.d(TAG, "kotlinc sources: $sourcePaths")
        } else {
            LogUtil.d(
                TAG,
                "Compiling ${ktFiles.size} Kotlin file(s) with jvmTarget=$jvmTargetStr, " +
                    "plugins=${plugins.size}, classpathEntries=${cleanClasspathEntries.size}"
            )
        }

        val collector = DiagnosticCollector()
        val compiler = K2JVMCompiler()

        // 7. Run kotlinc in an isolated 8MB-stack thread to prevent OOM/StackOverflow from crashing the app
        var thrown: Throwable? = null
        val thread = Thread(null, {
            try {
                System.setProperty("idea.use.native.fs.for.win", "false")
                System.setProperty("idea.io.use.nio2", "true")
                System.setProperty("java.io.tmpdir", mKotlinHome.absolutePath)
                compiler.exec(collector, Services.EMPTY, args)
            } catch (oom: OutOfMemoryError) {
                System.gc()
                thrown = RuntimeException(
                    "Out of memory while compiling Kotlin files. Close background apps or disable unused libraries and try again.",
                    oom
                )
            } catch (t: Throwable) {
                thrown = t
            }
        }, "Sketchware-KotlinCompiler", 8L * 1024L * 1024L)

        thread.start()
        try {
            thread.join()
        } catch (ie: InterruptedException) {
            Thread.currentThread().interrupt()
            throw RuntimeException("Kotlin compilation was interrupted", ie)
        }

        thrown?.let { err ->
            LogUtil.e(TAG, "Kotlin compiler threw exception: ${err.message}", err)
            throw err
        }

        LogUtil.d(TAG, "kotlinc diagnostics:\n$collector")

        // Strip META-INF (.kotlin_module) that can break D8
        File(mKotlinCacheDir, "META-INF").deleteRecursively()

        if (collector.hasErrors()) {
            LogUtil.e(TAG, "Failed to compile Kotlin files")
            // Do not cache failed compilation
            fingerprintFile.delete()
            throw Exception(collector.getDiagnostics(areWarningsEnabled()))
        }

        // Save incremental fingerprint & copy compiled .class files into main compiledClassesPath for ECJ + D8
        fingerprintFile.writeText(currentFingerprint)
        copyDirectoryContents(mKotlinCacheDir, mClassOutput)
        LogUtil.d(TAG, "Compiled Kotlin files in ${System.currentTimeMillis() - timeMillis} ms")
    }

    private fun buildCleanClasspathEntries(): List<String> {
        val raw = builder.getClasspath() ?: ""
        if (raw.isBlank()) return emptyList()
        val seen = LinkedHashSet<String>()
        for (part in raw.split(File.pathSeparatorChar)) {
            val trimmed = part.trim()
            if (trimmed.isNotEmpty() && File(trimmed).exists()) {
                seen.add(trimmed)
            }
        }
        return seen.toList()
    }

    private fun collectCompilerPlugins(): List<File> {
        val list = ArrayList<File>()
        val seen = HashSet<String>()
        for (plugin in getCompilerPlugins(workspace)) {
            // Skip external JVM compose-compiler-plugin JARs (Android ART loads the in-APK DEXed plugin via stub below)
            if (plugin.name.contains("compose-compiler-plugin", ignoreCase = true)) continue
            if (plugin.exists() && plugin.length() > 0 && seen.add(plugin.absolutePath)) {
                list.add(plugin)
            }
        }
        // Auto-attach in-APK DEXed Compose compiler plugin via lightweight service-descriptor stub JAR
        if (ProjectSettings.SETTING_GENERIC_VALUE_TRUE ==
            builder.settings.getValue(ProjectSettings.SETTING_ENABLE_COMPOSE, ProjectSettings.SETTING_GENERIC_VALUE_FALSE)
        ) {
            val stubJar = ensureInApkComposePluginStubJar()
            if (stubJar.exists() && seen.add(stubJar.absolutePath)) {
                list.add(stubJar)
            }
        }
        return list
    }

    /**
     * Creates a minimal JAR containing only META-INF/services entries for ComposePluginRegistrar
     * and ComposeCommandLineProcessor. Because kotlin-compose-compiler-plugin:2.1.21 is compiled
     * directly into Sketchware Pro's APK DEX, ServiceLoaderLite resolves the classes via the
     * parent Android PathClassLoader without failing on URLClassLoader .class loading.
     */
    private fun ensureInApkComposePluginStubJar(): File {
        val dir = File(KotlinCompilerBridge.getKotlinHome(workspace)).apply { mkdirs() }
        val stub = File(dir, "compose-plugin-registrar-stub.jar")
        if (stub.exists() && stub.length() > 0) return stub
        ZipOutputStream(FileOutputStream(stub)).use { zos ->
            zos.putNextEntry(ZipEntry("META-INF/services/org.jetbrains.kotlin.compiler.plugin.CompilerPluginRegistrar"))
            zos.write("androidx.compose.compiler.plugins.kotlin.ComposePluginRegistrar\n".toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("META-INF/services/org.jetbrains.kotlin.compiler.plugin.CommandLineProcessor"))
            zos.write("androidx.compose.compiler.plugins.kotlin.ComposeCommandLineProcessor\n".toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        return stub
    }

    private fun resolveJvmTarget(): String {
        val javaVer = builder.build_settings.getValue(
            BuildSettings.SETTING_JAVA_VERSION,
            BuildSettings.SETTING_JAVA_VERSION_1_8
        )
        return when (javaVer) {
            BuildSettings.SETTING_JAVA_VERSION_11 -> "11"
            BuildSettings.SETTING_JAVA_VERSION_10 -> "10"
            BuildSettings.SETTING_JAVA_VERSION_1_9 -> "9"
            else -> "1.8"
        }
    }

    private fun verifyKotlinVersionConsistency(classpathEntries: List<String>, plugins: List<File>) {
        val expected = "${KotlinVersion.CURRENT.major}.${KotlinVersion.CURRENT.minor}"
        val versionRegex = Regex("(\\d+\\.\\d+)\\.\\d+")
        for (plugin in plugins) {
            if (plugin.name.contains("compose-compiler-plugin", ignoreCase = true)) {
                val match = versionRegex.find(plugin.name)
                if (match != null && match.groupValues[1] != expected) {
                    throw IllegalStateException(
                        "Kotlin/Compose version mismatch: bundled Kotlin compiler is ${KotlinVersion.CURRENT}, " +
                            "but plugin '${plugin.name}' targets Kotlin ${match.groupValues[1]}.x. " +
                            "Re-enable Jetpack Compose in Project Settings to download the matching plugin."
                    )
                }
            }
        }
        for (cp in classpathEntries) {
            val name = File(cp).name
            if (name.startsWith("kotlin-stdlib-") && name.endsWith(".jar")) {
                val match = versionRegex.find(name)
                if (match != null && match.groupValues[1] != expected) {
                    LogUtil.w(
                        TAG,
                        "Kotlin stdlib version ($name) differs from bundled Kotlin compiler (${KotlinVersion.CURRENT})"
                    )
                }
            }
        }
    }

    private fun computeFingerprint(
        sources: List<File>,
        classpathEntries: List<String>,
        plugins: List<File>,
        jvmTarget: String
    ): String {
        val md = MessageDigest.getInstance("SHA-256")
        fun feed(s: String) = md.update(s.toByteArray(Charsets.UTF_8))
        feed("kotlin=${KotlinVersion.CURRENT};jvmTarget=$jvmTarget;")
        for (f in sources.sortedBy { it.absolutePath }) {
            feed("S:${f.absolutePath}:${f.length()}:${f.lastModified()};")
        }
        for (cp in classpathEntries) {
            val f = File(cp)
            feed("C:${f.absolutePath}:${f.length()}:${f.lastModified()};")
        }
        for (p in plugins.sortedBy { it.absolutePath }) {
            feed("P:${p.absolutePath}:${p.length()}:${p.lastModified()};")
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun hasAnyClassFiles(dir: File): Boolean {
        return dir.walkTopDown().any { it.isFile && it.name.endsWith(".class") }
    }

    private fun copyDirectoryContents(src: File, dst: File) {
        src.walkTopDown().forEach { file ->
            val rel = file.relativeTo(src)
            if (rel.path.isEmpty()) return@forEach
            val target = File(dst, rel.path)
            if (file.isDirectory) {
                target.mkdirs()
            } else {
                target.parentFile?.mkdirs()
                file.copyTo(target, overwrite = true)
            }
        }
    }

    private fun areWarningsEnabled(): Boolean {
        return builder.build_settings.getValue(
            BuildSettings.SETTING_NO_WARNINGS,
            BuildSettings.SETTING_GENERIC_VALUE_TRUE
        ) != BuildSettings.SETTING_GENERIC_VALUE_TRUE
    }

    companion object {
        const val TAG = "KotlinCompiler"
    }
}
