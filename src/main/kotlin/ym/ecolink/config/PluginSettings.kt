package ym.ecolink.config

import org.bukkit.configuration.ConfigurationSection
import org.bukkit.configuration.file.FileConfiguration
import ym.ecolink.storage.DatabaseType
import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.max

data class PluginSettings(
    val serverId: String,
    val workerThreads: Int,
    val defaultCurrencyKey: String,
    val currencies: Map<String, CurrencyDefinition>,
    val currencyCatalog: Map<String, CurrencyDefinition>,
    val activeCurrencyKeys: Set<String>,
    val cacheTtlMillis: Long,
    val language: LanguageSettings,
    val feature: FeatureSettings,
    val compatibility: CompatibilitySettings,
    val redisSync: RedisSyncSettings,
    val storage: StorageSettings,
    val migration: MigrationSettings,
    val currencyManagement: CurrencyManagementSettings,
    val shop: ShopSettings
) {
    val maxBalanceScale: Int
        get() = currencyCatalog.values.maxOfOrNull { it.scale } ?: 2

    fun normalize(currencyKey: String, amount: BigDecimal): BigDecimal {
        val currency = requireCatalogCurrency(currencyKey)
        return amount.setScale(currency.scale, RoundingMode.HALF_UP)
    }

    fun format(currencyKey: String, amount: BigDecimal): String {
        val currency = requireCatalogCurrency(currencyKey)
        return "${currency.symbol}${normalize(currency.key, amount).toPlainString()}"
    }

    fun defaultCurrency(): CurrencyDefinition = requireCurrency(defaultCurrencyKey)

    fun requireCurrency(currencyKey: String): CurrencyDefinition {
        return currencies[currencyKey.lowercase()]
            ?: error("Unknown or disabled currency: $currencyKey")
    }

    fun findCurrency(currencyKey: String?): CurrencyDefinition? {
        if (currencyKey.isNullOrBlank()) {
            return defaultCurrency()
        }
        return currencies[currencyKey.lowercase()]
    }

    fun requireCatalogCurrency(currencyKey: String): CurrencyDefinition {
        return currencyCatalog[currencyKey.lowercase()]
            ?: error("Unknown configured currency: $currencyKey")
    }

    fun findCatalogCurrency(currencyKey: String?): CurrencyDefinition? {
        if (currencyKey.isNullOrBlank()) {
            return null
        }
        return currencyCatalog[currencyKey.lowercase()]
    }

    fun isCurrencyEnabled(currencyKey: String): Boolean {
        return activeCurrencyKeys.contains(currencyKey.lowercase())
    }

    fun vaultCurrency(): CurrencyDefinition {
        return currencies.values.firstOrNull { it.vaultPrimary } ?: defaultCurrency()
    }

    fun listCurrencies(): List<CurrencyDefinition> {
        return currencies.values.sortedBy { it.key }
    }

    fun listCatalogCurrencies(): List<CurrencyDefinition> {
        return currencyCatalog.values.sortedBy { it.key }
    }

    fun listDisabledCurrencies(): List<CurrencyDefinition> {
        return listCatalogCurrencies().filterNot { isCurrencyEnabled(it.key) }
    }

    companion object {
        fun load(
            config: FileConfiguration,
            currencyConfig: FileConfiguration,
            shopConfig: FileConfiguration,
            dataFolder: File? = null
        ): PluginSettings {
            val legacyScale = max(0, config.getInt("economy.scale", 2))
            val legacyStartingBalance = BigDecimal(config.getString("economy.starting-balance", "0.00") ?: "0.00")
            val languageLocale = config.getString("language")
                ?.takeIf(String::isNotBlank)
                ?: config.getString("language.locale", "zh_CN")
                ?: "zh_CN"
            val vaultEnabled = config.getBoolean("compatibility.vault.enabled", true)
            val catalog = loadCurrencies(currencyConfig, config, legacyScale, legacyStartingBalance, languageLocale)
            val activeKeys = loadActiveCurrencyKeys(currencyConfig, catalog)
            val currencies = activeKeys.associateWith { catalog.getValue(it) }
            val defaultKey = (currencyConfig.getString("default-key") ?: currencies.values.first().key).lowercase()
            require(currencies.containsKey(defaultKey)) { "Default currency '$defaultKey' is not enabled." }
            val type = DatabaseType.from(config.getString("storage.type"))
            val storage = loadStorageSettings(
                config = config,
                prefix = "storage",
                type = type,
                dataFolder = dataFolder,
                defaultSqliteFile = "ecolink.db"
            )
            val migrationTargetType = DatabaseType.from(
                config.getString("migration.storage-target.type", DatabaseType.POSTGRESQL.id)
            )
            return PluginSettings(
                serverId = config.getString("server.id", "server-1") ?: "server-1",
                workerThreads = max(2, config.getInt("async.worker-threads", 4)),
                defaultCurrencyKey = defaultKey,
                currencies = currencies,
                currencyCatalog = catalog,
                activeCurrencyKeys = activeKeys,
                cacheTtlMillis = config.getLong("economy.cache-ttl-millis", 2_000L).coerceAtLeast(0L),
                language = LanguageSettings(
                    locale = languageLocale,
                    fallbackLocale = config.getString("language.fallback-locale", "en_US") ?: "en_US",
                    directory = config.getString("language.directory", "lang") ?: "lang"
                ),
                feature = FeatureSettings(
                    topPageSize = max(5, config.getInt("feature.top-page-size", 10)),
                    ledgerPageSize = max(5, config.getInt("feature.ledger-page-size", 10))
                ),
                compatibility = CompatibilitySettings(
                    vault = VaultSettings(
                        enabled = vaultEnabled,
                        syncTimeoutMillis = config.getLong("compatibility.vault.sync-timeout-millis", 1_500L)
                            .coerceAtLeast(250L)
                    ),
                    placeholderApi = PlaceholderSettings(
                        enabled = config.getBoolean("compatibility.placeholderapi.enabled", true)
                    )
                ),
                redisSync = RedisSyncSettings(
                    enabled = config.getBoolean("sync.redis.enabled", false),
                    host = config.getString("sync.redis.host", "127.0.0.1") ?: "127.0.0.1",
                    port = config.getInt("sync.redis.port", 6379),
                    database = config.getInt("sync.redis.database", 0),
                    password = config.getString("sync.redis.password", "") ?: "",
                    channel = config.getString("sync.redis.channel", "ecolink:balance-sync")
                        ?: "ecolink:balance-sync",
                    timeoutMillis = config.getLong("sync.redis.timeout-millis", 2_000L).coerceAtLeast(250L)
                ),
                storage = storage,
                migration = MigrationSettings(
                    cmiDataFolder = config.getString("migration.cmi-directory", "plugins/CMI") ?: "plugins/CMI",
                    essentialsDataFolder = config.getString("migration.essentials-directory", "plugins/Essentials")
                        ?: "plugins/Essentials",
                    storageTarget = StorageMigrationTargetSettings(
                        enabled = config.getBoolean("migration.storage-target.enabled", false),
                        storage = loadStorageSettings(
                            config = config,
                            prefix = "migration.storage-target",
                            type = migrationTargetType,
                            dataFolder = dataFolder,
                            defaultSqliteFile = "migration-target.db"
                        )
                    )
                ),
                currencyManagement = CurrencyManagementSettings(
                    commandEnabled = currencyConfig.getBoolean("management.command-enabled", true),
                    allowCreate = currencyConfig.getBoolean("management.allow-create", true),
                    allowDelete = currencyConfig.getBoolean("management.allow-delete", true),
                    protectedKeys = currencyConfig.getStringList("management.protected")
                        .map { it.lowercase() }
                        .filter { catalog.containsKey(it) }
                        .toSet()
                ),
                shop = loadShop(shopConfig, catalog)
            )
        }

        private fun loadCurrencies(
            currencyConfig: FileConfiguration,
            mainConfig: FileConfiguration,
            legacyScale: Int,
            legacyStartingBalance: BigDecimal,
            locale: String
        ): Map<String, CurrencyDefinition> {
            val listSection = currencyConfig.getConfigurationSection("list")
            if (listSection == null || listSection.getKeys(false).isEmpty()) {
                return mapOf(
                    "coins" to CurrencyDefinition(
                        key = "coins",
                        displayName = localizedDefaultDisplayName("coins", locale),
                        symbol = mainConfig.getString("economy.currency-symbol", "$") ?: "$",
                        scale = legacyScale,
                        startingBalance = legacyStartingBalance.setScale(legacyScale, RoundingMode.HALF_UP),
                        transferable = true,
                        playerVisible = true,
                        leaderboardEnabled = true,
                        vaultPrimary = true
                    )
                )
            }

            return listSection.getKeys(false).associate { rawKey ->
                val key = rawKey.lowercase()
                val section = listSection.getConfigurationSection(rawKey)
                    ?: error("Currency section missing: $rawKey")
                key to loadCurrency(key, section, legacyScale, legacyStartingBalance, locale)
            }
        }

        private fun loadActiveCurrencyKeys(
            currencyConfig: FileConfiguration,
            catalog: Map<String, CurrencyDefinition>
        ): Set<String> {
            val configured = currencyConfig.getStringList("enabled")
                .map { it.lowercase() }
                .filter { catalog.containsKey(it) }
                .toSet()
            val keys = if (configured.isEmpty()) catalog.keys else configured
            require(keys.isNotEmpty()) { "At least one currency must be enabled." }
            return keys
        }

        private fun loadCurrency(
            key: String,
            section: ConfigurationSection,
            legacyScale: Int,
            legacyStartingBalance: BigDecimal,
            locale: String
        ): CurrencyDefinition {
            val scale = max(0, section.getInt("scale", legacyScale))
            val starting = BigDecimal(
                section.getString("starting-balance", legacyStartingBalance.toPlainString())
                    ?: legacyStartingBalance.toPlainString()
            ).setScale(scale, RoundingMode.HALF_UP)
            val rawDisplayName = section.getString("display-name")
            return CurrencyDefinition(
                key = key,
                displayName = resolveDisplayName(key, rawDisplayName, locale),
                symbol = section.getString("symbol", "$") ?: "$",
                scale = scale,
                startingBalance = starting,
                transferable = section.getBoolean("transferable", true),
                playerVisible = section.getBoolean("player-visible", true),
                leaderboardEnabled = section.getBoolean("leaderboard-enabled", true),
                vaultPrimary = section.getBoolean("vault-primary", false)
            )
        }

        private fun loadShop(
            shopConfig: FileConfiguration,
            catalog: Map<String, CurrencyDefinition>
        ): ShopSettings {
            val section = shopConfig.getConfigurationSection("products")
            if (section == null || section.getKeys(false).isEmpty()) {
                return ShopSettings(
                    enabled = shopConfig.getBoolean("enabled", false),
                    products = emptyMap()
                )
            }
            val products = section.getKeys(false)
                .mapNotNull { rawKey ->
                    val productSection = section.getConfigurationSection(rawKey) ?: return@mapNotNull null
                    if (!productSection.getBoolean("enabled", true)) {
                        return@mapNotNull null
                    }
                    val currencyKey = (productSection.getString("currency") ?: "coins")
                        .lowercase()
                    require(catalog.containsKey(currencyKey)) {
                        "Shop product '$rawKey' references undefined currency '$currencyKey'."
                    }
                    val price = BigDecimal(productSection.getString("price", "0") ?: "0")
                        .setScale(catalog.getValue(currencyKey).scale, RoundingMode.HALF_UP)
                    require(price.signum() > 0) { "Shop product '$rawKey' price must be greater than 0." }
                    val commands = productSection.getStringList("commands")
                        .map(String::trim)
                        .filter(String::isNotEmpty)
                    require(commands.isNotEmpty()) { "Shop product '$rawKey' must define at least one command." }
                    ShopProductDefinition(
                        key = rawKey.lowercase(),
                        displayName = productSection.getString("display-name", rawKey) ?: rawKey,
                        currencyKey = currencyKey,
                        price = price,
                        commands = commands
                    )
                }
                .associateBy { it.key }

            return ShopSettings(
                enabled = shopConfig.getBoolean("enabled", true),
                products = products
            )
        }

        private fun loadStorageSettings(
            config: FileConfiguration,
            prefix: String,
            type: DatabaseType,
            dataFolder: File?,
            defaultSqliteFile: String
        ): StorageSettings {
            val sqliteFileRaw = config.getString("$prefix.sqlite.file", defaultSqliteFile) ?: defaultSqliteFile
            return StorageSettings(
                type = type,
                host = config.getString("$prefix.host", "127.0.0.1") ?: "127.0.0.1",
                port = config.getInt("$prefix.port", type.defaultPort),
                database = config.getString("$prefix.database", "ecolink") ?: "ecolink",
                sqliteFile = resolveSqliteFile(sqliteFileRaw, dataFolder),
                schema = config.getString("$prefix.schema", "public") ?: "public",
                username = config.getString("$prefix.username", defaultUsername(type)) ?: defaultUsername(type),
                password = config.getString("$prefix.password", "change-me") ?: "change-me",
                tablePrefix = sanitizePrefix(config.getString("$prefix.table-prefix", "ecolink_") ?: "ecolink_"),
                maximumPoolSize = max(2, config.getInt("$prefix.pool.maximum-size", 8)),
                minimumIdle = max(1, config.getInt("$prefix.pool.minimum-idle", 2)),
                connectionTimeoutMillis = config.getLong("$prefix.pool.connection-timeout-millis", 10_000L)
                    .coerceAtLeast(1_000L)
            )
        }

        private fun defaultUsername(type: DatabaseType): String {
            return when (type) {
                DatabaseType.MYSQL -> "root"
                DatabaseType.POSTGRESQL -> "postgres"
                DatabaseType.SQLITE -> ""
            }
        }

        private fun resolveDisplayName(key: String, configured: String?, locale: String): String {
            val normalizedConfigured = configured?.trim().orEmpty()
            if (normalizedConfigured.isBlank()) {
                return localizedDefaultDisplayName(key, locale)
            }
            if (key == "coins" && normalizedConfigured == "Coins" && locale.startsWith("zh", ignoreCase = true)) {
                return "金币"
            }
            return normalizedConfigured
        }

        private fun localizedDefaultDisplayName(key: String, locale: String): String {
            val zh = locale.startsWith("zh", ignoreCase = true)
            return when (key) {
                "coins" -> if (zh) "金币" else "Coins"
                "gems" -> if (zh) "宝石" else "Gems"
                "tokens" -> if (zh) "代币" else "Tokens"
                else -> key.replaceFirstChar { it.uppercase() }
            }
        }

        private fun sanitizePrefix(value: String): String {
            val filtered = value.filter { it.isLetterOrDigit() || it == '_' }
            if (filtered.isBlank()) {
                return "ecolink_"
            }
            return if (filtered.endsWith("_")) filtered else "${filtered}_"
        }

        private fun resolveSqliteFile(value: String, dataFolder: File?): String {
            val candidate = File(value)
            if (candidate.isAbsolute) {
                return candidate.absolutePath
            }
            return File(dataFolder ?: File("."), value).absolutePath
        }
    }
}

