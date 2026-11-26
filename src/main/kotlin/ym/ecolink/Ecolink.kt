package ym.ecolink

import org.bukkit.command.CommandSender
import org.bukkit.plugin.java.JavaPlugin
import ym.ecolink.command.EcoCommand
import ym.ecolink.config.PluginConfigStore
import ym.ecolink.config.PluginSettings
import ym.ecolink.economy.CurrencyDeletionSummary
import ym.ecolink.economy.BalanceNotifier
import ym.ecolink.economy.EconomyService
import ym.ecolink.hook.papi.EcolinkPlaceholderExpansion
import ym.ecolink.hook.vault.VaultHook
import ym.ecolink.i18n.MessagePlaceholder
import ym.ecolink.i18n.MessageService
import ym.ecolink.listener.PlayerLifecycleListener
import ym.ecolink.migration.MigrationService
import ym.ecolink.platform.ServerTaskDispatcher
import ym.ecolink.shop.ShopService
import ym.ecolink.storage.EcolinkDataSourceFactory
import ym.ecolink.storage.JdbcEconomyRepository
import ym.ecolink.sync.RedisBalanceSyncService
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.logging.Level
import java.util.function.Supplier

class Ecolink : JavaPlugin() {

    @Volatile
    lateinit var bootstrapSettings: PluginSettings
        private set

    lateinit var dispatcher: ServerTaskDispatcher
        private set

    lateinit var messages: MessageService
        private set

    @Volatile
    lateinit var startupFuture: CompletableFuture<PluginRuntime>
        private set

    lateinit var configStore: PluginConfigStore
        private set

    @Volatile
    private var runtime: PluginRuntime? = null

    @Volatile
    private var startupFailure: Throwable? = null

    @Volatile
    private var sharedVaultHook: VaultHook? = null

