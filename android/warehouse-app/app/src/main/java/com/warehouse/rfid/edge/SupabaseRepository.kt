package com.warehouse.rfid.edge

import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.rpc
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.temporal.ChronoUnit

sealed class ApiResult<out T> {
    data class Success<T>(val value: T) : ApiResult<T>()

    /** [authRequired]: the session token is missing/expired/revoked — send the operator to login. */
    data class Failure(val message: String, val authRequired: Boolean = false) : ApiResult<Nothing>()
}

data class BatchItemResult(
    val epc: String,
    val status: String,
    val reason: String?,
    val productName: String?,
    val sku: String? = null,
)

data class BatchSubmitResult(
    val acceptedCount: Int,
    val rejectedCount: Int,
    val unknownCount: Int,
    val items: List<BatchItemResult>,
    // Registration only (app_register_items); rejectedCount = duplicateCount + invalidCount there.
    val duplicateCount: Int = 0,
    val invalidCount: Int = 0,
)

/**
 * PostgREST errors arrive as [RestException] whose `error` is the plain DB message (e.g. "Wrong
 * username or password") — `message` would also dump the URL and request headers. Session
 * problems are raised with SQLSTATE 28000 + hint LOGIN_REQUIRED, which PostgREST maps to HTTP 403
 * and supabase-kt surfaces as `description`.
 */
private fun Throwable.toFailure(): ApiResult.Failure = when (this) {
    is RestException -> ApiResult.Failure(
        message = error,
        authRequired = statusCode == 403 && description == "LOGIN_REQUIRED",
    )
    else -> ApiResult.Failure(message ?: "Network error")
}

/*
 * Live schema (normalized): `products` is a catalog (id, sku, product_code, product_name, ...)
 * and `items` holds one row per physical RFID tag (epc, product_id -> products.id, location,
 * status: item_status enum). Every EPC is one unit, so there is no quantity column anymore.
 */
private const val ITEM_WITH_PRODUCT_COLUMNS = "epc,location,status,product:products(sku,product_name)"

@Serializable
private data class ProductRef(
    val sku: String,
    @SerialName("product_name") val productName: String,
)

@Serializable
private data class ItemRow(
    val epc: String,
    val location: String? = null,
    val status: String,
    val product: ProductRef? = null,
) {
    fun toLookup() = ProductLookup(
        sku = product?.sku.orEmpty(),
        productName = product?.productName.orEmpty(),
        quantity = 1,
        location = location,
        status = status,
    )
}

@Serializable
private data class LocationRow(val location: String? = null)

@Serializable
private data class StatusRow(val status: String, val location: String? = null)

// item_status enum values.
private const val ITEM_AVAILABLE = "available"
private const val ITEM_CHECKED_OUT = "checked_out"
private const val ITEM_MISSING = "missing"

// activity_type enum values -> dashboard chart series.
private const val ACTIVITY_REGISTER = "register"
private const val ACTIVITY_STOCK_OPNAME = "stock_opname"
private const val ACTIVITY_MOVE = "move"

@Serializable
private data class ActivityRow(
    @SerialName("activity_type") val activityType: String,
    @SerialName("activity_time") val activityTime: String
)

// ---- Auth / catalog / registration RPCs (see supabase/migrations/*_app_login_and_c72_bulk_registration.sql) ----

@Serializable
private data class LoginParams(
    @SerialName("p_username") val username: String,
    @SerialName("p_password") val password: String,
    @SerialName("p_device") val device: String?,
)

@Serializable
private data class TokenParams(@SerialName("p_token") val token: String)

@Serializable
private data class UserDto(
    val id: String,
    val username: String,
    val fullName: String,
    val role: String,
) {
    fun toModel() = AppUser(id, username, fullName, role)
}

@Serializable
private data class LoginResponse(val token: String, val user: UserDto)

@Serializable
private data class CatalogRow(
    val id: String,
    @SerialName("product_code") val productCode: Int,
    val sku: String,
    @SerialName("part_number") val partNumber: String,
    @SerialName("product_name") val productName: String,
)

