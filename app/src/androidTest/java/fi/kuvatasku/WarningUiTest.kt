package fi.kuvatasku

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo as Node
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

/** Own transient views and unsaved drafts only; no user database writes. */
class WarningUiTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private fun shell(command: String) { instrumentation.uiAutomation.executeShellCommand(command).use { java.io.FileInputStream(it.fileDescriptor).use { stream -> stream.readBytes() } } }
    private fun find(node: Node?, text: String): Node? {
        if(node == null) return null
        if(node.text?.toString()?.equals(text, true) == true) return node
        for(i in 0 until node.childCount) find(node.getChild(i), text)?.let { return it }
        return null
    }
    private fun text(value: String): Node {
        val end = SystemClock.uptimeMillis() + 10000
        while(SystemClock.uptimeMillis() < end) {
            find(instrumentation.uiAutomation.rootInActiveWindow, value)?.takeIf { it.isEnabled }?.let { return it }
            SystemClock.sleep(100)
        }
        error("Expected test UI not found")
    }
    private fun click(value: String) { assertTrue(text(value).performAction(Node.ACTION_CLICK)); instrumentation.waitForIdleSync() }
    private fun stage(value: String) { instrumentation.sendStatus(0, android.os.Bundle().apply { putString("stream", "\nWarningUi: $value\n") }) }
    @Test fun systemBackProtectsUnsavedMetadataAndCollectionDrafts() {
        stage("launch gallery")
        shell("am start -W -f 0x14000000 -n fi.kuvatasku/.GalleryActivity")
        val intent = Intent(context, MetadataActivity::class.java)
            .putStringArrayListExtra("uris", arrayListOf("content://test/unsaved-warning-draft"))
            .putStringArrayListExtra("mimes", arrayListOf("video/webm"))
            .putStringArrayListExtra("names", arrayListOf("Synthetic draft"))
        stage("launch metadata")
        ActivityScenario.launch<MetadataActivity>(intent).use { scenario ->
            stage("wait metadata ready")
            text(context.getString(R.string.tallenna))
            val field = text(context.getString(R.string.otsikko))
            // Locate the actual editable field by its content description.
            fun editable(node: Node?): Node? {
                if(node == null) return null
                if(node.contentDescription?.toString() == context.getString(R.string.otsikko) && node.isEditable) return node
                for(i in 0 until node.childCount) editable(node.getChild(i))?.let { return it }
                return null
            }
            assertNotNull(field)
            val end = SystemClock.uptimeMillis()+10000
            var input: Node? = null
            while(input == null && SystemClock.uptimeMillis()<end) { input = editable(instrumentation.uiAutomation.rootInActiveWindow); if(input == null) SystemClock.sleep(100) }
            assertTrue(input!!.performAction(Node.ACTION_SET_TEXT, android.os.Bundle().apply { putCharSequence(Node.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,"Synthetic unsaved title") }))
            scenario.onActivity { it.window.insetsController?.hide(android.view.WindowInsets.Type.ime()); it.currentFocus?.clearFocus() }
            SystemClock.sleep(500)
            stage("system back")
            shell("input keyevent 4")
            text(context.getString(R.string.hylataanko_muutokset))
            click(context.getString(R.string.jatka_muokkausta))
            scenario.onActivity { it.window.insetsController?.hide(android.view.WindowInsets.Type.ime()); it.currentFocus?.clearFocus() }
            SystemClock.sleep(500)
            stage("system back")
            shell("input keyevent 4")
            click(context.getString(R.string.hylkaa))
        }
        // MIUI blocks launching the next Activity after the previous test task finishes.
        shell("am start -W -f 0x14000000 -n fi.kuvatasku/.GalleryActivity")
        stage("launch collections")
        ActivityScenario.launch<InstructionsActivity>(Intent(context, InstructionsActivity::class.java)).use { scenario ->
            click(context.getString(R.string.uusi_kokoelma))
            scenario.onActivity { it.window.insetsController?.hide(android.view.WindowInsets.Type.ime()); it.currentFocus?.clearFocus() }
            SystemClock.sleep(500)
            stage("system back")
            shell("input keyevent 4")
            text(context.getString(R.string.hylataanko_tallentamattomat_muutokset))
            click(context.getString(R.string.jatka_muokkausta))
            scenario.onActivity { it.window.insetsController?.hide(android.view.WindowInsets.Type.ime()); it.currentFocus?.clearFocus() }
            SystemClock.sleep(500)
            stage("system back")
            shell("input keyevent 4")
            click(context.getString(R.string.hylkaa))
            text(context.getString(R.string.uusi_kokoelma))
            stage("system back")
            shell("input keyevent 4")
        }
    }
    @Test fun zoomConstructorTapDoubleTapAndSwipeRemainDistinct() {
        lateinit var view: ZoomImageView
        lateinit var bitmap: Bitmap
        var clicks = 0
        val directions = mutableListOf<Int>()
        instrumentation.runOnMainSync {
            assertNotNull(ZoomImageView(context))
            view = ZoomImageView(context) { directions.add(it) }
            view.layout(0,0,1000,1000)
            bitmap = Bitmap.createBitmap(100,100,Bitmap.Config.ARGB_8888)
            view.setImageBitmap(bitmap)
            view.setOnClickListener { clicks++ }
        }
        fun touch(action: Int, x: Float, down: Long) = instrumentation.runOnMainSync {
            val event = MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,500f,0)
            view.onTouchEvent(event); event.recycle()
        }
        fun tap() { val down=SystemClock.uptimeMillis(); touch(MotionEvent.ACTION_DOWN,500f,down); touch(MotionEvent.ACTION_UP,500f,down) }
        tap(); SystemClock.sleep(400); assertEquals(1,clicks)
        clicks=0; tap(); SystemClock.sleep(80); tap(); SystemClock.sleep(400)
        instrumentation.runOnMainSync { val values=FloatArray(9); view.imageMatrix.getValues(values); assertTrue(values[Matrix.MSCALE_X]>10f) }
        assertEquals(0,clicks)
        tap(); SystemClock.sleep(80); tap(); SystemClock.sleep(400)
        val down=SystemClock.uptimeMillis(); touch(MotionEvent.ACTION_DOWN,900f,down); touch(MotionEvent.ACTION_MOVE,100f,down); touch(MotionEvent.ACTION_UP,100f,down)
        SystemClock.sleep(400)
        assertEquals(listOf(1),directions); assertEquals(0,clicks)
        instrumentation.runOnMainSync { view.setImageBitmap(null); bitmap.recycle() }
    }
}
