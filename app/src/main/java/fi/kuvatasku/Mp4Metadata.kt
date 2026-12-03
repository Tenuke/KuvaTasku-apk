package fi.kuvatasku

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/** XMP Specification Part 3: MPEG-4:n ylimmän tason UUID-lohko.
 * Mediaa tai moov-lohkoa ei siirretä: kaikki näyteosoitteet, ääni, HDR, GPS,
 * kierto ja tuntemattomat metatiedot säilyvät alkuperäisissä tavuissaan.
 * Käsitellään vain sovelluksen yksityistä valmistelutiedostoa, ei alkuperäistä.
 */
object Mp4Metadata {
    private val xmpId = byteArrayOf(0xbe.toByte(), 0x7a, 0xcf.toByte(), 0xcb.toByte(), 0x97.toByte(), 0xa9.toByte(), 0x42, 0xe8.toByte(), 0x9c.toByte(), 0x71, 0x99.toByte(), 0x94.toByte(), 0x91.toByte(), 0xe3.toByte(), 0xaf.toByte(), 0xac.toByte())
    private val brands = setOf("isom", "iso2", "iso3", "iso4", "iso5", "iso6", "iso7", "iso8", "iso9", "mp41", "mp42", "avc1", "hvc1", "hev1", "M4V ")
    private const val MAX_PACKET = 1024 * 1024
    private data class Box(val start: Long, val size: Long, val header: Int, val type: String, val toEnd: Boolean) {
        val payload get() = start + header
    }
    private fun bytes(channel: FileChannel, position: Long, count: Int): ByteArray {
        val buffer = ByteBuffer.allocate(count)
        channel.position(position)
        while (buffer.hasRemaining()) require(channel.read(buffer) > 0) { "MP4-tiedosto on katkennut" }
        return buffer.array()
    }
    private fun boxes(channel: FileChannel): List<Box> {
        val length = channel.size()
        val result = mutableListOf<Box>()
        var position = 0L
        while (position < length) {
            require(result.size < 10000 && length - position >= 8) { "MP4-lohkorakenne ei ole tuettu" }
            val head = ByteBuffer.wrap(bytes(channel, position, 8))
            val shortSize = head.int.toLong() and 0xffffffffL
            val type = String(head.array(), 4, 4, Charsets.ISO_8859_1)
            val header = if (shortSize == 1L) 16 else 8
            require(length - position >= header) { "MP4-tiedosto on katkennut" }
            val size = when (shortSize) {
                0L -> length - position
                1L -> ByteBuffer.wrap(bytes(channel, position + 8, 8)).long
                else -> shortSize
            }
            require(size >= header && size <= length - position) { "Virheellinen MP4-lohkon koko" }
            if (type == "uuid") require(size >= header + 16) { "Virheellinen MP4-UUID" }
            result += Box(position, size, header, type, shortSize == 0L)
            position += size
        }
        val ftyp = result.singleOrNull { it.type == "ftyp" } ?: error("Tiedosto ei ole tuettu MP4-video")
        require(ftyp.size - ftyp.header in 8L..4096L && (ftyp.size - ftyp.header) % 4 == 0L) { "MP4:n tiedostotyyppi ei ole tuettu" }
        val brand = String(bytes(channel, ftyp.payload, 4), Charsets.ISO_8859_1)
        require(brand in brands && result.any { it.type == "moov" } && result.any { it.type == "mdat" }) { "Tiedosto ei ole tuettu MP4-video" }
        return result
    }
    private fun xmpBox(channel: FileChannel, boxes: List<Box>): Box? {
        val found = boxes.filter { it.type == "uuid" && bytes(channel, it.payload, 16).contentEquals(xmpId) }
        require(found.size <= 1) { "MP4 sisältää useita XMP-lohkoja; tietoja ei muutettu" }
        return found.singleOrNull()
    }
    private fun packet(channel: FileChannel, box: Box?): String? = box?.let {
        val count = it.size - it.header - 16
        require(count <= MAX_PACKET) { "MP4:n XMP-lohko on liian suuri" }
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes(channel, it.payload + 16, count.toInt()))).toString().trimEnd('\u0000', ' ', '\n', '\r')
    }
    fun read(channel: FileChannel): String? = packet(channel, xmpBox(channel, boxes(channel)))
    fun read(file: File): String? = RandomAccessFile(file, "r").use { read(it.channel) }
    private fun put(channel: FileChannel, position: Long, value: ByteArray) {
        channel.position(position)
        val data = ByteBuffer.wrap(value)
        while (data.hasRemaining()) check(channel.write(data) > 0) { "MP4-tietojen kirjoitus epäonnistui" }
    }
    private fun fill(channel: FileChannel, position: Long, length: Long, value: Byte) {
        var left = length
        var offset = position
        val buffer = ByteArray(8192) { value }
        while (left > 0) {
            val count = minOf(left, buffer.size.toLong()).toInt()
            put(channel, offset, if (count == buffer.size) buffer else buffer.copyOf(count))
            left -= count; offset += count
        }
    }
    fun write(staged: File, metadata: PhotoMetadata) {
        RandomAccessFile(staged, "rw").use { file ->
            val channel = file.channel
            val boxes = boxes(channel)
            // Loppuun avoin lohko söisi uuden UUID:n sisäänsä. Fragmentoidun MP4:n
            // lopputaulujen vaatimuksia ei oleteta: nämä hylätään ennen muutoksia.
            require(boxes.none { it.toEnd || it.type in setOf("moof", "mfra", "sidx") }) { "Tämän MP4-videon lohkorakenteen muokkausta ei vielä tueta" }
            val old = xmpBox(channel, boxes)
            val packet = XmpMetadata.write(packet(channel, old), metadata).toByteArray(Charsets.UTF_8)
            require(packet.size < 60000) { "Videon tekstit ovat liian pitkiä tiedostoon tallennettaviksi" }
            if (old != null && packet.size <= old.size - old.header - 16) {
                put(channel, old.payload + 16, packet)
                fill(channel, old.payload + 16 + packet.size, old.size - old.header - 16 - packet.size, 32)
            } else {
                if (old != null) {
                    // Vapautettu vanha XMP ei saa jäädä toiseksi aktiiviseksi paketiksi.
                    // Pyyhi myös sen vanhat tekstit, mutta älä siirrä seuraavia lohkoja.
                    put(channel, old.start + 4, "free".toByteArray(Charsets.ISO_8859_1))
                    fill(channel, old.payload, old.size - old.header, 0)
                }
                val header = ByteBuffer.allocate(24).putInt(24 + packet.size).put("uuid".toByteArray(Charsets.ISO_8859_1)).put(xmpId).array()
                val end = channel.size()
                put(channel, end, header); put(channel, end + 24, packet)
            }
            channel.force(true)
        }
    }
}
