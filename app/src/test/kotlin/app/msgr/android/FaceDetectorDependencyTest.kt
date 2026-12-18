package app.msgr.android

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.w3c.dom.Element
import java.io.File
import java.util.Properties
import javax.xml.parsers.DocumentBuilderFactory

/**
 * MSGR-31.9-ANDROID AC2 (the bundled half): Blur faces' detector is ML Kit's BUNDLED face model, so the merged manifest
 * names no Play-services model-download metadata (`com.google.mlkit.vision.DEPENDENCIES`, which makes Play services
 * fetch a model at runtime, or any `com.google.android.gms.vision*` entry), the catalog names `face-detection` and not
 * `play-services-mlkit-face-detection`, and the class loads. Runs in the debug and the release unit-test variants.
 * The no-network half is the instrumented CameraBlurNoNetworkTest.
 */
class FaceDetectorDependencyTest {
    private fun mergedManifestMetaData(): List<String> {
        val loader = checkNotNull(javaClass.classLoader) { "no class loader for the test class" }
        val config =
            checkNotNull(loader.getResourceAsStream("com/android/tools/test_config.properties")) {
                "test_config.properties is not on the unit-test classpath (isIncludeAndroidResources?)"
            }
        val path =
            checkNotNull(Properties().apply { config.use { load(it) } }.getProperty("android_merged_manifest")) {
                "test_config.properties names no android_merged_manifest"
            }
        val manifest = File(path)
        assertTrue(manifest.isFile, "merged manifest missing at $path")
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(manifest)
        val nodes = doc.getElementsByTagName("meta-data")
        return (0 until nodes.length).map { (nodes.item(it) as Element).getAttribute("android:name") }
    }

    @Test
    fun `the merged manifest carries no Play services model download metadata`() {
        val names = mergedManifestMetaData()

        // A positive control: the parser sees this app's own meta-data, so "none found" below is a real absence.
        assertTrue("android.app.shortcuts" in names, "the parse found none of the app's own meta-data: $names")
        assertTrue(
            names.none { it == "com.google.mlkit.vision.DEPENDENCIES" },
            "a Play-services model download is declared: ${names.filter { it.startsWith("com.google.mlkit") }}",
        )
        assertTrue(
            names.none { it.startsWith("com.google.android.gms.vision") },
            "a gms vision entry is merged: ${names.filter { it.startsWith("com.google.android.gms.vision") }}",
        )
    }

    @Test
    fun `the bundled face detector class is on the classpath`() {
        val loaded = Class.forName("com.google.mlkit.vision.face.FaceDetection")

        assertEquals("com.google.mlkit.vision.face.FaceDetection", loaded.name)
    }

    @Test
    fun `the version catalog names the bundled artifact and never the Play services one`() {
        val candidates = listOf("../gradle/libs.versions.toml", "gradle/libs.versions.toml").map(::File)
        val catalog = checkNotNull(candidates.firstOrNull { it.isFile }) {
            "gradle/libs.versions.toml not found from ${File(".").absolutePath}"
        }
        // Comments may say what the catalog avoids; only the entries count.
        val lines = catalog.readLines().filterNot { it.trimStart().startsWith("#") }

        val face = lines.filter { it.trimStart().startsWith("mlkit-face-detection") }
        assertEquals(1, face.size, "exactly one face alias in the catalog: $face")
        val alias = face.single()
        assertTrue(
            alias.contains("group = \"com.google.mlkit\"") && alias.contains("name = \"face-detection\""),
            "the alias is not com.google.mlkit:face-detection: $alias",
        )
        val unbundled = lines.filter { it.contains("play-services-mlkit-face-detection") }
        assertTrue(unbundled.isEmpty(), "the unbundled artifact is named in the catalog: $unbundled")
    }
}
