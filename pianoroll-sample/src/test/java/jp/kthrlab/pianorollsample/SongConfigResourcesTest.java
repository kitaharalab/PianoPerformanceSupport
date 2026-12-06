package jp.kthrlab.pianorollsample;

import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import jp.kthrlab.pianorollsample.MyApp.SongConfig;

class SongConfigResourcesTest {

    @Test
    void allConfiguredSongsHaveValidMidiAndPdfResourcesAndLoadCleanly() throws Exception {
        List<SongConfig> allSongs = new ArrayList<>();
        allSongs.addAll(MyApp.RIGHT_SONGS);
        allSongs.addAll(MyApp.LEFT_SONGS);

        ClassLoader cl = MyApp.class.getClassLoader();
        for (SongConfig song : allSongs) {
            assertNotNull(cl.getResource(song.midiFile),
                    "Missing MIDI resource for " + song.name + ": " + song.midiFile);
            for (String pdfPath : song.pdfFiles) {
                String normalized = pdfPath.startsWith("/") ? pdfPath.substring(1) : pdfPath;
                assertNotNull(cl.getResource(normalized),
                        "Missing PDF resource for " + song.name + ": " + pdfPath);
            }

            MusicData musicData = new MusicData(song.midiFile, 1000, 0, song.beatNum, 48, 1, 12);
            assertNotNull(new PerformanceData(musicData.getScc().toDataSet()), song.name);
            assertNotNull(new RhythmJudge(musicData.getScc().toDataSet()), song.name);
            ScoreNotationHelper.detectPickupTicks(song.midiFile);
        }
    }
}
