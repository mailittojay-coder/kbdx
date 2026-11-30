package com.kdbxvault.ui

import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import app.keemobile.kotpass.constants.BasicField
import app.keemobile.kotpass.constants.PredefinedIcon
import com.kdbxvault.Prefs
import com.kdbxvault.core.CustomField
import com.kdbxvault.core.EntryDraft
import com.kdbxvault.core.PasswordGenerator
import com.kdbxvault.core.Vault
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID

/** Add / edit entry (KeePassX "Edit entry" dialog: Entry, Advanced, Icon). */
class EditEntryActivity : BaseActivity() {

    private var entryUuid: UUID? = null
    private var groupUuid: UUID? = null
    private lateinit var original: EntryDraft

    private lateinit var titleEt: EditText
    private lateinit var userEt: EditText
    private lateinit var passEt: EditText
    private lateinit var repeatEt: EditText
    private lateinit var strength: TextView
    private lateinit var urlEt: EditText
    private lateinit var notesEt: EditText
    private lateinit var tagsEt: EditText
    private lateinit var expiresCb: CheckBox
    private lateinit var expiryBtn: Button
    private lateinit var iconBtn: Button
    private lateinit var customBox: LinearLayout

    private var icon: PredefinedIcon = PredefinedIcon.Key
    private var expiry: Instant? = null
    private var passwordVisible = false

    private class CustomRow(val view: View, val key: EditText, val value: EditText, val protect: CheckBox)
    private val customRows = mutableListOf<CustomRow>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (isFinishing) return
        entryUuid = intent.getStringExtra(EXTRA_ENTRY)?.let(UUID::fromString)
        groupUuid = intent.getStringExtra(EXTRA_GROUP)?.let(UUID::fromString)

        original = entryUuid?.let { id -> vault.entry(id)?.let { Vault.draftOf(it) } }
            ?: EntryDraft(userName = vault.meta.defaultUser)
        if (entryUuid != null && vault.entry(entryUuid!!) == null) { finish(); return }
        title = if (entryUuid == null) "Add entry" else "Edit entry"
        icon = original.icon
        expiry = original.expiryTime
        passwordVisible = Prefs.showPasswords

        val f = vertical(16)
        f.addView(f.context.horizontal {
            iconBtn = button(icon.emoji(), wrapWrap()) { pickIcon() }
            titleEt = edit("Title", original.title, params = weight1())
        }, matchWrap())

        f.label("USER NAME")
        userEt = f.edit("User name", original.userName)

