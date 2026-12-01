package com.warehouse.rfid.edge.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.warehouse.rfid.edge.ActivityDayCount
import com.warehouse.rfid.edge.DashboardStats
import com.warehouse.rfid.edge.LocationStockStats
import com.warehouse.rfid.edge.ui.components.ActivityColumnChart
import com.warehouse.rfid.edge.ui.components.AppTopBar
import com.warehouse.rfid.edge.ui.components.ChartSeries
import com.warehouse.rfid.edge.ui.components.ErrorState
import com.warehouse.rfid.edge.ui.components.LocationDonutCard
import com.warehouse.rfid.edge.ui.components.PrimaryButton
import com.warehouse.rfid.edge.ui.components.ProportionSegment
import com.warehouse.rfid.edge.ui.components.ProportionSummary
import com.warehouse.rfid.edge.ui.components.SecondaryButton
import com.warehouse.rfid.edge.ui.components.ShimmerBlock
import com.warehouse.rfid.edge.ui.components.StatCard
import com.warehouse.rfid.edge.ui.components.TertiaryButton
import com.warehouse.rfid.edge.ui.components.TopBarAction
import com.warehouse.rfid.edge.ui.components.WarehouseCard
import com.warehouse.rfid.edge.ui.theme.Spacing
import com.warehouse.rfid.edge.ui.theme.WarehouseAppTheme
import com.warehouse.rfid.edge.ui.theme.WarehouseTheme

