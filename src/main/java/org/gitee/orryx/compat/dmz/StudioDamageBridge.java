package org.gitee.orryx.compat.dmz;

import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;

/** Optional native DMZ combat adapter. No Forge types enter Orryx's Java 8 signatures. */
public final class StudioDamageBridge {
    private static final String ALLOWED_HURT_CALLER = "org.gitee.orryx.module.dmzstudio.StudioCombatExecutor";
    private static final String BRIDGE_CLASS = StudioDamageBridge.class.getName();
    private static final ClassValue<Method> GET_HANDLE = new ClassValue<Method>() {
        @Override
        protected Method computeValue(Class<?> type) {
            try {
                return type.getMethod("getHandle");
            } catch (NoSuchMethodException e) {
                return null;
            }
        }
    };
    private static final StackWalkerAdapter STACK_WALKER = StackWalkerAdapter.create();
    private static volatile Binding binding;
    private static volatile Method attributes;
    private StudioDamageBridge() {}
    public static boolean available() { try { binding(); return true; } catch (RuntimeException | LinkageError e) { return false; } }
    public static void clearCache() {
        synchronized (StudioDamageBridge.class) {
            binding = null;
            attributes = null;
        }
    }
    @SuppressWarnings("unchecked")
    public static java.util.Map<String, Double> attributes(Player caster) {
        try {
            Method method = attributes;
            if (method == null) {
                Binding b = binding();
                Class<?> snapshotClass = loadClass(b.basePackage + ".internal.studio.StudioAttributeSnapshot");
                attributes = method = snapshotClass.getMethod("capture", b.hurt.getParameterTypes()[0]);
            }
            return (java.util.Map<String, Double>) method.invoke(null, handle(caster));
        } catch (ReflectiveOperationException | LinkageError e) {
            throw new IllegalStateException("DMZ 属性占位符不可用，请更新服务端并等待玩家数据加载", e);
        }
    }
    public static boolean hostile(Player caster, LivingEntity target) {
        try { return (Boolean) binding().hostile.invoke(null, handle(caster), handle(target)); }
        catch (ReflectiveOperationException e) { throw new IllegalStateException("DMZ target validation failed", e); }
    }
    public static boolean hurt(Player caster, LivingEntity target, double amount, String kind) {
        verifyHurtCaller();
        if (!Double.isFinite(amount) || amount < 0) throw new IllegalArgumentException("Invalid damage");
        try {
            Binding b = binding();
            Object selected = kind == null ? null : b.kinds.get(kind);
            if (selected == null) throw new IllegalArgumentException("Unknown DMZ damage kind");
            return (Boolean) b.hurt.invoke(null, handle(caster), handle(target), amount, false, selected);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException("DMZ damage failed", e); }
    }
    public static double health(LivingEntity target) {
        try { return ((Number) binding().health.invoke(null, handle(target))).doubleValue(); }
        catch (ReflectiveOperationException e) { throw new IllegalStateException("DMZ exact health unavailable", e); }
    }
    private static void verifyHurtCaller() {
        boolean allowed = STACK_WALKER != null
                ? STACK_WALKER.isAllowedHurtCaller()
                : isAllowedHurtCaller(Thread.currentThread().getStackTrace());
        if (!allowed) {
            throw new SecurityException("StudioDamageBridge.hurt is restricted to StudioCombatExecutor");
        }
    }
    private static boolean isAllowedCallerClass(String className) {
        return className.equals(ALLOWED_HURT_CALLER) || className.startsWith(ALLOWED_HURT_CALLER + "$");
    }
    static boolean isAllowedHurtCaller(StackTraceElement[] frames) {
        if (frames == null) return false;
        boolean insideBridge = false;
        for (StackTraceElement frame : frames) {
            if (frame == null) continue;
            String className = frame.getClassName();
            if (className == null) continue;
            if (className.equals(BRIDGE_CLASS) || className.startsWith(BRIDGE_CLASS + "$")) {
                insideBridge = true;
                continue;
            }
            if (insideBridge) {
                return isAllowedCallerClass(className);
            }
        }
        return false;
    }
    private static Object handle(LivingEntity target) throws ReflectiveOperationException {
        Method method = GET_HANDLE.get(target.getClass());
        if (method == null) throw new NoSuchMethodException(target.getClass().getName() + "#getHandle()");
        return method.invoke(target);
    }
    static Class<?> loadClass(String name) throws ClassNotFoundException {
        Server server = null;
        try {
            server = Bukkit.getServer();
        } catch (LinkageError ignored) {
            // Bukkit server may be absent in isolated test environments.
        }
        return loadClass(
                name,
                StudioDamageBridge.class.getClassLoader(),
                server == null ? null : server.getClass().getClassLoader(),
                Thread.currentThread().getContextClassLoader(),
                ClassLoader.getSystemClassLoader()
        );
    }
    static Class<?> loadClass(String name, ClassLoader... candidates) throws ClassNotFoundException {
        ClassNotFoundException last = null;
        for (int i = 0; i < candidates.length; i++) {
            ClassLoader loader = candidates[i];
            if (loader == null) continue;
            boolean duplicate = false;
            for (int j = 0; j < i; j++) {
                if (candidates[j] == loader) {
                    duplicate = true;
                    break;
                }
            }
            if (duplicate) continue;
            try {
                return Class.forName(name, false, loader);
            } catch (ClassNotFoundException e) {
                last = e;
            }
        }
        throw last != null ? last : new ClassNotFoundException(name);
    }
    private static Binding binding() {
        Binding value = binding;
        if (value != null) return value;
        synchronized (StudioDamageBridge.class) {
            value = binding;
            if (value != null) return value;
            ReflectiveOperationException last = null;
            for (String base : new String[]{"com.dragonversez", "com.dragonminez"}) {
                try {
                    Class<?> api = loadClass(base + ".api.ExternalSkillRuntimeAPI");
                    Method hurt = null;
                    for (Method m : api.getMethods()) if (m.getName().equals("hurtAtContact") && m.getParameterCount() == 5) hurt = m;
                    boolean contact = hurt != null;
                    if (!contact) for (Method m : api.getMethods()) if (m.getName().equals("hurt") && m.getParameterCount() == 5) hurt = m;
                    if (hurt == null) throw new NoSuchMethodException("DMZ precise hurt");
                    Class<?> attacker = hurt.getParameterTypes()[0], target = hurt.getParameterTypes()[1];
                    value = new Binding(base, hurt, loadClass(base + ".api.CombatTargetingAPI").getMethod(contact ? "canHitAtContact" : "isHostileTarget", attacker, target),
                            loadClass(base + ".api.attributes.ExternalCombatantAPI").getMethod("getHealth", target), hurt.getParameterTypes()[4]);
                    binding = value; return value;
                } catch (ClassNotFoundException e) {
                    last = e;
                } catch (ReflectiveOperationException | LinkageError e) {
                    throw new IllegalStateException("当前服务端缺少兼容的 DMZ 战斗 API", e);
                }
            }
            throw new IllegalStateException("当前服务端缺少兼容的 DMZ 战斗 API", last);
        }
    }
    private static final class Binding {
        final String basePackage;
        final Method hurt, hostile, health;
        final Map<String, Object> kinds;
        Binding(String basePackage, Method hurt, Method hostile, Method health, Class<?> kindClass) {
            this.basePackage = basePackage;
            this.hurt = hurt;
            this.hostile = hostile;
            this.health = health;
            Map<String, Object> map = new HashMap<String, Object>();
            Object[] constants = kindClass.getEnumConstants();
            if (constants != null) {
                for (Object constant : constants) {
                    map.put(constant.toString(), constant);
                }
            }
            this.kinds = Collections.unmodifiableMap(map);
        }
    }

