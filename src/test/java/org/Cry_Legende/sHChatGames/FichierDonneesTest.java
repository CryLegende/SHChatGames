package org.Cry_Legende.sHChatGames;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** wins.yml et records.yml : une faute faite à la main ne coûte pas les données de tout le monde. */
class FichierDonneesTest {

    private static final Logger QUIET = Logger.getAnonymousLogger();

    static {
        QUIET.setUseParentHandlers(false);
    }

    @Test
    void anUnreadableFileIsKeptAside(@TempDir File dir) throws Exception {
        File wins = new File(dir, "wins.yml");
        String broken = "Bambiche2k: 12\ntastycrousty92i: '4\n";
        Files.writeString(wins.toPath(), broken, StandardCharsets.UTF_8);
        assertTrue(FichierDonnees.lire(wins, QUIET).getKeys(false).isEmpty());
        FichierDonnees.ecrire(wins, "Bambiche2k: 1\n");
        assertEquals(broken, Files.readString(new File(dir, "wins.yml.illisible").toPath(), StandardCharsets.UTF_8));
    }

    @Test
    void aGoodFileIsReadAndRewritten(@TempDir File dir) throws Exception {
        File wins = new File(dir, "wins.yml");
        assertTrue(FichierDonnees.lire(wins, QUIET).getKeys(false).isEmpty());
        YamlConfiguration data = new YamlConfiguration();
        data.set("Bambiche2k", 12);
        FichierDonnees.ecrire(wins, data.saveToString());
        assertEquals(12, FichierDonnees.lire(wins, QUIET).getInt("Bambiche2k"));
        assertFalse(new File(dir, "wins.yml.illisible").exists());
        assertFalse(new File(dir, "wins.yml.tmp").exists());
    }
}
