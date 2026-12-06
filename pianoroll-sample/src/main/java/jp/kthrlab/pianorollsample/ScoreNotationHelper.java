package jp.kthrlab.pianorollsample;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.sound.midi.MetaMessage;
import javax.sound.midi.MidiEvent;
import javax.sound.midi.MidiSystem;
import javax.sound.midi.Sequence;
import javax.sound.midi.Track;

import jp.crestmuse.cmx.elements.MutableNote;
import jp.kthrlab.pianorollsample.ImageNotePianoRoll.NoteFigure;
import jp.kthrlab.pianorollsample.ImageNotePianoRoll.RestItem;

/**
 * 楽譜表示用の音価量子化・スタッカート判定・休符生成・弱起（アウフタクト）小節計算を行うヘルパー。
 * 演奏再生や打鍵判定に使う MIDI データ（SCC / PerformanceData / RhythmJudge）は変更しない。
 */
public final class ScoreNotationHelper {

    private ScoreNotationHelper() {
    }

    public static final class QuantizedNote {
        public final double duration;
        public final NoteFigure figure;
        public final boolean hasDot;
        public final boolean hasStaccato;
        public final int beamLevel;

        public QuantizedNote(double duration, NoteFigure figure, boolean hasDot, boolean hasStaccato, int beamLevel) {
            this.duration = duration;
            this.figure = figure;
            this.hasDot = hasDot;
            this.hasStaccato = hasStaccato;
            this.beamLevel = beamLevel;
        }
    }

    /**
     * MIDIリソースから弱起（アウフタクト）のTick数を自動検出する。
     * Tick 0 の拍子記号（例: 1/4）の1小節分と一致する位置で、より長い拍子記号（例: 2/2）へ切り替わる場合、
     * その切替Tickを弱起長として返す。該当しない場合は 0 を返す。
     */
    public static long detectPickupTicks(String midiResource) {
        if (midiResource == null || midiResource.isEmpty()) {
            return 0L;
        }
        try (InputStream in = ScoreNotationHelper.class.getClassLoader().getResourceAsStream(midiResource)) {
            if (in == null) {
                return 0L;
            }
            return detectPickupTicks(MidiSystem.getSequence(in));
        } catch (Exception e) {
            return 0L;
        }
    }

    /**
     * MIDI Sequence から弱起（アウフタクト）のTick数を検出する。
     */
    public static long detectPickupTicks(Sequence seq) {
        if (seq == null || seq.getDivisionType() != Sequence.PPQ) {
            return 0L;
        }
        int division = seq.getResolution();
        if (division <= 0) {
            return 0L;
        }

        long firstMeasureTicks = -1;
        for (Track track : seq.getTracks()) {
            for (int i = 0; i < track.size(); i++) {
                MidiEvent ev = track.get(i);
                if (ev.getMessage() instanceof MetaMessage mm && mm.getType() == 0x58) {
                    byte[] d = mm.getData();
                    if (d.length < 2) continue;
                    int num = d[0] & 0xFF;
                    int den = 1 << (d[1] & 0xFF);
                    if (num <= 0 || den <= 0) continue;

                    long tsMeasureTicks = Math.round(num * division * (4.0 / den));
                    long tick = ev.getTick();
                    if (tick == 0) {
                        firstMeasureTicks = tsMeasureTicks;
                    } else if (firstMeasureTicks > 0 && tick == firstMeasureTicks && tsMeasureTicks > firstMeasureTicks) {
                        return tick;
                    }
                }
            }
        }
        return 0L;
    }

    public static long getMeasureStartTick(int measureIdx, long measureTicks, long pickupTicks) {
        if (pickupTicks <= 0) {
            return (long) measureIdx * measureTicks;
        }
        if (measureIdx <= 0) {
            return 0L;
        }
        return pickupTicks + (long) (measureIdx - 1) * measureTicks;
    }

    public static long getMeasureTicksLength(int measureIdx, long measureTicks, long pickupTicks) {
        if (pickupTicks > 0 && measureIdx == 0) {
            return pickupTicks;
        }
        return measureTicks;
    }

    public static int getMeasureIndex(long tick, long measureTicks, long pickupTicks) {
        if (pickupTicks <= 0) {
            return (int) (tick / measureTicks);
        }
        if (tick < pickupTicks) {
            return 0;
        }
        return 1 + (int) ((tick - pickupTicks) / measureTicks);
    }

