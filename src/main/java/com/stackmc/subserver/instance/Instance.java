package com.stackmc.subserver.instance;

import com.infernalsuite.asp.api.exceptions.CorruptedWorldException;
import com.infernalsuite.asp.api.exceptions.NewerFormatException;
import com.infernalsuite.asp.api.exceptions.UnknownWorldException;
import com.infernalsuite.asp.api.exceptions.WorldLoadedException;
import com.stackmc.subserver.SubServer;
import com.stackmc.subserver.events.InstanceChatEvent;
import com.stackmc.subserver.events.InstanceJoinEvent;
import com.stackmc.subserver.events.InstanceQuitEvent;
import com.stackmc.subserver.worldgen.SWMUtils;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.Listener;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Collectors;

@RequiredArgsConstructor
@Getter
public class Instance {

    @Getter private static final Set<Instance> instances = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final Map<UUID,Instance> worldOwners=new java.util.concurrent.ConcurrentHashMap<>();
    private volatile boolean closed;

    public static Instance getInstance(World world) {
        if(world==null)return null;
        Instance cached=worldOwners.get(world.getUID());
        if(cached!=null&&instances.contains(cached)&&!cached.closed)return cached;
        for(Instance instance:instances)if(!instance.closed)for(InstanciableWorld candidate:instance.worlds)if(candidate.getWorld().equals(world)) {
            worldOwners.put(world.getUID(),instance);return instance;
        }
        return null;
    }

    public static Instance getInstance(String name) {
        return instances.stream().filter(instance -> instance.getName().contains(name)).findAny().orElse(null);
    }

    private final String name;
    private final SubServer plugin;
    private final InstanceType type;
    private final List<InstanciableWorld> worlds = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final Set<OfflinePlayer> offlinePlayers = new HashSet<>();
    private final UUID uniqueId = UUID.randomUUID();
    @Setter private InstanceState state = InstanceState.INIT;

    @Getter
    @RequiredArgsConstructor
    public static class InstanciableWorld {
        private final World world;
        private final boolean savable;
    }

    public InstanciableWorld getInstanciableWorld(String worldName) {
        return worlds.stream()
                .filter(instanciableWorld -> instanciableWorld.getWorld().getName().equals(worldName))
                .findAny()
                .orElse(null);
    }

    private final EventDispatcher eventDispatcher = new EventDispatcher();

    public void register() {
        instances.add(this);
        for(var world:worlds)worldOwners.put(world.getWorld().getUID(),this);
    }

    public void registerListener(Listener listener) {
        eventDispatcher.registerListener(listener);
    }

    public void unregisterListener(Listener listener) {
        eventDispatcher.unregisterListener(listener);
    }

    public void dispatchEvent(Event event) {
        eventDispatcher.dispatchEvent(event);
    }

    public void close() {
        if(closed)return;closed=true;
        Location fallback = Bukkit.getWorlds().get(0).getSpawnLocation();

        worlds.forEach(world -> {
            World bukkitWorld = world.getWorld();
            worldOwners.remove(bukkitWorld.getUID(),this);
            String worldName = bukkitWorld.getName();

            // unloadWorld renvoie false (et laisse le monde en mémoire) tant qu'il
            // reste des joueurs dedans : on évacue tout le monde réellement présent,
            // pas seulement les joueurs trackés par l'instance.
            new ArrayList<>(bukkitWorld.getPlayers()).forEach(player -> player.teleport(fallback));

            if (!Bukkit.unloadWorld(bukkitWorld, true)) {
                Bukkit.getLogger().warning("Impossible de décharger le monde " + worldName
                        + " : il reste encore chargé en mémoire (joueurs restants ou WorldUnloadEvent annulé).");
                return;
            }

            if (!world.isSavable()) {
                // Don't let one failed deletion abort the cleanup of the remaining
                // worlds/instances during onDisable.
                try {
                    SWMUtils.deleteWorld(worldName);
                } catch (RuntimeException e) {
                    Bukkit.getLogger().warning("Impossible de supprimer le monde temporaire " + worldName + " : " + e.getMessage());
                }
            }
        });

        worlds.clear();
        offlinePlayers.clear();
        instances.remove(this);
        plugin.getInstanceFactory().removeInstance(this);
    }

