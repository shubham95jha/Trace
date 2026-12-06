package app.trace.android.screenshots

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * The auto-import switch and how far the last scan got, in
 * `shared_prefs/screenshots.xml` (app-private; not in Trace backups, like the
 * lock settings, #73). Off until you turn it on: Trace reads nothing from
 * your photos without that.
 */
class ScreenshotSettings(context: Context) {

    private val prefs = context.getSharedPreferences("screenshots", Context.MODE_PRIVATE)

    val autoImport: Boolean get() = prefs.getBoolean(AUTO, false)

    /** Turns auto-import on, starting with screenshots taken from [nowSec] on. */
    fun enable(nowSec: Long) {
        prefs.edit().putBoolean(AUTO, true).putString(SCAN, ScanState.startingAt(nowSec).encode()).apply()
    }

    fun disable() {
        prefs.edit().putBoolean(AUTO, false).remove(SCAN).apply()
    }

    fun scanState(nowSec: Long): ScanState = ScanState.decode(prefs.getString(SCAN, null)) ?: ScanState.startingAt(nowSec)

    /** commit(), not apply(): written to disk before the next screenshot is looked at. */
    fun saveScanState(state: ScanState) {
        prefs.edit().putString(SCAN, state.encode()).commit()
    }

    private companion object {
        const val AUTO = "autoImport"
        const val SCAN = "scan"
    }
}

/**
 * What Trace may see of your photos.
 * FULL: "Allow all". PARTIAL: Android 14+'s "Select photos": only the ones you
 * chose, so new screenshots stay invisible until you choose them too.
 */
enum class MediaAccess { FULL, PARTIAL, NONE }

fun mediaAccess(context: Context): MediaAccess {
    fun granted(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    return when {
        granted(Manifest.permission.READ_MEDIA_IMAGES) -> MediaAccess.FULL
        Build.VERSION.SDK_INT >= 34 && granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> MediaAccess.PARTIAL
        else -> MediaAccess.NONE
    }
}

/**
 * The permissions to ask for. On Android 14+ both: asking for the
 * "user selected" one too tells Android that Trace understands "Select photos",
 * so it doesn't fall back to a temporary all-photos grant.
 */
fun mediaPermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= 34) {
        arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    } else {
        arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
    }
