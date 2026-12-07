package mod.hey.studios.compiler.kotlin

import android.content.Context
import com.google.gson.Gson
import mod.agus.jcoderz.editor.manage.library.locallibrary.ManageLocalLibrary
import mod.hey.studios.build.BuildSettings
import mod.hey.studios.project.ProjectSettings
import mod.jbk.util.LogUtil
import mod.pranav.dependency.resolver.DependencyResolver
import org.cosmic.ide.dependency.resolver.api.Artifact
import pro.sketchware.SketchApplication
import pro.sketchware.utility.FilePathUtil
import pro.sketchware.utility.FileUtil
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/**
 * Manages Jetpack Compose setup for Sketchware Pro projects:
 * - OFFLINE FIRST: If `app/src/main/assets/libs/compose.zip` is bundled in the APK,
 *   extracts all pre-dexed Compose library folders directly into `.sketchware/libs/local_libs/`,
 *   installs the Compose compiler plugin JAR, and enables all Compose libs in <1s with ZERO internet!
 * - ONLINE FALLBACK: If `compose.zip` is not bundled, downloads the matched Compose compiler plugin
 *   and explicit `-android` Compose AARs via DependencyResolver.
 */
object ComposeDependencyManager {

    private const val TAG = "ComposeDependencyManager"
    private const val BUNDLED_ASSET_PATH = "libs/compose.zip"
    private const val MAVEN_CENTRAL = "https://repo1.maven.org/maven2"

