package com.unrealvision.preview

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import com.unrealvision.Scenery
import com.unrealvision.shell.SceneryView
import com.unrealvision.ui.Fonts

/** Made-up app pictures for the previews, so that no real app's screen is shown in them. */
internal object DemoContent {
    fun draw(id: String, c: Canvas, w: Int, h: Int) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val u = h / 100f
        fun text(s: String, x: Float, y: Float, size: Float, color: Int, weight: Int = 400) {
            p.shader = null
            p.color = color
            p.textSize = size * u
            p.typeface = Fonts.get(weight, size * u / 1.8f)
            c.drawText(s, x * u, y * u, p)
        }
        fun box(l: Float, t: Float, r: Float, b: Float, radius: Float, color: Int) {
            p.shader = null
            p.color = color
            c.drawRoundRect(l * u, t * u, r * u, b * u, radius * u, radius * u, p)
        }
        val wide = w / u
        when (id) {
            "youtube", "photos" -> {
                val kind = if (id == "youtube") Scenery.DUSK else Scenery.AURORA
                val pano = SceneryView.bitmapOf(kind, 4096, 1024)
                c.drawBitmap(pano, android.graphics.Rect(1500, 150, 1500 + 1100, 150 + 1100 * h / w), android.graphics.Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
                p.shader = LinearGradient(0f, h * 0.7f, 0f, h.toFloat(), 0, 0xB0000000.toInt(), Shader.TileMode.CLAMP)
                c.drawRect(0f, h * 0.7f, w.toFloat(), h.toFloat(), p)
                if (id == "youtube") {
                    text("Рассвет в горах — 4K", 5f, 88f, 4.2f, -1, 600)
                    box(5f, 92f, wide - 5f, 92.8f, 0.4f, 0x55FFFFFF)
                    box(5f, 92f, 5f + (wide - 10f) * 0.42f, 92.8f, 0.4f, 0xFFFF4B4B.toInt())
                }
            }
            "notes" -> {
                c.drawColor(0xFFFDFCF8.toInt())
                box(0f, 0f, 44f, 100f, 0f, 0xFFF3F1EA.toInt())
                listOf("План поездки", "Идеи для дома", "Список книг", "Рецепт хлеба", "Подарки").forEachIndexed { i, s ->
                    if (i == 0) box(3f, 14f, 41f, 26f, 2f, 0xFFFFDD66.toInt())
                    text(s, 6f, 21.5f + i * 13f, 3.2f, 0xFF25262B.toInt(), 600)
                }
                text("Заметки", 6f, 9f, 4.4f, 0xFF25262B.toInt(), 700)
                text("План поездки", 52f, 16f, 6.4f, 0xFF1B1C20.toInt(), 700)
                listOf("Выезд в пятницу после работы, ночёвка у озера.", "Суббота — подъём к перевалу, 14 км.", "Взять плёнку, термос и карту.", "Вернуться к шести в воскресенье.").forEachIndexed { i, s ->
                    text(s, 52f, 28f + i * 7.5f, 3.3f, 0xFF44464E.toInt())
                }
            }
            "code" -> {
                c.drawColor(0xFF1B1D24.toInt())
                val lines = listOf(
                    "fun row(widths: List<Double>, gap: Double): List<Double> {", "    var at = -(widths.sum() + gap * (widths.size - 1)) / 2", "    return widths.map { width ->",
                    "        val centre = at + width / 2", "        at += width + gap", "        centre", "    }", "}", "", "// Каждое окно — на своём месте в пространстве", "val space = SpaceLayout(planes, focal, view, front)",
                )
                lines.forEachIndexed { i, s ->
                    text("${i + 1}", 5f, 12f + i * 7f, 2.9f, 0xFF5A5F6E.toInt())
                    text(s, 13f, 12f + i * 7f, 2.9f, if (s.startsWith("//")) 0xFF7E8A9E.toInt() else if (s.startsWith("fun") || s.startsWith("val")) 0xFF9CC7FF.toInt() else 0xFFE3E6EE.toInt())
                }
            }
            else -> {
                c.drawColor(0xFFFFFFFF.toInt())
                box(0f, 0f, wide, 11f, 0f, 0xFFF1F2F5.toInt())
                box(30f, 2.8f, wide - 30f, 8.4f, 2.8f, 0xFFFFFFFF.toInt())
                text("example.org", wide / 2 - 9f, 6.7f, 2.8f, 0xFF50535C.toInt())
                text("Как увидеть северное сияние", 14f, 30f, 6.6f, 0xFF17181C.toInt(), 700)
                text("Лучшие месяцы, прогноз и что взять с собой", 14f, 39f, 3.6f, 0xFF676A74.toInt())
                p.shader = RadialGradient(w * 0.5f, h * 0.9f, w * 0.6f, 0xFF56C596.toInt(), 0xFF173B57.toInt(), Shader.TileMode.CLAMP)
                c.drawRoundRect(14 * u, 46 * u, w - 14 * u, h + 20 * u, 3 * u, 3 * u, p)
            }
        }
    }
}
