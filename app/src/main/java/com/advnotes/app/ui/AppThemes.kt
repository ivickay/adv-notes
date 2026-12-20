package com.advnotes.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.sin

/** The little landscape a theme shows in the sidebar and on its card in Settings. */
enum class Scene { HILLS, MOUNTAINS, WAVES, SEA, DUNES, PINES, BLOSSOM }

/**
 * A theme that colours the whole app, not only its accents: [bg] lies behind pages and covers, [rail] is the
 * bars and the sidebar, [panel] whatever opens on top, [card] a group on [bg]. [lightInk]: light text on colour.
 * Text on every one of them has a contrast of at least 4.4 : 1.
 */
class AppTheme(
    val key: String, val name: String, val lightInk: Boolean,
    val bg: Long, val rail: Long, val panel: Long, val card: Long, val high: Long, val selected: Long,
    val ink: Long, val muted: Long, val line: Long, val accent: Long, val onAccent: Long, val second: Long,
    val scene: Scene, /** glow, back, middle and front layer, sun or moon */ val sceneColors: List<Long>,
)

val APP_THEMES = listOf(
    AppTheme("ocean", "Ocean", true, bg = 0xFF4A70A6, rail = 0xFF3F6396, panel = 0xFF30507F, card = 0xFF4468A0, high = 0xFF6B91C4, selected = 0xFF30507F,
        ink = 0xFFFFFFFF, muted = 0xFFFFFFFF, line = 0xFF86A6D0, accent = 0xFFFFD27A, onAccent = 0xFF3A2600, second = 0xFF9FE0E8,
        Scene.WAVES, listOf(0xFF7FA6D6, 0xFF3B6AA6, 0xFF2C5790, 0xFF1F4578, 0xFFFFE7A8)),
    AppTheme("lagoon", "Lagoon", true, bg = 0xFF25767F, rail = 0xFF1E666F, panel = 0xFF154F57, card = 0xFF216D76, high = 0xFF469BA3, selected = 0xFF154F57,
        ink = 0xFFFFFFFF, muted = 0xFFFFFFFF, line = 0xFF66ABB2, accent = 0xFFFFCB6B, onAccent = 0xFF3A2500, second = 0xFFA8F0D8,
        Scene.HILLS, listOf(0xFF58B4B4, 0xFF1C6A72, 0xFF12545C, 0xFF0C3F47, 0xFFFFEBB0)),
    AppTheme("twilight", "Twilight", true, bg = 0xFF5A4A9C, rail = 0xFF4D3E8C, panel = 0xFF3B2E72, card = 0xFF6A5AAD, high = 0xFF7D6EBD, selected = 0xFF3B2E72,
        ink = 0xFFFFFFFF, muted = 0xFFE8E2F9, line = 0xFF9488CE, accent = 0xFFFFB0D8, onAccent = 0xFF43102F, second = 0xFFB9C8FF,
        Scene.MOUNTAINS, listOf(0xFF9B7FD4, 0xFF4B3B8E, 0xFF392C74, 0xFF281E58, 0xFFFFF1C9)),
    AppTheme("sakura", "Sakura", false, bg = 0xFFF8C8D6, rail = 0xFFF4B4C7, panel = 0xFFFFEDF2, card = 0xFFFDDCE5, high = 0xFFFFF4F7, selected = 0xFFFFEDF2,
        ink = 0xFF4A1630, muted = 0xFF7A3A55, line = 0xFFE79DB5, accent = 0xFFB81E56, onAccent = 0xFFFFFFFF, second = 0xFF8A4FA3,
        Scene.BLOSSOM, listOf(0xFFFFE3EC, 0xFFF09DB7, 0xFFE17B9C, 0xFFC75A80, 0xFFFFFFFF)),
    AppTheme("meadow", "Meadow", false, bg = 0xFFA8D8A2, rail = 0xFF94CB8E, panel = 0xFFEAF7E6, card = 0xFFBFE4BA, high = 0xFFF5FCF2, selected = 0xFFEAF7E6,
        ink = 0xFF14371B, muted = 0xFF2E5535, line = 0xFF79B873, accent = 0xFFA63A06, onAccent = 0xFFFFFFFF, second = 0xFF1F7A4A,
        Scene.HILLS, listOf(0xFFDDF3C9, 0xFF7CC07A, 0xFF57A660, 0xFF3A8A4C, 0xFFFFE27A)),
    AppTheme("sunset", "Sunset", false, bg = 0xFFF9AE85, rail = 0xFFF59B6C, panel = 0xFFFFEADD, card = 0xFFFCC5A6, high = 0xFFFFF5EE, selected = 0xFFFFEADD,
        ink = 0xFF481708, muted = 0xFF71311C, line = 0xFFE58355, accent = 0xFF8A1A63, onAccent = 0xFFFFFFFF, second = 0xFFB5440C,
        Scene.SEA, listOf(0xFFFFD9A0, 0xFFEE7A5E, 0xFFC9536B, 0xFF8B3A6E, 0xFFFFF0B8)),
    AppTheme("lavender", "Lavender", false, bg = 0xFFCDC0F5, rail = 0xFFBDAEEF, panel = 0xFFF2EDFF, card = 0xFFDCD2FA, high = 0xFFF8F5FF, selected = 0xFFF2EDFF,
        ink = 0xFF2A1960, muted = 0xFF4C3B83, line = 0xFFA593E0, accent = 0xFF6A28C9, onAccent = 0xFFFFFFFF, second = 0xFF2F6FB0,
        Scene.HILLS, listOf(0xFFEBE3FF, 0xFFA893E6, 0xFF8A72D6, 0xFF6A50BD, 0xFFFFF2C2)),
    AppTheme("citrus", "Citrus", false, bg = 0xFFFFDC72, rail = 0xFFFFCF4D, panel = 0xFFFFF8E0, card = 0xFFFFE799, high = 0xFFFFFCF0, selected = 0xFFFFF8E0,
        ink = 0xFF4A3100, muted = 0xFF745410, line = 0xFFE8B52E, accent = 0xFFB5360A, onAccent = 0xFFFFFFFF, second = 0xFF2F7A46,
        Scene.HILLS, listOf(0xFFFFF1B8, 0xFFFFB93B, 0xFFF79A2E, 0xFFE07A1F, 0xFFFFFFFF)),
    AppTheme("desert", "Desert", false, bg = 0xFFE6BA92, rail = 0xFFDCA97C, panel = 0xFFFCEFE2, card = 0xFFF0D0B2, high = 0xFFFEF8F2, selected = 0xFFFCEFE2,
        ink = 0xFF422310, muted = 0xFF623C21, line = 0xFFC98F5F, accent = 0xFF0B5E62, onAccent = 0xFFFFFFFF, second = 0xFFA8431A,
        Scene.DUNES, listOf(0xFFF8DDB8, 0xFFD89463, 0xFFC0774A, 0xFF9C5733, 0xFFFFF1CC)),
    AppTheme("midnight", "Midnight", true, bg = 0xFF18254F, rail = 0xFF111C40, panel = 0xFF263670, card = 0xFF213160, high = 0xFF33457F, selected = 0xFF263670,
        ink = 0xFFF3F6FF, muted = 0xFFB4C1EA, line = 0xFF45589A, accent = 0xFF8DB9FF, onAccent = 0xFF0B1D45, second = 0xFF7FE0D0,
        Scene.MOUNTAINS, listOf(0xFF34509A, 0xFF15224C, 0xFF0E183A, 0xFF080F28, 0xFFF5EFC8)),
    AppTheme("forest", "Forest", true, bg = 0xFF215E47, rail = 0xFF194D39, panel = 0xFF143E2E, card = 0xFF2A6A52, high = 0xFF3F8469, selected = 0xFF143E2E,
        ink = 0xFFF3FCF6, muted = 0xFFC3E0D1, line = 0xFF569A80, accent = 0xFFF5D470, onAccent = 0xFF332500, second = 0xFFA6E3A1,
        Scene.PINES, listOf(0xFF4F9A78, 0xFF1A5040, 0xFF113D30, 0xFF0A2B21, 0xFFFFF0B0)),
    AppTheme("berry", "Berry", true, bg = 0xFF80305A, rail = 0xFF6D254B, panel = 0xFF561C36, card = 0xFF8B3862, high = 0xFFA9527F, selected = 0xFF561C36,
        ink = 0xFFFFF5FA, muted = 0xFFF0C9DA, line = 0xFFBC6C95, accent = 0xFFFFC3DC, onAccent = 0xFF4A0F2E, second = 0xFFFFD98A,
        Scene.HILLS, listOf(0xFFC2618F, 0xFF6A2247, 0xFF531736, 0xFF3A0D25, 0xFFFFE2EE)),
    AppTheme("paper", "Paper", false, bg = 0xFFE4E9F1, rail = 0xFFFFFFFF, panel = 0xFFFFFFFF, card = 0xFFF4F6FA, high = 0xFFEDF1F7, selected = 0xFFDEE9FF,
        ink = 0xFF1A2330, muted = 0xFF556274, line = 0xFFCBD4E0, accent = 0xFF2B67E8, onAccent = 0xFFFFFFFF, second = 0xFF0F8B6F,
        Scene.HILLS, listOf(0xFFF4F7FC, 0xFFC9D7EE, 0xFFAFC3E5, 0xFF8FAADA, 0xFFFFE7A0)),
    AppTheme("ink", "Ink", true, bg = 0xFF17191F, rail = 0xFF1F222A, panel = 0xFF2B2F39, card = 0xFF242831, high = 0xFF383D49, selected = 0xFF2B2F39,
        ink = 0xFFEEF1F6, muted = 0xFFA9B1C0, line = 0xFF4A505E, accent = 0xFF8AB4FF, onAccent = 0xFF0C1E42, second = 0xFF7FE0C0,
        Scene.MOUNTAINS, listOf(0xFF323846, 0xFF20242D, 0xFF181B22, 0xFF101217, 0xFFE8EAF0)),
)

