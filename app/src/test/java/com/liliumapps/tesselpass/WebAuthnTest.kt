package com.liliumapps.tesselpass

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.liliumapps.tesselpass.credentials.Cbor
import com.liliumapps.tesselpass.credentials.WebAuthn
import java.math.BigInteger
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

class WebAuthnTest {

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
    private fun unhex(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private val createJson = """
        {"rp":{"id":"example.com","name":"Example"},
         "user":{"id":"dXNlci0x","name":"alice@example.com","displayName":"Alice"},
         "challenge":"Y2hhbGxlbmdlLWNoYWxsZW5nZQ",
         "pubKeyCredParams":[{"type":"public-key","alg":-8},{"type":"public-key","alg":-7}],
         "excludeCredentials":[{"type":"public-key","id":"AAEC"}],
         "authenticatorSelection":{"residentKey":"required","userVerification":"required"},
         "extensions":{"credProps":true}}
    """.trimIndent()

    // ---- CBOR ---------------------------------------------------------------------------------

    @Test
    fun cborEncodesIntegersWithTheShortestHead() {
        assertEquals("00", hex(Cbor.encode(0)))
        assertEquals("17", hex(Cbor.encode(23)))
        assertEquals("1818", hex(Cbor.encode(24)))
        assertEquals("18ff", hex(Cbor.encode(255)))
        assertEquals("190100", hex(Cbor.encode(256)))
        assertEquals("1a00010000", hex(Cbor.encode(65536)))
        assertEquals("20", hex(Cbor.encode(-1)))
        assertEquals("37", hex(Cbor.encode(-24)))
        assertEquals("3818", hex(Cbor.encode(-25)))
        assertEquals("390100", hex(Cbor.encode(-257)))
        assertEquals("26", hex(Cbor.encode(WebAuthn.ES256)))
    }

    @Test
    fun cborEncodesStringsBytesArraysAndBooleans() {
        assertEquals("646e6f6e65", hex(Cbor.encode("none")))
        assertEquals("43010203", hex(Cbor.encode(byteArrayOf(1, 2, 3))))
        assertEquals("5820" + "00".repeat(32), hex(Cbor.encode(ByteArray(32))))
        assertEquals("820102", hex(Cbor.encode(listOf(1, 2))))
        assertEquals("f5f4", hex(Cbor.encode(true)) + hex(Cbor.encode(false)))
        assertEquals("a0", hex(Cbor.encode(emptyMap<String, Any>())))
    }

    @Test
    fun cborSortsMapKeysCanonically() {
        // CTAP2 order: shorter encoded keys first, then bytewise (1, 3, -1, -2 and "fmt" < "attStmt" < "authData").
        assertEquals("a40102032620012102", hex(Cbor.encode(mapOf(-2 to 2, -1 to 1, 3 to -7, 1 to 2))))
        val attestation = Cbor.encode(mapOf("authData" to byteArrayOf(9), "attStmt" to emptyMap<String, Any>(), "fmt" to "none"))
        assertEquals("a363666d74646e6f6e656761747453746d74a068617574684461746141" + "09", hex(attestation))
    }

    // ---- Base64url ----------------------------------------------------------------------------

    @Test
    fun base64urlHasNoPaddingAndDecodesAnyForm() {
        val bytes = byteArrayOf(-5, -1, 0x10)
        assertEquals("-_8Q", WebAuthn.b64(bytes))
        assertArrayEquals(bytes, WebAuthn.b64decode("-_8Q"))
        assertArrayEquals(bytes, WebAuthn.b64decode("+/8Q"))
        assertArrayEquals(byteArrayOf(1), WebAuthn.b64decode("AQ=="))
        assertNull(WebAuthn.b64decode(""))
        assertNull(WebAuthn.b64decode("not base64!"))
    }

    // ---- Authenticator data and keys ---------------------------------------------------------

    @Test
    fun authenticatorDataMatchesKeePassXcForSignIn() {
        // KeePassXC's test vector (tests/TestPasskeys.cpp): webauthn.io, UP and UV, counter 0.
        val data = WebAuthn.authenticatorData("webauthn.io", WebAuthn.FLAG_UP or WebAuthn.FLAG_UV)
        assertEquals("dKbqkhPJnC90siSSsyDPQCYqlMGpUKA5fyklC2CEHvAFAAAAAA", WebAuthn.b64(data))
    }

    @Test
    fun registrationAuthenticatorDataLayout() {
        val keyPair = WebAuthn.generateKeyPair()
        val credentialId = ByteArray(32) { it.toByte() }
        val cose = WebAuthn.coseKey(keyPair.public as ECPublicKey)
        val data = WebAuthn.authenticatorData(
            "example.com",
            WebAuthn.FLAG_UP or WebAuthn.FLAG_UV or WebAuthn.FLAG_BE or WebAuthn.FLAG_BS,
            attestedCredentialData = WebAuthn.attestedCredentialData(credentialId, cose),
        )
        assertArrayEquals(WebAuthn.sha256("example.com".toByteArray()), data.copyOfRange(0, 32))
        assertEquals(0x5d, data[32].toInt() and 0xff) // UP | UV | BE | BS | AT
        assertArrayEquals(ByteArray(4), data.copyOfRange(33, 37))
        assertEquals("d2a9b18b337a4dba8c834e9a9db707d3", hex(data.copyOfRange(37, 53)))
        assertEquals("0020", hex(data.copyOfRange(53, 55)))
        assertArrayEquals(credentialId, data.copyOfRange(55, 87))
        assertArrayEquals(cose, data.copyOfRange(87, data.size))
    }

    @Test
    fun coseKeyIsEc2P256WithBothCoordinates() {
        val key = WebAuthn.generateKeyPair().public as ECPublicKey
        val cose = WebAuthn.coseKey(key)
        assertEquals(77, cose.size)
        assertEquals("a5010203262001215820", hex(cose.copyOfRange(0, 10)))
        assertEquals(BigInteger(1, cose.copyOfRange(10, 42)), key.w.affineX)
        assertEquals("225820", hex(cose.copyOfRange(42, 45)))
        assertEquals(BigInteger(1, cose.copyOfRange(45, 77)), key.w.affineY)
    }

    @Test
    fun clientDataJsonFollowsTheSpecOrder() {
        val json = String(WebAuthn.clientDataJson("webauthn.get", "abc", "https://example.com"))
        assertEquals("""{"type":"webauthn.get","challenge":"abc","origin":"https://example.com","crossOrigin":false}""", json)
        val app = String(WebAuthn.clientDataJson("webauthn.create", "abc", "android:apk-key-hash:xyz", "com.example.app"))
        assertTrue(app.endsWith(""","androidPackageName":"com.example.app"}"""))
    }

    // ---- Requests -----------------------------------------------------------------------------

    @Test
    fun creationOptionsAreParsed() {
        val options = WebAuthn.parseCreate(createJson)
        assertEquals("example.com", options.rpId)
        assertEquals("Example", options.rpName)
        assertEquals("dXNlci0x", options.userId)
        assertEquals("alice@example.com", options.userName)
        assertEquals(listOf(-8, -7), options.algorithms)
        assertTrue(options.allowsEs256)
        assertEquals(1, options.excludeCredentials.size)
        assertEquals("required", options.residentKey)
        assertEquals("required", options.userVerification)
        assertTrue(options.credProps)
    }

    @Test
    fun es256IsRequiredUnlessNoAlgorithmIsListed() {
        val rsaOnly = WebAuthn.parseCreate(createJson.replace("""{"type":"public-key","alg":-8},{"type":"public-key","alg":-7}""", """{"type":"public-key","alg":-257}"""))
        assertFalse(rsaOnly.allowsEs256)
        val refused = runCatching { WebAuthn.checkCreate(rsaOnly) { false } }.exceptionOrNull() as WebAuthn.Refused
        assertEquals(WebAuthn.Reason.NOT_SUPPORTED, refused.reason)
        assertTrue(WebAuthn.parseCreate(createJson.replace(""""pubKeyCredParams":[{"type":"public-key","alg":-8},{"type":"public-key","alg":-7}],""", "")).allowsEs256)
    }

    @Test
    fun excludedCredentialsAreRefusedAsInvalidState() {
        val options = WebAuthn.parseCreate(createJson)
        val refused = runCatching { WebAuthn.checkCreate(options) { it.contentEquals(byteArrayOf(0, 1, 2)) } }.exceptionOrNull() as WebAuthn.Refused
        assertEquals(WebAuthn.Reason.EXCLUDED, refused.reason)
        WebAuthn.checkCreate(options) { false }
    }

    @Test
    fun malformedRequestsAreRefused() {
        val noUser = runCatching { WebAuthn.parseCreate("""{"rp":{"id":"a.com"},"challenge":"AAAA"}""") }.exceptionOrNull()
        assertEquals(WebAuthn.Reason.INVALID, (noUser as WebAuthn.Refused).reason)
        val longUser = runCatching {
            WebAuthn.parseCreate(createJson.replace("dXNlci0x", WebAuthn.b64(ByteArray(65))))
        }.exceptionOrNull()
        assertEquals(WebAuthn.Reason.INVALID, (longUser as WebAuthn.Refused).reason)
    }

    // ---- Responses ----------------------------------------------------------------------------

    @Test
    fun registrationResponseHasTheShapeCredentialManagerExpects() {
        val options = WebAuthn.parseCreate(createJson)
        val registration = WebAuthn.register(options, "example.com", "https://example.com", null, null)
        val json = JSONObject(registration.responseJson)
        val id = WebAuthn.b64(registration.credentialId)
        assertEquals(32, registration.credentialId.size)
        assertEquals(id, json.getString("id"))
        assertEquals(id, json.getString("rawId"))
        assertEquals("public-key", json.getString("type"))
        assertEquals("platform", json.getString("authenticatorAttachment"))
        assertTrue(json.getJSONObject("clientExtensionResults").getJSONObject("credProps").getBoolean("rk"))
        val response = json.getJSONObject("response")
        assertEquals(-7, response.getInt("publicKeyAlgorithm"))
        assertEquals("internal", response.getJSONArray("transports").getString(0))
        val clientData = JSONObject(String(WebAuthn.b64decode(response.getString("clientDataJSON"))!!))
        assertEquals("webauthn.create", clientData.getString("type"))
        assertEquals(options.challenge, clientData.getString("challenge"))
        assertEquals("https://example.com", clientData.getString("origin"))

        // The attestation object is {fmt: none, attStmt: {}, authData} around the same authenticator data.
        val authData = WebAuthn.b64decode(response.getString("authenticatorData"))!!
        val attestation = WebAuthn.b64decode(response.getString("attestationObject"))!!
        assertEquals("a363666d74646e6f6e656761747453746d74a068617574684461746158", hex(attestation.copyOfRange(0, 29)))
        assertEquals(authData.size, attestation[29].toInt() and 0xff)
        assertArrayEquals(authData, attestation.copyOfRange(30, attestation.size))
        assertArrayEquals(registration.credentialId, authData.copyOfRange(55, 87))

        // The SPKI public key is the one in the COSE key, and the stored PEM is its private half.
        val publicKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(WebAuthn.b64decode(response.getString("publicKey")))) as ECPublicKey
        assertArrayEquals(WebAuthn.coseKey(publicKey), authData.copyOfRange(87, authData.size))
        assertTrue(registration.privateKeyPem.startsWith("-----BEGIN PRIVATE KEY-----\n"))
        assertTrue(registration.privateKeyPem.endsWith("\n-----END PRIVATE KEY-----\n"))
        assertTrue(registration.privateKeyPem.lines().all { it.length <= 64 })
        val data = "data".toByteArray()
        assertTrue(verify(publicKey, data, WebAuthn.PrivateKeys.sign(WebAuthn.PrivateKeys.fromPem(registration.privateKeyPem)!!, data)))
    }

