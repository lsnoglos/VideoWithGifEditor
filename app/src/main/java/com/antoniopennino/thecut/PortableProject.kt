package com.antoniopennino.thecut

import android.content.Context
import android.net.Uri
import com.antoniopennino.thecut.utils.ProjectSerializer
import com.antoniopennino.thecut.utils.ProjectStorageManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import java.util.zip.ZipEntry

internal object PortableProject {
    private val fields = setOf("sourceUri","uri","audioUri","imageUri","proxyUri","scrubProxyUri","logo","subtitlesUri")
    private fun rewrite(node: Any?, map: (String, Uri) -> String) {
        when (node) {
            is JSONArray -> for (i in 0 until node.length()) rewrite(node.opt(i), map)
            is JSONObject -> for (key in node.keys().asSequence().toList()) {
                val value = node.opt(key)
                if (key in fields && value is String && value.isNotBlank()) {
                    val mapped = map(key,Uri.parse(value))
                    if (mapped.isEmpty()) node.remove(key) else node.put(key,mapped)
                } else rewrite(value,map)
            }
        }
    }

    fun save(ctx: Context, target: Uri, json: String) {
        val root = JSONObject(json)
        val assets = linkedMapOf<Uri,String>()
        rewrite(root) { key, uri ->
            require(uri.scheme == "file" || uri.scheme == "content")
            if (uri.scheme == "file") {
                val f = File(requireNotNull(uri.path)).canonicalFile
                require(f.path.startsWith(ctx.filesDir.canonicalPath + "/") ||
                    f.path.startsWith(ctx.cacheDir.canonicalPath + "/"))
                if (!f.isFile && key == "scrubProxyUri") return@rewrite ""
                require(f.isFile && f.length() > 0)
            }
            val name = assets.getOrPut(uri) {
                val ext = uri.lastPathSegment.orEmpty().substringAfterLast('.', "bin")
                    .takeIf { it.matches(Regex("[a-zA-Z0-9]{1,8}")) } ?: "bin"
                val prefix = if (uri.lastPathSegment?.startsWith("gif_") == true) "gif" else "asset"
                "${prefix}_${assets.size}.$ext"
            }
            "portable://media/$name"
        }
        ZipOutputStream(requireNotNull(ctx.contentResolver.openOutputStream(target,"wt")).buffered()).use { zip ->
            zip.setLevel(1)
            zip.putNextEntry(ZipEntry("project.json"))
            zip.write(root.toString().toByteArray())
            zip.closeEntry()
            for ((uri,name) in assets) {
                zip.putNextEntry(ZipEntry(name))
                requireNotNull(ctx.contentResolver.openInputStream(uri)).use { check(it.copyTo(zip) > 0) }
                zip.closeEntry()
            }
        }
    }

    fun unpack(ctx: Context, input: InputStream, progress: (Int,Int) -> Unit): Uri {
        val folder = File(ctx.filesDir,"nglv_media/import_${UUID.randomUUID()}")
        check(folder.mkdirs())
        try {
            val recipe = ZipInputStream(input).use { zip ->
                require(zip.nextEntry?.name == "project.json")
                val buffer = ByteArray(65536)
                val json = java.io.ByteArrayOutputStream()
                while (true) {
                    val n = zip.read(buffer)
                    if (n < 0) break
                    require(json.size() + n <= 16*1024*1024)
                    json.write(buffer,0,n)
                }
                val root = JSONObject(json.toString("UTF-8"))
                val expected = mutableSetOf<String>()
                rewrite(root) { _,uri ->
                    val name = requireNotNull(uri.lastPathSegment)
                    require(name.matches(Regex("[A-Za-z0-9_-]+[.][A-Za-z0-9]{1,8}")))
                    expected.add(name)
                    Uri.fromFile(File(folder,name)).toString()
                }
                val total = expected.size
                val limit = folder.usableSpace - 64L*1024*1024
                var written = 0L
                while (true) {
                    val entry = zip.nextEntry ?: break
                    require(expected.remove(entry.name))
                    val file = File(folder,entry.name)
                    file.outputStream().use { out ->
                        while (true) {
                            val n = zip.read(buffer)
                            if (n < 0) break
                            written += n
                            require(written <= limit)
                            out.write(buffer,0,n)
                        }
                    }
                    require(file.length() > 0)
                    progress(total - expected.size,total)
                }
                require(expected.isEmpty())
                root.toString().also { ProjectSerializer.deserialize(it) }
            }
            val dir = ProjectStorageManager.getProjectsDirectory(ctx)
            val file = File(dir,"Recuperado_${System.currentTimeMillis()}.nglv")
            val tmp = File.createTempFile("restore",".tmp",dir)
            tmp.writeText(recipe)
            check(tmp.renameTo(file))
            return Uri.fromFile(file)
        } catch (e: Exception) {
            folder.deleteRecursively()
            throw e
        }
    }
}