fun schemeFor(t: AppTheme): ColorScheme {
    val bg = Color(t.bg); val ink = Color(t.ink); val accent = Color(t.accent); val on = Color(t.onAccent)
    val rail = Color(t.rail); val panel = Color(t.panel); val card = Color(t.card); val high = Color(t.high); // One shade off [panel]: Material picks a surface's text colour by looking its background up in the scheme.
    val sel = Color(t.selected xor 1L)
    // Chosen chips and the empty part of sliders, which have to show on every one of the theme's surfaces.
    val chip = (if (t.lightInk) ink.copy(alpha = 0.2f) else accent.copy(alpha = 0.22f)).compositeOver(panel)
    val muted = Color(t.muted); val line = Color(t.line); val second = Color(t.second)
    val error = if (t.lightInk) Color(0xFFFFB4AB) else Color(0xFFA8201A)
    val errorBox = error.copy(alpha = 0.2f).compositeOver(panel)
    return if (t.lightInk) darkColorScheme(
        primary = accent, onPrimary = on, primaryContainer = sel, onPrimaryContainer = accent, inversePrimary = panel,
        secondary = second, onSecondary = on, secondaryContainer = chip, onSecondaryContainer = ink,
        tertiary = second, onTertiary = on, tertiaryContainer = sel, onTertiaryContainer = ink,
        background = bg, onBackground = ink, surface = bg, onSurface = ink, surfaceVariant = high, onSurfaceVariant = muted, surfaceTint = accent,
        inverseSurface = ink, inverseOnSurface = panel, error = error, onError = Color(0xFF5C0B07), errorContainer = errorBox, onErrorContainer = ink,
        outline = muted, outlineVariant = line, scrim = Color.Black, surfaceBright = high, surfaceDim = panel,
        surfaceContainerLowest = card, surfaceContainerLow = card, surfaceContainer = rail, surfaceContainerHigh = panel, surfaceContainerHighest = high,
    ) else lightColorScheme(
        primary = accent, onPrimary = on, primaryContainer = sel, onPrimaryContainer = accent, inversePrimary = panel,
        secondary = second, onSecondary = Color.White, secondaryContainer = chip, onSecondaryContainer = ink,
        tertiary = second, onTertiary = Color.White, tertiaryContainer = sel, onTertiaryContainer = ink,
        background = bg, onBackground = ink, surface = bg, onSurface = ink, surfaceVariant = high, onSurfaceVariant = muted, surfaceTint = accent,
        inverseSurface = ink, inverseOnSurface = panel, error = error, onError = Color.White, errorContainer = errorBox, onErrorContainer = ink,
        outline = muted, outlineVariant = line, scrim = Color.Black, surfaceBright = high, surfaceDim = rail,
        surfaceContainerLowest = card, surfaceContainerLow = card, surfaceContainer = rail, surfaceContainerHigh = panel, surfaceContainerHighest = high,
    )
}

