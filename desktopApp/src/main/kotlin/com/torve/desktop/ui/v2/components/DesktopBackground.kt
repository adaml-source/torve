package com.torve.desktop.ui.v2.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.torve.desktop.platform.desktopDataDir
import com.torve.desktop.ui.components.TorveFilterChip
import com.torve.desktop.ui.components.TorveGhostButton
import com.torve.desktop.ui.components.TorveSectionCard
import com.torve.desktop.ui.l10n.ds
import com.torve.desktop.ui.theme.TorveDesktopThemeTokens
import kotlinx.coroutines.*
import java.awt.FileDialog
import java.awt.KeyboardFocusManager
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import javax.imageio.ImageIO

internal enum class BackgroundMode(val label: String) {
    ARTWORK("Artwork"), PLAIN("Plain"), PERSONAL("My picture")
}

internal data class BackgroundChoice(
    val mode: BackgroundMode = BackgroundMode.ARTWORK,
    val opacity: Float = .32f,
    val fit: Boolean = false,
    val image: ImageBitmap? = null,
)

// Store a bounded copy on this computer. Never sync a user's path or original metadata.
internal class BackgroundFiles(directory: File, profile: String?) {
    private val folder = File(directory, "backgrounds")
    private val id = UUID.nameUUIDFromBytes((profile ?: "guest").toByteArray()).toString()
    private val picture = File(folder, "$id.jpg")
    private val config = File(folder, "$id.txt")

    private fun replace(file: File, bytes: ByteArray) {
        folder.mkdirs()
        val temp = File.createTempFile("new", ".tmp", folder)
        try {
            temp.writeBytes(bytes)
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally { temp.delete() }
    }

    private fun decode(bytes: ByteArray) = org.jetbrains.skia.Image.makeFromEncoded(bytes).use {
        it.toComposeImageBitmap()
    }

    fun importImage(file: File): ImageBitmap {
        require(file.isFile && file.length() in 1..32L * 1024 * 1024)
        val scaled = ImageIO.createImageInputStream(file).use { input ->
            val reader = ImageIO.getImageReaders(input).asSequence().firstOrNull() ?: error("Unsupported image")
            try {
                reader.input = input
                require(reader.formatName.lowercase() in setOf("jpeg", "jpg", "png"))
                val w = reader.getWidth(0)
                val h = reader.getHeight(0)
                require(w > 0 && h > 0 && w.toLong() * h <= 100_000_000L)
                val step = (maxOf(w, h) + 2559) / 2560
                reader.read(0, reader.defaultReadParam.apply { setSourceSubsampling(step, step, 0, 0) })
            } finally { reader.dispose() }
        }
        val rgb = BufferedImage(scaled.width, scaled.height, BufferedImage.TYPE_INT_RGB)
        val g = rgb.createGraphics()
        try { g.drawImage(scaled, 0, 0, null) } finally { g.dispose() }
        val bytes = ByteArrayOutputStream().use { out ->
            check(ImageIO.write(rgb, "jpg", out))
            out.toByteArray()
        }
        val bitmap = decode(bytes)
        replace(picture, bytes)
        return bitmap
    }

    fun read(): BackgroundChoice {
        val fields = if (config.isFile) config.readText().split('|') else emptyList()
        val mode = BackgroundMode.entries.find { it.name == fields.getOrNull(0) } ?: BackgroundMode.ARTWORK
        val opacity = fields.getOrNull(1)?.toFloatOrNull()?.takeIf { it in .1f.. .6f } ?: .32f
        val image = if (picture.isFile && picture.length() in 1..32L * 1024 * 1024)
            runCatching { decode(picture.readBytes()) }.getOrNull() else null
        return BackgroundChoice(if (mode == BackgroundMode.PERSONAL && image == null) BackgroundMode.PLAIN else mode,
            opacity, fields.getOrNull(2).toBoolean(), image)
    }

    fun save(choice: BackgroundChoice) {
        replace(config, "${choice.mode}|${choice.opacity}|${choice.fit}".toByteArray())
    }

    fun remove() { Files.deleteIfExists(picture.toPath()) }
}

internal class BackgroundController(val files: BackgroundFiles, val scope: CoroutineScope) {
    var busy by mutableStateOf(false)
    var choice by mutableStateOf(BackgroundChoice())
    var ready by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
}

internal val LocalArtworkInset = compositionLocalOf { 0.dp }
internal val LocalBackground = compositionLocalOf<BackgroundController?> { null }

@Composable
internal fun rememberBackground(profile: String?): BackgroundController {
    val scope = rememberCoroutineScope()
    val controller = remember(profile) { BackgroundController(BackgroundFiles(desktopDataDir(), profile), scope) }
    LaunchedEffect(controller) {
        controller.choice = withContext(Dispatchers.IO) { runCatching { controller.files.read() }.getOrDefault(BackgroundChoice()) }
        controller.ready = true
    }
    return controller
}

@Composable
internal fun PersonalBackdrop(choice: BackgroundChoice, modifier: Modifier) {
    val base = TorveDesktopThemeTokens.colors.shellBackground
    Box(modifier.background(base)) {
        if (choice.mode == BackgroundMode.PERSONAL && choice.image != null) {
            Image(choice.image, null, Modifier.fillMaxSize(),
                contentScale = if (choice.fit) ContentScale.Fit else ContentScale.Crop, alpha = choice.opacity)
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
                listOf(base.copy(alpha = .56f), base.copy(alpha = .08f)))))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                .46f to base.copy(alpha = 0f), 1f to base.copy(alpha = .55f))))
        }
    }
}

