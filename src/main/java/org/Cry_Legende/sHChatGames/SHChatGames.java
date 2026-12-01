package org.Cry_Legende.sHChatGames;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.Cry_Legende.sHChatGames.network.NetBus;
import org.Cry_Legende.sHChatGames.network.ShNetworkBus;
import org.Cry_Legende.sHChatGames.network.WinsDatabase;
import org.Cry_Legende.sHChatGames.utils.ActionLog;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.logging.Level;

public class SHChatGames extends JavaPlugin implements Listener, TabExecutor {
    // Lue aussi par le fil du bus et les fils asynchrones : remplacée en entier à chaque rechargement
    private volatile FileConfiguration config;
    private FileConfiguration messages;
    private List<String> words;
    private final Random random = new Random();
    // Lu par le thread de chat (asynchrone) et écrit par le thread principal
    private volatile Game currentGame = null;
    private BukkitTask timeoutTask;
    private BukkitTask scheduleTask;
    // Heure (ms) du prochain lancement prévu par ce serveur, 0 s'il n'en planifie pas
    private volatile long nextGameAt;
    // Non nul seulement avec SHNetwork : un seul jeu pour tout le réseau, victoires en base
    private NetworkGames net;

    /** Sections de contenu de config.yml : les exemples du jar n'y sont jamais ajoutés. */
    private static final String[] CONFIG_CONTENT = {"games.craft.items", "rewards", "reward_log_names"};

    private static final Set<String> GAME_TYPES = new LinkedHashSet<>(List.of("type", "unreverse", "solve", "sequence", "click", "craft"));

    /** Objet à crafter : matériau attendu et nom affiché aux joueurs. */
    private record CraftTarget(Material material, String name) {
    }

    // Objets du jeu « craft », relus à chaque rechargement
    private volatile List<CraftTarget> craftTargets = List.of();

    /** Résultat d'une tentative de lancement. */
    private enum Start { STARTED, TOO_FEW_PLAYERS, NO_GAME_ENABLED, NOT_PLAYABLE, NOT_LEADER, BUSY, UNKNOWN_TYPE }

    /** Énoncé d'un jeu : ce qui est affiché et ce qui est attendu. */
    private record Puzzle(String type, String content, String answer) {
    }

    /** Groupe de récompenses tiré au sort : sa clé dans config.yml et ses commandes. */
    record Reward(String key, List<String> commands) {
    }

    private File winsFile;
    private FileConfiguration winsConfig;
    // winsConfig est lu/écrit par le chat (async), les clics (principal) et PlaceholderAPI : tout passe par ce verrou
    private final Object winsLock = new Object();
    private final Object winsFileLock = new Object();
    private long winsSeq;
    private long winsWrittenSeq;
    // Meilleur temps de chaque joueur sur chaque jeu (sans le réseau)
    private PersonalBests bests;

