package com.odicut

import android.app.Application
import android.os.Handler
import android.os.Looper
import com.odicut.mcp.LocalMcpServer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.text.SpannableString
import android.graphics.Color
import android.text.style.ForegroundColorSpan
import android.text.style.BackgroundColorSpan
import android.text.style.StyleSpan
import android.graphics.Typeface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.audio.SpeedChangingAudioProcessor
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.audio.ToInt16PcmAudioProcessor
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Brightness
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.OverlaySettings
import androidx.media3.effect.Contrast
import androidx.media3.effect.HslAdjustment
import androidx.media3.effect.Presentation
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.TextOverlay
import androidx.media3.effect.SpeedChangeEffect
import androidx.media3.effect.RgbMatrix
import androidx.media3.effect.VideoCompositorSettings
import androidx.media3.common.util.Size
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class ProjectSnapshot(val id: String, val name: String, val json: String)

data class Project(val clips: List<Clip> = emptyList(), val rotation: Int = 0, val brightness: Float = 0f, val caption: String = "", val flipHorizontal: Boolean = false, val flipVertical: Boolean = false, val aspect: String = "original", val music: MusicTrack? = null, val subtitles: List<SubtitleCue> = emptyList(), val contrast: Float = 0f, val saturation: Float = 0f, val fadeTransitions: Boolean = false, val overlay: OverlayTrack? = null)

