package org.gitee.orryx.module.dmzstudio

import io.mockk.every
import io.mockk.mockk
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import org.bukkit.plugin.PluginBase
import org.gitee.orryx.compat.ProviderScopedLinkageFallback
import org.gitee.orryx.compat.maydmzanimation.MayDMZAnimationCompat
import org.gitee.orryx.compat.maydmzparticle.MayDMZParticleCompat
import org.gitee.orryx.core.skill.ICastSkill
import org.gitee.orryx.core.skill.SkillLoaderManager
import org.gitee.orryx.module.state.StateManager
import org.gitee.orryx.module.state.states.SkillState
import org.gitee.orryx.module.team.TeamRelations
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID
import java.util.concurrent.CompletableFuture

class StudioPhase0FixesTest {

    @Test
    fun `slotAuthoring alone authorizes Studio session when module is enabled`() {
        assertTrue(
            StudioModule.canAuthorizeSession(
                enabled = true,
                playbackAvailable = false,
                kiMaterialsAllowed = false,
                slotAuthoringAvailable = true,
            )
        )
        assertFalse(
            StudioModule.canAuthorizeSession(
                enabled = false,
                playbackAvailable = false,
                kiMaterialsAllowed = false,
                slotAuthoringAvailable = true,
            )
        )
        assertFalse(
            StudioModule.canAuthorizeSession(
                enabled = true,
                playbackAvailable = false,
                kiMaterialsAllowed = false,
                slotAuthoringAvailable = false,
            )
        )
        assertTrue(
            StudioModule.canAuthorizeSession(
                enabled = true,
                playbackAvailable = false,
                kiMaterialsAllowed = true,
                slotAuthoringAvailable = false,
            )
        )
        assertTrue(
            StudioModule.canAuthorizeSession(
                enabled = true,
                playbackAvailable = true,
                kiMaterialsAllowed = false,
                slotAuthoringAvailable = false,
            )
        )
    }

    @Test
    fun `StudioReleases activate refreshes StateManager global skill state immediately`() {
        val skillId = "studio_phase0_state_refresh"
        val firstSkill = mockk<ICastSkill>(relaxed = true) {
            every { key } returns skillId
        }
        val secondSkill = mockk<ICastSkill>(relaxed = true) {
            every { key } returns skillId
        }
        val release = StudioPublishStore.Release(
            authored = StudioProject(id = skillId, title = "Refresh Test"),
            runtime = StudioProject(id = skillId, title = "Refresh Test"),
        )
        val firstPublished = StudioPublishStore.Published(revision = "rev1", previous = "", release = release)
        val secondPublished = StudioPublishStore.Published(revision = "rev2", previous = "rev1", release = release)

        var invalidated = 0
        var refreshed = 0

        StudioReleases.activate(firstPublished, firstSkill, { invalidated++ }, { refreshed++ })
        assertSame(firstSkill, SkillLoaderManager.getSkillLoader(skillId))
        val firstState = StateManager.getGlobalState(skillId)
        assertInstanceOf(SkillState::class.java, firstState)
        assertSame(firstSkill, (firstState as SkillState).skill)
        assertEquals(1, invalidated)
        assertEquals(1, refreshed)

        StudioReleases.activate(secondPublished, secondSkill, { invalidated++ }, { refreshed++ })
        val secondState = StateManager.getGlobalState(skillId)
        assertInstanceOf(SkillState::class.java, secondState)
        assertSame(secondSkill, (secondState as SkillState).skill)
        assertEquals(2, invalidated)
        assertEquals(2, refreshed)
    }

