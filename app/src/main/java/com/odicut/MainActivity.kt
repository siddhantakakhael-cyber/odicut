package com.odicut

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay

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

@UnstableApi
@Composable
fun EditorScreen(vm: EditorViewModel = viewModel()) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val player = remember { ExoPlayer.Builder(context).build() }
    DisposableEffect(player) { onDispose { player.release() } }
    val project = vm.project
    val clip = project.clips.getOrNull(vm.selected)
    var position by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { if (it.isNotEmpty()) vm.import(it) }
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")) { if (it != null) vm.export(it) }
    LaunchedEffect(clip?.uri, clip?.start, clip?.end, vm.selected) {
        player.stop(); player.clearMediaItems(); position = 0; playing = false
        if (clip != null) {
            val media = MediaItem.Builder().setUri(clip.uri).setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(clip.start).setEndPositionMs(clip.end).build()).build()
            player.setMediaItem(media); player.prepare()
        }
    }
    LaunchedEffect(player) { while (true) { position = player.currentPosition.coerceAtLeast(0); playing = player.isPlaying; delay(150) } }
    if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false }, title = { Text("Start a new project?") }, text = { Text("The current timeline will be cleared. Original files are never deleted.") }, confirmButton = { TextButton(onClick = { vm.clear(); confirmClear = false }) { Text("Clear timeline") } }, dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } })
    Scaffold(containerColor = background, topBar = {
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text("OdiCut", fontWeight = FontWeight.ExtraBold, fontSize = 25.sp, color = Color.White); Text("YOUR STORY, YOUR CUT", fontSize = 9.sp, letterSpacing = 1.7.sp, color = accent) }
            TextButton(onClick = { confirmClear = true }, enabled = !vm.exporting && project.clips.isNotEmpty()) { Text("New") }
            Button(onClick = { saveLauncher.launch("OdiCut-${System.currentTimeMillis()}.mp4") }, enabled = !vm.exporting && project.clips.isNotEmpty(), shape = RoundedCornerShape(12.dp)) { Icon(Icons.Default.FileUpload, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Export") }
        }
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.fillMaxWidth().height(225.dp).background(Color.Black, RoundedCornerShape(18.dp)), contentAlignment = Alignment.Center) {
                if (clip != null) AndroidView(factory = { PlayerView(it).apply { this.player = player; useController = false } }, modifier = Modifier.fillMaxSize())
                else Column(horizontalAlignment = Alignment.CenterHorizontally) { Icon(Icons.Default.Movie, null, Modifier.size(44.dp), tint = Color(0xFF5D5A70)); Spacer(Modifier.height(10.dp)); Text("Your canvas awaits", color = Color.LightGray, fontWeight = FontWeight.SemiBold); Text("Import a video to start editing", fontSize = 12.sp, color = Color.Gray) }
            }
            if (clip != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { player.seekTo((player.currentPosition - 1000).coerceAtLeast(0)) }) { Text("−1 sec") }
                    Button(onClick = { if (player.isPlaying) player.pause() else { if (player.currentPosition >= clip.end - clip.start) player.seekTo(0); player.play() } }) { Text(if (playing) "Pause" else "Play") }
                    OutlinedButton(onClick = { player.seekTo((player.currentPosition + 1000).coerceAtMost(clip.end - clip.start)) }) { Text("+1 sec") }
                }
                Text("Preview: ${formatTime(position)} · selected clip only. Visual adjustments appear in export.", fontSize = 11.sp, color = Color(0xFFA5A4B5))
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text("Timeline", fontWeight = FontWeight.Bold, fontSize = 20.sp); Text("${project.clips.size} clips  ·  ${formatTime(project.clips.sumOf { it.end - it.start })} total", color = Color.Gray, fontSize = 12.sp) }
                OutlinedButton(onClick = { importLauncher.launch(arrayOf("video/*")) }, enabled = !vm.exporting, shape = RoundedCornerShape(12.dp)) { Icon(Icons.Default.Add, null, Modifier.size(18.dp)); Text(" Add video") }
            }
            if (project.clips.isEmpty()) {
                Surface(color = panel, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) { Text("Choose videos from your device. Your originals stay untouched.", modifier = Modifier.padding(20.dp), color = Color.LightGray, fontSize = 14.sp) }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    project.clips.forEachIndexed { index, item ->
                        Surface(modifier = Modifier.fillMaxWidth().clickable(enabled = !vm.exporting) { vm.select(index) }, shape = RoundedCornerShape(14.dp), color = if (index == vm.selected) Color(0xFF51447F) else panel) {
                            Column(Modifier.padding(14.dp)) { Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Default.Movie, null, Modifier.size(18.dp), tint = accent); Spacer(Modifier.width(6.dp)); Text("CLIP ${index + 1}", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = accent) }; Spacer(Modifier.height(12.dp)); Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp); Text(formatTime(item.end - item.start), fontSize = 12.sp, color = Color.LightGray) }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    Tool("Split", Icons.Default.ContentCut, !vm.exporting) { vm.split(player.currentPosition) }
                    Tool("Copy", Icons.Default.ContentCopy, !vm.exporting) { vm.duplicate() }
                    Tool("Delete", Icons.Default.DeleteOutline, !vm.exporting) { vm.delete() }
                    Tool("Left", Icons.Default.ArrowBack, !vm.exporting && vm.selected > 0) { vm.move(-1) }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    Tool("Right", Icons.Default.ArrowForward, !vm.exporting && vm.selected < project.clips.lastIndex) { vm.move(1) }
                    Tool("Undo", Icons.Default.Undo, !vm.exporting && vm.canUndo) { vm.undo() }
                    Tool("Redo", Icons.Default.Redo, !vm.exporting && vm.canRedo) { vm.redo() }
                }
                if (clip != null) TrimPanel(clip, position, !vm.exporting) { a, b -> vm.trim(a, b) }
                Surface(color = panel, shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("LOOK & TEXT", color = accent, fontWeight = FontWeight.Bold, fontSize = 11.sp, letterSpacing = 1.sp)
                        Text("Applied to every clip during export", color = Color.LightGray, fontSize = 12.sp)
                        OutlinedButton(onClick = { vm.rotate() }, enabled = !vm.exporting) { Icon(Icons.Default.RotateRight, null, Modifier.size(18.dp)); Text("  Rotate ${project.rotation}°") }
                        Text("Brightness  ${"%.1f".format(project.brightness)}", fontSize = 13.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(onClick = { vm.brightness(project.brightness - 0.1f) }, enabled = !vm.exporting && project.brightness > -1f) { Text("−") }
                            OutlinedButton(onClick = { vm.brightness(0f) }, enabled = !vm.exporting && project.brightness != 0f) { Text("Reset") }
                            OutlinedButton(onClick = { vm.brightness(project.brightness + 0.1f) }, enabled = !vm.exporting && project.brightness < 1f) { Text("+") }
                        }
                        OutlinedButton(onClick = { vm.flipHorizontal() }, enabled = !vm.exporting) { Text(if (project.flipHorizontal) "Horizontal flip: on" else "Horizontal flip: off") }
                        OutlinedButton(onClick = { vm.flipVertical() }, enabled = !vm.exporting) { Text(if (project.flipVertical) "Vertical flip: on" else "Vertical flip: off") }
                        Text("Export canvas · fit with black bars", fontSize = 13.sp)
                        listOf(listOf("original", "16:9"), listOf("9:16", "1:1")).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { ratio ->
                                    FilterChip(selected = project.aspect == ratio, onClick = { vm.aspect(ratio) }, enabled = !vm.exporting, label = { Text(if (ratio == "original") "Original" else ratio) })
                                }
                            }
                        }
                        OutlinedTextField(value = project.caption, onValueChange = { vm.caption(it) }, label = { Text("Text overlay (entire video)") }, modifier = Modifier.fillMaxWidth(), enabled = !vm.exporting, maxLines = 3)
                    }
                }
            }
            if (vm.exporting) Surface(color = panel, shape = RoundedCornerShape(16.dp)) { Column(Modifier.fillMaxWidth().padding(16.dp)) { Text(if (vm.progress >= 0) "Rendering ${vm.progress}%" else "Rendering or saving…", fontWeight = FontWeight.Bold); Spacer(Modifier.height(8.dp)); if (vm.progress >= 0) LinearProgressIndicator(progress = { vm.progress / 100f }, modifier = Modifier.fillMaxWidth()) else LinearProgressIndicator(modifier = Modifier.fillMaxWidth()); if (!vm.saving) TextButton(onClick = { vm.cancelExport() }) { Text("Cancel render") } } }
            if (vm.message.isNotBlank()) Surface(color = Color(0xFF343043), shape = RoundedCornerShape(12.dp)) { Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) { Text(vm.message, Modifier.weight(1f), fontSize = 12.sp); TextButton(onClick = { vm.notify("") }) { Text("Dismiss") } } }
            Spacer(Modifier.height(28.dp))
        }
    }
}

