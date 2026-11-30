package com.kdbxvault.core

import app.keemobile.kotpass.constants.BasicField
import app.keemobile.kotpass.constants.PredefinedIcon
import app.keemobile.kotpass.cryptography.EncryptedValue
import app.keemobile.kotpass.cryptography.format.BaseCiphers
import app.keemobile.kotpass.cryptography.format.CipherProvider
import app.keemobile.kotpass.cryptography.format.TwofishCipher
import app.keemobile.kotpass.database.Credentials
import app.keemobile.kotpass.database.KeePassDatabase
import app.keemobile.kotpass.database.decode
import app.keemobile.kotpass.database.encode
import app.keemobile.kotpass.database.getEntry
import app.keemobile.kotpass.database.getGroup
import app.keemobile.kotpass.database.modifiers.modifyContent
import app.keemobile.kotpass.database.modifiers.modifyCredentials
import app.keemobile.kotpass.database.modifiers.modifyEntry
import app.keemobile.kotpass.database.modifiers.modifyGroup
import app.keemobile.kotpass.database.modifiers.modifyMeta
import app.keemobile.kotpass.database.modifiers.moveEntry
import app.keemobile.kotpass.database.modifiers.moveGroup
import app.keemobile.kotpass.database.modifiers.removeEntry
import app.keemobile.kotpass.database.modifiers.removeGroup
import app.keemobile.kotpass.database.modifiers.withRecycleBin
import app.keemobile.kotpass.errors.CryptoError
import app.keemobile.kotpass.errors.FormatError
import app.keemobile.kotpass.models.Entry
import app.keemobile.kotpass.models.EntryFields
import app.keemobile.kotpass.models.EntryValue
import app.keemobile.kotpass.models.Group
import app.keemobile.kotpass.models.Meta
import app.keemobile.kotpass.models.TimeData
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.time.Instant
import java.util.UUID

/** Thrown when the master password / key file do not match the database. */
class WrongCredentialsException : Exception("Wrong master password or key file.")

/** Thrown when the file is not a KeePass database (or a version we can't read). */
class NotADatabaseException(msg: String) : Exception(msg)

/** A custom (non-standard) field on an entry, e.g. "PIN" or "Security answer". */
data class CustomField(val key: String, val value: String, val protected: Boolean)

/** Plain, editable snapshot of an entry, used by the editor screen. */
data class EntryDraft(
    val title: String = "",
    val userName: String = "",
    val password: String = "",
    val url: String = "",
    val notes: String = "",
    val expires: Boolean = false,
    val expiryTime: Instant? = null,
    val customFields: List<CustomField> = emptyList(),
    val tags: List<String> = emptyList(),
    val icon: PredefinedIcon = PredefinedIcon.Key,
)

/**
 * In-memory open KeePass database. Immutable kotpass model underneath;
 * every mutation swaps [db] for the new version and marks the vault dirty.
 * Contains no Android code so it can be unit-tested on the JVM.
 */
class Vault private constructor(db: KeePassDatabase) {

    var db: KeePassDatabase = db
        private set

    /** True when there are unsaved changes. */
    var dirty: Boolean = false
        private set

    val root: Group get() = db.content.group
    val meta: Meta get() = db.content.meta
    val recycleBinUuid: UUID?
        get() = meta.recycleBinUuid?.takeIf { meta.recycleBinEnabled && it != ZERO_UUID }

    val formatDescription: String
        get() = when (db) {
            is KeePassDatabase.Ver3x -> "KDBX 3.1"
            is KeePassDatabase.Ver4x -> "KDBX 4"
        }

    // ---------------------------------------------------------------- lookup

    fun group(uuid: UUID): Group? =
        if (root.uuid == uuid) root else db.getGroup { it.uuid == uuid }?.second

    fun parentOf(groupUuid: UUID): Group? =
        db.getGroup { it.uuid == groupUuid }?.first

    fun entry(uuid: UUID): Entry? = db.getEntry { it.uuid == uuid }?.second

    fun parentOfEntry(uuid: UUID): Group? = db.getEntry { it.uuid == uuid }?.first