@Serializable
private data class CreateProductParams(
    @SerialName("p_token") val token: String,
    @SerialName("p_sku") val sku: String,
    @SerialName("p_part_number") val partNumber: String,
    @SerialName("p_product_name") val productName: String,
    @SerialName("p_description") val description: String?,
)

@Serializable
private data class CreatedProduct(
    val id: String,
    val productCode: Int,
    val sku: String,
    val partNumber: String,
    val productName: String,
)

@Serializable
private data class RegisterItemParam(val epc: String, val productId: String)

@Serializable
private data class RegisterItemsParams(
    @SerialName("p_token") val token: String,
    @SerialName("p_client_batch_id") val clientBatchId: String,
    @SerialName("p_location") val location: String,
    @SerialName("p_items") val items: List<RegisterItemParam>,
    @SerialName("p_reader_id") val readerId: String?,
)

@Serializable
private data class RegisterItemResult(
    val epc: String,
    val status: String,
    val reason: String? = null,
    val sku: String? = null,
    val productName: String? = null,
)

@Serializable
private data class RegisterItemsResponse(
    val acceptedCount: Int = 0,
    val duplicateCount: Int = 0,
    val invalidCount: Int = 0,
    val items: List<RegisterItemResult> = emptyList(),
)

// ---- Record activity (stock opname / transfer / outbound) ----
// Every EPC is one physical unit, so no quantity is ever sent; the server records 1 per tag.
@Serializable
private data class RecordActivityParams(
    @SerialName("p_token") val token: String,
    @SerialName("p_client_batch_id") val clientBatchId: String,
    @SerialName("p_activity_type") val activityType: String,
    @SerialName("p_location") val location: String?,
    @SerialName("p_items") val epcs: List<String>,
    @SerialName("p_reader_id") val readerId: String?,
)

@Serializable
private data class RecordActivityItemResult(
    val epc: String,
    val status: String,
    val reason: String? = null,
    val sku: String? = null,
    val productName: String? = null,
    val location: String? = null,
)

@Serializable
private data class RecordActivityResponse(
    val acceptedCount: Int = 0,
    val unknownCount: Int = 0,
    val rejectedCount: Int = 0,
    val items: List<RecordActivityItemResult> = emptyList(),
)

class SupabaseRepository {
    private val postgrest get() = SupabaseModule.client.postgrest

    // ---- Auth ----

    suspend fun login(username: String, password: String, device: String?): ApiResult<Pair<String, AppUser>> =
        withContext(Dispatchers.IO) {
            try {
                val response = postgrest.rpc("app_login", LoginParams(username, password, device)).decodeAs<LoginResponse>()
                ApiResult.Success(response.token to response.user.toModel())
            } catch (e: Exception) {
                e.toFailure()
            }
        }

    /** Validates the stored token and returns the current profile (role may have changed on the web). */
    suspend fun me(token: String): ApiResult<AppUser> = withContext(Dispatchers.IO) {
        try {
            ApiResult.Success(postgrest.rpc("app_me", TokenParams(token)).decodeAs<UserDto>().toModel())
        } catch (e: Exception) {
            e.toFailure()
        }
    }

    suspend fun logout(token: String): ApiResult<Unit> = withContext(Dispatchers.IO) {
        try {
            postgrest.rpc("app_logout", TokenParams(token))
            ApiResult.Success(Unit)
        } catch (e: Exception) {
            e.toFailure()
        }
    }

    // ---- Product catalog ----

    suspend fun fetchCatalog(): ApiResult<List<CatalogProduct>> = withContext(Dispatchers.IO) {
        try {
            val rows = postgrest.from("products")
                .select(columns = Columns.list("id", "product_code", "sku", "part_number", "product_name")) {
                    filter { eq("is_active", true) }
                }.decodeList<CatalogRow>()
            ApiResult.Success(
                rows.map { CatalogProduct(it.id, it.productCode, it.sku, it.partNumber, it.productName) }
                    .sortedBy { it.sku }
            )
        } catch (e: Exception) {
            e.toFailure()
        }
    }

