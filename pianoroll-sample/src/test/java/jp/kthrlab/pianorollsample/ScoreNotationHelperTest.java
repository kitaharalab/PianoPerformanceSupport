package jp.kthrlab.pianorollsample;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import jp.crestmuse.cmx.elements.MutableNote;
import jp.crestmuse.cmx.filewrappers.SCC;
import jp.crestmuse.cmx.processing.CMXController;
import jp.kthrlab.pianorollsample.ImageNotePianoRoll.NoteFigure;
import jp.kthrlab.pianorollsample.ImageNotePianoRoll.RestItem;
import jp.kthrlab.pianorollsample.ScoreNotationHelper.QuantizedNote;

class ScoreNotationHelperTest {

    private SCC loadScc(String resourceName) {
        URL url = getClass().getClassLoader().getResource(resourceName);
        assertNotNull(url, "Missing test resource: " + resourceName);
        return CMXController.readSMFAsSCC(url.getPath());
    }

    private List<MutableNote> collectAllNotes(SCC scc) throws Exception {
        List<MutableNote> notes = new ArrayList<>();
        for (var part : scc.toDataSet().getPartList()) {
            if (part != null && part.getNoteOnlyList() != null) {
                notes.addAll(Arrays.asList(part.getNoteOnlyList()));
            }
        }
        return notes;
    }

    private List<MutableNote> notesInMeasure(List<MutableNote> allNotes, long tStart, long measureTicks) {
        List<MutableNote> result = new ArrayList<>();
        for (MutableNote note : allNotes) {
            if (note.onset() >= tStart && note.onset() < tStart + measureTicks) {
                result.add(note);
            }
        }
        return result;
    }

    @Test
    void ex1StaccatoWholeNotesAndRestsAreInterpretedCorrectly() throws Exception {
        assertEquals(0L, ScoreNotationHelper.detectPickupTicks("ex1.mid"));

        SCC scc = loadScc("ex1.mid");
        int division = scc.getDivision();
        long measureTicks = 4L * division;
        List<MutableNote> allNotes = collectAllNotes(scc);
        MutableNote[] noteArray = allNotes.toArray(new MutableNote[0]);

        // 1小節目: 8分音符4つ + スタッカート4分音符2つ（休符なし）
        List<MutableNote> m0Notes = notesInMeasure(allNotes, 0L, measureTicks);
        assertEquals(6, m0Notes.size());
        assertEquals(0, ScoreNotationHelper.buildMeasureRests(m0Notes, 0L, measureTicks, division, 4).size());

        QuantizedNote m0Staccato = quantize(m0Notes.get(4), noteArray, measureTicks, division);
        assertEquals(NoteFigure.QUARTER, m0Staccato.figure);
        assertFalse(m0Staccato.hasDot);
        assertTrue(m0Staccato.hasStaccato);

        // 17小節目 (measureIdx=16): スタッカート4分音符1つ + 4分休符 + 2分休符
        long m16Start = ScoreNotationHelper.getMeasureStartTick(16, measureTicks, 0L);
        List<MutableNote> m16Notes = notesInMeasure(allNotes, m16Start, measureTicks);
        assertEquals(1, m16Notes.size());
        QuantizedNote m16Note = quantize(m16Notes.get(0), noteArray, m16Start + measureTicks, division);
        assertEquals(NoteFigure.QUARTER, m16Note.figure);
        assertTrue(m16Note.hasStaccato);

        List<RestItem> m16Rests = ScoreNotationHelper.buildMeasureRests(m16Notes, m16Start, measureTicks, division, 4);
        assertEquals(2, m16Rests.size());
        assertEquals(1.0, m16Rests.get(0).duration, 0.01);
        assertEquals(2.0, m16Rests.get(1).duration, 0.01);

        // 18小節目 (measureIdx=17): 全音符（付点なし・休符なし）
        long m17Start = ScoreNotationHelper.getMeasureStartTick(17, measureTicks, 0L);
        List<MutableNote> m17Notes = notesInMeasure(allNotes, m17Start, measureTicks);
        assertEquals(1, m17Notes.size());
        QuantizedNote wholeNote = quantize(m17Notes.get(0), noteArray, m17Start + measureTicks, division);
        assertEquals(NoteFigure.WHOLE, wholeNote.figure);
        assertFalse(wholeNote.hasDot);
        assertFalse(wholeNote.hasStaccato);
        assertEquals(0, ScoreNotationHelper.buildMeasureRests(m17Notes, m17Start, measureTicks, division, 4).size());

        // 曲全体でスタッカート4分音符は43個、付点音符は0個
        int staccatoCount = 0;
        for (MutableNote n : allNotes) {
            int mIdx = ScoreNotationHelper.getMeasureIndex(n.onset(), measureTicks, 0L);
            long mEnd = ScoreNotationHelper.getMeasureStartTick(mIdx, measureTicks, 0L) + measureTicks;
            QuantizedNote q = quantize(n, noteArray, mEnd, division);
            assertFalse(q.hasDot, "Unexpected dotted note at onset " + n.onset());
            if (q.hasStaccato) {
                assertEquals(NoteFigure.QUARTER, q.figure);
                staccatoCount++;
            }
        }
        assertEquals(43, staccatoCount);
    }

