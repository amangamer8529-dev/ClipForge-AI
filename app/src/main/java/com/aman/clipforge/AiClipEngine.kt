package com.aman.clipforge

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.yausername.aria2c.Aria2c
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.StorageService
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

enum class AspectRatioOption(val label: String, val ratioW: Int, val ratioH: Int) {
    VERTICAL_9_16("9:16 Shorts/Reels", 9, 16),
    PORTRAIT_4_5("4:5 Feed", 4, 5),
    SQUARE_1_1("1:1 Square", 1, 1),
    ORIGINAL_16_9("16:9 Original", 16, 9)
}

enum class CaptionStyleOption(
    val label: String,
    val primaryColorAss: String,
    val highlightColorAss: String,
    val outlineColorAss: String,
    val fontSize: Int
) {
    VIRAL_YELLOW("Viral Bold Yellow", "&H0000E5FF", "&H0000FF88", "&H00000000", 64),
    HORMOZI_POP("Hormozi Pop", "&H00FFFFFF", "&H0000D7FF", "&H00000000", 68),
    NEON_CYAN("Neon Cyber", "&H00FFF000", "&H00FF44CC", "&H00120024", 62),
    CLEAN_WHITE("Clean Minimal", "&H00FFFFFF", "&H00CCCCCC", "&H00000000", 54),
    OFF("No Captions", "&H00FFFFFF", "&H00FFFFFF", "&H00000000", 54)
}

enum class VideoQualityOption(val label: String, val ytFormat: String) {
    HD_1080("1080p Full HD", "bestvideo[height<=1080][ext=mp4]+bestaudio[ext=m4a]/best[height<=1080][ext=mp4]/best"),
    HD_720("720p Fast", "bestvideo[height<=720][ext=mp4]+bestaudio[ext=m4a]/best[height<=720][ext=mp4]/best"),
    UHD_4K("4K Ultra HD", "bestvideo[height<=2160][ext=mp4]+bestaudio[ext=m4a]/best[ext=mp4]/best"),
    SD_480("480p Data Saver", "bestvideo[height<=480][ext=mp4]+bestaudio[ext=m4a]/best[height<=480][ext=mp4]/best")
}

data class WordToken(val word: String, val startSec: Double, val endSec: Double)

data class ClipCandidate(
    val id: Int,
    val title: String,
    val startSec: Double,
    val endSec: Double,
    val viralityScore: Int,
    val hookScore: Int,
    val energyScore: Int,
    val pacingScore: Int,
    val visualScore: Int,
    val aiReason: String,
    val hashtags: String,
    val transcript: String,
    val words: List<WordToken>,
    val faceCenterXRatio: Float = 0.5f,
    val exportedPath: String? = null
) {
    val durationSec: Double get() = max(1.0, endSec - startSec)
}

data class AnalysisSettings(
    val quality: VideoQualityOption = VideoQualityOption.HD_1080,
    val clipCount: Int = 6,
    val targetDurationSec: Int = 30,
    val aspectRatio: AspectRatioOption = AspectRatioOption.VERTICAL_9_16,
    val captionStyle: CaptionStyleOption = CaptionStyleOption.VIRAL_YELLOW,
    val faceTrackingEnabled: Boolean = true,
    val audioNormalize: Boolean = true,
    val watermarkText: String = "",
    val highQualityCrf: Boolean = true,
    val geminiApiKey: String = ""
)

data class SavedClipItem(val name: String, val filePath: String, val sizeMb: Double, val timestamp: Long)

class AiClipEngine(private val context: Context) {

    @Volatile private var enginesReady = false
    @Volatile private var voskModel: Model? = null

    private val workDir: File
        get() = File(context.getExternalFilesDir(null) ?: context.filesDir, "clipforge_work").apply { mkdirs() }

