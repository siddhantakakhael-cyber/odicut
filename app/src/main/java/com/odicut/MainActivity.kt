package com.odicut

import android.os.Bundle
import android.net.Uri
import android.media.MediaMetadataRetriever
import android.graphics.Bitmap
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val background = Color(0xFF101017)
private val panel = Color(0xFF1C1D27)
private val accent = Color(0xFFAD9AFF)

@UnstableApi
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = accent, background = background, surface = panel, secondary = Color(0xFF80DCCF))) {
                EditorScreen()
            }
        }
    }
}

private enum class EditorDialog { NONE, NEW, PROJECTS, SAVE_PROJECT, DELETE_PROJECT, TRIM, CLIP, LOOK, COLOR, CANVAS, MUSIC, SUBTITLES, TRANSITION, OVERLAY, MCP, MORE, EFFECTS, TEXT }

@UnstableApi
@Composable
fun EditorScreen(vm: EditorViewModel = viewModel()) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val player = remember { ExoPlayer.Builder(context).build() }
    DisposableEffect(player, vm) {
        val listener = object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (mediaItem == null || reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) return
                val index = player.currentMediaItemIndex
                val current = vm.project.clips.getOrNull(index) ?: return
                vm.select(index)
                player.volume = current.effectiveVolume
                player.playbackParameters = PlaybackParameters(current.speed, current.speed)
            }
            override fun onPlayerError(error: PlaybackException) { vm.notify("Preview failed: ${error.message}. Check access and the video format.") }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener); player.release() }
    }
    val project = vm.project
    val clip = project.clips.getOrNull(vm.selected)
    var position by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf(EditorDialog.NONE) }
    var snapshotIndex by remember { mutableIntStateOf(0) }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { if (it.isNotEmpty()) vm.import(it) }
    val overlayLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) vm.importOverlay(it) }
    val musicLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) vm.importMusic(it) }
    val subtitleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) { dialog = EditorDialog.NONE; vm.importSubtitles(it) } }
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")) { if (it != null) vm.export(it) }
    val sources = previewSources(project.clips)
    LaunchedEffect(sources) {
        player.pause()
        position = 0
        if (sources.isEmpty()) {
            player.clearMediaItems()
        } else {
            val media = sources.mapIndexed { index, source ->
                MediaItem.Builder().setMediaId(index.toString()).setUri(source.uri)
                    .setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(source.start).setEndPositionMs(source.end).build()).build()
            }
            player.setMediaItems(media, vm.selected.coerceIn(0, media.lastIndex), 0)
            player.prepare()
        }
    }
    LaunchedEffect(vm.selected, sources) {
        if (vm.selected in sources.indices && player.currentMediaItemIndex != vm.selected) player.seekTo(vm.selected, 0)
    }
    LaunchedEffect(vm.exporting) { if (vm.exporting) player.pause() }
    LaunchedEffect(clip?.volume, clip?.muted) { player.volume = clip?.effectiveVolume ?: 1f }
    LaunchedEffect(clip?.speed) { val speed = clip?.speed ?: 1f; player.playbackParameters = PlaybackParameters(speed, speed) }
    LaunchedEffect(player) { while (true) { position = player.currentPosition.coerceAtLeast(0); playing = player.isPlaying; delay(150) } }

    when (dialog) {
        EditorDialog.NEW -> AlertDialog(onDismissRequest = { dialog = EditorDialog.NONE }, title = { Text("Start a new project?") }, text = { Text("The timeline will be cleared. Original files are never deleted.") }, confirmButton = { TextButton(onClick = { vm.clear(); dialog = EditorDialog.NONE }) { Text("Clear timeline") } }, dismissButton = { TextButton(onClick = { dialog = EditorDialog.NONE }) { Text("Cancel") } })
        EditorDialog.PROJECTS -> {
            val current = vm.snapshots.getOrNull(snapshotIndex.coerceIn(0, (vm.snapshots.size - 1).coerceAtLeast(0)))
            AlertDialog(onDismissRequest = { dialog = EditorDialog.NONE }, title = { Text("Projects") }, text = { Column {
                Text("The current project autosaves. Snapshots are saved copies; reopening one replaces the current timeline.", fontSize = 12.sp)
                TextButton(onClick = { dialog = EditorDialog.SAVE_PROJECT }, enabled = clip != null) { Text("Save current snapshot") }
                TextButton(onClick = { dialog = EditorDialog.NEW }) { Text("Clear current timeline") }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { snapshotIndex-- }, enabled = snapshotIndex > 0) { Icon(Icons.Default.ChevronLeft, "Previous saved project") }
                    Column(Modifier.weight(1f)) { Text(current?.name ?: "No saved snapshots", maxLines = 1, overflow = TextOverflow.Ellipsis); if (current != null) Text("${snapshotIndex.coerceIn(0, vm.snapshots.lastIndex) + 1} / ${vm.snapshots.size}", fontSize = 12.sp) }
                    IconButton(onClick = { snapshotIndex++ }, enabled = snapshotIndex < vm.snapshots.lastIndex) { Icon(Icons.Default.ChevronRight, "Next saved project") }
                }
                if (current != null) Row { TextButton(onClick = { vm.openSnapshot(current.id); dialog = EditorDialog.NONE }) { Text("Open") }; TextButton(onClick = { snapshotIndex = snapshotIndex.coerceIn(0, vm.snapshots.lastIndex); dialog = EditorDialog.DELETE_PROJECT }) { Text("Delete") } }
            } }, confirmButton = { TextButton(onClick = { dialog = EditorDialog.NONE }) { Text("Close") } })
        }
        EditorDialog.SAVE_PROJECT -> SaveProjectDialog({ dialog = EditorDialog.PROJECTS }) { name -> vm.saveSnapshot(name); snapshotIndex = 0; dialog = EditorDialog.NONE }
        EditorDialog.DELETE_PROJECT -> {
            val current = vm.snapshots.getOrNull(snapshotIndex)
            AlertDialog(onDismissRequest = { dialog = EditorDialog.PROJECTS }, title = { Text("Delete snapshot?") }, text = { Text("${current?.name ?: "Snapshot"} will be removed. Source files and the current timeline are not deleted.") }, confirmButton = { TextButton(onClick = { current?.let { vm.deleteSnapshot(it.id) }; snapshotIndex = (snapshotIndex - 1).coerceAtLeast(0); dialog = EditorDialog.PROJECTS }) { Text("Delete") } }, dismissButton = { TextButton(onClick = { dialog = EditorDialog.PROJECTS }) { Text("Cancel") } })
        }
        EditorDialog.TRIM -> if (clip != null) TrimDialog(clip, { dialog = EditorDialog.NONE }) { a, b -> vm.trim(a, b) }
        EditorDialog.CLIP -> if (clip != null) ClipSettingsDialog(clip, { dialog = EditorDialog.NONE }, vm::clipSettings)
        EditorDialog.LOOK -> LookDialog(project, { dialog = EditorDialog.NONE }, vm::rotate, vm::flipHorizontal, vm::flipVertical, vm::brightness)
        EditorDialog.COLOR -> ColorDialog(project.contrast, project.saturation, { dialog = EditorDialog.NONE }, vm::color)
        EditorDialog.SUBTITLES -> AlertDialog(onDismissRequest = { dialog = EditorDialog.NONE }, title = { Text("SRT subtitles") }, text = { Column { Text("${project.subtitles.size} cues · burned into export only. Import UTF-8 SRT with non-overlapping cues.", fontSize = 12.sp); TextButton(onClick = { subtitleLauncher.launch(arrayOf("text/*", "application/x-subrip", "application/octet-stream")) }) { Text("Import SRT") }; if (project.subtitles.isNotEmpty()) TextButton(onClick = { vm.removeSubtitles(); dialog = EditorDialog.NONE }) { Text("Remove subtitles") } } }, confirmButton = { TextButton(onClick = { dialog = EditorDialog.NONE }) { Text("Close") } })
        EditorDialog.CANVAS -> CanvasDialog(project.aspect, { dialog = EditorDialog.NONE }, vm::aspect)
        EditorDialog.OVERLAY -> OverlayDialog(project.overlay, { dialog = EditorDialog.NONE }, { overlayLauncher.launch(arrayOf("video/*")) }, vm::overlayCorner, vm::removeOverlay)
        EditorDialog.TRANSITION -> AlertDialog(onDismissRequest = { dialog = EditorDialog.NONE }, title = { Text("Transitions") }, text = { Column {
            Text("Optional dip to black at every cut. About 0.25 seconds on each side; audio is not faded. Visible in export only.", fontSize = 12.sp)
            TextButton(onClick = { vm.transitions(false); dialog = EditorDialog.NONE }) { Text(if (!project.fadeTransitions) "✓  Cut" else "    Cut") }
            TextButton(onClick = { vm.transitions(true); dialog = EditorDialog.NONE }) { Text(if (project.fadeTransitions) "✓  Dip to black" else "    Dip to black") }
        } }, confirmButton = { TextButton(onClick = { dialog = EditorDialog.NONE }) { Text("Close") } })
        EditorDialog.MCP -> {
            val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
            AlertDialog(onDismissRequest = { dialog = EditorDialog.NONE }, title = { Text("MCP automation") }, text = { Column {
                Text("Optional local server. Only trusted clients with the token can edit this project. Use ADB port forwarding; server stops when OdiCut closes.", fontSize = 12.sp)
                if (vm.mcpRunning) {
                    Text("127.0.0.1:8765/mcp", fontSize = 12.sp)
                    Text("Token: ${vm.mcpToken}", fontSize = 10.sp)
                    TextButton(onClick = { clipboard.setText(androidx.compose.ui.text.AnnotatedString(vm.mcpToken)) }) { Text("Copy token") }
                    TextButton(onClick = { vm.stopMcp() }) { Text("Stop server") }
                } else TextButton(onClick = { vm.startMcp() }) { Text("Start local server") }
            } }, confirmButton = { TextButton(onClick = { dialog = EditorDialog.NONE }) { Text("Close") } })
        }
        EditorDialog.MORE -> AlertDialog(onDismissRequest = { dialog = EditorDialog.NONE }, title = { Text("More tools") }, text = { Column {
            TextButton(onClick = { dialog = EditorDialog.EFFECTS }) { Text("Canvas, color & transitions") }
            TextButton(onClick = { dialog = EditorDialog.MUSIC }) { Text("Background music") }
            TextButton(onClick = { dialog = EditorDialog.OVERLAY }) { Text("Picture-in-picture") }
            TextButton(onClick = { dialog = EditorDialog.SUBTITLES }) { Text("SRT subtitles") }
            TextButton(onClick = { dialog = EditorDialog.MCP }) { Text("MCP automation") }
        } }, confirmButton = { TextButton(onClick = { dialog = EditorDialog.NONE }) { Text("Close") } })
        EditorDialog.EFFECTS -> AlertDialog(onDismissRequest = { dialog = EditorDialog.NONE }, title = { Text("Canvas & effects") }, text = { Column {
            TextButton(onClick = { dialog = EditorDialog.CANVAS }) { Text("Export canvas") }
            TextButton(onClick = { dialog = EditorDialog.COLOR }) { Text("Color adjustments") }
            TextButton(onClick = { dialog = EditorDialog.TRANSITION }) { Text("Transitions") }
        } }, confirmButton = { TextButton(onClick = { dialog = EditorDialog.NONE }) { Text("Close") } })
        EditorDialog.MUSIC -> MusicDialog(project.music, { dialog = EditorDialog.NONE }, { musicLauncher.launch(arrayOf("audio/*")) }, vm::musicVolume, vm::removeMusic)
        EditorDialog.TEXT -> CaptionDialog(project.caption, { dialog = EditorDialog.NONE }, vm::caption)
        EditorDialog.NONE -> Unit
    }
    if (vm.message.isNotBlank()) AlertDialog(onDismissRequest = { vm.notify("") }, title = { Text("OdiCut") }, text = { Text(vm.message) }, confirmButton = { TextButton(onClick = { vm.notify("") }) { Text("OK") } })
    if (vm.exporting) AlertDialog(onDismissRequest = {}, title = { Text(if (vm.saving) "Saving video" else "Rendering video") }, text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Text(if (vm.progress >= 0) "${vm.progress}%" else "Please keep OdiCut open."); if (vm.progress >= 0) LinearProgressIndicator(progress = { vm.progress / 100f }, modifier = Modifier.fillMaxWidth()) else LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) } }, confirmButton = { if (!vm.saving) TextButton(onClick = { vm.cancelExport() }) { Text("Cancel render") } })

    Scaffold(containerColor = background, modifier = Modifier.safeDrawingPadding()) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 12.dp)) {
            Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("OdiCut", Modifier.weight(1f), fontWeight = FontWeight.ExtraBold, fontSize = 22.sp, color = Color.White)
                TextButton(onClick = { dialog = EditorDialog.PROJECTS }, enabled = !vm.exporting, contentPadding = PaddingValues(horizontal = 5.dp)) { Text("Projects") }
                TextButton(onClick = { importLauncher.launch(arrayOf("video/*")) }, enabled = !vm.exporting, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("+ Add") }
                Button(onClick = { saveLauncher.launch("OdiCut-${System.currentTimeMillis()}.mp4") }, enabled = !vm.exporting && clip != null, contentPadding = PaddingValues(horizontal = 12.dp)) { Text("Export") }
            }
            Box(Modifier.fillMaxWidth().weight(1f).background(Color.Black, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                if (clip != null) AndroidView(factory = { PlayerView(it).apply { this.player = player; useController = true } }, modifier = Modifier.fillMaxSize())
                else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.Movie, null, Modifier.size(38.dp), tint = Color(0xFF5D5A70))
                    Text("Your canvas awaits", color = Color.LightGray, fontWeight = FontWeight.SemiBold)
                    Text("Tap + Add to import a video", fontSize = 12.sp, color = Color.Gray)
                }
            }
            Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly) {
                TextButton(onClick = { player.seekTo((player.currentPosition - 1000).coerceAtLeast(0)) }, enabled = clip != null) { Text("−1 sec") }
                TextButton(onClick = { if (player.isPlaying) player.pause() else { if (player.playbackState == Player.STATE_ENDED) { vm.select(0); player.seekTo(0, 0) }; player.play() } }, enabled = clip != null) { Text(if (playing) "Pause" else "Play") }
                TextButton(onClick = { if (clip != null) player.seekTo((player.currentPosition + 1000).coerceAtMost(clip.end - clip.start)) }, enabled = clip != null) { Text("+1 sec") }
                Text("Source ${formatTime(position)}", color = Color.LightGray, fontSize = 11.sp)
            }
            Surface(color = panel, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().height(60.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { vm.select(vm.selected - 1) }, enabled = !vm.exporting && clip != null && vm.selected > 0) { Icon(Icons.Default.ChevronLeft, "Previous clip") }
                    if (clip != null) ClipThumbnail(clip, Modifier.size(width = 64.dp, height = 46.dp))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (clip == null) "No clips" else "CLIP ${vm.selected + 1} / ${project.clips.size}", color = accent, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                        Text(clip?.name ?: "Add a video to start", maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
                        if (clip != null) Text("${formatTime(clip.playbackDurationMs)} · ${clip.speed}x · ${if (clip.muted) "muted" else "${(clip.volume * 100).toInt()}% audio"}", color = Color.LightGray, fontSize = 10.sp)
                    }
                    IconButton(onClick = { vm.select(vm.selected + 1) }, enabled = !vm.exporting && clip != null && vm.selected < project.clips.lastIndex) { Icon(Icons.Default.ChevronRight, "Next clip") }
                }
            }
            val canEdit = clip != null && !vm.exporting
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                Tool("Split", Icons.Default.ContentCut, canEdit) { vm.split(player.currentPosition) }
                Tool("Trim", Icons.Default.Edit, canEdit) { dialog = EditorDialog.TRIM }
                Tool("Copy", Icons.Default.ContentCopy, canEdit) { vm.duplicate() }
                Tool("Delete", Icons.Default.DeleteOutline, canEdit) { vm.delete() }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                Tool("Move left", Icons.Default.ArrowBack, canEdit && vm.selected > 0) { vm.move(-1) }
                Tool("Move right", Icons.Default.ArrowForward, canEdit && vm.selected < project.clips.lastIndex) { vm.move(1) }
                Tool("Undo", Icons.Default.Undo, !vm.exporting && vm.canUndo) { vm.undo() }
                Tool("Redo", Icons.Default.Redo, !vm.exporting && vm.canRedo) { vm.redo() }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                Tool("Clip", Icons.Default.Speed, canEdit) { dialog = EditorDialog.CLIP }
                Tool("Look", Icons.Default.Tune, canEdit) { dialog = EditorDialog.LOOK }
                Tool("More", Icons.Default.MoreHoriz, !vm.exporting) { dialog = EditorDialog.MORE }
                Tool("Text", Icons.Default.Title, canEdit) { dialog = EditorDialog.TEXT }
            }
        }
    }
}