    @Test
    void ex2PickupMeasurePlacementAndStaccatoAreHandledCorrectly() throws Exception {
        long pickupTicks = ScoreNotationHelper.detectPickupTicks("ex2.mid");
        assertEquals(480L, pickupTicks);

        SCC scc = loadScc("ex2.mid");
        int division = scc.getDivision();
        long baseMeasureTicks = 4L * division;
        List<MutableNote> allNotes = collectAllNotes(scc);
        MutableNote[] noteArray = allNotes.toArray(new MutableNote[0]);

        // 1小節目 (measureIdx=0): 弱起小節に1音目のみが入る
        long m0Start = ScoreNotationHelper.getMeasureStartTick(0, baseMeasureTicks, pickupTicks);
        long m0Len = ScoreNotationHelper.getMeasureTicksLength(0, baseMeasureTicks, pickupTicks);
        assertEquals(0L, m0Start);
        assertEquals(480L, m0Len);
        List<MutableNote> m0Notes = notesInMeasure(allNotes, m0Start, m0Len);
        assertEquals(1, m0Notes.size());
        assertEquals(64, m0Notes.get(0).notenum());
        QuantizedNote m0q = quantize(m0Notes.get(0), noteArray, m0Start + m0Len, division);
        assertEquals(NoteFigure.QUARTER, m0q.figure);
        assertFalse(m0q.hasStaccato);
        assertEquals(0, ScoreNotationHelper.buildMeasureRests(m0Notes, m0Start, m0Len, division, 4).size());

        // 2小節目 (measureIdx=1): 2音目〜5音目の4音が入る
        long m1Start = ScoreNotationHelper.getMeasureStartTick(1, baseMeasureTicks, pickupTicks);
        long m1Len = ScoreNotationHelper.getMeasureTicksLength(1, baseMeasureTicks, pickupTicks);
        assertEquals(480L, m1Start);
        assertEquals(1920L, m1Len);
        List<MutableNote> m1Notes = notesInMeasure(allNotes, m1Start, m1Len);
        assertEquals(4, m1Notes.size());
        assertEquals(72, m1Notes.get(0).notenum());
        assertEquals(0, ScoreNotationHelper.buildMeasureRests(m1Notes, m1Start, m1Len, division, 4).size());

        // 10〜12小節目 (measureIdx=9,10,11) のスタッカート4分音符が休符にならない
        for (int mIdx : new int[]{9, 10, 11}) {
            long mStart = ScoreNotationHelper.getMeasureStartTick(mIdx, baseMeasureTicks, pickupTicks);
            long mLen = ScoreNotationHelper.getMeasureTicksLength(mIdx, baseMeasureTicks, pickupTicks);
            List<MutableNote> mNotes = notesInMeasure(allNotes, mStart, mLen);
            assertEquals(0, ScoreNotationHelper.buildMeasureRests(mNotes, mStart, mLen, division, 4).size(),
                    "Unexpected rest in measure " + mIdx);
        }
    }

    @Test
    void ex3ThroughEx6AndKirakiraKeepExpectedNotesAndRests() throws Exception {
        record SongExpectation(String file, int beatNum, int expectedRests) {}
        List<SongExpectation> songs = List.of(
                new SongExpectation("ex3.mid", 3, 0),
                new SongExpectation("ex4.mid", 3, 3),
                new SongExpectation("ex5.mid", 4, 1),
                new SongExpectation("ex6.mid", 3, 3),
                new SongExpectation("kirakira2.mid", 4, 0),
                new SongExpectation("kirakira_L.mid", 4, 0)
        );

        for (SongExpectation song : songs) {
            assertEquals(0L, ScoreNotationHelper.detectPickupTicks(song.file), song.file);
            SCC scc = loadScc(song.file);
            int division = scc.getDivision();
            long measureTicks = (long) song.beatNum * division;
            List<MutableNote> allNotes = collectAllNotes(scc);
            MutableNote[] noteArray = allNotes.toArray(new MutableNote[0]);

            long maxOffset = allNotes.stream().mapToLong(MutableNote::offset).max().orElse(0L);
            int totalMeasures = (int) Math.ceil((double) maxOffset / measureTicks);

            int totalRests = 0;
            for (int m = 0; m < totalMeasures; m++) {
                long mStart = ScoreNotationHelper.getMeasureStartTick(m, measureTicks, 0L);
                List<MutableNote> mNotes = notesInMeasure(allNotes, mStart, measureTicks);
                totalRests += ScoreNotationHelper.buildMeasureRests(
                        mNotes, mStart, measureTicks, division, song.beatNum).size();
                for (MutableNote n : mNotes) {
                    QuantizedNote q = quantize(n, noteArray, mStart + measureTicks, division);
                    assertFalse(q.hasStaccato, "Unexpected staccato in " + song.file + " at onset " + n.onset());
                }
            }
            assertEquals(song.expectedRests, totalRests, "Rest count mismatch for " + song.file);
        }
    }

