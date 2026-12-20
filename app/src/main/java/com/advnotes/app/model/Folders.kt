package com.advnotes.app.model

import kotlinx.serialization.Serializable

/** A folder of the library; [parent] null is the top level. */
@Serializable
data class Folder(val id: String = newId(), val name: String, val parent: String? = null, val color: Int = 0xFF3F7BE0.toInt())

/** Folders can be nested this deep. */
const val MAX_FOLDER_DEPTH = 15

/** Questions about the folder tree; a folder whose parent is gone counts as top level. */
class FolderTree(val all: List<Folder>) {
    private val byId = all.associateBy { it.id }
    operator fun get(id: String?): Folder? = id?.let(byId::get)
    fun children(id: String?): List<Folder> = all.filter { f -> if (id == null) this[f.parent] == null else f.parent == id }.sortedBy { it.name.lowercase() }

    /** From the top level down to [id], itself included. */
    fun path(id: String?): List<Folder> {
        val out = ArrayList<Folder>(); var f = this[id]
        while (f != null && out.size <= all.size) { out.add(0, f); f = this[f.parent] }
        return out
    }
    /** 1 for a top-level folder; 0 for the top level itself. */
    fun depth(id: String?): Int = path(id).size
    /** [id] and everything inside it. */
    fun subtree(id: String): Set<String> {
        val out = linkedSetOf(id); var found = true
        while (found) found = out.addAll(all.filter { it.parent in out }.map { it.id })
        return out
    }
    private fun height(id: String): Int = subtree(id).maxOf { depth(it) } - depth(id) + 1
    fun canCreateIn(parent: String?): Boolean = depth(parent) < MAX_FOLDER_DEPTH
    /** Not into itself or anything inside it, and not so deep that its own folders no longer fit. */
    fun canMove(id: String, to: String?): Boolean = to !in subtree(id) && depth(to) + height(id) <= MAX_FOLDER_DEPTH
    /** The whole tree, every folder followed by what is in it. */
    fun flat(from: String? = null): List<Folder> = children(from).flatMap { listOf(it) + flat(it.id) }
}