@Composable private fun ClipThumbnail(clip: Clip, modifier: Modifier = Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val bitmap by produceState<Bitmap?>(initialValue = null, clip.uri, clip.start, clip.end) {
        value = withContext(Dispatchers.IO) {
            try {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(context, Uri.parse(clip.uri))
                    val timeUs = (clip.start + (clip.end - clip.start) / 2) * 1000
                    if (Build.VERSION.SDK_INT >= 27) retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 128, 72)
                    else retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { frame ->
                        Bitmap.createScaledBitmap(frame, 128, 72, true).also { if (it !== frame) frame.recycle() }
                    }
                } finally { retriever.release() }
            } catch (_: Exception) { null }
        }
    }
    Box(modifier.background(Color.Black, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
        if (bitmap != null) Image(bitmap = bitmap!!.asImageBitmap(), contentDescription = "Selected clip thumbnail", modifier = Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        else Icon(Icons.Default.Movie, contentDescription = "Video thumbnail unavailable", tint = Color.Gray)
    }
}

@Composable private fun Tool(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, enabled: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.height(49.dp), contentPadding = PaddingValues(horizontal = 5.dp, vertical = 2.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) { Icon(icon, null, Modifier.size(19.dp)); Text(label, fontSize = 10.sp, maxLines = 1) }
    }
}

