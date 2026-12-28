package com.antoniopennino.thecut.customviews

import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.*

/** The order shown here is the list handed to the sequence importer. */
internal class SelectionTray(
    root: LinearLayout,
    private val owner: LifecycleOwner,
    private val browse: () -> Unit,
    private val insert: (List<Uri>) -> Unit,
    private val refreshGrid: () -> Unit
) {
    private val context = root.context
    private fun dp(n: Int) = (context.resources.displayMetrics.density*n).toInt()
    private val order = mutableListOf<Uri>()
    private val row = RecyclerView(context)
    private val confirm = Button(context).apply { isAllCaps = false }
    private val hint = TextView(context).apply {
        textSize = 13f
        setPadding(dp(6),dp(3),0,dp(3))
    }

    fun number(uri: Uri) = order.indexOf(uri)+1
    fun add(uris: List<Uri>) {
        val start = order.size
        order.addAll(uris.distinct().filterNot { it in order })
        if (order.size > start) {
            row.adapter?.notifyItemRangeInserted(start,order.size-start)
            refresh()
            row.scrollToPosition(order.lastIndex)
        }
    }
    fun toggle(uri: Uri) {
        val index = order.indexOf(uri)
        if (index < 0) add(listOf(uri)) else {
            order.removeAt(index)
            row.adapter?.notifyItemRemoved(index)
            updateNumbers()
            refresh()
        }
    }
    private fun refresh() {
        row.visibility = if (order.isEmpty()) View.GONE else View.VISIBLE
        confirm.text = "Insertar (${order.size})"
        confirm.isEnabled = order.isNotEmpty()
        hint.text = if (order.isEmpty()) "Elegí videos, GIF o imágenes en orden"
            else "Mantené pulsado y arrastrá para ordenar · × para quitar"
        refreshGrid()
    }
    private fun badge(label: String) = TextView(context).apply {
        text = label
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        setBackgroundColor(0xCC24213F.toInt())
    }
    private inner class Tile(val box: FrameLayout) : RecyclerView.ViewHolder(box) {
        val photo = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        val positionLabel = badge("")
        var task: Job? = null
        init {
            box.addView(photo, FrameLayout.LayoutParams(-1,-1))
            box.addView(positionLabel,FrameLayout.LayoutParams(dp(32),dp(26),Gravity.BOTTOM or Gravity.START))
            box.addView(badge("×").apply {
                textSize = 22f
                contentDescription = "Quitar de la selección"
                setOnClickListener { order.getOrNull(bindingAdapterPosition)?.let { toggle(it) } }
            }, FrameLayout.LayoutParams(dp(36),dp(36),Gravity.TOP or Gravity.END))
        }
    }
    private fun updateNumbers() {
        for (i in 0 until row.childCount) {
            val tile = row.getChildViewHolder(row.getChildAt(i)) as Tile
            val pos = tile.bindingAdapterPosition
            if (pos >= 0) tile.positionLabel.text = (pos+1).toString()
        }
    }
    private fun thumbnail(uri: Uri): android.graphics.Bitmap? {
        val resolver = context.contentResolver
        if (Build.VERSION.SDK_INT >= 29) {
            runCatching { resolver.loadThumbnail(uri,android.util.Size(220,220),null) }.getOrNull()?.let { return it }
        }
        if (resolver.getType(uri)?.startsWith("video/") == true || uri.path?.endsWith(".mp4",true) == true) {
            val r = MediaMetadataRetriever()
            return try {
                r.setDataSource(context,uri)
                r.getScaledFrameAtTime(0,MediaMetadataRetriever.OPTION_CLOSEST_SYNC,220,220)
            } finally { r.release() }
        }
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it,null,opts) }
        while (maxOf(opts.outWidth,opts.outHeight)/opts.inSampleSize > 440) opts.inSampleSize *= 2
        opts.inJustDecodeBounds = false
        return resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it,null,opts) }
    }

    init {
        root.addView(hint)
        row.layoutManager = LinearLayoutManager(context,RecyclerView.HORIZONTAL,false)
        row.adapter = object : RecyclerView.Adapter<Tile>() {
            override fun getItemCount() = order.size
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
                Tile(FrameLayout(context).apply {
                    layoutParams = RecyclerView.LayoutParams(dp(94),dp(80)).apply { marginEnd = dp(6) }
                })
            override fun onBindViewHolder(holder: Tile, position: Int) {
                val uri = order[position]
                holder.positionLabel.text = (position+1).toString()
                holder.task?.cancel()
                holder.photo.setImageResource(com.antoniopennino.thecut.R.drawable.ic_image_24)
                holder.task = owner.lifecycleScope.launch {
                    val bitmap = withContext(Dispatchers.IO) { runCatching { thumbnail(uri) }.getOrNull() }
                    if (bitmap != null) holder.photo.setImageBitmap(bitmap)
                }
            }
            override fun onViewRecycled(holder: Tile) { holder.task?.cancel() }
        }
        row.addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ -> updateNumbers() }
        ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT,0) {
            override fun onMove(rv: RecyclerView, from: RecyclerView.ViewHolder, to: RecyclerView.ViewHolder): Boolean {
                val a = from.bindingAdapterPosition
                val b = to.bindingAdapterPosition
                if (a !in order.indices || b !in order.indices) return false
                order.add(b,order.removeAt(a))
                rv.adapter?.notifyItemMoved(a,b)
                updateNumbers()
                return true
            }
            override fun clearView(rv: RecyclerView, holder: RecyclerView.ViewHolder) {
                super.clearView(rv,holder)
                refresh()
            }
            override fun onSwiped(holder: RecyclerView.ViewHolder,direction: Int) {}
        }).attachToRecyclerView(row)
        root.addView(row,LinearLayout.LayoutParams(-1,dp(82)))
        val actions = LinearLayout(context)
        actions.addView(Button(context).apply {
            text = "Archivos"
            isAllCaps = false
            setOnClickListener { browse() }
        })
        actions.addView(Button(context).apply {
            text = "Vaciar"
            isAllCaps = false
            setOnClickListener {
                val count = order.size
                order.clear()
                row.adapter?.notifyItemRangeRemoved(0,count)
                refresh()
            }
        })
        confirm.setOnClickListener {
            if (order.isNotEmpty()) {
                confirm.isEnabled = false
                insert(order.toList())
            }
        }
        actions.addView(confirm,LinearLayout.LayoutParams(0,-2,1f))
        root.addView(actions)
        refresh()
    }
}
