package com.liliumapps.tesselpass

import app.keemobile.kotpass.cryptography.EncryptedValue
import app.keemobile.kotpass.database.Credentials
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.liliumapps.tesselpass.KdbxTestSupport.PASSWORD
import com.liliumapps.tesselpass.KdbxTestSupport.lightKdf
import com.liliumapps.tesselpass.data.kdbx.Kdbx

class KdbxKeyFileTest {

    private val passwordKey = Kdbx.passwordKey(PASSWORD.toCharArray())

    @Test
    fun keyFileCredentials_matchKeePassPasswordPlusKeyFile() {
        val keyFile = Kdbx.newKeyFile()
        // A database keyed the standard way (password + key file) opens with ours, and back.
        val standard = Credentials.from(EncryptedValue.fromString(PASSWORD), keyFile)
        val ours = Kdbx.credentials(passwordKey, Kdbx.keyFileKey(keyFile))
        val bytes = Kdbx.encode(Kdbx.newDatabase(standard, lightKdf()))
        assertTrue(Kdbx.open(bytes, ours) is Kdbx.OpenResult.Success)
        assertTrue(Kdbx.open(Kdbx.encode(Kdbx.newDatabase(ours, lightKdf())), standard) is Kdbx.OpenResult.Success)
    }

    @Test
    fun keyFileOnlyCredentials_matchKeePass() {
        val keyFile = Kdbx.newKeyFile()
        val standard = Credentials.from(keyFile)
        val bytes = Kdbx.encode(Kdbx.newDatabase(standard, lightKdf()))
        assertTrue(Kdbx.open(bytes, Kdbx.credentials(null, Kdbx.keyFileKey(keyFile))) is Kdbx.OpenResult.Success)
    }

    @Test
    fun missingOrWrongKeyFile_isAWrongKey() {
        val keyFile = Kdbx.newKeyFile()
        val bytes = Kdbx.encode(Kdbx.newDatabase(Kdbx.credentials(passwordKey, Kdbx.keyFileKey(keyFile)), lightKdf()))
        assertEquals(Kdbx.OpenResult.WrongPassword, Kdbx.open(bytes, Kdbx.credentials(passwordKey)))
        assertEquals(
            Kdbx.OpenResult.WrongPassword,
            Kdbx.open(bytes, Kdbx.credentials(passwordKey, Kdbx.keyFileKey(Kdbx.newKeyFile()))),
        )
    }

    @Test
    fun newKeyFile_isKeePassXcXmlV2() {
        val text = Kdbx.newKeyFile().toString(Charsets.UTF_8)
        assertTrue(text, text.contains("<Version>2.0</Version>"))
        assertTrue(text, text.contains("<Data Hash="))
        assertEquals(32, Kdbx.keyFileKey(text.toByteArray()).size)
    }

    @Test
    fun anyFile_canBeAKeyFile() {
        // Files that aren't key-file formats are hashed whole, as KeePass does.
        val photo = ByteArray(5000) { (it * 31).toByte() }
        val key = Kdbx.keyFileKey(photo)
        assertEquals(32, key.size)
        assertTrue(key.contentEquals(java.security.MessageDigest.getInstance("SHA-256").digest(photo)))
    }
}
