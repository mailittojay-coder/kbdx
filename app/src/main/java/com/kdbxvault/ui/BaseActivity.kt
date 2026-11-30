package com.kdbxvault.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.WindowManager
import com.kdbxvault.Clipboard
import com.kdbxvault.Prefs
import com.kdbxvault.Session
import com.kdbxvault.core.Vault
import java.util.UUID

/**
 * Base for every screen: blocks screenshots / recents thumbnails, and for screens
 * that need an open database, bounces back to the unlock screen once it's locked.
 */
abstract class BaseActivity : Activity() {

    /** Screens showing database content set this to true. */
    protected open val requiresVault = true

    private val lockListener: () -> Unit = { if (requiresVault) goToUnlock() }

    protected val vault: Vault get() = Session.vault ?: throw IllegalStateException("locked")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        if (requiresVault && !Session.isOpen) {
            goToUnlock()
            return
        }
        Session.addListener(lockListener)
        actionBar?.setDisplayHomeAsUpEnabled(showUp())
    }

    protected open fun showUp() = requiresVault

    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        com.kdbxvault.App.instance.pickingFile = true
        super.startActivityForResult(intent, requestCode, options)
    }

    override fun onResume() {
        super.onResume()
        com.kdbxvault.App.instance.pickingFile = false
        if (requiresVault && !Session.isOpen) goToUnlock()
    }

    override fun onDestroy() {
        Session.removeListener(lockListener)
        super.onDestroy()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            onBackPressed()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    protected fun goToUnlock() {
        if (isFinishing) return
        startActivity(Intent(this, UnlockActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        ))
        finish()
    }

    protected fun lockNow() = Session.lock(this)

    /** Call after every change: autosaves, and tells the user if saving failed. */
    protected fun changed() {
        Session.save(this) { err ->
            if (err != null && (isFinishing || isDestroyed)) {
                // The screen that made the edit is gone (e.g. editor closed): still tell the user.
                android.widget.Toast.makeText(
                    com.kdbxvault.App.instance,
                    "Could not save the database: ${err.message}. Use 'Save now' from the menu.",
                    android.widget.Toast.LENGTH_LONG
                ).show()
            } else if (err != null) {
                AlertDialog.Builder(this)
                    .setTitle("Could not save")
                    .setMessage(
                        "The database could not be written:\n\n${err.message ?: err}\n\n" +
                            "Your changes are kept in memory. Check the file is still available and " +
                            "use 'Save' from the menu to retry."
                    )
                    .setPositiveButton("Retry") { _, _ -> changed() }
                    .setNegativeButton("Later", null)
                    .show()
            }
        }
    }

    protected fun copy(label: String, text: String, sensitive: Boolean) {
        if (text.isEmpty()) return
        Clipboard.copy(this, label, text, sensitive)
        val secs = Prefs.clipboardClearSeconds
        toast(if (secs > 0) "$label copied (clears in ${secs}s)" else "$label copied")
    }

    /** KeePassX-like "move to group" chooser. */
    protected fun pickGroup(title: String, exclude: UUID? = null, onPick: (UUID) -> Unit) {
        val groups = vault.allGroups().filter { (g, _) ->
            exclude == null || vault.pathOf(g.uuid).none { it.uuid == exclude }
        }
        val labels = groups.map { (g, depth) -> "    ".repeat(depth) + "📁 " + g.name }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(labels) { _, i -> onPick(groups[i].first.uuid) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    protected fun addMenu(menu: Menu, id: Int, title: String, icon: Int = 0, always: Boolean = false): MenuItem {
        val item = menu.add(Menu.NONE, id, Menu.NONE, title)
        if (icon != 0) item.setIcon(icon)
        item.setShowAsAction(if (always) MenuItem.SHOW_AS_ACTION_IF_ROOM else MenuItem.SHOW_AS_ACTION_NEVER)
        return item
    }
}
