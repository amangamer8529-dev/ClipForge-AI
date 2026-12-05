package com.aman.clipforge

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

private val BgDark = Color(0xFF0A0C12)
private val SurfaceDark = Color(0xFF141824)
private val CardDark = Color(0xFF1C2233)
private val AccentPurple = Color(0xFF7C4DFF)
private val AccentCyan = Color(0xFF00E5FF)
private val AccentGreen = Color(0xFF00E676)
private val AccentGold = Color(0xFFFFD54F)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sharedUrl = if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            intent.getStringExtra(Intent.EXTRA_TEXT) ?: ""
        } else ""

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = AccentPurple,
                    secondary = AccentCyan,
                    background = BgDark,
                    surface = SurfaceDark,
                    onBackground = Color.White,
                    onSurface = Color.White
                )
            ) {
                ClipForgeApp(initialUrl = sharedUrl)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ClipForgeApp(initialUrl: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val engine = remember { AiClipEngine(context) }

    var selectedTab by remember { mutableIntStateOf(0) }
    var urlInput by remember { mutableStateOf(initialUrl) }
    var settings by remember { mutableStateOf(AnalysisSettings()) }
    var isBusy by remember { mutableStateOf(false) }
    var progressValue by remember { mutableFloatStateOf(0f) }
    var statusText by remember { mutableStateOf("Ready — Paste any YouTube, Instagram, TikTok, or video link") }
    var enginesInitialized by remember { mutableStateOf(false) }

    var activeVideoFile by remember { mutableStateOf<File?>(null) }
    var activeVideoTitle by remember { mutableStateOf("") }
    val clips = remember { mutableStateListOf<ClipCandidate>() }
    var previewClip by remember { mutableStateOf<ClipCandidate?>(null) }
    val savedClips = remember { mutableStateListOf<SavedClipItem>() }
    val logs = remember { mutableStateListOf<String>() }

    fun addLog(msg: String) {
        statusText = msg
        logs.add(0, msg)
        if (logs.size > 40) logs.removeAt(logs.lastIndex)
    }

    LaunchedEffect(Unit) {
        savedClips.clear()
        savedClips.addAll(engine.listSavedClips())
        val ok = engine.initializeEngines { addLog(it) }
        enginesInitialized = ok
        if (ok) addLog("All AI & Video Engines Online (yt-dlp + FFmpeg 7.1 + Vosk AI + ML Kit)")
    }

    val videoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                isBusy = true
                clips.clear()
                previewClip = null
                try {
                    val (file, title) = engine.copyLocalVideoUri(uri) { p, m ->
                        progressValue = p * 0.25f
                        addLog(m)
                    }
                    activeVideoFile = file
                    activeVideoTitle = title
                    val found = engine.analyzeVideoForBestClips(file, title, settings) { p, m ->
                        progressValue = 0.25f + p * 0.75f
                        addLog(m)
                    }
                    clips.addAll(found)
                    previewClip = found.firstOrNull()
                    selectedTab = 1
                } catch (e: Exception) {
                    addLog("Error: ${e.message}")
                    Toast.makeText(context, "Error: ${e.message}", Toast.LENGTH_LONG).show()
                } finally {
                    isBusy = false
                }
            }
        }
    }

    Scaffold(
        containerColor = BgDark,
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier.size(34.dp).clip(RoundedCornerShape(10.dp))
                                .background(Brush.linearGradient(listOf(AccentPurple, AccentCyan))),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                        }
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("ClipForge AI Pro", fontWeight = FontWeight.ExtraBold, fontSize = 18.sp, color = Color.White)
                            Text("On-Device AI Clipper • Created by Aman", fontSize = 11.sp, color = AccentCyan)
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = SurfaceDark)
            )
        },
        bottomBar = {
            NavigationBar(containerColor = SurfaceDark) {
                NavigationBarItem(selected = selectedTab == 0, onClick = { selectedTab = 0 }, icon = { Icon(Icons.Default.Link, null) }, label = { Text("Create") })
                NavigationBarItem(selected = selectedTab == 1, onClick = { selectedTab = 1 }, icon = { Icon(Icons.Default.ContentCut, null) }, label = { Text("AI Clips (${clips.size})") })
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { savedClips.clear(); savedClips.addAll(engine.listSavedClips()); selectedTab = 2 },
                    icon = { Icon(Icons.Default.VideoLibrary, null) },
                    label = { Text("Exports") }
                )
                NavigationBarItem(selected = selectedTab == 3, onClick = { selectedTab = 3 }, icon = { Icon(Icons.Default.Settings, null) }, label = { Text("Studio") })
            }
        }
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            if (isBusy) {
                Column(modifier = Modifier.fillMaxWidth().background(CardDark).padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text(statusText, color = AccentCyan, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text("${(progressValue * 100).toInt()}%", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { progressValue.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                        color = AccentCyan,
                        trackColor = BgDark
                    )
                }
            }

            when (selectedTab) {
                0 -> CreateTab(
                    urlInput = urlInput, onUrlChange = { urlInput = it },
                    settings = settings, onSettingsChange = { settings = it },
                    isBusy = isBusy, enginesReady = enginesInitialized, logs = logs,
                    onPickLocal = { videoPicker.launch("video/*") },
                    onStartAnalysis = {
                        if (urlInput.isBlank()) {
                            Toast.makeText(context, "Paste a YouTube or video URL first!", Toast.LENGTH_SHORT).show()
                            return@CreateTab
                        }
                        scope.launch {
                            isBusy = true
                            clips.clear()
                            previewClip = null
                            try {
                                val (file, title) = engine.downloadVideoFromUrl(urlInput, settings.quality) { p, m ->
                                    progressValue = p * 0.45f; addLog(m)
                                }
                                activeVideoFile = file
                                activeVideoTitle = title
                                val found = engine.analyzeVideoForBestClips(file, title, settings) { p, m ->
                                    progressValue = 0.45f + p * 0.55f; addLog(m)
                                }
                                clips.addAll(found)
                                previewClip = found.firstOrNull()
                                selectedTab = 1
                            } catch (e: Exception) {
                                addLog("Pipeline Error: ${e.message}")
                                Toast.makeText(context, "Error: ${e.message}", Toast.LENGTH_LONG).show()
                            } finally {
                                isBusy = false
                            }
                        }
                    }
                )
                1 -> ClipsStudioTab(
                    sourceFile = activeVideoFile, videoTitle = activeVideoTitle,
                    clips = clips, previewClip = previewClip,
                    onSelectPreview = { previewClip = it },
                    onUpdateClip = { updated ->
                        val i = clips.indexOfFirst { it.id == updated.id }
                        if (i >= 0) clips[i] = updated
                        if (previewClip?.id == updated.id) previewClip = updated
                    },
                    isBusy = isBusy,
                    onExportSingle = { clip ->
                        val src = activeVideoFile ?: return@ClipsStudioTab
                        scope.launch {
                            isBusy = true; progressValue = 0.2f
                            try {
                                val out = engine.exportClip(src, clip, settings) { addLog(it) }
                                val idx = clips.indexOfFirst { it.id == clip.id }
                                if (idx >= 0) clips[idx] = clip.copy(exportedPath = out.absolutePath)
                                savedClips.clear(); savedClips.addAll(engine.listSavedClips())
                                Toast.makeText(context, "Exported Clip #${clip.id} to Gallery!", Toast.LENGTH_SHORT).show()
                            } catch (e: Exception) {
                                addLog("Export failed: ${e.message}")
                                Toast.makeText(context, "Export failed: ${e.message}", Toast.LENGTH_LONG).show()
                            } finally {
                                progressValue = 1f; isBusy = false
                            }
                        }
                    },
                    onBatchExportAll = {
                        val src = activeVideoFile ?: return@ClipsStudioTab
                        scope.launch {
                            isBusy = true
                            try {
                                clips.forEachIndexed { idx, clip ->
                                    progressValue = idx.toFloat() / clips.size.coerceAtLeast(1)
                                    val out = engine.exportClip(src, clip, settings) { addLog(it) }
                                    clips[idx] = clip.copy(exportedPath = out.absolutePath)
                                }
                                savedClips.clear(); savedClips.addAll(engine.listSavedClips())
                                Toast.makeText(context, "All ${clips.size} clips exported to Movies/ClipForgeAI!", Toast.LENGTH_LONG).show()
                                selectedTab = 2
                            } catch (e: Exception) {
                                addLog("Batch export error: ${e.message}")
                            } finally {
                                progressValue = 1f; isBusy = false
                            }
                        }
                    }
                )
                2 -> ExportsTab(savedClips = savedClips, onRefresh = { savedClips.clear(); savedClips.addAll(engine.listSavedClips()) })
                3 -> SettingsTab(
                    settings = settings, onSettingsChange = { settings = it },
                    onUpdateYtDlp = {
                        scope.launch {
                            isBusy = true; progressValue = 0.5f
                            val res = engine.updateYtDlpEngine { addLog(it) }
                            Toast.makeText(context, res, Toast.LENGTH_SHORT).show()
                            isBusy = false
                        }
                    },
                    onClearCache = {
                        val freed = engine.clearWorkCache()
                        Toast.makeText(context, String.format(Locale.US, "Cleared %.1f MB cache", freed), Toast.LENGTH_SHORT).show()
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CreateTab(
    urlInput: String, onUrlChange: (String) -> Unit,
    settings: AnalysisSettings, onSettingsChange: (AnalysisSettings) -> Unit,
    isBusy: Boolean, enginesReady: Boolean, logs: List<String>,
    onPickLocal: () -> Unit, onStartAnalysis: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = CardDark),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth().border(1.dp, AccentPurple.copy(alpha = 0.4f), RoundedCornerShape(18.dp))
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Paste YouTube or Any Video Link", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Color.White)
                Text("Supports YouTube, Shorts, Instagram, TikTok, X, Twitch, Vimeo & 1,000+ sites. Offline AI transcribes speech, tracks faces & clips viral moments.", fontSize = 12.sp, color = Color(0xFFB0B8CC))
                OutlinedTextField(
                    value = urlInput, onValueChange = onUrlChange,
                    placeholder = { Text("https://youtube.com/watch?v=...", color = Color.Gray) },
                    singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = AccentCyan, unfocusedBorderColor = Color(0xFF323B54), focusedTextColor = Color.White, unfocusedTextColor = Color.White)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = onStartAnalysis, enabled = !isBusy,
                        colors = ButtonDefaults.buttonColors(containerColor = AccentPurple),
                        shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1.4f).height(50.dp)
                    ) {
                        Icon(Icons.Default.AutoAwesome, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Analyze & Auto-Clip", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(onClick = onPickLocal, enabled = !isBusy, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f).height(50.dp)) {
                        Icon(Icons.Default.Folder, null, tint = AccentCyan, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Gallery", color = AccentCyan)
                    }
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = CardDark), shape = RoundedCornerShape(18.dp)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("AI Clipping & Reframe Settings", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = AccentCyan)
                Text("Number of AI Clips: ${settings.clipCount}", fontSize = 13.sp, color = Color.White)
                Slider(value = settings.clipCount.toFloat(), onValueChange = { onSettingsChange(settings.copy(clipCount = it.toInt())) }, valueRange = 2f..15f, steps = 12)
                Text("Target Clip Length: ${settings.targetDurationSec}s", fontSize = 13.sp, color = Color.White)
                Slider(value = settings.targetDurationSec.toFloat(), onValueChange = { onSettingsChange(settings.copy(targetDurationSec = (it.toInt() / 5) * 5)) }, valueRange = 15f..60f, steps = 8)
                Text("Aspect Ratio", fontSize = 13.sp, color = Color.White)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AspectRatioOption.entries.forEach { ratio ->
                        FilterChip(selected = settings.aspectRatio == ratio, onClick = { onSettingsChange(settings.copy(aspectRatio = ratio)) }, label = { Text(ratio.label, fontSize = 12.sp) }, colors = FilterChipDefaults.filterChipColors(selectedContainerColor = AccentPurple))
                    }
                }
                Text("Viral Auto-Captions Style (Vosk AI)", fontSize = 13.sp, color = Color.White)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CaptionStyleOption.entries.forEach { style ->
                        FilterChip(selected = settings.captionStyle == style, onClick = { onSettingsChange(settings.copy(captionStyle = style)) }, label = { Text(style.label, fontSize = 12.sp) }, colors = FilterChipDefaults.filterChipColors(selectedContainerColor = AccentPurple))
                    }
                }
                Text("Download Quality", fontSize = 13.sp, color = Color.White)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    VideoQualityOption.entries.forEach { q ->
                        FilterChip(selected = settings.quality == q, onClick = { onSettingsChange(settings.copy(quality = q)) }, label = { Text(q.label, fontSize = 12.sp) }, colors = FilterChipDefaults.filterChipColors(selectedContainerColor = AccentPurple))
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text("ML Kit AI Face-Tracking Reframe", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                        Text("Auto-centers speaker faces in 9:16 vertical clips", fontSize = 11.sp, color = Color.Gray)
                    }
                    Switch(checked = settings.faceTrackingEnabled, onCheckedChange = { onSettingsChange(settings.copy(faceTrackingEnabled = it)) })
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text("Studio Audio Loudness Boost (-14 LUFS)", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                        Text("Normalizes voice & music levels for Shorts/Reels", fontSize = 11.sp, color = Color.Gray)
                    }
                    Switch(checked = settings.audioNormalize, onCheckedChange = { onSettingsChange(settings.copy(audioNormalize = it)) })
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = SurfaceDark), shape = RoundedCornerShape(14.dp)) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(if (enginesReady) "● AI Engine Console (Online)" else "● Initializing Embedded AI Engines...", color = if (enginesReady) AccentGreen else AccentGold, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                logs.take(5).forEach { line -> Text("> $line", color = Color(0xFF9EA8C2), fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}

@Composable
private fun ClipsStudioTab(
    sourceFile: File?, videoTitle: String, clips: List<ClipCandidate>, previewClip: ClipCandidate?,
    onSelectPreview: (ClipCandidate) -> Unit, onUpdateClip: (ClipCandidate) -> Unit,
    isBusy: Boolean, onExportSingle: (ClipCandidate) -> Unit, onBatchExportAll: () -> Unit
) {
    if (clips.isEmpty() || sourceFile == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                Icon(Icons.Default.ContentCut, null, tint = AccentPurple, modifier = Modifier.size(54.dp))
                Spacer(Modifier.height(10.dp))
                Text("No AI Clips Yet", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Color.White)
                Text("Paste a link or pick a video in the Create tab to generate viral clips.", color = Color.Gray, fontSize = 13.sp)
            }
        }
        return
    }

    val context = LocalContext.current
    val exoPlayer = remember(sourceFile.absolutePath) {
        ExoPlayer.Builder(context).build().apply { setMediaItem(MediaItem.fromUri(Uri.fromFile(sourceFile))); prepare() }
    }
    DisposableEffect(exoPlayer) { onDispose { exoPlayer.release() } }
    LaunchedEffect(previewClip?.id, previewClip?.startSec) {
        previewClip?.let { exoPlayer.seekTo((it.startSec * 1000).toLong()); exoPlayer.playWhenReady = true }
    }

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = CardDark), shape = RoundedCornerShape(16.dp)) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text(previewClip?.title ?: videoTitle, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Button(onClick = onBatchExportAll, enabled = !isBusy, colors = ButtonDefaults.buttonColors(containerColor = AccentGreen), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp), shape = RoundedCornerShape(10.dp)) {
                            Icon(Icons.Default.Download, null, tint = Color.Black, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Export All (${clips.size})", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                    AndroidView(
                        factory = { ctx -> PlayerView(ctx).apply { player = exoPlayer; useController = true } },
                        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)).background(Color.Black)
                    )
                }
            }
        }

        items(clips, key = { it.id }) { clip ->
            val isSelected = previewClip?.id == clip.id
            Card(
                colors = CardDefaults.cardColors(containerColor = if (isSelected) Color(0xFF232A42) else CardDark),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().border(1.dp, if (isSelected) AccentCyan else Color.Transparent, RoundedCornerShape(16.dp)).clickable { onSelectPreview(clip) }
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Box(modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (clip.viralityScore >= 85) AccentGreen else AccentGold).padding(horizontal = 8.dp, vertical = 4.dp)) {
                                Text("${clip.viralityScore}/100", color = Color.Black, fontWeight = FontWeight.ExtraBold, fontSize = 12.sp)
                            }
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(clip.title, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${AiClipEngine.formatTime(clip.startSec)} → ${AiClipEngine.formatTime(clip.endSec)} (${clip.durationSec.toInt()}s)", fontSize = 11.sp, color = AccentCyan)
                            }
                        }
                        IconButton(onClick = { onSelectPreview(clip) }) { Icon(Icons.Default.PlayArrow, null, tint = AccentCyan) }
                    }
                    Text(clip.aiReason, fontSize = 11.sp, color = AccentGold)
                    Text("Hook ${clip.hookScore} • Energy ${clip.energyScore} • Pacing ${clip.pacingScore} • Visual ${clip.visualScore}", fontSize = 11.sp, color = Color(0xFFB0B8CC))
                    Text(clip.transcript, fontSize = 12.sp, color = Color(0xFFD6DCEB), maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Text(clip.hashtags, fontSize = 11.sp, color = AccentPurple)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = { onUpdateClip(clip.copy(startSec = (clip.startSec - 2.0).coerceAtLeast(0.0))) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) { Text("-2s Start", fontSize = 11.sp) }
                        OutlinedButton(onClick = { onUpdateClip(clip.copy(endSec = clip.endSec + 2.0)) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) { Text("+2s End", fontSize = 11.sp) }
                        Spacer(Modifier.weight(1f))
                        Button(onClick = { onExportSingle(clip) }, enabled = !isBusy, colors = ButtonDefaults.buttonColors(containerColor = AccentPurple), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp), shape = RoundedCornerShape(10.dp)) {
                            Icon(Icons.Default.Download, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (clip.exportedPath != null) "Re-Export" else "Export MP4", fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExportsTab(savedClips: List<SavedClipItem>, onRefresh: () -> Unit) {
    val context = LocalContext.current
    Column(modifier = Modifier.fillMaxSize().padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Text("Saved Clips (Movies/ClipForgeAI)", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Color.White)
            IconButton(onClick = onRefresh) { Icon(Icons.Default.Refresh, null, tint = AccentCyan) }
        }
        if (savedClips.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("Exported MP4 clips will appear here.", color = Color.Gray) }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(savedClips) { item ->
                    Card(colors = CardDefaults.cardColors(containerColor = CardDark), shape = RoundedCornerShape(14.dp)) {
                        Row(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text(item.name, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(String.format(Locale.US, "%.1f MB • MP4 Ready", item.sizeMb), fontSize = 11.sp, color = AccentGreen)
                            }
                            IconButton(onClick = {
                                val sendIntent = Intent(Intent.ACTION_SEND).apply { type = "video/mp4"; putExtra(Intent.EXTRA_TEXT, "Clipped with ClipForge AI Pro") }
                                context.startActivity(Intent.createChooser(sendIntent, "Share Clip"))
                            }) { Icon(Icons.Default.Share, null, tint = AccentCyan) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsTab(settings: AnalysisSettings, onSettingsChange: (AnalysisSettings) -> Unit, onUpdateYtDlp: () -> Unit, onClearCache: () -> Unit) {
    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Card(colors = CardDefaults.cardColors(containerColor = CardDark), shape = RoundedCornerShape(16.dp)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Branding & Export Studio", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = AccentCyan)
                OutlinedTextField(value = settings.watermarkText, onValueChange = { onSettingsChange(settings.copy(watermarkText = it)) }, label = { Text("Custom Watermark / Channel Tag (optional)") }, placeholder = { Text("@AmanLive") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text("Ultra High-Bitrate Export (CRF 19)", fontSize = 13.sp, color = Color.White)
                        Text("Crisper 1080p quality for YouTube Shorts & Reels", fontSize = 11.sp, color = Color.Gray)
                    }
                    Switch(checked = settings.highQualityCrf, onCheckedChange = { onSettingsChange(settings.copy(highQualityCrf = it)) })
                }
                OutlinedTextField(value = settings.geminiApiKey, onValueChange = { onSettingsChange(settings.copy(geminiApiKey = it)) }, label = { Text("Optional Gemini API Key (Cloud Viral Titles)") }, placeholder = { Text("Leave blank for 100% offline AI") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = CardDark), shape = RoundedCornerShape(16.dp)) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Embedded Native Engines (>100MB Full Suite)", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = AccentGold)
                Text("• yt-dlp + Python 3 Runtime (1,000+ Video Sites)\n• FFmpeg 7.1.1 Full Codec Suite (H.264, AAC, ASS, Loudnorm)\n• Aria2c Multi-Connection Downloader\n• Vosk Offline Speech-to-Text AI (40MB Model)\n• Google ML Kit Bundled Face Detection AI\n• Media3 ExoPlayer Hardware Video Preview", fontSize = 12.sp, color = Color(0xFFD0D8EC))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(onClick = onUpdateYtDlp, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = AccentPurple)) {
                        Icon(Icons.Default.Refresh, null, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Update yt-dlp")
                    }
                    OutlinedButton(onClick = onClearCache, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.DeleteSweep, null, tint = AccentCyan, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Clear Cache", color = AccentCyan)
                    }
                }
            }
        }
    }
}
