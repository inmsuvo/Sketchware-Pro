package mod.hey.studios.compiler.kotlin

import com.google.gson.Gson
import mod.agus.jcoderz.editor.manage.library.locallibrary.ManageLocalLibrary
import mod.hey.studios.build.BuildSettings
import mod.hey.studios.project.ProjectSettings
import mod.jbk.util.LogUtil
import mod.pranav.dependency.resolver.DependencyResolver
import org.cosmic.ide.dependency.resolver.api.Artifact
import pro.sketchware.utility.FilePathUtil
import pro.sketchware.utility.FileUtil
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Manages Jetpack Compose setup for Sketchware Pro projects:
 * 1) Downloads the Kotlin Compose Compiler Plugin JAR matched to KotlinVersion.CURRENT.
 * 2) Resolves & downloads actual Android AAR (-android) Jetpack Compose artifacts + transitive
 *    dependencies via DependencyResolver (Google Maven + Maven Central, AAR extraction, D8 desugaring).
 * 3) Auto-enables both root and transitive Compose local libraries in the project's local_library config.
 */
object ComposeDependencyManager {

    private const val TAG = "ComposeDependencyManager"
    private const val MAVEN_CENTRAL = "https://repo1.maven.org/maven2"

    data class Coord(val group: String, val artifact: String, val version: String)

    // Compose 1.6+ uses KMP POMs for bare artifacts; use explicit -android AAR coordinates
    // so DependencyResolver downloads & extracts the real Android AARs + classes.jar + res!
    @JvmField
    val REQUIRED_COMPOSE_DEPS: List<Coord> = listOf(
        Coord("androidx.compose.runtime", "runtime-android", "1.7.6"),
        Coord("androidx.compose.runtime", "runtime-saveable-android", "1.7.6"),
        Coord("androidx.compose.ui", "ui-unit-android", "1.7.6"),
        Coord("androidx.compose.ui", "ui-geometry-android", "1.7.6"),
        Coord("androidx.compose.ui", "ui-graphics-android", "1.7.6"),
        Coord("androidx.compose.ui", "ui-text-android", "1.7.6"),
        Coord("androidx.compose.ui", "ui-android", "1.7.6"),
        Coord("androidx.compose.animation", "animation-core-android", "1.7.6"),
        Coord("androidx.compose.animation", "animation-android", "1.7.6"),
        Coord("androidx.compose.foundation", "foundation-layout-android", "1.7.6"),
        Coord("androidx.compose.foundation", "foundation-android", "1.7.6"),
        Coord("androidx.compose.material3", "material3-android", "1.3.1"),
        Coord("androidx.activity", "activity-compose", "1.9.3"),
        Coord("androidx.lifecycle", "lifecycle-runtime-ktx", "2.8.7"),
        Coord("androidx.savedstate", "savedstate-ktx", "1.2.1")
    )

    interface ProgressCallback {
        fun onStatus(message: String)
        fun onComplete(success: Boolean, summary: String)
    }

    @JvmStatic
    fun getCachedComposePluginJar(): File {
        val ver = KotlinVersion.CURRENT.toString()
        val dir = File(FileUtil.getExternalStorageDir(), ".sketchware/libs/kt_plugins")
        dir.mkdirs()
        return File(dir, "kotlin-compose-compiler-plugin-embeddable-$ver.jar")
    }

    @JvmStatic
    fun isComposeReady(scId: String): Boolean {
        val plugin = getCachedComposePluginJar()
        if (!plugin.exists() || plugin.length() < 100_000L) return false
        val mll = ManageLocalLibrary(scId)
        val enabled = mll.list.mapNotNull { it["name"]?.toString() }
        val hasRuntime = enabled.any { it.contains("runtime-android") }
        val hasUi = enabled.any { it.contains("ui-android") }
        val hasMaterial3 = enabled.any { it.contains("material3-android") }
        val hasActivityCompose = enabled.any { it.contains("activity-compose") }
        return hasRuntime && hasUi && hasMaterial3 && hasActivityCompose
    }