    /**
     * 2小節交代モードにおける総ブロック数を返す。
     * 弱起あり（pickupTicks > 0）の場合は最初のブロックを3小節分（弱起の1小節目＋続く2小節分）として数え、
     * それ以降は2小節単位で数える。
     */
    public static int getTotalDemoBlocks(int totalMeasures, long pickupTicks) {
        if (totalMeasures <= 0) {
            return 1;
        }
        if (pickupTicks <= 0) {
            return Math.max(1, (int) Math.ceil((double) totalMeasures / 2.0));
        }
        if (totalMeasures <= 3) {
            return 1;
        }
        return 1 + (int) Math.ceil((double) (totalMeasures - 3) / 2.0);
    }

    /**
     * 指定されたブロック番号の開始Tickを返す。
     * 弱起あり（pickupTicks > 0）の場合、blockIndex == 0 は 0、
     * blockIndex >= 1 は pickupTicks + 2 * blockIndex * measureTicks となる。
     */
    public static long getDemoBlockStartTick(int blockIndex, long measureTicks, long pickupTicks) {
        if (blockIndex <= 0) {
            return 0L;
        }
        if (pickupTicks <= 0) {
            return (long) blockIndex * 2L * measureTicks;
        }
        return pickupTicks + (long) blockIndex * 2L * measureTicks;
    }

    /**
     * 指定されたブロック番号の終了Tickを返す。
     * 弱起あり（pickupTicks > 0）の場合、最初のブロック（blockIndex == 0）のみ3小節分（pickupTicks + 2 * measureTicks）、
     * それ以降は2小節分（2 * measureTicks）となる。
     */
    public static long getDemoBlockEndTick(int blockIndex, long measureTicks, long pickupTicks) {
        long startTick = getDemoBlockStartTick(blockIndex, measureTicks, pickupTicks);
        if (pickupTicks > 0 && blockIndex <= 0) {
            return pickupTicks + 2L * measureTicks;
        }
        return startTick + 2L * measureTicks;
    }

    /**
     * 小節末尾（measureEndTick）を超えない範囲で、同じパート内の次の異なる onset までの Tick 数を求める。
     * 小節をまたぐ次音との間隔で音価が過大評価（例: 全音符が6拍扱いになる）されるのを防ぐ。
     */
    public static long computeStepTicksInMeasure(MutableNote note, MutableNote[] allNotes, long measureEndTick) {
        long currentOnset = note.onset();
        long nextOnset = measureEndTick;
        if (allNotes != null) {
            for (MutableNote other : allNotes) {
                long o = other.onset();
                if (o > currentOnset && o < nextOnset) {
                    nextOnset = o;
                }
            }
        }
        return Math.max(nextOnset - currentOnset, 1L);
    }

    /**
     * 実発音長（actualDur [拍]）と小節内の次音/小節末までの間隔（intervalDur [拍]）から、
     * 楽譜表示上の音価・符頭・付点・スタッカート・連桁レベルを決定する。
     */
    public static QuantizedNote quantizeNoteDuration(double actualDur, double intervalDur) {
        double duration;
        boolean hasStaccato = false;

        if (intervalDur >= 0.85 && actualDur <= intervalDur - 0.4) {
            if (actualDur >= 5.5) {
                duration = 6.0;
            } else if (actualDur >= 3.5) {
                duration = 4.0;
            } else if (actualDur >= 2.5) {
                duration = 3.0;
            } else if (actualDur >= 1.75) {
                duration = 2.0;
            } else if (actualDur >= 1.25) {
                duration = 1.5;
            } else if (actualDur >= 0.75) {
                duration = 1.0;
            } else if (actualDur >= 0.35) {
                // MIDI上の4分音符スタッカート（ゲートタイム約50% = 0.5拍前後）を
                // 「8分音符＋8分休符」ではなく「スタッカート付き4分音符」として解釈する
                duration = 1.0;
                hasStaccato = true;
            } else {
                duration = 0.25;
            }
        } else {
            duration = intervalDur;
        }

        return figureFromDuration(duration, hasStaccato);
    }

