package fi.kuvatasku

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore as AndroidMediaStore
import java.time.Instant
import java.time.ZoneId

/** Puhelimen kuva ei muutu tietokantamerkinnäksi ennen omien tunnisteiden tallennusta. */
data class GalleryPhoto(val uri: String, val name: String, val mime: String, val date: Long, val album: String, val entry: MediaEntry? = null, val duration: Long = 0) {
    val isVideo get() = mime.startsWith("video/")
    val durationLabel get() = if (duration > 0) "%d:%02d".format(java.util.Locale.ROOT, duration / 60000, duration / 1000 % 60) else "Video"
    val day get() = if (date > 0) Instant.ofEpochMilli(date).atZone(ZoneId.systemDefault()).toLocalDate() else null
    // Vanha SAF-viite säilyy tietokannassa myös gallerian käyttöliittymän läpi.
    val storageUri get() = entry?.uri ?: uri
}

/** Androidin lukuoikeudella selattava mediakirjasto; ei kirjoitusoperaatioita. */
class PhoneGallery(private val context: Context) {
    private fun allowed(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    fun hasFullAccess() = allowed(Manifest.permission.READ_MEDIA_IMAGES) && allowed(Manifest.permission.READ_MEDIA_VIDEO)
    fun hasAccess() = allowed(Manifest.permission.READ_MEDIA_IMAGES) || allowed(Manifest.permission.READ_MEDIA_VIDEO) || (Build.VERSION.SDK_INT >= 34 && context.checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED)

    /** Eri lukurajapinnat voivat osoittaa samaan MediaStoren tiedostotunnisteeseen.
     * Nimiä, polkuja tai hasheja ei käytetä kuvien samastamiseen.
     */
    fun key(value: String): String {
        val uri = Uri.parse(value)
        val mapped = if (uri.authority == "media") uri else runCatching { AndroidMediaStore.getMediaUri(context, uri) }.getOrNull()
        val parts = mapped?.pathSegments
        // Downloads- ja Files-URI:ssa on kolme polkuosaa, Images-URI:ssa neljä.
        return if (mapped?.authority == "media" && parts != null && parts.size >= 3 && parts.last().toLongOrNull() != null) {
            val volume = if (parts[0] == "external") AndroidMediaStore.VOLUME_EXTERNAL_PRIMARY else parts[0]
            "media/$volume/${parts.last()}"
        } else value
    }

    /** Myös tallennetut SAF-viitteet tarkistetaan, jotta ne eivät tuo roskakorikuvaa
     * takaisin ruudukkoon. Epäselvä lukuoikeus ei saa hävittää aiempaa merkintää.
     */
    private fun isTrashed(value: String): Boolean = runCatching {
        val source = Uri.parse(value)
        val uri = if (source.authority == "media") source else AndroidMediaStore.getMediaUri(context, source)
        if (uri == null || uri.authority != "media") return@runCatching false
        val args = android.os.Bundle().apply {
            putInt(AndroidMediaStore.QUERY_ARG_MATCH_TRASHED, AndroidMediaStore.MATCH_INCLUDE)
        }
        context.contentResolver.query(uri, arrayOf("is_trashed"), args, null)?.use {
            it.moveToFirst() && it.getInt(0) != 0
        } ?: false
    }.getOrDefault(false)

    /** Kutsu työjonossa. Rajapinta noudattaa myös Android 14:n rajattua kuvavalintaa. */
    fun load(saved: List<MediaEntry>): List<GalleryPhoto> {
        val tagged = saved.associateBy { key(it.uri) }
        val photos = linkedMapOf<String, GalleryPhoto>()
        for (video in listOf(false, true)) {
            val partial = Build.VERSION.SDK_INT >= 34 && allowed(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
            if (!allowed(if (video) Manifest.permission.READ_MEDIA_VIDEO else Manifest.permission.READ_MEDIA_IMAGES) && !partial) continue
            fun collection(volume: String) = if (video) AndroidMediaStore.Video.Media.getContentUri(volume) else AndroidMediaStore.Images.Media.getContentUri(volume)
            val collection = collection(AndroidMediaStore.VOLUME_EXTERNAL)
            val projection = arrayOf("_id", "_display_name", "mime_type", "datetaken", "date_added", "bucket_display_name", "volume_name") + if (video) arrayOf("duration") else emptyArray<String>()
            context.contentResolver.query(collection, projection, "is_pending=0 AND is_trashed=0", null, "date_added DESC, _id DESC")?.use { cursor ->
                while (cursor.moveToNext()) {
                    val volume = cursor.getString(6) ?: AndroidMediaStore.VOLUME_EXTERNAL_PRIMARY
                    val uri = ContentUris.withAppendedId(collection(volume), cursor.getLong(0)).toString()
                    val photoKey = key(uri)
                    val taken = cursor.getLong(3).takeIf { it > 0 } ?: cursor.getLong(4) * 1000L
                    photos[photoKey] = GalleryPhoto(uri, cursor.getString(1) ?: "Kuva", cursor.getString(2) ?: if (video) "video/mp4" else "image/jpeg", taken, cursor.getString(5) ?: "Muut kuvat", tagged[photoKey], if (video) cursor.getLong(7) else 0)
                }
            }
        }
        // Myös siirrettyjen, puuttuvien ja erikseen valittujen kuvien tunnisteet löytyvät edelleen.
        saved.forEach { entry -> if (key(entry.uri) !in photos && !isTrashed(entry.uri)) photos.putIfAbsent(key(entry.uri), GalleryPhoto(entry.uri, entry.name, entry.mime, 0, "Tallennetut viitteet", entry)) }
        return photos.values.sortedByDescending { it.date }
    }
}
