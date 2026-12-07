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
 * 1) Downloads the Kotlin Compose Compiler Plugin JAR matched to KotlinVersion.CURRENT
 *    (org.jetbrains.kotlin:kotlin-compose-compiler-plugin-embeddable:<ver>) from Maven Central.
 * 2) Resolves & downloads required Jetpack Compose AARs + transitive dependencies via DependencyResolver
 *    (Google Maven + Maven Central, highest-version conflict resolution, AAR extraction, D8 desugaring).
 * 3) Auto-registers the resolved local libraries into the project's local_library config.
 */
object ComposeDependencyManager {

    private const val TAG = "ComposeDependencyManager"
    private const val MAVEN_CENTRAL = "https://repo1.maven.org/maven2"

    data class Coord(val group: String, val artifact: String, val version: String)

    @JvmField
    val REQUIRED_COMPOSE_DEPS: List<Coord> = listOf(
        Coord("androidx.compose.runtime", "runtime", "1.7.6"),
        Coord("androidx.compose.ui", "ui", "1.7.6"),
        Coord("androidx.compose.foundation", "foundation", "1.7.6"),
        Coord("androidx.compose.material3", "material3", "1.3.1"),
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

                // Also copy into project's kt_plugins directory so KotlinCompilerUtil picks it up directly
                val projectPluginDir = File(FilePathUtil().getPathKotlinCompilerPlugins(scId))
                projectPluginDir.mkdirs()
                val projectPluginJar = File(projectPluginDir, pluginJar.name)
                if (!projectPluginJar.exists() || projectPluginJar.length() != pluginJar.length()) {
                    pluginJar.copyTo(projectPluginJar, overwrite = true)
                }

                // 2. Resolve & download Compose libraries via Sketchware Pro's DependencyResolver
                val buildSettings = BuildSettings(scId)
                val projectSettings = ProjectSettings(scId)
                val minSdk = maxOf(21, projectSettings.getMinSdkVersion())
                val resolvedLibNames = LinkedHashSet<String>()

                for ((idx, coord) in REQUIRED_COMPOSE_DEPS.withIndex()) {
                    val label = "${coord.group}:${coord.artifact}:${coord.version}"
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
                            override fun downloading(artifact: Artifact) {
                                callback?.onStatus("Downloading ${artifact.artifactId}:${artifact.version}...")
                            }

                            override fun dexing(artifact: Artifact) {
                                callback?.onStatus("Dexing ${artifact.artifactId}:${artifact.version}...")
                            }

                            override fun done(dependencies: MutableList<Artifact>) {
                                for (dep in dependencies) {
                                    resolvedLibNames.add("${dep.artifactId}-${dep.version}")
                                }
                            }
                        })
                    } catch (e: Exception) {
                        LogUtil.w(TAG, "Partial warning resolving $label: ${e.message}")
                    }
                }

                // 3. Auto-enable resolved Compose libraries in project's local_library config
                callback?.onStatus("Enabling Compose libraries in project...")
                val enabledCount = enableResolvedLibraries(scId, resolvedLibNames)

                callback?.onComplete(
                    true,
                    "Jetpack Compose ready! Plugin ($ver) installed & $enabledCount Compose libraries enabled."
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
        var added = 0
        for (libName in libNames) {
            if (existingNames.contains(libName)) continue
            val libDir = File(localLibsRoot, libName)
            if (!libDir.exists() || !libDir.isDirectory) continue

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
            added++
        }

        FileUtil.writeFile(configPath, Gson().toJson(list))
        return added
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