    @Override
    public void onEnable() {
        // Chargement à chaud (PlugMan) : les permissions de plugin.yml ne sont pas enregistrées, shcgclick serait refusé
        for (org.bukkit.permissions.Permission p : getPluginMeta().getPermissions()) {
            if (getServer().getPluginManager().getPermission(p.getName()) == null) getServer().getPluginManager().addPermission(p);
        }
        config = loadOrJar("config.yml", CONFIG_CONTENT);
        messages = loadOrJar("messages.yml");
        checkSounds();
        loadWords();
        loadCraftTargets();
        loadWins();
        bests = new PersonalBests(this);
        bests.load();
        getServer().getPluginManager().registerEvents(this, this);
        PluginCommand cmd = getCommand("shchatgames");
        if (cmd != null) cmd.setExecutor(this);
        PluginCommand clickCmd = getCommand("shcgclick");
        if (clickCmd != null) clickCmd.setExecutor(this);
        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            new ShChatGamesExpansion(this).register();
        }
        enableNetwork();
        // Avec SHNetwork, seul le meneur planifie les jeux : le planificateur démarre quand il est désigné
        if (net == null) scheduleNext();
    }

    @Override
    public void onDisable() {
        if (timeoutTask != null) timeoutTask.cancel();
        if (net != null) {
            net.disable();
        } else {
            saveWins();
            if (bests != null) bests.saveNow();
        }
    }

    /**
     * Passe en mode réseau si SHNetwork est installé et 'reseau.actif' est vrai. Les classes qui touchent à SHNetwork
     * ne sont résolues qu'ici : sans lui, rien n'est chargé et le plugin garde son fonctionnement d'origine.
     */
    private void enableNetwork() {
        if (!config.getBoolean("reseau.actif", true)) return;
        if (!Bukkit.getPluginManager().isPluginEnabled("SHNetwork")) return;
        WinsDatabase db = null;
        try {
            NetBus bus = ShNetworkBus.open();
            db = new WinsDatabase(
                config.getString("reseau.base-de-donnees.url"),
                config.getString("reseau.base-de-donnees.utilisateur"),
                config.getString("reseau.base-de-donnees.mot-de-passe"),
                Math.max(250, config.getInt("reseau.base-de-donnees.delai-ms", 3000)));
            NetworkGames games = new NetworkGames(this, bus, db, config.getString("reseau.canal", "chatgames"));
            net = games;
            games.enable();
            getLogger().info("SHNetwork détecté : un seul jeu du chat pour tout le réseau, victoires en base.");
        } catch (RuntimeException | LinkageError e) {
            net = null;
            if (db != null) db.close();
            getLogger().log(Level.SEVERE, "SHNetwork présent mais inutilisable, jeux locaux à ce serveur : " + e);
        }
    }

    /** Appelé par le meneur quand il est désigné : le planificateur repart d'un délai neuf. */
    void startScheduler() {
        stopScheduler();
        scheduleNext();
    }

    /** Appelé quand ce serveur n'est plus meneur. */
    void stopScheduler() {
        if (scheduleTask != null) {
            scheduleTask.cancel();
            scheduleTask = null;
        }
        nextGameAt = 0L;
    }

    FileConfiguration config() {
        return config;
    }

    /**
     * Fichier du dossier du plugin, complété des options nouvelles du jar ({@link FichierConfig}). Illisible au
     * démarrage : les valeurs du jar servent jusqu'au prochain reload.
     */
    private FileConfiguration loadOrJar(String name, String... content) {
        try {
            return FichierConfig.charger(this, name, content);
        } catch (IOException | InvalidConfigurationException e) {
            getLogger().warning(name + " illisible, valeurs du jar utilisées : " + e.getMessage());
            YamlConfiguration jar = new YamlConfiguration();
            try (InputStream in = getResource(name)) {
                if (in != null) {
                    jar = YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
                }
            } catch (IOException ignored) {
                // pas de copie dans le jar : configuration vide
            }
            return jar;
        }
    }

    /** Signale dans la console un son de config.yml inconnu (faute de frappe, son renommé par Minecraft). */
    private void checkSounds() {
        for (String key : new String[] {"game_start_sound", "game_win_sound", "game_win_others_sound"}) {
            String raw = config.getString(key, "");
            if (!raw.isBlank() && !raw.trim().equalsIgnoreCase("none")) {
                NomsJeu.son(raw, getLogger(), "config.yml (" + key + ")");
            }
        }
    }

    /** Texte de messages.yml (ou, à défaut, celui du jar). */
    private String message(String key) {
        String raw = messages.getString(key);
        return ChatColor.translateAlternateColorCodes('&', raw != null ? raw : key);
    }

    private void loadWins() {
        winsFile = new File(getDataFolder(), "wins.yml");
        if (!winsFile.exists()) saveResource("wins.yml", false);
        winsConfig = YamlConfiguration.loadConfiguration(winsFile);
    }

    /** Écriture synchrone (arrêt du plugin). */
    private void saveWins() {
        String data;
        long seq;
        synchronized (winsLock) {
            data = winsConfig.saveToString();
            seq = ++winsSeq;
        }
        writeWins(data, seq);
    }

    /** L'instantané est pris sous le verrou, l'écriture du fichier part hors du thread appelant. */
    private void saveWinsAsync() {
        String data;
        long seq;
        synchronized (winsLock) {
            data = winsConfig.saveToString();
            seq = ++winsSeq;
        }
        Bukkit.getScheduler().runTaskAsynchronously(this, () -> writeWins(data, seq));
    }

    private void writeWins(String data, long seq) {
        synchronized (winsFileLock) {
            if (seq < winsWrittenSeq) return; // un instantané plus récent a déjà été écrit
            // Fichier temporaire puis remplacement : un arrêt en plein milieu ne tronque pas wins.yml
            File tmp = new File(winsFile.getParentFile(), winsFile.getName() + ".tmp");
            try {
                Files.writeString(tmp.toPath(), data, StandardCharsets.UTF_8);
                Files.move(tmp.toPath(), winsFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                winsWrittenSeq = seq;
            } catch (IOException e) {
                getLogger().warning("Impossible de sauvegarder wins.yml: " + e.getMessage());
            }
        }
    }

    int incrementWins(String player) {
        int wins;
        synchronized (winsLock) {
            wins = winsConfig.getInt(player, 0) + 1;
            winsConfig.set(player, wins);
        }
        saveWinsAsync();
        return wins;
    }

    int getWins(String player) {
        synchronized (winsLock) {
            return winsConfig.getInt(player, 0);
        }
    }

    /** Victoires d'un joueur connecté : celles du réseau (base) avec SHNetwork, wins.yml sinon. */
    int getWins(Player player) {
        return net != null ? net.wins(player.getUniqueId()) : getWins(player.getName());
    }

    private void scheduleNext() {
        String intervalStr = config.getString("interval", "300-300").trim();
        int delaySec;
        try {
            if (intervalStr.contains("-")) {
                String[] p = intervalStr.split("-");
                int a = Integer.parseInt(p[0].trim());
                int b = Integer.parseInt(p[1].trim());
                int min = Math.min(a, b);
                int max = Math.max(a, b);
                delaySec = random.nextInt(max - min + 1) + min;
            } else {
                delaySec = Integer.parseInt(intervalStr);
            }
        } catch (RuntimeException e) {
            // Un « interval » illisible ne doit pas arrêter définitivement les jeux
            getLogger().warning("Valeur 'interval' invalide (" + intervalStr + "), 300 s utilisées.");
            delaySec = 300;
        }
        delaySec = Math.max(1, delaySec);
        scheduleIn(delaySec * 20L);
    }

    private void scheduleIn(long ticks) {
        nextGameAt = System.currentTimeMillis() + ticks * 50L;
        scheduleTask = Bukkit.getScheduler().runTaskLater(this, () -> {
            if (net != null) {
                // Plus meneur : le planificateur s'arrête, le nouveau meneur prend la suite
                if (!net.isLeader()) return;
                // Le jeu d'un meneur précédent n'est pas fini : on attend sa fin plus la marge, sans entamer un nouvel intervalle
                long wait = net.waitBeforeStartMs();
                if (wait > 0) {
                    scheduleIn(wait / 50L + 1L);
                    return;
                }
            }
            startRandomGame();
            scheduleNext();
        }, ticks);
    }

    private void loadWords() {
        File file = new File(getDataFolder(), config.getString("words-file", "words.yml"));
        if (!file.exists()) saveResource(config.getString("words-file", "words.yml"), false);
        words = new ArrayList<>();
        try (var br = new java.io.BufferedReader(new java.io.FileReader(file))) {
            String line;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (!line.isEmpty()) words.add(line);
            }
        } catch (IOException e) {
            getLogger().warning("Impossible de lire le fichier de mots: " + e.getMessage());
        }
    }

    /** Lit games.craft.items : un matériau inconnu ou qui n'est pas un objet est signalé en console et ignoré. */
    private void loadCraftTargets() {
        List<CraftTarget> targets = new ArrayList<>();
        var section = config.getConfigurationSection("games.craft.items");
        if (section != null) {
            for (String key : section.getKeys(false)) {
                Material material = Material.matchMaterial(key);
                String name = section.getString(key, "");
                if (material == null || !material.isItem() || material.isAir()) {
                    getLogger().warning("games.craft.items : matériau inconnu « " + key + " », ignoré.");
                } else if (name.isBlank()) {
                    getLogger().warning("games.craft.items : « " + key + " » n'a pas de nom affiché, ignoré.");
                } else {
                    targets.add(new CraftTarget(material, name));
                }
            }
        }
        craftTargets = List.copyOf(targets);
    }

    /** Pour « clic » et « craft », la réponse est interne (jeton, matériau) : on affiche l'énoncé à la place. */
    static boolean hidesAnswer(String type) {
        return type.equals("click") || type.equals("craft");
    }

    private void startRandomGame() {
        startGame(null, false);
    }

    /**
     * Lance un jeu. {@code forcedType} vient de /shchatgames start (null = tirage au hasard parmi enabled_games) ;
     * {@code forced} ignore min-players et refuse de remplacer un jeu en cours.
     */
    private Start startGame(String forcedType, boolean forced) {
        // Avec SHNetwork, seul le meneur lance des jeux
        if (net != null && !net.isLeader()) return Start.NOT_LEADER;
        if (!forced && playersCount() < config.getInt("min-players", 1)) return Start.TOO_FEW_PLAYERS;
        if (forced && (net != null ? net.isRunning() : currentGame != null)) return Start.BUSY;
        String type;
        if (forcedType != null) {
            if (!GAME_TYPES.contains(forcedType)) return Start.UNKNOWN_TYPE;
            type = forcedType;
        } else {
            List<String> types = config.getStringList("enabled_games");
            if (types.isEmpty()) return Start.NO_GAME_ENABLED;
            type = types.get(random.nextInt(types.size())).toLowerCase(Locale.ROOT);
        }
        Puzzle puzzle = makePuzzle(type);
        if (puzzle == null) return Start.NOT_PLAYABLE;
        String content = puzzle.content(), answer = puzzle.answer();

        if (net != null) {
            // Le meneur publie le jeu : tous les serveurs, le sien compris, l'affichent à partir du message
            return net.start(type, content, answer) ? Start.STARTED : Start.NOT_LEADER;
        }

        final Game game = new Game(type, content, answer, System.currentTimeMillis());
        currentGame = game;
        if (timeoutTask != null) timeoutTask.cancel();

        // On crée une copie finale pour le scheduler
        // Pour "click" et "craft", la réponse est interne : on n'affiche jamais sa valeur.
        final String finalAnswer = hidesAnswer(type) ? content : answer;

        timeoutTask = Bukkit.getScheduler().runTaskLater(this, () -> {
            // claimGame : si un joueur vient de gagner, le délai écoulé ne s'annonce pas en plus
            if (claimGame(game)) {
                broadcast("games." + type + ".timeout", Map.of(
                    "%GAME_CONTENT%", content,
                    "%ANSWER%", finalAnswer
                ));
            }
        }, Math.max(1, config.getInt("game_timeout_seconds", 60)) * 20L);

        if (type.equals("click")) {
            broadcastClickable("games.click.start", content, answer);
        } else {
            broadcast("games." + type + ".start", Map.of("%GAME_CONTENT%", content));
        }
        playSoundAll("game_start_sound");
        return Start.STARTED;
    }

    /** Joueurs comptés pour min-players : tout le réseau avec SHNetwork, ce serveur sinon. */
    private int playersCount() {
        return net != null ? net.online() : Bukkit.getOnlinePlayers().size();
    }

    /** Tire l'énoncé d'un jeu ; null si le jeu est impossible (aucun mot chargé) ou inconnu. */
    private Puzzle makePuzzle(String type) {
        String content, answer;

        switch (type) {
            case "type":
                answer = content = getRandomWord();
                if (content.isEmpty()) return null; // aucun mot chargé : partie impossible à gagner
                break;
            case "unreverse":
                String w = getRandomWord();
                if (w.isEmpty()) return null;
                content = new StringBuilder(w).reverse().toString();
                answer = w;
                break;
            case "solve":
                int maxNumber = Math.max(1, config.getInt("games.solve.max_number"));
                int a = random.nextInt(maxNumber) + 1;
                int b = random.nextInt(maxNumber) + 1;
                char op;
                int res;
                int pick = random.nextInt(3);
                if (pick == 0) {
                    op = '+';
                    res = a + b;
                } else if (pick == 1) {
                    op = '-';
                    if (b > a) {
                        int t = a;
                        a = b;
                        b = t;
                    }
                    res = a - b;
                } else {
                    op = 'x';
                    int maxFactor = Math.max(1, config.getInt("games.solve.max_factor"));
                    a = random.nextInt(maxFactor) + 1;
                    b = random.nextInt(maxFactor) + 1;
                    res = a * b;
                }
                content = a + " " + op + " " + b;
                answer = String.valueOf(res);
                break;
            case "sequence":
                int startNum = random.nextInt(Math.max(1, config.getInt("games.sequence.max_start"))) + 1;
                int minStep = Math.max(1, config.getInt("games.sequence.min_step"));
                int maxStep = Math.max(minStep, config.getInt("games.sequence.max_step"));
                int step = random.nextInt(maxStep - minStep + 1) + minStep;
                int terms = Math.max(1, config.getInt("games.sequence.shown_terms"));
                int seqType = random.nextInt(2); // 0 = addition, 1 = multiplication
                StringBuilder sb = new StringBuilder();
                int current = startNum;

                for (int i = 0; i < terms; i++) {
                    sb.append(current).append(", ");
                    if (seqType == 0) current += step;
                    else current *= 2; // On reste sur x2 pour éviter des nombres trop grands
                }
                sb.append("?");
                content = sb.toString();
                answer = String.valueOf(current);
                break;
            case "click":
                content = pickClickSymbol();
                // Jeton aléatoire : impossible à deviner ou à taper à l'avance dans le chat.
                answer = UUID.randomUUID().toString().substring(0, 8);
                break;
            case "craft":
                List<CraftTarget> targets = craftTargets;
                if (targets.isEmpty()) return null; // aucun objet valable dans games.craft.items
                CraftTarget target = targets.get(random.nextInt(targets.size()));
                content = target.name();
                answer = target.material().name();
                break;
            default:
                return null;
        }
        return new Puzzle(type, content, answer);
    }

    @EventHandler
    public void onChat(AsyncPlayerChatEvent e) {
        // Avec SHNetwork, la réponse est jugée ici et envoyée au meneur, qui désigne l'unique gagnant du réseau
        if (net != null) {
            net.onChat(e.getPlayer(), e.getMessage());
            return;
        }
        // On crée une copie locale de l'objet du jeu en cours.
        // C'est crucial car cela "capture" l'état du jeu au moment de l'événement.
        final Game game = this.currentGame;

        // Si aucun jeu n'est en cours, ou si la réponse est fausse, on s'arrête.
        // "click" et "craft" ne se gagnent jamais par le chat : leur réponse est interne (jeton, matériau).
        if (game == null || hidesAnswer(game.type) || !e.getMessage().equalsIgnoreCase(game.answer)) {
            tellLate(e.getPlayer(), e.getMessage());
            return;
        }

        if (!claimGame(game)) { // Un autre joueur a gagné au même instant.
            tellLate(e.getPlayer(), e.getMessage());
            return;
        }
        handleWin(e.getPlayer(), game);
    }

    /**
     * Jeu « craft » : le premier joueur qui fabrique l'objet demandé gagne. Fil du joueur (monde ou région) :
     * sans jeu de craft en cours, on sort avant de lire quoi que ce soit.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCraft(CraftItemEvent e) {
        String target = net != null ? net.craftTarget() : craftTarget(currentGame);
        if (target == null || !(e.getWhoClicked() instanceof Player p)) return;
        ItemStack result = e.getCurrentItem();
        if (result == null || !result.getType().name().equals(target)) return;
        // Seul l'objet ordinaire compte : un objet du même matériau personnalisé par un plugin (nom, modèle) non
        if (result.hasItemMeta() || !craftHappens(e, result)) return;
        if (net != null) {
            net.onCraft(p, target);
            return;
        }
        final Game game = this.currentGame;
        if (!target.equals(craftTarget(game)) || !claimGame(game)) return;
        handleWin(p, game);
    }

    /** Matériau attendu si {@code game} est un jeu de craft, null sinon. */
    private static String craftTarget(Game game) {
        return game != null && game.type.equals("craft") ? game.answer : null;
    }

    /**
     * Vrai si ce clic sur la case du résultat fabrique vraiment l'objet. L'événement part aussi sur des clics que le
     * jeu refuse ensuite sans rien fabriquer : curseur occupé par un autre objet, barre d'action occupée, inventaire plein.
     */
    private static boolean craftHappens(CraftItemEvent e, ItemStack result) {
        return switch (e.getAction()) {
            case PICKUP_ALL, PICKUP_HALF, PICKUP_SOME, PICKUP_ONE, HOTBAR_SWAP, DROP_ALL_SLOT, DROP_ONE_SLOT -> true;
            case MOVE_TO_OTHER_INVENTORY -> hasRoom(e.getWhoClicked().getInventory(), result);
            default -> false;
        };
    }

    /** Place pour au moins un objet dans l'inventaire principal et la barre d'action (là où va un shift-clic). */
    private static boolean hasRoom(PlayerInventory inventory, ItemStack item) {
        for (ItemStack slot : inventory.getStorageContents()) {
            if (slot == null || slot.getType().isAir()) return true;
            if (slot.getAmount() < slot.getMaxStackSize() && slot.isSimilar(item)) return true;
        }
        return false;
    }

    /**
     * Termine le jeu de façon atomique : seul le premier appelant reçoit true.
     * C'est ce qui empêche les victoires multiples (chat asynchrone + clics simultanés).
     */
    private synchronized boolean claimGame(Game game) {
        if (currentGame != game) return false;
        currentGame = null;
        return true;
    }

    /** Dernière victoire d'un jeu à réponse écrite : réponse, gagnant, moment. */
    record Win(String answer, String winner, long at) {

        /** Vrai si {@code message}, écrit par {@code player} à {@code now}, est cette réponse donnée trop tard. */
        boolean isLateAnswer(String player, String message, long now, int seconds) {
            return message.equalsIgnoreCase(answer) && !player.equals(winner) && now - at <= seconds * 1000L;
        }
    }

    private volatile Win lastWin;

    /** Bonne réponse d'un jeu que quelqu'un vient de gagner : le dit à ce joueur seul. */
    private void tellLate(Player p, String message) {
        Win last = lastWin;
        if (last == null || !message.equalsIgnoreCase(last.answer())) return; // le cas courant : un message ordinaire
        Bukkit.getScheduler().runTask(this, () -> {
            // Lu ici, sur le fil principal : le gagnant d'une course au même instant l'a écrit avant
            Win win = lastWin;
            if (win == null || !p.isOnline() || !win.isLateAnswer(p.getName(), message, System.currentTimeMillis(),
                    config.getInt("late_answer.seconds", 15))) return;
            for (String line : config.getStringList("late_answer.message")) {
                p.sendMessage(ChatColor.translateAlternateColorCodes('&', line.replace("%PLAYER%", win.winner())));
            }
        });
    }

    private void handleWin(Player winner, Game game) {
        String player = winner.getName();
        if (!hidesAnswer(game.type)) lastWin = new Win(game.answer, player, System.currentTimeMillis());
        long millis = Math.max(0L, System.currentTimeMillis() - game.startTime);
        String timeStr = BestTime.seconds(millis);
        int wins = incrementWins(player);
        BestTime best = recordsEnabled() ? bests.record(winner.getUniqueId(), game.type, millis) : null;
        // Pour "click" et "craft", game.answer est interne : on affiche l'énoncé (symbole, nom de l'objet) à la place.
        String shownAnswer = hidesAnswer(game.type) ? game.content : game.answer;
        Map<String, String> vars = Map.of(
            "%PLAYER%", player,
            "%ANSWER%", shownAnswer,
            "%GAME_CONTENT%", game.content,
            "%TIME%", timeStr,
            "%WINS%", String.valueOf(wins)
        );

        Bukkit.getScheduler().runTask(this, () -> {
            broadcastWin("games." + game.type + ".win", vars, winner.getUniqueId(), recordLines(best, game.type));
            playWinSounds(winner.getUniqueId());
            runRewards(winner, game.type);
        });
    }

    void broadcast(String path, Map<String, String> vars) {
        for (String line : config.getStringList(path)) {
            String msg = line;
            for (var entry : vars.entrySet()) msg = msg.replace(entry.getKey(), entry.getValue());
            Bukkit.broadcastMessage(ChatColor.translateAlternateColorCodes('&', msg));
        }
    }

    /** Vrai si le gagnant voit son temps et son meilleur temps (section record de config.yml). */
    boolean recordsEnabled() {
        return config.getBoolean("record.actif", true);
    }

    /**
     * Lignes du temps personnel pour le gagnant : record.premier, record.nouveau ou record.normal de config.yml.
     * Liste vide si {@code best} est null (fonction coupée, base injoignable).
     */
    List<String> recordLines(BestTime best, String type) {
        if (best == null) return List.of();
        String game = config.getString("games." + type + ".log_name", type);
        List<String> lines = new ArrayList<>();
        for (String line : config.getStringList("record." + best.messageKey())) {
            lines.add(line.replace("%TIME%", BestTime.seconds(best.millis()))
                .replace("%BEST%", BestTime.seconds(best.best()))
                .replace("%OLD%", BestTime.seconds(Math.max(0L, best.before())))
                .replace("%ECART%", best.gap())
                .replace("%GAME%", game));
        }
        return lines;
    }

    /**
     * Annonce de victoire : la même pour tous, et pour le gagnant, s'il est sur ce serveur, avec ses lignes de temps
     * personnel juste après la dernière ligne non vide de l'annonce.
     */
    void broadcastWin(String path, Map<String, String> vars, UUID winner, List<String> extra) {
        if (extra.isEmpty() || Bukkit.getPlayer(winner) == null) {
            broadcast(path, vars);
            return;
        }
        List<String> lines = new ArrayList<>();
        for (String line : config.getStringList(path)) {
            String msg = line;
            for (var entry : vars.entrySet()) msg = msg.replace(entry.getKey(), entry.getValue());
            lines.add(ChatColor.translateAlternateColorCodes('&', msg));
        }
        int at = lines.size();
        while (at > 0 && ChatColor.stripColor(lines.get(at - 1)).isBlank()) at--;
        List<String> personal = new ArrayList<>(lines.subList(0, at));
        for (String line : extra) personal.add(ChatColor.translateAlternateColorCodes('&', line));
        personal.addAll(lines.subList(at, lines.size()));
        for (Player p : Bukkit.getOnlinePlayers()) {
            for (String line : p.getUniqueId().equals(winner) ? personal : lines) p.sendMessage(line);
        }
        for (String line : lines) Bukkit.getConsoleSender().sendMessage(line);
    }

    /**
     * Diffuse un message dont le %GAME_CONTENT% est un bouton cliquable.
     * Le clic exécute /shcgclick <token> ; le token est aléatoire et jamais affiché,
     * donc impossible de gagner en tapant la commande à la main.
     */
    void broadcastClickable(String path, String symbol, String token) {
        String coloredSymbol = ChatColor.translateAlternateColorCodes('&', symbol);
        String hover = ChatColor.translateAlternateColorCodes('&',
            config.getString("games.click.hover", "&aCliquez vite !"));

        for (String line : config.getStringList(path)) {
            String colored = ChatColor.translateAlternateColorCodes('&', line);
            int idx = colored.indexOf("%GAME_CONTENT%");
            if (idx < 0) {
                Bukkit.broadcastMessage(colored);
                continue;
            }
            String before = colored.substring(0, idx);
            String after = colored.substring(idx + "%GAME_CONTENT%".length());

            LegacyComponentSerializer legacy = LegacyComponentSerializer.legacySection();
            Component button = legacy.deserialize(coloredSymbol)
                .clickEvent(ClickEvent.runCommand("/shcgclick " + token))
                .hoverEvent(HoverEvent.showText(legacy.deserialize(hover)));
            // Racine vide : le style de « before » ne déborde pas sur le bouton ni sur « after »
            Bukkit.broadcast(Component.empty()
                .append(legacy.deserialize(before))
                .append(button)
                .append(legacy.deserialize(after)));
        }
    }

    private String pickClickSymbol() {
        List<String> symbols = config.getStringList("games.click.symbols");
        if (symbols.isEmpty()) return "&f&l[ &e&l⬜&f&l ]";
        return symbols.get(random.nextInt(symbols.size()));
    }

    private void handleClick(CommandSender sender, String[] args) {
        if (!(sender instanceof Player p)) return;
        if (net != null) {
            // Avec SHNetwork, le clic valable part vers le meneur, qui désigne l'unique gagnant du réseau
            if (!net.onClick(p, args.length >= 1 ? args[0] : null)) sendTooLate(p);
            return;
        }
        final Game game = this.currentGame;
        boolean valid = args.length >= 1 && game != null
            && game.type.equals("click") && game.answer.equals(args[0]);

        if (!valid || !claimGame(game)) {
            sendTooLate(p);
            return;
        }
        handleWin(p, game);
    }

    void sendTooLate(Player p) {
        for (String line : config.getStringList("games.click.too_late")) {
            p.sendMessage(ChatColor.translateAlternateColorCodes('&', line));
        }
    }

    /** Joue à tous les joueurs de ce serveur le son de la clé {@code key}. */
    void playSoundAll(String key) {
        for (Player p : Bukkit.getOnlinePlayers()) playSound(p, key);
    }

    /**
     * Fin d'un jeu gagné : le gagnant, s'il est sur ce serveur, entend game_win_sound ; les autres joueurs
     * entendent game_win_others_sound (vide par défaut : un jeu du chat revient trop souvent pour sonner chez tous).
     */
    void playWinSounds(UUID winner) {
        for (Player p : Bukkit.getOnlinePlayers()) {
            playSound(p, p.getUniqueId().equals(winner) ? "game_win_sound" : "game_win_others_sound");
        }
    }

    /** Son de la clé {@code key} de config.yml, avec {@code key}_volume et {@code key}_pitch ; vide ou none = aucun son. */
    void playSound(Player p, String key) {
        Sound sound = sound(config.getString(key, ""));
        if (sound == null) return;
        p.playSound(p.getLocation(), sound,
            (float) config.getDouble(key + "_volume", 1.0), (float) config.getDouble(key + "_pitch", 1.0));
    }

    /** Son lu en config : ancien nom (ENTITY_PLAYER_LEVELUP) ou clé (minecraft:entity.player.levelup). */
    static Sound sound(String raw) {
        if (raw == null || raw.isBlank() || raw.trim().equalsIgnoreCase("none")) return null;
        // Sans journal : un son inconnu est signalé une fois au chargement (checkSounds), pas à chaque joueur
        return NomsJeu.son(raw, null, null);
    }

    /** Tire au hasard un groupe de récompenses ; null s'il n'y en a aucun. */
    Reward pickReward() {
        var section = config.getConfigurationSection("rewards");
        if (section == null) return null;
        List<String> keys = new ArrayList<>(section.getKeys(false));
        if (keys.isEmpty()) return null;
        String rewardKey = keys.get(random.nextInt(keys.size()));
        return new Reward(rewardKey, config.getStringList("rewards." + rewardKey));
    }

    private void runRewards(Player player, String gameType) {
        Reward reward = pickReward();
        if (reward == null) return;
        String rewardKey = reward.key();
        List<String> chosen = reward.commands();
        Bukkit.getScheduler().runTask(this, () -> {
            boolean given = false;
            for (String cmd : chosen) {
                if (getServer().dispatchCommand(getServer().getConsoleSender(),
                        cmd.replace("%PLAYER%", player.getName()).replace("%player%", player.getName()))) {
                    given = true;
                }
            }
            if (given) logWin(player.getName(), gameType, rewardKey);
        });
    }

    /** Une ligne SHLogs par gagnant, écrite une fois ses commandes de récompense acceptées. */
    void logWin(String player, String gameType, String rewardKey) {
        String line = config.getString("win_log_format", "%PLAYER% -> gagne le jeu du chat « %GAME% » (%REWARD%)")
            .replace("%PLAYER%", player)
            .replace("%GAME%", config.getString("games." + gameType + ".log_name", gameType))
            .replace("%REWARD%", config.getString("reward_log_names." + rewardKey, "récompense " + rewardKey));
        ActionLog.write(this, config.getString("log_file", "gagnants"), line);
    }

    private String getRandomWord() {
        return words.isEmpty() ? "" : words.get(random.nextInt(words.size()));
    }

    private static final List<String> ADMIN_SUBCOMMANDS = List.of("reload", "start", "import", "status");

    /** Permission de chaque sous-commande d'admin. */
    private static String permission(String sub) {
        return "shchatgames.admin." + sub;
    }

    /** Sous-commandes que l'expéditeur a le droit d'utiliser. */
    private List<String> usableSubcommands(CommandSender s) {
        List<String> usable = new ArrayList<>();
        for (String sub : ADMIN_SUBCOMMANDS) {
            if (s.hasPermission(permission(sub))) usable.add(sub);
        }
        return usable;
    }

    @Override
    public boolean onCommand(CommandSender s, Command c, String l, String[] a) {
        if (c.getName().equalsIgnoreCase("shcgclick")) {
            handleClick(s, a);
            return true;
        }
        List<String> usable = usableSubcommands(s);
        if (usable.isEmpty()) {
            s.sendMessage(message("no_permission"));
            return true;
        }
        String sub = a.length > 0 ? a[0].toLowerCase(Locale.ROOT) : "";
        if (!usable.contains(sub)) {
            s.sendMessage(message("usage").replace("%SUBCOMMANDS%", String.join("|", usable)));
            return true;
        }
        switch (sub) {
            case "start" -> commandStart(s, a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : null);
            case "import" -> commandImport(s);
            case "status" -> commandStatus(s);
            default -> commandReload(s);
        }
        return true;
    }

    /** Cause d'une erreur de lecture, sur une ligne, sans le nom du fichier ajouté par FichierConfig. */
    private static String readError(Exception e) {
        Throwable read = e instanceof InvalidConfigurationException && e.getCause() instanceof InvalidConfigurationException
            ? e.getCause() : e;
        Throwable cause = read.getCause() != null ? read.getCause() : read;
        String text = String.valueOf(cause.getMessage()).replaceAll("\\s+", " ").trim();
        return text.length() > 200 ? text.substring(0, 200) + "..." : text;
    }

    /**
     * /shchatgames reload : config.yml et messages.yml sont d'abord lus en mode strict. Si l'un est invalide, rien
     * n'est remplacé. Le planificateur repart avec le nouvel intervalle ; la liste de mots est relue.
     */
    private void commandReload(CommandSender s) {
        FileConfiguration newConfig;
        FileConfiguration newMessages;
        String file = "config.yml";
        try {
            newConfig = FichierConfig.charger(this, file, CONFIG_CONTENT);
            file = "messages.yml";
            newMessages = FichierConfig.charger(this, file);
        } catch (IOException | InvalidConfigurationException e) {
            String error = readError(e);
            getLogger().warning("Rechargement refusé, configuration précédente gardée (" + file + " : " + error + ").");
            s.sendMessage(message("reload_error").replace("%FILE%", file).replace("%ERROR%", error));
            return;
        }
        config = newConfig;
        messages = newMessages;
        checkSounds();
        loadWords();
        loadCraftTargets();
        // Avec SHNetwork, seul le meneur planifie : le planificateur repart quand ce serveur est désigné
        if (net == null || net.isLeader()) {
            startScheduler();
        }
        s.sendMessage(message("reload_success"));
    }

    /** /shchatgames status : jeu en cours, prochain lancement, joueurs comptés contre min-players. */
    private void commandStatus(CommandSender s) {
        int minPlayers = config.getInt("min-players", 1);
        String mode;
        String game;
        int players;
        if (net != null) {
            mode = message(net.isLeader() ? "status_mode_leader" : "status_mode_follower");
            String type = net.shownType();
            game = type == null ? message("status_no_game")
                : message("status_game").replace("%TYPE%", type)
                    .replace("%SECONDS%", String.valueOf((net.shownRemainingMs() + 999L) / 1000L));
            players = net.online();
        } else {
            mode = message("status_mode_local");
            Game current = currentGame;
            long left = current == null ? 0L : Math.max(0L,
                current.startTime + Math.max(1, config.getInt("game_timeout_seconds", 60)) * 1000L - System.currentTimeMillis());
            game = current == null ? message("status_no_game")
                : message("status_game").replace("%TYPE%", current.type)
                    .replace("%SECONDS%", String.valueOf((left + 999L) / 1000L));
            players = Bukkit.getOnlinePlayers().size();
        }
        long wait = nextGameAt - System.currentTimeMillis();
        String next = nextGameAt == 0L ? message("status_no_schedule")
            : message("status_next").replace("%SECONDS%", String.valueOf(Math.max(0L, (wait + 999L) / 1000L)));
        s.sendMessage(message("status_line1").replace("%MODE%", mode).replace("%GAME%", game));
        s.sendMessage(message("status_line2").replace("%NEXT%", next)
            .replace("%PLAYERS%", String.valueOf(players)).replace("%MIN%", String.valueOf(minPlayers)));
    }

    /** /shchatgames start [jeu] : lance un jeu tout de suite, sans tenir compte de min-players. */
    private void commandStart(CommandSender s, String type) {
        Start result = startGame(type, true);
        switch (result) {
            case STARTED -> s.sendMessage(message("start_success"));
            case BUSY -> s.sendMessage(message("start_busy"));
            case NOT_LEADER -> s.sendMessage(message("start_not_leader"));
            case UNKNOWN_TYPE -> s.sendMessage(message("start_unknown_type").replace("%TYPES%", String.join(", ", GAME_TYPES)));
            default -> s.sendMessage(message("start_impossible"));
        }
    }

    /** /shchatgames import : reprend les victoires de wins.yml dans la base du réseau. */
    private void commandImport(CommandSender s) {
        if (net == null) {
            s.sendMessage(message("import_unavailable"));
            return;
        }
        Map<String, Integer> snapshot = new LinkedHashMap<>();
        synchronized (winsLock) {
            for (String name : winsConfig.getKeys(false)) snapshot.put(name, winsConfig.getInt(name, 0));
        }
        net.importWins(snapshot, counts -> {
            if (counts == null) {
                s.sendMessage(message("import_error"));
            } else {
                s.sendMessage(message("import_success")
                    .replace("%IMPORTED%", String.valueOf(counts[0]))
                    .replace("%PRESENT%", String.valueOf(counts[1])));
            }
        });
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String l, String[] a) {
        if (a.length == 0 || c.getName().equalsIgnoreCase("shcgclick")) return List.of();
        List<String> options = new ArrayList<>();
        if (a.length == 1) {
            options.addAll(usableSubcommands(s));
        } else if (a.length == 2 && a[0].equalsIgnoreCase("start") && s.hasPermission(permission("start"))) {
            options.addAll(GAME_TYPES);
        }
        String typed = a[a.length - 1].toLowerCase(Locale.ROOT);
        options.removeIf(o -> !o.startsWith(typed));
        return options;
    }

    private static class Game {
        final String type, content, answer;
        final long startTime;

        Game(String t, String c, String a, long s) {
            type = t;
            content = c;
            answer = a;
            startTime = s;
        }
    }

    public static class ShChatGamesExpansion extends PlaceholderExpansion {
        private final SHChatGames plugin;

        public ShChatGamesExpansion(SHChatGames plugin) {
            this.plugin = plugin;
        }

        @Override
        public boolean persist() {
            return true;
        }

        @Override
        public boolean canRegister() {
            return true;
        }

        @Override
        public String getIdentifier() {
            return "shchatgames";
        }

        @Override
        public String getAuthor() {
            return plugin.getPluginMeta().getAuthors().get(0);
        }

        @Override
        public String getVersion() {
            return plugin.getPluginMeta().getVersion();
        }

        @Override
        public String onPlaceholderRequest(Player player, String identifier) {
            if (player == null) return "";
            if (identifier.equals("wins")) return String.valueOf(plugin.getWins(player));
            return null;
        }
    }
}
