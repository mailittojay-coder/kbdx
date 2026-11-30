package com.kdbxvault

import com.kdbxvault.core.CustomField
import com.kdbxvault.core.EntryDraft
import com.kdbxvault.core.PasswordGenerator
import com.kdbxvault.core.Vault
import com.kdbxvault.core.WrongCredentialsException
import com.kdbxvault.core.customFields
import com.kdbxvault.core.notes
import com.kdbxvault.core.password
import com.kdbxvault.core.userName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

/** Runs on the JVM in CI (`./gradlew test`): real KDBX files, real crypto. */
class VaultTest {

    private fun sample() = javaClass.getResourceAsStream("/sample_pykeepass.kdbx")!!

    @Test
    fun readsDatabaseWrittenByAnotherKeePassImplementation() {
        val v = Vault.open(sample(), "hunter2", null)
        val e = v.search("github").single()
        assertEquals("jay", e.userName)
        assertEquals("S3cr3t!", e.password)
        assertEquals("line1\nline2", e.notes)
        assertEquals(listOf(CustomField("PIN", "1234", true)), e.customFields())
    }

    @Test(expected = WrongCredentialsException::class)
    fun wrongPasswordIsRejected() {
        Vault.open(sample(), "wrong", null)
    }

    @Test
    fun editDeleteSaveAndReopen() {
        val v = Vault.open(sample(), "hunter2", null)
        val e = v.search("github").single()
        v.updateEntry(e.uuid, Vault.draftOf(e).copy(password = "N3w!"))
        assertEquals(1, v.entry(e.uuid)!!.history.size)

        val bank = v.addEntry(v.root.uuid, EntryDraft(title = "Bank", password = "p"))
        v.deleteEntry(bank)
        assertTrue(v.isInRecycleBin(v.parentOfEntry(bank)!!.uuid))
        assertTrue(v.search("bank").isEmpty())

        v.changeMasterKey("newpass", null)
        val v2 = Vault.open(ByteArrayInputStream(v.encodeToBytes()), "newpass", null)
        assertEquals("N3w!", v2.entry(e.uuid)!!.password)
    }

    @Test
    fun newDatabaseWithPasswordAndKeyFile() {
        val key = ByteArray(32) { it.toByte() }
        val v = Vault.create("Test", "pw", key)
        v.addEntry(v.root.groups.first().uuid, EntryDraft(title = "X", password = "y"))
        val v2 = Vault.open(ByteArrayInputStream(v.encodeToBytes()), "pw", key)
        assertEquals(1, v2.search("x").size)
        assertEquals(6, v2.root.groups.size)
    }

    @Test
    fun generatorUsesEverySelectedGroup() {
        val o = PasswordGenerator.Options(length = 12, special = true)
        repeat(200) {
            val pw = PasswordGenerator.generate(o)
            assertEquals(12, pw.length)
            assertTrue(pw.any { it.isUpperCase() } && pw.any { it.isLowerCase() } &&
                pw.any { it.isDigit() } && pw.any { it in PasswordGenerator.SPECIAL })
            assertTrue(pw.none { it in PasswordGenerator.LOOK_ALIKE })
        }
    }
}
