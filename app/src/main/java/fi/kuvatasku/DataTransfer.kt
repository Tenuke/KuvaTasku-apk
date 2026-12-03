package fi.kuvatasku

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.util.UUID

data class TransferReference(val placeholderUri: String, val sourceUri: String, val mime: String, val name: String,
    val mediaCount: Int, val coverCount: Int)

data class TransferResult(val mediaCount: Int, val collectionCount: Int, val cloudNoteCount: Int, val pendingReferenceCount: Int)

/** Versioned, password-encrypted app-data transfer. Original media and MSAL tokens are never included. */
object DataTransfer {
    private const val FORMAT = "fi.kuvatasku.transfer"
    private const val FORMAT_VERSION = 1

    fun snapshot(context: Context, store: MediaStore, cloudNotes: CloudNotes): JSONObject {
        check(MetadataRepository(context, store).recoveryUris().isEmpty()) {
            "Edellinen tiedostotallennus odottaa palautusta. Palauta tiedosto ensin KuvaTaskun Tiedot-näkymässä."
        }
        val notes = cloudNotes.transferSnapshot()
        check(notes.none { it.state == "uncertain" || it.state == "preparing" }) {
            "OneDrive-tallennus odottaa tarkistusta. Tarkista keskeneräinen pilvitallennus ennen varmuuskopiointia."
        }
        val cloud = JSONArray()
        notes.forEach { cloud.put(encodeCloudNote(it)) }
        val settings = AppSettings(context)
        val folders = JSONObject()
        context.getSharedPreferences("onedrive", Context.MODE_PRIVATE).all
            .filterKeys { it.startsWith("folder:") }
            .forEach { (key, value) -> if (value is String) folders.put(key, value) }
        return JSONObject()
            .put("format", FORMAT)
            .put("version", FORMAT_VERSION)
            .put("backupId", UUID.randomUUID().toString())
            .put("createdAt", System.currentTimeMillis())
            .put("local", store.transferSnapshot())
            .put("cloudNotes", cloud)
            .put("oneDriveFolders", folders)
            .put("display", JSONObject().put("grid", settings.gridSize).put("oldest", settings.oldestFirst).put("appearance", settings.appearance).put("searchSource", settings.searchSource))
    }

    fun validate(data: JSONObject) {
        require(data.getString("format") == FORMAT) { "Tämä ei ole KuvaTaskun varmuuskopio." }
        require(data.getInt("version") == FORMAT_VERSION) { "Varmuuskopion versiota ei tueta tässä sovellusversiossa." }
        UUID.fromString(data.getString("backupId"))
        val local = data.getJSONObject("local")
        val media = local.getJSONArray("media")
        val mediaIds = mutableSetOf<String>()
        val mediaUris = mutableSetOf<String>()
        for (i in 0 until media.length()) {
            val item = media.getJSONObject(i)
            require(item.getString("id").isNotBlank() && mediaIds.add(item.getString("id"))) { "Varmuuskopiossa on virheellinen media-ID." }
            requireContentUri(item.getString("uri"))
            require(item.getString("mime").let { it.startsWith("image/") || it.startsWith("video/") }) { "Varmuuskopiossa on tukematon mediatyyppi." }
            require(mediaUris.add(item.getString("uri"))) { "Varmuuskopiossa on toistuva mediatiedosto." }
            item.getJSONArray("tags").requireStrings()
        }
        val collections = local.getJSONArray("collections")
        val collectionIds = mutableSetOf<String>()
        for (i in 0 until collections.length()) {
            val collection = collections.getJSONObject(i)
            require(collection.getString("id").isNotBlank() && collectionIds.add(collection.getString("id"))) { "Varmuuskopiossa on virheellinen kokoelma-ID." }
            collection.getJSONArray("tags").requireStrings()
            val coverUri = collection.optString("coverUri")
            if (coverUri.isNotBlank()) {
                requireContentUri(coverUri)
                require(collection.getString("coverMime").startsWith("image/")) { "Kansikuvan mediatyyppi on virheellinen." }
            }
            val items = collection.getJSONArray("items")
            require(items.length() > 0) { "Varmuuskopiossa on tyhjä kokoelma." }
            for (j in 0 until items.length()) {
                val part = items.getJSONObject(j)
                when (part.getString("type")) {
                    "media" -> require(part.getString("mediaId") in mediaIds) { "Kokoelmasta puuttuu media." }
                    "text" -> require(part.getString("text").isNotBlank()) { "Kokoelmassa on tyhjä tekstikohta." }
                    else -> error("Varmuuskopion kokoelmakohdan tyyppiä ei tueta.")
                }
            }
        }
        val notes = data.getJSONArray("cloudNotes")
        for (i in 0 until notes.length()) {
            val note = notes.getJSONObject(i)
            require(note.getString("account").isNotBlank())
            require(note.getString("state") == "local" || note.getString("state") == "synced") {
                "Varmuuskopiossa on keskeneräinen OneDrive-muutos. Selvitä se vanhassa puhelimessa ennen siirtoa."
            }
            val item = note.getJSONObject("item")
            require(item.getString("driveId").isNotBlank() && item.getString("id").isNotBlank())
            note.getJSONObject("metadata").getJSONArray("tags").requireStrings()
        }
        val display = data.getJSONObject("display")
        require(display.getInt("grid") in 0..2 && display.getInt("appearance") in 0..2)
        require(display.optInt("searchSource", 0) in 0..2)
    }

