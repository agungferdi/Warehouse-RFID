package com.warehouse.rfid.edge

import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.rscja.deviceapi.RFIDWithUHFUART
import com.rscja.deviceapi.entity.UHFTAGInfo
import com.rscja.deviceapi.interfaces.IUHFInventoryCallback
import com.warehouse.rfid.edge.ui.components.ChipTone
import com.warehouse.rfid.edge.ui.screens.LocationPickerSheet
import com.warehouse.rfid.edge.ui.screens.ProductPickerSheet
import com.warehouse.rfid.edge.ui.screens.ScanScreen
import com.warehouse.rfid.edge.ui.screens.ScanScreenCallbacks
import com.warehouse.rfid.edge.ui.screens.ScanScreenState
import com.warehouse.rfid.edge.ui.screens.SendNoticeUi
import com.warehouse.rfid.edge.ui.theme.WarehouseAppTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

class ScanActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_ACTIVITY_TYPE = "extra_activity_type"
        private val TRIGGER_KEY_CODES = setOf(139, 280, 293, 140)
        private const val BEEP_MIN_INTERVAL_MS = 120L
    }

    private val repository = SupabaseRepository()
    private lateinit var activityType: ActivityType
    private var mReader: RFIDWithUHFUART? = null
    private var tagDetectedTone: ToneGenerator? = null
    private var lastBeepAtMs = 0L

    // Loaded once when the screen opens instead of one network round trip per tag — see
    // SupabaseRepository.fetchProductsByEpc for why per-tag lookups caused the lag.
    private var productCache: Map<String, ProductLookup> = emptyMap()
    private var productCacheReady = false

    // Compose-observable state. Mirrors the old ScanSession/notifyDataSetChanged model:
    // tagsState is a SnapshotStateList, and mutating a TagRow's `var` fields in place still
    // requires an explicit `touchTag`/`touchAllTags` (re-set at the same index) to notify
    // Compose, since plain field mutation on a non-State object isn't observed.
    private val tagsState = mutableStateListOf<TagRow>()
    private val tagsMap = mutableMapOf<String, TagRow>()

    // Written from the RFID reader's own callback thread (see setInventoryCallback below), so it
    // must be a thread-safe set, unlike tagsMap/tagsState which are UI-thread-only.
    private val seenEpcs = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private var totalRawReads = 0

    private var scanState by mutableStateOf(ScanState.INITIALIZING)
    private var currentPowerDb by mutableStateOf(POWER_DB_MIN)
    private var selectedLocationValue by mutableStateOf<String?>(null)
    private val knownLocations = mutableStateListOf<String>()
    private var statusText by mutableStateOf("Status: INITIALIZING")
    private var totalTagsText by mutableStateOf("Total Tags: 0")
    private var sendNotice by mutableStateOf<SendNoticeUi?>(null)
    private var selectionModeEnabled by mutableStateOf(false)

    private var showLocationSheet by mutableStateOf(false)

    // ---- Registration (INBOUND) state ----

    /** Who the product picker is assigning to: every selected tag, or one tapped tag. */
    private sealed interface PickerTarget {
        data object Selected : PickerTarget
        data class Single(val tag: TagRow) : PickerTarget
    }

    private var pickerTarget by mutableStateOf<PickerTarget?>(null)
    private val catalog = mutableStateListOf<CatalogProduct>()
    private var catalogLoading by mutableStateOf(false)
    private var catalogError by mutableStateOf<String?>(null)
    private var isCreatingProduct by mutableStateOf(false)
    private var createProductError by mutableStateOf<String?>(null)

    // Reused across retries of the same Register tap so a lost response can't double-register; reset
    // whenever the set of tags/products to register changes (see invalidatePendingBatch).
    private var pendingBatchId: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val typeName = intent.getStringExtra(EXTRA_ACTIVITY_TYPE) ?: ActivityType.STOCK_OPNAME.name
        activityType = ActivityType.valueOf(typeName)
        currentPowerDb = PowerSettings.getPower(this, activityType)

        // Every activity now writes activities.user_id, so a session is required for all of them.
        if (!AuthSession.isLoggedIn(this)) {
            LoginActivity.signOut(this, "Please log in to continue")
            finish()
            return
        }

        val audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        val maxAlarmVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        audioManager.setStreamVolume(AudioManager.STREAM_ALARM, maxAlarmVolume, 0)
        tagDetectedTone = ToneGenerator(AudioManager.STREAM_ALARM, ToneGenerator.MAX_VOLUME)

        loadKnownLocations()
        // Registration needs it too: tags already in `items` are flagged the moment they're read,
        // so they're never selected and sent just to come back as duplicates.
        loadProductCache()
        if (activityType == ActivityType.INBOUND) {
            loadCatalog()
        }

        setContent {
            WarehouseAppTheme {
                val selectedCount = tagsState.count { it.status.isNullOrEmpty() && it.isSelected }
                val readyToRegisterCount = tagsState.count { it.status.isNullOrEmpty() && it.productId != null }

                ScanScreen(
                    state = ScanScreenState(
                        activityType = activityType,
                        scanState = scanState,
                        currentPowerDb = currentPowerDb,
                        locationLabel = locationButtonLabel(),
                        statusText = statusText,
                        totalTagsText = totalTagsText,
                        sendNotice = sendNotice,
                        tags = tagsState,
                        isRegistrationMode = activityType == ActivityType.INBOUND,
                        selectionModeEnabled = selectionModeEnabled,
                        selectedCount = selectedCount,
                        bulkRegisterEnabled = selectedCount > 0 && scanState != ScanState.SENDING,
                        readyToRegisterCount = readyToRegisterCount,
                    ),
                    callbacks = remember {
                        ScanScreenCallbacks(
                            onBack = { finish() },
                            onLocationClick = { showLocationSheet = true },
                            onStartPause = { toggleStartPause() },
                            onSend = { sendBatch() },
                            onClear = { resetSession() },
                            onSelectAllToggle = { checked -> onSelectAllToggled(checked) },
                            onBulkRegisterClick = { openPicker(PickerTarget.Selected) },
                            onTagClick = { tag ->
                                if (activityType == ActivityType.INBOUND && tag.status.isNullOrEmpty() && scanState != ScanState.SENDING) {
                                    if (selectionModeEnabled) toggleTagSelection(tag, !tag.isSelected) else openPicker(PickerTarget.Single(tag))
                                }
                            },
                            onTagLongPress = { tag -> toggleTagSelection(tag, true) },
                            onTagSelectToggle = { tag, checked -> toggleTagSelection(tag, checked) },
                        )
                    },
                )

                if (showLocationSheet) {
                    LocationPickerSheet(
                        locationWord = locationWord(),
                        knownLocations = knownLocations,
                        onSelect = { value ->
                            setLocation(value)
                            showLocationSheet = false
                        },
                        onDismiss = { showLocationSheet = false },
                    )
                }

                pickerTarget?.let { target ->
                    ProductPickerSheet(
                        title = when (target) {
                            PickerTarget.Selected -> "Assign product to $selectedCount tag${if (selectedCount == 1) "" else "s"}"
                            is PickerTarget.Single -> "Assign product"
                        },
                        subtitle = (target as? PickerTarget.Single)?.tag?.epc,
                        catalog = catalog,
                        catalogLoading = catalogLoading,
                        catalogError = catalogError,
                        selectedProductId = (target as? PickerTarget.Single)?.tag?.productId,
                        isCreating = isCreatingProduct,
                        createError = createProductError,
                        onPick = { product -> assignProduct(target, product) },
                        onCreate = { sku, part, name, description -> createProductAndAssign(target, sku, part, name, description) },
                        onRetryCatalog = { loadCatalog() },
                        onDismiss = { closePicker() },
                    )
                }
            }
        }

        updateUiState(ScanState.INITIALIZING)
        initRfid()
    }

    // ---- Tag list mutation helpers (Compose-visibility adapter over in-place TagRow mutation) ----

    private fun touchTag(tag: TagRow) {
        val index = tagsState.indexOf(tag)
        if (index != -1) tagsState[index] = tag
    }

    private fun touchAllTags() {
        for (i in tagsState.indices) tagsState[i] = tagsState[i]
    }

    private fun toggleTagSelection(tag: TagRow, checked: Boolean) {
        tag.isSelected = checked
        touchTag(tag)
        onSelectionChanged()
    }

    // ---- Power ----

    private fun applyPower(powerDb: Int, showToast: Boolean = true) {
        val reader = mReader ?: return
        try {
            val ok = reader.setPower(powerDb)
            if (showToast) {
                if (ok) {
                    Toast.makeText(this, "RFID power set to $powerDb dB", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "Failed to set power to $powerDb dB", Toast.LENGTH_SHORT).show()
                }
            }
        } catch (e: Exception) {
            Log.e("ScanActivity", "setPower failed", e)
            if (showToast) {
                Toast.makeText(this, "Failed to set power to $powerDb dB", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ---- Selection / bulk register ----

    private fun selectableTags(): List<TagRow> = tagsState.filter { it.status.isNullOrEmpty() }

    private fun selectedTags(): List<TagRow> = selectableTags().filter { it.isSelected }

    private fun onSelectionChanged() {
        selectionModeEnabled = true
    }

    private fun onSelectAllToggled(checked: Boolean) {
        val tags = selectableTags()
        if (tags.isEmpty()) return
        tags.forEach { it.isSelected = checked }
        touchAllTags()
        selectionModeEnabled = checked || selectedTags().isNotEmpty()
    }

    // ---- Product assignment (registration) ----

    private fun openPicker(target: PickerTarget) {
        createProductError = null
        if (catalog.isEmpty() && !catalogLoading) loadCatalog()
        pickerTarget = target
    }

    private fun closePicker() {
        if (isCreatingProduct) return
        pickerTarget = null
        createProductError = null
    }

    private fun loadCatalog() {
        catalogLoading = true
        catalogError = null
        lifecycleScope.launch {
            when (val result = repository.fetchCatalog()) {
                is ApiResult.Success -> {
                    catalog.clear()
                    catalog.addAll(result.value)
                }
                is ApiResult.Failure -> catalogError = result.message
            }
            catalogLoading = false
        }
    }

    // Every registered EPC is exactly one physical unit, so quantity is always 1 per tag —
    // never entered manually. A SKU's total on-hand count is just how many EPC rows share it.
    private fun assignProduct(target: PickerTarget, product: CatalogProduct) {
        val tags = when (target) {
            PickerTarget.Selected -> selectedTags()
            is PickerTarget.Single -> listOf(target.tag)
        }
        if (tags.isEmpty()) {
            closePicker()
            return
        }
        for (tag in tags) {
            tag.productId = product.id
            tag.sku = product.sku
            tag.productName = product.productName
            tag.quantity = 1
            tag.isSelected = false
            tag.reason = null
        }
        touchAllTags()
        invalidatePendingBatch()
        if (target == PickerTarget.Selected) selectionModeEnabled = false
        pickerTarget = null
        createProductError = null
        Toast.makeText(this, "${product.sku} assigned to ${tags.size} tag(s)", Toast.LENGTH_SHORT).show()
    }

    private fun createProductAndAssign(target: PickerTarget, sku: String, partNumber: String, name: String, description: String?) {
        val token = AuthSession.token(this) ?: return requireLogin("Please log in again")
        if (isCreatingProduct) return
        isCreatingProduct = true
        createProductError = null
        lifecycleScope.launch {
            val result = repository.createProduct(token, sku, partNumber, name, description)
            isCreatingProduct = false
            when (result) {
                is ApiResult.Success -> {
                    val product = result.value
                    catalog.add(product)
                    catalog.sortBy { it.sku }
                    assignProduct(target, product)
                }
                is ApiResult.Failure -> {
                    if (result.authRequired) requireLogin(result.message) else createProductError = result.message
                }
            }
        }
    }

    private fun invalidatePendingBatch() {
        pendingBatchId = null
    }

    private fun requireLogin(message: String) {
        LoginActivity.signOut(this, message)
        finish()
    }

    private fun readerId(): String {
        val androidId = Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID).orEmpty()
        return "${Build.MODEL}-${androidId.takeLast(6)}".take(64)
    }

    // ---- Location ----

    private fun loadKnownLocations() {
        lifecycleScope.launch {
            when (val result = repository.fetchLocations()) {
                is ApiResult.Success -> {
                    knownLocations.clear()
                    knownLocations.addAll(result.value)
                }
                is ApiResult.Failure -> { /* selection list just stays empty; user can still add a new location */ }
            }
        }
    }

    private fun locationWord(): String = when (activityType) {
        ActivityType.TRANSFER -> "Destination"
        else -> "Location"
    }

    private fun locationButtonLabel(): String {
        val value = selectedLocationValue
        return if (value.isNullOrEmpty()) "Set ${locationWord().lowercase()}" else "${locationWord()}: $value"
    }

    private fun setLocation(value: String) {
        if (value.isBlank()) return
        selectedLocationValue = value
        if (!knownLocations.contains(value)) knownLocations.add(value)
    }

    private fun selectedLocation(): String? = selectedLocationValue

    // ---- RFID lifecycle ----

    private fun initRfid() {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                mReader = RFIDWithUHFUART.getInstance()
                val ok = mReader?.init(this@ScanActivity) ?: false
                withContext(Dispatchers.Main) {
                    if (ok) {
                        updateUiState(ScanState.READY)
                        applyPower(currentPowerDb, showToast = false)
                    } else {
                        statusText = "Status: RFID INIT FAILED"
                        updateUiState(ScanState.ERROR)
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    statusText = "Status: RFID INIT ERROR"
                    updateUiState(ScanState.ERROR)
                }
            }
        }
    }

    private fun validateFields(): Boolean {
        val needsLocation = activityType == ActivityType.INBOUND || activityType == ActivityType.STOCK_OPNAME || activityType == ActivityType.TRANSFER
        if (needsLocation && selectedLocation().isNullOrEmpty()) {
            statusText = "Status: Location is required"
            Toast.makeText(this, "Select or add a location before scanning", Toast.LENGTH_SHORT).show()
            return false
        }
        return true
    }

    private fun startScan() {
        if (mReader == null || scanState == ScanState.SCANNING || scanState == ScanState.SENDING) return
        if (!validateFields()) return

        val powerSet = try {
            mReader!!.setPower(currentPowerDb)
        } catch (e: Exception) {
            Log.e("ScanActivity", "setPower failed", e)
            statusText = "Status: FAILED TO SET POWER"
            return
        }
        if (!powerSet) {
            statusText = "Status: FAILED TO SET POWER"
            return
        }

        mReader!!.setInventoryCallback(object : IUHFInventoryCallback {
            // Runs on the SDK's own reader thread, not the UI thread. A tag sitting in range
            // gets read tens of times a second, so this must stay off the main thread entirely —
            // posting every raw read via runOnUiThread was flooding the main looper's queue and
            // starving the async product-lookup coroutine's resumption behind it, which is why
            // SKU/Product Name/Qty only "caught up" once scanning paused and the queue drained.
            // The beep (an audio call, not a UI op) and the dedup check both happen right here;
            // only a genuinely new EPC is ever handed to the UI thread.
            override fun callback(info: UHFTAGInfo?) {
                if (info?.epc == null) return
                val epc = info.epc.trim().uppercase()
                if (epc.isEmpty()) return
                val rssi = try { (info.rssi ?: "0").toFloat().toInt() } catch (e: Exception) { 0 }

                totalRawReads += 1
                val now = SystemClock.elapsedRealtime()
                if (now - lastBeepAtMs >= BEEP_MIN_INTERVAL_MS) {
                    lastBeepAtMs = now
                    tagDetectedTone?.startTone(ToneGenerator.TONE_PROP_BEEP2, 60)
                }

                if (seenEpcs.add(epc)) {
                    runOnUiThread { onNewTagDetected(epc, rssi) }
                }
            }
        })

        if (mReader!!.startInventoryTag()) {
            updateUiState(ScanState.SCANNING)
        } else {
            statusText = "Status: FAILED TO START SCAN"
        }
    }

    /** Called on the UI thread, and only once per EPC (the dedup gate lives on the reader thread). */
    private fun onNewTagDetected(epc: String, rssi: Int) {
        if (tagsMap.containsKey(epc)) return
        val newTag = TagRow(epc = epc, readCount = 1, latestRssi = rssi, strongestRssi = rssi)
        // tagsMap remembers every EPC read (so it's never processed twice); tagsState is what's shown.
        tagsMap[epc] = newTag

        if (activityType == ActivityType.INBOUND) {
            tagsState.add(newTag)
            classifyForRegistration(newTag)
        } else {
            // Record activity only works on registered items, so a tag stays hidden until the
            // lookup confirms it's in `items`. Unregistered tags nearby are never shown or sent.
            newTag.lookupState = LookupState.PENDING
            lookupTag(newTag)
        }
        totalTagsText = "Total Tags: ${tagsState.size}"
    }

    /** Record mode: copy the item's details onto the tag and put it on screen. */
    private fun showRegisteredTag(tag: TagRow, product: ProductLookup) {
        tag.lookupState = LookupState.FOUND
        tag.sku = product.sku
        tag.productName = product.productName
        tag.quantity = product.quantity
        tag.location = product.location
        if (tagsState.none { it.epc == tag.epc }) tagsState.add(tag)
        totalTagsText = "Total Tags: ${tagsState.size}"
    }

    /**
     * Registration mode: flag tags that can't or needn't be registered as soon as they're read, so
     * they're not selectable. Only tags still without a status are touched (never a send result).
     */
    private fun classifyForRegistration(tag: TagRow) {
        if (!tag.status.isNullOrEmpty()) return
        if (!isRegistrableEpc(tag.epc)) {
            tag.status = TagStatus.INVALID_EPC
            tag.reason = "Not a 96-bit EPC (${tag.epc.length} hex chars), so it can't be registered"
            return
        }
        val existing = if (productCacheReady) productCache[tag.epc] else null
        if (existing != null) {
            tag.status = TagStatus.REGISTERED
            tag.productId = null
            tag.sku = existing.sku
            tag.productName = existing.productName
            tag.quantity = 1
            tag.location = existing.location
            tag.isSelected = false
        }
    }

    private fun loadProductCache() {
        lifecycleScope.launch {
            when (val result = repository.fetchProductsByEpc()) {
                is ApiResult.Success -> {
                    productCache = result.value
                    productCacheReady = true
                    // Tags already read before the cache landed were left PENDING via the
                    // per-tag fallback below — resolve them instantly now that it's here.
                    if (activityType == ActivityType.INBOUND) {
                        for (tag in tagsState) classifyForRegistration(tag)
                    } else {
                        for (tag in tagsMap.values) {
                            if (tag.lookupState == LookupState.PENDING) applyCachedLookup(tag)
                        }
                    }
                    touchAllTags()
                    if (activityType == ActivityType.INBOUND && selectedTags().isEmpty()) selectionModeEnabled = false
                }
                is ApiResult.Failure -> Unit // per-tag fallback in lookupTag still works
            }
        }
    }

    private fun applyCachedLookup(tag: TagRow) {
        val product = productCache[tag.epc]
        if (product != null) {
            showRegisteredTag(tag, product)
        } else {
            tag.lookupState = LookupState.NOT_FOUND // unregistered: stays hidden
        }
    }

    private fun lookupTag(tag: TagRow) {
        if (productCacheReady) {
            applyCachedLookup(tag)
            touchAllTags()
            return
        }
        lifecycleScope.launch {
            when (val result = repository.lookupProduct(tag.epc)) {
                is ApiResult.Success -> {
                    val product = result.value
                    if (product != null) showRegisteredTag(tag, product) else tag.lookupState = LookupState.NOT_FOUND
                }
                // Network hiccup: leave it PENDING (hidden) so the full cache resolves it when it lands,
                // instead of wrongly treating a registered tag as unregistered.
                is ApiResult.Failure -> Unit
            }
            touchAllTags()
        }
    }

    private fun toggleStartPause() {
        if (scanState == ScanState.SCANNING) pauseScan() else startScan()
    }

    private fun pauseScan() {
        if (mReader == null || scanState != ScanState.SCANNING) return
        if (mReader!!.stopInventory()) {
            updateUiState(ScanState.PAUSED)
        }
    }

    // ---- Send ----

    private fun sendBatch() {
        if (tagsState.isEmpty()) return
        if (!validateFields()) return

        if (activityType == ActivityType.INBOUND) {
            registerBatch()
            return
        }

        val token = AuthSession.token(this) ?: return requireLogin("Please log in to record activity")
        val location = selectedLocation()
        val sendCount = tagsState.size
        val batchId = pendingBatchId ?: UUID.randomUUID().toString().also { pendingBatchId = it }

        updateUiState(ScanState.SENDING)
        sendNotice = SendNoticeUi("Sending $sendCount tag(s) to database...", ChipTone.Info)

        lifecycleScope.launch {
            when (val result = repository.submitActivityBatch(token, batchId, activityType, location, tagsState.toList(), readerId())) {
                is ApiResult.Success -> {
                    pendingBatchId = null
                    applyResponse(result.value)
                    updateUiState(ScanState.SUCCESS)
                }
                is ApiResult.Failure -> {
                    if (result.authRequired) {
                        requireLogin(result.message)
                        return@launch
                    }
                    // pendingBatchId is kept so retrying Send reuses the same idempotent batch id.
                    statusText = "Status: SEND FAILED - ${result.message}"
                    sendNotice = SendNoticeUi("Not sent to database — ${result.message}", ChipTone.Error)
                    Toast.makeText(this@ScanActivity, "Send failed: ${result.message}", Toast.LENGTH_LONG).show()
                    updateUiState(ScanState.ERROR)
                }
            }
        }
    }

    /**
     * Registers every unsent tag that has a product assigned, in one RPC / one DB transaction. Tags
     * read but left without a product (stray tags picked up nearby) are simply not sent.
     */
    private fun registerBatch() {
        if (scanState == ScanState.SCANNING || scanState == ScanState.SENDING) return
        val token = AuthSession.token(this) ?: return requireLogin("Please log in to register tags")
        val location = selectedLocation() ?: return
        val ready = tagsState.filter { it.status.isNullOrEmpty() && it.productId != null }
        if (ready.isEmpty()) {
            statusText = "Status: Assign a product to at least one tag first"
            return
        }
        val skipped = tagsState.count { it.status.isNullOrEmpty() && it.productId == null }
        val batchId = pendingBatchId ?: UUID.randomUUID().toString().also { pendingBatchId = it }

        updateUiState(ScanState.SENDING)
        sendNotice = SendNoticeUi("Registering ${ready.size} tag(s)…", ChipTone.Info)

        lifecycleScope.launch {
            when (val result = repository.registerItems(token, batchId, location, ready, readerId())) {
                is ApiResult.Success -> {
                    pendingBatchId = null
                    applyRegisterResponse(result.value, skipped, location)
                    updateUiState(ScanState.SUCCESS)
                }
                is ApiResult.Failure -> {
                    if (result.authRequired) {
                        requireLogin(result.message)
                        return@launch
                    }
                    // pendingBatchId is kept: tapping Register again retries the same batch, and if
                    // the first attempt actually committed the server just replays its result.
                    statusText = "Status: REGISTER FAILED - ${result.message}"
                    sendNotice = SendNoticeUi("Not registered — ${result.message}", ChipTone.Error)
                    Toast.makeText(this@ScanActivity, "Register failed: ${result.message}", Toast.LENGTH_LONG).show()
                    updateUiState(ScanState.ERROR)
                }
            }
        }
    }

    private fun applyRegisterResponse(result: BatchSubmitResult, skipped: Int, location: String) {
        val updatedCache = productCache.toMutableMap()
        for (item in result.items) {
            val tag = tagsMap[item.epc] ?: continue
            tag.status = item.status
            tag.reason = if (item.status == TagStatus.ACCEPTED) null else item.reason
            tag.isSelected = false
            // For duplicates the server reports what the tag is *actually* registered as.
            if (!item.sku.isNullOrEmpty()) tag.sku = item.sku
            if (!item.productName.isNullOrEmpty()) tag.productName = item.productName
            if (item.status == TagStatus.ACCEPTED) {
                tag.location = location
                updatedCache[item.epc] = ProductLookup(
                    sku = tag.sku.orEmpty(),
                    productName = tag.productName.orEmpty(),
                    quantity = 1,
                    location = location,
                    status = "available",
                )
            }
        }
        productCache = updatedCache
        touchAllTags()
        selectionModeEnabled = false

        val parts = buildList {
            add("${result.acceptedCount} registered")
            if (result.duplicateCount > 0) add("${result.duplicateCount} already registered")
            if (result.invalidCount > 0) add("${result.invalidCount} invalid")
            if (skipped > 0) add("$skipped without product not sent")
        }
        val summary = parts.joinToString(" · ")
        totalTagsText = "Total Tags: ${tagsState.size} | $summary"
        statusText = "Status: SUCCESS"
        sendNotice = SendNoticeUi(
            "Saved to database at $location — $summary",
            if (result.rejectedCount == 0) ChipTone.Success else ChipTone.Warning,
        )
        Toast.makeText(this, summary, Toast.LENGTH_LONG).show()
    }

    private fun applyResponse(result: BatchSubmitResult) {
        totalTagsText = "Accepted: ${result.acceptedCount} | Rejected: ${result.rejectedCount} | Unknown: ${result.unknownCount}"
        statusText = "Status: SUCCESS"
        sendNotice = SendNoticeUi(
            "Sent to database — ${result.acceptedCount} accepted, ${result.rejectedCount} rejected, ${result.unknownCount} unknown",
            ChipTone.Success,
        )
        Toast.makeText(
            this,
            "Sent to database: ${result.acceptedCount} accepted, ${result.rejectedCount} rejected, ${result.unknownCount} unknown",
            Toast.LENGTH_LONG,
        ).show()

        for (item in result.items) {
            val tag = tagsMap[item.epc] ?: continue
            tag.status = item.status
            tag.reason = item.reason
            if (!item.productName.isNullOrEmpty()) {
                tag.productName = item.productName
            }
        }
        touchAllTags()
    }

    private fun resetSession() {
        tagsState.clear()
        tagsMap.clear()
        seenEpcs.clear()
        totalRawReads = 0
        selectionModeEnabled = false
        invalidatePendingBatch()
        totalTagsText = "Total Tags: 0"
        sendNotice = null
        updateUiState(ScanState.READY)
    }

    // ---- State machine ----

    private fun updateUiState(state: ScanState) {
        scanState = state
        if (state != ScanState.ERROR) {
            statusText = "Status: ${state.name}"
        }
    }

    override fun onPause() {
        super.onPause()
        if (scanState == ScanState.SCANNING) {
            pauseScan()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        val reader = mReader
        if (reader != null) {
            if (scanState == ScanState.SCANNING) {
                reader.stopInventory()
            }
            reader.free()
            mReader = null
        }
        tagDetectedTone?.release()
        tagDetectedTone = null
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode in TRIGGER_KEY_CODES) {
            if (event?.repeatCount == 0 && scanState != ScanState.SENDING) {
                toggleStartPause()
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode in TRIGGER_KEY_CODES) {
            return true
        }
        return super.onKeyUp(keyCode, event)
    }
}