    @Test
    fun `TeamRelations hostile guards DMZ bridge calls when DVZ is unavailable`() {
        val casterId = UUID.randomUUID()
        val allyId = UUID.randomUUID()
        val enemyId = UUID.randomUUID()
        val mobId = UUID.randomUUID()

        val caster = mockk<Player>(relaxed = true) {
            every { uniqueId } returns casterId
            every { name } returns "Caster"
        }
        val ally = mockk<Player>(relaxed = true) {
            every { uniqueId } returns allyId
            every { name } returns "Ally"
        }
        val enemy = mockk<Player>(relaxed = true) {
            every { uniqueId } returns enemyId
            every { name } returns "Enemy"
        }
        val mob = mockk<LivingEntity>(relaxed = true) {
            every { uniqueId } returns mobId
        }

        TeamRelations.installExternal { if (it.uniqueId == casterId) setOf(allyId) else emptySet() }
        try {
            assertFalse(TeamRelations.hostile(caster, caster))
            assertFalse(TeamRelations.hostile(caster, ally))
            assertTrue(TeamRelations.hostile(caster, enemy))
            assertTrue(TeamRelations.hostile(caster, mob))
        } finally {
            TeamRelations.installExternal { emptySet() }
        }
    }

    @Test
    fun `StudioPublishAssets emits dragonversez_remote metadata key for animations`() {
        val animationId = "hero.slash"
        val sourceMetadata = buildJsonObject {
            put("format_version", "1.8.0")
            putJsonObject("dragonversez_remote") {
                put("version", 1)
                putJsonObject("animations") {
                    putJsonObject(animationId) {
                        put("layer", "upper_body")
                    }
                }
            }
        }.toString().toByteArray(Charsets.UTF_8)

        val stubPlugin: Plugin = AnimationStudioStubPlugin(mapOf(animationId to sourceMetadata))
        val project = StudioProject(
            id = "slash_skill",
            title = "Slash",
            tracks = listOf(
                StudioTrack(
                    id = "anim1",
                    kind = StudioTrackKind.ANIMATION,
                    asset = animationId,
                    start = 0,
                    duration = 20,
                )
            ),
        )
        val payload = buildJsonObject {
            put("version", 1)
            put("document", StudioProject.json.parseToJsonElement(StudioProject.encode(project)))
            putJsonObject("animations") {
                putJsonObject(animationId) {
                    put("animation_length", 1.0)
                    putJsonObject("bones") {}
                }
            }
            put("revision", "rev1")
            put("published", "new")
        }.toString().toByteArray(Charsets.UTF_8)

        val prepared = StudioPublishAssets.prepare(
            raw = payload,
            id = "slash_skill",
            providers = mapOf("MayDMZAnimation" to stubPlugin),
            known = emptyMap(),
        )

        val bundle = prepared.bundles.single()
        val clipBytes = bundle.files["clip.animation.json"]
        assertNotNull(clipBytes)
        val clipJson = StudioProject.json.parseToJsonElement(clipBytes!!.toString(Charsets.UTF_8)).jsonObject
        assertTrue("dragonversez_remote" in clipJson, "Published animation must emit dragonversez_remote")
        assertFalse("dragonminez_remote" in clipJson, "Published animation must not emit legacy dragonminez_remote")

        val emittedId = bundle.ids.single()
        val remoteMeta = clipJson["dragonversez_remote"]!!.jsonObject["animations"]!!.jsonObject[emittedId]!!.jsonObject
        assertEquals("upper_body", remoteMeta["layer"]!!.jsonPrimitive.content)
    }

    @Test
    fun `ProviderScopedLinkageFallback reset clears cached failed provider and compat clearCache is safe`() {
        val provider = Any()
        var primaryCalls = 0
        var shouldFail = true
        val fallback = ProviderScopedLinkageFallback(
            primary = "primary",
            fallback = "fallback",
            providerIdentity = { provider },
            onLinkageError = {},
        )

        fun call() = fallback.invoke { mode ->
            if (mode == "primary") {
                primaryCalls++
                if (shouldFail) throw NoSuchMethodError("transient mismatch")
            }
            mode
        }

        assertEquals("fallback", call())
        assertEquals("fallback", call())
        assertEquals(1, primaryCalls)

        shouldFail = false
        fallback.reset()
        assertEquals("primary", call())
        assertEquals(2, primaryCalls)

        // Clearing compat caches must remain safe even when companion plugins are absent.
        MayDMZAnimationCompat.clearCache()
        MayDMZParticleCompat.clearCache()
    }