/** The theme in use, or null with the wallpaper's or a code editor's colours. */
val LocalAppTheme = androidx.compose.runtime.staticCompositionLocalOf<AppTheme?> { null }

/** Draws [t]'s landscape along the bottom of the space it is given. */
@Composable
fun ThemeScene(t: AppTheme, modifier: Modifier = Modifier) = Canvas(modifier) { landscape(t) }

internal fun rnd(i: Int, s: Int): Float { val v = sin(i * 78.233 + s * 37.719) * 43758.5453; return (v - floor(v)).toFloat() }

internal fun DrawScope.pine(x: Float, y: Float, s: Float, color: Color) {
    for (k in 0..2) {
        val top = y - s * (0.28f + 0.24f * k); val q = s * (0.30f - 0.07f * k)
        drawPath(Path().apply { moveTo(x - q, top + s * 0.3f); lineTo(x, top - s * 0.08f); lineTo(x + q, top + s * 0.3f); close() }, color)
    }
    drawRect(color, Offset(x - s * 0.03f, y - s * 0.05f), Size(s * 0.06f, s * 0.08f))
}

/** [sky]: with its own glow, sun and stars. Wider than a card there is more of everything instead of the same stretched. */
internal fun DrawScope.landscape(t: AppTheme, sky: Boolean = true) {
    val w = size.width; val h = size.height
    val wide = (w / h / 1.35f).coerceIn(1f, 12f)
    val c = t.sceneColors.map { Color(it) }
    val glow = c[0]; val back = c[1]; val mid = c[2]; val front = c[3]; val light = c[4]
    if (sky) drawRect(Brush.verticalGradient(0f to glow.copy(alpha = 0f), 0.75f to glow.copy(alpha = 0.8f), 1f to glow.copy(alpha = 0.8f)))
    fun sun(x: Float, y: Float, r: Float) {
        if (!sky) return
        drawCircle(light.copy(alpha = 0.18f), h * r * 1.7f, Offset(w * x, h * y)); drawCircle(light.copy(alpha = 0.95f), h * r, Offset(w * x, h * y))
    }
    fun wave(base: Float, amp: Float, f: Float, ph: Float, color: Color) {
        val p = Path().apply { moveTo(0f, h) }
        val n = (48 * wide).toInt()
        for (i in 0..n) {
            val x = i / n.toFloat(); val a = x * f * (1 + (wide - 1) * 0.7f) * 2 * PI
            p.lineTo(x * w, h * (base - amp * (sin(a + ph) * 0.65 + sin(a * 2.3 + ph * 1.7) * 0.35)).toFloat())
        }
        p.lineTo(w, h); p.close(); drawPath(p, color)
    }
    fun peaks(base: Float, amp: Float, few: Int, seed: Int, color: Color) {
        val n = (few * wide).toInt()
        val p = Path().apply { moveTo(0f, h) }
        for (i in 0..n) {
            val v = sin(i * 12.9898 + seed) * 43758.5453; val r = (v - floor(v)).toFloat()
            p.lineTo(w * i / n, h * (base - if (i % 2 == 1) amp * (0.55f + 0.45f * r) else amp * 0.12f * r))
        }
        p.lineTo(w, h); p.close(); drawPath(p, color)
    }
    when (t.scene) {
        Scene.HILLS -> { sun(0.74f, 0.36f, 0.12f); wave(0.62f, 0.10f, 0.9f, 0.4f, back); wave(0.74f, 0.09f, 1.2f, 2.1f, mid); wave(0.88f, 0.06f, 1f, 4f, front) }
        Scene.MOUNTAINS -> {
            if (sky) for (i in 0 until 34) drawCircle(light.copy(alpha = 0.4f + 0.6f * rnd(i, 4)), h * (0.006f + 0.009f * rnd(i, 3)), Offset(w * rnd(i, 1), h * 0.55f * rnd(i, 2)))
            sun(0.76f, 0.24f, 0.09f); peaks(0.72f, 0.40f, 9, 1, back); peaks(0.82f, 0.32f, 12, 5, mid); wave(0.90f, 0.05f, 1.3f, 1f, front)
        }
        Scene.WAVES -> { sun(0.72f, 0.32f, 0.11f); wave(0.60f, 0.04f, 2f, 0.3f, back); wave(0.72f, 0.045f, 2.4f, 1.6f, mid); wave(0.85f, 0.05f, 1.9f, 3.1f, front) }
        Scene.SEA -> {
            sun(0.5f, 0.56f, 0.17f); drawRect(back, Offset(0f, h * 0.62f), Size(w, h * 0.38f))
            if (sky) for (i in 0 until 7) { val q = w * (0.13f - 0.012f * i); drawRect(light.copy(alpha = 0.75f - 0.09f * i), Offset(w * 0.5f - q + w * 0.02f * sin(i * 2f), h * (0.65f + 0.045f * i)), Size(2 * q, h * 0.014f)) }
            wave(0.80f, 0.03f, 2.2f, 1f, mid); wave(0.91f, 0.03f, 1.7f, 3f, front)
        }
        Scene.DUNES -> { sun(0.28f, 0.34f, 0.12f); wave(0.66f, 0.10f, 0.7f, 1.2f, back); wave(0.80f, 0.10f, 0.8f, 3.4f, mid); wave(0.92f, 0.05f, 0.9f, 0.5f, front)
            if (!sky) for (i in 0 until (4 * wide).toInt()) with(Scenery) { cactus(w * (i + 0.15f + 0.7f * rnd(i, 7)) / (4 * wide), h * (0.95f + 0.03f * rnd(i, 9)), h * (0.2f + 0.16f * rnd(i, 8)), front) } }
        Scene.PINES -> {
            sun(0.75f, 0.3f, 0.10f); wave(0.66f, 0.08f, 0.9f, 0.4f, back)
            val far = (11 * wide).toInt(); val near = (6 * wide).toInt()
            for (i in 0 until far) pine(w * (i + 0.5f) / far, h * (0.84f + 0.03f * rnd(i, 5)), h * (0.26f + 0.12f * rnd(i, 6)), mid)
            wave(0.84f, 0.03f, 1.2f, 2f, mid)
            for (i in 0 until near) pine(w * (i + 0.2f + 0.6f * rnd(i, 7)) / near, h * 0.97f, h * (0.34f + 0.14f * rnd(i, 8)), front)
            wave(0.95f, 0.02f, 1f, 0f, front)
        }
        Scene.BLOSSOM -> {
            sun(0.72f, 0.34f, 0.13f); wave(0.68f, 0.09f, 0.9f, 0.4f, back); wave(0.82f, 0.07f, 1.2f, 2.1f, mid); wave(0.93f, 0.04f, 1f, 4f, front)
            if (sky) for (i in 0 until 22) {
                val at = Offset(w * rnd(i, 1), h * 0.85f * rnd(i, 2))
                rotate(360f * rnd(i, 3), at) { drawOval((if (i % 3 != 0) light else mid).copy(alpha = 0.55f + 0.4f * rnd(i, 5)), at - Offset(h * 0.028f, h * 0.015f), Size(h * 0.056f, h * 0.03f)) }
            }
        }
    }
}