    fun isInRecycleBin(groupUuid: UUID): Boolean {
        val bin = recycleBinUuid ?: return false
        var current: UUID? = groupUuid
        while (current != null) {
            if (current == bin) return true
            current = parentOf(current)?.uuid
        }
        return false
    }

    /** Path from the root down to [groupUuid], e.g. ["Root", "Internet", "Email"]. */
    fun pathOf(groupUuid: UUID): List<Group> {
        val path = ArrayList<Group>()
        var g: Group? = group(groupUuid)
        while (g != null) {
            path.add(0, g)
            g = parentOf(g.uuid)
        }
        return path
    }

    /** All groups except the recycle bin and its contents, depth-first, with depth. */
    fun allGroups(includeRecycleBin: Boolean = false): List<Pair<Group, Int>> {
        val out = ArrayList<Pair<Group, Int>>()
        fun walk(g: Group, depth: Int) {
            if (!includeRecycleBin && g.uuid == recycleBinUuid) return
            out.add(g to depth)
            g.groups.forEach { walk(it, depth + 1) }
        }
        walk(root, 0)
        return out
    }

    /**
     * KeePassX-style search: every whitespace-separated term must appear (case-insensitive)
     * in title, user name, URL, notes, tags or a non-protected custom field.
     * The recycle bin is excluded, as are groups with searching disabled.
     */
    fun search(query: String): List<Entry> {
        val terms = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (terms.isEmpty()) return emptyList()
        val results = ArrayList<Entry>()
        root.findChildEntries(true, recycleBinUuid) { true }.forEach { (_, entries) ->
            entries.forEach { e ->
                val hay = buildString {
                    e.fields.forEach { (k, v) ->
                        if (k != BasicField.Password() && v !is EntryValue.Encrypted) {
                            append(v.content.lowercase()).append('\n')
                        }
                    }
                    e.tags.forEach { append(it.lowercase()).append('\n') }
                }
                if (terms.all { hay.contains(it) }) results.add(e)
            }
        }
        return results.sortedBy { it.title.lowercase() }
    }

    // ----------------------------------------------------------- mutations

    private fun update(block: KeePassDatabase.() -> KeePassDatabase) {
        db = db.block()
        dirty = true
    }

    fun addEntry(groupUuid: UUID, draft: EntryDraft): UUID {
        val uuid = UUID.randomUUID()
        val entry = Entry(
            uuid = uuid,
            icon = draft.icon,
            times = TimeData.create().copy(expires = draft.expires, expiryTime = draft.expiryTime),
            fields = draft.toFields(null),
            tags = draft.tags,
        )
        update { modifyGroup(groupUuid) { copy(entries = entries + entry) } }
        return uuid
    }

    /** Saves edits; the previous version is kept in the entry history, like KeePassX. */
    fun updateEntry(uuid: UUID, draft: EntryDraft) {
        val old = entry(uuid) ?: return
        val maxHistory = meta.historyMaxItems
        update {
            modifyEntry(uuid) {
                val snapshot = copy(history = listOf())
                var history = history + snapshot
                if (maxHistory >= 0) history = history.takeLast(maxHistory)
                copy(
                    icon = draft.icon,
                    fields = draft.toFields(old.fields),
                    tags = draft.tags,
                    history = history,
                    times = (times ?: TimeData.create()).copy(
                        expires = draft.expires,
                        expiryTime = draft.expiryTime,
                    ),
                )
            }
        }
    }

    /** Restores a history item as the current version (current one goes into history). */
    fun restoreHistory(uuid: UUID, historyIndex: Int) {
        val e = entry(uuid) ?: return
        val item = e.history.getOrNull(historyIndex) ?: return
        updateEntry(uuid, draftOf(item))
    }

    /** Moves to the recycle bin; deletes permanently if already there or bin disabled. */
    fun deleteEntry(uuid: UUID) {
        val parent = parentOfEntry(uuid) ?: return
        if (!meta.recycleBinEnabled || isInRecycleBin(parent.uuid)) {
            update { removeEntry(uuid) }
        } else {
            update { withRecycleBin { bin -> moveEntry(uuid, bin) } }
        }
    }

    fun moveEntryTo(uuid: UUID, groupUuid: UUID) = update { moveEntry(uuid, groupUuid) }

