package org.gitee.orryx.utils

import org.bukkit.Bukkit
import org.gitee.orryx.compat.CompatGuard
import org.gitee.orryx.compat.dungeonplus.DungeonPlusTeamHook
import taboolib.common.platform.function.console
import taboolib.module.lang.sendLang

class Plugin(
    val name: String,
    val aliases: List<String> = emptyList(),
    val extensionFunction: () -> Unit = {},
) {

    fun matches(pluginName: String): Boolean =
        pluginName == name || aliases.any { it == pluginName }

    fun enabledPlugin(): org.bukkit.plugin.Plugin? {
        val manager = Bukkit.getPluginManager()
        manager.getPlugin(name)?.takeIf { it.isEnabled }?.let { return it }
        for (alias in aliases) {
            manager.getPlugin(alias)?.takeIf { it.isEnabled }?.let { return it }
        }
        return null
    }

    val isLoaded: Boolean
        get() {
            val manager = Bukkit.getPluginManager()
            return manager.getPlugin(name) != null || aliases.any { manager.getPlugin(it) != null }
        }

    val isEnabled: Boolean
        get() = enabledPlugin() != null

    fun load() {
        val active = enabledPlugin()
        if (active != null) {
            val loaded = CompatGuard.linkageFallback(name, { false }) {
                extensionFunction()
                true
            }
            val displayName = if (active.name == name) name else "$name(${active.name})"
            console().sendLang(if (loaded) "hook-true" else "hook-false", displayName)
        } else {
            console().sendLang("hook-false", name)
        }
    }
}

val AdyeshachPlugin = Plugin("Adyeshach")

val DragonCorePlugin = Plugin("DragonCore")

val DragonArmourersPlugin = Plugin("DragonArmourers")

val GermPluginPlugin = Plugin("GermPlugin")

val ArcartXPlugin = Plugin("ArcartX")

val MythicMobsPlugin = Plugin("MythicMobs")

val RedisChannelPlugin = Plugin("RedisChannel")

val NodensPlugin = Plugin("Nodens")

val AttributePlusPlugin = Plugin("AttributePlus")

val AstraXHeroPlugin = Plugin("AstraXHero")

val PacketEventsPlugin = Plugin("packetevents")

val ProtocolLibPlugin = Plugin("ProtocolLib")

val GDDTitlePlugin = Plugin("GDDTitle")

val PlaceholderAPIPlugin = Plugin("PlaceholderAPI")

val GlowAPIPlugin = Plugin("GlowAPI")

val DungeonPlusPlugin = Plugin("DungeonPlus") {
    DungeonPlusTeamHook.install()
}

val CloudPickPlugin = Plugin("CloudPick")

val CraneAttributePlugin = Plugin("CraneAttribute")

val MayDMZAnimationPlugin = Plugin("MayDMZAnimation", listOf("MayDVZAnimation", "MayDVZSuite"))

val MayDMZParticlePlugin = Plugin("MayDMZParticle", listOf("MayDVZParticle", "MayDVZSuite"))
