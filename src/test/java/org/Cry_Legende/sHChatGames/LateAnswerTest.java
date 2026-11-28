package org.Cry_Legende.sHChatGames;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LateAnswerTest {

    private final SHChatGames.Win win = new SHChatGames.Win("slime", "Bambiche2k", 1_000_000L);

    @Test
    void theRightAnswerJustAfterTheWinIsLate() {
        assertTrue(win.isLateAnswer("tastycrousty92i", "slime", 1_003_000L, 15));
        assertTrue(win.isLateAnswer("tastycrousty92i", "SLIME", 1_015_000L, 15));
    }

    @Test
    void theWinnerAWrongAnswerOrTooLongAfterIsNot() {
        assertFalse(win.isLateAnswer("Bambiche2k", "slime", 1_003_000L, 15));
        assertFalse(win.isLateAnswer("tastycrousty92i", "slim", 1_003_000L, 15));
        assertFalse(win.isLateAnswer("tastycrousty92i", "slime", 1_015_001L, 15));
    }
}
