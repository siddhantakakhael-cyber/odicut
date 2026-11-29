package com.odicut

import android.app.Application
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.text.SpannableString
import android.graphics.Color
import android.text.style.ForegroundColorSpan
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
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Brightness
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.TextOverlay
import androidx.media3.effect.SpeedChangeEffect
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

data class Project(val clips: List<Clip> = emptyList(), val rotation: Int = 0, val brightness: Float = 0f, val caption: String = "", val flipHorizontal: Boolean = false, val flipVertical: Boolean = false, val aspect: String = "original")

@UnstableApi
class EditorViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("odicut_project", 0)
    var project by mutableStateOf(load()); private set
    var selected by mutableStateOf(0); private set
    var message by mutableStateOf(""); private set
    var exporting by mutableStateOf(false); private set
    var progress by mutableStateOf(-1); private set
    var saving by mutableStateOf(false); private set
    val canUndo get() = undo.isNotEmpty()
    val canRedo get() = redo.isNotEmpty()
    private var transformer: Transformer? = null
    private val undo = ArrayDeque<Project>()
    private val redo = ArrayDeque<Project>()
    private fun load(): Project = try {
        val o = JSONObject(prefs.getString("project", "{}") ?: "{}")
        val a = o.optJSONArray("clips") ?: JSONArray()
        Project((0 until a.length()).map { i -> a.getJSONObject(i).let { Clip(it.getString("uri"), it.getString("name"), it.getLong("duration"), it.getLong("start"), it.getLong("end"), ClipSpeeds.fromStored(it.optDouble("speed", 1.0)), ClipVolume.fromStored(it.optDouble("volume", 1.0)), it.optBoolean("muted", false)) } }, o.optInt("rotation", 0), o.optDouble("brightness", 0.0).toFloat().coerceIn(-1f, 1f), o.optString("caption", ""), o.optBoolean("flipHorizontal", false), o.optBoolean("flipVertical", false), o.optString("aspect", "original").takeIf { it in listOf("original", "16:9", "9:16", "1:1") } ?: "original")
    } catch (_: Exception) { Project() }
    private fun save() {
        val a = JSONArray()
        project.clips.forEach { a.put(JSONObject().put("uri", it.uri).put("name", it.name).put("duration", it.duration).put("start", it.start).put("end", it.end).put("speed", it.speed.toDouble()).put("volume", it.volume.toDouble()).put("muted", it.muted)) }
        prefs.edit().putString("project", JSONObject().put("clips", a).put("rotation", project.rotation).put("brightness", project.brightness.toDouble()).put("caption", project.caption).put("flipHorizontal", project.flipHorizontal).put("flipVertical", project.flipVertical).put("aspect", project.aspect).toString()).apply()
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
        if (project.clips.any { it.uri == destination.toString() }) { message = "Choose a new destination; source videos cannot be overwritten."; return }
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
            val composition = Composition.Builder(EditedMediaItemSequence.Builder(items).build()).build()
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
    override fun onCleared() { transformer?.cancel(); super.onCleared() }
}
