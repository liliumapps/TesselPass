package com.liliumapps.tesselpass.ui.design

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Help
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.ScreenShare
import androidx.compose.material.icons.automirrored.filled.StickyNote2
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.CurrencyBitcoin
import androidx.compose.material.icons.filled.DataUsage
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.FolderShared
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Gesture
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.ImportContacts
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.LaptopMac
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Monitor
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Percent
import androidx.compose.material.icons.filled.PermMedia
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Pets
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Scanner
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SettingsEthernet
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.filled.VpnLock
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Web
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.Work
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.liliumapps.tesselpass.R
import com.liliumapps.tesselpass.domain.ItemIcon
import com.liliumapps.tesselpass.domain.ItemType
import com.liliumapps.tesselpass.domain.VaultItem
import com.liliumapps.tesselpass.ui.theme.ext

/** The Material icon and its spoken name for each [com.liliumapps.tesselpass.domain.ItemIcons] symbol. */
private val symbols: Map<String, Pair<ImageVector, Int>> = mapOf(
    "network" to (Icons.Filled.Lan to R.string.item_icon_symbol_network),
    "warning" to (Icons.Filled.Warning to R.string.item_icon_symbol_warning),
    "server" to (Icons.Filled.Dns to R.string.item_icon_symbol_server),
    "clipboard" to (Icons.Filled.ContentPaste to R.string.item_icon_symbol_clipboard),
    "communication" to (Icons.Filled.Forum to R.string.item_icon_symbol_communication),
    "blocks" to (Icons.Filled.Widgets to R.string.item_icon_symbol_blocks),
    "text_editor" to (Icons.Filled.EditNote to R.string.item_icon_symbol_text_editor),
    "network_socket" to (Icons.Filled.SettingsEthernet to R.string.item_icon_symbol_network_socket),
    "identity" to (Icons.Filled.Badge to R.string.item_icon_symbol_identity),
    "address_book" to (Icons.Filled.Contacts to R.string.item_icon_symbol_address_book),
    "camera" to (Icons.Filled.PhotoCamera to R.string.item_icon_symbol_camera),
    "wireless" to (Icons.Filled.Wifi to R.string.item_icon_symbol_wireless),
    "keys" to (Icons.Filled.VpnKey to R.string.item_icon_symbol_keys),
    "power" to (Icons.Filled.Bolt to R.string.item_icon_symbol_power),
    "scanner" to (Icons.Filled.Scanner to R.string.item_icon_symbol_scanner),
    "bookmarks" to (Icons.Filled.Bookmarks to R.string.item_icon_symbol_bookmarks),
    "disc" to (Icons.Filled.Album to R.string.item_icon_symbol_disc),
    "monitor" to (Icons.Filled.Monitor to R.string.item_icon_symbol_monitor),
    "email" to (Icons.Filled.Email to R.string.item_icon_symbol_email),
    "settings" to (Icons.Filled.Settings to R.string.item_icon_symbol_settings),
    "checklist" to (Icons.Filled.Checklist to R.string.item_icon_symbol_checklist),
    "document" to (Icons.AutoMirrored.Filled.InsertDriveFile to R.string.item_icon_symbol_document),
    "desktop" to (Icons.Filled.DesktopWindows to R.string.item_icon_symbol_desktop),
    "remote" to (Icons.AutoMirrored.Filled.ScreenShare to R.string.item_icon_symbol_remote),
    "inbox" to (Icons.Filled.Inbox to R.string.item_icon_symbol_inbox),
    "save" to (Icons.Filled.Save to R.string.item_icon_symbol_save),
    "cloud" to (Icons.Filled.Cloud to R.string.item_icon_symbol_cloud),
    "media" to (Icons.Filled.PermMedia to R.string.item_icon_symbol_media),
    "secure_shell" to (Icons.Filled.VpnLock to R.string.item_icon_symbol_secure_shell),
    "terminal" to (Icons.Filled.Terminal to R.string.item_icon_symbol_terminal),
    "printer" to (Icons.Filled.Print to R.string.item_icon_symbol_printer),
    "disk_usage" to (Icons.Filled.DataUsage to R.string.item_icon_symbol_disk_usage),
    "launch" to (Icons.Filled.RocketLaunch to R.string.item_icon_symbol_launch),
    "wrench" to (Icons.Filled.Build to R.string.item_icon_symbol_wrench),
    "internet" to (Icons.Filled.Public to R.string.item_icon_symbol_internet),
    "compressed" to (Icons.Filled.FolderZip to R.string.item_icon_symbol_compressed),
    "percent" to (Icons.Filled.Percent to R.string.item_icon_symbol_percent),
    "file_share" to (Icons.Filled.FolderShared to R.string.item_icon_symbol_file_share),
    "time" to (Icons.Filled.Schedule to R.string.item_icon_symbol_time),
    "search" to (Icons.Filled.Search to R.string.item_icon_symbol_search),
    "graphics" to (Icons.Filled.Gesture to R.string.item_icon_symbol_graphics),
    "memory" to (Icons.Filled.Memory to R.string.item_icon_symbol_memory),
    "trash" to (Icons.Filled.Delete to R.string.item_icon_symbol_trash),
    "sticky_note" to (Icons.AutoMirrored.Filled.StickyNote2 to R.string.item_icon_symbol_sticky_note),
    "cancel" to (Icons.Filled.Cancel to R.string.item_icon_symbol_cancel),
    "help" to (Icons.AutoMirrored.Filled.Help to R.string.item_icon_symbol_help),
    "package" to (Icons.Filled.Inventory2 to R.string.item_icon_symbol_package),
    "folder" to (Icons.Filled.Folder to R.string.item_icon_symbol_folder),
    "folder_open" to (Icons.Filled.FolderOpen to R.string.item_icon_symbol_folder_open),
    "archive" to (Icons.Filled.Archive to R.string.item_icon_symbol_archive),
    "decrypt" to (Icons.Filled.LockOpen to R.string.item_icon_symbol_decrypt),
    "encrypt" to (Icons.Filled.Lock to R.string.item_icon_symbol_encrypt),
    "ok" to (Icons.Filled.CheckCircle to R.string.item_icon_symbol_ok),
    "signature" to (Icons.Filled.Draw to R.string.item_icon_symbol_signature),
    "thumbnail" to (Icons.Filled.Image to R.string.item_icon_symbol_thumbnail),
    "book" to (Icons.Filled.ImportContacts to R.string.item_icon_symbol_book),
    "table" to (Icons.Filled.TableChart to R.string.item_icon_symbol_table),
    "private_key" to (Icons.Filled.Key to R.string.item_icon_symbol_private_key),
    "development" to (Icons.Filled.Code to R.string.item_icon_symbol_development),
    "home" to (Icons.Filled.Home to R.string.item_icon_symbol_home),
    "star" to (Icons.Filled.Star to R.string.item_icon_symbol_star),
    "linux" to (Icons.Filled.Pets to R.string.item_icon_symbol_linux),
    "web_server" to (Icons.Filled.Web to R.string.item_icon_symbol_web_server),
    "macos" to (Icons.Filled.LaptopMac to R.string.item_icon_symbol_macos),
    "wiki" to (Icons.AutoMirrored.Filled.MenuBook to R.string.item_icon_symbol_wiki),
    "money" to (Icons.Filled.Payments to R.string.item_icon_symbol_money),
    "certificate" to (Icons.Filled.Verified to R.string.item_icon_symbol_certificate),
    "mobile" to (Icons.Filled.Smartphone to R.string.item_icon_symbol_mobile),
    "person" to (Icons.Filled.Person to R.string.item_icon_symbol_person),
    "group" to (Icons.Filled.Group to R.string.item_icon_symbol_group),
    "fingerprint" to (Icons.Filled.Fingerprint to R.string.item_icon_symbol_fingerprint),
    "shield" to (Icons.Filled.Shield to R.string.item_icon_symbol_shield),
    "bank" to (Icons.Filled.AccountBalance to R.string.item_icon_symbol_bank),
    "card" to (Icons.Filled.CreditCard to R.string.item_icon_symbol_card),
    "shopping" to (Icons.Filled.ShoppingCart to R.string.item_icon_symbol_shopping),
    "bitcoin" to (Icons.Filled.CurrencyBitcoin to R.string.item_icon_symbol_bitcoin),
    "work" to (Icons.Filled.Work to R.string.item_icon_symbol_work),
    "games" to (Icons.Filled.SportsEsports to R.string.item_icon_symbol_games),
    "music" to (Icons.Filled.MusicNote to R.string.item_icon_symbol_music),
    "movie" to (Icons.Filled.Movie to R.string.item_icon_symbol_movie),
    "favorite" to (Icons.Filled.Favorite to R.string.item_icon_symbol_favorite),
)