    @JvmStatic
    fun setupComposeForProject(scId: String, callback: ProgressCallback?) {
        Thread {
            try {
                // 1. Ensure Compose Compiler Plugin JAR matching KotlinVersion.CURRENT
                val ver = KotlinVersion.CURRENT.toString()
                val pluginJar = getCachedComposePluginJar()
                if (!pluginJar.exists() || pluginJar.length() < 100_000L) {
                    callback?.onStatus("Downloading Compose compiler plugin (Kotlin $ver)...")
                    val url = "$MAVEN_CENTRAL/org/jetbrains/kotlin/kotlin-compose-compiler-plugin-embeddable/$ver/" +
                        "kotlin-compose-compiler-plugin-embeddable-$ver.jar"
                    downloadFile(url, pluginJar)
                }

                val projectPluginDir = File(FilePathUtil().getPathKotlinCompilerPlugins(scId))
                projectPluginDir.mkdirs()
                val projectPluginJar = File(projectPluginDir, pluginJar.name)
                if (!projectPluginJar.exists() || projectPluginJar.length() != pluginJar.length()) {
                    pluginJar.copyTo(projectPluginJar, overwrite = true)
                }

                // 2. Resolve & download Compose -android AARs via DependencyResolver
                val buildSettings = BuildSettings(scId)
                val projectSettings = ProjectSettings(scId)
                val minSdk = maxOf(21, projectSettings.getMinSdkVersion())
                val resolvedLibNames = LinkedHashSet<String>()
                val localLibsRoot = File(FileUtil.getExternalStorageDir(), ".sketchware/libs/local_libs")

                for ((idx, coord) in REQUIRED_COMPOSE_DEPS.withIndex()) {
                    val prefix = "${coord.artifact}-${coord.version}"
                    // Check if already downloaded & dexed in local_libs
                    val existing = localLibsRoot.listFiles()?.firstOrNull {
                        it.isDirectory && it.name.startsWith(prefix) && File(it, "classes.jar").exists()
                    }
                    if (existing != null) {
                        resolvedLibNames.add(existing.name)
                        continue
                    }

                    callback?.onStatus("Resolving (${idx + 1}/${REQUIRED_COMPOSE_DEPS.size}): ${coord.artifact}...")
                    try {
                        val resolver = DependencyResolver(
                            coord.group,
                            coord.artifact,
                            coord.version,
                            false,
                            buildSettings,
                            minSdk
                        )
                        resolver.resolveDependency(object : DependencyResolver.DependencyResolverCallback() {
                            override fun onDownloadStart(artifact: Artifact) {
                                callback?.onStatus("Downloading ${artifact.artifactId}:${artifact.version}...")
                            }

                            override fun dexing(artifact: Artifact) {
                                callback?.onStatus("Dexing ${artifact.artifactId}:${artifact.version}...")
                            }

                            override fun onTaskCompleted(artifacts: List<String>) {
                                resolvedLibNames.addAll(artifacts)
                            }
                        })
                        // Also explicitly include root artifact folder if DependencyResolver wrote it
                        localLibsRoot.listFiles()?.filter {
                            it.isDirectory && it.name.startsWith(prefix) && File(it, "classes.jar").exists()
                        }?.forEach { resolvedLibNames.add(it.name) }
                    } catch (e: Exception) {
                        LogUtil.w(TAG, "Warning resolving ${coord.artifact}: ${e.message}")
                    }
                }

                // 3. Auto-enable all resolved Compose libraries in project's local_library config
                callback?.onStatus("Enabling Compose libraries in project...")
                val enabledCount = enableResolvedLibraries(scId, resolvedLibNames)

                callback?.onComplete(
                    true,
                    "Jetpack Compose ready! Plugin ($ver) installed & $enabledCount libraries active."
                )
            } catch (e: Exception) {
                LogUtil.e(TAG, "Failed to setup Jetpack Compose: ${e.message}", e)
                callback?.onComplete(false, "Compose setup failed: ${e.message}")
            }
        }.start()
    }

    private fun enableResolvedLibraries(scId: String, libNames: Set<String>): Int {
        val fpu = FilePathUtil()
        val configPath = fpu.getPathLocalLibrary(scId)
        val mll = ManageLocalLibrary(scId)
        val list = ArrayList<HashMap<String, Any>>(mll.list)
        val existingNames = list.mapNotNull { it["name"]?.toString() }.toMutableSet()

        val localLibsRoot = File(FileUtil.getExternalStorageDir(), ".sketchware/libs/local_libs")
        var totalMatched = 0
        for (libName in libNames) {
            val libDir = File(localLibsRoot, libName)
            if (!libDir.exists() || !libDir.isDirectory) continue
            totalMatched++
            if (existingNames.contains(libName)) continue

            val item = HashMap<String, Any>()
            item["name"] = libName
            File(libDir, "classes.dex").takeIf { it.exists() }?.let { item["dexPath"] = it.absolutePath }
            File(libDir, "classes.jar").takeIf { it.exists() }?.let { item["jarPath"] = it.absolutePath }
            File(libDir, "res").takeIf { it.exists() }?.let { item["resPath"] = it.absolutePath }
            File(libDir, "assets").takeIf { it.exists() }?.let { item["assetsPath"] = it.absolutePath }
            File(libDir, "proguard.txt").takeIf { it.exists() }?.let { item["pgRulesPath"] = it.absolutePath }
            File(libDir, "config").takeIf { it.exists() }?.let {
                item["packageName"] = FileUtil.readFile(it.absolutePath).trim()
            }
            list.add(item)
            existingNames.add(libName)
        }

        FileUtil.writeFile(configPath, Gson().toJson(list))
        return totalMatched
    }

    private fun downloadFile(urlStr: String, target: File) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        if (tmp.exists()) tmp.delete()
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        conn.connectTimeout = 20_000
        conn.readTimeout = 60_000
        conn.instanceFollowRedirects = true
        val code = conn.responseCode
        if (code != 200) {
            conn.disconnect()
            throw IOException("HTTP $code downloading $urlStr")
        }
        conn.inputStream.use { input ->
            FileOutputStream(tmp).use { output ->
                input.copyTo(output, 16384)
            }
        }
        conn.disconnect()
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) {
            throw IOException("Failed to save ${target.name}")
        }
    }
}