    public static QuantizedNote figureFromDuration(double duration, boolean hasStaccato) {
        NoteFigure figure;
        boolean hasDot = false;
        int beamLevel = 0;

        if (duration >= 5.5) {
            figure = NoteFigure.WHOLE;
            hasDot = true;
        } else if (duration >= 3.5) {
            figure = NoteFigure.WHOLE;
        } else if (duration >= 2.5) {
            figure = NoteFigure.HALF;
            hasDot = true;
        } else if (duration >= 1.75) {
            figure = NoteFigure.HALF;
        } else if (duration >= 1.25) {
            figure = NoteFigure.QUARTER;
            hasDot = true;
        } else if (duration >= 0.85) {
            figure = NoteFigure.QUARTER;
        } else if (duration >= 0.625) {
            figure = NoteFigure.EIGHTH;
            hasDot = true;
            beamLevel = 1;
        } else if (duration >= 0.375) {
            figure = NoteFigure.EIGHTH;
            beamLevel = 1;
        } else if (duration >= 0.31) {
            figure = NoteFigure.SIXTEENTH;
            hasDot = true;
            beamLevel = 2;
        } else {
            figure = NoteFigure.SIXTEENTH;
            beamLevel = 2;
        }

        return new QuantizedNote(duration, figure, hasDot, hasStaccato, beamLevel);
    }

    /**
     * 1小節内のノート列から描画すべき休符リストを構築する。
     */
    public static List<RestItem> buildMeasureRests(
            List<MutableNote> measureNotes,
            long measureStartTick,
            long measureTicks,
            int division,
            int beatNum) {
        List<RestItem> rests = new ArrayList<>();
        if (division <= 0) {
            return rests;
        }
        if (measureNotes == null || measureNotes.isEmpty()) {
            double wholeBeats = (double) measureTicks / division;
            rests.add(new RestItem(measureStartTick, wholeBeats, true));
            return rests;
        }

        List<MutableNote> sorted = new ArrayList<>(measureNotes);
        sorted.sort((a, b) -> Long.compare(a.onset(), b.onset()));

        List<Long> uniqueOnsets = new ArrayList<>();
        Map<Long, Long> onsetToMaxOffset = new HashMap<>();
        for (MutableNote note : sorted) {
            long o = note.onset();
            long off = note.offset();
            if (!onsetToMaxOffset.containsKey(o)) {
                uniqueOnsets.add(o);
                onsetToMaxOffset.put(o, off);
            } else if (off > onsetToMaxOffset.get(o)) {
                onsetToMaxOffset.put(o, off);
            }
        }

        long measureEndTick = measureStartTick + measureTicks;

        // A. 小節頭の休符
        long firstOnset = uniqueOnsets.get(0);
        long preGapTicks = firstOnset - measureStartTick;
        double preGapDur = (double) preGapTicks / division;
        if (preGapDur >= 0.35) {
            addSplitRests(rests, measureStartTick, preGapDur, measureStartTick, division, beatNum);
        }

        // B. 音符間および小節末までの休符
        long runningMaxOffset = measureStartTick;
        for (int i = 0; i < uniqueOnsets.size(); i++) {
            long curOnset = uniqueOnsets.get(i);
            runningMaxOffset = Math.max(runningMaxOffset, onsetToMaxOffset.get(curOnset));
            long nextStart = (i + 1 < uniqueOnsets.size()) ? uniqueOnsets.get(i + 1) : measureEndTick;

            double rawDur = (double) (runningMaxOffset - curOnset) / division;
            double intervalDur = (double) (nextStart - curOnset) / division;

            QuantizedNote q = quantizeNoteDuration(rawDur, intervalDur);
            if (q.duration < intervalDur) {
                double restDur = intervalDur - q.duration;
                if (restDur >= 0.35) {
                    long restOnset = curOnset + Math.round(q.duration * division);
                    addSplitRests(rests, restOnset, restDur, measureStartTick, division, beatNum);
                }
            }
        }

        return rests;
    }

    private static void addSplitRests(
            List<RestItem> rests,
            long restOnset,
            double restDur,
            long measureStartTick,
            int division,
            int beatNum) {
        // 4拍子で第2拍から第3〜4拍をまたぐ3拍休符（例: ex1 17小節目の 4分休符+2分休符）を拍境界で分割する
        if (beatNum == 4) {
            double startBeat = (double) (restOnset - measureStartTick) / division;
            double endBeat = startBeat + restDur;
            if (startBeat > 0.25 && startBeat < 1.9 && endBeat > 2.1) {
                double firstDur = 2.0 - startBeat;
                double secondDur = endBeat - 2.0;
                if (firstDur >= 0.35 && secondDur >= 0.35) {
                    long midTick = measureStartTick + 2L * division;
                    rests.add(new RestItem(restOnset, firstDur, false));
                    rests.add(new RestItem(midTick, secondDur, false));
                    return;
                }
            }
        }
        rests.add(new RestItem(restOnset, restDur, false));
    }
}
