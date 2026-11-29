package org.Cry_Legende.sHChatGames;

import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.UUID;

/**
 * Meilleur temps de chaque joueur sur chaque jeu, sans le réseau : records.yml (uuid.jeu = millisecondes).
 * Lu et écrit par le chat (asynchrone), les clics et les crafts : tout passe par un verrou, l'écriture se fait hors du
 * fil principal.
 */
final class PersonalBests {

    private final SHChatGames plugin;
    private final File file;
    private final Object lock = new Object();
    private final Object fileLock = new Object();
    private YamlConfiguration data = new YamlConfiguration();
    private long seq;
    private long writtenSeq;

    PersonalBests(SHChatGames plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "records.yml");
    }

    void load() {
        synchronized (lock) {
            data = file.exists() ? YamlConfiguration.loadConfiguration(file) : new YamlConfiguration();
        }
    }

    /** Compte une victoire de {@code millis} ms sur {@code type} et rend la comparaison avec le meilleur temps d'avant. */
    BestTime record(UUID player, String type, long millis) {
        String path = player + "." + type;
        BestTime time;
        String snapshot;
        long mySeq;
        synchronized (lock) {
            long before = data.contains(path) ? data.getLong(path) : -1L;
            time = new BestTime(millis, before);
            if (time.kind() == BestTime.Kind.NORMAL) return time;
            data.set(path, time.best());
            snapshot = data.saveToString();
            mySeq = ++seq;
        }
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> write(snapshot, mySeq));
        return time;
    }

    /** Meilleur temps en millisecondes, -1 si le joueur n'a jamais gagné ce jeu. */
    long best(UUID player, String type) {
        String path = player + "." + type;
        synchronized (lock) {
            return data.contains(path) ? data.getLong(path) : -1L;
        }
    }

    /** Arrêt du plugin : dernière écriture, sur le fil qui arrête. */
    void saveNow() {
        String snapshot;
        long mySeq;
        synchronized (lock) {
            snapshot = data.saveToString();
            mySeq = ++seq;
        }
        write(snapshot, mySeq);
    }

    private void write(String snapshot, long mySeq) {
        synchronized (fileLock) {
            if (mySeq < writtenSeq) return; // un instantané plus récent est déjà écrit
            File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
            try {
                Files.writeString(tmp.toPath(), snapshot);
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                writtenSeq = mySeq;
            } catch (IOException e) {
                plugin.getLogger().warning("Impossible de sauvegarder records.yml: " + e.getMessage());
            }
        }
    }
}
