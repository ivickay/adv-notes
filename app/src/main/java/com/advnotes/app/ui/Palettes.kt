package com.advnotes.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.advnotes.app.AdvNotesApp
import com.advnotes.app.data.AppSettings
import com.advnotes.app.i18n.tr

/** Five colours that go together. */
class Palette(private val en: String, vararg c: Long) {
    val colors = c.map { (it or 0xFF000000).toInt() }
    val label: String get() = tr(en)
}

/** The five colours beside the pen and beside the highlighter. Every one can be changed, or all five by picking a palette. */
object Palettes {
    const val COUNT = 5
    private const val MARKER = 0x66000000

    val PEN = listOf(
        Palette("Classic", 0x1A1A1A, 0x1F3FBF, 0xD62828, 0x138A36, 0x7B2CBF),
        Palette("Blueprint", 0x14213D, 0x1D4E89, 0x2A7FBA, 0xC8102E, 0xE07A1F),
        Palette("Lecture", 0x22223B, 0x0B7A75, 0xD7263D, 0xF46036, 0x5C4D9A),
        Palette("Forest", 0x1B2E22, 0x2D6A4F, 0x6A994E, 0xA47148, 0xBC4749),
        Palette("Ocean", 0x03254C, 0x1167B1, 0x0096A6, 0x2A9D8F, 0xE76F51),
        Palette("Sunset", 0x3D1E3B, 0x8B2E6B, 0xD1345B, 0xF2643D, 0xE89A1C),
        Palette("Autumn", 0x3A2618, 0x8C2F1B, 0xC4571B, 0xC98A12, 0x5E6B2E),
        Palette("Berry", 0x2B0F2E, 0x6A1B57, 0xA4216E, 0xE0457B, 0x4056A1),
        Palette("Jewel", 0x10183A, 0x0F52BA, 0x00785A, 0x9B111E, 0x6C2DC7),
        Palette("Retro", 0x2F3E46, 0x1F7A8C, 0xBF4342, 0xE09F3E, 0x6D597A),
        Palette("Candy", 0x3C3489, 0xE5397F, 0xFF7A2F, 0x12A594, 0x1E90E8),
        Palette("Neon", 0x111111, 0xFF1F8F, 0x7A1CFF, 0x00A3FF, 0x00B84A),
        Palette("Pastel", 0x5B5F97, 0xE58AA6, 0x6FB7C9, 0x86B77E, 0xE3A857),
        Palette("Earth", 0x2E2A25, 0x6B4F3A, 0x9C6644, 0x7F8F5A, 0x476A6F),
        Palette("Resistor bands", 0x1A1A1A, 0x7B3F00, 0xD62828, 0xF07C12, 0xE0B400),
        Palette("Pencil case", 0x3B3F46, 0x6C757D, 0x2F5DA8, 0xB23A48, 0x4D7C4A),
        Palette("Chalk (dark paper)", 0xFFFFFF, 0xFFE066, 0x8CE0B0, 0x8CC8FF, 0xFFA3B5),
    )
    val MARKERS = listOf(
        Palette("Classic", 0xFFE14D, 0x56E39F, 0xFF7EB6, 0x74C0FC, 0xFFA94D),
        Palette("Bright", 0xFFF000, 0x39FF14, 0xFF2FA0, 0x00D5FF, 0xFF7A00),
        Palette("Soft", 0xFFEFA0, 0xC4E8B5, 0xFFC9D6, 0xBFDDF5, 0xE0CCF5),
        Palette("Citrus", 0xFFF066, 0xFFD43B, 0xFFB347, 0xC6E548, 0xFF8E72),
        Palette("Ocean", 0x7FE7E1, 0x74C0FC, 0x8FA8FF, 0x9BE8C0, 0xFFE08A),
        Palette("Garden", 0xB7E36B, 0x6ED69A, 0xFFE066, 0xFF9EB8, 0xC3A6F2),
        Palette("Sunset", 0xFFD166, 0xFFA062, 0xFF7F7F, 0xF78FC4, 0xC89BF0),
        Palette("Berry", 0xFF8FB8, 0xE59BEA, 0xB197FC, 0x91B4FF, 0xFFC2A8),
        Palette("Mint", 0xA8F0D0, 0x8BE3DC, 0xC9F29B, 0xFFF1A6, 0xA9D3FF),
        Palette("Autumn", 0xF5C26B, 0xE89F71, 0xD9B38C, 0xC5CF7A, 0xF0A6A0),
        Palette("Candy", 0xFF9ED8, 0x9BE7FF, 0xFFF38A, 0xB9F5A6, 0xD6B3FF),
        Palette("Grey and one", 0xC9CED6, 0x9AA3B0, 0xFFE14D, 0xFFB38A, 0x9ED8FF),
    )

