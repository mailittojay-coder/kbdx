package com.kdbxvault.ui

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.util.Linkify
import android.view.Menu
import android.view.MenuItem
import android.widget.LinearLayout
import app.keemobile.kotpass.models.Entry
import com.kdbxvault.Prefs
import com.kdbxvault.core.PasswordGenerator
import com.kdbxvault.core.customFields
import com.kdbxvault.core.isExpired
import com.kdbxvault.core.notes
import com.kdbxvault.core.password
import com.kdbxvault.core.title
import com.kdbxvault.core.url
import com.kdbxvault.core.userName
import java.util.UUID

/** Read-only entry view with copy buttons (KeePassX's entry preview panel). */
class EntryActivity : BaseActivity() {

    private lateinit var uuid: UUID
    private lateinit var content: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (isFinishing) return
        uuid = UUID.fromString(intent.getStringExtra(EXTRA_ENTRY))
        content = vertical(16)
        setContentView(scroll(content))
    }

    override fun onResume() {
        super.onResume()
        if (isFinishing) return
        val e = vault.entry(uuid) ?: run { finish(); return }
        render(e)
    }

    private fun render(e: Entry, historic: Boolean = false) {
        content.removeAllViews()
        title = e.title.ifBlank { "(untitled)" }
        actionBar?.subtitle = vault.parentOfEntry(uuid)?.let { p -> vault.pathOf(p.uuid).joinToString(" › ") { it.name } }

        content.addView(content.context.horizontal {
            text(e.icon.emoji(), 36f, params = wrapWrap().apply { marginEnd = dp(12) })
            text(e.title.ifBlank { "(untitled)" }, 22f, bold = true, params = weight1())
        }, matchWrap())
        if (e.isExpired) content.text("⌛ This entry has expired", 14f, bold = true)

        field("User name", e.userName, secret = false)
        field("Password", e.password, secret = true)
        if (e.password.isNotEmpty()) {
            val bits = PasswordGenerator.estimateBits(e.password)
            content.text("Strength: ${PasswordGenerator.strengthLabel(bits)} (~$bits bits)", 12f, secondary = true)
        }
        field("URL", e.url, secret = false, isUrl = true)
        if (e.notes.isNotEmpty()) {
            content.label("NOTES")
            content.text(e.notes, 16f).apply { setTextIsSelectable(true); autoLinkMask = Linkify.WEB_URLS }
        }
        val custom = e.customFields()
        if (custom.isNotEmpty()) {
            content.divider()
            content.label("ADDITIONAL ATTRIBUTES")
            custom.forEach { field(it.key, it.value, secret = it.protected) }
        }
        if (e.tags.isNotEmpty()) {
            content.label("TAGS")
            content.text(e.tags.joinToString(", "), 15f)
        }
        if (e.binaries.isNotEmpty()) {
            content.label("ATTACHMENTS")
            content.text("${e.binaries.size} attachment(s) — kept intact when saving.", 14f, secondary = true)
        }

        content.divider()
        val t = e.times
        content.text(
            "Created: ${t?.creationTime.pretty()}\n" +
                "Modified: ${t?.lastModificationTime.pretty()}\n" +
                "Expires: " + (if (t?.expires == true) t.expiryTime.pretty() else "Never"),
            13f, secondary = true
        )

        if (!historic && e.history.isNotEmpty()) {
            content.button("History (${e.history.size} versions)") { showHistory(e) }
        }
        if (historic) {
            content.text("You are viewing an old version.", 14f, bold = true)
            content.button("Back to current version") { vault.entry(uuid)?.let { render(it) } }
        }
    }

    private fun field(label: String, value: String, secret: Boolean, isUrl: Boolean = false) {
        if (value.isEmpty()) return
        content.label(label.uppercase())
        var shown = !secret || Prefs.showPasswords
        content.addView(content.context.horizontal {
            val tv = text("", 17f, params = weight1()).apply {
                if (secret) typeface = Typeface.MONOSPACE
                if (isUrl) {
                    setTextColor(themeColor(android.R.attr.colorAccent))
                    setOnClickListener { openUrl(value) }
                }
            }
            fun update() { tv.text = if (shown) value else "•".repeat(value.length.coerceIn(8, 16)) }
            update()
            if (secret) {
                iconButton(android.R.drawable.ic_menu_view, "Show / hide") { shown = !shown; update() }
            }
            iconButton(android.R.drawable.ic_menu_agenda, "Copy $label") { copy(label, value, secret) }
        }, matchWrap())
    }

    private fun openUrl(url: String) {
        val fixed = if (url.contains("://")) url else "https://$url"
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(fixed))) }
            .onFailure { toast("No app can open this URL") }
    }

    private fun showHistory(e: Entry) {
        val items = e.history.indices.reversed().toList()
        val labels = items.map { i ->
            val h = e.history[i]
            "${h.times?.lastModificationTime.pretty()} — ${h.title}"
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Entry history")
            .setItems(labels) { _, which ->
                val idx = items[which]
                AlertDialog.Builder(this)
                    .setTitle(labels[which])
                    .setItems(arrayOf("View this version", "Restore this version")) { _, a ->
                        if (a == 0) render(e.history[idx], historic = true)
                        else confirm("Restore version?", "The current version will be kept in the history.", "Restore") {
                            vault.restoreHistory(uuid, idx); changed()
                            vault.entry(uuid)?.let { render(it) }
                        }
                    }
                    .show()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        addMenu(menu, M_EDIT, "Edit", android.R.drawable.ic_menu_edit, always = true)
        addMenu(menu, M_CLONE, "Clone")
        addMenu(menu, M_MOVE, "Move to group…")
        addMenu(menu, M_DELETE, "Delete")
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        val e = vault.entry(uuid) ?: return true
        when (item.itemId) {
            M_EDIT -> startActivity(Intent(this, EditEntryActivity::class.java)
                .putExtra(EditEntryActivity.EXTRA_ENTRY, uuid.toString()))
            M_CLONE -> {
                vault.duplicateEntry(uuid)?.let { newId ->
                    changed()
                    startActivity(Intent(this, EntryActivity::class.java).putExtra(EXTRA_ENTRY, newId.toString()))
                    finish()
                }
            }
            M_MOVE -> pickGroup("Move “${e.title}” to") { g -> vault.moveEntryTo(uuid, g); changed(); render(vault.entry(uuid)!!) }
            M_DELETE -> {
                val permanent = !vault.meta.recycleBinEnabled ||
                    vault.parentOfEntry(uuid)?.let { vault.isInRecycleBin(it.uuid) } == true
                confirm(
                    "Delete entry?",
                    if (permanent) "“${e.title}” will be deleted permanently." else "“${e.title}” will be moved to the recycle bin.",
                    "Delete"
                ) { vault.deleteEntry(uuid); changed(); finish() }
            }
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }

    companion object {
        const val EXTRA_ENTRY = "entry"
        private const val M_EDIT = 1
        private const val M_CLONE = 2
        private const val M_MOVE = 3
        private const val M_DELETE = 4
    }
}
