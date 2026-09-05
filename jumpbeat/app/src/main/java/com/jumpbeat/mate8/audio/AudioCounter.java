package com.jumpbeat.mate8.audio;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Process;
import android.os.SystemClock;

public final class AudioCounter {
    public interface Callback {
        void onJump();
        void onError(String message);
    }

    private static final int SAMPLE_RATE = 22050;

    private final Callback callback;
    private final JumpDetector detector = new JumpDetector();
    private volatile boolean running = false;
    private Thread worker;
    private AudioRecord recorder;

    public AudioCounter(Callback callback) {
        this.callback = callback;
    }

    public void setSensitivity(int level) {
        detector.setSensitivity(level);
    }

    public synchronized boolean start() {
        if (running) {
            return true;
        }

        int minBuffer = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT);
        if (minBuffer <= 0) {
            minBuffer = 4096;
        }
        final int bufferBytes = Math.max(4096, minBuffer * 2);

        try {
            recorder = new AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferBytes);
        } catch (RuntimeException e) {
            callback.onError("无法打开麦克风");
            recorder = null;
            return false;
        }

        if (recorder.getState() != AudioRecord.STATE_INITIALIZED) {
            recorder.release();
            recorder = null;
            callback.onError("麦克风初始化失败");
            return false;
        }

        detector.reset();
        running = true;
        try {
            recorder.startRecording();
        } catch (RuntimeException e) {
            running = false;
            recorder.release();
            recorder = null;
            callback.onError("无法开始录音");
            return false;
        }

        final AudioRecord activeRecorder = recorder;
        worker = new Thread(new Runnable() {
            @Override
            public void run() {
                Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
                short[] samples = new short[Math.max(1024, bufferBytes / 2)];
                while (running) {
                    int read;
                    try {
                        read = activeRecorder.read(samples, 0, samples.length);
                    } catch (RuntimeException e) {
                        if (running) {
                            callback.onError("读取麦克风失败");
                        }
                        break;
                    }
                    if (read > 0 && detector.process(samples, read, SystemClock.elapsedRealtime())) {
                        callback.onJump();
                    }
                }
            }
        }, "JumpBeat-Audio");
        worker.start();
        return true;
    }

    public synchronized void stop() {
        running = false;
        if (recorder != null) {
            try {
                recorder.stop();
            } catch (RuntimeException ignored) {
            }
        }
        if (worker != null) {
            try {
                worker.join(400L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            worker = null;
        }
        if (recorder != null) {
            recorder.release();
            recorder = null;
        }
    }

    public boolean isRunning() {
        return running;
    }
}