    private val runtimeLock = Any()
    private val runtimeMutationBusy = AtomicBoolean(false)
    private val runtimeMutationExecutor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "ecolink-runtime-mutation").apply {
            isDaemon = true
        }
    }

    override fun onEnable() {
        saveDefaultConfig()
        configStore = PluginConfigStore(this)
        bootstrapSettings = configStore.loadSettings()
        messages = MessageService(this, bootstrapSettings.language).also { it.initialize() }
        dispatcher = ServerTaskDispatcher(this, bootstrapSettings.workerThreads)
        syncVaultHook(bootstrapSettings)

        val commandHandler = EcoCommand(this)
        bindCommand("el", commandHandler)
        bindCommand("money", commandHandler)
        bindCommand("balance", commandHandler)
        bindCommand("pay", commandHandler)
        bindCommand("baltop", commandHandler)

        server.pluginManager.registerEvents(PlayerLifecycleListener(this), this)

        startupFuture = dispatcher.supplyAsync {
            synchronized(runtimeLock) {
                val created = bootstrap(bootstrapSettings)
                try {
                    publishInitialRuntime(created)
                    created
                } catch (error: Throwable) {
                    created.shutdown()
                    throw error
                }
            }
        }

        startupFuture.whenComplete { created, error ->
            if (error != null) {
                val cause = unwrap(error)
                startupFailure = cause
                sharedVaultHook?.close()
                sharedVaultHook = null
                logger.log(Level.SEVERE, "Ecolink failed to initialize.", cause)
                return@whenComplete
            }
            if (!isEnabled) {
                created.shutdown()
                return@whenComplete
            }
            logger.info(
                "Ecolink initialized. storage=${created.settings.storage.type.id}, " +
                    "serverId=${created.settings.serverId}, " +
                    "currencies=${created.settings.listCurrencies().joinToString(",") { it.key }}"
            )
        }
    }

    override fun onDisable() {
        sharedVaultHook?.close()
        sharedVaultHook = null
        runtime?.vaultHook = null
        runtime?.shutdown()
        messages.close()
        runtimeMutationExecutor.shutdownNow()
        runtimeMutationBusy.set(false)
        dispatcher.shutdown()
    }

    fun runtimeOrNull(): PluginRuntime? = runtime

    /** Nonblocking, idempotent, per-credit quiet API. Ordinary Vault deposits remain unchanged. */
    fun creditVaultQuiet(request: java.util.UUID, player: java.util.UUID, username: String?, amount: java.math.BigDecimal): CompletableFuture<java.math.BigDecimal> =
        ym.ecolink.api.QuietVaultCredits(this).credit(request, player, username, amount)

    /** Plain formatted income/current balance, without a deposit or notification side effect. */
    fun vaultBalanceSummary(player: java.util.UUID, income: java.math.BigDecimal): CompletableFuture<Map<String, String>> {
        val current = runtime
        if (!isEnabled || current == null || !current.settings.compatibility.vault.enabled) {
            return CompletableFuture.failedFuture(IllegalStateException("Ecolink Vault runtime unavailable"))
        }
        return ym.ecolink.api.VaultBalanceSummary(current.settings, current.economyService) {
            isEnabled && runtime === current
        }.read(player, income)
    }

    fun startupErrorOrNull(): Throwable? = startupFailure

    fun activeSettings(): PluginSettings = runtime?.settings ?: bootstrapSettings

    fun reloadRuntime(): CompletableFuture<PluginRuntime> {
        return submitRuntimeMutation {
            val newSettings = configStore.loadSettings()
            replaceRuntime(newSettings)
        }
    }

    fun updateEnabledCurrencies(enabled: Collection<String>): CompletableFuture<PluginRuntime> {
        return submitRuntimeMutation {
            val newSettings = configStore.updateEnabledCurrencies(enabled)
            replaceRuntime(newSettings)
        }
    }

    fun deleteCurrencyDataAndDisable(currencyKey: String): CompletableFuture<CurrencyDeletionSummary> {
        return submitRuntimeMutation {
            val previousRuntime = runtime ?: error("Ecolink runtime is not ready.")
            val previousSettings = previousRuntime.settings
            val normalizedCurrency = previousSettings.requireCurrency(currencyKey).key
            val newSettings = configStore.updateEnabledCurrencies(previousSettings.activeCurrencyKeys - normalizedCurrency)
            val newRuntime = bootstrap(newSettings)
            publishReplacementRuntime(
                previousRuntime = previousRuntime,
                previousSettings = previousSettings,
                newRuntime = newRuntime,
                settings = newSettings
            )
            previousRuntime.shutdownCore()
            newRuntime.repository.deleteCurrencyData(normalizedCurrency)
        }
    }

    fun reply(sender: CommandSender, path: String, vararg placeholders: MessagePlaceholder) {
        messages.send(sender, path, *placeholders)
    }

    fun replyLater(sender: CommandSender, path: String, vararg placeholders: MessagePlaceholder) {
        dispatcher.runOnSender(sender) {
            reply(sender, path, *placeholders)
        }
    }

    private fun bindCommand(name: String, commandHandler: EcoCommand) {
        getCommand(name)?.apply {
            setExecutor(commandHandler)
            tabCompleter = commandHandler
        }
    }

    private fun <T> submitRuntimeMutation(block: () -> T): CompletableFuture<T> {
        if (!runtimeMutationBusy.compareAndSet(false, true)) {
            return failedFuture(RuntimeMutationBusyException())
        }
        return CompletableFuture.supplyAsync(
            Supplier {
                try {
                    synchronized(runtimeLock) {
                        block()
                    }
                } finally {
                    runtimeMutationBusy.set(false)
                }
            },
            runtimeMutationExecutor
        )
    }

    private fun replaceRuntime(settings: PluginSettings): PluginRuntime {
        val previousRuntime = runtime
        val previousSettings = bootstrapSettings
        val newRuntime = bootstrap(settings)
        publishReplacementRuntime(
            previousRuntime = previousRuntime,
            previousSettings = previousSettings,
            newRuntime = newRuntime,
            settings = settings
        )
        previousRuntime?.shutdownCore()
        return newRuntime
    }

    private fun publishInitialRuntime(newRuntime: PluginRuntime) {
        runOnMainAndWait {
            syncVaultHook(newRuntime.settings)
            installOptionalBridges(newRuntime)
            runtime = newRuntime
            startupFailure = null
        }
    }

    private fun publishReplacementRuntime(
        previousRuntime: PluginRuntime?,
        previousSettings: PluginSettings,
        newRuntime: PluginRuntime,
        settings: PluginSettings
    ) {
        try {
            runOnMainAndWait {
                try {
                    previousRuntime?.detachPlatformHooks()
                    syncVaultHook(settings)
                    installOptionalBridges(newRuntime)
                    messages.reload(settings.language)
                    bootstrapSettings = settings
                    runtime = newRuntime
                    startupFuture = CompletableFuture.completedFuture(newRuntime)
                    startupFailure = null
                } catch (error: Throwable) {
                    rollbackRuntimePublish(previousRuntime, previousSettings, newRuntime)
                    throw error
                }
            }
        } catch (error: Throwable) {
            newRuntime.shutdown()
            throw error
        }
    }

    private fun rollbackRuntimePublish(
        previousRuntime: PluginRuntime?,
        previousSettings: PluginSettings,
        newRuntime: PluginRuntime
    ) {
        runCatching {
            newRuntime.detachPlatformHooks()
            newRuntime.vaultHook = null
        }.onFailure { rollbackError ->
            logger.log(Level.SEVERE, "Failed to rollback new runtime platform hooks.", rollbackError)
        }
        runCatching {
            syncVaultHook(previousSettings)
            if (previousRuntime != null) {
                installOptionalBridges(previousRuntime)
            }
        }.onFailure { rollbackError ->
            logger.log(Level.SEVERE, "Failed to restore previous runtime platform hooks.", rollbackError)
        }
    }

    private fun bootstrap(settings: PluginSettings): PluginRuntime {
        val dataSource = EcolinkDataSourceFactory.create(settings.storage)
        val repository = JdbcEconomyRepository(
            dataSource = dataSource,
            tablePrefix = settings.storage.tablePrefix,
            settings = settings
        )
        repository.initialize()
        val economyService = EconomyService(settings, repository, dispatcher)
        economyService.setBalanceNotification(BalanceNotifier(this, settings, economyService)::notify)
        val migrationService = MigrationService(settings, repository, dispatcher)
        val shopService = ShopService(this, settings, economyService, dispatcher)
        val redisSyncService = if (settings.redisSync.enabled) {
            RedisBalanceSyncService(
                localServerId = settings.serverId,
                defaultCurrencyKey = settings.defaultCurrencyKey,
                settings = settings.redisSync,
                economyService = economyService,
                logger = logger
            ).also { sync ->
                economyService.setMutationListener(sync::publish)
                sync.start()
            }
        } else {
            null
        }
        return PluginRuntime(
            settings = settings,
            dataSource = dataSource,
            repository = repository,
            economyService = economyService,
            migrationService = migrationService,
            shopService = shopService,
            redisSyncService = redisSyncService
        )
    }

    private fun installOptionalBridges(runtime: PluginRuntime) {
        runtime.vaultHook = sharedVaultHook

        if (runtime.settings.compatibility.placeholderApi.enabled &&
            server.pluginManager.getPlugin("PlaceholderAPI") != null
        ) {
            val expansion = EcolinkPlaceholderExpansion(this, runtime.economyService)
            if (expansion.register()) {
                runtime.placeholderExpansion = expansion
                logger.info("PlaceholderAPI expansion registered.")
            }
        }
    }

    private fun syncVaultHook(settings: PluginSettings) {
        if (!settings.compatibility.vault.enabled) {
            sharedVaultHook?.close()
            sharedVaultHook = null
            runtime?.vaultHook = null
            return
        }
        if (server.pluginManager.getPlugin("Vault") == null) {
            sharedVaultHook?.close()
            sharedVaultHook = null
            runtime?.vaultHook = null
            logger.warning("Vault not found. Money system is disabled.")
            return
        }
        if (sharedVaultHook == null) {
            val hook = VaultHook(this)
            if (hook.register()) {
                sharedVaultHook = hook
                logger.info("Vault hook registered.")
            } else {
                logger.warning("Vault is installed but the hook failed to register. Money system is disabled.")
            }
        }
        runtime?.vaultHook = sharedVaultHook
    }

    private fun runOnMainAndWait(action: () -> Unit) {
        if (server.isPrimaryThread) {
            action()
            return
        }
        val future = CompletableFuture<Unit>()
        dispatcher.runGlobal {
            try {
                action()
                future.complete(Unit)
            } catch (error: Throwable) {
                future.completeExceptionally(error)
            }
        }
        future.join()
    }

    private fun unwrap(error: Throwable): Throwable {
        return error.cause ?: error
    }

    private fun <T> failedFuture(error: Throwable): CompletableFuture<T> {
        return CompletableFuture<T>().also { it.completeExceptionally(error) }
    }
}

data class PluginRuntime(
    val settings: PluginSettings,
    val dataSource: AutoCloseable,
    val repository: JdbcEconomyRepository,
    val economyService: EconomyService,
    val migrationService: MigrationService,
    val shopService: ShopService,
    val redisSyncService: RedisBalanceSyncService?
) {
    var vaultHook: VaultHook? = null
    var placeholderExpansion: EcolinkPlaceholderExpansion? = null

    fun detachPlatformHooks() {
        placeholderExpansion?.unregister()
        placeholderExpansion = null
    }

    fun shutdownCore() {
        redisSyncService?.close()
        dataSource.close()
    }

    fun shutdown() {
        detachPlatformHooks()
        shutdownCore()
    }
}

class RuntimeMutationBusyException : IllegalStateException(
    "Another runtime mutation is already in progress."
)
