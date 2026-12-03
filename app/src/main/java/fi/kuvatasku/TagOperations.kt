package fi.kuvatasku

import android.content.ContentValues
import java.text.Normalizer

/** Kaikki kutsut sovelluksen tallennusjonossa. Tiedostot ja hakemisto muuttuvat yhdessä. */
class TagOperations(private val store: MediaStore, private val repository: MetadataRepository) {
    companion object {
        fun name(value: String): String {
            val clean = Normalizer.normalize(value.trim(), Normalizer.Form.NFC)
            require(clean.isNotEmpty() && ',' !in clean && '\n' !in clean && '\r' !in clean) {
                "Kirjoita yksi tunniste. Nimi ei saa olla tyhjä tai sisältää pilkkua tai rivinvaihtoa."
            }
            return clean
        }
    }
    fun affected(key: String) = store.entries().filter { entry -> entry.tags.any { searchKey(it) == key } }

    /** expectedUris on käyttäjälle näytetty vaikutusalue. Luvan odottamisen aikana tullut
     * uusi liitos ei saa laajentaa aiemmin vahvistettua tiedostomuokkausta huomaamatta.
     * Puuttuva kuva/MP4 tai luku-/kirjoitusvirhe peruu erän; muiden videoiden tiedot ovat vain paikallisia.
     */
    fun change(key: String, replacement: String?, expectedUris: Set<String>, beforeCommit: () -> Unit = {}) {
        repository.recover()
        val updatedName = replacement?.let(::name)
        val newKey = updatedName?.let(::searchKey)
        require(newKey == null || newKey == key || store.tagNames().none { searchKey(it) == newKey }) {
            "Tunniste on jo käytössä. Valitse toinen nimi."
        }
        val entries = affected(key)
        require(entries.isNotEmpty() && entries.map { it.uri }.toSet() == expectedUris) {
            "Tunnisteen kohteet ovat muuttuneet. Avaa tunnisteiden hallinta uudelleen."
        }
        val changes = entries.map { entry ->
            val old = repository.read(TagTarget(entry.uri, entry.mime, entry.name))
            require(newKey == null || newKey == key || old.tags.none { searchKey(it) == newKey }) {
                "Uusi tunniste on jo käytössä kuvatiedostossa. Virkistä hakutietokanta ja valitse toinen nimi."
            }
            val tags = old.tags.flatMap { if (searchKey(it) != key) listOf(it) else listOfNotNull(updatedName) }
            val names = parseTags(tags.joinToString(","))
            MetadataTarget(entry.uri, entry.mime, entry.name, entry.metadata.copy(tags = names), old.copy(tags = names))
        }
        repository.save(changes) {
            val db = store.writableDatabase
            // Myös pelkkä näyttöasun korjaus (esim. TESTI -> Testi) päivitetään kaikkiin
            // liitoksiin samassa transaktiossa kuin kuvatiedostojen commit-merkki.
            if (newKey != null) db.update("tags", ContentValues().apply { put("name", updatedName) }, "tag_key=?", arrayOf(newKey))
            if (newKey != key) db.delete("tags", "tag_key=? AND NOT EXISTS(SELECT 1 FROM media_tags WHERE tag_key=?)", arrayOf(key, key))
            beforeCommit()
        }
    }
}