    @Test
    fun `StudioPublishAssets resolves MayDVZSuite and installs into Suite module directory`(@org.junit.jupiter.api.io.TempDir root: java.nio.file.Path) {
        val animationId = "suite.combo"
        val animDir = root.resolve("modules/MayDVZAnimation/animations")
        java.nio.file.Files.createDirectories(animDir)
        val suitePlugin: Plugin = AnimationStudioStubPlugin(emptyMap(), pluginName = "MayDVZSuite", folder = root.toFile())
        val project = StudioProject(
            id = "suite_skill",
            title = "Suite",
            tracks = listOf(StudioTrack(id = "a1", kind = StudioTrackKind.ANIMATION, asset = animationId, start = 0, duration = 20)),
        )
        val payload = buildJsonObject {
            put("version", 1)
            put("document", StudioProject.json.parseToJsonElement(StudioProject.encode(project)))
            putJsonObject("animations") {
                putJsonObject(animationId) {
                    put("animation_length", 1.0)
                    putJsonObject("bones") {}
                }
            }
            put("revision", "rev1")
            put("published", "new")
        }.toString().toByteArray(Charsets.UTF_8)

        val prepared = StudioPublishAssets.prepare(
            raw = payload,
            id = "suite_skill",
            providers = mapOf("MayDVZSuite" to suitePlugin),
            known = emptyMap(),
        )
        val created = StudioPublishAssets.install(prepared.bundles)
        assertEquals(1, created.size)
        assertTrue(created.single().startsWith(animDir), "Expected install under modules/MayDVZAnimation/animations, got ${created.single()}")
        assertTrue(java.nio.file.Files.isRegularFile(created.single().resolve("clip.animation.json")))
    }

    private class AnimationStudioStubPlugin(
        private val sources: Map<String, ByteArray>,
        private val pluginName: String = "MayDMZAnimation",
        private val folder: java.io.File? = null,
    ) : Plugin {
        private val delegate = mockk<Plugin>(relaxed = true) {
            every { name } returns pluginName
            every { isEnabled } returns true
        }

        @Suppress("unused")
        fun studioReload(ids: Array<String>): CompletableFuture<Boolean> = CompletableFuture.completedFuture(true)

        @Suppress("unused")
        fun studioAnimationSource(id: String): ByteArray? = sources[id]

        override fun getName() = pluginName
        override fun getDataFolder() = folder ?: delegate.dataFolder
        override fun getDescription() = delegate.description
        override fun getConfig() = delegate.config
        override fun getResource(filename: String) = delegate.getResource(filename)
        override fun saveConfig() = delegate.saveConfig()
        override fun saveDefaultConfig() = delegate.saveDefaultConfig()
        override fun saveResource(resourcePath: String, replace: Boolean) = delegate.saveResource(resourcePath, replace)
        override fun reloadConfig() = delegate.reloadConfig()
        override fun getPluginLoader() = delegate.pluginLoader
        override fun getServer() = delegate.server
        override fun isEnabled() = true
        override fun onDisable() = Unit
        override fun onLoad() = Unit
        override fun onEnable() = Unit
        override fun isNaggable() = false
        override fun setNaggable(canNag: Boolean) = Unit
        override fun getDefaultWorldGenerator(worldName: String, id: String?) = null
        override fun getDefaultBiomeProvider(worldName: String, id: String?) = null
        override fun getLogger() = delegate.logger
        override fun onCommand(
            sender: org.bukkit.command.CommandSender,
            command: org.bukkit.command.Command,
            label: String,
            args: Array<out String>,
        ) = false

        override fun onTabComplete(
            sender: org.bukkit.command.CommandSender,
            command: org.bukkit.command.Command,
            alias: String,
            args: Array<out String>,
        ) = emptyList<String>()
    }
}
