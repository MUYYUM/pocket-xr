package com.hayeco.flipspaces.ui

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.hayeco.flipspaces.R
import com.hayeco.flipspaces.core.spatial.Wallpaper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * 1.6.75 (Mike: wallpapers should be far easier to find, and the picker should feel obvious): a full screen of its own,
 * reached from the trackpad Menu's Wallpaper tile and near the top of Pocket XR Settings. It replaces Spatial windows'
 * Wallpaper card (1.6.37), whose row of small tiles scrolled sideways and cut names off.
 *
 * Top down: a back arrow and the title, one line on what a wallpaper is, then two columns of large 16:9 previews, each
 * scene painted by the same code that paints the glasses' (so what you choose is what you get), the chosen one in the
 * accent's rim with a tick. Your own picture and your own 360 panorama are tiles in the same grid; each opens the photo
 * picker until it has a picture. Under the grid: brightness, and for your picture its width and turn, as before. The
 * setting and its keys are unchanged ([com.hayeco.flipspaces.spatial.SpaceStore.wallpaper]).
 *
 * Unreleased (users: the wallpapers look low quality and bland): each scene's preview is a picture made on a PC by its
 * own shader (tools/wallpaper-preview), and two switches go under brightness: Motion, and Darken the lenses.
 */
@Composable
fun WallpaperScreen(
    settings: Wallpaper.Settings,
    /** Your picture's preview, or null while none is saved. Changes when another is chosen. */
    picture: Bitmap?,
    /** Your picture is a 360 panorama. */
    panorama: Boolean,
    message: String?,
    onMessageShown: () -> Unit,
    onChange: (Wallpaper.Settings) -> Unit,
    onPicture: (android.net.Uri) -> Unit,
    onBack: () -> Unit = {},
) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) {
        if (message != null) {
            snackbar.showSnackbar(message)
            onMessageShown()
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let(onPicture) }
    fun choosePicture() = pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    // There is one picture of your own; whether it is a panorama decides which of its two tiles shows it.
    val pictureChosen = settings.scene == Wallpaper.Scene.PICTURE && picture != null
    Scaffold(
        topBar = {
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 4.dp, end = 16.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.tour_back), modifier = Modifier.size(24.dp))
                }
                Text(stringResource(R.string.wallpaper_title), style = MaterialTheme.typography.titleLarge)
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(span = { GridItemSpan(2) }) {
                Text(
                    stringResource(R.string.find_wallpaper_intro),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }
            Wallpaper.Scene.SHOWN.filter { it != Wallpaper.Scene.PICTURE }.forEach { scene ->
                item {
                    SceneTile(stringResource(sceneName(scene)), settings.scene == scene, onClick = { onChange(settings.copy(scene = scene)) }) {
                        if (scene.painted) ScenePreview(scene) else RoomPreview()
                    }
                }
            }
            // Your own picture and your own panorama: the same one picture slot, shown on the tile its shape belongs to.
            for (pano in listOf(false, true)) {
                item {
                    val mine = picture?.takeIf { panorama == pano }
                    SceneTile(
                        stringResource(if (pano) R.string.find_own_panorama else R.string.find_own_picture),
                        pictureChosen && panorama == pano,
                        onClick = { if (mine != null) onChange(settings.copy(scene = Wallpaper.Scene.PICTURE)) else choosePicture() },
                    ) {
                        if (mine != null) {
                            Image(mine.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        } else {
                            AddPhoto(pano)
                        }
                    }
                }
            }
            item(span = { GridItemSpan(2) }) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    AnimatedVisibility(settings.on) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(stringResource(R.string.wallpaper_brightness, settings.brightness), style = MaterialTheme.typography.bodyMedium)
                            Slider(
                                value = settings.brightness.toFloat(),
                                onValueChange = { onChange(settings.copy(brightness = Wallpaper.brightness((it / 5f).roundToInt() * 5))) },
                                // Smooth to drag (no tick marks); the value is rounded to 5 %.
                                valueRange = Wallpaper.MIN_BRIGHTNESS.toFloat()..Wallpaper.MAX_BRIGHTNESS.toFloat(),
                            )
                            SwitchRow(stringResource(R.string.wallpaper_darken), stringResource(R.string.wallpaper_darken_help), settings.darkenLenses) {
                                onChange(settings.copy(darkenLenses = it))
                            }
                        }
                    }
                    AnimatedVisibility(settings.scene.painted) {
                        SwitchRow(stringResource(R.string.wallpaper_motion), stringResource(R.string.wallpaper_motion_help), settings.motion) {
                            onChange(settings.copy(motion = it))
                        }
                    }
                    AnimatedVisibility(pictureChosen) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            if (!panorama) {
                                Text(stringResource(R.string.wallpaper_picture_width, settings.pictureDeg), style = MaterialTheme.typography.bodyMedium)
                                Slider(
                                    value = settings.pictureDeg.toFloat(),
                                    onValueChange = { onChange(settings.copy(pictureDeg = Wallpaper.pictureDeg((it / 5f).roundToInt() * 5))) },
                                    valueRange = Wallpaper.MIN_PICTURE_DEG.toFloat()..Wallpaper.MAX_PICTURE_DEG.toFloat(),
                                )
                            }
                            // Crr66: a cinema panorama with its middle on the room's left wall: turned around you.
                            Text(stringResource(R.string.wallpaper_turn, settings.turnDeg), style = MaterialTheme.typography.bodyMedium)
                            Slider(
                                value = settings.turnDeg.toFloat(),
                                onValueChange = { onChange(settings.copy(turnDeg = Wallpaper.turnDeg((it / 5f).roundToInt() * 5))) },
                                valueRange = Wallpaper.MIN_TURN_DEG.toFloat()..Wallpaper.MAX_TURN_DEG.toFloat(),
                            )
                            Text(stringResource(R.string.wallpaper_picture_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            OutlinedButton(onClick = ::choosePicture, shape = RoundedCornerShape(22.dp), modifier = Modifier.padding(top = 6.dp)) {
                                Text(stringResource(R.string.wallpaper_change))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The tiles' corners. */
private val TILE_SHAPE = RoundedCornerShape(16.dp)

/** A large 16:9 preview with its name in full under it (two lines at most, wrapped rather than cut). */
@Composable
private fun SceneTile(name: String, selected: Boolean, onClick: () -> Unit, preview: @Composable () -> Unit) {
    val chosen = stringResource(R.string.wallpaper_chosen, name)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(TILE_SHAPE)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = if (selected) chosen else name },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(TILE_SHAPE)
                .background(Color.Black)
                .border(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, TILE_SHAPE),
        ) {
            preview()
            if (selected) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                ) {
                    Text("✓", Modifier.align(Alignment.Center), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimary)
                }
            }
        }
        Text(
            name,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            maxLines = 2,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** None: what the glasses show with nothing behind the windows, a faint window outline on black. */
@Composable
private fun RoomPreview() {
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .align(Alignment.Center)
                .size(64.dp, 38.dp)
                .border(1.dp, Color.White.copy(alpha = 0.45f), RoundedCornerShape(4.dp)),
        )
    }
}

