package mod.pranav.build

import a.a.a.yq
import android.os.Process
import com.android.tools.r8.CompilationMode
import com.android.tools.r8.Diagnostic
import com.android.tools.r8.DiagnosticsHandler
import com.android.tools.r8.OutputMode
import com.android.tools.r8.R8
import com.android.tools.r8.R8Command
import com.android.tools.r8.origin.Origin
import com.google.firebase.crashlytics.FirebaseCrashlytics
import mod.hey.studios.project.proguard.ProguardHandler
import pro.sketchware.build.BuildSessionManager
import java.io.File
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

class R8Compiler(
    private val rules: MutableList<String>,
    private val configs: Array<String>,
    val libs: Array<String>,
    private val inputs: Array<String>,
    private val minApi: Int,
    val yq: yq
) {

    fun compile() {
        val outputDir = File(yq.binDirectoryPath, "dex")
        outputDir.deleteRecursively()
        outputDir.mkdirs()
        val output = outputDir.toPath()

        // Deduplicate and filter to existing non-empty files so R8 never crashes on empty/missing paths
        val programPaths = linkedSetOf<Path>()
        val programCanonical = hashSetOf<String>()
        for (inp in inputs) {
            if (inp.isBlank()) continue
            val f = File(inp)
            if (f.isFile && f.length() > 0L) {
                programPaths.add(f.toPath())
                programCanonical.add(runCatching { f.canonicalPath }.getOrDefault(f.absolutePath))
            }
        }
        if (programPaths.isEmpty()) {
            throw IllegalStateException("R8 has no valid input JARs to process.")
        }

        val libPaths = linkedSetOf<Path>()
        for (lib in libs) {
            if (lib.isBlank()) continue
            val f = File(lib)
            if (!f.isFile || f.length() <= 0L) continue
            val canon = runCatching { f.canonicalPath }.getOrDefault(f.absolutePath)
            // Never pass the same JAR as both program file and library file (causes duplicate type errors)
            if (canon in programCanonical) continue
            libPaths.add(f.toPath())
        }

        val configPaths = linkedSetOf<Path>()
        for (cfg in configs) {
            if (cfg.isBlank()) continue
            val f = File(cfg)
            if (f.isFile && f.length() > 0L) {
                configPaths.add(f.toPath())
            }
        }

        // Inject safe Kotlin / Compose / AndroidX compatibility rules so R8 doesn't fail on metadata
        val safeRules = ArrayList<String>(rules.size + 12)
        safeRules.addAll(rules)
        safeRules.add("-ignorewarnings")
        safeRules.add("-dontwarn kotlin.**")
        safeRules.add("-dontwarn kotlinx.**")
        safeRules.add("-dontwarn androidx.compose.**")
        safeRules.add("-dontwarn java.lang.invoke.**")
        safeRules.add("-dontwarn org.jetbrains.annotations.**")
        safeRules.add("-keepattributes RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations,Signature,InnerClasses,EnclosingMethod,Exceptions")
        safeRules.add("-keep class kotlin.Metadata { *; }")

        val capturedErrors = CopyOnWriteArrayList<String>()
        val diagnosticsHandler = object : DiagnosticsHandler {
            override fun error(error: Diagnostic) {
                val msg = formatDiagnostic(error)
                capturedErrors.add(msg)
                BuildSessionManager.get().log(BuildSessionManager.LogLevel.ERROR, "R8 Error: $msg")
            }

            override fun warning(warning: Diagnostic) {
                // Keep console clean; only log first few warnings if needed
            }

            override fun info(info: Diagnostic) {
            }

            private fun formatDiagnostic(d: Diagnostic): String {
                val origin = d.origin?.toString() ?: ""
                val pos = d.position?.description ?: ""
                val loc = listOf(origin, pos).filter { it.isNotBlank() && it != "unknown" }.joinToString(" ")
                return if (loc.isNotEmpty()) "$loc: ${d.diagnosticMessage}" else d.diagnosticMessage
            }
        }

        val builder = R8Command.builder(diagnosticsHandler)
            .addProgramFiles(programPaths)
            .addProguardConfiguration(safeRules, Origin.unknown())
            .setProguardMapOutputPath(Paths.get(yq.proguardMappingPath))
            .setMinApiLevel(minApi)
            .addLibraryFiles(libPaths)
            .setOutput(output, OutputMode.DexIndexed)
            .setMode(CompilationMode.RELEASE)
            .setProguardCompatibility(true)

        if (configPaths.isNotEmpty()) {
            builder.addProguardConfigurationFiles(configPaths.toList())
        }

        val command = try {
            builder.build()
        } catch (t: Throwable) {
            val detail = if (capturedErrors.isNotEmpty()) "\n" + capturedErrors.joinToString("\n") else ""
            throw RuntimeException("R8 configuration failed: ${t.message}$detail", t)
        }

        // Low-priority capped worker pool with 4MB stack so UI never freezes and deep Kotlin/Compose IR never overflows
        val threads = ProguardHandler(yq.sc_id).getR8Threads()
        BuildSessionManager.get().log(
            BuildSessionManager.LogLevel.INFO,
            "R8 compat mode: ${programPaths.size} program JAR(s), ${libPaths.size} lib(s), $threads bg worker(s)"
        )
        System.gc()

        val executor = Executors.newFixedThreadPool(threads) { runnable ->
            Thread(
                null,
                {
                    Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                    runnable.run()
                },
                "r8-bg-worker",
                4L * 1024L * 1024L
            )
        }

        try {
            R8.run(command, executor)
        } catch (t: Throwable) {
            try {
                FirebaseCrashlytics.getInstance().apply {
                    setCustomKey("compiler_phase", "R8.run")
                    setCustomKey("r8_threads", threads)
                    setCustomKey("r8_min_sdk", minApi)
                    setCustomKey("r8_inputs_count", programPaths.size)
                    setCustomKey("r8_libs_count", libPaths.size)
                    log("R8.run failed with ${t.javaClass.simpleName}: ${t.message}")
                    recordException(t)
                }
            } catch (_: Throwable) {
            }
            if (capturedErrors.isNotEmpty()) {
                throw RuntimeException("R8 failed:\n" + capturedErrors.joinToString("\n"), t)
            }
            throw t
        } finally {
            executor.shutdownNow()
        }
    }
}
