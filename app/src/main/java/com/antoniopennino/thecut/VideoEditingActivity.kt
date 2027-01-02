package com.antoniopennino.thecut

import android.content.res.Configuration
import androidx.core.view.doOnNextLayout
import android.widget.ImageView
import kotlinx.coroutines.isActive
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import com.antoniopennino.thecut.utils.KeyframeInterpolator
import com.antoniopennino.thecut.utils.findTextureView
import com.antoniopennino.thecut.utils.setBounceClickListener
import com.antoniopennino.thecut.utils.performHapticLight
import com.antoniopennino.thecut.utils.performHapticClick
import com.antoniopennino.thecut.utils.performAppHapticFeedback
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.MotionEvent
import android.view.Gravity
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.EditText
import android.widget.ProgressBar
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.airbnb.lottie.LottieAnimationView
import com.google.android.exoplayer2.ExoPlayer
import com.google.android.exoplayer2.MediaItem
import com.google.android.exoplayer2.Player
import com.google.android.exoplayer2.ui.StyledPlayerView
import com.antoniopennino.thecut.R
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.RangeSlider
import com.google.android.material.textfield.TextInputEditText
import android.graphics.BitmapFactory
import android.graphics.Color
import android.widget.SeekBar
import com.antoniopennino.thecut.customviews.HandwritingCanvasView
import com.antoniopennino.thecut.customviews.BrushSizeDotView
import com.google.android.material.slider.Slider
import com.antoniopennino.thecut.customviews.CustomVideoSeeker
import com.antoniopennino.thecut.customviews.DraggableTextOverlayView
import com.antoniopennino.thecut.customviews.DraggableImageOverlayView
import com.antoniopennino.thecut.customviews.ImageOverlayView
import com.antoniopennino.thecut.models.EditOperation
import com.antoniopennino.thecut.models.FinishStyle
import com.antoniopennino.thecut.models.ClipFrame
import com.antoniopennino.thecut.models.VideoProject
import com.antoniopennino.thecut.models.TextPosition
import com.antoniopennino.thecut.models.id
import kotlinx.coroutines.Job
import com.antoniopennino.thecut.services.FFmpegRenderEngine
import com.antoniopennino.thecut.utils.ErrorCode

import com.antoniopennino.thecut.viewmodels.*
import com.antoniopennino.thecut.viewmodels.VideoEditingViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import com.google.android.exoplayer2.ui.AspectRatioFrameLayout
import com.antoniopennino.thecut.utils.SilenceDetector
import com.antoniopennino.thecut.utils.AutoSubtitleHelper
import com.antoniopennino.thecut.utils.SubtitleParser
import com.antoniopennino.thecut.adapters.BulkSubtitlesAdapter
import com.antoniopennino.thecut.models.SubtitleCue


@Suppress("DEPRECATION")
class VideoEditingActivity : AppCompatActivity() {

    // UI Components
    private lateinit var player: ExoPlayer
    private lateinit var playerView: StyledPlayerView
    private lateinit var tvDuration: TextView
    private lateinit var sequenceTrackContainer: FrameLayout
    private lateinit var textTrackContainer: LinearLayout
    private lateinit var imageTrackContainer: LinearLayout
    private lateinit var playerContainer: FrameLayout
    private lateinit var audioTrackContainer: LinearLayout
    private lateinit var btnPlayPause: ImageButton
    private lateinit var btnMoveLayerUp: ImageButton
    private lateinit var btnMoveLayerDown: ImageButton

    private lateinit var canvasContainer: FrameLayout
    private lateinit var btnExpandTimeline: ImageButton
    private lateinit var pipPlayerContainer: FrameLayout
    private lateinit var fullscreenController: com.antoniopennino.thecut.delegates.FullscreenController
    private lateinit var subtitleStudioDelegate: com.antoniopennino.thecut.delegates.SubtitleStudioDelegate
    private val generateSubtitlesUseCase by lazy {
        com.antoniopennino.thecut.usecases.GenerateSubtitlesUseCase(
            com.antoniopennino.thecut.repositories.WhisperTranscriptionRepository()
        )
    }

    private lateinit var timelineController: com.antoniopennino.thecut.delegates.TimelineController
    private lateinit var silenceCutDelegate: com.antoniopennino.thecut.delegates.SilenceCutDelegate
    private lateinit var exportDelegate: com.antoniopennino.thecut.delegates.ExportDelegate
    private lateinit var handwritingDelegate: com.antoniopennino.thecut.delegates.HandwritingDelegate
    private lateinit var snapshotDelegate: com.antoniopennino.thecut.delegates.SnapshotDelegate
    private lateinit var voiceOverDelegate: com.antoniopennino.thecut.delegates.VoiceOverDelegate
    private lateinit var clipEffectsDelegate: com.antoniopennino.thecut.delegates.ClipEffectsDelegate
    private lateinit var fontManagerDelegate: com.antoniopennino.thecut.delegates.FontManagerDelegate
    private val maskEditorDelegate by lazy { com.antoniopennino.thecut.delegates.MaskEditorDelegate(this) }
    private val isTimelineExpanded: Boolean
        get() = if (::timelineController.isInitialized) timelineController.isTimelineExpanded else false

    private lateinit var timelineHorizontalScroll: android.widget.HorizontalScrollView
    private lateinit var timelineVerticalScroll: android.widget.ScrollView
    private lateinit var btnTimelineAdd: View
    private lateinit var timelineContainer: FrameLayout
    private var isUserScrollingTimeline = false
    private var isTrackDragging = false
    private var _isProgrammaticScrollFallback = false
    private var isProgrammaticScroll: Boolean
        get() = if (::timelineController.isInitialized) timelineController.isProgrammaticScroll else _isProgrammaticScrollFallback
        set(value) {
            _isProgrammaticScrollFallback = value
            if (::timelineController.isInitialized) timelineController.isProgrammaticScroll = value
        }
    private var _pixelsPerMsFallback: Float = 0.3f
    private var pixelsPerMs: Float
        get() = if (::timelineController.isInitialized) timelineController.pixelsPerMs else _pixelsPerMsFallback
        set(value) {
            _pixelsPerMsFallback = value
            if (::timelineController.isInitialized) timelineController.pixelsPerMs = value
        }
    private var lastSnappedTargetMs: Long = -1L
    private enum class ZoomMode { FIT, MEDIUM, PRECISION }
    private var currentZoomMode = ZoomMode.MEDIUM
    private val scaleDetector: android.view.ScaleGestureDetector
        get() = timelineController.scaleDetector

    private fun Int.dpToPx(): Int {
        return (this * resources.displayMetrics.density).toInt()
    }
    private lateinit var customVideoSeeker: CustomVideoSeeker
    private lateinit var timeRulerView: com.antoniopennino.thecut.customviews.TimeRulerView
    private lateinit var loadingScreen: View
    private lateinit var exportScreen: View
    private lateinit var previewLoadingOverlay: View
    private lateinit var lottieAnimationView: LottieAnimationView
    private lateinit var btnUndo: ImageButton
    private lateinit var btnRedo: ImageButton
    private lateinit var btnPreview: ImageButton
    private lateinit var layoutSaveSplit: View
    private lateinit var btnSaveText: View
    private lateinit var btnSaveDropdown: View
    private lateinit var editingControlsWrapper: LinearLayout
    private lateinit var emptyProjectState: View

    private var tvPreviewBadge: TextView? = null
    private var textOverlayView: com.antoniopennino.thecut.customviews.TextOverlayView? = null
    private var transitionPreviewOverlayView: com.antoniopennino.thecut.customviews.TransitionPreviewOverlayView? = null
    private var activeTransitionIndex: Int = -1
    private var cachedTransitionBitmap: android.graphics.Bitmap? = null

    // ViewModel and Services
    private lateinit var viewModel: VideoEditingViewModel
    private lateinit var ffmpegEngine: FFmpegRenderEngine

    // State
    private var videoUri: Uri? = null
    private var videoFileName: String = ""
    private lateinit var tempInputFile: File
    private var frameExtractionJob: Job? = null
    private var exportJob: Job? = null
    private val activeRenderJobs = mutableListOf<Job>()
    private var pendingRenderRunnable: Runnable? = null
    private var isVideoLoaded = false
    private var isImportLoading = true
    private var chunkDurationsMs = listOf<Long>()
    private var originalMainVideoDurationMs: Long = 0L
    private var primaryVideoAspectRatio: Float = 0f
    
    private var bgPreviewImageView: ImageView? = null
    private var lastActiveClipIndexForBlur: Int = 0
    private var currentBlurJob: Job? = null
    
    private val thumbnailLocks = Array(16) { kotlinx.coroutines.sync.Mutex() }
    private val frameExtractionSemaphore = kotlinx.coroutines.sync.Semaphore(2)
    // Thumbnails are shared with ImageViews beyond their time in the cache.
    private val frameCache = android.util.LruCache<Uri, List<Bitmap>>(15)
    private fun clearFrameCache() = frameCache.evictAll()

    
    private val exportReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                com.antoniopennino.thecut.services.ExportService.ACTION_EXPORT_PROGRESS -> {
                    val progress = intent.getIntExtra(com.antoniopennino.thecut.services.ExportService.EXTRA_PROGRESS, 0)
                    viewModel.updateExportProgress(progress)
                }
                com.antoniopennino.thecut.services.ExportService.ACTION_EXPORT_SUCCESS -> {
                    val uri = intent.getStringExtra(com.antoniopennino.thecut.services.ExportService.EXTRA_SAVED_URI)
                    viewModel.finishExport()
                    android.widget.Toast.makeText(this@VideoEditingActivity, R.string.toast_video_exported_to_gallery_succ, android.widget.Toast.LENGTH_LONG).show()
                }
                com.antoniopennino.thecut.services.ExportService.ACTION_EXPORT_FAILURE -> {
                    val error = intent.getStringExtra(com.antoniopennino.thecut.services.ExportService.EXTRA_ERROR) ?: "Unknown Error"
                    viewModel.exportError(error)
                    showProErrorDialog(ErrorCode.FFMPEG_EXECUTION_FAILED, error)
                }
            }
        }
    }
    
    private val proxyReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == com.antoniopennino.thecut.services.ProxyGenerationService.ACTION_PROXY_GENERATED) {
                val proxyUriStr = intent.getStringExtra(com.antoniopennino.thecut.services.ProxyGenerationService.EXTRA_PROXY_URI)
                val dependencyId = intent.getStringExtra(com.antoniopennino.thecut.services.ProxyGenerationService.EXTRA_DEPENDENCY_ID)
                if (proxyUriStr != null && dependencyId != null) {
                    val proxyUri = Uri.parse(proxyUriStr)
                    viewModel.setScrubProxyUri(dependencyId, proxyUri)
                    Log.d(TAG, "Scrub proxy set for $dependencyId")
                }
            }
        }
    }

    // Drag-to-rearrange clips state
    private var isDraggingSegment = false
    private var draggedIndex = -1
    private var draggedView: View? = null
    private var initialTouchX = 0f
    private var initialScrollX = 0
    private var segmentViews = mutableListOf<View>()
    private var originalLefts = mutableListOf<Int>()
    private var currentDragOrder = listOf<Int>()
    private var activeSegmentViews = mutableListOf<View>()


    // ── FONT: cached absolute path to Roboto-Regular.ttf in cacheDir ──────────
    // Populated in onCreate via ffmpegEngine.copyFontToCache().
    // Passed to buildConsolidatedFFmpegCommand() so drawtext can find the font.
    private var fontFilePath: String? = null

    private fun setupTextFontSelector(formatContainer: View?) {
        val container = formatContainer ?: return
        val btnSelectFont = container.findViewById<View>(R.id.btnSelectFont) ?: return
        val tvSelectedFontName = container.findViewById<TextView>(R.id.tvSelectedFontName)

        val allFonts = com.antoniopennino.thecut.utils.FontManager.getAllFonts(this, fontFilePath)
        val currentPath = draggableTextOverlay?.currentFontPath ?: fontFilePath
        val activeFont = allFonts.find { it.path == currentPath } ?: allFonts.firstOrNull()
        if (activeFont != null && tvSelectedFontName != null) {
            tvSelectedFontName.text = activeFont.name
        }

        btnSelectFont.setBounceClickListener {
            fontManagerDelegate.show { selectedFont ->
                tvSelectedFontName?.text = selectedFont.name
                draggableTextOverlay?.setFontPath(selectedFont.path)
            }
        }
    }

    private fun setupSubtitleFontSelector(subtitlesToolbar: View?) {
        val toolbar = subtitlesToolbar ?: return
        val btnSelectSubtitleFont = toolbar.findViewById<View>(R.id.btnSelectSubtitleFont) ?: return
        val tvSelectedSubtitleFontName = toolbar.findViewById<TextView>(R.id.tvSelectedSubtitleFontName)

        val allFonts = com.antoniopennino.thecut.utils.FontManager.getAllFonts(this, fontFilePath)
        val project = viewModel.project.value
        val subOp = project?.operations?.find { it is EditOperation.AddSubtitles } as? EditOperation.AddSubtitles
        val currentPath = subOp?.fontPath ?: fontFilePath
        val activeFont = allFonts.find { it.path == currentPath } ?: allFonts.firstOrNull()
        if (activeFont != null && tvSelectedSubtitleFontName != null) {
            tvSelectedSubtitleFontName.text = activeFont.name
        }

        btnSelectSubtitleFont.setBounceClickListener {
            fontManagerDelegate.show { selectedFont ->
                tvSelectedSubtitleFontName?.text = selectedFont.name
                val currentSubOp = viewModel.project.value?.operations?.find { it is EditOperation.AddSubtitles } as? EditOperation.AddSubtitles
                if (currentSubOp != null) {
                    updateSubtitleOp(currentSubOp.copy(fontPath = selectedFont.path))
                }
            }
        }
    }

    // Cache for frame extraction
    private val extractedFrames = mutableListOf<Bitmap>()

    // Inline text editing state
    private var draggableTextOverlay: DraggableTextOverlayView? = null
    private var textEditingToolbar: View? = null
    private var isTextEditingActive = false

    // Inline image overlay editing state
    private var draggableImageOverlay: DraggableImageOverlayView? = null
    private var imageOverlayView: ImageOverlayView? = null
    private var imageEditingToolbar: View? = null
    private var isImageEditingActive = false
    private var isMagnetEnabled = true

    // Video layer selection state
    private var selectedVideoIndex: Int? = null
    private var videoEditingToolbar: View? = null
    private var audioEditingToolbar: View? = null
    private var backgroundEditingToolbar: View? = null
    private var speedEditingToolbar: View? = null
    private var cropEditingToolbar: View? = null
    private var cropOverlayView: com.antoniopennino.thecut.customviews.CropOverlayView? = null
    private var videoMaskOverlayView: com.antoniopennino.thecut.customviews.VideoMaskOverlayView? = null
    private var mainVideoMaskContainer: com.antoniopennino.thecut.customviews.MaskedFrameLayout? = null
    private var initialCropOperation: com.antoniopennino.thecut.models.EditOperation.Crop? = null
    private var subtitlesEditingToolbar: View? = null
    private var isSubtitlesEditingActive = false

    private var keyframeEditingToolbar: View? = null
    private var isKeyframeEditingMode = false
    private var activeKeyframeProperty = "Position" // "Position", "Opacity", or "Speed"

    // Segmented preview state
    private var previewJob: Job? = null
    private var isShowingPreview = false
    private var isRenderingPreview = false
    private var previewFile: File? = null
    
    private var audioPreviewPlayer: android.media.MediaPlayer? = null
    private val timelineAudioPlayers = mutableMapOf<String, Pair<Uri, ExoPlayer>>()
    private val timelineAudioGain = mutableMapOf<String, Pair<Int, android.media.audiofx.LoudnessEnhancer>>()
    private val timelineAudioGainUnavailable = mutableSetOf<String>()
    private val timelineAudioGainValue = mutableMapOf<String, Int>()
    private var audioEditSnapshot: EditOperation.AddBackgroundAudio? = null
    private val audioEditSplitIds = mutableSetOf<String>()
    private var sequenceSourceSignature: Int? = null
    private var discardAutosave = false
    private var pendingProjectRatio: String? = null
    private var frameInfo: TextView? = null
    
    private var isInitialFitDone = false

    private val requestRecordAudioPermissionLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            voiceOverDelegate.showDialog()
        } else {
            Toast.makeText(this, R.string.toast_microphone_permission_required, Toast.LENGTH_SHORT).show()
        }
    }

    private var savedTarget: Uri? = null
    private var pendingSavedAction: (() -> Unit)? = null
    private var writingProject = false
    private val storage get() = com.antoniopennino.thecut.utils.ProjectStorageManager

    private val saveProjectLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val action = pendingSavedAction
        pendingSavedAction = null
        if (uri != null) writeNamedProject(uri,action)
    }

    private fun writeNamedProject(uri: Uri, after: (() -> Unit)?, automatic: Boolean = false) {
        val project = viewModel.project.value ?: return
        if (writingProject) return
        countWork("guardados")
        writingProject = true
        lifecycleScope.launch {
            try {
                val location = withContext(Dispatchers.IO) {
                    val recipe = com.antoniopennino.thecut.models.EditRecipe.fromVideoProject(project.sourceName,project)
                    val json = com.antoniopennino.thecut.utils.ProjectSerializer.serialize(recipe)
                    if (uri.scheme == "file") {
                        val file = File(requireNotNull(uri.path))
                        val atomic = android.util.AtomicFile(file)
                        val out = atomic.startWrite()
                        try {
                            out.write(json.toByteArray())
                            atomic.finishWrite(out)
                        } catch (e: Exception) {
                            atomic.failWrite(out)
                            throw e
                        }
                        file.name
                    } else {
                        runCatching { contentResolver.takePersistableUriPermission(uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
                        requireNotNull(contentResolver.openOutputStream(uri,"wt")).use { it.write(json.toByteArray()) }
                        documentName(uri)
                    }
                }
                savedTarget = uri
                failedTarget = null
                if (automatic) {
                    lastAutoWrite = project
                    if (project === viewModel.project.value) viewModel.markProjectSaved()
                    return@launch
                }
                if (project == viewModel.project.value) {
                    clearCheckpoint()
                    intent.putExtra("PROJECT_URI", uri)
                    viewModel.markProjectSaved()
                    Toast.makeText(this@VideoEditingActivity,"Proyecto guardado · $location",Toast.LENGTH_LONG).show()
                    after?.invoke()
                } else Toast.makeText(this@VideoEditingActivity,"Copia guardada. Hay cambios posteriores.",Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                if (automatic) failedTarget = uri
                Toast.makeText(this@VideoEditingActivity,"No se pudo guardar. Usá Guardar como.",Toast.LENGTH_LONG).show()
            } finally { writingProject = false }
        }
    }

    private fun documentName(uri: Uri): String = runCatching {
        if (uri.scheme == "content") contentResolver.query(uri,arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),null,null,null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } else null
    }.getOrNull() ?: uri.lastPathSegment.orEmpty()

    private fun saveNamedProject(asCopy: Boolean = false, after: (() -> Unit)? = null) {
        commitActiveEditsIfAny()
        val project = viewModel.project.value ?: return
        if (!asCopy) savedTarget?.let { writeNamedProject(it,after); return }
        val name = android.widget.EditText(this).apply {
            setSingleLine()
            setText("Proyecto_${project.createdAt}" + if (asCopy) "_copia" else "")
            selectAll()
        }
        MaterialAlertDialogBuilder(this).setTitle("Guardar proyecto")
            .setMessage("Formato NGLV (.nglv) · Noel Gilberto López Video\nElegí un nombre y una ubicación.")
            .setView(name)
            .setPositiveButton("Mis proyectos") { _, _ ->
                val file = File(storage.getProjectsDirectory(this),safeName(name.text.toString()))
                val target = Uri.fromFile(file)
                if (file.exists()) {
                    MaterialAlertDialogBuilder(this).setTitle("¿Reemplazar ${file.name}?")
                        .setPositiveButton("Reemplazar") { _, _ -> writeNamedProject(target,after) }
                        .setNegativeButton("Cancelar",null).show()
                } else writeNamedProject(target,after)
            }.setNeutralButton("Otra carpeta") { _, _ ->
                pendingSavedAction = after
                saveProjectLauncher.launch(safeName(name.text.toString()))
            }.setNegativeButton("Cancelar",null).show()
    }

    private fun safeName(name: String) = name.trim().removeSuffix(".nglv")
        .replace(Regex("[^a-zA-Z0-9áéíóúÁÉÍÓÚñÑ _-]"),"_").take(90).ifBlank { "Proyecto" } + ".nglv"

    private val backupLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val project = viewModel.project.value
        if (uri != null && project != null) lifecycleScope.launch {
            val dialog = MaterialAlertDialogBuilder(this@VideoEditingActivity)
                .setMessage("Copiando proyecto, medios y ajustes…").setCancelable(false).show()
            try {
                withContext(Dispatchers.IO) {
                    val recipe = com.antoniopennino.thecut.models.EditRecipe.fromVideoProject(project.sourceName,project)
                    PortableProject.save(this@VideoEditingActivity,uri,
                        com.antoniopennino.thecut.utils.ProjectSerializer.serialize(recipe))
                }
                Toast.makeText(this@VideoEditingActivity,"Copia portátil guardada con los medios",Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Log.e(TAG,"Error al crear copia portátil",e)
                Toast.makeText(this@VideoEditingActivity,"No se completó la copia. Revisá los archivos y el espacio libre.",Toast.LENGTH_LONG).show()
            } finally { dialog.dismiss() }
        }
    }

    private val openNamedProject = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) switchProject(uri) }

    private fun switchProject(uri: Uri) {
        if (uri == savedTarget || (savedTarget == null && uri == intent.getParcelableExtra<Uri>("PROJECT_URI"))) return
        if (documentName(uri).substringAfterLast('.').lowercase() !in setOf("nglv","lcprj","cutproj")) {
            Toast.makeText(this,"Elegí un archivo de proyecto .nglv",Toast.LENGTH_LONG).show()
            return
        }
        val valid = runCatching {
            contentResolver.openInputStream(uri)?.buffered()?.use {
                it.mark(4)
                val portable = it.read() == 80 && it.read() == 75
                it.reset()
                if (portable) true else com.antoniopennino.thecut.utils.ProjectSerializer.deserialize(it.bufferedReader())
            }
        }.getOrNull()
        if (valid == null) {
            Toast.makeText(this,"Elegí un proyecto .nglv válido",Toast.LENGTH_LONG).show()
            return
        }
        if (uri.scheme == "content") runCatching {
            contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val open: () -> Unit = {
            startActivity(Intent(this,ProjectImportActivity::class.java).apply {
                putExtra("PROJECT_URI",uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
            finish()
        }
        if (!viewModel.hasUnsavedEdits.value) { if (lastAutoWrite != null) clearCheckpoint(); open(); return }
        MaterialAlertDialogBuilder(this).setTitle("¿Guardar antes de abrir otro proyecto?")
            .setPositiveButton("Guardar") { _, _ -> saveNamedProject(after=open) }
            .setNegativeButton("Descartar cambios") { _, _ -> discardRecovery(); open() }
            .setNeutralButton("Cancelar",null).show()
    }

    // Local, opt-in, bounded diagnostic trace. No filenames, project data or commands.
    private val diagnosticCounts = java.util.concurrent.ConcurrentHashMap<String,java.util.concurrent.atomic.AtomicLong>()
    @Volatile private var tracingEditor = false
    private var traceJob: Job? = null
    private var traceTime = 0L
    private var traceCpu = 0L
    private var traceSummary = "Sin muestras"
    private val traceWriter = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val traceFile get() = File(filesDir,"editor-trace.txt")
    private val previousTrace get() = File(filesDir,"editor-trace-old.txt")

    private fun countWork(key: String, amount: Long = 1L) {
        if (tracingEditor) diagnosticCounts.computeIfAbsent(key) {
            java.util.concurrent.atomic.AtomicLong()
        }.addAndGet(amount)
    }

    private fun sampleEditor(reason: String) {
        if (!tracingEditor || traceWriter.isShutdown) return
        val now = android.os.SystemClock.elapsedRealtime()
        val cpu = android.os.Process.getElapsedCpuTime()
        val elapsed = now - traceTime
        val cpuMs = cpu - traceCpu
        traceTime = now
        traceCpu = cpu
        val usage = if (elapsed >= 100) "${100*cpuMs/elapsed}%" else "n/d"
        val state = when {
            viewModel.uiState.value.isExporting -> "exportando"
            preparingBatch || isImportLoading -> "importando"
            adjustingFrame -> "encuadre"
            isTrackDragging || isUserScrollingTimeline -> "desplazamiento"
            ::player.isInitialized && player.isPlaying -> "reproduccion"
            else -> "pausa"
        }
        val ops = viewModel.project.value?.operations.orEmpty()
        val clips = ops.filterIsInstance<EditOperation.Merge>().firstOrNull()?.items.orEmpty().size + 1
        val points = ops.filterIsInstance<EditOperation.Adjust>().sumOf { it.framing?.points?.size ?: 0 }
        val position = if (::player.isInitialized) getGlobalPosition() else 0L
        val jobs = activeRenderJobs.count { it.isActive }
        val players = timelineAudioPlayers.size
        val work = diagnosticCounts.entries.mapNotNull { (key,value) ->
            val n = value.getAndSet(0L)
            if (n == 0L) null else "$key=$n"
        }.sorted().joinToString(" ")
        val stamp = System.currentTimeMillis()
        val context = applicationContext
        val summary = "CPU del proceso $usage · $clips clips · $points rombos"
        traceWriter.execute {
            runCatching {
                val battery = context.registerReceiver(null,android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val temp = battery?.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE,Int.MIN_VALUE)
                    ?.takeUnless { it == Int.MIN_VALUE }?.div(10f)
                val plugged = battery?.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED,-1)
                val thermal = if (android.os.Build.VERSION.SDK_INT >= 29) runCatching {
                    (context.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager).currentThermalStatus
                }.getOrNull() else null
                val rt = Runtime.getRuntime()
                val heap = (rt.totalMemory()-rt.freeMemory())/1048576
                val native = android.os.Debug.getNativeHeapAllocatedSize()/1048576
                val date = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS",java.util.Locale.US).format(java.util.Date(stamp))
                val line = "$date $reason $state intervaloMs=$elapsed cpuMs=$cpuMs cpu=$usage bateriaC=$temp conectado=$plugged termico=$thermal heapMiB=$heap nativoMiB=$native posicionMs=$position clips=$clips rombos=$points tareas=$jobs reproductoresAudio=$players $work\n"
                if (traceFile.length() >= 128*1024L) {
                    previousTrace.delete()
                    if (!traceFile.renameTo(previousTrace)) traceFile.delete()
                }
                traceFile.appendText(line)
                runOnUiThread { traceSummary = "$summary\nBatería ${temp ?: "—"} °C · Nivel térmico ${thermal ?: "—"}" }
            }.onFailure { runOnUiThread { traceSummary = "No se pudo registrar esta muestra" } }
        }
    }

    private fun beginSamples() {
        if (!tracingEditor || traceJob?.isActive == true) return
        traceCpu = android.os.Process.getElapsedCpuTime()
        traceTime = android.os.SystemClock.elapsedRealtime()
        sampleEditor("inicio")
        traceJob = lifecycleScope.launch {
            while (true) {
                kotlinx.coroutines.delay(5000)
                sampleEditor("muestra")
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::viewModel.isInitialized) beginSamples()
    }

    private val exportTrace = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) traceWriter.execute {
            val ok = runCatching {
                val files = listOf(previousTrace,traceFile).filter { it.length() > 0 }
                check(files.isNotEmpty())
                requireNotNull(contentResolver.openOutputStream(uri,"wt")).buffered().use { output ->
                    output.write("Noel Editor · CPU 100% = un núcleo · batería en °C · térmico Android 0-6 · contadores por intervalo\n".toByteArray())
                    files.forEach { file -> file.inputStream().use { it.copyTo(output) } }
                }
            }.isSuccess
            runOnUiThread { Toast.makeText(this,if (ok) "Registro guardado" else "No se pudo exportar el registro",Toast.LENGTH_SHORT).show() }
        }
    }

    private fun diagnosticMenu() {
        val toggle = if (tracingEditor) "Detener registro" else "Iniciar registro"
        MaterialAlertDialogBuilder(this).setTitle("Diagnóstico de rendimiento")
            .setMessage("$traceSummary\n\nMuestras cada 5 segundos mientras usás el editor. Solo se guardan medidas y contadores locales. El porcentaje de CPU puede superar el 100 % si se usan varios núcleos.")
            .setPositiveButton(toggle) { _, _ ->
                if (tracingEditor) {
                    sampleEditor("fin")
                    traceJob?.cancel()
                    tracingEditor = false
                } else {
                    diagnosticCounts.clear()
                    tracingEditor = true
                    beginSamples()
                }
            }
            .setNeutralButton("Exportar TXT") { _, _ ->
                if (!tracingEditor && !traceFile.exists() && !previousTrace.exists()) {
                    Toast.makeText(this,"Primero iniciá el registro",Toast.LENGTH_SHORT).show()
                } else exportTrace.launch("Noel_diagnostico_${System.currentTimeMillis()}.txt")
            }
            .setNegativeButton("Borrar") { _, _ ->
                tracingEditor = false
                traceJob?.cancel()
                traceSummary = "Sin muestras"
                traceWriter.execute { traceFile.delete(); previousTrace.delete() }
            }.show()
    }

    private fun needsWaveform(uri: Uri): Boolean {
        // The GIF importer always encodes with -an. A split keeps this same URI.
        val silent = uri.scheme == "file" && uri.path?.startsWith(File(filesDir,"nglv_media").path + "/") == true &&
            uri.lastPathSegment?.let { it.startsWith("gif_") && it.endsWith(".mp4") } == true
        countWork(if (silent) "ondasGifEvitadas" else "ondasVideo")
        return !silent
    }

    private val localModels by lazy { LocalModels(this) }
    private var dialogueText = ""
    private val dialogueSave = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) lifecycleScope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching { checkNotNull(contentResolver.openOutputStream(uri)).bufferedWriter().use { it.write(dialogueText) } }.isSuccess
            }
            Toast.makeText(this@VideoEditingActivity,if(saved) "Diálogo guardado" else "Error al guardar",Toast.LENGTH_SHORT).show()
        }
    }

    private fun dialogueExport() {
        val cues = viewModel.project.value?.operations?.filterIsInstance<EditOperation.AddSubtitles>()?.firstOrNull()?.cues
        if (cues.isNullOrEmpty()) return
        val edit = android.widget.EditText(this).apply {
            setText(LocalCaptions.script(cues,getTotalSequenceDuration()))
            maxLines=12
        }
        MaterialAlertDialogBuilder(this).setTitle("Diálogo · Podés añadir nombres")
            .setView(edit).setNegativeButton("Cancelar",null)
            .setPositiveButton("Exportar TXT") { _,_ ->
                dialogueText = edit.text.toString()
                dialogueSave.launch("Dialogo_GIF.txt")
            }.show()
    }

    private fun automaticDialogue() {
        if (::player.isInitialized) player.pause()
        if (!localModels.speech.exists() && !localModels.bundled()) { localModels.menu(); return }
        val project = viewModel.project.value ?: return
        val choices = mutableListOf<Pair<String,List<LocalCaptions.Track>>>()
        var time = 0L
        val movie = getSequenceItems().mapNotNull { clip ->
            val at = time
            time += clip.trimmedDurationMs
            if (clip.isImage || clip.trimmedDurationMs<=0) null
            else LocalCaptions.Track(clip.proxyUri ?: clip.uri,if (clip.proxyUri!=null) clip.proxyOffsetMs else clip.trimStartMs,clip.trimmedDurationMs,at)
        }
        if (movie.isNotEmpty()) choices.add("Audio de los videos" to movie)
        val tracks = project.operations.filterIsInstance<EditOperation.AddBackgroundAudio>().mapNotNull { op ->
            val at = op.startTimeMs ?: 0L
            val len = (op.endTimeMs ?: (at+op.originalDurationMs-op.internalStartMs))-at
            if (len>0L) LocalCaptions.Track(op.audioUri,op.internalStartMs,len,at) else null
        }.sortedBy { it.start }
        if (tracks.size>1 && tracks.zipWithNext().all { it.first.start+it.first.length <= it.second.start })
            choices.add("Todas las pistas consecutivas" to tracks)
        tracks.forEachIndexed { i,t -> choices.add("Audio ${i+1} · ${t.start/1000.0} s · ${t.uri.lastPathSegment}" to listOf(t)) }
        if (choices.isEmpty()) { Toast.makeText(this,"Agregá audio primero",Toast.LENGTH_SHORT).show(); return }
        val host = this
        MaterialAlertDialogBuilder(this).setTitle("Transcribir en español")
            .setItems(choices.map { it.first }.toTypedArray()) { _,which ->
                val sources = choices[which].second
                MaterialAlertDialogBuilder(host).setTitle("Estilo · sustituye los subtítulos actuales")
                    .setItems(LocalCaptions.names) { _,styleIndex ->
                        lifecycleScope.launch {
                            val work = coroutineContext[Job]
                            val progress = android.app.ProgressDialog(host).apply {
                                setTitle("Transcribiendo en el dispositivo")
                                setProgressStyle(android.app.ProgressDialog.STYLE_HORIZONTAL)
                                setOnCancelListener { work?.cancel() }
                                show()
                            }
                            try {
                                val cues = LocalCaptions.run(localModels,sources,styleIndex,{ getFilePathFromUri(it) }) { value ->
                                    runOnUiThread { progress.progress=value.coerceAtMost(99) }
                                }
                                if (cues.isEmpty()) { Toast.makeText(host,"No se encontró voz",Toast.LENGTH_LONG).show(); return@launch }
                                val op = EditOperation.AddSubtitles(subtitlesUri=sources.first().uri,
                                    srtContent=SubtitleParser.generateSrt(cues), fileName=LocalCaptions.names[styleIndex],
                                    cues=cues,color=LocalCaptions.colors[styleIndex],backgroundColor="#C0000000",fontSize=if(styleIndex in 1..3) 36 else 23)
                                viewModel.executeCommand(com.antoniopennino.thecut.commands.MutateListCommand("Transcribir") { ops ->
                                    ops.filterNot { it is EditOperation.AddSubtitles } + op
                                })
                                enterSubtitlesEditingMode()
                            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch (e: Throwable) { Toast.makeText(host,"Error de transcripción. Revisá el modelo y el audio.",Toast.LENGTH_LONG).show() }
                            finally { progress.dismiss() }
                        }
                    }.show()
            }.show()
    }

    private fun narrate() {
        val at = getGlobalPosition()
        val input = android.widget.EditText(this).apply {
            hint="Escribí la narración en español"
            filters=arrayOf(android.text.InputFilter.LengthFilter(android.speech.tts.TextToSpeech.getMaxSpeechInputLength()))
        }
        val host=this
        MaterialAlertDialogBuilder(this).setTitle("Narrar desde ${at/1000.0} s").setView(input)
            .setNegativeButton("Cancelar",null).setPositiveButton("Crear pista") { _,_ ->
                val words=input.text.toString().trim()
                if (words.isNotEmpty()) lifecycleScope.launch {
                    val file=File(File(filesDir,"nglv_media").apply { mkdirs() },"narracion_${java.util.UUID.randomUUID()}.wav")
                    showLoading("Creando narración…")
                    try {
                        OfflineVoice.speak(host,words,file)
                        val reader=MediaMetadataRetriever()
                        val ms=try {
                            reader.setDataSource(file.path)
                            reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                        } finally { reader.release() }
                        check(ms>0L)
                        viewModel.addOperation(EditOperation.AddBackgroundAudio(audioUri=Uri.fromFile(file),startTimeMs=at,
                            endTimeMs=at+ms,internalEndMs=ms,originalDurationMs=ms))
                    } catch(e: Exception) {
                        file.delete()
                        if (e !is kotlinx.coroutines.CancellationException)
                            Toast.makeText(host,"Comprobá que Android tenga una voz en español instalada sin conexión",Toast.LENGTH_LONG).show()
                    } finally { hideLoading() }
                }
            }.show()
    }

    private fun separateStereo(op: EditOperation.AddBackgroundAudio) {
        val host=this
        MaterialAlertDialogBuilder(this).setTitle("Separar voz y música · estéreo")
            .setMessage("Crea dos pistas editables con el diálogo estimado y el resto de la mezcla. Funciona mejor con voz centrada. Los instrumentos del centro también se oirán en la pista de voz. Usa el fragmento guardado.")
            .setNegativeButton("Cancelar",null).setPositiveButton("Separar") { _,_ ->
                lifecycleScope.launch {
                    val path=getFilePathFromUri(op.audioUri) ?: return@launch
                    val length=(op.endTimeMs ?: getTotalSequenceDuration())-(op.startTimeMs ?: 0L)
                    val dir=File(filesDir,"nglv_media").apply { mkdirs() }
                    val id=java.util.UUID.randomUUID()
                    val voice=File(dir,"voz_$id.m4a")
                    val side=File(dir,"fondo_$id.m4a")
                    var applied=false
                    showLoading("Separando diálogo y fondo…")
                    try {
                        val channels=withContext(Dispatchers.IO) {
                            val ex=android.media.MediaExtractor()
                            try {
                                ex.setDataSource(path)
                                (0 until ex.trackCount).map { ex.getTrackFormat(it) }
                                    .firstOrNull { it.getString("mime")?.startsWith("audio/")==true }?.getInteger("channel-count")
                            } finally { ex.release() }
                        }
                        require(channels==2)
                        val graph="[0:a]dialoguenhance=original=0.35:enhance=1:voice=5,asplit[c][s];[c]pan=stereo|c0=c2|c1=c2[v];[s]pan=stereo|c0=c0-c2|c1=c1-c2[m]"
                        val cmd="-y -ss ${op.internalStartMs/1000.0} -t ${length/1000.0} -i \"$path\" -filter_complex \"$graph\" -map [v] -c:a aac -b:a 192k \"$voice\" -map [m] -c:a aac -b:a 192k \"$side\""
                        val result=processClip(voice.path) { p -> ffmpegEngine.exportFinal(cmd,length/1000.0,p) }
                        check(result is FFmpegRenderEngine.RenderResult.Success && voice.length()>0 && side.length()>0)
                        fun stem(file: File) = op.copy(audioUri=Uri.fromFile(file),internalStartMs=0L,internalEndMs=length,
                            originalDurationMs=length,beats=emptyList())
                        viewModel.executeCommand(com.antoniopennino.thecut.commands.MutateListCommand("Separar estéreo") { ops ->
                            ops.flatMap { if(it==op) listOf(stem(voice),stem(side).copy(id=id.toString(),removeOriginalAudio=false)) else listOf(it) }
                        })
                        applied=true
                    } catch(e: Exception) {
                        if (e !is kotlinx.coroutines.CancellationException) Toast.makeText(host,"Se necesita audio estéreo compatible",Toast.LENGTH_LONG).show()
                    } finally {
                        if (!applied) { voice.delete(); side.delete() }
                        hideLoading()
                    }
                }
            }.show()
    }

    private fun projectMenu() {
        if (::player.isInitialized) player.pause()
        MaterialAlertDialogBuilder(this).setTitle("Proyecto")
            .setItems(arrayOf("Cerrar proyecto","Abrir proyecto","Guardar","Guardar como…","Exportar…","Copia portátil con medios…","Diagnóstico de rendimiento","Modelos de IA local","Fundidos de video","Transcribir audio")) { _, choice ->
                when (choice) {
                    0 -> showQuitConfirmationDialog()
                    1 -> {
                        val recent = storage.getSavedProjects(this)
                        MaterialAlertDialogBuilder(this).setTitle("Abrir proyecto")
                            .setItems((recent.map { it.file.name } + "Buscar en archivos…").toTypedArray()) { _, i ->
                                if (i == recent.size) openNamedProject.launch(arrayOf("*/*"))
                                else switchProject(Uri.fromFile(recent[i].file))
                            }.show()
                    }
                    2 -> saveNamedProject()
                    3 -> saveNamedProject(true)
                    4 -> showQualitySettingsDialog()
                    5 -> backupLauncher.launch("Noel_${System.currentTimeMillis()}_portatil.nglv")
                    6 -> diagnosticMenu()
                7 -> localModels.menu()
                8 -> showFinishSettings()
                9 -> automaticDialogue()
                }
            }.show()
    }

    private val recoveryFile by lazy { android.util.AtomicFile(File(filesDir, "pending-edit.json")) }
    private val restoredFile get() = File(filesDir, "resume-edit.nglv")
    private var checkpointVersion = 0L
    private var checkpointed: VideoProject? = null
    private var lastAutoWrite: VideoProject? = null
    private var failedTarget: Uri? = null

    private fun pendingEdit(): VideoProject? {
        if (discardAutosave || !::viewModel.isInitialized || preparingBatch ||
            !viewModel.hasUnsavedEdits.value) return null
        return viewModel.project.value
    }

    private fun checkpoint(project: VideoProject, target: Uri?, version: Long) {
        countWork("copias")
        try {
            val recipe = com.antoniopennino.thecut.models.EditRecipe.fromVideoProject(project.sourceName, project)
            val json = com.antoniopennino.thecut.utils.ProjectSerializer.serialize(recipe)
            val bytes = org.json.JSONObject().put("recipe", json).put("target", target?.toString())
                .toString().toByteArray()
            synchronized(recoveryFile) {
                if (version != checkpointVersion) return
                val output = recoveryFile.startWrite()
                try {
                    output.write(bytes)
                    recoveryFile.finishWrite(output)
                    checkpointed = project
                } catch (e: Exception) {
                    recoveryFile.failWrite(output)
                    throw e
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error al guardar la recuperación", e)
            runOnUiThread {
                if (!isFinishing && !isDestroyed) Toast.makeText(this,
                    "No se pudo crear la copia de recuperación. Guardá el proyecto.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun flushPendingEdit() {
        val project = pendingEdit() ?: return
        val version = synchronized(recoveryFile) {
            if (checkpointed === project) return
            checkpointVersion += 1L
            checkpointVersion
        }
        checkpoint(project, savedTarget, version)
    }

    private fun clearCheckpoint() {
        synchronized(recoveryFile) {
            checkpointVersion++
            checkpointed = null
            recoveryFile.delete()
        }
        restoredFile.delete()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        savedTarget?.let { outState.putString("savedNglv", it.toString()) }
    }

    private fun discardRecovery() {
        discardAutosave = true
        clearCheckpoint()
    }

    private var activeFontSelectionCallback: ((com.antoniopennino.thecut.utils.FontItem) -> Unit)? = null

    private val importFontLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val importedFont = com.antoniopennino.thecut.utils.FontManager.importFontFromUri(this, uri)
            if (importedFont != null) {
                Toast.makeText(this, getString(R.string.str_toast_font_imported, importedFont.name), Toast.LENGTH_SHORT).show()
                textEditingToolbar?.findViewById<View>(R.id.formatSettingsContainer)?.let { setupTextFontSelector(it) }
                setupSubtitleFontSelector(subtitlesEditingToolbar)
                activeFontSelectionCallback?.invoke(importedFont)
            } else {
                Toast.makeText(this, R.string.str_toast_font_import_failed, Toast.LENGTH_LONG).show()
            }
        }
    }
    private var photoSequencePreviewImageView: ImageView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null && recoveryFile.baseFile.exists()) {
            startActivity(Intent(this, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            finish()
            return
        }
        savedInstanceState?.getString("savedNglv")?.let { intent.putExtra("PROJECT_URI", Uri.parse(it)) }
        setContentView(R.layout.activity_video_editing)
        photoSequencePreviewImageView = findViewById(R.id.photoSequencePreviewImageView)
        pixelsPerMs = 0.15f * resources.displayMetrics.density

        // Apply system UI visibility based on user setting
        val prefs = getSharedPreferences("thecut_prefs", MODE_PRIVATE)
        val isFullscreen = prefs.getBoolean("fullscreen_editor", true)
        if (isFullscreen) {
            window.decorView.systemUiVisibility = (
                    View.SYSTEM_UI_FLAG_FULLSCREEN
                            or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    )
        } else {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
        }

        // Initialize ViewModel and engine
        viewModel = ViewModelProvider(this).get(VideoEditingViewModel::class.java)
        ffmpegEngine = FFmpegRenderEngine(this)
        
        androidx.localbroadcastmanager.content.LocalBroadcastManager.getInstance(this).registerReceiver(
            exportReceiver,
            android.content.IntentFilter().apply {
                addAction(com.antoniopennino.thecut.services.ExportService.ACTION_EXPORT_PROGRESS)
                addAction(com.antoniopennino.thecut.services.ExportService.ACTION_EXPORT_SUCCESS)
                addAction(com.antoniopennino.thecut.services.ExportService.ACTION_EXPORT_FAILURE)
            }
        )
        
        androidx.localbroadcastmanager.content.LocalBroadcastManager.getInstance(this).registerReceiver(
            proxyReceiver,
            android.content.IntentFilter(com.antoniopennino.thecut.services.ProxyGenerationService.ACTION_PROXY_GENERATED)
        )

        // Fixed cadence also covers continuous editing without waiting for an idle period.
        lifecycleScope.launch {
            var nextSave = android.os.SystemClock.elapsedRealtime() + 15000L
            while (true) {
                kotlinx.coroutines.delay(3000L)
                val project = pendingEdit() ?: continue
                val target = savedTarget
                val version = synchronized(recoveryFile) { checkpointVersion }
                if (synchronized(recoveryFile) { checkpointed !== project }) {
                    withContext(Dispatchers.IO) { checkpoint(project, target, version) }
                }
                val now = android.os.SystemClock.elapsedRealtime()
                if (!isFinishing && target != null && target == savedTarget && target != failedTarget &&
                    now >= nextSave && !writingProject && pendingEdit() === project &&
                    synchronized(recoveryFile) { checkpointed === project } && lastAutoWrite !== project) {
                    nextSave = now + 15000L
                    writeNamedProject(target, null, automatic = true)
                }
            }
        }

        // Register back-press callback to prompt for quit confirmation
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (::fullscreenController.isInitialized && fullscreenController.isFullscreen) {
                    fullscreenController.exitFullscreenMode()
                } else if (::handwritingDelegate.isInitialized && handwritingDelegate.isActive) {
                    val canvasView = findViewById<HandwritingCanvasView>(R.id.handwritingCanvasView)
                    if (canvasView != null && !canvasView.isEmpty()) {
                        MaterialAlertDialogBuilder(this@VideoEditingActivity)
                            .setTitle("Discard Handwriting?")
                            .setMessage("Are you sure you want to discard your drawing?")
                            .setPositiveButton("Discard") { _, _ -> handwritingDelegate.close() }
                            .setNegativeButton("Keep Editing", null)
                            .show()
                    } else {
                        handwritingDelegate.close()
                    }
                } else {
                    showQuitConfirmationDialog()
                }
            }
        })

        // ── Copy the bundled font from assets → cacheDir so FFmpeg can read it ──
        // The font must exist at:  app/src/main/assets/fonts/Roboto-Regular.ttf
        fontFilePath = ffmpegEngine.copyFontToCache("fonts/Roboto-Regular.ttf")
        Log.d(TAG, "Font path: $fontFilePath")
        Log.d(TAG, "Font file exists: ${fontFilePath?.let { File(it).exists() }}")
        if (fontFilePath == null) {
            Log.e(TAG, "Font copy failed — text overlays will not render. " +
                    "Make sure assets/fonts/Roboto-Regular.ttf exists in the project.")
        }

        // Initialize UI components
        initializeViews()
        applyOrientationLayout(resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
        setupExoPlayer()
        setupCustomSeeker()
        handwritingDelegate = com.antoniopennino.thecut.delegates.HandwritingDelegate(
            activity = this,
            callbacks = object : com.antoniopennino.thecut.delegates.HandwritingDelegate.Callbacks {
                override fun onRequestCloseOtherModes() = closeActiveEditingModes()
                override fun setActiveToolButton(viewId: Int) = this@VideoEditingActivity.setActiveToolButton(viewId)
                override fun pausePlayback() {
                    if (::player.isInitialized && player.isPlaying) {
                        player.pause()
                        btnPlayPause.setImageResource(R.drawable.ic_play_24)
                    }
                }
                override fun getVideoRect(): android.graphics.RectF = this@VideoEditingActivity.getVideoRect()
                override fun getPrimaryAspectRatio(): Float = primaryVideoAspectRatio
                override fun onDrawingCommitted(file: File) {
                    val startTimeMs = getGlobalPosition()
                    val sequenceDuration = getTotalSequenceDuration().coerceAtLeast(3000L)
                    val endTimeMs = (startTimeMs + 4000L).coerceAtMost(sequenceDuration)
                    val overlayOp = com.antoniopennino.thecut.models.EditOperation.AddImageOverlay(
                        imageUri = Uri.fromFile(file),
                        relativeX = 0.5f,
                        relativeY = 0.5f,
                        relativeWidth = 1.0f,
                        relativeHeight = 1.0f,
                        rotationAngle = 0f,
                        startTimeMs = startTimeMs,
                        endTimeMs = endTimeMs
                    )
                    viewModel.addOperation(overlayOp)
                    viewModel.project.value?.let { renderTracks(it) }
                }
            }
        )
        handwritingDelegate.setupControls()
        snapshotDelegate = com.antoniopennino.thecut.delegates.SnapshotDelegate(
            activity = this,
            callbacks = object : com.antoniopennino.thecut.delegates.SnapshotDelegate.Callbacks {
                override fun onRequestCloseOtherModes() = closeActiveEditingModes()
                override fun getPlayerView(): android.view.ViewGroup = playerView
            }
        )
        voiceOverDelegate = com.antoniopennino.thecut.delegates.VoiceOverDelegate(
            activity = this,
            callbacks = object : com.antoniopennino.thecut.delegates.VoiceOverDelegate.Callbacks {
                override fun getGlobalPosition(): Long = this@VideoEditingActivity.getGlobalPosition()
                override fun onRecordingStarted() {
                    if (::player.isInitialized) {
                        volumeBeforeNarration = player.volume
                        player.volume = 0f
                        timelineAudioPlayers.values.forEach { it.second.pause() }
                        player.play()
                        btnPlayPause.setImageResource(R.drawable.ic_pause_24)
                    }
                }
                override fun onRecordingStopped() {
                    val previous = volumeBeforeNarration
                    volumeBeforeNarration = null
                    if (::player.isInitialized) {
                        player.pause()
                        if (previous != null) player.volume = previous
                        explicitAudioSeek = true
                        btnPlayPause.setImageResource(R.drawable.ic_play_24)
                    }
                }
                override fun onVoiceOverRecorded(audioUri: Uri, startTimeMs: Long, durationMs: Long) {
                    viewModel.addBackgroundAudioOperation(
                        audioUri = audioUri,
                        startTimeMs = startTimeMs,
                        endTimeMs = startTimeMs + durationMs,
                        internalStartMs = 0L,
                        internalEndMs = durationMs
                    )
                }
                override fun clearActiveToolButton() = setActiveToolButton(-1)
            }
        )
        clipEffectsDelegate = com.antoniopennino.thecut.delegates.ClipEffectsDelegate(
            activity = this,
            callbacks = object : com.antoniopennino.thecut.delegates.ClipEffectsDelegate.Callbacks {
                override fun getExistingColorFilterName(clipIndex: Int): String? =
                    viewModel.project.value?.operations
                        ?.filterIsInstance<EditOperation.ColorFilter>()
                        ?.find { it.index == clipIndex }?.filterName
                override fun setColorFilter(clipIndex: Int, filterName: String) =
                    viewModel.setColorFilter(clipIndex, filterName)
                override fun applyColorFilterPreview(filterName: String) = applyColorFilterToPlayer(filterName)
                override fun getChunkCount(): Int = chunkDurationsMs.size
                override fun renderTracks() {
                    viewModel.project.value?.let { renderTracks(it) }
                }
                override fun getExistingTransition(index: Int): Pair<String, Long>? {
                    val op = viewModel.project.value?.operations
                        ?.filterIsInstance<EditOperation.Transition>()
                        ?.find { it.index == index } ?: return null
                    return Pair(op.type, op.durationMs)
                }
                override fun applyTransition(index: Int, type: String, durationMs: Long) {
                    val proj = viewModel.project.value ?: return
                    val existing = proj.operations
                        .filterIsInstance<EditOperation.Transition>()
                        .find { it.index == index }
                    if (type == "none") {
                        if (existing != null) viewModel.removeOperation(existing.id)
                    } else {
                        if (existing != null) {
                            viewModel.updateOperation(existing.copy(type = type, durationMs = durationMs))
                        } else {
                            viewModel.addTransitionOperation(index, type, durationMs)
                        }
                    }
                }
                override fun getTransitionCount(): Int = chunkDurationsMs.size - 1
                override fun getExistingAdjust(clipIndex: Int): EditOperation.Adjust? =
                    viewModel.project.value?.operations
                        ?.filterIsInstance<EditOperation.Adjust>()
                        ?.find { it.index == clipIndex }
                override fun setAdjust(clipIndex: Int, adjust: EditOperation.Adjust) {
                    viewModel.setAdjust(
                        index = clipIndex,
                        brightness = adjust.brightness,
                        contrast = adjust.contrast,
                        warmth = adjust.warmth,
                        shadow = adjust.shadow,
                        highlights = adjust.highlights,
                        saturation = adjust.saturation,
                        exposure = adjust.exposure,
                        sharpen = adjust.sharpen,
                        vignette = adjust.vignette
                    )
                }
                override fun applyAdjustPreview(clipIndex: Int, adjust: EditOperation.Adjust) {
                    val filterName = viewModel.project.value?.operations
                        ?.filterIsInstance<EditOperation.ColorFilter>()
                        ?.find { it.index == clipIndex }?.filterName ?: "none"
                    applyColorFilterAndAdjustToPlayer(filterName, adjust)
                }
            }
        )
        fontManagerDelegate = com.antoniopennino.thecut.delegates.FontManagerDelegate(
            activity = this,
            callbacks = object : com.antoniopennino.thecut.delegates.FontManagerDelegate.Callbacks {
                override fun getBundledFontPath(): String? = fontFilePath
                override fun getCurrentFontPath(): String? = draggableTextOverlay?.currentFontPath
                override fun applyFontToTextOverlay(path: String) {
                    draggableTextOverlay?.setFontPath(path)
                }
                override fun refreshFontSelectors() {
                    textEditingToolbar?.findViewById<View>(R.id.formatSettingsContainer)?.let { setupTextFontSelector(it) }
                    setupSubtitleFontSelector(subtitlesEditingToolbar)
                }
                override fun launchFontImport(onImported: (com.antoniopennino.thecut.utils.FontItem) -> Unit) {
                    activeFontSelectionCallback = onImported
                    importFontLauncher.launch(arrayOf("font/ttf", "font/otf", "application/x-font-ttf", "application/x-font-opentype", "*/*"))
                }
            }
        )
        observeViewModelState()

        // Play/Pause button logic
        btnPlayPause.setBounceClickListener {
            if (::player.isInitialized && isVideoLoaded) {
                if (player.isPlaying) {
                    player.pause()
                    btnPlayPause.setImageResource(R.drawable.ic_play_24)
                } else {
                    val totalDuration = getTotalSequenceDuration()
                    val currentGlobalPos = getGlobalPosition()
                    
                    // If we reached the end of the timeline, restart from beginning
                    if (currentGlobalPos >= totalDuration - 100L || player.playbackState == Player.STATE_ENDED) {
                        seekToGlobalPosition(0L)
                        timelineHorizontalScroll.scrollTo(0, 0)
                        updateDurationDisplay(0, totalDuration.toInt())
                    }
                    
                    player.play()
                    btnPlayPause.setImageResource(R.drawable.ic_pause_24)
                }
            }
        }

        // Mute/Unmute button logic (icon only, no function yet)
        val btnMute = findViewById<ImageButton>(R.id.btnMute)
        btnMute.setBounceClickListener {
            if (::player.isInitialized) {
                val isCurrentlyMuted = player.volume == 0f
                if (isCurrentlyMuted) {
                    player.volume = 1f
                    btnMute.setImageResource(R.drawable.ic_volume_up_24)
                    viewModel.project.value?.let { proj ->
                        val muteOp = proj.operations.find { it is EditOperation.MuteAudio } as? EditOperation.MuteAudio
                        if (muteOp != null) {
                            viewModel.removeOperation(muteOp.id)
                        }
                    }
                } else {
                    player.volume = 0f
                    btnMute.setImageResource(R.drawable.ic_volume_off_24)
                    viewModel.addMuteAudioOperation()
                }
            }
        }

        val btnCaptureFrame = findViewById<ImageButton>(R.id.btnCaptureFrame)
        btnCaptureFrame.setBounceClickListener {
            snapshotDelegate.captureCurrentFrame()
        }

        val btnMagnet = findViewById<ImageButton>(R.id.btnMagnet)
        btnMagnet.setImageResource(if (isMagnetEnabled) R.drawable.ic_magnet_24 else R.drawable.ic_magnet_off_24)
        btnMagnet.setBounceClickListener {
            isMagnetEnabled = !isMagnetEnabled
            if (isMagnetEnabled) {
                btnMagnet.setImageResource(R.drawable.ic_magnet_24)
                Toast.makeText(this, "Imán activo · Ajusta el cursor a cortes y ritmos", Toast.LENGTH_SHORT).show()
            } else {
                btnMagnet.setImageResource(R.drawable.ic_magnet_off_24)
                Toast.makeText(this, "Imán desactivado · Desplazamiento libre", Toast.LENGTH_SHORT).show()
            }
            draggableTextOverlay?.isSnappingEnabled = isMagnetEnabled
            draggableImageOverlay?.isSnappingEnabled = isMagnetEnabled
        }

        btnMoveLayerUp = findViewById(R.id.btnMoveLayerUp)
        btnMoveLayerDown = findViewById(R.id.btnMoveLayerDown)
        btnMoveLayerUp.setBounceClickListener {
            viewModel.selectedOperationId.value?.let { id ->
                viewModel.moveOverlayOperation(id, moveUp = true)
            }
        }
        btnMoveLayerDown.setBounceClickListener {
            viewModel.selectedOperationId.value?.let { id ->
                viewModel.moveOverlayOperation(id, moveUp = false)
            }
        }


        // Update play/pause button icon on playback state change
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    btnPlayPause.setImageResource(R.drawable.ic_pause_24)
                } else {
                    btnPlayPause.setImageResource(R.drawable.ic_play_24)
                }
                if (::fullscreenController.isInitialized) {
                    fullscreenController.updatePlayPauseIcon(isPlaying)
                }
            }
        })
    }


    private fun showProErrorDialog(errorCode: ErrorCode, technicalLog: String) {
        val intent = Intent(this, ErrorDisplayActivity::class.java).apply {
            putExtra("ERROR_CODE", errorCode.code)
            putExtra("ERROR_DESCRIPTION", errorCode.description)
            putExtra("ERROR_LOG", technicalLog)
        }
        startActivity(intent)
    }

    private fun initializeViews() {
        playerView = findViewById(R.id.playerView)
        playerContainer = findViewById(R.id.playerContainer)
        bgPreviewImageView = findViewById(R.id.bgPreviewImageView)
        transitionPreviewOverlayView = findViewById(R.id.transitionPreviewOverlayView)
        canvasContainer = findViewById(R.id.canvasContainer)

        btnExpandTimeline = findViewById(R.id.btnExpandTimeline)
        pipPlayerContainer = findViewById(R.id.pipPlayerContainer)

        fullscreenController = com.antoniopennino.thecut.delegates.FullscreenController(
            rootView = window.decorView,
            callbacks = object : com.antoniopennino.thecut.delegates.FullscreenController.Callbacks {
                override fun isVideoReady(): Boolean = ::player.isInitialized && isVideoLoaded
                override fun onPlayPauseToggle() {
                    if (player.isPlaying) {
                        player.pause()
                    } else {
                        val totalDuration = getTotalSequenceDuration()
                        val currentGlobalPos = getGlobalPosition()
                        if (currentGlobalPos >= totalDuration - 100L || player.playbackState == Player.STATE_ENDED) {
                            seekToGlobalPosition(0L)
                            timelineHorizontalScroll.scrollTo(0, 0)
                            updateDurationDisplay(0, totalDuration.toInt())
                        }
                        player.play()
                    }
                }
                override fun getTotalDuration(): Long = getTotalSequenceDuration()
                override fun onSeekFromFullscreen(targetMs: Long) {
                    seekToGlobalPosition(targetMs)
                    isProgrammaticScroll = true
                    timelineHorizontalScroll.scrollTo((targetMs * pixelsPerMs).toInt(), 0)
                    isProgrammaticScroll = false
                    val totalMs = getTotalSequenceDuration()
                    tvDuration.text = "${formatDuration(targetMs.toInt())} / ${formatDuration(totalMs.toInt())}"
                }
                override fun onReparentCanvas(targetContainer: ViewGroup) {
                    reparentCanvasContainer(targetContainer)
                }
                override fun formatDuration(durationMs: Int): String {
                    return this@VideoEditingActivity.formatDuration(durationMs)
                }
            }
        )

        setupPipAndExpandControls()

        val canvasLayoutListener = android.view.ViewTreeObserver.OnGlobalLayoutListener {
            triggerCanvasLayoutUpdate()
        }
        playerContainer.viewTreeObserver.addOnGlobalLayoutListener(canvasLayoutListener)
        pipPlayerContainer.viewTreeObserver.addOnGlobalLayoutListener(canvasLayoutListener)
        fullscreenController.fullscreenCanvasHolder.viewTreeObserver.addOnGlobalLayoutListener(canvasLayoutListener)

        subtitleStudioDelegate = com.antoniopennino.thecut.delegates.SubtitleStudioDelegate(
            context = this,
            lifecycleOwner = this,
            viewModel = viewModel,
            generateSubtitlesUseCase = generateSubtitlesUseCase,
            callbacks = object : com.antoniopennino.thecut.delegates.SubtitleStudioDelegate.Callbacks {
                override fun getCurrentPlaybackPosition(): Long = getGlobalPosition()
                override fun onSeekAndPlay(positionMs: Long) {
                    if (::player.isInitialized) {
                        seekToGlobalPosition(positionMs)
                        player.play()
                    }
                }
                override fun onSubtitleOpChanged(op: EditOperation.AddSubtitles) {
                    updateSubtitleOp(op)
                }
                override fun onSubtitleCuesUpdated(cues: List<SubtitleCue>) {
                    textOverlayView?.setSubtitleCues(cues)
                }
                override fun refreshSubtitlesUi() {
                    updateSubtitlesUi()
                }
            }
        )

        tvDuration = findViewById(R.id.tvDuration)
        sequenceTrackContainer = findViewById(R.id.sequenceTrackContainer)
        customVideoSeeker = findViewById(R.id.customVideoSeeker)
        timeRulerView = findViewById(R.id.timeRulerView)
        loadingScreen = findViewById(R.id.loadingScreen)
        showLoading(getString(R.string.loading), getString(R.string.loading_tag))
        isImportLoading = true
        exportScreen = findViewById(R.id.exportScreen)
        exportScreen.findViewById<View>(R.id.btnCancelExport)?.setBounceClickListener {
            cancelExport()
        }
        exportDelegate = com.antoniopennino.thecut.delegates.ExportDelegate(
            context = this,
            viewModel = viewModel,
            exportScreen = exportScreen,
            callbacks = object : com.antoniopennino.thecut.delegates.ExportDelegate.Callbacks {
                override fun onCommitActiveEdits() {
                    commitActiveEditsIfAny()
                }
                override fun isShowingPreview(): Boolean = isShowingPreview
                override fun onDismissPreview() {
                    dismissPreview()
                }
                override fun onPickDirectoryRequested() {
                    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                    try {
                        startActivityForResult(intent, PICK_DIRECTORY_REQUEST)
                    } catch (e: android.content.ActivityNotFoundException) {
                        Toast.makeText(this@VideoEditingActivity, R.string.toast_failed_to_select_folder, Toast.LENGTH_SHORT).show()
                    }
                }
                override fun onExportRequested() {
                    saveAction()
                }
                override fun onCancelExportJob() {
                    lifecycleScope.launch {
                        try {
                            ffmpegEngine.cancelAllSessions()
                        } catch (e: Exception) {
                            Log.e(TAG, "Error cancelling FFmpeg sessions: ${e.message}")
                        }
                    }
                    exportJob?.cancel()
                }
            }
        )
        previewLoadingOverlay = findViewById(R.id.previewLoadingOverlay)
        lottieAnimationView = findViewById(R.id.lottieAnimation)
        textTrackContainer = findViewById(R.id.textTrackContainer)
        imageTrackContainer = findViewById(R.id.imageTrackContainer)
        audioTrackContainer = findViewById(R.id.audioTrackContainer)

        btnPlayPause = findViewById(R.id.btnPlayPause)
        timelineHorizontalScroll = findViewById(R.id.timelineHorizontalScroll)
        timelineContainer = findViewById(R.id.timelineContainer)
        timelineVerticalScroll = findViewById(R.id.timelineVerticalScroll)
        timelineController = com.antoniopennino.thecut.delegates.TimelineController(
            context = this,
            rootView = window.decorView,
            callbacks = object : com.antoniopennino.thecut.delegates.TimelineController.Callbacks {
                override fun getTotalDuration(): Long = getTotalSequenceDuration()
                override fun getCurrentPosition(): Long = getGlobalPosition()
                override fun onRenderTracks() {
                    viewModel.project.value?.let { renderTracks(it) }
                }
                override fun onCanvasLayoutUpdateNeeded() {
                    triggerCanvasLayoutUpdate()
                    customVideoSeeker.invalidate()
                }
                override fun reparentCanvas(targetContainer: ViewGroup) {
                    reparentCanvasContainer(targetContainer)
                }
                override fun dpToPx(dp: Int): Int = dp.dpToPx()
                override fun onKeyframeTrackClicked(operationId: String, isText: Boolean) {
                    viewModel.selectOperation(operationId)
                    enterKeyframeEditingMode(isText)
                }
            }
        )
        silenceCutDelegate = com.antoniopennino.thecut.delegates.SilenceCutDelegate(
            context = this,
            lifecycleOwner = this,
            viewModel = viewModel,
            callbacks = object : com.antoniopennino.thecut.delegates.SilenceCutDelegate.Callbacks {
                override fun getSelectedVideoIndex(): Int? = selectedVideoIndex
                override fun getSequenceItems(): List<com.antoniopennino.thecut.models.EditOperation.MergeItem> = getSequenceItems()
                override fun onSilencesApplied() {
                    if (::player.isInitialized) {
                        player.seekTo(0)
                    }
                    customVideoSeeker.invalidate()
                }
            }
        )
        setupTimelineInteractions()
        setupAudioQuickActions()
        setupPreviewOverlays()
        setupTextEditingToolbar()
        setupDraggableImageOverlay()
        setupMaskAndCropOverlays()
        setupDirectFrameAdjustment()
        setupImageEditingToolbar()
        setupVideoEditingToolbar()
        setupSpeedEditingToolbar()
        setupAudioEditingToolbar()
        setupCropEditingToolbar()
        setupSubtitlesEditingToolbar()
        setupBackgroundEditingToolbar()
        setupKeyframeEditingToolbar()
        setupTopBarAndToolButtons()
        setupHistoryAndSaveButtons()

        try {
            lottieAnimationView.playAnimation()
        } catch (e: Exception) {
            Log.e("LottieError", "Error loading Lottie animation: ${e.message}")
        }
    }

    private fun setupTimelineInteractions() {
        btnTimelineAdd = findViewById(R.id.btnTimelineAdd)
        
        emptyProjectState = findViewById(R.id.emptyProjectState)
        emptyProjectState.setBounceClickListener {
            openFilePickerMain()
        }

        btnTimelineAdd.setBounceClickListener {
            openFilePickerMerge()
        }

        timelineContainer.post {
            val halfWidth = timelineContainer.width / 2
            timelineHorizontalScroll.setPadding(halfWidth, 0, halfWidth, 0)
            updateTimelineAddButtonPosition()
        }

        timelineVerticalScroll.setOnScrollChangeListener { _, _, _, _, _ ->
            updateTimelineAddButtonPosition()
        }

        timelineHorizontalScroll.setOnScrollChangeListener { _, scrollX, _, _, _ ->
            if (!isTrackDragging && !isProgrammaticScroll && (!::player.isInitialized || !player.isPlaying || isUserScrollingTimeline)) {
                if (::player.isInitialized && player.playWhenReady) player.pause()
                var targetMs = (scrollX / pixelsPerMs).toLong()

                if (isMagnetEnabled) {
                    val snapTargets = getSnapTargetsMs()
                    val thresholdPx = 10f
                    val thresholdMs = (thresholdPx / pixelsPerMs).toLong()

                    var snapped = false
                    for (target in snapTargets) {
                        if (Math.abs(targetMs - target) <= thresholdMs) {
                            targetMs = target
                            snapped = true
                            if (lastSnappedTargetMs != target) {
                                timelineHorizontalScroll.performAppHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                                lastSnappedTargetMs = target
                            }
                            if (!isUserScrollingTimeline) {
                                val snappedScrollX = (targetMs * pixelsPerMs).toInt()
                                if (scrollX != snappedScrollX) {
                                    isProgrammaticScroll = true
                                    timelineHorizontalScroll.scrollTo(snappedScrollX, 0)
                                    isProgrammaticScroll = false
                                }
                            }
                            break
                        }
                    }
                    if (!snapped) {
                        lastSnappedTargetMs = -1L
                    }
                } else {
                    lastSnappedTargetMs = -1L
                }

                seekToGlobalPosition(targetMs)
            }
            updateTimelineAddButtonPosition()
        }

        (timelineHorizontalScroll as com.antoniopennino.thecut.customviews.TimelineScrollView).apply {
            zoom = scaleDetector.also { it.isQuickScaleEnabled = false }
            pausePlayback = { if (::player.isInitialized && player.playWhenReady) player.pause() }
        }
        var blankDownX = 0f
        var blankDownY = 0f
        var blankTap = false
        val tapSlop = android.view.ViewConfiguration.get(this).scaledTouchSlop
        timelineHorizontalScroll.setOnTouchListener { _, event ->
            // Track handles consume their own taps. Here only empty space remains.
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    blankDownX = event.rawX
                    blankDownY = event.rawY
                    blankTap = true
                }
                MotionEvent.ACTION_MOVE -> if (kotlin.math.hypot(event.rawX-blankDownX,event.rawY-blankDownY) > tapSlop) blankTap = false
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> blankTap = false
                MotionEvent.ACTION_UP -> if (blankTap && !scaleDetector.isInProgress) {
                    blankTap = false
                    if (selectedVideoIndex != null) {
                        selectedVideoIndex = null
                        exitVideoEditingMode()
                        viewModel.project.value?.let { renderTracks(it) }
                    }
                    if (viewModel.selectedOperationId.value != null) {
                        commitActiveEditsIfAny()
                        viewModel.selectOperation(null)
                    }
                }
            }
            if (scaleDetector.isInProgress) {
                true
            } else {
                when (event.action) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        isUserScrollingTimeline = true
                        if (::player.isInitialized && player.isPlaying) {
                            player.pause()
                            btnPlayPause.setImageResource(R.drawable.ic_play_24)
                        }
                    }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        isUserScrollingTimeline = true
                    }
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                        isUserScrollingTimeline = false
                        if (isMagnetEnabled) {
                            val scrollX = timelineHorizontalScroll.scrollX
                            val targetMs = (scrollX / pixelsPerMs).toLong()
                            val snapTargets = getSnapTargetsMs()
                            val thresholdPx = 10f
                            val thresholdMs = (thresholdPx / pixelsPerMs).toLong()
                            for (target in snapTargets) {
                                if (Math.abs(targetMs - target) <= thresholdMs) {
                                    val snappedScrollX = (target * pixelsPerMs).toInt()
                                    if (scrollX != snappedScrollX) {
                                        isProgrammaticScroll = true
                                        timelineHorizontalScroll.scrollTo(snappedScrollX, 0)
                                        isProgrammaticScroll = false
                                        seekToGlobalPosition(target)
                                    }
                                    break
                                }
                            }
                        }
                    }
                }
                false
            }
        }
    }

    private fun setupPreviewOverlays() {
        textOverlayView = try {
            findViewById<com.antoniopennino.thecut.customviews.TextOverlayView>(R.id.textOverlayView)?.also { overlay ->
                overlay.onSubtitlePositionChanged = { relX, relY ->
                    val project = viewModel.project.value
                    val subOp = project?.operations?.find { it is EditOperation.AddSubtitles } as? EditOperation.AddSubtitles
                    if (subOp != null) {
                        updateSubtitleOp(subOp.copy(relativeX = relX, relativeY = relY))
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "TextOverlayView not found in layout: ${e.message}")
            null
        }

        imageOverlayView = try {
            findViewById(R.id.imageOverlayView)
        } catch (e: Exception) {
            Log.w(TAG, "ImageOverlayView not found in layout: ${e.message}")
            null
        }

        draggableTextOverlay = try {
            findViewById<DraggableTextOverlayView>(R.id.draggableTextOverlay)?.also { overlay ->
                overlay.isSnappingEnabled = isMagnetEnabled
                overlay.onPositionChanged = { rx, ry ->
                    if (isKeyframeEditingMode && activeKeyframeProperty == "Position") {
                        val selectedId = viewModel.selectedOperationId.value
                        if (selectedId != null) {
                            val op = viewModel.project.value?.operations?.find { (it as? EditOperation.AddText)?.id == selectedId } as? EditOperation.AddText
                            if (op != null) {
                                val globalTimeMs = getGlobalPosition()
                                val start = op.startTimeMs ?: 0L
                                val relativeTimeMs = globalTimeMs - start
                                val currentList = op.positionKeyframes.toMutableList()
                                val existingIndex = currentList.indexOfFirst { Math.abs(it.timeMs - relativeTimeMs) < 150 }
                                val newPoint = EditOperation.KeyframePoint(relativeTimeMs, rx, ry)
                                if (existingIndex != -1) {
                                    currentList[existingIndex] = newPoint
                                } else {
                                    currentList.add(newPoint)
                                }
                                val newOp = op.copy(positionKeyframes = currentList)
                                viewModel.updateOperation(newOp)
                            }
                        }
                    }
                }
                overlay.onTextCommitted = { text, fontSize, relX, relY, color, fontPath, opacity, borderThickness, borderColor, textAlign, letterSpacing, lineSpacing ->
                    val selectedId = viewModel.selectedOperationId.value
                    if (isKeyframeEditingMode) {
                        if (selectedId != null) {
                            val op = viewModel.project.value?.operations?.find { (it as? EditOperation.AddText)?.id == selectedId } as? EditOperation.AddText
                            if (op != null) {
                                val globalTimeMs = getGlobalPosition()
                                val start = op.startTimeMs ?: 0L
                                val relativeTimeMs = globalTimeMs - start
                                val currentList = op.positionKeyframes.toMutableList()
                                val existingIndex = currentList.indexOfFirst { Math.abs(it.timeMs - relativeTimeMs) < 150 }
                                val newPoint = EditOperation.KeyframePoint(relativeTimeMs, relX, relY)
                                if (existingIndex != -1) {
                                    currentList[existingIndex] = newPoint
                                } else {
                                    currentList.add(newPoint)
                                }
                                val newOp = op.copy(positionKeyframes = currentList)
                                viewModel.updateOperation(newOp)
                            }
                        }
                    } else {
                        if (selectedId != null) {
                            val op = viewModel.project.value?.operations?.find { (it as? EditOperation.AddText)?.id == selectedId } as? EditOperation.AddText
                            if (op != null) {
                                viewModel.updateOperation(op.copy(
                                    text = text, fontSize = fontSize, relativeX = relX, relativeY = relY, color = color,
                                    fontPath = fontPath, opacity = opacity, borderThickness = borderThickness, borderColor = borderColor,
                                    textAlign = textAlign, letterSpacing = letterSpacing, lineSpacing = lineSpacing
                                ))
                            }
                        } else {
                        val start = getGlobalPosition()
                        val end = minOf(start + 3000L, getTotalSequenceDuration())
                        viewModel.addTextOperation(
                            text = text,
                            fontSize = fontSize,
                            position = "Center Align",
                            relativeX = relX,
                            relativeY = relY,
                            color = color,
                            startTimeMs = start,
                            endTimeMs = end,
                            fontPath = fontPath,
                            opacity = opacity,
                            borderThickness = borderThickness,
                            borderColor = borderColor,
                            textAlign = textAlign,
                            letterSpacing = letterSpacing,
                            lineSpacing = lineSpacing
                        )
                    }
                    viewModel.selectOperation(null)
                    exitTextEditingMode()
                }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "DraggableTextOverlayView not found: ${e.message}")
            null
        }
    }

    private fun setupTextEditingToolbar() {
        textEditingToolbar = try {
            findViewById<View>(R.id.textEditingToolbar)?.also { toolbar ->
                toolbar.findViewById<ImageButton>(R.id.btnTextCancel)?.setBounceClickListener {
                    draggableTextOverlay?.deactivate()
                    viewModel.selectOperation(null)
                    exitTextEditingMode()
                }
                toolbar.findViewById<View>(R.id.btnTextDone)?.setBounceClickListener {
                    draggableTextOverlay?.commitText()
                }
                toolbar.findViewById<View>(R.id.btnTextDelete)?.setBounceClickListener {
                    MaterialAlertDialogBuilder(this@VideoEditingActivity)
                        .setTitle("Delete Text")
                        .setMessage("Are you sure you want to delete this text overlay?")
                        .setPositiveButton("Delete") { _, _ ->
                            draggableTextOverlay?.deactivate()
                            viewModel.selectedOperationId.value?.let { id ->
                                viewModel.removeOperation(id)
                            }
                            exitTextEditingMode()
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
                toolbar.findViewById<View>(R.id.btnTextDuplicate)?.setBounceClickListener {
                    duplicateSelectedOverlay()
                }


                val btnKeyboard = toolbar.findViewById<ImageButton>(R.id.btnTextKeyboardTab)
                val btnPalette = toolbar.findViewById<ImageButton>(R.id.btnTextPaletteTab)
                val btnFormat = toolbar.findViewById<ImageButton>(R.id.btnTextFormatTab)
                val colorContainer = toolbar.findViewById<View>(R.id.colorPickerContainer)
                val formatContainer = toolbar.findViewById<View>(R.id.formatSettingsContainer)

                fun resetTabs() {
                    colorContainer?.visibility = View.GONE
                    formatContainer?.visibility = View.GONE
                    btnKeyboard?.setColorFilter(getColor(R.color.toolTextInactive))
                    btnPalette?.setColorFilter(getColor(R.color.toolTextInactive))
                    btnFormat?.setColorFilter(getColor(R.color.toolTextInactive))
                }

                draggableTextOverlay?.onEditingFocused = {
                    resetTabs()
                    btnKeyboard?.setColorFilter(getColor(R.color.colorPrimary))
                }

                btnKeyboard?.setBounceClickListener {
                    resetTabs()
                    btnKeyboard.setColorFilter(getColor(R.color.colorPrimary))
                    draggableTextOverlay?.requestEditingFocus()
                }

                btnPalette?.setBounceClickListener {
                    draggableTextOverlay?.hideKeyboard()

                    resetTabs()
                    colorContainer?.visibility = View.VISIBLE
                    btnPalette.setColorFilter(getColor(R.color.colorPrimary))
                    setupColorPicker(toolbar)
                }

                btnFormat?.setBounceClickListener {
                    draggableTextOverlay?.hideKeyboard()
                    
                    resetTabs()
                    formatContainer?.visibility = View.VISIBLE
                    btnFormat.setColorFilter(getColor(R.color.colorPrimary))
                }
                
                // Format UI listeners
                setupTextFontSelector(formatContainer)

                val seekOpacity = formatContainer?.findViewById<Slider>(R.id.seekOpacity)
                seekOpacity?.addOnChangeListener { _, value, _ ->
                    draggableTextOverlay?.setOpacity(value / 100f)
                }
                
                val seekBorderWidth = formatContainer?.findViewById<Slider>(R.id.seekBorderWidth)
                seekBorderWidth?.addOnChangeListener { _, value, _ ->
                    draggableTextOverlay?.setBorderThickness(value.toInt())
                }
                
                val seekLetterSpacing = formatContainer?.findViewById<Slider>(R.id.seekLetterSpacing)
                seekLetterSpacing?.addOnChangeListener { _, value, _ ->
                    draggableTextOverlay?.setLetterSpacing((value - 50f) / 100f)
                }

                val seekLineSpacing = formatContainer?.findViewById<Slider>(R.id.seekLineSpacing)
                seekLineSpacing?.addOnChangeListener { _, value, _ ->
                    draggableTextOverlay?.setLineSpacing((value - 50f) * 2f)
                }
                
                val btnAlignL = formatContainer?.findViewById<android.widget.Button>(R.id.btnAlignLeft)
                val btnAlignC = formatContainer?.findViewById<android.widget.Button>(R.id.btnAlignCenter)
                val btnAlignR = formatContainer?.findViewById<android.widget.Button>(R.id.btnAlignRight)
                
                btnAlignL?.setOnClickListener { 
                    draggableTextOverlay?.setTextAlign("left")
                    btnAlignL.backgroundTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.colorPrimary))
                    btnAlignC?.backgroundTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.inactiveToolBackground))
                    btnAlignR?.backgroundTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.inactiveToolBackground))
                }
                btnAlignC?.setOnClickListener { 
                    draggableTextOverlay?.setTextAlign("center") 
                    btnAlignL?.backgroundTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.inactiveToolBackground))
                    btnAlignC.backgroundTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.colorPrimary))
                    btnAlignR?.backgroundTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.inactiveToolBackground))
                }
                btnAlignR?.setOnClickListener { 
                    draggableTextOverlay?.setTextAlign("right") 
                    btnAlignL?.backgroundTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.inactiveToolBackground))
                    btnAlignC?.backgroundTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.inactiveToolBackground))
                    btnAlignR.backgroundTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.colorPrimary))
                }

                toolbar.findViewById<View>(R.id.btnTextKeyframe)?.setBounceClickListener {
                    enterKeyframeEditingMode(isText = true)
                }

                resetTabs()
                btnKeyboard?.setColorFilter(getColor(R.color.colorPrimary))
            }
        } catch (e: Exception) {
            Log.w(TAG, "Text editing toolbar not found: ${e.message}")
            null
        }
    }

    private fun setupDraggableImageOverlay() {
        draggableImageOverlay = try {
            findViewById<DraggableImageOverlayView>(R.id.draggableImageOverlay)?.also { overlay ->
                overlay.isSnappingEnabled = isMagnetEnabled
                overlay.onPositionChanged = { rx, ry ->
                    if (isKeyframeEditingMode && activeKeyframeProperty == "Position") {
                        val selectedId = viewModel.selectedOperationId.value
                        if (selectedId != null) {
                            val op = viewModel.project.value?.operations?.find { (it as? EditOperation.AddImageOverlay)?.id == selectedId } as? EditOperation.AddImageOverlay
                            if (op != null) {
                                val globalTimeMs = getGlobalPosition()
                                val start = op.startTimeMs ?: 0L
                                val relativeTimeMs = globalTimeMs - start
                                val currentList = op.positionKeyframes.toMutableList()
                                val existingIndex = currentList.indexOfFirst { Math.abs(it.timeMs - relativeTimeMs) < 150 }
                                val newPoint = EditOperation.KeyframePoint(relativeTimeMs, rx, ry)
                                if (existingIndex != -1) {
                                    currentList[existingIndex] = newPoint
                                } else {
                                    currentList.add(newPoint)
                                }
                                val newOp = op.copy(positionKeyframes = currentList)
                                viewModel.updateOperation(newOp)
                            }
                        }
                    }
                }
                overlay.onImageCommitted = { uri, relX, relY, relW, relH, rotationAngle, opacity, isMirrored, maskConfig ->
                    val selectedId = viewModel.selectedOperationId.value
                    if (isKeyframeEditingMode) {
                        if (selectedId != null) {
                            val op = viewModel.project.value?.operations?.find { (it as? EditOperation.AddImageOverlay)?.id == selectedId } as? EditOperation.AddImageOverlay
                            if (op != null) {
                                val globalTimeMs = getGlobalPosition()
                                val start = op.startTimeMs ?: 0L
                                val relativeTimeMs = globalTimeMs - start
                                val currentList = op.positionKeyframes.toMutableList()
                                val existingIndex = currentList.indexOfFirst { Math.abs(it.timeMs - relativeTimeMs) < 150 }
                                val newPoint = EditOperation.KeyframePoint(relativeTimeMs, relX, relY)
                                if (existingIndex != -1) {
                                    currentList[existingIndex] = newPoint
                                } else {
                                    currentList.add(newPoint)
                                }
                                val newOp = op.copy(positionKeyframes = currentList)
                                viewModel.updateOperation(newOp)
                            }
                        }
                    } else {
                        if (selectedId != null) {
                            val op = viewModel.project.value?.operations?.find { (it as? EditOperation.AddImageOverlay)?.id == selectedId } as? EditOperation.AddImageOverlay
                            if (op != null) {
                                viewModel.updateOperation(op.copy(
                                    imageUri = uri, relativeX = relX, relativeY = relY, relativeWidth = relW, relativeHeight = relH, rotationAngle = rotationAngle, opacity = opacity, isMirrored = isMirrored, maskConfig = maskConfig
                                ))
                            }
                        } else {
                            val start = getGlobalPosition()
                            val fileDuration = getOverlayFileDurationMs(uri)
                            val duration = fileDuration ?: 3000L
                            val end = minOf(start + duration, getTotalSequenceDuration())
                            val chromaColor = draggableImageOverlay?.currentChromaColor
                            val chromaSim = draggableImageOverlay?.currentChromaSimilarity ?: 0.1f
                            viewModel.addImageOverlayOperation(
                                imageUri = uri,
                                relativeX = relX,
                                relativeY = relY,
                                relativeWidth = relW,
                                relativeHeight = relH,
                                rotationAngle = rotationAngle,
                                startTimeMs = start,
                                endTimeMs = end,
                                fileDurationMs = fileDuration,
                                chromaKeyColor = chromaColor,
                                chromaKeySimilarity = chromaSim,
                                opacity = opacity,
                                isMirrored = isMirrored,
                                maskConfig = maskConfig
                            )
                        }
                        viewModel.selectOperation(null)
                        exitImageEditingMode()
                    }
                }
                overlay.onMaskChanged = { newMaskConfig ->
                    val selectedId = viewModel.selectedOperationId.value
                    if (selectedId != null) {
                        val op = viewModel.project.value?.operations?.find { (it as? EditOperation.AddImageOverlay)?.id == selectedId } as? EditOperation.AddImageOverlay
                        if (op != null) {
                            if (isKeyframeEditingMode) {
                                val globalTimeMs = getGlobalPosition()
                                val start = op.startTimeMs ?: 0L
                                val relativeTimeMs = globalTimeMs - start
                                var mc = newMaskConfig
                                if (activeKeyframeProperty == "Mask Position" || mc.positionKeyframes.isNotEmpty()) {
                                    val currentList = mc.positionKeyframes.toMutableList()
                                    val existingIndex = currentList.indexOfFirst { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                                    val newPoint = EditOperation.KeyframePoint(relativeTimeMs, mc.relativeX, mc.relativeY)
                                    if (existingIndex != -1) {
                                        currentList[existingIndex] = newPoint
                                    } else {
                                        currentList.add(newPoint)
                                    }
                                    mc = mc.copy(positionKeyframes = currentList)
                                }
                                viewModel.updateOperation(op.copy(maskConfig = mc))
                            } else {
                                viewModel.updateOperation(op.copy(maskConfig = newMaskConfig))
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "DraggableImageOverlayView not found: ${e.message}")
            null
        }
    }

    private fun setupMaskAndCropOverlays() {
        mainVideoMaskContainer = findViewById(R.id.mainVideoMaskContainer)
        videoMaskOverlayView = try {
            findViewById<com.antoniopennino.thecut.customviews.VideoMaskOverlayView>(R.id.videoMaskOverlayView)?.also { overlay ->
                overlay.onMaskChanged = { maskConfig ->
                    selectedVideoIndex?.let { index ->
                        if (isKeyframeEditingMode) {
                            val globalTimeMs = getGlobalPosition()
                            val sequenceItems = getSequenceItems()
                            val accumulatedStartMs = sequenceItems.take(index).sumOf { it.trimmedDurationMs }
                            val relativeTimeMs = globalTimeMs - accumulatedStartMs
                            var mc = maskConfig
                            if (activeKeyframeProperty == "Mask Position" || mc.positionKeyframes.isNotEmpty()) {
                                val currentList = mc.positionKeyframes.toMutableList()
                                val existingIndex = currentList.indexOfFirst { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                                val newPoint = EditOperation.KeyframePoint(relativeTimeMs, mc.relativeX, mc.relativeY)
                                if (existingIndex != -1) {
                                    currentList[existingIndex] = newPoint
                                } else {
                                    currentList.add(newPoint)
                                }
                                mc = mc.copy(positionKeyframes = currentList)
                            }
                            viewModel.updateMergeItemMask(index, mc)
                            mainVideoMaskContainer?.maskConfig = mc
                        } else {
                            viewModel.updateMergeItemMask(index, maskConfig)
                            mainVideoMaskContainer?.maskConfig = maskConfig
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "VideoMaskOverlayView not found: ${e.message}")
            null
        }

        cropOverlayView = try {
            findViewById<com.antoniopennino.thecut.customviews.CropOverlayView>(R.id.cropOverlayView)?.also { overlay ->
                overlay.onCropBoundsChanged = { x, y, w, h ->
                    val existing = viewModel.project.value?.operations
                        ?.filterIsInstance<com.antoniopennino.thecut.models.EditOperation.Crop>()
                        ?.lastOrNull()
                    if (existing != null) {
                        viewModel.updateOperation(existing.copy(
                            aspectRatio = "Custom",
                            xFraction = x,
                            yFraction = y,
                            wFraction = w,
                            hFraction = h
                        ))
                    } else {
                        viewModel.addCropOperation("Custom", x, y, w, h)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "CropOverlayView not found: ${e.message}")
            null
        }
    }

    private fun setupImageEditingToolbar() {
        imageEditingToolbar = try {
            findViewById<View>(R.id.imageEditingToolbar)?.also { toolbar ->
                toolbar.findViewById<ImageButton>(R.id.btnImageCancel)?.setBounceClickListener {
                    draggableImageOverlay?.deactivate()
                    viewModel.selectOperation(null)
                    exitImageEditingMode()
                }
                toolbar.findViewById<View>(R.id.btnImageDone)?.setBounceClickListener {
                    draggableImageOverlay?.commitImage()
                }
                toolbar.findViewById<View>(R.id.btnImageDelete)?.setBounceClickListener {
                    MaterialAlertDialogBuilder(this@VideoEditingActivity)
                        .setTitle("Delete Image")
                        .setMessage("Are you sure you want to delete this image overlay?")
                        .setPositiveButton("Delete") { _, _ ->
                            draggableImageOverlay?.deactivate()
                            viewModel.selectedOperationId.value?.let { id ->
                                viewModel.removeOperation(id)
                            }
                            exitImageEditingMode()
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
                toolbar.findViewById<View>(R.id.btnImageDuplicate)?.setBounceClickListener {
                    duplicateSelectedOverlay()
                }
                toolbar.findViewById<View>(R.id.btnImageMask)?.setBounceClickListener {
                    showMaskBottomSheet()
                }
                toolbar.findViewById<View>(R.id.btnImageMirror)?.setBounceClickListener {
                    draggableImageOverlay?.toggleMirror()
                }
                toolbar.findViewById<View>(R.id.btnImageChromaKey)?.setBounceClickListener {
                    showChromaKeyDialog()
                }
                toolbar.findViewById<View>(R.id.btnImageLoop)?.setBounceClickListener {
                    val selectedId = viewModel.selectedOperationId.value
                    val op = viewModel.project.value?.operations?.find { (it as? EditOperation.AddImageOverlay)?.id == selectedId } as? EditOperation.AddImageOverlay
                    if (op != null) {
                        val newIsLooping = !op.isLooping
                        val actualDuration = op.fileDurationMs ?: 3000L
                        val newEndTimeMs = if (!newIsLooping) {
                            Math.min(op.endTimeMs ?: Long.MAX_VALUE, (op.startTimeMs ?: 0L) + actualDuration)
                        } else {
                            op.endTimeMs
                        }
                        viewModel.updateOperation(op.copy(isLooping = newIsLooping, endTimeMs = newEndTimeMs))
                        
                        val color = if (newIsLooping) androidx.core.content.ContextCompat.getColor(this@VideoEditingActivity, R.color.colorPrimary) else androidx.core.content.ContextCompat.getColor(this@VideoEditingActivity, R.color.toolTextInactive)
                        toolbar.findViewById<android.widget.ImageButton>(R.id.btnImageLoop)?.setColorFilter(color)
                        toolbar.findViewById<android.widget.TextView>(R.id.tvImageLoop)?.setTextColor(color)
                    }
                }

                val slider = toolbar.findViewById<Slider>(R.id.imageRotationSlider)
                val tvValue = toolbar.findViewById<TextView>(R.id.tvImageRotationValue)
                slider?.addOnChangeListener { _, value, _ ->
                    tvValue?.text = "${value.toInt()}°"
                    draggableImageOverlay?.setRotationAngle(value)
                }

                toolbar.findViewById<View>(R.id.btnImageOpacity)?.setBounceClickListener {
                    val opacityRow = toolbar.findViewById<View>(R.id.imageOpacitySliderRow)
                    val rotationRow = toolbar.findViewById<View>(R.id.imageRotationSliderRow)
                    if (opacityRow?.visibility == View.VISIBLE) {
                        opacityRow.visibility = View.GONE
                        rotationRow?.visibility = View.VISIBLE
                        toolbar.findViewById<android.widget.ImageButton>(R.id.btnImageOpacity)?.setColorFilter(androidx.core.content.ContextCompat.getColor(this@VideoEditingActivity, R.color.toolTextInactive))
                    } else {
                        opacityRow?.visibility = View.VISIBLE
                        rotationRow?.visibility = View.GONE
                        toolbar.findViewById<android.widget.ImageButton>(R.id.btnImageOpacity)?.setColorFilter(androidx.core.content.ContextCompat.getColor(this@VideoEditingActivity, R.color.colorPrimary))
                    }
                }

                val opacitySlider = toolbar.findViewById<Slider>(R.id.imageOpacitySlider)
                val tvOpacityValue = toolbar.findViewById<TextView>(R.id.tvImageOpacityValue)
                opacitySlider?.addOnChangeListener { _, value, _ ->
                    tvOpacityValue?.text = "${value.toInt()}%"
                    draggableImageOverlay?.setOpacity(value / 100f)
                }
                toolbar.findViewById<View>(R.id.btnImageKeyframe)?.setBounceClickListener {
                    enterKeyframeEditingMode(isText = false)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Image editing toolbar not found: ${e.message}")
            null
        }
    }

    private fun setupVideoEditingToolbar() {
        videoEditingToolbar = try {
            findViewById<View>(R.id.videoEditingToolbar)?.also { toolbar ->
                toolbar.findViewById<ImageButton>(R.id.btnVideoCancel)?.setBounceClickListener {
                    selectedVideoIndex = null
                    viewModel.project.value?.let { renderTracks(it) }
                    exitVideoEditingMode()
                }
                toolbar.findViewById<ImageButton>(R.id.btnVideoSplit)?.setBounceClickListener {
                    splitSelectedVideo()
                }
                toolbar.findViewById<ImageButton>(R.id.btnVideoCutSilences)?.setBounceClickListener {
                    showCutSilencesDialog()
                }
                toolbar.findViewById<ImageButton>(R.id.btnVideoTrim)?.setBounceClickListener {
                    selectedVideoIndex?.let { index ->
                        val items = getSequenceItems()
                        if (index >= 0 && index < items.size) {
                            showVideoSegmentTrimDialog(index, items[index])
                        }
                    }
                }
                toolbar.findViewById<ImageButton>(R.id.btnVideoDelete)?.setBounceClickListener {
                    MaterialAlertDialogBuilder(this@VideoEditingActivity)
                        .setTitle("Delete Clip")
                        .setMessage("Are you sure you want to delete this clip from the project?")
                        .setPositiveButton("Delete") { _, _ ->
                            deleteSelectedVideo()
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
                toolbar.findViewById<ImageButton>(R.id.btnVideoExtractAudio)?.setBounceClickListener {
                    selectedVideoIndex?.let { index ->
                        val items = getSequenceItems()
                        if (index >= 0 && index < items.size) {
                            extractAudioFromSegment(index, items[index])
                        }
                    }
                }

                toolbar.findViewById<ImageButton>(R.id.btnVideoFreezeFrame)?.setBounceClickListener {
                    freezeFrameAtCurrentPosition()
                }
                toolbar.findViewById<ImageButton>(R.id.btnVideoSpeed)?.setBounceClickListener {
                    selectedVideoIndex?.let { index ->
                        val items = getSequenceItems()
                        if (index >= 0 && index < items.size) {
                            showSpeedEditingToolbar(index, items[index])
                        }
                    }
                }
                toolbar.findViewById<ImageButton>(R.id.btnVideoReverse)?.setBounceClickListener {
                    selectedVideoIndex?.let { index ->
                        val items = getSequenceItems()
                        if (index >= 0 && index < items.size) {
                            reverseVideoSegment(index, items[index])
                        }
                    }
                }
                toolbar.findViewById<ImageButton>(R.id.btnVideoMirror)?.setBounceClickListener {
                    selectedVideoIndex?.let { index ->
                        if (index == 0) {
                            val isCurrentlyMirrored = viewModel.project.value?.operations?.any { it is EditOperation.MirrorMain && it.isMirrored } ?: false
                            viewModel.updateMainVideoMirror(!isCurrentlyMirrored)
                        } else {
                            viewModel.toggleMergeItemMirror(index - 1)
                        }
                        viewModel.project.value?.let { renderTracks(it) }
                        syncUiWithPlayer()
                    }
                }

                toolbar.findViewById<ImageButton>(R.id.btnVideoMute)?.setBounceClickListener {
                    selectedVideoIndex?.let { index ->
                        viewModel.toggleMuteClip(index)
                        viewModel.project.value?.let { renderTracks(it) }
                        updateVideoMuteButtonState(toolbar, index)
                    }
                }
                toolbar.findViewById<ImageButton>(R.id.btnVideoFilter)?.setBounceClickListener {
                    selectedVideoIndex?.let { index ->
                        clipEffectsDelegate.showColorFilters(index)
                    }
                }
                toolbar.findViewById<ImageButton>(R.id.btnVideoMask)?.setBounceClickListener {
                    showMaskBottomSheet()
                }
                toolbar.findViewById<ImageButton>(R.id.btnVideoFrameFit)?.setOnClickListener {
                    selectedVideoIndex?.let { openClipFrame(it) }
                }
                toolbar.findViewById<ImageButton>(R.id.btnVideoAdjust)?.setBounceClickListener {
                    selectedVideoIndex?.let { openLocalStudio(it, false) }
                }
                toolbar.findViewById<ImageButton>(R.id.btnVideoMoreTools)?.setBounceClickListener {
                    selectedVideoIndex?.let { index ->
                        MaterialAlertDialogBuilder(this@VideoEditingActivity)
                    .setTitle("Más herramientas")
                    .setItems(arrayOf("Ajustes básicos", "Luz y color · Noche, Ambiente, Glamour", "Estabilizar y enderezar","Personas · texto, fondo y seguimiento","Fundidos de inicio y final")) { _, option ->
                        when (option) {
                            0 -> clipEffectsDelegate.showAdjust(index)
                            1 -> openLocalStudio(index, false)
                            2 -> openLocalStudio(index, true)
                            3 -> peopleEditor(index)
                            4 -> showFinishSettings()
                        }
                    }.show()
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Video editing toolbar not found: ${e.message}")
            null
        }
    }

    private fun openClipFrame(index: Int) {
        val items = getSequenceItems()
        val item = items.getOrNull(index) ?: return
        player.pause()
        val start = items.take(index).sumOf { it.trimmedDurationMs }
        if (getGlobalPosition() !in start until (start + item.trimmedDurationMs)) {
            seekToGlobalPosition(start, force = true)
        }
        val local = (getGlobalPosition()-start).coerceIn(0L,(item.trimmedDurationMs-1).coerceAtLeast(0L))
        val ops = viewModel.project.value?.operations ?: return
        val crop = ops.filterIsInstance<EditOperation.Crop>().lastOrNull()
        val aspect = primaryVideoAspectRatio.takeIf { it > 0f } ?: 1f
        val ratio = aspect * (crop?.wFraction ?: 1f) / (crop?.hFraction ?: 1f)
        val initial = ops.filterIsInstance<EditOperation.Adjust>().find { it.index == index }?.framing
        val image = item.isImage || isImageUri(item.uri)
        lifecycleScope.launch {
            val still = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    if (image) {
                        val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        contentResolver.openInputStream(item.uri)?.use { android.graphics.BitmapFactory.decodeStream(it,null,opts) }
                        opts.inJustDecodeBounds = false
                        while (maxOf(opts.outWidth,opts.outHeight)/opts.inSampleSize > 1280) opts.inSampleSize *= 2
                        contentResolver.openInputStream(item.uri)?.use { android.graphics.BitmapFactory.decodeStream(it,null,opts) }
                    } else {
                        val r = android.media.MediaMetadataRetriever()
                        try {
                            r.setDataSource(this@VideoEditingActivity,item.proxyUri ?: item.uri)
                            val ms = if (item.proxyUri == null) item.trimStartMs+local else item.proxyOffsetMs+local
                            r.getFrameAtTime(ms*1000,android.media.MediaMetadataRetriever.OPTION_CLOSEST)
                        } finally { r.release() }
                    }
                }.getOrNull()
            }
            if (still == null) {
                android.widget.Toast.makeText(this@VideoEditingActivity,"No se pudo abrir el fotograma",android.widget.Toast.LENGTH_SHORT).show()
            } else if (!isFinishing && !isDestroyed) {
                val relative = (still.width.toFloat()/still.height/ratio).coerceAtLeast(0.001f)
                val displayed = initial ?: defaultClipFrame(relative,image,crop)
                ClipFraming(this@VideoEditingActivity,still,ratio,displayed).showEditor { frame ->
                    countWork("edicionesEncuadre")
                    viewModel.setClipFrame(index,frame)
                    syncUiWithPlayer()
                }
            }
        }
    }

    private fun defaultClipFrame(ratio: Float, image: Boolean, crop: EditOperation.Crop?): ClipFrame {
        if (!image && crop != null) {
            return ClipFrame(-crop.xFraction/crop.wFraction,-crop.yFraction/crop.hFraction,
                1f/crop.wFraction,1f/crop.hFraction)
        }
        val w = minOf(1f,ratio)
        val h = minOf(1f,1f/ratio)
        return ClipFrame((1-w)/2,(1-h)/2,w,h)
    }

    private var lastCanvasCrop: EditOperation.Crop? = null
    private var framedPreview = false
    private fun previewFrame(frame: ClipFrame?, image: Boolean) {
        countWork("encuadres")
        if (frame == null && !framedPreview) return
        val parent = mainVideoMaskContainer ?: return
        if (parent.width <= 0 || parent.height <= 0) return
        val photo = photoSequencePreviewImageView
        if (frame == null || !image) {
            photo?.scaleX = 1f
            photo?.scaleY = 1f
            if (photo != null && photo.scaleType == ImageView.ScaleType.FIT_XY) {
                photo.scaleType = ImageView.ScaleType.FIT_CENTER
                photo.layoutParams = FrameLayout.LayoutParams(-1,-1)
                photo.translationX = 0f
                photo.translationY = 0f
            }
        }
        if (frame == null) {
            playerView.scaleX = 1f
            playerView.scaleY = 1f
            framedPreview = false
            playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
            val crop = viewModel.project.value?.operations?.filterIsInstance<EditOperation.Crop>()?.lastOrNull()
            // Restore the exact crop before the next draw, without a full-frame intermediate layout.
            if (crop != null && crop.wFraction > 0f && crop.hFraction > 0f) {
                val w = parent.width / crop.wFraction
                val h = parent.height / crop.hFraction
                playerView.layoutParams = FrameLayout.LayoutParams(w.toInt(),h.toInt(),Gravity.TOP or Gravity.START)
                playerView.translationX = -w * crop.xFraction
                playerView.translationY = -h * crop.yFraction
            } else {
                playerView.layoutParams = FrameLayout.LayoutParams(-1,-1,Gravity.CENTER)
                playerView.translationX = 0f
                playerView.translationY = 0f
            }
            return
        }
        framedPreview = true
        val target: View = if (image) {
            photo ?: return
            photo.scaleType = ImageView.ScaleType.FIT_XY
            photo
        } else {
            playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FILL
            playerView
        }
        // Keep the decoder surface at a stable size throughout a pinch.
        val lp = target.layoutParams as FrameLayout.LayoutParams
        val g = Gravity.TOP or Gravity.START
        if (lp.width != -1 || lp.height != -1 || lp.gravity != g) {
            target.layoutParams = FrameLayout.LayoutParams(-1,-1,g)
        }
        target.pivotX = 0f
        target.pivotY = 0f
        target.scaleX = frame.w
        target.scaleY = frame.h
        target.translationX = frame.x*parent.width
        target.translationY = frame.y*parent.height
    }

    private fun setupSpeedEditingToolbar() {
        speedEditingToolbar = try {
            findViewById<View>(R.id.speedEditingToolbar)?.also { toolbar ->
                toolbar.findViewById<ImageButton>(R.id.btnCloseSpeedSheet)?.setBounceClickListener {
                    hideSpeedEditingToolbar()
                }

                val tabStandard = toolbar.findViewById<TextView>(R.id.tabSpeedStandard)
                val tabCurve = toolbar.findViewById<TextView>(R.id.tabSpeedCurve)
                val layoutStandard = toolbar.findViewById<View>(R.id.layoutSpeedStandard)
                val layoutCurve = toolbar.findViewById<View>(R.id.layoutSpeedCurve)

                tabStandard?.setOnClickListener {
                    tabStandard.setBackgroundResource(R.drawable.bg_pill_accent)
                    tabStandard.setTextColor(getColor(R.color.onPrimary))
                    tabCurve?.setBackgroundColor(Color.TRANSPARENT)
                    tabCurve?.setTextColor(getColor(R.color.iconSecondary))
                    layoutStandard?.visibility = View.VISIBLE
                    layoutCurve?.visibility = View.GONE
                }

                tabCurve?.setOnClickListener {
                    tabCurve.setBackgroundResource(R.drawable.bg_pill_accent)
                    tabCurve.setTextColor(getColor(R.color.onPrimary))
                    tabStandard?.setBackgroundColor(Color.TRANSPARENT)
                    tabStandard?.setTextColor(getColor(R.color.iconSecondary))
                    layoutStandard?.visibility = View.GONE
                    layoutCurve?.visibility = View.VISIBLE
                }

                val tvSpeedDisplay = toolbar.findViewById<TextView>(R.id.tvSpeedValueDisplay)
                val slider = requireNotNull(toolbar.findViewById<SeekBar>(R.id.sliderSpeed))

                fun updateSpeedButtons(activeSpeed: Float) {
                    val activeBg = R.drawable.bg_pill_accent
                    val inactiveBg = R.drawable.bg_aspect_ratio_item
                    toolbar.findViewById<View>(R.id.bgSpeed05)?.setBackgroundResource(if (activeSpeed == 0.5f) activeBg else inactiveBg)
                    toolbar.findViewById<View>(R.id.bgSpeed10)?.setBackgroundResource(if (activeSpeed == 1.0f) activeBg else inactiveBg)
                    toolbar.findViewById<View>(R.id.bgSpeed15)?.setBackgroundResource(if (activeSpeed == 1.5f) activeBg else inactiveBg)
                    toolbar.findViewById<View>(R.id.bgSpeed20)?.setBackgroundResource(if (activeSpeed == 2.0f) activeBg else inactiveBg)
                    toolbar.findViewById<View>(R.id.bgSpeed50)?.setBackgroundResource(if (activeSpeed == 5.0f) activeBg else inactiveBg)
                }

                slider?.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        val speed = (progress.coerceAtLeast(1) / 10f)
                        tvSpeedDisplay?.text = String.format(java.util.Locale.US, "%.1fx", speed)
                        updateSpeedButtons(speed)
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {}
                })
                toolbar.findViewById<View>(R.id.speedMinus)?.setOnClickListener {
                    slider.progress = (slider.progress - 1).coerceAtLeast(1)
                }
                toolbar.findViewById<View>(R.id.speedPlus)?.setOnClickListener {
                    slider.progress = (slider.progress + 1).coerceAtMost(slider.max)
                }
                toolbar.findViewById<View>(R.id.speedApply)?.setOnClickListener {
                    applySpeedToSegment(slider.progress.coerceAtLeast(1) / 10f)
                }

                toolbar.findViewById<View>(R.id.speedBtn05)?.setBounceClickListener {
                    slider.progress = 5
                }
                toolbar.findViewById<View>(R.id.speedBtn10)?.setBounceClickListener {
                    slider.progress = 10
                }
                toolbar.findViewById<View>(R.id.speedBtn15)?.setBounceClickListener {
                    slider.progress = 15
                }
                toolbar.findViewById<View>(R.id.speedBtn20)?.setBounceClickListener {
                    slider.progress = 20
                }
                toolbar.findViewById<View>(R.id.speedBtn50)?.setBounceClickListener {
                    slider.progress = 50
                }

                // Velocity Curve Presets
                val speedCurveView = toolbar.findViewById<com.antoniopennino.thecut.customviews.SpeedCurveView>(R.id.speedCurveView)

                fun selectPresetButton(activeId: Int) {
                    val activeBg = R.drawable.bg_pill_accent
                    val inactiveBg = R.drawable.bg_aspect_ratio_item
                    toolbar.findViewById<View>(R.id.bgPresetFlashIn)?.setBackgroundResource(if (activeId == R.id.presetFlashIn) activeBg else inactiveBg)
                    toolbar.findViewById<View>(R.id.bgPresetBulletTime)?.setBackgroundResource(if (activeId == R.id.presetBulletTime) activeBg else inactiveBg)
                    toolbar.findViewById<View>(R.id.bgPresetMontage)?.setBackgroundResource(if (activeId == R.id.presetMontage) activeBg else inactiveBg)
                    toolbar.findViewById<View>(R.id.bgPresetFlashOut)?.setBackgroundResource(if (activeId == R.id.presetFlashOut) activeBg else inactiveBg)
                    toolbar.findViewById<View>(R.id.bgPresetCustom)?.setBackgroundResource(if (activeId == R.id.presetCustom) activeBg else inactiveBg)
                }

                toolbar.findViewById<View>(R.id.presetFlashIn)?.setBounceClickListener {
                    selectPresetButton(R.id.presetFlashIn)
                    speedCurveView?.applyPreset("flash in")
                    updateSpeedUi(1.8f)
                }
                toolbar.findViewById<View>(R.id.presetBulletTime)?.setBounceClickListener {
                    selectPresetButton(R.id.presetBulletTime)
                    speedCurveView?.applyPreset("bullet time")
                    updateSpeedUi(0.6f)
                }
                toolbar.findViewById<View>(R.id.presetMontage)?.setBounceClickListener {
                    selectPresetButton(R.id.presetMontage)
                    speedCurveView?.applyPreset("montage")
                    updateSpeedUi(1.4f)
                }
                toolbar.findViewById<View>(R.id.presetFlashOut)?.setBounceClickListener {
                    selectPresetButton(R.id.presetFlashOut)
                    speedCurveView?.applyPreset("flash out")
                    updateSpeedUi(1.7f)
                }
                toolbar.findViewById<View>(R.id.presetCustom)?.setBounceClickListener {
                    selectPresetButton(R.id.presetCustom)
                    speedCurveView?.applyPreset("linear")
                    updateSpeedUi(1.0f)
                }

                speedCurveView?.onCurveChanged = { points ->
                    val avgSpeed = points.map { it.speedMultiplier }.average().toFloat()
                    val rounded = Math.round(avgSpeed * 10f) / 10f
                    updateSpeedUi(rounded)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Speed editing toolbar not found: ${e.message}")
            null
        }
    }

    private fun setupAudioEditingToolbar() {
        audioEditingToolbar = try {
            findViewById<View>(R.id.audioEditingToolbar)?.also { toolbar ->
                toolbar.findViewById<ImageButton>(R.id.btnAudioDone)?.setBounceClickListener {
                    audioEditSnapshot = null
                    audioEditSplitIds.clear()
                    exitAudioEditingMode()
                }
                toolbar.findViewById<ImageButton>(R.id.btnAudioCancel)?.setBounceClickListener {
                    cancelAudioEdits()
                    exitAudioEditingMode()
                }
                toolbar.findViewById<ImageButton>(R.id.btnAudioDelete)?.setBounceClickListener {
                    MaterialAlertDialogBuilder(this@VideoEditingActivity)
                        .setTitle("Delete Audio")
                        .setMessage("Are you sure you want to delete this audio track?")
                        .setPositiveButton("Delete") { _, _ ->
                            viewModel.selectedOperationId.value?.let { id ->
                                viewModel.deleteOperation(id)
                            }
                            exitAudioEditingMode()
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
                toolbar.findViewById<ImageButton>(R.id.btnAudioSplit)?.setBounceClickListener { splitSelectedAudio() }
                toolbar.findViewById<ImageButton>(R.id.btnAudioEnhance)?.setBounceClickListener { showAudioEnhancementDialog() }
                toolbar.findViewById<ImageButton>(R.id.btnAudioBeats)?.setBounceClickListener {
                    val id = viewModel.selectedOperationId.value ?: return@setBounceClickListener
                    val project = viewModel.project.value ?: return@setBounceClickListener
                    val op = project.operations.find { it is com.antoniopennino.thecut.models.EditOperation.AddBackgroundAudio && it.id == id } as? com.antoniopennino.thecut.models.EditOperation.AddBackgroundAudio ?: return@setBounceClickListener
                    
                    if (op.beats.isNotEmpty()) {
                        // Toggle off if already detected
                        viewModel.updateOperation(op.copy(beats = emptyList()))
                        android.widget.Toast.makeText(this@VideoEditingActivity, R.string.toast_beats_cleared, android.widget.Toast.LENGTH_SHORT).show()
                        toolbar.findViewById<ImageButton>(R.id.btnAudioBeats)?.setColorFilter(getColor(R.color.toolTextInactive))
                        return@setBounceClickListener
                    }
                    
                    android.widget.Toast.makeText(this@VideoEditingActivity, R.string.toast_analyzing_beats, android.widget.Toast.LENGTH_SHORT).show()
                    com.antoniopennino.thecut.utils.AudioAnalyzer.detectBeats(this@VideoEditingActivity, op.audioUri) { beats ->
                        runOnUiThread {
                            if (beats.isNotEmpty()) {
                                viewModel.updateOperation(op.copy(beats = beats))
                                android.widget.Toast.makeText(this@VideoEditingActivity, getString(R.string.str_toast_beats_found, beats.size), android.widget.Toast.LENGTH_SHORT).show()
                                toolbar.findViewById<ImageButton>(R.id.btnAudioBeats)?.setColorFilter(getColor(R.color.colorPrimary))
                            } else {
                                android.widget.Toast.makeText(this@VideoEditingActivity, R.string.toast_no_clear_beats_found, android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
                toolbar.findViewById<ImageButton>(R.id.btnAudioDucking)?.setBounceClickListener {
                    val id = viewModel.selectedOperationId.value ?: return@setBounceClickListener
                    val project = viewModel.project.value ?: return@setBounceClickListener
                    val op = project.operations.find { it is com.antoniopennino.thecut.models.EditOperation.AddBackgroundAudio && it.id == id } as? com.antoniopennino.thecut.models.EditOperation.AddBackgroundAudio ?: return@setBounceClickListener

                    val newDucking = !op.ducking
                    viewModel.updateOperation(op.copy(ducking = newDucking))
                    
                    val color = if (newDucking) getColor(R.color.colorPrimary) else getColor(R.color.toolTextInactive)
                    toolbar.findViewById<ImageButton>(R.id.btnAudioDucking)?.setColorFilter(color)
                    val msg = if (newDucking) "Audio ducking enabled" else "Audio ducking disabled"
                    android.widget.Toast.makeText(this@VideoEditingActivity, msg, android.widget.Toast.LENGTH_SHORT).show()
                }
                toolbar.findViewById<ImageButton>(R.id.btnAudioFade)?.setBounceClickListener {
                    val id = viewModel.selectedOperationId.value ?: return@setBounceClickListener
                    val project = viewModel.project.value ?: return@setBounceClickListener
                    val op = project.operations.find { it is com.antoniopennino.thecut.models.EditOperation.AddBackgroundAudio && it.id == id } as? com.antoniopennino.thecut.models.EditOperation.AddBackgroundAudio ?: return@setBounceClickListener
                    showFadeDialog(op)
                }
                val volumeSlider = toolbar.findViewById<com.google.android.material.slider.Slider>(R.id.audioVolumeSlider)
                val tvVolumeValue = toolbar.findViewById<TextView>(R.id.tvAudioVolumeValue)
                volumeSlider?.addOnChangeListener { _, value, fromUser ->
                    tvVolumeValue?.text = "${(value * 100).toInt()}%"
                    if (fromUser) viewModel.selectedOperationId.value?.let { id ->
                        val project = viewModel.project.value ?: return@addOnChangeListener
                        val op = project.operations.find { it is com.antoniopennino.thecut.models.EditOperation.AddBackgroundAudio && it.id == id } as? com.antoniopennino.thecut.models.EditOperation.AddBackgroundAudio
                        if (op != null) {
                            viewModel.updateOperation(op.copy(volume = value))
                        }
                    }
                }

                val trimTrack = toolbar.findViewById<com.antoniopennino.thecut.customviews.TrackTrimView>(R.id.audioTrimTrack)
                val tvTrimValue = toolbar.findViewById<TextView>(R.id.tvAudioTrimValues)
                
                trimTrack?.onTrimChanged = { startMs, endMs, _ ->
                    tvTrimValue?.text = "${formatDuration(startMs.toInt())} - ${formatDuration(endMs.toInt())}"
                    viewModel.selectedOperationId.value?.let { id ->
                        val project = viewModel.project.value ?: return@let
                        val op = project.operations.find { it is com.antoniopennino.thecut.models.EditOperation.AddBackgroundAudio && it.id == id } as? com.antoniopennino.thecut.models.EditOperation.AddBackgroundAudio
                        if (op != null) {
                            viewModel.updateOperation(op.copy(
                                internalStartMs = startMs,
                                internalEndMs = endMs,
                                endTimeMs = ((op.startTimeMs ?: 0L) + endMs - startMs).coerceAtMost(getTotalSequenceDuration())
                            ))
                        }
                    }
                }

                trimTrack?.onTrimAdjustingWithDelta = { startMs, endMs, _, _ ->
                    tvTrimValue?.text = "${formatDuration(startMs.toInt())} - ${formatDuration(endMs.toInt())}"
                }
                
                val btnAudioPreviewPlay = toolbar.findViewById<ImageButton>(R.id.btnAudioPreviewPlay)
                btnAudioPreviewPlay?.setBounceClickListener {
                    if (audioPreviewPlayer?.isPlaying == true) {
                        audioPreviewPlayer?.stop()
                        audioPreviewPlayer?.release()
                        audioPreviewPlayer = null
                        btnAudioPreviewPlay.setImageResource(R.drawable.ic_play_24)
                        return@setBounceClickListener
                    }

                    viewModel.selectedOperationId.value?.let { id ->
                        val project = viewModel.project.value ?: return@setBounceClickListener
                        val op = project.operations.find { it is com.antoniopennino.thecut.models.EditOperation.AddBackgroundAudio && it.id == id } as? com.antoniopennino.thecut.models.EditOperation.AddBackgroundAudio
                        if (op != null) {
                            try {
                                audioPreviewPlayer = android.media.MediaPlayer().apply {
                                    setDataSource(this@VideoEditingActivity, op.audioUri)
                                    prepare()
                                    seekTo(op.internalStartMs.toInt())
                                    start()
                                    btnAudioPreviewPlay.setImageResource(R.drawable.ic_pause_24)
                                    
                                    val durationToPlay = if (op.internalEndMs > 0 && op.internalEndMs > op.internalStartMs) {
                                        op.internalEndMs - op.internalStartMs
                                    } else {
                                        op.originalDurationMs - op.internalStartMs
                                    }
                                    
                                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                                        try {
                                            if (audioPreviewPlayer === this && isPlaying) {
                                                stop()
                                                release()
                                                if (audioPreviewPlayer === this) {
                                                    audioPreviewPlayer = null
                                                }
                                                btnAudioPreviewPlay.setImageResource(R.drawable.ic_play_24)
                                            }
                                        } catch (e: Exception) {
                                            // Player was already released or invalid state
                                        }
                                    }, durationToPlay)
                                }
                            } catch (e: Exception) {
                                Log.e(TAG, "Failed to preview audio segment", e)
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Audio editing toolbar not found: ${e.message}")
            null
        }
    }

    private fun setupCropEditingToolbar() {
        cropEditingToolbar = try {
            findViewById<View>(R.id.cropEditingToolbar)?.also { toolbar ->
                toolbar.findViewById<ImageButton>(R.id.btnCloseSheet)?.setBounceClickListener {
                    val currentCrop = viewModel.project.value?.operations
                        ?.filterIsInstance<com.antoniopennino.thecut.models.EditOperation.Crop>()
                        ?.lastOrNull()
                    if (currentCrop != null) {
                        val init = initialCropOperation
                        if (init == null) {
                            viewModel.removeOperation(currentCrop.id)
                        } else {
                            viewModel.addCropOperation(
                                aspectRatio = init.aspectRatio,
                                xFraction = init.xFraction,
                                yFraction = init.yFraction,
                                wFraction = init.wFraction,
                                hFraction = init.hFraction
                            )
                        }
                    }
                    exitCropEditingMode()
                }
                toolbar.findViewById<ImageButton>(R.id.btnCropDone)?.setBounceClickListener {
                    exitCropEditingMode()
                }
                toolbar.findViewById<LinearLayout>(R.id.frameAspectRatio1)?.setBounceClickListener {
                    cropOverlayView?.visibility = View.GONE
                    val bounds = getPresetCropBounds("16:9")
                    viewModel.addCropOperation("16:9", bounds.left, bounds.top, bounds.width(), bounds.height())
                    updateCropUi("16:9")
                }
                toolbar.findViewById<LinearLayout>(R.id.frameAspectRatio2)?.setBounceClickListener {
                    cropOverlayView?.visibility = View.GONE
                    val bounds = getPresetCropBounds("9:16")
                    viewModel.addCropOperation("9:16", bounds.left, bounds.top, bounds.width(), bounds.height())
                    updateCropUi("9:16")
                }
                toolbar.findViewById<LinearLayout>(R.id.frameAspectRatio3)?.setBounceClickListener {
                    cropOverlayView?.visibility = View.GONE
                    val bounds = getPresetCropBounds("1:1")
                    viewModel.addCropOperation("1:1", bounds.left, bounds.top, bounds.width(), bounds.height())
                    updateCropUi("1:1")
                }
                toolbar.findViewById<LinearLayout>(R.id.frameAspectRatioCustom)?.setBounceClickListener {
                    val existing = viewModel.project.value?.operations
                        ?.filterIsInstance<com.antoniopennino.thecut.models.EditOperation.Crop>()
                        ?.lastOrNull()
                    
                    val x: Float
                    val y: Float
                    val w: Float
                    val h: Float
                    if (existing != null) {
                        x = existing.xFraction
                        y = existing.yFraction
                        w = existing.wFraction
                        h = existing.hFraction
                    } else {
                        val bounds = getPresetCropBounds("16:9")
                        x = bounds.left
                        y = bounds.top
                        w = bounds.width()
                        h = bounds.height()
                    }
                    
                    cropOverlayView?.setCropBounds(x, y, w, h)
                    cropOverlayView?.visibility = View.VISIBLE
                    viewModel.addCropOperation("Custom", x, y, w, h)
                    updateCropUi("Custom")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Crop editing toolbar not found: ${e.message}")
            null
        }
    }

    private fun setupSubtitlesEditingToolbar() {
        subtitlesEditingToolbar = try {
            findViewById<View>(R.id.subtitlesEditingToolbar)?.also { toolbar ->
                toolbar.findViewById<ImageButton>(R.id.btnCloseSubtitlesSheet)?.setBounceClickListener {
                    exitSubtitlesEditingMode()
                }
                toolbar.findViewById<Button>(R.id.btnAutoGenerateSubtitles)?.setBounceClickListener {
                    automaticDialogue()
                }
                toolbar.findViewById<Button>(R.id.btnUploadSrt)?.setBounceClickListener {
                    pickSrtFile()
                }
                toolbar.findViewById<View>(R.id.btnBulkEditSubtitles)?.setBounceClickListener {
                    showBulkSubtitlesDialog()
                }
                toolbar.findViewById<View>(R.id.btnEditCurrentCue)?.setBounceClickListener {
                    showCurrentSubtitleCueDialog()
                }
                toolbar.findViewById<View>(R.id.btnExportSrt)?.setBounceClickListener {
                    exportSubtitlesAsSrt()
                }
                toolbar.findViewById<View>(R.id.btnChangeSrt)?.setBounceClickListener {
                    pickSrtFile()
                }
                toolbar.findViewById<Button>(R.id.btnDeleteSrt)?.setBounceClickListener {
                    MaterialAlertDialogBuilder(this@VideoEditingActivity)
                        .setTitle("Delete Subtitles")
                        .setMessage("Are you sure you want to remove the subtitles track?")
                        .setPositiveButton("Delete") { _, _ ->
                            removeSubtitles()
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
                toolbar.findViewById<Button>(R.id.btnSaveSubtitles)?.setBounceClickListener {
                    exitSubtitlesEditingMode()
                }
                toolbar.findViewById<Slider>(R.id.subtitleFontSizeSlider)?.addOnChangeListener { _, value, fromUser ->
                    if (fromUser) {
                        val project = viewModel.project.value
                        val subOp = project?.operations?.find { it is EditOperation.AddSubtitles } as? EditOperation.AddSubtitles
                        if (subOp != null) {
                            val newSize = value.toInt()
                            updateSubtitleOp(subOp.copy(fontSize = newSize))
                            toolbar.findViewById<TextView>(R.id.tvSubtitleFontSizeValue)?.text = "$newSize"
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Subtitles editing toolbar not found: ${e.message}")
            null
        }
    }

    private fun setupBackgroundEditingToolbar() {
        backgroundEditingToolbar = try {
            findViewById<View>(R.id.backgroundEditingToolbar)?.also { toolbar ->
                toolbar.findViewById<View>(R.id.btnBackFromBackground)?.setBounceClickListener {
                    exitCanvasBackgroundEditingMode()
                }
                toolbar.findViewById<View>(R.id.btnBackgroundDone)?.setBounceClickListener {
                    exitCanvasBackgroundEditingMode()
                }
                toolbar.findViewById<View>(R.id.btnBackgroundColor)?.setBounceClickListener {
                    com.antoniopennino.thecut.dialogs.ColorPickerDialog.show(this, "#000000") { hexColor ->
                        viewModel.updateCanvasBackgroundOperation(
                            type = EditOperation.CanvasBackground.BackgroundType.COLOR,
                            colorHex = hexColor
                        )
                        updateCanvasBackgroundPreview()
                    }
                }
                toolbar.findViewById<View>(R.id.btnBackgroundBlur)?.setBounceClickListener {
                    viewModel.updateCanvasBackgroundOperation(
                        type = EditOperation.CanvasBackground.BackgroundType.BLUR,
                        blurRadius = 25
                    )
                    updateCanvasBackgroundPreview()
                }
                toolbar.findViewById<View>(R.id.btnBackgroundImage)?.setBounceClickListener {
                    pickBackgroundImage()
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Background editing toolbar not found: ${e.message}")
            null
        }
    }

    private fun setupKeyframeEditingToolbar() {
        keyframeEditingToolbar = try {
            findViewById<View>(R.id.keyframeEditingToolbar)?.also { toolbar ->
                toolbar.findViewById<ImageButton>(R.id.btnKeyframeCancel)?.setBounceClickListener {
                    exitKeyframeEditingMode()
                }
                toolbar.findViewById<ImageButton>(R.id.btnKeyframeDone)?.setBounceClickListener {
                    exitKeyframeEditingMode()
                }
                toolbar.findViewById<Button>(R.id.btnKeyframeProperty)?.setBounceClickListener {
                    val btn = toolbar.findViewById<Button>(R.id.btnKeyframeProperty)
                    if (btn != null) {
                        showKeyframePropertyMenu(btn)
                    }
                }
                toolbar.findViewById<ImageButton>(R.id.btnKeyframeAction)?.setBounceClickListener {
                    handleKeyframeActionClick()
                }
                toolbar.findViewById<com.google.android.material.slider.Slider>(R.id.sliderKeyframeValue)?.addOnChangeListener { _, value, fromUser ->
                    if (fromUser) {
                        handleKeyframeSliderChange(value)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Keyframe editing toolbar not found: ${e.message}")
            null
        }
    }

    private fun setupTopBarAndToolButtons() {
        findViewById<ImageButton>(R.id.btnHome)?.setBounceClickListener {
            onBackPressedDispatcher.onBackPressed()
        }
        findViewById<ImageView>(R.id.btnClose)?.setBounceClickListener {
            onBackPressedDispatcher.onBackPressed()
        }

        layoutSaveSplit = findViewById(R.id.layoutSaveSplit)
        btnSaveText = findViewById(R.id.btnSaveText)
        btnSaveDropdown = findViewById(R.id.btnSaveDropdown)
        editingControlsWrapper = findViewById(R.id.editingControlsWrapper)

        tvPreviewBadge = findViewById(R.id.tvPreviewBadge)

        btnSaveText.setBounceClickListener {
            showQualitySettingsDialog()
        }

        btnSaveDropdown.setBounceClickListener {
            projectMenu()
        }

        // Tool Buttons with proper scoping
        findViewById<ImageButton>(R.id.btnText).setBounceClickListener {
            setActiveToolButton(R.id.btnText)
            textAction()
        }
        findViewById<ImageButton>(R.id.btnMediaOverlay)?.setBounceClickListener {
            setActiveToolButton(R.id.btnMediaOverlay)
            mediaOverlayAction()
        }

        findViewById<ImageButton>(R.id.btnAudio).setBounceClickListener {
            setActiveToolButton(R.id.btnAudio)
            audioAction()
        }
        findViewById<ImageButton>(R.id.btnCrop).setBounceClickListener {
            setActiveToolButton(R.id.btnCrop)
            cropAction()
        }

        findViewById<ImageButton>(R.id.btnSubtitles).setBounceClickListener {
            setActiveToolButton(R.id.btnSubtitles)
            MaterialAlertDialogBuilder(this).setTitle("Subtítulos")
                .setItems(arrayOf("Transcribir con IA local","Editar o importar SRT","Exportar diálogo con pausas","Exportar SRT","Modelos de IA local")) { _,i ->
                    when(i) {
                        0 -> automaticDialogue()
                        1 -> subtitlesAction()
                        2 -> dialogueExport()
                        3 -> exportSubtitlesAsSrt()
                        4 -> localModels.menu()
                    }
                }.show()
        }

        findViewById<ImageButton>(R.id.btnCutSilences)?.setBounceClickListener {
            setActiveToolButton(R.id.btnCutSilences)
            showCutSilencesDialog()
        }

        findViewById<ImageButton>(R.id.btnVoiceOver)?.setBounceClickListener {
            setActiveToolButton(R.id.btnVoiceOver)
            if (::player.isInitialized) player.pause()
            MaterialAlertDialogBuilder(this).setTitle("Voz")
                .setItems(arrayOf("Grabar micrófono","Narrar texto sin conexión")) { _,i ->
                    if (i==0) voiceOverAction() else narrate()
                }.show()
        }

        findViewById<ImageButton>(R.id.btnCanvasBackground)?.setBounceClickListener {
            setActiveToolButton(R.id.btnCanvasBackground)
            canvasBackgroundAction()
        }
    }

    private fun setupHistoryAndSaveButtons() {
        try {
            btnUndo = findViewById(R.id.btnUndo)
            btnRedo = findViewById(R.id.btnRedo)
            btnPreview = findViewById(R.id.btnPreview)
            btnUndo.setBounceClickListener {
                if (isShowingPreview) dismissPreview()
                viewModel.undo()
            }
            btnRedo.setBounceClickListener {
                if (isShowingPreview) dismissPreview()
                viewModel.redo()
            }
            btnPreview.setBounceClickListener {
                if (isShowingPreview) {
                    dismissPreview()
                } else {
                    renderSegmentedPreview()
                }
            }

            val btnSaveProjectQuick = findViewById<ImageButton>(R.id.btnSaveProjectQuick)
            btnSaveProjectQuick?.setBounceClickListener { saveNamedProject() }
        } catch (e: Exception) {
            Log.d(TAG, "Undo/Redo/Preview buttons not found in layout (optional)")
        }
    }

    private fun updateUIInteractionState() {
        val uiState = viewModel.uiState.value
        val isBusy = uiState.isExporting || isRenderingPreview
        
        if (::previewLoadingOverlay.isInitialized) {
            previewLoadingOverlay.visibility = if (isRenderingPreview) View.VISIBLE else View.GONE
        }
        
        val alpha = if (isBusy) 0.4f else 1.0f
        
        if (::editingControlsWrapper.isInitialized) {
            editingControlsWrapper.alpha = alpha
            for (i in 0 until editingControlsWrapper.childCount) {
                editingControlsWrapper.getChildAt(i)?.isEnabled = !isBusy
            }
        }
        
        val hasOps = viewModel.project.value != null
        if (::layoutSaveSplit.isInitialized && ::btnSaveText.isInitialized && ::btnSaveDropdown.isInitialized) {
            layoutSaveSplit.alpha = if (isBusy || !hasOps) 0.4f else 1.0f
            btnSaveText.isEnabled = !isBusy && hasOps
            btnSaveDropdown.isEnabled = !isBusy
        }
        
        if (::btnPreview.isInitialized) {
            val hasPreviewableOps = viewModel.project.value?.operations?.any { 
                it is EditOperation.Crop || it is EditOperation.AddText
            } == true
            btnPreview.isEnabled = !isBusy && hasPreviewableOps
            btnPreview.alpha = if (isBusy) 0.4f else if (hasPreviewableOps) 1.0f else 0.5f
            if (isShowingPreview) {
                btnPreview.setColorFilter(getColor(R.color.colorPrimary))
            } else {
                btnPreview.setColorFilter(getColor(R.color.colorOnPrimary))
            }
        }
        
        customVideoSeeker.isEnabled = !isBusy
    }

    private fun setActiveToolButton(activeId: Int) {
        if (isShowingPreview) dismissPreview()
        val toolIds = listOf(R.id.btnText, R.id.btnMediaOverlay, R.id.btnDraw, R.id.btnAudio, R.id.btnCrop, R.id.btnSubtitles, R.id.btnCutSilences, R.id.btnVoiceOver, R.id.btnCanvasBackground)
        for (id in toolIds) {
            val btn = findViewById<ImageButton>(id) ?: continue
            btn.setBackgroundResource(if (id == activeId) R.drawable.tool_button_active else R.drawable.tool_button_inactive)
            val parentLayout = btn.parent as? android.widget.LinearLayout
            val textView = parentLayout?.getChildAt(1) as? TextView
            textView?.setTextColor(
                if (id == activeId) getColor(R.color.toolTextActive) else getColor(R.color.toolTextInactive)
            )
        }
    }

    private fun observeViewModelState() {
        lifecycleScope.launch {
            viewModel.uiState.collect { uiState ->
                if (uiState.isExporting) {
                    loadingScreen.visibility = View.GONE
                    exportDelegate.updateExportProgress(uiState.exportProgress)
                }
                // Project edits (including the initial crop) must never reopen an import.
                exportDelegate.setExportScreenVisible(uiState.isExporting)

                if (::btnUndo.isInitialized && ::btnRedo.isInitialized) {
                    val isProjectEmpty = findViewById<View>(R.id.emptyProjectState)?.visibility == View.VISIBLE
                    btnUndo.isEnabled = uiState.canUndo && !isProjectEmpty
                    btnUndo.alpha = if (uiState.canUndo && !isProjectEmpty) 1.0f else 0.5f
                    btnRedo.isEnabled = uiState.canRedo && !isProjectEmpty
                    btnRedo.alpha = if (uiState.canRedo && !isProjectEmpty) 1.0f else 0.5f
                }

                uiState.errorMessage?.let { error ->
                    showError(error)
                    viewModel.clearError()
                }

                if (uiState.pendingOperationCount > 0) {
                    Log.d(TAG, "Pending operations: ${uiState.pendingOperationCount}")
                }
                updateUIInteractionState()
            }
        }

        lifecycleScope.launch {
            viewModel.selectedOperationId.collect { selectedId ->
                findViewById<View>(R.id.audioQuickActions)?.visibility = View.GONE
                findViewById<View>(R.id.editingControlsScroll)?.visibility = View.VISIBLE
                if (selectedId != null && isShowingPreview) dismissPreview()
                textOverlayView?.hiddenOperationId = selectedId
                imageOverlayView?.hiddenOperationId = selectedId
                
                if (selectedId != null) {
                    if (isKeyframeEditingMode) {
                        exitKeyframeEditingMode()
                    }

                    // Reset editing modes to prevent multiple active editing toolbars/states
                    draggableTextOverlay?.deactivate()
                    draggableImageOverlay?.deactivate()
                    exitTextEditingMode()
                    exitImageEditingMode()

                    val op = viewModel.project.value?.operations?.find {
                        when (it) {
                            is EditOperation.AddText -> it.id == selectedId
                            is EditOperation.AddImageOverlay -> it.id == selectedId
                            is EditOperation.AddBackgroundAudio -> it.id == selectedId
                            else -> false
                        }
                    }
                    when (op) {
                        is EditOperation.AddText -> {
                            draggableTextOverlay?.activateForEdit(op)
                            enterTextEditingMode(isReEditing = true)
                        }
                        is EditOperation.AddImageOverlay -> {
                            draggableImageOverlay?.activateForEdit(op)
                            enterImageEditingModeForEdit(op.rotationAngle)
                        }
                        is EditOperation.AddBackgroundAudio -> {
                            closeActiveEditingModes()
                            selectedVideoIndex = null
                            editingControlsWrapper.visibility = View.GONE
                            findViewById<View>(R.id.editingControlsScroll)?.visibility = View.GONE
                            findViewById<View>(R.id.audioQuickActions)?.visibility = View.VISIBLE
                        }
                        else -> {}
                    }
                } else {
                    draggableTextOverlay?.deactivate()
                    draggableImageOverlay?.deactivate()
                    exitTextEditingMode()
                    exitImageEditingMode()
                    exitAudioEditingMode()
                }
                
                // Re-render tracks so the selection highlight updates
                viewModel.project.value?.let { renderTracks(it) }
                updateLayerReorderButtons()
            }
        }

        lifecycleScope.launch {
            viewModel.project.collect { project ->
                countWork("cambiosProyecto")
                if (project != null) {
                    updateStyle(project.operations.filterIsInstance<EditOperation.Adjust>()
                        .lastOrNull { it.finishStyle != null }?.finishStyle ?: FinishStyle())
                    Log.d(TAG, "Project updated with ${project.getOperationCount()} operations")

                    if (project.sourceUri.scheme == "file") {
                        val projectSourcePath = project.sourceUri.path
                        if (projectSourcePath != null && !isAnimatedGifUri(project.sourceUri) && (!::tempInputFile.isInitialized || tempInputFile.absolutePath != projectSourcePath)) {
                            tempInputFile = File(projectSourcePath)
                            originalMainVideoDurationMs = if (isImageUri(project.sourceUri)) 5000L else 0L
                            videoFileName = tempInputFile.name
                            try {
                                val r = android.media.MediaMetadataRetriever()
                                r.setDataSource(tempInputFile.absolutePath)
                                originalMainVideoDurationMs = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0L
                                r.release()
                            } catch (e: Exception) {
                                Log.e(TAG, "Error getting original duration: ${e.message}")
                            }
                        }
                    }

                    updateUIInteractionState()

                    textOverlayView?.let { overlay ->
                        val overlayOps = project.operations.filter { it is EditOperation.AddText }
                        overlay.setOverlayOperations(overlayOps)
                    }

                    imageOverlayView?.let { overlay ->
                        val overlayOps = project.operations.filterIsInstance<EditOperation.AddImageOverlay>()
                        overlay.setImageOperations(overlayOps)
                    }

                    textOverlayView?.let { overlay ->
                        val subOp = project.operations.filterIsInstance<EditOperation.AddSubtitles>().firstOrNull()
                        overlay.subtitleOperation = subOp
                        overlay.setSubtitleCues(subOp?.cues ?: emptyList())
                    }

                    if (isSubtitlesEditingActive) {
                        updateSubtitlesUi()
                    }

                    updateFrameInfo(project)
                    val crop = project.operations.filterIsInstance<EditOperation.Crop>().lastOrNull()
                    if (!adjustingFrame && (!framedPreview || crop != lastCanvasCrop)) {
                        if (crop != null) applyCropPreview(crop.aspectRatio) else resetCropPreview()
                    }
                    lastCanvasCrop = crop
                    if (isVideoLoaded && ::player.isInitialized && !adjustingFrame && !preparingBatch) syncUiWithPlayer()
                    updateCanvasBackgroundPreview()
                    renderTracks(project)
                    updateLayerReorderButtons()
                }
            }
        }
    }

    private fun updateLayerReorderButtons() {
        if (!::btnMoveLayerUp.isInitialized || !::btnMoveLayerDown.isInitialized) return
        
        val selectedId = viewModel.selectedOperationId.value
        val project = viewModel.project.value
        
        if (selectedId == null || project == null) {
            btnMoveLayerUp.visibility = View.GONE
            btnMoveLayerDown.visibility = View.GONE
            return
        }
        
        val overlayOps = project.operations.filter {
            it is EditOperation.AddText || it is EditOperation.AddImageOverlay
        }
        
        val selectedIndex = overlayOps.indexOfFirst { op ->
            when (op) {
                is EditOperation.AddText -> op.id == selectedId
                is EditOperation.AddImageOverlay -> op.id == selectedId
                else -> false
            }
        }
        
        if (selectedIndex == -1) {
            btnMoveLayerUp.visibility = View.GONE
            btnMoveLayerDown.visibility = View.GONE
            return
        }
        
        val canMoveUp = selectedIndex < overlayOps.size - 1
        val canMoveDown = selectedIndex > 0
        
        btnMoveLayerUp.visibility = if (canMoveUp) View.VISIBLE else View.GONE
        btnMoveLayerDown.visibility = if (canMoveDown) View.VISIBLE else View.GONE
    }

    /**
     * The frame follows the crop used by export. One finger pans the source;
     * two fingers change the crop size without changing its aspect ratio.
     */
    private var frameDiamond: ImageButton? = null
    private fun showDiamond(here: Boolean) {
        val button = frameDiamond ?: return
        if (button.tag == here) return
        button.tag = here
        button.setImageResource(if (here) R.drawable.ic_key_remove else R.drawable.ic_key_add)
        button.contentDescription = if (here) "Quitar punto de encuadre" else "Añadir punto de encuadre"
    }
    private var adjustingFrame = false
    private fun EditOperation.MergeItem.frameTime(local: Long) =
        trimStartMs + (local.coerceIn(0L,trimmedDurationMs)*speed).toLong()
    private fun EditOperation.MergeItem.frameTolerance() = (50*speed).toLong().coerceAtLeast(1L)

    private var style = FinishStyle()
    private var draftStyle: FinishStyle? = null
    private var logoBitmap: Bitmap? = null
    private var logoJob: Job? = null
    private var styleOverlay: View? = null
    private var styleTime = 0L
    private var styleEnd = 0L
    private val logoPaint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG or android.graphics.Paint.ANTI_ALIAS_FLAG)

    private fun updateStyle(next: FinishStyle) {
        if (next.logo != style.logo) {
            logoJob?.cancel()
            logoBitmap = null
            next.logo?.let { uri ->
                logoJob = lifecycleScope.launch {
                    logoBitmap = withContext(Dispatchers.IO) {
                        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeFile(uri.path, opts)
                        opts.inJustDecodeBounds = false
                        opts.inSampleSize = 1
                        while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize > 1024) opts.inSampleSize *= 2
                        BitmapFactory.decodeFile(uri.path, opts)
                    }
                    styleOverlay?.invalidate()
                }
            }
        }
        style = next
        styleOverlay?.invalidate()
    }

    private fun paintFinish(canvas: android.graphics.Canvas, w: Float, h: Float) {
        val fx = style
        val bmp = logoBitmap
        if (fx.enabled && bmp != null && !bmp.isRecycled) {
            val t = styleTime / (1000.0 * fx.period.coerceAtLeast(1))
            val step = kotlin.math.floor(t)
            val phase = t - step
            fun axis(value: Int, horizontal: Boolean): Float {
                val freq = if (horizontal) 2.37 else 4.19
                fun point(n: Double) = 0.5 + 0.47 * kotlin.math.sin(freq * (n + 1))
                return when (fx.mode) {
                    1 -> point(step) + (point(step+1) - point(step)) * phase
                    2 -> if (horizontal) 1.0 - phase else value/100.0
                    4 -> point(step)
                    else -> value/100.0
                }.toFloat()
            }
            if (fx.mode != 3 || phase < 0.4) {
                val factor = minOf(w,h) * fx.size / 100f / maxOf(bmp.width,bmp.height)
                val bw = bmp.width * factor
                val bh = bmp.height * factor
                val span = kotlin.math.sqrt(bw*bw + bh*bh)
                val rw = if (fx.mode == 2) span else bw
                val rh = if (fx.mode == 2) span else bh
                canvas.save()
                canvas.translate((w-rw)*axis(fx.x,true)+rw/2, (h-rh)*axis(fx.y,false)+rh/2)
                if (fx.mode == 2) canvas.rotate((phase*360).toFloat())
                logoPaint.alpha = fx.opacity * 255 / 100
                canvas.drawBitmap(bmp, null, android.graphics.RectF(-bw/2,-bh/2,bw/2,bh/2),logoPaint)
                canvas.restore()
            }
        }
        if (styleEnd <= 0L) return
        fun light(ms: Long, amount: Int) = if (amount <= 0) 1f else
            (ms.toFloat()/minOf(styleEnd,amount*100L)).coerceIn(0f,1f)
        val alpha = 1f - light(styleTime,fx.fadeIn)*light(styleEnd-styleTime,fx.fadeOut)
        if (alpha > 0f) canvas.drawColor(Color.argb((alpha*255).toInt(),0,0,0))
    }

    private val pickLogo = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetContent()) { uri ->
        val old = draftStyle ?: style
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                uri?.let { copyContentUriToTempFile(it,"marca",".png") }?.takeIf {
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(it.path,opts)
                    opts.outWidth > 0 && opts.outMimeType in listOf("image/png","image/jpeg","image/webp")
                }
            }
            if (uri != null && file == null) Toast.makeText(this@VideoEditingActivity,"Elegí un PNG, JPG o WebP",Toast.LENGTH_LONG).show()
            showFinishSettings(if (file == null) old else old.copy(logo=Uri.fromFile(file),enabled=true))
        }
    }

    private fun showFinishSettings(initial: FinishStyle = style) {
        if (::player.isInitialized) player.pause()
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20.dpToPx(), 8.dpToPx(), 20.dpToPx(), 8.dpToPx())
        }
        fun label(title: String) = TextView(this).apply {
            text = title
            setPadding(0,10.dpToPx(),0,0)
            panel.addView(this)
        }
        val choose = Button(this).apply {
            text = if (initial.logo == null) "Elegir imagen · PNG recomendado" else "Cambiar imagen"
            panel.addView(this)
        }
        val enabled = android.widget.CheckBox(this).apply {
            text = "Mostrar marca de agua"
            isChecked = initial.enabled
            isEnabled = initial.logo != null
            panel.addView(this)
        }
        val modes = listOf("Fija", "Movimiento aleatorio", "Giro de derecha a izquierda", "Aparecer por intervalos", "Cambiar de lugar por intervalos")
        val mode = android.widget.Spinner(this).apply {
            adapter = android.widget.ArrayAdapter(this@VideoEditingActivity,android.R.layout.simple_spinner_dropdown_item,modes)
            setSelection(initial.mode)
            panel.addView(this)
        }
        fun slider(name: String, low: Int, high: Int, initialValue: Int, unit: String = "%"): SeekBar {
            val title = label(name)
            val bar = SeekBar(this)
            bar.min = low
            bar.max = high
            bar.progress = initialValue
            fun refresh() {
                val value = if (unit == " s" && low == 0) (bar.progress/10.0).toString() else bar.progress.toString()
                title.text = "$name  ·  $value$unit"
            }
            refresh()
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(b: SeekBar?, p: Int, user: Boolean) = refresh()
                override fun onStartTrackingTouch(b: SeekBar?) {}
                override fun onStopTrackingTouch(b: SeekBar?) {}
            })
            panel.addView(bar)
            return bar
        }
        label("Fundido de video · 0 desactiva el efecto").setTypeface(null,android.graphics.Typeface.BOLD)
        val start = slider("Entrada desde negro",0,100,initial.fadeIn," s")
        val end = slider("Salida a negro",0,100,initial.fadeOut," s")

        val x = slider("Horizontal",0,100,initial.x)
        val y = slider("Vertical",0,100,initial.y)
        val size = slider("Tamaño",5,60,initial.size)
        val opacity = slider("Opacidad",0,100,initial.opacity)
        val period = slider("Intervalo",1,60,initial.period," s")
        fun settings() = initial.copy(enabled=enabled.isChecked,mode=mode.selectedItemPosition,
            x=x.progress,y=y.progress,size=size.progress,opacity=opacity.progress,
            period=period.progress,fadeIn=start.progress,fadeOut=end.progress)
        val dialog = MaterialAlertDialogBuilder(this).setTitle("Marca de agua y fundidos")
            .setView(android.widget.ScrollView(this).apply { addView(panel) })
            .setNegativeButton("Cancelar",null)
            .setPositiveButton("Aplicar") { _, _ ->
                val fx = settings()
                viewModel.executeCommand(com.antoniopennino.thecut.commands.MutateListCommand("Marca y fundidos") { ops ->
                    val clean = ops.filterNot { it is EditOperation.Adjust && it.finishStyle != null }
                    if (fx.logo == null && fx.fadeIn == 0 && fx.fadeOut == 0) clean
                    else clean + EditOperation.Adjust(index = -1, finishStyle = fx)
                })
            }.show()
        choose.setOnClickListener {
            draftStyle = settings()
            dialog.dismiss()
            pickLogo.launch("image/*")
        }
    }

    private fun setupDirectFrameAdjustment() {
        val parent = canvasContainer.parent as? FrameLayout ?: return
        val density = resources.displayMetrics.density
        canvasContainer.foreground = android.graphics.drawable.GradientDrawable().apply {
            setColor(android.graphics.Color.TRANSPARENT)
            setStroke((2 * density).toInt().coerceAtLeast(1), android.graphics.Color.WHITE)
        }
        frameInfo = TextView(this).apply {
            setTextColor(android.graphics.Color.WHITE)
            textSize = 12f
            setPadding((10 * density).toInt(), (5 * density).toInt(), (10 * density).toInt(), (5 * density).toInt())
            setBackgroundResource(R.drawable.rounded_time_bg)
            contentDescription = "Proporción, resolución y fotogramas del proyecto"
        }
        parent.addView(frameInfo, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.START
        ).apply { setMargins((12 * density).toInt(), (12 * density).toInt(), 0, 0) })

        val touchLayer = View(this)
        val insertAt = parent.indexOfChild(canvasContainer) + 1
        parent.addView(touchLayer, insertAt, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        val diamond = findViewById<ImageButton>(R.id.frameDiamondButton)
        styleOverlay = object : View(this@VideoEditingActivity) {
            override fun onDraw(canvas: android.graphics.Canvas) {
                paintFinish(canvas, width.toFloat(), height.toFloat())
            }
        }
        canvasContainer.addView(styleOverlay, FrameLayout.LayoutParams(-1,-1))
        val branding = TextView(this).apply {
            text = "Marca · Fundidos"
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            textSize = 13f
            contentDescription = "Marca de agua y fundidos de video"
            setBackgroundResource(R.drawable.rounded_time_bg)
            setOnClickListener { showFinishSettings() }
        }
        parent.addView(branding, FrameLayout.LayoutParams(132.dpToPx(),40.dpToPx(),
            Gravity.TOP or Gravity.END).apply { setMargins(0,10.dpToPx(),10.dpToPx(),0) })
        frameDiamond = diamond
        showDiamond(false)
        var sourceMs = 0L
        var tolerance = 0L
        var track: ClipFrame? = null
        var index = -1
        var image = false
        var ratio = 1f
        var current = ClipFrame()
        var saved: ClipFrame? = null
        var changed = false
        var dragging = false
        var lastX = 0f
        var lastY = 0f
        var lastSpan = 0f
        val slop = android.view.ViewConfiguration.get(this).scaledTouchSlop

        fun show(f: ClipFrame) {
            current = f.copy(x=f.x.coerceIn(0.04f-f.w,0.96f),y=f.y.coerceIn(0.04f-f.h,0.96f))
            changed = true
            previewFrame(current,image)
        }
        val taps = android.view.GestureDetector(this, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onDoubleTap(e: MotionEvent): Boolean {
                val fitW = minOf(1f,ratio)
                val fitH = minOf(1f,1f/ratio)
                val fill = saved != null && kotlin.math.abs(current.w-fitW)<0.005f &&
                    kotlin.math.abs(current.h-fitH)<0.005f
                val w = if (fill) maxOf(1f,ratio) else fitW
                val h = if (fill) maxOf(1f,1f/ratio) else fitH
                show(ClipFrame((1-w)/2,(1-h)/2,w,h))
                return true
            }
        })
        fun capture(): Boolean {
            val w = canvasContainer.width.toFloat()
            val h = canvasContainer.height.toFloat()
            if (w <= 0 || h <= 0 || !::player.isInitialized) return false
            val items = getSequenceItems()
            var pos = getGlobalPosition()
            index = items.indexOfFirst {
                if (pos < it.trimmedDurationMs) true else {
                    pos -= it.trimmedDurationMs
                    false
                }
            }
            if (index < 0 && pos == 0L && items.isNotEmpty()) {
                index = items.lastIndex
                pos = items.last().trimmedDurationMs
            }
            val item = items.getOrNull(index) ?: return false
            sourceMs = item.frameTime(pos)
            tolerance = item.frameTolerance()
            player.pause()
            image = item.isImage || isImageUri(item.uri)
            val drawable = photoSequencePreviewImageView?.drawable
            val video = player.videoSize
            val sourceRatio = when {
                image && drawable != null && drawable.intrinsicHeight > 0 ->
                    drawable.intrinsicWidth.toFloat()/drawable.intrinsicHeight
                !image && video.height > 0 -> video.width*video.pixelWidthHeightRatio/video.height
                else -> primaryVideoAspectRatio
            }
            ratio = (sourceRatio*h/w).coerceIn(0.05f,20f)
            val ops = viewModel.project.value?.operations.orEmpty()
            track = ops.filterIsInstance<EditOperation.Adjust>().find { it.index == index }?.framing
            saved = track?.at(sourceMs)
            val crop = ops.filterIsInstance<EditOperation.Crop>().lastOrNull()
            current = saved ?: defaultClipFrame(ratio,image,crop)
            return true
        }
        diamond.setOnLongClickListener {
            if (!capture()) return@setOnLongClickListener false
            val item = getSequenceItems()[index]
            val base = current.copy(points=null)
            val zoom = ClipFrame(base.x-base.w*0.1f,base.y-base.h*0.1f,base.w*1.2f,base.h*1.2f)
            android.app.AlertDialog.Builder(this)
                .setTitle("Animación · reemplazar puntos del clip")
                .setItems(arrayOf("Acercar 20 %","Alejar","Acercar y volver","Dejar encuadre fijo")) { _, choice ->
                    val first = item.trimStartMs
                    val last = item.trimEndMs
                    var result = base
                    if (choice != 3 && last > first) {
                        result = base.edit(first,if (choice == 1) zoom else base,0L,true)
                        if (choice == 2 && last-first > 1) result = result.edit((first+last)/2,zoom,0L,true)
                        result = result.edit(last,if (choice == 0) zoom else base,0L,true)
                    }
                    countWork("edicionesEncuadre")
                    viewModel.setClipFrame(index,result)
                    previewFrame(result.at(sourceMs),image)
                }.setNegativeButton("Cancelar",null).show()
            true
        }
        diamond.setOnClickListener {
            if (capture()) {
                val next = (track ?: current).edit(sourceMs,current,tolerance,true)
                countWork("edicionesEncuadre")
                viewModel.setClipFrame(index,next)
                previewFrame(next.at(sourceMs),image)
                showDiamond(next.points.orEmpty().any { kotlin.math.abs(it.ms-sourceMs) <= tolerance })
            }
        }
        touchLayer.setOnTouchListener { _, event ->
            if (cropEditingToolbar?.visibility == View.VISIBLE || isKeyframeEditingMode ||
                draggableTextOverlay?.visibility == View.VISIBLE ||
                draggableImageOverlay?.visibility == View.VISIBLE ||
                videoMaskOverlayView?.visibility == View.VISIBLE ||
                findViewById<View>(R.id.handwritingCanvasView)?.visibility == View.VISIBLE) {
                return@setOnTouchListener false
            }
            val w = canvasContainer.width.toFloat()
            val h = canvasContainer.height.toFloat()
            if (w <= 0 || h <= 0 || !::player.isInitialized) return@setOnTouchListener false
            val x = event.x-canvasContainer.left
            val y = event.y-canvasContainer.top
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                if (x !in 0f..w || y !in 0f..h) return@setOnTouchListener false
                if (!capture()) return@setOnTouchListener false
                adjustingFrame = true
                lastX=x
                lastY=y
                dragging=false
                changed=false
                lastSpan=0f
            }
            taps.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_MOVE -> {
                    if (event.pointerCount >= 2) {
                        val span = kotlin.math.hypot(event.x-event.getX(1),event.y-event.getY(1)).coerceAtLeast(1f)
                        val cx = (event.x+event.getX(1))/2-canvasContainer.left
                        val cy = (event.y+event.getY(1))/2-canvasContainer.top
                        if (lastSpan > 0f) {
                            val f = current
                            val maxZoom = 20f/maxOf(f.w,f.h)
                            val k = (span/lastSpan).coerceIn(minOf(0.08f/minOf(f.w,f.h),maxZoom),maxZoom)
                            show(ClipFrame(cx/w-(lastX/w-f.x)*k,cy/h-(lastY/h-f.y)*k,f.w*k,f.h*k))
                        }
                        lastSpan=span
                        lastX=cx
                        lastY=cy
                    } else if (dragging || kotlin.math.hypot(x-lastX,y-lastY)>slop) {
                        dragging=true
                        show(current.copy(x=current.x+(x-lastX)/w,y=current.y+(y-lastY)/h))
                        lastX=x
                        lastY=y
                    }
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    val remaining = if (event.actionIndex == 0) 1 else 0
                    lastX=event.getX(remaining)-canvasContainer.left
                    lastY=event.getY(remaining)-canvasContainer.top
                    lastSpan=0f
                }
                MotionEvent.ACTION_UP -> {
                    adjustingFrame = false
                    if (changed && current != saved) countWork("edicionesEncuadre")
                    if (changed && current != saved) viewModel.setClipFrame(index,
                        (track ?: current).edit(sourceMs,current,tolerance))
                }
                MotionEvent.ACTION_CANCEL -> { adjustingFrame = false; if (changed) previewFrame(saved,image) }
            }
            true
        }
    }

    private fun updateFrameInfo(project: VideoProject) {
        val crop = project.operations.filterIsInstance<EditOperation.Crop>().lastOrNull()
        val baseRatio = if (primaryVideoAspectRatio > 0f) primaryVideoAspectRatio else return
        val aspect = if (crop == null) baseRatio else baseRatio * crop.wFraction / crop.hFraction.coerceAtLeast(0.001f)
        val height = project.exportResolution?.takeIf { it > 0 } ?: 1080
        val width = (Math.round(height * aspect / 2f) * 2).coerceAtLeast(2)
        val ratio = crop?.aspectRatio?.takeUnless { it == "Custom" } ?: "Encuadre"
        frameInfo?.text = "$ratio · ${width} × ${height} · ${project.exportFps ?: 30} fps"
    }

    private fun applyCropPreview(aspectRatio: String, gestureBounds: android.graphics.RectF? = null) {
        val cropEditingActive = cropEditingToolbar?.visibility == View.VISIBLE

        if (cropEditingActive) {
            resetCropPreview()
            return
        }

        val canvasContainer = findViewById<FrameLayout>(R.id.canvasContainer) ?: return
        val cropOp = viewModel.project.value?.operations
            ?.filterIsInstance<com.antoniopennino.thecut.models.EditOperation.Crop>()
            ?.lastOrNull()

        val bounds = gestureBounds ?: when (aspectRatio) {
            in EditOperation.Crop.presets -> {
                if (cropOp != null && (cropOp.xFraction > 0f || cropOp.yFraction > 0f || cropOp.wFraction < 1f || cropOp.hFraction < 1f)) {
                    android.graphics.RectF(
                        cropOp.xFraction,
                        cropOp.yFraction,
                        cropOp.xFraction + cropOp.wFraction,
                        cropOp.yFraction + cropOp.hFraction
                    )
                } else {
                    getPresetCropBounds(aspectRatio)
                }
            }
            "Custom" -> {
                if (cropOp != null) {
                    android.graphics.RectF(
                        cropOp.xFraction,
                        cropOp.yFraction,
                        cropOp.xFraction + cropOp.wFraction,
                        cropOp.yFraction + cropOp.hFraction
                    )
                } else {
                    android.graphics.RectF(0f, 0f, 1f, 1f)
                }
            }
            else -> {
                resetCropPreview()
                return
            }
        }

        val xFrac = bounds.left.coerceIn(0f, 1f)
        val yFrac = bounds.top.coerceIn(0f, 1f)
        val wFrac = bounds.width().coerceIn(0.001f, 1f)
        val hFrac = bounds.height().coerceIn(0.001f, 1f)

        val activeParent = (canvasContainer.parent as? View) ?: playerContainer
        activeParent.post {
            val containerWidth = activeParent.width.toFloat()
            val containerHeight = activeParent.height.toFloat()
            if (containerWidth <= 0f || containerHeight <= 0f) return@post

            val baseVideoRatio = if (primaryVideoAspectRatio > 0f) primaryVideoAspectRatio else {
                val format = if (::player.isInitialized) player.videoFormat else null
                if (format != null && format.width > 0 && format.height > 0) {
                    val rot = format.rotationDegrees
                    val vw = if (rot == 90 || rot == 270) format.height else format.width
                    val vh = if (rot == 90 || rot == 270) format.width else format.height
                    vw.toFloat() / vh.toFloat()
                } else 16f / 9f
            }

            val croppedAspectRatio = (baseVideoRatio * wFrac) / hFrac
            val containerRatio = containerWidth / containerHeight

            val canvasW: Float
            val canvasH: Float
            if (croppedAspectRatio > containerRatio) {
                canvasW = containerWidth
                canvasH = containerWidth / croppedAspectRatio
            } else {
                canvasW = containerHeight * croppedAspectRatio
                canvasH = containerHeight
            }

            // 1. Size canvasContainer to the cropped aspect ratio box
            val canvasLp = canvasContainer.layoutParams as FrameLayout.LayoutParams
            canvasLp.width = canvasW.toInt()
            canvasLp.height = canvasH.toInt()
            canvasLp.gravity = Gravity.CENTER
            canvasContainer.layoutParams = canvasLp

            // Enable clipping on canvasContainer and mainVideoMaskContainer
            canvasContainer.clipChildren = true
            canvasContainer.clipToPadding = true
            mainVideoMaskContainer?.clipChildren = true
            mainVideoMaskContainer?.clipToPadding = true

            if (!adjustingFrame && !framedPreview) {
                // 2. Scale playerView so the crop box fills canvasContainer
                val fullWidth = canvasW / wFrac
                val fullHeight = canvasH / hFrac

                val playerLp = playerView.layoutParams as FrameLayout.LayoutParams
                playerLp.width = fullWidth.toInt()
                playerLp.height = fullHeight.toInt()
                playerLp.gravity = Gravity.TOP or Gravity.START
                playerView.layoutParams = playerLp
                playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT

                playerView.translationX = -fullWidth * xFrac
                playerView.translationY = -fullHeight * yFrac

            }

            val hwCanvas = findViewById<com.antoniopennino.thecut.customviews.HandwritingCanvasView>(R.id.handwritingCanvasView)
            val overlays = listOf(textOverlayView, draggableTextOverlay, imageOverlayView, draggableImageOverlay, cropOverlayView, videoMaskOverlayView, hwCanvas)
            for (overlay in overlays) {
                overlay?.let {
                    val overlayParams = it.layoutParams as FrameLayout.LayoutParams
                    overlayParams.width = FrameLayout.LayoutParams.MATCH_PARENT
                    overlayParams.height = FrameLayout.LayoutParams.MATCH_PARENT
                    overlayParams.gravity = Gravity.CENTER
                    it.layoutParams = overlayParams
                    it.translationX = 0f
                    it.translationY = 0f
                }
            }

            textOverlayView?.setVideoSize(canvasW.toInt(), canvasH.toInt())
            draggableTextOverlay?.setVideoSize(canvasW.toInt(), canvasH.toInt())
            imageOverlayView?.setVideoSize(canvasW.toInt(), canvasH.toInt())
            draggableImageOverlay?.setVideoSize(canvasW.toInt(), canvasH.toInt())
            cropOverlayView?.setVideoSize(canvasW.toInt(), canvasH.toInt())
            if (framedPreview) syncUiWithPlayer()
        }
    }

    private fun resetCropPreview() {
        val canvasContainer = findViewById<FrameLayout>(R.id.canvasContainer) ?: return
        val activeParent = (canvasContainer.parent as? View) ?: playerContainer
        activeParent.post {
            val containerWidth = activeParent.width
            val containerHeight = activeParent.height
            if (containerWidth <= 0 || containerHeight <= 0) return@post

            val baseVideoRatio = if (primaryVideoAspectRatio > 0f) primaryVideoAspectRatio else 16f / 9f
            val containerRatio = containerWidth.toFloat() / containerHeight.toFloat()
            var finalWidth = containerWidth
            var finalHeight = containerHeight

            if (baseVideoRatio > containerRatio) {
                finalHeight = (containerWidth / baseVideoRatio).toInt()
            } else {
                finalWidth = (containerHeight * baseVideoRatio).toInt()
            }

            val canvasLp = canvasContainer.layoutParams as FrameLayout.LayoutParams
            canvasLp.width = finalWidth
            canvasLp.height = finalHeight
            canvasLp.gravity = Gravity.CENTER
            canvasContainer.layoutParams = canvasLp

            if (!adjustingFrame && !framedPreview) {
                val playerLp = playerView.layoutParams as FrameLayout.LayoutParams
                playerLp.width = FrameLayout.LayoutParams.MATCH_PARENT
                playerLp.height = FrameLayout.LayoutParams.MATCH_PARENT
                playerLp.gravity = Gravity.CENTER
                playerView.layoutParams = playerLp
                playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                playerView.translationX = 0f
                playerView.translationY = 0f

            }

            val hwCanvas = findViewById<com.antoniopennino.thecut.customviews.HandwritingCanvasView>(R.id.handwritingCanvasView)
            val overlays = listOf(textOverlayView, draggableTextOverlay, imageOverlayView, draggableImageOverlay, cropOverlayView, videoMaskOverlayView, hwCanvas)
            for (overlay in overlays) {
                overlay?.let {
                    val overlayParams = it.layoutParams as FrameLayout.LayoutParams
                    overlayParams.width = FrameLayout.LayoutParams.MATCH_PARENT
                    overlayParams.height = FrameLayout.LayoutParams.MATCH_PARENT
                    overlayParams.gravity = Gravity.CENTER
                    it.layoutParams = overlayParams
                    it.translationX = 0f
                    it.translationY = 0f
                }
            }

            textOverlayView?.setVideoSize(finalWidth, finalHeight)
            draggableTextOverlay?.setVideoSize(finalWidth, finalHeight)
            imageOverlayView?.setVideoSize(finalWidth, finalHeight)
            draggableImageOverlay?.setVideoSize(finalWidth, finalHeight)
            cropOverlayView?.setVideoSize(finalWidth, finalHeight)
            if (framedPreview) syncUiWithPlayer()
        }
    }

    @SuppressLint("InflateParams")
    private fun trimAction() {
        Toast.makeText(this, R.string.toast_drag_the_handles_on_the_timeli, Toast.LENGTH_LONG).show()
    }

    @SuppressLint("InflateParams")
    private fun cropAction() {
        enterCropEditingMode()
    }

    private fun canvasBackgroundAction() {
        enterCanvasBackgroundEditingMode()
    }

    private fun enterCanvasBackgroundEditingMode() {
        closeActiveEditingModes()
        editingControlsWrapper.visibility = View.GONE
        backgroundEditingToolbar?.visibility = View.VISIBLE
    }

    private fun exitCanvasBackgroundEditingMode() {
        backgroundEditingToolbar?.visibility = View.GONE
        editingControlsWrapper.visibility = View.VISIBLE
        setActiveToolButton(-1)
    }

    private fun getVideoRect(): android.graphics.RectF {
        val activeParent = (canvasContainer.parent as? View) ?: playerContainer
        val containerWidth = activeParent.width.toFloat()
        val containerHeight = activeParent.height.toFloat()
        if (containerWidth <= 0f || containerHeight <= 0f) return android.graphics.RectF(0f, 0f, 1080f, 1920f)

        val baseRatio = if (primaryVideoAspectRatio > 0f) primaryVideoAspectRatio else 16f / 9f
        val containerRatio = containerWidth / containerHeight

        val finalW: Float
        val finalH: Float
        if (baseRatio > containerRatio) {
            finalW = containerWidth
            finalH = containerWidth / baseRatio
        } else {
            finalH = containerHeight
            finalW = containerHeight * baseRatio
        }

        val left = (containerWidth - finalW) / 2f
        val top = (containerHeight - finalH) / 2f
        return android.graphics.RectF(left, top, left + finalW, top + finalH)
    }

    @SuppressLint("InflateParams")
    private fun textAction() {
        if (isTextEditingActive) {
            // Already editing — commit current text
            draggableTextOverlay?.commitText()
            return
        }
        enterTextEditingMode()
    }

    private fun closeActiveEditingModes() {
        if (::handwritingDelegate.isInitialized && handwritingDelegate.isActive) {
            handwritingDelegate.close()
        }
        if (isTextEditingActive) {
            draggableTextOverlay?.commitText()
            isTextEditingActive = false
        }
        if (isImageEditingActive) {
            draggableImageOverlay?.commitImage()
            isImageEditingActive = false
        }
        if (isSubtitlesEditingActive) {
            isSubtitlesEditingActive = false
        }
        textEditingToolbar?.visibility = View.GONE
        imageEditingToolbar?.visibility = View.GONE
        videoEditingToolbar?.visibility = View.GONE
        audioEditingToolbar?.visibility = View.GONE
        cropEditingToolbar?.visibility = View.GONE
        subtitlesEditingToolbar?.visibility = View.GONE
        backgroundEditingToolbar?.visibility = View.GONE
    }

    private fun enterTextEditingMode(isReEditing: Boolean = false) {
        closeActiveEditingModes()
        selectedVideoIndex = null
        isTextEditingActive = true
        selectedTextColor = "#FFFFFF"
        if (!isReEditing) {
            draggableTextOverlay?.activate("", 36)
        }
        textEditingToolbar?.visibility = View.VISIBLE
        textEditingToolbar?.let { toolbar ->
            toolbar.findViewById<View>(R.id.colorPickerContainer)?.visibility = View.GONE
            toolbar.findViewById<ImageButton>(R.id.btnTextKeyboardTab)?.setColorFilter(getColor(R.color.colorPrimary))
            toolbar.findViewById<ImageButton>(R.id.btnTextPaletteTab)?.setColorFilter(getColor(R.color.toolTextInactive))
            setupColorPicker(toolbar)
        }
        findViewById<LinearLayout>(R.id.editingControlsWrapper)?.visibility = View.GONE
        findViewById<View>(R.id.timelineContainer)?.visibility = View.GONE
        findViewById<View>(R.id.timelineDivider)?.visibility = View.GONE
        if (::player.isInitialized && player.isPlaying) {
            player.pause()
        }
    }

    private fun exitTextEditingMode() {
        isTextEditingActive = false
        textEditingToolbar?.visibility = View.GONE
        findViewById<LinearLayout>(R.id.editingControlsWrapper)?.visibility = View.VISIBLE
        findViewById<View>(R.id.timelineContainer)?.visibility = View.VISIBLE
        findViewById<View>(R.id.timelineDivider)?.visibility = View.VISIBLE
        setActiveToolButton(0)
    }

    private fun duplicateSelectedOverlay() {
        val selectedId = viewModel.selectedOperationId.value ?: return
        val currentProject = viewModel.project.value ?: return
        val op = currentProject.operations.find {
            when (it) {
                is EditOperation.AddText -> it.id == selectedId
                is EditOperation.AddImageOverlay -> it.id == selectedId
                else -> false
            }
        } ?: return

        val newOp = when (op) {
            is EditOperation.AddText -> {
                val newX = ((op.relativeX ?: 0.5f) + 0.05f).coerceIn(0f, 1f)
                val newY = ((op.relativeY ?: 0.5f) + 0.05f).coerceIn(0f, 1f)
                op.copy(
                    id = System.nanoTime().toString(),
                    relativeX = newX,
                    relativeY = newY
                )
            }
            is EditOperation.AddImageOverlay -> {
                val newX = (op.relativeX + 0.05f).coerceIn(0f, 1f)
                val newY = (op.relativeY + 0.05f).coerceIn(0f, 1f)
                op.copy(
                    id = System.nanoTime().toString(),
                    relativeX = newX,
                    relativeY = newY
                )
            }
            else -> null
        }

        val newOpId = when (newOp) {
            is EditOperation.AddText -> newOp.id
            is EditOperation.AddImageOverlay -> newOp.id
            else -> null
        }

        if (newOp != null && newOpId != null) {
            viewModel.addOperation(newOp)
            viewModel.selectOperation(newOpId)
        }
    }

    private var volumeBeforeNarration: Float? = null

    private fun voiceOverAction() {
        // Stop the speakers before the recorder opens the microphone.
        if (::player.isInitialized) player.pause()
        timelineAudioPlayers.values.forEach { it.second.pause() }
        if (androidx.core.content.ContextCompat.checkSelfPermission(
                this,
                android.Manifest.permission.RECORD_AUDIO
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            voiceOverDelegate.showDialog()
        } else {
            requestRecordAudioPermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun subtitlesAction() {
        enterSubtitlesEditingMode()
    }

    private fun enterSubtitlesEditingMode() {
        closeActiveEditingModes()
        selectedVideoIndex = null
        isSubtitlesEditingActive = true
        textOverlayView?.isSubtitlesEditingActive = true
        val project = viewModel.project.value
        val subOp = project?.operations?.find { it is EditOperation.AddSubtitles } as? EditOperation.AddSubtitles
        textOverlayView?.subtitleOperation = subOp
        subtitlesEditingToolbar?.visibility = View.VISIBLE
        updateSubtitlesUi()
        findViewById<LinearLayout>(R.id.editingControlsWrapper)?.visibility = View.GONE
        findViewById<View>(R.id.timelineContainer)?.visibility = View.GONE
        findViewById<View>(R.id.timelineDivider)?.visibility = View.GONE
        if (::player.isInitialized && player.isPlaying) {
            player.pause()
        }
    }

    private fun exitSubtitlesEditingMode() {
        isSubtitlesEditingActive = false
        textOverlayView?.isSubtitlesEditingActive = false
        val subOp = viewModel.project.value?.operations?.find { it is EditOperation.AddSubtitles } as? EditOperation.AddSubtitles
        textOverlayView?.subtitleOperation = subOp
        subtitlesEditingToolbar?.visibility = View.GONE
        findViewById<LinearLayout>(R.id.editingControlsWrapper)?.visibility = View.VISIBLE
        findViewById<View>(R.id.timelineContainer)?.visibility = View.VISIBLE
        findViewById<View>(R.id.timelineDivider)?.visibility = View.VISIBLE
        setActiveToolButton(0)
    }

    private fun updateSubtitlesUi() {
        val toolbar = subtitlesEditingToolbar ?: return
        val project = viewModel.project.value
        val subOp = project?.operations?.find { it is EditOperation.AddSubtitles } as? EditOperation.AddSubtitles
        val layoutNo = toolbar.findViewById<View>(R.id.layoutNoSubtitles)
        val layoutHas = toolbar.findViewById<View>(R.id.layoutHasSubtitles)
        val tvFileName = toolbar.findViewById<TextView>(R.id.tvSubtitleFileName)

        if (subOp != null) {
            layoutNo?.visibility = View.GONE
            layoutHas?.visibility = View.VISIBLE
            tvFileName?.text = subOp.fileName

            val slider = toolbar.findViewById<Slider>(R.id.subtitleFontSizeSlider)
            val tvValue = toolbar.findViewById<TextView>(R.id.tvSubtitleFontSizeValue)
            slider?.value = subOp.fontSize.toFloat().coerceIn(10f, 80f)
            tvValue?.text = "${subOp.fontSize}"

            setupSubtitleFontSelector(toolbar)
        } else {
            layoutNo?.visibility = View.VISIBLE
            layoutHas?.visibility = View.GONE
        }
    }

    private fun updateSubtitleOp(newOp: EditOperation.AddSubtitles) {
        viewModel.updateOperation(newOp)
        textOverlayView?.subtitleOperation = newOp
    }

    private fun pickSrtFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            type = "*/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        try {
            startActivityForResult(Intent.createChooser(intent, "Select SRT Subtitle File"), PICK_SRT_REQUEST)
        } catch (e: android.content.ActivityNotFoundException) {
            try {
                startActivityForResult(intent, PICK_SRT_REQUEST)
            } catch (e2: android.content.ActivityNotFoundException) {
                Toast.makeText(this, R.string.str_toast_no_app_found, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun pickBackgroundImage() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            type = "image/*"
            addCategory(Intent.CATEGORY_OPENABLE)
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/jpeg", "image/png", "image/webp"))
        }
        try {
            startActivityForResult(intent, PICK_BACKGROUND_IMAGE_REQUEST)
        } catch (e: Exception) {
            Toast.makeText(this, R.string.str_toast_no_app_image, Toast.LENGTH_SHORT).show()
        }
    }

    private fun removeSubtitles() {
        val project = viewModel.project.value ?: return
        val subOp = project.operations.filterIsInstance<EditOperation.AddSubtitles>().firstOrNull() ?: return
        viewModel.deleteOperation(subOp.id)
        textOverlayView?.subtitleOperation = null
        textOverlayView?.setSubtitleCues(emptyList())
        textOverlayView?.isSubtitlesEditingActive = false
        
        // Immediately update toolbar UI to reflect empty state
        val toolbar = subtitlesEditingToolbar
        if (toolbar != null) {
            val layoutNo = toolbar.findViewById<View>(R.id.layoutNoSubtitles)
            val layoutHas = toolbar.findViewById<View>(R.id.layoutHasSubtitles)
            layoutNo?.visibility = View.VISIBLE
            layoutHas?.visibility = View.GONE
        }
        
        Toast.makeText(this, R.string.toast_subtitles_removed, Toast.LENGTH_SHORT).show()
    }

    private fun generateAutoSubtitles() {
        if (!::tempInputFile.isInitialized && videoUri == null) {
            Toast.makeText(this, R.string.str_toast_no_video_loaded, Toast.LENGTH_SHORT).show()
            return
        }

        val targetUri = videoUri ?: Uri.fromFile(tempInputFile)
        val durationMs = if (originalMainVideoDurationMs > 0) originalMainVideoDurationMs else player.duration.coerceAtLeast(1000L)
        subtitleStudioDelegate.generateAutoSubtitles(targetUri, durationMs)
    }

    private fun showBulkSubtitlesDialog() {
        subtitleStudioDelegate.showBulkSubtitlesDialog()
    }

    private fun showCurrentSubtitleCueDialog() {
        subtitleStudioDelegate.showCurrentSubtitleCueDialog()
    }

    private fun showSingleSubtitleDialog(cueIndex: Int, onCueUpdated: ((com.antoniopennino.thecut.models.SubtitleCue) -> Unit)? = null) {
        subtitleStudioDelegate.showSingleSubtitleDialog(cueIndex, onCueUpdated)
    }

    private fun exportSubtitlesAsSrt() {
        val project = viewModel.project.value
        val subOp = project?.operations?.find { it is EditOperation.AddSubtitles } as? EditOperation.AddSubtitles
        if (subOp == null || subOp.cues.isEmpty()) {
            Toast.makeText(this, R.string.str_toast_no_subtitles_export, Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val srtText = SubtitleParser.generateSrt(subOp.cues)
            val exportDir = getExternalFilesDir(android.os.Environment.DIRECTORY_DOCUMENTS) ?: filesDir
            val srtFile = File(exportDir, "thecut_subtitles_${System.currentTimeMillis()}.srt")
            srtFile.writeText(srtText)

            val fileUri = androidx.core.content.FileProvider.getUriForFile(
                this@VideoEditingActivity,
                "${packageName}.fileprovider",
                srtFile
            )
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, fileUri)
                putExtra(Intent.EXTRA_SUBJECT, "TheCut Sottotitoli .SRT")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(shareIntent, getString(R.string.str_export_srt_chooser)))
        } catch (e: Exception) {
            Toast.makeText(this, getString(R.string.str_toast_export_error, e.message ?: ""), Toast.LENGTH_SHORT).show()
        }
    }

    private fun showCutSilencesDialog() {
        silenceCutDelegate.showCutSilencesDialog()
    }

    private fun mediaOverlayAction() {
        if (isImageEditingActive) {
            draggableImageOverlay?.commitImage()
            return
        }
        openImagePicker()
    }


    private fun openImagePicker() {
        val picker = com.antoniopennino.thecut.customviews.MediaPickerBottomSheet().apply {
            initialMediaType = com.antoniopennino.thecut.customviews.MediaPickerBottomSheet.MediaType.IMAGE
            showCategoryTabs = true
            showAudioTab = false
            onMediaSelectedListener = { uri ->
                showImageOverlayConfig(uri)
            }
            onBrowseSystemFoldersRequested = {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    type = "*/*"
                    putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
                    addCategory(Intent.CATEGORY_OPENABLE)
                }
                try {
                    startActivityForResult(Intent.createChooser(intent, "Select Image, GIF, or Video Overlay"), PICK_IMAGE_REQUEST)
                } catch (e: android.content.ActivityNotFoundException) {
                    try {
                        startActivityForResult(intent, PICK_IMAGE_REQUEST)
                    } catch (e2: android.content.ActivityNotFoundException) {
                        Toast.makeText(this@VideoEditingActivity, R.string.str_toast_no_app_found, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        picker.show(supportFragmentManager, "MediaPickerBottomSheet")
    }

    private fun showImageOverlayConfig(imageUri: Uri) {
        lifecycleScope.launch {
            val extension = withContext(Dispatchers.IO) {
                getExtensionFromUri(imageUri) ?: ".png"
            }
            val tempImageFile = withContext(Dispatchers.IO) {
                copyContentUriToTempFile(imageUri, "overlay_image", extension)
            }
            if (tempImageFile == null) {
                Toast.makeText(this@VideoEditingActivity, R.string.toast_failed_to_load_overlay_file, Toast.LENGTH_SHORT).show()
                return@launch
            }
            val localUri = Uri.fromFile(tempImageFile)
            
            val isVideo = extension.equals(".mp4", ignoreCase = true) ||
                          extension.equals(".mkv", ignoreCase = true) ||
                          extension.equals(".mov", ignoreCase = true) ||
                          extension.equals(".3gp", ignoreCase = true)
            
            val aspect = if (isVideo) {
                withContext(Dispatchers.IO) {
                    try {
                        val retriever = android.media.MediaMetadataRetriever()
                        retriever.setDataSource(tempImageFile.absolutePath)
                        val wStr = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                        val hStr = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                        val rStr = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                        val w = wStr?.toIntOrNull() ?: 1
                        val h = hStr?.toIntOrNull() ?: 1
                        val r = rStr?.toIntOrNull() ?: 0
                        retriever.release()
                        val isSwapped = r == 90 || r == 270
                        if (isSwapped) h.toFloat() / w else w.toFloat() / h
                    } catch (e: Exception) {
                        Log.e(TAG, "Error getting video aspect: ${e.message}", e)
                        1.0f
                    }
                }
            } else {
                var rotation = 0
                try {
                    val exif = android.media.ExifInterface(tempImageFile.absolutePath)
                    val orientation = exif.getAttributeInt(
                        android.media.ExifInterface.TAG_ORIENTATION,
                        android.media.ExifInterface.ORIENTATION_NORMAL
                    )
                    when (orientation) {
                        android.media.ExifInterface.ORIENTATION_ROTATE_90 -> rotation = 90
                        android.media.ExifInterface.ORIENTATION_ROTATE_180 -> rotation = 180
                        android.media.ExifInterface.ORIENTATION_ROTATE_270 -> rotation = 270
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error reading EXIF rotation: ${e.message}")
                }
                val options = BitmapFactory.Options().apply {
                    inJustDecodeBounds = true
                }
                BitmapFactory.decodeFile(tempImageFile.absolutePath, options)
                if (options.outHeight > 0) {
                    val isSwapped = rotation == 90 || rotation == 270
                    if (isSwapped) options.outHeight.toFloat() / options.outWidth else options.outWidth.toFloat() / options.outHeight
                } else 1.0f
            }
            
            enterImageEditingMode(localUri, aspect)
        }
    }

    private fun getExtensionFromUri(uri: Uri): String? {
        val mimeType = contentResolver.getType(uri)
        if (mimeType != null) {
            // MimeTypeMap doesn't always know HEIC/HEIF — handle them manually
            when (mimeType.lowercase()) {
                "image/heic", "image/heif" -> return ".heic"
                "image/avif" -> return ".avif"
                "image/webp" -> return ".webp"
                "image/gif"  -> return ".gif"
                "image/png"  -> return ".png"
                "image/jpeg", "image/jpg" -> return ".jpg"
                "video/mp4"  -> return ".mp4"
                "video/quicktime" -> return ".mov"
                "video/x-matroska" -> return ".mkv"
                "video/3gpp" -> return ".3gp"
            }
            val mime = android.webkit.MimeTypeMap.getSingleton()
            val ext = mime.getExtensionFromMimeType(mimeType)
            if (ext != null) {
                return ".$ext"
            }
        }
        // Try path-based lookup first (works for file:// and content:// that embed filename)
        val path = uri.path ?: return null
        val lastDot = path.lastIndexOf('.')
        if (lastDot != -1 && lastDot < path.length - 1) {
            val ext = path.substring(lastDot)
            // Only return if it looks like a real extension (e.g. not "/media/123")
            if (ext.length in 2..5 && ext.all { it == '.' || it.isLetterOrDigit() }) {
                return ext
            }
        }
        // Last resort: ask for the display name (works for MediaStore content:// URIs)
        try {
            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val name = cursor.getString(0) ?: return@use
                    val dot = name.lastIndexOf('.')
                    if (dot != -1 && dot < name.length - 1) return name.substring(dot)
                }
            }
        } catch (_: Exception) {}
        return null
    }

    private fun getOverlayFileDurationMs(uri: Uri): Long? {
        val path = uri.path ?: return null
        val isGif = path.endsWith(".gif", ignoreCase = true)
        val isVideo = path.endsWith(".mp4", ignoreCase = true) ||
                      path.endsWith(".mkv", ignoreCase = true) ||
                      path.endsWith(".mov", ignoreCase = true) ||
                      path.endsWith(".3gp", ignoreCase = true)
        if (isGif) {
            try {
                val movie = android.graphics.Movie.decodeFile(path)
                if (movie != null && movie.duration() > 0) {
                    return movie.duration().toLong()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error reading GIF duration: ${e.message}", e)
            }
        } else if (isVideo) {
            try {
                val retriever = android.media.MediaMetadataRetriever()
                retriever.setDataSource(path)
                val durationStr = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                val durationMs = durationStr?.toLongOrNull()
                retriever.release()
                if (durationMs != null && durationMs > 0) {
                    return durationMs
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error reading video duration: ${e.message}", e)
            }
        }
        return null
    }

    private fun enterImageEditingMode(uri: Uri, aspect: Float) {
        closeActiveEditingModes()
        selectedVideoIndex = null
        isImageEditingActive = true
        draggableImageOverlay?.activate(uri, aspect)
        imageEditingToolbar?.visibility = View.VISIBLE
        imageEditingToolbar?.let { toolbar ->
            val slider = toolbar.findViewById<Slider>(R.id.imageRotationSlider)
            val tvValue = toolbar.findViewById<TextView>(R.id.tvImageRotationValue)
            slider?.value = 0f
            tvValue?.text = "0°"

            val opacitySlider = toolbar.findViewById<Slider>(R.id.imageOpacitySlider)
            val tvOpacityValue = toolbar.findViewById<TextView>(R.id.tvImageOpacityValue)
            opacitySlider?.value = 100f
            tvOpacityValue?.text = "100%"

            toolbar.findViewById<View>(R.id.imageOpacitySliderRow)?.visibility = View.GONE
            toolbar.findViewById<View>(R.id.imageRotationSliderRow)?.visibility = View.VISIBLE
            toolbar.findViewById<android.widget.ImageButton>(R.id.btnImageOpacity)?.setColorFilter(androidx.core.content.ContextCompat.getColor(this, R.color.toolTextInactive))
        }
        findViewById<LinearLayout>(R.id.editingControlsWrapper)?.visibility = View.GONE
        if (::player.isInitialized && player.isPlaying) {
            player.pause()
        }
    }

    private fun enterImageEditingModeForEdit(rotation: Float) {
        closeActiveEditingModes()
        selectedVideoIndex = null
        isImageEditingActive = true
        imageEditingToolbar?.visibility = View.VISIBLE
        imageEditingToolbar?.let { toolbar ->
            val slider = toolbar.findViewById<com.google.android.material.slider.Slider>(R.id.imageRotationSlider)
            val tvValue = toolbar.findViewById<android.widget.TextView>(R.id.tvImageRotationValue)
            slider?.value = rotation
            tvValue?.text = "${rotation.toInt()}°"
            
            val loopContainer = toolbar.findViewById<View>(R.id.btnImageLoopContainer)
            val btnLoop = toolbar.findViewById<android.widget.ImageButton>(R.id.btnImageLoop)
            val tvLoop = toolbar.findViewById<android.widget.TextView>(R.id.tvImageLoop)
            
            val selectedId = viewModel.selectedOperationId.value
            val op = viewModel.project.value?.operations?.find { (it as? EditOperation.AddImageOverlay)?.id == selectedId } as? EditOperation.AddImageOverlay
            
            val isGif = op?.imageUri?.path?.endsWith(".gif", ignoreCase = true) == true
            val isVideo = op?.imageUri?.path?.endsWith(".mp4", ignoreCase = true) == true ||
                          op?.imageUri?.path?.endsWith(".mkv", ignoreCase = true) == true ||
                          op?.imageUri?.path?.endsWith(".mov", ignoreCase = true) == true ||
                          op?.imageUri?.path?.endsWith(".3gp", ignoreCase = true) == true
            
            if (op != null && (isGif || isVideo)) {
                loopContainer?.visibility = View.VISIBLE
                val isLooping = op.isLooping
                val color = if (isLooping) androidx.core.content.ContextCompat.getColor(this, R.color.colorPrimary) else androidx.core.content.ContextCompat.getColor(this, R.color.toolTextInactive)
                btnLoop?.setColorFilter(color)
                tvLoop?.setTextColor(color)
            } else {
                loopContainer?.visibility = View.GONE
            }

            val opacitySlider = toolbar.findViewById<Slider>(R.id.imageOpacitySlider)
            val tvOpacityValue = toolbar.findViewById<TextView>(R.id.tvImageOpacityValue)
            val currentOpacity = ((op?.opacity ?: 1.0f) * 100f).coerceIn(0f, 100f)
            opacitySlider?.value = currentOpacity
            tvOpacityValue?.text = "${currentOpacity.toInt()}%"

            toolbar.findViewById<View>(R.id.imageOpacitySliderRow)?.visibility = View.GONE
            toolbar.findViewById<View>(R.id.imageRotationSliderRow)?.visibility = View.VISIBLE
            toolbar.findViewById<android.widget.ImageButton>(R.id.btnImageOpacity)?.setColorFilter(androidx.core.content.ContextCompat.getColor(this, R.color.toolTextInactive))
        }
        findViewById<LinearLayout>(R.id.editingControlsWrapper)?.visibility = View.GONE
        if (::player.isInitialized && player.isPlaying) {
            player.pause()
        }
    }

    private fun exitImageEditingMode() {
        isImageEditingActive = false
        imageEditingToolbar?.visibility = View.GONE
        findViewById<LinearLayout>(R.id.editingControlsWrapper)?.visibility = View.VISIBLE
        setActiveToolButton(0)
    }

    private fun enterVideoEditingMode() {
        closeActiveEditingModes()
        viewModel.selectOperation(null)
        videoEditingToolbar?.visibility = View.VISIBLE
        editingControlsWrapper.visibility = View.GONE
        videoEditingToolbar?.findViewById<View>(R.id.btnVideoDeleteContainer)?.visibility = View.VISIBLE
        selectedVideoIndex?.let { index ->
            videoEditingToolbar?.let { toolbar ->
                updateVideoMuteButtonState(toolbar, index)
            }
        }
        if (::player.isInitialized && player.isPlaying) {
            player.pause()
        }
    }

    private fun freezeFrameAtCurrentPosition() {
        val index = selectedVideoIndex ?: return
        val sequenceItems = getSequenceItems()
        if (index < 0 || index >= sequenceItems.size) return
        val item = sequenceItems[index]

        showLoading("Congelando fotograma…")
        isImportLoading = true

        val globalPos = getGlobalPosition()

        lifecycleScope.launch {
            val resultUri = withContext(Dispatchers.IO) {
                var bitmap: android.graphics.Bitmap? = null
                val retriever = android.media.MediaMetadataRetriever()
                try {
                    retriever.setDataSource(this@VideoEditingActivity, item.uri)
                    
                    var globalStartMs = 0L
                    for (i in 0 until index) {
                        globalStartMs += sequenceItems[i].trimmedDurationMs
                    }
                    val relativePosMs = globalPos - globalStartMs
                    val sourceTimeMs = item.trimStartMs + (relativePosMs * item.speed).toLong()
                    val coercedSourceTimeMs = sourceTimeMs.coerceIn(item.trimStartMs, item.trimEndMs)

                    bitmap = retriever.getFrameAtTime(coercedSourceTimeMs * 1000L, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to retrieve frame: ${e.message}", e)
                } finally {
                    try {
                        retriever.release()
                    } catch (e: Exception) {}
                }

                if (bitmap == null) return@withContext null

                val pngFile = File(cacheDir, "freeze_${System.nanoTime()}.png")
                try {
                    java.io.FileOutputStream(pngFile).use { out ->
                        bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to save temp PNG: ${e.message}", e)
                    return@withContext null
                }

                val mp4File = File(cacheDir, "freeze_vid_${System.nanoTime()}.mp4")
                val cmd = "-y -loop 1 -i \"${pngFile.absolutePath}\" -c:v h264_mediacodec -t 3 -pix_fmt yuv420p -vf \"scale=trunc(iw/2)*2:trunc(ih/2)*2\" \"${mp4File.absolutePath}\""
                val renderResult = ffmpegEngine.exportFinal(cmd, 3.0, { p ->
                    runOnUiThread { if (isImportLoading) updateLoadingProgress(p.coerceAtMost(99)) }
                })

                try {
                    pngFile.delete()
                } catch (e: Exception) {}

                if (renderResult is com.antoniopennino.thecut.services.FFmpegRenderEngine.RenderResult.Success) {
                    Uri.fromFile(mp4File)
                } else {
                    Log.e(TAG, "FFmpeg failed to create freeze frame video")
                    null
                }
            }

            isImportLoading = false
            loadingScreen.visibility = View.GONE

            if (resultUri != null) {
                val freezeFrameItem = com.antoniopennino.thecut.models.EditOperation.MergeItem(resultUri, 3000L)
                val newItems = mutableListOf<com.antoniopennino.thecut.models.EditOperation.MergeItem>()
                
                var globalStartMs = 0L
                for (i in 0 until index) {
                    globalStartMs += sequenceItems[i].trimmedDurationMs
                }
                val relativePosMs = globalPos - globalStartMs
                
                for (i in 0 until sequenceItems.size) {
                    if (i == index) {
                        val splitSourceMs = item.trimStartMs + (relativePosMs * item.speed).toLong()
                        if (splitSourceMs > item.trimStartMs && splitSourceMs < item.trimEndMs) {
                            val itemA = item.copy(trimEndMs = splitSourceMs)
                            val itemB = item.copy(trimStartMs = splitSourceMs)
                            newItems.add(itemA)
                            newItems.add(freezeFrameItem)
                            newItems.add(itemB)
                        } else if (splitSourceMs <= item.trimStartMs) {
                            newItems.add(freezeFrameItem)
                            newItems.add(item)
                        } else {
                            newItems.add(item)
                            newItems.add(freezeFrameItem)
                        }
                    } else {
                        newItems.add(sequenceItems[i])
                    }
                }
                
                selectedVideoIndex = null
                exitVideoEditingMode()
                if (newItems.isNotEmpty()) {
                    val primaryItem = newItems[0]
                    viewModel.updateMainVideoTrim(primaryItem.trimStartMs, primaryItem.trimEndMs)
                    viewModel.updateSequenceOrder(newItems.drop(1))
                }
                Toast.makeText(this@VideoEditingActivity, R.string.toast_freeze_frame_added_to_sequence, Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this@VideoEditingActivity, R.string.toast_failed_to_create_freeze_frame, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun exitVideoEditingMode() {
        videoEditingToolbar?.visibility = View.GONE
        editingControlsWrapper.visibility = View.VISIBLE
        setActiveToolButton(0)
    }


    private fun showAudioMiniEditor(original: EditOperation.AddBackgroundAudio) {
        closeActiveEditingModes()
        selectedVideoIndex = null
        if (::player.isInitialized) player.pause()
        val parent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (18 * resources.displayMetrics.density).toInt()
            setPadding(p, p / 2, p, 0)
        }
        val scroll = android.widget.ScrollView(this).apply { addView(parent) }
        var sourceStart = original.internalStartMs
        val timelineDuration = ((original.endTimeMs ?: getTotalSequenceDuration()) - (original.startTimeMs ?: 0L)).coerceAtLeast(1L)
        val actualEnd = if (original.internalEndMs > 0L) original.internalEndMs else original.originalDurationMs
        var sourceEnd = minOf(actualEnd.takeIf { it > sourceStart } ?: (sourceStart + timelineDuration), sourceStart + timelineDuration)
        val sourceDuration = maxOf(original.originalDurationMs, sourceEnd)
        var cursor = (sourceStart + getGlobalPosition() - (original.startTimeMs ?: 0L)).coerceIn(sourceStart, sourceEnd)
        var splitRequested = false
        var preview: android.media.MediaPlayer? = null
        var previewJob: kotlinx.coroutines.Job? = null
        var waveformJob: kotlinx.coroutines.Job? = null
        var dismissed = false
        val temporaryFiles = mutableListOf<File>()
        val status = TextView(this).apply { text = "Toca la onda para mover el cursor" }
        val wave = com.antoniopennino.thecut.customviews.AudioMiniWaveformView(this).apply {
            sourceDurationMs = sourceDuration
            waveformStartMs = sourceStart
            waveformDurationMs = sourceEnd - sourceStart
            sourceStartMs = sourceStart
            sourceEndMs = sourceEnd
            cursorMs = cursor
        }
        fun stamp(ms: Long): String {
            val time = String.format(java.util.Locale.US,"%d:%02d",ms/60000,ms/1000%60)
            return if (ms%1000 == 0L) time else time + "." + (ms%1000).toString().padStart(3,'0')
        }
        fun parseTime(input: String): Long? {
            val parts = input.trim().replace(',', '.').split(':')
            if (parts.size !in 1..3) return null
            var seconds = 0.0
            for ((idx,part) in parts.withIndex()) {
                val value = if (idx == parts.lastIndex) part.toDoubleOrNull() else part.toLongOrNull()?.toDouble()
                if (value == null || !value.isFinite() || value < 0 || (idx > 0 && value >= 60)) return null
                seconds = seconds*60 + value
            }
            return Math.round(seconds*1000)
        }
        fun timePair(left: String, right: String, a: String, b: String): Pair<android.widget.EditText,android.widget.EditText> {
            val row = LinearLayout(this)
            fun field(label: String, value: String): android.widget.EditText {
                val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                column.addView(TextView(this).apply { text = label })
                val entry = android.widget.EditText(this).apply {
                    setSingleLine(true)
                    contentDescription = label
                    keyListener = android.text.method.DigitsKeyListener.getInstance("0123456789:.,")
                    setRawInputType(android.text.InputType.TYPE_CLASS_DATETIME or android.text.InputType.TYPE_DATETIME_VARIATION_TIME)
                    setText(value)
                    setSelectAllOnFocus(true)
                }
                column.addView(entry)
                row.addView(column, LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,1f))
                return entry
            }
            parent.addView(row)
            return field(left,a) to field(right,b)
        }
        parent.addView(TextView(this).apply { text = "Archivo de ${stamp(sourceDuration)} · mm:ss o segundos" })
        val (fromField,toField) = timePair("Inicio","Fin",stamp(sourceStart),stamp(sourceEnd))
        fun showTime() {
            status.text = "Cursor ${stamp(cursor)} · Duración ${stamp(sourceEnd-sourceStart)}"
        }
        wave.onCursorChanged = { pos -> cursor = pos; splitRequested = false; showTime() }
        parent.addView(status)
        parent.addView(wave, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (100 * resources.displayMetrics.density).toInt()))
        fun addSlider(labelText: String, maxValue: Int, value: Int, toText: (Int) -> String): android.widget.SeekBar {
            val label = TextView(this)
            val bar = android.widget.SeekBar(this).apply { max = maxValue; progress = value.coerceIn(0, maxValue) }
            fun refresh() { label.text = "$labelText: ${toText(bar.progress)}" }
            bar.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) { refresh() }
                override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) {}
            })
            refresh()
            parent.addView(label)
            parent.addView(bar)
            return bar
        }
        val volume = addSlider("Volumen", 300, (original.volume * 100).toInt()) { "$it%" }
        parent.addView(TextView(this).apply { text="Fundidos de este fragmento · segundos"; setTypeface(null,android.graphics.Typeface.BOLD) })
        val (inField,outField) = timePair("Entrada · Fade in","Salida · Fade out",
            (original.fadeInDurationMs/1000.0).toString(),(original.fadeOutDurationMs/1000.0).toString())
        val quickFades=LinearLayout(this)
        for (value in listOf("0","0.5","1","2","3")) quickFades.addView(Button(this).apply {
            text="$value s"
            setOnClickListener { inField.setText(value); outField.setText(value) }
        },LinearLayout.LayoutParams(0,-2,1f))
        parent.addView(quickFades)
        val bass = addSlider("Bajos", 24, (original.bassDb ?: 0f).toInt() + 12) { "${it - 12} dB" }
        val mid = addSlider("Medios", 24, (original.midDb ?: 0f).toInt() + 12) { "${it - 12} dB" }
        val treble = addSlider("Agudos", 24, (original.trebleDb ?: 0f).toInt() + 12) { "${it - 12} dB" }
        val normalize = android.widget.CheckBox(this).apply { text = "Normalizar"; isChecked = original.normalizeAudio == true }
        val denoise = android.widget.CheckBox(this).apply { text = "Reducir ruido"; isChecked = original.reduceNoise == true }
        parent.addView(normalize)
        parent.addView(denoise)
        parent.addView(Button(this).apply {
            text="Mejorar voz · limpieza y presencia"
            setOnClickListener {
                denoise.isChecked=true; normalize.isChecked=true
                bass.progress=9; mid.progress=15; treble.progress=14
            }
        })
        val stems=Button(this).apply { text="Separar voz y música · estéreo" }
        parent.addView(stems)
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val listen = android.widget.Button(this).apply { text = "Escuchar muestra" }
        val split = android.widget.Button(this).apply { text = "Marcar corte" }
        actions.addView(listen, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        actions.addView(split, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        parent.addView(actions)
        val helper = TextView(this).apply { text = "La muestra reproduce hasta 10 segundos desde el cursor con los ajustes actuales." }
        parent.addView(helper)
        fun loadWave() {
            waveformJob?.cancel()
            val begin = sourceStart
            val length = sourceEnd-sourceStart
            wave.sourceStartMs = begin
            wave.sourceEndMs = sourceEnd
            wave.waveformStartMs = begin
            wave.waveformDurationMs = length
            wave.amplitudes = floatArrayOf()
            wave.cursorMs = cursor
            wave.invalidate()
            waveformJob = lifecycleScope.launch {
                val amplitudes = withContext(Dispatchers.IO) {
                    val path = getFilePathFromUri(original.audioUri)
                    if (path == null) null else com.antoniopennino.thecut.utils.AudioWaveformExtractor.extractWaveform(this@VideoEditingActivity, path, startMs = begin, durationMs = length)
                }
                if (!dismissed && amplitudes != null) {
                    wave.amplitudes = amplitudes
                    wave.invalidate()
                } else if (!dismissed) {
                    helper.text = "No se pudo generar la forma de onda"
                }
            }
        }
        fun readRange(report: Boolean): Boolean {
            val start = parseTime(fromField.text.toString())
            val end = parseTime(toField.text.toString())
            if (start == null || end == null || end > sourceDuration || start >= end || end-start < 100L) {
                if (report) Toast.makeText(this,"Usá un intervalo de al menos 0,1 s entre 0:00 y ${stamp(sourceDuration)}",Toast.LENGTH_LONG).show()
                return false
            }
            if (start != sourceStart || end != sourceEnd) {
                sourceStart = start
                sourceEnd = end
                cursor = start
                splitRequested = false
                split.text = "Marcar corte"
                preview?.release()
                preview = null
                previewJob?.cancel()
                listen.isEnabled = true
                showTime()
                loadWave()
            }
            return true
        }
        val refreshRange = Runnable { if (!dismissed) readRange(false) }
        val watcher = object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                wave.removeCallbacks(refreshRange)
                wave.postDelayed(refreshRange,450)
            }
        }
        fromField.addTextChangedListener(watcher)
        toField.addTextChangedListener(watcher)
        fun fades(): Pair<Long,Long>? {
            if (!readRange(true)) return null
            val a = parseTime(inField.text.toString().ifBlank { "0" })
            val b = parseTime(outField.text.toString().ifBlank { "0" })
            val length = sourceEnd-sourceStart
            if (a == null || b == null || a > length || b > length-a) {
                Toast.makeText(this,"Los fundidos deben caber en el fragmento",Toast.LENGTH_SHORT).show()
                return null
            }
            return a to b
        }
        split.setOnClickListener {
            if (!readRange(true)) return@setOnClickListener
            if (cursor <= sourceStart + 50 || cursor >= sourceEnd - 50) {
                Toast.makeText(this, "Elige un punto dentro del audio", Toast.LENGTH_SHORT).show()
            } else {
                splitRequested = !splitRequested
                split.text = if (splitRequested) "Corte marcado ✓" else "Marcar corte"
            }
        }
        wave.onCursorChanged = { pos ->
            cursor = pos
            splitRequested = false
            split.text = "Marcar corte"
            showTime()
        }
        val dialog = MaterialAlertDialogBuilder(this).setTitle("Editor de audio")
            .setView(scroll).setNegativeButton("Cancelar", null)
            .setPositiveButton("Aplicar", null).create()
        stems.setOnClickListener { dialog.dismiss(); separateStereo(original) }
        listen.setOnClickListener {
            val (fadeIn,fadeOut) = fades() ?: return@setOnClickListener
            previewJob?.cancel()
            preview?.release()
            preview = null
            val snapshotCursor = cursor.coerceAtMost((sourceEnd - 100L).coerceAtLeast(sourceStart))
            val duration = minOf(10000L, sourceEnd - snapshotCursor)
            val filter = mutableListOf<String>()
            if (denoise.isChecked) filter.add("afftdn=nf=-25")
            if (normalize.isChecked) filter.add("dynaudnorm")
            if (bass.progress != 12) filter.add("bass=g=${bass.progress - 12}:f=150")
            if (mid.progress != 12) filter.add("equalizer=f=1000:t=q:w=1:g=${mid.progress - 12}")
            if (treble.progress != 12) filter.add("treble=g=${treble.progress - 12}:f=5000")
            filter.add("volume=${volume.progress / 100f}")
            if (fadeIn > 0 || fadeOut > 0) {
                filter.add("asetpts=PTS-STARTPTS+${(snapshotCursor-sourceStart)/1000.0}/TB")
                if (fadeIn > 0) filter.add("afade=t=in:st=0:d=${fadeIn/1000.0}")
                if (fadeOut > 0) filter.add("afade=t=out:st=${(sourceEnd-sourceStart-fadeOut)/1000.0}:d=${fadeOut/1000.0}")
                filter.add("asetpts=PTS-STARTPTS")
            }
            val output = File(cacheDir, "audio_muestra_${java.util.UUID.randomUUID()}.m4a")
            temporaryFiles.add(output)
            helper.text = "Preparando muestra…"
            listen.isEnabled = false
            previewJob = lifecycleScope.launch {
                val path = withContext(Dispatchers.IO) { getFilePathFromUri(original.audioUri) }
                if (path == null || duration <= 0L) {
                    helper.text = "No se pudo abrir el audio"
                    listen.isEnabled = true
                    return@launch
                }
                val filters = filter.joinToString(",")
                val cmd = "-y -ss ${snapshotCursor / 1000.0} -t ${duration / 1000.0} -i \"$path\" -vn -af \"$filters\" -c:a aac -b:a 192k \"${output.absolutePath}\""
                val sampleJob = coroutineContext[kotlinx.coroutines.Job]
                val result = ffmpegEngine.exportFinal(cmd, duration / 1000.0, { p ->
                    runOnUiThread {
                        if (!dismissed && sampleJob?.isActive == true && previewJob === sampleJob)
                            helper.text = "Preparando muestra… ${p.coerceAtMost(99)}%"
                    }
                })
                if (!dismissed && result is com.antoniopennino.thecut.services.FFmpegRenderEngine.RenderResult.Success) {
                    try {
                        preview = android.media.MediaPlayer().apply {
                            setDataSource(output.absolutePath)
                            prepare()
                            setOnCompletionListener { helper.text = "Muestra terminada. Cambia los ajustes y vuelve a escuchar." }
                            start()
                        }
                        helper.text = "Reproduciendo muestra…"
                    } catch (e: Exception) { helper.text = "No se pudo reproducir la muestra" }
                } else if (!dismissed) {
                    helper.text = "No se pudo preparar la muestra"
                }
                listen.isEnabled = true
            }
        }
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val (fadeIn,fadeOut) = fades() ?: return@setOnClickListener
                if (splitRequested && (fadeIn > cursor-sourceStart || fadeOut > sourceEnd-cursor)) {
                    Toast.makeText(this,"El corte atraviesa un fundido. Ajustá su duración.",Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val current = viewModel.project.value?.operations?.filterIsInstance<EditOperation.AddBackgroundAudio>()?.find { it.id == original.id }
                if (current != null) {
                    val updated = current.copy(volume = volume.progress / 100f,
                        internalStartMs = sourceStart, internalEndMs = sourceEnd,
                        endTimeMs = (current.startTimeMs ?: 0L) + (sourceEnd-sourceStart),
                        fadeInDurationMs = fadeIn, fadeOutDurationMs = fadeOut,
                        normalizeAudio = normalize.isChecked, reduceNoise = denoise.isChecked,
                        bassDb = (bass.progress - 12).toFloat(), midDb = (mid.progress - 12).toFloat(), trebleDb = (treble.progress - 12).toFloat())
                    val splitAt = cursor
                    val shouldSplit = splitRequested && splitAt > sourceStart + 50 && splitAt < sourceEnd - 50
                    viewModel.executeCommand(com.antoniopennino.thecut.commands.MutateListCommand("Editar audio") { ops ->
                        val list = ops.toMutableList()
                        val i = list.indexOfFirst { it is EditOperation.AddBackgroundAudio && it.id == original.id }
                        if (i >= 0) {
                            if (shouldSplit) {
                                val global = (updated.startTimeMs ?: 0L) + splitAt - sourceStart
                                list[i] = updated.copy(endTimeMs = global, internalEndMs = splitAt, fadeOutDurationMs = 0L)
                                list.add(i + 1, updated.copy(id = java.util.UUID.randomUUID().toString(), startTimeMs = global, internalStartMs = splitAt, fadeInDurationMs = 0L))
                            } else list[i] = updated
                        }
                        list
                    })
                }
                dialog.dismiss()
            }
        }
        dialog.setOnDismissListener {
            dismissed = true
            wave.removeCallbacks(refreshRange)
            previewJob?.cancel()
            waveformJob?.cancel()
            preview?.release()
            temporaryFiles.forEach { it.delete() }
            if (viewModel.selectedOperationId.value == original.id) viewModel.selectOperation(null)
        }
        showTime()
        dialog.show()
        loadWave()
    }

    private fun enterAudioEditingMode(op: com.antoniopennino.thecut.models.EditOperation.AddBackgroundAudio) {
        closeActiveEditingModes()
        audioEditSnapshot = op
        audioEditSplitIds.clear()
        selectedVideoIndex = null
        audioEditingToolbar?.visibility = View.VISIBLE
        editingControlsWrapper.visibility = View.GONE
        audioEditingToolbar?.let { toolbar ->
            val slider = toolbar.findViewById<com.google.android.material.slider.Slider>(R.id.audioVolumeSlider)
            val tvValue = toolbar.findViewById<TextView>(R.id.tvAudioVolumeValue)
            slider?.value = op.volume.coerceIn(0f, 3f)
            tvValue?.text = "${(op.volume * 100).toInt()}%"
            
            val btnBeats = toolbar.findViewById<ImageButton>(R.id.btnAudioBeats)
            btnBeats?.setColorFilter(if (op.beats.isNotEmpty()) getColor(R.color.colorPrimary) else getColor(R.color.toolTextInactive))

            val btnDucking = toolbar.findViewById<ImageButton>(R.id.btnAudioDucking)
            btnDucking?.setColorFilter(if (op.ducking) getColor(R.color.colorPrimary) else getColor(R.color.toolTextInactive))

            val btnFade = toolbar.findViewById<ImageButton>(R.id.btnAudioFade)
            val isFadeActive = op.fadeInDurationMs > 0 || op.fadeOutDurationMs > 0
            btnFade?.setColorFilter(if (isFadeActive) getColor(R.color.colorPrimary) else getColor(R.color.toolTextInactive))


            val trimTrack = toolbar.findViewById<com.antoniopennino.thecut.customviews.TrackTrimView>(R.id.audioTrimTrack)
            val tvTrimValue = toolbar.findViewById<TextView>(R.id.tvAudioTrimValues)
            
            val maxMs = getTotalSequenceDuration().coerceAtLeast(op.originalDurationMs)
            if (op.originalDurationMs > 0) {
                trimTrack?.isMainVideoTrack = false
                trimTrack?.isAudioTrack = true
                trimTrack?.trackColor = android.graphics.Color.TRANSPARENT
                trimTrack?.maxDurationMs = op.originalDurationMs
                val seqDuration = getTotalSequenceDuration()
                trimTrack?.maxSelectionDurationMs = if (seqDuration > 0) seqDuration else null
                
                val trackWidth = resources.displayMetrics.widthPixels - 64.dpToPx()
                trimTrack?.customMsPerPixel = op.originalDurationMs.toFloat() / trackWidth
                
                val endMs = if (op.internalEndMs > 0) op.internalEndMs else op.originalDurationMs
                val initialEndMs = endMs.coerceAtMost(op.internalStartMs + seqDuration)
                trimTrack?.setRange(op.originalDurationMs, op.internalStartMs, initialEndMs)
                
                tvTrimValue?.text = "${formatDuration(op.internalStartMs.toInt())} - ${formatDuration(endMs.toInt())}"
                
                // Extract waveform
                if (trimTrack != null) {
                    val waveJob = lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        val path = getFilePathFromUri(op.audioUri)
                        if (path != null) {
                            val amps = com.antoniopennino.thecut.utils.AudioWaveformExtractor.extractWaveform(this@VideoEditingActivity, path)
                            if (amps != null) {
                                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                    trimTrack.audioAmplitudes = amps
                                    trimTrack.invalidate()
                                }
                            }
                        }
                    }
                    activeRenderJobs.add(waveJob)
                }
            } else {
                trimTrack?.setRange(maxMs, 0, maxMs)
                tvTrimValue?.text = getString(R.string.str_unknown_duration)
            }
        }
        if (::player.isInitialized && player.isPlaying) {
            player.pause()
        }
    }

    private fun cancelAudioEdits() {
        val original = audioEditSnapshot ?: return
        val createdIds = audioEditSplitIds.toSet()
        viewModel.executeCommand(com.antoniopennino.thecut.commands.MutateListCommand("Cancelar cambios de audio") { ops ->
            ops.filterNot { it is EditOperation.AddBackgroundAudio && it.id in createdIds }
                .map { if (it is EditOperation.AddBackgroundAudio && it.id == original.id) original else it }
        })
        audioEditSnapshot = null
        audioEditSplitIds.clear()
    }

    private fun setupAudioQuickActions() {
        findViewById<View>(R.id.audioQuickCancel)?.setOnClickListener { viewModel.selectOperation(null) }
        findViewById<View>(R.id.audioQuickSplit)?.setOnClickListener { splitSelectedAudio() }
        findViewById<View>(R.id.audioQuickDelete)?.setOnClickListener {
            viewModel.selectedOperationId.value?.let { viewModel.deleteOperation(it) }
        }
        findViewById<View>(R.id.audioQuickEdit)?.setOnClickListener {
            val id = viewModel.selectedOperationId.value
            val op = viewModel.project.value?.operations?.filterIsInstance<EditOperation.AddBackgroundAudio>()?.find { it.id == id }
            if (op != null) showAudioMiniEditor(op)
        }
        findViewById<View>(R.id.audioQuickLeft).setOnClickListener { alignAudio(-1) }
        findViewById<View>(R.id.audioQuickRight).setOnClickListener { alignAudio(1) }
        findViewById<View>(R.id.audioQuickPack).setOnClickListener { alignAudio(0) }
    }

    private fun alignAudio(direction: Int) {
        val id = viewModel.selectedOperationId.value ?: return
        val clips = viewModel.project.value?.operations?.filterIsInstance<EditOperation.AddBackgroundAudio>()
            ?.sortedBy { it.startTimeMs ?: 0L } ?: return
        val duration = getTotalSequenceDuration()
        fun start(c: EditOperation.AddBackgroundAudio) = c.startTimeMs ?: 0L
        fun end(c: EditOperation.AddBackgroundAudio) = c.endTimeMs ?: duration
        val selected = clips.find { it.id == id } ?: return
        val shifts = mutableMapOf<String,Long>()
        if (direction == 0) {
            // Remove only global silence. Overlapping layers keep their relative position.
            var edge = 0L
            var removed = 0L
            for (clip in clips) {
                removed += (start(clip)-edge).coerceAtLeast(0L)
                shifts[clip.id] = -removed
                edge = maxOf(edge,end(clip))
            }
        } else {
            val left = direction < 0
            val boundary = if (left) clips.map { end(it) }.filter { it <= start(selected) }.maxOrNull() ?: 0L
                else clips.map { start(it) }.filter { it >= end(selected) }.minOrNull() ?: duration
            val shift = boundary - if (left) start(selected) else end(selected)
            var current = selected
            while (current.id !in shifts) {
                shifts[current.id] = shift
                current = clips.singleOrNull { other ->
                    other.id !in shifts && other.audioUri == selected.audioUri &&
                        (if (left) start(other) == end(current) else end(other) == start(current))
                } ?: break
            }
        }
        if (shifts.values.all { it == 0L }) {
            Toast.makeText(this,"No hay espacio para cerrar",Toast.LENGTH_SHORT).show()
            return
        }
        viewModel.executeCommand(com.antoniopennino.thecut.commands.MutateListCommand("Alinear audio") { ops ->
            ops.map { op ->
                if (op is EditOperation.AddBackgroundAudio && op.id in shifts) {
                    val delta = shifts.getValue(op.id)
                    op.copy(startTimeMs=start(op)+delta,endTimeMs=end(op)+delta)
                } else op
            }
        })
    }

    private fun splitSelectedAudio() {
        val id = viewModel.selectedOperationId.value ?: return
        val op = viewModel.project.value?.operations?.filterIsInstance<EditOperation.AddBackgroundAudio>()?.find { it.id == id } ?: return
        val start = op.startTimeMs ?: 0L
        val sourceEnd = if (op.internalEndMs > 0L) op.internalEndMs else op.originalDurationMs
        val end = minOf(op.endTimeMs ?: getTotalSequenceDuration(), start + (sourceEnd - op.internalStartMs))
        val at = getGlobalPosition()
        if (at <= start + 50L || at >= end - 50L) {
            Toast.makeText(this, "Ubica el cursor dentro del audio para dividirlo", Toast.LENGTH_SHORT).show()
            return
        }
        val sourceSplit = op.internalStartMs + at - start
        val nextId = java.util.UUID.randomUUID().toString()
        val left = op.copy(endTimeMs = at, internalEndMs = sourceSplit, fadeOutDurationMs = 0L, fadeInDurationMs = minOf(op.fadeInDurationMs, at-start))
        val right = op.copy(id = nextId, startTimeMs = at, endTimeMs = end, internalStartMs = sourceSplit, fadeInDurationMs = 0L, fadeOutDurationMs = minOf(op.fadeOutDurationMs, end-at))
        viewModel.executeCommand(com.antoniopennino.thecut.commands.MutateListCommand("Dividir audio") { ops ->
            val result = ops.toMutableList()
            val pos = result.indexOfFirst { it is EditOperation.AddBackgroundAudio && it.id == id }
            if (pos >= 0) {
                result[pos] = left
                result.add(pos + 1, right)
            }
            result
        })
        audioEditSplitIds.add(nextId)
        Toast.makeText(this, "Audio dividido", Toast.LENGTH_SHORT).show()
    }

    private fun showAudioEnhancementDialog() {
        val id = viewModel.selectedOperationId.value ?: return
        val op = viewModel.project.value?.operations?.filterIsInstance<EditOperation.AddBackgroundAudio>()?.find { it.id == id } ?: return
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (20 * resources.displayMetrics.density).toInt()
            setPadding(p, p / 2, p, 0)
        }
        val normalization = android.widget.CheckBox(this).apply {
            text = "Normalizar volumen"; isChecked = op.normalizeAudio == true
        }
        val noise = android.widget.CheckBox(this).apply {
            text = "Reducir ruido"; isChecked = op.reduceNoise == true
        }
        container.addView(normalization)
        container.addView(noise)
        fun band(name: String, initial: Float): android.widget.SeekBar {
            val label = TextView(this)
            val seek = android.widget.SeekBar(this).apply { max = 24; progress = (initial.toInt() + 12).coerceIn(0, 24) }
            fun refresh() { label.text = "$name: ${seek.progress - 12} dB" }
            seek.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: android.widget.SeekBar?, value: Int, fromUser: Boolean) { refresh() }
                override fun onStartTrackingTouch(bar: android.widget.SeekBar?) {}
                override fun onStopTrackingTouch(bar: android.widget.SeekBar?) {}
            })
            refresh()
            container.addView(label)
            container.addView(seek)
            return seek
        }
        val bass = band("Bajos", op.bassDb ?: 0f)
        val mid = band("Medios", op.midDb ?: 0f)
        val treble = band("Agudos", op.trebleDb ?: 0f)
        container.addView(TextView(this).apply { text = "Los efectos se aplican al exportar el video." })
        MaterialAlertDialogBuilder(this).setTitle("Mejorar audio").setView(container)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Aplicar") { _, _ ->
                val current = viewModel.project.value?.operations?.filterIsInstance<EditOperation.AddBackgroundAudio>()?.find { it.id == id }
                if (current != null) viewModel.updateOperation(current.copy(
                    normalizeAudio = normalization.isChecked, reduceNoise = noise.isChecked,
                    bassDb = (bass.progress - 12).toFloat(), midDb = (mid.progress - 12).toFloat(),
                    trebleDb = (treble.progress - 12).toFloat()
                ))
            }.show()
    }

    private fun exitAudioEditingMode() {
        audioEditingToolbar?.visibility = View.GONE
        editingControlsWrapper.visibility = View.VISIBLE
        viewModel.selectOperation(null)
        
        if (audioPreviewPlayer?.isPlaying == true) {
            audioPreviewPlayer?.stop()
        }
        audioPreviewPlayer?.release()
        audioPreviewPlayer = null
        
        audioEditingToolbar?.findViewById<ImageButton>(R.id.btnAudioPreviewPlay)?.setImageResource(R.drawable.ic_play_24)
        setActiveToolButton(0)
    }

    private fun showFadeDialog(op: com.antoniopennino.thecut.models.EditOperation.AddBackgroundAudio) {
        val bottomSheet = BottomSheetDialog(this)
        val view = layoutInflater.inflate(R.layout.dialog_audio_fade, null)
        bottomSheet.setContentView(view)

        val fadeInSlider = view.findViewById<com.google.android.material.slider.Slider>(R.id.fadeInSlider)
        val fadeOutSlider = view.findViewById<com.google.android.material.slider.Slider>(R.id.fadeOutSlider)
        val tvFadeInValue = view.findViewById<TextView>(R.id.tvFadeInValue)
        val tvFadeOutValue = view.findViewById<TextView>(R.id.tvFadeOutValue)
        val btnFadeDone = view.findViewById<android.view.View>(R.id.btnFadeDone)

        val clipDurMs = if (op.endTimeMs != null && op.startTimeMs != null) {
            op.endTimeMs - op.startTimeMs
        } else if (op.internalEndMs > 0L) {
            op.internalEndMs - op.internalStartMs
        } else {
            op.originalDurationMs - op.internalStartMs
        }
        val maxFadeMs = if (clipDurMs > 0) clipDurMs.coerceAtMost(5000L).toFloat() / 1000f else 5.0f

        fadeInSlider.valueTo = if (maxFadeMs >= 0.1f) maxFadeMs else 0.1f
        fadeOutSlider.valueTo = if (maxFadeMs >= 0.1f) maxFadeMs else 0.1f

        val initFadeInSec = (op.fadeInDurationMs / 1000f).coerceIn(0f, fadeInSlider.valueTo)
        val initFadeOutSec = (op.fadeOutDurationMs / 1000f).coerceIn(0f, fadeOutSlider.valueTo)

        fadeInSlider.value = initFadeInSec
        fadeOutSlider.value = initFadeOutSec
        tvFadeInValue.text = String.format(java.util.Locale.US, "%.1fs", initFadeInSec)
        tvFadeOutValue.text = String.format(java.util.Locale.US, "%.1fs", initFadeOutSec)

        fadeInSlider.addOnChangeListener { _, value, _ ->
            tvFadeInValue.text = String.format(java.util.Locale.US, "%.1fs", value)
            if (clipDurMs > 0 && value + fadeOutSlider.value > clipDurMs / 1000f) {
                val newOut = (clipDurMs / 1000f - value).coerceAtLeast(0f).coerceAtMost(fadeOutSlider.valueTo)
                fadeOutSlider.value = newOut
                tvFadeOutValue.text = String.format(java.util.Locale.US, "%.1fs", newOut)
            }
        }

        fadeOutSlider.addOnChangeListener { _, value, _ ->
            tvFadeOutValue.text = String.format(java.util.Locale.US, "%.1fs", value)
            if (clipDurMs > 0 && value + fadeInSlider.value > clipDurMs / 1000f) {
                val newIn = (clipDurMs / 1000f - value).coerceAtLeast(0f).coerceAtMost(fadeInSlider.valueTo)
                fadeInSlider.value = newIn
                tvFadeInValue.text = String.format(java.util.Locale.US, "%.1fs", newIn)
            }
        }

        btnFadeDone.setBounceClickListener {
            val newFadeInMs = (fadeInSlider.value * 1000).toLong()
            val newFadeOutMs = (fadeOutSlider.value * 1000).toLong()
            viewModel.updateOperation(op.copy(fadeInDurationMs = newFadeInMs, fadeOutDurationMs = newFadeOutMs))
            bottomSheet.dismiss()
        }

        bottomSheet.show()
    }

    private fun getPresetCropBounds(aspectRatio: String): android.graphics.RectF {
        val rect = android.graphics.RectF(0f, 0f, 1f, 1f)
        val format = if (::player.isInitialized) player.videoFormat else null
        val videoRatio = if (format != null && format.width > 0 && format.height > 0) {
            val rotation = format.rotationDegrees
            val videoWidth = if (rotation == 90 || rotation == 270) format.height else format.width
            val videoHeight = if (rotation == 90 || rotation == 270) format.width else format.height
            videoWidth.toFloat() / videoHeight
        } else if (primaryVideoAspectRatio > 0f) {
            primaryVideoAspectRatio
        } else {
            16f / 9f
        }
        val dimensions = aspectRatio.split(":")
        if (dimensions.size != 2) return rect
        val ratioWidth = dimensions[0].toIntOrNull()?.takeIf { it in 1..100 } ?: return rect
        val ratioHeight = dimensions[1].toIntOrNull()?.takeIf { it in 1..100 } ?: return rect
        val targetRatio = ratioWidth.toFloat() / ratioHeight
        if (videoRatio > targetRatio) {
            val w = targetRatio / videoRatio
            val x = (1f - w) / 2f
            rect.set(x, 0f, x + w, 1f)
        } else {
            val h = videoRatio / targetRatio
            val y = (1f - h) / 2f
            rect.set(0f, y, 1f, y + h)
        }
        return rect
    }

    private fun enterCropEditingMode() {
        closeActiveEditingModes()
        cropEditingToolbar?.visibility = View.VISIBLE
        editingControlsWrapper.visibility = View.GONE
        
        val cropOp = viewModel.project.value?.operations
            ?.filterIsInstance<com.antoniopennino.thecut.models.EditOperation.Crop>()
            ?.lastOrNull()

        initialCropOperation = cropOp
        val currentRatio = cropOp?.aspectRatio ?: "Original"
            
        updateCropUi(currentRatio)
        resetCropPreview()

        if (currentRatio == "Custom" && cropOp != null) {
            cropOverlayView?.setCropBounds(
                cropOp.xFraction,
                cropOp.yFraction,
                cropOp.wFraction,
                cropOp.hFraction
            )
            cropOverlayView?.visibility = View.VISIBLE
        } else {
            val bounds = getPresetCropBounds(currentRatio)
            cropOverlayView?.setCropBounds(bounds.left, bounds.top, bounds.width(), bounds.height())
            cropOverlayView?.visibility = View.GONE
        }
        
        if (::player.isInitialized && player.isPlaying) {
            player.pause()
        }
    }

    private fun exitCropEditingMode() {
        cropEditingToolbar?.visibility = View.GONE
        cropOverlayView?.visibility = View.GONE
        editingControlsWrapper.visibility = View.VISIBLE
        setActiveToolButton(0)

        val cropOp = viewModel.project.value?.operations
            ?.filterIsInstance<com.antoniopennino.thecut.models.EditOperation.Crop>()
            ?.lastOrNull()
        if (cropOp != null) {
            applyCropPreview(cropOp.aspectRatio)
        } else {
            resetCropPreview()
        }
    }

    private fun showSpeedEditingToolbar(index: Int, item: com.antoniopennino.thecut.models.EditOperation.MergeItem) {
        closeActiveEditingModes()
        speedEditingToolbar?.visibility = View.VISIBLE
        editingControlsWrapper.visibility = View.GONE
        
        updateSpeedUi(item.speed)
        
        if (::player.isInitialized && player.isPlaying) {
            player.pause()
        }
    }

    private fun hideSpeedEditingToolbar() {
        speedEditingToolbar?.visibility = View.GONE
        if (selectedVideoIndex != null) {
            videoEditingToolbar?.visibility = View.VISIBLE
        } else {
            editingControlsWrapper.visibility = View.VISIBLE
        }
    }

    private suspend fun processClip(
        output: String,
        render: suspend ((Int) -> Unit) -> FFmpegRenderEngine.RenderResult
    ): FFmpegRenderEngine.RenderResult = kotlinx.coroutines.coroutineScope {
        val job = checkNotNull(coroutineContext[kotlinx.coroutines.Job])
        val cancel = loadingScreen.findViewById<View>(R.id.cancelProcessing)
        val subtitle = loadingScreen.findViewById<TextView>(R.id.tvLoadingSubtitle)
        val started = android.os.SystemClock.elapsedRealtime()
        val percent = java.util.concurrent.atomic.AtomicInteger(0)
        cancel.visibility = View.VISIBLE
        cancel.setOnClickListener { job.cancel() }
        subtitle.visibility = View.VISIBLE
        fun clock(seconds: Long) = "%02d:%02d".format(seconds / 60, seconds % 60)
        val ticker = launch {
            var previous = 0
            var attempt = started
            while (true) {
                val now = android.os.SystemClock.elapsedRealtime()
                val p = percent.get()
                if (p < previous) attempt = now
                previous = p
                updateLoadingProgress(p)
                val elapsed = (now - started) / 1000
                val eta = if (p in 2..98 && now - attempt >= 2000)
                    " · Faltan ≈ " + clock((now - attempt) * (100 - p) / p / 1000)
                else if (p == 99) " · Finalizando…" else if (p == 0) " · Preparando…" else ""
                subtitle.text = "Transcurrido " + clock(elapsed) + eta
                kotlinx.coroutines.delay(300)
            }
        }
        var keep = false
        try {
            val result = render { percent.set(it.coerceIn(0, 99)) }
            keep = result is FFmpegRenderEngine.RenderResult.Success && job.isActive
            if (keep) updateLoadingProgress(100)
            result
        } finally {
            ticker.cancel()
            cancel.setOnClickListener(null)
            cancel.visibility = View.GONE
            if (!keep) File(output).delete()
            if (!job.isActive) hideLoading()
        }
    }

    private fun showLoading(message: String, subtitle: String? = null, initialPercent: Int? = null) {
        val tvLoadingTitle = loadingScreen.findViewById<TextView>(R.id.tvLoadingTitle)
        val tvLoadingSubtitle = loadingScreen.findViewById<TextView>(R.id.tvLoadingSubtitle)
        val tvLoadingPercentage = loadingScreen.findViewById<TextView>(R.id.tvLoadingPercentage)
        tvLoadingTitle?.text = message
        if (subtitle != null) {
            tvLoadingSubtitle?.text = subtitle
            tvLoadingSubtitle?.visibility = View.VISIBLE
        } else {
            tvLoadingSubtitle?.visibility = View.GONE
        }
        if (initialPercent != null) {
            tvLoadingPercentage?.text = "$initialPercent%"
            tvLoadingPercentage?.visibility = View.VISIBLE
        } else {
            tvLoadingPercentage?.visibility = View.GONE
        }
        loadingScreen.findViewById<View>(R.id.editProgress).visibility = View.GONE
        loadingScreen.findViewById<View>(R.id.loadingSpinner).visibility = View.VISIBLE
        if (initialPercent != null) updateLoadingProgress(initialPercent)
        loadingScreen.visibility = View.VISIBLE
    }

    private fun updateLoadingProgress(percent: Int) {
        loadingScreen.findViewById<View>(R.id.loadingSpinner).visibility = View.GONE
        loadingScreen.findViewById<android.widget.ProgressBar>(R.id.editProgress).apply {
            visibility = View.VISIBLE
            progress = percent.coerceIn(0, 100)
        }
        val tvLoadingPercentage = loadingScreen.findViewById<TextView>(R.id.tvLoadingPercentage)
        tvLoadingPercentage?.text = "${percent.coerceIn(0, 100)}%"
        tvLoadingPercentage?.visibility = View.VISIBLE
    }

    private fun hideLoading() {
        val tvLoadingPercentage = loadingScreen.findViewById<TextView>(R.id.tvLoadingPercentage)
        tvLoadingPercentage?.visibility = View.GONE
        loadingScreen.visibility = View.GONE
    }

    private fun updateSpeedUi(speed: Float) {
        val toolbar = speedEditingToolbar ?: return
        val speeds = mapOf(
            0.5f to Pair(R.id.bgSpeed05, R.id.txtSpeed05),
            1.0f to Pair(R.id.bgSpeed10, R.id.txtSpeed10),
            1.5f to Pair(R.id.bgSpeed15, R.id.txtSpeed15),
            2.0f to Pair(R.id.bgSpeed20, R.id.txtSpeed20),
            5.0f to Pair(R.id.bgSpeed50, R.id.txtSpeed50)
        )
        
        val activeBg = R.drawable.bg_pill_accent
        val inactiveBg = R.drawable.bg_aspect_ratio_item
        speeds.forEach { (s, views) ->
            val bg = toolbar.findViewById<View>(views.first)
            val txt = toolbar.findViewById<TextView>(views.second)
            if (kotlin.math.abs(speed - s) < 0.05f) {
                bg?.setBackgroundResource(activeBg)
                txt?.setTextColor(getColor(R.color.onPrimary))
            } else {
                bg?.setBackgroundResource(inactiveBg)
                txt?.setTextColor(getColor(R.color.iconSecondary))
            }
        }
        
        val tvSpeedDisplay = toolbar.findViewById<TextView>(R.id.tvSpeedValueDisplay)
        tvSpeedDisplay?.text = String.format(java.util.Locale.US, "%.1fx", speed)

        val slider = requireNotNull(toolbar.findViewById<SeekBar>(R.id.sliderSpeed))
        slider?.let {
            val targetProgress = Math.round(speed * 10f).coerceIn(1, 100)
            if (it.progress != targetProgress) {
                it.progress = targetProgress
            }
        }
    }

    private fun applySpeedToSegment(speed: Float) {
        val index = selectedVideoIndex ?: return
        val items = getSequenceItems()
        if (index < 0 || index >= items.size) return
        
        val item = items[index]
        if (item.speed == speed) {
            hideSpeedEditingToolbar()
            return
        }
        
        updateSpeedUi(speed)
        
        if (speed == 1.0f) {
            // Reset to normal speed, but preserve reverse if it is reversed!
            if (item.isReversed) {
                lifecycleScope.launch {
                    showLoading("Restableciendo velocidad…")
                    val outputFileName = "proxy_reverse_${System.currentTimeMillis()}.mp4"
                    val outputFilePath = java.io.File(cacheDir, outputFileName).absolutePath
                    val result = processClip(outputFilePath) { progress ->
                        ffmpegEngine.reverseVideo(
                            sourceFilePath = getFilePathFromUri(item.uri) ?: "",
                            startMs = item.trimStartMs,
                            endMs = item.trimEndMs,
                            outputFilePath = outputFilePath,
                            progress = progress
                        )
                    }
                    hideLoading()
                    if (result is com.antoniopennino.thecut.services.FFmpegRenderEngine.RenderResult.Success) {
                        val proxyUri = android.net.Uri.fromFile(java.io.File(result.outputPath))
                        if (index == 0) {
                            viewModel.updateMainVideoSpeed(1.0f, null)
                            viewModel.updateMainVideoReverse(isReversed = true, proxyUri = proxyUri)
                        } else {
                            updateVideoSegment(index, item.copy(speed = 1.0f, proxyUri = proxyUri, isReversed = true))
                        }
                        hideSpeedEditingToolbar()
                    } else {
                        android.widget.Toast.makeText(this@VideoEditingActivity, R.string.toast_failed_to_apply_speed_reset, android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            } else {
                if (index == 0) {
                    viewModel.updateMainVideoSpeed(1.0f, null)
                } else {
                    updateVideoSegment(index, item.copy(speed = 1.0f, proxyUri = null))
                }
                hideSpeedEditingToolbar()
            }
            return
        }

        lifecycleScope.launch {
            showLoading("Aplicando velocidad $speed×${if (item.isReversed) " · 1/2" else ""}")
            val outputFileName = "proxy_speed_${System.currentTimeMillis()}.mp4"
            val outputFilePath = File(File(filesDir, "nglv_media").apply { mkdirs() }, outputFileName).absolutePath

            val result = processClip(outputFilePath) { progress ->
                ffmpegEngine.generateSpeedProxy(
                    sourceFilePath = getFilePathFromUri(item.uri) ?: "",
                    startMs = item.trimStartMs,
                    endMs = item.trimEndMs,
                    speed = speed,
                    outputFilePath = outputFilePath,
                    progress = progress
                )
            }

            if (result is com.antoniopennino.thecut.services.FFmpegRenderEngine.RenderResult.Success) {
                if (item.isReversed) {
                    showLoading("Invirtiendo video · 2/2")
                    val reverseFileName = "proxy_reverse_${System.currentTimeMillis()}.mp4"
                    val reverseFilePath = java.io.File(cacheDir, reverseFileName).absolutePath
                    val speedProxyPath = result.outputPath

                    val durationMs = ((item.trimEndMs - item.trimStartMs) / speed).toLong()
                    val reverseResult = try {
                        processClip(reverseFilePath) { progress ->
                            ffmpegEngine.reverseVideo(
                                sourceFilePath = speedProxyPath,
                                startMs = 0L,
                                endMs = durationMs,
                                outputFilePath = reverseFilePath,
                                progress = progress
                            )
                        }
                    } finally {
                        File(speedProxyPath).delete()
                    }

                    hideLoading()

                    if (reverseResult is com.antoniopennino.thecut.services.FFmpegRenderEngine.RenderResult.Success) {
                        val finalProxyUri = android.net.Uri.fromFile(java.io.File(reverseResult.outputPath))
                        if (index == 0) {
                            viewModel.updateMainVideoSpeed(speed, null)
                            viewModel.updateMainVideoReverse(isReversed = true, proxyUri = finalProxyUri)
                        } else {
                            updateVideoSegment(index, item.copy(speed = speed, proxyUri = finalProxyUri, isReversed = true))
                        }
                        hideSpeedEditingToolbar()
                    } else {
                        android.widget.Toast.makeText(this@VideoEditingActivity, R.string.toast_failed_to_reverse_speed_proxy, android.widget.Toast.LENGTH_SHORT).show()
                    }
                } else {
                    hideLoading()
                    val proxyUri = android.net.Uri.fromFile(java.io.File(result.outputPath))
                    if (index == 0) {
                        viewModel.updateMainVideoSpeed(speed, proxyUri)
                    } else {
                        updateVideoSegment(index, item.copy(speed = speed, proxyUri = proxyUri))
                    }
                    hideSpeedEditingToolbar()
                }
            } else {
                hideLoading()
                android.widget.Toast.makeText(this@VideoEditingActivity, R.string.toast_failed_to_apply_speed, android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun reverseVideoSegment(index: Int, item: com.antoniopennino.thecut.models.EditOperation.MergeItem) {
        if (item.isReversed) {
            // Un-reverse the clip
            if (index == 0) {
                if (item.speed == 1.0f) {
                    viewModel.updateMainVideoReverse(isReversed = false, proxyUri = null)
                } else {
                    regenerateSpeedProxyForUnreverse(index, item)
                }
            } else {
                if (item.speed == 1.0f) {
                    updateVideoSegment(index, item.copy(isReversed = false, proxyUri = null))
                } else {
                    regenerateSpeedProxyForUnreverse(index, item)
                }
            }
            return
        }

        lifecycleScope.launch {
            showLoading("Invirtiendo video…")
            val outputFileName = "proxy_reverse_${System.currentTimeMillis()}.mp4"
            val outputFilePath = java.io.File(cacheDir, outputFileName).absolutePath

            val sourceFilePath: String
            val startMs: Long
            val endMs: Long

            if (item.proxyUri != null) {
                sourceFilePath = getFilePathFromUri(item.proxyUri) ?: ""
                startMs = item.proxyOffsetMs
                endMs = startMs + item.trimmedDurationMs
            } else {
                sourceFilePath = getFilePathFromUri(item.uri) ?: ""
                startMs = item.trimStartMs
                endMs = item.trimEndMs
            }

            val result = processClip(outputFilePath) { progress ->
                ffmpegEngine.reverseVideo(
                    sourceFilePath = sourceFilePath,
                    startMs = startMs,
                    endMs = endMs,
                    outputFilePath = outputFilePath,
                    progress = progress
                )
            }

            hideLoading()

            if (result is com.antoniopennino.thecut.services.FFmpegRenderEngine.RenderResult.Success) {
                val reversedProxyUri = android.net.Uri.fromFile(java.io.File(result.outputPath))
                if (index == 0) {
                    viewModel.updateMainVideoReverse(isReversed = true, proxyUri = reversedProxyUri)
                } else {
                    updateVideoSegment(index, item.copy(isReversed = true, proxyUri = reversedProxyUri))
                }
            } else {
                android.widget.Toast.makeText(this@VideoEditingActivity, R.string.toast_failed_to_reverse_video, android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun regenerateSpeedProxyForUnreverse(index: Int, item: com.antoniopennino.thecut.models.EditOperation.MergeItem) {
        lifecycleScope.launch {
            showLoading("Restaurando reproducción…")
            val outputFileName = "proxy_speed_${System.currentTimeMillis()}.mp4"
            val outputFilePath = File(File(filesDir, "nglv_media").apply { mkdirs() }, outputFileName).absolutePath

            val result = processClip(outputFilePath) { progress ->
                ffmpegEngine.generateSpeedProxy(
                    sourceFilePath = getFilePathFromUri(item.uri) ?: "",
                    startMs = item.trimStartMs,
                    endMs = item.trimEndMs,
                    speed = item.speed,
                    outputFilePath = outputFilePath,
                    progress = progress
                )
            }

            hideLoading()

            if (result is com.antoniopennino.thecut.services.FFmpegRenderEngine.RenderResult.Success) {
                val proxyUri = android.net.Uri.fromFile(java.io.File(result.outputPath))
                if (index == 0) {
                    viewModel.updateMainVideoSpeed(item.speed, proxyUri)
                    viewModel.updateMainVideoReverse(isReversed = false, proxyUri = null)
                } else {
                    updateVideoSegment(index, item.copy(isReversed = false, speed = item.speed, proxyUri = proxyUri))
                }
            } else {
                android.widget.Toast.makeText(this@VideoEditingActivity, R.string.toast_failed_to_restore_video_speed, android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }
    
    
    private fun updateVideoSegment(index: Int, newItem: com.antoniopennino.thecut.models.EditOperation.MergeItem) {
        val project = viewModel.project.value ?: return
        val currentMergeOp = project.operations.find { it is com.antoniopennino.thecut.models.EditOperation.Merge } as? com.antoniopennino.thecut.models.EditOperation.Merge ?: return
        val updatedItems = currentMergeOp.items.toMutableList()
        updatedItems[index - 1] = newItem.copy(proxyOffsetMs = 0L)
        val newMergeOp = currentMergeOp.copy(items = updatedItems)
        viewModel.updateOperation(newMergeOp)
        viewModel.project.value?.let { renderTracks(it) }
    }
    
    private fun updateCanvasBackgroundPreview(activeClipIndex: Int = lastActiveClipIndexForBlur) {
        val project = viewModel.project.value ?: return
        val bgOp = project.operations.filterIsInstance<EditOperation.CanvasBackground>().lastOrNull()
        
        bgPreviewImageView?.setImageBitmap(null)
        bgPreviewImageView?.background = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            bgPreviewImageView?.setRenderEffect(null)
        }
        
        if (bgOp == null) {
            bgPreviewImageView?.setBackgroundColor(android.graphics.Color.BLACK)
            return
        }
        
        when (bgOp.type) {
            EditOperation.CanvasBackground.BackgroundType.COLOR -> {
                try {
                    val color = android.graphics.Color.parseColor(bgOp.colorHex)
                    bgPreviewImageView?.setBackgroundColor(color)
                } catch (e: Exception) {
                    bgPreviewImageView?.setBackgroundColor(android.graphics.Color.BLACK)
                }
            }
            EditOperation.CanvasBackground.BackgroundType.BLUR -> {
                val clipUri = getSequenceItems().getOrNull(activeClipIndex)?.uri ?: return
                currentBlurJob?.cancel()
                currentBlurJob = lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    try {
                        val path = getFilePathFromUri(clipUri)
                        if (path != null) {
                            val retriever = android.media.MediaMetadataRetriever()
                            retriever.setDataSource(path)
                            val bitmap = retriever.getFrameAtTime(0, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                            retriever.release()
                            
                            if (bitmap != null) {
                                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                    bgPreviewImageView?.setImageBitmap(bitmap)
                                    bgPreviewImageView?.scaleType = ImageView.ScaleType.CENTER_CROP
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                        val radius = bgOp.blurRadius.toFloat()
                                        bgPreviewImageView?.setRenderEffect(
                                            android.graphics.RenderEffect.createBlurEffect(radius, radius, android.graphics.Shader.TileMode.CLAMP)
                                        )
                                    }
                                }
                            }
                        }
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }
            }
            EditOperation.CanvasBackground.BackgroundType.IMAGE -> {
                bgOp.imageUri?.let { uri ->
                    try {
                        val bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            val source = android.graphics.ImageDecoder.createSource(contentResolver, uri)
                            android.graphics.ImageDecoder.decodeBitmap(source)
                        } else {
                            @Suppress("DEPRECATION")
                            android.provider.MediaStore.Images.Media.getBitmap(contentResolver, uri)
                        }
                        bgPreviewImageView?.setImageBitmap(bitmap)
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }
            }
        }
    }

    private fun updateCropUi(ratio: String) {
        val toolbar = cropEditingToolbar ?: return
        val ratios = mapOf(
            "16:9" to Triple(R.id.bg16_9, R.id.ic16_9, R.id.txt16_9),
            "9:16" to Triple(R.id.bg9_16, R.id.ic9_16, R.id.txt9_16),
            "1:1" to Triple(R.id.bg1_1, R.id.ic1_1, R.id.txt1_1),
            "Custom" to Triple(R.id.bgCustom, R.id.icCustom, R.id.txtCustom)
        )

        ratios.forEach { (key, views) ->
            val isActive = key == ratio
            toolbar.findViewById<View>(views.first)?.setBackgroundResource(
                if (isActive) R.drawable.bg_aspect_ratio_selected else R.drawable.bg_aspect_ratio_item
            )
            toolbar.findViewById<ImageView>(views.second)?.setColorFilter(
                resources.getColor(if (isActive) R.color.onPrimaryContainer else R.color.iconSecondary, null)
            )
            toolbar.findViewById<TextView>(views.third)?.apply {
                setTextColor(resources.getColor(if (isActive) R.color.colorOnPrimary else R.color.toolTextInactive, null))
                paint.isFakeBoldText = isActive
            }
        }

        cropOverlayView?.visibility = if (ratio == "Custom") View.VISIBLE else View.GONE
    }

    private fun splitSelectedVideo() {
        val index = selectedVideoIndex ?: return
        val globalPos = getGlobalPosition()
        
        val sequenceItems = getSequenceItems()
        if (index < 0 || index >= sequenceItems.size) return
        
        val item = sequenceItems[index]
        
        // Calculate the clip's starting global position
        var clipStartGlobal = 0L
        for (i in 0 until index) {
            clipStartGlobal += sequenceItems[i].trimmedDurationMs
        }
        val clipEndGlobal = clipStartGlobal + item.trimmedDurationMs
        
        // Check if the seeker is inside this clip
        if (globalPos <= clipStartGlobal || globalPos >= clipEndGlobal) {
            Toast.makeText(this, R.string.toast_seeker_is_not_over_the_selecte, Toast.LENGTH_SHORT).show()
            return
        }
        
        // Calculate the local split time inside the clip's own timeline
        val localOffset = globalPos - clipStartGlobal
        val localSplitTimeMs = item.trimStartMs + Math.round(localOffset * item.speed.toDouble())
        if (localSplitTimeMs <= item.trimStartMs || localSplitTimeMs >= item.trimEndMs) return
        
        countWork("cortes")
        viewModel.splitVideoSegment(index, localSplitTimeMs, item.uri, item.durationMs)
        selectedVideoIndex = null
        exitVideoEditingMode()
    }
    
    private fun clearProjectAndShowImportScreen() {
        if (::player.isInitialized) {
            if (player.isPlaying) player.pause()
            player.clearMediaItems()
        }
        isVideoLoaded = false
        videoUri = null
        viewModel.clearAllOperations() // wait, no initialize is better
        
        // Keep timeline container visible, but hide its normal contents
        timelineContainer.visibility = View.VISIBLE
        playerContainer.visibility = View.INVISIBLE
        findViewById<View>(R.id.seekerContainer).visibility = View.VISIBLE
        findViewById<View>(R.id.editingControlsScroll).visibility = View.INVISIBLE
        
        // Hide normal timeline elements inside the container
        findViewById<View>(R.id.timelineHorizontalScroll)?.visibility = View.INVISIBLE
        findViewById<View>(R.id.btnTimelineAdd)?.visibility = View.INVISIBLE
        findViewById<View>(R.id.customVideoSeeker)?.visibility = View.INVISIBLE
        
        // Hide toolbars
        exitVideoEditingMode()
        exitAudioEditingMode()
        exitImageEditingMode()
        exitTextEditingMode()
        
        // Show empty state
        findViewById<View>(R.id.emptyProjectState)?.visibility = View.VISIBLE
        setEditingButtonsEnabled(false)
        
        // Ensure loading screen is hidden and reset
        isImportLoading = false
        loadingScreen.visibility = View.GONE
    }

    private fun setEditingButtonsEnabled(enabled: Boolean) {
        val alpha = if (enabled) 1.0f else 0.5f
        if (::btnPlayPause.isInitialized) {
            btnPlayPause.isEnabled = enabled
            btnPlayPause.alpha = alpha
        }
        findViewById<View>(R.id.btnMagnet)?.apply {
            isEnabled = enabled
            this.alpha = alpha
        }
        findViewById<View>(R.id.btnMute)?.apply {
            isEnabled = enabled
            this.alpha = alpha
        }
        findViewById<View>(R.id.btnCaptureFrame)?.apply {
            isEnabled = enabled
            this.alpha = alpha
        }
        findViewById<View>(R.id.layoutSaveSplit)?.apply {
            isEnabled = enabled
            this.alpha = alpha
        }
        if (!enabled) {
            if (::btnUndo.isInitialized) {
                btnUndo.isEnabled = false
                btnUndo.alpha = 0.5f
            }
            if (::btnRedo.isInitialized) {
                btnRedo.isEnabled = false
                btnRedo.alpha = 0.5f
            }
        }
    }

    private fun deleteSelectedVideo() {
        val index = selectedVideoIndex ?: return
        val items = getSequenceItems()
        
        if (items.size <= 1) {
            clearProjectAndShowImportScreen()
            return
        }
        
        if (index == 0) {
            val nextItem = items[1]
            val newSourceFile = File(nextItem.uri.path ?: nextItem.uri.toString())
            tempInputFile = newSourceFile
            originalMainVideoDurationMs = nextItem.durationMs
            videoFileName = tempInputFile.name
            videoUri = nextItem.uri
        }

        viewModel.deleteSequenceSegment(index)
        selectedVideoIndex = null
        exitVideoEditingMode()
    }

    private fun extractAudioFromSegment(index: Int, item: EditOperation.MergeItem) {
        lifecycleScope.launch {
            if ((item.speed != 1f || item.isReversed) && item.proxyUri == null) {
                Toast.makeText(this@VideoEditingActivity, "Espera a que termine de procesarse el clip antes de extraer el audio", Toast.LENGTH_LONG).show()
                return@launch
            }
            showLoading("Extrayendo audio...")
            val engine = com.antoniopennino.thecut.services.FFmpegRenderEngine(this@VideoEditingActivity)
            val outputDir = File(filesDir, "nglv_media").apply { mkdirs() }
            val output = File(outputDir, "audio_extraido_${java.util.UUID.randomUUID()}.m4a")
            val source = item.proxyUri ?: item.uri
            val sourcePath = if (source.scheme == "content") withContext(Dispatchers.IO) {
                copyContentUriToTempFile(source, "audio_source", ".mp4")?.absolutePath
            } else source.path
            if (sourcePath == null) {
                hideLoading()
                Toast.makeText(this@VideoEditingActivity, "No se pudo abrir el video", Toast.LENGTH_LONG).show()
                return@launch
            }
            val result = processClip(output.absolutePath) { progress ->
                engine.extractAudio(sourcePath, output.absolutePath, progress)
            }
            hideLoading()
            if (result is com.antoniopennino.thecut.services.FFmpegRenderEngine.RenderResult.Success && output.exists() && output.length() > 0) {
                val sequence = getSequenceItems()
                if (index !in sequence.indices || sequence[index].uri != item.uri) {
                    output.delete()
                    Toast.makeText(this@VideoEditingActivity, "El clip cambió; vuelve a extraer el audio", Toast.LENGTH_LONG).show()
                    return@launch
                }
                val clipStart = sequence.take(index).sumOf { it.trimmedDurationMs }
                val extracted = EditOperation.AddBackgroundAudio(
                    audioUri = Uri.fromFile(output),
                    internalStartMs = if (item.proxyUri != null) item.proxyOffsetMs else item.trimStartMs,
                    internalEndMs = if (item.proxyUri != null) item.proxyOffsetMs + item.trimmedDurationMs else item.trimEndMs,
                    startTimeMs = clipStart, endTimeMs = clipStart + item.trimmedDurationMs,
                    originalDurationMs = if (item.proxyUri != null) item.proxyOffsetMs + item.trimmedDurationMs else item.durationMs,
                    extractedFromSegmentIndex = index
                )
                viewModel.executeCommand(com.antoniopennino.thecut.commands.MutateListCommand("Separar audio") { ops ->
                    val resultOps = ops.toMutableList()
                    val muteIndex = resultOps.indexOfFirst { it is EditOperation.MuteClip && it.index == index }
                    if (muteIndex >= 0) {
                        resultOps[muteIndex] = (resultOps[muteIndex] as EditOperation.MuteClip).copy(isMuted = true)
                    } else {
                        resultOps.add(EditOperation.MuteClip(index, true))
                    }
                    resultOps.add(extracted)
                    resultOps
                })
                Toast.makeText(this@VideoEditingActivity, "Audio separado en una nueva capa", Toast.LENGTH_SHORT).show()
            } else {
                output.delete()
                Toast.makeText(this@VideoEditingActivity, "El video no tiene audio compatible o no se pudo extraer", Toast.LENGTH_LONG).show()
            }
            selectedVideoIndex = null
            exitVideoEditingMode()
        }
    }

    private fun mergeAction() {
        openFilePickerMerge()
    }

    private var insertionTime: Long? = null

    private fun peopleEditor(index: Int) {
        val clip=getSequenceItems().getOrNull(index) ?: return
        if (!localModels.pose.exists()) { localModels.menu(); return }
        if (::player.isInitialized) player.pause()
        val photo=clip.isImage || isImageUri(clip.uri)
        val host=this
        lifecycleScope.launch {
            val path=getFilePathFromUri(clip.proxyUri ?: clip.uri) ?: return@launch
            val people=People(host.localModels,path,photo,if(clip.proxyUri!=null) clip.proxyOffsetMs else clip.trimStartMs,clip.trimmedDurationMs)
            try {
                showLoading("Buscando personas en el primer fotograma…")
                val (image,count)=try { withContext(Dispatchers.Default) { people.open() } } finally { hideLoading() }
                if(count==0) { Toast.makeText(host,"No se detectó un cuerpo. Probá recortar hasta que sea visible.",Toast.LENGTH_LONG).show(); return@launch }
                val selected=kotlinx.coroutines.CompletableDeferred<Int>()
                val options=if(photo) listOf("Texto detrás","Recortar persona · PNG") else listOf("Texto detrás","Fondo verde para croma","Seguir con zoom · sustituye rombos")
                val panel=LinearLayout(host).apply { orientation=LinearLayout.VERTICAL }
                panel.addView(ImageView(host).apply { setImageBitmap(image); adjustViewBounds=true; maxHeight=220.dpToPx() })
                val target=android.widget.Spinner(host).apply {
                    adapter=android.widget.ArrayAdapter(host,android.R.layout.simple_spinner_dropdown_item,(1..count).map { "Persona $it" })
                }
                val action=android.widget.Spinner(host).apply {
                    adapter=android.widget.ArrayAdapter(host,android.R.layout.simple_spinner_dropdown_item,options)
                }
                val title=android.widget.EditText(host).apply { hint="Título para poner detrás"; setSingleLine(true) }
                panel.addView(target); panel.addView(action); panel.addView(title)
                val dialog=MaterialAlertDialogBuilder(host).setTitle("Personas · experimental")
                    .setView(android.widget.ScrollView(host).apply { addView(panel) })
                    .setPositiveButton("Aplicar") { _,_ -> selected.complete(action.selectedItemPosition) }
                    .setNegativeButton("Cancelar",null).setOnDismissListener { selected.complete(-1) }.show()
                val mode=try { selected.await() } finally { dialog.dismiss() }
                if (mode<0) return@launch
                val caption=if(mode==0) title.text.toString().trim() else null
                if (caption=="") { Toast.makeText(host,"Escribí el título",Toast.LENGTH_SHORT).show(); return@launch }
                val who=target.selectedItemPosition
                if (mode==2) {
                    val job=coroutineContext[Job]
                    val popup=android.app.ProgressDialog(host).apply {
                        setTitle("Generando rombos"); setProgressStyle(android.app.ProgressDialog.STYLE_HORIZONTAL)
                        setOnCancelListener { job?.cancel() }; show()
                    }
                    try {
                        val track=withContext(Dispatchers.Default) {
                            people.follow(who,null) { p -> runOnUiThread { popup.progress=p } }
                        }
                        val keys=track.points.orEmpty().map { it.copy(ms=clip.frameTime(it.ms)) }
                        if (getSequenceItems().getOrNull(index)==clip) viewModel.setClipFrame(index,track.copy(points=keys))
                    } finally { popup.dismiss() }
                } else {
                    val id=java.util.UUID.randomUUID()
                    val mask=File(cacheDir,"person_$id.raw")
                    val png=File(cacheDir,"title_$id.png")
                    val dir=File(filesDir,"nglv_media").apply { mkdirs() }
                    val output=File(dir,"person_$id."+if(photo) "png" else "mp4")
                    showLoading("Procesando persona ${who+1}…")
                    try {
                        val result=processClip(output.path) { progress ->
                            val cmd=withContext(Dispatchers.Default) {
                                people.follow(who,mask) { progress(it*70/100) }
                                people.command(mask,output,caption,png)
                            }
                            ffmpegEngine.exportFinal(cmd,clip.trimmedDurationMs/1000.0,{ progress(70+it*30/100) },isRetry=true)
                        }
                        check(result is FFmpegRenderEngine.RenderResult.Success && output.length()>0 && getSequenceItems().getOrNull(index)==clip)
                        installStudioClip(index,clip,Uri.fromFile(output),photo)
                    } finally { mask.delete(); png.delete(); hideLoading() }
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch(e: Throwable) {
                Log.e(TAG,"People",e)
                Toast.makeText(host,"No se pudo procesar a la persona. Revisá el modelo, el clip y el espacio disponible.",Toast.LENGTH_LONG).show()
            } finally { runCatching { people.close() } }
        }
    }

    private fun openLocalStudio(index: Int, motion: Boolean) {
        val items = getSequenceItems()
        val item = items.getOrNull(index) ?: return
        val photo = item.isImage || isImageUri(item.uri)
        if (!photo && (item.speed != 1f || item.isReversed) && item.proxyUri == null) {
            Toast.makeText(this, "Primero restaurá la velocidad o la reversa del clip", Toast.LENGTH_LONG).show()
            return
        }
        if (::player.isInitialized) player.pause()
        val offset = if (item.proxyUri == null) item.trimStartMs else item.proxyOffsetMs
        val duration = item.trimmedDurationMs
        if (duration <= 0) return
        val local = (getGlobalPosition() - items.take(index).sumOf { it.trimmedDurationMs })
            .coerceIn(0L, (duration-3000L).coerceAtLeast(0L))
        val host = this
        var sample: kotlinx.coroutines.Job? = null
        suspend fun render(filters: String, file: File, test: Boolean, progress: (Int) -> Unit): FFmpegRenderEngine.RenderResult {
            val path = getFilePathFromUri(item.proxyUri ?: item.uri) ?: return FFmpegRenderEngine.RenderResult.Failure("Archivo inaccesible")
            val seconds = (if (test) minOf(duration,3000L) else duration) / 1000.0
            val start = (offset + if (test) local else 0L) / 1000.0
            val input = if (photo) "" else "-ss $start -t $seconds"
            val options = when {
                photo -> "-frames:v 1 -update 1"
                test -> "-an -c:v libx264 -preset ultrafast -crf 19 -pix_fmt yuv420p"
                else -> "-map 0:v:0 -map 0:a:0? -c:v libx264 -preset veryfast -crf 17 -pix_fmt yuv420p -c:a aac -b:a 192k"
            }
            val chain = if (photo) filters else "$filters,pad=ceil(iw/2)*2:ceil(ih/2)*2"
            // Strong mode uses the same trimmed frames for both passes. Builds without
            // libvidstab can still use the native single-pass filter.
            if (filters.startsWith("deshake=rx=48:")) {
                val motionFile = File.createTempFile("motion_", ".trf", cacheDir)
                try {
                    val detect = "-y -filter_threads 2 $input -i \"$path\" -an -vf vidstabdetect=shakiness=6:accuracy=10:result=${motionFile.absolutePath} -f null -"
                    val analyzed = ffmpegEngine.exportFinal(detect, seconds, { progress(it * 40 / 100) }, isRetry=true)
                    if (analyzed is FFmpegRenderEngine.RenderResult.Success && motionFile.length() > 0) {
                        val stable = "vidstabtransform=input=${motionFile.absolutePath}:smoothing=15:optzoom=1:interpol=bilinear," + chain.substringAfter(',')
                        val pass = "-y -filter_threads 2 $input -i \"$path\" -vf \"$stable\" $options \"${file.absolutePath}\""
                        val result = ffmpegEngine.exportFinal(pass,seconds,{ progress(40 + it * 60 / 100) },isRetry=true)
                        if (result is FFmpegRenderEngine.RenderResult.Success) return result
                    }
                } finally { motionFile.delete() }
                progress(0)
            }
            val cmd = "-y -filter_threads 2 $input -i \"$path\" -vf \"$chain\" $options \"${file.absolutePath}\""
            val result = ffmpegEngine.exportFinal(cmd,seconds,progress,isRetry=true)
            return result
        }
        val suffix = if (photo) ".png" else ".mp4"
        fun commit(filters: String) {
            sample?.cancel()
            lifecycleScope.launch {
                val dir = File(filesDir,"nglv_media").apply { mkdirs() }
                val output = File(dir,"studio_${java.util.UUID.randomUUID()}$suffix")
                showLoading(if (motion) "Ajustando movimiento…" else "Aplicando luz y color…")
                val result = try {
                    processClip(output.absolutePath) { progress ->
                        render(filters,output,false,progress)
                    }
                } finally { hideLoading() }
                if (result !is FFmpegRenderEngine.RenderResult.Success || getSequenceItems().getOrNull(index) != item) {
                    output.delete()
                    Toast.makeText(host,"No se pudo aplicar. El original se conserva.",Toast.LENGTH_LONG).show()
                    return@launch
                }
                installStudioClip(index,item,Uri.fromFile(output),photo)
            }
        }


        if (!motion) {
            val point = (getGlobalPosition() - items.take(index).sumOf { it.trimmedDurationMs })
                .coerceIn(0L, duration-1)
            ColorPanel(host,photo,offset+local,minOf(3000L,duration),point-local,
                { getFilePathFromUri(item.proxyUri ?: item.uri) },::commit).show()
            return
        }
        LocalStudio.show(this,photo,motion,preview = { filters, done ->
            sample = lifecycleScope.launch {
                val file = File.createTempFile("sample_",suffix,cacheDir)
                var shown = false
                try {
                    val ok = render(filters,file,true,{}) is FFmpegRenderEngine.RenderResult.Success && file.length() > 0
                    done(ok)
                    if (!ok || isFinishing) return@launch
                    val video = if (photo) null else android.widget.VideoView(host).apply {
                        setVideoPath(file.absolutePath)
                        setOnPreparedListener { it.isLooping = true; start() }
                    }
                    val content: View = video ?: ImageView(host).apply {
                        adjustViewBounds = true
                        setImageURI(Uri.fromFile(file))
                    }
                    MaterialAlertDialogBuilder(host).setView(content)
                        .setPositiveButton("Volver",null)
                        .setOnDismissListener { video?.stopPlayback(); file.delete() }.show()
                    shown = true
                } finally { if (!shown) file.delete() }
            }
        }, close = { sample?.cancel() }, apply = ::commit)
    }

    private fun installStudioClip(index: Int, item: EditOperation.MergeItem, uri: Uri, photo: Boolean) {
        val duration = item.trimmedDurationMs
        val replacement = item.copy(uri=uri,durationMs=duration,trimStartMs=0L,trimEndMs=duration,
            speed=1f,isReversed=false,proxyUri=null,scrubProxyUri=null,proxyOffsetMs=0L,isImage=photo)
        viewModel.executeCommand(com.antoniopennino.thecut.commands.MutateProjectCommand("Mejorar toma") { project ->
            val ops = project.operations.mapNotNull { op ->
                when {
                    index == 0 && (op is EditOperation.Trim || op is EditOperation.SpeedMain || op is EditOperation.ReverseMain) -> null
                    index > 0 && op is EditOperation.Merge -> op.copy(items=op.items.toMutableList().apply { set(index-1,replacement) })
                    op is EditOperation.Adjust && op.index == index && !op.framing?.points.isNullOrEmpty() -> {
                        val track = checkNotNull(op.framing)
                        val times = track.points.orEmpty().map { it.ms }.filter { it > item.trimStartMs && it < item.trimEndMs }
                        val keys = (listOf(item.trimStartMs)+times+item.trimEndMs).map {
                            com.antoniopennino.thecut.models.FramePoint(((it-item.trimStartMs)/item.speed).toLong(),track.at(it))
                        }.distinctBy { it.ms }
                        op.copy(framing=track.copy(points=keys))
                    }
                    else -> op
                }
            }.toMutableList()
            if (index == 0) {
                ops.add(0,EditOperation.Trim(0L,duration))
                project.copy(sourceUri=uri,scrubProxyUri=null,operations=ops)
            } else project.copy(operations=ops)
        })
    }

    private fun captureInsertion() {
        if (::player.isInitialized) player.pause()
        insertionTime = getGlobalPosition()
    }

    private fun nearestCut(items: List<EditOperation.MergeItem>, time: Long): Pair<Int, Long> {
        var edge = 0L
        items.forEachIndexed { i, item ->
            val next = edge + item.trimmedDurationMs
            if (time - edge < next - time) return i to edge
            edge = next
        }
        return items.size to edge
    }

    private fun insertAtCut(batch: List<EditOperation.MergeItem>, time: Long) {
        val old = getSequenceItems()
        val slot = nearestCut(old, time).first
        if (slot == old.size) {
            viewModel.addMergeOperation(batch)
            return
        }
        val sequence = old.toMutableList().apply { addAll(slot, batch) }
        fun shift(i: Int) = if (i >= slot) i + batch.size else i
        selectedVideoIndex = selectedVideoIndex?.let { shift(it) }
        viewModel.executeCommand(com.antoniopennino.thecut.commands.MutateProjectCommand("Insertar clips") { project ->
            val ops = project.operations.mapNotNull { op ->
                when (op) {
                    is EditOperation.Merge -> null
                    is EditOperation.Trim, is EditOperation.SpeedMain, is EditOperation.ReverseMain,
                    is EditOperation.MirrorMain, is EditOperation.MaskMain -> if (slot == 0) null else op
                    is EditOperation.Adjust -> op.copy(index = shift(op.index))
                    is EditOperation.MuteClip -> op.copy(index = shift(op.index))
                    is EditOperation.ColorFilter -> op.copy(index = shift(op.index))
                    is EditOperation.Transition -> op.copy(index = shift(op.index))
                    else -> op
                }
            }.toMutableList()
            ops.add(EditOperation.Merge(sequence.drop(1)))
            if (slot == 0) {
                val first = sequence.first()
                ops.add(0, EditOperation.Trim(first.trimStartMs, first.trimEndMs))
                project.copy(sourceUri = first.uri, scrubProxyUri = null, operations = ops)
            } else project.copy(operations = ops)
        })
    }

    private fun openFilePickerMerge() {
        captureInsertion()
        val picker = com.antoniopennino.thecut.customviews.MediaPickerBottomSheet().apply {
            initialMediaType = com.antoniopennino.thecut.customviews.MediaPickerBottomSheet.MediaType.VIDEO
            showCategoryTabs = true
            showAudioTab = false
            onSequenceSelected = { ordered -> processMergeVideoUris(ordered) }
        }
        picker.show(supportFragmentManager, "MediaPickerBottomSheet")
    }

    private var preparingBatch = false

    private fun finishMediaImport() {
        preparingBatch = false
        isImportLoading = false
        hideLoading()
        if (!isFinishing && !isDestroyed) {
            viewModel.project.value?.let { renderTracks(it) }
        }
    }

    private fun processMergeVideoUris(selectedVideoUris: List<Uri>) {
        if (selectedVideoUris.isEmpty() || preparingBatch) return
        lifecycleScope.launch {
            preparingBatch = true
            try {
                appendMedia(selectedVideoUris, 0, insertionTime ?: getGlobalPosition())
            } finally {
                finishMediaImport()
            }
        }
    }

    private suspend fun appendMedia(selectedVideoUris: List<Uri>, previous: Int, time: Long? = null) {
        if (selectedVideoUris.isEmpty()) return
        isImportLoading = true
        val total = selectedVideoUris.size + previous
        val mergeItems = withContext(Dispatchers.IO) {
            selectedVideoUris.mapIndexedNotNull { index, uri ->
                withContext(Dispatchers.Main) {
                    showLoading("Preparando archivo ${previous+index+1} de $total…", initialPercent = (previous+index)*100/total)
                }
                if (isAnimatedGifUri(uri)) {
                    try {
                        val (prepared, duration) = prepareGifForTimeline(uri, previous+index, total)
                        com.antoniopennino.thecut.models.EditOperation.MergeItem(
                            uri = prepared, durationMs = duration,
                            trimStartMs = 0L, trimEndMs = duration, isImage = false
                        )
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e(TAG, "No se pudo preparar el GIF", e)
                        null
                    }
                } else if (isImageUri(uri)) {
                    val ext = if (uri.path?.endsWith(".png", true) == true) ".png" else ".jpg"
                    val cachedFile = copyContentUriToTempFile(uri, "merge_image", ext)
                    val itemUri = if (cachedFile != null) Uri.fromFile(cachedFile) else uri
                    com.antoniopennino.thecut.models.EditOperation.MergeItem(
                        uri = itemUri,
                        durationMs = 5000L,
                        trimStartMs = 0L,
                        trimEndMs = 5000L,
                        isImage = true
                    )
                } else {
                    val tempFile = copyContentUriToTempFile(uri, "merge_video", ".mp4")
                    if (tempFile != null) {
                        val tempUri = Uri.fromFile(tempFile)
                        val duration = try {
                            val retriever = MediaMetadataRetriever()
                            try {
                                retriever.setDataSource(tempFile.absolutePath)
                                val durStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                                durStr?.toLong() ?: 0L
                            } finally {
                                retriever.release()
                            }
                        } catch (e: Exception) {
                            0L
                        }
                        val isImg = isImageUri(uri) || duration <= 0L
                        val itemDur = if (isImg) 5000L else duration
                        com.antoniopennino.thecut.models.EditOperation.MergeItem(
                            uri = tempUri,
                            durationMs = itemDur,
                            trimStartMs = 0L,
                            trimEndMs = if (isImg) 5000L else itemDur,
                            isImage = isImg
                        )
                    } else null
                }
            }
        }
        if (mergeItems.isNotEmpty()) {
            showLoading("Creando la línea de tiempo…", initialPercent = 100)
            if (time == null) viewModel.addMergeOperation(mergeItems) else insertAtCut(mergeItems, time)
        }
        val failed = selectedVideoUris.size - mergeItems.size
        if (failed > 0) Toast.makeText(this,"Archivos que no se pudieron importar: $failed",Toast.LENGTH_LONG).show()
    }

    private fun handleMainSelectedVideo(uri: Uri, rest: List<Uri> = emptyList()) {
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to take persistable permission", e)
        }
        emptyProjectState.visibility = View.GONE
        setEditingButtonsEnabled(true)
        playerContainer.visibility = View.VISIBLE
        timelineContainer.visibility = View.VISIBLE
        findViewById<View>(R.id.seekerContainer).visibility = View.VISIBLE
        findViewById<View>(R.id.editingControlsScroll).visibility = View.VISIBLE
        
        // Restore timeline children visibility
        findViewById<View>(R.id.timelineHorizontalScroll)?.visibility = View.VISIBLE
        findViewById<View>(R.id.btnTimelineAdd)?.visibility = View.VISIBLE
        findViewById<View>(R.id.customVideoSeeker)?.visibility = View.VISIBLE
        
        showLoading(getString(R.string.loading), getString(R.string.loading_tag))
        isImportLoading = true
        isVideoLoaded = false
        videoUri = uri
        
        lifecycleScope.launch {
            val projectSourcePath = getFilePathFromUri(uri)
            if (projectSourcePath != null) {
                tempInputFile = File(projectSourcePath)
                videoFileName = tempInputFile.name
            }
            
            viewModel.initializeProject(uri, videoFileName)
            initializeVideoData(rest)
        }
    }

    private fun openFilePickerMain() {
        val picker = com.antoniopennino.thecut.customviews.MediaPickerBottomSheet().apply {
            initialMediaType = com.antoniopennino.thecut.customviews.MediaPickerBottomSheet.MediaType.VIDEO
            showCategoryTabs = true
            showAudioTab = false
            onSequenceSelected = { ordered -> handleMainSelectedVideo(ordered.first(),ordered.drop(1)) }
        }
        picker.show(supportFragmentManager, "MediaPickerBottomSheet")
    }

    private val mainFilePickerLauncher = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.data?.let { uri ->
                handleMainSelectedVideo(uri)
            }
        }
    }

    @Deprecated("This method has been deprecated in favor of using the Activity Result API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == PICK_VIDEO_REQUEST && resultCode == Activity.RESULT_OK) {
            data?.let {
                val selectedVideoUris = mutableListOf<Uri>()
                if (it.clipData != null) {
                    val itemCount = it.clipData!!.itemCount
                    for (i in 0 until itemCount) {
                        selectedVideoUris.add(it.clipData!!.getItemAt(i).uri)
                    }
                } else {
                    it.data?.let { uri -> selectedVideoUris.add(uri) }
                }
                processMergeVideoUris(selectedVideoUris)
            }
        } else if (requestCode == PICK_AUDIO_REQUEST && resultCode == Activity.RESULT_OK) {
            data?.data?.let { audioUri ->
                processAudioSelected(audioUri)
            }
        } else if (requestCode == PICK_IMAGE_REQUEST && resultCode == Activity.RESULT_OK) {
            data?.data?.let { imageUri ->
                showImageOverlayConfig(imageUri)
            }
        } else if (requestCode == PICK_SRT_REQUEST && resultCode == Activity.RESULT_OK) {
            data?.data?.let { srtUri ->
                lifecycleScope.launch {
                    val tempFile = withContext(Dispatchers.IO) { copyContentUriToTempFile(srtUri, "subtitles", ".srt") }
                    if (tempFile != null) {
                        val tempUri = Uri.fromFile(tempFile)
                        val content = withContext(Dispatchers.IO) {
                            try {
                                val bytes = tempFile.readBytes()
                                if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
                                    String(bytes, 2, bytes.size - 2, kotlin.text.Charsets.UTF_16LE)
                                } else if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
                                    String(bytes, 2, bytes.size - 2, kotlin.text.Charsets.UTF_16BE)
                                } else if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
                                    String(bytes, 3, bytes.size - 3, kotlin.text.Charsets.UTF_8)
                                } else {
                                    String(bytes, kotlin.text.Charsets.UTF_8)
                                }
                            } catch (e: Exception) {
                                ""
                            }
                        }
                        val cues = withContext(Dispatchers.IO) {
                            try {
                                com.antoniopennino.thecut.utils.SubtitleParser.parse(content)
                            } catch (e: Exception) {
                                emptyList()
                            }
                        }
                        if (cues.isNotEmpty()) {
                            // First remove any existing subtitles operations so we only have one subtitles track
                            val project = viewModel.project.value
                            project?.operations?.filterIsInstance<EditOperation.AddSubtitles>()?.forEach { op ->
                                viewModel.deleteOperation(op.id)
                            }
                            
                            val name = try {
                                var displayName = "subtitles.srt"
                                contentResolver.query(srtUri, null, null, null, null)?.use { cursor ->
                                    val nameIndex = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                                    if (nameIndex != -1 && cursor.moveToFirst()) {
                                        displayName = cursor.getString(nameIndex)
                                    }
                                }
                                displayName
                            } catch (e: Exception) {
                                "subtitles.srt"
                            }

                            viewModel.addOperation(
                                EditOperation.AddSubtitles(
                                    subtitlesUri = tempUri,
                                    srtContent = content,
                                    fileName = name,
                                    cues = cues
                                )
                            )
                            Toast.makeText(this@VideoEditingActivity, getString(R.string.str_toast_subtitles_added, cues.size), Toast.LENGTH_SHORT).show()
                            updateSubtitlesUi()
                            textOverlayView?.setSubtitleCues(cues)
                        } else {
                            Toast.makeText(this@VideoEditingActivity, R.string.toast_failed_to_parse_subtitle_file, Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        } else if (requestCode == PICK_DIRECTORY_REQUEST && resultCode == Activity.RESULT_OK) {
            data?.data?.let { treeUri ->
                try {
                    val takeFlags: Int = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    contentResolver.takePersistableUriPermission(treeUri, takeFlags)
                    exportDelegate.onDirectoryPicked(treeUri)
                } catch (e: Exception) {
                    Log.e(TAG, "Error saving export directory: ${e.message}", e)
                    Toast.makeText(this, R.string.toast_failed_to_select_folder, Toast.LENGTH_SHORT).show()
                }
            }
        } else if (requestCode == PICK_BACKGROUND_IMAGE_REQUEST && resultCode == Activity.RESULT_OK) {
            data?.data?.let { imageUri ->
                lifecycleScope.launch {
                    val tempFile = withContext(Dispatchers.IO) { copyContentUriToTempFile(imageUri, "bg_image", ".png") }
                    if (tempFile != null) {
                        val tempUri = Uri.fromFile(tempFile)
                        viewModel.updateCanvasBackgroundOperation(
                            type = EditOperation.CanvasBackground.BackgroundType.IMAGE,
                            imageUri = tempUri
                        )
                        updateCanvasBackgroundPreview()
                    } else {
                        Toast.makeText(this@VideoEditingActivity, R.string.str_toast_load_image_failed, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun audioAction() {
        captureInsertion()
        val picker = com.antoniopennino.thecut.customviews.MediaPickerBottomSheet().apply {
            initialMediaType = com.antoniopennino.thecut.customviews.MediaPickerBottomSheet.MediaType.AUDIO
            showCategoryTabs = false
            onMediaSelectedListener = { uri ->
                processAudioSelected(uri)
            }
            onBrowseSystemFoldersRequested = {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    type = "audio/*"
                    addCategory(Intent.CATEGORY_OPENABLE)
                }
                try {
                    startActivityForResult(Intent.createChooser(intent, "Select Audio"), PICK_AUDIO_REQUEST)
                } catch (e: android.content.ActivityNotFoundException) {
                    try {
                        startActivityForResult(intent, PICK_AUDIO_REQUEST)
                    } catch (e2: android.content.ActivityNotFoundException) {
                        Toast.makeText(this@VideoEditingActivity, R.string.str_toast_no_app_found, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        picker.show(supportFragmentManager, "MediaPickerBottomSheet")
    }

    private fun processAudioSelected(audioUri: Uri) {
        val cut = nearestCut(getSequenceItems(), insertionTime ?: getGlobalPosition()).second
        lifecycleScope.launch {
            val tempFile = withContext(Dispatchers.IO) { copyContentUriToTempFile(audioUri, "audio", ".m4a") }
            if (tempFile != null) {
                val tempUri = Uri.fromFile(tempFile)
                val realDurationMs = withContext(Dispatchers.IO) {
                    try {
                        val r = android.media.MediaMetadataRetriever()
                        r.setDataSource(this@VideoEditingActivity, tempUri)
                        val d = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0L
                        r.release()
                        d
                    } catch(e: Exception) { 0L }
                }
                val totalSeqDur = getTotalSequenceDuration()
                val endGlobalMs = if (realDurationMs > 0) cut + realDurationMs else maxOf(totalSeqDur, cut + 1L)
                viewModel.addOperation(
                    com.antoniopennino.thecut.models.EditOperation.AddBackgroundAudio(
                        audioUri = tempUri,
                        internalStartMs = 0L,
                        internalEndMs = realDurationMs,
                        startTimeMs = cut,
                        endTimeMs = endGlobalMs,
                        originalDurationMs = realDurationMs
                    )
                )
                Toast.makeText(this@VideoEditingActivity, R.string.toast_audio_track_added, Toast.LENGTH_SHORT).show()
            }
        }
    }

    /**
     * SAVE/EXPORT: Consolidates all pending operations into a single FFmpeg command and runs it.
     *
     * KEY FIX: fontFilePath (populated in onCreate from assets/fonts/Roboto-Regular.ttf)
     * is now passed to buildConsolidatedFFmpegCommand so drawtext gets a valid fontfile= path.
     */
    private val notifyPermission = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { allowed ->
        if (!allowed) Toast.makeText(this,"Sin permiso, el progreso solo se verá en la app",Toast.LENGTH_LONG).show()
        saveAction(false)
    }

    private fun saveAction(askPermission: Boolean = true) {
        if (viewModel.uiState.value.isExporting) return
        if (::player.isInitialized) player.pause()
        if (askPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                notifyPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        commitActiveEditsIfAny()
        if (isShowingPreview) dismissPreview()
        val project = viewModel.project.value
        if (project == null) {
            showError("No project loaded")
            return
        }


        // Warn but don't block — export will just skip text rendering if font is missing
        if (fontFilePath == null) {
            Log.w(TAG, "fontFilePath is null — text overlays will be skipped. " +
                    "Check that assets/fonts/Roboto-Regular.ttf exists.")
        }

        lifecycleScope.launch(Dispatchers.Main) {
            var tempOutputFile: File? = null
            var concatFile: File? = null
            try {
                viewModel.startExport()

                val sourceFilePath = tempInputFile.absolutePath
                val isAudioOnly = viewModel.exportAudioOnly.value
                val ext = if (isAudioOnly) ".mp3" else ".mp4"
                tempOutputFile = File(cacheDir, "temp_video_${System.currentTimeMillis()}$ext")
                val tempOutputPath = tempOutputFile.absolutePath

                var ffmpegCommand = viewModel.buildConsolidatedFFmpegCommand(
                    sourceFilePath = sourceFilePath,
                    outputFilePath = tempOutputPath,
                    fontFilePath = fontFilePath,
                    context = this@VideoEditingActivity
                )

                if (ffmpegCommand == null) {
                    viewModel.exportError("Failed to build FFmpeg command")
                    return@launch
                }

                Log.d(TAG, "Raw FFmpeg command: $ffmpegCommand")

                val currentProject = viewModel.project.value
                if (currentProject != null && ffmpegCommand.contains("(CONCAT_LIST:")) {
                    val cmdSnapshot = ffmpegCommand
                    concatFile = withContext(Dispatchers.IO) {
                        val concatListStart = cmdSnapshot.indexOf("(CONCAT_LIST:") + "(CONCAT_LIST:".length
                        val concatListEnd = cmdSnapshot.lastIndexOf(")")
                        if (concatListStart > 13 && concatListEnd > concatListStart) {
                            val concatList = cmdSnapshot.substring(concatListStart, concatListEnd)
                            val processedConcatList = processConcatList(concatList)

                            val file = File(cacheDir, "concat_${System.currentTimeMillis()}.txt")
                            file.writeText(processedConcatList)
                            file
                        } else null
                    }

                    if (concatFile != null) {
                        ffmpegCommand = ffmpegCommand
                            .replace("{CONCAT_FILE_PATH}", concatFile.absolutePath)
                            .substring(0, ffmpegCommand.indexOf("(CONCAT_LIST:"))
                            .trim()
                    }
                }

                Log.d(TAG, "Final FFmpeg command: $ffmpegCommand")
                val totalDurationSecs = getTotalSequenceDuration() / 1000.0

                // Start ExportService
                val intent = Intent(this@VideoEditingActivity, com.antoniopennino.thecut.services.ExportService::class.java).apply {
                    putExtra(com.antoniopennino.thecut.services.ExportService.EXTRA_COMMAND, ffmpegCommand)
                    putExtra(com.antoniopennino.thecut.services.ExportService.EXTRA_TEMP_OUTPUT_PATH, tempOutputPath)
                    putExtra(com.antoniopennino.thecut.services.ExportService.EXTRA_CONCAT_FILE_PATH, concatFile?.absolutePath)
                    putExtra(com.antoniopennino.thecut.services.ExportService.EXTRA_TOTAL_DURATION_SECS, totalDurationSecs)
                    putExtra(com.antoniopennino.thecut.services.ExportService.EXTRA_IS_AUDIO_ONLY, isAudioOnly)
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(intent)
                } else {
                    startService(intent)
                }
                
                Toast.makeText(this@VideoEditingActivity, R.string.str_toast_export_started, Toast.LENGTH_SHORT).show()

            } catch (e: Exception) {
                tempOutputFile?.let { if (it.exists()) it.delete() }
                concatFile?.let { if (it.exists()) it.delete() }
                viewModel.exportError(e.message ?: "Unknown error")
                Log.e(TAG, "Export start exception: ${e.message}", e)
            }
        }
    }

    private fun showQualitySettingsDialog() {
        exportDelegate.showQualitySettingsDialog(getTotalSequenceDuration())
    }

    private fun exportVideoFile(uri: Uri) {
        exportJob = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main + kotlinx.coroutines.Job()).launch {
            var outputFile: File? = null
            var customFileUri: Uri? = null
            try {
                viewModel.startExport()
                
                withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val sharedPreferences = getSharedPreferences("thecut_prefs", Context.MODE_PRIVATE)
                    val isAudioOnly = viewModel.exportAudioOnly.value
                    val prefKey = if (isAudioOnly) "export_audio_directory_uri" else "export_directory_uri"
                    val customUriString = sharedPreferences.getString(prefKey, null)
                    val sourceFile = File(tempInputFile.absolutePath)
                    val totalSize = sourceFile.length()
                    
                    val mimeType = if (isAudioOnly) "audio/mpeg" else "video/mp4"
                    val ext = if (isAudioOnly) ".mp3" else ".mp4"
                    val prefix = if (isAudioOnly) "Noel_Audio_" else "Noel_"

                    if (customUriString != null) {
                        try {
                            val treeUri = Uri.parse(customUriString)
                            val parentUri = android.provider.DocumentsContract.buildDocumentUriUsingTree(
                                treeUri,
                                android.provider.DocumentsContract.getTreeDocumentId(treeUri)
                            )
                            customFileUri = android.provider.DocumentsContract.createDocument(
                                contentResolver,
                                parentUri,
                                mimeType,
                                "${prefix}${System.currentTimeMillis()}$ext"
                            )
                        } catch (e: Exception) {
                            Log.e(TAG, "Failed to create SAF file: ${e.message}, falling back to default", e)
                        }
                    }
                    
                    val outputStream = if (customFileUri != null) {
                        contentResolver.openOutputStream(customFileUri!!)
                    } else {
                        // Default fallback
                        val defaultDir = if (isAudioOnly) Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC) else Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                        val outputDir = File(defaultDir, "NoelVideoEditor")
                        if (!outputDir.exists()) outputDir.mkdirs()
                        val file = File(outputDir, "${prefix}${System.currentTimeMillis()}$ext")
                        outputFile = file
                        java.io.FileOutputStream(file)
                    }
                    
                    val input = java.io.FileInputStream(sourceFile)
                    val buffer = ByteArray(8192)
                    var bytesRead: Int
                    var totalBytesRead = 0L
                    
                    var lastProgressUpdate = System.currentTimeMillis()
                    
                    input.use { i ->
                        outputStream?.use { o ->
                            while (i.read(buffer).also { bytesRead = it } >= 0) {
                                if (!isActive) {
                                    throw kotlinx.coroutines.CancellationException("Export cancelled")
                                }
                                o.write(buffer, 0, bytesRead)
                                totalBytesRead += bytesRead
                                
                                val now = System.currentTimeMillis()
                                if (now - lastProgressUpdate > 100) { // Update UI at most every 100ms
                                    val progress = ((totalBytesRead.toFloat() / totalSize) * 100).toInt()
                                    withContext(kotlinx.coroutines.Dispatchers.Main) {
                                        viewModel.updateExportProgress(progress)
                                    }
                                    lastProgressUpdate = now
                                }
                            }
                        }
                    }
                    
                    withContext(kotlinx.coroutines.Dispatchers.Main) {
                        viewModel.updateExportProgress(100)
                        viewModel.finishExport()
                        val displayPath = if (customFileUri != null) {
                            "Custom Folder"
                        } else {
                            outputFile?.absolutePath ?: "Downloads/NoelVideoEditor"
                        }
                        Toast.makeText(
                            this@VideoEditingActivity,
                            "Video exported: $displayPath",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                outputFile?.let { if (it.exists()) it.delete() }
                customFileUri?.let {
                    try {
                        android.provider.DocumentsContract.deleteDocument(contentResolver, it)
                    } catch (ex: Exception) {
                        Log.w(TAG, "Failed to delete cancelled custom file: ${ex.message}")
                    }
                }
                withContext(kotlinx.coroutines.Dispatchers.Main) {
                    viewModel.exportError("Export cancelled")
                    Toast.makeText(this@VideoEditingActivity, R.string.toast_export_cancelled, Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                outputFile?.let { if (it.exists()) it.delete() }
                customFileUri?.let {
                    try {
                        android.provider.DocumentsContract.deleteDocument(contentResolver, it)
                    } catch (ex: Exception) {
                        Log.w(TAG, "Failed to delete failed custom file: ${ex.message}")
                    }
                }
                withContext(kotlinx.coroutines.Dispatchers.Main) {
                    viewModel.exportError(e.message ?: "Export failed")
                }
            }
        }
    }

    private fun cancelExport() {
        exportDelegate.cancelExport()
    }

    private fun setupExoPlayer() {
        val projectUri = intent.getParcelableExtra<Uri>("PROJECT_URI")
        if (projectUri != null) {
            try {
                contentResolver.takePersistableUriPermission(
                    projectUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (e: Exception) {
                Log.d(TAG, "Could not take persistable URI permission for projectUri: ${e.message}")
            }

            try {
                contentResolver.openInputStream(projectUri)?.use { inputStream ->
                    val editRecipe = inputStream.bufferedReader().use { reader ->
                        com.antoniopennino.thecut.utils.ProjectSerializer.deserialize(reader)
                    }
                    val project = editRecipe.toVideoProject()
                    val recovering = projectUri == Uri.fromFile(restoredFile)
                    if (recovering) {
                        savedTarget = runCatching {
                            org.json.JSONObject(String(recoveryFile.readFully())).optString("target")
                                .takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
                        }.getOrNull()
                    } else if (documentName(projectUri).endsWith(".nglv",true)) savedTarget = projectUri
                    viewModel.loadProject(project)
                    if (recovering) viewModel.markHasUnsavedEdits()
                    videoUri = project.sourceUri
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load project", e)
                Toast.makeText(this, R.string.str_toast_load_project_failed, Toast.LENGTH_SHORT).show()
            }
        } else {
            videoUri = intent.getParcelableExtra("VIDEO_URI")
        }

        if (videoUri != null && videoUri?.scheme == "content") {
            try {
                contentResolver.takePersistableUriPermission(videoUri!!, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: Exception) {
                Log.d(TAG, "Could not take persistable URI permission for videoUri: ${e.message}")
            }
        }
        
        if (videoUri != null) {
            player = ExoPlayer.Builder(this).build()
            playerView.player = player
            showLoading("Loading...")

            player.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_ENDED) {
                        // Reset UI components when video reaches the end
                        val btnPlayPause = findViewById<ImageButton>(R.id.btnPlayPause)
                        btnPlayPause.setImageResource(R.drawable.ic_play_24)
                        isProgrammaticScroll = true
                        timelineHorizontalScroll.scrollTo((getTotalSequenceDuration() * pixelsPerMs).toInt(), 0)
                        isProgrammaticScroll = false

                        // OPTIONAL: If you want the seeker to jump back to 0 immediately
                        // once it finishes, uncomment the next lines:
                        // player.seekTo(0)
                        // customVideoSeeker.setSeekPosition(0f)

                        stopProgressUpdater()
                        if (isShowingPreview) dismissPreview()
                    }
                    if (state == Player.STATE_READY) {
                        isVideoLoaded = true
                        pendingProjectRatio?.let { ratio ->
                            pendingProjectRatio = null
                            val bounds = getPresetCropBounds(ratio)
                            viewModel.addCropOperation(ratio, bounds.left, bounds.top, bounds.width(), bounds.height())
                        }
                        viewModel.project.value?.let { updateFrameInfo(it) }
                        val totalDuration = getTotalSequenceDuration()
                        customVideoSeeker.setVideoDuration(totalDuration)
                        timeRulerView.setVideoDuration(getEditingTimelineDuration())
                        updateDurationDisplay(getGlobalPosition().toInt(), totalDuration.toInt())
                        
                        if (!isInitialFitDone && totalDuration > 0L) {
                            timelineHorizontalScroll.post {
                                val scrollWidth = timelineHorizontalScroll.width.toFloat()
                                if (scrollWidth > 0) {
                                    val safeDuration = totalDuration
                                    val newPixelsPerMs = (scrollWidth - 32.dpToPx()) / safeDuration
                                    val density = resources.displayMetrics.density
                                    pixelsPerMs = newPixelsPerMs.coerceIn(0.001f * density, 2.0f * density)
                                    viewModel.project.value?.let { renderTracks(it) }
                                    isInitialFitDone = true
                                }
                            }
                        }

                        // We no longer rely on dynamic ExoPlayer video size for overlays.
                        // Overlays will be sized to match the canvasContainer, which reflects the final output canvas.
                        updateUIInteractionState()
                    }
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    syncTimelineAudio()
                    if (isPlaying) {
                        startProgressUpdater()
                    } else {
                        stopProgressUpdater()
                    }
                }

                override fun onVideoSizeChanged(videoSize: com.google.android.exoplayer2.video.VideoSize) {
                    viewModel.project.value?.let { updateFrameInfo(it) }
                    // Do nothing here for overlays because ExoPlayer's surface changes size dynamically when clips 
                    // have different aspect ratios, but we want our overlays to stick to the primary video's canvas.
                }

                override fun onRenderedFirstFrame() {
                    revealDecodedCut()
                }

                override fun onPositionDiscontinuity(reason: Int) {
                    if (isVideoLoaded) {
                        if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                            protectMirrorCut(player.currentMediaItemIndex)
                        }
                        syncUiWithPlayer()
                    }
                }

                override fun onPlayerError(error: com.google.android.exoplayer2.PlaybackException) {
                    super.onPlayerError(error)
                    Log.e(TAG, "ExoPlayer Error: ${error.message}", error)
                    showError("Unsupported video format or corrupted file.")
                    isImportLoading = false
                    isVideoLoaded = true // Prevent UI loop from showing loading screen again
                    loadingScreen.visibility = View.GONE
                    
                    // Exit the editing activity since the main video cannot be played
                    finish()
                }
            })

            if (projectUri == null) {
                val displayName = videoUri!!.lastPathSegment ?: "video"
                viewModel.initializeProject(videoUri!!, displayName)
                if (intent.hasExtra("NEW_FPS")) {
                    viewModel.setExportSettings(intent.getIntExtra("NEW_HEIGHT", 720), intent.getIntExtra("NEW_FPS", 30), false)
                    pendingProjectRatio = intent.getStringExtra("NEW_RATIO")?.takeIf { it in EditOperation.Crop.presets }
                }
            }
            val tail = intent.getStringArrayListExtra("SEQUENCE_TAIL").orEmpty().map { Uri.parse(it) }
            intent.removeExtra("SEQUENCE_TAIL")
            initializeVideoData(tail)
        }
    }

    private fun startProgressUpdater() {
        customVideoSeeker.removeCallbacks(updateSeekerRunnable)
        customVideoSeeker.post(updateSeekerRunnable)
    }

    private fun stopProgressUpdater() {
        customVideoSeeker.removeCallbacks(updateSeekerRunnable)
    }

    private fun getSequenceItems(): List<com.antoniopennino.thecut.models.EditOperation.MergeItem> {
        countWork("lecturasSecuencia")
        val items = mutableListOf<com.antoniopennino.thecut.models.EditOperation.MergeItem>()
        if (!::tempInputFile.isInitialized) return items
        
        val sourceUri = android.net.Uri.fromFile(tempInputFile)
        val sourceDuration = if (originalMainVideoDurationMs > 0L) {
            originalMainVideoDurationMs
        } else {
            try {
                val r = android.media.MediaMetadataRetriever()
                try {
                    r.setDataSource(tempInputFile.absolutePath)
                    val duration = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0L
                    originalMainVideoDurationMs = duration
                    duration
                } finally {
                    r.release()
                }
            } catch (e: Exception) { 0L }
        }

        val trimOp = viewModel.project.value?.operations?.filterIsInstance<com.antoniopennino.thecut.models.EditOperation.Trim>()?.lastOrNull()
        val sTrimStart = trimOp?.startMs ?: 0L
        val sTrimEnd = trimOp?.endMs ?: sourceDuration
        val speedOp = viewModel.project.value?.operations?.filterIsInstance<com.antoniopennino.thecut.models.EditOperation.SpeedMain>()?.lastOrNull()
        val speed = speedOp?.speed ?: 1.0f
        val reverseOp = viewModel.project.value?.operations?.filterIsInstance<com.antoniopennino.thecut.models.EditOperation.ReverseMain>()?.lastOrNull()
        val isReversed = reverseOp?.isReversed ?: false
        val proxyUri = reverseOp?.takeIf { it.isReversed }?.proxyUri ?: speedOp?.proxyUri
        val mirrorOp = viewModel.project.value?.operations?.filterIsInstance<com.antoniopennino.thecut.models.EditOperation.MirrorMain>()?.lastOrNull()
        val isMirrored = mirrorOp?.isMirrored ?: false
        val maskMainOp = viewModel.project.value?.operations?.filterIsInstance<com.antoniopennino.thecut.models.EditOperation.MaskMain>()?.lastOrNull()
        val maskConfig = maskMainOp?.maskConfig ?: com.antoniopennino.thecut.models.EditOperation.MaskConfig()

        val isMainImg = isImageUri(sourceUri) || (::tempInputFile.isInitialized && isImageUri(Uri.fromFile(tempInputFile)))
        items.add(com.antoniopennino.thecut.models.EditOperation.MergeItem(
            uri = sourceUri,
            durationMs = sourceDuration,
            trimStartMs = sTrimStart,
            trimEndMs = sTrimEnd,
            speed = speed,
            isReversed = isReversed,
            isMirrored = isMirrored,
            proxyUri = proxyUri,
            proxyOffsetMs = speedOp?.proxyOffsetMs ?: 0L,
            scrubProxyUri = viewModel.project.value?.scrubProxyUri,
            maskConfig = maskConfig,
            isImage = isMainImg
        ))
        
        val mergeOp = viewModel.project.value?.operations?.filterIsInstance<com.antoniopennino.thecut.models.EditOperation.Merge>()?.firstOrNull()
        if (mergeOp != null) {
            items.addAll(mergeOp.items)
        }
        return items
    }

    private fun getGlobalPosition(): Long {
        if (!::player.isInitialized) return 0L
        val index = player.currentMediaItemIndex
        var pos = 0L
        for (i in 0 until minOf(index, chunkDurationsMs.size)) {
            pos += chunkDurationsMs[i]
        }
        return pos + player.currentPosition.coerceIn(0L,chunkDurationsMs.getOrNull(index) ?: Long.MAX_VALUE)
    }

    private fun getVideoSequenceDuration(): Long =
        getSequenceItems().sumOf { it.trimmedDurationMs }

    private fun getTotalSequenceDuration(): Long {
        val videoEnd = getVideoSequenceDuration()
        val audioEnd = viewModel.project.value?.operations
            ?.filterIsInstance<EditOperation.AddBackgroundAudio>()
            ?.maxOfOrNull { it.endTimeMs ?: videoEnd } ?: 0L
        return maxOf(videoEnd, audioEnd)
    }

    // Reserve space after the actual project end for extending clips.
    private fun getEditingTimelineDuration(): Long {
        val total = getTotalSequenceDuration()
        val hasAudio = viewModel.project.value?.operations?.any { it is EditOperation.AddBackgroundAudio } == true
        return if (hasAudio) total + 30_000L else total
    }

    private var previewVisualKey: String? = null
    private var lastAppliedFilterName: String? = null
    private var lastAppliedAdjust: com.antoniopennino.thecut.models.EditOperation.Adjust? = null

    private fun applyColorFilterToPlayer(filterName: String) {
        val idx = selectedVideoIndex ?: 0
        val activeAdjust = viewModel.project.value?.operations?.filterIsInstance<com.antoniopennino.thecut.models.EditOperation.Adjust>()
            ?.find { it.index == idx }
        applyColorFilterAndAdjustToPlayer(filterName, activeAdjust)
    }

    private fun applyColorFilterAndAdjustToPlayer(
        filterName: String,
        adjust: com.antoniopennino.thecut.models.EditOperation.Adjust?
    ) {
        if (lastAppliedFilterName == filterName && lastAppliedAdjust == adjust) return
        lastAppliedFilterName = filterName
        lastAppliedAdjust = adjust

        val filterMatrix = when (filterName.lowercase()) {
            "vintage" -> floatArrayOf(
                0.393f, 0.769f, 0.189f, 0f, 0f,
                0.349f, 0.686f, 0.168f, 0f, 0f,
                0.272f, 0.534f, 0.131f, 0f, 0f,
                0f,     0f,     0f,     1f, 0f
            )
            "warm" -> floatArrayOf(
                1.1f, 0f, 0f, 0f, 10f,
                0f, 1.0f, 0f, 0f, 5f,
                0f, 0f, 0.9f, 0f, -10f,
                0f, 0f, 0f, 1f, 0f
            )
            "cool" -> floatArrayOf(
                0.9f, 0f, 0f, 0f, -10f,
                0f, 1.0f, 0f, 0f, 0f,
                0f, 0f, 1.2f, 0f, 15f,
                0f, 0f, 0f, 1f, 0f
            )
            "contrast" -> floatArrayOf(
                1.4f, 0f, 0f, 0f, -50f,
                0f, 1.4f, 0f, 0f, -50f,
                0f, 0f, 1.4f, 0f, -50f,
                0f, 0f, 0f, 1f, 0f
            )
            "monochrome" -> floatArrayOf(
                0.33f, 0.59f, 0.11f, 0f, 0f,
                0.33f, 0.59f, 0.11f, 0f, 0f,
                0.33f, 0.59f, 0.11f, 0f, 0f,
                0f,    0f,    0f,    1f, 0f
            )
            "vignette" -> floatArrayOf(
                0.8f, 0f, 0f, 0f, 0f,
                0f, 0.8f, 0f, 0f, 0f,
                0f, 0f, 0.8f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )
            "negative" -> floatArrayOf(
                -1f, 0f, 0f, 0f, 255f,
                0f, -1f, 0f, 0f, 255f,
                0f, 0f, -1f, 0f, 255f,
                0f, 0f, 0f, 1f, 0f
            )
            "crossprocess" -> floatArrayOf(
                1.2f, 0f, 0f, 0f, 0f,
                0f, 1.0f, 0f, 0f, 10f,
                0f, 0f, 1.4f, 0f, -20f,
                0f, 0f, 0f, 1f, 0f
            )
            else -> null
        }

        val baseMatrix = if (filterMatrix != null) {
            android.graphics.ColorMatrix(filterMatrix)
        } else {
            android.graphics.ColorMatrix()
        }

        if (adjust != null && !adjust.isDefault()) {
            if (adjust.saturation != 0) {
                val satFactor = 1.0f + (adjust.saturation / 100f)
                val satMatrix = android.graphics.ColorMatrix()
                satMatrix.setSaturation(satFactor)
                baseMatrix.postConcat(satMatrix)
            }
            if (adjust.contrast != 0) {
                val scale = 1.0f + (adjust.contrast / 100f)
                val translate = 127.5f * (1.0f - scale)
                val contrastMatrix = android.graphics.ColorMatrix(floatArrayOf(
                    scale, 0f, 0f, 0f, translate,
                    0f, scale, 0f, 0f, translate,
                    0f, 0f, scale, 0f, translate,
                    0f, 0f, 0f, 1f, 0f
                ))
                baseMatrix.postConcat(contrastMatrix)
            }
            if (adjust.brightness != 0) {
                val bOffset = (adjust.brightness / 100f) * 255f
                val brightMatrix = android.graphics.ColorMatrix(floatArrayOf(
                    1f, 0f, 0f, 0f, bOffset,
                    0f, 1f, 0f, 0f, bOffset,
                    0f, 0f, 1f, 0f, bOffset,
                    0f, 0f, 0f, 1f, 0f
                ))
                baseMatrix.postConcat(brightMatrix)
            }
            if (adjust.exposure != 0) {
                val ev = (adjust.exposure / 100f) * 3.0f
                val scale = Math.pow(2.0, ev.toDouble()).toFloat()
                val expMatrix = android.graphics.ColorMatrix(floatArrayOf(
                    scale, 0f, 0f, 0f, 0f,
                    0f, scale, 0f, 0f, 0f,
                    0f, 0f, scale, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f
                ))
                baseMatrix.postConcat(expMatrix)
            }
            if (adjust.warmth != 0) {
                val rOffset = (adjust.warmth / 100f) * 30f
                val bOffset = -(adjust.warmth / 100f) * 30f
                val warmthMatrix = android.graphics.ColorMatrix(floatArrayOf(
                    1f, 0f, 0f, 0f, rOffset,
                    0f, 1f, 0f, 0f, rOffset / 2f,
                    0f, 0f, 1f, 0f, bOffset,
                    0f, 0f, 0f, 1f, 0f
                ))
                baseMatrix.postConcat(warmthMatrix)
            }
        }

        val hasAdjustments = (adjust != null && !adjust.isDefault())
        if (filterMatrix != null || hasAdjustments) {
            val paint = android.graphics.Paint()
            paint.colorFilter = android.graphics.ColorMatrixColorFilter(baseMatrix)
            playerView.setLayerType(View.LAYER_TYPE_HARDWARE, paint)
        } else {
            playerView.setLayerType(View.LAYER_TYPE_NONE, null)
        }
    }

    private fun syncUiWithPlayer() {
        val traceStart = if (tracingEditor) System.nanoTime() else 0L
        countWork("vista")
        val currentGlobalPos = getGlobalPosition()
        val totalDuration = getTotalSequenceDuration()

        if (totalDuration > 0) {
            updateDurationDisplay(currentGlobalPos.toInt(), totalDuration.toInt())
            
            if (player.isPlaying && !isUserScrollingTimeline && !isTrackDragging) {
                val targetScrollX = (currentGlobalPos * pixelsPerMs).toInt()
                isProgrammaticScroll = true
                timelineHorizontalScroll.scrollTo(targetScrollX, 0)
                isProgrammaticScroll = false
            }

            textOverlayView?.currentPositionMs = currentGlobalPos
            imageOverlayView?.currentPositionMs = currentGlobalPos
            styleTime = currentGlobalPos
            styleEnd = getVideoSequenceDuration()
            if (style.enabled || style.fadeIn > 0 || style.fadeOut > 0) styleOverlay?.invalidate()

            if (isKeyframeEditingMode) {
                updateDraggableOverlayFromKeyframes(currentGlobalPos)
            }

            // Apply color filter corresponding to the active clip
            val sequenceItems = getSequenceItems()
            var accumulatedStartMs = 0L
            var activeClipIndex = 0
            for ((index, item) in sequenceItems.withIndex()) {
                val start = accumulatedStartMs
                val end = accumulatedStartMs + item.trimmedDurationMs
                if (currentGlobalPos >= start && (currentGlobalPos < end || index == sequenceItems.lastIndex)) {
                    activeClipIndex = index
                    break
                }
                accumulatedStartMs += item.trimmedDurationMs
            }
            val activeFilterName = viewModel.project.value?.operations?.filterIsInstance<com.antoniopennino.thecut.models.EditOperation.ColorFilter>()
                ?.find { it.index == activeClipIndex }?.filterName ?: "none"
            val activeAdjust = viewModel.project.value?.operations?.filterIsInstance<com.antoniopennino.thecut.models.EditOperation.Adjust>()
                ?.find { it.index == activeClipIndex }
            applyColorFilterAndAdjustToPlayer(activeFilterName, activeAdjust)
            
            if (activeClipIndex >= 0 && activeClipIndex < sequenceItems.size) {
                val relTimeMs = currentGlobalPos - accumulatedStartMs
                val evaluatedMask = sequenceItems[activeClipIndex].maskConfig.evaluatedAt(relTimeMs)
                mainVideoMaskContainer?.maskConfig = evaluatedMask

                val activeItem = sequenceItems[activeClipIndex]
                val videoEnd = sequenceItems.sumOf { it.trimmedDurationMs }
                val afterVideo = totalDuration > videoEnd && currentGlobalPos >= videoEnd
                val isImage = activeItem.isImage || isImageUri(activeItem.uri)
                val sourceMs = activeItem.frameTime(relTimeMs)
                val framing = activeAdjust?.framing
                if (!adjustingFrame) previewFrame(if (afterVideo) null else framing?.at(sourceMs), isImage)
                showDiamond(framing?.points.orEmpty().any { kotlin.math.abs(it.ms-sourceMs) <= activeItem.frameTolerance() })
                val visualKey = if (afterVideo) "black" else if (isImage) "image:${activeItem.uri}" else "video"
                if (previewVisualKey != visualKey) {
                    previewVisualKey = visualKey
                    if (afterVideo) {
                        photoSequencePreviewImageView?.setImageDrawable(null)
                        photoSequencePreviewImageView?.setBackgroundColor(android.graphics.Color.BLACK)
                        photoSequencePreviewImageView?.visibility = View.VISIBLE
                        playerView.visibility = View.INVISIBLE
                    } else if (isImage) {
                        photoSequencePreviewImageView?.setBackgroundColor(android.graphics.Color.TRANSPARENT)
                        photoSequencePreviewImageView?.visibility = View.VISIBLE
                        playerView.visibility = View.INVISIBLE
                        photoSequencePreviewImageView?.setImageURI(activeItem.uri)
                    } else {
                        photoSequencePreviewImageView?.setBackgroundColor(android.graphics.Color.TRANSPARENT)
                        photoSequencePreviewImageView?.visibility = View.GONE
                        playerView.visibility = View.VISIBLE
                    }
                }
            }
            
            if (activeClipIndex != lastActiveClipIndexForBlur) {
                lastActiveClipIndexForBlur = activeClipIndex
                updateCanvasBackgroundPreview(activeClipIndex)
            }

            // The timeline can reach the exact end while the old window is still visible.
            val window = player.currentMediaItemIndex
            val surface = playerView.videoSurfaceView ?: findTextureView(playerView)
            if (surface != null && window in sequenceItems.indices) {
                if (window != displayedWindow) protectMirrorCut(window)
                surface.scaleX = if (mirrorForWindow(window)) -1f else 1f
                displayedWindow = window
                if (cutCover == null) {
                    displayedTimestamp = (surface as? android.view.TextureView)?.surfaceTexture?.timestamp
                }
            }

            // Real-time transition preview overlay update
            val transitionOps = viewModel.project.value?.operations?.filterIsInstance<com.antoniopennino.thecut.models.EditOperation.Transition>() ?: emptyList()
            var transitionActiveThisFrame = false

            if (transitionOps.isNotEmpty() && sequenceItems.size > 1) {
                var accumBoundaryMs = 0L
                for (i in 0 until sequenceItems.size - 1) {
                    accumBoundaryMs += sequenceItems[i].trimmedDurationMs
                    val transOp = transitionOps.find { it.index == i }
                    if (transOp != null && transOp.type.lowercase() != "none") {
                        val windowMs = 1000L
                        val halfWindow = windowMs / 2
                        val transStart = accumBoundaryMs - halfWindow
                        val transEnd = accumBoundaryMs + halfWindow

                        if (currentGlobalPos in transStart..transEnd) {
                            transitionActiveThisFrame = true
                            val prog = (currentGlobalPos - transStart).toFloat() / windowMs.toFloat()

                            if (activeTransitionIndex != i || cachedTransitionBitmap == null || cachedTransitionBitmap?.isRecycled == true) {
                                activeTransitionIndex = i
                                val textureView = findTextureView(playerView)
                                if (textureView != null && textureView.width > 0 && textureView.height > 0) {
                                    try {
                                        cachedTransitionBitmap = textureView.getBitmap(textureView.width / 2, textureView.height / 2)
                                    } catch (e: Exception) {
                                        cachedTransitionBitmap = null
                                    }
                                }
                            }

                            transitionPreviewOverlayView?.visibility = View.VISIBLE
                            transitionPreviewOverlayView?.updateTransition(transOp.type, prog, cachedTransitionBitmap)
                            break
                        }
                    }
                }
            }

            if (!transitionActiveThisFrame) {
                if (activeTransitionIndex != -1) {
                    activeTransitionIndex = -1

                    cachedTransitionBitmap = null
                    transitionPreviewOverlayView?.clearSnapshot()
                    transitionPreviewOverlayView?.visibility = View.GONE
                }
            }
        }
        if (traceStart != 0L) {
            val elapsedUs = (System.nanoTime() - traceStart) / 1000L
            countWork("vistaUs", elapsedUs)
            if (elapsedUs >= 16000L) countWork("vistaLentas")
        }
    }

    // A seek changes the player window before the decoder replaces the old texture.
    // Keep the outgoing picture at its original screen bounds during that interval.
    private var displayedWindow = -1
    private var displayedTimestamp: Long? = null

    private fun mirrorForWindow(index: Int): Boolean {
        val ops = viewModel.project.value?.operations ?: return false
        return if (index == 0) ops.any { it is EditOperation.MirrorMain && it.isMirrored }
        else ops.filterIsInstance<EditOperation.Merge>().firstOrNull()
            ?.items?.getOrNull(index - 1)?.isMirrored == true
    }

    private fun protectMirrorCut(index: Int) {
        if (displayedWindow < 0 || displayedWindow == index || cutCover != null) return
        val texture = findTextureView(playerView) ?: return
        if ((texture.scaleX < 0f) == mirrorForWindow(index)) return
        val oldStamp = displayedTimestamp ?: return
        // A new frame may already be visible when the player reports a window change.
        if (texture.surfaceTexture?.timestamp != oldStamp) return
        holdCutFrame(index)
        val cover = cutCover ?: return
        val generation = cutGeneration
        // Seamless decoder reuse may skip onRenderedFirstFrame. Watch the actual buffer.
        cover.postOnAnimation(object : Runnable {
            override fun run() {
                if (generation != cutGeneration || isDestroyed || cutCover !== cover) return
                if (texture.surfaceTexture?.timestamp != oldStamp) {
                    clearCutCover()
                } else {
                    cover.postOnAnimation(this)
                }
            }
        })
    }

    private var cutCover: ImageView? = null
    private var cutGeneration = 0
    private var cutWindow = -1
    private val releaseCut = Runnable { clearCutCover() }

    private fun clearCutCover() {
        val cover = cutCover ?: return
        cover.removeCallbacks(releaseCut)
        (cover.parent as? ViewGroup)?.removeView(cover)
        cover.setImageDrawable(null)
        cutCover = null
        displayedTimestamp = null
        cutWindow = -1
        cutGeneration++
    }

    private fun holdCutFrame(nextIndex: Int) {
        countWork("capturasCorte")
        val container = mainVideoMaskContainer ?: return
        val next = getSequenceItems().getOrNull(nextIndex)
        if (next == null || next.isImage || isImageUri(next.uri)) {
            clearCutCover()
            return
        }
        if (playerView.visibility != View.VISIBLE || container.width <= 0) return
        val texture = findTextureView(playerView) ?: return
        if (!texture.isAvailable || texture.width <= 0 || texture.height <= 0) return
        val cover = cutCover ?: run {
            val factor = minOf(1f, 960f / maxOf(texture.width,texture.height))
            val still = runCatching {
                texture.getBitmap((texture.width*factor).toInt().coerceAtLeast(1),
                    (texture.height*factor).toInt().coerceAtLeast(1))
            }.getOrNull() ?: return
            val bounds = android.graphics.RectF(0f,0f,texture.width.toFloat(),texture.height.toFloat())
            var child: View = texture
            while (child !== container) {
                val host = child.parent as? View ?: return
                child.matrix.mapRect(bounds)
                bounds.offset((child.left - host.scrollX).toFloat(), (child.top - host.scrollY).toFloat())
                child = host
            }
            ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_XY
                setImageBitmap(still)
                scaleX = if (texture.scaleX < 0f) -1f else 1f
                container.addView(this,container.indexOfChild(playerView)+1,
                    FrameLayout.LayoutParams(bounds.width().toInt(),bounds.height().toInt()).apply {
                        leftMargin = bounds.left.toInt()
                        topMargin = bounds.top.toInt()
                    })
                cutCover = this
            }
        }
        cutWindow = nextIndex
        cutGeneration++
        cover.removeCallbacks(releaseCut)
        cover.postDelayed(releaseCut, 1200L)
    }

    private fun revealDecodedCut() {
        val cover = cutCover ?: return
        val generation = cutGeneration
        cover.postOnAnimation {
            if (generation == cutGeneration && !isDestroyed && player.currentMediaItemIndex == cutWindow) {
                syncUiWithPlayer()
                cover.postOnAnimation { if (generation == cutGeneration) clearCutCover() }
            }
        }
    }

    private var lastSoughtGlobalPos = -1L
    private var lastSeekCallTimeMs = 0L
    private var pendingSeekRunnable: Runnable? = null

    private fun seekToGlobalPosition(globalPos: Long, force: Boolean = false) {
        countWork("solicitudesSalto")
        if (!::player.isInitialized) return
        if (!force && player.playWhenReady) player.pause()
        
        val clampedPosition = globalPos.coerceIn(0L, getTotalSequenceDuration().coerceAtLeast(0L))
        val currentTime = System.currentTimeMillis()
        if (!force && (currentTime - lastSeekCallTimeMs) < 60) {
            pendingSeekRunnable?.let { customVideoSeeker.removeCallbacks(it) }
            val runnable = Runnable {
                seekToGlobalPosition(globalPos, force = true)
            }
            pendingSeekRunnable = runnable
            customVideoSeeker.postDelayed(runnable, 60 - (currentTime - lastSeekCallTimeMs))
            return
        }
        
        pendingSeekRunnable?.let { customVideoSeeker.removeCallbacks(it) }
        lastSoughtGlobalPos = clampedPosition
        countWork("saltos")
        lastSeekCallTimeMs = currentTime

        var remainingPos = clampedPosition
        var index = 0
        while (index < chunkDurationsMs.size - 1 && remainingPos >= chunkDurationsMs[index]) {
            remainingPos -= chunkDurationsMs[index]
            index++
        }
        if (index < chunkDurationsMs.size) {
            if (player.currentMediaItemIndex != index || kotlin.math.abs(player.currentPosition - remainingPos) > 25L) {
                if (index != player.currentMediaItemIndex || cutCover != null) holdCutFrame(index)
                explicitAudioSeek = true
                player.seekTo(index, remainingPos)
                if (!player.playWhenReady) syncTimelineAudio()
            }
        } else if (chunkDurationsMs.isNotEmpty()) {
            val lastIndex = chunkDurationsMs.size - 1
            player.seekTo(lastIndex, chunkDurationsMs[lastIndex])
        }
        val totalDuration = getTotalSequenceDuration()
        updateDurationDisplay(clampedPosition.toInt(), totalDuration.toInt())
        textOverlayView?.currentPositionMs = clampedPosition
        imageOverlayView?.currentPositionMs = clampedPosition
        styleTime = clampedPosition
        styleEnd = getVideoSequenceDuration()
        if (style.enabled || style.fadeIn > 0 || style.fadeOut > 0) styleOverlay?.invalidate()

        if (isKeyframeEditingMode) {
            updateDraggableOverlayFromKeyframes(clampedPosition)
        }
    }

    // Update your existing Runnable to include the text display update
    private val updateSeekerRunnable = object : Runnable {
        override fun run() {
            if (::player.isInitialized && player.isPlaying) {
                syncTimelineAudio()
                syncUiWithPlayer()
                // 50ms (20fps) is a good balance for smooth seeker movement
                // without slamming the main thread
                customVideoSeeker.postDelayed(this, 50)
            }
        }
    }

    // A GIF is video-like media: keep its animation and original duration.
    private fun isAnimatedGifUri(uri: Uri): Boolean {
        val mime = try { contentResolver.getType(uri) } catch (_: Exception) { null }
        if (mime.equals("image/gif", ignoreCase = true)) return true
        if ((uri.lastPathSegment ?: "").endsWith(".gif", ignoreCase = true)) return true
        return try {
            contentResolver.openInputStream(uri)?.use { input ->
                val header = ByteArray(6)
                input.read(header) == 6 && String(header, Charsets.US_ASCII).startsWith("GIF8")
            } ?: false
        } catch (_: Exception) { false }
    }

    private suspend fun prepareGifForTimeline(uri: Uri, offset: Int, total: Int): Pair<Uri, Long> {
        countWork("conversionesGif")
        val duration = try {
            contentResolver.openInputStream(uri)?.use { input ->
                android.graphics.Movie.decodeStream(input)?.duration()?.toLong()
            }
        } catch (_: Exception) { null }
        val durationMs = duration?.takeIf { it > 0 } ?: 5000L
        // Keep the proxy in app files, so saved projects can reopen it after cache cleanup.
        val mediaDir = File(filesDir, "nglv_media").apply { mkdirs() }
        val output = File(mediaDir, "gif_${java.util.UUID.randomUUID()}.mp4")
        return when (val result = ffmpegEngine.generateVideoFromGif(uri, durationMs, output.absolutePath) { percent ->
            runOnUiThread {
                if (isImportLoading && !isFinishing) updateLoadingProgress((offset*100+percent)/total)
            }
        }) {
            is com.antoniopennino.thecut.services.FFmpegRenderEngine.RenderResult.Success ->
                Uri.fromFile(File(result.outputPath)) to durationMs
            is com.antoniopennino.thecut.services.FFmpegRenderEngine.RenderResult.Failure ->
                throw IllegalStateException("No se pudo convertir el GIF: ${result.error}")
            is com.antoniopennino.thecut.services.FFmpegRenderEngine.RenderResult.Cancelled ->
                throw kotlinx.coroutines.CancellationException("Importación cancelada")
        }
    }

    private fun isImageUri(uri: Uri): Boolean {
        val mimeType = try { contentResolver.getType(uri) } catch (e: Exception) { null }
        if (mimeType != null && mimeType.startsWith("image/")) {
            return true
        }
        val path = uri.path ?: uri.toString()
        val lower = path.lowercase()
        return lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") ||
               lower.endsWith(".webp") || lower.endsWith(".gif") || lower.endsWith(".bmp") ||
               lower.endsWith(".heic") || lower.endsWith(".heif")
    }

    private fun initializeVideoData(rest: List<Uri> = emptyList()) {
        lifecycleScope.launch {
            preparingBatch = rest.isNotEmpty()
            try {
                val originalUri = videoUri ?: return@launch
                if (preparingBatch) showLoading("Preparando archivo 1 de ${rest.size+1}…", initialPercent = 0)
                val targetUri = if (isAnimatedGifUri(originalUri)) {
                    if (!preparingBatch) showLoading("Preparando GIF animado…")
                    withContext(Dispatchers.IO) { prepareGifForTimeline(originalUri, 0, rest.size+1).first }
                } else if (originalUri.scheme == "content" && !isImageUri(originalUri)) {
                    withContext(Dispatchers.IO) {
                        copyContentUriToTempFile(originalUri,"main_video",".mp4")?.let { Uri.fromFile(it) }
                    } ?: originalUri
                } else originalUri
                if (targetUri != originalUri) viewModel.usePreparedMedia(originalUri,targetUri)
                val isImg = isImageUri(targetUri)

                if (isImg) {
                    val ext = if (targetUri.path?.endsWith(".png", true) == true) ".png" else ".jpg"
                    val cachedImageFile = if (targetUri.scheme == "file") File(requireNotNull(targetUri.path))
                        else withContext(Dispatchers.IO) { copyContentUriToTempFile(targetUri,"main_image",ext) }
                            ?: error("No se pudo conservar la imagen")
                    viewModel.usePreparedMedia(originalUri,Uri.fromFile(cachedImageFile))
                    tempInputFile = cachedImageFile
                    videoFileName = cachedImageFile.name
                    originalMainVideoDurationMs = 5000L

                    try {
                        val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        contentResolver.openInputStream(targetUri)?.use { input ->
                            android.graphics.BitmapFactory.decodeStream(input, null, options)
                        }
                        if (options.outWidth > 0 && options.outHeight > 0) {
                            primaryVideoAspectRatio = options.outWidth.toFloat() / options.outHeight.toFloat()
                        } else {
                            primaryVideoAspectRatio = 16f / 9f
                        }
                    } catch (e: Exception) {
                        primaryVideoAspectRatio = 16f / 9f
                    }

                    val hasTrim = viewModel.project.value?.operations?.any { it is com.antoniopennino.thecut.models.EditOperation.Trim } == true
                    if (!hasTrim) {
                        viewModel.updateMainVideoTrim(0L, 5000L)
                    }
                } else {
                    val videoFilePath = getFilePathFromUri(targetUri)
                    if (videoFilePath != null) {
                        tempInputFile = File(videoFilePath)
                        videoFileName = tempInputFile.name
                        var dur = 0L

                        try {
                            val r = android.media.MediaMetadataRetriever()
                            r.setDataSource(tempInputFile.absolutePath)
                            dur = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0L
                            originalMainVideoDurationMs = dur

                            val width = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toInt() ?: 1280
                            val height = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toInt() ?: 720
                            val rotation = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toInt() ?: 0

                            if (rotation == 90 || rotation == 270) {
                                primaryVideoAspectRatio = height.toFloat() / width.toFloat()
                            } else {
                                primaryVideoAspectRatio = width.toFloat() / height.toFloat()
                            }

                            r.release()
                        } catch (e: Exception) {
                            Log.e(TAG, "Error getting original duration: ${e.message}")
                            primaryVideoAspectRatio = 16f / 9f
                        }

                        if (dur <= 0L) {
                            originalMainVideoDurationMs = 5000L
                            val hasTrim = viewModel.project.value?.operations?.any { it is com.antoniopennino.thecut.models.EditOperation.Trim } == true
                            if (!hasTrim) {
                                viewModel.updateMainVideoTrim(0L, 5000L)
                            }
                        }

                        // Now load it into ExoPlayer
                        val mediaItem = com.google.android.exoplayer2.MediaItem.fromUri(Uri.fromFile(tempInputFile))
                        if (!preparingBatch) {
                            player.setMediaItem(mediaItem)
                            player.prepare()
                        }
                    } else {
                        showError("Could not process the selected video file.")
                        isImportLoading = false
                        isVideoLoaded = true
                        loadingScreen.visibility = View.GONE
                        finish()
                    }
                }
                if (!isFinishing && rest.isNotEmpty()) appendMedia(rest,1)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                showError("Error initializing video: ${e.message}")
                isImportLoading = false
                isVideoLoaded = true
                loadingScreen.visibility = View.GONE
                finish()
            } finally {
                finishMediaImport()
            }
        }
    }

    private val uriToFilePathCache = mutableMapOf<Uri, String>()

    private suspend fun getFilePathFromUri(uri: Uri): String? {
        if (uriToFilePathCache.containsKey(uri)) {
            val cached = uriToFilePathCache[uri]
            if (cached != null && File(cached).exists()) {
                return cached
            }
        }
        var filePath: String? = null
        when (uri.scheme) {
            "content" -> {
                // For content URIs, always copy to cache to avoid Scoped Storage issues
                filePath = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    try {
                        val tempFile = File(cacheDir, "imported_video_${System.currentTimeMillis()}.mp4")
                        val inputStream = contentResolver.openInputStream(uri)
                        if (inputStream == null) {
                            Log.e("PathError", "openInputStream returned null for URI: $uri")
                            return@withContext null
                        }
                        inputStream.use { input ->
                            tempFile.outputStream().use { output ->
                                input.copyTo(output)
                            }
                        }
                        if (tempFile.exists() && tempFile.length() > 0) {
                            tempFile.absolutePath
                        } else {
                            Log.e("PathError", "File copy failed or file is empty")
                            null
                        }
                    } catch (e: Exception) {
                        Log.e("PathError", "Failed to copy file from URI: ${e.message}")
                        null
                    }
                }
            }
            "file" -> filePath = uri.path
            else -> Log.e("PathError", "Unsupported URI scheme: ${uri.scheme}")
        }
        Log.d("PathInfo", "File path: $filePath")
        if (filePath != null) {
            uriToFilePathCache[uri] = filePath
        }
        return filePath
    }

    private fun renderTracks(project: VideoProject) {
        countWork("solicitudesPistas")
        if (!::sequenceTrackContainer.isInitialized) return
        pendingRenderRunnable?.let { sequenceTrackContainer.removeCallbacks(it) }
        val runnable = Runnable {
            performRenderTracks(project)
        }
        pendingRenderRunnable = runnable
        sequenceTrackContainer.postDelayed(runnable, 80L)
    }

    private fun startDragSession(view: View, index: Int, rawX: Float) {
        if (isDraggingSegment) return
        isDraggingSegment = true
        draggedIndex = index
        draggedView = view
        initialTouchX = rawX
        initialScrollX = timelineHorizontalScroll.scrollX

        timelineHorizontalScroll.requestDisallowInterceptTouchEvent(true)

        view.animate()
            .scaleX(1.05f)
            .scaleY(1.05f)
            .alpha(0.8f)
            .setDuration(100)
            .start()
        view.elevation = 20f * resources.displayMetrics.density

        segmentViews = activeSegmentViews.toMutableList()
        originalLefts.clear()
        for (i in 0 until segmentViews.size) {
            val lp = segmentViews[i].layoutParams as FrameLayout.LayoutParams
            originalLefts.add(lp.leftMargin)
        }
        currentDragOrder = (0 until segmentViews.size).toList()
    }

    private fun updateDragPosition(rawX: Float) {
        val draggedView = draggedView ?: return
        
        // Auto-scroll logic when dragging near screen edges
        val screenWidth = resources.displayMetrics.widthPixels
        val edgeThreshold = 100f * resources.displayMetrics.density
        if (rawX < edgeThreshold) {
            timelineHorizontalScroll.scrollBy(-15, 0)
        } else if (rawX > screenWidth - edgeThreshold) {
            timelineHorizontalScroll.scrollBy(15, 0)
        }
        
        val scrollDelta = timelineHorizontalScroll.scrollX - initialScrollX
        val dx = rawX - initialTouchX + scrollDelta
        draggedView.translationX = dx

        val draggedCenter = originalLefts[draggedIndex] + draggedView.width / 2f + dx
        val centers = List(segmentViews.size) { i ->
            if (i == draggedIndex) {
                draggedCenter
            } else {
                originalLefts[i] + segmentViews[i].width / 2f
            }
        }

        // The project source is stored separately from the appended clips.
        val newOrder = listOf(0) + (1 until segmentViews.size).sortedBy { centers[it] }
        if (newOrder != currentDragOrder) {
            currentDragOrder = newOrder
            var currentLeft = 0f
            for (index in newOrder) {
                val view = segmentViews[index]
                if (index == draggedIndex) {
                    currentLeft += view.width
                } else {
                    val targetTranslationX = currentLeft - originalLefts[index]
                    view.animate()
                        .translationX(targetTranslationX)
                        .setDuration(150)
                        .start()
                    currentLeft += view.width
                }
            }
        }
    }

    private fun endDragSession() {
        if (!isDraggingSegment) return
        isDraggingSegment = false
        val draggedView = draggedView ?: return

        timelineHorizontalScroll.requestDisallowInterceptTouchEvent(false)

        var targetLeft = 0f
        for (index in currentDragOrder) {
            if (index == draggedIndex) {
                break
            }
            targetLeft += segmentViews[index].width
        }
        val targetTranslationX = targetLeft - originalLefts[draggedIndex]

        draggedView.animate()
            .scaleX(1.0f)
            .scaleY(1.0f)
            .alpha(1.0f)
            .translationX(targetTranslationX)
            .setDuration(150)
            .withEndAction {
                draggedView.elevation = 0f
                val sequenceItems = getSequenceItems()
                val finalItems = currentDragOrder.map { sequenceItems[it] }

                for (view in segmentViews) {
                    view.translationX = 0f
                }

                val originalOrder = (0 until segmentViews.size).toList()
                if (currentDragOrder != originalOrder) {
                    selectedVideoIndex = selectedVideoIndex?.let { currentDragOrder.indexOf(it).takeIf { pos -> pos >= 0 } }
                    viewModel.updateSequenceOrder(finalItems.drop(1))
                } else {
                    viewModel.project.value?.let { renderTracks(it) }
                }

                this.draggedView = null
                draggedIndex = -1
            }
            .start()
    }

    private fun performRenderTracks(project: VideoProject) {
        val traceStart = if (tracingEditor) System.nanoTime() else 0L
        countWork("pistas")
        if (preparingBatch) return
        activeRenderJobs.forEach { it.cancel() }
        activeRenderJobs.clear()
        activeSegmentViews.clear()

        val sequenceItems = getSequenceItems()

        val totalSequenceDuration = getTotalSequenceDuration()
        if (totalSequenceDuration <= 0L) {
            updateTimelineAddButtonPosition()
            return
        }

        // Do not reset the player when only an overlay or audio parameter changes.
        val muteOps = project.operations.filterIsInstance<EditOperation.MuteClip>()
        val signature = 31 * (31 * sequenceItems.hashCode() + muteOps.hashCode()) + totalSequenceDuration.hashCode()
        if (sequenceSourceSignature != signature) {
            sequenceSourceSignature = signature
            rebuildPlayerSource(sequenceItems, totalSequenceDuration)
        }
        syncTimelineAudio()

        val editingDuration = getEditingTimelineDuration()
        timelineController.applyTimelineWidths(editingDuration)
        customVideoSeeker.setVideoDuration(totalSequenceDuration)

        renderSequenceTrack(project, sequenceItems)

        renderOverlayTracks(project, editingDuration)

        renderAudioTracks(project, editingDuration)

        timelineController.renderKeyframeTracks(project.operations, editingDuration)

        updateTimelineAddButtonPosition()
        if (traceStart != 0L) {
            val elapsedUs = (System.nanoTime() - traceStart) / 1000L
            countWork("pistasUs", elapsedUs)
            if (elapsedUs >= 16000L) countWork("pistasLentas")
        }
    }

    private var explicitAudioSeek = true
    private var audioCacheProject: VideoProject? = null
    private var continuousTracks = emptyList<EditOperation.AddBackgroundAudio>()

    // A split with no edit on either side should not start a second decoder.
    private fun playbackTracks(project: VideoProject): List<EditOperation.AddBackgroundAudio> {
        if (project === audioCacheProject) return continuousTracks
        val result = mutableListOf<EditOperation.AddBackgroundAudio>()
        for (op in project.operations.filterIsInstance<EditOperation.AddBackgroundAudio>().sortedBy { it.startTimeMs ?: 0L }) {
            val previous = result.indexOfLast { a ->
                a.audioUri == op.audioUri && a.endTimeMs == op.startTimeMs &&
                    a.internalEndMs == op.internalStartMs && a.volume == op.volume &&
                    a.fadeOutDurationMs == 0L && op.fadeInDurationMs == 0L &&
                    a.fadeInDurationMs <= (a.endTimeMs ?: 0L) - (a.startTimeMs ?: 0L)
            }
            if (previous < 0) result.add(op)
            else result[previous] = result[previous].copy(endTimeMs=op.endTimeMs,
                internalEndMs=op.internalEndMs,fadeOutDurationMs=op.fadeOutDurationMs)
        }
        continuousTracks = result
        audioCacheProject = project
        return result
    }

    private fun syncTimelineAudio() {
        countWork("sincronizacionesAudio")
        if (volumeBeforeNarration != null) return
        if (!::player.isInitialized || !::viewModel.isInitialized) return
        val ops = viewModel.project.value?.let { playbackTracks(it) }.orEmpty()
        val activeIds = ops.map { it.id }.toSet()
        val iterator = timelineAudioPlayers.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key !in activeIds || ops.none { it.id == entry.key && it.audioUri == entry.value.first }) {
                timelineAudioGain.remove(entry.key)?.second?.release()
                timelineAudioGainUnavailable.remove(entry.key)
                timelineAudioGainValue.remove(entry.key)
                entry.value.second.release()
                iterator.remove()
            }
        }
        val globalMs = getGlobalPosition()
        for (op in ops) {
            val audio = timelineAudioPlayers[op.id]?.second ?: try {
                val extractors = com.google.android.exoplayer2.extractor.DefaultExtractorsFactory()
                    .setMp3ExtractorFlags(com.google.android.exoplayer2.extractor.mp3.Mp3Extractor.FLAG_ENABLE_INDEX_SEEKING)
                val media = com.google.android.exoplayer2.source.ProgressiveMediaSource.Factory(
                    com.google.android.exoplayer2.upstream.DefaultDataSource.Factory(this),extractors)
                    .createMediaSource(MediaItem.fromUri(op.audioUri))
                ExoPlayer.Builder(this).build().also { p ->
                    p.setSeekParameters(com.google.android.exoplayer2.SeekParameters.EXACT)
                    p.setMediaSource(media,op.internalStartMs + (globalMs-(op.startTimeMs ?: 0L)).coerceAtLeast(0L))
                    p.prepare()
                    timelineAudioPlayers[op.id] = op.audioUri to p
                }
            } catch (e: Exception) {
                Log.e(TAG, "No se pudo preparar una pista de audio", e)
                continue
            }
            val start = op.startTimeMs ?: 0L
            val end = op.endTimeMs ?: getTotalSequenceDuration()
            val offset = globalMs - start
            val sourceMs = op.internalStartMs + offset
            val inRange = globalMs >= start && globalMs < end &&
                (op.internalEndMs <= 0L || sourceMs < op.internalEndMs)
            // Decoder changes between video windows do not change narration time.
            if (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING &&
                !isShowingPreview && !explicitAudioSeek && audio.isPlaying && inRange) {
                customVideoSeeker.postDelayed({
                    if (!isDestroyed && !player.isPlaying && timelineAudioPlayers[op.id]?.second === audio)
                        audio.pause()
                }, 180L)
                continue
            }
            if (isShowingPreview || !inRange || !player.isPlaying) {
                audio.pause()
                // Cue future clips before their boundary, including after rewinding.
                val cue = if (globalMs < start) op.internalStartMs else sourceMs
                if ((globalMs < start || inRange) && kotlin.math.abs(audio.currentPosition-cue) > 25L)
                    audio.seekTo(cue)
                continue
            }
            val errorMs = sourceMs-audio.currentPosition
            val correct = explicitAudioSeek || !audio.playWhenReady && kotlin.math.abs(errorMs) > 400L
            if (correct && kotlin.math.abs(errorMs) > 25L) audio.seekTo(sourceMs)
            // Ease minor clock drift back into sync without skipping words.
            val rate = if (correct || kotlin.math.abs(errorMs) < 35L) 1f
                else if (errorMs > 0L) 1.035f else 0.965f
            if (audio.playbackParameters.speed != rate) audio.setPlaybackSpeed(rate)
            val fadeIn = if (op.fadeInDurationMs > 0L)
                (offset.toFloat() / op.fadeInDurationMs).coerceIn(0f, 1f) else 1f
            val fadeOut = if (op.fadeOutDurationMs > 0L)
                ((end - globalMs).toFloat() / op.fadeOutDurationMs).coerceIn(0f, 1f) else 1f
            val session = audio.audioSessionId
            if (op.volume > 1f && session > 0 && timelineAudioGain[op.id]?.first != session &&
                op.id !in timelineAudioGainUnavailable) {
                timelineAudioGain.remove(op.id)?.second?.release()
                timelineAudioGainValue.remove(op.id)
                try {
                    val gain = android.media.audiofx.LoudnessEnhancer(session)
                    gain.enabled = true
                    timelineAudioGain[op.id] = session to gain
                } catch (e: Exception) {
                    timelineAudioGainUnavailable.add(op.id)
                    Log.w(TAG, "Amplificador no disponible", e)
                }
            }
            timelineAudioGain[op.id]?.second?.let { gain ->
                val mb = if (op.volume > 1f) (2000.0 * kotlin.math.log10(op.volume.toDouble())).toInt() else 0
                if (timelineAudioGainValue[op.id] != mb) {
                    try {
                        gain.setTargetGain(mb)
                        timelineAudioGainValue[op.id] = mb
                    } catch (e: Exception) { Log.w(TAG, "No se pudo ajustar el volumen", e) }
                }
            }
            audio.volume = if (player.volume == 0f) 0f else (op.volume.coerceAtMost(1f) * fadeIn * fadeOut).coerceIn(0f, 1f)
            audio.playWhenReady = true
        }
        if (player.isPlaying) explicitAudioSeek = false
    }

    private fun rebuildPlayerSource(sequenceItems: List<com.antoniopennino.thecut.models.EditOperation.MergeItem>, totalSequenceDuration: Long) {
        countWork("recargasReproductor")
        val mediaSourceFactory = com.google.android.exoplayer2.source.DefaultMediaSourceFactory(this)
        
        // MergingMediaSource exposes alternate audio tracks; ExoPlayer selects only one.
        // Background tracks are mixed by separate players in syncTimelineAudio().
        val exoAudioOps = emptyList<EditOperation.AddBackgroundAudio>()
        
        val boundaries = mutableSetOf<Long>()
        boundaries.add(0L)
        boundaries.add(totalSequenceDuration)
        
        var currentGlobalPosMs = 0L
        sequenceItems.forEach { item ->
            boundaries.add(currentGlobalPosMs)
            currentGlobalPosMs += item.trimmedDurationMs
            boundaries.add(currentGlobalPosMs)
        }
        
        exoAudioOps.forEach { op ->
            boundaries.add(op.startTimeMs ?: 0L)
            boundaries.add(op.endTimeMs ?: totalSequenceDuration)
        }
        
        val sortedBoundaries = boundaries.filter { it in 0..totalSequenceDuration }.sorted()
        val chunkedSources = mutableListOf<com.google.android.exoplayer2.source.MediaSource>()
        val newChunkDurations = mutableListOf<Long>()
        
        for (i in 0 until sortedBoundaries.size - 1) {
            val chunkStartMs = sortedBoundaries[i]
            val chunkEndMs = sortedBoundaries[i + 1]
            val chunkDurationMs = chunkEndMs - chunkStartMs
            if (chunkDurationMs <= 0L) continue
            
            var videoSourceForChunk: com.google.android.exoplayer2.source.MediaSource? = null
            var vGlobalMs = 0L
            for ((index, item) in sequenceItems.withIndex()) {
                val vStart = vGlobalMs
                val vEnd = vGlobalMs + item.trimmedDurationMs
                if (chunkStartMs >= vStart && chunkEndMs <= vEnd) {
                    val offsetInVideoMs = chunkStartMs - vStart
                    
                    val clipStartUs: Long
                    val videoUri: Uri
                    if (item.proxyUri != null) {
                        clipStartUs = (item.proxyOffsetMs + offsetInVideoMs) * 1000L
                        videoUri = item.proxyUri
                    } else if (item.scrubProxyUri != null) {
                        clipStartUs = (item.trimStartMs + offsetInVideoMs) * 1000L
                        videoUri = item.scrubProxyUri
                    } else {
                        clipStartUs = (item.trimStartMs + offsetInVideoMs) * 1000L
                        videoUri = item.uri
                    }
                    val clipEndUs = clipStartUs + (chunkDurationMs * 1000L)
                    
                    val videoMediaItem = com.google.android.exoplayer2.MediaItem.Builder()
                        .setUri(videoUri)
                        .build()
                    
                    val isClipMuted = viewModel.project.value?.operations?.filterIsInstance<com.antoniopennino.thecut.models.EditOperation.MuteClip>()
                        ?.find { it.index == index }?.isMuted ?: false

                    videoSourceForChunk = if (item.isImage || isImageUri(item.uri)) {
                        com.google.android.exoplayer2.source.SilenceMediaSource(chunkDurationMs * 1000L)
                    } else if (clipStartUs < clipEndUs) {
                        val baseVideoSource = mediaSourceFactory.createMediaSource(videoMediaItem)
                        val clippedSource = com.google.android.exoplayer2.source.ClippingMediaSource(
                            baseVideoSource, clipStartUs, clipEndUs, true, false, false
                        )
                        // Sparse GIF proxies can end before their declared last frame delay.
                        // Use the planned duration as the first (clock) source, even for old projects.
                        if (clipStartUs == 0L && item.uri.lastPathSegment?.startsWith("gif_") == true &&
                            item.uri.path?.contains("/nglv_media/") == true) {
                            val videoOnly = com.google.android.exoplayer2.source.FilteringMediaSource(
                                clippedSource, com.google.android.exoplayer2.C.TRACK_TYPE_VIDEO)
                            com.google.android.exoplayer2.source.MergingMediaSource(
                                true, false,
                                com.google.android.exoplayer2.source.SilenceMediaSource(chunkDurationMs * 1000L),
                                videoOnly
                            )
                        } else if (isClipMuted) {
                            com.google.android.exoplayer2.source.FilteringMediaSource(
                                clippedSource,
                                com.google.android.exoplayer2.C.TRACK_TYPE_VIDEO
                            )
                        } else {
                            clippedSource
                        }
                    } else {
                        com.google.android.exoplayer2.source.SilenceMediaSource(chunkDurationMs * 1000L)
                    }
                    break
                }
                vGlobalMs += item.trimmedDurationMs
            }
            
            if (videoSourceForChunk == null) {
                videoSourceForChunk = com.google.android.exoplayer2.source.SilenceMediaSource(chunkDurationMs * 1000L)
            }
            
            val chunkSourcesToMerge = mutableListOf<com.google.android.exoplayer2.source.MediaSource>(videoSourceForChunk)
            
            exoAudioOps.forEach { op ->
                val aStart = op.startTimeMs ?: 0L
                val aEnd = op.endTimeMs ?: totalSequenceDuration
                
                if (chunkStartMs >= aStart && chunkEndMs <= aEnd) {
                    val offsetInAudioMs = chunkStartMs - aStart
                    val clipStartUs = (op.internalStartMs + offsetInAudioMs) * 1000L
                    val clipEndUs = clipStartUs + (chunkDurationMs * 1000L)
                    
                    val actualAudioDurationUs = if (op.internalEndMs > 0) op.internalEndMs * 1000L else Long.MAX_VALUE
                    if (clipStartUs >= actualAudioDurationUs && actualAudioDurationUs != Long.MAX_VALUE) {
                        chunkSourcesToMerge.add(com.google.android.exoplayer2.source.SilenceMediaSource(chunkDurationMs * 1000L))
                    } else {
                        var safeClipEndUs = clipEndUs
                        if (actualAudioDurationUs != Long.MAX_VALUE && safeClipEndUs > actualAudioDurationUs) {
                            safeClipEndUs = actualAudioDurationUs
                        }
                        
                        if (clipStartUs < safeClipEndUs) {
                            val audioMediaItem = com.google.android.exoplayer2.MediaItem.Builder()
                                .setUri(op.audioUri)
                                .build()
                            val baseAudioSource = mediaSourceFactory.createMediaSource(audioMediaItem)
                            
                            try {
                                val audioSlice = com.google.android.exoplayer2.source.ClippingMediaSource(
                                    baseAudioSource, clipStartUs, safeClipEndUs, false, false, true
                                )
                                chunkSourcesToMerge.add(audioSlice)
                            } catch (e: Exception) {
                                chunkSourcesToMerge.add(com.google.android.exoplayer2.source.SilenceMediaSource(chunkDurationMs * 1000L))
                            }
                        } else {
                            chunkSourcesToMerge.add(com.google.android.exoplayer2.source.SilenceMediaSource(chunkDurationMs * 1000L))
                        }
                    }
                } else {
                    chunkSourcesToMerge.add(com.google.android.exoplayer2.source.SilenceMediaSource(chunkDurationMs * 1000L))
                }
            }
            
            val mergedChunk = if (chunkSourcesToMerge.size == 1) {
                chunkSourcesToMerge[0]
            } else {
                com.google.android.exoplayer2.source.MergingMediaSource(true, false, *chunkSourcesToMerge.toTypedArray())
            }
            chunkedSources.add(mergedChunk)
            newChunkDurations.add(chunkDurationMs)
        }
        
        val globalPos = getGlobalPosition()
        chunkDurationsMs = newChunkDurations
        val finalSource = com.google.android.exoplayer2.source.ConcatenatingMediaSource(*chunkedSources.toTypedArray())

        val wasPlaying = player.isPlaying
        
        player.setMediaSource(finalSource)
        player.prepare()
        
        seekToGlobalPosition(globalPos, force = true)
        if (wasPlaying) player.play()
    }

    private fun enableEdgeScroll(track: com.antoniopennino.thecut.customviews.TrackTrimView) {
        track.edgeViewport = timelineHorizontalScroll
        track.followEdge = { delta ->
            isProgrammaticScroll = true
            timelineHorizontalScroll.scrollBy(delta,0)
            isProgrammaticScroll = false
        }
        track.onDragStateChanged = { active ->
            isTrackDragging = active
            if (active && ::player.isInitialized) player.pause()
        }
        track.onTrimCancelled = { viewModel.project.value?.let { renderTracks(it) } }
    }

    private fun ensureTrimRoom(edgeMs: Long) {
        if (edgeMs*pixelsPerMs >= sequenceTrackContainer.width - 1) {
            val extra = (timelineHorizontalScroll.width / pixelsPerMs).toLong().coerceAtLeast(1000L)
            timelineController.applyTimelineWidths(edgeMs+extra)
        }
    }

    private fun renderSequenceTrack(project: VideoProject, sequenceItems: List<com.antoniopennino.thecut.models.EditOperation.MergeItem>) {
        // Render Sequence Track
        sequenceTrackContainer.clipChildren = false
        sequenceTrackContainer.clipToPadding = false
        sequenceTrackContainer.removeAllViews()
        var accumulatedStartMs = 0L
        val transitionViewsToLayout = mutableListOf<Pair<View, FrameLayout.LayoutParams>>()

        sequenceItems.forEachIndexed { index, item ->
            val segmentView = layoutInflater.inflate(R.layout.item_sequence_segment, sequenceTrackContainer, false) as FrameLayout
            segmentView.clipChildren = false
            segmentView.clipToPadding = false
            val segmentWidth = (item.trimmedDurationMs * pixelsPerMs).toInt()
            val segmentLeft = (accumulatedStartMs * pixelsPerMs).toInt()
            val params = FrameLayout.LayoutParams(segmentWidth, ViewGroup.LayoutParams.MATCH_PARENT).apply {
                leftMargin = segmentLeft
            }
            segmentView.layoutParams = params
            activeSegmentViews.add(segmentView)

            val isPhoto = item.isImage || isImageUri(item.uri)
            val effectiveMaxDur = if (isPhoto) maxOf(item.durationMs, maxOf(item.trimEndMs, 600000L)) else item.durationMs
            val stretchedMaxDurationMs = (effectiveMaxDur / item.speed).toLong()
            val stretchedDurationMs = (item.durationMs / item.speed).toLong()
            val stretchedTrimStartMs = (item.trimStartMs / item.speed).toLong()
            val stretchedTrimEndMs = (item.trimEndMs / item.speed).toLong()

            val rv = segmentView.findViewById<RecyclerView>(R.id.segmentFrameRecyclerView)
            val lm = LinearLayoutManager(this, RecyclerView.HORIZONTAL, false)
            rv.layoutManager = lm
            val frameSpanMs = if (isPhoto) stretchedMaxDurationMs else stretchedDurationMs
            val itemWidth = maxOf(1, ((frameSpanMs * pixelsPerMs) / 15).toInt())
            val adapter = FrameAdapter(emptyList(), itemWidth)
            rv.adapter = adapter
            
            // Align frames precisely with the trim bounds by offsetting the RecyclerView scroll
            rv.post {
                lm.scrollToPositionWithOffset(0, -(stretchedTrimStartMs * pixelsPerMs).toInt())
            }

            if (isPhoto) {
                lifecycleScope.launch(Dispatchers.IO) {
                    val bmp = try {
                        contentResolver.openInputStream(item.uri)?.use { input ->
                            android.graphics.BitmapFactory.decodeStream(input)
                        }
                    } catch (e: Exception) { null }
                    if (bmp != null) {
                        withContext(Dispatchers.Main) {
                            adapter.updateFrames(List(15) { bmp })
                        }
                    }
                }
            } else {
                val job = extractFramesForSegment(item.uri, item.durationMs, adapter)
                if (job != null) {
                    activeRenderJobs.add(job)
                    rv.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                        override fun onViewAttachedToWindow(v: View) {}
                        override fun onViewDetachedFromWindow(v: View) {
                            job.cancel()
                            activeRenderJobs.remove(job)
                        }
                    })
                }
            }

            val trackTrimView = segmentView.findViewById<com.antoniopennino.thecut.customviews.TrackTrimView>(R.id.segmentTrimTrack)
            trackTrimView.isMainVideoTrack = true
            trackTrimView.trackColor = android.graphics.Color.TRANSPARENT
            trackTrimView.maxDurationMs = stretchedMaxDurationMs
            trackTrimView.customMsPerPixel = 1.0f / pixelsPerMs
            trackTrimView.isSelectedTrack = (selectedVideoIndex == index)
            trackTrimView.isTrimEnabled = true
            enableEdgeScroll(trackTrimView)
            
            // Set the full untrimmed width on TrackTrimView and offset it
            val trackWidth = (stretchedMaxDurationMs * pixelsPerMs).toInt()
            trackTrimView.layoutParams = FrameLayout.LayoutParams(trackWidth, ViewGroup.LayoutParams.MATCH_PARENT).apply {
                leftMargin = -(stretchedTrimStartMs * pixelsPerMs).toInt()
            }
            
            trackTrimView.activeStartMs = stretchedTrimStartMs
            trackTrimView.activeEndMs = stretchedTrimEndMs
            trackTrimView.setRange(stretchedMaxDurationMs, stretchedTrimStartMs, stretchedTrimEndMs)
            
            // Selection highlight is drawn by TrackTrimView in the foreground
            segmentView.background = null
            
            if (!isPhoto && needsWaveform(item.uri)) {
                val viewRef = trackTrimView
                val waveJob = lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    val path = getFilePathFromUri(item.uri)
                    if (path != null) {
                        val amps = com.antoniopennino.thecut.utils.AudioWaveformExtractor.extractWaveform(this@VideoEditingActivity, path)
                        if (amps != null) {
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                viewRef.audioAmplitudes = amps
                                viewRef.isAudioTrack = true 
                                viewRef.invalidate()
                            }
                        }
                    }
                }
                activeRenderJobs.add(waveJob)
            }
            
            trackTrimView.onTrimAdjustingWithDelta = { startMs, endMs, deltaL, deltaR ->
                val sequence = getSequenceItems()
                val clipStart = sequence.take(index).sumOf { it.trimmedDurationMs }
                val leftShift = ((startMs-stretchedTrimStartMs)*pixelsPerMs).toInt()
                val newWidth = ((endMs-startMs)*pixelsPerMs).toInt().coerceAtLeast(1)
                // Keep the opposite handle still until the sequence closes up on release.
                segmentView.layoutParams = (segmentView.layoutParams as FrameLayout.LayoutParams).apply {
                    width = newWidth
                    leftMargin = segmentLeft + leftShift
                }
                trackTrimView.layoutParams = (trackTrimView.layoutParams as FrameLayout.LayoutParams).apply {
                    leftMargin = -(startMs*pixelsPerMs).toInt()
                }
                (rv.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(0, -(startMs*pixelsPerMs).toInt())
                if (deltaL != 0L || deltaR != 0L) {
                    val edge = if (deltaL != 0L) startMs else endMs-1
                    val offset = (edge-stretchedTrimStartMs).coerceIn(0L,(item.trimmedDurationMs-1).coerceAtLeast(0L))
                    seekToGlobalPosition(clipStart+offset)
                }
                var nextLeft = segmentLeft + leftShift + newWidth
                for (i in (index+1) until activeSegmentViews.size) {
                    val next = activeSegmentViews[i]
                    next.layoutParams = (next.layoutParams as FrameLayout.LayoutParams).apply {
                        leftMargin = nextLeft
                    }
                    nextLeft += next.layoutParams.width
                }
                ensureTrimRoom((nextLeft/pixelsPerMs).toLong())
            }

            trackTrimView.onTrimChanged = { startMs, endMs, _ ->
                val rawStart = (startMs * item.speed).toLong()
                val rawEnd = (endMs * item.speed).toLong()
                if (index == 0) {
                    viewModel.updateMainVideoTrim(rawStart, rawEnd)
                } else {
                    viewModel.updateMergeItemTrim(index - 1, rawStart, rawEnd)
                }
                viewModel.project.value?.let { renderTracks(it) }
            }

            trackTrimView.onTrackClicked = {
                if (selectedVideoIndex == index) {
                    selectedVideoIndex = null
                    exitVideoEditingMode()
                } else {
                    selectedVideoIndex = index
                    enterVideoEditingMode()
                }
                viewModel.project.value?.let { renderTracks(it) }
            }
            
            segmentView.setBounceClickListener {
                if (selectedVideoIndex == index) {
                    selectedVideoIndex = null
                    exitVideoEditingMode()
                } else {
                    selectedVideoIndex = index
                    enterVideoEditingMode()
                }
                viewModel.project.value?.let { renderTracks(it) }
            }

            trackTrimView.startReorder = { rawX -> startDragSession(segmentView, index, rawX) }
            trackTrimView.moveReorder = { rawX -> updateDragPosition(rawX) }
            trackTrimView.finishReorder = { cancelled ->
                if (cancelled) currentDragOrder = segmentViews.indices.toList()
                endDragSession()
            }
            


            if (index > 0) {
                val transitionView = layoutInflater.inflate(R.layout.item_transition_button, sequenceTrackContainer, false)
                val btnTransition = transitionView.findViewById<ImageView>(R.id.btnTransition)
                
                // Highlight if a transition is selected
                val transitionOp = project.operations.filterIsInstance<com.antoniopennino.thecut.models.EditOperation.Transition>().find { it.index == index - 1 }
                if (transitionOp != null && transitionOp.type != "none") {
                    btnTransition.setImageResource(R.drawable.ic_check_24) // Or some infinite icon
                    btnTransition.setColorFilter(android.graphics.Color.WHITE)
                    transitionView.background = null
                } else {
                    btnTransition.setImageResource(R.drawable.ic_add_24)
                }
                
                val transitionWidth = 22.dpToPx()
                val transParams = FrameLayout.LayoutParams(transitionWidth, transitionWidth).apply {
                    leftMargin = segmentLeft - transitionWidth / 2
                    gravity = android.view.Gravity.TOP
                }
                transitionViewsToLayout.add(Pair(transitionView, transParams))
                transitionView.setOnClickListener {
                    clipEffectsDelegate.showTransition(index - 1)
                }
            }

            project.operations.filterIsInstance<EditOperation.Adjust>().find { it.index == index }
                ?.framing?.points.orEmpty().filter { it.ms in item.trimStartMs..item.trimEndMs }.forEach { point ->
                    val size = (20*resources.displayMetrics.density).toInt()
                    val marker = TextView(this).apply {
                        text = "◆"
                        textSize = 18f
                        gravity = Gravity.CENTER
                        setTextColor(android.graphics.Color.WHITE)
                        setShadowLayer(5f,0f,1f,android.graphics.Color.BLACK)
                    }
                    segmentView.addView(marker, FrameLayout.LayoutParams(size,size,Gravity.CENTER_VERTICAL or Gravity.START).apply {
                        leftMargin = (((point.ms-item.trimStartMs)/item.speed)*pixelsPerMs).toInt()-size/2
                    })
                }
            sequenceTrackContainer.addView(segmentView)
            accumulatedStartMs += item.trimmedDurationMs
        }

        // Add transition buttons on top of segment views
        for ((view, params) in transitionViewsToLayout) {
            sequenceTrackContainer.addView(view, params)
        }
        
        if (activeRenderJobs.isNotEmpty()) {
            // Keep track if needed but don't block
        }
    }

    private fun renderOverlayTracks(project: VideoProject, totalSequenceDuration: Long) {
        // Combined Text and Image tracks (Overlays) in Z-order stack
        textTrackContainer.removeAllViews()
        imageTrackContainer.removeAllViews()
        imageTrackContainer.visibility = View.GONE

        val overlayOps = project.operations.filter { it is EditOperation.AddText || it is EditOperation.AddImageOverlay }
        if (overlayOps.isNotEmpty()) {
            textTrackContainer.visibility = View.VISIBLE
            // Reverse so that the top-most overlay is visually at the top of the timeline track stack
            for (op in overlayOps.reversed()) {
                val opId = when (op) {
                    is EditOperation.AddText -> op.id
                    is EditOperation.AddImageOverlay -> op.id
                    else -> ""
                }
                val trackView = com.antoniopennino.thecut.customviews.TrackTrimView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 48.dpToPx()).apply {
                        topMargin = 4.dpToPx()
                    }
                    isSelectedTrack = (opId == viewModel.selectedOperationId.value)
                    maxDurationMs = totalSequenceDuration
                    customMsPerPixel = 1.0f / pixelsPerMs
                    
                    onTrackClicked = {
                        if (viewModel.selectedOperationId.value == opId) {
                            viewModel.selectOperation(null)
                        } else {
                            viewModel.selectOperation(opId)
                        }
                    }
                    
                    onDragStateChanged = { isDragging ->
                        isTrackDragging = isDragging
                    }
                }

                if (op is EditOperation.AddText) {
                    trackView.apply {
                        trackColor = android.graphics.Color.parseColor("#E91E63") // Pink for text
                        trackLabel = op.text
                        trackIcon = androidx.core.content.ContextCompat.getDrawable(this@VideoEditingActivity, R.drawable.ic_text_24)
                        activeStartMs = op.startTimeMs ?: 0L
                        activeEndMs = op.endTimeMs ?: totalSequenceDuration
                        setRange(totalSequenceDuration, op.startTimeMs ?: 0L, op.endTimeMs ?: totalSequenceDuration)
                        onTrimChanged = { start, end, _ ->
                            viewModel.updateOperation(op.copy(startTimeMs = start, endTimeMs = end))
                        }
                        onTrimAdjustingWithDelta = { start, end, deltaStart, deltaEnd ->
                            if (deltaStart != 0L) {
                                seekToGlobalPosition(start)
                            } else if (deltaEnd != 0L) {
                                seekToGlobalPosition(end)
                            } else {
                                seekToGlobalPosition(start)
                            }
                        }
                        keyframes = (op.positionKeyframes.map { it.timeMs } + op.opacityKeyframes.map { it.timeMs }).distinct()
                    }
                } else if (op is EditOperation.AddImageOverlay) {
                    trackView.apply {
                        trackColor = android.graphics.Color.parseColor("#FF9800") // Orange for image
                        trackLabel = op.imageUri.lastPathSegment ?: "Image Overlay"
                        trackIcon = androidx.core.content.ContextCompat.getDrawable(this@VideoEditingActivity, R.drawable.ic_image_24)
                        activeStartMs = op.startTimeMs ?: 0L
                        activeEndMs = op.endTimeMs ?: totalSequenceDuration
                        val actualDuration = op.fileDurationMs ?: 3000L
                        val isImageOverlay = isImageUri(op.imageUri)
                        maxSelectionDurationMs = if (op.isLooping || isImageOverlay) null else actualDuration
                        setRange(totalSequenceDuration, op.startTimeMs ?: 0L, op.endTimeMs ?: totalSequenceDuration)
                        onTrimChanged = { start, end, _ ->
                            viewModel.updateOperation(op.copy(startTimeMs = start, endTimeMs = end))
                        }
                        onTrimAdjustingWithDelta = { start, end, deltaStart, deltaEnd ->
                            if (deltaStart != 0L) {
                                seekToGlobalPosition(start)
                            } else if (deltaEnd != 0L) {
                                seekToGlobalPosition(end)
                            } else {
                                seekToGlobalPosition(start)
                            }
                        }
                        
                        val viewRef = this
                        val imageJob = lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                            val path = getFilePathFromUri(op.imageUri)
                            if (path != null) {
                                try {
                                    val options = android.graphics.BitmapFactory.Options().apply { inSampleSize = 8 }
                                    val bitmap = android.graphics.BitmapFactory.decodeFile(path, options)
                                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                        viewRef.trackThumbnail = bitmap
                                        viewRef.invalidate()
                                    }
                                } catch (e: Exception) {}
                            }
                        }
                        activeRenderJobs.add(imageJob)
                        keyframes = (op.positionKeyframes.map { it.timeMs } + op.opacityKeyframes.map { it.timeMs } + op.speedKeyframes.map { it.timeMs }).distinct()
                    }
                }
                textTrackContainer.addView(trackView)
            }
        } else {
            textTrackContainer.visibility = View.GONE
        }
    }

    private fun renderAudioTracks(project: VideoProject, totalSequenceDuration: Long) {
        // Audio tracks
        audioClips.clear()
        audioTrackContainer.removeAllViews()
        val audioOps = project.operations.filterIsInstance<EditOperation.AddBackgroundAudio>()
        if (audioOps.isNotEmpty()) {
            audioTrackContainer.visibility = View.VISIBLE
            // Keep each view attached while it changes lanes during a drag.
            val surface = FrameLayout(this)
            audioTrackContainer.addView(surface, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            for (op in audioOps) {
                val trackView = com.antoniopennino.thecut.customviews.TrackTrimView(this).apply {
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 48.dpToPx()).apply {
                        topMargin = 4.dpToPx()
                    }
                    trackColor = android.graphics.Color.parseColor("#4CAF50") // Green for audio
                    trackLabel = op.audioUri.lastPathSegment ?: "Audio Track"
                    enableEdgeScroll(this)
                    isAudioTrack = true
                    isSelectedTrack = (op.id == viewModel.selectedOperationId.value)
                    trackIcon = androidx.core.content.ContextCompat.getDrawable(this@VideoEditingActivity, R.drawable.ic_audio_24)
                    onTrackPositionClicked = { timeMs ->
                        if (::player.isInitialized) player.pause()
                        viewModel.selectOperation(op.id)
                        isProgrammaticScroll = true
                        timelineHorizontalScroll.scrollTo((timeMs * pixelsPerMs).toInt(), 0)
                        isProgrammaticScroll = false
                        seekToGlobalPosition(timeMs, force = true)
                    }
                    maxDurationMs = totalSequenceDuration
                    val sourceLength = if (op.originalDurationMs > 0L) op.originalDurationMs else op.internalEndMs
                    minTrimStartMs = ((op.startTimeMs ?: 0L) - op.internalStartMs).coerceAtLeast(0L)
                    if (sourceLength > op.internalStartMs) {
                        maxTrimEndMs = (op.startTimeMs ?: 0L) + sourceLength - op.internalStartMs
                        maxDurationMs = maxOf(totalSequenceDuration,maxTrimEndMs ?: 0L)
                    }
                    activeStartMs = op.startTimeMs ?: 0L
                    activeEndMs = op.endTimeMs ?: totalSequenceDuration
                    customMsPerPixel = 1.0f / pixelsPerMs
                    beats = op.beats
                    internalStartMs = op.internalStartMs
                    setRange(totalSequenceDuration, op.startTimeMs ?: 0L, op.endTimeMs ?: totalSequenceDuration)
                    onTrimChanged = { start, end, target ->
                        val oldOp = viewModel.project.value?.operations?.find { 
                            (it as? com.antoniopennino.thecut.models.EditOperation.AddBackgroundAudio)?.id == op.id 
                        } as? com.antoniopennino.thecut.models.EditOperation.AddBackgroundAudio
                        if (oldOp != null) {
                            val oldStart = oldOp.startTimeMs ?: 0L
                            val left = target == com.antoniopennino.thecut.customviews.TrackTrimView.DragTarget.LEFT
                            val actualStart = if (left) maxOf(start, oldStart - oldOp.internalStartMs) else start
                            val internalStart = if (left) (oldOp.internalStartMs + actualStart - oldStart).coerceAtLeast(0L) else oldOp.internalStartMs
                            val sourceEnd = if (oldOp.originalDurationMs > 0L) oldOp.originalDurationMs
                                else if (oldOp.internalEndMs > 0L) oldOp.internalEndMs else Long.MAX_VALUE
                            val length = minOf((end - actualStart).coerceAtLeast(100L), (sourceEnd - internalStart).coerceAtLeast(0L))
                            if (length > 0L) viewModel.updateOperation(oldOp.copy(
                                startTimeMs = actualStart, endTimeMs = actualStart + length,
                                internalStartMs = internalStart, internalEndMs = internalStart + length
                            ))
                        }
                    }
                    onTrimCancelled = { packAudioRows() }
                    onTrimAdjustingWithDelta = { start, end, deltaStart, deltaEnd ->
                        packAudioRows()
                        if (deltaStart != 0L) {
                            seekToGlobalPosition(start)
                        } else if (deltaEnd != 0L) {
                            ensureTrimRoom(end)
                            seekToGlobalPosition(end)
                        }
                    }
                    onDragStateChanged = { isDragging ->
                        isTrackDragging = isDragging
                    }
                    
                    val viewRef = this
                    val waveJob = lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        val path = getFilePathFromUri(op.audioUri)
                        if (path != null) {
                            countWork("ondasAudio")
                            val amps = com.antoniopennino.thecut.utils.AudioWaveformExtractor.extractWaveform(this@VideoEditingActivity, path,
                                startMs = op.internalStartMs,
                                durationMs = (op.endTimeMs ?: totalSequenceDuration) - (op.startTimeMs ?: 0L))
                            if (amps != null) {
                                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                    viewRef.audioAmplitudes = amps
                                    viewRef.invalidate()
                                }
                            }
                        }
                    }
                    activeRenderJobs.add(waveJob)
                }
                audioClips.add(trackView)
                surface.addView(trackView)
            }
        } else {
            audioTrackContainer.visibility = View.GONE
        }
        packAudioRows()
    }

    private val audioClips = mutableListOf<com.antoniopennino.thecut.customviews.TrackTrimView>()
    private var audioRowCount = 0

    private fun packAudioRows() {
        val ends = mutableListOf<Long>()
        // Half-open intervals: a clip starting at the prior end fits on that row.
        for (clip in audioClips.sortedBy { it.startTimeMs }) {
            val free = ends.indexOfFirst { it <= clip.startTimeMs }
            val row = if (free < 0) ends.size else free
            if (free < 0) ends.add(clip.endTimeMs) else ends[row] = clip.endTimeMs
            val params = clip.layoutParams as FrameLayout.LayoutParams
            val top = 4.dpToPx() + row * (48.dpToPx() + 4.dpToPx())
            if (params.topMargin != top) {
                params.topMargin = top
                clip.layoutParams = params
            }
        }
        val previousRows = audioRowCount
        audioRowCount = ends.size
        sizeAudioTimeline()
        if (audioRowCount > previousRows && audioRowCount > 1) {
            audioTrackContainer.doOnNextLayout { rows ->
                val bottom = rows.bottom + 4.dpToPx()
                val viewport = timelineVerticalScroll
                if (bottom > viewport.scrollY + viewport.height) {
                    viewport.scrollTo(0, bottom - viewport.height)
                }
            }
        }
    }

    private fun sizeAudioTimeline() {
        if (isLandscapeMode || isTimelineExpanded || !::audioTrackContainer.isInitialized) return
        // Two rulers, video, and 48dp per audio row plus its 4dp gap.
        val extra = (audioRowCount - 1).coerceAtLeast(0)
        val limit = (resources.configuration.screenHeightDp * 0.43f).toInt().coerceAtLeast(175)
        val target = (175 + 52 * extra).coerceAtMost(limit).dpToPx()
        val params = timelineContainer.layoutParams
        if (params.height != target) {
            params.height = target
            timelineContainer.layoutParams = params
        }
    }

    private fun updateTimelineAddButtonPosition() {
        if (!::btnTimelineAdd.isInitialized) return
        val emptyStateVisible = findViewById<View>(R.id.emptyProjectState)?.visibility == View.VISIBLE
        if (emptyStateVisible) {
            btnTimelineAdd.visibility = View.GONE
            return
        }
        val rulerView = findViewById<View>(R.id.timeRulerView) ?: return
        val seqTrack = findViewById<View>(R.id.sequenceTrackContainer) ?: return
        val vScroll = findViewById<android.widget.ScrollView>(R.id.timelineVerticalScroll) ?: return

        val timelineWidth = timelineHorizontalScroll.width
        if (timelineWidth <= 0) return

        val halfWidth = timelineWidth / 2
        val totalDurationMs = getSequenceItems().sumOf { it.trimmedDurationMs }
        val totalTrackWidthPx = halfWidth + (totalDurationMs * pixelsPerMs).toInt()

        val scrollX = timelineHorizontalScroll.scrollX

        // Position the button 8dp to the right of the end of the last clip
        val snapX = totalTrackWidthPx - scrollX + 8.dpToPx()

        val btnWidth = btnTimelineAdd.width.takeIf { it > 0 } ?: 36.dpToPx()
        val rightMargin = 16.dpToPx()
        val maxBtnX = timelineWidth - btnWidth - rightMargin

        // The button floats at the right end of the screen, unless the end of the last clip scrolls into view,
        // in which case it snaps to the end of the clip (snapX).
        val btnX = Math.min(snapX.toFloat(), maxBtnX.toFloat())

        // If the button is scrolled off-screen to the left, hide it
        if (btnX + btnWidth < 0) {
            btnTimelineAdd.visibility = View.GONE
        } else {
            btnTimelineAdd.visibility = View.VISIBLE
            btnTimelineAdd.translationX = btnX
        }

        // Vertically center on the main video track (sequenceTrackContainer)
        // Taking into account the timeRulerView and vertical scroll of the tracks
        val rulerHeight = rulerView.height.takeIf { it > 0 } ?: 28.dpToPx()
        val seqTrackTop = seqTrack.top
        val seqTrackHeight = seqTrack.height.takeIf { it > 0 } ?: 64.dpToPx()
        val btnHeight = btnTimelineAdd.height.takeIf { it > 0 } ?: 36.dpToPx()

        val btnY = rulerHeight + seqTrackTop - vScroll.scrollY + (seqTrackHeight - btnHeight) / 2

        // Check if the button is within the visible bounds of the timeline container
        val visibleTop = rulerHeight
        val visibleBottom = timelineContainer.height
        val btnCenterY = btnY + btnHeight / 2
        if (btnCenterY < visibleTop || btnCenterY > visibleBottom) {
            btnTimelineAdd.visibility = View.GONE
        } else {
            btnTimelineAdd.translationY = btnY.toFloat()
        }
    }

    private fun showVideoSegmentTrimDialog(index: Int, item: com.antoniopennino.thecut.models.EditOperation.MergeItem) {
        if (isShowingPreview) dismissPreview()

        val bottomSheet = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val view = layoutInflater.inflate(R.layout.trim_bottom_sheet_dialog, null)
        bottomSheet.setContentView(view)

        val tvDurationDisplay = view.findViewById<TextView>(R.id.tvTrimDuration)
        val trimTrackView = view.findViewById<com.antoniopennino.thecut.customviews.TrackTrimView>(R.id.trimTrackView)
        val recyclerView = view.findViewById<RecyclerView>(R.id.trimRecyclerView)
        val btnDone = view.findViewById<Button>(R.id.btnDoneTrim)
        val btnClose = view.findViewById<ImageButton>(R.id.btnCloseTrimSheet)

        // Configure RecyclerView for 15 dynamic tiles
        recyclerView.layoutManager = LinearLayoutManager(this, RecyclerView.HORIZONTAL, false)
        val dialogRecyclerViewWidth = resources.displayMetrics.widthPixels - 80.dpToPx()
        val dialogItemWidth = maxOf(1, dialogRecyclerViewWidth / 15)
        val adapter = FrameAdapter(emptyList(), dialogItemWidth)
        recyclerView.adapter = adapter

        val isPhoto = item.isImage || isImageUri(item.uri)
        val maxDur = if (isPhoto) maxOf(item.durationMs, 600000L) else item.durationMs

        if (isPhoto) {
            lifecycleScope.launch(Dispatchers.IO) {
                val bmp = try {
                    contentResolver.openInputStream(item.uri)?.use { input ->
                        android.graphics.BitmapFactory.decodeStream(input)
                    }
                } catch (e: Exception) { null }
                if (bmp != null) {
                    withContext(Dispatchers.Main) {
                        adapter.updateFrames(List(15) { bmp })
                    }
                }
            }
        } else {
            val job = extractFramesForSegment(item.uri, item.durationMs, adapter)
            if (job != null) {
                activeRenderJobs.add(job)
                recyclerView.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) {}
                    override fun onViewDetachedFromWindow(v: View) {
                        job.cancel()
                        activeRenderJobs.remove(job)
                    }
                })
            }
        }

        // Configure custom TrackTrimView as the premium Range Slider
        trimTrackView.waitForHold = false
        trimTrackView.isMainVideoTrack = true
        trimTrackView.isTrimEnabled = true
        trimTrackView.trackColor = android.graphics.Color.TRANSPARENT
        trimTrackView.maxDurationMs = maxDur
        trimTrackView.customMsPerPixel = maxDur.toFloat() / dialogRecyclerViewWidth

        trimTrackView.activeStartMs = item.trimStartMs
        trimTrackView.activeEndMs = item.trimEndMs
        trimTrackView.setRange(maxDur, item.trimStartMs, item.trimEndMs)
        
        if (!isPhoto && needsWaveform(item.uri)) {
            val waveJob = lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val path = getFilePathFromUri(item.uri)
                if (path != null) {
                    val amps = com.antoniopennino.thecut.utils.AudioWaveformExtractor.extractWaveform(this@VideoEditingActivity, path)
                    if (amps != null) {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                            trimTrackView.audioAmplitudes = amps
                            trimTrackView.isAudioTrack = true
                            trimTrackView.invalidate()
                        }
                    }
                }
            }
            activeRenderJobs.add(waveJob)
        }

        var currentStart = item.trimStartMs
        var currentEnd = item.trimEndMs

        fun updateTimeText(start: Long, end: Long) {
            val duration = end - start
            tvDurationDisplay.text = "${formatDuration(start.toInt())} - ${formatDuration(end.toInt())} (${formatDuration(duration.toInt())})"
        }
        updateTimeText(item.trimStartMs, item.trimEndMs)

        trimTrackView.onTrimAdjustingWithDelta = { start, end, deltaL, deltaR ->
            currentStart = start
            currentEnd = end
            updateTimeText(start, end)

            val sequenceItems = getSequenceItems()
            val clipStartGlobal = sequenceItems.take(index).sumOf { it.trimmedDurationMs }
            if (deltaL != 0L) {
                seekToGlobalPosition(clipStartGlobal + start)
            } else if (deltaR != 0L) {
                seekToGlobalPosition(clipStartGlobal + end)
            }
        }

        trimTrackView.onTrimChanged = { start, end, _ ->
            currentStart = start
            currentEnd = end
            updateTimeText(start, end)
        }

        btnDone.setBounceClickListener {
            if (index == 0) {
                viewModel.updateMainVideoTrim(currentStart, currentEnd)
            } else {
                viewModel.updateMergeItemTrim(index - 1, currentStart, currentEnd)
            }
            bottomSheet.dismiss()
        }

        btnClose.setBounceClickListener {
            bottomSheet.dismiss()
        }

        bottomSheet.show()
    }

    private fun updateVideoMuteButtonState(toolbar: View, index: Int) {
        val isMuted = viewModel.project.value?.operations?.filterIsInstance<com.antoniopennino.thecut.models.EditOperation.MuteClip>()
            ?.find { it.index == index }?.isMuted ?: false
        
        val btnMute = toolbar.findViewById<ImageButton>(R.id.btnVideoMute)
        val tvMuteLabel = toolbar.findViewById<TextView>(R.id.tvVideoMuteLabel)
        
        if (isMuted) {
            btnMute?.setImageResource(R.drawable.ic_volume_off_24)
            tvMuteLabel?.text = getString(R.string.str_unmute)
        } else {
            btnMute?.setImageResource(R.drawable.ic_volume_up_24)
            tvMuteLabel?.text = getString(R.string.str_mute)
        }
    }

    private fun setupCustomSeeker() {
        customVideoSeeker.onSeekListener = { seekPosition ->
            // Dismiss preview when user manually seeks
            if (isShowingPreview) dismissPreview()

            val totalDuration = getTotalSequenceDuration()
            val newSeekTime = (totalDuration * seekPosition).toLong()
            if (newSeekTime >= 0 && newSeekTime <= totalDuration) {
                seekToGlobalPosition(newSeekTime)
                updateDurationDisplay(newSeekTime.toInt(), totalDuration.toInt())
                
                textOverlayView?.currentPositionMs = newSeekTime
                imageOverlayView?.currentPositionMs = newSeekTime
            } else {
                Log.d("SeekError", "Seek position out of bounds.")
            }
        }
    }

    private fun setupTrackInitializers() {
        // Nothing here anymore since sequence track is dynamic
    }

    // Inside VideoEditingActivity

    private fun extractFramesForSegment(uri: Uri, durationMs: Long, adapter: FrameAdapter): kotlinx.coroutines.Job? {
        if (durationMs <= 0) return null
        
        val cached = frameCache.get(uri)
        countWork(if (cached == null) "fallosCache" else "aciertosCache")
        if (cached != null) {
            adapter.updateFrames(cached)
            return null
        }

        return lifecycleScope.launch(Dispatchers.IO) {
            val lock = thumbnailLocks[uri.hashCode() and 15]
            lock.lock()
            try {
                frameCache.get(uri)?.let { frames ->
                    withContext(Dispatchers.Main) { adapter.updateFrames(frames) }
                    return@launch
                }
                frameExtractionSemaphore.acquire()
                try {
                    val retriever = MediaMetadataRetriever()
                    val tempFrames = mutableListOf<Bitmap>()
                    try {
                        val path = getFilePathFromUri(uri)
                        if (path != null) {
                            retriever.setDataSource(path)
                        } else {
                            retriever.setDataSource(this@VideoEditingActivity, uri)
                        }

                        countWork("extraccionesMiniaturas")
                        val frameCount = 15
                        val intervalUs = (durationMs * 1000) / frameCount

                        for (i in 0 until frameCount) {
                            if (!coroutineContext.isActive) break
                            val timeUs = i * intervalUs
                            val bitmap = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
                                retriever.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 200, 150)
                            } else {
                                retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                            }

                            bitmap?.let {
                                val finalBitmap = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) it else processBitmap(it)
                                tempFrames.add(finalBitmap)
                                withContext(Dispatchers.Main) { adapter.addFrame(finalBitmap) }
                            }
                        }

                        withContext(Dispatchers.Main) {
                            if (tempFrames.isNotEmpty()) {
                                frameCache.put(uri, tempFrames)
                            }
                        }
                    } finally { retriever.release() }
                } finally {
                    frameExtractionSemaphore.release()
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.e(TAG, "Miniaturas", e)
            } finally {
                lock.unlock()
            }
        }
    }

    // Helper to keep scaling logic clean and maintain aspect ratio
    private fun processBitmap(source: Bitmap): Bitmap {
        val aspectRatio = source.width.toFloat() / source.height.toFloat()
        val targetHeight = 150
        val targetWidth = (targetHeight * aspectRatio).toInt()
        return Bitmap.createScaledBitmap(source, targetWidth, targetHeight, true)
    }

    @SuppressLint("SetTextI18n")
    private fun updateDurationDisplay(current: Int, total: Int) {
        if (total <= 0) return
        tvDuration.text = "${formatDuration(current)} / ${formatDuration(total)}"
        if (::fullscreenController.isInitialized) {
            fullscreenController.updateDuration(current, total)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupPipAndExpandControls() {
        btnExpandTimeline.setBounceClickListener {
            toggleTimelineExpandedMode()
        }

        var pipInitialX = 0f
        var pipInitialY = 0f
        var touchStartX = 0f
        var touchStartY = 0f

        pipPlayerContainer.setOnTouchListener { view, event ->
            when (event.action) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    pipInitialX = view.x
                    pipInitialY = view.y
                    touchStartX = event.rawX
                    touchStartY = event.rawY
                    true
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - touchStartX
                    val dy = event.rawY - touchStartY
                    val parent = view.parent as? View ?: return@setOnTouchListener false
                    val maxW = (parent.width - view.width).toFloat()
                    val maxH = (parent.height - view.height).toFloat()
                    val newX = (pipInitialX + dx).coerceIn(0f, maxW)
                    val newY = (pipInitialY + dy).coerceIn(0f, maxH)
                    view.x = newX
                    view.y = newY
                    true
                }
                else -> false
            }
        }
    }

    private fun reparentCanvasContainer(targetContainer: ViewGroup) {
        val parent = canvasContainer.parent as? ViewGroup
        if (parent != targetContainer) {
            parent?.removeView(canvasContainer)
            targetContainer.addView(canvasContainer, 0, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }
        targetContainer.post {
            triggerCanvasLayoutUpdate()
        }
    }

    private fun triggerCanvasLayoutUpdate() {
        val cropOps = viewModel.project.value?.operations?.filterIsInstance<com.antoniopennino.thecut.models.EditOperation.Crop>()
        if (cropOps != null && cropOps.isNotEmpty() && cropEditingToolbar?.visibility != View.VISIBLE) {
            applyCropPreview(cropOps.last().aspectRatio)
        } else {
            resetCropPreview()
        }
    }

    private var isLandscapeMode: Boolean = false

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val isLandscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
        applyOrientationLayout(isLandscape)
    }

    private fun applyOrientationLayout(isLandscape: Boolean) {
        isLandscapeMode = isLandscape
        val portraitContainer = findViewById<LinearLayout>(R.id.portraitContainer) ?: return
        val landscapeContainer = findViewById<LinearLayout>(R.id.landscapeContainer) ?: return
        val landscapePlayerHolder = findViewById<FrameLayout>(R.id.landscapePlayerHolder) ?: return
        val landscapeTransportHolder = findViewById<FrameLayout>(R.id.landscapeTransportHolder) ?: return
        val landscapeTimelineHolder = findViewById<FrameLayout>(R.id.landscapeTimelineHolder) ?: return
        val landscapeToolbarsHolder = findViewById<FrameLayout>(R.id.landscapeToolbarsHolder) ?: return
        val landscapeLeftPane = findViewById<LinearLayout>(R.id.landscapeLeftPane)
        val landscapeRightPane = findViewById<LinearLayout>(R.id.landscapeRightPane)
        val transportControlsBar = findViewById<LinearLayout>(R.id.transportControlsBar) ?: return
        val toolbarsContainer = findViewById<FrameLayout>(R.id.toolbarsContainer) ?: return
        val seekerContainer = findViewById<LinearLayout>(R.id.seekerContainer) ?: return
        val topActionBar = findViewById<LinearLayout>(R.id.topActionBar)
        val timelineDivider = findViewById<View>(R.id.timelineDivider)
        val density = resources.displayMetrics.density

        if (isLandscape) {
            portraitContainer.visibility = View.GONE
            landscapeContainer.visibility = View.VISIBLE
            timelineDivider?.visibility = View.GONE

            // Compact top action bar in landscape (44dp)
            topActionBar?.let {
                val lp = it.layoutParams
                lp.height = (44 * density).toInt()
                it.layoutParams = lp
                it.setPadding((12 * density).toInt(), 0, (12 * density).toInt(), 0)
            }

            // 1. Reparent playerContainer to landscapePlayerHolder
            reparentView(playerContainer, landscapePlayerHolder)
            playerContainer.layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ).apply {
                setMargins(0, 0, 0, 0)
            }

            // 2. Reparent transportControlsBar to landscapeTransportHolder
            reparentView(transportControlsBar, landscapeTransportHolder)
            transportControlsBar.layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            transportControlsBar.setPadding(0, 0, 0, 0)

            // 3. Reparent timelineContainer to landscapeTimelineHolder
            reparentView(timelineContainer, landscapeTimelineHolder)
            timelineContainer.layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ).apply {
                setMargins(0, 0, 0, 0)
            }

            // 4. Reparent toolbarsContainer to landscapeToolbarsHolder
            reparentView(toolbarsContainer, landscapeToolbarsHolder)
            toolbarsContainer.layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )

            // Handle expanded state in landscape
            val landscapeToolbarsHolder = findViewById<FrameLayout>(R.id.landscapeToolbarsHolder)
            landscapeLeftPane?.visibility = View.VISIBLE
            (landscapeLeftPane?.layoutParams as? LinearLayout.LayoutParams)?.let {
                it.weight = 44f
                landscapeLeftPane.layoutParams = it
            }
            (landscapeRightPane?.layoutParams as? LinearLayout.LayoutParams)?.let {
                it.weight = 56f
                landscapeRightPane.layoutParams = it
            }
            if (isTimelineExpanded) {
                landscapeToolbarsHolder?.visibility = View.GONE
                btnExpandTimeline.setImageResource(R.drawable.ic_collapse_24)
            } else {
                landscapeToolbarsHolder?.visibility = View.VISIBLE
                btnExpandTimeline.setImageResource(R.drawable.ic_expand_24)
            }
        } else {
            landscapeContainer.visibility = View.GONE
            portraitContainer.visibility = View.VISIBLE
            toolbarsContainer.visibility = View.VISIBLE
            timelineDivider?.visibility = View.VISIBLE

            // Normal top action bar in portrait (56dp)
            topActionBar?.let {
                val lp = it.layoutParams
                lp.height = (56 * density).toInt()
                it.layoutParams = lp
                it.setPadding((16 * density).toInt(), 0, (16 * density).toInt(), 0)
            }

            // 1. Reparent playerContainer back to portraitContainer at index 0
            reparentView(playerContainer, portraitContainer, 0)
            val lpPlayer = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                if (isTimelineExpanded) (145 * density).toInt() else 0,
                if (isTimelineExpanded) 0f else 1.0f
            ).apply {
                setMargins(
                    (12 * density).toInt(),
                    (4 * density).toInt(),
                    (12 * density).toInt(),
                    (8 * density).toInt()
                )
            }
            playerContainer.layoutParams = lpPlayer

            // 2. Reparent transportControlsBar back to seekerContainer at index 0
            reparentView(transportControlsBar, seekerContainer, 0)
            transportControlsBar.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (48 * density).toInt()
            ).apply {
                setMargins(0, 0, 0, (4 * density).toInt())
            }
            transportControlsBar.setPadding((12 * density).toInt(), 0, (12 * density).toInt(), 0)

            // 3. Reparent timelineContainer back to seekerContainer at index 1
            reparentView(timelineContainer, seekerContainer, 1)
            timelineContainer.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                if (isTimelineExpanded) 0 else (175 * density).toInt(),
                if (isTimelineExpanded) 1.0f else 0f
            ).apply {
                setMargins((8 * density).toInt(), 0, (8 * density).toInt(), 0)
            }

            // Ensure seekerContainer is at index 1 in portraitContainer
            reparentView(seekerContainer, portraitContainer, 1)
            seekerContainer.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                if (isTimelineExpanded) 0 else ViewGroup.LayoutParams.WRAP_CONTENT,
                if (isTimelineExpanded) 1.0f else 0f
            )

            // 4. Reparent toolbarsContainer back to portraitContainer at index 2
            reparentView(toolbarsContainer, portraitContainer, 2)
            toolbarsContainer.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )

            btnExpandTimeline.setImageResource(if (isTimelineExpanded) R.drawable.ic_collapse_24 else R.drawable.ic_expand_24)
        }

        sizeAudioTimeline()
        playerContainer.post {
            triggerCanvasLayoutUpdate()
            customVideoSeeker.invalidate()
        }
    }

    private fun reparentView(view: View, newParent: ViewGroup, index: Int = -1) {
        val currentParent = view.parent as? ViewGroup
        if (currentParent === newParent) {
            if (index >= 0 && currentParent.indexOfChild(view) != index) {
                currentParent.removeView(view)
                val targetIndex = Math.min(index, currentParent.childCount)
                currentParent.addView(view, targetIndex)
            }
            return
        }
        currentParent?.removeView(view)
        if (index >= 0) {
            val targetIndex = Math.min(index, newParent.childCount)
            newParent.addView(view, targetIndex)
        } else {
            newParent.addView(view)
        }
    }

    private fun toggleTimelineExpandedMode() {
        timelineController.toggleTimelineExpandedMode(isLandscapeMode)
        sizeAudioTimeline()
    }

    private fun formatDuration(milliseconds: Int): String {
        val minutes = milliseconds / 60000
        val seconds = (milliseconds % 60000) / 1000
        return String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds)
    }

    private fun showError(error: String) {
        Log.e(TAG, error)
        Toast.makeText(this, error, Toast.LENGTH_SHORT).show()
    }

    private fun saveVideoToGallery(videoFile: File): Uri? {
        val isAudioOnly = videoFile.name.endsWith(".mp3")
        val mimeType = if (isAudioOnly) "audio/mpeg" else "video/mp4"
        val ext = if (isAudioOnly) ".mp3" else ".mp4"
        val prefix = if (isAudioOnly) "Noel_Audio_" else "Noel_"
        
        val sharedPreferences = getSharedPreferences("thecut_prefs", Context.MODE_PRIVATE)
        val prefKey = if (isAudioOnly) "export_audio_directory_uri" else "export_directory_uri"
        val customUriString = sharedPreferences.getString(prefKey, null)
        if (customUriString != null) {
            try {
                val treeUri = Uri.parse(customUriString)
                val parentUri = android.provider.DocumentsContract.buildDocumentUriUsingTree(
                    treeUri,
                    android.provider.DocumentsContract.getTreeDocumentId(treeUri)
                )
                val newFileUri = android.provider.DocumentsContract.createDocument(
                    contentResolver,
                    parentUri,
                    mimeType,
                    "${prefix}${System.currentTimeMillis()}$ext"
                )
                if (newFileUri != null) {
                    contentResolver.openOutputStream(newFileUri)?.use { output ->
                        videoFile.inputStream().use { input -> input.copyTo(output) }
                    }
                    return newFileUri
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error saving to custom directory: ${e.message}, falling back to default", e)
            }
        }

        // Fallback or Default to Movies/TheCut
        return try {
            val contentValues = android.content.ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "${prefix}${System.currentTimeMillis()}$ext")
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                if (isAudioOnly) {
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/NoelVideoEditor")
                } else {
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/NoelVideoEditor")
                }
            }
            val collectionUri = if (isAudioOnly) MediaStore.Audio.Media.EXTERNAL_CONTENT_URI else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            val uri = contentResolver.insert(collectionUri, contentValues)
            uri?.let {
                contentResolver.openOutputStream(it)?.use { output ->
                    videoFile.inputStream().use { input -> input.copyTo(output) }
                }
                it
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error saving to default gallery: ${e.message}", e)
            null
        }
    }

    private fun processConcatList(concatList: String): String {
        val lines = concatList.trim().split("\n")
        val processedLines = mutableListOf<String>()

        for (line in lines) {
            if (line.startsWith("file")) {
                val pathStart = line.indexOf("'") + 1
                val pathEnd = line.lastIndexOf("'")
                if (pathStart > 0 && pathEnd > pathStart) {
                    val filePath = line.substring(pathStart, pathEnd)
                    val processedPath = if (filePath.startsWith("content://")) {
                        copyContentUriToTempFile(Uri.parse(filePath))?.absolutePath ?: filePath
                    } else {
                        filePath
                    }
                    processedLines.add("file '$processedPath'")
                }
            } else if (line.isNotEmpty()) {
                processedLines.add(line)
            }
        }

        return processedLines.joinToString("\n").trim() + "\n"
    }

    private fun getAudioExtension(uri: Uri): String {
        val mimeType = contentResolver.getType(uri)
        if (mimeType != null) {
            val mime = android.webkit.MimeTypeMap.getSingleton()
            val extension = mime.getExtensionFromMimeType(mimeType)
            if (extension != null) {
                return ".$extension"
            }
        }
        try {
            contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (nameIndex != -1) {
                        val name = cursor.getString(nameIndex)
                        val lastDot = name.lastIndexOf('.')
                        if (lastDot != -1) {
                            return name.substring(lastDot)
                        }
                    }
                }
            }
        } catch (_: Exception) {}
        return ".mp3"
    }

    private fun copyContentUriToTempFile(contentUri: Uri): File? {
        return copyContentUriToTempFile(contentUri, "merge_video", ".mp4")
    }

    private fun copyContentUriToTempFile(contentUri: Uri, prefix: String, extension: String = ".mp4"): File? {
        return try {
            val ext = if (prefix == "audio") {
                getAudioExtension(contentUri)
            } else {
                extension
            }
            val mediaDir = File(filesDir, "nglv_media").apply { mkdirs() }
            val tempFile = File(mediaDir, "${prefix}_${java.util.UUID.randomUUID()}$ext")
            val inputStream = if (contentUri.scheme == "file") {
                // file:// URIs (from fallback directory scanner) must be opened directly;
                // ContentResolver cannot open them on Android 7+.
                val filePath = contentUri.path
                if (filePath != null) java.io.FileInputStream(filePath) else null
            } else {
                contentResolver.openInputStream(contentUri)
            }
            if (inputStream == null) {
                Log.e(TAG, "openInputStream returned null for URI: $contentUri")
                return null
            }
            inputStream.use { input ->
                tempFile.outputStream().use { output -> input.copyTo(output) }
            }
            if (tempFile.length() == 0L) {
                Log.e(TAG, "Copied file is empty for URI: $contentUri")
                tempFile.delete()
                return null
            }
            Log.d(TAG, "Copied content URI to temp file: ${tempFile.absolutePath} (${tempFile.length()} bytes)")
            tempFile
        } catch (e: Exception) {
            Log.e(TAG, "Error copying content URI to temp file: ${e.message}", e)
            null
        }
    }

    // ── Segmented Preview Rendering ────────────────────────────────────────────

    /**
     * Render a fast 3-second preview segment around the current playhead.
     * Swaps ExoPlayer's source to the preview clip for immediate visual feedback.
     */
    private fun renderSegmentedPreview() {
        if (!::tempInputFile.isInitialized || !isVideoLoaded) return

        previewJob?.cancel()
        isRenderingPreview = true
        updateUIInteractionState()

        previewJob = lifecycleScope.launch {
            val seekPos = if (::player.isInitialized) player.currentPosition else 0L
            val previewOutput = File(cacheDir, "preview_segment_${System.currentTimeMillis()}.mp4")

            val cmd = viewModel.buildPreviewCommand(
                sourceFilePath = tempInputFile.absolutePath,
                previewOutputPath = previewOutput.absolutePath,
                seekPositionMs = seekPos,
                fontFilePath = fontFilePath,
                density = resources.displayMetrics.density
            ) ?: run {
                isRenderingPreview = false
                updateUIInteractionState()
                return@launch
            }

            Log.d(TAG, "Rendering segmented preview...")

            val result = withContext(Dispatchers.IO) {
                ffmpegEngine.executeCommand(cmd)
            }

            isRenderingPreview = false
            if (result is FFmpegRenderEngine.RenderResult.Success && previewOutput.exists()) {
                isShowingPreview = true
                previewFile?.delete() // Clean up previous preview
                previewFile = previewOutput

                player.setMediaItem(MediaItem.fromUri(Uri.fromFile(previewOutput)))
                player.prepare()
                player.play()

                // Show preview badge
                try {
                    tvPreviewBadge?.visibility = View.VISIBLE
                } catch (_: Exception) {}
                updateUIInteractionState()
            } else {
                Log.w(TAG, "Preview render failed or was cancelled")
                previewOutput.delete()
                updateUIInteractionState()
            }
        }
    }

    /**
     * Dismiss the preview and restore the original video source.
     */
    private fun dismissPreview() {
        if (!isShowingPreview) return
        isShowingPreview = false
        previewJob?.cancel()

        videoUri?.let {
            player.setMediaItem(MediaItem.fromUri(it))
            player.prepare()
        }

        try {
            tvPreviewBadge?.visibility = View.GONE
        } catch (_: Exception) {}

        previewFile?.delete()
        previewFile = null
        updateUIInteractionState()
    }

    override fun onPause() {
        sampleEditor("segundoPlano")
        traceJob?.cancel()
        super.onPause()
        if (::player.isInitialized) {
            player.pause()
        }
        flushPendingEdit()
        previewJob?.cancel()
    }

    override fun onDestroy() {
        tracingEditor = false
        traceWriter.shutdown()
        clearCutCover()
        if (::sequenceTrackContainer.isInitialized) {
            pendingRenderRunnable?.let { sequenceTrackContainer.removeCallbacks(it) }
        }
        androidx.localbroadcastmanager.content.LocalBroadcastManager.getInstance(this).unregisterReceiver(exportReceiver)
        androidx.localbroadcastmanager.content.LocalBroadcastManager.getInstance(this).unregisterReceiver(proxyReceiver)
        frameExtractionJob?.cancel()
        previewJob?.cancel()
        clearFrameCache()

        draggableTextOverlay?.deactivate()
        draggableImageOverlay?.deactivate()
        previewFile?.delete()
        if (::fullscreenController.isInitialized) {
            fullscreenController.destroy()
        }
        timelineAudioGain.values.forEach { it.second.release() }
        timelineAudioGain.clear()
        timelineAudioGainUnavailable.clear()
        timelineAudioGainValue.clear()
        timelineAudioPlayers.values.forEach { it.second.release() }
        timelineAudioPlayers.clear()
        super.onDestroy()
        if (::player.isInitialized) {
            player.release()
        }
        if (::ffmpegEngine.isInitialized) ffmpegEngine.cleanup()
    }

    private val colorsList = listOf(
        "#FFFFFF", "#000000", "#FF3B30", "#FF9500", "#FFCC00",
        "#34C759", "#30B0C7", "#007AFF", "#5856D6", "#AF52DE", "#FF2D55"
    )
    private var selectedTextColor = "#FFFFFF"

    private fun setupColorPicker(toolbar: View) {
        val colorPickerList = toolbar.findViewById<LinearLayout>(R.id.colorPickerList) ?: return
        colorPickerList.removeAllViews()

        val density = resources.displayMetrics.density
        val sizePx = (36 * density).toInt()
        val marginPx = (8 * density).toInt()

        for (colorHex in colorsList) {
            val colorView = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                    setMargins(marginPx, 0, marginPx, 0)
                }

                val shape = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(android.graphics.Color.parseColor(colorHex))
                    if (colorHex == selectedTextColor) {
                        setStroke((3 * density).toInt(), android.graphics.Color.parseColor("#007AFF"))
                    } else {
                        if (colorHex == "#FFFFFF" || colorHex == "#000000") {
                            setStroke(1, android.graphics.Color.GRAY)
                        }
                    }
                }
                background = shape

                setBounceClickListener {
                    selectedTextColor = colorHex
                    draggableTextOverlay?.setTextColor(colorHex)
                    setupColorPicker(toolbar)
                }
            }
            colorPickerList.addView(colorView)
        }
    }

    private fun updateActiveBoundaries(activeStart: Long, activeEnd: Long) {
        for (i in 0 until textTrackContainer.childCount) {
            val track = textTrackContainer.getChildAt(i) as? com.antoniopennino.thecut.customviews.TrackTrimView
            track?.let {
                it.activeStartMs = activeStart
                it.activeEndMs = activeEnd
                it.invalidate()
            }
        }

        for (i in 0 until imageTrackContainer.childCount) {
            val track = imageTrackContainer.getChildAt(i) as? com.antoniopennino.thecut.customviews.TrackTrimView
            track?.let {
                it.activeStartMs = activeStart
                it.activeEndMs = activeEnd
                it.invalidate()
            }
        }

        for (track in audioClips) {
            track.let {
                it.activeStartMs = activeStart
                it.activeEndMs = activeEnd
                it.invalidate()
            }
        }
    }

    private fun showQuitConfirmationDialog() {
        if (!viewModel.hasUnsavedEdits.value) {
            if (lastAutoWrite != null) clearCheckpoint()
            finish()
            return
        }

        val bottomSheet = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val view = layoutInflater.inflate(R.layout.dialog_unsaved_changes, null)

        view.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnSaveAndQuit).setBounceClickListener {
            bottomSheet.dismiss()
            saveNamedProject(after = { finish() })
        }

        view.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnKeepEditing).setBounceClickListener {
            bottomSheet.dismiss()
        }

        view.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnDiscard).setBounceClickListener {
            bottomSheet.dismiss()
            discardRecovery()
            finish()
        }

        bottomSheet.setContentView(view)
        bottomSheet.show()
    }

    private fun getSnapTargetsMs(): List<Long> {
        val targets = mutableSetOf<Long>()
        targets.add(0L)

        // 1. Clip segment boundaries
        var cumulative = 0L
        for (duration in chunkDurationsMs) {
            cumulative += duration
            targets.add(cumulative)
        }

        // 2. Operations boundaries
        viewModel.project.value?.operations?.forEach { op ->
            when (op) {
                is EditOperation.AddBackgroundAudio -> {
                    op.startTimeMs?.let { targets.add(it) }
                    op.endTimeMs?.let { targets.add(it) }
                    val start = op.startTimeMs ?: 0L
                    val end = op.endTimeMs ?: getTotalSequenceDuration()
                    for (beat in op.beats) {
                        val relative = beat - op.internalStartMs
                        if (relative >= 0) {
                            val timelineMs = start + relative
                            if (timelineMs <= end) {
                                targets.add(timelineMs)
                            }
                        }
                    }
                }
                is EditOperation.AddText -> {
                    op.startTimeMs?.let { targets.add(it) }
                    op.endTimeMs?.let { targets.add(it) }
                }
                is EditOperation.AddImageOverlay -> {
                    op.startTimeMs?.let { targets.add(it) }
                    op.endTimeMs?.let { targets.add(it) }
                }
                else -> {}
            }
        }

        return targets.toList().sorted()
    }

    private fun showChromaKeyDialog() {
        val selectedId = viewModel.selectedOperationId.value
        val op = if (selectedId != null) {
            viewModel.project.value?.operations?.find { (it as? EditOperation.AddImageOverlay)?.id == selectedId } as? EditOperation.AddImageOverlay
        } else null

        if (op == null && draggableImageOverlay?.visibility != View.VISIBLE) return

        val bottomSheet = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val view = layoutInflater.inflate(R.layout.chroma_key_bottom_sheet_dialog, null)
        bottomSheet.setContentView(view)

        val colorPreview = view.findViewById<View>(R.id.chromaColorPreview)
        val hsvPicker = view.findViewById<com.antoniopennino.thecut.customviews.HSVColorPickerView>(R.id.hsvChromaColorPicker)
        val slider = view.findViewById<com.google.android.material.slider.Slider>(R.id.chromaIntensitySlider)
        val btnClear = view.findViewById<Button>(R.id.btnChromaClear)
        val btnApply = view.findViewById<Button>(R.id.btnChromaApply)
        val btnEyedropper = view.findViewById<ImageView>(R.id.btnChromaEyedropper)

        var selectedColor = op?.chromaKeyColor ?: draggableImageOverlay?.currentChromaColor ?: "#00FF00"
        slider.value = (op?.chromaKeySimilarity ?: draggableImageOverlay?.currentChromaSimilarity ?: 0.1f).coerceIn(0.01f, 0.5f)

        val originalColor = op?.chromaKeyColor ?: draggableImageOverlay?.currentChromaColor
        val originalSimilarity = op?.chromaKeySimilarity ?: draggableImageOverlay?.currentChromaSimilarity ?: 0.1f

        fun updatePreview() {
            try {
                colorPreview.setBackgroundColor(android.graphics.Color.parseColor(selectedColor))
                draggableImageOverlay?.setChromaKey(selectedColor, slider.value)
            } catch (e: Exception) {
                // Ignore parsing errors for safety
            }
        }
        
        try {
            colorPreview.setBackgroundColor(android.graphics.Color.parseColor(selectedColor))
            hsvPicker.setColor(android.graphics.Color.parseColor(selectedColor))
        } catch (e: Exception) {
            hsvPicker.setColor(android.graphics.Color.GREEN)
        }
        
        hsvPicker.onColorChanged = { newColor ->
            selectedColor = String.format("#%06X", (0xFFFFFF and newColor))
            updatePreview()
        }

        slider.addOnChangeListener { _, _, _ -> updatePreview() }

        btnEyedropper.setBounceClickListener {
            bottomSheet.hide()
            Toast.makeText(this@VideoEditingActivity, R.string.str_toast_pick_color_hint, Toast.LENGTH_SHORT).show()
            draggableImageOverlay?.isColorPickingMode = true
            draggableImageOverlay?.onColorPicked = { hex ->
                selectedColor = hex
                try {
                    hsvPicker.setColor(android.graphics.Color.parseColor(selectedColor))
                } catch(e: Exception){}
                updatePreview()
                draggableImageOverlay?.isColorPickingMode = false
                bottomSheet.show()
            }
        }
        
        var applied = false

        btnClear.setOnClickListener {
            applied = true
            if (op != null) {
                viewModel.updateOperation(op.copy(chromaKeyColor = null))
            }
            draggableImageOverlay?.setChromaKey(null, 0.1f)
            bottomSheet.dismiss()
        }

        btnApply.setOnClickListener {
            applied = true
            if (op != null && selectedColor != null) {
                viewModel.updateOperation(op.copy(
                    chromaKeyColor = selectedColor,
                    chromaKeySimilarity = slider.value
                ))
            }
            bottomSheet.dismiss()
        }

        bottomSheet.setOnDismissListener {
            if (!applied) {
                draggableImageOverlay?.setChromaKey(originalColor, originalSimilarity)
            }
            draggableImageOverlay?.isColorPickingMode = false
        }
        bottomSheet.show()
    }

    private fun commitActiveEditsIfAny() {
        if (draggableImageOverlay?.visibility == View.VISIBLE) {
            draggableImageOverlay?.commitImage()
            findViewById<View>(R.id.imageEditingToolbar)?.visibility = View.GONE
        }
        
        if (draggableTextOverlay?.visibility == View.VISIBLE) {
            draggableTextOverlay?.commitText()
            findViewById<View>(R.id.textEditingToolbar)?.visibility = View.GONE
        }
        
        findViewById<android.widget.HorizontalScrollView>(R.id.editingControlsScroll)?.visibility = View.VISIBLE
    }

    private fun enterKeyframeEditingMode(isText: Boolean) {
        val selectedId = viewModel.selectedOperationId.value ?: return
        val project = viewModel.project.value ?: return
        val op = project.operations.find { it.id == selectedId } ?: return
        
        isKeyframeEditingMode = true
        activeKeyframeProperty = "Position"
        
        // Hide overlay editing toolbars
        imageEditingToolbar?.visibility = View.GONE
        textEditingToolbar?.visibility = View.GONE
        
        // Show keyframe toolbar
        val toolbar = keyframeEditingToolbar ?: return
        toolbar.visibility = View.VISIBLE
        
        toolbar.findViewById<Button>(R.id.btnKeyframeProperty)?.text = "Position"
        toolbar.findViewById<View>(R.id.layoutKeyframeSlider)?.visibility = View.GONE
        
        // Seek to overlay start position
        val startTime = when (op) {
            is EditOperation.AddImageOverlay -> op.startTimeMs ?: 0L
            is EditOperation.AddText -> op.startTimeMs ?: 0L
            else -> 0L
        }
        seekToGlobalPosition(startTime, force = true)
        
        updateDraggableOverlayFromKeyframes(startTime)
    }

    private fun exitKeyframeEditingMode() {
        isKeyframeEditingMode = false
        keyframeEditingToolbar?.visibility = View.GONE
        
        // Restore corresponding editing toolbar
        val selectedId = viewModel.selectedOperationId.value
        val project = viewModel.project.value
        val op = project?.operations?.find { it.id == selectedId }
        
        if (op is EditOperation.AddImageOverlay) {
            imageEditingToolbar?.visibility = View.VISIBLE
            // Sync current state back to draggable overlay
            draggableImageOverlay?.activateForEdit(op)
        } else if (op is EditOperation.AddText) {
            textEditingToolbar?.visibility = View.VISIBLE
            draggableTextOverlay?.activateForEdit(op)
        }
    }

    private fun showKeyframePropertyMenu(view: View) {
        val selectedId = viewModel.selectedOperationId.value ?: return
        val project = viewModel.project.value ?: return
        val op = project.operations.find { it.id == selectedId } ?: return
        
        val popup = androidx.appcompat.widget.PopupMenu(this, view)
        popup.menu.add("Position")
        popup.menu.add("Opacity")
        if (op is EditOperation.AddImageOverlay) {
            val isVideo = op.fileDurationMs != null && op.fileDurationMs > 0
            if (isVideo) {
                popup.menu.add("Speed")
            }
            if (op.maskConfig.shape != EditOperation.MaskShape.NONE) {
                popup.menu.add("Mask Position")
                popup.menu.add("Mask Size")
                popup.menu.add("Mask Rotation")
                popup.menu.add("Mask Feather")
            }
        }
        
        popup.setOnMenuItemClickListener { item ->
            activeKeyframeProperty = item.title.toString()
            val toolbar = keyframeEditingToolbar ?: return@setOnMenuItemClickListener true
            toolbar.findViewById<Button>(R.id.btnKeyframeProperty)?.text = activeKeyframeProperty
            
            val sliderLayout = toolbar.findViewById<View>(R.id.layoutKeyframeSlider)
            val slider = toolbar.findViewById<com.google.android.material.slider.Slider>(R.id.sliderKeyframeValue)
            
            if (activeKeyframeProperty == "Position" || activeKeyframeProperty == "Mask Position") {
                sliderLayout?.visibility = View.GONE
            } else {
                sliderLayout?.visibility = View.VISIBLE
                when (activeKeyframeProperty) {
                    "Opacity" -> {
                        slider?.valueFrom = 0.0f
                        slider?.valueTo = 100.0f
                        slider?.stepSize = 1.0f
                    }
                    "Speed" -> {
                        slider?.valueFrom = 0.25f
                        slider?.valueTo = 4.0f
                        slider?.stepSize = 0.05f
                    }
                    "Mask Size" -> {
                        slider?.valueFrom = 1.0f
                        slider?.valueTo = 200.0f
                        slider?.stepSize = 1.0f
                    }
                    "Mask Rotation" -> {
                        slider?.valueFrom = -180.0f
                        slider?.valueTo = 180.0f
                        slider?.stepSize = 1.0f
                    }
                    "Mask Feather" -> {
                        slider?.valueFrom = 0.0f
                        slider?.valueTo = 100.0f
                        slider?.stepSize = 1.0f
                    }
                }
            }
            
            updateDraggableOverlayFromKeyframes(getGlobalPosition())
            true
        }
        popup.show()
    }

    private fun handleKeyframeActionClick() {
        val selectedId = viewModel.selectedOperationId.value ?: return
        val project = viewModel.project.value ?: return
        val op = project.operations.find { it.id == selectedId } ?: return
        
        val globalTimeMs = getGlobalPosition()
        if (op != null) {
            val start = when (op) {
                is EditOperation.AddImageOverlay -> op.startTimeMs ?: 0L
                is EditOperation.AddText -> op.startTimeMs ?: 0L
                else -> 0L
            }
            val relativeTimeMs = globalTimeMs - start
            
            when (op) {
                is EditOperation.AddImageOverlay -> {
                    when (activeKeyframeProperty) {
                        "Position" -> {
                            val currentList = op.positionKeyframes.toMutableList()
                            val existingIndex = currentList.indexOfFirst { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                            if (existingIndex != -1) currentList.removeAt(existingIndex) else currentList.add(EditOperation.KeyframePoint(relativeTimeMs, op.relativeX, op.relativeY))
                            viewModel.updateOperation(op.copy(positionKeyframes = currentList))
                        }
                        "Opacity" -> {
                            val currentList = op.opacityKeyframes.toMutableList()
                            val existingIndex = currentList.indexOfFirst { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                            if (existingIndex != -1) currentList.removeAt(existingIndex) else {
                                val currentOpacity = if (currentList.isNotEmpty()) KeyframeInterpolator.value(currentList, relativeTimeMs, op.opacity) else op.opacity
                                currentList.add(EditOperation.KeyframePoint(relativeTimeMs, currentOpacity))
                            }
                            viewModel.updateOperation(op.copy(opacityKeyframes = currentList))
                        }
                        "Speed" -> {
                            val currentList = op.speedKeyframes.toMutableList()
                            val existingIndex = currentList.indexOfFirst { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                            if (existingIndex != -1) currentList.removeAt(existingIndex) else {
                                val currentSpeed = if (currentList.isNotEmpty()) KeyframeInterpolator.value(currentList, relativeTimeMs, 1.0f) else 1.0f
                                currentList.add(EditOperation.KeyframePoint(relativeTimeMs, currentSpeed))
                            }
                            viewModel.updateOperation(op.copy(speedKeyframes = currentList))
                        }
                        "Mask Position" -> {
                            val mc = op.maskConfig
                            val currentList = mc.positionKeyframes.toMutableList()
                            val existingIndex = currentList.indexOfFirst { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                            if (existingIndex != -1) currentList.removeAt(existingIndex) else {
                                val pos = mc.getInterpolatedPos(relativeTimeMs)
                                currentList.add(EditOperation.KeyframePoint(relativeTimeMs, pos.first, pos.second))
                            }
                            viewModel.updateOperation(op.copy(maskConfig = mc.copy(positionKeyframes = currentList)))
                        }
                        "Mask Size" -> {
                            val mc = op.maskConfig
                            val currentList = mc.sizeKeyframes.toMutableList()
                            val existingIndex = currentList.indexOfFirst { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                            if (existingIndex != -1) currentList.removeAt(existingIndex) else {
                                val sizeVal = mc.getInterpolatedSize(relativeTimeMs)
                                currentList.add(EditOperation.KeyframePoint(relativeTimeMs, sizeVal))
                            }
                            viewModel.updateOperation(op.copy(maskConfig = mc.copy(sizeKeyframes = currentList)))
                        }
                        "Mask Rotation" -> {
                            val mc = op.maskConfig
                            val currentList = mc.rotationKeyframes.toMutableList()
                            val existingIndex = currentList.indexOfFirst { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                            if (existingIndex != -1) currentList.removeAt(existingIndex) else {
                                val rotVal = mc.getInterpolatedRotation(relativeTimeMs)
                                currentList.add(EditOperation.KeyframePoint(relativeTimeMs, rotVal))
                            }
                            viewModel.updateOperation(op.copy(maskConfig = mc.copy(rotationKeyframes = currentList)))
                        }
                        "Mask Feather" -> {
                            val mc = op.maskConfig
                            val currentList = mc.featherKeyframes.toMutableList()
                            val existingIndex = currentList.indexOfFirst { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                            if (existingIndex != -1) currentList.removeAt(existingIndex) else {
                                val featherVal = mc.getInterpolatedFeather(relativeTimeMs)
                                currentList.add(EditOperation.KeyframePoint(relativeTimeMs, featherVal))
                            }
                            viewModel.updateOperation(op.copy(maskConfig = mc.copy(featherKeyframes = currentList)))
                        }
                    }
                }
                is EditOperation.AddText -> {
                    when (activeKeyframeProperty) {
                        "Position" -> {
                            val currentList = op.positionKeyframes.toMutableList()
                            val existingIndex = currentList.indexOfFirst { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                            if (existingIndex != -1) currentList.removeAt(existingIndex) else currentList.add(EditOperation.KeyframePoint(relativeTimeMs, op.relativeX ?: 0.5f, op.relativeY ?: 0.5f))
                            viewModel.updateOperation(op.copy(positionKeyframes = currentList))
                        }
                        "Opacity" -> {
                            val currentList = op.opacityKeyframes.toMutableList()
                            val existingIndex = currentList.indexOfFirst { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                            if (existingIndex != -1) currentList.removeAt(existingIndex) else {
                                val currentOpacity = if (currentList.isNotEmpty()) KeyframeInterpolator.value(currentList, relativeTimeMs, op.opacity) else op.opacity
                                currentList.add(EditOperation.KeyframePoint(relativeTimeMs, currentOpacity))
                            }
                            viewModel.updateOperation(op.copy(opacityKeyframes = currentList))
                        }
                    }
                }
                else -> {}
            }
        } else {
            val index = selectedVideoIndex
            if (index != null && index >= 0) {
                val sequenceItems = getSequenceItems()
                val item = sequenceItems.getOrNull(index)
                if (item != null) {
                    val accumulatedStartMs = sequenceItems.take(index).sumOf { it.trimmedDurationMs }
                    val relativeTimeMs = globalTimeMs - accumulatedStartMs
                    val mc = item.maskConfig
                    when (activeKeyframeProperty) {
                        "Mask Position" -> {
                            val currentList = mc.positionKeyframes.toMutableList()
                            val existingIndex = currentList.indexOfFirst { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                            if (existingIndex != -1) currentList.removeAt(existingIndex) else {
                                val pos = mc.getInterpolatedPos(relativeTimeMs)
                                currentList.add(EditOperation.KeyframePoint(relativeTimeMs, pos.first, pos.second))
                            }
                            val newMc = mc.copy(positionKeyframes = currentList)
                            viewModel.updateMergeItemMask(index, newMc)
                            mainVideoMaskContainer?.maskConfig = newMc
                        }
                        "Mask Size" -> {
                            val currentList = mc.sizeKeyframes.toMutableList()
                            val existingIndex = currentList.indexOfFirst { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                            if (existingIndex != -1) currentList.removeAt(existingIndex) else {
                                val sizeVal = mc.getInterpolatedSize(relativeTimeMs)
                                currentList.add(EditOperation.KeyframePoint(relativeTimeMs, sizeVal))
                            }
                            val newMc = mc.copy(sizeKeyframes = currentList)
                            viewModel.updateMergeItemMask(index, newMc)
                            mainVideoMaskContainer?.maskConfig = newMc
                        }
                        "Mask Rotation" -> {
                            val currentList = mc.rotationKeyframes.toMutableList()
                            val existingIndex = currentList.indexOfFirst { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                            if (existingIndex != -1) currentList.removeAt(existingIndex) else {
                                val rotVal = mc.getInterpolatedRotation(relativeTimeMs)
                                currentList.add(EditOperation.KeyframePoint(relativeTimeMs, rotVal))
                            }
                            val newMc = mc.copy(rotationKeyframes = currentList)
                            viewModel.updateMergeItemMask(index, newMc)
                            mainVideoMaskContainer?.maskConfig = newMc
                        }
                        "Mask Feather" -> {
                            val currentList = mc.featherKeyframes.toMutableList()
                            val existingIndex = currentList.indexOfFirst { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                            if (existingIndex != -1) currentList.removeAt(existingIndex) else {
                                val featherVal = mc.getInterpolatedFeather(relativeTimeMs)
                                currentList.add(EditOperation.KeyframePoint(relativeTimeMs, featherVal))
                            }
                            val newMc = mc.copy(featherKeyframes = currentList)
                            viewModel.updateMergeItemMask(index, newMc)
                            mainVideoMaskContainer?.maskConfig = newMc
                        }
                    }
                }
            }
        }
        updateDraggableOverlayFromKeyframes(globalTimeMs)
    }

    private fun handleKeyframeSliderChange(value: Float) {
        val selectedId = viewModel.selectedOperationId.value
        val project = viewModel.project.value
        val globalTimeMs = getGlobalPosition()
        
        if (selectedId != null && project != null) {
            val op = project.operations.find { it.id == selectedId }
            if (op != null) {
                when (op) {
                    is EditOperation.AddImageOverlay -> {
                        val start = op.startTimeMs ?: 0L
                        val relativeTimeMs = globalTimeMs - start
                        val mc = op.maskConfig
                        when (activeKeyframeProperty) {
                            "Opacity" -> {
                                val opacityValue = value / 100.0f
                                val currentList = op.opacityKeyframes.toMutableList()
                                val existingIndex = currentList.indexOfFirst { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                                val newPoint = EditOperation.KeyframePoint(relativeTimeMs, opacityValue)
                                if (existingIndex != -1) currentList[existingIndex] = newPoint else currentList.add(newPoint)
                                viewModel.updateOperation(op.copy(opacityKeyframes = currentList))
                            }
                            "Speed" -> {
                                val currentList = op.speedKeyframes.toMutableList()
                                val existingIndex = currentList.indexOfFirst { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                                val newPoint = EditOperation.KeyframePoint(relativeTimeMs, value)
                                if (existingIndex != -1) currentList[existingIndex] = newPoint else currentList.add(newPoint)
                                viewModel.updateOperation(op.copy(speedKeyframes = currentList))
                            }
                            "Mask Size" -> {
                                val currentList = mc.sizeKeyframes.toMutableList()
                                val existingIndex = currentList.indexOfFirst { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                                val newPoint = EditOperation.KeyframePoint(relativeTimeMs, value)
                                if (existingIndex != -1) currentList[existingIndex] = newPoint else currentList.add(newPoint)
                                val relScale = value / 200f
                                val newMc = mc.copy(relativeWidth = relScale, relativeHeight = relScale, sizeKeyframes = currentList)
                                viewModel.updateOperation(op.copy(maskConfig = newMc))
                            }
                            "Mask Rotation" -> {
                                val currentList = mc.rotationKeyframes.toMutableList()
                                val existingIndex = currentList.indexOfFirst { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                                val newPoint = EditOperation.KeyframePoint(relativeTimeMs, value)
                                if (existingIndex != -1) currentList[existingIndex] = newPoint else currentList.add(newPoint)
                                val newMc = mc.copy(rotationAngle = value, rotationKeyframes = currentList)
                                viewModel.updateOperation(op.copy(maskConfig = newMc))
                            }
                            "Mask Feather" -> {
                                val currentList = mc.featherKeyframes.toMutableList()
                                val existingIndex = currentList.indexOfFirst { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                                val newPoint = EditOperation.KeyframePoint(relativeTimeMs, value)
                                if (existingIndex != -1) currentList[existingIndex] = newPoint else currentList.add(newPoint)
                                val newMc = mc.copy(feather = value, featherKeyframes = currentList)
                                viewModel.updateOperation(op.copy(maskConfig = newMc))
                            }
                        }
                    }
                    is EditOperation.AddText -> {
                        val start = op.startTimeMs ?: 0L
                        val relativeTimeMs = globalTimeMs - start
                        if (activeKeyframeProperty == "Opacity") {
                            val opacityValue = value / 100.0f
                            val currentList = op.opacityKeyframes.toMutableList()
                            val existingIndex = currentList.indexOfFirst { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                            val newPoint = EditOperation.KeyframePoint(relativeTimeMs, opacityValue)
                            if (existingIndex != -1) currentList[existingIndex] = newPoint else currentList.add(newPoint)
                            viewModel.updateOperation(op.copy(opacityKeyframes = currentList))
                        }
                    }
                    else -> {}
                }
            }
        } else {
            val videoIdx = selectedVideoIndex
            if (videoIdx != null && videoIdx >= 0) {
                val sequenceItems = getSequenceItems()
                val item = sequenceItems.getOrNull(videoIdx)
                if (item != null) {
                    val accumulatedStartMs = sequenceItems.take(videoIdx).sumOf { it.trimmedDurationMs }
                    val relativeTimeMs = globalTimeMs - accumulatedStartMs
                    val mc = item.maskConfig
                    when (activeKeyframeProperty) {
                        "Mask Size" -> {
                            val currentList = mc.sizeKeyframes.toMutableList()
                            val existingIndex = currentList.indexOfFirst { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                            val newPoint = EditOperation.KeyframePoint(relativeTimeMs, value)
                            if (existingIndex != -1) currentList[existingIndex] = newPoint else currentList.add(newPoint)
                            val relScale = value / 200f
                            val newMc = mc.copy(relativeWidth = relScale, relativeHeight = relScale, sizeKeyframes = currentList)
                            viewModel.updateMergeItemMask(videoIdx, newMc)
                            mainVideoMaskContainer?.maskConfig = newMc
                        }
                        "Mask Rotation" -> {
                            val currentList = mc.rotationKeyframes.toMutableList()
                            val existingIndex = currentList.indexOfFirst { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                            val newPoint = EditOperation.KeyframePoint(relativeTimeMs, value)
                            if (existingIndex != -1) currentList[existingIndex] = newPoint else currentList.add(newPoint)
                            val newMc = mc.copy(rotationAngle = value, rotationKeyframes = currentList)
                            viewModel.updateMergeItemMask(videoIdx, newMc)
                            mainVideoMaskContainer?.maskConfig = newMc
                        }
                        "Mask Feather" -> {
                            val currentList = mc.featherKeyframes.toMutableList()
                            val existingIndex = currentList.indexOfFirst { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                            val newPoint = EditOperation.KeyframePoint(relativeTimeMs, value)
                            if (existingIndex != -1) currentList[existingIndex] = newPoint else currentList.add(newPoint)
                            val newMc = mc.copy(feather = value, featherKeyframes = currentList)
                            viewModel.updateMergeItemMask(videoIdx, newMc)
                            mainVideoMaskContainer?.maskConfig = newMc
                        }
                    }
                }
            }
        }
        updateDraggableOverlayFromKeyframes(globalTimeMs)
    }

    private fun updateKeyframeActionButtonState(globalTimeMs: Long) {
        val selectedId = viewModel.selectedOperationId.value
        val project = viewModel.project.value
        var hasKeyframe = false

        if (selectedId != null && project != null) {
            val op = project.operations.find { it.id == selectedId }
            if (op != null) {
                val start = when (op) {
                    is EditOperation.AddImageOverlay -> op.startTimeMs ?: 0L
                    is EditOperation.AddText -> op.startTimeMs ?: 0L
                    else -> 0L
                }
                val relativeTimeMs = globalTimeMs - start
                hasKeyframe = when (op) {
                    is EditOperation.AddImageOverlay -> {
                        when (activeKeyframeProperty) {
                            "Position" -> op.positionKeyframes.any { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                            "Opacity" -> op.opacityKeyframes.any { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                            "Speed" -> op.speedKeyframes.any { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                            "Mask Position" -> op.maskConfig.positionKeyframes.any { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                            "Mask Size" -> op.maskConfig.sizeKeyframes.any { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                            "Mask Rotation" -> op.maskConfig.rotationKeyframes.any { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                            "Mask Feather" -> op.maskConfig.featherKeyframes.any { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                            else -> false
                        }
                    }
                    is EditOperation.AddText -> {
                        when (activeKeyframeProperty) {
                            "Position" -> op.positionKeyframes.any { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                            "Opacity" -> op.opacityKeyframes.any { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                            else -> false
                        }
                    }
                    else -> false
                }
            }
        } else {
            val videoIdx = selectedVideoIndex
            if (videoIdx != null && videoIdx >= 0) {
                val sequenceItems = getSequenceItems()
                val item = sequenceItems.getOrNull(videoIdx)
                if (item != null) {
                    val accumulatedStartMs = sequenceItems.take(videoIdx).sumOf { it.trimmedDurationMs }
                    val relativeTimeMs = globalTimeMs - accumulatedStartMs
                    val mc = item.maskConfig
                    hasKeyframe = when (activeKeyframeProperty) {
                        "Mask Position" -> mc.positionKeyframes.any { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                        "Mask Size" -> mc.sizeKeyframes.any { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                        "Mask Rotation" -> mc.rotationKeyframes.any { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                        "Mask Feather" -> mc.featherKeyframes.any { Math.abs(it.timeMs - relativeTimeMs) < 150L }
                        else -> false
                    }
                }
            }
        }
        
        val actionBtn = keyframeEditingToolbar?.findViewById<ImageButton>(R.id.btnKeyframeAction)
        if (hasKeyframe) {
            actionBtn?.setImageResource(R.drawable.ic_keyframe_remove)
        } else {
            actionBtn?.setImageResource(R.drawable.ic_keyframe_add)
        }
    }

    private fun updateDraggableOverlayFromKeyframes(globalTimeMs: Long) {
        val selectedId = viewModel.selectedOperationId.value
        val project = viewModel.project.value
        val slider = keyframeEditingToolbar?.findViewById<com.google.android.material.slider.Slider>(R.id.sliderKeyframeValue)
        val tvSliderValue = keyframeEditingToolbar?.findViewById<TextView>(R.id.tvSliderValue)
        val minVal = slider?.valueFrom ?: 0.0f
        val maxVal = slider?.valueTo ?: 100.0f

        if (selectedId != null && project != null) {
            val op = project.operations.find { it.id == selectedId }
            when (op) {
                is EditOperation.AddImageOverlay -> {
                    val start = op.startTimeMs ?: 0L
                    val relativeTimeMs = globalTimeMs - start
                    val interpolatedPos = if (op.positionKeyframes.isNotEmpty()) {
                        KeyframeInterpolator.position(op.positionKeyframes, relativeTimeMs, op.relativeX, op.relativeY)
                    } else {
                        Pair(op.relativeX, op.relativeY)
                    }
                    val interpolatedOpacity = if (op.opacityKeyframes.isNotEmpty()) {
                        KeyframeInterpolator.value(op.opacityKeyframes, relativeTimeMs, op.opacity)
                    } else {
                        op.opacity
                    }
                    
                    val evaluatedMask = op.maskConfig.evaluatedAt(relativeTimeMs)
                    
                    draggableImageOverlay?.setProperties(
                        interpolatedPos.first,
                        interpolatedPos.second,
                        op.relativeWidth,
                        op.relativeHeight,
                        op.rotationAngle,
                        interpolatedOpacity,
                        op.isMirrored
                    )
                    draggableImageOverlay?.maskConfig = evaluatedMask
                    draggableImageOverlay?.isMaskEditingMode = evaluatedMask.shape != EditOperation.MaskShape.NONE

                    if (activeKeyframeProperty == "Opacity") {
                        val progress = (interpolatedOpacity * 100).toInt()
                        slider?.value = progress.toFloat().coerceIn(minVal, maxVal)
                        tvSliderValue?.text = "$progress%"
                    } else if (activeKeyframeProperty == "Speed") {
                        val speed = if (op.speedKeyframes.isNotEmpty()) {
                            KeyframeInterpolator.value(op.speedKeyframes, relativeTimeMs, 1.0f)
                        } else {
                            1.0f
                        }
                        val safeSpeed = speed.coerceIn(0.25f, 4.0f)
                        val steps = Math.round((safeSpeed - 0.25f) / 0.05f)
                        val steppedSpeed = 0.25f + (steps * 0.05f)
                        slider?.value = steppedSpeed.coerceIn(minVal, maxVal)
                        tvSliderValue?.text = String.format(java.util.Locale.US, "%.2fx", steppedSpeed)
                    } else if (activeKeyframeProperty == "Mask Size") {
                        val sizeVal = evaluatedMask.getInterpolatedSize(relativeTimeMs)
                        val roundedSize = Math.round(sizeVal).toFloat().coerceIn(minVal, maxVal)
                        slider?.value = roundedSize
                        tvSliderValue?.text = "${roundedSize.toInt()}%"
                    } else if (activeKeyframeProperty == "Mask Rotation") {
                        val rotVal = evaluatedMask.getInterpolatedRotation(relativeTimeMs)
                        val roundedRot = Math.round(rotVal).toFloat().coerceIn(minVal, maxVal)
                        slider?.value = roundedRot
                        tvSliderValue?.text = "${roundedRot.toInt()}°"
                    } else if (activeKeyframeProperty == "Mask Feather") {
                        val featherVal = evaluatedMask.getInterpolatedFeather(relativeTimeMs)
                        val roundedFeather = Math.round(featherVal).toFloat().coerceIn(minVal, maxVal)
                        slider?.value = roundedFeather
                        tvSliderValue?.text = "${roundedFeather.toInt()}%"
                    }
                }
                is EditOperation.AddText -> {
                    val start = op.startTimeMs ?: 0L
                    val relativeTimeMs = globalTimeMs - start
                    val interpolatedPos = if (op.positionKeyframes.isNotEmpty()) {
                        KeyframeInterpolator.position(op.positionKeyframes, relativeTimeMs, op.relativeX ?: 0.5f, op.relativeY ?: 0.5f)
                    } else {
                        Pair(op.relativeX ?: 0.5f, op.relativeY ?: 0.5f)
                    }
                    val interpolatedOpacity = if (op.opacityKeyframes.isNotEmpty()) {
                        KeyframeInterpolator.value(op.opacityKeyframes, relativeTimeMs, op.opacity)
                    } else {
                        op.opacity
                    }
                    
                    draggableTextOverlay?.setProperties(
                        interpolatedPos.first,
                        interpolatedPos.second,
                        interpolatedOpacity
                    )
                    
                    if (activeKeyframeProperty == "Opacity") {
                        val progress = (interpolatedOpacity * 100).toInt()
                        slider?.value = progress.toFloat().coerceIn(minVal, maxVal)
                        tvSliderValue?.text = "$progress%"
                    }
                }
                else -> {}
            }
        } else {
            val videoIdx = selectedVideoIndex
            if (videoIdx != null && videoIdx >= 0) {
                val sequenceItems = getSequenceItems()
                val item = sequenceItems.getOrNull(videoIdx)
                if (item != null) {
                    val accumulatedStartMs = sequenceItems.take(videoIdx).sumOf { it.trimmedDurationMs }
                    val relativeTimeMs = globalTimeMs - accumulatedStartMs
                    val evaluatedMask = item.maskConfig.evaluatedAt(relativeTimeMs)
                    
                    mainVideoMaskContainer?.maskConfig = evaluatedMask
                    videoMaskOverlayView?.maskConfig = evaluatedMask

                    if (activeKeyframeProperty == "Mask Size") {
                        val sizeVal = evaluatedMask.getInterpolatedSize(relativeTimeMs)
                        val roundedSize = Math.round(sizeVal).toFloat().coerceIn(minVal, maxVal)
                        slider?.value = roundedSize
                        tvSliderValue?.text = "${roundedSize.toInt()}%"
                    } else if (activeKeyframeProperty == "Mask Rotation") {
                        val rotVal = evaluatedMask.getInterpolatedRotation(relativeTimeMs)
                        val roundedRot = Math.round(rotVal).toFloat().coerceIn(minVal, maxVal)
                        slider?.value = roundedRot
                        tvSliderValue?.text = "${roundedRot.toInt()}°"
                    } else if (activeKeyframeProperty == "Mask Feather") {
                        val featherVal = evaluatedMask.getInterpolatedFeather(relativeTimeMs)
                        val roundedFeather = Math.round(featherVal).toFloat().coerceIn(minVal, maxVal)
                        slider?.value = roundedFeather
                        tvSliderValue?.text = "${roundedFeather.toInt()}%"
                    }
                }
            }
        }
        updateKeyframeActionButtonState(globalTimeMs)
    }

    private fun showMaskBottomSheet() {
        val isMainVideo = selectedVideoIndex != null && videoEditingToolbar?.visibility == View.VISIBLE
        val target = if (isMainVideo) {
            object : com.antoniopennino.thecut.delegates.MaskEditorDelegate.MaskTarget {
                override val initialMask: EditOperation.MaskConfig = run {
                    val idx = selectedVideoIndex!!
                    val items = getSequenceItems()
                    if (idx >= 0 && idx < items.size) items[idx].maskConfig else EditOperation.MaskConfig()
                }
                override fun onEditingStarted(mask: EditOperation.MaskConfig) {
                    videoMaskOverlayView?.maskConfig = mask
                    videoMaskOverlayView?.isEditingMode = true
                }
                override fun preview(mask: EditOperation.MaskConfig) {
                    videoMaskOverlayView?.maskConfig = mask
                    videoMaskOverlayView?.isEditingMode = true
                    videoMaskOverlayView?.invalidate()
                    mainVideoMaskContainer?.maskConfig = mask
                    videoMaskOverlayView?.onMaskChanged?.invoke(mask)
                }
                override fun commit(mask: EditOperation.MaskConfig) {
                    videoMaskOverlayView?.isEditingMode = false
                    selectedVideoIndex?.let { index ->
                        viewModel.updateMergeItemMask(index, mask)
                        mainVideoMaskContainer?.maskConfig = mask
                    }
                }
            }
        } else {
            object : com.antoniopennino.thecut.delegates.MaskEditorDelegate.MaskTarget {
                override val initialMask: EditOperation.MaskConfig =
                    draggableImageOverlay?.maskConfig ?: EditOperation.MaskConfig()
                override fun onEditingStarted(mask: EditOperation.MaskConfig) {
                    draggableImageOverlay?.isMaskEditingMode = mask.shape != EditOperation.MaskShape.NONE
                }
                override fun preview(mask: EditOperation.MaskConfig) {
                    draggableImageOverlay?.maskConfig = mask
                    draggableImageOverlay?.isMaskEditingMode = mask.shape != EditOperation.MaskShape.NONE
                    draggableImageOverlay?.invalidate()
                    draggableImageOverlay?.onMaskChanged?.invoke(mask)
                }
                override fun commit(mask: EditOperation.MaskConfig) {
                    draggableImageOverlay?.isMaskEditingMode = false
                    draggableImageOverlay?.maskConfig = mask
                    draggableImageOverlay?.invalidate()
                    val selectedId = viewModel.selectedOperationId.value ?: return
                    val op = viewModel.project.value?.operations
                        ?.find { (it as? EditOperation.AddImageOverlay)?.id == selectedId } as? EditOperation.AddImageOverlay
                    if (op != null) {
                        viewModel.updateOperation(op.copy(maskConfig = mask))
                    }
                }
            }
        }
        maskEditorDelegate.show(target)
    }

    companion object {
        private const val TAG = "VideoEditingActivity"
        private const val PICK_VIDEO_REQUEST = 1
        private const val PICK_AUDIO_REQUEST = 2
        private const val PICK_IMAGE_REQUEST = 3
        private const val PICK_SRT_REQUEST = 4
        private const val PICK_DIRECTORY_REQUEST = 5
        private const val PICK_BACKGROUND_IMAGE_REQUEST = 6
    }
}



