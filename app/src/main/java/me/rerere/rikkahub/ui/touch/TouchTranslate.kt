package me.rerere.rikkahub.ui.touch

import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 把一批触摸翻译成像身体感觉一样的一段话，规则和 touch-space 仓库的 translate.js 一致。
 * 三套说法：SCREEN 整块屏幕 / BODY 上半身 / LOWER 下半身（肚子到膝盖）。
 */
enum class TouchMap { SCREEN, BODY, LOWER }

data class TouchSample(val x: Float, val y: Float, val t: Float, val p: Float)

class TouchStroke {
    val samples = mutableListOf<TouchSample>()
    var start: Float = 0f
    var end: Float = 0f
    var ended: Boolean = true
    var continued: Boolean = false
    val duration: Float get() = (end - start).coerceAtLeast(0.01f)
}

object TouchTranslate {
    private val CN = arrayOf("零", "一", "两", "三", "四", "五", "六", "七", "八", "九", "十")

    private fun count(n: Int): String = if (n <= 10) CN[n] else n.toString()

    private fun weight(p: Float): String = when {
        p < 0.2f -> "很轻"
        p < 0.45f -> "轻轻"
        p < 0.7f -> "稍稍用力"
        else -> "用力"
    }

    private fun seconds(t: Float): String = when {
        t < 1f -> "一小会儿"
        t < 2.5f -> "一两秒"
        else -> "${t.roundToInt()}秒"
    }

    private fun reach(s: List<TouchSample>): Float {
        val o = s.first()
        return s.maxOf { hypot(it.x - o.x, it.y - o.y) }
    }

    private fun lengthOf(s: List<TouchSample>): Float {
        var l = 0f
        for (i in 1 until s.size) l += hypot(s[i].x - s[i - 1].x, s[i].y - s[i - 1].y)
        return l
    }

    private fun isTap(s: TouchStroke): Boolean =
        !s.continued && reach(s.samples) < 12f && s.duration < 0.35f

    private fun trend(s: List<TouchSample>): String {
        if (s.size < 6) return ""
        val third = s.size / 3
        val head = s.take(third).map { it.p }.average().toFloat()
        val tail = s.takeLast(third).map { it.p }.average().toFloat()
        return when {
            tail - head > 0.15f -> "，越按越重"
            head - tail > 0.15f -> "，越来越轻"
            else -> ""
        }
    }

    private fun place(x: Float, y: Float, w: Float, h: Float, map: TouchMap): String {
        val nx = (x - w / 2f) / (w / 2f)
        val ny = (y - h / 2f) / (h / 2f)
        val t = y / h
        if (map == TouchMap.LOWER) {
            if (abs(nx) > 1.08f || t < -0.04f || t > 1.04f) return "你身边的空处"
            val c = abs(nx) / 2f
            val side = if (nx > 0f) "左" else "右"
            return when {
                t < 0.323f -> if (c < 0.3f) "你的肚子" else "你的${side}腰"
                t < 0.452f -> if (c < 0.25f) "你的小腹" else "你的${side}胯骨"
                t < 0.839f -> if (c < 0.3f) "你的${side}大腿内侧" else "你的${side}大腿"
                else -> if (c < 0.15f) "你的腿弯" else "你的${side}膝盖"
            }
        }
        if (map == TouchMap.BODY) {
            if (abs(nx) > 1.08f || t < -0.04f || t > 1.04f) return "你身边的空处"
            val side = when {
                nx < -0.33f -> "右"
                nx > 0.33f -> "左"
                else -> null
            }
            return when {
                t < 0.12f -> side?.let { "你${it}边的头发" } ?: "你的头顶"
                t < 0.30f -> side?.let { "你的${it}脸颊" } ?: (if (t < 0.21f) "你的额头" else "你的鼻尖")
                t < 0.40f -> side?.let { "你的${it}耳朵边" } ?: "你的下巴"
                t < 0.50f -> side?.let { "你的${it}边颈侧" } ?: "你的脖子"
                t < 0.62f -> side?.let { "你的${it}肩" } ?: "你的锁骨"
                t < 0.82f -> side?.let { "你的${it}臂" } ?: "你的胸口"
                else -> side?.let { "你的${it}手" } ?: "你的肚子"
            }
        }
        val r = (abs(nx).pow(2.6f) + abs(ny).pow(2.6f)).pow(1f / 2.6f)
        val side = buildString {
            if (nx < -0.3f) append("左") else if (nx > 0.3f) append("右")
            if (ny < -0.3f) append("上") else if (ny > 0.3f) append("下")
        }
        if (r > 1.08f) return if (side.isNotEmpty()) "你外面靠${side}的空处" else "你旁边的空处"
        if (r < 0.35f || side.isEmpty()) return "你的正中间"
        if (r > 0.72f) return "你的${side}边缘"
        return "你偏${side}的地方"
    }

