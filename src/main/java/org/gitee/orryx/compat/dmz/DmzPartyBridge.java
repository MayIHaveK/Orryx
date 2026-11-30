package org.gitee.orryx.compat.dmz;

import org.bukkit.entity.Player;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Set;
import java.util.UUID;

/** Optional DMZ roster; protected releases retain only this private bridge's named entry point. */
public final class DmzPartyBridge {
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
    private static volatile Method members;
    private static volatile boolean resolved;
    private DmzPartyBridge() {}
    public static void clearCache() {
        synchronized (DmzPartyBridge.class) {
            members = null;
            resolved = false;
        }
    }
    @SuppressWarnings("unchecked")
    public static Set<UUID> members(Player player) {
        if (!resolved) {
            synchronized (DmzPartyBridge.class) {
                if (!resolved) {
                    Method found = null;
                    for (String className : new String[]{
                            "com.dragonversez.internal.studio.StudioPartySnapshot",
                            "com.dragonminez.internal.studio.StudioPartySnapshot"
                    }) {
                        try {
                            Class<?> bridge = StudioDamageBridge.loadClass(className);
                            for (Method method : bridge.getMethods()) {
                                if (method.getName().equals("members") && method.getParameterCount() == 1) {
                                    found = method;
                                    break;
                                }
                            }
                            if (found != null) break;
                        } catch (ClassNotFoundException ignored) { /* Older/non-DMZ servers retain their existing team providers. */ }
                    }
                    members = found;
                    resolved = true;
                }
            }
        }
        Method method = members;
        if (method == null) return Collections.emptySet();
        try {
            Method getHandle = GET_HANDLE.get(player.getClass());
            if (getHandle == null) throw new NoSuchMethodException(player.getClass().getName() + "#getHandle()");
            return (Set<UUID>) method.invoke(null, getHandle.invoke(player));
        } catch (ReflectiveOperationException e) { throw new IllegalStateException("DMZ party roster unavailable", e); }
    }
}
