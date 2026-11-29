package org.Cry_Legende.sHChatGames;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BestTimeTest {

    @Test
    void premiereVictoire() {
        BestTime t = new BestTime(4_120, -1);
        assertEquals(BestTime.Kind.FIRST, t.kind());
        assertEquals("premier", t.messageKey());
        assertEquals(4_120, t.best());
    }

    @Test
    void recordBattu() {
        BestTime t = new BestTime(2_910, 3_420);
        assertEquals(BestTime.Kind.RECORD, t.kind());
        assertEquals("nouveau", t.messageKey());
        assertEquals(2_910, t.best());
    }

    @Test
    void egaliteNEstPasUnRecord() {
        BestTime t = new BestTime(3_420, 3_420);
        assertEquals(BestTime.Kind.NORMAL, t.kind());
        assertEquals(3_420, t.best());
    }

    @Test
    void victoireSansRecord() {
        BestTime t = new BestTime(5_000, 3_420);
        assertEquals(BestTime.Kind.NORMAL, t.kind());
        assertEquals("normal", t.messageKey());
        assertEquals(3_420, t.best());
        assertEquals("1.58", t.gap());
        assertEquals("1.96", new BestTime(2_996, 1_043).gap());
    }

    @Test
    void memeEcritureQueLAnnonce() {
        assertEquals("3.42", BestTime.seconds(3_420));
        assertEquals("0.00", BestTime.seconds(-5));
    }
}
