package com.liliumapps.tesselpass

import app.keemobile.kotpass.database.KeePassDatabase
import com.liliumapps.tesselpass.data.kdbx.Kdbx
import com.liliumapps.tesselpass.data.kdbx.KdbxKdf
import java.time.Instant

/** Small-KDF databases so the JVM tests stay fast; the format is otherwise production's. */
object KdbxTestSupport {
    const val PASSWORD = "correct horse battery staple"

    val T0: Instant = Instant.parse("2026-01-01T00:00:00Z")

    fun at(seconds: Long): Instant = T0.plusSeconds(seconds)

    fun lightKdf() = KdbxKdf.argon2id(iterations = 1, memoryBytes = 1024L * 1024, parallelism = 1)

    fun newDatabase(password: String = PASSWORD): KeePassDatabase =
        Kdbx.newDatabase(credentials(password), lightKdf(), T0)

    fun credentials(password: String) = Kdbx.credentials(Kdbx.passwordKey(password.toCharArray()))

    /** Save and open again; [now] is the save time, fixed so save-time maintenance is deterministic. */
    fun reopen(database: KeePassDatabase, password: String = PASSWORD, now: Instant = T0): KeePassDatabase {
        val result = Kdbx.open(Kdbx.encode(database, now), credentials(password))
        check(result is Kdbx.OpenResult.Success) { "reopen failed: $result" }
        return result.database
    }
}