/** An empty picture tile: a plus and a line saying a tap opens your photos. */
@Composable
private fun AddPhoto(panorama: Boolean) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF1E2330), Color(0xFF0E1118)))),
    ) {
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(if (panorama) "360°" else "+", style = MaterialTheme.typography.titleLarge, color = Color.White.copy(alpha = 0.85f))
            Text(stringResource(R.string.find_choose_photo), style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.6f))
        }
    }
}

/** A switch with its name and one line under it; the whole row toggles it. */
@Composable
private fun SwitchRow(name: String, help: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .selectable(selected = on, role = Role.Switch, onClick = { onChange(!on) })
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            Text(help, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = on, onCheckedChange = null)
    }
}

/**
 * A scene's preview: assets/wallpaper/previews/<scene>.jpg, drawn on a PC by the same shader the glasses run (ahead,
 * gently brightened for a phone's screen in daylight), read off the main thread once and kept while the app runs.
 */
@Composable
private fun ScenePreview(scene: Wallpaper.Scene) {
    val context = LocalContext.current
    val bmp by produceState<Bitmap?>(PREVIEWS[scene], scene) {
        if (value == null) value = withContext(Dispatchers.IO) { preview(context, scene) }
    }
    val b = bmp
    if (b == null) {
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF0E1420), Color(0xFF05070C)))))
    } else {
        Image(b.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

private val PREVIEWS = java.util.concurrent.ConcurrentHashMap<Wallpaper.Scene, Bitmap>()

/** Every painted scene's preview is ready (the screenshot test waits for them). */
internal val previewsReady: Boolean get() = Wallpaper.Scene.SHOWN.filter { it.painted }.all { PREVIEWS.containsKey(it) }

private fun preview(context: android.content.Context, scene: Wallpaper.Scene): Bitmap? {
    PREVIEWS[scene]?.let { return it }
    val bmp = runCatching {
        context.assets.open("wallpaper/previews/${scene.shader}.jpg").use { android.graphics.BitmapFactory.decodeStream(it) }
    }.getOrNull() ?: return null
    return bmp.also { PREVIEWS[scene] = it }
}

private fun sceneName(scene: Wallpaper.Scene): Int = when (scene) {
    Wallpaper.Scene.NONE -> R.string.wallpaper_none
    Wallpaper.Scene.NIGHT_SKY -> R.string.wallpaper_night_sky
    Wallpaper.Scene.DUSK -> R.string.wallpaper_dusk
    Wallpaper.Scene.AURORA -> R.string.wallpaper_aurora
    Wallpaper.Scene.STUDIO -> R.string.wallpaper_studio
    Wallpaper.Scene.RINGED_PLANET -> R.string.wallpaper_ringed_planet
    Wallpaper.Scene.PICTURE -> R.string.wallpaper_picture
}
