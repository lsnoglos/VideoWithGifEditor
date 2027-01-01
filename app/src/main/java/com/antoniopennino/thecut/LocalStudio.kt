package com.antoniopennino.thecut

import android.widget.*
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

internal object LocalStudio {
    fun show(host: VideoEditingActivity, photo: Boolean, motion: Boolean,
             preview: (String, (Boolean) -> Unit) -> Unit, close: () -> Unit, apply: (String) -> Unit) {
        val panel = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 12, 40, 20)
        }
        val sliders = linkedMapOf<String, SeekBar>()
        val lows = mutableMapOf<String, Int>()
        fun slider(name: String, low: Int = -100, high: Int = 100, initial: Int = 0) {
            val label = TextView(host)
            val bar = SeekBar(host)
            lows[name] = low
            sliders[name] = bar
            bar.max = high - low
            fun refresh() {
                val v = bar.progress + low
                val value = when (name) {
                    "Enderezar" -> "${v/10.0}°"
                    "Estabilidad" -> listOf("Desactivada", "Suave", "Media", "Fuerte")[v]
                    "Recorte" -> "$v %"
                    else -> v.toString()
                }
                label.text = (if (name == "Ruido") "Reducir ruido" else name) + "   " + value
            }
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(b: SeekBar?, p: Int, user: Boolean) = refresh()
                override fun onStartTrackingTouch(b: SeekBar?) {}
                override fun onStopTrackingTouch(b: SeekBar?) {}
            })
            bar.progress = initial - low
            refresh()
            panel.addView(label)
            panel.addView(bar)
        }
        if (motion) {
            if (!photo) slider("Estabilidad", 0, 3, 2)
            slider("Enderezar", -150, 150)
            slider("Recorte", 0, 20, if (photo) 0 else 8)
        } else {
            val presets = LinearLayout(host)
            panel.addView(HorizontalScrollView(host).apply { addView(presets) })
            fun preset(name: String, vararg values: Pair<String, Int>) {
                presets.addView(Button(host).apply {
                    text = name
                    setOnClickListener {
                        val settings = values.toMap()
                        sliders.forEach { (key, bar) -> bar.progress = (settings[key] ?: 0) - lows.getValue(key) }
                    }
                })
            }
            preset("Noche", "Sombras" to 70, "Ambiente" to 45, "Exposición" to 35, "Ruido" to 55)
            preset("Contraluz", "Ambiente" to 80, "Sombras" to 30, "Altas luces" to -45)
            preset("Sol", "Exposición" to -25, "Altas luces" to -65, "Ambiente" to 30)
            preset("Sueño", "Glamour" to 60, "Calidez" to 12, "Ambiente" to 20)
            preset("Restablecer")
            slider("Ambiente", 0)
            for (label in listOf("Exposición","Sombras","Altas luces","Brillo","Contraste","Saturación","Calidez","Matiz")) slider(label)
            for (label in listOf("Ruido","Nitidez","Glamour")) slider(label, 0)
        }
        fun filters() = build(sliders.mapValues { (k, bar) -> bar.progress + lows.getValue(k) })
        panel.addView(TextView(host).apply {
            text = if (photo) "Se creará una copia de la imagen."
                else "Probá hasta 3 s sin sonido. Aplicar crea una copia del recorte con su velocidad y sentido actuales. Podés deshacer."
        })
        val dialog = MaterialAlertDialogBuilder(host)
            .setTitle(if (motion) "Estabilizar y enderezar" else "Luz y color")
            .setView(ScrollView(host).apply { addView(panel) })
            .setPositiveButton("Aplicar") { _, _ -> filters().takeIf { it.isNotEmpty() }?.let(apply) }
            .setNegativeButton("Cancelar", null)
            .setNeutralButton("Probar", null).create()
        dialog.setOnDismissListener { close() }
        dialog.show()
        val test = dialog.getButton(-3)
        test.setOnClickListener {
            test.isEnabled = false
            test.text = "Procesando…"
            preview(filters().ifEmpty { "null" }) { ok ->
                test.isEnabled = true
                test.text = "Probar"
                if (!ok) Toast.makeText(host, "No se pudo crear la muestra", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun build(values: Map<String, Int>): String {
        fun n(name: String) = values[name] ?: 0
        fun f(name: String) = n(name) / 100.0
        val steps = mutableListOf<String>()
        val level = n("Estabilidad")
        val angle = Math.toRadians(n("Enderezar") / 10.0)
        val cut = f("Recorte")
        if (level > 0) {
            val radius = level * 16
            steps.add("deshake=rx=$radius:ry=$radius:edge=mirror:contrast=80:search=less")
        }
        if (angle != 0.0) steps.add("rotate=$angle:fillcolor=black")
        if (angle != 0.0 || cut > 0) {
            // Enlarge before center cropping. Account for the longer side in portrait too.
            val zoom = "(${cos(angle)}+${abs(sin(angle))}*max(iw/ih,ih/iw))/${1-cut}"
            steps.add("scale=w='ceil(iw*($zoom)/2)*2':h='ceil(ih*($zoom)/2)*2'")
            steps.add("crop=w='2*round(iw/($zoom)/2)':h='2*round(ih/($zoom)/2)',setsar=1")
        }
        val noise = f("Ruido")
        if (noise > 0) steps.add("hqdn3d=${noise*6}:${noise*5}:${noise*5}:${noise*4}")
        val ambience = f("Ambiente")
        val shadows = f("Sombras") + ambience * 0.65
        val lights = f("Altas luces") - ambience * 0.55
        if (shadows != 0.0 || lights != 0.0 || n("Exposición") != 0) {
            val x = "clip((val-16)/219,0,1)"
            val y = "pow($x,${Math.pow(2.0,-f("Exposición")*1.5)})"
            val curve = "$y+($y)*(1-$y)*((1-$y)*${shadows.coerceIn(-0.95,0.95)}+($y)*${lights.coerceIn(-0.95,0.95)})"
            steps.add("format=yuv444p,lutyuv=y='clip(16+219*($curve),16,235)'")
        }
        if (n("Calidez") != 0 || n("Matiz") != 0) {
            val warm = f("Calidez")*0.35
            steps.add("colorbalance=rm=$warm:bm=${-warm}:gm=${f("Matiz")*0.3}:pl=1")
        }
        if (n("Nitidez") > 0) steps.add("unsharp=5:5:${f("Nitidez")*1.4}:5:5:0")
        val glow = f("Glamour")
        if (glow > 0) steps.add("format=gbrp,split=2[clean][soft];[soft]gblur=sigma=${2+8*glow}[glow];[clean][glow]blend=all_mode=screen:all_opacity=${glow*0.45}")
        if (glow + ambience > 0 || n("Brillo") != 0 || n("Contraste") != 0 || n("Saturación") != 0)
            steps.add("eq=brightness=${f("Brillo")*0.25+glow*0.05}:contrast=${1+f("Contraste")*0.65-glow*0.08}:saturation=${1+f("Saturación")+ambience*0.2}")
        return steps.joinToString(",")
    }
}
