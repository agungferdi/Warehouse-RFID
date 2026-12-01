package com.warehouse.rfid.edge.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.warehouse.rfid.edge.ProductSearchResult
import com.warehouse.rfid.edge.ui.components.AppTopBar
import com.warehouse.rfid.edge.ui.components.EmptyState
import com.warehouse.rfid.edge.ui.components.ErrorState
import com.warehouse.rfid.edge.ui.components.ShimmerListItemPlaceholder
import com.warehouse.rfid.edge.ui.components.WarehouseListItem
import com.warehouse.rfid.edge.ui.theme.Spacing
import com.warehouse.rfid.edge.ui.theme.WarehouseAppTheme

sealed interface FindProductUiState {
    data object Loading : FindProductUiState
    data class Success(val products: List<ProductSearchResult>) : FindProductUiState
    data class Error(val message: String) : FindProductUiState
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FindProductScreen(
    uiState: FindProductUiState,
    query: String,
    onQueryChange: (String) -> Unit,
    onBack: () -> Unit,
    onProductClick: (ProductSearchResult) -> Unit,
) {
    Scaffold(
        topBar = {
            AppTopBar(
                title = "Find Product",
                subtitle = "Select a product to locate it with the reader",
                onBack = onBack,
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = Spacing.lg, vertical = Spacing.sm),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                label = { Text("Search by SKU or product name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(Spacing.md))

            when (uiState) {
                FindProductUiState.Loading -> Column {
                    repeat(6) { ShimmerListItemPlaceholder() }
                }
                is FindProductUiState.Error -> ErrorState(message = uiState.message)
                is FindProductUiState.Success -> {
                    if (uiState.products.isEmpty()) {
                        EmptyState(
                            title = if (query.isBlank()) "No products registered yet" else "No matches",
                            message = if (query.isBlank()) {
                                "Register tags first, then come back here to locate them."
                            } else {
                                "Nothing matches \"$query\"."
                            },
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = Spacing.xl),
                        ) {
                            items(uiState.products, key = { it.epc }) { product ->
                                WarehouseListItem(
                                    title = product.sku,
                                    subtitle = listOfNotNull(
                                        product.productName,
                                        product.location?.takeIf { it.isNotBlank() },
                                    ).joinToString(" · "),
                                    trailingMeta = "Qty ${product.quantity}",
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onProductClick(product) },
                                )
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun FindProductScreenPreview() {
    WarehouseAppTheme {
        FindProductScreen(
            uiState = FindProductUiState.Success(
                listOf(
                    ProductSearchResult("E28011606000...", "SKU-1", "Blue Widget", 3, "Rack A1", "available"),
                    ProductSearchResult("E28011606111...", "SKU-2", "Red Widget", 1, "Rack B2", "available"),
                ),
            ),
            query = "",
            onQueryChange = {},
            onBack = {},
            onProductClick = {},
        )
    }
}
