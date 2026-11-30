package org.gitee.orryx.compat.dmz;

import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Java 8-compatible linkage island around {@code com.mayihavek.maydvz.api.*}.
 *
 * <p>Allows Orryx to invoke {@code MayDvzApi}, {@code SkillPackageService}, and
 * {@code KiControlService} directly without bundling MayDVZ API classes or concatenating
 * {@code /dmzki} command strings, while remaining strict Java 8 bytecode (major=52).</p>
 */
public final class MayDvzApiBridge {
    private static final String API_PACKAGE = "com.mayihavek.maydvz.api.";
    private static final String[] PROVIDER_PLUGINS = new String[]{
            "MayDVZSuite",
            "MayDMZSkill",
            "MayDVZSkill",
            "MayDMZKiControl",
            "MayDVZKiControl"
    };
    private static volatile ReflectionBindings cachedBindings;

    private MayDvzApiBridge() {
    }

    public static boolean available() {
        return skillPackageAvailable() || kiControlAvailable();
    }

    public static boolean skillPackageAvailable() {
        Object service = skillPackageService();
        if (service == null) return false;
        return Boolean.TRUE.equals(invoke(service, apiType("SkillPackageService"), "isReady", new Class<?>[0]));
    }

    public static boolean kiControlAvailable() {
        Object service = kiControlService();
        if (service == null) return false;
        return Boolean.TRUE.equals(invoke(service, apiType("KiControlService"), "isReady", new Class<?>[0]));
    }

    public static Set<String> discoveredSkillPackageIds() {
        Object service = skillPackageService();
        if (service == null) return Collections.emptySet();
        Object result = invoke(service, apiType("SkillPackageService"), "skillIds", new Class<?>[0]);
        if (!(result instanceof Iterable)) return Collections.emptySet();
        Set<String> ids = new LinkedHashSet<String>();
        for (Object item : (Iterable<?>) result) {
            if (item instanceof String) ids.add((String) item);
        }
        return Collections.unmodifiableSet(ids);
    }

    public static Optional<Map<String, Object>> getSkillPackageMetadata(String skillId) {
        Object service = skillPackageService();
        if (service == null || skillId == null || skillId.trim().isEmpty()) {
            return Optional.empty();
        }
        Optional<?> opt = (Optional<?>) invoke(
                service,
                apiType("SkillPackageService"),
                "getSkillPackage",
                new Class<?>[]{String.class},
                skillId
        );
        if (opt == null || !opt.isPresent()) {
            return Optional.empty();
        }
        Object view = opt.get();
        Class<?> viewType = apiType("SkillPackageView");
        Map<String, Object> metadata = new LinkedHashMap<String, Object>();
        metadata.put("id", invoke(view, viewType, "id", new Class<?>[0]));
        metadata.put("displayName", invoke(view, viewType, "displayName", new Class<?>[0]));
        metadata.put("category", invoke(view, viewType, "category", new Class<?>[0]));
        metadata.put("icon", invoke(view, viewType, "icon", new Class<?>[0]));
        metadata.put("nativeIcon", invoke(view, viewType, "nativeIcon", new Class<?>[0]));
        metadata.put("cooldownMs", invoke(view, viewType, "cooldownMs", new Class<?>[0]));
        metadata.put("kiCost", invoke(view, viewType, "kiCost", new Class<?>[0]));
        metadata.put("chargeDurationMs", invoke(view, viewType, "chargeDurationMs", new Class<?>[0]));
        metadata.put("formula", invoke(view, viewType, "formula", new Class<?>[0]));
        metadata.put("hooksScriptPath", invoke(view, viewType, "hooksScriptPath", new Class<?>[0]));
        metadata.put("trackKinds", invoke(view, viewType, "trackKinds", new Class<?>[0]));
        metadata.put("timelineVersion", invoke(view, viewType, "timelineVersion", new Class<?>[0]));
        return Optional.of(Collections.unmodifiableMap(metadata));
    }

    public static double evaluateFormula(Player player, String formula, Map<String, Double> extraVariables) {
        Object service = skillPackageService();
        if (service == null) {
            throw new IllegalStateException("MayDVZ SkillPackageService unavailable");
        }
        Object value = invoke(
                service,
                apiType("SkillPackageService"),
                "evaluateFormula",
                new Class<?>[]{Player.class, String.class, Map.class},
                player,
                formula,
                extraVariables == null ? Collections.<String, Double>emptyMap() : extraVariables
        );
        return ((Number) value).doubleValue();
    }

