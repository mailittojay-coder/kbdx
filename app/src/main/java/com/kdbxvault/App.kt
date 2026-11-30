package com.kdbxvault

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.os.SystemClock
import app.keemobile.kotpass.database.KeePassDatabase
import app.keemobile.kotpass.database.encode
import com.kdbxvault.core.Vault
import com.kdbxvault.ui.cancelPosted
import com.kdbxvault.ui.postDelayed
import com.kdbxvault.ui.runOnMain
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

class App : Application() {

    private var startedActivities = 0
    private var backgroundedAt = 0L
    private val lockRunnable = Runnable { Session.lock(this) }

    override fun onCreate() {
        super.onCreate()
        instance = this
        Prefs.init(this)

        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: Activity) {
                if (startedActivities++ == 0) onForeground()
            }
            override fun onActivityStopped(a: Activity) {
                if (--startedActivities == 0 && !a.isChangingConfigurations) onBackground()
            }
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })

        registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (Prefs.lockOnScreenOff) Session.lock(this@App)
            }
        }, IntentFilter(Intent.ACTION_SCREEN_OFF))
    }

    /** Set while our own file picker is open, so picking a key file doesn't trigger the auto-lock. */
    var pickingFile = false

    private fun onBackground() {
        if (pickingFile) return
        backgroundedAt = SystemClock.elapsedRealtime()
        val timeout = Prefs.lockTimeoutSeconds
        if (timeout >= 0 && Session.isOpen) postDelayed(timeout * 1000L, lockRunnable)
    }

    private fun onForeground() {
        cancelPosted(lockRunnable)
        val timeout = Prefs.lockTimeoutSeconds
        // The delayed lock may not have run if the process was frozen; check elapsed time too.
        if (timeout >= 0 && backgroundedAt > 0 &&
            SystemClock.elapsedRealtime() - backgroundedAt >= timeout * 1000L
        ) {
            Session.lock(this)
        }
        backgroundedAt = 0
    }

    companion object {
        lateinit var instance: App
            private set
    }
}

/** The currently unlocked database (only ever one at a time, like a KeePassX window). */
object Session {
    @Volatile var vault: Vault? = null
        private set
    var uri: Uri? = null
        private set
    var fileName: String = ""
        private set

    /** Last save error, shown by the UI; null when the last save worked. */
    @Volatile var saveError: String? = null

    val isOpen get() = vault != null

    private val saver = Executors.newSingleThreadExecutor()
    private val listeners = mutableSetOf<() -> Unit>()

    fun open(v: Vault, uri: Uri, name: String) {
        vault = v
        this.uri = uri
        fileName = name
        saveError = null
    }

    fun lock(context: Context) {
        if (vault == null) return
        vault = null
        uri = null
        Clipboard.clearNow(context)
        notifyListeners()
    }

    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }
    private fun notifyListeners() = runOnMain { listeners.toList().forEach { it() } }

    /**
     * Encrypts and writes the database in the background. Saves are serialized so the
     * file always ends up holding the newest version. Every edit triggers one, so
     * nothing is lost when the app auto-locks.
     */
    fun save(context: Context, onDone: ((Throwable?) -> Unit)? = null) {
        val v = vault ?: return
        val target = uri ?: return
        val snapshot: KeePassDatabase = v.db
        val resolver = context.applicationContext.contentResolver
        saver.execute {
            val error = runCatching {
                val bytes = ByteArrayOutputStream().also { snapshot.encode(it, cipherProviders = Vault.CIPHERS) }.toByteArray()
                // Encrypt fully in memory first so a failure never leaves a half-written file.
                val out = runCatching { resolver.openOutputStream(target, "wt") }.getOrNull()
                    ?: resolver.openOutputStream(target, "w")
                    ?: error("Cannot write to the database file")
                out.use { it.write(bytes); it.flush() }
            }.exceptionOrNull()
            saveError = error?.let { it.message ?: it.javaClass.simpleName }
            runOnMain {
                if (error == null && vault === v && v.db === snapshot) v.markSaved()
                onDone?.invoke(error)
            }
        }
    }
}