data class CurrencyDefinition(
    val key: String,
    val displayName: String,
    val symbol: String,
    val scale: Int,
    val startingBalance: BigDecimal,
    val transferable: Boolean,
    val playerVisible: Boolean,
    val leaderboardEnabled: Boolean,
    val vaultPrimary: Boolean
)

data class StorageSettings(
    val type: DatabaseType,
    val host: String,
    val port: Int,
    val database: String,
    val sqliteFile: String,
    val schema: String,
    val username: String,
    val password: String,
    val tablePrefix: String,
    val maximumPoolSize: Int,
    val minimumIdle: Int,
    val connectionTimeoutMillis: Long
) {
    fun sameEndpointAs(other: StorageSettings): Boolean {
        if (type != other.type) {
            return false
        }
        return when (type) {
            DatabaseType.SQLITE -> File(sqliteFile).absoluteFile == File(other.sqliteFile).absoluteFile
            DatabaseType.POSTGRESQL -> {
                host.equals(other.host, ignoreCase = true) &&
                    port == other.port &&
                    database.equals(other.database, ignoreCase = true) &&
                    schema.equals(other.schema, ignoreCase = true) &&
                    tablePrefix.equals(other.tablePrefix, ignoreCase = true)
            }

            DatabaseType.MYSQL -> {
                host.equals(other.host, ignoreCase = true) &&
                    port == other.port &&
                    database.equals(other.database, ignoreCase = true) &&
                    tablePrefix.equals(other.tablePrefix, ignoreCase = true)
            }
        }
    }

    fun describe(): String {
        return when (type) {
            DatabaseType.SQLITE -> "${type.id}:${File(sqliteFile).name}"
            DatabaseType.POSTGRESQL -> "${type.id}:$host:$port/$database@$schema"
            DatabaseType.MYSQL -> "${type.id}:$host:$port/$database"
        }
    }
}