    public static String castSkillPackage(Player player, String skillId, Map<String, Object> context) {
        Object service = skillPackageService();
        if (service == null) return "UNAVAILABLE";
        Object result = invoke(
                service,
                apiType("SkillPackageService"),
                "castSkill",
                new Class<?>[]{Player.class, String.class, Map.class},
                player,
                skillId,
                context == null ? Collections.<String, Object>emptyMap() : context
        );
        Object status = invoke(result, apiType("SkillCastResult"), "status", new Class<?>[0]);
        return status == null ? "FAILED" : status.toString();
    }

    public static boolean cancelSkillPackage(Player player, String skillId) {
        Object service = skillPackageService();
        if (service == null) return false;
        return Boolean.TRUE.equals(invoke(
                service,
                apiType("SkillPackageService"),
                "cancelCast",
                new Class<?>[]{Player.class, String.class},
                player,
                skillId
        ));
    }

    public static long remainingCooldownMs(Player player, String skillId) {
        Object service = skillPackageService();
        if (service == null) return 0L;
        Object val = invoke(
                service,
                apiType("SkillPackageService"),
                "remainingCooldownMs",
                new Class<?>[]{Player.class, String.class},
                player,
                skillId
        );
        return val instanceof Number ? ((Number) val).longValue() : 0L;
    }

    public static UUID fireKiShot(
            Player player,
            String preset,
            UUID targetUuid,
            Double damage,
            Float size,
            Float speed,
            Integer lifetime,
            Map<String, String> overrides
    ) {
        Object service = kiControlService();
        if (service == null) return null;
        Object spec = buildShotSpec(preset, targetUuid, damage, size, speed, lifetime, overrides);
        return (UUID) invoke(
                service,
                apiType("KiControlService"),
                "fireShot",
                new Class<?>[]{Player.class, apiType("KiShotSpec")},
                player,
                spec
        );
    }

    public static boolean startKiCharge(
            Player player,
            String sessionKey,
            String profile,
            int growTicks,
            int lifetimeTicks,
            Map<String, String> overrides
    ) {
        Object service = kiControlService();
        if (service == null) return false;
        Class<?> specType = apiType("KiChargeSpec");
        Class<?> builderType = apiType("KiChargeSpec$Builder");
        Object builder = invoke(null, specType, "builder", new Class<?>[]{String.class, String.class}, sessionKey, profile);
        invoke(builder, builderType, "growTicks", new Class<?>[]{int.class}, growTicks);
        invoke(builder, builderType, "lifetimeTicks", new Class<?>[]{int.class}, lifetimeTicks);
        if (overrides != null && !overrides.isEmpty()) {
            invoke(builder, builderType, "overrides", new Class<?>[]{Map.class}, overrides);
        }
        Object spec = invoke(builder, builderType, "build", new Class<?>[0]);
        return Boolean.TRUE.equals(invoke(
                service,
                apiType("KiControlService"),
                "startCharge",
                new Class<?>[]{Player.class, specType},
                player,
                spec
        ));
    }

    public static boolean advanceKiStage(
            Player player,
            String sessionKey,
            String profile,
            int transitionTicks,
            Map<String, String> overrides
    ) {
        Object service = kiControlService();
        if (service == null) return false;
        return Boolean.TRUE.equals(invoke(
                service,
                apiType("KiControlService"),
                "advanceStage",
                new Class<?>[]{Player.class, String.class, String.class, int.class, Map.class},
                player,
                sessionKey,
                profile,
                transitionTicks,
                overrides == null ? Collections.<String, String>emptyMap() : overrides
        ));
    }

    public static UUID releaseKiCharge(
            Player player,
            String sessionKey,
            String presetOverride,
            UUID targetUuid,
            Map<String, String> overrides
    ) {
        Object service = kiControlService();
        if (service == null) return null;
        Object shotSpec = (presetOverride == null || presetOverride.trim().isEmpty())
                ? null
                : buildShotSpec(presetOverride, targetUuid, null, null, null, null, overrides);
        return (UUID) invoke(
                service,
                apiType("KiControlService"),
                "releaseCharge",
                new Class<?>[]{Player.class, String.class, apiType("KiShotSpec")},
                player,
                sessionKey,
                shotSpec
        );
    }

