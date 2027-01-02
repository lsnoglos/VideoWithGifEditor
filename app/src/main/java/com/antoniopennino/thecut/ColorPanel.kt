package com.antoniopennino.thecut

import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

internal class ColorPanel(
    private val host: VideoEditingActivity, private val photo: Boolean,
    private val start: Long, private val length: Long, private val cursor: Long,
    private val path: suspend () -> String?, private val commit: (String) -> Unit
) {
    private val dialog=Dialog(host,android.R.style.Theme_Material_NoActionBar)
    private val ink=Color.rgb(245,245,255)
    private val muted=Color.rgb(190,191,210)
    private val violet=Color.rgb(100,81,217)
    private val surface=Color.rgb(30,30,43)
    private val values=linkedMapOf<String,Int>()
    private val groups=linkedMapOf(
        "Luz" to listOf("Ambiente","Exposición","Sombras","Altas luces","Brillo","Contraste"),
        "Color" to listOf("Saturación","Calidez","Matiz"),
        "Detalle" to listOf("Ruido","Nitidez","Glamour")
    )
    private val presets=linkedMapOf(
        "Noche" to mapOf("Sombras" to 70,"Ambiente" to 45,"Exposición" to 35,"Ruido" to 55),
        "Contraluz" to mapOf("Ambiente" to 80,"Sombras" to 30,"Altas luces" to -45),
        "Sol" to mapOf("Exposición" to -25,"Altas luces" to -65,"Ambiente" to 30),
        "Sueño" to mapOf("Glamour" to 60,"Calidez" to 12,"Ambiente" to 20)
    )
    private val image=ImageView(host).apply { scaleType=ImageView.ScaleType.FIT_CENTER }
    private val updates=Channel<Unit>(Channel.CONFLATED)
    private val seek=SeekBar(host)
    private var frame=(cursor/100).toInt()
    private var count=1
    private var playing=false
    private var touching=false
    private var original=false
    private var ready=false
    private var active="Luz"
    private var preset=""
    private lateinit var play: TextView
    private lateinit var compare: TextView
    private lateinit var applyButton: TextView
    private lateinit var status: TextView
    private lateinit var rows: LinearLayout
    private lateinit var scroll: ScrollView
    private val tabs=linkedMapOf<String,TextView>()
    private val chips=linkedMapOf<String,TextView>()
    private val match=ViewGroup.LayoutParams.MATCH_PARENT
    private val wrap=ViewGroup.LayoutParams.WRAP_CONTENT
    private fun dp(n:Int)=(n*host.resources.displayMetrics.density).toInt()
    private fun stack(vertical:Boolean=false)=LinearLayout(host).apply {
        orientation=if(vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        gravity=Gravity.CENTER_VERTICAL
    }
    private fun pill(fill:Int)=GradientDrawable().apply {
        cornerRadius=dp(18).toFloat()
        setColor(fill)
    }
    private fun label(title:String, size:Float=14f)=TextView(host).apply {
        text=title; textSize=size; gravity=Gravity.CENTER
        setTextColor(ink); setPadding(dp(8),0,dp(8),0)
    }
    private fun action(title:String, callback:()->Unit)=label(title).apply {
        setTypeface(null,Typeface.BOLD)
        setOnClickListener { callback() }
    }
    private fun LinearLayout.flex(view: View, height:Int) {
        addView(view,LinearLayout.LayoutParams(0,height,1f))
    }
    private fun redraw() {
        val changed=values.values.any { it!=0 }
        applyButton.isEnabled=ready && changed
        applyButton.alpha=if(applyButton.isEnabled) 1f else .5f
        compare.text=if(original) "Ver ajuste" else "Original"
        compare.background=pill(if(original) violet else Color.rgb(52,52,70))
        play.text=if(playing) "Pausa" else "▶ Ver"
        chips.forEach { (key,v) -> v.background=pill(if(preset==key) violet else Color.rgb(52,52,70)) }
        updates.trySend(Unit)
    }
    private fun controls() {
        tabs.forEach { (name,tab) ->
            tab.background=pill(if(active==name) violet else Color.TRANSPARENT)
            tab.setTextColor(if(active==name) ink else muted)
        }
        rows.removeAllViews()
        for(name in groups.getValue(active)) {
            val low=if(name=="Ambiente" || active=="Detalle") 0 else -100
            val bar=SeekBar(host).apply { max=100-low; progress=(values[name] ?: 0)-low }
            val number=label((bar.progress+low).toString())
            val title=stack()
            title.flex(action(if(name=="Ruido") "Reducir ruido" else name) { bar.progress=-low }.apply {
                gravity=Gravity.START or Gravity.CENTER_VERTICAL
            },dp(32))
            title.addView(number,dp(60),dp(32))
            rows.addView(title,match,wrap)
            val strip=stack()
            strip.addView(action("−") { bar.progress-- }.apply { contentDescription="Reducir $name" },dp(44),dp(40))
            bar.contentDescription=name
            bar.setOnSeekBarChangeListener(object: SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s:SeekBar?,p:Int,user:Boolean) {
                    values[name]=p+low
                    number.text=(p+low).toString()
                    original=false
                    preset=""
                    redraw()
                }
                override fun onStartTrackingTouch(s:SeekBar?) { touching=true; redraw() }
                override fun onStopTrackingTouch(s:SeekBar?) { touching=false; redraw() }
            })
            strip.flex(bar,dp(40))
            strip.addView(action("+") { bar.progress++ }.apply { contentDescription="Aumentar $name" },dp(44),dp(40))
            rows.addView(strip,match,wrap)
        }
        scroll.scrollTo(0,0)
        redraw()
    }

    fun show() {
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val root=stack(true).apply { setBackgroundColor(Color.BLACK) }
        val top=stack(true)
        val stage=FrameLayout(host)
        stage.addView(image,match,match)
        status=label("Preparando vista previa…",13f).apply { setTextColor(muted) }
        stage.addView(status,FrameLayout.LayoutParams(match,dp(36),Gravity.CENTER))
        top.addView(stage,LinearLayout.LayoutParams(match,0,1f))
        val transport=stack().apply { setPadding(dp(12),0,dp(12),dp(6)) }
        play=action("▶ Ver") { playing=!playing; redraw() }
        play.isEnabled=false
        transport.addView(play,dp(76),dp(40))
        seek.isEnabled=false
        seek.contentDescription="Posición en la muestra"
        seek.setOnSeekBarChangeListener(object: SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(b:SeekBar?) { playing=false; touching=true; redraw() }
            override fun onStopTrackingTouch(b:SeekBar?) { touching=false; redraw() }
            override fun onProgressChanged(b:SeekBar?,v:Int,user:Boolean) {
                if(user) { frame=v; redraw() }
            }
        })
        if(photo) {
            play.visibility=View.GONE
            transport.flex(label("Vista previa"),dp(40))
        } else transport.flex(seek,dp(40))
        compare=action("Original") { original=!original; redraw() }
        transport.addView(compare,dp(108),dp(38))
        top.addView(transport,match,wrap)
        val panel=stack(true).apply {
            background=GradientDrawable().apply {
                setColor(surface)
                val r=dp(24).toFloat()
                cornerRadii=floatArrayOf(r,r,r,r,0f,0f,0f,0f)
            }
            setPadding(dp(10),dp(8),dp(10),dp(6))
        }
        val header=stack()
        header.addView(action("Cancelar") { dialog.dismiss() },dp(88),dp(42))
        header.flex(label("Mejorar",18f).apply { setTypeface(null,Typeface.BOLD) },dp(42))
        applyButton=action("Aplicar") {
            val filters=LocalStudio.build(values)
            if(filters.isNotEmpty()) { dialog.dismiss(); commit(filters) }
        }.apply { background=pill(violet) }
        header.addView(applyButton,dp(88),dp(40))
        panel.addView(header,match,wrap)
        scroll=ScrollView(host)
        val content=stack(true)
        val buttons=stack()
        for(name in listOf("Restablecer")+presets.keys) {
            val chip=action(name) {
                values.clear()
                presets[name]?.let { values.putAll(it) }
                original=false
                preset=name
                controls()
            }
            chips[name]=chip
            buttons.addView(chip,LinearLayout.LayoutParams(wrap,dp(36)).apply { marginEnd=dp(6) })
        }
        content.addView(HorizontalScrollView(host).apply {
            isHorizontalScrollBarEnabled=false; addView(buttons)
        },match,dp(44))
        rows=stack(true)
        content.addView(rows,match,wrap)
        scroll.addView(content)
        val nav=stack()
        for(name in groups.keys) {
            val tab=action(name) { active=name; controls() }
            tabs[name]=tab
            nav.flex(tab,dp(36))
        }
        panel.addView(nav,match,dp(48))
        panel.addView(scroll,LinearLayout.LayoutParams(match,0,1f))
        root.addView(top,LinearLayout.LayoutParams(match,0,1f))
        root.addView(panel,LinearLayout.LayoutParams(match,0,1f))
        dialog.setContentView(root)
        dialog.show()
        dialog.window?.setLayout(match,match)
        panel.translationY=host.resources.displayMetrics.heightPixels/2f
        panel.animate().translationY(0f).setDuration(240).start()
        controls()
        val worker=host.lifecycleScope.launch { preview() }
        val observer=LifecycleEventObserver { _,event ->
            when(event) {
                Lifecycle.Event.ON_STOP -> { playing=false; redraw() }
                Lifecycle.Event.ON_DESTROY -> dialog.dismiss()
                else -> Unit
            }
        }
        host.lifecycle.addObserver(observer)
        dialog.setOnDismissListener {
            host.lifecycle.removeObserver(observer)
            worker.cancel()
            image.setImageDrawable(null)
        }
    }

    private suspend fun preview() {
        val sample=ColorSample(host.cacheDir)
        try {
            val file=checkNotNull(path())
            withContext(Dispatchers.IO) { sample.prepare(file,photo,start,length) }
            count=sample.frames
            frame=frame.coerceIn(0,count-1)
            seek.max=count-1
            seek.isEnabled=count>1
            play.isEnabled=count>1
            ready=true
            redraw()
            while(true) {
                updates.receive()
                if(touching) delay(55)
                updates.tryReceive()
                val filter=if(original) "" else LocalStudio.build(values)
                val animate=playing && !touching && count>1
                val at=frame
                val before=android.os.SystemClock.elapsedRealtime()
                val bitmap=withContext(Dispatchers.IO) { sample.draw(filter,at,animate) }
                image.setImageBitmap(bitmap)
                status.visibility=View.GONE
                if(frame==at) seek.progress=at
                if(animate && playing && !touching && frame==at) {
                    val elapsed=android.os.SystemClock.elapsedRealtime()-before
                    val changed=withTimeoutOrNull((100L-elapsed).coerceAtLeast(1L)) { updates.receive() }
                    if(changed==null) frame=(at+1)%count
                    updates.trySend(Unit)
                }
            }
        } catch (e:CancellationException) { throw e }
        catch (e:Exception) {
            android.util.Log.w("ColorPanel","Preview failed",e)
            ready=false
            playing=false
            redraw()
            status.visibility=View.VISIBLE
            status.text="No se pudo preparar la vista previa"
        } finally { withContext(NonCancellable+Dispatchers.IO) { sample.close() } }
    }
}