    @Test
    fun aBrowsersClientDataHashIncludesPlaceholderClientDataJson() {
        val registration = WebAuthn.register(WebAuthn.parseCreate(createJson), "example.com", "https://example.com", null, ByteArray(32))
        assertEquals(WebAuthn.CLIENT_DATA_PLACEHOLDER, JSONObject(registration.responseJson).getJSONObject("response").getString("clientDataJSON"))
    }

    @Test
    fun assertionSignatureVerifiesWithThePublicKey() {
        val registration = WebAuthn.register(WebAuthn.parseCreate(createJson), "example.com", "https://example.com", null, null)
        val publicKey = KeyFactory.getInstance("EC").generatePublic(
            X509EncodedKeySpec(WebAuthn.b64decode(JSONObject(registration.responseJson).getJSONObject("response").getString("publicKey"))),
        )
        val options = WebAuthn.parseGet("""{"rpId":"example.com","challenge":"c2lnbi1pbi1jaGFsbGVuZ2U","allowCredentials":[]}""")
        val json = JSONObject(
            WebAuthn.assert(options, "example.com", "https://example.com", null, null, registration.credentialId, "user-1".toByteArray(), registration.privateKeyPem),
        )
        assertEquals(WebAuthn.b64(registration.credentialId), json.getString("id"))
        assertEquals(WebAuthn.b64(registration.credentialId), json.getString("rawId"))
        assertEquals("public-key", json.getString("type"))
        assertEquals("platform", json.getString("authenticatorAttachment"))
        assertEquals(0, json.getJSONObject("clientExtensionResults").length())
        val response = json.getJSONObject("response")
        assertEquals("dXNlci0x", response.getString("userHandle"))
        val authData = WebAuthn.b64decode(response.getString("authenticatorData"))!!
        assertEquals(37, authData.size)
        assertEquals(0x1d, authData[32].toInt() and 0xff) // UP | UV | BE | BS
        val clientData = WebAuthn.b64decode(response.getString("clientDataJSON"))!!
        assertEquals("webauthn.get", JSONObject(String(clientData)).getString("type"))
        val signature = WebAuthn.b64decode(response.getString("signature"))!!
        assertEquals(0x30, signature[0].toInt()) // DER SEQUENCE
        assertTrue(verify(publicKey, authData + WebAuthn.sha256(clientData), signature))
    }