@UnstableApi
class EditorViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("odicut_project", 0)
    var project by mutableStateOf(load()); private set
    var snapshots by mutableStateOf(loadSnapshots()); private set
    var selected by mutableStateOf(0); private set
    var message by mutableStateOf(""); private set
    var exporting by mutableStateOf(false); private set
    var progress by mutableStateOf(-1); private set
    var saving by mutableStateOf(false); private set
    val canUndo get() = undo.isNotEmpty()
    val canRedo get() = redo.isNotEmpty()
    private var transformer: Transformer? = null
    var mcpRunning by mutableStateOf(false); private set
    var mcpToken by mutableStateOf(""); private set
    private var mcpServer: LocalMcpServer? = null

    fun startMcp() {
        if (mcpRunning) return
        try {
            lateinit var server: LocalMcpServer
            server = LocalMcpServer { tool, args ->
                val latch = CountDownLatch(1)
                var response = ""
                var failure: Exception? = null
                Handler(Looper.getMainLooper()).post {
                    try {
                        check(mcpRunning && mcpServer === server) { "MCP server stopped" }
                        response = runMcpTool(tool, args)
                    } catch (e: Exception) { failure = e }
                    finally { latch.countDown() }
                }
                check(latch.await(5, TimeUnit.SECONDS)) { "Editor did not respond" }
                failure?.let { throw it }
                response
            }
            server.start(); mcpServer = server; mcpToken = server.token; mcpRunning = true
        } catch (e: Exception) { message = "Could not start MCP: ${e.message}" }
    }
    fun stopMcp() { mcpRunning = false; mcpServer?.stop(); mcpServer = null; mcpToken = "" }
    private fun runMcpTool(name: String, args: JSONObject): String {
        if (name == "get_project") {
            val clips = JSONArray()
            project.clips.forEachIndexed { i, clip -> clips.put(JSONObject().put("index", i).put("name", clip.name).put("startMs", clip.start).put("endMs", clip.end).put("speed", clip.speed.toDouble()).put("volume", clip.volume.toDouble()).put("muted", clip.muted)) }
            return JSONObject().put("clips", clips).put("caption", project.caption).put("hasMusic", project.music != null).put("hasOverlay", project.overlay != null).put("subtitleCount", project.subtitles.size).put("exporting", exporting).toString()
        }
        check(!exporting) { "Cannot edit while exporting" }
        if (name == "set_caption") {
            val text = args.opt("text") as? String ?: error("text must be a string")
            require(text.length <= 500) { "Caption exceeds 500 characters" }
            caption(text); return "Caption updated"
        }
        val number = args.opt("index") as? Number ?: error("index must be an integer")
        val rawIndex = number.toDouble(); require(rawIndex.isFinite() && rawIndex % 1.0 == 0.0 && rawIndex >= 0 && rawIndex < project.clips.size) { "Invalid clip index" }
        val index = rawIndex.toInt(); val clip = project.clips[index]
        val updated = when (name) {
            "set_clip_speed" -> {
                val value = (args.opt("speed") as? Number)?.toFloat() ?: error("speed must be a number")
                require(ClipSpeeds.isSupported(value)) { "Unsupported speed" }
                clip.copy(speed = value)
            }
            "set_clip_volume" -> {
                val value = (args.opt("volume") as? Number)?.toFloat() ?: error("volume must be a number")
                val muted = args.opt("muted") as? Boolean ?: error("muted must be boolean")
                require(ClipVolume.isValid(value)) { "Volume must be between 0 and 1" }
                clip.copy(volume = value, muted = muted)
            }
            else -> error("Unknown tool")
        }
        change(project.copy(clips = project.clips.toMutableList().also { it[index] = updated }))
        return "Clip $index updated"
    }
    private val undo = ArrayDeque<Project>()
    private val redo = ArrayDeque<Project>()
    private fun load(): Project = try { parseProject(prefs.getString("project", "{}") ?: "{}") } catch (_: Exception) { Project() }
    private fun parseProject(json: String): Project {
        val o = JSONObject(json)
        val a = o.optJSONArray("clips") ?: JSONArray()
        return Project((0 until a.length()).map { i -> a.getJSONObject(i).let { Clip(it.getString("uri"), it.getString("name"), it.getLong("duration"), it.getLong("start"), it.getLong("end"), ClipSpeeds.fromStored(it.optDouble("speed", 1.0)), ClipVolume.fromStored(it.optDouble("volume", 1.0)), it.optBoolean("muted", false)) } }, o.optInt("rotation", 0), o.optDouble("brightness", 0.0).toFloat().coerceIn(-1f, 1f), o.optString("caption", ""), o.optBoolean("flipHorizontal", false), o.optBoolean("flipVertical", false), o.optString("aspect", "original").takeIf { it in listOf("original", "16:9", "9:16", "1:1") } ?: "original",
            o.optJSONObject("music")?.let { MusicTrack(it.getString("uri"), it.getString("name"), it.getLong("duration"), ClipVolume.fromStored(it.optDouble("volume", 0.5))) },
            (o.optJSONArray("subtitles") ?: JSONArray()).let { array -> (0 until minOf(array.length(), 500)).map { i -> array.getJSONObject(i).let { SubtitleCue(it.getLong("start"), it.getLong("end"), it.getString("text")) } } },
            o.optDouble("contrast", 0.0).toFloat().coerceIn(-1f, 1f), o.optDouble("saturation", 0.0).toFloat().coerceIn(-100f, 100f), o.optBoolean("fadeTransitions", false),
            o.optJSONObject("overlay")?.let { OverlayTrack(it.getString("uri"), it.getString("name"), it.getLong("duration"), it.optString("corner", "top-right").takeIf(OverlayCorners::valid) ?: "top-right") })
    }
    private fun loadSnapshots(): List<ProjectSnapshot> = try {
        val a = JSONArray(prefs.getString("snapshots", "[]") ?: "[]")
        (0 until minOf(a.length(), 30)).map { i -> a.getJSONObject(i).let { ProjectSnapshot(it.getString("id"), it.getString("name"), it.getString("json")) } }
    } catch (_: Exception) { emptyList() }
    private fun saveSnapshots() {
        val a = JSONArray()
        snapshots.forEach { a.put(JSONObject().put("id", it.id).put("name", it.name).put("json", it.json)) }
        prefs.edit().putString("snapshots", a.toString()).apply()
    }
    fun saveSnapshot(name: String) {
        if (exporting) return
        val label = name.trim().take(60)
        if (label.isEmpty()) { message = "Enter a project name."; return }
        if (snapshots.size >= 30) { message = "Maximum 30 saved snapshots; delete one first."; return }
        save()
        val json = prefs.getString("project", "{}") ?: "{}"
        snapshots = listOf(ProjectSnapshot(java.util.UUID.randomUUID().toString(), label, json)) + snapshots
        saveSnapshots(); message = "Project snapshot saved."
    }
    fun openSnapshot(id: String) {
        if (exporting) return
        val snapshot = snapshots.firstOrNull { it.id == id } ?: return
        try { change(parseProject(snapshot.json)); selected = 0; message = "Opened ${snapshot.name}." }
        catch (e: Exception) { message = "Could not open project snapshot: ${e.message}" }
    }
    fun deleteSnapshot(id: String) {
        if (exporting) return
        snapshots = snapshots.filterNot { it.id == id }; saveSnapshots()
    }
    private fun save() {
        val a = JSONArray()
        project.clips.forEach { a.put(JSONObject().put("uri", it.uri).put("name", it.name).put("duration", it.duration).put("start", it.start).put("end", it.end).put("speed", it.speed.toDouble()).put("volume", it.volume.toDouble()).put("muted", it.muted)) }
        val music = project.music?.let { JSONObject().put("uri", it.uri).put("name", it.name).put("duration", it.duration).put("volume", it.volume.toDouble()) }
        val overlay = project.overlay?.let { JSONObject().put("uri", it.uri).put("name", it.name).put("duration", it.duration).put("corner", it.corner) }
        val subtitles = JSONArray().also { array -> project.subtitles.forEach { cue -> array.put(JSONObject().put("start", cue.startMs).put("end", cue.endMs).put("text", cue.text)) } }
        prefs.edit().putString("project", JSONObject().put("clips", a).put("rotation", project.rotation).put("brightness", project.brightness.toDouble()).put("caption", project.caption).put("flipHorizontal", project.flipHorizontal).put("flipVertical", project.flipVertical).put("aspect", project.aspect).put("music", music ?: JSONObject.NULL).put("subtitles", subtitles).put("contrast", project.contrast.toDouble()).put("saturation", project.saturation.toDouble()).put("fadeTransitions", project.fadeTransitions).put("overlay", overlay ?: JSONObject.NULL).toString()).apply()
    }
    private fun change(p: Project) {
        if (exporting || p == project) return
        undo.addLast(project); if (undo.size > 50) undo.removeFirst()
        redo.clear(); project = p; selected = selected.coerceIn(0, (p.clips.size - 1).coerceAtLeast(0)); save()
    }
    fun undo() { if (!exporting && undo.isNotEmpty()) { redo.addLast(project); project = undo.removeLast(); selected = selected.coerceIn(0, (project.clips.size - 1).coerceAtLeast(0)); save() } }
    fun redo() { if (!exporting && redo.isNotEmpty()) { undo.addLast(project); project = redo.removeLast(); selected = selected.coerceIn(0, (project.clips.size - 1).coerceAtLeast(0)); save() } }
    fun select(i: Int) { if (!exporting && i in project.clips.indices) selected = i }
    fun notify(text: String) { message = text }
    fun import(uris: List<Uri>) {
        if (exporting) return
        val context = getApplication<Application>()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                uris.mapNotNull { uri ->
                    try {
                        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        val retriever = MediaMetadataRetriever()
                        val duration = try { retriever.setDataSource(context, uri); retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0 } finally { retriever.release() }
                        if (duration <= 0) null else {
                            var name = uri.lastPathSegment ?: "Video"
                            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) name = it.getString(0) ?: name }
                            Clip(uri.toString(), name, duration)
                        }
                    } catch (_: Exception) { null }
                }
            }
            if (result.isNotEmpty()) { change(project.copy(clips = project.clips + result)); selected = project.clips.size - result.size }
            if (result.size != uris.size) message = "Some files could not be opened or have no duration. Select accessible video files."
        }
    }
    fun importMusic(uri: Uri) {
        if (exporting) return
        val context = getApplication<Application>()
        viewModelScope.launch {
            val music = withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    val extractor = MediaExtractor()
                    val hasAudio = try {
                        extractor.setDataSource(context, uri, null)
                        (0 until extractor.trackCount).any { index ->
                            extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
                        }
                    } finally { extractor.release() }
                    val retriever = MediaMetadataRetriever()
                    val duration = try { retriever.setDataSource(context, uri); retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0 } finally { retriever.release() }
                    if (!hasAudio || duration <= 0) null else {
                        var name = uri.lastPathSegment ?: "Music"
                        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) name = it.getString(0) ?: name }
                        MusicTrack(uri.toString(), name, duration)
                    }
                } catch (_: Exception) { null }
            }
            if (exporting) return@launch
            if (music == null) message = "Could not open this audio file. Choose an accessible audio file with a supported duration."
            else change(project.copy(music = music))
        }
    }
    fun musicVolume(volume: Float) {
        val music = project.music ?: return
        if (ClipVolume.isValid(volume)) change(project.copy(music = music.copy(volume = volume)))
    }
    fun removeMusic() { if (project.music != null) change(project.copy(music = null)) }

    fun importOverlay(uri: Uri) {
        if (exporting) return
        val context = getApplication<Application>()
        viewModelScope.launch {
            val overlay = withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    val extractor = MediaExtractor()
                    val hasVideo = try { extractor.setDataSource(context, uri, null); (0 until extractor.trackCount).any { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true } } finally { extractor.release() }
                    val retriever = MediaMetadataRetriever()
                    val duration = try { retriever.setDataSource(context, uri); retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0 } finally { retriever.release() }
                    if (!hasVideo || duration <= 0) null else {
                        var name = uri.lastPathSegment ?: "Overlay video"
                        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) name = it.getString(0) ?: name }
                        OverlayTrack(uri.toString(), name, duration)
                    }
                } catch (_: Exception) { null }
            }
            if (exporting) return@launch
            if (overlay == null) message = "Could not open the overlay video."
            else change(project.copy(overlay = overlay))
        }
    }
    fun overlayCorner(corner: String) { val overlay = project.overlay ?: return; if (OverlayCorners.valid(corner)) change(project.copy(overlay = overlay.copy(corner = corner))) }
    fun removeOverlay() = change(project.copy(overlay = null))

    fun importSubtitles(uri: Uri) {
        if (exporting) return
        val context = getApplication<Application>()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                        val output = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            require(output.size() <= 262144) { "Subtitle file is too large" }
                        }
                        output.toByteArray()
                    } ?: error("Cannot open file")
                    require(bytes.size <= 262144) { "Subtitle file is too large" }
                    val text = Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString()
                    SrtParser.parse(text)
                }
            }
            if (exporting) return@launch
            result.fold(onSuccess = { change(project.copy(subtitles = it)); message = "Imported ${it.size} subtitles for export." }, onFailure = { message = "Subtitle import failed: ${it.message}" })
        }
    }
    fun removeSubtitles() = change(project.copy(subtitles = emptyList()))
    fun transitions(enabled: Boolean) = change(project.copy(fadeTransitions = enabled))
    fun color(contrast: Float, saturation: Float) {
        if (contrast.isFinite() && saturation.isFinite()) change(project.copy(contrast = contrast.coerceIn(-1f, 1f), saturation = saturation.coerceIn(-100f, 100f)))
    }

    fun trim(start: Long, end: Long) {
        val c = project.clips.getOrNull(selected) ?: return
        if (start < 0 || end > c.duration || end - start < 100) { message = "Invalid trim: use a range of at least 0.1 seconds within the source."; return }
        change(project.copy(clips = project.clips.toMutableList().also { it[selected] = c.copy(start = start, end = end) }))
    }
    fun split(relativeMs: Long) {
        val c = project.clips.getOrNull(selected) ?: return
        val point = c.start + relativeMs
        if (point - c.start < 100 || c.end - point < 100) { message = "Move the preview playhead inside the clip before splitting."; return }
        val clips = project.clips.toMutableList(); clips[selected] = c.copy(end = point); clips.add(selected + 1, c.copy(start = point)); change(project.copy(clips = clips)); selected++
    }
    fun delete() { if (project.clips.isNotEmpty()) change(project.copy(clips = project.clips.toMutableList().also { it.removeAt(selected) })) }
    fun duplicate() { val c = project.clips.getOrNull(selected) ?: return; change(project.copy(clips = project.clips.toMutableList().also { it.add(selected + 1, c) })); selected++ }
    fun move(delta: Int) { val to = selected + delta; if (to !in project.clips.indices) return; val items = project.clips.toMutableList(); val c = items.removeAt(selected); items.add(to, c); change(project.copy(clips = items)); selected = to }
    fun clipSettings(speed: Float, volume: Float, muted: Boolean) {
        val clip = project.clips.getOrNull(selected) ?: return
        if (!ClipSpeeds.isSupported(speed) || !ClipVolume.isValid(volume)) return
        change(project.copy(clips = project.clips.toMutableList().also { it[selected] = clip.copy(speed = speed, volume = volume, muted = muted) }))
    }
    fun rotate() = change(project.copy(rotation = (project.rotation + 90) % 360))
    fun flipHorizontal() = change(project.copy(flipHorizontal = !project.flipHorizontal))
    fun flipVertical() = change(project.copy(flipVertical = !project.flipVertical))
    fun aspect(value: String) { if (value in listOf("original", "16:9", "9:16", "1:1")) change(project.copy(aspect = value)) }
    fun brightness(value: Float) = change(project.copy(brightness = value.coerceIn(-1f, 1f)))
    fun caption(value: String) = change(project.copy(caption = value.take(500)))
    fun clear() { change(Project()); selected = 0 }
    fun cancelExport() { if (saving || transformer == null) return; transformer?.cancel(); transformer = null; exporting = false; progress = -1; File(getApplication<Application>().cacheDir, "odicut-export.mp4").delete(); message = "Export cancelled." }

    fun export(destination: Uri) {
        if (exporting || project.clips.isEmpty()) return
        if (project.clips.any { it.uri == destination.toString() } || project.music?.uri == destination.toString() || project.overlay?.uri == destination.toString()) { message = "Choose a new destination; source videos cannot be overwritten."; return }
        val app = getApplication<Application>()
        val snapshot = project
        val file = File(app.cacheDir, "odicut-export.mp4")
        file.delete(); exporting = true; progress = -1
        try {
            val videoEffects = mutableListOf<Effect>()
            if (snapshot.rotation != 0 || snapshot.flipHorizontal || snapshot.flipVertical) videoEffects.add(
                ScaleAndRotateTransformation.Builder().setRotationDegrees(snapshot.rotation.toFloat())
                    .setScale(if (snapshot.flipHorizontal) -1f else 1f, if (snapshot.flipVertical) -1f else 1f).build()
            )
            when (snapshot.aspect) {
                "16:9" -> videoEffects.add(Presentation.createForWidthAndHeight(1280, 720, Presentation.LAYOUT_SCALE_TO_FIT))
                "9:16" -> videoEffects.add(Presentation.createForWidthAndHeight(720, 1280, Presentation.LAYOUT_SCALE_TO_FIT))
                "1:1" -> videoEffects.add(Presentation.createForWidthAndHeight(720, 720, Presentation.LAYOUT_SCALE_TO_FIT))
            }
            if (snapshot.brightness != 0f) videoEffects.add(Brightness(snapshot.brightness))
            if (snapshot.contrast != 0f) videoEffects.add(Contrast(snapshot.contrast))
            if (snapshot.saturation != 0f) videoEffects.add(HslAdjustment.Builder().adjustSaturation(snapshot.saturation).build())
            if (snapshot.caption.isNotBlank()) {
                val text = SpannableString(snapshot.caption)
                text.setSpan(ForegroundColorSpan(Color.WHITE), 0, text.length, 0)
                text.setSpan(StyleSpan(Typeface.BOLD), 0, text.length, 0)
                videoEffects.add(OverlayEffect(listOf(TextOverlay.createStaticTextOverlay(text))))
            }
            val items = snapshot.clips.map { c ->
                val media = MediaItem.Builder().setUri(c.uri).setClippingConfiguration(MediaItem.ClippingConfiguration.Builder().setStartPositionMs(c.start).setEndPositionMs(c.end).build()).build()
                val provider = object : SpeedProvider {
                    override fun getSpeed(timeUs: Long): Float = c.speed
                    override fun getNextSpeedChangeTimeUs(timeUs: Long): Long = C.TIME_UNSET
                }
                val audioEffects = mutableListOf<AudioProcessor>()
                if (snapshot.music != null) audioEffects.add(ToInt16PcmAudioProcessor())
                if (c.speed != 1f) audioEffects.add(SpeedChangingAudioProcessor(provider))
                if (c.effectiveVolume != 1f) {
                    // Keep the audio track present (including mute) so other clips stay in sync.
                    // Media3's channel mixer handles 16-bit PCM and reports unsupported formats.
                    val mixer = ChannelMixingAudioProcessor()
                    for (channels in 1..8) {
                        mixer.putChannelMixingMatrix(ChannelMixingMatrix.create(channels, channels).scaleBy(c.effectiveVolume))
                    }
                    audioEffects.add(mixer)
                }
                val clipEffects = if (c.speed == 1f) videoEffects.toList() else listOf(SpeedChangeEffect(provider)) + videoEffects
                EditedMediaItem.Builder(media).setEffects(Effects(audioEffects, clipEffects)).build()
            }
            val mainSequence = EditedMediaItemSequence.Builder(items).build()
            val sequences = mutableListOf<EditedMediaItemSequence>()
            val overlayTrack = snapshot.overlay
            if (overlayTrack != null) {
                // In Media3 1.5 the first registered video is both primary and topmost.
                // Looping it keeps it present for the entire main timeline.
                val overlayMedia = MediaItem.Builder().setUri(overlayTrack.uri).build()
                val overlayItem = EditedMediaItem.Builder(overlayMedia).setRemoveAudio(true).build()
                sequences.add(EditedMediaItemSequence.Builder(overlayItem).setIsLooping(true).build())
            }
            sequences.add(mainSequence)
            snapshot.music?.let { music ->
                val endMs = musicDurationForExport(music, snapshot.clips)
                check(endMs > 0) { "Timeline is too short for music." }
                val musicMedia = MediaItem.Builder().setUri(music.uri).setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder().setStartPositionMs(0).setEndPositionMs(endMs).build()
                ).build()
                val mixer = ChannelMixingAudioProcessor()
                for (channels in 1..8) mixer.putChannelMixingMatrix(ChannelMixingMatrix.create(channels, channels).scaleBy(music.volume))
                val musicItem = EditedMediaItem.Builder(musicMedia).setRemoveVideo(true)
                    .setEffects(Effects(listOf(ToInt16PcmAudioProcessor(), mixer), emptyList())).build()
                sequences.add(EditedMediaItemSequence.Builder(musicItem).build())
            }
            val compositionBuilder = Composition.Builder(sequences)
            if (snapshot.music != null) compositionBuilder.experimentalSetForceAudioTrack(true)
            if (overlayTrack != null) {
                val x = if (overlayTrack.corner.endsWith("right")) 0.95f else -0.95f
                val y = if (overlayTrack.corner.startsWith("top")) 0.95f else -0.95f
                val overlaySettings = OverlaySettings.Builder().setScale(0.35f, 0.35f)
                    .setBackgroundFrameAnchor(x, y).setOverlayFrameAnchor(if (x > 0) 1f else -1f, if (y > 0) 1f else -1f).build()
                val mainSettings = OverlaySettings.Builder().build()
                compositionBuilder.setVideoCompositorSettings(object : VideoCompositorSettings {
                    override fun getOutputSize(inputSizes: List<Size>): Size = inputSizes[1]
                    override fun getOverlaySettings(inputId: Int, presentationTimeUs: Long): OverlaySettings = if (inputId == 0) overlaySettings else mainSettings
                })
            }
            val compositionEffects = mutableListOf<Effect>()
            if (snapshot.fadeTransitions && snapshot.clips.size > 1) {
                compositionEffects.add(object : RgbMatrix {
                    override fun getMatrix(presentationTimeUs: Long, useHdr: Boolean): FloatArray {
                        val gain = transitionGain(snapshot.clips, presentationTimeUs / 1000)
                        return floatArrayOf(gain, 0f, 0f, 0f, 0f, gain, 0f, 0f, 0f, 0f, gain, 0f, 0f, 0f, 0f, 1f)
                    }
                })
            }
            if (snapshot.subtitles.isNotEmpty()) {
                val visible = OverlaySettings.Builder().setBackgroundFrameAnchor(0f, -0.75f).build()
                val hidden = OverlaySettings.Builder().setAlphaScale(0f).build()
                val overlay = object : TextOverlay() {
                    override fun getText(presentationTimeUs: Long): SpannableString {
                        val cue = SrtParser.cueAt(snapshot.subtitles, presentationTimeUs / 1000)
                        return SpannableString(cue?.text ?: " ").also { text ->
                            if (cue != null) {
                                text.setSpan(ForegroundColorSpan(Color.WHITE), 0, text.length, 0)
                                text.setSpan(BackgroundColorSpan(Color.BLACK), 0, text.length, 0)
                            }
                        }
                    }
                    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings =
                        if (SrtParser.cueAt(snapshot.subtitles, presentationTimeUs / 1000) == null) hidden else visible
                }
                compositionEffects.add(OverlayEffect(listOf(overlay)))
            }
            if (compositionEffects.isNotEmpty()) compositionBuilder.setEffects(Effects(emptyList(), compositionEffects))
            val composition = compositionBuilder.build()
            transformer = Transformer.Builder(app).setVideoMimeType(MimeTypes.VIDEO_H264).setAudioMimeType(MimeTypes.AUDIO_AAC).addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    transformer = null; saving = true
                    viewModelScope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                app.contentResolver.openOutputStream(destination, "w")?.use { out -> file.inputStream().use { it.copyTo(out) } } ?: error("Cannot open destination")
                            }
                            message = "Export saved successfully."
                        } catch (e: Exception) { message = "Could not save export: ${e.message}. Destination may contain a partial file." }
                        finally { file.delete(); saving = false; exporting = false; progress = -1 }
                    }
                }
                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    transformer = null; file.delete(); exporting = false; progress = -1; message = "Export failed: ${exportException.message}. The destination may be empty."
                }
            }).build()
            transformer!!.start(composition, file.absolutePath)
            viewModelScope.launch {
                val holder = ProgressHolder()
                while (transformer != null) {
                    val state = transformer?.getProgress(holder)
                    progress = if (state == Transformer.PROGRESS_STATE_AVAILABLE) holder.progress else -1
                    delay(500)
                }
            }
        } catch (e: Exception) { transformer = null; file.delete(); exporting = false; message = "Export failed: ${e.message}. The destination may be empty." }
    }
    override fun onCleared() { stopMcp(); transformer?.cancel(); super.onCleared() }
}
