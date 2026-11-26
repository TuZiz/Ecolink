package ym.ecolink.economy

import org.bukkit.configuration.file.YamlConfiguration
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.Mockito
import ym.ecolink.config.PluginSettings
import ym.ecolink.api.VaultBalanceSummary
import ym.ecolink.platform.ServerTaskDispatcher
import ym.ecolink.storage.EcolinkDataSourceFactory
import ym.ecolink.storage.JdbcEconomyRepository
import java.io.File
import java.math.BigDecimal
import java.util.UUID
import java.util.concurrent.*

class QuietCreditTest {
    @TempDir lateinit var directory: File

    @Test fun `quiet and ordinary operations keep ledger and sync while only ordinary operations notify`() {
        fun yaml(name: String) = YamlConfiguration.loadConfiguration(File("src/main/resources/$name"))
        val config = yaml("config.yml").apply { set("storage.type", "sqlite"); set("storage.sqlite.file", File(directory,"test.db").path) }
        val settings = PluginSettings.load(config, yaml("currencies.yml"), yaml("shop.yml"), directory)
        val workers = Executors.newSingleThreadExecutor()
        try {
            val dispatcher = Mockito.mock(ServerTaskDispatcher::class.java, org.mockito.stubbing.Answer { call ->
                if (call.method.name == "supplyAsync") {
                    @Suppress("UNCHECKED_CAST") val block = call.arguments[0] as () -> Any?
                    CompletableFuture.supplyAsync(block, workers)
                } else null
            })
            EcolinkDataSourceFactory.create(settings.storage).use { source ->
                val repository = JdbcEconomyRepository(source,"quiet_test_",settings).also { it.initialize() }
                val service = EconomyService(settings, repository, dispatcher)
                val notifications = CopyOnWriteArrayList<BalanceChange>()
                val sync = CopyOnWriteArrayList<BalanceSyncRecord>()
                service.setBalanceNotification { notifications.add(it) }
                service.setMutationListener { sync.add(it) }
                val player = AccountIdentity(UUID.randomUUID(),"QuietTester")
                val request = "quiet-vault:${UUID.randomUUID()}"
                // Enqueue before awaiting: no player-wide or global muting may affect the normal mutation.
                val quiet = service.rechargeQuiet(player,"coins",request,BigDecimal("1.25"),"Genlite","auto-sale")
                val normal = service.addBalance(player,"coins",BigDecimal("2.50"),"Vault","ordinary")
                quiet.get(5,TimeUnit.SECONDS); normal.get(5,TimeUnit.SECONDS)
                val duplicate = service.rechargeQuiet(player,"coins",request,BigDecimal("1.25"),"Genlite","auto-sale").get(5,TimeUnit.SECONDS)
                assertTrue(duplicate.duplicate)
                assertEquals(1,notifications.size);assertEquals(0,notifications.single().delta.compareTo(BigDecimal("2.50")))
                assertEquals(2,sync.size)
                val record = repository.getOrCreate(player,"coins",BigDecimal.ZERO,settings.serverId)
                assertEquals(0,record.balance.compareTo(BigDecimal("3.75")))
                assertEquals(0,service.getBalance(player,"coins").get(5,TimeUnit.SECONDS).balance.compareTo(BigDecimal("3.75")))
                assertEquals(2,repository.findLedgerEntries(player.uuid,"coins",20,0).size)
                assertThrows(ExecutionException::class.java) {
                    service.rechargeQuiet(player,"coins",request,BigDecimal("9.00"),"Genlite","collision").get(5,TimeUnit.SECONDS)
                }
                service.recharge(player,"coins","normal:${UUID.randomUUID()}",BigDecimal.ONE,"Test","normal recharge").get(5,TimeUnit.SECONDS)
                assertEquals(2,notifications.size);assertEquals(3,sync.size)
                service.takeBalance(player,"coins",BigDecimal("0.25"),"Shop","spending after production").get(5,TimeUnit.SECONDS)
                val noticesBeforeRead = notifications.size
                val syncBeforeRead = sync.size
                val valid = java.util.concurrent.atomic.AtomicBoolean(true)
                val reader = VaultBalanceSummary(settings, service) { valid.get() }
                val summary = reader.read(player.uuid,BigDecimal("1.40")).get(5,TimeUnit.SECONDS)
                assertEquals("$1.40",summary["amount"])
                assertEquals("$4.50",summary["balance"],"current balance includes ordinary credits and spending, not only auto-sale")
                assertEquals(noticesBeforeRead,notifications.size);assertEquals(syncBeforeRead,sync.size)
                assertThrows(ExecutionException::class.java) { reader.read(UUID.randomUUID(),BigDecimal.ONE).get(5,TimeUnit.SECONDS) }
                val gate = CountDownLatch(1)
                val entered = CountDownLatch(1)
                workers.execute { entered.countDown(); gate.await(5,TimeUnit.SECONDS) }
                assertTrue(entered.await(5,TimeUnit.SECONDS))
                val late = reader.read(player.uuid,BigDecimal.ONE)
                valid.set(false);gate.countDown()
                assertThrows(ExecutionException::class.java) {late.get(5,TimeUnit.SECONDS)}
            }
        } finally {workers.shutdownNow()}
    }
}