    fun restore(context: Context, store: MediaStore, cloudNotes: CloudNotes, data: JSONObject): TransferResult {
        validate(data)
        check(MetadataRepository(context, store).recoveryUris().isEmpty()) {
            "Keskeneräinen tiedostopalautus on ensin ratkaistava nykyisellä puhelimella."
        }
        val local = data.getJSONObject("local")
        val restoredCloud = decodeCloudNotes(data.getJSONArray("cloudNotes"))
        val localCounts = store.restoreTransferSnapshot(local, data.getString("backupId"))
        cloudNotes.restoreTransfer(restoredCloud)
        val folders = context.getSharedPreferences("onedrive", Context.MODE_PRIVATE)
        folders.edit().also { edit ->
            val imported = data.getJSONObject("oneDriveFolders")
            imported.keys().forEach { key -> if (!folders.contains(key)) edit.putString(key, imported.getString(key)) }
        }.apply()
        data.getJSONObject("display").let { display ->
            AppSettings(context).apply {
                gridSize = display.getInt("grid")
                oldestFirst = display.getBoolean("oldest")
                appearance = display.getInt("appearance")
                searchSource = display.optInt("searchSource", 0)
            }
        }
        return TransferResult(localCounts.first, localCounts.second, restoredCloud.size, store.pendingTransferReferences().size)
    }

    fun encodeEncrypted(data: JSONObject, password: CharArray): ByteArray {
        validate(data)
        return TransferCipher.encodeEncrypted(data.toString().toByteArray(Charsets.UTF_8), password)
    }

    fun readEncrypted(input: InputStream, password: CharArray): JSONObject =
        JSONObject(TransferCipher.readEncrypted(input, password).toString(Charsets.UTF_8)).also(::validate)
    private fun requireContentUri(value: String) {
        require(Uri.parse(value).scheme == "content") { "Varmuuskopiossa on virheellinen tiedostoviite." }
    }

    private fun JSONArray.requireStrings() {
        for (i in 0 until length()) require(get(i) is String)
    }

    private fun encodeCloudNote(note: CloudNote) = JSONObject()
        .put("account", note.account)
        .put("item", CloudNotes.encode(note.item))
        .put("metadata", CloudNotes.metadata(note.metadata))
        .put("state", note.state)
        .put("revision", note.revision)

