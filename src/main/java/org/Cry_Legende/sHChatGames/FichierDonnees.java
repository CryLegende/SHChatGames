package org.Cry_Legende.sHChatGames;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.logging.Logger;

/** Un fichier de données du plugin (victoires, records) : jamais coupé par un arrêt, jamais écrasé parce qu'il est illisible. */
final class FichierDonnees {

    private FichierDonnees() {
    }

    /**
     * Le contenu du fichier, vide s'il n'existe pas. Illisible (une faute en le modifiant à la main), il est gardé sous le nom
     * {@code <fichier>.illisible} : l'écriture suivante l'aurait remplacé par un fichier presque vide.
     */
    static YamlConfiguration lire(File file, Logger logger) {
        YamlConfiguration yaml = new YamlConfiguration();
        if (!file.isFile()) {
            return yaml;
        }
        try {
            yaml.load(file);
        } catch (IOException | InvalidConfigurationException e) {
            File kept = new File(file.getAbsoluteFile().getParentFile(), file.getName() + ".illisible");
            try {
                Files.move(file.toPath(), kept.toPath(), StandardCopyOption.REPLACE_EXISTING);
                logger.severe(file.getName() + " est illisible : il est gardé sous le nom " + kept.getName() + " et un fichier neuf commence."
                    + " Pour le reprendre, serveur éteint : corriger la faute, puis lui rendre son nom.");
            } catch (IOException move) {
                logger.severe(file.getName() + " est illisible et n'a pas pu être mis de côté (" + move.getMessage() + ") : il sera remplacé.");
            }
        }
        return yaml;
    }

    /** Écrit par un fichier temporaire puis un remplacement : un arrêt en cours d'écriture ne laisse jamais un fichier coupé. */
    static void ecrire(File file, String content) throws IOException {
        File parent = file.getAbsoluteFile().getParentFile();
        parent.mkdirs();
        Path temp = new File(parent, file.getName() + ".tmp").toPath();
        try {
            Files.writeString(temp, content, StandardCharsets.UTF_8);
            try {
                Files.move(temp, file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
