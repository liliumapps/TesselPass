package com.liliumapps.tesselpass

import app.keemobile.kotpass.database.KeePassDatabase
import com.liliumapps.tesselpass.data.kdbx.Kdbx
import com.liliumapps.tesselpass.data.kdbx.KdbxKdf
import com.liliumapps.tesselpass.data.kdbx.VaultDocument
import com.liliumapps.tesselpass.domain.CustomField
import com.liliumapps.tesselpass.domain.Folder
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.VaultItem
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.time.Duration
import java.time.Instant
import kotlin.random.Random

/**
 * Writes a sample vault of made-up items for trying the app by hand: run
 * `./gradlew :app:generateSampleVault` (see app/build.gradle.kts). Skipped in ordinary test runs.
 *
 * Every value is invented (sites use `.example` domains, cards are the networks' published test
 * numbers). The mix covers what the app reacts to: weak, reused, old and short passwords,
 * password history, expired and soon-expiring items, duplicates to merge, one-time codes,
 * folders, tags, favourites and a few items in the trash.
 */
class SampleVaultGenerator {

    private val out = System.getProperty("sampleVault.out")
    private val password = System.getProperty("sampleVault.password") ?: "asdfghjkl@123"
    private val count = System.getProperty("sampleVault.count")?.toIntOrNull() ?: 100
    private val random = Random(System.getProperty("sampleVault.seed")?.toIntOrNull() ?: 7)

    private val now = Instant.now()
    private fun daysAgo(days: Long): Instant = now.minus(Duration.ofDays(days))
    private fun inDays(days: Long): Long = now.plus(Duration.ofDays(days)).toEpochMilli()

    private val sites = listOf(
        "Nimbus Mail", "Pixelforge", "Quillnote", "Harbor Bank", "Trailhead", "Lumen Cloud", "Saffron Eats",
        "Orbit Chat", "Copperline", "Fernway Travel", "Basil Market", "Northwind Games", "Velvet Music",
        "Atlas Maps", "Driftwood Books", "Cobalt Code", "Juniper Health", "Marble Photos", "Tangerine Shop",
        "Echo Forum", "Glacier Drive", "Kestrel Air", "Meadow Insurance", "Pebble Pay", "Sable News",
        "Thistle Learning", "Umber Video", "Willow Home", "Zephyr Fitness", "Indigo Jobs",
    )
    private val first = listOf("Anna", "Ravi", "Mei", "Lukas", "Sofia", "Omar", "Priya", "Jonas", "Elena", "Kofi")
    private val last = listOf("Rao", "Novak", "Silva", "Chen", "Okafor", "Moreau", "Kowalski", "Haddad", "Ito", "Berg")
    private val words = listOf("tundra", "walrus", "opal", "quiver", "mango", "basalt", "lantern", "fjord", "cobalt", "ember", "violet", "comet")

    private fun slug(name: String) = name.lowercase().replace(" ", "")
    private fun pick(list: List<String>) = list[random.nextInt(list.size)]
    private fun strong() = (1..4).joinToString("-") { pick(words).replaceFirstChar(Char::uppercase) } + random.nextInt(10, 99)
    private fun weak() = pick(listOf("password1", "qwerty", "letmein", "12345678", "sunshine", "iloveyou"))
    private fun digits(n: Int) = (1..n).joinToString("") { random.nextInt(10).toString() }
    private fun base32(n: Int) = (1..n).map { "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"[random.nextInt(32)] }.joinToString("")

