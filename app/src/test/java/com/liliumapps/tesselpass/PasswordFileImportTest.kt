package com.liliumapps.tesselpass

import com.liliumapps.tesselpass.credentials.Passkeys
import com.liliumapps.tesselpass.credentials.WebAuthn
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.security.Pbkdf2
import com.liliumapps.tesselpass.transfer.importers.BitwardenImport
import com.liliumapps.tesselpass.transfer.importers.CsvColumnMap
import com.liliumapps.tesselpass.transfer.importers.CsvImport
import com.liliumapps.tesselpass.transfer.importers.FileImportState
import com.liliumapps.tesselpass.transfer.importers.ImportFormat
import com.liliumapps.tesselpass.transfer.importers.ImportFormatException
import com.liliumapps.tesselpass.transfer.importers.ImportPasskeys
import com.liliumapps.tesselpass.transfer.importers.ImportWrongPasswordException
import com.liliumapps.tesselpass.transfer.importers.PasswordFileImport
import com.liliumapps.tesselpass.transfer.importers.ProtonPasskeyContent
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.interfaces.ECPrivateKey
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Unit tests for offline password manager file importers (test fixtures only). */
class PasswordFileImportTest {

    @Test
    fun chromeCsvAutoDetectsAndParsesMultilineNotes() {
        val csv = """
            name,url,username,password,note
            GitHub,https://github.com,alice,secret-1,"Line 1
            Line ""quoted"" 2"
            Example,https://example.com,bob,secret-2,
        """.trimIndent()
        val state = PasswordFileImport.read(csv.toByteArray(), "Chrome Passwords.csv", 1_000L)
        assertTrue(state is FileImportState.Ready)
        val parsed = (state as FileImportState.Ready).parsed
        assertEquals(ImportFormat.CSV, parsed.format)
        assertEquals(2, parsed.items.size)
        assertEquals("GitHub", parsed.items[0].title)
        assertEquals("alice", parsed.items[0].fields["username"])
        assertEquals("secret-1", parsed.items[0].fields["password"])
        assertEquals("https://github.com", parsed.items[0].fields["url"])
        assertEquals("Line 1\nLine \"quoted\" 2", parsed.items[0].notes)
    }

    @Test
    fun applePasswordsAndLastPassCsvPreserveTotpAndFolders() {
        val csv = """
            url,username,password,totp,extra,name,grouping,fav
            https://bank.example,alice,pw123,JBSWY3DPEHPK3PXP,PIN 1234,My Bank,Finance,1
        """.trimIndent()
        val parsed = (PasswordFileImport.read(csv.toByteArray(), "lastpass.csv", 1_000L) as FileImportState.Ready).parsed
        assertEquals("LastPass", parsed.sourceLabel)
        val item = parsed.items.single()
        assertEquals("My Bank", item.title)
        assertEquals("JBSWY3DPEHPK3PXP", item.totpSecret)
        assertTrue(item.favorite)
        assertEquals("Finance", parsed.folders.single().name)
        assertEquals(parsed.folders.single().id, item.folderId)
    }

    @Test
    fun unknownCsvHeadersRequestColumnMapping() {
        val csv = "col_a,col_b,col_c\nfoo,bar,baz\n"
        val state = PasswordFileImport.read(csv.toByteArray(), "custom.csv", 1_000L)
        assertTrue(state is FileImportState.NeedsCsvMapping)
        val mappingState = state as FileImportState.NeedsCsvMapping
        assertEquals(listOf("col_a", "col_b", "col_c"), mappingState.headers)
        val mapped = CsvImport.parseWithMapping(
            mappingState.rawCsv,
            CsvColumnMap(title = 0, username = 1, password = 2),
            "Custom",
            1_000L,
        )
        assertEquals("foo", mapped.items.single().title)
        assertEquals("bar", mapped.items.single().fields["username"])
        assertEquals("baz", mapped.items.single().fields["password"])
    }