        f.label("PASSWORD")
        f.addView(f.context.horizontal {
            passEt = edit("Password", original.password, password = true, params = weight1())
            iconButton(android.R.drawable.ic_menu_view, "Show / hide password") {
                passwordVisible = !passwordVisible; applyPasswordVisibility()
            }
            iconButton(android.R.drawable.ic_menu_rotate, "Generate password") {
                GeneratorDialog.show(this@EditEntryActivity) { pw ->
                    passEt.setText(pw); repeatEt.setText(pw)
                }
            }
        }, matchWrap())
        repeatEt = f.edit("Repeat password", original.password, password = true)
        strength = f.text("", 12f, secondary = true)
        passEt.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) = updateStrength()
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        applyPasswordVisibility()
        updateStrength()

        f.label("URL")
        urlEt = f.edit("https://example.com", original.url)
        urlEt.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI

        f.label("NOTES")
        notesEt = f.edit("Notes", original.notes, multiLine = true)

        f.label("EXPIRES")
        f.addView(f.context.horizontal {
            expiresCb = CheckBox(context).apply {
                text = "Expires"
                isChecked = original.expires
                setOnCheckedChangeListener { _, c ->
                    expiryBtn.isEnabled = c
                    if (c && expiry == null) expiry = Instant.now().plusSeconds(90L * 24 * 3600)
                    updateExpiry()
                }
            }
            addView(expiresCb, wrapWrap())
            expiryBtn = button("", weight1()) { pickExpiry() }
            expiryBtn.isEnabled = original.expires
        }, matchWrap())
        f.addView(f.context.horizontal {
            listOf("1 week" to 7L, "1 month" to 30L, "3 months" to 90L, "1 year" to 365L).forEach { (l, d) ->
                button(l, weight1()) {
                    expiresCb.isChecked = true
                    expiry = Instant.now().plusSeconds(d * 24 * 3600); updateExpiry()
                }.apply { textSize = 11f }
            }
        }, matchWrap())
        updateExpiry()

        f.divider()
        f.label("ADDITIONAL ATTRIBUTES")
        customBox = f.context.vertical(0)
        f.addView(customBox, matchWrap())
        original.customFields.forEach { addCustomRow(it) }
        f.button("+ Add attribute") { addCustomRow(CustomField("", "", false)).key.requestFocus() }

        f.label("TAGS (comma separated)")
        tagsEt = f.edit("e.g. work, email", original.tags.joinToString(", "))

        f.button("Save") { save() }.apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(16)
        }
        setContentView(scroll(f))
        if (entryUuid == null) titleEt.requestFocus()
    }

    private fun applyPasswordVisibility() {
        passEt.setPasswordVisible(passwordVisible)
        repeatEt.setPasswordVisible(passwordVisible)
        // Like KeePassX: the repeat field is only needed while the password is hidden.
        repeatEt.visibility = if (passwordVisible) View.GONE else View.VISIBLE
    }

    private fun updateStrength() {
        val pw = passEt.text.toString()
        val bits = PasswordGenerator.estimateBits(pw)
        strength.text = if (pw.isEmpty()) "" else "Strength: ${PasswordGenerator.strengthLabel(bits)} (~$bits bits)"
    }

    private fun updateExpiry() {
        expiryBtn.text = if (expiresCb.isChecked) expiry.pretty() else "Never"
    }

    private fun pickExpiry() {
        val start = LocalDateTime.ofInstant(expiry ?: Instant.now(), ZoneId.systemDefault())
        DatePickerDialog(this, { _, y, m, d ->
            TimePickerDialog(this, { _, h, min ->
                expiry = LocalDateTime.of(y, m + 1, d, h, min).atZone(ZoneId.systemDefault()).toInstant()
                updateExpiry()
            }, start.hour, start.minute, true).show()
        }, start.year, start.monthValue - 1, start.dayOfMonth).show()
    }

    private fun pickIcon() {
        val labels = PICKABLE_ICONS.map { "${it.emoji()}  ${it.name}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Icon")
            .setItems(labels) { _, i -> icon = PICKABLE_ICONS[i]; iconBtn.text = icon.emoji() }
            .show()
    }

    private fun addCustomRow(field: CustomField): CustomRow {
        lateinit var row: CustomRow
        val v = customBox.context.vertical(0) {
            setPadding(0, 0, 0, dp(8))
            val k = edit("Name", field.key)
            val value = edit("Value", field.value, password = field.protected && !Prefs.showPasswords)
            val bottom = context.horizontal {}
            val protect = CheckBox(context).apply {
                text = "Protect (hide & encrypt in memory)"
                isChecked = field.protected
                setOnCheckedChangeListener { _, c -> value.setPasswordVisible(!c) }
            }
            bottom.addView(protect, weight1())
            bottom.button("Remove", wrapWrap()) {
                customBox.removeView(row.view)
                customRows.remove(row)
            }
            addView(bottom, matchWrap())
            row = CustomRow(this, k, value, protect)
        }
        customBox.addView(v, matchWrap())
        customRows.add(row)
        return row
    }

    private fun currentDraft(): EntryDraft = EntryDraft(
        title = titleEt.text.toString(),
        userName = userEt.text.toString(),
        password = passEt.text.toString(),
        url = urlEt.text.toString().trim(),
        notes = notesEt.text.toString(),
        expires = expiresCb.isChecked,
        expiryTime = if (expiresCb.isChecked) expiry else original.expiryTime,
        customFields = customRows.map {
            CustomField(it.key.text.toString().trim(), it.value.text.toString(), it.protect.isChecked)
        },
        tags = tagsEt.text.toString().split(',', ';').map { it.trim() }.filter { it.isNotEmpty() },
        icon = icon,
    )

    private fun save() {
        if (!passwordVisible && passEt.text.toString() != repeatEt.text.toString()) {
            repeatEt.error = "Passwords don't match"
            repeatEt.requestFocus()
            return
        }
        val d = currentDraft()
        val keys = d.customFields.map { it.key }
        when {
            keys.any { it.isEmpty() } -> { toast("Every attribute needs a name"); return }
            keys.size != keys.toSet().size -> { toast("Attribute names must be unique"); return }
            keys.any { it in BasicField.keys } -> { toast("Attribute names can't be Title, UserName, Password, URL or Notes"); return }
        }
        val id = entryUuid
        if (id == null) {
            val g = groupUuid ?: vault.root.uuid
            vault.addEntry(g, d)
        } else if (d != original) {
            vault.updateEntry(id, d)
        }
        changed()
        finish()
    }

    private fun hasChanges(): Boolean = currentDraft().copy(expiryTime = null) != original.copy(expiryTime = null) ||
        (expiresCb.isChecked && expiry != original.expiryTime)

    @Deprecated("Framework API")
    override fun onBackPressed() {
        if (hasChanges()) {
            AlertDialog.Builder(this)
                .setTitle("Discard changes?")
                .setMessage("You have unsaved changes to this entry.")
                .setPositiveButton("Save") { _, _ -> save() }
                .setNegativeButton("Discard") { _, _ -> finish() }
                .setNeutralButton("Keep editing", null)
                .show()
        } else {
            super.onBackPressed()
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        addMenu(menu, M_SAVE, "Save", android.R.drawable.ic_menu_save, always = true)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == M_SAVE) { save(); return true }
        return super.onOptionsItemSelected(item)
    }

    companion object {
        const val EXTRA_ENTRY = "entry"
        const val EXTRA_GROUP = "group"
        private const val M_SAVE = 1
    }
}
