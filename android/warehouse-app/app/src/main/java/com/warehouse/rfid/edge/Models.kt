package com.warehouse.rfid.edge

enum class ActivityType(val apiValue: String, val label: String) {
    INBOUND("inbound", "Tag Registration"),
    STOCK_OPNAME("stock_opname", "Stock Opname"),
    TRANSFER("transfer", "Transfer"),
    OUTBOUND("outbound", "Outbound")
}

val RECORD_ACTIVITY_TYPES = listOf(ActivityType.STOCK_OPNAME, ActivityType.TRANSFER, ActivityType.OUTBOUND)

enum class ScanState { INITIALIZING, READY, SCANNING, PAUSED, SENDING, SUCCESS, ERROR }

const val POWER_DB_MIN = 1
const val POWER_DB_MAX = 30

enum class LookupState { PENDING, FOUND, NOT_FOUND }

data class TagRow(
    val epc: String,
    var readCount: Int,
    var latestRssi: Int,
    var strongestRssi: Int,
    /** Registration mode: catalog product (products.id) this tag will be registered as. */
    var productId: String? = null,
    var sku: String? = null,
    var productName: String? = null,
    var quantity: Int? = null,
    var location: String? = null,
    var lookupState: LookupState? = null,
    var status: String? = null,
    var reason: String? = null,
    var isSelected: Boolean = false
)

/** Tag-level registration outcomes returned by app_register_items, plus the scan-time markers. */
object TagStatus {
    const val ACCEPTED = "ACCEPTED"
    const val DUPLICATE_EPC = "DUPLICATE_EPC"
    const val INVALID_EPC = "INVALID_EPC"
    const val INVALID_PRODUCT = "INVALID_PRODUCT"
    const val UNKNOWN_EPC = "UNKNOWN_EPC"

    /** Set at scan time for a tag that is already in `items` — shown, but not selectable. */
    const val REGISTERED = "REGISTERED"
}

/** items.epc is CHECK-constrained to 96-bit EPCs: exactly 24 uppercase hex characters. */
private val EPC_96_REGEX = Regex("^[0-9A-F]{24}$")

fun isRegistrableEpc(epc: String): Boolean = EPC_96_REGEX.matches(epc)

data class AppUser(
    val id: String,
    val username: String,
    val fullName: String,
    val role: String,
) {
    val canRegister: Boolean get() = role == "admin" || role == "operator"
}

/** One row of the `products` catalog. */
data class CatalogProduct(
    val id: String,
    val productCode: Int,
    val sku: String,
    val partNumber: String,
    val productName: String,
)

data class ProductLookup(
    val sku: String,
    val productName: String,
    val quantity: Int,
    val location: String?,
    val status: String
)

data class ProductSearchResult(
    val epc: String,
    val sku: String,
    val productName: String,
    val quantity: Int,
    val location: String?,
    val status: String,
)

data class ScanSession(
    val activityType: ActivityType,
    val tagsMap: MutableMap<String, TagRow> = mutableMapOf(),
    val tagsList: MutableList<TagRow> = mutableListOf(),
    var totalRawReads: Int = 0
)

data class DashboardStats(
    val available: Int,
    val checkedOut: Int,
    val missing: Int,
    val totalProducts: Int,
    val activityDays: List<ActivityDayCount>,
    val locationStats: List<LocationStockStats> = emptyList(),
)

data class LocationStockStats(
    val location: String,
    val available: Int,
    val checkedOut: Int,
    val missing: Int,
) {
    val total: Int get() = available + checkedOut + missing
}

data class ActivityDayCount(
    val date: String,
    val inbound: Int,
    val stockOpname: Int,
    val transfer: Int,
    val outbound: Int
)
