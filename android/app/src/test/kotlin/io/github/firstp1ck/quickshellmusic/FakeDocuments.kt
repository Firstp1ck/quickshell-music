package io.github.firstp1ck.quickshellmusic

import android.content.ContentProvider
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsProvider
import org.robolectric.Robolectric
import java.io.File
import java.io.FileNotFoundException
import java.util.Collections

/** A folder picker source held in memory. Its document IDs say nothing about names or paths. */
class FakeDocuments : DocumentsProvider() {
    class Node(
        val id: String,
        val name: String?,
        val parent: Node?,
        val mime: String,
        var size: Long?,
        var modifiedAt: Long?,
    ) {
        /** Null stands for the document's ID, which lets a tag reader tell files apart by their descriptor. */
        var content: ByteArray? = null
    }

    val nodes = LinkedHashMap<String, Node>()

    /** Names of opened files, in order. */
    val opened: MutableList<String> = Collections.synchronizedList(mutableListOf())
    var onQueryChildren: (Node) -> Unit = {}
    var onQueryDocument: (Node?) -> Unit = {}
    var onOpen: (Node) -> Unit = {}
    var childExtras: Bundle = Bundle.EMPTY
    var nullForMissingRoot = true

    override fun onCreate() = true

    /** Creates a root and returns its tree URI. */
    fun root(name: String): Uri {
        add(null, name, Document.MIME_TYPE_DIR)
        return DocumentsContract.buildTreeDocumentUri(AUTHORITY, nodes.values.last().id)
    }

    fun rootNode(tree: Uri): Node = nodes.getValue(DocumentsContract.getTreeDocumentId(tree))

    /** Adds a file and its missing parent folders. */
    fun file(tree: Uri, path: String, size: Long? = 10, modifiedAt: Long? = 1_000): Node {
        val parts = path.split('/')
        val folder = parts.dropLast(1).fold(rootNode(tree)) { parent, name ->
            nodes.values.find { it.parent === parent && it.name == name }
                ?: add(parent, name, Document.MIME_TYPE_DIR)
        }
        return add(folder, parts.last(), "application/octet-stream", size, modifiedAt)
    }

    fun add(parent: Node?, name: String?, mime: String, size: Long? = null, modifiedAt: Long? = null): Node =
        Node("doc-${nodes.size + removed}", name, parent, mime, size, modifiedAt).also { nodes[it.id] = it }

    private var removed = 0

    fun remove(node: Node) {
        nodes.values.filter { it.parent === node }.forEach(::remove)
        nodes.remove(node.id)
        removed++
    }

    fun find(name: String): Node = nodes.values.single { it.name == name }

    override fun queryDocument(documentId: String, projection: Array<String>?): Cursor {
        val node = nodes[documentId]
        onQueryDocument(node)
        if (node == null && nullForMissingRoot) throw FileNotFoundException()
        return cursor(projection!!, listOfNotNull(node))
    }

    // Like Android's own provider, a missing folder has no children instead of an error.
    override fun queryChildDocuments(parentId: String, projection: Array<String>?, sortOrder: String?): Cursor {
        val parent = nodes[parentId] ?: return cursor(projection!!, emptyList())
        onQueryChildren(parent)
        return cursor(projection!!, nodes.values.filter { it.parent === parent }).apply { extras = childExtras }
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean =
        generateSequence(nodes[documentId]) { it.parent }.any { it.id == parentDocumentId } ||
            documentId !in nodes

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        check(mode == "r")
        val node = nodes[documentId] ?: throw FileNotFoundException("Missing file for $documentId")
        opened += node.name!!
        onOpen(node)
        val content = File(context!!.cacheDir, "content-$documentId")
            .apply { writeBytes(node.content ?: documentId.toByteArray()) }
        return ParcelFileDescriptor.open(content, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun queryRoots(projection: Array<String>?): Cursor = MatrixCursor(emptyArray())

    private fun cursor(projection: Array<String>, rows: List<Node>) = MatrixCursor(projection).apply {
        for (node in rows) {
            addRow(
                projection.map {
                    when (it) {
                        Document.COLUMN_DOCUMENT_ID -> node.id
                        Document.COLUMN_DISPLAY_NAME -> node.name
                        Document.COLUMN_MIME_TYPE -> node.mime
                        Document.COLUMN_SIZE -> node.size
                        Document.COLUMN_LAST_MODIFIED -> node.modifiedAt
                        else -> error(it)
                    }
                },
            )
        }
    }

    companion object {
        const val AUTHORITY = "test.documents"

        fun install(): FakeDocuments {
            val info = ProviderInfo().apply {
                authority = AUTHORITY
                exported = true
                grantUriPermissions = true
                readPermission = android.Manifest.permission.MANAGE_DOCUMENTS
                writePermission = android.Manifest.permission.MANAGE_DOCUMENTS
            }
            val provider: ContentProvider = Robolectric.buildContentProvider(FakeDocuments::class.java).create(info).get()
            return provider as FakeDocuments
        }
    }
}
