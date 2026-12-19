import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Fails the build when a variant's merged manifest asks for the network.
 *
 * Leaf Office promises no INTERNET permission in every build, including the ones that use Google
 * Play libraries for AI model delivery. Libraries can add permissions through manifest merging,
 * so this checks the merged result, not app/src/main/AndroidManifest.xml.
 */
abstract class VerifyNoInternetPermissionTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mergedManifest: RegularFileProperty

    @TaskAction
    fun verify() {
        val file = mergedManifest.get().asFile
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        val doc = factory.newDocumentBuilder().parse(file)
        val androidNs = "http://schemas.android.com/apk/res/android"
        val permissions = buildList {
            for (tag in listOf("uses-permission", "uses-permission-sdk-23")) {
                val nodes = doc.getElementsByTagName(tag)
                for (i in 0 until nodes.length) {
                    val element = nodes.item(i) as org.w3c.dom.Element
                    add(element.getAttributeNS(androidNs, "name"))
                }
            }
        }
        if ("android.permission.INTERNET" in permissions) {
            throw GradleException(
                "The merged manifest requests android.permission.INTERNET ($file). " +
                    "Leaf Office must not use the network. Find the library that adds it " +
                    "(see app/build/outputs/logs/manifest-merger-*-report.txt).",
            )
        }
        if ("android.permission.ACCESS_NETWORK_STATE" in permissions) {
            logger.warn(
                "Warning: the merged manifest requests ACCESS_NETWORK_STATE ($file). " +
                    "It does not allow network access, but review the Play Data Safety form.",
            )
        }
    }
}
