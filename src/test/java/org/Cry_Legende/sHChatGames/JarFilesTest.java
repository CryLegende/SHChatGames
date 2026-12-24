package org.Cry_Legende.sHChatGames;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Les fichiers livrés : textes, jeux et mots employés par le code. */
class JarFilesTest {

    private static YamlConfiguration jar(String name) throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.load(new File("src/main/resources", name));
        return yaml;
    }

    @Test
    void everyTextTheCodeUsesIsInMessagesYml() throws Exception {
        YamlConfiguration messages = jar("messages.yml");
        String code = Files.readString(Path.of("src/main/java/org/Cry_Legende/sHChatGames/SHChatGames.java"), StandardCharsets.UTF_8);
        Matcher used = Pattern.compile("(?:send\\(s, |text\\()\"([a-z_0-9]+)\"").matcher(code);
        int count = 0;
        while (used.find()) {
            assertTrue(messages.isString(used.group(1)), used.group(1));
            count++;
        }
        assertTrue(count >= 12, "" + count);
    }

    @Test
    void everyGameIsEnabledAndHasItsTexts() throws Exception {
        YamlConfiguration config = jar("config.yml");
        assertEquals(List.copyOf(SHChatGames.GAME_TYPES), config.getStringList("enabled_games"));
        for (String type : SHChatGames.GAME_TYPES) {
            for (String when : List.of("start", "win", "timeout")) {
                assertFalse(config.getStringList("games." + type + "." + when).isEmpty(), type + "." + when);
            }
        }
        // Chaque groupe de récompenses a son nom pour les logs
        assertEquals(config.getConfigurationSection("rewards").getKeys(false), config.getConfigurationSection("reward_log_names").getKeys(false));
    }

    /** words.yml enregistré par le Bloc-notes, commenté par le staff : seuls les mots se jouent. */
    @Test
    void commentsAndEmptyLinesAreNotWords() throws Exception {
        assertEquals(List.of("vote", "île flottante"), SHChatGames.parseWords(List.of("\uFEFFvote ", "", "# animaux", "  île flottante", "   ")));
        List<String> delivered = SHChatGames.parseWords(Files.readAllLines(Path.of("src/main/resources/words.yml"), StandardCharsets.UTF_8));
        assertEquals("vote", delivered.getFirst());
        assertEquals(10, delivered.size());
    }
}