    data class Coord(val group: String, val artifact: String, val version: String)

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
        setupComposeForProject(SketchApplication.getContext(), scId, callback)
    }

    @JvmStatic
    fun setupComposeForProject(context: Context, scId: String, callback: ProgressCallback?) {
        Thread {
            try {
                // 1. Offline-first: check if assets/libs/compose.zip is bundled in APK
                if (hasBundledComposeZip(context)) {
                    callback?.onStatus("Extracting inbuilt Jetpack Compose libraries (offline)...")
                    val extractedFolders = extractBundledComposeZip(context)
                    val pluginJar = installPluginFromExtractedOrCache(scId, extractedFolders)
                    val composeLibs = extractedFolders.filterNot {
                        it.contains("compose-compiler-plugin", ignoreCase = true)
                    }.toSet()
                    callback?.onStatus("Enabling inbuilt Compose libraries...")
                    val enabledCount = enableResolvedLibraries(scId, composeLibs)
                    val pluginMsg = if (pluginJar != null && pluginJar.exists()) "Plugin ready" else "Plugin pending"
                    callback?.onComplete(
                        true,
                        "Jetpack Compose ready (offline)! $pluginMsg & $enabledCount libraries active."
                    )
                    return@Thread
                }

                // 2. Online fallback if assets/libs/compose.zip is not bundled
                val ver = KotlinVersion.CURRENT.toString()
                val pluginJar = getCachedComposePluginJar()
                if (!pluginJar.exists() || pluginJar.length() < 100_000L) {
                    callback?.onStatus("Downloading Compose compiler plugin (Kotlin $ver)...")
                    val url = "$MAVEN_CENTRAL/org/jetbrains/kotlin/kotlin-compose-compiler-plugin-embeddable/$ver/" +
                        "kotlin-compose-compiler-plugin-embeddable-$ver.jar"
                    downloadFile(url, pluginJar)
                }
                copyPluginToProject(scId, pluginJar)

                val buildSettings = BuildSettings(scId)
                val projectSettings = ProjectSettings(scId)
                val minSdk = maxOf(21, projectSettings.getMinSdkVersion())
                val resolvedLibNames = LinkedHashSet<String>()
                val localLibsRoot = File(FileUtil.getExternalStorageDir(), ".sketchware/libs/local_libs")

                for ((idx, coord) in REQUIRED_COMPOSE_DEPS.withIndex()) {
                    val prefix = "${coord.artifact}-${coord.version}"
                    val vPrefix = "${coord.artifact}-v${coord.version}"
                    val existing = localLibsRoot.listFiles()?.firstOrNull {
                        it.isDirectory && (it.name.startsWith(prefix) || it.name.startsWith(vPrefix))
                            && File(it, "classes.jar").exists()
                    }
                    if (existing != null) {
                        resolvedLibNames.add(existing.name)
                        continue
                    }

                    callback?.onStatus("Resolving (${idx + 1}/${REQUIRED_COMPOSE_DEPS.size}): ${coord.artifact}...")
                    try {
                        val resolver = DependencyResolver(
                            coord.group, coord.artifact, coord.version, false, buildSettings, minSdk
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
                        localLibsRoot.listFiles()?.filter {
                            it.isDirectory && (it.name.startsWith(prefix) || it.name.startsWith(vPrefix))
                                && File(it, "classes.jar").exists()
                        }?.forEach { resolvedLibNames.add(it.name) }
                    } catch (e: Exception) {
                        LogUtil.w(TAG, "Warning resolving ${coord.artifact}: ${e.message}")
                    }
                }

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

    private fun hasBundledComposeZip(context: Context): Boolean {
        return try {
            context.assets.open(BUNDLED_ASSET_PATH).use { true }
        } catch (e: IOException) {
            false
        }
    }

    /**
     * Extracts `assets/libs/compose.zip` into `.sketchware/libs/local_libs/`.
     * Handles both direct library folders at zip root and a single top-level wrapper folder (e.g. `compose/`).
     * Skips unnecessary `lint.jar` files to keep storage fast and clean.
     */
    private fun extractBundledComposeZip(context: Context): Set<String> {
        val localLibsRoot = File(FileUtil.getExternalStorageDir(), ".sketchware/libs/local_libs")
        localLibsRoot.mkdirs()
        val topFolders = LinkedHashSet<String>()

        context.assets.open(BUNDLED_ASSET_PATH).use { rawIn ->
            ZipInputStream(rawIn).use { zis ->
                val buf = ByteArray(16384)
                var entry = zis.nextEntry
                while (entry != null) {
                    var name = entry.name.replace('\\', '/').trimStart('/')
                    if (name.startsWith("compose/")) {
                        name = name.removePrefix("compose/")
                    }
                    if (name.isEmpty() || name.contains("..") || name.endsWith("/lint.jar") || name == "lint.jar") {
                        zis.closeEntry()
                        entry = zis.nextEntry
                        continue
                    }

                    val firstSlash = name.indexOf('/')
                    if (firstSlash > 0) {
                        topFolders.add(name.substring(0, firstSlash))
                    }

                    val outFile = File(localLibsRoot, name)
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos ->
                            var len: Int
                            while (zis.read(buf).also { len = it } > 0) {
                                fos.write(buf, 0, len)
                            }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }
        return topFolders
    }

    private fun installPluginFromExtractedOrCache(scId: String, extractedFolders: Set<String>): File? {
        val localLibsRoot = File(FileUtil.getExternalStorageDir(), ".sketchware/libs/local_libs")
        val targetPluginJar = getCachedComposePluginJar()

        for (folderName in extractedFolders) {
            if (folderName.contains("compose-compiler-plugin", ignoreCase = true)) {
                val dir = File(localLibsRoot, folderName)
                val jar = File(dir, "classes.jar").takeIf { it.exists() }
                    ?: dir.listFiles()?.firstOrNull { it.isFile && it.name.endsWith(".jar") && it.name != "lint.jar" }
                if (jar != null && jar.exists()) {
                    jar.copyTo(targetPluginJar, overwrite = true)
                    copyPluginToProject(scId, targetPluginJar)
                    return targetPluginJar
                }
            }
        }
        if (targetPluginJar.exists()) {
            copyPluginToProject(scId, targetPluginJar)
            return targetPluginJar
        }
        return null
    }

    private fun copyPluginToProject(scId: String, pluginJar: File) {
        val projectPluginDir = File(FilePathUtil().getPathKotlinCompilerPlugins(scId))
        projectPluginDir.mkdirs()
        val projectPluginJar = File(projectPluginDir, pluginJar.name)
        if (!projectPluginJar.exists() || projectPluginJar.length() != pluginJar.length()) {
            pluginJar.copyTo(projectPluginJar, overwrite = true)
        }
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
            if (!File(libDir, "classes.jar").exists() && !File(libDir, "classes.dex").exists()) continue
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
