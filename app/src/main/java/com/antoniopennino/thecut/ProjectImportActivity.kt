package com.antoniopennino.thecut

import android.content.Intent
import com.antoniopennino.thecut.services.FFmpegRenderEngine
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.collection.LruCache
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import com.antoniopennino.thecut.models.EditOperation
import com.antoniopennino.thecut.models.EditRecipe
import com.antoniopennino.thecut.utils.ProjectSerializer
import com.antoniopennino.thecut.utils.setBounceClickListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class ProjectImportActivity : AppCompatActivity() {

    private val TAG = "ProjectImportActivity"

    // Top action bar
    private lateinit var btnClose: ImageView
    private lateinit var btnNext: com.google.android.material.button.MaterialButton

    // Hero Header
    private lateinit var tvProjectTitle: TextView
    private lateinit var tvProjectDuration: TextView
    private lateinit var tvProjectClipsCount: TextView
    private lateinit var tvProjectStatus: TextView

    // Main section
    private lateinit var tvOverallProgress: TextView

    // Row category headers & card containers
    private lateinit var cardPrimaryVideo: View
    private lateinit var layoutPrimaryHeader: View
    private lateinit var tvPrimaryCount: TextView
    private lateinit var cardMergedVideos: View
    private lateinit var layoutMergedHeader: View
    private lateinit var tvMergedCount: TextView
    private lateinit var cardAudioTracks: View
    private lateinit var layoutAudioHeader: View
    private lateinit var tvAudioCount: TextView
    private lateinit var cardOverlays: View
    private lateinit var layoutOverlaysHeader: View
    private lateinit var tvOverlaysCount: TextView

    // RecyclerViews
    private lateinit var rvPrimaryVideo: RecyclerView
    private lateinit var rvMergedVideos: RecyclerView
    private lateinit var rvAudioTracks: RecyclerView
    private lateinit var rvOverlays: RecyclerView

    private var projectUri: Uri? = null
    private var editRecipe: EditRecipe? = null

    private var dependencies = mutableListOf<MediaDependency>()
    private var currentReplacingDependencyId: String? = null
    private val thumbnailCache = LruCache<String, Bitmap>(30)

    enum class DependencyType { PRIMARY, MERGE, AUDIO, OVERLAY }

    data class MediaDependency(
        val id: String,
        val type: DependencyType,
        val originalUri: Uri,
        val name: String,
        var currentUri: Uri?,
        var isFound: Boolean = false,
        val operationId: String? = null,
        val mergeIndex: Int = -1,
        val requiredDurationMs: Long = 0L
    )

    private lateinit var searchFiles: android.widget.Button
    private val chosenBatch = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        if (it.isNotEmpty()) scanBatch(it.distinct())
    }

    private fun chooseBatch() = chosenBatch.launch(arrayOf("image/*","video/*","audio/*"))

    private data class Source(val uri: Uri, val name: String, val date: Long,
        val kind: String, val duration: Long, val thumb: Bitmap?)
    private data class Slot(val dep: MediaDependency, val kind: String, val duration: Long)

    private fun missingSlots(): List<Slot> {
        val ops = editRecipe?.operations ?: return emptyList()
        val clips = ops.filterIsInstance<EditOperation.Merge>().flatMap { it.items }
        val sounds = ops.filterIsInstance<EditOperation.AddBackgroundAudio>()
        return dependencies.filterNot { it.isFound }.distinctBy { it.originalUri }.map { d ->
            val uri = d.originalUri
            val name = uri.lastPathSegment.orEmpty().lowercase()
            val item = clips.firstOrNull { it.uri == uri }
            val sound = sounds.firstOrNull { it.audioUri == uri }
            val kind = when {
                sound != null -> "Audio"
                name.startsWith("gif_") || name.endsWith(".gif") -> "GIF"
                item?.isImage == true || name.substringAfterLast('.') in listOf("jpg","jpeg","png","webp") -> "Imagen"
                else -> "Video"
            }
            val duration = if (kind == "Imagen") 0L else sound?.originalDurationMs ?: item?.durationMs ?: 0L
            Slot(d,kind,duration)
        }
    }

    private fun downloads(): List<Uri> {
        if (android.os.Build.VERSION.SDK_INT < 29) return emptyList()
        val collection = android.provider.MediaStore.Files.getContentUri("external")
        val files = mutableListOf<Uri>()
        runCatching {
            contentResolver.query(collection,arrayOf("_id"),
                "relative_path LIKE ? AND (mime_type LIKE ? OR mime_type LIKE ? OR mime_type LIKE ?)",
                arrayOf("Download/%","image/%","audio/%","video/%"),"date_modified ASC")?.use { cursor ->
                while (cursor.moveToNext()) files.add(android.content.ContentUris.withAppendedId(collection,cursor.getLong(0)))
            }
        }
        return files
    }

    private fun inspectMedia(uri: Uri, kinds: Set<String>): Source? {
        var name = uri.lastPathSegment.orEmpty()
        var date = 0L
        contentResolver.query(uri,null,null,null,null)?.use { c ->
            if (c.moveToFirst()) {
                val n = c.getColumnIndex("_display_name")
                if (n >= 0) name = c.getString(n) ?: name
                for (key in listOf("last_modified","date_modified","date_added")) {
                    val i = c.getColumnIndex(key)
                    if (i >= 0 && c.getLong(i) > 0L) {
                        date = c.getLong(i) * (if (key == "last_modified") 1L else 1000L)
                        break
                    }
                }
            }
        }
        val mime = contentResolver.getType(uri).orEmpty()
        val kind = when {
            name.endsWith(".gif",true) || mime == "image/gif" -> "GIF"
            mime.startsWith("audio/") -> "Audio"
            mime.startsWith("image/") -> "Imagen"
            mime.startsWith("video/") -> "Video"
            else -> return null
        }
        if (kind !in kinds) return null
        val duration = when (kind) {
            "GIF" -> contentResolver.openInputStream(uri)?.use { android.graphics.Movie.decodeStream(it)?.duration()?.toLong() } ?: 0L
            "Imagen" -> 0L
            else -> getMediaDurationMs(uri)
        }
        if (duration <= 0 && kind != "Imagen") return null
        val thumb = runCatching {
            if (kind == "Audio") null else if (android.os.Build.VERSION.SDK_INT >= 29)
                contentResolver.loadThumbnail(uri,android.util.Size(120,90),null) else null
        }.getOrNull() ?: if (kind == "GIF" || kind == "Imagen") {
            val opts = BitmapFactory.Options().apply { inSampleSize = 8 }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it,null,opts) }
        } else null
        return Source(uri,name,date,kind,duration,thumb)
    }

    private fun scanBatch(files: List<Uri>? = null, only: Uri? = null) {
        val slots = missingSlots().filter { only == null || it.dep.originalUri == only }
        val kinds = slots.map { it.kind }.toSet()
        val busy = com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setMessage("Buscando en Descargas…").setCancelable(false).show()
        lifecycleScope.launch {
            val candidates = withContext(Dispatchers.IO) {
                val all = files ?: downloads()
                all.mapIndexedNotNull { i, uri ->
                    if (i % 5 == 0) runOnUiThread { busy.setMessage("Revisando archivo ${i+1} de ${all.size}…") }
                    runCatching { inspectMedia(uri,kinds) }.getOrNull()
                }.sortedWith(compareBy<Source> { if (it.date == 0L) Long.MAX_VALUE else it.date }.thenBy { it.name })
            }
            busy.dismiss()
            val groups = slots.groupBy { it.kind to it.duration }
            val matches = groups.mapValues { mutableListOf<Source>() }
            for (file in candidates) {
                val key = groups.keys.filter { it.first == file.kind &&
                    (it.second == 0L || kotlin.math.abs(it.second-file.duration) <= 250L) }
                    .minByOrNull { if (it.second == 0L) Long.MAX_VALUE else kotlin.math.abs(it.second-file.duration) }
                if (key != null) matches.getValue(key).add(file)
            }
            if (matches.values.all { it.isEmpty() }) {
                com.google.android.material.dialog.MaterialAlertDialogBuilder(this@ProjectImportActivity)
                    .setMessage("No encontré coincidencias accesibles. Seleccioná juntos los GIF, videos o audios en Descargas para autorizar su lectura.")
                    .setPositiveButton("Seleccionar en bloque") { _, _ -> chooseBatch() }
                    .setNegativeButton("Cancelar",null).show()
            } else reviewMatches(groups,matches)
        }
    }

    private fun reviewMatches(groups: Map<Pair<String,Long>,List<Slot>>,
                              matches: Map<Pair<String,Long>,MutableList<Source>>) {
        val ctx = this
        val dp = resources.displayMetrics.density
        val content = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding((16*dp).toInt(),0,(16*dp).toInt(),0)
        }
        val scroll = android.widget.ScrollView(ctx).apply { addView(content) }
        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(ctx)
            .setTitle("Revisar coincidencias").setView(scroll)
            .setPositiveButton("Recuperar",null)
            .setNeutralButton("Elegir archivos") { _, _ -> chooseBatch() }
            .setNegativeButton("Cancelar",null).show()
        val applyButton = dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE)
        val links = linkedMapOf<Uri,Source>()
        fun draw() {
            links.clear()
            content.removeAllViews()
            fun label(message: String) = content.addView(TextView(ctx).apply {
                text = message
                setPadding(0,(10*dp).toInt(),0,(6*dp).toInt())
            })
            label("Orden por fecha de modificación. Revisá antes de recuperar. × excluye sin borrar, + reutiliza y ↑ cambia el orden. Solo se aplican grupos completos.")
            var extra = false
            for ((key,slots) in groups) {
                val list = matches.getValue(key)
                val duration = if (key.second == 0L) "" else formatDuration(key.second)
                val diff = list.size - slots.size
                if (diff > 0) extra = true
                val status = when {
                    diff > 0 -> "Excluí $diff"
                    diff < 0 -> "Faltan ${-diff}"
                    else -> "Listo"
                }
                label("${key.first} $duration · ${list.size} de ${slots.size} · $status")
                list.forEachIndexed { index, file ->
                    if (diff == 0) links[slots[index].dep.originalUri] = file
                    val row = android.widget.LinearLayout(ctx).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
                    content.addView(row)
                    val side = (40*dp).toInt()
                    file.thumb?.let { b -> row.addView(ImageView(ctx).apply { setImageBitmap(b) },side,side) }
                    val date = if (file.date == 0L) "Sin fecha" else java.text.SimpleDateFormat("dd/MM HH:mm:ss",java.util.Locale.getDefault()).format(java.util.Date(file.date))
                    row.addView(TextView(ctx).apply { text = "${index+1}. ${file.name}\n$date"; textSize = 12f },
                        android.widget.LinearLayout.LayoutParams(0,-2,1f))
                    fun action(symbol: String, click: () -> Unit) {
                        row.addView(android.widget.Button(ctx).apply {
                            text = symbol
                            setPadding(0,0,0,0)
                            setOnClickListener { click(); draw() }
                        },side,side)
                    }
                    if (index > 0) action("↑") { java.util.Collections.swap(list,index,index-1) }
                    if (diff < 0) action("+") { list.add(index+1,file) }
                    action("×") { list.removeAt(index) }
                }
            }
            applyButton.isEnabled = !extra && links.isNotEmpty()
            applyButton.text = "Recuperar (${links.size})"
        }
        draw()
        applyButton.setOnClickListener { dialog.dismiss(); importMatches(links) }
    }

    private var batchRecovered = false

    private fun importMatches(links: Map<Uri,Source>) {
        val recipe = editRecipe ?: return
        val busy = com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setMessage("Preparando archivos…").setCancelable(false).show()
        lifecycleScope.launch {
            val folder = File(filesDir,"nglv_media/relink_${java.util.UUID.randomUUID()}")
            val engine = FFmpegRenderEngine(this@ProjectImportActivity)
            try {
                val replacements = mutableMapOf<Uri,Uri>()
                val updated = withContext(Dispatchers.IO) {
                    check(folder.mkdirs())
                    fun output(prefix: String, ext: String = "mp4") = File(folder,"${prefix}_${java.util.UUID.randomUUID()}.$ext")
                    fun report(message: String) = runOnUiThread { busy.setMessage(message) }
                    val copied = mutableMapOf<Uri,Uri>()
                    for ((original,source) in links) {
                        val cached = copied[source.uri]
                        if (cached != null) {
                            replacements[original] = cached
                            continue
                        }
                        val title = "${replacements.size+1} de ${links.size} · ${source.name}"
                        report(title)
                        val ext = source.name.substringAfterLast('.',"bin").takeIf { it.matches(Regex("[A-Za-z0-9]{1,8}")) } ?: "bin"
                        val file = if (source.kind == "GIF") {
                            val target = output("gif")
                            val result = engine.generateVideoFromGif(source.uri,source.duration,target.absolutePath) {
                                percent -> report("$title\n$percent%")
                            }
                            check(result is FFmpegRenderEngine.RenderResult.Success)
                            target
                        } else {
                            val target = output("media",ext)
                            requireNotNull(contentResolver.openInputStream(source.uri)).use { from ->
                                target.outputStream().use { to -> check(from.copyTo(to) > 0L) }
                            }
                            target
                        }
                        check(file.length() > 0L)
                        copied[source.uri] = Uri.fromFile(file)
                        replacements[original] = Uri.fromFile(file)
                    }
                    suspend fun rebuild(uri: Uri, start: Long, end: Long, rate: Float, reverse: Boolean): Uri {
                        require(rate in 0.05f..100f && end > start)
                        report("Restaurando velocidad y cortes…")
                        var path = requireNotNull(uri.path)
                        if (rate != 1f) {
                            val dest = output("proxy_speed")
                            check(engine.generateSpeedProxy(path,start,end,rate,dest.absolutePath) is FFmpegRenderEngine.RenderResult.Success)
                            path = dest.absolutePath
                        }
                        if (reverse) {
                            val dest = output("proxy_reverse")
                            val from = if (rate == 1f) start else 0L
                            check(engine.reverseVideo(path,from,from+((end-start)/rate).toLong(),dest.absolutePath) is FFmpegRenderEngine.RenderResult.Success)
                            path = dest.absolutePath
                        }
                        return Uri.fromFile(File(path))
                    }
                    val main = replacements[recipe.sourceUri]
                    val trim = recipe.operations.filterIsInstance<EditOperation.Trim>().lastOrNull()
                    val rate = recipe.operations.filterIsInstance<EditOperation.SpeedMain>().lastOrNull()?.speed ?: 1f
                    val ops = recipe.operations.map { op ->
                        when {
                            op is EditOperation.Merge -> op.copy(items = op.items.map { item ->
                                val local = replacements[item.uri]
                                if (local == null) item else {
                                    val proxy = if (item.speed != 1f || item.isReversed)
                                        rebuild(local,item.trimStartMs,item.trimEndMs,item.speed,item.isReversed) else null
                                    item.copy(proxyUri=proxy,proxyOffsetMs=0L,scrubProxyUri=null)
                                }
                            })
                            main != null && op is EditOperation.SpeedMain && op.speed != 1f ->
                                op.copy(proxyUri=rebuild(main,trim?.startMs ?: 0L,trim?.endMs ?: getMediaDurationMs(main),op.speed,false),proxyOffsetMs=0L)
                            main != null && op is EditOperation.ReverseMain && op.isReversed ->
                                op.copy(proxyUri=rebuild(main,trim?.startMs ?: 0L,trim?.endMs ?: getMediaDurationMs(main),rate,true))
                            else -> op
                        }
                    }
                    recipe.copy(operations=ops)
                }
                editRecipe = updated
                batchRecovered = true
                dependencies.forEach { dep ->
                    replacements[dep.originalUri]?.let { dep.currentUri = it; dep.isFound = true }
                }
                updateUi()
                if (dependencies.all { it.isFound }) loadProject()
            } catch (e: Exception) {
                Log.e(TAG,"No se pudo recuperar el lote",e)
                if (editRecipe === recipe) folder.deleteRecursively()
                Toast.makeText(this@ProjectImportActivity,"Falló la recuperación. El original sigue intacto.",Toast.LENGTH_LONG).show()
            } finally { busy.dismiss() }
        }
    }

    private fun handleSelectedUri(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to take persistable permission", e)
        }
        
        val depId = currentReplacingDependencyId
        if (depId != null) {
            val dep = dependencies.find { it.id == depId }
            if (dep != null) {
                if (dep.originalUri.lastPathSegment?.startsWith("gif_") == true &&
                    contentResolver.getType(uri) == "image/gif") {
                    currentReplacingDependencyId = null
                    scanBatch(listOf(uri), dep.originalUri)
                    return
                }
                val uploadedDurationMs = getMediaDurationMs(uri)
                val requiredDurationMs = dep.requiredDurationMs

                if (requiredDurationMs > 0L && uploadedDurationMs > 0L && (uploadedDurationMs + 1500L) < requiredDurationMs) {
                    val reqStr = formatDuration(requiredDurationMs)
                    val upStr = formatDuration(uploadedDurationMs)
                    com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                        .setTitle("Clip Duration Warning")
                        .setMessage("Selected clip ($upStr) is shorter than required ($reqStr). Do you want to use it anyway?")
                        .setPositiveButton("Use Anyway") { _, _ ->
                            resolveMissing(dep,uri)
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                } else {
                    resolveMissing(dep,uri)
                }
            }
        }
        currentReplacingDependencyId = null
    }

    private val pickMediaLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) {
                handleSelectedUri(uri)
            }
        }

    private fun replaceMedia(dep: MediaDependency, vararg mimeTypes: String) {
        currentReplacingDependencyId = dep.id
        val targetType = when (dep.type) {
            DependencyType.AUDIO -> com.antoniopennino.thecut.customviews.MediaPickerBottomSheet.MediaType.AUDIO
            DependencyType.OVERLAY -> com.antoniopennino.thecut.customviews.MediaPickerBottomSheet.MediaType.IMAGE
            else -> com.antoniopennino.thecut.customviews.MediaPickerBottomSheet.MediaType.VIDEO
        }
        val picker = com.antoniopennino.thecut.customviews.MediaPickerBottomSheet().apply {
            initialMediaType = targetType
            showCategoryTabs = false
            onMediaSelectedListener = { uri ->
                handleSelectedUri(uri)
            }
            onBrowseSystemFoldersRequested = {
                val types = if (mimeTypes.isNotEmpty()) Array(mimeTypes.size) { mimeTypes[it] } else arrayOf("*/*")
                pickMediaLauncher.launch(types)
            }
        }
        picker.show(supportFragmentManager, "MediaPickerBottomSheet")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_project_import)

        // Top bar
        btnClose = findViewById(R.id.btnClose)
        btnNext = findViewById(R.id.btnNext)

        // Hero
        tvProjectTitle = findViewById(R.id.tvProjectTitle)
        tvProjectDuration = findViewById(R.id.tvProjectDuration)
        tvProjectClipsCount = findViewById(R.id.tvProjectClipsCount)
        tvProjectStatus = findViewById(R.id.tvProjectStatus)
        searchFiles = android.widget.Button(this).apply {
            text = "Buscar archivos automáticamente"
            isAllCaps = false
            visibility = View.GONE
            setOnClickListener { scanBatch() }
        }
        (tvProjectStatus.parent as ViewGroup).addView(searchFiles,ViewGroup.LayoutParams(-1,-2))

        // Main section
        tvOverallProgress = findViewById(R.id.tvOverallProgress)

        // Headers & Cards
        cardPrimaryVideo = findViewById(R.id.cardPrimaryVideo)
        layoutPrimaryHeader = findViewById(R.id.layoutPrimaryHeader)
        tvPrimaryCount = findViewById(R.id.tvPrimaryCount)
        cardMergedVideos = findViewById(R.id.cardMergedVideos)
        layoutMergedHeader = findViewById(R.id.layoutMergedHeader)
        tvMergedCount = findViewById(R.id.tvMergedCount)
        cardAudioTracks = findViewById(R.id.cardAudioTracks)
        layoutAudioHeader = findViewById(R.id.layoutAudioHeader)
        tvAudioCount = findViewById(R.id.tvAudioCount)
        cardOverlays = findViewById(R.id.cardOverlays)
        layoutOverlaysHeader = findViewById(R.id.layoutOverlaysHeader)
        tvOverlaysCount = findViewById(R.id.tvOverlaysCount)

        // Recyclers
        rvPrimaryVideo = findViewById(R.id.rvPrimaryVideo)
        rvMergedVideos = findViewById(R.id.rvMergedVideos)
        rvAudioTracks = findViewById(R.id.rvAudioTracks)
        rvOverlays = findViewById(R.id.rvOverlays)

        btnClose.setBounceClickListener { finish() }
        btnNext.setBounceClickListener {
            if (btnNext.isEnabled) {
                loadProject()
            }
        }

        projectUri = intent.getParcelableExtra("PROJECT_URI")
        if (projectUri == null) {
            Toast.makeText(this, R.string.str_toast_no_project_uri, Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        try {
            contentResolver.takePersistableUriPermission(
                projectUri!!,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (e: Exception) {
            Log.d(TAG, "Could not take persistable URI permission for projectUri: ${e.message}")
        }

        loadRecipe()
    }

    private fun loadRecipe() {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                requireNotNull(contentResolver.openInputStream(requireNotNull(projectUri))).buffered().use { input ->
                    input.mark(4)
                    val portable = input.read() == 80 && input.read() == 75
                    input.reset()
                    if (portable) {
                        withContext(Dispatchers.Main) {
                            btnNext.isEnabled = false
                            tvProjectStatus.text = "Recuperando archivos del proyecto…"
                        }
                        val local = PortableProject.unpack(this@ProjectImportActivity, input) { count, total ->
                            runOnUiThread { tvOverallProgress.text = "Recuperando $count de $total" }
                        }
                        projectUri = local
                        editRecipe = File(requireNotNull(local.path)).bufferedReader().use {
                            ProjectSerializer.deserialize(it)
                        }
                    } else {
                        editRecipe = input.bufferedReader().use { ProjectSerializer.deserialize(it) }
                    }
                }

                if (editRecipe != null) {
                    extractDependencies()
                    checkDependenciesExistence()
                    withContext(Dispatchers.Main) {
                        if (dependencies.all { it.isFound }) {
                            loadProject()
                        } else {
                            updateHeroMetadata()
                            updateUi()
                        }
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@ProjectImportActivity, R.string.str_toast_parse_project_failed, Toast.LENGTH_SHORT).show()
                        finish()
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error loading project", e)
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@ProjectImportActivity, R.string.str_toast_load_project_error, Toast.LENGTH_SHORT).show()
                    finish()
                }
            }
        }
    }

    private fun updateHeroMetadata() {
        val recipe = editRecipe ?: return
        val rawName = recipe.sourceName.ifBlank { "Import Project" }
        tvProjectTitle.text = rawName

        val primaryDur = dependencies.firstOrNull { it.type == DependencyType.PRIMARY }?.requiredDurationMs ?: 0L
        val mergeDur = dependencies.filter { it.type == DependencyType.MERGE }.sumOf { it.requiredDurationMs }
        val totalMs = primaryDur + mergeDur

        val formattedDur = formatDuration(totalMs).ifEmpty { "0.0s" }
        tvProjectDuration.text = "$formattedDur Total"
        tvProjectClipsCount.text = "${dependencies.size} clips"
    }

    private fun getMediaDurationMs(uri: Uri?): Long {
        if (uri == null) return 0L
        return try {
            contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                val retriever = MediaMetadataRetriever()
                retriever.setDataSource(pfd.fileDescriptor)
                val durationStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                retriever.release()
                durationStr?.toLong() ?: 0L
            } ?: 0L
        } catch (e: Exception) {
            0L
        }
    }

    private fun formatDuration(ms: Long): String {
        if (ms <= 0L) return ""
        return if (ms < 60000L) {
            val secsInt = (ms / 1000)
            val msRem = (ms % 1000) / 100
            if (msRem > 0) String.format("%.1fs", ms / 1000.0f) else "${secsInt}s"
        } else {
            val mins = (ms / 60000)
            val secs = ((ms % 60000) / 1000)
            String.format("%d:%02d", mins, secs)
        }
    }

    private fun extractDependencies() {
        dependencies.clear()
        val recipe = editRecipe ?: return

        // Primary Video
        val primaryTrim = recipe.operations.filterIsInstance<EditOperation.Trim>().firstOrNull()
        val primaryReqDuration = if (primaryTrim != null) {
            primaryTrim.endMs - primaryTrim.startMs
        } else {
            getMediaDurationMs(recipe.sourceUri)
        }

        dependencies.add(
            MediaDependency(
                id = "primary",
                type = DependencyType.PRIMARY,
                originalUri = recipe.sourceUri,
                name = recipe.sourceName,
                currentUri = recipe.sourceUri,
                requiredDurationMs = primaryReqDuration
            )
        )

        // Operations
        recipe.operations.forEach { op ->
            when (op) {
                is EditOperation.Merge -> {
                    op.items.forEachIndexed { index, item ->
                        val reqDur = if (item.trimmedDurationMs > 0L) item.trimmedDurationMs else item.trimEndMs - item.trimStartMs
                        dependencies.add(
                            MediaDependency(
                                id = "merge_${op.id}_$index",
                                type = DependencyType.MERGE,
                                originalUri = item.uri,
                                name = item.uri.lastPathSegment ?: "merge_video.mp4",
                                currentUri = item.uri,
                                operationId = op.id,
                                mergeIndex = index,
                                requiredDurationMs = if (reqDur > 0L) reqDur else getMediaDurationMs(item.uri)
                            )
                        )
                    }
                }
                is EditOperation.AddBackgroundAudio -> {
                    val reqDur = if (op.internalEndMs > op.internalStartMs) {
                        op.internalEndMs - op.internalStartMs
                    } else {
                        (op.endTimeMs ?: 0L) - (op.startTimeMs ?: 0L)
                    }
                    dependencies.add(
                        MediaDependency(
                            id = "audio_${op.id}",
                            type = DependencyType.AUDIO,
                            originalUri = op.audioUri,
                            name = op.audioUri.lastPathSegment ?: "audio.m4a",
                            currentUri = op.audioUri,
                            operationId = op.id,
                            requiredDurationMs = if (reqDur > 0L) reqDur else getMediaDurationMs(op.audioUri)
                        )
                    )
                }
                is EditOperation.AddImageOverlay -> {
                    val isVideo = op.imageUri.toString().endsWith(".mp4", true) || contentResolver.getType(op.imageUri)?.startsWith("video/") == true
                    val reqDur = if (isVideo) {
                        val durationFromTimes = (op.endTimeMs ?: 0L) - (op.startTimeMs ?: 0L)
                        if (durationFromTimes > 0L) durationFromTimes else getMediaDurationMs(op.imageUri)
                    } else {
                        0L // Image overlays have no minimum duration requirement
                    }
                    dependencies.add(
                        MediaDependency(
                            id = "overlay_${op.id}",
                            type = DependencyType.OVERLAY,
                            originalUri = op.imageUri,
                            name = op.imageUri.lastPathSegment ?: "overlay.png",
                            currentUri = op.imageUri,
                            operationId = op.id,
                            requiredDurationMs = reqDur
                        )
                    )
                }
                else -> {}
            }
        }
    }

    private fun checkDependenciesExistence() {
        dependencies.forEach { dep ->
            if (!checkUriExists(dep.currentUri)) {
                // Android can change the base path of app files after a restore.
                val name = dep.originalUri.lastPathSegment.orEmpty()
                if (name.isNotBlank() && '/' !in name && name != "." && name != "..") {
                    val matches = listOf(File(filesDir,"nglv_media"),filesDir,cacheDir)
                        .map { File(it,name) }.filter { it.isFile && it.canRead() && it.length() > 0 }
                    matches.singleOrNull()?.let { dep.currentUri = Uri.fromFile(it) }
                }
            }
            dep.isFound = checkUriExists(dep.currentUri)
        }
    }

    private fun checkUriExists(uri: Uri?): Boolean {
        if (uri == null) return false
        return try {
            if (uri.scheme == "file") {
                File(uri.path ?: "").let { it.isFile && it.canRead() && it.length() > 0 }
            } else {
                contentResolver.openInputStream(uri)?.use { it.read() != -1 } ?: false
            }
        } catch (e: Exception) {
            false
        }
    }

    private fun resolveMissing(dep: MediaDependency, uri: Uri) {
        dependencies.filter { it.originalUri == dep.originalUri }.forEach {
            it.currentUri = uri
            it.isFound = true
        }
        updateUi()
    }

    private fun setupRecyclerViews(missing: List<MediaDependency>) {
        rvPrimaryVideo.adapter = DependencyAdapter(missing.filter { it.type == DependencyType.PRIMARY }) { dep ->
            replaceMedia(dep, "video/*", "image/*")
        }
        
        val mergeDeps = missing.filter { it.type == DependencyType.MERGE }
        if (mergeDeps.isNotEmpty()) {
            layoutMergedHeader.visibility = View.VISIBLE
            rvMergedVideos.visibility = View.VISIBLE
            rvMergedVideos.adapter = DependencyAdapter(mergeDeps) { dep -> replaceMedia(dep, "video/*", "image/*") }
        }

        val audioDeps = missing.filter { it.type == DependencyType.AUDIO }
        if (audioDeps.isNotEmpty()) {
            layoutAudioHeader.visibility = View.VISIBLE
            rvAudioTracks.visibility = View.VISIBLE
            rvAudioTracks.adapter = DependencyAdapter(audioDeps) { dep -> replaceMedia(dep, "audio/*") }
        }

        val overlayDeps = missing.filter { it.type == DependencyType.OVERLAY }
        if (overlayDeps.isNotEmpty()) {
            layoutOverlaysHeader.visibility = View.VISIBLE
            rvOverlays.visibility = View.VISIBLE
            rvOverlays.adapter = DependencyAdapter(overlayDeps) { dep -> replaceMedia(dep, "image/*", "video/*") }
        }
    }

    private fun updateUi() {
        val missing = dependencies.filterNot { it.isFound }.distinctBy { it.originalUri }
        searchFiles.visibility = if (missing.isEmpty()) View.GONE else View.VISIBLE
        setupRecyclerViews(missing)
        val totalCount = dependencies.distinctBy { it.originalUri }.size
        val foundTotal = totalCount - missing.size
        val missingCount = totalCount - foundTotal

        tvOverallProgress.text = if (missingCount == 0) "Todo listo" else "Faltan $missingCount de $totalCount"

        if (missingCount == 0) {
            tvOverallProgress.setTextColor(ContextCompat.getColor(this, R.color.colorSecondary))
            tvProjectStatus.text = getString(R.string.str_files_all_found)
            tvProjectStatus.setTextColor(ContextCompat.getColor(this, R.color.colorSecondary))
            
            btnNext.isEnabled = true
            btnNext.alpha = 1.0f
            btnNext.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.colorPrimary))
        } else {
            tvOverallProgress.setTextColor(ContextCompat.getColor(this, R.color.colorPrimary))
            tvProjectStatus.text = "Faltan $missingCount archivos. Buscá en Descargas o seleccioná los originales juntos."
            tvProjectStatus.setTextColor(ContextCompat.getColor(this, R.color.colorPrimary))
            
            btnNext.isEnabled = false
            btnNext.alpha = 0.4f
            btnNext.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.surfaceContainerHigh))
        }

        val primaryDeps = missing.filter { it.type == DependencyType.PRIMARY }
        tvPrimaryCount.text = primaryDeps.size.toString()
        cardPrimaryVideo.visibility = if (primaryDeps.isNotEmpty()) View.VISIBLE else View.GONE

        val mergedDeps = missing.filter { it.type == DependencyType.MERGE }
        tvMergedCount.text = mergedDeps.size.toString()
        cardMergedVideos.visibility = if (mergedDeps.isNotEmpty()) View.VISIBLE else View.GONE

        val audioDeps = missing.filter { it.type == DependencyType.AUDIO }
        tvAudioCount.text = audioDeps.size.toString()
        cardAudioTracks.visibility = if (audioDeps.isNotEmpty()) View.VISIBLE else View.GONE

        val overlayDeps = missing.filter { it.type == DependencyType.OVERLAY }
        tvOverlaysCount.text = overlayDeps.size.toString()
        cardOverlays.visibility = if (overlayDeps.isNotEmpty()) View.VISIBLE else View.GONE

        rvPrimaryVideo.adapter?.notifyDataSetChanged()
        rvMergedVideos.adapter?.notifyDataSetChanged()
        rvAudioTracks.adapter?.notifyDataSetChanged()
        rvOverlays.adapter?.notifyDataSetChanged()
    }

    private fun loadProject() {
        lifecycleScope.launch(Dispatchers.IO) {
            val recipe = editRecipe ?: return@launch
            
            val primaryDep = dependencies.find { it.type == DependencyType.PRIMARY }
            val newSourceUri = primaryDep?.currentUri ?: recipe.sourceUri
            val newSourceName = if (newSourceUri == recipe.sourceUri) recipe.sourceName
                else newSourceUri.lastPathSegment ?: recipe.sourceName

            val newOps = recipe.operations.map { op ->
                when (op) {
                    is EditOperation.SpeedMain -> {
                        if (op.proxyUri != null && !checkUriExists(op.proxyUri)) op.copy(proxyUri = null) else op
                    }
                    is EditOperation.ReverseMain -> {
                        if (op.proxyUri != null && !checkUriExists(op.proxyUri)) op.copy(proxyUri = null) else op
                    }
                    is EditOperation.Merge -> {
                        val newItems = op.items.mapIndexed { index, item ->
                            val dep = dependencies.find { it.operationId == op.id && it.mergeIndex == index }
                            val newUri = if (dep != null && dep.currentUri != null) dep.currentUri!! else item.uri
                            val newProxy = if (item.proxyUri != null && !checkUriExists(item.proxyUri)) null else item.proxyUri
                            item.copy(uri = newUri, proxyUri = newProxy)
                        }
                        op.copy(items = newItems)
                    }
                    is EditOperation.AddBackgroundAudio -> {
                        val dep = dependencies.find { it.operationId == op.id }
                        if (dep != null && dep.currentUri != null) op.copy(audioUri = dep.currentUri!!) else op
                    }
                    is EditOperation.AddImageOverlay -> {
                        val dep = dependencies.find { it.operationId == op.id }
                        if (dep != null && dep.currentUri != null) op.copy(imageUri = dep.currentUri!!) else op
                    }
                    else -> op
                }
            }

            val updatedRecipe = recipe.copy(
                sourceUri = newSourceUri,
                sourceName = newSourceName,
                operations = newOps,
                lastModifiedAt = System.currentTimeMillis()
            )

            if (batchRecovered) {
                try {
                    val dir = com.antoniopennino.thecut.utils.ProjectStorageManager.getProjectsDirectory(this@ProjectImportActivity)
                    val file = File(dir,"Recuperado_${System.currentTimeMillis()}.nglv")
                    val tmp = File.createTempFile("relink",".tmp",dir)
                    tmp.writeText(ProjectSerializer.serialize(updatedRecipe))
                    check(tmp.renameTo(file))
                    projectUri = Uri.fromFile(file)
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@ProjectImportActivity,"No se pudo guardar la copia recuperada",Toast.LENGTH_LONG).show()
                    }
                    return@launch
                }
            } else if (newSourceUri != recipe.sourceUri || newOps != recipe.operations) try {
                val json = ProjectSerializer.serialize(updatedRecipe)
                if (json.isNotBlank() && json.startsWith("{")) {
                    val tempFile = File.createTempFile("project_save_", ".tmp", cacheDir)
                    tempFile.writeText(json)
                    contentResolver.openOutputStream(projectUri!!, "wt")?.use { out ->
                        tempFile.inputStream().use { input ->
                            input.copyTo(out)
                        }
                    }
                    tempFile.delete()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to save updated project", e)
            }
            
            // Check for heavy videos and trigger ProxyGenerationService
            checkAndTriggerProxy(newSourceUri, "primary")
            
            val mergeOps = newOps.filterIsInstance<EditOperation.Merge>()
            mergeOps.forEach { mergeOp ->
                mergeOp.items.forEachIndexed { index, item ->
                    checkAndTriggerProxy(item.uri, "merge_${mergeOp.id}_$index")
                }
            }

            withContext(Dispatchers.Main) {
                val intent = Intent(this@ProjectImportActivity, VideoEditingActivity::class.java).apply {
                    putExtra("PROJECT_URI", projectUri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(intent)
                finish()
            }
        }
    }

    private fun loadThumbnail(uri: Uri, type: DependencyType): Bitmap? {
        if (type == DependencyType.AUDIO) return null

        // 1. Try MediaMetadataRetriever via FileDescriptor (works for all video sources and video overlays)
        try {
            contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                val retriever = MediaMetadataRetriever()
                retriever.setDataSource(pfd.fileDescriptor)
                val bmp = retriever.getFrameAtTime(1000000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: retriever.getFrameAtTime()
                retriever.release()
                if (bmp != null) return bmp
            }
        } catch (e: Exception) {
            Log.d(TAG, "MediaMetadataRetriever thumbnail extraction failed for $uri: ${e.message}")
        }

        // 2. Try Image Decoding (works for all image types: JPG, PNG, WEBP, GIF)
        try {
            contentResolver.openInputStream(uri)?.use { input ->
                val options = BitmapFactory.Options().apply {
                    inSampleSize = 2
                }
                val bmp = BitmapFactory.decodeStream(input, null, options)
                if (bmp != null) return bmp
            }
        } catch (e: Exception) {
            Log.e(TAG, "Image decode failed for $uri: ${e.message}")
        }

        return null
    }

    private fun loadThumbnailAsync(holder: DependencyAdapter.ViewHolder, item: MediaDependency) {
        val uri = item.currentUri ?: return
        val cacheKey = uri.toString()

        holder.ivIcon.tag = cacheKey
        val cachedBitmap = thumbnailCache.get(cacheKey)
        if (cachedBitmap != null) {
            holder.ivIcon.setImageBitmap(cachedBitmap)
            holder.ivIcon.imageTintList = null
            holder.ivIcon.colorFilter = null
            holder.ivIcon.scaleType = ImageView.ScaleType.CENTER_CROP
            return
        }

        setDefaultIcon(holder, item.type)

        lifecycleScope.launch(Dispatchers.IO) {
            val bitmap = loadThumbnail(uri, item.type)
            withContext(Dispatchers.Main) {
                if (holder.ivIcon.tag == cacheKey) {
                    if (bitmap != null) {
                        thumbnailCache.put(cacheKey, bitmap)
                        holder.ivIcon.setImageBitmap(bitmap)
                        holder.ivIcon.imageTintList = null
                        holder.ivIcon.colorFilter = null
                        holder.ivIcon.scaleType = ImageView.ScaleType.CENTER_CROP
                    } else {
                        setDefaultIcon(holder, item.type)
                    }
                }
            }
        }
    }

    private fun setDefaultIcon(holder: DependencyAdapter.ViewHolder, type: DependencyType) {
        val iconRes = when (type) {
            DependencyType.PRIMARY, DependencyType.MERGE -> R.drawable.ic_play_24
            DependencyType.AUDIO -> R.drawable.ic_audio_24
            DependencyType.OVERLAY -> R.drawable.ic_image_24
        }
        holder.ivIcon.setImageResource(iconRes)
        holder.ivIcon.scaleType = ImageView.ScaleType.CENTER
        holder.ivIcon.imageTintList = ContextCompat.getColorStateList(this, R.color.iconSecondary)
    }

    // --- Adapter ---
    inner class DependencyAdapter(
        private val items: List<MediaDependency>,
        private val onClick: (MediaDependency) -> Unit
    ) : RecyclerView.Adapter<DependencyAdapter.ViewHolder>() {

        inner class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val tvFileName: TextView = view.findViewById(R.id.tvFileName)
            val ivIcon: ImageView = view.findViewById(R.id.ivIcon)
            val ivStatusBadge: ImageView = view.findViewById(R.id.ivStatusBadge)
            val tvDuration: TextView = view.findViewById(R.id.tvDuration)
            val rootLayout: View = view
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context).inflate(R.layout.item_dependency, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val item = items[position]
            holder.tvFileName.text = item.name

            val formattedDur = formatDuration(item.requiredDurationMs)
            if (formattedDur.isNotEmpty()) {
                holder.tvDuration.text = formattedDur
                holder.tvDuration.visibility = View.VISIBLE
            } else {
                holder.tvDuration.visibility = View.GONE
            }

            if (item.isFound && item.currentUri != null) {
                holder.ivStatusBadge.setImageResource(R.drawable.ic_check_24)
                holder.ivStatusBadge.setColorFilter(ContextCompat.getColor(this@ProjectImportActivity, R.color.onPrimaryContainer))
                holder.ivStatusBadge.background = ContextCompat.getDrawable(this@ProjectImportActivity, R.drawable.circle_primary_container)

                loadThumbnailAsync(holder, item)
            } else {
                holder.ivStatusBadge.setImageResource(R.drawable.ic_close_24)
                holder.ivStatusBadge.setColorFilter(ContextCompat.getColor(this@ProjectImportActivity, R.color.colorOnPrimary))
                
                val bg = ContextCompat.getDrawable(this@ProjectImportActivity, R.drawable.circle_primary_container)?.mutate()
                bg?.setTint(ContextCompat.getColor(this@ProjectImportActivity, R.color.colorPrimary))
                holder.ivStatusBadge.background = bg

                setDefaultIcon(holder, item.type)
            }

            holder.rootLayout.setBounceClickListener {
                onClick(item)
            }
        }

        override fun getItemCount() = items.size
    }

    private fun checkAndTriggerProxy(uri: Uri, dependencyId: String) {
        if (isHeavyVideo(uri)) {
            val intent = Intent(this, com.antoniopennino.thecut.services.ProxyGenerationService::class.java).apply {
                putExtra(com.antoniopennino.thecut.services.ProxyGenerationService.EXTRA_SOURCE_URI, uri.toString())
                putExtra(com.antoniopennino.thecut.services.ProxyGenerationService.EXTRA_DEPENDENCY_ID, dependencyId)
            }
            androidx.core.content.ContextCompat.startForegroundService(this, intent)
            Log.d(TAG, "Triggered ProxyGenerationService for heavy video: $uri")
        }
    }

    private fun isHeavyVideo(uri: Uri): Boolean {
        return try {
            contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                val retriever = MediaMetadataRetriever()
                retriever.setDataSource(pfd.fileDescriptor)
                val widthStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                val heightStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                val bitrateStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)
                retriever.release()

                val width = widthStr?.toIntOrNull() ?: 0
                val height = heightStr?.toIntOrNull() ?: 0
                val bitrate = bitrateStr?.toLongOrNull() ?: 0L

                // Consider heavy if 4K (either dimension >= 2160) or bitrate > 30 Mbps (30000000)
                width >= 2160 || height >= 2160 || bitrate > 30_000_000L
            } ?: false
        } catch (e: Exception) {
            Log.e(TAG, "Failed to check if video is heavy", e)
            false
        }
    }
}
