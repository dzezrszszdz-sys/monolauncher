package app.monolauncher

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val FONT_RES = listOf(
    R.font.roboto_var,
    R.font.dmsans_var,
    R.font.montserrat_var,
    R.font.sourcesans_var,
)
val FONT_NAMES = listOf("Roboto", "DM Sans", "Montserrat", "Source Sans")

/** Változtatható betűtípusok: a vastagság minden telefonon pontosan úgy jelenik meg, ahogy kérjük. */
@OptIn(ExperimentalTextApi::class)
fun appFont(index: Int, weight: Int): FontFamily = FontFamily(
    Font(
        resId = FONT_RES[index.coerceIn(0, FONT_RES.lastIndex)],
        weight = FontWeight(weight),
        variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
    )
)

val UiFont500: FontFamily = appFont(0, 500)

/** A listák betűtípusa (a beállításokban választható). */
val LocalAppFont = compositionLocalOf<FontFamily> { UiFont500 }

/** Választható kiemelőszínek. */
val ACCENTS = listOf(
    Color.White,
    Color(0xFFF4A7C3),
    Color(0xFFC3A6FF),
    Color(0xFF9BE8C4),
    Color(0xFFFFD28A),
    Color(0xFFFF8A8A),
    Color(0xFF8AC4FF),
)

object Ui {
    val bg = Color.Black
    val fg = Color.White
    val dim = Color(0x99FFFFFF)
    val faint = Color(0x33FFFFFF)
    val line = Color(0x26FFFFFF)
    val card = Color(0xFF111111)
    val shape = RoundedCornerShape(28.dp)
}

/** A referencia-képernyő arányai (kártya-magasság/szélesség százalékában). */
@Immutable
class Dims(val w: Dp, val h: Dp) {
    val rowH: Dp = h * 0.0628f
    val iconStart: Dp = w * 0.13f
    val textStart: Dp = w * 0.267f
}

@Composable
fun LauncherTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color.White,
            onPrimary = Color.Black,
            background = Color.Black,
            onBackground = Color.White,
            surface = Ui.card,
            onSurface = Color.White,
        ),
        content = content,
    )
}
