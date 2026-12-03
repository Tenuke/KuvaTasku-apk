package fi.kuvatasku

import android.content.ContentValues

/** Tekstikohta ei ole mediatiedosto eikä luo median hakemistoriviä. */
data class CollectionItem(val uri: String = "", val mime: String = "", val name: String = "", val text: String? = null) {
    val isText get() = text != null
}

data class Instruction(val id: String, val title: String, val description: String, val location: String,
    val tags: List<String>, val media: List<MediaEntry>, val items: List<CollectionItem>, val cover: TagTarget? = null) {
    fun matches(query: String): Boolean {
        val key = searchKey(query)
        return PhotoMetadata(tags, title, description, location).matches(key) ||
            items.any { it.text?.let { text -> searchKey(text).contains(key) } == true }
    }
}

/** Kokoelman omat tekstit eivät muuta median metatietoja. Kutsu sovelluksen io-jonossa. */
fun MediaStore.instructions(query: String = ""): List<Instruction> {
    val media = entries(collapseAliases = false).associateBy { it.id }
    val links = linkedMapOf<String, MutableList<MediaEntry>>()
    val items = linkedMapOf<String, MutableList<CollectionItem>>()
    readableDatabase.rawQuery("SELECT instruction_id,media_id,body FROM collection_items ORDER BY instruction_id,position", null).use { c ->
        while (c.moveToNext()) {
            val id = c.getString(0)
            if (!c.isNull(2)) items.getOrPut(id) { mutableListOf() }.add(CollectionItem(text = c.getString(2)))
            else media[c.getString(1)]?.let {
                links.getOrPut(id) { mutableListOf() }.add(it)
                items.getOrPut(id) { mutableListOf() }.add(CollectionItem(it.uri, it.mime, it.name))
            }
        }
    }
    val result = mutableListOf<Instruction>()
    readableDatabase.rawQuery("SELECT id,title,description,location,tags,cover_uri,cover_mime,cover_name FROM instructions ORDER BY rowid DESC", null).use { c ->
        while (c.moveToNext()) result.add(Instruction(c.getString(0), c.getString(1), c.getString(2), c.getString(3), parseTags(c.getString(4)), links[c.getString(0)].orEmpty(), items[c.getString(0)].orEmpty(),
            if (c.getString(5).isEmpty()) null else TagTarget(c.getString(5), c.getString(6), c.getString(7))))
    }
    return result.filter { it.matches(query) }
}

/** Vanhan mediapohjaisen kutsun sovitin; sama transaktio molemmille käyttötavoille. */
fun MediaStore.saveInstruction(id: String, title: String, description: String, location: String,
    tags: List<String>, targets: List<TagTarget>): String = saveCollection(id, title, description, location, tags,
        targets.distinctBy { it.uri }.map { CollectionItem(it.uri, it.mime, it.name) })

private fun MediaStore.collectionCover(id: String): TagTarget? = readableDatabase.rawQuery(
    "SELECT cover_uri,cover_mime,cover_name FROM instructions WHERE id=?", arrayOf(id)).use { c ->
    if (!c.moveToFirst() || c.getString(0).isEmpty()) null else TagTarget(c.getString(0), c.getString(1), c.getString(2))
}

fun MediaStore.saveCollection(id: String, title: String, description: String, location: String,
    tags: List<String>, items: List<CollectionItem>, cover: TagTarget? = collectionCover(id)): String {
    require(title.isNotBlank()) { "Anna kokoelmalle otsikko" }
    require(items.isNotEmpty()) { "Lisää vähintään yksi kuva, video tai teksti" }
    require(cover == null || (cover.uri.startsWith("content://") && cover.mime.startsWith("image/"))) { "Kansikuvan tulee olla kuva" }
    val db = writableDatabase
    db.beginTransaction()
    try {
        val values = ContentValues().apply {
            put("id", id); put("title", title.trim()); put("description", description.trim())
            put("location", location.trim()); put("tags", parseTags(tags.joinToString(",")).joinToString("\n"))
            // Puuttuva tai lukukelvoton kansikuva ei saa estää muun kokoelman
            // muokkausta. Viite säilyy, kunnes käyttäjä vaihtaa tai poistaa sen.
            put("cover_uri", cover?.uri.orEmpty()); put("cover_mime", cover?.mime.orEmpty()); put("cover_name", cover?.name.orEmpty())
        }
        if (db.update("instructions", values, "id=?", arrayOf(id)) == 0) db.insertOrThrow("instructions", null, values)
        db.delete("collection_items", "instruction_id=?", arrayOf(id))
        items.forEachIndexed { index, item ->
            val row = ContentValues().apply { put("instruction_id", id); put("position", index) }
            if (item.isText) {
                require(!item.text.isNullOrBlank()) { "Kirjoita tekstikohtaan sisältö" }
                require(item.uri.isEmpty() && item.mime.isEmpty() && item.name.isEmpty()) { "Tekstikohta ei voi sisältää mediaviitettä" }
                row.put("body", item.text)
            } else {
                require(item.uri.startsWith("content://") && (item.mime.startsWith("image/") || item.mime.startsWith("video/"))) { "Virheellinen mediaviite" }
                // Vain liitetty media saa tarvittaessa tyhjän hakemistorivin.
                // Virhe myöhemmässä kohdassa palauttaa myös tämän rivin luonnin.
                val mediaId = find(item.uri)?.id ?: save(item.uri, item.mime, item.name, emptyList(), allowEmpty = true)
                row.put("media_id", mediaId)
            }
            db.insertOrThrow("collection_items", null, row)
        }
        db.setTransactionSuccessful()
        return id
    } finally { db.endTransaction() }
}
