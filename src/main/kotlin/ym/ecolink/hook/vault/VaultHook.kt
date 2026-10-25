package ym.ecolink.hook.vault

import net.milkbowl.vault.economy.Economy
import org.bukkit.Bukkit
import org.bukkit.plugin.ServicePriority
import ym.ecolink.Ecolink

class VaultHook(
    private val plugin: Ecolink
) : AutoCloseable {

    private var provider: Economy? = null

    fun register(): Boolean {
        if (provider != null) {
            return true
        }
        if (Bukkit.getPluginManager().getPlugin("Vault") == null) {
            return false
        }
        val economy = EcolinkVaultEconomy(plugin)
        Bukkit.getServicesManager().register(Economy::class.java, economy, plugin, ServicePriority.Normal)
        provider = economy
        return true
    }

    override fun close() {
        provider?.let { Bukkit.getServicesManager().unregister(Economy::class.java, it) }
        provider = null
    }
}