fun symbolVector(key: String): ImageVector? = symbols[key]?.first

/** What a screen reader says for symbol [key]. */
@StringRes
fun symbolLabel(key: String): Int? = symbols[key]?.second

/**
 * An item's tile: its chosen [VaultItem.icon] when it has one, otherwise the installed Android
 * app's launcher icon (offline via PackageManager) when linked to an app, otherwise its [Monogram].
 */
@Composable
fun ItemMark(item: VaultItem, size: Dp = 40.dp) = ItemMark(item.title, item.type, item.icon, size, item.androidAppId)

/** [Monogram] for [title] and [type], or the chosen [icon] (or linked app icon) on the same tile. */
@Composable
fun ItemMark(title: String, type: ItemType, icon: ItemIcon?, size: Dp = 40.dp, androidAppId: String? = null) {
    val shape = RoundedCornerShape(size * 0.3f)
    when (icon) {
        is ItemIcon.Symbol -> {
            val vector = symbolVector(icon.key) ?: return Monogram(title, type, size)
            val palette = MaterialTheme.ext.monograms
            val (bg, fg) = palette[Math.floorMod(title.trim().lowercase().hashCode(), palette.size)]
            Box(Modifier.size(size).clip(shape).background(bg), contentAlignment = Alignment.Center) {
                Icon(vector, contentDescription = null, tint = fg, modifier = Modifier.size(size * 0.54f))
            }
        }
        is ItemIcon.Image -> {
            val bitmap = rememberIconBitmap(icon) ?: return Monogram(title, type, size)
            Box(Modifier.size(size).clip(shape).background(MaterialTheme.colorScheme.surfaceContainer), contentAlignment = Alignment.Center) {
                Image(bitmap, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.size(size * 0.66f))
            }
        }
        null -> {
            val appIcon = if (!androidAppId.isNullOrBlank()) rememberInstalledAppIcon(androidAppId) else null
            if (appIcon != null) {
                Box(Modifier.size(size).clip(shape).background(MaterialTheme.colorScheme.surfaceContainer), contentAlignment = Alignment.Center) {
                    Image(appIcon, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(size))
                }
            } else {
                Monogram(title, type, size)
            }
        }
    }
}

