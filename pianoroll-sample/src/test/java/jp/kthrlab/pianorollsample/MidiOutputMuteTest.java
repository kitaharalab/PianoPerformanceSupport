package jp.kthrlab.pianorollsample;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import javax.sound.midi.MidiEvent;
import javax.sound.midi.MidiMessage;
import javax.sound.midi.Sequence;
import javax.sound.midi.ShortMessage;
import javax.sound.midi.Track;

import org.junit.jupiter.api.Test;

import jp.crestmuse.cmx.amusaj.sp.MidiEventWithTicktime;
import jp.crestmuse.cmx.amusaj.sp.TimeSeriesCompatible;
import jp.crestmuse.cmx.filewrappers.SCC;
import jp.crestmuse.cmx.processing.CMXController;

class MidiOutputMuteTest {

    @SuppressWarnings("unchecked")
    private static TimeSeriesCompatible<MidiEventWithTicktime> capturingStream(List<MidiEventWithTicktime> captured) {
        return (TimeSeriesCompatible<MidiEventWithTicktime>) Proxy.newProxyInstance(
                MidiOutputMuteTest.class.getClassLoader(),
                new Class<?>[] { TimeSeriesCompatible.class },
                (proxy, method, args) -> {
                    if ("add".equals(method.getName()) && args != null && args.length == 1) {
                        captured.add((MidiEventWithTicktime) args[0]);
                        return null;
                    }
                    return null;
                }
        );
    }

    private static class StubApp extends MyApp {
        boolean pausedState = false;

        @Override
        public boolean isPaused() {
            return pausedState;
        }
    }

    @Test
    void shouldMuteMidiOutputOnlyDuringPlayTurnOrPause() {
        StubApp app = new StubApp();

        // 起動直後（待機・一時中断中）は消音
        app.pausedState = true;
        app.isDemoTurn = true;
        assertTrue(app.shouldMuteMidiOutput());

        // お手本再生中はミュートしない
        app.pausedState = false;
        app.isDemoTurn = true;
        assertFalse(app.shouldMuteMidiOutput());

        // 自分が演奏するターンは PC 側 MIDI Out をミュート
        app.pausedState = false;
        app.isDemoTurn = false;
        assertTrue(app.shouldMuteMidiOutput());
    }

    @Test
    void pianoTeacherModuleSuppressesNoteOnToMidiOutDuringPlayTurnWhileStillEvaluatingNotes() throws Exception {
        String path = getClass().getClassLoader().getResource("kirakira2.mid").getPath();
        SCC scc = CMXController.readSMFAsSCC(path);
        PerformanceData performanceData = new PerformanceData(scc.toDataSet());
        RhythmJudge rhythmJudge = new RhythmJudge(scc.toDataSet());

        StubApp app = new StubApp();
        app.pausedState = false;
        app.isDemoTurn = false; // 演奏ターン

        PianoTeacherModule module = new PianoTeacherModule(scc.toDataSet(), performanceData, rhythmJudge, app);
        List<MidiEventWithTicktime> forwarded = new ArrayList<>();
        TimeSeriesCompatible<?>[] outputs = new TimeSeriesCompatible<?>[] { capturingStream(forwarded) };

        // 1音目 (C4 = 60) の NOTE_ON: 演奏判定は進むが、PC の MidiOutputModule へは送られない
        MidiEventWithTicktime noteOn = MidiEventWithTicktime.createNoteOnEvent(0L, 0, 60, 100);
        module.execute(new Object[] { noteOn }, outputs);

        assertFalse(performanceData.hasNotesToPlay(0L), "Played note should still be marked as performed");
        assertTrue(forwarded.isEmpty(), "NOTE_ON must not be forwarded to PC MIDI Out during play turn");

        // サステインペダル等の CC も演奏ターン中は PC MIDI Out へ流さない
        MidiEventWithTicktime cc = MidiEventWithTicktime.createControlChangeEvent(10L, 0, 64, 127);
        module.execute(new Object[] { cc }, outputs);
        assertTrue(forwarded.isEmpty(), "Control change must not be forwarded to PC MIDI Out during play turn");

        // NOTE_OFF (0x80 と 0x90 vel=0) は鳴りっぱなし防止のため通す
        MidiEventWithTicktime noteOff = MidiEventWithTicktime.createNoteOffEvent(20L, 0, 60, 0);
        MidiEventWithTicktime noteOnZeroVel = MidiEventWithTicktime.createNoteOnEvent(30L, 0, 60, 0);
        module.execute(new Object[] { noteOff }, outputs);
        module.execute(new Object[] { noteOnZeroVel }, outputs);
        assertEquals(2, forwarded.size(), "NOTE_OFF events should still pass through to avoid stuck notes");

        // お手本ターンに戻ったら通常通り転送される
        app.isDemoTurn = true;
        module.execute(new Object[] { noteOn }, outputs);
        assertEquals(3, forwarded.size());
    }

    @Test
    void musicDataSilentSequenceHasNoNotesAndMatchesSongLength() throws Exception {
        MusicData data = new MusicData("kirakira2.mid", 800, 0, 4, 48, 1, 12);
        Sequence orig = data.getScc().toDataSet().getMIDISequence();
        Sequence silent = data.getSilentSequence();

        assertNotNull(silent);
        assertEquals(orig.getTickLength(), silent.getTickLength());
        assertEquals(orig.getMicrosecondLength(), silent.getMicrosecondLength());

        for (Track track : silent.getTracks()) {
            for (int i = 0; i < track.size(); i++) {
                MidiEvent ev = track.get(i);
                MidiMessage msg = ev.getMessage();
                if (msg instanceof ShortMessage sm) {
                    int cmd = sm.getCommand();
                    assertFalse(cmd == ShortMessage.NOTE_ON || cmd == ShortMessage.NOTE_OFF,
                            "Silent sequence must not contain NOTE_ON or NOTE_OFF");
                }
            }
        }
    }
}
