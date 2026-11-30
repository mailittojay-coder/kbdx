package com.kdbxvault.ui

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import app.keemobile.kotpass.database.header.DatabaseHeader
import app.keemobile.kotpass.database.header.KdfParameters
import com.kdbxvault.Prefs
import com.kdbxvault.Session

/** App settings, or (with EXTRA_DATABASE) KeePassX's "Database settings" + "Change master key". */
class SettingsActivity : BaseActivity() {

    private val isDatabase get() = intent.getBooleanExtra(EXTRA_DATABASE, false)
    override val requiresVault get() = isDatabase
    override fun showUp() = true

    private lateinit var content: LinearLayout
    private var newKeyUri: Uri? = null
    private var keyLabel: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (isFinishing) return
        content = vertical(16)
        setContentView(scroll(content))
        if (isDatabase) buildDatabase() else buildApp()
    }

    // ------------------------------------------------------------ app settings

    private fun buildApp() {
        title = "Settings"
        content.removeAllViews()
        content.label("SECURITY")
        choice(
            "Clear clipboard after", Prefs.clipboardClearSeconds,
            listOf(0 to "Never", 10 to "10 seconds", 20 to "20 seconds", 30 to "30 seconds", 60 to "1 minute", 120 to "2 minutes")
        ) { Prefs.clipboardClearSeconds = it }
        choice(
            "Lock when app is in background for", Prefs.lockTimeoutSeconds,
            listOf(0 to "Immediately", 30 to "30 seconds", 60 to "1 minute", 300 to "5 minutes",
                900 to "15 minutes", 3600 to "1 hour", -1 to "Never")
        ) { Prefs.lockTimeoutSeconds = it }
        content.check("Lock when the screen turns off", Prefs.lockOnScreenOff) { Prefs.lockOnScreenOff = it }
        content.check("Show passwords by default", Prefs.showPasswords) { Prefs.showPasswords = it }
        content.check("Remember last key file location", Prefs.rememberKeyFile) {
            Prefs.rememberKeyFile = it
            if (!it) Prefs.recentKeyUri = null
        }
        content.divider()
        content.text(
            "Screenshots and the recent-apps preview are always blocked. " +
                "Copied passwords are marked sensitive so Android 13+ hides them in clipboard previews.",
            13f, secondary = true
        )
        content.button("Forget recent database") {
            Prefs.recentUri?.let { u ->
                runCatching {
                    contentResolver.releasePersistableUriPermission(
                        Uri.parse(u),
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                }
            }
            Prefs.recentUri = null; Prefs.recentName = null; Prefs.recentKeyUri = null
            toast("Forgotten")
        }
    }

    private fun choice(title: String, current: Int, options: List<Pair<Int, String>>, onPick: (Int) -> Unit) {
        val row = content.context.vertical(0) {
            setPadding(0, dp(10), 0, dp(10))
            text(title, 16f)
        }
        val value = row.text(options.firstOrNull { it.first == current }?.second ?: "$current", 14f, secondary = true)
        row.isClickable = true
        row.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle(title)
                .setSingleChoiceItems(options.map { it.second }.toTypedArray(),
                    options.indexOfFirst { it.first == current }) { d, i ->
                    onPick(options[i].first)
                    value.text = options[i].second
                    d.dismiss()
                    buildApp()
                }
                .show()
        }
        content.addView(row, matchWrap())
    }

    // ------------------------------------------------------- database settings

    private fun buildDatabase() {
        title = "Database settings"
        val v = vault
        val m = v.meta
        content.removeAllViews()

        content.label("GENERAL")
        val name = content.edit("Database name", m.name)
        val desc = content.edit("Description", m.description, multiLine = true)
        val user = content.edit("Default user name", m.defaultUser)
        val bin = content.check("Use recycle bin", m.recycleBinEnabled)
        content.text("Max. history items per entry (-1 = unlimited)", 14f, secondary = true)
        val hist = content.edit("10", m.historyMaxItems.toString())
        hist.inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_SIGNED
        content.button("Save settings") {
            v.setDatabaseInfo(name.text.toString(), desc.text.toString(), user.text.toString())
            if (bin.isChecked != m.recycleBinEnabled) v.setRecycleBinEnabled(bin.isChecked)
            hist.text.toString().toIntOrNull()?.let { if (it != m.historyMaxItems) v.setHistoryMaxItems(it) }
            changed()
            toast("Saved")
            buildDatabase()
        }

        content.divider()
        content.label("ENCRYPTION")
        val h = v.db.header
        val cipher = when (h.cipherId.toString().lowercase()) {
            "31c1f2e6-bf71-4350-be58-05216afc5aff" -> "AES-256"
            "d6038a2b-8b6f-4cb5-a524-339a31dbb59a" -> "ChaCha20"
            "ad68f29f-576f-4bb9-a36a-d47af965346c" -> "Twofish"
            else -> h.cipherId.toString()
        }
        val kdf = when (h) {
            is DatabaseHeader.Ver4x -> when (val p = h.kdfParameters) {
                is KdfParameters.Argon2 ->
                    "${p.variant.name}, ${p.memory / (1024UL * 1024UL)} MiB, ${p.iterations} iterations, ${p.parallelism} threads"
                is KdfParameters.Aes -> "AES-KDF, ${p.rounds} rounds"
            }
            is DatabaseHeader.Ver3x -> "AES-KDF, ${h.transformRounds} rounds"
        }
        content.text(
            "File: ${Session.fileName}\nFormat: ${v.formatDescription}\nCipher: $cipher\nKey derivation: $kdf",
            14f
        )
        content.text(
            "Encryption settings are kept exactly as they are in the file. " +
                "To change them, use KeePassXC on a desktop.",
            12f, secondary = true
        )

        content.divider()
        content.label("MASTER KEY")
        content.button("Change master key…") { changeMasterKey() }
        content.text(
            "Last changed: ${m.masterKeyChanged.pretty()}", 12f, secondary = true
        )
    }

    private fun changeMasterKey() {
        newKeyUri = null
        val box = vertical(20)
        val pw1 = box.edit("New password", password = true)
        val pw2 = box.edit("Repeat new password", password = true)
        box.check("Show password", false) {
            pw1.setPasswordVisible(it); pw2.setPasswordVisible(it)
            pw2.visibility = if (it) View.GONE else View.VISIBLE
        }
        box.label("KEY FILE (OPTIONAL)")
        keyLabel = box.text("None", 15f)
        box.addView(box.context.horizontal {
            button("Choose…", weight1()) {
                startActivityForResult(
                    Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),
                    REQ_KEY
                )
            }
            button("None", weight1()) { newKeyUri = null; keyLabel?.text = "None" }
        }, matchWrap())
        box.text(
            "Make sure you remember the new password (and keep a copy of the key file). " +
                "Without them the database can't be opened.",
            12f, secondary = true
        )
        val dlg = AlertDialog.Builder(this)
            .setTitle("Change master key")
            .setView(scroll(box))
            .setPositiveButton("Change", null)
            .setNegativeButton("Cancel", null)
            .show()
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val p = pw1.text.toString()
            when {
                pw2.visibility == View.VISIBLE && p != pw2.text.toString() -> toast("Passwords don't match")
                p.isEmpty() && newKeyUri == null -> toast("Set a password and/or a key file")
                else -> applyNewKey(dlg, p, pw1, pw2)
            }
        }
    }

    private fun applyNewKey(dlg: AlertDialog, p: String, vararg fields: EditText) {
        val key = newKeyUri?.let { u -> runCatching { contentResolver.openInputStream(u)?.use { it.readBytes() } }.getOrNull() }
        if (newKeyUri != null && key == null) { toast("Cannot read the key file"); return }
        vault.changeMasterKey(p, key)
        fields.forEach { it.setText("") }
        dlg.dismiss()
        Session.save(this) { err ->
            if (err == null) {
                if (newKeyUri != null) Prefs.recentKeyUri = if (Prefs.rememberKeyFile) newKeyUri.toString() else null
                else Prefs.recentKeyUri = null
                alert("Master key changed", "Use the new password${if (newKeyUri != null) " and key file" else ""} next time you unlock.")
                buildDatabase()
            } else {
                alert("Could not save", "The new master key is NOT saved yet: ${err.message}")
            }
        }
    }

    @Deprecated("Framework API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val u = data?.data
        if (requestCode == REQ_KEY && resultCode == RESULT_OK && u != null) {
            runCatching { contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            newKeyUri = u
            keyLabel?.text = runCatching {
                contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull() ?: "Key file selected"
        }
    }

    companion object {
        const val EXTRA_DATABASE = "database"
        private const val REQ_KEY = 10
    }
}
