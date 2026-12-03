package fi.kuvatasku

import android.content.Context
import android.content.Intent
import android.content.ClipData
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** A self-contained, ordered reading copy. Source files and database records are never changed. */
object CollectionShare {
    fun create(context: Context, collection: Instruction): Uri {
        val directory = File(context.cacheDir, "collection-share").apply { mkdirs() }
        val file = File(directory, "KuvaTasku-${UUID.randomUUID()}.zip")
        try {
            ZipOutputStream(file.outputStream().buffered()).use { zip ->
                val html = StringBuilder("<!doctype html><html lang=\"fi\"><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width\"><title>${escape(collection.title)}</title><style>body{max-width:900px;margin:2em auto;padding:1em;font-family:sans-serif}img,video{max-width:100%}p{white-space:pre-wrap}section{margin:2em 0}</style><h1>${escape(collection.title)}</h1>")
                fun paragraph(text: String) { if (text.isNotBlank()) html.append("<p>${escape(text)}</p>") }
                var total = 0L
                fun media(uri: String, mime: String, name: String, index: String): String {
                    val extension = when (mime) {
                        "image/jpeg" -> ".jpg"; "image/png" -> ".png"; "image/webp" -> ".webp"
                        "video/mp4" -> ".mp4"; else -> name.substringAfterLast('.', "").takeIf { it.matches(Regex("[A-Za-z0-9]{1,10}")) }?.let { ".$it" }.orEmpty()
                    }
                    val path = "media/$index$extension"
                    try {
                        val input = context.contentResolver.openInputStream(Uri.parse(uri)) ?: error("Tiedostoa ei voi lukea")
                        input.use { source ->
                            zip.putNextEntry(ZipEntry(path))
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val count = source.read(buffer)
                                if (count < 0) break
                                total += count
                                require(total <= 2_000_000_000L) { "Kokoelman jakopaketti ylittää 2 Gt:n rajan." }
                                zip.write(buffer, 0, count)
                            }
                            zip.closeEntry()
                        }
                    } catch (error: Exception) { throw IllegalStateException("Tiedoston $name lisääminen epäonnistui: ${error.message}", error) }
                    return path
                }
                collection.cover?.let { cover ->
                    val path = media(cover.uri, cover.mime, cover.name, "cover")
                    html.append("<img src=\"$path\" alt=\"Kansikuva\">")
                }
                paragraph(collection.description); paragraph(collection.location); paragraph(collection.tags.joinToString(", "))
                collection.items.forEachIndexed { index, item ->
                    html.append("<section><h2>${index + 1}</h2>")
                    if (item.isText) paragraph(item.text.orEmpty()) else {
                        val path = media(item.uri, item.mime, item.name, (index + 1).toString())
                        if (item.mime.startsWith("image/")) html.append("<img src=\"$path\" alt=\"${escape(item.name)}\">")
                        else html.append("<video controls src=\"$path\"></video>")
                        html.append("<p><a href=\"$path\">${escape(item.name)}</a></p>")
                    }
                    html.append("</section>")
                }
                html.append("</html>")
                zip.putNextEntry(ZipEntry("Avaa-kokoelma.html")); zip.write(html.toString().toByteArray(Charsets.UTF_8)); zip.closeEntry()
            }
            return FileProvider.getUriForFile(context, "fi.kuvatasku.onedrive-preview", file)
        } catch (error: Exception) {
            // Never expose a partial archive as a successful share.
            file.delete()
            throw error
        }
    }

    fun intent(context: Context, uri: Uri, title: String): Intent = Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
        type = "application/zip"; putExtra(Intent.EXTRA_STREAM, uri); putExtra(Intent.EXTRA_SUBJECT, title)
        clipData = ClipData.newUri(context.contentResolver, title, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }, context.getString(R.string.collection_share))

    private fun escape(value: String) = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")
}
