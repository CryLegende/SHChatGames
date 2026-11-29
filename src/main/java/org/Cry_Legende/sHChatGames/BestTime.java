package org.Cry_Legende.sHChatGames;

import java.util.Locale;

/**
 * Temps d'une victoire comparé au meilleur temps du gagnant sur ce jeu. Aucun appel à Bukkit.
 *
 * @param millis temps de cette victoire
 * @param before meilleur temps avant cette victoire, -1 si c'est la première
 */
record BestTime(long millis, long before) {

    enum Kind { FIRST, RECORD, NORMAL }

    Kind kind() {
        if (before < 0) return Kind.FIRST;
        return millis < before ? Kind.RECORD : Kind.NORMAL;
    }

    /** Meilleur temps après cette victoire. */
    long best() {
        return before < 0 ? millis : Math.min(before, millis);
    }

    /** Clé du texte dans la section record de config.yml. */
    String messageKey() {
        return switch (kind()) {
            case FIRST -> "premier";
            case RECORD -> "nouveau";
            case NORMAL -> "normal";
        };
    }

    /** Écart avec le meilleur temps, calculé sur les temps arrondis affichés (3.00 - 1.04 = 1.96). */
    String gap() {
        long centis = Math.round(millis / 10.0) - Math.round(best() / 10.0);
        return String.format(Locale.ROOT, "%.2f", Math.max(0L, centis) / 100.0);
    }

    /** Même écriture que %TIME% dans les annonces de victoire (secondes, deux décimales). */
    static String seconds(long millis) {
        return String.format(Locale.ROOT, "%.2f", Math.round(Math.max(0L, millis) / 10.0) / 100.0);
    }
}