@Composable
internal fun usesArtwork() = (LocalBackground.current?.choice?.mode ?: BackgroundMode.ARTWORK) == BackgroundMode.ARTWORK

@Composable
internal fun CatalogueBackdrop(url: String?, hero: Boolean, modifier: Modifier = Modifier) {
    if (!usesArtwork()) return
    val scene = rememberCachedBitmap(url) ?: return
    val base = TorveDesktopThemeTokens.colors.shellBackground
    Box(modifier.padding(start = LocalArtworkInset.current)) {
        Image(scene, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
            alignment = androidx.compose.ui.Alignment.TopCenter, alpha = if (hero) 1f else .24f)
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
            0f to base.copy(alpha = .86f), .38f to base.copy(alpha = .52f), .8f to base.copy(alpha = 0f))))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
            0f to base.copy(alpha = .04f), .40f to base.copy(alpha = .20f),
            .74f to base.copy(alpha = .86f), 1f to base)))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BackgroundSettings() {
    val controller = LocalBackground.current ?: return
    if (!controller.ready) return
    val choice = controller.choice
    val busy = controller.busy
    fun change(update: (BackgroundChoice) -> BackgroundChoice) {
        if (controller.busy) return
        controller.busy = true
        controller.error = null
        val old = controller.choice
        controller.scope.launch {
            try {
                val next = withContext(Dispatchers.IO) { update(old).also { controller.files.save(it) } }
                controller.choice = next
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { controller.error = "Couldn’t save the background. Choose a JPG or PNG up to 32 MB." }
            finally { controller.busy = false }
        }
    }
    val pickerTitle = ds("Choose picture")
    fun choose() {
        if (controller.busy) return
        val dialog = FileDialog(KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow as? java.awt.Frame,
            pickerTitle, FileDialog.LOAD)
        val file = try { dialog.file = "*.jpg;*.jpeg;*.png"; dialog.isVisible = true; dialog.files.firstOrNull() }
            finally { dialog.dispose() }
        if (file != null) change { it.copy(mode = BackgroundMode.PERSONAL, image = controller.files.importImage(file)) }
    }
    TorveSectionCard(title = ds("Background"), supportingText = ds("For this profile on this computer")) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BackgroundMode.entries.forEach { mode ->
                TorveFilterChip(text = ds(mode.label), selected = choice.mode == mode, onClick = {
                    if (mode == BackgroundMode.PERSONAL && choice.image == null) choose()
                    else change { it.copy(mode = mode) }
                })
            }
        }
        if (choice.mode == BackgroundMode.PERSONAL) {
            var strength by remember(choice) { mutableStateOf(choice.opacity) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                PersonalBackdrop(choice.copy(opacity = strength), Modifier.fillMaxWidth(.33f).aspectRatio(16f/9f).clip(RoundedCornerShape(12.dp)))
                Column(Modifier.weight(1f)) {
                    Text(ds("Image strength") + "  " + (strength * 100).toInt() + "%")
                    Slider(strength, { strength = it }, valueRange = .10f.. .60f,
                        onValueChangeFinished = { change { it.copy(opacity = strength) } }, enabled = !busy)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TorveFilterChip(ds("Fill"), !choice.fit, { change { it.copy(fit = false) } })
                        TorveFilterChip(ds("Fit"), choice.fit, { change { it.copy(fit = true) } })
                    }
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TorveGhostButton(pickerTitle, ::choose, enabled = !busy)
            if (choice.image != null) TorveGhostButton(ds("Remove picture"), {
                change {
                    controller.files.remove()
                    it.copy(mode = if (it.mode == BackgroundMode.PERSONAL) BackgroundMode.PLAIN else it.mode, image = null)
                }
            }, enabled = !busy)
        }
        controller.error?.let { Text(ds(it), color = TorveDesktopThemeTokens.colors.error) }
    }
}
