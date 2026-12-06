package jp.crestmuse.cmx.sound;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import javax.sound.midi.InvalidMidiDataException;
import javax.sound.midi.MidiDevice;
import javax.sound.midi.MidiSystem;
import javax.sound.midi.MidiUnavailableException;
import javax.sound.midi.Receiver;
import javax.sound.midi.Sequence;
import javax.sound.midi.Sequencer;
import javax.sound.midi.Synthesizer;
import javax.sound.midi.Transmitter;

/**
 * Local override of cmx_jre's SMFPlayer without the "(SMFPlayer) start playing...."
 * System.err debug print in {@link #play()}.
 */
public class SMFPlayer implements MusicPlayer {
    Sequence sequence = null;
    Sequencer sequencer = null;

    public SMFPlayer() throws MidiUnavailableException {
        this.sequencer = MidiSystem.getSequencer();
        this.sequencer.open();
        if (!(this.sequencer instanceof Synthesizer)) {
            Synthesizer synth = MidiSystem.getSynthesizer();
            synth.open();
            Receiver r = synth.getReceiver();
            Transmitter t = this.sequencer.getTransmitter();
            t.setReceiver(r);
        }
    }

    public SMFPlayer(MidiDevice device) throws MidiUnavailableException {
        this.sequencer = MidiSystem.getSequencer(false);
        Receiver r = device.getReceiver();
        Transmitter t = this.sequencer.getTransmitter();
        t.setReceiver(r);
        this.sequencer.open();
    }

    public Sequencer getSequencer() {
        return this.sequencer;
    }

    public void readSMF(String filename) throws InvalidMidiDataException, IOException {
        readSMF(new File(filename));
    }

    public void readSMF(File file) throws InvalidMidiDataException, IOException {
        stop();
        this.sequence = MidiSystem.getSequence(file);
        this.sequencer.setSequence(this.sequence);
    }

    public void readSMF(InputStream is) throws InvalidMidiDataException, IOException {
        stop();
        this.sequence = MidiSystem.getSequence(new BufferedInputStream(is));
        this.sequencer.setSequence(this.sequence);
    }

    public void readSMF(Sequence seq) throws InvalidMidiDataException {
        stop();
        this.sequence = seq;
        this.sequencer.setSequence(seq);
    }

    @Override
    public void play() {
        if (this.sequencer.getSequence() != null) {
            this.sequencer.start();
        }
    }

    public void back() {
        this.sequencer.setTickPosition(0L);
    }

    @Override
    public boolean isNowPlaying() {
        return this.sequencer.isRunning();
    }

    @Override
    public void stop() {
        if (this.sequencer.isRunning()) {
            this.sequencer.stop();
        }
    }

    @Override
    public void setLoopEnabled(boolean flag) {
        throw new UnsupportedOperationException("not implemented yet");
    }

    @Override
    public long getMicrosecondLength() {
        return this.sequencer.getMicrosecondLength();
    }

    @Override
    public long getMicrosecondPosition() {
        return this.sequencer.getMicrosecondPosition();
    }

    @Override
    public void setMicrosecondPosition(long pos) {
        this.sequencer.setMicrosecondPosition(pos);
    }

    @Override
    public void run() {
    }

    public void close() {
        stop();
        if (this.sequencer.isOpen()) {
            this.sequencer.close();
        }
    }

    @Override
    public int getTicksPerBeat() {
        return this.sequence.getResolution();
    }

    @Override
    public long getTickPosition() {
        return this.sequencer.getTickPosition();
    }

    public void setTickPosition(long tick) {
        this.sequencer.setTickPosition(tick);
    }

    public float getTempoInBPM() {
        return this.sequencer.getTempoInBPM();
    }

    public void setTempoInBPM(float bpm) {
        this.sequencer.setTempoInBPM(bpm);
    }

    public void setTempoInBPM(double bpm) {
        setTempoInBPM((float) bpm);
    }
}
