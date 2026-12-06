package jp.kthrlab.pianorollsample;

import jp.crestmuse.cmx.filewrappers.SCC;
import jp.crestmuse.cmx.processing.CMXController;

import javax.sound.midi.MetaMessage;
import javax.sound.midi.MidiEvent;
import javax.sound.midi.MidiMessage;
import javax.sound.midi.Sequence;
import javax.sound.midi.ShortMessage;
import javax.sound.midi.Track;
import javax.xml.transform.TransformerException;
import java.util.*;
import java.util.concurrent.CopyOnWriteArraySet;

public class MusicData implements IMusicData {

    private final String filename;
    private final int size;
    private final int initial_blank_measures;
    private final int beats_per_measure;
    private final int num_of_measures;
    private final int repeat_times;
    private final int division;

    /**
     * 音楽生成の入出力データ
     *
     * @param filename               伴奏ファイル名
     * @param size                   カーブの座標を保持するリストのサイズ（タイムラインのwidth）
     * @param initial_blank_measures
     * @param beats_per_measure
     * @param num_of_measures
     * @param repeat_times
     * @param division               config.music.division (scc.division は ticksPerBeat)
     */
    public MusicData(String filename, int size, int initial_blank_measures, int beats_per_measure, int num_of_measures, int repeat_times, int division) {
        this.filename = filename;
        this.size = size;
        this.initial_blank_measures = initial_blank_measures;
        this.beats_per_measure = beats_per_measure;
        this.num_of_measures = num_of_measures;
        this.repeat_times = repeat_times;
        this.division = division;

        this.scc = CMXController.readSMFAsSCC(getClass().getClassLoader().getResource(filename).getPath());
        this.sccAudible = CMXController.readSMFAsSCC(getClass().getClassLoader().getResource(filename).getPath());

        try {
            scc.toDataSet().repeat(
                    (long) (initial_blank_measures * beats_per_measure * scc.getDivision()),
                    (long) ((initial_blank_measures + num_of_measures) * beats_per_measure * scc.getDivision()),
                    repeat_times - 1
            );
            sccAudible.toDataSet().repeat(
                    (long) (initial_blank_measures * beats_per_measure * sccAudible.getDivision()),
                    (long) ((initial_blank_measures + num_of_measures) * beats_per_measure * sccAudible.getDivision()),
                    repeat_times - 1
            );
            // scc: 消音バージョン（練習時・通常モード用）
            Arrays.stream(scc.toDataSet().getPartList()).forEach(part -> {
                part.addControlChange(0, 7, 0);
                part.addControlChange(1, 7, 0);
            });
            // sccAudible: 有音バージョン（お手本再生用）
            Arrays.stream(sccAudible.toDataSet().getPartList()).forEach(part -> {
                part.addControlChange(0, 7, 100);
                part.addControlChange(1, 7, 100);
            });
        } catch (TransformerException e) {
            throw new RuntimeException(e);
        }
        this.silentSequence = buildSilentSequence(this.scc);
    }

    private SCC scc;
    private SCC sccAudible;
    private final Sequence silentSequence;

    // multi-channel
    private Set<AbstractMap.SimpleEntry<Integer, List<Integer>>> channelCurveSet = Collections.synchronizedSet(new CopyOnWriteArraySet<>());

//    @Override
//    public void addCurveByChannel(int channel, List<Integer> curve) {
//        channelCurveSet.add(new Pair<>(channel, Collections.synchronizedList(curve)));
//    }
//
//    @Override
//    public void resetMusicData() {
//        // tickPosition must be 0
//        CMXController.getInstance().setTickPosition(0);
//
//        for (Pair<Integer, List<Integer>> entry : channelCurveSet) {
//            List<Integer> curve = entry.getSecond();
//            curve.replaceAll(val -> null);
//
//            SCC.Part channelPart = scc.toDataSet().getFirstPartWithChannel(entry.getFirst());
//            channelPart.remove(channelPart.getNoteList());
//        }
//    }
//
//    @Override
//    public void resetCurves() {
//        for (Pair<Integer, List<Integer>> entry : channelCurveSet) {
//            List<Integer> curve = entry.getSecond();
//            curve.replaceAll(val -> null);
//        }
//    }
//
//    @Override
//    public void resetNotes() {
//        // tickPosition must be 0
//        CMXController.getInstance().setTickPosition(0);
//
//        // remove notes for curves
//        for (Pair<Integer, List<Integer>> entry : channelCurveSet) {
//            SCC.Part channelPart = scc.toDataSet().getFirstPartWithChannel(entry.getFirst());
//            channelPart.remove(channelPart.getNoteList());
//        }
//    }
//
//    @Override
//    public void storeCurveCoordinatesByChannel(int channel, int from, int thru, int y) {
//        for (Pair<Integer, List<Integer>> entry : channelCurveSet) {
//            if (entry.getFirst() == channel) {
//                List<Integer> curve = entry.getSecond();
//                for (int i = from; i <= thru; i++) {
//                    curve.set(i, y);
//                }
//                break;
//            }
//        }
//    }
//
//    @Override
//    public void storeCurveCoordinatesByChannel(int channel, int i, int y) {
//        for (Pair<Integer, List<Integer>> entry : channelCurveSet) {
//            if (entry.getFirst() == channel) {
//                List<Integer> curve = entry.getSecond();
//                curve.set(i, y);
//                break;
//            }
//        }
//    }
//
//    @Override
//    public void storeCurveCoordinates(int from, int thru, int y) {
//        // Do nothing
//    }
//
//    @Override
//    public void storeCurveCoordinates(int i, int y) {
//        // Do nothing
//    }

