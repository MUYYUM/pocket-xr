package com.hayeco.flipspaces

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.hayeco.flipspaces.core.spatial.Wallpaper
import com.hayeco.flipspaces.spatial.SpaceCommand
import com.hayeco.flipspaces.spatial.SpaceSession
import com.hayeco.flipspaces.spatial.SpaceStore
import com.hayeco.flipspaces.spatial.WallpaperLoader
import com.hayeco.flipspaces.ui.FlipSpacesTheme
import com.hayeco.flipspaces.ui.WallpaperScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 1.6.75 (Mike: wallpapers should be far easier to find): the wallpaper picker on its own, opened by the trackpad Menu's
 * Wallpaper tile and by Wallpaper near the top of Pocket XR Settings. What Spatial windows' Wallpaper card did before
 * (1.6.37), moved here whole: the same setting ([SpaceStore.wallpaper]), reaching a running Space at once
 * (SettingsChanged), and your picture copied into the app's files off the main thread.
 */
class WallpaperActivity : ComponentActivity() {
    private var settings by mutableStateOf(Wallpaper.Settings())
    private var message by mutableStateOf<String?>(null)

    /** Your picture's preview and whether it is a panorama; null while none is saved. */
    private var picture by mutableStateOf<Pair<android.graphics.Bitmap, Boolean>?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val store = SpaceStore(this)
        settings = store.wallpaper
        lifecycleScope.launch { picture = withContext(Dispatchers.IO) { WallpaperLoader.pictureThumb(this@WallpaperActivity) } }
        setContent {
            FlipSpacesTheme {
                WallpaperScreen(
                    settings = settings,
                    picture = picture?.first,
                    panorama = picture?.second == true,
                    message = message,
                    onMessageShown = { message = null },
                    onChange = { save(store, it) },
                    onBack = { finish() },
                    onPicture = { uri ->
                        lifecycleScope.launch {
                            val saved = withContext(Dispatchers.IO) { runCatching { WallpaperLoader.savePicture(this@WallpaperActivity, uri) } }
                            saved.onSuccess { (w, h) ->
                                picture = withContext(Dispatchers.IO) { WallpaperLoader.pictureThumb(this@WallpaperActivity) }
                                val pano = Wallpaper.isPanorama(w, h)
                                save(store, settings.copy(scene = Wallpaper.Scene.PICTURE))
                                message = getString(if (pano) R.string.wallpaper_saved_panorama else R.string.wallpaper_saved, w, h)
                                Log.i("FlipSpaces/Space", "wallpaper picture saved: ${w}x$h${if (pano) ", a 360 panorama" else ""}")
                            }.onFailure { e ->
                                message = getString(R.string.wallpaper_not_saved)
                                Log.w("FlipSpaces/Space", "wallpaper picture not saved: ${e.javaClass.simpleName}: ${e.message}")
                            }
                        }
                    },
                )
            }
        }
    }

    /**
     * Read again on each return, as Reset in Spatial windows clears the wallpaper too and this screen may sit under it.
     */
    override fun onResume() {
        super.onResume()
        settings = SpaceStore(this).wallpaper
    }

    private fun save(store: SpaceStore, next: Wallpaper.Settings) {
        settings = next
        store.wallpaper = next
        // A running Space makes its wallpaper again.
        SpaceSession.send(SpaceCommand.SettingsChanged)
    }
}