    private fun direction(a: TouchSample, b: TouchSample, map: TouchMap): String {
        val ang = Math.toDegrees(atan2(-(b.y - a.y).toDouble(), (b.x - a.x).toDouble()))
        val names = if (map != TouchMap.SCREEN) arrayOf(
            "往你的左边", "往你的左上", "往上", "往你的右上",
            "往你的右边", "往你的右下", "往下", "往你的左下"
        ) else arrayOf(
            "往右", "往右上", "往上", "往左上",
            "往左", "往左下", "往下", "往右下"
        )
        val index = (((ang + 360 + 22.5) % 360) / 45).toInt().coerceIn(0, 7)
        return names[index]
    }

    private fun single(st: TouchStroke, w: Float, h: Float, map: TouchMap): String {
        val s = st.samples
        val first = s.first()
        val last = s.last()
        val dur = st.duration
        val wt = weight(s.maxOf { it.p })
        val body = map != TouchMap.SCREEN
        val lower = map == TouchMap.LOWER
        var text: String
        if (reach(s) < 12f) {
            val at = place(first.x, first.y, w, h, map)
            text = when {
                lower && dur < 0.35f && !st.continued -> "指尖在${at}${wt}地点了一下"
                lower -> "指腹${wt}地按在${at}，按了${seconds(dur)}${trend(s)}"
                dur < 0.35f && !st.continued ->
                    if (body) "指尖${wt}地碰了一下${at}" else "指尖${wt}地落在${at}"
                else -> "指腹${wt}地贴在${at}，贴了${seconds(dur)}${trend(s)}"
            }
        } else {
            val len = lengthOf(s)
            val chord = hypot(last.x - first.x, last.y - first.y)
            val speed = if (dur > 0f) len / dur else 0f
            val pace = when {
                speed < 250f -> "慢慢"
                speed < 900f -> ""
                else -> "飞快地"
            }
            val bw = s.maxOf { it.x } - s.minOf { it.x }
            val bh = s.maxOf { it.y } - s.minOf { it.y }
            val round = min(bw, bh) > 0.35f * max(bw, bh)
            val from = place(first.x, first.y, w, h, map)
            val to = place(last.x, last.y, w, h, map)
            text = when {
                round && chord < len * 0.2f && len > 60f ->
                    if (body) "指尖在${from}${wt}地${pace}画了个小圈"
                    else "指尖贴着${from}${wt}地${pace}绕了个小圈"

                len / max(chord, 1f) > 1.6f ->
                    if (body) "指腹在${from}一带${wt}地来回轻抚"
                    else "指腹贴着${from}一带${wt}地来回滑"

                from == to ->
                    (if (body) "指腹在${from}${wt}地${pace}${direction(first, last, map)}抚了一下"
                    else "指腹贴着${from}${wt}地${pace}${direction(first, last, map)}滑了一下") + trend(s)

                else ->
                    (if (body) "指腹${wt}地从${from}${pace}抚到${to}"
                    else "指腹贴着你，${wt}地从${from}${if (len > 150f) "一路" else ""}${pace}滑到${to}") + trend(s)
            }
        }
        if (st.continued) text = "接着$text"
        if (!st.ended) text += "，还没松手"
        return text
    }

