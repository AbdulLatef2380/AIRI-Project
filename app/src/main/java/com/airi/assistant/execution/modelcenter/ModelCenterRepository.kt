package com.airi.assistant.execution.modelcenter

import android.content.Context
import android.content.SharedPreferences
import com.airi.assistant.execution.CloudProvider
import com.airi.assistant.execution.cloud.EmbeddedProviderConfig
import com.airi.assistant.execution.security.SecureApiKeyStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Canonical cloud model-center state. It stores metadata only; credentials are resolved
 * at validation/runtime from [SecureApiKeyStore] and never enter catalog JSON or state.
 */
fun interface ProviderModelDiscoveryFactory {
    fun create(providerId: String, connection: ProviderConnection): ProviderModelDiscovery?
}

object DefaultProviderModelDiscoveryFactory : ProviderModelDiscoveryFactory {
    override fun create(providerId: String, connection: ProviderConnection): ProviderModelDiscovery? = when {
        providerId == "groq" -> ProviderModelDiscoveries.groq()
        else -> ProviderModelDiscoveries.forProvider(connection.provider)
    }
}

class ModelCenterRepository(
    context: Context,
    private val discoveryFactory: ProviderModelDiscoveryFactory = DefaultProviderModelDiscoveryFactory,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val initializationDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val appContext = context.applicationContext
    @Volatile private var storedPrefs: SharedPreferences? = null
    private val prefs: SharedPreferences get() = checkNotNull(storedPrefs) { "Model center is not initialized" }
    @Volatile private var keyStore: SecureApiKeyStore? = null
    @Volatile private var ready = CompletableDeferred<Unit>()
    private val selectionLock = Any()
    private var pendingSelection: ModelSelection? = null
    private val _state = MutableStateFlow(initialState())
    val state: StateFlow<ModelCenterState> = _state.asStateFlow()

    init { startInitialization() }

    private fun startInitialization() {
        val completion = synchronized(selectionLock) { ready }
        scope.launch(initializationDispatcher) {
            try {
                // SharedPreferences can perform its first disk read on access; acquire it here.
                storedPrefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                // Keystore construction and every legacy credential migration stay on IO.
                keyStore = SecureApiKeyStore(appContext)
                EmbeddedProviderConfig.catalog.forEach { config ->
                    if (config.tier != EmbeddedProviderConfig.ProviderTier.LOCAL_SERVER) {
                        EmbeddedProviderConfig.getKey(appContext, config)
                    }
                }
                synchronized(selectionLock) {
                    val stagedSelection = pendingSelection
                    val loaded = loadState(InitializationState.Ready)
                    if (stagedSelection != null) persistSelection(stagedSelection)
                    _state.value = if (stagedSelection == null) loaded else loaded.copy(selection = stagedSelection)
                    pendingSelection = null
                }
                completion.complete(Unit)
            } catch (cancelled: CancellationException) {
                completion.cancel(cancelled)
                throw cancelled
            } catch (_: Exception) {
                synchronized(selectionLock) {
                    _state.value = _state.value.copy(initialization = InitializationState.Failed("MODEL_CENTER_INIT_FAILED"))
                }
                completion.completeExceptionally(IllegalStateException("MODEL_CENTER_INIT_FAILED"))
            }
        }
    }

    fun retryInitialization() {
        synchronized(selectionLock) {
            if (_state.value.initialization !is InitializationState.Failed) return
            ready = CompletableDeferred()
            _state.value = _state.value.copy(initialization = InitializationState.Loading)
        }
        startInitialization()
    }

    suspend fun awaitReady(): Boolean = try {
        ready.await()
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }

    fun providers(): List<ProviderConnection> {
        if (_state.value.initialization !is InitializationState.Ready) return _state.value.connections
        return (EmbeddedProviderConfig.catalog
        .distinctBy { providerIdFor(it) }
        .map { config ->
            val providerId = providerIdFor(config)
            val saved = prefs.getString(KEY_CONNECTION_PREFIX + providerId, null)?.let(::decodeConnection)
            saved ?: ProviderConnection(
                providerId = providerId,
                provider = config.provider,
                endpoint = EmbeddedProviderConfig.effectiveBaseUrl(appContext, config),
                credentialRef = config.provider.name.lowercase(),
                status = if (hasCredential(config)) ConnectionStatus.VALID else ConnectionStatus.NOT_CONFIGURED,
            )
        } + listOf(
            seed("openai", CloudProvider.OPENAI, "https://api.openai.com/v1/models"),
            seed("anthropic", CloudProvider.ANTHROPIC, "https://api.anthropic.com/v1/models"),
            seed("kimi", CloudProvider.KIMI, "https://api.moonshot.cn/v1/models"),
        )).distinctBy { it.providerId }
    }

    private fun seed(id: String, provider: CloudProvider, endpoint: String): ProviderConnection =
        prefs.getString(KEY_CONNECTION_PREFIX + id, null)?.let(::decodeConnection)
            ?: ProviderConnection(id, provider, endpoint, provider.name.lowercase(), if (keyStore?.hasKey(provider) == true) ConnectionStatus.VALID else ConnectionStatus.NOT_CONFIGURED)

    suspend fun refresh(providerId: String, force: Boolean = false): DiscoveryResult {
        if (!awaitReady()) return DiscoveryResult.Failure(
            ProviderConnection(providerId, CloudProvider.CUSTOM, "", providerId),
            DiscoveryFailure(DiscoveryFailureKind.INITIALIZATION, safeMessage = "Model catalog initialization failed (MODEL_CENTER_INIT_FAILED). Retry initialization."),
        )
        val connection = providers().firstOrNull { it.providerId == providerId }
            ?: return DiscoveryResult.Failure(
                ProviderConnection(providerId, CloudProvider.CUSTOM, "", providerId),
                DiscoveryFailure(DiscoveryFailureKind.UNSUPPORTED, safeMessage = "Provider is not configured"),
            )
        if (!force && System.currentTimeMillis() - prefs.getLong(KEY_FETCH_PREFIX + providerId, 0L) < TTL_MS) {
            val cached = models(providerId)
            if (cached.isNotEmpty()) return DiscoveryResult.Success(cached, connection.copy(isCached = true), fromCache = true)
        }
        val discovery = discoveryFactory.create(providerId, connection)
            ?: return DiscoveryResult.Failure(connection, DiscoveryFailure(DiscoveryFailureKind.UNSUPPORTED, safeMessage = "Model discovery is not supported for this provider"))
        val key = keyStore?.getKey(connection.provider).orEmpty()
        val validating = connection.copy(status = ConnectionStatus.VALIDATING, lastError = null)
        saveConnection(validating)
        val result = discovery.discover(validating, key)
        when (result) {
            is DiscoveryResult.Success -> saveCatalog(providerId, result.models, result.connection.copy(isCached = false))
            is DiscoveryResult.Failure -> saveConnection(result.connection.copy(lastError = result.failure))
        }
        return result
    }

    fun select(selection: ModelSelection) {
        require(selection.mode != ModelSelectionMode.MANUAL || (!selection.providerId.isNullOrBlank() && !selection.modelId.isNullOrBlank()))
        synchronized(selectionLock) {
            if (_state.value.initialization is InitializationState.Ready) persistSelection(selection)
            else pendingSelection = selection
            _state.value = _state.value.copy(selection = selection)
        }
    }

    private fun persistSelection(selection: ModelSelection) {
        prefs.edit()
            .putString(KEY_SELECTION_MODE, selection.mode.name)
            .putString(KEY_SELECTION_PROVIDER, selection.providerId)
            .putString(KEY_SELECTION_MODEL, selection.modelId)
            .putBoolean(KEY_STRICT_FREE, selection.strictFree)
            .putString(KEY_MAX_INPUT, selection.maxInputPerMillionUsd?.toString())
            .putString(KEY_MAX_OUTPUT, selection.maxOutputPerMillionUsd?.toString())
            .apply()
    }

    fun selection(): ModelSelection = _state.value.selection

    fun models(providerId: String? = null): List<ProviderModelDescriptor> = _state.value.models.filter {
        providerId == null || it.providerId == providerId
    }

    fun choose(constraints: ModelSelectionConstraints): ProviderModelDescriptor? {
        val selection = _state.value.selection
        val effective = constraints.copy(
            allowPaid = constraints.allowPaid && !selection.strictFree,
            allowUnknownPrice = constraints.allowUnknownPrice && !selection.strictFree,
            maxInputPerMillionUsd = selection.maxInputPerMillionUsd ?: constraints.maxInputPerMillionUsd,
            maxOutputPerMillionUsd = selection.maxOutputPerMillionUsd ?: constraints.maxOutputPerMillionUsd,
        )
        return _state.value.models.select(selection, effective)
    }

    private fun saveCatalog(providerId: String, models: List<ProviderModelDescriptor>, connection: ProviderConnection) {
        val merged = _state.value.models.filterNot { it.providerId == providerId } + models
        prefs.edit()
            .putString(KEY_MODELS, JSONArray().apply { merged.forEach { put(encode(it)) } }.toString())
            .putString(KEY_CONNECTION_PREFIX + providerId, encodeConnection(connection))
            .putLong(KEY_FETCH_PREFIX + providerId, System.currentTimeMillis())
            .apply()
        _state.value = loadState()
    }

    private fun saveConnection(connection: ProviderConnection) {
        prefs.edit().putString(KEY_CONNECTION_PREFIX + connection.providerId, encodeConnection(connection)).apply()
        _state.value = loadState()
    }

    private fun loadSelection(): ModelSelection {
        val mode = prefs.getString(KEY_SELECTION_MODE, ModelSelectionMode.AUTO.name)
            ?.let { runCatching { ModelSelectionMode.valueOf(it) }.getOrNull() } ?: ModelSelectionMode.AUTO
        return ModelSelection(
            mode = mode,
            providerId = prefs.getString(KEY_SELECTION_PROVIDER, null),
            modelId = prefs.getString(KEY_SELECTION_MODEL, null),
            strictFree = prefs.getBoolean(KEY_STRICT_FREE, false),
            maxInputPerMillionUsd = prefs.getString(KEY_MAX_INPUT, null)?.toDoubleOrNull(),
            maxOutputPerMillionUsd = prefs.getString(KEY_MAX_OUTPUT, null)?.toDoubleOrNull(),
        )
    }

    private fun loadModels(): List<ProviderModelDescriptor> = runCatching {
            val array = JSONArray(prefs.getString(KEY_MODELS, "[]"))
            buildList { for (i in 0 until array.length()) decode(array.getJSONObject(i))?.let(::add) }
        }.getOrDefault(emptyList())

    private fun initialState() = ModelCenterState(emptyList(), emptyList(), ModelSelection(), InitializationState.Loading)

    private fun loadState(initialization: InitializationState = _state.value.initialization): ModelCenterState =
        ModelCenterState(providersForLoad(), loadModels(), loadSelection(), initialization)

    private fun providersForLoad(): List<ProviderConnection> {
        // During successful initialization providers() sees the readiness marker only after state
        // is published, so construct the provider projection directly here.
        return EmbeddedProviderConfig.catalog.distinctBy { providerIdFor(it) }.map { config ->
            val id = providerIdFor(config)
            prefs.getString(KEY_CONNECTION_PREFIX + id, null)?.let(::decodeConnection) ?: ProviderConnection(
                id, config.provider, EmbeddedProviderConfig.effectiveBaseUrl(appContext, config),
                config.provider.name.lowercase(), if (config.tier == EmbeddedProviderConfig.ProviderTier.LOCAL_SERVER || keyStore?.hasKey(config.provider) == true) ConnectionStatus.VALID else ConnectionStatus.NOT_CONFIGURED,
            )
        }.plus(listOf(seed("openai", CloudProvider.OPENAI, "https://api.openai.com/v1/models"), seed("anthropic", CloudProvider.ANTHROPIC, "https://api.anthropic.com/v1/models"), seed("kimi", CloudProvider.KIMI, "https://api.moonshot.cn/v1/models"))).distinctBy { it.providerId }
    }

    private fun hasCredential(config: EmbeddedProviderConfig.ProviderConfig): Boolean =
        config.tier == EmbeddedProviderConfig.ProviderTier.LOCAL_SERVER || keyStore?.hasKey(config.provider) == true

    private fun providerIdFor(config: EmbeddedProviderConfig.ProviderConfig): String = when {
        config.id.startsWith("groq_") -> "groq"
        config.provider == CloudProvider.CUSTOM -> config.id
        else -> config.provider.name.lowercase()
    }

    private fun encode(model: ProviderModelDescriptor) = JSONObject().apply {
        put("identity", model.identity); put("providerId", model.providerId); put("provider", model.provider.name)
        put("modelId", model.modelId); put("displayName", model.displayName); put("context", model.contextTokens)
        put("capabilities", JSONArray(model.capabilities.map { it.name })); put("pricingStatus", model.pricing.status.name)
        put("verifiedCapabilities", JSONArray(model.verifiedCapabilities.map { it.name }))
        put("input", model.pricing.inputPerMillionUsd); put("output", model.pricing.outputPerMillionUsd)
        put("sourceUrl", model.pricing.sourceUrl); put("observedAt", model.pricing.observedAt)
        put("lifecycle", model.lifecycle.name); put("availability", model.availability.name)
        put("discoveredAt", model.discoveredAt); put("source", model.source.name)
    }

    private fun decode(obj: JSONObject): ProviderModelDescriptor? = runCatching {
        val provider = CloudProvider.valueOf(obj.getString("provider"))
        val caps = buildSet { val a = obj.optJSONArray("capabilities") ?: JSONArray(); for (i in 0 until a.length()) runCatching { add(ModelCapability.valueOf(a.getString(i))) } }
        val verifiedCaps = buildSet {
            val a = obj.optJSONArray("verifiedCapabilities")
            if (a == null) add(ModelCapability.CHAT)
            else for (i in 0 until a.length()) runCatching { add(ModelCapability.valueOf(a.getString(i))) }
        }
        val status = PriceStatus.valueOf(obj.optString("pricingStatus", PriceStatus.UNKNOWN.name))
        ProviderModelDescriptor(
            identity = obj.getString("identity"), providerId = obj.getString("providerId"), provider = provider,
            modelId = obj.getString("modelId"), displayName = obj.optString("displayName", obj.getString("modelId")),
            capabilities = caps.ifEmpty { setOf(ModelCapability.CHAT) }, verifiedCapabilities = verifiedCaps,
            contextTokens = obj.optInt("context", 0).takeIf { it > 0 },
            pricing = ModelPricing(status, obj.optDouble("input").takeIf { !it.isNaN() }, obj.optDouble("output").takeIf { !it.isNaN() }, obj.optString("sourceUrl").takeIf { it.isNotBlank() }, obj.optLong("observedAt").takeIf { it > 0 }),
            lifecycle = ModelLifecycle.valueOf(obj.optString("lifecycle", ModelLifecycle.UNKNOWN.name)),
            availability = ModelAvailability.valueOf(obj.optString("availability", ModelAvailability.UNKNOWN.name)),
            discoveredAt = obj.optLong("discoveredAt"), source = CatalogSource.valueOf(obj.optString("source", CatalogSource.MIGRATED.name)),
        )
    }.getOrNull()

    private fun encodeConnection(c: ProviderConnection) = JSONObject().apply {
        put("providerId", c.providerId); put("provider", c.provider.name); put("endpoint", c.endpoint)
        put("credentialRef", c.credentialRef); put("status", c.status.name); put("validated", c.lastValidatedAt); put("cached", c.isCached)
        c.lastError?.let { put("errorKind", it.kind.name); put("errorCode", it.httpCode); put("error", it.safeMessage) }
    }.toString()

    private fun decodeConnection(raw: String): ProviderConnection? = runCatching {
        val o = JSONObject(raw)
        ProviderConnection(
            providerId = o.getString("providerId"), provider = CloudProvider.valueOf(o.getString("provider")),
            endpoint = o.optString("endpoint"), credentialRef = o.optString("credentialRef"),
            status = ConnectionStatus.valueOf(o.optString("status", ConnectionStatus.NOT_CONFIGURED.name)),
            lastValidatedAt = o.optLong("validated").takeIf { it > 0 },
            isCached = o.optBoolean("cached", false),
            lastError = o.optString("error").takeIf { it.isNotBlank() }?.let {
                DiscoveryFailure(
                    kind = runCatching { DiscoveryFailureKind.valueOf(o.optString("errorKind")) }.getOrDefault(DiscoveryFailureKind.SERVER),
                    httpCode = o.optInt("errorCode").takeIf { code -> code > 0 },
                    safeMessage = it,
                )
            },
        )
    }.getOrNull()

    companion object {
        private const val PREFS = "airi_model_center_v1"
        private const val KEY_MODELS = "models"
        private const val KEY_SELECTION_MODE = "selection_mode"
        private const val KEY_SELECTION_PROVIDER = "selection_provider"
        private const val KEY_SELECTION_MODEL = "selection_model"
        private const val KEY_STRICT_FREE = "strict_free"
        private const val KEY_MAX_INPUT = "max_input"
        private const val KEY_MAX_OUTPUT = "max_output"
        private const val KEY_CONNECTION_PREFIX = "connection_"
        private const val KEY_FETCH_PREFIX = "fetch_"
        private const val TTL_MS = 6 * 60 * 60 * 1000L
    }
}

data class ModelCenterState(
    val connections: List<ProviderConnection>,
    val models: List<ProviderModelDescriptor>,
    val selection: ModelSelection,
    val initialization: InitializationState = InitializationState.Loading,
)

sealed interface InitializationState {
    data object Loading : InitializationState
    data object Ready : InitializationState
    data class Failed(val code: String) : InitializationState
}
