package fi.kuvatasku

import android.content.ContentResolver
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.util.Size
import android.widget.ImageView
import java.util.concurrent.Executors
import java.util.concurrent.Future

/** Rajattu muistivälimuisti ja kaksi lukijaa. Kierrätetyn solun vanha työ perutaan.
 * Pienoiskuvia ei kirjoiteta levylle eikä tietokantajonoa tukita kuvanpurulla.
 */
class ThumbnailLoader(private val resolver: ContentResolver) {
    private val workers = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())
    private val cache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    private val pending = mutableMapOf<ImageView, Future<*>>()
    private var closed = false

    fun unbind(view: ImageView) {
        pending.remove(view)?.cancel(true); view.tag = null; view.setImageDrawable(null)
    }

    fun bind(view: ImageView, uri: String, onResult: (Boolean) -> Unit) {
        pending.remove(view)?.cancel(true)
        view.tag = uri
        view.setImageDrawable(null)
        cache.get(uri)?.let { view.setImageBitmap(it); onResult(true); return }
        pending[view] = workers.submit {
            val bitmap = runCatching { resolver.loadThumbnail(Uri.parse(uri), Size(360, 360), null) }.getOrNull()
            if (Thread.currentThread().isInterrupted) return@submit
            main.post {
                if (!closed && view.tag == uri) {
                    pending.remove(view)
                    if (bitmap != null) { cache.put(uri, bitmap); view.setImageBitmap(bitmap) }
                    onResult(bitmap != null)
                }
            }
        }
    }

    fun clear() { pending.values.forEach { it.cancel(true) }; pending.clear(); cache.evictAll() }
    fun close() { closed = true; clear(); workers.shutdownNow() }
}
