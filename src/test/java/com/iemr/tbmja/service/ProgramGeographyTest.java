package com.iemr.tbmja.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.DefaultResourceLoader;

import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The STOP-TB states / districts / blocks file that limits the dashboard's geography. */
class ProgramGeographyTest {

    @Test
    void shippedFileListsTheSheet() {
        ProgramGeography p = new ProgramGeography(new DefaultResourceLoader(), "classpath:geography/stoptb_program_geography.csv");
        assertTrue(p.limited());
        assertEquals(10, p.states().size());
        assertEquals(27, p.districts().size());
        // 77 blocks with a Nikshay TU; Devadurga is two TUs, Varla has none.
        assertEquals(78, p.tus().size());
        assertTrue(p.tus().containsAll(Set.of(1352L, 1353L)));
    }

    @Test
    void parsesCommentsQuotesAndRowsWithoutATu() throws Exception {
        ProgramGeography p = ProgramGeography.parse(new StringReader("""
                # comment
                state_id,state,district_id,district,block,tu_id,tu_name
                6,Madhya Pradesh,165,Barwani,Varla,,
                5,Karnataka,151,"Raichur, KA",Devadurga,1352,DEODURGA 1
                """));
        assertEquals(Set.of(6L, 5L), p.states());
        assertEquals(Set.of(165L, 151L), p.districts());
        assertEquals(Set.of(1352L), p.tus());
        assertEquals("t.x IN (1352)", p.levelCond(4, "s.x", "d.x", "t.x"));
        assertEquals("AND d.x IN (165,151)", p.andIn("d.x", p.districts()));
    }

    @Test
    void anUnterminatedQuoteRejectsTheFile() {
        assertThrows(IllegalStateException.class, () -> ProgramGeography.parse(new StringReader("""
                state_id,state,district_id,district,block,tu_id,tu_name
                6,Madhya Pradesh,165,Barwani,Varla,,
                4,"Jharkhand,108,Ranchi,Kanke,900,KANKE
                """)));
    }

    @Test
    void emptySettingMeansNoLimitAndAnEmptyFileIsAnError() {
        ProgramGeography all = new ProgramGeography(new DefaultResourceLoader(), "");
        assertFalse(all.limited());
        assertNull(all.levelCond(0, "a", "b", "c"));
        assertEquals("", all.andIn("a", all.states()));
        assertThrows(IllegalStateException.class, () -> ProgramGeography.parse(new StringReader("state_id\n")));
    }

    @Test
    void reloadPicksUpAnEditedFileAndKeepsTheOldOneWhenTheNewOneIsBroken(@TempDir Path dir) throws Exception {
        Path f = dir.resolve("geo.csv");
        String header = "state_id,state,district_id,district,block,tu_id,tu_name\n";
        Files.writeString(f, header + "5,Karnataka,151,Raichur,Manvi,1355,Manvi\n");
        ProgramGeography p = new ProgramGeography(new DefaultResourceLoader(), "file:" + f);
        assertEquals(Set.of(1355L), p.tus());

        // a block added to the sheet shows after the next nightly reload
        Files.writeString(f, header + "5,Karnataka,151,Raichur,Manvi,1355,Manvi\n5,Karnataka,151,Raichur,Devadurga,1352,DEODURGA 1\n");
        assertTrue(p.reload());
        assertEquals(Set.of(1355L, 1352L), p.tus());

        // a broken or missing file keeps what was loaded
        Files.writeString(f, header);
        assertFalse(p.reload());
        Files.delete(f);
        assertFalse(p.reload());
        assertEquals(Set.of(1355L, 1352L), p.tus());
        assertEquals("t IN (1355,1352)", p.levelCond(2, "s", "d", "t"));

        assertTrue(ProgramGeography.all().reload());
    }
}
