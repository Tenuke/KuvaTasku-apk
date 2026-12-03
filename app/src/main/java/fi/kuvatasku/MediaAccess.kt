package fi.kuvatasku

import android.content.ContentResolver
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Size

/** Vain lukevat operaatiot. Kirjoitusvirtaa, tiedoston kopiointia tai pilveen lähetystä ei ole. */
class MediaAccess(private val resolver: ContentResolver) {
    fun retain(uri: Uri) {
        require(resolver.getType(uri)?.let { it.startsWith("image/") || it.startsWith("video/") } == true) { "Valitse kuvatiedosto" }
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    fun name(uri: Uri): String = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    } ?: "Kuva"

    /** Rajattu esikatselu ehkäisee täysikokoisen kamerakuvan muistikuorman. */
    fun thumbnail(uri: Uri): Bitmap = resolver.loadThumbnail(uri, Size(720, 720), null)

    /** Katselukuva puretaan alkuperäisestä, mutta 2048 pikselin raja suojaa muistia. */
    fun display(uri: Uri): Bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
        val ratio = minOf(1f, 2048f / maxOf(info.size.width, info.size.height))
        decoder.setTargetSize(maxOf(1, (info.size.width * ratio).toInt()), maxOf(1, (info.size.height * ratio).toInt()))
    }

    fun viewer(uri: Uri, mime: String) = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    /** Alkuperäiset viitteet ja vain tilapäinen lukuoikeus; ei kopioita tai kirjoituslupaa.
     * Tarkistetaan koko valinta ennen jakamista, jotta puuttuva kuva ei jää hiljaa pois.
     */
    fun share(photos: List<GalleryPhoto>): Intent {
        require(photos.isNotEmpty())
        val uris = ArrayList<Uri>()
        val types = mutableSetOf<String>()
        photos.distinctBy { it.storageUri }.forEach { photo ->
            val uri = Uri.parse(photo.storageUri)
            require(uri.scheme == ContentResolver.SCHEME_CONTENT)
            resolver.openAssetFileDescriptor(uri, "r")?.use { }
                ?: error("Kuvaa ei voi lukea")
            val mime = resolver.getType(uri) ?: photo.mime
            require(mime.startsWith("image/") || mime.startsWith("video/"))
            types.add(mime); uris.add(uri)
        }
        val clips = ClipData("Media", types.toTypedArray(), ClipData.Item(uris.first()))
        uris.drop(1).forEach { clips.addItem(ClipData.Item(it)) }
        val send = Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE).apply {
            type = types.singleOrNull() ?: if (types.all { it.startsWith("image/") }) "image/*" else if (types.all { it.startsWith("video/") }) "video/*" else "*/*"
            if (uris.size == 1) putExtra(Intent.EXTRA_STREAM, uris.first())
            else putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            clipData = clips
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, "Jaa kuvat ja videot")
    }
}
