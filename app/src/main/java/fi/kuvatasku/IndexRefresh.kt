package fi.kuvatasku

import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

data class RefreshState(val running: Boolean = false, val checked: Int = 0, val total: Int = 0,
    val message: String = "Virkistys lukee kuvien ja MP4-videoiden tiedot hakuun.")

/** Sovelluksen oma työtila säilyy näytön kierrossa, eikä työ pidä Activitya muistissa.
 * Vain lukuoikeuden sallimat kuvat ja MP4-videot luetaan. Ilman omia hakutietoja
 * oleva media ei luo tietokantariviä.
 */
class IndexRefresh(private val app: KuvaTaskuApp,
    private val store: MediaStore = app.store,
    private val loadPhotos: () -> List<GalleryPhoto> = { PhoneGallery(app).load(emptyList()) }) {
    @Volatile var state = RefreshState()
        private set
    private val cancelled = AtomicBoolean(false)

    @Synchronized fun start() {
        if (state.running) return
        cancelled.set(false)
        state = RefreshState(running = true, message = "Luetaan mediakirjastoa…")
        app.io.execute {
            try {
                val gallery = PhoneGallery(app)
                check(gallery.hasAccess()) { "Salli ensin kuvien lukuoikeus galleriasta." }
                // Keskeneräistä tiedostotallennusta ei lueta hakemistoon. Sen palautus
                // käsitellään olemassa olevassa tietojen muokkausnäkymässä.
                check(MetadataRepository(app, store).recoveryUris().isEmpty()) {
                    "Keskeneräinen metatietotallennus on palautettava ensin."
                }
                val existing = store.entries().associateBy { gallery.key(it.uri) }
                val photos = loadPhotos()
                val updates = mutableListOf<MetadataTarget>()
                var errors = 0
                var skipped = 0
                photos.forEachIndexed { index, photo ->
                    checkCancelled()
                    if (photo.mime !in listOf("image/jpeg", "image/png", "image/webp", "video/mp4")) skipped++
                    else {
                        // Tavallinen luku riittää hakukentille: GPS-tietoja ei tarvita,
                        // eikä alkuperäistä tiedostoa kirjoiteta tai muunneta.
                        val read = runCatching {
                            val packet = if (photo.mime == "video/mp4") {
                                val descriptor = app.contentResolver.openFileDescriptor(Uri.parse(photo.uri), "r") ?: throw java.io.IOException("Videota ei voi avata")
                                android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { Mp4Metadata.read(it.channel) }
                            } else {
                                val stream = app.contentResolver.openInputStream(Uri.parse(photo.uri)) ?: throw java.io.IOException("Kuvaa ei voi avata")
                                stream.use {
                                    ExifInterface(it).getAttributeBytes(ExifInterface.TAG_XMP)?.toString(Charsets.UTF_8)?.trimEnd('\u0000')
                                }
                            } ?: return@runCatching null
                            if (XmpMetadata.hasFields(packet)) XmpMetadata.read(packet) else null
                        }
                        if (read.isFailure) errors++
                        else read.getOrNull()?.let { embedded ->
                            val old = existing[gallery.key(photo.uri)]
                            val local = old?.metadata ?: PhotoMetadata()
                            // Virkistys täydentää hakemistoa. Paikallinen teksti voittaa
                            // ristiriidassa, ja tunnisteet yhdistetään poistamatta vanhoja.
                            val merged = PhotoMetadata(
                                parseTags((local.tags + embedded.tags).joinToString(",")),
                                local.title.ifBlank { embedded.title },
                                local.description.ifBlank { embedded.description },
                                local.location.ifBlank { embedded.location })
                            if (merged != PhotoMetadata() && merged != old?.metadata)
                                updates += MetadataTarget(old?.uri ?: photo.uri, photo.mime, photo.name, merged)
                        }
                    }
                    state = RefreshState(true, index + 1, photos.size, "Luetaan kuvien ja MP4-videoiden tietoja…")
                }
                checkCancelled()
                val db = store.writableDatabase
                // Yksi ulompi transaktio estää puolikkaan virkistyksen myös prosessin
                // päättyessä. Yksittäinen lukukelvoton kuva jättää vanhat tietonsa voimaan.
                db.beginTransaction()
                try {
                    updates.forEach { target ->
                        checkCancelled()
                        val data = target.metadata
                        store.save(target.uri, target.mime, target.name, data.tags,
                            data.title, data.description, data.location, allowEmpty = true)
                    }
                    checkCancelled()
                    db.setTransactionSuccessful()
                } finally { db.endTransaction() }
                state = RefreshState(false, photos.size, photos.size,
                    "Virkistys valmis. Päivitetty ${updates.size} kohteen tiedot. Lukuvirheitä: $errors. Tukemattomia kohteita: $skipped.")
            } catch (_: CancellationException) {
                state = state.copy(running = false, message = "Virkistys peruttiin. Hakutietokanta säilyi ennallaan.")
            } catch (error: Exception) {
                android.util.Log.e("KuvaTaskuRefresh", "Hakutietokannan virkistys epäonnistui", error)
                state = state.copy(running = false,
                    message = "Virkistys epäonnistui. Tarkista median lukuoikeus. Jos tietojen tallennus on keskeytynyt, avaa ensin median Tiedot palautusta varten. Aiemmat merkinnät säilyivät.")
            }
        }
    }

    fun cancel() { cancelled.set(true) }
    private fun checkCancelled() {
        if (cancelled.get()) throw CancellationException()
    }
}