sealed interface HomeUiState {
    data object Loading : HomeUiState
    data class Success(val stats: DashboardStats, val updatedAt: String) : HomeUiState
    data class Error(val message: String) : HomeUiState
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    uiState: HomeUiState,
    onRefresh: () -> Unit,
    onTagRegistration: () -> Unit,
    onRecordActivity: () -> Unit,
    onFindProduct: () -> Unit,
    onSettings: () -> Unit,
    userLabel: String? = null,
    canRegister: Boolean = true,
    onLogout: () -> Unit = {},
) {
    Scaffold(
        topBar = {
            AppTopBar(
                title = "RFID Warehouse",
                subtitle = listOfNotNull(
                    userLabel,
                    when (uiState) {
                        is HomeUiState.Success -> "Updated ${uiState.updatedAt}"
                        is HomeUiState.Error -> "Unable to load stats"
                        HomeUiState.Loading -> "Loading…"
                    },
                ).joinToString(" · "),
                actions = listOf(
                    TopBarAction(Icons.Rounded.Settings, "RFID power settings", onSettings),
                    TopBarAction(Icons.Rounded.Refresh, "Refresh", onRefresh),
                    TopBarAction(Icons.AutoMirrored.Rounded.Logout, "Log out", onLogout),
                ),
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.lg, vertical = Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.xl),
        ) {
            when (uiState) {
                HomeUiState.Loading -> HomeLoadingContent()
                is HomeUiState.Error -> ErrorState(message = uiState.message)
                is HomeUiState.Success -> HomeContent(uiState.stats)
            }

            Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                PrimaryButton(
                    text = "Tag Registration",
                    onClick = onTagRegistration,
                    enabled = canRegister,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!canRegister) {
                    Text(
                        "Your account is view-only, so it can't register tags.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                SecondaryButton(text = "Record Activity", onClick = onRecordActivity, modifier = Modifier.fillMaxWidth())
                TertiaryButton(text = "Find Product", onClick = onFindProduct, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun HomeLoadingContent() {
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        repeat(3) {
            ShimmerBlock(modifier = Modifier.weight(1f), height = 64.dp)
        }
    }
    ShimmerBlock(modifier = Modifier.fillMaxWidth(), height = 220.dp)
    Spacer(Modifier.height(Spacing.sm))
    ShimmerBlock(modifier = Modifier.fillMaxWidth(), height = 220.dp)
}

@Composable
private fun HomeContent(stats: DashboardStats) {
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        StatCard(
            label = "Available",
            value = stats.available.toString(),
            valueColor = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        StatCard(
            label = "Checked out",
            value = stats.checkedOut.toString(),
            modifier = Modifier.weight(1f),
        )
        StatCard(
            label = "Missing",
            value = stats.missing.toString(),
            valueColor = WarehouseTheme.extendedColors.warning,
            modifier = Modifier.weight(1f),
        )
    }

    WarehouseCard {
        Text("Stock by status", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(Spacing.sm))
        if (stats.available == 0 && stats.checkedOut == 0 && stats.missing == 0) {
            ErrorState(title = "No stock data yet", message = "Register tags to see status breakdown here.")
        } else {
            ProportionSummary(
                segments = listOf(
                    ProportionSegment("Available", stats.available, MaterialTheme.colorScheme.primary),
                    ProportionSegment("Checked out", stats.checkedOut, MaterialTheme.colorScheme.onSurfaceVariant),
                    ProportionSegment("Missing", stats.missing, WarehouseTheme.extendedColors.warning),
                ),
            )
        }
    }

    if (stats.locationStats.isNotEmpty()) {
        WarehouseCard {
            Text("Stock by location", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(Spacing.md))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
            ) {
                for (location in stats.locationStats) {
                    LocationDonutCard(
                        location = location.location,
                        segments = listOf(
                            ProportionSegment("Available", location.available, MaterialTheme.colorScheme.primary),
                            ProportionSegment("Checked out", location.checkedOut, MaterialTheme.colorScheme.onSurfaceVariant),
                            ProportionSegment("Missing", location.missing, WarehouseTheme.extendedColors.warning),
                        ),
                        total = location.total,
                    )
                }
            }
        }
    }

    WarehouseCard {
        if (stats.activityDays.isEmpty() || stats.activityDays.all { it.inbound + it.stockOpname + it.transfer + it.outbound == 0 }) {
            ErrorState(title = "No activity yet", message = "Activity from the last 7 days will appear here.")
        } else {
            ActivityColumnChart(
                headline = "Activity — last 7 days",
                xLabels = stats.activityDays.map { it.date.takeLast(5) },
                series = listOf(
                    ChartSeries("Register", MaterialTheme.colorScheme.primary, stats.activityDays.map { it.inbound.toFloat() }),
                    ChartSeries("Stock opname", MaterialTheme.colorScheme.secondary, stats.activityDays.map { it.stockOpname.toFloat() }),
                    ChartSeries("Move", WarehouseTheme.extendedColors.info, stats.activityDays.map { it.transfer.toFloat() }),
                    ChartSeries("Other", MaterialTheme.colorScheme.outline, stats.activityDays.map { it.outbound.toFloat() }),
                ),
            )
        }
    }
}

@Preview(name = "Home — light", showBackground = true)
@Composable
private fun HomeScreenSuccessPreview() {
    WarehouseAppTheme(darkTheme = false) {
        HomeScreen(
            uiState = HomeUiState.Success(fakeStats(), "14:32:10"),
            onRefresh = {},
            onTagRegistration = {},
            onRecordActivity = {},
            onFindProduct = {},
            onSettings = {},
        )
    }
}

@Preview(name = "Home — dark", showBackground = true, uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun HomeScreenDarkPreview() {
    WarehouseAppTheme(darkTheme = true) {
        HomeScreen(
            uiState = HomeUiState.Success(fakeStats(), "14:32:10"),
            onRefresh = {},
            onTagRegistration = {},
            onRecordActivity = {},
            onFindProduct = {},
            onSettings = {},
        )
    }
}

@Preview(name = "Home — loading", showBackground = true)
@Composable
private fun HomeScreenLoadingPreview() {
    WarehouseAppTheme {
        HomeScreen(uiState = HomeUiState.Loading, onRefresh = {}, onTagRegistration = {}, onRecordActivity = {}, onFindProduct = {}, onSettings = {})
    }
}

@Preview(name = "Home — error", showBackground = true)
@Composable
private fun HomeScreenErrorPreview() {
    WarehouseAppTheme {
        HomeScreen(
            uiState = HomeUiState.Error("Network error"),
            onRefresh = {},
            onTagRegistration = {},
            onRecordActivity = {},
            onFindProduct = {},
            onSettings = {},
        )
    }
}

private fun fakeStats() = DashboardStats(
    available = 128,
    checkedOut = 42,
    missing = 7,
    totalProducts = 177,
    activityDays = listOf(
        ActivityDayCount("09-18", 4, 1, 0, 2),
        ActivityDayCount("09-19", 2, 0, 1, 0),
        ActivityDayCount("09-20", 6, 2, 0, 3),
        ActivityDayCount("09-21", 1, 0, 0, 0),
        ActivityDayCount("09-22", 3, 1, 2, 1),
        ActivityDayCount("09-23", 5, 0, 1, 2),
        ActivityDayCount("09-24", 8, 3, 0, 4),
    ),
    locationStats = listOf(
        LocationStockStats("Rack A1", available = 60, checkedOut = 20, missing = 3),
        LocationStockStats("Rack B2", available = 68, checkedOut = 22, missing = 4),
    ),
)
