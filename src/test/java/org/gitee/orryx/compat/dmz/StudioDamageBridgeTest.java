package org.gitee.orryx.compat.dmz;

import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StudioDamageBridgeTest {

    @AfterEach
    void cleanup() {
        StudioDamageBridge.clearCache();
        DmzPartyBridge.clearCache();
    }

    @Test
    void hurtRejectsNonStudioCombatExecutorCallerBeforeValidation() {
        SecurityException direct = assertThrows(
                SecurityException.class,
                () -> StudioDamageBridge.hurt(null, null, 10.0, "PHYSICAL")
        );
        assertEquals("StudioDamageBridge.hurt is restricted to StudioCombatExecutor", direct.getMessage());

        // Caller validation must run even when arguments are invalid, preventing unauthorized probing.
        SecurityException invalidArg = assertThrows(
                SecurityException.class,
                () -> StudioDamageBridge.hurt(null, null, Double.NaN, "UNKNOWN")
        );
        assertEquals("StudioDamageBridge.hurt is restricted to StudioCombatExecutor", invalidArg.getMessage());
    }

    @Test
    void hurtRejectsReflectiveInvocation() throws Exception {
        Method hurt = StudioDamageBridge.class.getMethod(
                "hurt", Player.class, LivingEntity.class, double.class, String.class
        );
        InvocationTargetException wrapped = assertThrows(
                InvocationTargetException.class,
                () -> hurt.invoke(null, null, null, 5.0, "KI")
        );
        assertTrue(wrapped.getCause() instanceof SecurityException);
        assertEquals("StudioDamageBridge.hurt is restricted to StudioCombatExecutor", wrapped.getCause().getMessage());
    }

    @Test
    void isAllowedHurtCallerMatchesExactOrNestedStudioCombatExecutorOnly() {
        assertTrue(StudioDamageBridge.isAllowedHurtCaller(stack(
                "org.gitee.orryx.module.dmzstudio.StudioCombatExecutor"
        )));
        assertTrue(StudioDamageBridge.isAllowedHurtCaller(stack(
                "org.gitee.orryx.module.dmzstudio.StudioCombatExecutor$Window"
        )));
        assertTrue(StudioDamageBridge.isAllowedHurtCaller(stack(
                "org.gitee.orryx.module.dmzstudio.StudioCombatExecutor$Window$tick$1"
        )));

        assertFalse(StudioDamageBridge.isAllowedHurtCaller(stack(
                "org.gitee.orryx.module.dmzstudio.StudioCombatExecutorFake"
        )));
        assertFalse(StudioDamageBridge.isAllowedHurtCaller(stack(
                "org.gitee.orryx.module.dmzstudio.StudioModule"
        )));
        assertFalse(StudioDamageBridge.isAllowedHurtCaller(stack(
                "java.lang.reflect.Method",
                "org.gitee.orryx.module.dmzstudio.StudioCombatExecutor"
        )));
        assertFalse(StudioDamageBridge.isAllowedHurtCaller(new StackTraceElement[0]));
        assertFalse(StudioDamageBridge.isAllowedHurtCaller(null));
    }

    private static boolean probeInitialized = false;

    @Test
    void loadClassFallsBackAcrossClassLoadersWithoutInitializingClass() throws Exception {
        ClassLoader emptyBootstrapOnlyLoader = new ClassLoader(null) {};
        String probeName = StudioDamageBridgeTest.class.getName() + "$UninitializedProbe";

        Class<?> loaded = StudioDamageBridge.loadClass(
                probeName,
                null,
                emptyBootstrapOnlyLoader,
                emptyBootstrapOnlyLoader,
                StudioDamageBridgeTest.class.getClassLoader()
        );

        assertEquals(probeName, loaded.getName());
        assertFalse(probeInitialized, "loadClass must use initialize=false");
        assertThrows(
                ClassNotFoundException.class,
                () -> StudioDamageBridge.loadClass("com.nonexistent.NoSuchClass", emptyBootstrapOnlyLoader)
        );
        Class.forName(probeName, true, StudioDamageBridgeTest.class.getClassLoader());
        assertTrue(probeInitialized, "probe static initializer should run once initialized");
    }

    @Test
    void availableReturnsFalseSafelyWithoutDmzServer() {
        assertFalse(StudioDamageBridge.available());
    }

    private static StackTraceElement[] stack(String... callers) {
        StackTraceElement[] frames = new StackTraceElement[3 + callers.length];
        frames[0] = new StackTraceElement("java.lang.Thread", "getStackTrace", "Thread.java", 1);
        frames[1] = new StackTraceElement(StudioDamageBridge.class.getName(), "verifyHurtCaller", "StudioDamageBridge.java", 1);
        frames[2] = new StackTraceElement(StudioDamageBridge.class.getName(), "hurt", "StudioDamageBridge.java", 1);
        for (int i = 0; i < callers.length; i++) {
            frames[3 + i] = new StackTraceElement(callers[i], "call", "Caller.java", 1);
        }
        return frames;
    }

    public static final class UninitializedProbe {
        static {
            probeInitialized = true;
        }
    }
}