    @Test
    void demoBlockBoundariesTreatFirstBlockAsThreeMeasuresOnlyWhenPickupPresent() throws Exception {
        long measureTicks = 1920L;

        // 弱起なし (pickupTicks = 0): 全ブロックが2小節単位
        assertEquals(0L, ScoreNotationHelper.getDemoBlockStartTick(0, measureTicks, 0L));
        assertEquals(3840L, ScoreNotationHelper.getDemoBlockEndTick(0, measureTicks, 0L));
        assertEquals(3840L, ScoreNotationHelper.getDemoBlockStartTick(1, measureTicks, 0L));
        assertEquals(7680L, ScoreNotationHelper.getDemoBlockEndTick(1, measureTicks, 0L));
        assertEquals(7680L, ScoreNotationHelper.getDemoBlockStartTick(2, measureTicks, 0L));
        assertEquals(11520L, ScoreNotationHelper.getDemoBlockEndTick(2, measureTicks, 0L));

        assertEquals(1, ScoreNotationHelper.getTotalDemoBlocks(0, 0L));
        assertEquals(1, ScoreNotationHelper.getTotalDemoBlocks(2, 0L));
        assertEquals(2, ScoreNotationHelper.getTotalDemoBlocks(3, 0L));
        assertEquals(2, ScoreNotationHelper.getTotalDemoBlocks(4, 0L));

        // 弱起あり (ex2.mid: pickupTicks = 480):
        // 初回ブロックのみ3小節分 (m0: [0,480) + m1: [480,2400) + m2: [2400,4320))、以降は2小節単位
        long pickupTicks = ScoreNotationHelper.detectPickupTicks("ex2.mid");
        assertEquals(480L, pickupTicks);

        assertEquals(0L, ScoreNotationHelper.getDemoBlockStartTick(0, measureTicks, pickupTicks));
        assertEquals(ScoreNotationHelper.getMeasureStartTick(3, measureTicks, pickupTicks),
                ScoreNotationHelper.getDemoBlockEndTick(0, measureTicks, pickupTicks));
        assertEquals(4320L, ScoreNotationHelper.getDemoBlockEndTick(0, measureTicks, pickupTicks));

        assertEquals(4320L, ScoreNotationHelper.getDemoBlockStartTick(1, measureTicks, pickupTicks));
        assertEquals(ScoreNotationHelper.getMeasureStartTick(5, measureTicks, pickupTicks),
                ScoreNotationHelper.getDemoBlockEndTick(1, measureTicks, pickupTicks));
        assertEquals(8160L, ScoreNotationHelper.getDemoBlockEndTick(1, measureTicks, pickupTicks));

        assertEquals(8160L, ScoreNotationHelper.getDemoBlockStartTick(2, measureTicks, pickupTicks));
        assertEquals(ScoreNotationHelper.getMeasureStartTick(7, measureTicks, pickupTicks),
                ScoreNotationHelper.getDemoBlockEndTick(2, measureTicks, pickupTicks));
        assertEquals(12000L, ScoreNotationHelper.getDemoBlockEndTick(2, measureTicks, pickupTicks));

        assertEquals(1, ScoreNotationHelper.getTotalDemoBlocks(1, pickupTicks));
        assertEquals(1, ScoreNotationHelper.getTotalDemoBlocks(3, pickupTicks));
        assertEquals(2, ScoreNotationHelper.getTotalDemoBlocks(4, pickupTicks));
        assertEquals(2, ScoreNotationHelper.getTotalDemoBlocks(5, pickupTicks));
        assertEquals(3, ScoreNotationHelper.getTotalDemoBlocks(6, pickupTicks));
    }

    private static QuantizedNote quantize(MutableNote note, MutableNote[] allNotes, long measureEndTick, int division) {
        long stepTicks = ScoreNotationHelper.computeStepTicksInMeasure(note, allNotes, measureEndTick);
        double intervalDur = (double) stepTicks / division;
        double actualDur = (double) (note.offset() - note.onset()) / division;
        return ScoreNotationHelper.quantizeNoteDuration(actualDur, intervalDur);
    }
}
