package fi.kuvatasku

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.text.Normalizer
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

/** Käyttöliittymän tilasta riippumaton tallennettu viite. Alkuperäistä mediaa ei kopioida. */
data class MediaEntry(val id: String, val uri: String, val mime: String, val name: String, val tags: List<String>, val title: String = "", val description: String = "", val location: String = "") {
    val metadata get() = PhotoMetadata(tags, title, description, location)
    fun matches(query: String) = metadata.matches(query)
}

/** Monivalinnan tallennuskohde. Aiemmat tunnisteet luetaan tietokannasta, eivät UI:n tilannekuvasta. */
data class TagTarget(val uri: String, val mime: String, val name: String)

/** Yhteinen vertailumuoto säilyttää ääkköset mutta poistaa kirjainkoon erot. */
fun searchKey(value: String): String = Normalizer.normalize(value.trim(), Normalizer.Form.NFC).lowercase(Locale.ROOT)

/** Tunnisteiden näyttöasu säilyy; samat nimet hyväksytään vain kerran. */
fun parseTags(value: String): List<String> = value.split(',', '\n').map { Normalizer.normalize(it.trim(), Normalizer.Form.NFC) }
    .filter { it.isNotBlank() }.distinctBy(::searchKey)

/** Tietokanta ja sen yksittäinen työjono säilyvät myös Activityn uudelleenluonnissa. */
class KuvaTaskuApp : Application() {
    val io = Executors.newSingleThreadExecutor()
    val store by lazy { MediaStore(this) }
    val indexRefresh by lazy { IndexRefresh(this) }
}

/** Pienelle paikalliselle kokoelmalle tarkoitettu SQLite-tallennus. Kutsu työjonossa.
 * Tunnisteen ja kuvan liitokset korvataan yhdessä transaktiossa; virhe ei jätä puolikasta tallennusta.
 */
