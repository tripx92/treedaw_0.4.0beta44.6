package androidx.activity.result.contract

import android.net.Uri
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

/** Контракты выбора файлов на AWT (FileDialog / JFileChooser). run() вызывается на UI-потоке и блокируется до закрытия диалога. */
abstract class ActivityResultContract<I, O> { abstract fun run(input: I): O }

internal object DesktopDialogs {
    var lastDir: File? = null
    fun open(title: String, multi: Boolean): List<File> {
        val fd = FileDialog(null as Frame?, title, FileDialog.LOAD); fd.isMultipleMode = multi; lastDir?.let { fd.directory = it.absolutePath }
        fd.isVisible = true
        val r = fd.files.toList(); r.firstOrNull()?.parentFile?.let { lastDir = it }; return r
    }
    fun save(title: String, name: String): File? {
        val fd = FileDialog(null as Frame?, title, FileDialog.SAVE); fd.file = name; lastDir?.let { fd.directory = it.absolutePath }
        fd.isVisible = true
        val d = fd.directory ?: return null; val f = fd.file ?: return null
        lastDir = File(d); return File(d, f)
    }
    fun tree(): File? {
        val c = JFileChooser(lastDir); c.fileSelectionMode = JFileChooser.DIRECTORIES_ONLY; c.dialogTitle = "Folder"
        return if (c.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) c.selectedFile.also { lastDir = it } else null
    }
}

object ActivityResultContracts {
    class OpenDocument : ActivityResultContract<Array<String>, Uri?>() {
        override fun run(input: Array<String>): Uri? = DesktopDialogs.open("Open", false).firstOrNull()?.let { Uri.fromFile(it) }
    }
    class OpenMultipleDocuments : ActivityResultContract<Array<String>, List<Uri>>() {
        override fun run(input: Array<String>): List<Uri> = DesktopDialogs.open("Open files", true).map { Uri.fromFile(it) }
    }
    class OpenDocumentTree : ActivityResultContract<Uri?, Uri?>() {
        override fun run(input: Uri?): Uri? = DesktopDialogs.tree()?.let { Uri.fromFile(it) }
    }
    class CreateDocument(private val mime: String) : ActivityResultContract<String, Uri?>() {
        override fun run(input: String): Uri? = DesktopDialogs.save("Save", input)?.let { Uri.fromFile(it) }
    }
}
