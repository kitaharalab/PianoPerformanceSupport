package jp.kthrlab.pianorollsample;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GazeReceiverTest {

    @Test
    void logsSongNameColorbarHideFeatureAndRateInCsv(@TempDir Path tempDir) throws Exception {
        GazeReceiver receiver = new GazeReceiver("Sub01", "COMPARISON");
        receiver.setLogDirectory(tempDir.toFile());
        receiver.setPhase("PRACTICE");
        receiver.setSongName("きらきら星 (Kirakira)");
        receiver.setColorbarHideState(false, 0.4);

        receiver.start(false, true);
        try {
            // 1. COMPARISON: hide feature disabled -> enabled=0, rate=0.00
            receiver.logFrame();

            // 2. PROPOSED with hide feature enabled, rate=0.00 (1st loop)
            receiver.setCondition("PROPOSED");
            receiver.setColorbarHideState(true, 0.0);
            receiver.logFrame();

            // 3. PROPOSED with hide feature enabled, rate=0.40 (3rd loop) and MIDI event
            receiver.setColorbarHideState(true, 0.4);
            receiver.logMidiEvent("NOTE_ON", 60, 100);

            // 4. PROPOSED with hide feature OFF -> enabled=0, rate=0.00, plus comma in song name
            receiver.setSongName("Song, With Comma");
            receiver.setColorbarHideState(false, 0.6);
            receiver.logMidiEvent("NOTE_OFF", 60, 0);
        } finally {
            receiver.stop();
        }

        File csvFile = receiver.getCurrentCsvFile();
        assertNotNull(csvFile);
        assertTrue(csvFile.exists());

        List<String> lines = Files.readAllLines(csvFile.toPath(), StandardCharsets.UTF_8);
        assertEquals(5, lines.size());

        assertEquals(
                "timestamp_ms,subject_id,condition,phase,event_type,gaze_norm_x,gaze_norm_y,gaze_valid,midi_note,midi_velocity,song_name,colorbar_hide_enabled,colorbar_hide_rate",
                lines.get(0)
        );

        String[] row1 = lines.get(1).split(",", -1);
        assertEquals(13, row1.length);
        assertEquals("Sub01", row1[1]);
        assertEquals("COMPARISON", row1[2]);
        assertEquals("PRACTICE", row1[3]);
        assertEquals("FRAME", row1[4]);
        assertEquals("0.5000", row1[5]);
        assertEquals("0.5000", row1[6]);
        assertEquals("0", row1[7]);
        assertEquals("", row1[8]);
        assertEquals("", row1[9]);
        assertEquals("きらきら星 (Kirakira)", row1[10]);
        assertEquals("0", row1[11]);
        assertEquals("0.00", row1[12]);

        String[] row2 = lines.get(2).split(",", -1);
        assertEquals("PROPOSED", row2[2]);
        assertEquals("FRAME", row2[4]);
        assertEquals("きらきら星 (Kirakira)", row2[10]);
        assertEquals("1", row2[11]);
        assertEquals("0.00", row2[12]);

        String[] row3 = lines.get(3).split(",", -1);
        assertEquals("PROPOSED", row3[2]);
        assertEquals("NOTE_ON", row3[4]);
        assertEquals("60", row3[8]);
        assertEquals("100", row3[9]);
        assertEquals("きらきら星 (Kirakira)", row3[10]);
        assertEquals("1", row3[11]);
        assertEquals("0.40", row3[12]);

        // Row 4 has a quoted song_name containing a comma
        assertTrue(lines.get(4).endsWith(",60,0,\"Song, With Comma\",0,0.00"));
    }
}
