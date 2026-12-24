<div align="center">

<img src="assets/logo.png" alt="SkyHand" width="140">

# SHChatGames

*Mini-jeux de chat automatiques (mot à taper, mot à l'envers, calcul, suite, clic, craft) avec récompenses.*

<img src="https://img.shields.io/badge/Paper-26.4-f2a900?style=for-the-badge" alt="Paper 26.4"> <img src="https://img.shields.io/badge/Java-25-e76f00?style=for-the-badge" alt="Java 25"> <img src="https://img.shields.io/badge/SkyHand-Opale-3aa655?style=for-the-badge" alt="SkyHand Opale">

</div>

---

## Présentation

Mini-jeux de chat automatiques (mot à taper, mot à l'envers, calcul, suite, clic, craft) avec récompenses.

Le jeu « craft » annonce un objet (un Établi, un Coffre…) : le premier joueur qui le fabrique gagne. Les objets possibles et leur nom affiché sont dans `games.craft.items` ; seul l'objet ordinaire compte (pas un objet du même matériau personnalisé par un plugin), et un clic sur le résultat que le jeu refuse (inventaire plein, curseur ou barre d'action occupés) ne fait pas gagner.

Un seul jeu à la fois : si le staff en lance un avec `/shchatgames start`, le jeu automatique qui tombe pendant ce temps est sauté. Sur plusieurs bonnes réponses au même instant, une seule gagne.

Utilisé sur : **Opale**.

## Dépendances

- Optionnelles : `PlaceholderAPI` (la variable `%shchatgames_wins%`, victoires du joueur), `SHLogs`

## Logs

Chaque gagnant récompensé est écrit dans le fichier `gagnants` de SHLogs, avec le nom du jeu et la récompense reçue. Le texte de la ligne se règle avec `win_log_format`, le nom des jeux avec `log_name` et celui des récompenses avec `reward_log_names`. Sans SHLogs, la ligne est écrite dans la console.

## Réponse tardive

Un joueur qui tape la bonne réponse d'un jeu écrit (type, unreverse, solve, sequence) dans les `late_answer.seconds` secondes après la victoire d'un autre reçoit, à lui seul, `late_answer.message` (« Trop tard, X a trouvé avant vous »).
Un jeu fini sans gagnant donne la réponse quand la question ne la montre pas : mot à l'envers, calcul, suite (`games.<jeu>.timeout`, variable `%ANSWER%`).

## Temps personnel

Après une victoire, le gagnant seul reçoit, juste après l'annonce, une ligne de la section `record` de `config.yml` : `premier` (première victoire sur ce jeu), `nouveau` (meilleur temps battu, avec l'ancien) ou `normal` (son temps, son record et l'écart). Aucun classement n'est affiché. Les meilleurs temps sont dans `records.yml` (uuid, jeu, millisecondes).

## Commandes

| Commande | Alias | Description | Permission |
|---|---|---|---|
| `/shchatgames reload` | — | Relit la configuration, les messages et la liste de mots ; relance le planificateur avec le nouvel `interval`. Si `config.yml` ou `messages.yml` est invalide, rien n'est remplacé. | `shchatgames.admin.reload` |
| `/shchatgames start [jeu]` | — | Lance un jeu tout de suite (`type`, `unreverse`, `solve`, `sequence`, `click`, `craft`). | `shchatgames.admin.start` |
| `/shchatgames status` | — | Jeu en cours, prochain lancement et joueurs comptés contre `min-players`. | `shchatgames.admin.status` |
| `/shcgclick` | — | Commande interne déclenchée par le clic sur la case. | `shchatgames.play` |

## Permissions

| Permission | Description | Par défaut |
|---|---|---|
| `shchatgames.admin` | Toutes les sous-commandes de `/shchatgames`. | `op` |
| `shchatgames.admin.reload` | `/shchatgames reload`. | `op` |
| `shchatgames.admin.start` | `/shchatgames start`. | `op` |
| `shchatgames.admin.status` | `/shchatgames status`. | `op` |
| `shchatgames.play` | Permet de participer au mini-jeu du clic. | `true` |

## Configuration

Fichiers par défaut, avec des valeurs d'exemple. Cliquez sur un fichier pour l'ouvrir :

<pre>
plugins/SHChatGames/
├── <a href="src/main/resources/config.yml">config.yml</a>
├── <a href="src/main/resources/messages.yml">messages.yml</a>
├── <a href="src/main/resources/words.yml">words.yml</a>     un mot par ligne
├── wins.yml      victoires de chaque joueur (créé par le plugin)
└── records.yml   meilleur temps de chaque joueur à chaque jeu (créé par le plugin)
</pre>

Rendu illisible par une faute à la main, `wins.yml` ou `records.yml` est gardé sous le nom `<fichier>.illisible`, jamais écrasé.

## Compilation

Java 25 et Maven :

```bash
mvn clean package
```

Le pom parent et les classes communes viennent de [SHSocle](https://github.com/CryLegende/SHSocle) : `mvn install` dans son dossier avant la première compilation.

Le jar est généré dans `target/`.

---

<div align="center">

<sub>Développé par <b>Cry_Legende</b> pour le serveur <b>SkyHand</b> · Tous droits réservés</sub>

</div>
