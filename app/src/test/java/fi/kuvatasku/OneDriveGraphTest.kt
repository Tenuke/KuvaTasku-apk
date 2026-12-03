package fi.kuvatasku

import org.junit.Assert.*
import org.junit.Test

class OneDriveGraphTest {
    @Test fun writesWithoutAnExactVersionAreRejectedBeforeNetworkAccess() {
        val graph = OneDriveGraph("unused-test-token")
        val item = CloudItem("drive", "item", "test.png", "image/png", false, "", 1)
        val file = java.io.File("does-not-exist-test-fixture")
        assertTrue(runCatching { graph.replace(item, file) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { graph.replace(item.copy(eTag="*"), file) }.exceptionOrNull() is IllegalArgumentException)
    }
    @Test fun onlyGraphV1MayReceiveTheMicrosoftToken() {
        assertEquals("graph.microsoft.com", OneDriveGraph.graphUrl("https://graph.microsoft.com/v1.0/me/drive").host)
        listOf(
            "http://graph.microsoft.com/v1.0/me/drive",
            "https://graph.microsoft.com.evil.invalid/v1.0/me/drive",
            "https://graph.microsoft.com@evil.invalid/v1.0/me/drive",
            "https://user@graph.microsoft.com/v1.0/me/drive",
            "https://graph.microsoft.com:443/v1.0/me/drive",
            "https://graph.microsoft.com/beta/me/drive",
            "https://example.invalid/v1.0/me/drive"
        ).forEach { address -> assertTrue(address, runCatching { OneDriveGraph.graphUrl(address) }.isFailure) }
    }
    @Test fun failuresHaveSafeUserMessagesWithoutResponseBodies() {
        assertTrue(OneDriveGraph.GraphFailure(404).message!!.contains("ei enää löydy"))
        assertTrue(OneDriveGraph.GraphFailure(401).message!!.contains("Kirjaudu"))
        assertTrue(OneDriveGraph.GraphFailure(429).message!!.contains("myöhemmin"))
    }
}
