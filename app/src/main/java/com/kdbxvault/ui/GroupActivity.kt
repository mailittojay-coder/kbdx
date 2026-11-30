package com.kdbxvault.ui

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Paint
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import app.keemobile.kotpass.models.Entry
import app.keemobile.kotpass.models.Group
import com.kdbxvault.Prefs
import com.kdbxvault.Session
import com.kdbxvault.core.isExpired
import com.kdbxvault.core.title
import com.kdbxvault.core.url
import com.kdbxvault.core.userName
import com.kdbxvault.core.password
import java.util.UUID

/**
 * KeePassX's group tree + entry list, adapted to a phone: one group per screen,
 * sub-groups listed above entries, tap to drill down, back to go up.
 */
class GroupActivity : BaseActivity() {

    private sealed class Row {
        data class G(val group: Group) : Row()
        data class E(val entry: Entry, val path: String?) : Row()
    }

    private var groupUuid: UUID? = null
    private var rows: List<Row> = emptyList()
    private lateinit var search: EditText
    private lateinit var empty: TextView
    private lateinit var adapter: RowAdapter

    private val group: Group? get() = groupUuid?.let { Session.vault?.group(it) }

    override fun showUp() = intent.getStringExtra(EXTRA_GROUP) != null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!Session.isOpen) return
        groupUuid = intent.getStringExtra(EXTRA_GROUP)?.let(UUID::fromString) ?: vault.root.uuid

        val root = vertical(0)
        search = root.edit("🔍  Search all entries").apply {
            val p = dp(12)
            setPadding(p * 4 / 3, p, p, p)
        }
        (search.layoutParams as LinearLayout.LayoutParams).setMargins(dp(8), dp(8), dp(8), 0)
        search.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) = reload()
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })

        empty = root.text("", 15f, secondary = true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(48), dp(24), dp(24))
        }

        adapter = RowAdapter()
        val list = ListView(this).apply {
            adapter = this@GroupActivity.adapter
            onItemClickListener = AdapterView.OnItemClickListener { _, _, pos, _ -> open(rows[pos]) }
            onItemLongClickListener = AdapterView.OnItemLongClickListener { _, _, pos, _ ->
                longPress(rows[pos]); true
            }
        }
        root.addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        if (!Session.isOpen) return
        if (group == null) { finish(); return } // group was deleted elsewhere
        reload()
    }

    private fun reload() {
        val v = Session.vault ?: return
        val g = group ?: return
        val path = v.pathOf(g.uuid)
        title = g.name.ifBlank { "(untitled)" }
        actionBar?.subtitle = if (path.size > 1) path.dropLast(1).joinToString(" › ") { it.name }
        else Session.fileName + if (v.dirty) " •" else ""

        val q = search.text.toString()
        rows = if (q.isNotBlank()) {
            v.search(q).map { e ->
                Row.E(e, v.parentOfEntry(e.uuid)?.let { p -> v.pathOf(p.uuid).joinToString(" › ") { it.name } })
            }
        } else {
            val alpha = Prefs.sortAlphabetically
            val groups = g.groups.let { if (alpha) it.sortedBy { x -> x.name.lowercase() } else it }
                .sortedBy { it.uuid == v.recycleBinUuid } // recycle bin last
            val entries = g.entries.let { if (alpha) it.sortedBy { x -> x.title.lowercase() } else it }
            groups.map { Row.G(it) } + entries.map { Row.E(it, null) }
        }
        empty.text = when {
            q.isNotBlank() -> "No entries match “$q”."
            rows.isEmpty() -> "This group is empty.\nUse + to add an entry."
            else -> ""
        }
        empty.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
        adapter.notifyDataSetChanged()
        invalidateOptionsMenu()
    }

    private fun open(row: Row) = when (row) {
        is Row.G -> startActivity(Intent(this, GroupActivity::class.java)
            .putExtra(EXTRA_GROUP, row.group.uuid.toString()))
        is Row.E -> startActivity(Intent(this, EntryActivity::class.java)
            .putExtra(EntryActivity.EXTRA_ENTRY, row.entry.uuid.toString()))
    }

    // --------------------------------------------------------- context menus

    private fun longPress(row: Row) {
        when (row) {
            is Row.E -> entryActions(row.entry)
            is Row.G -> groupActions(row.group)
        }
    }

    private fun entryActions(e: Entry) {
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        if (e.userName.isNotEmpty()) actions += "Copy user name" to { copy("User name", e.userName, false) }
        if (e.password.isNotEmpty()) actions += "Copy password" to { copy("Password", e.password, true) }
        if (e.url.isNotEmpty()) {
            actions += "Copy URL" to { copy("URL", e.url, false) }
            actions += "Open URL" to { openUrl(e.url) }
        }
        actions += "Edit entry" to {
            startActivity(Intent(this, EditEntryActivity::class.java)
                .putExtra(EditEntryActivity.EXTRA_ENTRY, e.uuid.toString()))
        }
        actions += "Clone entry" to { vault.duplicateEntry(e.uuid); changed(); reload() }
        actions += "Move to group…" to {
            pickGroup("Move “${e.title}” to") { target -> vault.moveEntryTo(e.uuid, target); changed(); reload() }
        }
        actions += "Delete entry" to { deleteEntry(e) }
        AlertDialog.Builder(this)
            .setTitle(e.title.ifBlank { "(untitled)" })
            .setItems(actions.map { it.first }.toTypedArray()) { _, i -> actions[i].second() }
            .show()
    }

    private fun deleteEntry(e: Entry) {
        val permanent = !vault.meta.recycleBinEnabled ||
            vault.parentOfEntry(e.uuid)?.let { vault.isInRecycleBin(it.uuid) } == true
        confirm(
            "Delete entry?",
            if (permanent) "“${e.title}” will be deleted permanently." else "“${e.title}” will be moved to the recycle bin.",
            "Delete"
        ) { vault.deleteEntry(e.uuid); changed(); reload() }
    }

    private fun groupActions(g: Group) {
        val isBin = g.uuid == vault.recycleBinUuid
        val actions = mutableListOf<Pair<String, () -> Unit>>()
        if (isBin) {
            actions += "Empty recycle bin" to {
                confirm("Empty recycle bin?", "Everything in the recycle bin will be deleted permanently.", "Empty") {
                    vault.emptyRecycleBin(); changed(); reload()
                }
            }
        } else {
            actions += "Edit group" to { editGroup(g) }
            actions += "Add sub-group" to { addGroup(g.uuid) }
            actions += "Move to group…" to {
                pickGroup("Move “${g.name}” to", exclude = g.uuid) { target ->
                    vault.moveGroupTo(g.uuid, target); changed(); reload()
                }
            }
        }
        actions += "Delete group" to { deleteGroup(g) }
        AlertDialog.Builder(this)
            .setTitle(g.name)
            .setItems(actions.map { it.first }.toTypedArray()) { _, i -> actions[i].second() }
            .show()
    }

    private fun deleteGroup(g: Group) {
        val permanent = g.uuid == vault.recycleBinUuid || !vault.meta.recycleBinEnabled || vault.isInRecycleBin(g.uuid)
        confirm(
            "Delete group?",
            "“${g.name}” and everything in it will be " +
                (if (permanent) "deleted permanently." else "moved to the recycle bin."),
            "Delete"
        ) { vault.deleteGroup(g.uuid); changed(); reload() }
    }

    private fun addGroup(parent: UUID) {
        prompt("New group", "Group name") { name ->
            if (name.isNotBlank()) { vault.addGroup(parent, name.trim()); changed(); reload() }
        }
    }

    private fun editGroup(g: Group) {
        val box = vertical(20)
        val name = box.edit("Name", g.name)
        val notes = box.edit("Notes", g.notes, multiLine = true)
        AlertDialog.Builder(this)
            .setTitle("Edit group")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                if (name.text.isNotBlank()) {
                    vault.editGroup(g.uuid, name.text.toString().trim(), notes.text.toString())
                    changed(); reload()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openUrl(url: String) {
        val fixed = if (url.contains("://")) url else "https://$url"
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(fixed))) }
            .onFailure { toast("No app can open this URL") }
    }

    // ---------------------------------------------------------------- menu

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        val inBin = Session.vault?.let { v -> groupUuid?.let { v.isInRecycleBin(it) } } == true
        if (!inBin) {
            addMenu(menu, M_ADD_ENTRY, "Add entry", android.R.drawable.ic_menu_add, always = true)
            addMenu(menu, M_ADD_GROUP, "Add group")
        }
        addMenu(menu, M_LOCK, "Lock database", android.R.drawable.ic_lock_lock, always = true)
        addMenu(menu, M_GENERATOR, "Password generator")
        addMenu(menu, M_SORT, if (Prefs.sortAlphabetically) "Sort: database order" else "Sort: A–Z")
        addMenu(menu, M_SAVE, "Save now")
        addMenu(menu, M_DB_SETTINGS, "Database settings")
        addMenu(menu, M_SETTINGS, "App settings")
        addMenu(menu, M_ABOUT, "About")
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            M_ADD_ENTRY -> startActivity(Intent(this, EditEntryActivity::class.java)
                .putExtra(EditEntryActivity.EXTRA_GROUP, groupUuid.toString()))
            M_ADD_GROUP -> groupUuid?.let { addGroup(it) }
            M_LOCK -> lockNow()
            M_GENERATOR -> GeneratorDialog.show(this, useLabel = "Copy") { copy("Password", it, true) }
            M_SORT -> { Prefs.sortAlphabetically = !Prefs.sortAlphabetically; reload() }
            M_SAVE -> Session.save(this) { err ->
                toast(if (err == null) "Saved" else "Save failed: ${err.message}")
                reload()
            }
            M_DB_SETTINGS -> startActivity(Intent(this, SettingsActivity::class.java)
                .putExtra(SettingsActivity.EXTRA_DATABASE, true))
            M_SETTINGS -> startActivity(Intent(this, SettingsActivity::class.java))
            M_ABOUT -> alert(
                "KdbxVault",
                "A KeePassX-style password manager for Android.\n\n" +
                    "Reads and writes KeePass KDBX 3.1 and 4 files (AES, ChaCha20, Twofish; " +
                    "AES-KDF and Argon2), so the same database works in KeePassXC, KeePass 2 and KeePassDX.\n\n" +
                    "Database: ${Session.fileName}\nFormat: ${vault.formatDescription}\n\n" +
                    "KDBX library: kotpass (MIT)."
            )
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }

    @Deprecated("Framework API")
    override fun onBackPressed() {
        when {
            search.text.isNotEmpty() -> search.setText("")
            isTaskRoot -> moveTaskToBack(true) // keep unlocked until auto-lock, like minimising KeePassX
            else -> super.onBackPressed()
        }
    }

    // ------------------------------------------------------------- adapter

    private inner class RowAdapter : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val ctx = parent.context
            val holder = (convertView?.tag as? Holder) ?: Holder(ctx.horizontal {
                setPadding(dp(16), dp(12), dp(16), dp(12))
            })
            val row = rows[position]
            when (row) {
                is Row.G -> {
                    holder.icon.text = if (row.group.uuid == Session.vault?.recycleBinUuid) "🗑️" else row.group.icon.emoji()
                    holder.title.text = row.group.name
                    holder.title.paintFlags = holder.title.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
                    val n = row.group.entries.size
                    val s = row.group.groups.size
                    holder.sub.text = listOfNotNull(
                        if (s > 0) "$s group${if (s == 1) "" else "s"}" else null,
                        "$n entr${if (n == 1) "y" else "ies"}"
                    ).joinToString(" · ")
                    holder.chevron.visibility = View.VISIBLE
                }
                is Row.E -> {
                    val e = row.entry
                    holder.icon.text = if (e.isExpired) "⌛" else e.icon.emoji()
                    holder.title.text = e.title.ifBlank { "(untitled)" }
                    holder.title.paintFlags = if (e.isExpired) holder.title.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                    else holder.title.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
                    holder.sub.text = listOfNotNull(e.userName.ifBlank { null }, row.path).joinToString("  ·  ")
                    holder.chevron.visibility = View.GONE
                }
            }
            holder.sub.visibility = if (holder.sub.text.isEmpty()) View.GONE else View.VISIBLE
            return holder.root
        }
    }

    private class Holder(val root: LinearLayout) {
        val icon: TextView
        val title: TextView
        val sub: TextView
        val chevron: TextView

        init {
            val c = root.context
            icon = root.text("", 24f, params = wrapWrap().apply { marginEnd = c.dp(16) })
            val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
            root.addView(col, weight1())
            title = col.text("", 17f)
            title.isSingleLine = true
            sub = col.text("", 13f, secondary = true)
            sub.isSingleLine = true
            chevron = root.text("›", 22f, secondary = true, params = wrapWrap())
            root.tag = this
        }
    }

    companion object {
        const val EXTRA_GROUP = "group"
        private const val M_ADD_ENTRY = 1
        private const val M_ADD_GROUP = 2
        private const val M_LOCK = 3
        private const val M_GENERATOR = 4
        private const val M_SORT = 5
        private const val M_SAVE = 6
        private const val M_DB_SETTINGS = 7
        private const val M_SETTINGS = 8
        private const val M_ABOUT = 9
    }
}
