package jp.kthrlab.pianorollsample;

import java.util.Arrays;

import jp.crestmuse.cmx.amusaj.sp.MidiEventWithTicktime;
import jp.crestmuse.cmx.amusaj.sp.SPModule;
import jp.crestmuse.cmx.amusaj.sp.TimeSeriesCompatible;
import jp.crestmuse.cmx.filewrappers.SCCDataSet;
import jp.crestmuse.cmx.processing.CMXController;
import jp.kthrlab.pianoroll.CurrentInputState;

public class ReceiverModule extends SPModule {

    private static volatile boolean stopRequested = false;
    CMXController cmx = CMXController.getInstance();
    private static MidiRecorder recorder = new MidiRecorder();
    private MidiRecorder midiRecorder;
    private PerformanceData performanceData;
    private GazeReceiver gazeReceiver;
    private MyApp app;

    SCCDataSet sccDataSet;
    private static long currentTickPosition = 0;
    private long noteLengthMillis = 500;
    private static long lastCorrectOnset = -1;

    public static long getLastCorrectOnset() {
        return lastCorrectOnset;
    }

    public static void setTickPosition(long tick) {
        currentTickPosition = tick;
    }

    public static boolean isStopRequested() {
        return stopRequested;
    }

    public static void requestStop() {
        stopRequested = true;
    }

    ReceiverModule(SCCDataSet sccDataSet, MidiRecorder midiRecorder, PerformanceData performanceData) {
        this.sccDataSet = sccDataSet;
        this.midiRecorder = midiRecorder;
        this.performanceData = performanceData;
    }

    public void setGazeReceiver(GazeReceiver gazeReceiver) {
        this.gazeReceiver = gazeReceiver;
    }

    public void setApp(MyApp app) {
        this.app = app;
    }

    public void updatePerformanceData(PerformanceData performanceData) {
        this.performanceData = performanceData;
    }

    public void updateSccDataSet(SCCDataSet sccDataSet) {
        this.sccDataSet = sccDataSet;
    }

    @Override
    public void execute(Object[] objects, TimeSeriesCompatible[] tsc) throws InterruptedException {
        MidiEventWithTicktime midievt = (MidiEventWithTicktime) objects[0];
        byte[] msg = midievt.getMessageInByteArray();
        long currentTick = currentTickPosition;

        midiRecorder.record(msg);

        // MIDI NOTE ON
        if ((msg[0] & 0xF0) == 0x90 && msg[2] > 0) {
            int inputPitch = msg[1];
            int velocity = msg[2] & 0xFF;
            if (gazeReceiver != null) {
                gazeReceiver.logMidiEvent("NOTE_ON", inputPitch, velocity);
            }
            CurrentInputState.setCurrentNote(inputPitch);

            // 一時中断中でない場合のみ、練習進行・正解ノート判定を行う
            if (app == null || !app.isPaused()) {
                jp.crestmuse.cmx.elements.MutableNote targetNote = null;
                if (performanceData != null) {
                    targetNote = performanceData.getNextNoteToPlay(inputPitch);
                }

                if (targetNote != null) {
                    long targetOnset = targetNote.onset();
                    lastCorrectOnset = targetOnset;
                    requestStop(false); // 停止フラグ解除
                    cmx.playMusic();
                } else {
                    // 不正ノートなら停止
                    requestStop(true); // 停止フラグセット
                    cmx.stopMusic();
                }
            }
        }
        // NOTE OFF
        if ((msg[0] & 0xF0) == 0x80 || ((msg[0] & 0xF0) == 0x90 && msg[2] == 0)) {
            int inputPitch = msg[1];
            int velocity = msg[2] & 0xFF;
            if (gazeReceiver != null) {
                gazeReceiver.logMidiEvent("NOTE_OFF", inputPitch, velocity);
            }
            if (CurrentInputState.getCurrentNote() == inputPitch) {
                CurrentInputState.setCurrentNote(-1);
            }

        }
        tsc[0].add(midievt);
    }

    public static void requestStop(boolean value) {
        stopRequested = value;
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