/** Copies secrets with the "sensitive" flag and wipes the clipboard after a delay. */
object Clipboard {
    private val clearRunnable = Runnable { clearNow(App.instance) }

    fun copy(context: Context, label: String, text: String, sensitive: Boolean) {
        val cm = context.getSystemService(ClipboardManager::class.java) ?: return
        val clip = ClipData.newPlainText(label, text)
        if (sensitive) {
            val extras = PersistableBundle()
            if (Build.VERSION.SDK_INT >= 33) {
                extras.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            } else {
                extras.putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
            clip.description.extras = extras
        }
        cm.setPrimaryClip(clip)
        cancelPosted(clearRunnable)
        val secs = Prefs.clipboardClearSeconds
        if (secs > 0) postDelayed(secs * 1000L, clearRunnable)
    }

    fun clearNow(context: Context) {
        cancelPosted(clearRunnable)
        val cm = context.getSystemService(ClipboardManager::class.java) ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= 28) cm.clearPrimaryClip()
            else cm.setPrimaryClip(ClipData.newPlainText("", ""))
        }
    }
}

object Prefs {
    private lateinit var p: SharedPreferences

    fun init(c: Context) {
        p = c.getSharedPreferences("settings", Context.MODE_PRIVATE)
    }

    var recentUri: String?
        get() = p.getString("recent_uri", null)
        set(v) = p.edit().putString("recent_uri", v).apply()

    var recentName: String?
        get() = p.getString("recent_name", null)
        set(v) = p.edit().putString("recent_name", v).apply()

    /** Remembered key-file location for the recent database (the location only, never the key). */
    var recentKeyUri: String?
        get() = p.getString("recent_key_uri", null)
        set(v) = p.edit().putString("recent_key_uri", v).apply()

    var rememberKeyFile: Boolean
        get() = p.getBoolean("remember_key", true)
        set(v) = p.edit().putBoolean("remember_key", v).apply()

    /** 0 = never clear. KeePassX default is 10 seconds. */
    var clipboardClearSeconds: Int
        get() = p.getInt("clip_secs", 10)
        set(v) = p.edit().putInt("clip_secs", v).apply()

    /** Lock after this many seconds in the background; -1 = never. */
    var lockTimeoutSeconds: Int
        get() = p.getInt("lock_secs", 60)
        set(v) = p.edit().putInt("lock_secs", v).apply()

    var lockOnScreenOff: Boolean
        get() = p.getBoolean("lock_screen_off", true)
        set(v) = p.edit().putBoolean("lock_screen_off", v).apply()

    var showPasswords: Boolean
        get() = p.getBoolean("show_pw", false)
        set(v) = p.edit().putBoolean("show_pw", v).apply()

    var sortAlphabetically: Boolean
        get() = p.getBoolean("sort_alpha", true)
        set(v) = p.edit().putBoolean("sort_alpha", v).apply()

    // Password generator settings
    var genLength: Int
        get() = p.getInt("gen_len", 20)
        set(v) = p.edit().putInt("gen_len", v).apply()
    var genUpper: Boolean
        get() = p.getBoolean("gen_up", true)
        set(v) = p.edit().putBoolean("gen_up", v).apply()
    var genLower: Boolean
        get() = p.getBoolean("gen_low", true)
        set(v) = p.edit().putBoolean("gen_low", v).apply()
    var genDigits: Boolean
        get() = p.getBoolean("gen_dig", true)
        set(v) = p.edit().putBoolean("gen_dig", v).apply()
    var genSpecial: Boolean
        get() = p.getBoolean("gen_spec", false)
        set(v) = p.edit().putBoolean("gen_spec", v).apply()
    var genExcludeLookAlike: Boolean
        get() = p.getBoolean("gen_excl", true)
        set(v) = p.edit().putBoolean("gen_excl", v).apply()
    var genEveryGroup: Boolean
        get() = p.getBoolean("gen_every", true)
        set(v) = p.edit().putBoolean("gen_every", v).apply()
}