    public static boolean cancelKiCharge(Player player, String sessionKey) {
        Object service = kiControlService();
        if (service == null) return false;
        return Boolean.TRUE.equals(invoke(
                service,
                apiType("KiControlService"),
                "cancelCharge",
                new Class<?>[]{Player.class, String.class},
                player,
                sessionKey
        ));
    }

    public static void clearCache() {
        synchronized (MayDvzApiBridge.class) {
            cachedBindings = null;
        }
    }

    private static Object buildShotSpec(
            String preset,
            UUID targetUuid,
            Double damage,
            Float size,
            Float speed,
            Integer lifetime,
            Map<String, String> overrides
    ) {
        Class<?> specType = apiType("KiShotSpec");
        Class<?> builderType = apiType("KiShotSpec$Builder");
        Object builder = invoke(null, specType, "builder", new Class<?>[]{String.class}, preset);
        if (targetUuid != null) {
            invoke(builder, builderType, "targetUuid", new Class<?>[]{UUID.class}, targetUuid);
        }
        if (damage != null) {
            invoke(builder, builderType, "damage", new Class<?>[]{Double.class}, damage);
        }
        if (size != null) {
            invoke(builder, builderType, "size", new Class<?>[]{Float.class}, size);
        }
        if (speed != null) {
            invoke(builder, builderType, "speed", new Class<?>[]{Float.class}, speed);
        }
        if (lifetime != null) {
            invoke(builder, builderType, "lifetime", new Class<?>[]{Integer.class}, lifetime);
        }
        if (overrides != null && !overrides.isEmpty()) {
            invoke(builder, builderType, "overrides", new Class<?>[]{Map.class}, overrides);
        }
        return invoke(builder, builderType, "build", new Class<?>[0]);
    }

    private static Object skillPackageService() {
        ReflectionBindings bindings = bindingsOrNull();
        if (bindings == null) return null;
        Optional<?> opt = (Optional<?>) invoke(null, bindings.apiType("MayDvzApi"), "skillPackages", new Class<?>[0]);
        return opt != null && opt.isPresent() ? opt.get() : null;
    }

    private static Object kiControlService() {
        ReflectionBindings bindings = bindingsOrNull();
        if (bindings == null) return null;
        Optional<?> opt = (Optional<?>) invoke(null, bindings.apiType("MayDvzApi"), "kiControl", new Class<?>[0]);
        return opt != null && opt.isPresent() ? opt.get() : null;
    }

    private static Class<?> apiType(String simpleName) {
        ReflectionBindings bindings = bindingsOrNull();
        if (bindings == null) {
            throw linkage("MayDVZ API provider is unavailable", null);
        }
        return bindings.apiType(simpleName);
    }

    private static Object invoke(
            Object target,
            Class<?> owner,
            String name,
            Class<?>[] parameterTypes,
            Object... arguments
    ) {
        try {
            ReflectionBindings bindings = bindingsOrNull();
            if (bindings == null) {
                throw linkage("MayDVZ API provider is unavailable", null);
            }
            Method method = bindings.method(owner, name, parameterTypes);
            return method.invoke(target, arguments);
        } catch (InvocationTargetException error) {
            Throwable cause = error.getCause();
            if (cause instanceof RuntimeException) throw (RuntimeException) cause;
            if (cause instanceof Error) throw (Error) cause;
            throw linkage("MayDVZ API call failed: " + owner.getName() + "#" + name, cause);
        } catch (ReflectiveOperationException error) {
            throw linkage("Incompatible MayDVZ API: " + owner.getName() + "#" + name, error);
        }
    }

    private static LinkageError linkage(String message, Throwable cause) {
        LinkageError error = new LinkageError(message);
        if (cause != null) error.initCause(cause);
        return error;
    }