    suspend fun createProduct(
        token: String,
        sku: String,
        partNumber: String,
        productName: String,
        description: String?,
    ): ApiResult<CatalogProduct> = withContext(Dispatchers.IO) {
        try {
            val p = postgrest.rpc(
                "app_create_product",
                CreateProductParams(token, sku, partNumber, productName, description),
            ).decodeAs<CreatedProduct>()
            ApiResult.Success(CatalogProduct(p.id, p.productCode, p.sku, p.partNumber, p.productName))
        } catch (e: Exception) {
            e.toFailure()
        }
    }

    // ---- Registration ----

    /**
     * Registers every tag in one RPC / one DB transaction. [clientBatchId] makes it safe to retry:
     * if a previous attempt with the same id already committed (e.g. the response was lost to a
     * Wi-Fi drop), the server returns that stored result instead of registering again.
     */
    suspend fun registerItems(
        token: String,
        clientBatchId: String,
        location: String,
        tags: List<TagRow>,
        readerId: String?,
    ): ApiResult<BatchSubmitResult> = withContext(Dispatchers.IO) {
        try {
            val response = postgrest.rpc(
                "app_register_items",
                RegisterItemsParams(
                    token = token,
                    clientBatchId = clientBatchId,
                    location = location,
                    items = tags.map { RegisterItemParam(it.epc, it.productId.orEmpty()) },
                    readerId = readerId,
                ),
            ).decodeAs<RegisterItemsResponse>()

            ApiResult.Success(
                BatchSubmitResult(
                    acceptedCount = response.acceptedCount,
                    rejectedCount = response.duplicateCount + response.invalidCount,
                    unknownCount = 0,
                    items = response.items.map { BatchItemResult(it.epc, it.status, it.reason, it.productName, it.sku) },
                    duplicateCount = response.duplicateCount,
                    invalidCount = response.invalidCount,
                )
            )
        } catch (e: Exception) {
            e.toFailure()
        }
    }

    suspend fun fetchStats(): ApiResult<DashboardStats> = withContext(Dispatchers.IO) {
        try {
            val statusRows = postgrest.from("items").select(columns = Columns.list("status", "location")).decodeList<StatusRow>()
            val available = statusRows.count { it.status == ITEM_AVAILABLE }
            val checkedOut = statusRows.count { it.status == ITEM_CHECKED_OUT }
            val missing = statusRows.count { it.status == ITEM_MISSING }

            val locationStats = statusRows
                .groupBy { it.location?.trim()?.ifEmpty { null } ?: "Unassigned" }
                .map { (location, rows) ->
                    LocationStockStats(
                        location = location,
                        available = rows.count { it.status == ITEM_AVAILABLE },
                        checkedOut = rows.count { it.status == ITEM_CHECKED_OUT },
                        missing = rows.count { it.status == ITEM_MISSING },
                    )
                }
                .sortedBy { it.location }

            val cutoff = java.time.Instant.now().minus(7, ChronoUnit.DAYS).toString()
            val activityRows = postgrest.from("activities")
                .select(columns = Columns.list("activity_type", "activity_time")) {
                    filter { gte("activity_time", cutoff) }
                }.decodeList<ActivityRow>()

            val byDate = activityRows.groupBy { it.activityTime.substring(0, 10) }
            val today = LocalDate.now()
            val activityDays = (6 downTo 0).map { offset ->
                val date = today.minusDays(offset.toLong())
                val key = date.toString()
                val dayRows = byDate[key] ?: emptyList()
                ActivityDayCount(
                    date = key,
                    inbound = dayRows.count { it.activityType == ACTIVITY_REGISTER },
                    stockOpname = dayRows.count { it.activityType == ACTIVITY_STOCK_OPNAME },
                    transfer = dayRows.count { it.activityType == ACTIVITY_MOVE },
                    // Everything else (e.g. check-outs) lands in the last series.
                    outbound = dayRows.count {
                        it.activityType != ACTIVITY_REGISTER &&
                            it.activityType != ACTIVITY_STOCK_OPNAME &&
                            it.activityType != ACTIVITY_MOVE
                    }
                )
            }

            ApiResult.Success(
                DashboardStats(
                    available = available,
                    checkedOut = checkedOut,
                    missing = missing,
                    totalProducts = statusRows.size,
                    activityDays = activityDays,
                    locationStats = locationStats,
                )
            )
        } catch (e: Exception) {
            e.toFailure()
        }
    }