@Composable private fun Tool(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, enabled: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, contentPadding = PaddingValues(horizontal = 8.dp)) { Column(horizontalAlignment = Alignment.CenterHorizontally) { Icon(icon, null, Modifier.size(20.dp)); Text(label, fontSize = 10.sp) } }
}
@Composable private fun TrimPanel(clip: Clip, position: Long, enabled: Boolean, apply: (Long, Long) -> Unit) {
    var start by remember(clip) { mutableStateOf("%.3f".format(java.util.Locale.US, clip.start / 1000.0)) }
    var end by remember(clip) { mutableStateOf("%.3f".format(java.util.Locale.US, clip.end / 1000.0)) }
    Surface(color = panel, shape = RoundedCornerShape(16.dp)) { Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("TRIM SELECTED CLIP", color = accent, fontWeight = FontWeight.Bold, fontSize = 11.sp, letterSpacing = 1.sp)
        Text("Source duration ${formatTime(clip.duration)} · Preview playhead ${formatTime(position)}", color = Color.LightGray, fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(start, { start = it }, Modifier.weight(1f), label = { Text("Start (sec)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), enabled = enabled)
            OutlinedTextField(end, { end = it }, Modifier.weight(1f), label = { Text("End (sec)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), enabled = enabled)
        }
        val a = start.toDoubleOrNull(); val b = end.toDoubleOrNull()
        Button(onClick = { if (a != null && b != null) apply((a * 1000).toLong(), (b * 1000).toLong()) }, enabled = enabled && a != null && b != null && a.isFinite() && b.isFinite()) { Text("Apply trim") }
    } }
}
private fun formatTime(ms: Long): String { val s = ms.coerceAtLeast(0) / 1000; return "%02d:%02d".format(s / 60, s % 60) }
