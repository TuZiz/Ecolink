package ym.ecolink.shop

import org.bukkit.entity.Player
import org.bukkit.plugin.java.JavaPlugin
import ym.ecolink.config.CurrencyDefinition
import ym.ecolink.config.PluginSettings
import ym.ecolink.config.ShopProductDefinition
import ym.ecolink.economy.AccountIdentity
import ym.ecolink.economy.EconomyService
import ym.ecolink.economy.ReasonTags
import ym.ecolink.platform.ServerTaskDispatcher
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ConcurrentHashMap

class ShopService(
    private val plugin: JavaPlugin,
    private val settings: PluginSettings,
    private val economyService: EconomyService,
    private val dispatcher: ServerTaskDispatcher
) {

    private val purchasingPlayers = ConcurrentHashMap.newKeySet<UUID>()

    fun purchase(player: Player, productKey: String): CompletableFuture<ShopPurchaseReceipt> {
        if (!settings.shop.enabled) {
            return failedFuture(ShopDisabledException())
        }
        val product = settings.shop.findProduct(productKey)
            ?: return failedFuture(UnknownShopProductException(productKey))
        val currency = settings.findCurrency(product.currencyKey)
            ?: return failedFuture(ShopProductCurrencyDisabledException(product.currencyKey))
        if (!purchasingPlayers.add(player.uniqueId)) {
            return failedFuture(ShopBusyException())
        }

        val identity = AccountIdentity(player.uniqueId, player.name)
        return economyService.takeBalance(
            target = identity,
            currencyKey = currency.key,
            amount = product.price,
            actor = player.name,
            reason = ReasonTags.shopBuy(product.key)
        ).thenCompose { record ->
            deliverProductAsync(player, product, currency)
                .thenApply {
                    ShopPurchaseReceipt(
                        product = product,
                        currencyKey = currency.key,
                        amount = product.price,
                        remainingBalance = record.balance
                    )
                }
                .handle { receipt, deliveryError ->
                    if (deliveryError == null) {
                        CompletableFuture.completedFuture(receipt)
                    } else {
                        refundPurchase(identity, currency, product, deliveryError)
                    }
                }
                .thenCompose { it }
        }.whenComplete { _, _ ->
            purchasingPlayers.remove(player.uniqueId)
        }
    }

    private fun deliverProductAsync(
        player: Player,
        product: ShopProductDefinition,
        currency: CurrencyDefinition
    ): CompletableFuture<Unit> {
        val future = CompletableFuture<Unit>()
        dispatcher.runGlobal {
            try {
                deliverProduct(player, product, currency)
                future.complete(Unit)
            } catch (error: Throwable) {
                future.completeExceptionally(error)
            }
        }
        return future
    }

    private fun refundPurchase(
        identity: AccountIdentity,
        currency: CurrencyDefinition,
        product: ShopProductDefinition,
        deliveryError: Throwable
    ): CompletableFuture<ShopPurchaseReceipt> {
        val cause = unwrap(deliveryError)
        return economyService.addBalance(
            target = identity,
            currencyKey = currency.key,
            amount = product.price,
            actor = plugin.name,
            reason = ReasonTags.shopRefund(product.key)
        ).handle { _, refundError ->
            if (refundError != null) {
                cause.addSuppressed(unwrap(refundError))
            }
            throw CompletionException(cause)
        }
    }

    private fun deliverProduct(
        player: Player,
        product: ShopProductDefinition,
        currency: CurrencyDefinition
    ) {
        product.commands.forEach { command ->
            val rendered = command
                .replace("<player>", player.name, ignoreCase = false)
                .replace("<player_uuid>", player.uniqueId.toString(), ignoreCase = false)
                .replace("<product>", product.key, ignoreCase = false)
                .replace("<product_display>", product.displayName, ignoreCase = false)
                .replace("<currency>", currency.key, ignoreCase = false)
                .replace("<currency_display>", currency.displayName, ignoreCase = false)
                .replace("<price>", settings.format(currency.key, product.price), ignoreCase = false)
                .replace("<price_plain>", product.price.toPlainString(), ignoreCase = false)
                .trim()
                .removePrefix("/")
            val executed = plugin.server.dispatchCommand(plugin.server.consoleSender, rendered)
            if (!executed) {
                throw ShopDispatchException("Failed to dispatch shop command for product ${product.key}: $rendered")
            }
        }
    }

    private fun <T> failedFuture(error: Throwable): CompletableFuture<T> {
        val future = CompletableFuture<T>()
        future.completeExceptionally(error)
        return future
    }

    private fun unwrap(error: Throwable): Throwable {
        return error.cause ?: error
    }
}
