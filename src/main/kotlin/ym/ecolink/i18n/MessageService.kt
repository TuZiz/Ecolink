package ym.ecolink.i18n

import net.kyori.adventure.platform.bukkit.BukkitAudiences
import net.kyori.adventure.audience.Audience
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver
import org.bukkit.command.CommandSender
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.plugin.java.JavaPlugin
import ym.ecolink.config.LanguageSettings
import java.io.File
import java.util.concurrent.ConcurrentHashMap

class MessageService(
    private val plugin: JavaPlugin,
    initialSettings: LanguageSettings
) : AutoCloseable {

    private val miniMessage: MiniMessage = MiniMessage.miniMessage()
    private val audiences: BukkitAudiences = BukkitAudiences.create(plugin)
    private val missingKeys = ConcurrentHashMap.newKeySet<String>()
    @Volatile
    private var settings: LanguageSettings = initialSettings

    @Volatile
    private var bundle: MessageBundle? = null

    fun initialize() {
        reload(settings)
    }

    @Synchronized
    fun reload(settings: LanguageSettings) {
        this.settings = settings
        val languageDir = plugin.dataFolder.resolve(settings.directory).apply { mkdirs() }
        saveBundledLanguage(languageDir, "en_US")
        saveBundledLanguage(languageDir, "zh_CN")

        val fallbackConfig = findLanguageFile(languageDir, settings.fallbackLocale)?.let(::loadConfig)
        val bundledFallbackConfig = loadBundledConfig(settings.fallbackLocale)
        val activeConfig = findLanguageFile(languageDir, settings.locale)?.let(::loadConfig)
        val bundledActiveConfig = loadBundledConfig(settings.locale)
        val usesFallbackLocale = settings.locale.equals(settings.fallbackLocale, ignoreCase = true)
        val hasAnyConfig = listOf(activeConfig, bundledActiveConfig, fallbackConfig, bundledFallbackConfig).any { it != null }
        require(hasAnyConfig) { "No language bundle could be loaded for locale '${settings.locale}'." }
        missingKeys.clear()
        val nextBundle = MessageBundle(
            activeConfig = activeConfig,
            bundledActiveConfig = bundledActiveConfig,
            fallbackConfig = if (usesFallbackLocale) null else fallbackConfig,
            bundledFallbackConfig = if (usesFallbackLocale) null else bundledFallbackConfig,
            activeLocale = settings.locale,
            prefixComponent = Component.empty()
        )
        val prefixComponent = miniMessage.deserialize(resolveString(nextBundle, "prefix", resolvePrefix = false))
        bundle = nextBundle.copy(prefixComponent = prefixComponent)
    }

    fun send(sender: CommandSender, path: String, vararg placeholders: MessagePlaceholder) {
        val message = render(path, *placeholders)
        // Paper senders expose Adventure directly; avoid legacy platform facets on modern servers.
        if (sender is Audience) {
            sender.sendMessage(message)
        } else {
            audiences.sender(sender).sendMessage(message)
        }
    }

    fun render(path: String, vararg placeholders: MessagePlaceholder): Component {
        val snapshot = snapshot()
        return deserialize(snapshot, resolveString(snapshot, path, resolvePrefix = true), placeholders.asList())
    }

    fun raw(path: String): String {
        val snapshot = snapshot()
        return resolveString(snapshot, path, resolvePrefix = false)
    }

    override fun close() {
        audiences.close()
    }

    private fun saveBundledLanguage(languageDir: File, locale: String) {
        val resourcePath = "lang/$locale.yml"
        val targetFile = languageDir.resolve("$locale.yml")
        if (targetFile.exists()) {
            return
        }
        plugin.getResource(resourcePath)?.use { input ->
            targetFile.outputStream().use { output ->
                input.copyTo(output)
            }
        }
    }

    private fun loadConfig(file: File): YamlConfiguration {
        return YamlConfiguration.loadConfiguration(file)
    }

    private fun loadBundledConfig(locale: String): YamlConfiguration? {
        val resourcePath = "lang/${bundledLocale(locale)}.yml"
        return plugin.getResource(resourcePath)?.bufferedReader(Charsets.UTF_8)?.use { reader ->
            YamlConfiguration.loadConfiguration(reader)
        }
    }

    private fun findLanguageFile(languageDir: File, locale: String): File? {
        val requestedName = "$locale.yml"
        val requestedFile = languageDir.resolve(requestedName)
        if (requestedFile.isFile) {
            return requestedFile
        }
        return languageDir.listFiles()
            ?.firstOrNull { file -> file.isFile && file.name.equals(requestedName, ignoreCase = true) }
    }

    private fun bundledLocale(locale: String): String {
        return BUNDLED_LOCALES.firstOrNull { it.equals(locale, ignoreCase = true) } ?: locale
    }

    private fun snapshot(): MessageBundle {
        return bundle ?: error("MessageService has not been initialized.")
    }

    private fun resolveString(
        bundle: MessageBundle,
        path: String,
        resolvePrefix: Boolean
    ): String {
        bundle.activeConfig?.getString(path)?.let { value ->
            if (!isBundledFallbackCopy(bundle, path, value)) {
                return value
            }
        }
        bundle.bundledActiveConfig?.getString(path)?.let { return it }
        bundle.fallbackConfig?.getString(path)?.let { return it }
        bundle.bundledFallbackConfig?.getString(path)?.let { return it }
        if (bundle.activeLocale.startsWith("zh", ignoreCase = true)) {
            loadBundledConfig("zh_CN")?.getString(path)?.let { return it }
        }
        if (missingKeys.add(path)) {
            plugin.logger.warning("Missing language key: $path")
        }
        return if (resolvePrefix) "<red>Missing language key: <white>$path</white></red>" else path
    }

    private fun deserialize(
        bundle: MessageBundle,
        template: String,
        placeholders: List<MessagePlaceholder>
    ): Component {
        return miniMessage.deserialize(template, resolver(bundle, placeholders))
    }

    private fun isBundledFallbackCopy(bundle: MessageBundle, path: String, value: String): Boolean {
        val activeValue = bundle.bundledActiveConfig?.getString(path) ?: return false
        val fallbackValue = bundle.bundledFallbackConfig?.getString(path) ?: return false
        return bundle.activeLocale.startsWith("zh", ignoreCase = true) &&
            value == fallbackValue &&
            activeValue != fallbackValue
    }

    private fun resolver(bundle: MessageBundle, placeholders: List<MessagePlaceholder>): TagResolver {
        val resolvers = mutableListOf<TagResolver>(
            Placeholder.component("prefix", bundle.prefixComponent)
        )
        placeholders.forEach { placeholder ->
            resolvers += Placeholder.unparsed(placeholder.name, placeholder.value)
        }
        return TagResolver.resolver(resolvers)
    }
}

private data class MessageBundle(
    val activeConfig: YamlConfiguration?,
    val bundledActiveConfig: YamlConfiguration?,
    val fallbackConfig: YamlConfiguration?,
    val bundledFallbackConfig: YamlConfiguration?,
    val activeLocale: String,
    val prefixComponent: Component
)

private val BUNDLED_LOCALES = listOf("en_US", "zh_CN")

data class MessagePlaceholder(
    val name: String,
    val value: String
)

fun ph(name: String, value: Any?): MessagePlaceholder {
    return MessagePlaceholder(name, value?.toString() ?: "")
}
