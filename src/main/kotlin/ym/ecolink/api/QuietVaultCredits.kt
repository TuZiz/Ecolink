package ym.ecolink.api

import ym.ecolink.Ecolink
import ym.ecolink.economy.AccountIdentity
import java.math.BigDecimal
import java.util.UUID
import java.util.concurrent.CompletableFuture

/** Async durable credits using the same currency/account/ledger as the Vault provider. No Bukkit access on workers. */
class QuietVaultCredits(private val plugin: Ecolink) {
    fun credit(request: UUID, player: UUID, username: String?, amount: BigDecimal): CompletableFuture<BigDecimal> {
        val runtime = plugin.runtimeOrNull()
        if (!plugin.isEnabled || runtime == null || !runtime.settings.compatibility.vault.enabled) {
            return CompletableFuture.failedFuture(IllegalStateException("Ecolink Vault runtime unavailable"))
        }
        val currency = runtime.settings.vaultCurrency()
        require(amount.signum() > 0 && runtime.settings.normalize(currency.key, amount).compareTo(amount) == 0) {
            "Invalid exact Vault credit: currency=${currency.key}, amount=$amount"
        }
        val economy = runtime.economyService
        return economy.resolveIdentity(player.toString()).thenCompose { existing ->
            // A reload/disable must not start a mutation against a retired runtime.
            check(plugin.isEnabled && plugin.runtimeOrNull() === runtime) { "Ecolink runtime changed before quiet credit" }
            val identity = existing ?: AccountIdentity(player, username?.takeIf { it.isNotBlank() } ?: player.toString())
            economy.rechargeQuiet(identity, currency.key, "quiet-vault:$request", amount, "Genlite", "auto-sale:$request")
        }.thenApply { receipt ->
            check(receipt.amount.compareTo(amount) == 0) { "Quiet credit receipt amount mismatch: $request" }
            receipt.amount
        }
    }
}