    @Test
    fun aBrowsersClientDataHashIsSignedAsGiven() {
        val registration = WebAuthn.register(WebAuthn.parseCreate(createJson), "example.com", "https://example.com", null, null)
        val publicKey = KeyFactory.getInstance("EC").generatePublic(
            X509EncodedKeySpec(WebAuthn.b64decode(JSONObject(registration.responseJson).getJSONObject("response").getString("publicKey"))),
        )
        val hash = WebAuthn.sha256("browser client data".toByteArray())
        val options = WebAuthn.parseGet("""{"rpId":"example.com","challenge":"AAAAAAAAAAAAAAAAAAAAAA"}""")
        val response = JSONObject(
            WebAuthn.assert(options, "example.com", "https://example.com", null, hash, registration.credentialId, byteArrayOf(1), registration.privateKeyPem, backupEligible = false, backupState = false),
        ).getJSONObject("response")
        assertEquals(WebAuthn.CLIENT_DATA_PLACEHOLDER, response.getString("clientDataJSON"))
        val authData = WebAuthn.b64decode(response.getString("authenticatorData"))!!
        assertEquals(0x05, authData[32].toInt() and 0xff)
        assertTrue(verify(publicKey, authData + hash, WebAuthn.b64decode(response.getString("signature"))!!))
    }