@Composable private fun TrimDialog(clip: Clip, dismiss: () -> Unit, apply: (Long, Long) -> Unit) {
    var start by remember(clip) { mutableStateOf("%.3f".format(java.util.Locale.US, clip.start / 1000.0)) }
    var end by remember(clip) { mutableStateOf("%.3f".format(java.util.Locale.US, clip.end / 1000.0)) }
    val a = start.toDoubleOrNull(); val b = end.toDoubleOrNull()
    AlertDialog(onDismissRequest = dismiss, title = { Text("Trim selected clip") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Source: ${formatTime(clip.duration)}. Times are in seconds.", fontSize = 12.sp)
            OutlinedTextField(start, { start = it }, label = { Text("Start") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            OutlinedTextField(end, { end = it }, label = { Text("End") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        }
    }, confirmButton = { TextButton(onClick = { if (a != null && b != null) { apply((a * 1000).toLong(), (b * 1000).toLong()); dismiss() } }, enabled = a != null && b != null && a.isFinite() && b.isFinite()) { Text("Apply") } }, dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

@Composable private fun SaveProjectDialog(dismiss: () -> Unit, save: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = dismiss, title = { Text("Save snapshot") }, text = { OutlinedTextField(value = name, onValueChange = { name = it.take(60) }, singleLine = true, label = { Text("Project name") }) }, confirmButton = { TextButton(onClick = { save(name) }, enabled = name.isNotBlank()) { Text("Save") } }, dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

@Composable private fun ColorDialog(initialContrast: Float, initialSaturation: Float, dismiss: () -> Unit, apply: (Float, Float) -> Unit) {
    var contrast by remember { mutableFloatStateOf(initialContrast) }
    var saturation by remember { mutableFloatStateOf(initialSaturation) }
    AlertDialog(onDismissRequest = dismiss, title = { Text("Color · all clips") }, text = { Column {
        Text("Applied during export, not shown in preview.", fontSize = 12.sp)
        Text("Contrast: ${"%.1f".format(contrast)}")
        Slider(value = contrast, onValueChange = { contrast = it }, valueRange = -1f..1f)
        Text("Saturation: ${saturation.toInt()}")
        Slider(value = saturation, onValueChange = { saturation = it }, valueRange = -100f..100f)
        TextButton(onClick = { contrast = 0f; saturation = 0f }) { Text("Reset") }
    } }, confirmButton = { TextButton(onClick = { apply(contrast, saturation); dismiss() }) { Text("Apply") } }, dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

@Composable private fun ClipSettingsDialog(clip: Clip, dismiss: () -> Unit, apply: (Float, Float, Boolean) -> Unit) {
    var speed by remember(clip) { mutableFloatStateOf(clip.speed) }
    var volume by remember(clip) { mutableFloatStateOf(clip.volume) }
    var muted by remember(clip) { mutableStateOf(clip.muted) }
    AlertDialog(onDismissRequest = dismiss, title = { Text("Clip speed & audio") }, text = {
        Column {
            Text("Speed (audio pitch changes with speed)", fontSize = 12.sp)
            listOf(ClipSpeeds.presets.take(2), ClipSpeeds.presets.drop(2)).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { option ->
                        FilterChip(selected = speed == option, onClick = { speed = option }, label = { Text("${option}x") })
                    }
                }
            }
            Text("Volume: ${(volume * 100).toInt()}%", fontSize = 13.sp)
            Slider(value = volume, onValueChange = { volume = it }, valueRange = 0f..1f, enabled = !muted)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Mute this clip", Modifier.weight(1f), fontSize = 13.sp)
                Switch(checked = muted, onCheckedChange = { muted = it })
            }
        }
    }, confirmButton = { TextButton(onClick = { apply(speed, volume, muted); dismiss() }) { Text("Apply") } }, dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

@Composable private fun LookDialog(project: Project, dismiss: () -> Unit, rotate: () -> Unit, flipH: () -> Unit, flipV: () -> Unit, brightness: (Float) -> Unit) {
    var value by remember { mutableFloatStateOf(project.brightness) }
    AlertDialog(onDismissRequest = dismiss, title = { Text("Look · all clips") }, text = {
        Column {
            Text("Shown in export, not in preview.", fontSize = 12.sp)
            TextButton(onClick = rotate) { Text("Rotate: ${project.rotation}°") }
            TextButton(onClick = flipH) { Text("Horizontal flip: ${if (project.flipHorizontal) "on" else "off"}") }
            TextButton(onClick = flipV) { Text("Vertical flip: ${if (project.flipVertical) "on" else "off"}") }
            Text("Brightness: ${"%.1f".format(value)}", fontSize = 13.sp)
            Slider(value = value, onValueChange = { value = it }, valueRange = -1f..1f)
        }
    }, confirmButton = { TextButton(onClick = { brightness(value); dismiss() }) { Text("Done") } })
}

@Composable private fun OverlayDialog(overlay: OverlayTrack?, dismiss: () -> Unit, choose: () -> Unit, corner: (String) -> Unit, remove: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text("Picture-in-picture") }, text = { Column {
        Text("A muted video loops from the start in the selected corner during export. It is not shown in preview. SDR inputs with matching color info are required.", fontSize = 12.sp)
        if (overlay != null) {
            Text(overlay.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
            listOf(OverlayCorners.values.take(2), OverlayCorners.values.drop(2)).forEach { row -> Row {
                row.forEach { item -> FilterChip(selected = overlay.corner == item, onClick = { corner(item) }, label = { Text(item.replace('-', ' '), fontSize = 11.sp) }, modifier = Modifier.padding(end = 4.dp)) }
            } }
            TextButton(onClick = { remove(); dismiss() }) { Text("Remove overlay") }
        }
        TextButton(onClick = choose) { Text(if (overlay == null) "Choose video" else "Replace video") }
    } }, confirmButton = { TextButton(onClick = dismiss) { Text("Close") } })
}

@Composable private fun MusicDialog(music: MusicTrack?, dismiss: () -> Unit, choose: () -> Unit, setVolume: (Float) -> Unit, remove: () -> Unit) {
    var volume by remember(music) { mutableFloatStateOf(music?.volume ?: 0.5f) }
    AlertDialog(onDismissRequest = dismiss, title = { Text("Background music") }, text = {
        Column {
            Text("Uses your audio from the start of the video, once. Mixed during export only; not heard in preview. Use audio you have rights to.", fontSize = 12.sp)
            if (music != null) {
                Text(music.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Volume: ${(volume * 100).toInt()}%", fontSize = 12.sp)
                Slider(value = volume, onValueChange = { volume = it }, valueRange = 0f..1f)
                TextButton(onClick = { remove(); dismiss() }) { Text("Remove music") }
            } else Text("No music selected", color = Color.LightGray, fontSize = 12.sp)
            TextButton(onClick = choose) { Text(if (music == null) "Choose audio file" else "Replace audio file") }
        }
    }, confirmButton = { TextButton(onClick = { if (music != null) setVolume(volume); dismiss() }) { Text("Done") } })
}

@Composable private fun CanvasDialog(aspect: String, dismiss: () -> Unit, select: (String) -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text("Export canvas") }, text = {
        Column {
            Text("Fit video with black bars. Applied during export.", fontSize = 12.sp)
            listOf("original", "16:9", "9:16", "1:1").forEach { ratio ->
                TextButton(onClick = { select(ratio); dismiss() }) { Text("${if (aspect == ratio) "✓  " else "    "}${if (ratio == "original") "Original" else ratio}") }
            }
        }
    }, confirmButton = { TextButton(onClick = dismiss) { Text("Close") } })
}

@Composable private fun CaptionDialog(initial: String, dismiss: () -> Unit, apply: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(onDismissRequest = dismiss, title = { Text("Text overlay") }, text = {
        Column { Text("Displayed throughout the exported video.", fontSize = 12.sp); OutlinedTextField(value = text, onValueChange = { text = it.take(500) }, label = { Text("Text") }, maxLines = 3) }
    }, confirmButton = { TextButton(onClick = { apply(text); dismiss() }) { Text("Apply") } }, dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}
private fun formatTime(ms: Long): String { val s = ms.coerceAtLeast(0) / 1000; return "%02d:%02d".format(s / 60, s % 60) }
