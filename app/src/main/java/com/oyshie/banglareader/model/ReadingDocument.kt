package com.oyshie.banglareader.model

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Where a block of text came from. */
enum class BlockSource { OCR, TYPED }

/**
 * One piece of the document in reading order, usually a paragraph.
 * Speech, bookmarks and the saved reading position all point at a block's [id],
 * so they keep working after the person edits, merges or reorders blocks.
 */
data class ReadingBlock(
    val id: String = newId(),
    var page: Int,
    var text: String,
    /** OCR confidence 0–100. Typed text is always 100. */
    var confidence: Int,
    val source: BlockSource,
    /** True once the person has checked or edited the block. */
    var reviewed: Boolean = false,
) {
    /** OCR text that the engine was unsure about and nobody has checked yet. */
    val isUncertain: Boolean
        get() = source == BlockSource.OCR && !reviewed && confidence < UNCERTAIN_BELOW

    companion object {
        /** Blocks below this OCR confidence are flagged for review. Not an accuracy claim. */
        const val UNCERTAIN_BELOW = 70
    }
}

data class Bookmark(
    val id: String = newId(),
    val blockId: String,
    val createdAt: Long,
)

/** Kind of input a document was made from. */
enum class SourceType { CAMERA, IMAGE, PDF, TYPED }

/**
 * A document the person has imported, with its blocks in reading order,
 * bookmarks and last reading position. Stored only on the phone.
 */
class ReadingDocument(
    val id: String = newId(),
    var title: String,
    val createdAt: Long,
    var updatedAt: Long = createdAt,
    val sourceType: SourceType,
    /** False when a PDF import was stopped before every page was read. */
    var complete: Boolean = true,
    var pageCount: Int = 1,
    var lastBlockId: String? = null,
    val blocks: MutableList<ReadingBlock> = mutableListOf(),
    val bookmarks: MutableList<Bookmark> = mutableListOf(),
) {
    val uncertainCount: Int get() = blocks.count { it.isUncertain }

    fun indexOfBlock(blockId: String?): Int =
        if (blockId == null) -1 else blocks.indexOfFirst { it.id == blockId }

    /** Index to start reading from: the saved position, or the first block. */
    fun resumeIndex(): Int = indexOfBlock(lastBlockId).coerceAtLeast(0)

    /** Moves a block one step up (-1) or down (+1). Returns its new index, or -1 if it can't move. */
    fun moveBlock(index: Int, direction: Int): Int {
        val target = index + direction
        if (index !in blocks.indices || target !in blocks.indices) return -1
        val b = blocks.removeAt(index)
        blocks.add(target, b)
        return target
    }

    /**
     * Joins block [index] with the block after it. Bookmarks and the reading
     * position that pointed at the second block move to the joined block.
     */
    fun mergeWithNext(index: Int): Boolean {
        if (index !in blocks.indices || index + 1 !in blocks.indices) return false
        val first = blocks[index]
        val second = blocks.removeAt(index + 1)
        first.text = first.text.trimEnd() + " " + second.text.trimStart()
        first.confidence = minOf(first.confidence, second.confidence)
        first.reviewed = first.reviewed && second.reviewed
        bookmarks.replaceAll { if (it.blockId == second.id) it.copy(blockId = first.id) else it }
        if (lastBlockId == second.id) lastBlockId = first.id
        return true
    }

    /** Removes a block and any bookmarks on it. The reading position moves to a neighbour. */
    fun deleteBlock(index: Int): Boolean {
        if (index !in blocks.indices) return false
        val removed = blocks.removeAt(index)
        bookmarks.removeAll { it.blockId == removed.id }
        if (lastBlockId == removed.id) {
            lastBlockId = blocks.getOrNull(index)?.id ?: blocks.getOrNull(index - 1)?.id
        }
        return true
    }

    /** Adds a bookmark on a block unless it already has one. Returns false if it already existed. */
    fun addBookmark(blockId: String, now: Long): Boolean {
        if (bookmarks.any { it.blockId == blockId }) return false
        bookmarks.add(Bookmark(blockId = blockId, createdAt = now))
        return true
    }

    /** Bookmarks in reading order, skipping any whose block is gone. */
    fun bookmarksInOrder(): List<Pair<Bookmark, Int>> =
        bookmarks.mapNotNull { bm -> indexOfBlock(bm.blockId).takeIf { it >= 0 }?.let { bm to it } }
            .sortedBy { it.second }

    fun toJson(): JSONObject = JSONObject().apply {
        put("version", 1)
        put("id", id)
        put("title", title)
        put("createdAt", createdAt)
        put("updatedAt", updatedAt)
        put("sourceType", sourceType.name)
        put("complete", complete)
        put("pageCount", pageCount)
        put("lastBlockId", lastBlockId ?: JSONObject.NULL)
        put("blocks", JSONArray().apply {
            blocks.forEach { b ->
                put(JSONObject().apply {
                    put("id", b.id)
                    put("page", b.page)
                    put("text", b.text)
                    put("confidence", b.confidence)
                    put("source", b.source.name)
                    put("reviewed", b.reviewed)
                })
            }
        })
        put("bookmarks", JSONArray().apply {
            bookmarks.forEach { m ->
                put(JSONObject().apply {
                    put("id", m.id)
                    put("blockId", m.blockId)
                    put("createdAt", m.createdAt)
                })
            }
        })
    }

    companion object {
        fun fromJson(o: JSONObject): ReadingDocument {
            val doc = ReadingDocument(
                id = o.getString("id"),
                title = o.getString("title"),
                createdAt = o.getLong("createdAt"),
                updatedAt = o.optLong("updatedAt", o.getLong("createdAt")),
                sourceType = enumOr(o.optString("sourceType"), SourceType.TYPED),
                complete = o.optBoolean("complete", true),
                pageCount = o.optInt("pageCount", 1),
                lastBlockId = if (o.isNull("lastBlockId")) null else o.optString("lastBlockId"),
            )
            val blocks = o.optJSONArray("blocks") ?: JSONArray()
            for (i in 0 until blocks.length()) {
                val b = blocks.getJSONObject(i)
                doc.blocks.add(
                    ReadingBlock(
                        id = b.getString("id"),
                        page = b.optInt("page", 1),
                        text = b.getString("text"),
                        confidence = b.optInt("confidence", 100),
                        source = enumOr(b.optString("source"), BlockSource.TYPED),
                        reviewed = b.optBoolean("reviewed", false),
                    )
                )
            }
            val marks = o.optJSONArray("bookmarks") ?: JSONArray()
            for (i in 0 until marks.length()) {
                val m = marks.getJSONObject(i)
                doc.bookmarks.add(Bookmark(m.getString("id"), m.getString("blockId"), m.optLong("createdAt")))
            }
            return doc
        }

        private inline fun <reified T : Enum<T>> enumOr(name: String?, fallback: T): T =
            enumValues<T>().firstOrNull { it.name == name } ?: fallback
    }
}

fun newId(): String = UUID.randomUUID().toString()
