package fi.kuvatasku

import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Varmistaa oikean Activity-käynnistyksen myös valmistajakohtaisessa Android 13:ssa.
 * Käyttäjän jo sallimaa kirjastoa vain luetaan; lupaa tai tietoja ei muuteta testissä.
 */
class GalleryLaunchTest {
    @Test fun galleryStartsWithExistingPhotoPermission() {
        assumeTrue(PhoneGallery(InstrumentationRegistry.getInstrumentation().targetContext).hasFullAccess())
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        // Sama käynnistysreitti kuin oikeassa APK-kokeessa; ei riippuvuutta valmistajan
        // taustakäynnistyssäännöistä tai ActivityScenarion intenttivertailusta.
        instrumentation.uiAutomation.executeShellCommand("am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n fi.kuvatasku/.GalleryActivity").use { descriptor ->
            java.io.FileInputStream(descriptor.fileDescriptor).use { it.readBytes() }
        }
        // Varmennetaan oikea näkyvä ikkuna, ei testikirjaston intentti-/Activity-rekisteriä.
        // Tämä havaitsee myös käynnistyksessä kaatuvan sovelluksen.
        val deadline = SystemClock.uptimeMillis() + 5000
        var visible = false
        while (!visible && SystemClock.uptimeMillis() < deadline) {
            visible = instrumentation.uiAutomation.rootInActiveWindow?.packageName?.toString() == "fi.kuvatasku"
            if (!visible) SystemClock.sleep(50)
        }
        assertTrue("Gallerian tulee käynnistyä näkyviin", visible)
    }
}
