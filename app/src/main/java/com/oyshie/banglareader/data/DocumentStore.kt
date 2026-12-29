package com.oyshie.banglareader.data

import android.content.Context
import android.util.AtomicFile
import com.oyshie.banglareader.model.ReadingDocument
import org.json.JSONObject
import java.io.File

/**
 * Saves documents as small JSON files in the app's private storage.
 * Nothing leaves the phone, and Android removes the files if the app is uninstalled.
 */
class DocumentStore(context: Context) {

    private val dir = File(context.filesDir, "documents").apply { mkdirs() }

    private fun fileFor(id: String) = AtomicFile(File(dir, "$id.json"))

    fun save(doc: ReadingDocument) {
        doc.updatedAt = System.currentTimeMillis()
        val file = fileFor(doc.id)
        val out = file.startWrite()
        try {
            out.write(doc.toJson().toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
    }

    fun load(id: String): ReadingDocument? = try {
        val bytes = fileFor(id).readFully()
        ReadingDocument.fromJson(JSONObject(String(bytes, Charsets.UTF_8)))
    } catch (e: Exception) {
        null
    }

    private fun files() = (dir.listFiles { f -> f.name.endsWith(".json") } ?: emptyArray()).toList()

    /**
     * All documents, most recently used first. Damaged files are skipped. A file that did not
     * change since the last time is not read again, so a long list opens quickly.
     */
    fun list(): List<ReadingDocument> = synchronized(known) {
        val files = files()
        known.keys.retainAll(files.map { it.path }.toSet())
        files.mapNotNull { f ->
            val state = f.lastModified() to f.length()
            val before = known[f.path]
            if (before?.state == state) before.doc
            else load(f.name.removeSuffix(".json"))?.also { known[f.path] = Known(state, it) }
        }.sortedByDescending { it.updatedAt }
    }

    /** The document used last that has text, without reading all the others. */
    fun newest(): ReadingDocument? = files().sortedByDescending { it.lastModified() }
        .firstNotNullOfOrNull { f -> load(f.name.removeSuffix(".json"))?.takeIf { it.blocks.isNotEmpty() } }

    fun delete(id: String) {
        fileFor(id).delete()
    }

    private class Known(val state: Pair<Long, Long>, val doc: ReadingDocument)

    private companion object {
        val known = mutableMapOf<String, Known>()
    }
}