    fun duplicateEntry(uuid: UUID): UUID? {
        val e = entry(uuid) ?: return null
        val parent = parentOfEntry(uuid) ?: return null
        val draft = draftOf(e).let { it.copy(title = it.title + " - Clone") }
        return addEntry(parent.uuid, draft)
    }

    fun addGroup(parentUuid: UUID, name: String, notes: String = ""): UUID {
        val g = Group(uuid = UUID.randomUUID(), name = name, notes = notes)
        update { modifyGroup(parentUuid) { copy(groups = groups + g) } }
        return g.uuid
    }

    fun editGroup(uuid: UUID, name: String, notes: String) =
        update { modifyGroup(uuid) { copy(name = name, notes = notes) } }

    fun deleteGroup(uuid: UUID) {
        if (uuid == root.uuid) return
        if (uuid == recycleBinUuid || !meta.recycleBinEnabled || isInRecycleBin(uuid)) {
            update { removeGroup(uuid) }
            if (uuid == meta.recycleBinUuid) {
                update { modifyMeta { copy(recycleBinUuid = null, recycleBinChanged = Instant.now()) } }
            }
        } else {
            update { withRecycleBin { bin -> moveGroup(uuid, bin) } }
        }
    }

    fun moveGroupTo(uuid: UUID, newParent: UUID) {
        if (uuid == root.uuid || uuid == newParent) return
        // Refuse to move a group into its own subtree.
        if (pathOf(newParent).any { it.uuid == uuid }) return
        update { moveGroup(uuid, newParent) }
    }

    fun emptyRecycleBin() {
        val bin = recycleBinUuid ?: return
        val g = group(bin) ?: return
        var next = db
        g.groups.forEach { next = next.removeGroup(it.uuid) }
        g.entries.forEach { next = next.removeEntry(it.uuid) }
        db = next
        dirty = true
    }

    fun setDatabaseInfo(name: String, description: String, defaultUser: String) = update {
        modifyMeta {
            val now = Instant.now()
            copy(
                name = name, nameChanged = now,
                description = description, descriptionChanged = now,
                defaultUser = defaultUser, defaultUserChanged = now,
            )
        }
    }

    fun setRecycleBinEnabled(enabled: Boolean) =
        update { modifyMeta { copy(recycleBinEnabled = enabled) } }

    fun setHistoryMaxItems(max: Int) = update { modifyMeta { copy(historyMaxItems = max) } }

    fun changeMasterKey(password: String?, keyFile: ByteArray?) {
        val creds = buildCredentials(password, keyFile)
        update { modifyCredentials { creds } }
    }

    // ---------------------------------------------------------------- I/O

    /** Encrypts the whole database to bytes (do this off the UI thread: the KDF is slow). */
    fun encodeToBytes(): ByteArray {
        val out = ByteArrayOutputStream()
        db.encode(out, cipherProviders = CIPHERS)
        return out.toByteArray()
    }

    fun markSaved() {
        dirty = false
    }

