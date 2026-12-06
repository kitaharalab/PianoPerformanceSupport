package jp.kthrlab.pianorollsample;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;

import javax.sound.midi.Sequence;

import org.junit.jupiter.api.Test;

import jp.crestmuse.cmx.sound.MusicPlaySynchronizer;
import jp.crestmuse.cmx.sound.MusicPlayer;
import jp.crestmuse.cmx.sound.SMFPlayer;

class ConsoleOutputSuppressionTest {

    @Test
    void musicPlaySynchronizerDoesNotPrintStatusOnStop() {
        MusicPlayer fakePlayer = (MusicPlayer) Proxy.newProxyInstance(
                ConsoleOutputSuppressionTest.class.getClassLoader(),
                new Class<?>[] { MusicPlayer.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "isNowPlaying" -> false;
                    case "getTickPosition", "getMicrosecondPosition", "getMicrosecondLength" -> 0L;
                    case "getTicksPerBeat" -> 480;
                    default -> null;
                }
        );

        PrintStream origOut = System.out;
        ByteArrayOutputStream capturedOut = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(capturedOut, true, StandardCharsets.UTF_8));
            MusicPlaySynchronizer sync = new MusicPlaySynchronizer(fakePlayer);
            sync.stop();
            sync.run();
        } finally {
            System.setOut(origOut);
        }

        assertEquals("", capturedOut.toString(StandardCharsets.UTF_8));
    }

    @Test
    void smfPlayerPlayDoesNotPrintToSystemErr() throws Exception {
        PrintStream origErr = System.err;
        ByteArrayOutputStream capturedErr = new ByteArrayOutputStream();
        SMFPlayer player = new SMFPlayer();
        try {
            player.readSMF(new Sequence(Sequence.PPQ, 480));
            System.setErr(new PrintStream(capturedErr, true, StandardCharsets.UTF_8));
            player.play();
            player.stop();
        } finally {
            System.setErr(origErr);
            player.close();
        }

        assertEquals("", capturedErr.toString(StandardCharsets.UTF_8));
    }

    @Test
    void filteredPrintStreamSuppressesTargetMessagesAndPreservesOtherOutput() {
        ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
        PrintStream filteredOut = MyApp.createFilteredPrintStream(
                new PrintStream(outBuf, true, StandardCharsets.UTF_8),
                "isNowPlaying(): "
        );
        filteredOut.println("isNowPlaying(): false, isStoppedByUser(): true");
        filteredOut.println("normal log line");
        assertEquals("normal log line" + System.lineSeparator(), outBuf.toString(StandardCharsets.UTF_8));

        ByteArrayOutputStream errBuf = new ByteArrayOutputStream();
        PrintStream filteredErr = MyApp.createFilteredPrintStream(
                new PrintStream(errBuf, true, StandardCharsets.UTF_8),
                "(SMFPlayer) start playing"
        );
        filteredErr.println("(SMFPlayer) start playing....10000000");
        filteredErr.println("real error");
        assertEquals("real error" + System.lineSeparator(), errBuf.toString(StandardCharsets.UTF_8));
    }
}
