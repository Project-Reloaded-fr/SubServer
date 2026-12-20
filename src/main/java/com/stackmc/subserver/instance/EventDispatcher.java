package com.stackmc.subserver.instance;

import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.*;
import java.util.function.Consumer;

public class EventDispatcher {

    private final Set<Dispatchable> listeners = new HashSet<>();
    private volatile Map<Class<? extends Event>,List<Consumer<Event>>> routes=Map.of();

    public void dispatchEvent(Event event) {
        for(Consumer<Event> consumer:routes.getOrDefault(event.getClass(),List.of()))consumer.accept(event);
    }

    public synchronized void registerListener(Listener listener) {
        listeners.add(new Dispatchable(listener));
        rebuild();
    }

    public synchronized void unregisterListener(Listener listener) {
        listeners.removeIf(dispatchable -> dispatchable.listener.equals(listener));
        rebuild();
    }
    private void rebuild(){
        Map<Class<? extends Event>,List<Consumer<Event>>> next=new HashMap<>();
        for(var listener:listeners)listener.mappings.forEach((type,handlers)->next.computeIfAbsent(type,k->new ArrayList<>()).addAll(handlers));
        next.replaceAll((type,handlers)->List.copyOf(handlers));routes=Map.copyOf(next);
    }

    private static class Dispatchable {
        private final Listener listener;
        private final Map<Class<? extends Event>, List<Consumer<Event>>> mappings = new HashMap<>();

        public Dispatchable(Listener listener) {
            this.listener = listener;

            this.createMappings();
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Dispatchable)) return false;
            return listener.equals(((Dispatchable) o).listener);
        }

        @Override
        public int hashCode() {
            return listener.hashCode();
        }

        private void createMappings() {
            for (Method method : listener.getClass().getDeclaredMethods()) {
                if (method.isAnnotationPresent(EventHandler.class)) {
                    Class<?>[] parameters = method.getParameterTypes();

                    if (parameters.length != 1) {
                        throw new IllegalArgumentException("Method " + method.getName() + " in " + listener.getClass().getName() + " has @EventHandler annotation but does not have exactly one parameter");
                    }
                    if (!Event.class.isAssignableFrom(parameters[0])) {
                        throw new IllegalArgumentException("Method " + method.getName() + " in " + listener.getClass().getName() + " has @EventHandler annotation but the parameter is not a subclass of Event");
                    }

                    Class<? extends Event> eventClass = parameters[0].asSubclass(Event.class);
                    method.setAccessible(true);
                    this.mappings.computeIfAbsent(eventClass, k -> new ArrayList<>()).add(event -> {
                        try {
                            method.invoke(this.listener, event);
                        } catch (IllegalAccessException | InvocationTargetException e) {
                            throw new RuntimeException(e);
                        }
                    });
                }
            }
        }
    }
}
