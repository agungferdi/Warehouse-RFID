package com.warehouse.rfid.edge

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.warehouse.rfid.edge.ui.screens.FindProductScreen
import com.warehouse.rfid.edge.ui.screens.FindProductUiState
import com.warehouse.rfid.edge.ui.theme.WarehouseAppTheme

class FindProductActivity : ComponentActivity() {

    companion object {
        const val EXTRA_EPC = "extra_epc"
        const val EXTRA_SKU = "extra_sku"
        const val EXTRA_PRODUCT_NAME = "extra_product_name"
        const val EXTRA_LOCATION = "extra_location"
    }

    private val repository = SupabaseRepository()
    private var allProducts: List<ProductSearchResult> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            WarehouseAppTheme {
                var uiState by remember { mutableStateOf<FindProductUiState>(FindProductUiState.Loading) }
                var query by remember { mutableStateOf("") }

                LaunchedEffect(Unit) {
                    when (val result = repository.fetchAllProducts()) {
                        is ApiResult.Success -> {
                            allProducts = result.value
                            uiState = FindProductUiState.Success(result.value)
                        }
                        is ApiResult.Failure -> uiState = FindProductUiState.Error(result.message)
                    }
                }

                FindProductScreen(
                    uiState = uiState,
                    query = query,
                    onQueryChange = { newQuery ->
                        query = newQuery
                        val q = newQuery.trim().lowercase()
                        val filtered = if (q.isEmpty()) {
                            allProducts
                        } else {
                            allProducts.filter {
                                it.sku.lowercase().contains(q) || it.productName.lowercase().contains(q)
                            }
                        }
                        uiState = FindProductUiState.Success(filtered)
                    },
                    onBack = { finish() },
                    onProductClick = { product -> launchLocate(product) },
                )
            }
        }
    }

    private fun launchLocate(product: ProductSearchResult) {
        val intent = Intent(this, LocateActivity::class.java)
        intent.putExtra(EXTRA_EPC, product.epc)
        intent.putExtra(EXTRA_SKU, product.sku)
        intent.putExtra(EXTRA_PRODUCT_NAME, product.productName)
        intent.putExtra(EXTRA_LOCATION, product.location)
        startActivity(intent)
    }
}