    /** Java 8-bytecode adapter to JDK 9+ StackWalker (bounded to immediate caller frames, SHOW_REFLECT_FRAMES). */
    private static final class StackWalkerAdapter {
        private final Object walker;
        private final MethodHandle walkHandle;
        private final Function<Stream<?>, Boolean> checkCaller;

        private StackWalkerAdapter(Object walker, MethodHandle walkHandle, final MethodHandle getClassNameHandle) {
            this.walker = walker;
            this.walkHandle = walkHandle;
            this.checkCaller = new Function<Stream<?>, Boolean>() {
                @Override
                public Boolean apply(Stream<?> stream) {
                    Iterator<?> it = stream.iterator();
                    boolean insideBridge = false;
                    int inspected = 0;
                    while (it.hasNext() && inspected < 8) {
                        inspected++;
                        Object frame = it.next();
                        String className;
                        try {
                            className = (String) getClassNameHandle.invoke(frame);
                        } catch (Throwable e) {
                            return Boolean.FALSE;
                        }
                        if (className == null) continue;
                        if (className.equals(BRIDGE_CLASS) || className.startsWith(BRIDGE_CLASS + "$")) {
                            insideBridge = true;
                            continue;
                        }
                        if (insideBridge) {
                            return Boolean.valueOf(isAllowedCallerClass(className));
                        }
                    }
                    return Boolean.FALSE;
                }
            };
        }

        boolean isAllowedHurtCaller() {
            try {
                return Boolean.TRUE.equals(walkHandle.invoke(walker, checkCaller));
            } catch (Throwable ignored) {
                return StudioDamageBridge.isAllowedHurtCaller(Thread.currentThread().getStackTrace());
            }
        }

        @SuppressWarnings({"unchecked", "rawtypes"})
        static StackWalkerAdapter create() {
            try {
                Class<?> walkerClass = Class.forName("java.lang.StackWalker");
                Class<?> optionClass = Class.forName("java.lang.StackWalker$Option");
                Class<?> frameClass = Class.forName("java.lang.StackWalker$StackFrame");
                Object showReflect = Enum.valueOf((Class<? extends Enum>) optionClass, "SHOW_REFLECT_FRAMES");
                Method getInstance = walkerClass.getMethod("getInstance", optionClass);
                Object walker = getInstance.invoke(null, showReflect);
                MethodHandles.Lookup lookup = MethodHandles.publicLookup();
                MethodHandle walkHandle = lookup.findVirtual(
                        walkerClass, "walk", MethodType.methodType(Object.class, Function.class)
                );
                MethodHandle getClassNameHandle = lookup.findVirtual(
                        frameClass, "getClassName", MethodType.methodType(String.class)
                );
                return new StackWalkerAdapter(walker, walkHandle, getClassNameHandle);
            } catch (Throwable unavailableOnJava8) {
                return null;
            }
        }
    }
}