    suspend fun fetchLocations(): ApiResult<List<String>> = withContext(Dispatchers.IO) {
        try {
            val rows = postgrest.from("items").select(columns = Columns.list("location")).decodeList<LocationRow>()
            val locations = rows.mapNotNull { it.location?.trim()?.ifEmpty { null } }.distinct().sorted()
            ApiResult.Success(locations)
        } catch (e: Exception) {
            e.toFailure()
        }
    }

    /** Full product list for the Find Product search screen — fetched once, filtered locally as the user types. */
    suspend fun fetchAllProducts(): ApiResult<List<ProductSearchResult>> = withContext(Dispatchers.IO) {
        try {
            val rows = postgrest.from("items").select(columns = Columns.raw(ITEM_WITH_PRODUCT_COLUMNS)).decodeList<ItemRow>()
            ApiResult.Success(
                rows.map {
                    val p = it.toLookup()
                    ProductSearchResult(it.epc, p.sku, p.productName, p.quantity, p.location, p.status)
                }.sortedBy { it.sku }
            )
        } catch (e: Exception) {
            e.toFailure()
        }
    }

    suspend fun lookupProduct(epc: String): ApiResult<ProductLookup?> = withContext(Dispatchers.IO) {
        try {
            val row = postgrest.from("items").select(columns = Columns.raw(ITEM_WITH_PRODUCT_COLUMNS)) {
                filter { eq("epc", epc.uppercase()) }
            }.decodeSingleOrNull<ItemRow>()
            ApiResult.Success(row?.toLookup())
        } catch (e: Exception) {
            e.toFailure()
        }
    }

    /**
     * One request for every registered product, keyed by EPC. A record-activity scan can bring
     * dozens of distinct tags into range within a second or two; querying each EPC individually
     * means dozens of concurrent round trips competing for the HTTP client's connection pool,
     * which is what made the SKU/Product Name/Qty columns lag minutes behind the scan. Loading
     * the whole table once up front turns every subsequent tag match into an in-memory lookup.
     */
    suspend fun fetchProductsByEpc(): ApiResult<Map<String, ProductLookup>> = withContext(Dispatchers.IO) {
        try {
            val rows = postgrest.from("items").select(columns = Columns.raw(ITEM_WITH_PRODUCT_COLUMNS)).decodeList<ItemRow>()
            ApiResult.Success(rows.associate { it.epc.uppercase() to it.toLookup() })
        } catch (e: Exception) {
            e.toFailure()
        }
    }

    /**
     * Records stock opname / transfer / outbound for every scanned tag in one RPC / one DB
     * transaction, attributed to the logged-in operator. [clientBatchId] makes retries safe the
     * same way registration does. INBOUND is not valid here — it goes through [registerItems].
     */
    suspend fun submitActivityBatch(
        token: String,
        clientBatchId: String,
        activityType: ActivityType,
        location: String?,
        items: List<TagRow>,
        readerId: String?,
    ): ApiResult<BatchSubmitResult> = withContext(Dispatchers.IO) {
        try {
            require(activityType != ActivityType.INBOUND) { "Tag registration goes through registerItems()" }
            val response = postgrest.rpc(
                "app_record_activity",
                RecordActivityParams(
                    token = token,
                    clientBatchId = clientBatchId,
                    activityType = activityType.apiValue,
                    location = location,
                    epcs = items.map { it.epc },
                    readerId = readerId,
                ),
            ).decodeAs<RecordActivityResponse>()

            ApiResult.Success(
                BatchSubmitResult(
                    acceptedCount = response.acceptedCount,
                    rejectedCount = response.rejectedCount,
                    unknownCount = response.unknownCount,
                    items = response.items.map { BatchItemResult(it.epc, it.status, it.reason, it.productName, it.sku) },
                )
            )
        } catch (e: Exception) {
            e.toFailure()
        }
    }
}