    @Test
    fun generate() {
        assumeTrue("Set -DsampleVault.out (./gradlew :app:generateSampleVault)", !out.isNullOrBlank())
        val folders = listOf("Personal", "Work", "Finance", "Travel", "Shopping").mapIndexed { i, name -> Folder(name = name, colorIndex = i, sortOrder = i) }
        val (personal, work, finance, travel, shopping) = folders

        val kdf = KdbxKdf.argon2id(iterations = 3)
        var db: KeePassDatabase = Kdbx.newDatabase(Kdbx.credentials(Kdbx.passwordKey(password.toCharArray())), kdf, daysAgo(800))
        db = Kdbx.withDatabaseName(db, "Sample vault", daysAgo(800))
        folders.forEach { db = VaultDocument.upsertFolder(db, it, daysAgo(800)) }

        val items = mutableListOf<Pair<VaultItem, Instant>>()
        fun add(item: VaultItem, at: Instant = daysAgo(random.nextLong(1, 120))) {
            items += item.copy(createdAt = at.toEpochMilli(), updatedAt = at.toEpochMilli()) to at
        }

        // Logins: the bulk of a real vault.
        val reused = "Summer2024!"
        sites.forEachIndexed { i, site ->
            val person = pick(first).lowercase()
            val secret = when {
                i % 7 == 0 -> weak()
                i % 5 == 0 -> reused
                i % 11 == 0 -> "abc12"
                else -> strong()
            }
            add(
                VaultItem(
                    type = ItemType.LOGIN,
                    title = site,
                    folderId = listOf(personal, work, shopping, null)[i % 4]?.id,
                    favorite = i % 6 == 0,
                    fields = mapOf("username" to "$person@${slug(site)}.example", "password" to secret, "url" to "https://www.${slug(site)}.example/login"),
                    totpSecret = if (i % 3 == 0) base32(32) else null,
                    tags = listOfNotNull(if (i % 4 == 1) "work" else null, if (i % 5 == 2) "2fa" else null, if (i % 8 == 3) "family" else null),
                    notes = if (i % 9 == 0) "Security question: first pet's name is in the notebook." else "",
                    // A few expired, a few expiring soon, most never.
                    expiresAt = when (i % 10) {
                        3 -> inDays(-5)
                        4 -> inDays(random.nextLong(3, 25))
                        else -> null
                    },
                ),
                // Some passwords not changed in over a year.
                at = if (i % 4 == 2) daysAgo(random.nextLong(200, 700)) else daysAgo(random.nextLong(1, 150)),
            )
        }
        // Duplicates: the same accounts saved again, as after an import.
        listOf(1, 2, 8).forEach { i ->
            val (original, _) = items[i]
            add(
                original.copy(
                    id = java.util.UUID.randomUUID().toString(),
                    title = original.title.lowercase(),
                    fields = original.fields + ("url" to "${slug(original.title)}.example") + ("password" to strong()),
                    tags = listOf("imported"),
                    notes = "Imported from the old browser.",
                    favorite = false,
                    totpSecret = null,
                ),
                daysAgo(3),
            )
        }

        // Payment cards (published test numbers).
        listOf("4111 1111 1111 1111" to "Visa", "5555 5555 5555 4444" to "Mastercard", "3782 822463 10005" to "American Express", "6011 1111 1111 1117" to "Discover")
            .forEachIndexed { i, (number, brand) ->
                add(
                    VaultItem(
                        type = ItemType.CARD,
                        title = "${listOf("Harbor", "Pebble", "Copperline", "Meadow")[i]} $brand",
                        folderId = finance.id,
                        fields = mapOf("cardholder" to "${pick(first)} ${pick(last)}".uppercase(), "number" to number, "brand" to brand, "expiry" to "0${i + 3}/${28 + i}", "cvv" to digits(if (brand == "American Express") 4 else 3), "pin" to digits(4)),
                        expiresAt = if (i == 1) inDays(18) else null,
                        favorite = i == 0,
                    ),
                )
            }

        // Identities.
        repeat(4) { i ->
            val name = "${first[i]} ${last[i]}"
            add(
                VaultItem(
                    type = ItemType.IDENTITY,
                    title = if (i == 0) "Passport" else "$name ID",
                    folderId = travel.id,
                    fields = mapOf("fullName" to name, "email" to "${first[i].lowercase()}@mail.example", "phone" to "+1 555 01${digits(2)}", "address" to "${random.nextInt(1, 99)} Example Street\nSpringfield", "passport" to "X${digits(7)}", "ssn" to digits(9)),
                    customFields = if (i == 0) listOf(CustomField("Date of birth", "1990-0${i + 1}-1${i}")) else emptyList(),
                    expiresAt = if (i == 0) inDays(27) else null,
                ),
            )
        }

        // Wi-Fi, servers, databases, API keys, bank accounts, crypto wallets, notes.
        listOf("Home", "Office", "Cabin", "Parents").forEach { place ->
            add(VaultItem(type = ItemType.WIFI, title = "$place Wi-Fi", folderId = personal.id, fields = mapOf("ssid" to "${place}Net-${digits(2)}", "password" to strong(), "security" to "WPA2"), tags = listOf("home")))
        }
        repeat(5) { i ->
            add(VaultItem(type = ItemType.SERVER, title = "srv-${listOf("web", "db", "cache", "ci", "vpn")[i]}-0${i + 1}", folderId = work.id, fields = mapOf("host" to "10.0.${i}.${10 + i}", "port" to "22", "username" to "deploy", "password" to strong()), tags = listOf("work", "infra")))
        }
        repeat(4) { i ->
            add(VaultItem(type = ItemType.DATABASE, title = "${listOf("Orders", "Analytics", "Billing", "Auth")[i]} DB", folderId = work.id, fields = mapOf("engine" to listOf("PostgreSQL", "MySQL", "MongoDB", "Redis")[i], "host" to "db$i.internal.example", "port" to listOf("5432", "3306", "27017", "6379")[i], "database" to "app", "username" to "app_user", "password" to if (i == 2) reused else strong()), tags = listOf("work")))
        }
        repeat(5) { i ->
            add(VaultItem(type = ItemType.API_KEY, title = "${listOf("Maps", "Payments", "Email", "Storage", "Search")[i]} API", folderId = work.id, fields = mapOf("service" to listOf("Atlas Maps", "Pebble Pay", "Nimbus Mail", "Glacier Drive", "Sable News")[i], "key" to "sk_test_${base32(24).lowercase()}", "endpoint" to "https://api.${slug(sites[i])}.example"), expiresAt = if (i == 3) inDays(9) else null, tags = listOf("work", "api")))
        }
        repeat(4) { i ->
            add(VaultItem(type = ItemType.BANK, title = "${listOf("Harbor Bank", "Copperline Credit Union", "Meadow Savings", "Kestrel Bank")[i]} account", folderId = finance.id, fields = mapOf("bank" to listOf("Harbor Bank", "Copperline Credit Union", "Meadow Savings", "Kestrel Bank")[i], "holder" to "${pick(first)} ${pick(last)}", "account" to digits(10), "routing" to "HRBK0${digits(6)}", "iban" to "GB82WEST12345698765432")))
        }
        repeat(3) { i ->
            add(VaultItem(type = ItemType.CRYPTO, title = "${listOf("Bitcoin", "Ethereum", "Solana")[i]} wallet", folderId = finance.id, fields = mapOf("coin" to listOf("BTC", "ETH", "SOL")[i], "address" to "0x${base32(32).lowercase()}", "seed" to (1..12).joinToString(" ") { pick(words) }, "password" to strong())))
        }
        while (items.size < count) {
            val n = items.size
            add(VaultItem(type = ItemType.NOTE, title = listOf("Locker code", "Alarm system", "Router admin", "Gift card codes", "Recovery codes", "Insurance policy", "Garage door", "Bike lock")[n % 8] + " ${n / 8 + 1}", notes = "Made-up sample note ${n}.\nCode: ${digits(6)}", tags = if (n % 2 == 0) listOf("home") else emptyList()))
        }

        items.take(count).forEach { (item, at) -> db = VaultDocument.upsertItem(db, item, at) }

        // Password history: change a few passwords so there's something to restore.
        items.take(count).filter { it.first.type == ItemType.LOGIN }.take(8).forEach { (item, _) ->
            val changedAt = daysAgo(random.nextLong(1, 20))
            val newer = item.copy(fields = item.fields + ("password" to strong()), updatedAt = changedAt.toEpochMilli(), passwordUpdatedAt = changedAt.toEpochMilli())
            db = VaultDocument.upsertItem(db, newer, changedAt)
        }

        // A few in the trash.
        items.take(count).filter { it.first.type == ItemType.NOTE }.takeLast(3).forEach { (item, _) ->
            db = VaultDocument.moveToTrash(db, item.id, daysAgo(2))
        }

        val file = File(out!!)
        file.parentFile?.mkdirs()
        file.writeBytes(Kdbx.encode(db, now))
        // Check it opens with the password, as the app will.
        val reopened = Kdbx.open(file.readBytes(), Kdbx.credentials(Kdbx.passwordKey(password.toCharArray())))
        check(reopened is Kdbx.OpenResult.Success) { "The sample vault doesn't open: $reopened" }
        println("Sample vault: ${file.absolutePath} (${VaultDocument.project(reopened.database).items.size} items)")
    }
}
