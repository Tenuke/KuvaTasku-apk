package fi.kuvatasku

import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID

class CloudMediaUiTest {
    @Test fun ownImageOpensInsideAppAndLocalTagsSurviveRecreation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        // Valmistajan taustakäynnistysrajoitus edellyttää sovelluksen tuomista
        // ensin näkyviin. Tämä ei muuta tietokantaa tai käyttäjän mediaa.
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("am start -W -f 0x14000000 -n fi.kuvatasku/.GalleryActivity").use {
            java.io.FileInputStream(it.fileDescriptor).use { stream -> stream.readBytes() }
        }
        val id = UUID.randomUUID().toString()
        val account = "synthetic-ui-$id"
        val item = CloudItem("synthetic-drive", id, "Synthetic preview", "image/png", false, "synthetic-etag", 1)
        val directory = File(context.cacheDir,"onedrive-preview").apply { mkdirs() }
        val file = File(directory,"test-$id.png")
        Bitmap.createBitmap(24,24,Bitmap.Config.ARGB_8888).let { bitmap ->
            bitmap.eraseColor(android.graphics.Color.MAGENTA)
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }; bitmap.recycle()
        }
        val intent = Intent(context,CloudMediaActivity::class.java).putExtra("item",CloudNotes.encode(item).toString())
            .putExtra("account",account).putExtra("preview",file.name)
        fun all(view: View): List<View> = listOf(view) + if(view is ViewGroup) (0 until view.childCount).flatMap { all(view.getChildAt(it)) } else emptyList()
        try {
            ActivityScenario.launch<CloudMediaActivity>(intent).use { scenario ->
                val end = SystemClock.uptimeMillis()+20000
                var ready = false
                while(!ready && SystemClock.uptimeMillis()<end) {
                    scenario.onActivity { activity -> ready = all(activity.window.decorView).filterIsInstance<EditText>().single().isEnabled }
                    if(!ready) SystemClock.sleep(100)
                }
                assertTrue(ready)
                scenario.onActivity { activity ->
                    val views = all(activity.window.decorView)
                    assertEquals(1, views.filterIsInstance<ZoomImageView>().size)
                    views.filterIsInstance<EditText>().single().setText("Testikuva, hakukoe, Testikuva")
                    views.filterIsInstance<Button>().single { it.text.toString().equals("Tallenna paikallisesti",true) }.performClick()
                }
                CloudNotes(context).use { notes ->
                    val deadline = SystemClock.uptimeMillis()+5000
                    while(notes.find(account,item)==null && SystemClock.uptimeMillis()<deadline) SystemClock.sleep(50)
                    assertEquals(listOf("Testikuva","hakukoe"),notes.find(account,item)!!.metadata.tags)
                    assertEquals("local",notes.find(account,item)!!.state)
                }
                scenario.recreate()
                var restored = false
                val deadline = SystemClock.uptimeMillis()+10000
                while(!restored && SystemClock.uptimeMillis()<deadline) {
                    scenario.onActivity { activity -> restored = parseTags(all(activity.window.decorView).filterIsInstance<EditText>().single().text.toString()) == listOf("Testikuva","hakukoe") }
                    if(!restored) SystemClock.sleep(50)
                }
                assertTrue(restored)
            }
        } finally {
            CloudNotes(context).use { it.writableDatabase.delete("notes","account=?",arrayOf(account)) }
            file.delete()
        }
    }
}
