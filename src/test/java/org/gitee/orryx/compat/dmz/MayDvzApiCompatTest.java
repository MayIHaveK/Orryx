package org.gitee.orryx.compat.dmz;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class MayDvzApiCompatTest {

    @Test
    void skillPackageDiscoveryScansFoldersAndFallsBackCleanlyWhenApiAbsent(@TempDir Path tempDir) throws Exception {
        MayDvzApiBridge.clearCache();
        assertFalse(MayDvzApiBridge.available());
        assertEquals("UNAVAILABLE", MayDvzApiBridge.castSkillPackage(null, "kamehameha", Collections.<String, Object>emptyMap()));
        assertNull(MayDvzApiBridge.fireKiShot(null, "wave", null, null, null, null, null, Collections.<String, String>emptyMap()));

        Path pkgDir = tempDir.resolve("skills").resolve("big_bang");
        Files.createDirectories(pkgDir);
        Files.write(pkgDir.resolve("skill.json"), (
                "{\n"
                        + "  \"id\": \"big_bang\",\n"
                        + "  \"displayName\": \"大爆炸攻击\",\n"
                        + "  \"category\": \"气功\",\n"
                        + "  \"cooldownMs\": 5500,\n"
                        + "  \"kiCost\": 120.5,\n"
                        + "  \"formula\": \"{dmz.kiDamage} * 2.0\"\n"
                        + "}\n"
        ).getBytes(StandardCharsets.UTF_8));
        Files.write(pkgDir.resolve("hooks.ks"), "tell \"boom\"".getBytes(StandardCharsets.UTF_8));

        Map<String, SkillPackageDiscovery.DiscoveredPackage> discovered =
                SkillPackageDiscovery.discoverAll(tempDir.resolve("skills"));
        assertEquals(1, discovered.size());
        SkillPackageDiscovery.DiscoveredPackage pkg = discovered.get("big_bang");
        assertNotNull(pkg);
        assertEquals("大爆炸攻击", pkg.displayName());
        assertEquals(5500L, pkg.cooldownMs());
        assertEquals(120.5D, pkg.kiCost(), 0.001D);
        assertEquals("{dmz.kiDamage} * 2.0", pkg.formula());
        assertFalse(pkg.hooksPath().isEmpty());

        final AtomicBoolean fallbackRan = new AtomicBoolean(false);
        assertTrue(SkillPackageDiscovery.castOrFallback(null, "big_bang", Collections.<String, Object>emptyMap(), new Runnable() {
            @Override
            public void run() {
                fallbackRan.set(true);
            }
        }));
        assertTrue(fallbackRan.get());
    }
}