    private fun decodeCloudNotes(values: JSONArray): List<CloudNote> = buildList {
        for (i in 0 until values.length()) {
            val item = values.getJSONObject(i)
            add(CloudNote(item.getString("account"), OneDriveGraph.parseItem(item.getJSONObject("item"), ""),
                CloudNotes.decode(item.getJSONObject("metadata")), item.getString("state"), "", item.getString("revision")))
        }
    }
}

/** JSON snapshot is made under one SQLite read transaction; media bytes are never read. */
private fun MediaStore.transferSnapshot(): JSONObject {
    val db = readableDatabase
    db.beginTransaction()
    try {
        val pending = mutableMapOf<String, String>()
        db.rawQuery("SELECT placeholder_uri,source_uri FROM restore_refs", null).use { c ->
            while (c.moveToNext()) pending[c.getString(0)] = c.getString(1)
        }
        val media = JSONArray()
        db.rawQuery("SELECT m.id,m.uri,m.mime,m.name,m.title,m.description,m.location,t.name FROM media m LEFT JOIN media_tags mt ON mt.media_id=m.id LEFT JOIN tags t ON t.tag_key=mt.tag_key ORDER BY m.rowid,t.name", null).use { c ->
            var id: String? = null
            var row: JSONObject? = null
            while (c.moveToNext()) {
                val nextId = c.getString(0)
                if (nextId != id) {
                    id = nextId
                    val uri = c.getString(1)
                    row = JSONObject().put("id", id).put("uri", pending[uri] ?: uri).put("mime", c.getString(2))
                        .put("name", c.getString(3)).put("title", c.getString(4)).put("description", c.getString(5))
                        .put("location", c.getString(6)).put("tags", JSONArray())
                    media.put(row)
                }
                if (!c.isNull(7)) row?.getJSONArray("tags")?.put(c.getString(7))
            }
        }
        val collections = JSONArray()
        db.rawQuery("SELECT id,title,description,location,tags,cover_uri,cover_mime,cover_name FROM instructions ORDER BY rowid", null).use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0)
                val cover = c.getString(5)
                val items = JSONArray()
                db.rawQuery("SELECT media_id,body FROM collection_items WHERE instruction_id=? ORDER BY position", arrayOf(id)).use { rows ->
                    while (rows.moveToNext()) {
                        if (rows.isNull(0)) items.put(JSONObject().put("type", "text").put("text", rows.getString(1)))
                        else items.put(JSONObject().put("type", "media").put("mediaId", rows.getString(0)))
                    }
                }
                collections.put(JSONObject().put("id", id).put("title", c.getString(1)).put("description", c.getString(2))
                    .put("location", c.getString(3)).put("tags", JSONArray(parseTags(c.getString(4))))
                    .put("coverUri", if (cover.isEmpty()) "" else pending[cover] ?: cover)
                    .put("coverMime", c.getString(6)).put("coverName", c.getString(7)).put("items", items))
            }
        }
        db.setTransactionSuccessful()
        return JSONObject().put("media", media).put("collections", collections)
    } finally { db.endTransaction() }
}