    private static ReflectionBindings bindingsOrNull() {
        Plugin provider = resolveProviderPlugin();
        if (provider == null) {
            ClassLoader fallbackLoader = resolveDirectClassLoader();
            if (fallbackLoader == null) {
                if (cachedBindings != null) clearCache();
                return null;
            }
            ReflectionBindings current = cachedBindings;
            if (current != null && current.plugin == null && current.classLoader == fallbackLoader) {
                return current;
            }
            synchronized (MayDvzApiBridge.class) {
                current = cachedBindings;
                if (current == null || current.plugin != null || current.classLoader != fallbackLoader) {
                    current = new ReflectionBindings(null, fallbackLoader);
                    cachedBindings = current;
                }
                return current;
            }
        }
        ReflectionBindings current = cachedBindings;
        if (current != null && current.plugin == provider) {
            return current;
        }
        synchronized (MayDvzApiBridge.class) {
            current = cachedBindings;
            if (current == null || current.plugin != provider) {
                current = new ReflectionBindings(provider, provider.getClass().getClassLoader());
                cachedBindings = current;
            }
            return current;
        }
    }

    private static Plugin resolveProviderPlugin() {
        Server server = null;
        try {
            server = Bukkit.getServer();
        } catch (RuntimeException | LinkageError ignored) {
            return null;
        }
        if (server == null) return null;
        PluginManager pm = server.getPluginManager();
        if (pm == null) return null;
        for (String name : PROVIDER_PLUGINS) {
            Plugin plugin = pm.getPlugin(name);
            if (plugin != null && plugin.isEnabled() && canLoadMayDvzApi(plugin.getClass().getClassLoader())) {
                return plugin;
            }
        }
        return null;
    }

    private static ClassLoader resolveDirectClassLoader() {
        List<ClassLoader> candidates = new ArrayList<ClassLoader>(3);
        candidates.add(MayDvzApiBridge.class.getClassLoader());
        candidates.add(Thread.currentThread().getContextClassLoader());
        candidates.add(ClassLoader.getSystemClassLoader());
        for (ClassLoader loader : candidates) {
            if (loader != null && canLoadMayDvzApi(loader)) {
                return loader;
            }
        }
        return null;
    }

    private static boolean canLoadMayDvzApi(ClassLoader loader) {
        if (loader == null) return false;
        try {
            Class.forName(API_PACKAGE + "MayDvzApi", false, loader);
            return true;
        } catch (ClassNotFoundException | LinkageError ignored) {
            return false;
        }
    }

    private static final class ReflectionBindings {
        private final Plugin plugin;
        private final ClassLoader classLoader;
        private final Map<String, Class<?>> apiTypes = new ConcurrentHashMap<String, Class<?>>();
        private final Map<MethodKey, Method> methods = new ConcurrentHashMap<MethodKey, Method>();

        private ReflectionBindings(Plugin plugin, ClassLoader classLoader) {
            this.plugin = plugin;
            this.classLoader = classLoader;
        }

        private Class<?> apiType(String simpleName) {
            Class<?> cached = apiTypes.get(simpleName);
            if (cached != null) return cached;
            try {
                Class<?> loaded = Class.forName(API_PACKAGE + simpleName, true, classLoader);
                Class<?> raced = apiTypes.putIfAbsent(simpleName, loaded);
                return raced == null ? loaded : raced;
            } catch (ClassNotFoundException error) {
                throw linkage("Missing MayDVZ API type " + simpleName, error);
            }
        }

        private Method method(Class<?> owner, String name, Class<?>[] parameterTypes) {
            MethodKey key = new MethodKey(owner, name, parameterTypes);
            Method cached = methods.get(key);
            if (cached != null) return cached;
            try {
                Method resolved = owner.getMethod(name, parameterTypes);
                Method raced = methods.putIfAbsent(key, resolved);
                return raced == null ? resolved : raced;
            } catch (NoSuchMethodException error) {
                throw linkage("Incompatible MayDVZ API: " + owner.getName() + "#" + name, error);
            }
        }
    }

    private static final class MethodKey {
        private final Class<?> owner;
        private final String name;
        private final List<Class<?>> parameterTypes;

        private MethodKey(Class<?> owner, String name, Class<?>[] parameterTypes) {
            this.owner = owner;
            this.name = name;
            this.parameterTypes = Arrays.asList(parameterTypes.clone());
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof MethodKey)) return false;
            MethodKey that = (MethodKey) other;
            return owner == that.owner
                    && name.equals(that.name)
                    && parameterTypes.equals(that.parameterTypes);
        }

        @Override
        public int hashCode() {
            int result = System.identityHashCode(owner);
            result = 31 * result + name.hashCode();
            result = 31 * result + parameterTypes.hashCode();
            return result;
        }
    }
}