    @Test
    fun jsonNullValuesDoNotBecomeLiteralNullStrings() {
        val options = WebAuthn.parseCreate(
            """{"rp":{"id":null,"name":"Example"},"user":{"id":"dXNlci0x","name":null,"displayName":null},"challenge":"Y2hhbGxlbmdl","authenticatorSelection":{"residentKey":null,"userVerification":null}}""",
        )
        assertNull(options.rpId)
        assertEquals("", options.userName)
        assertEquals("", options.userDisplayName)
        assertNull(options.residentKey)
        assertEquals("preferred", options.userVerification)

        val get = WebAuthn.parseGet("""{"rpId":null,"challenge":"Y2hhbGxlbmdl","userVerification":null}""")
        assertNull(get.rpId)
        assertEquals("preferred", get.userVerification)
    }

    @Test
    fun nonEmptyInvalidPubKeyCredParamsAndAllowCredentialsFailClosed() {
        val noPublicKey = WebAuthn.parseCreate(
            """{"rp":{"id":"example.com","name":"Ex"},"user":{"id":"dXNlci0x","name":"a"},"challenge":"Y2hhbGxlbmdl","pubKeyCredParams":[{"type":"other","alg":-7}]}""",
        )
        assertFalse(noPublicKey.allowsEs256)

        val invalidAllow = WebAuthn.parseGet("""{"rpId":"example.com","challenge":"Y2hhbGxlbmdl","allowCredentials":[{"type":"other","id":"AAEC"}]}""")
        assertTrue(invalidAllow.hasAllowCredentials)
        assertTrue(invalidAllow.allowCredentials.isEmpty())
    }

