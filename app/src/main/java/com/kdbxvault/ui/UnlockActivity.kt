package com.kdbxvault.ui

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.kdbxvault.Prefs
import com.kdbxvault.Session
import com.kdbxvault.core.NotADatabaseException
import com.kdbxvault.core.Vault
import com.kdbxvault.core.WrongCredentialsException

/** Start screen: pick a .kdbx file, enter the master key, unlock (KeePassX "Open database"). */
class UnlockActivity : BaseActivity() {

    override val requiresVault = false

    private var dbUri: Uri? = null
    private var keyUri: Uri? = null

    private lateinit var dbName: TextView
    private lateinit var password: EditText
    private lateinit var keyName: TextView
    private lateinit var unlockBtn: Button
    private lateinit var progress: ProgressBar
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Session.isOpen) {
            openBrowser()
            return
        }
        title = "Unlock database"

        val root = vertical(20) {
            text("🔐", 48f).gravity = Gravity.CENTER_HORIZONTAL
            text("KdbxVault", 26f, bold = true).gravity = Gravity.CENTER_HORIZONTAL
            text("KeePass-compatible password safe", 14f, secondary = true).gravity = Gravity.CENTER_HORIZONTAL
            divider()

            label("DATABASE")
            dbName = text("No database selected", 18f, bold = true)
            addView(horizontal {
                button("Open file…", weight1()) { pickDatabase() }
                button("New database…", weight1()) { pickCreateLocation() }
            }, matchWrap())

            label("MASTER PASSWORD")
            password = edit("Password", password = true)
            password.imeOptions = EditorInfo.IME_ACTION_DONE
            password.setOnEditorActionListener { _, action, ev ->
                if (action == EditorInfo.IME_ACTION_DONE ||
                    (ev?.keyCode == KeyEvent.KEYCODE_ENTER && ev.action == KeyEvent.ACTION_DOWN)
                ) { unlock(); true } else false
            }
            check("Show password", false) { password.setPasswordVisible(it) }

            label("KEY FILE (OPTIONAL)")
            addView(horizontal {
                keyName = text("None", 16f, params = weight1())
                button("Choose…", wrapWrap()) { pickKeyFile() }
                button("Clear", wrapWrap()) { setKey(null) }
            }, matchWrap())

            unlockBtn = button("Unlock") { unlock() }
            (unlockBtn.layoutParams as LinearLayout.LayoutParams).topMargin = dp(16)
            progress = ProgressBar(context).apply { isIndeterminate = true; visibility = View.GONE }
            addView(progress, wrapWrap().apply { gravity = Gravity.CENTER_HORIZONTAL })
            status = text("", 14f)
            status.gravity = Gravity.CENTER_HORIZONTAL
        }
        setContentView(scroll(root))

        Prefs.recentUri?.let { s ->
            val u = Uri.parse(s)
            if (hasPermission(u)) setDatabase(u, Prefs.recentName ?: nameOf(u)) else Prefs.recentUri = null
        }
        if (Prefs.rememberKeyFile) Prefs.recentKeyUri?.let { s ->
            val u = Uri.parse(s)
            if (hasPermission(u)) setKey(u)
        }
        refresh()
    }

    private fun hasPermission(u: Uri) =
        contentResolver.persistedUriPermissions.any { it.uri == u && it.isReadPermission }

    private fun refresh() {
        unlockBtn.isEnabled = dbUri != null && progress.visibility != View.VISIBLE
    }

    private fun setDatabase(u: Uri, name: String) {
        dbUri = u
        dbName.text = name
        status.text = ""
        refresh()
    }

    private fun setKey(u: Uri?) {
        keyUri = u
        keyName.text = u?.let { nameOf(it) } ?: "None"
        Prefs.recentKeyUri = if (Prefs.rememberKeyFile) u?.toString() else null
    }

    private fun nameOf(u: Uri): String = runCatching {
        contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: u.lastPathSegment ?: "database.kdbx"

    // ------------------------------------------------------------ file pickers

    private fun pickDatabase() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        startActivityForResult(i, REQ_OPEN)
    }

    private fun pickKeyFile() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        startActivityForResult(i, REQ_KEY)
    }

    private fun pickCreateLocation() {
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/octet-stream")
            .putExtra(Intent.EXTRA_TITLE, "Passwords.kdbx")
        startActivityForResult(i, REQ_CREATE)
    }

    @Deprecated("Framework API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val u = data?.data ?: return
        if (resultCode != RESULT_OK) return
        val rw = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        when (requestCode) {
            REQ_OPEN -> {
                runCatching { contentResolver.takePersistableUriPermission(u, rw) }
                    .onFailure {
                        runCatching {
                            contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        toast("This location is read-only: changes can't be saved")
                    }
                val name = nameOf(u)
                Prefs.recentUri = u.toString()
                Prefs.recentName = name
                setDatabase(u, name)
                password.requestFocus()
            }
            REQ_KEY -> {
                runCatching { contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                setKey(u)
            }
            REQ_CREATE -> {
                runCatching { contentResolver.takePersistableUriPermission(u, rw) }
                showCreateDialog(u)
            }
        }
    }

    // ------------------------------------------------------------ unlock / create

    private fun readKeyFile(): ByteArray? = keyUri?.let { u ->
        contentResolver.openInputStream(u)?.use { it.readBytes() }
            ?: throw IllegalStateException("Cannot read the key file")
    }

    private fun busy(b: Boolean, msg: String = "") {
        progress.visibility = if (b) View.VISIBLE else View.GONE
        status.text = msg
        refresh()
    }

    private fun unlock() {
        val u = dbUri ?: return
        if (progress.visibility == View.VISIBLE) return
        val pw = password.text.toString()
        busy(true, "Decrypting…")
        async({
            val key = readKeyFile()
            val v = contentResolver.openInputStream(u)?.use { Vault.open(it, pw, key) }
                ?: throw IllegalStateException("Cannot open the file")
            v
        }) { r ->
            busy(false)
            r.onSuccess { v ->
                password.setText("")
                Session.open(v, u, dbName.text.toString())
                openBrowser()
            }.onFailure { e ->
                status.text = when (e) {
                    is WrongCredentialsException -> "Wrong master password or key file."
                    is NotADatabaseException -> "Not a KeePass database: ${e.message}"
                    is SecurityException -> "Access to the file was lost. Please open it again."
                    is OutOfMemoryError -> "Not enough memory to derive the key (KDF memory setting too high)."
                    else -> "Could not open: ${e.message ?: e.javaClass.simpleName}"
                }
                password.selectAll()
            }
        }
    }

    private fun showCreateDialog(u: Uri) {
        val box = vertical(20)
        val name = box.edit("Database name", nameOf(u).removeSuffix(".kdbx"))
        box.label("MASTER PASSWORD")
        val pw1 = box.edit("Password", password = true)
        val pw2 = box.edit("Repeat password", password = true)
        box.check("Show password", false) {
            pw1.setPasswordVisible(it); pw2.setPasswordVisible(it)
            pw2.visibility = if (it) View.GONE else View.VISIBLE
        }
        box.text(
            "Key file: " + (keyUri?.let { nameOf(it) } ?: "none") +
                "\n(To use a key file, choose it on the main screen first.)", 13f, secondary = true
        )
        box.text(
            "Format: KDBX 4 · AES-256 · Argon2d. Opens in KeePassXC, KeePass 2 and KeePassDX.",
            13f, secondary = true
        )

        val dlg = AlertDialog.Builder(this)
            .setTitle("New database")
            .setView(scroll(box))
            .setPositiveButton("Create", null)
            .setNegativeButton("Cancel", null)
            .show()
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val p = pw1.text.toString()
            when {
                pw2.visibility == View.VISIBLE && p != pw2.text.toString() ->
                    toast("Passwords don't match")
                p.isEmpty() && keyUri == null ->
                    toast("Set a password and/or a key file")
                else -> {
                    dlg.dismiss()
                    create(u, name.text.toString().ifBlank { "Passwords" }, p)
                }
            }
        }
    }

    private fun create(u: Uri, name: String, pw: String) {
        busy(true, "Creating database…")
        async({
            val v = Vault.create(name, pw, readKeyFile())
            val bytes = v.encodeToBytes()
            contentResolver.openOutputStream(u, "wt")?.use { it.write(bytes) }
                ?: throw IllegalStateException("Cannot write the file")
            v.markSaved()
            v
        }) { r ->
            busy(false)
            r.onSuccess { v ->
                val fileName = nameOf(u)
                Prefs.recentUri = u.toString()
                Prefs.recentName = fileName
                setDatabase(u, fileName)
                Session.open(v, u, fileName)
                openBrowser()
            }.onFailure { e -> status.text = "Could not create: ${e.message}" }
        }
    }

    private fun openBrowser() {
        startActivity(Intent(this, GroupActivity::class.java))
        finish()
    }

    companion object {
        private const val REQ_OPEN = 1
        private const val REQ_KEY = 2
        private const val REQ_CREATE = 3
    }
}
