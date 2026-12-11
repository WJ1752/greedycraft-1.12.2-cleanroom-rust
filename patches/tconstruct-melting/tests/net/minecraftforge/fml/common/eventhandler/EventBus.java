package net.minecraftforge.fml.common.eventhandler;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/** Only event delivery is a fixture; the runtime helper subscribes through the existing Forge API. */
public final class EventBus {
    private final List<Object> listeners = new ArrayList<Object>();
    public void register(Object listener) { listeners.add(listener); }
    public void unregister(Object listener) { listeners.remove(listener); }
    public int listenerCount() { return listeners.size(); }
    public boolean post(Object event) {
        for (Object listener : new ArrayList<Object>(listeners)) {
            for (Method method : listener.getClass().getMethods()) {
                if (!method.isAnnotationPresent(SubscribeEvent.class) || method.getParameterTypes().length != 1
                        || !method.getParameterTypes()[0].isInstance(event)) continue;
                try {
                    method.invoke(listener, event);
                } catch (IllegalAccessException e) {
                    throw new AssertionError(e);
                } catch (InvocationTargetException e) {
                    throw new AssertionError(e.getCause());
                }
            }
        }
        return false;
    }
}