    @Test
    fun backupStateNeverSetWhenBackupEligibleIsFalseAndUvHonoursFlag() {
        val registration = WebAuthn.register(WebAuthn.parseCreate(createJson), "example.com", "https://example.com", null, null, userVerified = false)
        val regAuthData = WebAuthn.b64decode(JSONObject(registration.responseJson).getJSONObject("response").getString("authenticatorData"))!!
        assertEquals(0, regAuthData[32].toInt() and WebAuthn.FLAG_UV)

        val options = WebAuthn.parseGet("""{"rpId":"example.com","challenge":"AAAAAAAAAAAAAAAAAAAAAA"}""")
        val resp = JSONObject(
            WebAuthn.assert(options, "example.com", "https://example.com", null, null, registration.credentialId, ByteArray(0), registration.privateKeyPem, backupEligible = false, backupState = true, userVerified = false),
        ).getJSONObject("response")
        val authData = WebAuthn.b64decode(resp.getString("authenticatorData"))!!
        // UP=1, UV=0, BE=0, BS=0 -> 0x01
        assertEquals(WebAuthn.FLAG_UP, authData[32].toInt() and 0xff)
        assertFalse(resp.has("userHandle"))
    }

    @Test
    fun ec384KeysSignWithSha384() {
        val kp = java.security.KeyPairGenerator.getInstance("EC").apply {
            initialize(java.security.spec.ECGenParameterSpec("secp384r1"))
        }.generateKeyPair()
        val data = "hello-es384".toByteArray()
        val sig = WebAuthn.PrivateKeys.sign(kp.private, data)
        val ok = Signature.getInstance("SHA384withECDSA").run { initVerify(kp.public); update(data); verify(sig) }
        assertTrue(ok)
    }

    @Test
    fun keePassXcPrivateKeysSign() {
        // KeePassXC's ES256 fixture (tests/TestPasskeys.cpp), written without line breaks.
        val pem = "-----BEGIN PRIVATE KEY-----" +
            "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQg5DX2R6I37nMSZqCp" +
            "XfHlE3UeitkGGE03FqGsdfxIBoOhRANCAAQG7K80W2KRYW0ZWQOmUCrKMcSVqGnl" +
            "8Ifl1LgyzQiF3eLuf+kPDukdB4NKAwnbQiSxC9Ml/xgy4VOZtx1CBOeD" +
            "-----END PRIVATE KEY-----"
        val key = WebAuthn.PrivateKeys.fromPem(pem) as ECPrivateKey
        // The public point is the last 64 bytes of the PKCS#8 structure (after 0x04).
        val der = Base64.getDecoder().decode(pem.removePrefix("-----BEGIN PRIVATE KEY-----").removeSuffix("-----END PRIVATE KEY-----"))
        val point = ECPoint(BigInteger(1, der.copyOfRange(der.size - 64, der.size - 32)), BigInteger(1, der.copyOfRange(der.size - 32, der.size)))
        val publicKey = KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point, key.params))
        val data = unhex("0102030405")
        assertTrue(verify(publicKey, data, WebAuthn.PrivateKeys.sign(key, data)))
        assertNull(WebAuthn.PrivateKeys.fromPem("-----BEGIN RSA PRIVATE KEY-----\nAAAA\n-----END RSA PRIVATE KEY-----"))
    }

    private fun verify(key: PublicKey, data: ByteArray, signature: ByteArray): Boolean =
        Signature.getInstance("SHA256withECDSA").run { initVerify(key); update(data); verify(signature) }
}
