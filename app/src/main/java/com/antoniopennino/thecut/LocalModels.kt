package com.antoniopennino.thecut

import android.app.ProgressDialog
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.*
import java.io.File
import java.net.URL
import java.security.MessageDigest

internal class LocalModels(val host: VideoEditingActivity) {
    private val dir = File(host.filesDir,"models").apply { mkdirs() }
    private val prefs = host.getSharedPreferences("local_ai",0)
    val pose get() = File(dir,"pose.task")
    val speech get() = File(dir,prefs.getString("speech","tiny.bin") ?: "tiny.bin")
    fun bundled() = runCatching { host.assets.open("models/ggml-tiny-q5_1.bin").use { it.available() > 1000000 } }.getOrDefault(false)
    private val names = listOf("Whisper Tiny · español · 32 MB","Whisper Base · español · 60 MB","Cuerpos y fondos · Pose Lite · 6 MB")
    private val files = listOf(File(dir,"tiny.bin"),File(dir,"base.bin"),pose)
    private val hashes = listOf("818710568da3ca15689e31a743197b520007872ff9576237bda97bd1b469c3d7","422f1ae452ade6f30a004d7e5c6a43195e4433bc370bf23fac9cc591f01a8898")
    private var task: Job? = null
    fun menu() {
        val options = names.mapIndexed { i, name ->
            val installed = files[i].exists() || (i==0 && bundled())
            name + "\n" + when {
                !installed -> "Descargar"
                i<2 && speech == files[i] -> "En uso"
                else -> "Instalado"
            }
        }
        MaterialAlertDialogBuilder(host).setTitle("Modelos de IA local")
            .setItems(options.toTypedArray()) { _, i ->
                val file = files[i]
                if (!file.exists() && !(i==0 && bundled())) download(i)
                else {
                    val d = MaterialAlertDialogBuilder(host).setTitle(names[i])
                        .setMessage("El procesamiento se realiza en este dispositivo.")
                        .setNegativeButton("Cerrar",null)
                    if (i<2) d.setPositiveButton("Usar") { _,_ -> select(file); menu() }
                    if (file.exists()) d.setNeutralButton("Eliminar") { _,_ ->
                        if (file.delete() && speech == file) select(files.first())
                        menu()
                    }
                    d.show()
                }
            }.show()
    }
    private fun select(file: File) = prefs.edit().putString("speech",file.name).apply()
    private fun download(i: Int) {
        if (task?.isActive == true) return
        val url = if (i==2) "https://storage.googleapis.com/mediapipe-models/pose_landmarker/pose_landmarker_lite/float16/1/pose_landmarker_lite.task"
            else "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-${if(i==0) "tiny" else "base"}-q5_1.bin"
        val popup = ProgressDialog(host).apply {
            setTitle(names[i]); setProgressStyle(ProgressDialog.STYLE_HORIZONTAL)
            setOnCancelListener { task?.cancel() }; show()
        }
        task = host.lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val tmp = File.createTempFile("model",".part",dir)
                    try {
                        val conn = URL(url).openConnection().apply { connectTimeout=15000; readTimeout=30000 }
                        val size = conn.contentLengthLong
                        val md = MessageDigest.getInstance("SHA-256")
                        conn.getInputStream().use { input ->
                            tmp.outputStream().use { out ->
                                val buf = ByteArray(65536)
                                var bytes = 0L
                                var last = -1
                                while (true) {
                                    ensureActive()
                                    val n = input.read(buf)
                                    if (n<0) break
                                    bytes += n
                                    require(bytes <= 80000000)
                                    md.update(buf,0,n); out.write(buf,0,n)
                                    val p = (bytes*100/size.coerceAtLeast(1)).toInt()
                                    if (size>0 && p!=last) { last=p; withContext(Dispatchers.Main) { popup.progress=p } }
                                }
                            }
                        }
                        if (i<2) require(md.digest().joinToString("") { "%02x".format(it) } == hashes[i])
                        else java.util.zip.ZipFile(tmp).use { zip -> require(zip.size()>=2 && tmp.length()>1000000) }
                        ensureActive()
                        check(tmp.renameTo(files[i]))
                    } finally { tmp.delete() }
                }
                if (i<2) select(files[i])
                menu()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { Toast.makeText(host,"Descarga incompleta o inválida",Toast.LENGTH_LONG).show() }
            finally { popup.dismiss() }
        }
    }
}