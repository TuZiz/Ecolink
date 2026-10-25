@file:Suppress("OVERRIDE_DEPRECATION")

package ym.ecolink.hook.vault

import net.milkbowl.vault.economy.AbstractEconomy
import net.milkbowl.vault.economy.EconomyResponse
import org.bukkit.Bukkit
import org.bukkit.OfflinePlayer
import ym.ecolink.Ecolink
import ym.ecolink.config.CurrencyDefinition
import ym.ecolink.config.PluginSettings
import ym.ecolink.economy.AccountIdentity
import ym.ecolink.economy.EconomyService
import ym.ecolink.economy.ReasonTags
import java.math.BigDecimal
import java.util.concurrent.TimeUnit

class EcolinkVaultEconomy(
    private val plugin: Ecolink
) : AbstractEconomy() {

    override fun isEnabled(): Boolean = plugin.isEnabled

    override fun getName(): String = "Ecolink"

    override fun hasBankSupport(): Boolean = false

    override fun fractionalDigits(): Int = state().currency.scale

    override fun format(amount: Double): String {
        val state = state()
        return state.settings.format(state.currency.key, BigDecimal.valueOf(amount))
    }

    override fun currencyNamePlural(): String = state().currency.displayName

    override fun currencyNameSingular(): String = state().currency.displayName

    override fun hasAccount(playerName: String): Boolean {
        val state = state()
        return resolve(playerName, state) != null
    }

    override fun hasAccount(player: OfflinePlayer): Boolean {
        val state = state()
        return resolve(player, state) != null
    }

    override fun hasAccount(playerName: String, worldName: String): Boolean = hasAccount(playerName)

    override fun hasAccount(player: OfflinePlayer, worldName: String): Boolean = hasAccount(player)

    override fun getBalance(playerName: String): Double {
        val state = state()
        return resolve(playerName, state)?.let { balance(it, state) } ?: state.currency.startingBalance.toDouble()
    }

    override fun getBalance(player: OfflinePlayer): Double {
        val state = state()
        return resolve(player, state)?.let { balance(it, state) } ?: state.currency.startingBalance.toDouble()
    }

    override fun getBalance(playerName: String, world: String): Double = getBalance(playerName)

    override fun getBalance(player: OfflinePlayer, world: String): Double = getBalance(player)

    override fun has(playerName: String, amount: Double): Boolean = getBalance(playerName) >= amount

    override fun has(player: OfflinePlayer, amount: Double): Boolean = getBalance(player) >= amount

    override fun has(playerName: String, worldName: String, amount: Double): Boolean = has(playerName, amount)

    override fun has(player: OfflinePlayer, worldName: String, amount: Double): Boolean = has(player, amount)

    override fun withdrawPlayer(playerName: String, amount: Double): EconomyResponse {
        val state = state()
        val identity = resolve(playerName, state)
            ?: return failure(amount, "Account not found: $playerName")
        return runMutation(identity, BigDecimal.valueOf(amount), deposit = false, state = state)
    }

    override fun withdrawPlayer(player: OfflinePlayer, amount: Double): EconomyResponse {
        val state = state()
        val identity = resolve(player, state)
            ?: return failure(amount, "Account not found: ${player.name ?: player.uniqueId}")
        return runMutation(identity, BigDecimal.valueOf(amount), deposit = false, state = state)
    }

    override fun withdrawPlayer(playerName: String, worldName: String, amount: Double): EconomyResponse = withdrawPlayer(playerName, amount)

    override fun withdrawPlayer(player: OfflinePlayer, worldName: String, amount: Double): EconomyResponse = withdrawPlayer(player, amount)

    override fun depositPlayer(playerName: String, amount: Double): EconomyResponse {
        val state = state()
        val identity = resolveOrCreate(playerName, state)
            ?: return failure(amount, "Account not found: $playerName")
        return runMutation(identity, BigDecimal.valueOf(amount), deposit = true, state = state)
    }

    override fun depositPlayer(player: OfflinePlayer, amount: Double): EconomyResponse {
        val state = state()
        val identity = resolveOrCreate(player, state)
            ?: return failure(amount, "Account not found: ${player.name ?: player.uniqueId}")
        return runMutation(identity, BigDecimal.valueOf(amount), deposit = true, state = state)
    }

    override fun depositPlayer(playerName: String, worldName: String, amount: Double): EconomyResponse = depositPlayer(playerName, amount)

    override fun depositPlayer(player: OfflinePlayer, worldName: String, amount: Double): EconomyResponse = depositPlayer(player, amount)

    override fun createPlayerAccount(playerName: String): Boolean {
        val state = state()
        val identity = resolveOrCreate(playerName, state) ?: return false
        val economyService = state.economyService ?: return false
        return runCatching { economyService.awaitAccount(identity, state.currency.key) }.isSuccess
    }

    override fun createPlayerAccount(player: OfflinePlayer): Boolean {
        val state = state()
        val identity = resolveOrCreate(player, state) ?: return false
        val economyService = state.economyService ?: return false
        return runCatching { economyService.awaitAccount(identity, state.currency.key) }.isSuccess
    }

    override fun createPlayerAccount(playerName: String, worldName: String): Boolean = createPlayerAccount(playerName)

    override fun createPlayerAccount(player: OfflinePlayer, worldName: String): Boolean = createPlayerAccount(player)

    override fun createBank(name: String, player: String): EconomyResponse = notImplemented(name)

    override fun createBank(name: String, player: OfflinePlayer): EconomyResponse = notImplemented(name)

    override fun deleteBank(name: String): EconomyResponse = notImplemented(name)

    override fun bankBalance(name: String): EconomyResponse = notImplemented(name)

    override fun bankHas(name: String, amount: Double): EconomyResponse = notImplemented(name)

    override fun bankWithdraw(name: String, amount: Double): EconomyResponse = notImplemented(name)

    override fun bankDeposit(name: String, amount: Double): EconomyResponse = notImplemented(name)

    override fun isBankOwner(name: String, playerName: String): EconomyResponse = notImplemented(name)

    override fun isBankOwner(name: String, player: OfflinePlayer): EconomyResponse = notImplemented(name)

    override fun isBankMember(name: String, playerName: String): EconomyResponse = notImplemented(name)

    override fun isBankMember(name: String, player: OfflinePlayer): EconomyResponse = notImplemented(name)

    override fun getBanks(): MutableList<String> = mutableListOf()

    private fun state(): VaultEconomyState {
        val settings = plugin.activeSettings()
        val runtime = plugin.runtimeOrNull()
        val activeSettings = runtime?.settings ?: settings
        return VaultEconomyState(
            settings = activeSettings,
            currency = activeSettings.vaultCurrency(),
            economyService = runtime?.economyService
        )
    }

    private fun resolve(playerName: String, state: VaultEconomyState): AccountIdentity? {
        Bukkit.getPlayerExact(playerName)?.let { online ->
            return AccountIdentity(online.uniqueId, online.name)
        }
        val economyService = state.economyService ?: return null
        return runCatching { economyService.awaitIdentity(playerName) }.getOrNull()
    }

    private fun resolve(player: OfflinePlayer, state: VaultEconomyState): AccountIdentity? {
        player.name?.let { return AccountIdentity(player.uniqueId, it) }
        val economyService = state.economyService ?: return null
        return runCatching { economyService.awaitIdentity(player.uniqueId.toString()) }.getOrNull()
    }

    private fun resolveOrCreate(playerName: String, state: VaultEconomyState): AccountIdentity? {
        return resolve(playerName, state) ?: Bukkit.getPlayerExact(playerName)?.let { AccountIdentity(it.uniqueId, it.name) }
    }

    private fun resolveOrCreate(player: OfflinePlayer, state: VaultEconomyState): AccountIdentity? {
        return resolve(player, state) ?: player.name?.let { AccountIdentity(player.uniqueId, it) }
    }

    private fun balance(identity: AccountIdentity, state: VaultEconomyState): Double {
        val economyService = state.economyService ?: return state.currency.startingBalance.toDouble()
        return runCatching {
            economyService.awaitAccount(identity, state.currency.key).balance.toDouble()
        }.getOrElse { state.currency.startingBalance.toDouble() }
    }

    private fun runMutation(
        identity: AccountIdentity,
        amount: BigDecimal,
        deposit: Boolean,
        state: VaultEconomyState
    ): EconomyResponse {
        val economyService = state.economyService
            ?: return failure(amount.toDouble(), "Ecolink economy runtime is still starting.")
        return try {
            val future = if (deposit) {
                economyService.addBalance(identity, state.currency.key, amount, "Vault", ReasonTags.VAULT_DEPOSIT)
            } else {
                economyService.takeBalance(identity, state.currency.key, amount, "Vault", ReasonTags.VAULT_WITHDRAW)
            }
            val record = future.get(state.settings.compatibility.vault.syncTimeoutMillis, TimeUnit.MILLISECONDS)
            EconomyResponse(amount.toDouble(), record.balance.toDouble(), EconomyResponse.ResponseType.SUCCESS, null)
        } catch (error: Throwable) {
            failure(amount.toDouble(), error.cause?.message ?: error.message ?: error.javaClass.simpleName)
        }
    }

    private fun failure(amount: Double, message: String): EconomyResponse {
        return EconomyResponse(amount, 0.0, EconomyResponse.ResponseType.FAILURE, message)
    }

    private fun notImplemented(name: String): EconomyResponse {
        return EconomyResponse(0.0, 0.0, EconomyResponse.ResponseType.NOT_IMPLEMENTED, "Bank API is not supported: $name")
    }
}

private data class VaultEconomyState(
    val settings: PluginSettings,
    val currency: CurrencyDefinition,
    val economyService: EconomyService?
)
