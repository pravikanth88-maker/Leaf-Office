import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Exec
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputDirectory

/**
 * Runs a Rust tool (cargo-ndk, uniffi-bindgen) that writes into a directory chosen by AGP.
 *
 * AGP assigns [outputDir] when the task is registered as a generated source directory, so the
 * path is only known at execution time; it is spliced into the command line as
 * `argsBeforeOutput + outputFlag + outputDir + argsAfterOutput`.
 */
abstract class RustOutputTask : Exec() {
    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Input
    abstract val argsBeforeOutput: ListProperty<String>

    @get:Input
    abstract val outputFlag: Property<String>

    @get:Input
    abstract val argsAfterOutput: ListProperty<String>

    override fun exec() {
        args(argsBeforeOutput.get())
        args(outputFlag.get(), outputDir.get().asFile.absolutePath)
        args(argsAfterOutput.get())
        super.exec()
    }
}
