package fi.kuvatasku

import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.StringReader
import java.io.ByteArrayOutputStream
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult
import org.xml.sax.InputSource

/** Standardit dc:subject/title/description. Varastopaikka on oma kenttä, ei GPS-kuvauspaikka.
 * Muut nimiavaruudet, tekijänoikeudet ja otsikoiden kieliversiot säilytetään.
 */
object XmpMetadata {
    private const val RDF = "http://www.w3.org/1999/02/22-rdf-syntax-ns#"
    private const val DC = "http://purl.org/dc/elements/1.1/"
    private const val KT = "https://kuvatasku.fi/ns/1.0/"
    private const val XML = "http://www.w3.org/XML/1998/namespace"
    private fun document(packet: String?): Document {
        // Androidin DOM ei tue kaikkia JAXP-feature-lippuja. Estä DTD ennen jäsennystä
        // ja ulkoisten entiteettien ratkaisu erikseen; XMP ei tarvitse kumpaakaan.
        require(packet == null || !Regex("<!\\s*(DOCTYPE|ENTITY)", RegexOption.IGNORE_CASE).containsMatchIn(packet)) { "Kuvan XMP sisältää tukemattoman DTD-määrityksen" }
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }
        return factory.newDocumentBuilder().apply { setEntityResolver { _, _ -> throw org.xml.sax.SAXException("Ulkoisia entiteettejä ei sallita") } }.parse(InputSource(StringReader(packet?.takeIf { it.isNotBlank() }
            ?: "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"><rdf:RDF xmlns:rdf=\"$RDF\"><rdf:Description rdf:about=\"\"/></rdf:RDF></x:xmpmeta>")))
    }
    private fun fields(doc: Document, ns: String, name: String): List<Element> {
        val nodes = doc.getElementsByTagNameNS(ns, name)
        return (0 until nodes.length).map { nodes.item(it) as Element }.filter { field ->
            val parent = field.parentNode as? Element
            if (ns == RDF && name == "Description") parent?.namespaceURI == RDF && parent.localName == "RDF"
            else parent?.namespaceURI == RDF && parent.localName == "Description" &&
                (parent.parentNode as? Element)?.let { it.namespaceURI == RDF && it.localName == "RDF" } == true
        }
    }
    private fun scalar(doc: Document, ns: String, name: String): String {
        fields(doc, ns, name).firstOrNull()?.let { field ->
            val items = field.getElementsByTagNameNS(RDF, "li")
            if (items.length == 0) return field.textContent
            return (0 until items.length).map { items.item(it) as Element }.firstOrNull { it.getAttributeNS(XML, "lang") == "x-default" }?.textContent
                ?: items.item(0).textContent
        }
        return fields(doc, RDF, "Description").firstNotNullOfOrNull { if (it.hasAttributeNS(ns, name)) it.getAttributeNS(ns, name) else null } ?: ""
    }
    fun read(packet: String?): PhotoMetadata {
        val doc = document(packet)
        val tags = fields(doc, DC, "subject").flatMap { field ->
            val items = field.getElementsByTagNameNS(RDF, "li")
            (0 until items.length).map { items.item(it).textContent }
        }
        return PhotoMetadata(parseTags(tags.joinToString(",")), scalar(doc, DC, "title"), scalar(doc, DC, "description"), scalar(doc, KT, "StorageLocation"))
    }
    fun hasFields(packet: String?): Boolean {
        if (packet.isNullOrBlank()) return false
        val doc = document(packet)
        return listOf(DC to "subject", DC to "title", DC to "description", KT to "StorageLocation").any { (ns, name) ->
            fields(doc, ns, name).isNotEmpty() || fields(doc, RDF, "Description").any { it.hasAttributeNS(ns, name) }
        }
    }
    fun write(packet: String?, value: PhotoMetadata): String {
        val doc = document(packet)
        val owner = fields(doc, RDF, "Description").firstOrNull() ?: error("Kuvan XMP-rakenne ei ole tuettu")
        fun property(ns: String, prefix: String, name: String): Element {
            fields(doc, RDF, "Description").forEach { it.removeAttributeNS(ns, name) }
            val existing = fields(doc, ns, name)
            val result = existing.firstOrNull() ?: doc.createElementNS(ns, "$prefix:$name").also { owner.appendChild(it) }
            existing.drop(1).forEach { it.parentNode.removeChild(it) }
            return result
        }
        val subject = property(DC, "dc", "subject")
        while (subject.hasChildNodes()) subject.removeChild(subject.firstChild)
        val bag = doc.createElementNS(RDF, "rdf:Bag"); subject.appendChild(bag)
        value.tags.forEach { tag -> bag.appendChild(doc.createElementNS(RDF, "rdf:li").apply { textContent = tag }) }
        fun alt(name: String, text: String) {
            val field = property(DC, "dc", name)
            val existing = field.getElementsByTagNameNS(RDF, "Alt")
            val alternatives = if (existing.length > 0) existing.item(0) as Element else {
                while (field.hasChildNodes()) field.removeChild(field.firstChild)
                doc.createElementNS(RDF, "rdf:Alt").also { field.appendChild(it) }
            }
            val items = alternatives.getElementsByTagNameNS(RDF, "li")
            val default = (0 until items.length).map { items.item(it) as Element }.firstOrNull { it.getAttributeNS(XML, "lang") == "x-default" }
                ?: doc.createElementNS(RDF, "rdf:li").apply { setAttributeNS(XML, "xml:lang", "x-default"); alternatives.insertBefore(this, alternatives.firstChild) }
            default.textContent = text
        }
        alt("title", value.title); alt("description", value.description)
        property(KT, "kt", "StorageLocation").textContent = value.location
        // ExifInterface.setAttribute käyttää ASCII-tavujonoa myös XMP:lle. XML:n
        // merkkiviittaukset säilyttävät ääkköset ja emojit siinä häviöttömästi.
        val output = ByteArrayOutputStream()
        TransformerFactory.newInstance().newTransformer().apply {
            setOutputProperty("omit-xml-declaration", "yes"); setOutputProperty("encoding", "US-ASCII")
        }.transform(DOMSource(doc), StreamResult(output))
        return output.toString("US-ASCII")
    }
}
