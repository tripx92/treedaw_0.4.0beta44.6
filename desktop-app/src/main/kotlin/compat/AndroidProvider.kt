package android.provider

import android.net.Uri

object OpenableColumns { const val DISPLAY_NAME = "_display_name"; const val SIZE = "_size" }

object MediaStore {
    object Audio { object Media {
        const val DISPLAY_NAME = "_display_name"; const val MIME_TYPE = "mime_type"; const val RELATIVE_PATH = "relative_path"; const val IS_PENDING = "is_pending"
        val EXTERNAL_CONTENT_URI: Uri = Uri.parse("content://media/external/audio/media")
    } }
}

/** Дерево документов поверх файловой системы: docId = абсолютный путь, tree Uri = file:///каталог. */
object DocumentsContract {
    object Document {
        const val COLUMN_DOCUMENT_ID = "document_id"; const val COLUMN_DISPLAY_NAME = "_display_name"; const val COLUMN_MIME_TYPE = "mime_type"
        const val COLUMN_SIZE = "_size"; const val COLUMN_LAST_MODIFIED = "last_modified"; const val MIME_TYPE_DIR = "vnd.android.document/directory"
    }
    @JvmStatic fun getTreeDocumentId(uri: Uri): String = uri.path ?: ""
    @JvmStatic fun buildChildDocumentsUriUsingTree(tree: Uri, docId: String): Uri = Uri.parse("treechildren:$docId")
    @JvmStatic fun buildDocumentUriUsingTree(tree: Uri, docId: String): Uri = Uri.fromFile(java.io.File(docId))
}
