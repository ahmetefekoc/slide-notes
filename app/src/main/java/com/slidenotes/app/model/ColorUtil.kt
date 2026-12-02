package com.slidenotes.app.model

import kotlin.math.roundToInt

/**
 * Pure Kotlin ARGB color utilities (Android & JVM unit-test safe).
 */
object ColorUtil {
    const val WHITE: Int = 0xFFFFFFFF.toInt()
    const val BLACK: Int = 0xFF000000.toInt()
    const val DARK_TEXT: Int = 0xFF1E232D.toInt()
    const val DARK_GRAY: Int = 0xFF444444.toInt()
    const val BORDER_GRAY: Int = 0xFFC8CDD7.toInt()

    fun argb(alpha: Int, red: Int, green: Int, blue: Int): Int {
        return ((alpha and 0xFF) shl 24) or
            ((red and 0xFF) shl 16) or
            ((green and 0xFF) shl 8) or
            (blue and 0xFF)
    }

    fun rgb(red: Int, green: Int, blue: Int): Int = argb(255, red, green, blue)

    fun alpha(color: Int): Int = (color ushr 24) and 0xFF
    fun red(color: Int): Int = (color ushr 16) and 0xFF
    fun green(color: Int): Int = (color ushr 8) and 0xFF
    fun blue(color: Int): Int = color and 0xFF

    fun withAlpha(color: Int, alpha: Int): Int {
        return (color and 0x00FFFFFF) or ((alpha.coerceIn(0, 255) and 0xFF) shl 24)
    }

    fun parseHexRgb(hex: String?, defaultColor: Int = DARK_TEXT): Int {
        if (hex.isNullOrBlank()) return defaultColor
        val clean = hex.trim().removePrefix("#")
        return try {
            when (clean.length) {
                6 -> (0xFF000000L or clean.toLong(16)).toInt()
                8 -> clean.toLong(16).toInt()
                else -> defaultColor
            }
        } catch (_: NumberFormatException) {
            defaultColor
        }
    }

    /**
     * Apply OOXML color transforms: lumMod, lumOff, tint, shade, alpha (all in 1/100000 units, e.g. 50000 = 50%).
     */
    fun applyOoxmlModifiers(
        baseColor: Int,
        lumMod: Int? = null,
        lumOff: Int? = null,
        tint: Int? = null,
        shade: Int? = null,
        alphaMod: Int? = null
    ): Int {
        var r = red(baseColor) / 255f
        var g = green(baseColor) / 255f
        var b = blue(baseColor) / 255f
        var a = alpha(baseColor) / 255f

        if (tint != null) {
            val t = tint / 100000f
            r = r * t + (1f - t)
            g = g * t + (1f - t)
            b = b * t + (1f - t)
        }
        if (shade != null) {
            val s = shade / 100000f
            r *= s
            g *= s
            b *= s
        }
        if (lumMod != null || lumOff != null) {
            val hsl = rgbToHsl(r, g, b)
            var l = hsl[2]
            if (lumMod != null) l *= (lumMod / 100000f)
            if (lumOff != null) l += (lumOff / 100000f)
            hsl[2] = l.coerceIn(0f, 1f)
            val rgb = hslToRgb(hsl[0], hsl[1], hsl[2])
            r = rgb[0]
            g = rgb[1]
            b = rgb[2]
        }
        if (alphaMod != null) {
            a = (alphaMod / 100000f).coerceIn(0f, 1f)
        }
        return argb(
            (a * 255f).roundToInt().coerceIn(0, 255),
            (r * 255f).roundToInt().coerceIn(0, 255),
            (g * 255f).roundToInt().coerceIn(0, 255),
            (b * 255f).roundToInt().coerceIn(0, 255)
        )
    }

    private fun rgbToHsl(r: Float, g: Float, b: Float): FloatArray {
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val l = (max + min) / 2f
        if (max == min) return floatArrayOf(0f, 0f, l)
        val d = max - min
        val s = if (l > 0.5f) d / (2f - max - min) else d / (max + min)
        val h = when (max) {
            r -> ((g - b) / d + (if (g < b) 6f else 0f)) / 6f
            g -> ((b - r) / d + 2f) / 6f
            else -> ((r - g) / d + 4f) / 6f
        }
        return floatArrayOf(h, s, l)
    }

    private fun hslToRgb(h: Float, s: Float, l: Float): FloatArray {
        if (s == 0f) return floatArrayOf(l, l, l)
        val q = if (l < 0.5f) l * (1f + s) else l + s - l * s
        val p = 2f * l - q
        fun hue2rgb(tIn: Float): Float {
            var t = tIn
            if (t < 0f) t += 1f
            if (t > 1f) t -= 1f
            return when {
                t < 1f / 6f -> p + (q - p) * 6f * t
                t < 1f / 2f -> q
                t < 2f / 3f -> p + (q - p) * (2f / 3f - t) * 6f
                else -> p
            }
        }
        return floatArrayOf(hue2rgb(h + 1f / 3f), hue2rgb(h), hue2rgb(h - 1f / 3f))
    }
}