/** Adds imported records without deleting or replacing existing local records. Re-importing the same file is safe. */
private fun MediaStore.restoreTransferSnapshot(local: JSONObject, backupId: String): Pair<Int, Int> {
    val db = writableDatabase
    val mediaValues = local.getJSONArray("media")
    val collections = local.getJSONArray("collections")
    val placeholders = mutableMapOf<String, String>()
    val refsToAdd = linkedMapOf<String, TransferReference>()
    db.beginTransaction()
    try {
        for (i in 0 until mediaValues.length()) {
            val item = mediaValues.getJSONObject(i)
            val id = item.getString("id")
            val sourceUri = item.getString("uri")
            val oldUri = db.rawQuery("SELECT uri FROM media WHERE id=?", arrayOf(id)).use { if (it.moveToFirst()) it.getString(0) else null }
            val targetUri = oldUri ?: placeholders.getOrPut(sourceUri) { placeholder(backupId, sourceUri) }
            placeholders[sourceUri] = targetUri
            if (oldUri == null) {
                db.insertOrThrow("media", null, ContentValues().apply {
                    put("id", id); put("uri", targetUri); put("identity_key", targetUri); put("mime", item.getString("mime")); put("name", item.getString("name"))
                    put("title", item.getString("title")); put("description", item.getString("description")); put("location", item.getString("location"))
                })
                refsToAdd[targetUri] = TransferReference(targetUri, sourceUri, item.getString("mime"), item.getString("name"), 1, 0)
            }
            val tags = item.getJSONArray("tags")
            for (j in 0 until tags.length()) {
                val name = tags.getString(j)
                val key = searchKey(name)
                db.insertWithOnConflict("tags", null, ContentValues().apply { put("tag_key", key); put("name", name) }, SQLiteDatabase.CONFLICT_IGNORE)
                db.insertWithOnConflict("media_tags", null, ContentValues().apply { put("media_id", id); put("tag_key", key) }, SQLiteDatabase.CONFLICT_IGNORE)
            }
        }
        for (i in 0 until collections.length()) {
            val collection = collections.getJSONObject(i)
            val id = collection.getString("id")
            val exists = db.rawQuery("SELECT 1 FROM instructions WHERE id=?", arrayOf(id)).use { it.moveToFirst() }
            if (exists) continue
            val sourceCover = collection.optString("coverUri")
            val coverUri = if (sourceCover.isBlank()) "" else placeholders.getOrPut(sourceCover) { placeholder(backupId, sourceCover) }
            db.insertOrThrow("instructions", null, ContentValues().apply {
                put("id", id); put("title", collection.getString("title")); put("description", collection.getString("description"))
                put("location", collection.getString("location")); put("tags", collection.getJSONArray("tags").strings().joinToString("\n"))
                put("cover_uri", coverUri); put("cover_mime", collection.optString("coverMime")); put("cover_name", collection.optString("coverName"))
            })
            if (sourceCover.isNotBlank()) {
                val ref = refsToAdd[coverUri]
                refsToAdd[coverUri] = ref?.copy(coverCount = ref.coverCount + 1)
                    ?: TransferReference(coverUri, sourceCover, collection.getString("coverMime"), collection.getString("coverName"), 0, 1)
            }
            val items = collection.getJSONArray("items")
            for (position in 0 until items.length()) {
                val item = items.getJSONObject(position)
                val values = ContentValues().apply { put("instruction_id", id); put("position", position) }
                when (item.getString("type")) {
                    "media" -> values.put("media_id", item.getString("mediaId"))
                    "text" -> values.put("body", item.getString("text"))
                }
                db.insertOrThrow("collection_items", null, values)
            }
        }
        refsToAdd.values.forEach { ref ->
            db.insertWithOnConflict("restore_refs", null, ContentValues().apply {
                put("placeholder_uri", ref.placeholderUri); put("source_uri", ref.sourceUri); put("mime", ref.mime); put("name", ref.name)
            }, SQLiteDatabase.CONFLICT_IGNORE)
        }
        db.setTransactionSuccessful()
        return mediaValues.length() to collections.length()
    } finally { db.endTransaction() }
}

private fun placeholder(backupId: String, sourceUri: String): String {
    val id = UUID.nameUUIDFromBytes("$backupId\n$sourceUri".toByteArray(Charsets.UTF_8))
    return "content://fi.kuvatasku.restore/$id"
}

private fun JSONArray.strings() = buildList { for (i in 0 until length()) add(getString(i)) }

fun MediaStore.pendingTransferReferences(): List<TransferReference> {
    val refs = mutableListOf<TransferReference>()
    readableDatabase.rawQuery("SELECT r.placeholder_uri,r.source_uri,r.mime,r.name,(SELECT COUNT(*) FROM media m WHERE m.uri=r.placeholder_uri),(SELECT COUNT(*) FROM instructions i WHERE i.cover_uri=r.placeholder_uri) FROM restore_refs r ORDER BY r.name", null).use { c ->
        while (c.moveToNext()) refs.add(TransferReference(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getInt(4), c.getInt(5)))
    }
    return refs
}

