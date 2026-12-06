package jp.kthrlab.pianorollsample;

import jp.crestmuse.cmx.amusaj.sp.MidiEventWithTicktime;
import jp.crestmuse.cmx.amusaj.sp.SPModule;
import jp.crestmuse.cmx.amusaj.sp.TimeSeriesCompatible;
import jp.crestmuse.cmx.filewrappers.SCCDataSet;
import jp.crestmuse.cmx.processing.CMXController;

public class PianoTeacherModule extends SPModule {
    private CMXController cmx = CMXController.getInstance();
    private SCCDataSet sccDataSet;
    private PerformanceData performanceData;
    private RhythmJudge rhythmJudge;
    private MyApp app;
    private boolean finished = false;

    // MIDIノートオンイベントを検出し、PerformanceDataに通知することで演奏の記録や評価を行うモジュール
    PianoTeacherModule(SCCDataSet sccDataSet, PerformanceData performanceData, RhythmJudge rhythmJudge, MyApp app) {
        this.sccDataSet = sccDataSet;
        this.performanceData = performanceData;
        this.rhythmJudge = rhythmJudge;
        this.app = app;
    }

    public void updateSongData(SCCDataSet sccDataSet, PerformanceData performanceData, RhythmJudge rhythmJudge) {
        this.sccDataSet = sccDataSet;
        this.performanceData = performanceData;
        this.rhythmJudge = rhythmJudge;
    }

    // ノートオンイベント（velocity > 0）を検出したら、PerformanceDataにそのノート番号（msg[1]）を通知する
    @Override
    public void execute(java.lang.Object[] objects, TimeSeriesCompatible[] timeSeriesCompatibles)
            throws InterruptedException {
        MidiEventWithTicktime midievt = (MidiEventWithTicktime) objects[0];

        byte[] msg = midievt.getMessageInByteArray();
        
        //★
        if (msg != null && msg.length >= 3 && (msg[0] & 0xF0) == 0x90 && (msg[2] & 0xFF) > 0) {
            if (app == null || !app.isPaused()) {
                //System.out.println("PianoTeacherModule.execute" + msg[0] + " " + msg[1] + " "
                        //+ msg[2] + " " + cmx.getTickPosition());
                
                // 次に演奏すべき対象ノートを取得し、ピンポイントで削除する
                if (performanceData != null) {
                    jp.crestmuse.cmx.elements.MutableNote targetNote = performanceData.getNextNoteToPlay(msg[1]);
                    if (targetNote != null) {
                        performanceData.performed(targetNote);
                    }
                }

                if (rhythmJudge != null) {
                    long tick = cmx.getTickPosition();
                    String result = rhythmJudge.judge(
                            msg[1],
                            tick);

                    if (app != null && (app.rhythmMode || app.currentMode == 0)) {
                        app.setRhythmResult(result);
                    }
                }

                //System.out.println(result);
            }
        }

        if (shouldForwardToMidiOut(msg)) {
            timeSeriesCompatibles[0].add(midievt);
        }
    }

    /**
     * 演奏ターンや一時中断中に PC 側の MIDI Out へ打鍵音が二重出力されるのを防ぐ。
     * 消音中に直前ターンの押鍵が鳴りっぱなしにならないよう NOTE_OFF のみ通す。
     */
    boolean shouldForwardToMidiOut(byte[] msg) {
        if (app == null || !app.shouldMuteMidiOutput()) {
            return true;
        }
        if (msg == null || msg.length < 3) {
            return false;
        }
        int status = msg[0] & 0xF0;
        return status == 0x80 || (status == 0x90 && (msg[2] & 0xFF) == 0);
    }

    @Override
    public Class[] getInputClasses() {
        return new java.lang.Class[] { MidiEventWithTicktime.class };
    }

    @Override
    public Class[] getOutputClasses() {
        return new java.lang.Class[] { MidiEventWithTicktime.class };
    }
}
