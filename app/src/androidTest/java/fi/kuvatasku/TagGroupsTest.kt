package fi.kuvatasku

import org.junit.Assert.*
import org.junit.Test

class TagGroupsTest {
    private fun photo(id: String, date: Long, vararg tags: String) = GalleryPhoto("content://test/$id", "$id.jpg", "image/jpeg", date, "Testit",
        if (tags.isEmpty()) null else MediaEntry(id, "content://test/$id", "image/jpeg", "$id.jpg", tags.toList()))

    @Test fun overlappingTagsUseExactNormalizedMembershipAndNewestCover() {
        val older = photo("old", 1, " Testikuva ", "Ääkkönen", "testikuva")
        val newer = photo("new", 2, "testikuva", "Testi")
        val groups = tagGroups(listOf(older, newer, older))
        val test = groups.single { it.key == "testikuva" }
        assertEquals(listOf(newer, older), test.photos)
        assertEquals(1, groups.single { it.key == "testi" }.photos.size)
        assertTrue(matchesTag(older, "ÄÄKKÖNEN"))
        assertFalse(matchesTag(older, "Testi"))
        assertEquals(2, groups.count { older in it.photos })
    }
    @Test fun untaggedIncludesPhotosWithoutRecordsAndPhotosWithOnlyOtherMetadata() {
        val unrecorded = photo("unrecorded", 1)
        val titled = photo("title", 2).copy(entry = MediaEntry("title", "content://test/title", "image/jpeg", "title.jpg", emptyList(), title = "Otsikko"))
        val tagged = photo("tagged", 3, "Merkintä")
        val untagged = tagGroups(listOf(unrecorded, titled, tagged)).single { it.key.isEmpty() }
        assertEquals(listOf(titled, unrecorded), untagged.photos)
        assertTrue(matchesTag(titled, "")); assertFalse(matchesTag(tagged, ""))
    }
    @Test fun emptyLibraryAndEmptyUntaggedGroupRemainDistinct() {
        assertTrue(tagGroups(emptyList()).isEmpty())
        val groups = tagGroups(listOf(photo("tagged", 1, "Ilman tunnisteita")))
        assertEquals(2, groups.size)
        assertEquals("ilman tunnisteita", groups.first().key)
        assertEquals("", groups.last().key)
        assertTrue(groups.last().photos.isEmpty())
    }
}
