package fi.kuvatasku

import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class CloudItem(val driveId: String, val id: String, val name: String, val mime: String,
    val folder: Boolean, val eTag: String, val size: Long) {
    val media get() = mime.startsWith("image/") || mime.startsWith("video/")
}
data class CloudPage(val items: List<CloudItem>, val next: String?)

/** Vain Graphin omiin osoitteisiin lisätään bearer-token. Latausosoitteet ovat
 * lyhytikäisiä eivätkä päädy asetuksiin, tietokantaan tai lokiin. */
interface CloudGateway {
    fun validateWrite(item: CloudItem) = Unit
    fun item(item: CloudItem): CloudItem
    fun replace(item: CloudItem, staged: File): CloudItem
    fun download(item: CloudItem, output: File, maximum: Long = 512L * 1024 * 1024, thumbnail: Boolean = false)
}
class OneDriveGraph(private val token: String) : CloudGateway {
    private val verifiedDrives = mutableSetOf<String>()
    override fun validateWrite(item: CloudItem) {
        if(item.driveId in verifiedDrives) return
        // Nykyinen oikea koe kattaa henkilökohtaisen OneDriven. Yritys- ja
        // SharePoint-asemien päivitystä ei avata tämän kokeen perusteella.
        require(json("drives/${Uri.encode(item.driveId)}?\$select=driveType").optString("driveType") == "personal") {
            "Tämän OneDrive-tyypin pilvitallennusta ei ole vielä varmennettu. Tunnisteet säilyvät paikallisesti."
        }
        verifiedDrives.add(item.driveId)
    }
    companion object {
        const val ROOT = "https://graph.microsoft.com/v1.0/"
        fun graphUrl(value: String): URL {
            val url = URL(value)
            require(url.protocol == "https" && url.host == "graph.microsoft.com" && url.port == -1 && url.userInfo == null && url.path.startsWith("/v1.0/")) { "Virheellinen OneDrive-osoite" }
            return url
        }
        fun parseItem(data: JSONObject, fallbackDrive: String): CloudItem = CloudItem(
            data.optJSONObject("parentReference")?.optString("driveId")?.takeIf { it.isNotBlank() } ?: fallbackDrive,
            data.getString("id"), data.getString("name"), data.optJSONObject("file")?.optString("mimeType").orEmpty(),
            data.has("folder"), data.optString("eTag"), data.optLong("size"))
        fun itemPath(item: CloudItem) = "drives/${Uri.encode(item.driveId)}/items/${Uri.encode(item.id)}"
    }
    class GraphFailure(val status: Int) : IOException(when(status) {
        401 -> "Kirjaudu OneDriveen uudelleen."
        403 -> "OneDrive ei antanut lupaa tähän tiedostoon."
        404 -> "OneDrive-tiedostoa tai kansiota ei enää löydy."
        409, 412 -> "Tiedosto on muuttunut. Avaa se uudelleen ennen tallennusta."
        429 -> "OneDrive rajoittaa pyyntöjä. Yritä myöhemmin uudelleen."
        else -> "OneDrive-pyyntö epäonnistui ($status). Yritä uudelleen."
    })
    private fun connection(value: String, authenticated: Boolean): HttpURLConnection {
        val url = if (authenticated) graphUrl(value) else URL(value).also {
            require(it.protocol == "https" && it.userInfo == null) { "Virheellinen latausosoite" }
        }
        return (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000; readTimeout = 30000; instanceFollowRedirects = false
            // Versiotarkistus ja takaisinluku eivät saa käyttää vanhaa HTTP-välimuistia.
            // Myöskään esivaltuutettuja latausosoitteita ei talleteta sen kautta.
            useCaches = false
            if (authenticated) setRequestProperty("Authorization", "Bearer $token")
        }
    }
    fun json(path: String): JSONObject {
        val connection = connection(if(path.startsWith("https://")) path else ROOT + path, true)
        try {
            if (connection.responseCode != 200) throw GraphFailure(connection.responseCode)
            val bytes = connection.inputStream.use { it.readNBytes(4 * 1024 * 1024 + 1) }
            require(bytes.size <= 4 * 1024 * 1024) { "OneDrive-vastaus on liian suuri" }
            return JSONObject(bytes.toString(Charsets.UTF_8))
        } finally { connection.disconnect() }
    }
    fun root(): CloudItem {
        val drive = json("me/drive?\$select=id")
        return parseItem(json("drives/${Uri.encode(drive.getString("id"))}/root"), drive.getString("id"))
    }
    fun children(folder: CloudItem, next: String? = null): CloudPage {
        val result = json(next ?: (itemPath(folder) + "/children?\$top=60&\$select=id,name,file,folder,parentReference,eTag,size"))
        val values = result.getJSONArray("value")
        return CloudPage((0 until values.length()).map { parseItem(values.getJSONObject(it), folder.driveId) }
            .filter { it.folder || it.media }, result.optString("@odata.nextLink").takeIf { it.isNotBlank() })
    }
    override fun item(item: CloudItem) = parseItem(json(itemPath(item)), item.driveId).also {
        require(it.id == item.id && it.driveId == item.driveId) { "Pilvitiedoston tunniste muuttui" }
    }
    /** Ainoa pilvikirjoitus: sama olemassa oleva ID ja pakollinen versioehto.
     * Ei nimipolkua, uudelleenyritystä ilman ehtoa tai uuden kohteen luontia. */
    override fun replace(item: CloudItem, staged: File): CloudItem {
        require(item.eTag.isNotBlank() && item.eTag != "*") { "Pilvitiedoston versio puuttuu" }
        require(staged.length() in 1..250000000L) { "Pilvitallennus tukee enintään 250 Mt:n tiedostoa" }
        validateWrite(item)
        val connection = connection(ROOT + itemPath(item) + "/content", true)
        try {
            connection.requestMethod = "PUT"; connection.doOutput = true
            connection.setRequestProperty("If-Match", item.eTag)
            connection.setRequestProperty("Content-Type", "application/octet-stream")
            connection.setFixedLengthStreamingMode(staged.length())
            connection.outputStream.use { output -> staged.inputStream().use { it.copyTo(output) } }
            val status = connection.responseCode
            if(status != 200 && status != 201) throw GraphFailure(status)
            val bytes = connection.inputStream.use { it.readNBytes(1024 * 1024) }
            return parseItem(JSONObject(bytes.toString(Charsets.UTF_8)), item.driveId).also {
                require(it.id == item.id && it.driveId == item.driveId && it.eTag.isNotBlank()) { "Pilvitallennuksen tunnistetta ei voitu varmistaa" }
            }
        } finally { connection.disconnect() }
    }
    override fun download(item: CloudItem, output: File, maximum: Long, thumbnail: Boolean) {
        require(thumbnail || item.size <= maximum) { "Tiedosto on liian suuri esikatseluun (enintään 512 Mt)" }
        val path = itemPath(item) + if(thumbnail) "/thumbnails/0/medium/content" else "/content"
        var address = ROOT + path
        var authenticated = true
        repeat(6) {
            val connection = connection(address, authenticated)
            try {
                val status = connection.responseCode
                if (status in listOf(301, 302, 303, 307, 308)) {
                    address = URL(URL(address), connection.getHeaderField("Location") ?: error("Latausosoite puuttuu")).toString()
                    // Graphin /content palauttaa esivaltuutetun URL:n. Älä välitä
                    // Microsoft-tokenia CDN:lle tai sen edelleenohjauksiin.
                    authenticated = false
                } else {
                    if(status != 200) throw GraphFailure(status)
                    connection.inputStream.use { input -> output.outputStream().use { target ->
                        val buffer = ByteArray(64 * 1024); var total = 0L
                        while(true) {
                            if(Thread.currentThread().isInterrupted) throw IOException("Lataus peruutettiin")
                            val count = input.read(buffer); if(count < 0) break
                            total += count; require(total <= maximum) { "Tiedosto on liian suuri esikatseluun" }
                            target.write(buffer, 0, count)
                        }
                    } }
                    return
                }
            } finally { connection.disconnect() }
        }
        throw IOException("Liian monta OneDrive-uudelleenohjausta")
    }
}
