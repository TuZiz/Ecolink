package ym.ecolink.api

import ym.ecolink.config.PluginSettings
import ym.ecolink.economy.EconomyService
import java.math.BigDecimal
import java.util.UUID
import java.util.concurrent.CompletableFuture

/** Async account snapshot; both amounts use the same captured Vault currency and plain formatting. */
class VaultBalanceSummary(
    private val settings: PluginSettings,
    private val economy: EconomyService,
    private val valid: () -> Boolean
) {
    fun read(player: UUID, income: BigDecimal): CompletableFuture<Map<String, String>> {
        check(valid()) { "Ecolink runtime unavailable for balance summary" }
        val currency = settings.vaultCurrency()
        return economy.resolveIdentity(player.toString()).thenCompose { identity ->
            check(valid()) { "Ecolink runtime changed before balance read" }
            check(identity != null) { "Ecolink account unavailable: $player" }
            economy.getBalance(identity, currency.key)
        }.thenApply { account ->
            check(valid()) { "Ecolink runtime changed during balance read" }
            java.util.Map.of(
                "amount", settings.format(currency.key, income),
                "balance", settings.format(currency.key, account.balance)
            )
        }
    }
}
