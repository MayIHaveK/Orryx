package org.gitee.orryx.core.station.stations

import kotlinx.coroutines.launch
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.bukkit.event.Cancellable
import org.gitee.orryx.api.OrryxAPI.Companion.pluginScope
import org.gitee.orryx.core.common.timer.StationTimer
import org.gitee.orryx.core.kether.ScriptManager
import org.gitee.orryx.core.kether.parameter.StationParameter
import org.gitee.orryx.core.reload.Reload
import org.gitee.orryx.core.script.KetherCompiledScript
import org.gitee.orryx.core.script.OrryxCompiledScript
import org.gitee.orryx.core.script.OrryxScriptRuntime
import org.gitee.orryx.core.script.ScriptInvocation
import org.gitee.orryx.core.station.TriggerManager
import org.gitee.orryx.utils.consoleMessage
import org.gitee.orryx.utils.files
import org.gitee.orryx.utils.minecraftAsync
import taboolib.common.LifeCycle
import taboolib.common.platform.Awake
import taboolib.common.platform.ProxyCommandSender
import taboolib.common.platform.event.EventPriority
import taboolib.common.platform.event.ProxyListener
import taboolib.common.platform.function.registerBukkitListener
import taboolib.common.platform.function.unregisterListener
import taboolib.common.platform.function.warning
import taboolib.common.util.unsafeLazy
import taboolib.module.configuration.Configuration
import taboolib.module.kether.ScriptContext

object StationLoaderManager {

    private val stationMap by unsafeLazy { hashMapOf<String, IStation>() }
    private val listenerList by unsafeLazy { mutableListOf<ProxyListener>() }

    internal fun getStationLoader(stationLoader: String): IStation? {
        return stationMap[stationLoader]
    }

    internal fun getStationLoaders(): Map<String, IStation> {
        return stationMap
    }

    @Reload(1)
    @Awake(LifeCycle.ENABLE)
    private fun reload() {
        listenerList.forEach { unregisterListener(it) }
        listenerList.clear()
        stationMap.clear()
        files(
            "stations",
            "example.yml",
            "无畏护盾初始化-AI生成案例.yml",
            "无畏护盾受击-AI生成案例.yml",
            "无畏护盾恢复-AI生成案例.yml",
        ) { file ->
            val configuration = Configuration.loadFromFile(file)
            val options = configuration.getConfigurationSection("Options")
            val enabledByDefault = !file.nameWithoutExtension.equals("example", ignoreCase = true)
            if (options?.getBoolean("Enabled", enabledByDefault) == false) return@files
            val station = StationLoader(file.nameWithoutExtension, configuration)
            stationMap[station.key] = station
        }
        autoRegister()
        consoleMessage("&e┣&7Triggers loaded &e${TriggerManager.stationTriggersMap.size} &a√")
        consoleMessage("&e┣&7Stations loaded &e${stationMap.size} &a√")
    }

    internal fun loadScript(station: StationLoader): OrryxCompiledScript? {
        return try {
            OrryxScriptRuntime.compile(station.key, station.actions, station.scriptLanguage)
        } catch (ex: Exception) {
            ex.printStackTrace()
            warning("Station: ${station.configuration.file}")
            null
        }
    }

    private fun autoRegister() {
        val events = stationMap.map { it.value.event }.distinct()
        events.forEach { event ->
            val trigger = TriggerManager.stationTriggersMap[event] ?: return@forEach
            val list = stationMap.filter { it.value.event == event }.values
            list.groupBy { it.priority }.forEach { (priority, sub) ->
                sub.sortedByDescending { it.weight }.also {
                    try {
                        trigger.register(priority, it)
                    } catch (_: Throwable) {
                    }
                }
            }
        }
    }

    private fun <E> IStationTrigger<E>.register(priority: EventPriority, stations: List<IStation>) {
        stations.forEach { station ->
            station.map = specialKeys.associateWith { (station as? StationLoader)?.options?.get(it) }
            onRegister(station, station.map)
        }
        listenerList += registerBukkitListener(clazz, priority, false) { event ->
            stations.forEach { station ->
                if (station.ignoreCancelled && event is Cancellable && event.isCancelled) return@forEach
                if (onCheck(station, event, station.map)) {
                    val sender = onJoin(event, station.map)
                    if (StationTimer.hasNext(sender, station.key)) {
                        val parameter = StationParameter(station.key, sender, event)
                        StationTimer.reset(sender, parameter)
                        startStation(sender, station, station.map, event, parameter)
                    }
                }
            }
        }
    }

    private fun <E> IStationTrigger<E>.startStation(sender: ProxyCommandSender, station: IStation, map: Map<String, Any?>, event: E, parameter: StationParameter<E>) {
        val player = sender.castSafely<Player>()
        fun run() {
            val playerRunningSpace = player?.let(ScriptManager::getOrCreateStationSpace)
            val script = station.orryxCompiledScript ?: error("请修复中转站${station.key}的脚本配置")
            if (script is KetherCompiledScript) {
                lateinit var context: ScriptContext
                val execution = OrryxScriptRuntime.execute(
                    script,
                    ScriptInvocation(sender, parameter, map, event) {
                        context = this
                        onStart(this, event, map)
                        playerRunningSpace?.invoke(context, station.key)
                    },
                )
                execution.future.whenComplete { _, scriptFailure ->
                    var failure = scriptFailure
                    try {
                        onEnd(context, event, map)
                    } catch (throwable: Throwable) {
                        if (failure == null) failure = throwable else if (failure !== throwable) failure?.addSuppressed(throwable)
                    } finally {
                        try {
                            if (playerRunningSpace != null) {
                                playerRunningSpace.release(context, station.key)
                            } else {
                                ScriptManager.cleanUp(context)
                            }
                        } catch (throwable: Throwable) {
                            if (failure == null) failure = throwable else if (failure !== throwable) failure?.addSuppressed(throwable)
                        }
                    }
                    failure?.printStackTrace()
                }
            } else {
                val variables = createScriptVariables(event, map)
                val execution = OrryxScriptRuntime.execute(script, ScriptInvocation(sender, parameter, variables, event))
                playerRunningSpace?.invoke(execution, station.key)
                execution.future.whenComplete { _, throwable ->
                    if (playerRunningSpace != null) {
                        playerRunningSpace.release(execution, station.key)
                    } else {
                        runCatching { execution.close() }.onFailure(Throwable::printStackTrace)
                    }
                    throwable?.printStackTrace()
                }
            }
        }

        if (station.orryxScriptLanguage == org.gitee.orryx.core.script.ScriptLanguage.JAVASCRIPT) {
            if (Bukkit.isPrimaryThread()) {
                run()
            } else {
                pluginScope.launch { run() }
            }
        } else if (station.async) {
            pluginScope.launch(kotlinx.coroutines.Dispatchers.minecraftAsync) { run() }
        } else {
            run()
        }
    }
}
