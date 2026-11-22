package io.github.davidgith1.vndsandroideink.vn3d;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;

import java.io.File;

/**
 * Voices and sound effects for 3DVN games through one long-lived {@link AudioTrack}.
 *
 * <p>The reader's usual way (a new MediaPlayer per sound) builds a fresh decoder and audio
 * output for every voice line; on modest devices setting that up makes the music stutter
 * each time. Here a clip is decoded off the UI thread (by 3DVN's own decoders, so MS-ADPCM
 * WAVs play too) and written to the same track, which between sounds is only paused and
 * flushed, not rebuilt (unless the sample rate or channel count changes).
 */
public final class PcmSoundPlayer {
    private static final int CHUNK_FRAMES = 4096;

    private final Object lock = new Object();
    private final Thread worker;
    private AudioTrack track;
    private int trackRate, trackChannels;
    private float volume = 1f;

    // the request the worker should play next (guarded by lock)
    private File pendingFile;
    private int pendingTimes;
    private int generation;          // bumped by every play/stop: older work gives up
    private boolean paused, released;

    // what is playing now (worker state, read under lock by remainingMs)
    private boolean looping;
    private long totalFrames;        // frames this play writes (all repeats), -1 = endless
    private int playRate = 1;
    private long writtenFrames;

    public PcmSoundPlayer() {
        worker = new Thread(this::run, "3dvn-sound");
        worker.setDaemon(true);
        worker.start();
    }

    /** Plays {@code file} {@code times} times (negative: until stopped). Replaces what's playing. */
    public void play(File file, int times) {
        synchronized (lock) {
            generation++;
            pendingFile = file;
            pendingTimes = times;
            stopTrackLocked();
            lock.notifyAll();
        }
    }

    public void stop() {
        synchronized (lock) {
            generation++;
            pendingFile = null;
            stopTrackLocked();
            totalFrames = 0;
            lock.notifyAll();
        }
    }

    public void pause() {
        synchronized (lock) {
            paused = true;
            if (track != null && track.getPlayState() == AudioTrack.PLAYSTATE_PLAYING) {
                track.pause();
            }
        }
    }

    public void resume() {
        synchronized (lock) {
            paused = false;
            if (track != null && totalFrames != 0) {
                track.play();
            }
            lock.notifyAll();
        }
    }

    public void setVolume(float value) {
        synchronized (lock) {
            volume = value;
            if (track != null) {
                track.setVolume(value);
            }
        }
    }

    /** How long the current sound has left (0 for a loop or nothing playing). */
    public long remainingMs() {
        synchronized (lock) {
            if (track == null || looping || totalFrames <= 0) {
                return 0;
            }
            long played = track.getPlaybackHeadPosition() & 0xFFFFFFFFL;
            return Math.max(0, (totalFrames - played) * 1000 / playRate);
        }
    }

    public void release() {
        synchronized (lock) {
            released = true;
            generation++;
            if (track != null) {
                track.release();
                track = null;
            }
            lock.notifyAll();
        }
    }

    private void stopTrackLocked() {
        if (track != null) {
            track.pause();
            track.flush();
        }
    }

    // ---- worker --------------------------------------------------------------------------

    private void run() {
        while (true) {
            File file;
            int times, myGeneration;
            synchronized (lock) {
                while (!released && pendingFile == null) {
                    waitLocked();
                }
                if (released) {
                    return;
                }
                file = pendingFile;
                times = pendingTimes;
                pendingFile = null;
                myGeneration = generation;
            }
            int[] info = new int[2];
            short[] pcm = file.isFile() ? Vn3dNative.decode(file.getAbsolutePath(), info) : null;
            if (pcm == null || info[0] <= 0) {
                continue;
            }
            int rate = info[0], channels = info[1];
            long frames = pcm.length / channels;
            synchronized (lock) {
                if (myGeneration != generation || released) {
                    continue;   // replaced or stopped while decoding
                }
                if (track == null || trackRate != rate || trackChannels != channels) {
                    if (track != null) {
                        track.release();
                    }
                    track = newTrack(rate, channels);
                    trackRate = rate;
                    trackChannels = channels;
                    if (track == null) {
                        continue;
                    }
                }
                track.setVolume(volume);
                looping = times < 0;
                totalFrames = looping ? -1 : frames * Math.max(1, times);
                playRate = rate;
                writtenFrames = 0;
                if (!paused) {
                    track.play();
                }
            }
            int repeats = times < 0 ? Integer.MAX_VALUE : Math.max(1, times);
            write:
            for (int round = 0; round < repeats; round++) {
                for (int at = 0; at < pcm.length; ) {
                    AudioTrack target;
                    synchronized (lock) {
                        while (paused && myGeneration == generation && !released) {
                            waitLocked();
                        }
                        if (myGeneration != generation || released) {
                            break write;
                        }
                        target = track;
                    }
                    int count = Math.min(CHUNK_FRAMES * channels, pcm.length - at);
                    // non-blocking: a paused (or flushed) track never leaves the worker stuck
                    int written = target.write(pcm, at, count, AudioTrack.WRITE_NON_BLOCKING);
                    if (written < 0) {
                        break write;
                    }
                    if (written == 0) {
                        synchronized (lock) {
                            try {
                                lock.wait(15);   // the track is full: wait for it to play some
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                                break write;
                            }
                        }
                        continue;
                    }
                    at += written;
                    synchronized (lock) {
                        writtenFrames += written / channels;
                    }
                }
            }
        }
    }

    private static AudioTrack newTrack(int rate, int channels) {
        int mask = channels == 2 ? AudioFormat.CHANNEL_OUT_STEREO : AudioFormat.CHANNEL_OUT_MONO;
        int minimum = AudioTrack.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT);
        if (minimum <= 0) {
            return null;
        }
        try {
            return new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_GAME)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build())
                    .setAudioFormat(new AudioFormat.Builder()
                            .setSampleRate(rate)
                            .setChannelMask(mask)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .build())
                    .setBufferSizeInBytes(Math.max(minimum, rate * channels))   // ~0.5 s
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private void waitLocked() {
        try {
            lock.wait();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