class MediaStore(context: Context, databaseName: String = "kuvatasku.db") : SQLiteOpenHelper(context.applicationContext, databaseName, null, 7) {
    private val identity = PhoneGallery(context.applicationContext)
    private val indexedKeys = mutableMapOf<String, String>()
    override fun onConfigure(db: SQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true) }
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE media(id TEXT PRIMARY KEY, uri TEXT NOT NULL UNIQUE, mime TEXT NOT NULL, name TEXT NOT NULL, title TEXT NOT NULL DEFAULT '', description TEXT NOT NULL DEFAULT '', location TEXT NOT NULL DEFAULT '')")
        db.execSQL("CREATE TABLE tags(tag_key TEXT PRIMARY KEY, name TEXT NOT NULL)")
        db.execSQL("CREATE TABLE media_tags(media_id TEXT NOT NULL REFERENCES media(id) ON DELETE CASCADE, tag_key TEXT NOT NULL REFERENCES tags(tag_key), PRIMARY KEY(media_id,tag_key))")
        createInstructions(db)
        upgradeCollectionItems(db)
        upgradeIdentityIndex(db)
        upgradeCollectionCover(db)
        createTransferRefs(db)
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) listOf("title", "description", "location").forEach {
            db.execSQL("ALTER TABLE media ADD COLUMN $it TEXT NOT NULL DEFAULT ''")
        }
        if (oldVersion < 3) createInstructions(db)
        if (oldVersion < 4) upgradeCollectionItems(db)
        if (oldVersion < 5) upgradeIdentityIndex(db)
        if (oldVersion < 6) upgradeCollectionCover(db)
        if (oldVersion < 7) createTransferRefs(db)
    }

    private fun createTransferRefs(db: SQLiteDatabase) {
        // Uuteen puhelimeen tuodut URI:t eivät kanna vanhan puhelimen lupia.
        // Säilytä lähdeviite, kunnes käyttäjä yhdistää tiedoston uudelleen.
        db.execSQL("CREATE TABLE restore_refs(placeholder_uri TEXT PRIMARY KEY, source_uri TEXT NOT NULL, mime TEXT NOT NULL, name TEXT NOT NULL)")
    }

    private fun upgradeCollectionCover(db: SQLiteDatabase) {
        // Kansi on erillinen viite: sen vaihtaminen ei järjestä tai lisää kohtia.
        listOf("cover_uri", "cover_mime", "cover_name").forEach {
            db.execSQL("ALTER TABLE instructions ADD COLUMN $it TEXT NOT NULL DEFAULT ''")
        }
    }

    private fun upgradeIdentityIndex(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE media ADD COLUMN identity_key TEXT NOT NULL DEFAULT ''")
        db.execSQL("CREATE INDEX media_identity ON media(identity_key)")
        refreshIdentityIndex(db)
    }
    /** URI mapping can change when document access is granted. Only the index is
     * refreshed; historical IDs, permission-bearing URIs and links stay intact. */
    private fun refreshIdentityIndex(db: SQLiteDatabase) {
        val keys = mutableListOf<Pair<String, String>>()
        db.rawQuery("SELECT id,uri,identity_key FROM media", null).use { c ->
            while(c.moveToNext()) {
                val key = identity.key(c.getString(1))
                // Losing a document permission must not erase a previously resolved identity.
                val previous = c.getString(2)
                if(key != previous && !(key == c.getString(1) && previous.startsWith("media/"))) keys.add(c.getString(0) to key)
            }
        }
        db.beginTransaction()
        try {
            keys.forEach { (id, key) -> db.update("media", ContentValues().apply { put("identity_key", key) }, "id=?", arrayOf(id)) }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    private fun aliases(uri: String): List<MediaEntry> {
        var key = identity.key(uri)
        fun query() = readEntries(" WHERE m.identity_key=? OR m.uri=?", arrayOf(key, uri))
        // Only document selection can introduce a newly resolved alias within
        // this process. Ordinary gallery lookups and inserts stay indexed.
        if(!uri.startsWith("content://media/")) refreshIdentityIndex(writableDatabase)
        if(key == uri) readableDatabase.rawQuery("SELECT identity_key FROM media WHERE uri=?", arrayOf(uri)).use { c ->
            if(c.moveToFirst() && c.getString(0).isNotBlank()) key = c.getString(0)
        }
        return query()
    }
    private fun upgradeCollectionItems(db: SQLiteDatabase) {
        // SQLiteOpenHelper tekee migraation transaktiossa. Vanhat viitteet ja
        // järjestys kopioidaan ennen vanhan taulun poistamista, mediaa koskematta.
        db.execSQL("CREATE TABLE collection_items(instruction_id TEXT NOT NULL REFERENCES instructions(id) ON DELETE CASCADE, position INTEGER NOT NULL, media_id TEXT REFERENCES media(id), body TEXT, PRIMARY KEY(instruction_id,position), UNIQUE(instruction_id,media_id), CHECK((media_id IS NOT NULL AND body IS NULL) OR (media_id IS NULL AND body IS NOT NULL)))")
        db.execSQL("INSERT INTO collection_items(instruction_id,position,media_id) SELECT instruction_id,position,media_id FROM instruction_media")
        db.execSQL("DROP TABLE instruction_media")
    }

    private fun createInstructions(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE instructions(id TEXT PRIMARY KEY, title TEXT NOT NULL, description TEXT NOT NULL, location TEXT NOT NULL, tags TEXT NOT NULL)")
        db.execSQL("CREATE TABLE instruction_media(instruction_id TEXT NOT NULL REFERENCES instructions(id) ON DELETE CASCADE, position INTEGER NOT NULL, media_id TEXT NOT NULL REFERENCES media(id), PRIMARY KEY(instruction_id,position), UNIQUE(instruction_id,media_id))")
    }

    override fun onOpen(db: SQLiteDatabase) {
        super.onOpen(db)
        db.execSQL("CREATE TABLE IF NOT EXISTS file_commits(id TEXT PRIMARY KEY)")
        refreshIdentityIndex(db)
    }

    /** Saman URI:n uusi valinta avaa nykyisen merkinnän eikä luo rinnakkaista viitettä. */
    fun find(uri: String): MediaEntry? = mergeAliases(aliases(uri)).firstOrNull()

    /** Vain käytössä olevat nimet: irrotuksen jäljelle jättämät vanhat rivit eivät
     * palauta poistettua tunnistetta valitsimeen. Myös puuttuvan median liitokset mukana. */
    fun tagNames(): List<String> {
        val names = mutableListOf<String>()
        readableDatabase.rawQuery("SELECT name FROM tags t WHERE EXISTS(SELECT 1 FROM media_tags mt WHERE mt.tag_key=t.tag_key)", null).use { cursor ->
            while (cursor.moveToNext()) names.add(cursor.getString(0))
        }
        val collator = java.text.Collator.getInstance(Locale.forLanguageTag("fi-FI"))
        return names.sortedWith { a, b -> collator.compare(a, b) }
    }

    fun save(uri: String, mime: String, name: String, tagNames: List<String>, title: String = find(uri)?.title ?: "", description: String = find(uri)?.description ?: "", location: String = find(uri)?.location ?: "", allowEmpty: Boolean = false): String {
        require(uri.startsWith("content://")) { "Median tulee olla Androidin sisältöviite" }
        require(mime.startsWith("image/") || mime.startsWith("video/")) { "Valitse kuva tai video" }
        val tags = parseTags(tagNames.joinToString(","))
        require(allowEmpty || tags.isNotEmpty()) { "Lisää vähintään yksi tunniste" }
        val db = writableDatabase
        db.beginTransaction()
        try {
            val aliases = aliases(uri)
            val existing = mergeAliases(aliases).firstOrNull()
            val id = existing?.id ?: UUID.randomUUID().toString()
            val values = ContentValues().apply { put("id", id); put("identity_key", indexedKeys[id] ?: identity.key(uri)); put("uri", existing?.uri ?: uri); put("mime", mime); put("name", name); put("title", title); put("description", description); put("location", location) }
            // UPDATE säilyttää rivin identiteetin ja tulevat ohjeviittaukset.
            if (db.update("media", values, "id=?", arrayOf(id)) == 0) db.insertOrThrow("media", null, values)
            db.delete("media_tags", "media_id=?", arrayOf(id))
            tags.forEach { tag ->
                val key = searchKey(tag)
                db.insertWithOnConflict("tags", null, ContentValues().apply { put("tag_key", key); put("name", tag) }, SQLiteDatabase.CONFLICT_IGNORE)
                db.insertOrThrow("media_tags", null, ContentValues().apply { put("media_id", id); put("tag_key", key) })
            }
            // Preserve old IDs and collection positions; synchronize existing aliases.
            aliases.filter { it.id != id }.forEach { alias ->
                db.update("media", ContentValues(values).apply { put("id", alias.id); put("uri", alias.uri) }, "id=?", arrayOf(alias.id))
                db.delete("media_tags", "media_id=?", arrayOf(alias.id))
                db.execSQL("INSERT INTO media_tags(media_id,tag_key) SELECT ?,tag_key FROM media_tags WHERE media_id=?", arrayOf(alias.id, id))
            }
            db.setTransactionSuccessful()
            return id
        } finally { db.endTransaction() }
    }

    /** Lisää yhteiset tunnisteet yhtenä transaktiona. Ei poista tai korvaa aiempia tunnisteita.
     * Jos yksikin kohde epäonnistuu, koko erä palautuu ennalleen. Toisto ei luo kaksoisliitoksia.
     */
    fun addTagsToMany(targets: List<TagTarget>, tagNames: List<String>): Int {
        val unique = targets.distinctBy { it.uri }
        val tags = parseTags(tagNames.joinToString(","))
        require(unique.isNotEmpty()) { "Valitse vähintään yksi kuva" }
        require(tags.isNotEmpty()) { "Lisää vähintään yksi tunniste" }
        unique.forEach { require(it.uri.startsWith("content://") && it.mime.startsWith("image/")) { "Virheellinen kuvaviite" } }
        val db = writableDatabase
        db.beginTransaction()
        try {
            val existing = entries().associateBy { it.uri }
            val keys = tags.map { tag ->
                val key = searchKey(tag)
                db.insertWithOnConflict("tags", null, ContentValues().apply { put("tag_key", key); put("name", tag) }, SQLiteDatabase.CONFLICT_IGNORE)
                key
            }
            unique.forEach { target ->
                val id = existing[target.uri]?.id ?: UUID.randomUUID().toString().also { newId ->
                    db.insertOrThrow("media", null, ContentValues().apply {
                        put("id", newId); put("identity_key", identity.key(target.uri)); put("uri", target.uri); put("mime", target.mime); put("name", target.name)
                    })
                }
                keys.forEach { key ->
                    db.insertWithOnConflict("media_tags", null, ContentValues().apply { put("media_id", id); put("tag_key", key) }, SQLiteDatabase.CONFLICT_IGNORE)
                }
            }
            db.setTransactionSuccessful()
            return unique.size
        } finally { db.endTransaction() }
    }

    /** Yksi JOIN välttää erillisen tietokantakyselyn jokaista tunnistetta kohti.
     * Haku tehdään Unicode-vertailulla, koska SQLiten oletus-NOCASE ei kata ääkkösiä.
     */
    private fun readEntries(where: String = "", args: Array<String>? = null): List<MediaEntry> {
        val entries = linkedMapOf<String, MediaEntry>()
        readableDatabase.rawQuery("SELECT m.id,m.uri,m.mime,m.name,t.name,m.title,m.description,m.location,m.identity_key FROM media m LEFT JOIN media_tags mt ON mt.media_id=m.id LEFT JOIN tags t ON t.tag_key=mt.tag_key " + where + " ORDER BY m.rowid DESC,t.name", args).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                indexedKeys[id] = cursor.getString(8)
                val entry = entries.getOrPut(id) { MediaEntry(id, cursor.getString(1), cursor.getString(2), cursor.getString(3), mutableListOf(), cursor.getString(5), cursor.getString(6), cursor.getString(7)) }
                if (!cursor.isNull(4)) (entry.tags as MutableList).add(cursor.getString(4))
            }
        }
        return entries.values.toList()
    }
    private fun mergeAliases(entries: List<MediaEntry>) = entries.groupBy { indexedKeys[it.id]?.takeIf { key -> key.isNotBlank() } ?: identity.key(it.uri) }.values.map { group ->
            fun texts(get: (MediaEntry) -> String) = group.map(get).filter { it.isNotBlank() }.distinct().joinToString("\n")
            group.first().copy(tags = parseTags(group.flatMap { it.tags }.joinToString(",")), title = texts { it.title }, description = texts { it.description }, location = texts { it.location })
        }
    fun entries(query: String = "", collapseAliases: Boolean = true): List<MediaEntry> {
        val all = readEntries()
        return (if(collapseAliases) mergeAliases(all) else all).filter { it.matches(query) }
    }
}
