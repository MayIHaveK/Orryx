package org.gitee.orryx.compat.dmz;

import org.bukkit.entity.Player;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Java 8-safe discovery helper for single-folder {@code skills/<id>/skill.json} packages.
 *
 * <p>Prefers live {@link MayDvzApiBridge} when MayDVZSuite / MayDMZSkill is loaded, and can also
 * scan filesystem skill directories so Orryx RPG triggers automatically recognize Skill Packages.</p>
 */
public final class SkillPackageDiscovery {
    public static final String MANIFEST_NAME = "skill.json";
    public static final String HOOKS_NAME = "hooks.ks";
    private static final long MAX_MANIFEST_BYTES = 262144L;
    private static final Pattern ID_PATTERN = Pattern.compile("[a-z0-9][a-z0-9_-]{0,63}");
    private static final Pattern JSON_STRING_FIELD = Pattern.compile("\"([A-Za-z0-9_-]+)\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"");
    private static final Pattern JSON_NUMBER_FIELD = Pattern.compile("\"([A-Za-z0-9_-]+)\"\\s*:\\s*(-?[0-9]+(?:\\.[0-9]+)?)");

    private SkillPackageDiscovery() {
    }

    public static final class DiscoveredPackage {
        private final String id;
        private final String displayName;
        private final String category;
        private final long cooldownMs;
        private final double kiCost;
        private final String formula;
        private final String hooksPath;
        private final String sourcePath;
        private final boolean liveApiBacked;

        public DiscoveredPackage(
                String id,
                String displayName,
                String category,
                long cooldownMs,
                double kiCost,
                String formula,
                String hooksPath,
                String sourcePath,
                boolean liveApiBacked
        ) {
            this.id = id == null ? "" : id;
            this.displayName = displayName == null ? this.id : displayName;
            this.category = category == null ? "" : category;
            this.cooldownMs = Math.max(0L, cooldownMs);
            this.kiCost = Double.isFinite(kiCost) && kiCost > 0.0D ? kiCost : 0.0D;
            this.formula = formula == null ? "" : formula;
            this.hooksPath = hooksPath == null ? "" : hooksPath;
            this.sourcePath = sourcePath == null ? "" : sourcePath;
            this.liveApiBacked = liveApiBacked;
        }

        public String id() { return id; }
        public String displayName() { return displayName; }
        public String category() { return category; }
        public long cooldownMs() { return cooldownMs; }
        public double kiCost() { return kiCost; }
        public String formula() { return formula; }
        public String hooksPath() { return hooksPath; }
        public String sourcePath() { return sourcePath; }
        public boolean liveApiBacked() { return liveApiBacked; }
    }

    public static Map<String, DiscoveredPackage> discoverAll(Path... skillRoots) {
        Map<String, DiscoveredPackage> result = new LinkedHashMap<String, DiscoveredPackage>();
        if (MayDvzApiBridge.skillPackageAvailable()) {
            for (String id : MayDvzApiBridge.discoveredSkillPackageIds()) {
                Optional<Map<String, Object>> metaOpt = MayDvzApiBridge.getSkillPackageMetadata(id);
                if (metaOpt.isPresent()) {
                    Map<String, Object> m = metaOpt.get();
                    result.put(id, new DiscoveredPackage(
                            id,
                            asString(m.get("displayName"), id),
                            asString(m.get("category"), ""),
                            asLong(m.get("cooldownMs"), 0L),
                            asDouble(m.get("kiCost"), 0.0D),
                            asString(m.get("formula"), ""),
                            asString(m.get("hooksScriptPath"), ""),
                            "MayDvzApi",
                            true
                    ));
                }
            }
        }
        if (skillRoots != null) {
            for (Path root : skillRoots) {
                for (DiscoveredPackage pkg : scanDirectory(root)) {
                    if (!result.containsKey(pkg.id())) {
                        result.put(pkg.id(), pkg);
                    }
                }
            }
        }
        return Collections.unmodifiableMap(result);
    }

    public static List<DiscoveredPackage> scanDirectory(Path skillsDirectory) {
        if (skillsDirectory == null || !Files.isDirectory(skillsDirectory)) {
            return Collections.emptyList();
        }
        List<Path> dirs = new ArrayList<Path>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(skillsDirectory)) {
            for (Path entry : stream) {
                if (Files.isDirectory(entry) && Files.isRegularFile(entry.resolve(MANIFEST_NAME))) {
                    dirs.add(entry);
                }
            }
        } catch (IOException ignored) {
            return Collections.emptyList();
        }
        Collections.sort(dirs);
        List<DiscoveredPackage> packages = new ArrayList<DiscoveredPackage>();
        for (Path dir : dirs) {
            DiscoveredPackage pkg = readPackage(dir);
            if (pkg != null) {
                packages.add(pkg);
            }
        }
        return Collections.unmodifiableList(packages);
    }

