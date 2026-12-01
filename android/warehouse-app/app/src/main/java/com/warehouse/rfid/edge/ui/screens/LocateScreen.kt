package com.warehouse.rfid.edge.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.warehouse.rfid.edge.ui.components.AppTopBar
import com.warehouse.rfid.edge.ui.components.PrimaryButton
import com.warehouse.rfid.edge.ui.components.ProximityRadar
import com.warehouse.rfid.edge.ui.components.SecondaryButton
import com.warehouse.rfid.edge.ui.components.WarehouseCard
import com.warehouse.rfid.edge.ui.theme.Spacing
import com.warehouse.rfid.edge.ui.theme.WarehouseAppTheme

data class LocateScreenState(
    val sku: String,
    val productName: String,
    val knownLocation: String?,
    val isSearching: Boolean,
    val proximityValue: Int,
    val isValid: Boolean,
    val statusText: String,
)

class LocateScreenCallbacks(
    val onBack: () -> Unit,
    val onStartStop: () -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocateScreen(state: LocateScreenState, callbacks: LocateScreenCallbacks) {
    Scaffold(
        topBar = {
            AppTopBar(title = "Locate Tag", subtitle = state.sku, onBack = callbacks.onBack)
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = Spacing.lg, vertical = Spacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            WarehouseCard(modifier = Modifier.fillMaxWidth()) {
                Text(state.productName, style = MaterialTheme.typography.titleMedium)
                Text(
                    "SKU ${state.sku}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!state.knownLocation.isNullOrEmpty()) {
                    Text(
                        "Last known location: ${state.knownLocation}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(Spacing.xxl))

            ProximityRadar(
                value = state.proximityValue,
                valid = state.isValid,
                isSearching = state.isSearching,
                modifier = Modifier.size(260.dp),
            )

            Spacer(Modifier.height(Spacing.xl))

            Text(
                state.statusText,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(Spacing.xxl))

            if (state.isSearching) {
                SecondaryButton(text = "Stop", onClick = callbacks.onStartStop, modifier = Modifier.fillMaxWidth())
            } else {
                PrimaryButton(text = "Start searching", onClick = callbacks.onStartStop, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun LocateScreenPreview() {
    WarehouseAppTheme {
        LocateScreen(
            state = LocateScreenState(
                sku = "SKU-1",
                productName = "Blue Widget",
                knownLocation = "Rack A1",
                isSearching = true,
                proximityValue = 62,
                isValid = true,
                statusText = "Getting warmer",
            ),
            callbacks = LocateScreenCallbacks(onBack = {}, onStartStop = {}),
        )
    }
}
