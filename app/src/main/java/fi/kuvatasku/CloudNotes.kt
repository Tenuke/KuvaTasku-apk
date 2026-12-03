package fi.kuvatasku

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteOpenHelper
import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import androidx.exifinterface.media.ExifInterface

data class CloudNote(val account: String, val item: CloudItem, val metadata: PhotoMetadata,
    val state: String, val staged: String = "", val revision: String = UUID.randomUUID().toString())

/** Vain käyttäjän merkinnät. Eri tilien identtiset tiedostotunnisteet ovat eri rivejä.
 * Tämä tietokanta ei muuta puhelimen mediakirjaston hakemistoa. */
class CloudNotes(context: Context, name: String = "onedrive-metadata.db") : SQLiteOpenHelper(context, name, null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE notes(account TEXT NOT NULL,drive TEXT NOT NULL,item TEXT NOT NULL,data TEXT NOT NULL,PRIMARY KEY(account,drive,item))")
    }
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) = Unit
    companion object {
        fun encode(item: CloudItem) = JSONObject().put("id", item.id).put("name", item.name).put("eTag", item.eTag).put("size", item.size)
            .put("parentReference", JSONObject().put("driveId", item.driveId)).put("file", JSONObject().put("mimeType", item.mime))
        fun metadata(value: PhotoMetadata) = JSONObject().put("tags", JSONArray(value.tags)).put("title", value.title).put("description", value.description).put("location", value.location)
        fun decode(data: JSONObject): PhotoMetadata = PhotoMetadata(data.getJSONArray("tags").let { list -> (0 until list.length()).map { list.getString(it) } }, data.optString("title"), data.optString("description"), data.optString("location"))
    }
    fun find(account: String, item: CloudItem): CloudNote? = readableDatabase.rawQuery(
        "SELECT data FROM notes WHERE account=? AND drive=? AND item=?", arrayOf(account, item.driveId, item.id)).use { cursor ->
        if(cursor.moveToFirst()) decodeNote(account, cursor.getString(0)) else null
    }
    private fun decodeNote(account: String, encoded: String): CloudNote {
        val data = JSONObject(encoded)
        return CloudNote(account, OneDriveGraph.parseItem(data.getJSONObject("item"), ""), decode(data.getJSONObject("metadata")), data.getString("state"), data.optString("staged"), data.getString("revision"))
    }
    fun all(account: String): List<CloudNote> = readableDatabase.rawQuery("SELECT data FROM notes WHERE account=?", arrayOf(account)).use { cursor ->
        buildList { while(cursor.moveToNext()) {
            add(decodeNote(account, cursor.getString(0)))
        } }
    }
    fun put(note: CloudNote) {
        val data = JSONObject().put("item", encode(note.item)).put("metadata", metadata(note.metadata)).put("state", note.state).put("staged", note.staged).put("revision", note.revision)
        writableDatabase.insertWithOnConflict("notes", null, ContentValues().apply {
            put("account", note.account); put("drive", note.item.driveId); put("item", note.item.id); put("data", data.toString())
        }, SQLiteDatabase.CONFLICT_REPLACE).also { check(it != -1L) { "Paikallinen tallennus epäonnistui" } }
    }
}

/** Alkuperäinen ja valmisteltu kopio säilyvät epäselvän verkkotuloksen yli.
 * Automaattinen uudelleenlähetys ei ole sallittu: ensin verrataan pilven nykytilaa. */
