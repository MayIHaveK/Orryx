package org.gitee.orryx.core.skill

import io.mockk.mockk
import io.mockk.verify
import org.gitee.orryx.core.station.pipe.PipeTask
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class PressSkillManagerPublicApiTest {

    @Test
    fun `public press task helpers replace private pressTaskMap reflection`() {
        val playerId = UUID.randomUUID()
        val task = mockk<PipeTask>(relaxed = true)

        assertFalse(PressSkillManager.hasActivePressTask(playerId))
        assertNull(PressSkillManager.getActivePressSkillKey(playerId))

        assertTrue(PressSkillManager.register(playerId, "kamehameha", task))
        assertTrue(PressSkillManager.hasActivePressTask(playerId))
        assertEquals("kamehameha", PressSkillManager.getActivePressSkillKey(playerId))

        assertFalse(PressSkillManager.completePressTask(playerId, "wrong_skill"))
        assertTrue(PressSkillManager.completePressTask(playerId, "kamehameha"))
        verify(exactly = 1) { task.complete() }
        assertFalse(PressSkillManager.hasActivePressTask(playerId))

        val cancelTask = mockk<PipeTask>(relaxed = true)
        assertTrue(PressSkillManager.register(playerId, "final_flash", cancelTask))
        assertTrue(PressSkillManager.cancelPressTask(playerId))
        verify(exactly = 1) { cancelTask.broke() }
        assertFalse(PressSkillManager.hasActivePressTask(playerId))
    }
}
