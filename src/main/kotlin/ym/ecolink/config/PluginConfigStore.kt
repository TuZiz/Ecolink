package ym.ecolink.config

import org.bukkit.configuration.ConfigurationSection
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.plugin.java.JavaPlugin
import java.io.File
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

class PluginConfigStore(
    private val plugin: JavaPlugin
) {

    private val lock = ReentrantLock()
    private val configFile: File
        get() = plugin.dataFolder.resolve("config.yml")
    private val currenciesFile: File
        get() = plugin.dataFolder.resolve("currencies.yml")
    private val shopFile: File
        get() = plugin.dataFolder.resolve("shop.yml")

    fun loadSettings(): PluginSettings = lock.withLock {
        val config = YamlConfiguration.loadConfiguration(configFile)
        PluginSettings.load(config, loadCurrencyConfiguration(config), loadShopConfiguration(config), plugin.dataFolder)
    }

    fun updateEnabledCurrencies(enabled: Collection<String>): PluginSettings = lock.withLock {
        val config = YamlConfiguration.loadConfiguration(configFile)
        val currencies = loadCurrencyConfiguration(config)
        currencies.set(
            "enabled",
            enabled.map { it.lowercase() }
                .distinct()
                .sorted()
        )
        currencies.save(currenciesFile)
        PluginSettings.load(config, currencies, loadShopConfiguration(config), plugin.dataFolder)
    }

    private fun loadCurrencyConfiguration(mainConfig: YamlConfiguration): YamlConfiguration {
        if (!currenciesFile.exists()) {
            val legacySection = mainConfig.getConfigurationSection("currencies")
            if (legacySection != null) {
                migrateLegacyCurrencySection(legacySection)
            } else {
                saveDefaultCurrencyConfiguration()
            }
        }
        return YamlConfiguration.loadConfiguration(currenciesFile)
    }

    private fun saveDefaultCurrencyConfiguration() {
        plugin.getResource("currencies.yml")?.use { input ->
            plugin.dataFolder.mkdirs()
            currenciesFile.outputStream().use { output ->
                input.copyTo(output)
            }
            return
        }

        plugin.dataFolder.mkdirs()
        YamlConfiguration().apply {
            set("default-key", "coins")
            set("enabled", listOf("coins", "gems"))
            set("management.command-enabled", true)
            set("management.allow-create", true)
            set("management.allow-delete", true)
            set("management.protected", listOf("coins"))
            set("list.coins.display-name", "金币")
            set("list.coins.symbol", "$")
            set("list.coins.scale", 2)
            set("list.coins.starting-balance", "0.00")
            set("list.coins.transferable", true)
            set("list.coins.player-visible", true)
            set("list.coins.leaderboard-enabled", true)
            set("list.coins.vault-primary", true)
            set("list.gems.display-name", "宝石")
            set("list.gems.symbol", "G")
            set("list.gems.scale", 0)
            set("list.gems.starting-balance", "0")
            set("list.gems.transferable", false)
            set("list.gems.player-visible", true)
            set("list.gems.leaderboard-enabled", false)
            set("list.gems.vault-primary", false)
            set("list.tokens.display-name", "Tokens")
            set("list.tokens.symbol", "T")
            set("list.tokens.scale", 0)
            set("list.tokens.starting-balance", "0")
            set("list.tokens.transferable", true)
            set("list.tokens.player-visible", true)
            set("list.tokens.leaderboard-enabled", true)
            set("list.tokens.vault-primary", false)
            save(currenciesFile)
        }
    }

    private fun migrateLegacyCurrencySection(legacySection: ConfigurationSection) {
        plugin.dataFolder.mkdirs()
        val yaml = YamlConfiguration()
        legacySection.getValues(true).forEach { (path, value) ->
            if (value !is ConfigurationSection) {
                yaml.set(path, value)
            }
        }
        yaml.save(currenciesFile)
    }

    private fun loadShopConfiguration(mainConfig: YamlConfiguration): YamlConfiguration {
        if (!shopFile.exists()) {
            val legacySection = mainConfig.getConfigurationSection("shop")
            if (legacySection != null) {
                migrateLegacyShopSection(legacySection)
            } else {
                saveDefaultShopConfiguration()
            }
        }
        return YamlConfiguration.loadConfiguration(shopFile)
    }

    private fun saveDefaultShopConfiguration() {
        plugin.getResource("shop.yml")?.use { input ->
            plugin.dataFolder.mkdirs()
            shopFile.outputStream().use { output ->
                input.copyTo(output)
            }
            return
        }

        plugin.dataFolder.mkdirs()
        YamlConfiguration().apply {
            set("enabled", false)
            set("products.vip_week.enabled", true)
            set("products.vip_week.display-name", "VIP 7 Days")
            set("products.vip_week.currency", "coins")
            set("products.vip_week.price", "5000.00")
            set("products.vip_week.commands", listOf("lp user <player> parent addtemp vip 7d"))
            set("products.gem_pack.enabled", true)
            set("products.gem_pack.display-name", "Gem Pack x100")
            set("products.gem_pack.currency", "coins")
            set("products.gem_pack.price", "1200.00")
            set("products.gem_pack.commands", listOf("el give <player> gems 100"))
            save(shopFile)
        }
    }

    private fun migrateLegacyShopSection(legacySection: ConfigurationSection) {
        plugin.dataFolder.mkdirs()
        val yaml = YamlConfiguration()
        yaml.set("enabled", legacySection.getBoolean("enabled", false))
        val products = legacySection.getConfigurationSection("products")
        if (products != null) {
            products.getValues(true).forEach { (path, value) ->
                if (value !is ConfigurationSection) {
                    yaml.set("products.$path", value)
                }
            }
        }
        yaml.save(shopFile)
    }
}
