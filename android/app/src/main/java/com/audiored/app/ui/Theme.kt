package com.audiored.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

val Red = Color(0xFFE53935)
val RedDark = Color(0xFFB71C1C)

private val DarkColors = darkColorScheme(
    primary = Red,
    onPrimary = Color.White,
    primaryContainer = RedDark,
    onPrimaryContainer = Color.White,
    secondary = Color(0xFFFF8A80),
    background = Color(0xFF111214),
    onBackground = Color(0xFFE8E8EA),
    surface = Color(0xFF1A1B1E),
    onSurface = Color(0xFFE8E8EA),
    surfaceVariant = Color(0xFF26272B),
    onSurfaceVariant = Color(0xFFB8B8BE),
    outline = Color(0xFF3A3B40),
)

@Composable
fun AudioRedTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = DarkColors, content = content)
}

/** Индикатор уровня сигнала, dBFS -60..0. */
@Composable
fun LevelMeter(db: Float, modifier: Modifier = Modifier) {
    val frac = ((db + 60f) / 60f).coerceIn(0f, 1f)
    Canvas(modifier.fillMaxWidth().height(10.dp)) {
        val r = CornerRadius(size.height / 2, size.height / 2)
        drawRoundRect(Color(0xFF2C2D31), cornerRadius = r)
        if (frac > 0f) {
            drawRoundRect(
                brush = Brush.horizontalGradient(
                    0f to Color(0xFF2ECC71), 0.6f to Color(0xFF2ECC71), 0.85f to Color(0xFFF1C40F), 1f to Color(0xFFE74C3C),
                    startX = 0f, endX = size.width,
                ),
                size = Size(size.width * frac, size.height),
                cornerRadius = r,
            )
        }
    }
}
