package com.warehouse.rfid.edge.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.warehouse.rfid.edge.ui.theme.TabularNumsStyle
import com.warehouse.rfid.edge.ui.theme.WarehouseTheme

/**
 * A single-tag proximity locator: concentric track rings, a filled core sized by how close the
 * tag is (0-100, from RFIDWithUHFUART.startLocation's IUHFLocationCallback), and a soft pulse
 * while actively searching. Not a true directional radar (no angle data on this hardware path) —
 * value alone, same "hot/cold" feedback as the SDK's own locate feature.
 */
@Composable
fun ProximityRadar(
    value: Int,
    valid: Boolean,
    isSearching: Boolean,
    modifier: Modifier = Modifier,
) {
    val animatedValue by animateFloatAsState(
        targetValue = value.coerceIn(0, 100) / 100f,
        label = "proximity",
    )
    val trackColor = MaterialTheme.colorScheme.surfaceVariant
    val coreColor = if (valid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    val glowColor = WarehouseTheme.extendedColors.glow

    val pulseTransition = rememberInfiniteTransition(label = "radarPulse")
    val pulse by pulseTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Restart),
        label = "pulseFraction",
    )

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val maxRadius = size.minDimension / 2f
            val center = Offset(size.width / 2f, size.height / 2f)
            val trackStroke = Stroke(width = 2.dp.toPx())

            // Static track rings
            for (fraction in listOf(0.4f, 0.65f, 0.9f)) {
                drawCircle(color = trackColor, radius = maxRadius * fraction, center = center, style = trackStroke)
            }

            // Outward pulse while actively searching and getting a valid reading
            if (isSearching && valid && value > 0) {
                val pulseRadius = maxRadius * 0.3f + (maxRadius * 0.6f * pulse)
                val pulseAlpha = (1f - pulse).coerceIn(0f, 1f) * 0.5f
                drawCircle(
                    color = glowColor.copy(alpha = pulseAlpha),
                    radius = pulseRadius,
                    center = center,
                    style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round),
                )
            }

            // Core, sized by proximity value
            val coreRadius = (maxRadius * 0.22f) + (maxRadius * 0.55f * animatedValue)
            drawCircle(color = coreColor.copy(alpha = if (valid) 0.9f else 0.35f), radius = coreRadius, center = center)
        }
        Text(
            if (valid) "$value%" else "—",
            style = MaterialTheme.typography.headlineMedium.merge(TabularNumsStyle),
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