private class CachedAppIcon(val bitmap: ImageBitmap?)

private val installedAppIconCache = LruCache<String, CachedAppIcon>(96)

/** Offline lookup of an installed Android app's launcher icon; cached in memory (including misses). */
@Composable
private fun rememberInstalledAppIcon(packageName: String): ImageBitmap? {
    val context = LocalContext.current
    var icon by remember(packageName) { mutableStateOf(installedAppIconCache.get(packageName)) }
    LaunchedEffect(packageName) {
        if (icon != null) return@LaunchedEffect
        // Reading and drawing another app's icon can take several frames; the list keeps scrolling.
        icon = withContext(Dispatchers.IO) {
            val bitmap = runCatching {
                context.packageManager.getApplicationIcon(packageName).toBitmap(width = 96, height = 96).asImageBitmap()
            }.getOrNull()
            CachedAppIcon(bitmap).also { installedAppIconCache.put(packageName, it) }
        }
    }
    return icon?.bitmap
}

/** A custom icon's image, decoded once per icon; null when it isn't a readable image. */
@Composable
fun rememberIconBitmap(icon: ItemIcon.Image): ImageBitmap? =
    remember(icon) {
        if (icon.png.isEmpty()) {
            null
        } else {
            runCatching { BitmapFactory.decodeByteArray(icon.png, 0, icon.png.size)?.asImageBitmap() }.getOrNull()
        }
    }