class CloudMetadata(private val context: Context, private val notes: CloudNotes,
    private val allowWrites: Boolean = BuildConfig.CLOUD_WRITES_VERIFIED,
    private val root: File = File(context.filesDir, "onedrive-edits")) {
    companion object {
        val lock = Any()
        fun supported(mime: String) = mime in setOf("image/jpeg", "image/png", "image/webp", "video/mp4")
        fun read(file: File, mime: String): PhotoMetadata {
            val packet = if(mime == "video/mp4") Mp4Metadata.read(file) else if(supported(mime)) ExifInterface(file).getAttributeBytes(ExifInterface.TAG_XMP)?.toString(Charsets.UTF_8)?.trimEnd('\u0000') else null
            return if(packet.isNullOrBlank()) PhotoMetadata() else XmpMetadata.read(packet)
        }
        fun write(file: File, mime: String, metadata: PhotoMetadata) {
            require(supported(mime)) { "Pilvitallennus tukee JPEG-, PNG- ja WebP-kuvia sekä MP4-videoita" }
            if(mime == "video/mp4") Mp4Metadata.write(file, metadata) else {
                val exif = ExifInterface(file)
                val previous = exif.getAttributeBytes(ExifInterface.TAG_XMP)?.toString(Charsets.UTF_8)?.trimEnd('\u0000')
                val packet = XmpMetadata.write(previous, metadata)
                require(packet.toByteArray().size < 60000) { "Tunnisteet ovat liian pitkät tiedostoon" }
                exif.setAttribute(ExifInterface.TAG_XMP, packet); exif.saveAttributes()
            }
            check(read(file, mime) == metadata) { "Metatietojen tarkistus epäonnistui" }
        }
        fun sameBytes(a: File, b: File): Boolean {
            if(a.length() != b.length()) return false
            a.inputStream().use { left -> b.inputStream().use { right ->
                val x = ByteArray(65536); val y = ByteArray(65536)
                while(true) {
                    val count = left.readNBytes(x, 0, x.size)
                    if(count == 0) return true
                    if(right.readNBytes(y, 0, count) != count) return false
                    for(index in 0 until count) if(x[index] != y[index]) return false
                }
            } }
        }
    }
    init { root.mkdirs() }
    private fun stageFile(id: String): File {
        require(runCatching { UUID.fromString(id) }.isSuccess) { "Palautusviite ei kelpaa" }
        return File(File(root, id), "staged")
    }
    private fun discardCopies(note: CloudNote) {
        if(note.staged.isBlank()) return
        val staged = stageFile(note.staged)
        staged.delete(); File(staged.parentFile, "original").delete(); File(staged.parentFile, "verification").delete(); staged.parentFile?.delete()
    }
    fun local(account: String, item: CloudItem, metadata: PhotoMetadata): CloudNote = synchronized(lock) {
        val old = notes.find(account, item)
        require(old?.state != "uncertain") { context.getString(R.string.tarkista_edellinen_pilvitallennus_ennen_uutta_muutosta) }
        CloudNote(account, item, metadata, "local").also { notes.put(it); old?.let(::discardCopies) }
    }
    fun upload(account: String, item: CloudItem, graph: CloudGateway): CloudNote = synchronized(lock) {
        check(allowWrites) { "Pilvitallennus odottaa palvelun kirjoitusvarmennusta. Tunnisteet on tallennettu paikallisesti." }
        var note = notes.find(account, item) ?: error("Tallenna ensin paikallinen merkintä")
        if(note.state == "uncertain") return@synchronized reconcile(note, graph)
        require(supported(item.mime) && note.item.eTag.isNotBlank()) { "Tiedostosta tarvitaan alkuperäinen versiotieto" }
        val current = graph.item(note.item)
        require(current.eTag == note.item.eTag) { "Pilvitiedosto on muuttunut. Avaa nykyinen versio ennen uutta tallennusta; paikalliset tunnisteet säilyvät." }
        graph.validateWrite(current)
        if(note.staged.isNotBlank()) discardCopies(note)
        val id = UUID.randomUUID().toString()
        val staged = stageFile(id); staged.parentFile!!.mkdirs()
        val original = File(staged.parentFile, "original")
        // Päivitä päiväkirja ennen verkkokirjoitusta. Katkennut lähetys ei hävitä
        // luonnosta eikä sen alkuperäistä tiedostoversiota.
        var journaled = false
        // Track preparation before the first downloaded byte, including process death.
        notes.put(note.copy(state = "preparing", staged = id))
        try {
            graph.download(current, original, 250000000)
            java.io.FileOutputStream(original, true).use { it.fd.sync() }
            check(graph.item(current).eTag == current.eTag) { "Tiedosto muuttui latauksen aikana" }
            original.copyTo(staged)
            val embedded = read(staged, current.mime)
            val written = embedded.copy(tags = note.metadata.tags)
            write(staged, current.mime, written)
            java.io.FileOutputStream(staged, true).use { it.fd.sync() }
            note = note.copy(metadata = written, staged = id, state = "uncertain")
            notes.put(note)
            journaled = true
            try { graph.replace(current, staged) } catch(error: OneDriveGraph.GraphFailure) {
                if(error.status in listOf(401, 403, 404, 409, 412, 429)) {
                    notes.put(note.copy(state = "local", staged = ""))
                    staged.delete(); original.delete(); staged.parentFile?.delete()
                }
                throw error
            }
            reconcile(note, graph)
        } finally {
            // Before a durable uncertain row there cannot have been a PUT.
            if (!journaled) { notes.put(note.copy(state = "local", staged = "")); staged.delete(); original.delete(); staged.parentFile?.delete() }
        }
    }
    fun reconcile(note: CloudNote, graph: CloudGateway): CloudNote = synchronized(lock) {
        val staged = stageFile(note.staged)
        val current = graph.item(note.item)
        val checkFile = File(staged.parentFile, "verification")
        try {
            graph.download(current, checkFile, 250000000)
            check(graph.item(current).eTag == current.eTag) { "Tiedosto muuttui tarkistuksen aikana" }
            if(sameBytes(staged, checkFile)) {
                val synced = note.copy(item = current, state = "synced", staged = "")
                notes.put(synced)
                staged.delete(); File(staged.parentFile, "original").delete(); return@synchronized synced
            }
            // Palvelin ei vastannut varmasti: muuttumaton eTag sallii vain uuden
            // käyttäjän käynnistämän ehdollisen yrityksen, ei taustaylikirjoitusta.
            if(current.eTag == note.item.eTag) notes.put(note.copy(state = "local"))
            error("Pilvitallennusta ei voitu vahvistaa. Paikalliset tunnisteet ja palautuskopiot säilyvät.")
        } finally { checkFile.delete() }
    }
    /** Käyttäjän erikseen valitsema ristiriidan ratkaisu yhdistää molempien
     * versioiden tunnisteet. Tämä ei itsessään kirjoita mitään pilveen. */
    fun rebase(account: String, item: CloudItem, graph: CloudGateway, draftTags: List<String>? = null): CloudNote = synchronized(lock) {
        val old = notes.find(account, item) ?: error("Paikallinen merkintä puuttuu")
        val current = graph.item(item)
        val file = File(context.cacheDir, "cloud-rebase-${UUID.randomUUID()}")
        try {
            graph.download(current, file, 250000000)
            check(graph.item(current).eTag == current.eTag) { "Pilvitiedosto muuttui latauksen aikana" }
            val embedded = read(file, current.mime)
            val merged = embedded.copy(tags = parseTags((embedded.tags + (draftTags ?: old.metadata.tags)).joinToString(",")))
            CloudNote(account, current, merged, "local").also { notes.put(it); if(old.staged.isNotBlank()) { val previous = stageFile(old.staged); previous.delete(); File(previous.parentFile, "original").delete(); previous.parentFile?.delete() } }
        } finally { file.delete() }
    }
}