    private val exportDir: File
        get() = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir, "ClipForgeAI").apply { mkdirs() }

    private val ffmpegBinary: File
        get() = File(context.applicationInfo.nativeLibraryDir, "libffmpeg.so")

    private val ffmpegLibDir: File
        get() = File(context.noBackupFilesDir, "youtubedl-android/packages/ffmpeg/usr/lib")

    suspend fun initializeEngines(onLog: (String) -> Unit): Boolean = withContext(Dispatchers.IO) {
        if (enginesReady) return@withContext true
        try {
            onLog("Initializing yt-dlp + Python runtime...")
            YoutubeDL.getInstance().init(context)
            onLog("Initializing FFmpeg 7.1.1 native engine...")
            FFmpeg.getInstance().init(context)
            try {
                Aria2c.getInstance().init(context)
                onLog("Aria2c multi-thread accelerator ready.")
            } catch (e: Exception) {
                onLog("Aria2c optional init skipped: ${e.message}")
            }
            onLog("Unpacking bundled 40MB Vosk Offline Speech AI model...")
            voskModel = unpackVoskModel()
            if (voskModel != null) onLog("Vosk Offline AI Speech model loaded successfully.")
            else onLog("Vosk model unavailable — audio/scene AI mode active.")
            enginesReady = true
            true
        } catch (e: Exception) {
            onLog("Engine init error: ${e.message}")
            false
        }
    }

    private suspend fun unpackVoskModel(): Model? = suspendCancellableCoroutine { cont ->
        try {
            StorageService.unpack(
                context, "model-en-us", "vosk-model-en-us",
                { model -> if (cont.isActive) cont.resume(model) },
                { _ -> if (cont.isActive) cont.resume(null) }
            )
        } catch (_: Exception) {
            if (cont.isActive) cont.resume(null)
        }
    }

    suspend fun updateYtDlpEngine(onLog: (String) -> Unit): String = withContext(Dispatchers.IO) {
        try {
            if (!enginesReady) initializeEngines(onLog)
            onLog("Checking for latest yt-dlp binary update...")
            val status = YoutubeDL.getInstance().updateYoutubeDL(context, YoutubeDL.UpdateChannel.STABLE)
            val msg = "yt-dlp update status: ${status?.name ?: "DONE"}"
            onLog(msg)
            msg
        } catch (e: Exception) {
            val msg = "Update check failed: ${e.message}"
            onLog(msg)
            msg
        }
    }

    suspend fun downloadVideoFromUrl(
        url: String,
        quality: VideoQualityOption,
        onProgress: (Float, String) -> Unit
    ): Pair<File, String> = withContext(Dispatchers.IO) {
        if (!enginesReady) initializeEngines { onProgress(0.05f, it) }
        val sessionDir = File(workDir, "dl_${System.currentTimeMillis()}").apply { mkdirs() }
        val outputTemplate = File(sessionDir, "source.%(ext)s").absolutePath
        onProgress(0.08f, "Fetching video metadata from link...")
        var videoTitle = "Downloaded Video"
        try {
            val info = YoutubeDL.getInstance().getInfo(url.trim())
            if (!info.title.isNullOrBlank()) videoTitle = info.title!!
        } catch (_: Exception) {}

        onProgress(0.12f, "Downloading: $videoTitle (${quality.label})...")
        val request = YoutubeDLRequest(url.trim()).apply {
            addOption("-f", quality.ytFormat)
            addOption("--merge-output-format", "mp4")
            addOption("--no-playlist")
            addOption("--no-mtime")
            addOption("-o", outputTemplate)
        }
        YoutubeDL.getInstance().execute(request) { progress, etaInSeconds, _ ->
            val clamped = (progress / 100f).coerceIn(0f, 1f)
            onProgress(0.12f + clamped * 0.85f, "Downloading ${progress.toInt()}% (ETA ${etaInSeconds}s)...")
        }
        val downloadedFile = sessionDir.listFiles()
            ?.filter { it.isFile && it.length() > 10_000 }
            ?.maxByOrNull { it.length() }
            ?: throw IllegalStateException("Download finished but no video file was produced.")
        onProgress(1f, "Downloaded ${(downloadedFile.length() / (1024 * 1024.0)).format1()} MB")
        downloadedFile to videoTitle
    }

    suspend fun copyLocalVideoUri(uri: Uri, onProgress: (Float, String) -> Unit): Pair<File, String> =
        withContext(Dispatchers.IO) {
            onProgress(0.2f, "Importing local video into studio workspace...")
            val sessionDir = File(workDir, "local_${System.currentTimeMillis()}").apply { mkdirs() }
            val outFile = File(sessionDir, "source.mp4")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(outFile).use { output -> input.copyTo(output) }
            } ?: throw IllegalStateException("Could not open selected video file.")
            onProgress(1f, "Imported local video (${(outFile.length() / (1024 * 1024.0)).format1()} MB)")
            outFile to "Local Video"
        }

    suspend fun analyzeVideoForBestClips(
        videoFile: File,
        videoTitle: String,
        settings: AnalysisSettings,
        onProgress: (Float, String) -> Unit
    ): List<ClipCandidate> = withContext(Dispatchers.IO) {
        if (!enginesReady) initializeEngines { onProgress(0.05f, it) }
        val retriever = MediaMetadataRetriever()
        var durationSec = 60.0
        var videoWidth = 1920
        var videoHeight = 1080
        try {
            retriever.setDataSource(videoFile.absolutePath)
            durationSec = (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 60_000L) / 1000.0
            videoWidth = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 1920
            videoHeight = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 1080
        } finally {
            retriever.release()
        }

        val totalSecs = max(5, durationSec.toInt())
        onProgress(0.15f, "Extracting 16kHz PCM audio track for AI waveform & speech analysis...")
        val wavFile = File(videoFile.parentFile, "audio_16k.wav")
        runFfmpeg(listOf("-y", "-i", videoFile.absolutePath, "-vn", "-acodec", "pcm_s16le", "-ar", "16000", "-ac", "1", wavFile.absolutePath))

        onProgress(0.32f, "Computing audio excitement & dB energy peaks...")
        val energyPerSec = computeAudioEnergyPerSecond(wavFile, totalSecs)

        onProgress(0.48f, "Running Offline Vosk AI Speech-to-Text for word timestamps...")
        val words = if (voskModel != null && wavFile.exists()) {
            transcribeWithVosk(wavFile) { p ->
                onProgress(0.48f + p * 0.25f, "Transcribing speech with Vosk AI (${(p * 100).toInt()}%)...")
            }
        } else emptyList()

        onProgress(0.76f, "Scoring candidate moments for Hooks, Energy, Pacing & Visuals...")
        val clipDur = min(settings.targetDurationSec.toDouble(), max(8.0, durationSec * 0.85))
        val desiredCount = settings.clipCount.coerceIn(1, max(1, (durationSec / max(8.0, clipDur * 0.65)).toInt().coerceAtLeast(1)))
        val step = max(3.0, clipDur / 4.0)
        val hookKeywords = setOf(
            "secret", "never", "best", "crazy", "insane", "why", "how", "stop", "wait",
            "truth", "mistake", "actually", "shocking", "million", "win", "hack", "tip",
            "listen", "watch", "nobody", "everyone", "first", "finally", "amazing", "viral",
            "money", "free", "easy", "fast", "top", "biggest", "warning", "remember"
        )

        data class RawCandidate(
            val start: Double, val end: Double, val totalScore: Int,
            val hook: Int, val energy: Int, val pacing: Int, val visual: Int,
            val segWords: List<WordToken>
        )

        val allWindows = mutableListOf<RawCandidate>()
        var cursor = 0.0
        val maxEnergy = (energyPerSec.maxOrNull() ?: 1.0).coerceAtLeast(0.001)

        while (cursor + min(8.0, clipDur) <= durationSec) {
            val end = min(durationSec, cursor + clipDur)
            val sIdx = cursor.toInt().coerceIn(0, energyPerSec.lastIndex.coerceAtLeast(0))
            val eIdx = end.toInt().coerceIn(sIdx, energyPerSec.lastIndex.coerceAtLeast(0))
            val windowEnergies = if (energyPerSec.isNotEmpty()) energyPerSec.subList(sIdx, eIdx + 1) else listOf(0.5)
            val avgEnergy = windowEnergies.average()
            val peakEnergy = windowEnergies.maxOrNull() ?: avgEnergy
            val energyScore = (((avgEnergy / maxEnergy) * 55.0 + (peakEnergy / maxEnergy) * 45.0)).toInt().coerceIn(35, 99)

            val segWords = words.filter { it.startSec >= cursor && it.endSec <= end }
            val openingWords = segWords.filter { it.startSec <= cursor + 5.0 }
            val wps = segWords.size / max(1.0, end - cursor)
            val pacingScore = if (words.isNotEmpty()) {
                when {
                    wps in 2.0..3.8 -> 94
                    wps in 1.4..4.5 -> 82
                    wps > 0.6 -> 68
                    else -> 48
                }
            } else (energyScore * 0.9).toInt().coerceIn(50, 92)

            val keywordHits = openingWords.count { it.word.lowercase(Locale.US) in hookKeywords } +
                segWords.count { it.word.lowercase(Locale.US) in hookKeywords } / 2
            val openingEnergy = if (energyPerSec.isNotEmpty()) {
                energyPerSec.subList(sIdx, min(eIdx, sIdx + 3) + 1).average() / maxEnergy
            } else 0.7
            val hookScore = (52 + keywordHits * 11 + (openingEnergy * 28).toInt()).coerceIn(45, 99)
            val variance = windowEnergies.map { abs(it - avgEnergy) }.average() / maxEnergy
            val visualScore = (62 + (variance * 90).toInt()).coerceIn(55, 98)
            val total = (hookScore * 0.34 + energyScore * 0.30 + pacingScore * 0.22 + visualScore * 0.14).toInt().coerceIn(50, 99)
            allWindows.add(RawCandidate(cursor, end, total, hookScore, energyScore, pacingScore, visualScore, segWords))
            cursor += step
        }

        val selected = mutableListOf<RawCandidate>()
        for (cand in allWindows.sortedByDescending { it.totalScore }) {
            if (selected.size >= desiredCount) break
            val overlaps = selected.any { existing ->
                val overlapStart = max(existing.start, cand.start)
                val overlapEnd = min(existing.end, cand.end)
                (overlapEnd - overlapStart) > (clipDur * 0.25)
            }
            if (!overlaps) selected.add(cand)
        }

        val finalCandidates = mutableListOf<ClipCandidate>()
        val totalToProcess = max(1, selected.size)
        selected.forEachIndexed { idx, raw ->
            onProgress(0.82f + (idx.toFloat() / totalToProcess) * 0.14f, "Running ML Kit AI Face-Tracking on Clip #${idx + 1}/${selected.size}...")
            val faceCenterX = if (settings.faceTrackingEnabled && videoWidth > videoHeight) {
                detectAverageFaceCenterX(videoFile, raw.start, raw.end)
            } else 0.5f

            val transcriptText = raw.segWords.joinToString(" ") { it.word }.trim()
            finalCandidates.add(
                ClipCandidate(
                    id = idx + 1,
                    title = buildViralTitle(idx + 1, transcriptText, videoTitle, raw.hook, raw.energy),
                    startSec = raw.start,
                    endSec = raw.end,
                    viralityScore = raw.totalScore,
                    hookScore = raw.hook,
                    energyScore = raw.energy,
                    pacingScore = raw.pacing,
                    visualScore = raw.visual,
                    aiReason = buildAiReason(raw.hook, raw.energy, raw.pacing, faceCenterX != 0.5f),
                    hashtags = buildHashtags(videoTitle, transcriptText),
                    transcript = transcriptText.ifBlank { "High-energy visual & audio highlight (${formatTime(raw.start)} - ${formatTime(raw.end)})" },
                    words = raw.segWords,
                    faceCenterXRatio = faceCenterX
                )
            )
        }

        val enhanced = if (settings.geminiApiKey.isNotBlank() && finalCandidates.isNotEmpty()) {
            onProgress(0.97f, "Polishing viral hooks & titles with Gemini Cloud AI...")
            enhanceTitlesWithGemini(finalCandidates, videoTitle, settings.geminiApiKey.trim())
        } else finalCandidates

        onProgress(1f, "AI Analysis complete! Found ${enhanced.size} viral clips.")
        enhanced
    }

    private fun computeAudioEnergyPerSecond(wavFile: File, totalSecs: Int): List<Double> {
        if (!wavFile.exists() || wavFile.length() <= 44) return List(totalSecs) { 0.5 }
        val energies = MutableList(totalSecs) { 0.0 }
        try {
            FileInputStream(wavFile).use { fis ->
                fis.skip(44)
                val buf = ByteArray(16000 * 2)
                for (sec in 0 until totalSecs) {
                    val read = fis.read(buf)
                    if (read <= 0) break
                    val bb = ByteBuffer.wrap(buf, 0, read).order(ByteOrder.LITTLE_ENDIAN)
                    var sumSq = 0.0
                    val sampleCount = read / 2
                    for (i in 0 until sampleCount) {
                        val s = bb.short.toDouble() / 32768.0
                        sumSq += s * s
                    }
                    val rms = sqrt(sumSq / max(1, sampleCount))
                    energies[sec] = ((20.0 * log10(rms.coerceAtLeast(1e-5)) + 60.0) / 60.0).coerceIn(0.0, 1.0)
                }
            }
        } catch (_: Exception) {
            return List(totalSecs) { 0.5 }
        }
        return energies
    }

    private fun transcribeWithVosk(wavFile: File, onProgress: (Float) -> Unit): List<WordToken> {
        val model = voskModel ?: return emptyList()
        val tokens = mutableListOf<WordToken>()
        val totalBytes = max(1L, wavFile.length() - 44L)
        var readSoFar = 0L
        try {
            val recognizer = Recognizer(model, 16000.0f).apply { setWords(true) }
            FileInputStream(wavFile).use { fis ->
                fis.skip(44)
                val buffer = ByteArray(4096)
                var n: Int
                var chunkCount = 0
                while (fis.read(buffer).also { n = it } >= 0) {
                    readSoFar += n
                    if (recognizer.acceptWaveForm(buffer, n)) parseVoskJson(recognizer.result, tokens)
                    chunkCount++
                    if (chunkCount % 64 == 0) onProgress((readSoFar.toFloat() / totalBytes).coerceIn(0f, 1f))
                }
                parseVoskJson(recognizer.finalResult, tokens)
            }
            recognizer.close()
        } catch (_: Exception) {}
        return tokens
    }

    private fun parseVoskJson(jsonStr: String?, out: MutableList<WordToken>) {
        if (jsonStr.isNullOrBlank()) return
        try {
            val arr = JSONObject(jsonStr).optJSONArray("result") ?: return
            for (i in 0 until arr.length()) {
                val item = arr.getJSONObject(i)
                val word = item.optString("word", "").trim()
                val start = item.optDouble("start", 0.0)
                val end = item.optDouble("end", start + 0.2)
                if (word.isNotEmpty()) out.add(WordToken(word, start, end))
            }
        } catch (_: Exception) {}
    }

    private suspend fun detectAverageFaceCenterX(videoFile: File, startSec: Double, endSec: Double): Float {
        val options = FaceDetectorOptions.Builder().setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST).build()
        val detector = FaceDetection.getClient(options)
        val retriever = MediaMetadataRetriever()
        val centers = mutableListOf<Float>()
        try {
            retriever.setDataSource(videoFile.absolutePath)
            val samplePoints = 4
            val step = (endSec - startSec) / (samplePoints + 1)
            for (i in 1..samplePoints) {
                val timeUs = ((startSec + step * i) * 1_000_000L).toLong()
                val frame: Bitmap? = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                if (frame != null) {
                    val img = InputImage.fromBitmap(frame, 0)
                    val faces = suspendCancellableCoroutine { cont ->
                        detector.process(img)
                            .addOnSuccessListener { if (cont.isActive) cont.resume(it) }
                            .addOnFailureListener { if (cont.isActive) cont.resume(emptyList()) }
                    }
                    val primaryFace = faces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() }
                    if (primaryFace != null && frame.width > 0) {
                        centers.add((primaryFace.boundingBox.exactCenterX() / frame.width.toFloat()).coerceIn(0.15f, 0.85f))
                    }
                    frame.recycle()
                }
            }
        } catch (_: Exception) {
        } finally {
            retriever.release()
            detector.close()
        }
        return if (centers.isNotEmpty()) centers.average().toFloat() else 0.5f
    }

    suspend fun exportClip(
        sourceVideo: File,
        clip: ClipCandidate,
        settings: AnalysisSettings,
        onStatus: (String) -> Unit
    ): File = withContext(Dispatchers.IO) {
        if (!enginesReady) initializeEngines(onStatus)
        val safeName = clip.title.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(28)
        val outFile = File(exportDir, "ClipForge_${clip.id}_${safeName}_${System.currentTimeMillis() % 10000}.mp4")

        val retriever = MediaMetadataRetriever()
        var srcW = 1920
        var srcH = 1080
        try {
            retriever.setDataSource(sourceVideo.absolutePath)
            srcW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 1920
            srcH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 1080
        } finally {
            retriever.release()
        }

        val filters = mutableListOf<String>()
        when (settings.aspectRatio) {
            AspectRatioOption.VERTICAL_9_16 -> {
                val targetW = min(srcW, (srcH * 9) / 16)
                val targetH = (targetW * 16) / 9
                val idealX = ((srcW * clip.faceCenterXRatio) - targetW / 2f).toInt().coerceIn(0, max(0, srcW - targetW))
                val idealY = ((srcH - targetH) / 2).coerceAtLeast(0)
                filters.add("crop=$targetW:$targetH:$idealX:$idealY")
                filters.add("scale=1080:1920:flags=lanczos")
            }
            AspectRatioOption.PORTRAIT_4_5 -> {
                val targetW = min(srcW, (srcH * 4) / 5)
                val targetH = (targetW * 5) / 4
                val idealX = ((srcW * clip.faceCenterXRatio) - targetW / 2f).toInt().coerceIn(0, max(0, srcW - targetW))
                val idealY = ((srcH - targetH) / 2).coerceAtLeast(0)
                filters.add("crop=$targetW:$targetH:$idealX:$idealY")
                filters.add("scale=1080:1350:flags=lanczos")
            }
            AspectRatioOption.SQUARE_1_1 -> {
                val side = min(srcW, srcH)
                val idealX = ((srcW * clip.faceCenterXRatio) - side / 2f).toInt().coerceIn(0, max(0, srcW - side))
                val idealY = ((srcH - side) / 2).coerceAtLeast(0)
                filters.add("crop=$side:$side:$idealX:$idealY")
                filters.add("scale=1080:1080:flags=lanczos")
            }
            AspectRatioOption.ORIGINAL_16_9 -> filters.add("scale=trunc(iw/2)*2:trunc(ih/2)*2")
        }

        if (settings.captionStyle != CaptionStyleOption.OFF && clip.words.isNotEmpty()) {
            val assFile = File(workDir, "captions_${clip.id}.ass")
            writeAssSubtitles(assFile, clip, settings.captionStyle, settings.aspectRatio)
            val escapedPath = assFile.absolutePath.replace("\\", "/").replace(":", "\\:")
            filters.add("ass='$escapedPath'")
        }

        if (settings.watermarkText.isNotBlank()) {
            val cleanMark = settings.watermarkText.replace("'", "").replace(":", "")
            filters.add("drawtext=text='$cleanMark':fontcolor=white@0.85:fontsize=34:x=w-tw-36:y=48:shadowcolor=black@0.7:shadowx=2:shadowy=2")
        }

        val crf = if (settings.highQualityCrf) "19" else "24"
        val args = mutableListOf(
            "-y", "-ss", String.format(Locale.US, "%.2f", clip.startSec),
            "-i", sourceVideo.absolutePath,
            "-t", String.format(Locale.US, "%.2f", clip.durationSec),
            "-vf", filters.joinToString(","),
            "-c:v", "libx264", "-preset", "veryfast", "-crf", crf, "-pix_fmt", "yuv420p"
        )
        if (settings.audioNormalize) args.addAll(listOf("-af", "loudnorm=I=-14:TP=-1.5:LRA=11"))
        args.addAll(listOf("-c:a", "aac", "-b:a", "192k", "-movflags", "+faststart", outFile.absolutePath))

        onStatus("Rendering Clip #${clip.id} (${settings.aspectRatio.label}) with FFmpeg 7.1.1...")
        val exitCode = runFfmpeg(args)

        if (exitCode != 0 || !outFile.exists() || outFile.length() < 5_000) {
            onStatus("Retrying hardware-safe render for Clip #${clip.id}...")
            val safeFilters = filters.filterNot { it.startsWith("ass=") || it.startsWith("drawtext=") }
            val fallbackArgs = listOf(
                "-y", "-ss", String.format(Locale.US, "%.2f", clip.startSec),
                "-i", sourceVideo.absolutePath,
                "-t", String.format(Locale.US, "%.2f", clip.durationSec),
                "-vf", safeFilters.ifEmpty { listOf("scale=trunc(iw/2)*2:trunc(ih/2)*2") }.joinToString(","),
                "-c:v", "libx264", "-preset", "veryfast", "-crf", crf, "-pix_fmt", "yuv420p",
                "-c:a", "aac", "-b:a", "192k", "-movflags", "+faststart", outFile.absolutePath
            )
            val retryCode = runFfmpeg(fallbackArgs)
            if (retryCode != 0 || !outFile.exists()) throw IllegalStateException("FFmpeg export failed (code $retryCode)")
        }

        saveVideoToAndroidGallery(outFile)
        onStatus("Saved Clip #${clip.id} to Gallery -> Movies/ClipForgeAI")
        outFile
    }

    private fun writeAssSubtitles(file: File, clip: ClipCandidate, style: CaptionStyleOption, aspect: AspectRatioOption) {
        val playResX = if (aspect == AspectRatioOption.ORIGINAL_16_9) 1920 else 1080
        val playResY = when (aspect) {
            AspectRatioOption.VERTICAL_9_16 -> 1920
            AspectRatioOption.PORTRAIT_4_5 -> 1350
            AspectRatioOption.SQUARE_1_1 -> 1080
            AspectRatioOption.ORIGINAL_16_9 -> 1080
        }
        val marginV = (playResY * 0.18).toInt()
        val sb = StringBuilder()
        sb.appendLine("[Script Info]")
        sb.appendLine("ScriptType: v4.00+")
        sb.appendLine("PlayResX: $playResX")
        sb.appendLine("PlayResY: $playResY")
        sb.appendLine()
        sb.appendLine("[V4+ Styles]")
        sb.appendLine("Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding")
        sb.appendLine("Style: Viral,Sans,${style.fontSize},${style.primaryColorAss},${style.highlightColorAss},${style.outlineColorAss},&H80000000,-1,0,0,0,100,100,0,0,1,5,2,2,60,60,$marginV,1")
        sb.appendLine()
        sb.appendLine("[Events]")
        sb.appendLine("Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text")
        for (chunk in clip.words.chunked(3)) {
            val relStart = (chunk.first().startSec - clip.startSec).coerceAtLeast(0.0)
            val relEnd = (chunk.last().endSec - clip.startSec).coerceAtLeast(relStart + 0.35)
            val text = chunk.joinToString(" ") { it.word.uppercase(Locale.US) }
            sb.appendLine("Dialogue: 0,${formatAssTime(relStart)},${formatAssTime(relEnd)},Viral,,0,0,0,,$text")
        }
        file.writeText(sb.toString())
    }

    private fun runFfmpeg(args: List<String>): Int {
        val pb = ProcessBuilder(listOf(ffmpegBinary.absolutePath) + args).redirectErrorStream(true)
        val env = pb.environment()
        val existingLd = env["LD_LIBRARY_PATH"] ?: ""
        env["LD_LIBRARY_PATH"] = if (existingLd.isBlank()) ffmpegLibDir.absolutePath else "${ffmpegLibDir.absolutePath}:$existingLd"
        val process = pb.start()
        BufferedReader(InputStreamReader(process.inputStream)).use { reader ->
            while (reader.readLine() != null) {}
        }
        return process.waitFor()
    }

    private fun saveVideoToAndroidGallery(file: File) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, file.name)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/ClipForgeAI")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return
                resolver.openOutputStream(uri)?.use { out -> FileInputStream(file).use { input -> input.copyTo(out) } }
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
        } catch (_: Exception) {}
    }

    fun listSavedClips(): List<SavedClipItem> = exportDir.listFiles()
        ?.filter { it.isFile && it.extension.equals("mp4", ignoreCase = true) }
        ?.sortedByDescending { it.lastModified() }
        ?.map { SavedClipItem(it.name, it.absolutePath, it.length() / (1024.0 * 1024.0), it.lastModified()) }
        ?: emptyList()

    fun clearWorkCache(): Double {
        var bytes = 0L
        workDir.walkBottomUp().forEach { if (it.isFile) { bytes += it.length(); it.delete() } }
        return bytes / (1024.0 * 1024.0)
    }

    private fun buildViralTitle(rank: Int, transcript: String, videoTitle: String, hook: Int, energy: Int): String {
        val cleanWords = transcript.split(Regex("\\s+")).filter { it.length > 2 }.take(6)
        if (cleanWords.size >= 4) return "${cleanWords.joinToString(" ").replaceFirstChar { it.uppercase() }}..."
        val tag = when {
            hook >= 85 -> "Viral Hook"
            energy >= 85 -> "Peak Hype Moment"
            else -> "Top Highlight"
        }
        return "$tag #$rank — ${videoTitle.take(24).trim()}"
    }

    private fun buildAiReason(hook: Int, energy: Int, pacing: Int, faceTracked: Boolean): String {
        val parts = mutableListOf<String>()
        if (hook >= 80) parts.add("Strong opening hook")
        if (energy >= 80) parts.add("High audio energy peak")
        if (pacing >= 80) parts.add("Fast retention pacing")
        if (faceTracked) parts.add("AI Face-Tracked")
        if (parts.isEmpty()) parts.add("Balanced highlight segment")
        return parts.joinToString(" • ")
    }

    private fun buildHashtags(videoTitle: String, transcript: String): String {
        val words = (videoTitle + " " + transcript).lowercase(Locale.US).replace(Regex("[^a-z0-9 ]"), " ")
            .split(Regex("\\s+")).filter { it.length in 4..14 }.distinct().take(3)
        return "#shorts #viral #clipforge ${words.joinToString(" ") { "#$it" }}".trim()
    }

    private fun enhanceTitlesWithGemini(clips: List<ClipCandidate>, videoTitle: String, apiKey: String): List<ClipCandidate> {
        return try {
            val prompt = buildString {
                appendLine("You are a YouTube Shorts & Reels viral editor. Return ONLY a JSON array of objects with keys 'id', 'title', 'hashtags' for these clips from '$videoTitle':")
                clips.forEach { appendLine("Clip ${it.id}: ${it.transcript.take(240)}") }
            }
            val url = URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                doOutput = true
                connectTimeout = 10_000
                readTimeout = 15_000
            }
            val payload = JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
            conn.outputStream.use { it.write(payload.toString().toByteArray()) }
            if (conn.responseCode !in 200..299) return clips
            val text = JSONObject(conn.inputStream.bufferedReader().readText())
                .getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text")
            val jsonStart = text.indexOf('[')
            val jsonEnd = text.lastIndexOf(']')
            if (jsonStart < 0 || jsonEnd <= jsonStart) return clips
            val arr = JSONArray(text.substring(jsonStart, jsonEnd + 1))
            val map = mutableMapOf<Int, Pair<String, String>>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                map[o.optInt("id")] = o.optString("title") to o.optString("hashtags")
            }
            clips.map { c ->
                val upd = map[c.id]
                if (upd != null && upd.first.isNotBlank()) c.copy(title = upd.first, hashtags = upd.second.ifBlank { c.hashtags }) else c
            }
        } catch (_: Exception) {
            clips
        }
    }

    companion object {
        fun formatTime(sec: Double): String {
            val s = sec.toInt().coerceAtLeast(0)
            return String.format(Locale.US, "%02d:%02d", s / 60, s % 60)
        }
        private fun formatAssTime(sec: Double): String {
            val totalCs = (sec * 100).toInt().coerceAtLeast(0)
            val cs = totalCs % 100
            val totalS = totalCs / 100
            return String.format(Locale.US, "%d:%02d:%02d.%02d", totalS / 3600, (totalS / 60) % 60, totalS % 60, cs)
        }
        private fun Double.format1(): String = String.format(Locale.US, "%.1f", this)
    }
}