    @Test
    fun bitwardenPlainJsonImportsLoginsCardsIdentitiesNotesAndPasskeys() {
        val json = """
            {
              "encrypted": false,
              "folders": [{"id": "f1", "name": "Work"}],
              "items": [
                {
                  "type": 1, "name": "GitHub", "folderId": "f1", "favorite": true, "notes": "Dev",
                  "fields": [{"name": "Org", "value": "Acme", "type": 0}, {"name": "PIN", "value": "9999", "type": 1}],
                  "login": {
                    "username": "alice", "password": "pw", "totp": "otpauth://totp/GitHub:alice?secret=JBSWY3DPEHPK3PXP",
                    "uris": [{"uri": "https://github.com"}, {"uri": "https://gist.github.com"}],
                    "fido2Credentials": [{"rpId": "github.com", "credentialId": "00112233-4455-6677-8899-aabbccddeeff", "userHandle": "dXNlcg", "userName": "alice", "keyValue": "MIIB"}]
                  }
                },
                {
                  "type": 3, "name": "Visa",
                  "card": {"cardholderName": "Alice", "number": "4111111111111111", "brand": "Visa", "expMonth": "5", "expYear": "2029", "code": "123"}
                },
                {
                  "type": 4, "name": "Me",
                  "identity": {"firstName": "Alice", "lastName": "Smith", "email": "a@example.com", "phone": "555-0100", "passportNumber": "P123"}
                },
                {"type": 2, "name": "Door", "notes": "4321"}
              ]
            }
        """.trimIndent()
        val parsed = (PasswordFileImport.read(json.toByteArray(), "bw.json", 1_000L) as FileImportState.Ready).parsed
        assertEquals(ImportFormat.BITWARDEN_JSON, parsed.format)
        assertEquals(4, parsed.items.size)
        assertEquals("Work", parsed.folders.single().name)

        val login = parsed.items[0]
        assertEquals("alice", login.fields["username"])
        assertEquals("JBSWY3DPEHPK3PXP", login.totpSecret)
        assertTrue(login.allUrls.contains("https://gist.github.com"))
        assertTrue(login.customFields.any { it.label == "PIN" && it.secret && it.value == "9999" })
        val pk = Passkeys.of(login)!!
        assertEquals("github.com", pk.rpId)
        assertEquals("alice", pk.username)
        // Bitwarden writes the ID's 16 bytes as a GUID.
        assertArrayEquals(ByteArray(16) { (it * 0x11).toByte() }, pk.credentialIdBytes)

        val card = parsed.items[1]
        assertEquals(ItemType.CARD, card.type)
        assertEquals("05/29", card.fields["expiry"])
        assertEquals("123", card.fields["cvv"])

        val identity = parsed.items[2]
        assertEquals(ItemType.IDENTITY, identity.type)
        assertEquals("Alice Smith", identity.fields["fullName"])
        assertEquals("P123", identity.fields["passport"])

        val note = parsed.items[3]
        assertEquals(ItemType.NOTE, note.type)
        assertEquals("4321", note.notes)
    }

    @Test
    fun bitwardenPasswordProtectedEncryptedJsonDecryptsAndRejectsWrongPassword() {
        val innerJson = """{"encrypted":false,"folders":[],"items":[{"type":1,"name":"Secret","login":{"username":"u","password":"p"}}]}"""
        val password = "export-password-123"
        val salt = "salty-salt-value"
        val iterations = 1_000
        val masterKey = Pbkdf2.hmacSha256(password.toByteArray(), salt.toByteArray(), iterations, 32)
        val encKey = BitwardenImport.hkdfExpandSha256(masterKey, "enc".toByteArray())
        val macKey = BitwardenImport.hkdfExpandSha256(masterKey, "mac".toByteArray())

        fun encrypt(plain: ByteArray): String {
            val iv = ByteArray(16) { (it + 1).toByte() }
            val ct = Cipher.getInstance("AES/CBC/PKCS5Padding").run {
                init(Cipher.ENCRYPT_MODE, SecretKeySpec(encKey, "AES"), IvParameterSpec(iv))
                doFinal(plain)
            }
            val mac = Mac.getInstance("HmacSHA256").run {
                init(SecretKeySpec(macKey, "HmacSHA256"))
                update(iv)
                update(ct)
                doFinal()
            }
            val b64 = Base64.getEncoder()
            return "2.${b64.encodeToString(iv)}|${b64.encodeToString(ct)}|${b64.encodeToString(mac)}"
        }

        val encJson = """
            {
              "encrypted": true,
              "passwordProtected": true,
              "salt": "$salt",
              "kdfType": 0,
              "kdfIterations": $iterations,
              "encKeyValidation_MAC": "${encrypt("validation-uuid".toByteArray())}",
              "data": "${encrypt(innerJson.toByteArray())}"
            }
        """.trimIndent()

        val state = PasswordFileImport.read(encJson.toByteArray(), "bw-enc.json", 1_000L)
        assertTrue(state is FileImportState.NeedsPassword)
        val needs = state as FileImportState.NeedsPassword
        try {
            needs.decrypt("wrong-password".toCharArray())
            fail("Expected ImportWrongPasswordException")
        } catch (_: ImportWrongPasswordException) {
            // expected
        }
        val parsed = needs.decrypt(password.toCharArray())
        assertEquals("Secret", parsed.items.single().title)
        assertEquals("p", parsed.items.single().fields["password"])
    }