    public static boolean castOrFallback(Player player, String skillId, Map<String, Object> context, Runnable fallback) {
        if (MayDvzApiBridge.skillPackageAvailable()) {
            String status = MayDvzApiBridge.castSkillPackage(player, skillId, context);
            if ("CAST".equals(status) || "CHARGING".equals(status) || "RELEASED".equals(status)) {
                return true;
            }
            if (!"UNAVAILABLE".equals(status)) {
                return false;
            }
        }
        if (fallback != null) {
            fallback.run();
            return true;
        }
        return false;
    }

    private static DiscoveredPackage readPackage(Path packageDir) {
        Path manifest = packageDir.resolve(MANIFEST_NAME);
        try {
            if (!Files.isRegularFile(manifest) || Files.size(manifest) > MAX_MANIFEST_BYTES) {
                return null;
            }
            String text = new String(Files.readAllBytes(manifest), StandardCharsets.UTF_8);
            Map<String, String> strings = new LinkedHashMap<String, String>();
            Matcher sm = JSON_STRING_FIELD.matcher(text);
            while (sm.find()) {
                String key = sm.group(1);
                if (!strings.containsKey(key)) {
                    strings.put(key, unescapeJson(sm.group(2)));
                }
            }
            Map<String, Double> numbers = new LinkedHashMap<String, Double>();
            Matcher nm = JSON_NUMBER_FIELD.matcher(text);
            while (nm.find()) {
                String key = nm.group(1);
                if (!numbers.containsKey(key)) {
                    try {
                        numbers.put(key, Double.parseDouble(nm.group(2)));
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
            String folderName = packageDir.getFileName().toString();
            String id = strings.containsKey("id") ? strings.get("id") : folderName;
            if (!ID_PATTERN.matcher(id).matches()) {
                return null;
            }
            String displayName = strings.containsKey("displayName") ? strings.get("displayName")
                    : strings.containsKey("name") ? strings.get("name") : id;
            String category = strings.containsKey("category") ? strings.get("category") : "技能包";
            long cooldownMs = numbers.containsKey("cooldownMs") ? numbers.get("cooldownMs").longValue()
                    : numbers.containsKey("cooldown") ? numbers.get("cooldown").longValue() : 0L;
            double kiCost = numbers.containsKey("kiCost") ? numbers.get("kiCost") : 0.0D;
            String formula = strings.containsKey("formula") ? strings.get("formula")
                    : strings.containsKey("damageFormula") ? strings.get("damageFormula") : "";
            Path hooksFile = packageDir.resolve(HOOKS_NAME);
            String hooksPath = Files.isRegularFile(hooksFile) ? hooksFile.toAbsolutePath().normalize().toString() : "";
            return new DiscoveredPackage(
                    id,
                    displayName,
                    category,
                    cooldownMs,
                    kiCost,
                    formula,
                    hooksPath,
                    manifest.toAbsolutePath().normalize().toString(),
                    false
            );
        } catch (IOException ignored) {
            return null;
        }
    }

    private static String unescapeJson(String raw) {
        return raw.replace("\\\"", "\"").replace("\\\\", "\\");
    }

    private static String asString(Object value, String fallback) {
        return value instanceof String ? (String) value : fallback;
    }

    private static long asLong(Object value, long fallback) {
        return value instanceof Number ? ((Number) value).longValue() : fallback;
    }

    private static double asDouble(Object value, double fallback) {
        return value instanceof Number ? ((Number) value).doubleValue() : fallback;
    }
}