data class MigrationSettings(
    val cmiDataFolder: String,
    val essentialsDataFolder: String,
    val storageTarget: StorageMigrationTargetSettings
)

data class StorageMigrationTargetSettings(
    val enabled: Boolean,
    val storage: StorageSettings
) {
    fun requireRemoteStorage(): StorageSettings {
        require(enabled) { "Storage migration target is disabled in config." }
        require(storage.type != DatabaseType.SQLITE) {
            "Storage migration target must be PostgreSQL or MySQL."
        }
        return storage
    }
}

data class LanguageSettings(
    val locale: String,
    val fallbackLocale: String,
    val directory: String
)

data class FeatureSettings(
    val topPageSize: Int,
    val ledgerPageSize: Int
)

data class CompatibilitySettings(
    val vault: VaultSettings,
    val placeholderApi: PlaceholderSettings
)

data class VaultSettings(
    val enabled: Boolean,
    val syncTimeoutMillis: Long
)

data class PlaceholderSettings(
    val enabled: Boolean
)

data class RedisSyncSettings(
    val enabled: Boolean,
    val host: String,
    val port: Int,
    val database: Int,
    val password: String,
    val channel: String,
    val timeoutMillis: Long
)

data class CurrencyManagementSettings(
    val commandEnabled: Boolean,
    val allowCreate: Boolean,
    val allowDelete: Boolean,
    val protectedKeys: Set<String>
) {
    fun isProtected(currencyKey: String, defaultCurrencyKey: String): Boolean {
        val normalized = currencyKey.lowercase()
        return normalized == defaultCurrencyKey.lowercase() || protectedKeys.contains(normalized)
    }
}

data class ShopSettings(
    val enabled: Boolean,
    val products: Map<String, ShopProductDefinition>
) {
    fun findProduct(productKey: String?): ShopProductDefinition? {
        if (productKey.isNullOrBlank()) {
            return null
        }
        return products[productKey.lowercase()]
    }

    fun listProducts(): List<ShopProductDefinition> {
        return products.values.sortedBy { it.key }
    }
}

data class ShopProductDefinition(
    val key: String,
    val displayName: String,
    val currencyKey: String,
    val price: BigDecimal,
    val commands: List<String>
)
