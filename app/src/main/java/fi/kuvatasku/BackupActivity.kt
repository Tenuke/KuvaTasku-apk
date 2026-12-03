package fi.kuvatasku

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.WindowInsets
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Button
import android.widget.Toast
import android.window.OnBackInvokedDispatcher

/** Käyttäjän käynnistämä salattu vienti ja lisävä palautus. Mediaa ei kopioida arkistoon. */
class BackupActivity : ThemedActivity() {
    companion object {
        private const val CREATE_BACKUP = 61
        private const val OPEN_BACKUP = 62
        private const val LINK_MEDIA = 63
        private const val BACKUP_MIME = "application/vnd.kuvatasku.backup"
    }
    private val app get() = application as KuvaTaskuApp
    private val colors get() = AppColors(this)
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private var exportPassword: CharArray? = null
    private var linkTarget: TransferReference? = null
    private var statusMessage = ""
    private lateinit var root: LinearLayout
    private lateinit var status: TextView

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { finish() }
        render()
        refreshPending()
    }

    private fun text(value: String, size: Float = 16f) = TextView(this).apply {
        text = value; textSize = size; setTextColor(colors.text); setPadding(0, dp(8), 0, dp(8))
    }

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label; setOnClickListener { action() }
    }

    private fun render(references: List<TransferReference> = emptyList()) {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(colors.background)
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                view.setPadding(dp(16) + bars.left, bars.top, dp(16) + bars.right, bars.bottom); insets
            }
        }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(button(getString(R.string.takaisin)) { finish() })
        header.addView(text(getString(R.string.backup_title), 22f))
        root.addView(header)
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, dp(24)) }
        content.addView(text(getString(R.string.backup_description)))
        content.addView(button(getString(R.string.backup_create)) { askExportPassword() })
        content.addView(button(getString(R.string.backup_restore)) {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"; putExtra(Intent.EXTRA_MIME_TYPES, arrayOf(BACKUP_MIME, "application/octet-stream"))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }, OPEN_BACKUP)
        })
        status = text(statusMessage)
        content.addView(status)
        content.addView(text(getString(R.string.backup_pending_title), 19f))
        if (references.isEmpty()) content.addView(text(getString(R.string.backup_no_pending)))
        references.forEach { reference ->
            val uses = buildList {
                if (reference.mediaCount > 0) add(getString(R.string.backup_media_count, reference.mediaCount))
                if (reference.coverCount > 0) add(getString(R.string.backup_cover_count, reference.coverCount))
            }.joinToString(" · ")
            content.addView(text("${reference.name}\n$uses"))
            content.addView(button(getString(R.string.backup_relink)) { chooseReplacement(reference) })
        }
        root.addView(ScrollView(this).apply { addView(content) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root); root.requestApplyInsets()
    }

    private fun refreshPending() {
        app.io.submit {
            val refs = runCatching { app.store.pendingTransferReferences() }.getOrDefault(emptyList())
            runOnUiThread { if (!isDestroyed) render(refs) }
        }
    }

    private fun setStatus(value: String) {
        statusMessage = value
        if (::status.isInitialized) status.text = value
    }

    private fun askExportPassword() {
        passwordDialog(confirm = true) { password ->
            if (password == null) return@passwordDialog
            exportPassword?.fill('\u0000')
            exportPassword = password
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE); type = BACKUP_MIME
                putExtra(Intent.EXTRA_TITLE, "KuvaTasku-varmuuskopio-${java.time.LocalDate.now()}.ktbackup")
            }, CREATE_BACKUP)
        }
    }

    private fun passwordDialog(confirm: Boolean, done: (CharArray?) -> Unit) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(12), dp(24), 0) }
        val first = EditText(this).apply {
            hint = getString(if (confirm) R.string.backup_new_password else R.string.backup_password)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            isSingleLine = true
        }
        box.addView(first)
        val second = if (confirm) EditText(this).apply {
            hint = getString(R.string.backup_confirm_password)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            isSingleLine = true
        } else null
        second?.let(box::addView)
        val dialog = AlertDialog.Builder(this).setTitle(getString(if (confirm) R.string.backup_password_title_create else R.string.backup_password_title_restore))
            .setMessage(getString(R.string.backup_password_explanation))
            .setView(box).setNegativeButton(R.string.peruuta) { _, _ -> first.text.clear(); second?.text?.clear(); done(null) }
            .setPositiveButton(if (confirm) R.string.backup_create else R.string.backup_continue, null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val value = first.text.toString()
                if (value.length < 8) { first.error = getString(R.string.backup_password_too_short); return@setOnClickListener }
                if (second != null && value != second.text.toString()) { second.error = getString(R.string.backup_password_mismatch); return@setOnClickListener }
                val secret = value.toCharArray()
                first.text.clear(); second?.text?.clear()
                dialog.dismiss(); done(secret)
            }
        }
        dialog.setOnCancelListener { first.text.clear(); second?.text?.clear(); done(null) }
        dialog.show()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data?.data == null) {
            exportPassword?.fill('\u0000'); exportPassword = null; linkTarget = null
            return
        }
        when (requestCode) {
            CREATE_BACKUP -> export(data.data!!)
            OPEN_BACKUP -> askRestorePassword(data.data!!)
            LINK_MEDIA -> relink(data.data!!)
        }
    }

    private fun export(target: Uri) {
        val password = exportPassword ?: run { setStatus(getString(R.string.backup_export_cancelled)); return }
        exportPassword = null
        setStatus(getString(R.string.backup_working))
        app.io.submit {
            val result = runCatching {
                val notes = CloudNotes(this)
                val payload = try { DataTransfer.snapshot(this, app.store, notes) } finally { notes.close() }
                val encoded = DataTransfer.encodeEncrypted(payload, password)
                val output = contentResolver.openOutputStream(target, "wt") ?: error("Varmuuskopiotiedostoa ei voi kirjoittaa.")
                output.use { it.write(encoded) }
                payload.getJSONObject("local").getJSONArray("media").length() to payload.getJSONObject("local").getJSONArray("collections").length()
            }
            password.fill('\u0000')
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                setStatus(result.fold({ getString(R.string.backup_export_done,
                    resources.getQuantityString(R.plurals.backup_media_items, it.first, it.first),
                    resources.getQuantityString(R.plurals.backup_collection_items, it.second, it.second)) }, { getString(R.string.backup_failed, it.message ?: "") }))
            }
        }
    }

    private fun askRestorePassword(source: Uri) {
        passwordDialog(confirm = false) { password ->
            if (password == null) return@passwordDialog
            setStatus(getString(R.string.backup_working))
            app.io.submit {
                val parsed = runCatching {
                    val input = contentResolver.openInputStream(source) ?: error("Varmuuskopiotiedostoa ei voi lukea.")
                    try { DataTransfer.readEncrypted(input, password) } finally { input.close() }
                }
                password.fill('\u0000')
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    parsed.onFailure { setStatus(getString(R.string.backup_failed, it.message ?: "")) }
                    parsed.onSuccess(::confirmRestore)
                }
            }
        }
    }

    private fun confirmRestore(data: org.json.JSONObject) {
        val local = data.getJSONObject("local")
        AlertDialog.Builder(this)
            .setTitle(R.string.backup_restore_title)
            .setMessage(getString(R.string.backup_restore_summary,
                resources.getQuantityString(R.plurals.backup_media_items, local.getJSONArray("media").length(), local.getJSONArray("media").length()),
                resources.getQuantityString(R.plurals.backup_collection_items, local.getJSONArray("collections").length(), local.getJSONArray("collections").length()),
                resources.getQuantityString(R.plurals.backup_cloud_items, data.getJSONArray("cloudNotes").length(), data.getJSONArray("cloudNotes").length())))
            .setNegativeButton(R.string.peruuta, null)
            .setPositiveButton(R.string.backup_restore) { _, _ -> restore(data) }
            .show()
    }

    private fun restore(data: org.json.JSONObject) {
        setStatus(getString(R.string.backup_working))
        app.io.submit {
            val result = runCatching {
                val notes = CloudNotes(this)
                try { DataTransfer.restore(this, app.store, notes, data) } finally { notes.close() }
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                setStatus(result.fold({ getString(R.string.backup_restore_done,
                    resources.getQuantityString(R.plurals.backup_media_items, it.mediaCount, it.mediaCount),
                    resources.getQuantityString(R.plurals.backup_collection_items, it.collectionCount, it.collectionCount),
                    resources.getQuantityString(R.plurals.backup_cloud_items, it.cloudNoteCount, it.cloudNoteCount),
                    resources.getQuantityString(R.plurals.backup_reference_items, it.pendingReferenceCount, it.pendingReferenceCount)) },
                    { getString(R.string.backup_failed, it.message ?: "") }))
                refreshPending()
            }
        }
    }

    private fun chooseReplacement(reference: TransferReference) {
        linkTarget = reference
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = if (reference.mime.startsWith("video/")) "video/*" else "image/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }, LINK_MEDIA)
    }

    private fun relink(target: Uri) {
        val reference = linkTarget ?: return
        linkTarget = null
        setStatus(getString(R.string.backup_working))
        app.io.submit {
            val result = runCatching {
                val access = MediaAccess(contentResolver)
                access.retain(target)
                val mime = contentResolver.getType(target) ?: error("Valitun tiedoston tyyppiä ei voitu tunnistaa.")
                contentResolver.openAssetFileDescriptor(target, "r")?.use { } ?: error("Valittua tiedostoa ei voi lukea.")
                app.store.relinkTransferReference(reference, target, mime, access.name(target), this)
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                setStatus(result.fold({ getString(R.string.backup_relink_done) }, { getString(R.string.backup_failed, it.message ?: "") }))
                refreshPending()
            }
        }
    }
}