    public void loadWorld(String worldName, boolean isSavable, @Nullable Consumer<String> callback) {
        final Consumer<String> finalCallback = (callback == null ? (s -> {}) : callback);

        String destWorldName;
        if (isSavable) {
            destWorldName = worldName;
        } else {
            destWorldName = getUniqueId().toString() + "_" + worldName;
        }

        File src = new File(SWMUtils.getWorldSlimeFolder() + File.separator + worldName + ".slime");
        File dest = new File( SWMUtils.getWorldSlimeFolder() + File.separator + destWorldName + ".slime");

        long startTime = System.currentTimeMillis();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                if (!isSavable) {
                    Files.copy(src.toPath(), dest.toPath());
                }
                var decoded=SWMUtils.getSlimePlugin().readWorld(SubServer.loader,destWorldName,!isSavable,SWMUtils.getDefaultProperties());
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if(closed){if(!isSavable)Bukkit.getScheduler().runTaskAsynchronously(plugin,()->SWMUtils.deleteWorld(destWorldName));return;}
                    try {
                        SWMUtils.getSlimePlugin().loadWorld(decoded,true);
                        World world=Bukkit.getWorld(destWorldName);
                        if(world==null)throw new IllegalStateException("World mount did not publish "+destWorldName);
                        addWorld(world,isSavable);
                        finalCallback.accept("Monde " + destWorldName + " chargé en " +(System.currentTimeMillis()-startTime)+"ms.");
                    }catch(Exception failure){finalCallback.accept("§cUne erreur est survenue lors du chargement du monde : "+failure.getMessage());}
                });
            }catch(Exception failure){Bukkit.getScheduler().runTask(plugin,()->finalCallback.accept("§cUne erreur est survenue lors de la lecture du monde : "+failure.getMessage()));}
        });
    }

    public void addWorld(World world, boolean isSavable) {
        worlds.add(new InstanciableWorld(world,isSavable));
        if(instances.contains(this))worldOwners.put(world.getUID(),this);
    }

    public void joinInstance(Player player) {
        InstanceJoinEvent event = new InstanceJoinEvent(this, player);
        Bukkit.getPluginManager().callEvent(event);

        if (event.isCancelled()) {
            return;
        }

        Instance oldInstance = Instance.getInstance(player.getWorld());
        if(oldInstance != null) oldInstance.quitInstance(player);
        getPlayers().forEach(target -> {
            player.showPlayer(plugin, target);
            target.showPlayer(plugin, player);
        });
        offlinePlayers.add(player);
        player.teleport(worlds.get(0).getWorld().getSpawnLocation());

        //PlayerJoinEvent event = new PlayerJoinEvent(player," ");
        //this.dispatchEvent(event);
    }

    public void joinInstance(Player player, World world) {
        InstanceJoinEvent event = new InstanceJoinEvent(this, player);
        Bukkit.getPluginManager().callEvent(event);

        if (event.isCancelled()) {
            return;
        }

        Instance oldInstance = Instance.getInstance(player.getWorld());
        if(oldInstance != null) oldInstance.quitInstance(player);
        getPlayers().forEach(target -> {
            player.showPlayer(plugin, target);
            target.showPlayer(plugin, player);
        });
        offlinePlayers.add(player);
        player.teleport(getInstanciableWorld(world.getName()).getWorld().getSpawnLocation());
    }

    public void quitInstance(Player player) {
        InstanceQuitEvent event = new InstanceQuitEvent(this, player);
        Bukkit.getPluginManager().callEvent(event);

        if (event.isCancelled()) {
            return;
        }

        getPlayers().forEach(target -> {
            player.hidePlayer(plugin, target);
            target.hidePlayer(plugin, player);
        });
        offlinePlayers.remove(player);

        //PlayerQuitEvent event = new PlayerQuitEvent(player," ");
        //this.dispatchEvent(event);
    }

    public void sendMessage(String message) {
        if (message == null) return;
        getPlayers().forEach(receiver -> receiver.sendMessage(message));
    }

    public void sendMessage(Component message) {
        if (message == null) return;
        getPlayers().forEach(receiver -> receiver.sendMessage(message));
    }

    public List<Player> getPlayers() {
        return offlinePlayers.stream().filter(OfflinePlayer::isOnline).map(OfflinePlayer::getPlayer).collect(Collectors.toList());
    }
}
