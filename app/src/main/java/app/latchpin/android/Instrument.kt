package app.latchpin.android

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val space = FontFamily(
    Font(R.font.space_grotesk_regular),
    Font(R.font.space_grotesk_medium, FontWeight.Medium),
    Font(R.font.space_grotesk_semibold, FontWeight.SemiBold)
)
private val jet = FontFamily(Font(R.font.jetbrains_mono_regular), Font(R.font.jetbrains_mono_medium, FontWeight.Medium))
val mono = TextStyle(fontFamily = jet, fontSize = 14.sp, lineHeight = 20.sp, fontFeatureSettings = "tnum")
val compact = mono.copy(fontSize = 12.sp, lineHeight = 16.sp)
val corners = RoundedCornerShape(6.dp)

private fun face(size: Int, line: Int, weight: FontWeight) =
    TextStyle(fontFamily = space, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp)

private val instrumentType = Typography(
    headlineMedium = face(28, 36, FontWeight.Medium),
    headlineSmall = face(24, 32, FontWeight.Medium),
    titleLarge = face(22, 28, FontWeight.Medium),
    titleMedium = face(16, 24, FontWeight.SemiBold),
    titleSmall = face(14, 20, FontWeight.SemiBold),
    bodyLarge = face(16, 24, FontWeight.Normal),
    bodyMedium = face(14, 20, FontWeight.Normal),
    bodySmall = face(12, 16, FontWeight.Normal),
    labelLarge = face(16, 24, FontWeight.SemiBold),
    labelMedium = face(13, 18, FontWeight.Medium)
)

@Composable
fun LatchpinTheme(content: @Composable () -> Unit) {
    val base = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
    val bg = colorResource(R.color.lp_background)
    val text = colorResource(R.color.lp_text)
    val signal = colorResource(R.color.lp_primary)
    val palette = base.copy(
        background = bg, onBackground = text, surface = bg, onSurface = text,
        surfaceContainer = colorResource(R.color.lp_panel), surfaceContainerHigh = colorResource(R.color.lp_high),
        onSurfaceVariant = colorResource(R.color.lp_secondary),
        primary = signal, onPrimary = colorResource(R.color.lp_on_primary), surfaceTint = signal,
        secondaryContainer = colorResource(R.color.lp_selection),
        onSecondaryContainer = colorResource(R.color.lp_on_selection),
        outline = colorResource(R.color.lp_outline), outlineVariant = colorResource(R.color.lp_divider),
        error = colorResource(R.color.lp_error)
    )
    MaterialTheme(colorScheme = palette, typography = instrumentType,
        shapes = Shapes(small = corners, medium = corners, extraLarge = RoundedCornerShape(10.dp)), content = content)
}

@Composable
fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = corners, color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
fun Glyph(id: Int) {
    Icon(painterResource(id), contentDescription = null, modifier = Modifier.size(24.dp))
}

@Composable
fun Detail(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
