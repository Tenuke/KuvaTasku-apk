package fi.kuvatasku

data class PhotoMetadata(val tags: List<String> = emptyList(), val title: String = "", val description: String = "", val location: String = "") {
    fun matches(query: String): Boolean {
        val key = searchKey(query)
        return key.isEmpty() || (tags + listOf(title, description, location)).any { searchKey(it).contains(key) }
    }
}