    @Test
    fun onePassword1puxImportsItemsAndAttachments() {
        val exportData = """
            {
              "accounts": [{
                "vaults": [{
                  "attrs": {"name": "Shared"},
                  "items": [{
                    "categoryUuid": "001", "favIndex": 1, "createdAt": 1700000000, "updatedAt": 1700000100,
                    "overview": {"title": "GitLab", "url": "https://gitlab.com", "tags": ["dev"]},
                    "details": {
                      "notesPlain": "Team account",
                      "loginFields": [
                        {"designation": "username", "value": "alice"},
                        {"designation": "password", "value": "hunter2"}
                      ],
                      "sections": [{
                        "fields": [
                          {"id": "totp_1", "title": "one-time password", "value": {"totp": "otpauth://totp/GitLab:alice?secret=JBSWY3DPEHPK3PXP"}},
                          {"id": "f1", "title": "Recovery", "value": {"file": {"documentId": "doc42", "fileName": "codes.txt"}}}
                        ]
                      }]
                    }
                  }]
                }]
              }]
            }
        """.trimIndent()
        val zip = buildZip(
            "export.data" to exportData.toByteArray(),
            "files/doc42__codes.txt" to "1111-2222".toByteArray(),
        )
        val parsed = (PasswordFileImport.read(zip, "vault.1pux", 1_000L) as FileImportState.Ready).parsed
        assertEquals(ImportFormat.ONE_PASSWORD_1PUX, parsed.format)
        assertEquals("Shared", parsed.folders.single().name)
        val item = parsed.items.single()
        assertEquals("GitLab", item.title)
        assertEquals("hunter2", item.fields["password"])
        assertEquals("JBSWY3DPEHPK3PXP", item.totpSecret)
        assertEquals(listOf("dev"), item.tags)
        assertEquals(1, parsed.attachments.size)
        assertEquals("codes.txt", parsed.attachments.single().name)
        assertArrayEquals("1111-2222".toByteArray(), parsed.attachments.single().content)
    }

    @Test
    fun protonPassZipImportsLoginsAndCards() {
        val dataJson = """
            {
              "version": "1.0.0", "encrypted": false,
              "vaults": {
                "v1": {
                  "name": "Work",
                  "items": [
                    {
                      "state": 1, "createTime": 1700000000, "modifyTime": 1700000050,
                      "data": {
                        "type": "login",
                        "metadata": {"name": "Proton", "note": "Main"},
                        "content": {"itemEmail": "a@pm.me", "itemUsername": "alice", "password": "pw", "totpUri": "JBSWY3DPEHPK3PXP", "urls": ["https://proton.me"]}
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()
        val zip = buildZip("Proton Pass/data.json" to dataJson.toByteArray())
        val parsed = (PasswordFileImport.read(zip, "ProtonPass.zip", 1_000L) as FileImportState.Ready).parsed
        assertEquals(ImportFormat.PROTON_PASS, parsed.format)
        val item = parsed.items.single()
        assertEquals("Proton", item.title)
        assertEquals("alice", item.fields["username"])
        assertEquals("JBSWY3DPEHPK3PXP", item.totpSecret)
        assertEquals("Work", parsed.folders.single().name)
    }

    @Test
    fun keepassXmlImportsGroupsEntriesAndRejectsDtd() {
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <KeePassFile>
              <Meta><RecycleBinUUID>BIN1</RecycleBinUUID></Meta>
              <Root>
                <Group>
                  <Name>Root</Name>
                  <Group>
                    <Name>Servers</Name>
                    <Entry>
                      <Tags>ops;prod</Tags>
                      <String><Key>Title</Key><Value>Bastion</Value></String>
                      <String><Key>UserName</Key><Value>root</Value></String>
                      <String><Key>Password</Key><Value Protected="True">s3cr3t</Value></String>
                      <String><Key>URL</Key><Value>https://bastion.example</Value></String>
                      <String><Key>API Key</Key><Value Protected="True">tok_123</Value></String>
                    </Entry>
                  </Group>
                  <Group>
                    <UUID>BIN1</UUID>
                    <Name>Recycle Bin</Name>
                    <Entry><String><Key>Title</Key><Value>Deleted</Value></String></Entry>
                  </Group>
                </Group>
              </Root>
            </KeePassFile>
        """.trimIndent()
        val parsed = (PasswordFileImport.read(xml.toByteArray(), "export.xml", 1_000L) as FileImportState.Ready).parsed
        assertEquals(ImportFormat.KEEPASS_XML, parsed.format)
        assertEquals(1, parsed.items.size)
        val item = parsed.items.single()
        assertEquals("Bastion", item.title)
        assertEquals("s3cr3t", item.fields["password"])
        assertEquals(listOf("ops", "prod"), item.tags)
        assertTrue(item.customFields.any { it.label == "API Key" && it.secret && it.value == "tok_123" })
        assertEquals("Servers", parsed.folders.single().name)

        try {
            PasswordFileImport.read("<!DOCTYPE foo><KeePassFile/>".toByteArray(), "bad.xml", 1_000L)
            fail("Expected ImportFormatException on DTD")
        } catch (_: ImportFormatException) {
            // expected
        }
    }

