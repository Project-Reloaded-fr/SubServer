package com.stackmc.subserver.worldgen;

import com.infernalsuite.asp.api.AdvancedSlimePaperAPI;
import com.infernalsuite.asp.api.exceptions.CorruptedWorldException;
import com.infernalsuite.asp.api.exceptions.NewerFormatException;
import com.infernalsuite.asp.api.exceptions.UnknownWorldException;
import com.infernalsuite.asp.api.exceptions.WorldLoadedException;
import com.infernalsuite.asp.api.loaders.SlimeLoader;
import com.infernalsuite.asp.api.world.SlimeWorld;
import com.infernalsuite.asp.api.world.properties.SlimeProperties;
import com.infernalsuite.asp.api.world.properties.SlimePropertyMap;
import com.stackmc.subserver.SubServer;
import org.bukkit.Bukkit;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.Scanner;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class SWMUtils {
    private static final Pattern TEMPORARY_WORLD = Pattern.compile("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}_(.+\\.slime)");
    private static String slimeFolder = null;
    public static AdvancedSlimePaperAPI getSlimePlugin() {
        return AdvancedSlimePaperAPI.instance();
    }

    public static SlimePropertyMap getDefaultProperties() {
        SlimePropertyMap properties = new SlimePropertyMap();

        properties.setValue(SlimeProperties.DIFFICULTY, "normal");
        properties.setValue(SlimeProperties.SPAWN_X, 0);
        properties.setValue(SlimeProperties.SPAWN_Y, 100);
        properties.setValue(SlimeProperties.SPAWN_Z, 0);

        return properties;
    }

    @NotNull
    public static String getWorldSlimeFolder() {
        if (slimeFolder != null) {
            return slimeFolder;
        }

        try {
            File src = new File("plugins/SlimeWorldManager/sources.yml");
            Scanner myReader = new Scanner(src);
            String read = "file:";
            while(!(myReader.nextLine().equals(read))) {
                myReader.nextLine();
            }
            String data = myReader.nextLine();
            String[] dataSplit = data.split(":");
            String dataPart = dataSplit[1];
            String[] folderNameSplit = dataPart.split(" ");
            slimeFolder = folderNameSplit[1];
            myReader.close();
            return slimeFolder;
        } catch (FileNotFoundException e) {
            Bukkit.getLogger().severe("§cLa source n'existe pas.");
            return "";
        }
    }

    public static void deleteLeftoverWorlds() {
        File folder = new File(getWorldSlimeFolder());
        File[] files = folder.listFiles();
        if (files == null) return;

        int deleted = 0;
        for (File file : files) {
            Matcher matcher = TEMPORARY_WORLD.matcher(file.getName());
            if (!matcher.matches() || !new File(folder, matcher.group(1)).isFile()) continue;
            if (file.delete()) deleted++;
            else Bukkit.getLogger().warning("Impossible de supprimer le monde temporaire " + file.getName());
        }
        if (deleted > 0) Bukkit.getLogger().info(deleted + " mondes temporaires restants supprimés.");
    }

    public static void loadWorld(String worldName, boolean readOnly) throws UnknownWorldException, IOException, CorruptedWorldException, NewerFormatException, WorldLoadedException {
        SlimeLoader loader = SubServer.loader;

        // Temporary (non-savable) worlds must be loaded read-only: ASP only persists
        // non-read-only worlds (see isReadOnly() guards in SlimeLevelInstance#save and
        // SWPlugin#onDisable). Otherwise the server saves them back to disk on shutdown,
        // re-creating the .slime file right after Instance#close deletes it.
        // note that this method should be called asynchronously
        SlimeWorld world = getSlimePlugin().readWorld(loader, worldName, readOnly, getDefaultProperties());

        // note that this method must be called synchronously
        getSlimePlugin().loadWorld(world, true);
    }
}
