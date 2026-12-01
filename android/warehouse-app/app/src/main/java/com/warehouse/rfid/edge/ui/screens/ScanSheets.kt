package com.warehouse.rfid.edge.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.warehouse.rfid.edge.CatalogProduct
import com.warehouse.rfid.edge.ui.components.ChipTone
import com.warehouse.rfid.edge.ui.components.PrimaryButton
import com.warehouse.rfid.edge.ui.components.SecondaryButton
import com.warehouse.rfid.edge.ui.components.StatusChip
import com.warehouse.rfid.edge.ui.components.TertiaryButton
import com.warehouse.rfid.edge.ui.components.WarehouseListItem
import com.warehouse.rfid.edge.ui.theme.Spacing
import com.warehouse.rfid.edge.ui.theme.TabularNumsStyle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocationPickerSheet(
    locationWord: String,
    knownLocations: List<String>,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var newLocation by remember { mutableStateOf("") }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .navigationBarsPadding()
                .padding(horizontal = Spacing.lg),
        ) {
            Text("Select $locationWord", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(Spacing.md))

            Row {
                OutlinedTextField(
                    value = newLocation,
                    onValueChange = { newLocation = it },
                    label = { Text("Add new $locationWord") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(Spacing.sm))
                PrimaryButton(
                    text = "Add",
                    enabled = newLocation.isNotBlank(),
                    onClick = {
                        onSelect(newLocation.trim())
                        newLocation = ""
                    },
                )
            }
            Spacer(Modifier.height(Spacing.md))

            for (location in knownLocations) {
                WarehouseListItem(
                    title = location,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(location) },
                )
            }
            Spacer(Modifier.height(Spacing.lg))
        }
    }
}

/**
 * Assign a catalog product to one tag (tap) or to every selected tag (bulk). Products come from the
 * `products` catalog so SKUs can't be mistyped into near-duplicates; "New product" creates a catalog
 * entry on the spot (app_create_product) and assigns it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProductPickerSheet(
    title: String,
    subtitle: String?,
    catalog: List<CatalogProduct>,
    catalogLoading: Boolean,
    catalogError: String?,
    selectedProductId: String?,
    isCreating: Boolean,
    createError: String?,
    onPick: (CatalogProduct) -> Unit,
    onCreate: (sku: String, partNumber: String, productName: String, description: String?) -> Unit,
    onRetryCatalog: () -> Unit,
    onDismiss: () -> Unit,
) {
    var creatingNew by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(onDismissRequest = { if (!isCreating) onDismiss() }, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = Spacing.lg),
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall.merge(TabularNumsStyle),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(Spacing.md))

            if (creatingNew) {
                NewProductForm(
                    initialSku = query.trim().uppercase(),
                    isCreating = isCreating,
                    createError = createError,
                    onCreate = onCreate,
                    onBack = { creatingNew = false },
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        label = { Text("Search SKU, name or part number") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(Spacing.sm))
                    SecondaryButton(text = "New", onClick = { creatingNew = true })
                }
                Spacer(Modifier.height(Spacing.sm))

                val q = query.trim()
                val filtered = if (q.isEmpty()) catalog else catalog.filter {
                    it.sku.contains(q, ignoreCase = true) ||
                        it.productName.contains(q, ignoreCase = true) ||
                        it.partNumber.contains(q, ignoreCase = true)
                }

                when {
                    catalogLoading && catalog.isEmpty() -> Text(
                        "Loading product catalog…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = Spacing.lg),
                    )
                    catalogError != null && catalog.isEmpty() -> Column(Modifier.padding(vertical = Spacing.md)) {
                        StatusChip(text = "Couldn't load catalog: $catalogError", tone = ChipTone.Error, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(Spacing.sm))
                        TertiaryButton(text = "Retry", onClick = onRetryCatalog)
                    }
                    filtered.isEmpty() -> Column(Modifier.padding(vertical = Spacing.md)) {
                        Text(
                            if (q.isEmpty()) "The catalog is empty." else "No product matches \"$q\".",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(Spacing.sm))
                        TertiaryButton(text = "Create new product", onClick = { creatingNew = true })
                    }
                    else -> LazyColumn(modifier = Modifier.heightIn(max = 380.dp)) {
                        items(filtered, key = { it.id }) { product ->
                            WarehouseListItem(
                                title = "${product.sku} · ${product.productName}",
                                subtitle = "Part ${product.partNumber}",
                                trailingMeta = if (product.id == selectedProductId) "Selected" else null,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onPick(product) },
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(Spacing.lg))
        }
    }
}

@Composable
private fun NewProductForm(
    initialSku: String,
    isCreating: Boolean,
    createError: String?,
    onCreate: (sku: String, partNumber: String, productName: String, description: String?) -> Unit,
    onBack: () -> Unit,
) {
    var sku by remember { mutableStateOf(initialSku) }
    var partNumber by remember { mutableStateOf("") }
    var productName by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    val canSave = sku.isNotBlank() && partNumber.isNotBlank() && productName.isNotBlank() && !isCreating

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Text(
            "New catalog product",
            style = MaterialTheme.typography.titleMedium,
        )
        OutlinedTextField(
            value = sku,
            onValueChange = { sku = it.uppercase() },
            label = { Text("SKU *") },
            singleLine = true,
            enabled = !isCreating,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = partNumber,
            onValueChange = { partNumber = it },
            label = { Text("Part number *") },
            singleLine = true,
            enabled = !isCreating,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = productName,
            onValueChange = { productName = it },
            label = { Text("Product name *") },
            singleLine = true,
            enabled = !isCreating,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = description,
            onValueChange = { description = it },
            label = { Text("Description (optional)") },
            enabled = !isCreating,
            modifier = Modifier.fillMaxWidth(),
        )
        if (createError != null) {
            StatusChip(text = createError, tone = ChipTone.Error, modifier = Modifier.fillMaxWidth())
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            TertiaryButton(text = "Back", onClick = onBack, enabled = !isCreating)
            PrimaryButton(
                text = "Create & assign",
                onClick = {
                    onCreate(sku.trim(), partNumber.trim(), productName.trim(), description.trim().ifBlank { null })
                },
                enabled = canSave,
                isLoading = isCreating,
                modifier = Modifier.weight(1f),
            )
        }
    }
}