    @Test
    fun bitwardenRejectsUnboundedArgon2Parameters() {
        val bad = """
            {
              "encrypted": true,
              "passwordProtected": true,
              "salt": "salty",
              "kdfType": 1,
              "kdfIterations": 1000000,
              "kdfMemory": 999999,
              "kdfParallelism": 4,
              "data": "2.AAAA|AAAA|AAAA"
            }
        """.trimIndent()
        try {
            PasswordFileImport.read(bad.toByteArray(), "bad-bw.json", 1_000L)
            fail("Expected ImportFormatException on unbounded Argon2 params")
        } catch (_: ImportFormatException) {
            // expected
        }
    }

    @Test
    fun fileImportersPreserveHotpCounter() {
        val csv = "name,url,username,password,totp\nToken,https://tok.example,alice,pw,otpauth://hotp/Token:alice?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ&counter=7\n"
        val parsed = (PasswordFileImport.read(csv.toByteArray(), "hotp.csv", 1_000L) as FileImportState.Ready).parsed
        val item = parsed.items.single()
        assertTrue(item.isHotp)
        assertEquals(7L, item.totpCounter)
    }

    @Test
    fun keepassXmlImportsTimeOtpAndHmacOtpAttributes() {
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <KeePassFile>
              <Root>
                <Group>
                  <Name>Root</Name>
                  <Entry>
                    <String><Key>Title</Key><Value>TimeEntry</Value></String>
                    <String><Key>TimeOtp-Secret-Base32</Key><Value>JBSWY3DPEHPK3PXP</Value></String>
                    <String><Key>TimeOtp-Period</Key><Value>60</Value></String>
                    <String><Key>TimeOtp-Length</Key><Value>8</Value></String>
                  </Entry>
                  <Entry>
                    <String><Key>Title</Key><Value>HmacEntry</Value></String>
                    <String><Key>HmacOtp-Secret-Base32</Key><Value>GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ</Value></String>
                    <String><Key>HmacOtp-Counter</Key><Value>4</Value></String>
                  </Entry>
                </Group>
              </Root>
            </KeePassFile>
        """.trimIndent()
        val parsed = (PasswordFileImport.read(xml.toByteArray(), "otp.xml", 1_000L) as FileImportState.Ready).parsed
        assertEquals(2, parsed.items.size)
        val totp = parsed.items.first { it.title == "TimeEntry" }
        assertEquals("JBSWY3DPEHPK3PXP", totp.totpSecret)
        assertEquals(60, totp.totpPeriod)
        assertEquals(8, totp.totpDigits)
        assertEquals(null, totp.totpCounter)

        val hotp = parsed.items.first { it.title == "HmacEntry" }
        assertEquals("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", hotp.totpSecret)
        assertEquals(4L, hotp.totpCounter)
    }

    @Test
    fun bitwardenCredentialIdsBecomeBase64Url() {
        assertEquals("ABEiM0RVZneImaq7zN3u_w", ImportPasskeys.bitwardenCredentialId("00112233-4455-6677-8899-AABBCCDDEEFF"))
        assertEquals("-_8B", ImportPasskeys.bitwardenCredentialId("b64.-_8B"))
        assertEquals(null, ImportPasskeys.bitwardenCredentialId("not an id!"))
    }

    @Test
    fun everyPasskeyOfALoginIsImported() {
        val json = """
            {"encrypted": false, "items": [{"type": 1, "name": "GitHub", "login": {
              "username": "alice", "password": "pw", "uris": [{"uri": "https://github.com"}],
              "fido2Credentials": [
                {"rpId": "github.com", "credentialId": "b64.AQID", "userHandle": "dXNlcg", "userName": "alice", "keyValue": "MIIB"},
                {"rpId": "github.com", "credentialId": "b64.BAUG", "userHandle": "dXNlcg", "userName": "bob", "keyValue": "MIIC"}
              ]
            }}]}
        """.trimIndent()
        val items = parse(json).items
        assertEquals(listOf("AQID", "BAUG"), items.map { Passkeys.of(it)!!.credentialId })
        assertEquals("pw", items[0].fields["password"])
        assertEquals(mapOf("username" to "bob", "url" to "https://github.com"), items[1].fields)
    }

    private fun parse(text: String, fileName: String = "export.json") =
        (PasswordFileImport.read(text.toByteArray(), fileName, 1_000L) as FileImportState.Ready).parsed

    @Test
    fun protonPasskeysImportWithTheirPrivateKey() {
        val scalar = ByteArray(32) { (it + 1).toByte() }
        val item = parse(protonLogin(""""passkeys": [
            {"rpId": "example.com", "domain": "login.example.com", "userName": "alice", "credentialId": "+/8B", "userHandle": "dXNlcg==",
             "content": "${protonPasskey("EC2", 1, scalar)}"}]""")).items.single()
        val passkey = Passkeys.of(item)!!
        assertEquals("example.com", passkey.rpId)
        assertEquals("-_8B", passkey.credentialId)
        assertEquals("dXNlcg", passkey.userHandle)
        val key = WebAuthn.PrivateKeys.fromPem(passkey.privateKeyPem) as ECPrivateKey
        assertEquals(BigInteger(1, scalar), key.s)
        assertEquals(256, key.params.order.bitLength())
    }

    @Test
    fun protonEd25519PasskeysAreReadAndUnknownKindsAreCounted() {
        val seed = ByteArray(32) { it.toByte() }
        val pem = ProtonPasskeyContent.privateKeyPem(protonPasskey("OKP", 6, seed))!!
        assertEquals("Ed25519", KeyFactory.getInstance("Ed25519").generatePrivate(PKCS8EncodedKeySpec(der(pem))).algorithm.replace("EdDSA", "Ed25519"))

        val parsed = parse(protonLogin(""""passkeys": [
            {"rpId": "example.com", "credentialId": "AQID", "content": "${protonPasskey("AKP", 1, seed)}"},
            {"rpId": "example.com", "credentialId": "AQID", "content": "not msgpack"}]"""))
        assertEquals(2, parsed.unreadablePasskeys)
        assertEquals(null, Passkeys.of(parsed.items.single()))
    }

    private fun der(pem: String): ByteArray = Base64.getMimeDecoder().decode(pem.lines().filterNot { it.startsWith("-----") }.joinToString(""))

    private fun protonLogin(content: String, vault: String = "") = """
        {"version": "1.33.0", "userId": "u", "vaults": {"v1": {"name": "Personal", $vault "items": [
          {"itemId": "i1", "state": 1, "createTime": 1700000000, "modifyTime": 1700000050, "data": {
            "type": "login", "metadata": {"name": "Example", "note": ""}, "extraFields": [],
            "content": {"itemEmail": "", "itemUsername": "alice", "password": "pw", "totpUri": "", $content}}}
        ]}}}
    """.trimIndent()

    /** A Proton Pass passkey `content` as proton-pass-common writes it (rmp-serde, named fields). */
    private fun protonPasskey(kty: String, curve: Int, secret: ByteArray): String {
        fun tag(t: String, c: Any?) = mapOf("t" to t, "c" to c)
        val key = mapOf(
            "kty" to tag("assign", kty),
            "kid" to emptyList<Any>(),
            "alg" to tag("assign", "ES256"),
            "kops" to emptyList<Any>(),
            "biv" to emptyList<Any>(),
            "par" to listOf(
                listOf(tag("int", -1), tag("int", mapOf("inner" to List(16) { if (it == 0) curve else 0 }))),
                listOf(tag("int", -2), tag("bytes", List(32) { 200 })),
                listOf(tag("int", -4), tag("bytes", secret.map { it.toInt() and 0xff })),
            ),
        )
        val passkey = msgPack(mapOf("key" to key, "cid" to listOf(1, 2, 3), "rid" to "example.com", "uhd" to null, "cnt" to null))
        return Base64.getEncoder().encodeToString(msgPack(mapOf("c" to passkey.map { it.toInt() and 0xff }, "v" to 1)))
    }

    private fun msgPack(value: Any?): ByteArray = when (value) {
        null -> byteArrayOf(0xc0.toByte())
        is Int -> if (value in -32..127) byteArrayOf(value.toByte()) else byteArrayOf(0xcc.toByte(), value.toByte())
        is String -> byteArrayOf((0xa0 or value.length).toByte()) + value.toByteArray()
        is List<*> -> value.fold(byteArrayOf(0xdc.toByte(), (value.size shr 8).toByte(), value.size.toByte())) { acc, v -> acc + msgPack(v) }
        is Map<*, *> -> value.entries.fold(byteArrayOf((0x80 or value.size).toByte())) { acc, (k, v) -> acc + msgPack(k) + msgPack(v) }
        else -> error("Unsupported")
    }

    @Test
    fun protonAutofillUrlsAreImported() {
        val item = parse(protonLogin(""""autofillUrls": [{"url": "https://a.example", "mode": 0}, {"url": "https://b.example", "mode": 1}]""")).items.single()
        assertEquals(listOf("https://a.example", "https://b.example"), item.allUrls)
    }

    @Test
    fun protonWifiSshCustomAndIdentityItemsKeepTheirContents() {
        fun item(type: String, content: String) =
            """{"state": 1, "data": {"type": "$type", "metadata": {"name": "$type", "note": ""}, "extraFields": [], "content": $content}}"""
        val sections = """"sections": [{"sectionName": "S", "sectionFields": [
            {"fieldName": "PIN", "type": "hidden", "data": {"content": "1234"}},
            {"fieldName": "Since", "type": "timestamp", "data": {"timestamp": "2024-05-06T00:00:00.000Z"}}]}]"""
        val items = parse(
            """{"version": "1", "vaults": {"v": {"name": "Personal", "items": [
              ${item("wifi", """{"ssid": "Home", "password": "wpw", "security": 2, $sections}""")},
              ${item("sshKey", """{"privateKey": "PRIV", "publicKey": "PUB", "sections": []}""")},
              ${item("custom", "{$sections}")},
              ${item("identity", """{"fullName": "Alice", "jobTitle": "Engineer", "extraWorkDetails": [{"fieldName": "Desk", "type": "text", "data": {"content": "4B"}}]}""")}
            ]}}}""",
        ).items
        assertEquals(listOf(ItemType.WIFI, ItemType.SERVER, ItemType.NOTE, ItemType.IDENTITY), items.map { it.type })
        assertEquals(mapOf("ssid" to "Home", "password" to "wpw", "security" to "WPA2"), items[0].fields)
        assertEquals("PRIV", items[1].fields["privateKey"])
        assertEquals("PUB", items[1].customFields.single().value)
        assertTrue(items[2].customFields.single { it.label == "PIN" }.secret)
        assertEquals("2024-05-06", items[2].customFields.single { it.label == "Since" }.value)
        assertEquals(mapOf("Job title" to "Engineer", "Desk" to "4B"), items[3].customFields.associate { it.label to it.value })
    }

    @Test
    fun onePasswordRoutersAreWifiAndMembershipsAreNot() {
        val router = onePasswordItem("109", """"sections": [{"fields": [
            {"id": "name", "title": "base station name", "value": {"string": "Router"}},
            {"id": "password", "title": "base station password", "value": {"concealed": "admin"}},
            {"id": "network_name", "title": "network name", "value": {"string": "Home"}},
            {"id": "wireless_password", "title": "wireless network password", "value": {"concealed": "wpw"}}]}]""")
        val membership = onePasswordItem("105", """"sections": [{"fields": [{"id": "membership_no", "title": "member ID", "value": {"string": "42"}}]}]""")
        val items = parseOnePassword(router, membership).items
        assertEquals(ItemType.WIFI, items[0].type)
        assertEquals(mapOf("ssid" to "Home", "password" to "wpw"), items[0].fields)
        assertTrue(items[0].customFields.single { it.label == "base station password" }.secret)
        assertEquals(ItemType.NOTE, items[1].type)
        assertEquals("42", items[1].customFields.single().value)
    }

    private fun onePasswordItem(category: String, details: String, extra: String = "") =
        """{"categoryUuid": "$category", "favIndex": 0, "createdAt": 1700000000, "updatedAt": 1700000100, "state": "active", $extra
            "overview": {"title": "Item $category"}, "details": {$details}}"""

    private fun parseOnePassword(vararg items: String, files: List<Pair<String, ByteArray>> = emptyList()) =
        (PasswordFileImport.read(
            buildZip("export.data" to """{"accounts": [{"vaults": [{"attrs": {"name": "Private"}, "items": [${items.joinToString()}]}]}]}""".toByteArray(), *files.toTypedArray()),
            "vault.1pux",
            1_000L,
        ) as FileImportState.Ready).parsed

    @Test
    fun onePasswordArchivedItemsAreTagged() {
        val archived = onePasswordItem("003", """"notesPlain": "old"""").replace(""""state": "active"""", """"state": "archived"""")
        val items = parseOnePassword(onePasswordItem("003", """"notesPlain": "new""""), archived).items
        assertEquals(listOf(emptyList(), listOf("Archived")), items.map { it.tags })
    }

    @Test
    fun onePasswordDatesEmailsAndOtherTypesAreKept() {
        val item = parseOnePassword(onePasswordItem("004", """"sections": [{"fields": [
            {"id": "birthdate", "title": "birth date", "value": {"date": 641520000}},
            {"id": "sex", "title": "gender", "value": {"gender": "female"}},
            {"id": "email", "title": "email", "value": {"email": {"email_address": "a@example.com", "provider": null}}},
            {"id": "x", "title": "empty", "value": {"monthYear": 0}},
            {"id": "ref", "title": "related", "value": {"reference": "abc"}}]}]""")).items.single()
        assertEquals("a@example.com", item.fields["email"])
        assertEquals(mapOf("birth date" to "1990-05-01", "gender" to "female", "related" to "abc"), item.customFields.associate { it.label to it.value })
    }

    @Test
    fun unreadableAndFurtherOneTimeCodesAreKeptAsHiddenFields() {
        val second = "otpauth://totp/B?secret=KRSXG5CTMVRXEZLU"
        val onePassword = parseOnePassword(onePasswordItem("001", """"sections": [{"fields": [
            {"id": "TOTP_0", "title": "broken", "value": {"totp": "not a secret!"}},
            {"id": "TOTP_1", "title": "code", "value": {"totp": "JBSWY3DPEHPK3PXP"}},
            {"id": "TOTP_2", "title": "second", "value": {"totp": "$second"}}]}]""")).items.single()
        assertEquals("JBSWY3DPEHPK3PXP", onePassword.totpSecret)
        assertEquals(mapOf("broken" to "not a secret!", "second" to second), onePassword.customFields.associate { it.label to it.value })
        assertTrue(onePassword.customFields.all { it.secret })

        val proton = parse(protonLogin(""""urls": []""").replace(""""totpUri": """"", """"totpUri": "not a secret!"""")).items.single()
        assertEquals("not a secret!", proton.customFields.single { it.label == "TOTP" && it.secret }.value)
    }

    @Test
    fun csvPasswordsKeepTheirSpaces() {
        val items = parse("name,url,username,password\nA,https://a.example, alice ,\" pw \"\nB,https://b.example,bob,   \n", "x.csv").items
        assertEquals(" pw ", items[0].fields["password"])
        assertEquals("alice", items[0].fields["username"])
        assertEquals(null, items[1].fields["password"])
    }

    @Test
    fun csvNotesAndCardsKeepMappedCredentials() {
        val items = parse(
            "type,name,url,username,password,note,cardnumber\n" +
                "note,Door,https://door.example,alice,pw,text,\ncard,Visa,https://bank.example,bob,web-pw,,4111111111111111\nnote,LP,http://sn,,,text,\n",
            "x.csv",
        ).items
        assertEquals(listOf(ItemType.NOTE, ItemType.CARD, ItemType.NOTE), items.map { it.type })
        for ((item, user, password, url) in listOf(listOf(items[0], "alice", "pw", "https://door.example"), listOf(items[1], "bob", "web-pw", "https://bank.example"))) {
            item as VaultItem
            assertEquals(user, item.customFields.single { it.label == "Username" }.value)
            assertEquals(password, item.customFields.single { it.label == "Password" && it.secret }.value)
            assertEquals(listOf(url), item.allUrls)
        }
        assertEquals(emptyList<Any>(), items[2].customFields)
    }

    @Test
    fun csvExtraColumnsWithSecretsAreHidden() {
        val item = parse("name,url,username,password,PIN,cvv2,Recovery Codes,apiKey,Department,Shipping\nA,https://a.example,al,pw,1,2,3,4,5,6\n", "x.csv").items.single()
        assertEquals(setOf("PIN", "cvv2", "Recovery Codes", "apiKey"), item.customFields.filter { it.secret }.map { it.label }.toSet())
        assertEquals(setOf("Department", "Shipping"), item.customFields.filterNot { it.secret }.map { it.label }.toSet())
    }

    @Test
    fun nestedFoldersStayNested() {
        val bitwarden = parse(
            """{"encrypted": false, "folders": [{"id": "f", "name": "Work/Clients"}], "items": [{"type": 2, "name": "N", "folderId": "f", "notes": "x"}]}""",
        )
        val lastPass = parse("url,username,password,totp,extra,name,grouping,fav\nhttps://a.example,a,p,,,A,Work\\Clients,0\n", "x.csv")
        val keepassXc = parse("Group,Title,Username,Password,URL,Notes\nRoot/Work/Clients,A,a,p,,\nRoot,B,b,p,,\n", "x.csv")
        val xml = parse(
            "<KeePassFile><Root><Group><Name>DB</Name><Group><Name>Work</Name><Group><Name>Clients</Name>" +
                "<Entry><String><Key>Title</Key><Value>A</Value></String></Entry></Group></Group></Group></Root></KeePassFile>",
            "x.xml",
        )
        val proton = parse(
            protonLogin(""""urls": []""", vault = """"folders": [{"folderId": "c", "parentFolderId": "w", "name": "Clients"}, {"folderId": "w", "parentFolderId": null, "name": "Work"}],""")
                .replace(""""itemId": "i1",""", """"itemId": "i1", "folderId": "c","""),
        )
        for (parsed in listOf(bitwarden, lastPass, keepassXc, xml, proton)) {
            val (work, clients) = parsed.folders
            assertEquals(parsed.sourceLabel, listOf("Work", "Clients"), parsed.folders.map { it.name })
            assertEquals(work.id, clients.parentId)
            assertEquals("Work / Clients", clients.path)
            assertEquals(clients.id, parsed.items.first().folderId)
        }
        assertEquals(null, keepassXc.items[1].folderId)
    }

    @Test
    fun attachmentsMissingFromAnArchiveAreCounted() {
        val details = """"documentAttributes": {"documentId": "gone", "fileName": "a.pdf"}, "sections": [{"fields": [
            {"id": "f", "title": "File", "value": {"file": {"documentId": "here", "fileName": "b.txt"}}}]}]"""
        val onePassword = parseOnePassword(onePasswordItem("006", details), files = listOf("files/here__b.txt" to "x".toByteArray()))
        assertEquals(listOf("b.txt"), onePassword.attachments.map { it.name })
        assertEquals(1, onePassword.missingAttachments)

        val data = protonLogin(""""urls": []""").replace(""""itemId": "i1",""", """"itemId": "i1", "files": ["files/b.txt", "files/gone.pdf"],""")
        val zip = buildZip("Proton Pass/data.json" to data.toByteArray(), "Proton Pass/files/b.txt" to "x".toByteArray())
        val proton = (PasswordFileImport.read(zip, "p.zip", 1_000L) as FileImportState.Ready).parsed
        assertEquals(proton.items.single().id to "b.txt", proton.attachments.single().let { it.itemId to it.name })
        assertEquals(1, proton.missingAttachments)
    }

    private fun buildZip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            for ((name, bytes) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return out.toByteArray()
    }
}
