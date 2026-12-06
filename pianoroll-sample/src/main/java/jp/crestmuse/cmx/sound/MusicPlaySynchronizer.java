package jp.crestmuse.cmx.sound;

import java.util.ArrayList;
import java.util.List;

/**
 * Local override of cmx_jre's MusicPlaySynchronizer without the
 * "isNowPlaying(): ..., isStoppedByUser(): ..." System.out debug print in {@link #run()}.
 */
public class MusicPlaySynchronizer implements Runnable {
    private MusicPlayer player;
    private List<MusicPlaySynchronized> synclist = new ArrayList<>();
    private List<MusicListener> listeners = new ArrayList<>();
    private boolean playerThreadStarted = false;
    private boolean syncThreadStarted = false;
    private boolean stoppedByUser = false;
    private long sleeptime = 100L;

    public MusicPlaySynchronizer(MusicPlayer player) {
        this.player = player;
    }

    public void addSynchronizedComponent(MusicPlaySynchronized sync) {
        this.synclist.add(sync);
    }

    public void addMusicListener(MusicListener listener) {
        this.listeners.add(listener);
    }

    public void play() {
        this.player.play();
        new Thread(this).start();
        this.playerThreadStarted = true;
        this.syncThreadStarted = true;
        this.stoppedByUser = false;
    }

    public void stop() {
        this.stoppedByUser = true;
        if (this.player != null) {
            this.player.stop();
        }
    }

    public boolean isStoppedByUser() {
        return this.stoppedByUser;
    }

    public boolean isNowPlaying() {
        return this.player != null && this.player.isNowPlaying();
    }

    public void setSleepTime(long sleeptime) {
        this.sleeptime = sleeptime;
    }

    @Override
    public void run() {
        for (MusicPlaySynchronized s : this.synclist) {
            s.start(this);
        }
        for (MusicListener l : this.listeners) {
            l.musicStarted(this);
        }
        try {
            while (isNowPlaying() && !isStoppedByUser()) {
                if (isNowPlaying()) {
                    long tick = -1L;
                    try {
                        tick = this.player.getTickPosition();
                    } catch (UnsupportedOperationException e) {
                        // Ignore players that do not expose tick positions.
                    }
                    long micro = this.player.getMicrosecondPosition();
                    double sec = (double) micro / 1000000.0;
                    for (MusicPlaySynchronized s : this.synclist) {
                        s.synchronize(sec, tick, this);
                    }
                    for (MusicListener l : this.listeners) {
                        l.synchronize(sec, tick, this);
                    }
                }
                Thread.sleep(this.sleeptime);
            }
        } catch (InterruptedException e) {
            e.printStackTrace();
        }
        for (MusicListener l : this.listeners) {
            l.musicStopped(this);
        }
        for (MusicPlaySynchronized s : this.synclist) {
            s.stop(this);
        }
        this.syncThreadStarted = false;
    }
}