fun MediaStore.relinkTransferReference(reference: TransferReference, target: Uri, mime: String, name: String, context: Context) {
    require(target.scheme == "content" && (mime.startsWith("image/") || mime.startsWith("video/"))) { "Valitse kuva tai video." }
    require((reference.mime.startsWith("image/") && mime.startsWith("image/")) || (reference.mime.startsWith("video/") && mime.startsWith("video/"))) {
        "Valitun tiedoston mediatyyppi ei vastaa siirrettävää tiedostoa."
    }
    val db = writableDatabase
    db.beginTransaction()
    try {
        val current = db.rawQuery("SELECT source_uri FROM restore_refs WHERE placeholder_uri=?", arrayOf(reference.placeholderUri)).use {
            if (it.moveToFirst()) it.getString(0) else error("Tämä tiedostoviite on jo yhdistetty.")
        }
        require(current == reference.sourceUri) { "Tiedostoviite muuttui. Päivitä näkymä ja yritä uudelleen." }
        val duplicate = db.rawQuery("SELECT id FROM media WHERE uri=? AND uri<>?", arrayOf(target.toString(), reference.placeholderUri)).use { it.moveToFirst() }
        require(!duplicate) { "Valitulla tiedostolla on jo KuvaTaskun merkintä. Nykyisiä tietoja ei muutettu." }
        val changedMedia = db.update("media", ContentValues().apply {
            put("uri", target.toString()); put("identity_key", PhoneGallery(context).key(target.toString())); put("mime", mime); put("name", name)
        }, "uri=?", arrayOf(reference.placeholderUri))
        val changedCovers = db.update("instructions", ContentValues().apply {
            put("cover_uri", target.toString()); put("cover_mime", mime); put("cover_name", name)
        }, "cover_uri=?", arrayOf(reference.placeholderUri))
        check(changedMedia + changedCovers > 0) { "Yhdistettävää tiedostoviitettä ei löytynyt." }
        db.delete("restore_refs", "placeholder_uri=?", arrayOf(reference.placeholderUri))
        check(current.isNotBlank())
        db.setTransactionSuccessful()
    } finally { db.endTransaction() }
}

fun CloudNotes.transferSnapshot(): List<CloudNote> {
    val result = mutableListOf<CloudNote>()
    readableDatabase.beginTransaction()
    try {
        readableDatabase.rawQuery("SELECT account,data FROM notes ORDER BY rowid", null).use { c ->
            while (c.moveToNext()) {
                val note = run {
                    val data = JSONObject(c.getString(1))
                    CloudNote(c.getString(0), OneDriveGraph.parseItem(data.getJSONObject("item"), ""), CloudNotes.decode(data.getJSONObject("metadata")),
                        data.getString("state"), data.optString("staged"), data.getString("revision"))
                }
                check(note.state == "local" || note.state == "synced") {
                    "OneDrive-merkintä ${note.item.name} odottaa selvitystä. Selvitä keskeneräinen pilvitallennus ennen varmuuskopiointia."
                }
                result.add(note.copy(staged = ""))
            }
        }
        readableDatabase.setTransactionSuccessful()
    } finally { readableDatabase.endTransaction() }
    return result
}

fun CloudNotes.restoreTransfer(notes: List<CloudNote>) {
    val db = writableDatabase
    db.beginTransaction()
    try {
        notes.forEach { note ->
            check(note.state == "local" || note.state == "synced")
            val data = JSONObject().put("item", CloudNotes.encode(note.item)).put("metadata", CloudNotes.metadata(note.metadata))
                .put("state", note.state).put("staged", "").put("revision", note.revision)
            db.insertWithOnConflict("notes", null, ContentValues().apply {
                put("account", note.account); put("drive", note.item.driveId); put("item", note.item.id); put("data", data.toString())
            }, SQLiteDatabase.CONFLICT_IGNORE)
        }
        db.setTransactionSuccessful()
    } finally { db.endTransaction() }
}