    @Override
    public String getFilename() {
        return filename;
    }

    @Override
    public int getSize() {
        return size;
    }

    @Override
    public int getInitialBlankMeasures() {
        return initial_blank_measures;
    }

    @Override
    public int getBeatsPerMeasure() {
        return beats_per_measure;
    }

    @Override
    public int getNumOfMeasures() {
        return num_of_measures;
    }

    @Override
    public int getRepeatTimes() {
        return repeat_times;
    }

    @Override
    public int getDivision() {
        return division;
    }

    @Override
    public SCC getScc() {
        return scc;
    }

    @Override
    public SCC getSccAudible() {
        return sccAudible;
    }

    @Override
    public Sequence getSilentSequence() {
        return silentSequence;
    }

    /**
     * 演奏ターン中の CMX タイムライン進行用として、テンポ・拍子・曲長（MetaMessage）のみを保持し
     * 発音イベント（NoteOn等）を含まない消音 Sequence を生成する。
     */
    private static Sequence buildSilentSequence(SCC scc) {
        if (scc == null) {
            return null;
        }
        try {
            Sequence orig = scc.toDataSet().getMIDISequence();
            Sequence silent = new Sequence(orig.getDivisionType(), orig.getResolution());
            Track[] origTracks = orig.getTracks();
            for (int t = 0; t < origTracks.length; t++) {
                Track src = origTracks[t];
                Track dst = silent.createTrack();
                for (int i = 0; i < src.size(); i++) {
                    MidiEvent ev = src.get(i);
                    MidiMessage msg = ev.getMessage();
                    if (msg instanceof MetaMessage) {
                        dst.add(new MidiEvent((MidiMessage) msg.clone(), ev.getTick()));
                    }
                }
                if (t == 0) {
                    for (int ch = 0; ch < 16; ch++) {
                        dst.add(new MidiEvent(new ShortMessage(ShortMessage.CONTROL_CHANGE, ch, 7, 0), 0));
                        dst.add(new MidiEvent(new ShortMessage(ShortMessage.CONTROL_CHANGE, ch, 120, 0), 0));
                        dst.add(new MidiEvent(new ShortMessage(ShortMessage.CONTROL_CHANGE, ch, 123, 0), 0));
                    }
                }
            }
            return silent;
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    public SCC getSccForDemoBlock(long blockStartTick, long blockEndTick) {
        try {
            SCC demoScc = CMXController.readSMFAsSCC(getClass().getClassLoader().getResource(filename).getPath());
            demoScc.toDataSet().repeat(
                    (long) (initial_blank_measures * beats_per_measure * demoScc.getDivision()),
                    (long) ((initial_blank_measures + num_of_measures) * beats_per_measure * demoScc.getDivision()),
                    repeat_times - 1
            );
            Arrays.stream(demoScc.toDataSet().getPartList()).forEach(part -> {
                // お手本再生区間は音量100（有音）
                part.addControlChange(0, 7, 100);
                part.addControlChange(1, 7, 100);
                if (blockStartTick > 0) {
                    part.addControlChange(Math.max(0, blockStartTick - 60), 7, 100);
                    part.addControlChange(blockStartTick, 7, 100);
                }
                // 2小節の終了Tick (blockEndTick) で音量0に自動カット（フライング音漏れ完全防止）
                long cutoffTick = Math.max(blockStartTick, blockEndTick - 1);
                part.addControlChange(cutoffTick, 7, 0);
                part.addControlChange(blockEndTick, 7, 0);
            });
            return demoScc;
        } catch (Exception e) {
            e.printStackTrace();
            return sccAudible;
        }
    }

    @Override
    public void setScc(SCC scc) {

    }
}