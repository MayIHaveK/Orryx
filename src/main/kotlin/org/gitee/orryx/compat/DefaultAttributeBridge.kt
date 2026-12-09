package org.gitee.orryx.compat

import org.bukkit.entity.LivingEntity
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityDamageEvent.DamageCause
import org.gitee.orryx.api.events.damage.DamageType
import org.gitee.orryx.api.events.damage.OrryxDamageEvents
import org.gitee.orryx.utils.doDamage
import taboolib.common.platform.function.warning
import taboolib.module.kether.ScriptContext
import java.util.concurrent.atomic.AtomicBoolean

class DefaultAttributeBridge: IAttributeBridge {

    private fun warnMissingAttributePluginOnce() {
        if (warnedMissingPlugin.compareAndSet(false, true)) {
            warning("Not Found Attribute Plugin")
        }
    }

    override fun addAttribute(entity: LivingEntity, key: String, value: List<String>, timeout: Long) {
        warnMissingAttributePluginOnce()
    }

    override fun removeAttribute(entity: LivingEntity, key: String) {
        warnMissingAttributePluginOnce()
    }

    override fun damage(attacker: LivingEntity, target: LivingEntity, damage: Double, type: DamageType, context: ScriptContext?) {
        val bukkitEvent = EntityDamageByEntityEvent(attacker, target, DamageCause.CUSTOM, damage)
        val event = OrryxDamageEvents.Pre(attacker, target, damage, bukkitEvent, type, context)
        if (event.call()) {
            doDamage(event.attacker as? LivingEntity, event.defender as? LivingEntity ?: return, event.event!!.cause, event.damage)
            OrryxDamageEvents.Post(attacker, target, event.damage, bukkitEvent, event.type, false, context).call()
        }
    }

    override fun update(entity: LivingEntity) {
        warnMissingAttributePluginOnce()
    }

    companion object {
        private val warnedMissingPlugin = AtomicBoolean(false)
    }
}