    private fun parse(s: String): List<Int>? = runCatching { s.split('.').map { it.toLong(16).toInt() } }.getOrNull()?.takeIf { it.size == COUNT }
    private fun write(l: List<Int>) = l.joinToString(".") { Integer.toHexString(it) }

    /** The five to show; the highlighter's are see-through. */
    fun now(s: AppSettings, marker: Boolean): List<Int> =
        (parse(if (marker) s.markerColors else s.penColors) ?: (if (marker) MARKERS else PEN)[0].colors).let { l -> if (marker) l.map(::seeThrough) else l }
    fun seeThrough(c: Int) = (c and 0xFFFFFF) or MARKER
    fun set(l: List<Int>, marker: Boolean) = write(l.map { it or 0xFF000000.toInt() }).let { v -> AdvNotesApp.instance.settings.update { if (marker) it.copy(markerColors = v) else it.copy(penColors = v) } }

    /** The student's own sets of five. */
    fun mine(s: AppSettings): List<List<Int>> = s.myPalettes.split(' ').mapNotNull(::parse)
    fun keep(l: List<Int>) = AdvNotesApp.instance.settings.update { s -> s.copy(myPalettes = (listOf(write(l)) + s.myPalettes.split(' ').filter { it.isNotBlank() && it != write(l) }).joinToString(" ")) }
    fun drop(l: List<Int>) = AdvNotesApp.instance.settings.update { s -> s.copy(myPalettes = s.myPalettes.split(' ').filter { it.isNotBlank() && it != write(l) }.joinToString(" ")) }
}

/**
 * The five colours and the palette button. Tapping a colour takes it; tapping the one in use opens the picker, and
 * what is chosen there takes its place. [size]: of a dot.
 */
@Composable
fun PaletteDots(color: Int, marker: Boolean, onPick: (Int) -> Unit) {
    val s by AdvNotesApp.instance.settings.state.collectAsState()
    val five = Palettes.now(s, marker)
    val at = five.indexOf(color)
    var editing by remember { mutableStateOf<Int?>(null) }
    var palettes by remember { mutableStateOf(false) }
    five.forEachIndexed { i, c -> ColorDot(c, i == at) { if (i == at) editing = i else onPick(c) } }
    Box {
        BarButton(L.Palette, tr("Colour palettes")) { palettes = true }
        PanelMenu(palettes, { palettes = false }, Modifier.width(300.dp), title = tr("Colour palettes")) {
            PaletteList(five, marker) { l ->
                palettes = false
                Palettes.set(l, marker)
                l[at.coerceAtLeast(0)].let { onPick(if (marker) Palettes.seeThrough(it) else it) }
            }
        }
    }
    editing?.let { i ->
        ColorPickerDialog(five.getOrElse(i) { color }, onDismiss = { editing = null }) { c ->
            editing = null
            val v = if (marker) Palettes.seeThrough(c) else c
            // One that is among the five already is simply taken.
            if (v !in five) Palettes.set(five.toMutableList().also { it[i] = v }, marker)
            onPick(v)
        }
    }
}

@Composable
private fun PaletteList(five: List<Int>, marker: Boolean, onPick: (List<Int>) -> Unit) {
    val s by AdvNotesApp.instance.settings.state.collectAsState()
    val solid = five.map { it or 0xFF000000.toInt() }
    val mine = Palettes.mine(s); val ready = if (marker) Palettes.MARKERS else Palettes.PEN
    val cs = MaterialTheme.colorScheme
    @Composable fun line(name: String, colors: List<Int>, end: @Composable () -> Unit = {}) = Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp).clip(RoundedCornerShape(12.dp)).background(if (colors == solid) cs.primaryContainer else Color.Transparent)
            .clickable { onPick(colors) }.semantics { contentDescription = tr("Palette: {0}", name) }.padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = if (colors == solid) cs.primary else cs.onSurface)
        colors.forEach { Box(Modifier.size(20.dp).background(Color(it), CircleShape).border(1.dp, cs.outlineVariant, CircleShape)) }
        end()
    }
    Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
        if (mine.none { it == solid } && ready.none { it.colors == solid }) PanelItem(tr("Keep my five as a palette"), L.Add) { Palettes.keep(solid) }
        mine.forEachIndexed { i, l -> line(tr("Mine {0}", i + 1), l) {
            Box(Modifier.size(28.dp).clip(CircleShape).clickable { Palettes.drop(l) }, contentAlignment = Alignment.Center) { Icon(L.Close, tr("Remove"), Modifier.size(14.dp), tint = cs.onSurfaceVariant) }
        } }
        ready.forEach { line(it.label, it.colors) }
    }
}