    companion object {
        val ZERO_UUID = UUID(0L, 0L)

        /** AES-256, ChaCha20 and Twofish (Twofish is opt-in in kotpass). */
        val CIPHERS: List<CipherProvider> = BaseCiphers.entries + TwofishCipher

        fun buildCredentials(password: String?, keyFile: ByteArray?): Credentials {
            val pw = password?.takeIf { it.isNotEmpty() }
            // kotpass XOR-masks raw 32-byte key data in place, so never hand it our own array.
            val keyFile = keyFile?.copyOf()
            return when {
                pw != null && keyFile != null -> Credentials.from(EncryptedValue.fromString(pw), keyFile)
                keyFile != null -> Credentials.from(keyFile)
                else -> Credentials.from(EncryptedValue.fromString(pw ?: ""))
            }
        }

        /** Decrypts a .kdbx stream. Slow (key derivation) — call off the UI thread. */
        fun open(input: InputStream, password: String?, keyFile: ByteArray?): Vault {
            val creds = buildCredentials(password, keyFile)
            val db = try {
                KeePassDatabase.decode(input, creds, cipherProviders = CIPHERS)
            } catch (e: javax.crypto.BadPaddingException) {
                throw WrongCredentialsException()
            } catch (e: app.keemobile.kotpass.errors.KeyfileError) {
                throw NotADatabaseException("The key file could not be read.")
            } catch (e: FormatError.InvalidHeader) {
                throw NotADatabaseException(e.message ?: "Invalid header")
            } catch (e: FormatError.UnknownFormat) {
                throw NotADatabaseException(e.message ?: "Not a KeePass database")
            } catch (e: FormatError.UnsupportedVersion) {
                throw NotADatabaseException(e.message ?: "Unsupported database version")
            } catch (e: CryptoError) {
                throw WrongCredentialsException()
            }
            return Vault(db)
        }

        /** New KDBX 4 database (AES-256 + Argon2d), with a KeePassX-like default layout. */
        fun create(name: String, password: String?, keyFile: ByteArray?): Vault {
            val creds = buildCredentials(password, keyFile)
            val meta = Meta(name = name, recycleBinEnabled = true)
            var db: KeePassDatabase = KeePassDatabase.Ver4x.create(
                rootName = name.ifBlank { "Root" },
                meta = meta,
                credentials = creds,
            )
            val defaults = listOf(
                "General" to PredefinedIcon.Folder,
                "Windows" to PredefinedIcon.DriveWindows,
                "Network" to PredefinedIcon.NetworkServer,
                "Internet" to PredefinedIcon.World,
                "eMail" to PredefinedIcon.Email,
                "Homebanking" to PredefinedIcon.HomeBanking,
            ).map { (n, icon) -> Group(uuid = UUID.randomUUID(), name = n, icon = icon) }
            db = db.modifyContent { copy(group = group.copy(groups = defaults)) }
            return Vault(db).also { it.dirty = true }
        }

        fun draftOf(e: Entry): EntryDraft = EntryDraft(
            title = e.fields.title?.content ?: "",
            userName = e.fields.userName?.content ?: "",
            password = e.fields.password?.content ?: "",
            url = e.fields.url?.content ?: "",
            notes = e.fields.notes?.content ?: "",
            expires = e.times?.expires ?: false,
            expiryTime = e.times?.expiryTime,
            customFields = e.customFields(),
            tags = e.tags,
            icon = e.icon,
        )
    }
}

// ------------------------------------------------------------ extensions

val Entry.title: String get() = fields.title?.content ?: ""
val Entry.userName: String get() = fields.userName?.content ?: ""
val Entry.password: String get() = fields.password?.content ?: ""
val Entry.url: String get() = fields.url?.content ?: ""
val Entry.notes: String get() = fields.notes?.content ?: ""

val Entry.isExpired: Boolean
    get() {
        val t = times ?: return false
        val exp = t.expiryTime ?: return false
        return t.expires && exp.isBefore(Instant.now())
    }

fun Entry.customFields(): List<CustomField> =
    fields.filterKeys { it !in BasicField.keys }
        .map { (k, v) -> CustomField(k, v.content, v is EntryValue.Encrypted) }
        .sortedBy { it.key.lowercase() }

private fun value(text: String, protect: Boolean): EntryValue =
    if (protect) EntryValue.Encrypted(EncryptedValue.fromString(text)) else EntryValue.Plain(text)

/** Builds the field map, keeping each standard field's existing protection flag. */
private fun EntryDraft.toFields(old: EntryFields?): EntryFields {
    fun protectedBefore(key: String, default: Boolean) =
        old?.get(key)?.let { it is EntryValue.Encrypted } ?: default
    val map = LinkedHashMap<String, EntryValue>()
    map[BasicField.Title()] = value(title, protectedBefore(BasicField.Title(), false))
    map[BasicField.UserName()] = value(userName, protectedBefore(BasicField.UserName(), false))
    map[BasicField.Password()] = value(password, protectedBefore(BasicField.Password(), true))
    map[BasicField.Url()] = value(url, protectedBefore(BasicField.Url(), false))
    map[BasicField.Notes()] = value(notes, protectedBefore(BasicField.Notes(), false))
    customFields.filter { it.key.isNotBlank() && it.key !in BasicField.keys }.forEach {
        map[it.key] = value(it.value, it.protected)
    }
    return EntryFields(map)
}
