package fi.kuvatasku

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore as AndroidMediaStore
import android.system.Os
import androidx.exifinterface.media.ExifInterface
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import android.util.AtomicFile

data class MetadataTarget(val uri: String, val mime: String, val name: String, val metadata: PhotoMetadata, val fileMetadata: PhotoMetadata? = null)

/** Muokkaa vain paikallista MediaStore-tiedostoa. Ei pilvipalveluntarjoajien kirjoitusvirtoja.
 * Valmistelu tehdään yksityiseen hakemistoon ilman kuvan, videon tai äänen uudelleenpakkausta. Alkuperäiset
 * säilyvät palautuspäiväkirjassa kunnes sekä tiedostot että SQLite-transaktio valmistuvat.
 */
class MetadataRepository(private val context: Context, private val store: MediaStore,
    private val root: File = File(context.filesDir, "metadata-transactions")) {
    companion object {
        fun storesInFile(mime: String) = !mime.startsWith("video/") || mime == "video/mp4"
    }
    private val resolver get() = context.contentResolver
    private val journal get() = AtomicFile(File(root, "pending.json"))

    fun mediaUri(value: String): Uri {
        val uri = Uri.parse(value)
        val mapped = if (uri.authority == "media") uri else AndroidMediaStore.getMediaUri(context, uri)
        require(mapped?.authority == "media" && mapped.pathSegments.lastOrNull()?.toLongOrNull() != null) {
            "Tiedostoon voi tallentaa vain puhelimen paikallisessa mediakirjastossa."
        }
        return mapped
    }
    private fun checkType(mime: String) {
        require(mime in listOf("image/jpeg", "image/png", "image/webp", "video/mp4")) { "Tiedostotallennus tukee JPEG-, PNG- ja WebP-kuvia sekä MP4-videoita." }
    }
    private fun original(uri: Uri) = AndroidMediaStore.setRequireOriginal(uri)
    private fun xmp(exif: ExifInterface): String? = exif.getAttributeBytes(ExifInterface.TAG_XMP)?.toString(Charsets.UTF_8)?.trimEnd('\u0000')
    fun read(target: TagTarget): PhotoMetadata {
        val cached = store.find(target.uri)?.metadata ?: PhotoMetadata()
        if (target.mime !in listOf("image/jpeg", "image/png", "image/webp", "video/mp4")) return cached
        val packet = if (target.mime == "video/mp4") {
            val descriptor = resolver.openFileDescriptor(original(mediaUri(target.uri)), "r") ?: error("Videota ei voi lukea")
            android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { Mp4Metadata.read(it.channel) }
        } else resolver.openInputStream(original(mediaUri(target.uri)))?.use { xmp(ExifInterface(it)) }
        // Vanhoja tietokantatunnisteita ei migroida kaikkiin kuviin ilman käyttäjän tallennusta.
        return if (XmpMetadata.hasFields(packet)) XmpMetadata.read(packet).let { embedded ->
            // Ennen tiedostotallennusta lisätyt paikalliset tunnisteet säilyvät myös silloin,
            // kun kuvassa on jo jonkin muun ohjelman kirjoittamia XMP-avainsanoja.
            embedded.copy(tags = parseTags((embedded.tags + cached.tags).joinToString(",")))
        } else cached
    }
    fun withAddedTags(target: TagTarget, added: List<String>): MetadataTarget {
        val embedded = read(target)
        val local = store.find(target.uri)?.metadata ?: embedded
        val tags = parseTags((embedded.tags + local.tags + added).joinToString(","))
        return MetadataTarget(target.uri, target.mime, target.name, local.copy(tags = tags), embedded.copy(tags = tags))
    }
    fun recoveryUris(): List<Uri> = if (!journal.baseFile.exists()) emptyList() else {
        val data = JSONObject(journal.openRead().bufferedReader().use { it.readText() })
        val files = data.getJSONArray("files")
        (0 until files.length()).map { Uri.parse(files.getJSONObject(it).getString("uri")) }
    }
    private fun persist(data: JSONObject) {
        val stream = journal.startWrite()
        try { stream.write(data.toString().toByteArray(Charsets.UTF_8)); journal.finishWrite(stream) }
        catch (error: Throwable) { journal.failWrite(stream); throw error }
    }
    private fun copyToMedia(source: File, uri: Uri) {
        val fd = resolver.openFileDescriptor(uri, "rw")!!
        android.os.ParcelFileDescriptor.AutoCloseOutputStream(fd).use { output ->
            // Sama tiedostotunniste ja polku säilyvät. Mahdollinen vanha loppu katkaistaan.
            Os.lseek(fd.fileDescriptor, 0, 0)
            source.inputStream().use { it.copyTo(output) }; output.flush(); Os.ftruncate(fd.fileDescriptor, source.length()); output.fd.sync()
        }
    }
    private fun cleanup(data: JSONObject) {
        val files = data.getJSONArray("files")
        for (index in 0 until files.length()) {
            val file = files.getJSONObject(index)
            listOf("backup", "staged").forEach { key ->
                val copy = File(root, file.getString(key))
                check(!copy.exists() || copy.delete()) { "Palautuskopion siivous epäonnistui" }
            }
        }
        journal.delete()
        check(!journal.baseFile.exists()) { "Palautuspaivakirjan siivous epaonnistui" }
        store.writableDatabase.delete("file_commits", "id=?", arrayOf(data.getString("id")))
    }
    fun recover() {
        if (!journal.baseFile.exists()) return
        val data = JSONObject(journal.openRead().bufferedReader().use { it.readText() })
        val committed = store.readableDatabase.rawQuery("SELECT id FROM file_commits WHERE id=?", arrayOf(data.getString("id"))).use { it.moveToFirst() }
        if (!committed && !data.optBoolean("restored", false)) {
            val files = data.getJSONArray("files")
            // Myös kesken jäänyt tiedostokirjoitus palautetaan ennen seuraavaa tallennusta.
            for (index in 0 until data.getInt("started")) {
                val file = files.getJSONObject(index)
                copyToMedia(File(root, file.getString("backup")), Uri.parse(file.getString("uri")))
            }
            // Kaikki alkuperäiset on synkronoitu takaisin. Pysyvä merkintä ennen
            // ensimmäistä poistoa estää uuden palautuksen jo poistetuista kopioista.
            // Jos merkinnän kirjoitus epäonnistuu, kopiot säilyvät ja palautus toistuu.
            data.put("restored", true)
            persist(data)
        }
        cleanup(data)
    }
    fun save(targets: List<MetadataTarget>, beforeCommit: () -> Unit = {}) {
        recover()
        require(targets.isNotEmpty())
        // MP4 osallistuu samaan palautettavaan erään kuin kuvat. Muiden videoiden
        // paikalliset rivit kuuluvat silti yhteiseen tietokantatransaktioon.
        val fileTargets = targets.filter { storesInFile(it.mime) }
        val uris = fileTargets.map { checkType(it.mime); mediaUri(it.uri) }
        require(uris.distinct().size == uris.size) { "Sama tiedosto esiintyy erässä useasti" }
        root.mkdirs()
        val id = UUID.randomUUID().toString()
        val files = JSONArray()
        val data = JSONObject().put("id", id).put("started", 0).put("files", files)
        var durable = false
        try {
            persist(data); durable = true
            fileTargets.forEachIndexed { index, target ->
                val backup = File(root, "$id-$index.original")
                val staged = File(root, "$id-$index.staged")
                files.put(JSONObject().put("uri", uris[index].toString()).put("backup", backup.name).put("staged", staged.name))
                // Register ownership before creating copies, also during preparation.
                persist(data)
                // Kirjoitusoikeuden tarkistus ei katkaise alkuperäistä tiedostoa.
                resolver.openFileDescriptor(uris[index], "rw")!!.close()
                resolver.openInputStream(original(uris[index]))!!.use { input -> FileOutputStream(backup).use { input.copyTo(it); it.fd.sync() } }
                backup.copyTo(staged)
                // Tunnistehallinta säilyttää tiedoston muut kentät myös silloin, kun
                // paikallisessa hakemistossa on niistä eri arvo. Tavallinen Tiedot-muokkaus
                // kirjoittaa käyttäjän neljän kentän luonnoksen molempiin paikkoihin.
                val written = target.fileMetadata ?: target.metadata
                if (target.mime == "video/mp4") {
                    Mp4Metadata.write(staged, written)
                    check(XmpMetadata.read(Mp4Metadata.read(staged)) == written) { "Videon tietojen tarkistus epäonnistui" }
                } else {
                    val exif = ExifInterface(staged)
                    val packet = XmpMetadata.write(xmp(exif), written)
                    require(packet.toByteArray(Charsets.UTF_8).size < 60000) { "Kuvan tekstit ovat liian pitkiä tiedostoon tallennettaviksi." }
                    exif.setAttribute(ExifInterface.TAG_XMP, packet); exif.saveAttributes()
                    check(XmpMetadata.read(xmp(ExifInterface(staged))) == written) { "Kuvan tietojen tarkistus epäonnistui" }
                }
            }
            persist(data); durable = true
            fileTargets.indices.forEach { index ->
                data.put("started", index + 1); persist(data)
                copyToMedia(File(root, files.getJSONObject(index).getString("staged")), uris[index])
            }
            val db = store.writableDatabase
            db.beginTransaction()
            try {
                targets.forEach { target -> target.metadata.let { value -> store.save(target.uri, target.mime, target.name, value.tags, value.title, value.description, value.location, allowEmpty = true) } }
                beforeCommit()
                db.insertOrThrow("file_commits", null, ContentValues().apply { put("id", id) })
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
            cleanup(data)
        } catch (error: Throwable) {
            if (durable) {
                try { recover() } catch (restoreError: Throwable) {
                    error.addSuppressed(restoreError)
                    throw IllegalStateException("Tallennus keskeytyi. Alkuperäiset on säilytetty sovelluksessa palautusta varten. Salli median muokkaus ja yritä uudelleen; älä tyhjennä sovellustietoja.", error)
                }
            } else {
                for (index in 0 until files.length()) {
                    val file = files.getJSONObject(index)
                    File(root, file.getString("backup")).delete(); File(root, file.getString("staged")).delete()
                }
            }
            throw error
        }
    }
}
