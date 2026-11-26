package ym.ecolink.economy

import org.bukkit.Bukkit
import ym.ecolink.Ecolink
import ym.ecolink.config.PluginSettings
import ym.ecolink.i18n.ph
import java.util.logging.Level

/** Dispatches committed local balance changes to the affected online player's scheduler. */
class BalanceNotifier(
    private val plugin: Ecolink,
    private val settings: PluginSettings,
    private val economy: EconomyService
) {
    fun notify(change: BalanceChange) {
        val record = change.record
        // A failed notification must never turn an already committed payment into a failed transaction.
        safely(record) {
            if (!isCurrent()) return@safely
            plugin.dispatcher.runGlobal {
                safely(record) global@{
                    if (!isCurrent()) return@global
                    val player = Bukkit.getPlayer(record.uuid) ?: return@global
                    plugin.dispatcher.runOnPlayer(player) {
                        safely(record) player@{
                            if (!isCurrent() || !player.isOnline) return@player
                            plugin.messages.send(
                                player,
                                if (change.delta.signum() > 0) "messages.balance.increased" else "messages.balance.decreased",
                                ph("amount", settings.format(record.currencyKey, change.delta.abs())),
                                ph("currency", settings.requireCurrency(record.currencyKey).displayName),
                                ph("balance", settings.format(record.currencyKey, record.balance))
                            )
                        }
                    }
                }
            }
        }
    }

    private fun isCurrent(): Boolean =
        plugin.isEnabled && plugin.runtimeOrNull()?.economyService === economy

    private inline fun safely(record: AccountRecord, action: () -> Unit) {
        try {
            action()
        } catch (error: Exception) {
            plugin.logger.log(
                Level.WARNING,
                "Balance notification failed: player=${record.uuid}, currency=${record.currencyKey}, version=${record.version}",
                error
            )
        }
    }
}