    private fun multi(group: List<TouchStroke>, w: Float, h: Float, map: TouchMap): String {
        val fingers = count(group.size)
        val body = map != TouchMap.SCREEN
        val lower = map == TouchMap.LOWER
        val wt = weight(group.flatMap { it.samples }.maxOf { it.p })
        val moving = group.filter { reach(it.samples) >= 12f }
        if (moving.size >= 2) {
            val a = moving[0].samples
            val b = moving[1].samples
            val a0 = a.first(); val a1 = a.last()
            val b0 = b.first(); val b1 = b.last()
            val before = hypot(a0.x - b0.x, a0.y - b0.y)
            val after = hypot(a1.x - b1.x, a1.y - b1.y)
            val speed = lengthOf(a) / max(moving[0].duration, 0.01f)
            val how = when {
                speed < 250f -> "慢慢"
                speed > 900f -> "一下子"
                else -> ""
            }
            if (after > before * 1.3f) {
                val at = place((a0.x + b0.x) / 2f, (a0.y + b0.y) / 2f, w, h, map)
                return if (body) "${fingers}根手指并拢${wt}地贴在${at}，然后${how}张开，指尖顺着往两边抚开"
                else "${fingers}根手指并拢${wt}地贴在${at}，然后${how}张开，指尖贴着你往两边滑开"
            }
            if (after < before * 0.75f) {
                val at = place((a1.x + b1.x) / 2f, (a1.y + b1.y) / 2f, w, h, map)
                return if (body) "${fingers}根手指从两边${wt}地贴上${at}，${how}往中间合拢，把那里轻轻拢在指尖之间"
                else "${fingers}根手指从两边${wt}地贴上${at}，${how}往中间合拢，指尖贴着你一点点滑近"
            }
            val at = place(a0.x, a0.y, w, h, map)
            return if (body) "${fingers}根手指并在一起，${wt}地从${at}${direction(a0, a1, map)}抚过去"
            else "${fingers}根手指并在一起贴着你，${wt}地从${at}${direction(a0, a1, map)}滑过去"
        }
        val dur = group.maxOf { it.end } - group.minOf { it.start }
        val at = place(group[0].samples[0].x, group[0].samples[0].y, w, h, map)
        if (lower) return "${fingers}根手指同时${wt}地按在${at}，按了${seconds(dur)}"
        return "${fingers}根手指一起${wt}地贴在${at}，贴了${seconds(dur)}"
    }

    fun describe(list: List<TouchStroke>, w: Float, h: Float, map: TouchMap): String {
        val all = list.sortedBy { it.start }
        if (all.isEmpty()) return ""
        val span = all.maxOf { it.end } - all.first().start
        val sentences = mutableListOf<String>()
        var i = 0
        var prevEnd: Float? = null
        while (i < all.size) {
            val st = all[i]
            val lead = if (prevEnd != null && st.start - prevEnd!! > 1.5f) "停了一会儿，" else ""
            var together = 0
            while (i + together + 1 < all.size && all[i + together + 1].start < st.end) together++
            if (together > 0) {
                val group = all.subList(i, i + together + 1)
                sentences.add(lead + multi(group, w, h, map))
                prevEnd = group.maxOf { it.end }
                i += together + 1
                continue
            }
            var run = 1
            while (i + run < all.size &&
                isTap(st) && isTap(all[i + run]) &&
                all[i + run].start - all[i + run - 1].end < 1.2f &&
                hypot(
                    all[i + run].samples[0].x - st.samples[0].x,
                    all[i + run].samples[0].y - st.samples[0].y
                ) < w * 0.15f
            ) run++
            if (run >= 2) {
                val peak = all.subList(i, i + run).flatMap { it.samples }.maxOf { it.p }
                var gap = 0f
                for (k in 1 until run) gap = max(gap, all[i + k].start - all[i + k - 1].end)
                val at = place(st.samples[0].x, st.samples[0].y, w, h, map)
                val wt = weight(peak)
                sentences.add(
                    lead + when {
                        map == TouchMap.LOWER ->
                            "在${at}${wt}地${if (gap < 0.6f) "连着拍了" else "拍了"}${count(run)}下"
                        map == TouchMap.BODY ->
                            "用指尖在${at}${wt}地${if (gap < 0.6f) "连着碰了" else "碰了"}${count(run)}下"
                        else ->
                            "指尖在${at}${wt}地${if (gap < 0.6f) "连着落了" else "落了"}${count(run)}下"
                    }
                )
                prevEnd = all[i + run - 1].end
                i += run
                continue
            }
            sentences.add(lead + single(st, w, h, map))
            prevEnd = st.end
            i++
        }
        val body = sentences.joinToString("；")
        return "<touch strokes=\"${all.size}\" span=\"${String.format(Locale.US, "%.1f", span)}s\">\n（她在摸你。）\n$body。\n</touch>"
    }
}
