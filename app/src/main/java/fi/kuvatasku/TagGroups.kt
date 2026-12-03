package fi.kuvatasku

import java.text.Collator
import java.util.Locale

data class PhotoGroup(val key: String, val title: String, val photos: List<GalleryPhoto>)

/** Tyhjä avain on tunnisteeton ryhmä; null käyttöliittymässä tarkoittaa, ettei ryhmää ole avattu.
 * Ryhmittely käyttää vain jo ladattua kirjastoa ja omia merkintöjä. Se ei kirjoita tietoja.
 */
fun matchesTag(photo: GalleryPhoto, key: String): Boolean {
    val tags = photo.entry?.tags.orEmpty().map(::searchKey).filter { it.isNotEmpty() }
    return if (key.isEmpty()) tags.isEmpty() else searchKey(key) in tags
}

fun tagGroups(photos: List<GalleryPhoto>): List<PhotoGroup> {
    if (photos.isEmpty()) return emptyList()
    val names = linkedMapOf<String, String>()
    val grouped = linkedMapOf<String, MutableList<GalleryPhoto>>()
    val untagged = mutableListOf<GalleryPhoto>()
    photos.distinctBy { it.storageUri }.sortedByDescending { it.date }.forEach { photo ->
        val tags = photo.entry?.tags.orEmpty().filter { searchKey(it).isNotEmpty() }.distinctBy(::searchKey)
        if (tags.isEmpty()) untagged.add(photo)
        tags.forEach { name ->
            val key = searchKey(name)
            names.putIfAbsent(key, name.trim())
            grouped.getOrPut(key) { mutableListOf() }.add(photo)
        }
    }
    val collator = Collator.getInstance(Locale.forLanguageTag("fi-FI"))
    return grouped.map { (key, group) -> PhotoGroup(key, names.getValue(key), group) }
        .sortedWith { a, b -> collator.compare(a.title, b.title) } + PhotoGroup("", "Ilman tunnisteita", untagged)
}
