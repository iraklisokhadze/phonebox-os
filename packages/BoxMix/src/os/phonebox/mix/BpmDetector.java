package os.phonebox.mix;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.util.Log;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;

/**
 * Estimates a track's tempo. Decodes up to a minute of audio (from 30 s in, when the track is long enough), turns it
 * into an onset-strength curve (rises in loudness) and finds the beat period whose multiples line up best with it.
 * Takes a second or two on the Nexus 7; run it off the main thread.
 */
final class BpmDetector {
    private static final String TAG = "BoxMix";
    /** Onset curve frames per second. */
    static final int FRAMES_PER_SECOND = 200;
    private static final long ANALYZE_US = 60_000_000L;
    private static final float MIN_BPM = 78f;
    private static final float MAX_BPM = 175f;

    private BpmDetector() {
    }

    /** The tempo in beats per minute, or 0 if it could not be found. */
    static float detect(Context context, Uri uri) {
        MediaExtractor extractor = new MediaExtractor();
        MediaCodec codec = null;
        try {
            extractor.setDataSource(context, uri, null);
            MediaFormat format = null;
            String mime = null;
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat f = extractor.getTrackFormat(i);
                String m = f.getString(MediaFormat.KEY_MIME);
                if (m != null && m.startsWith("audio/")) {
                    extractor.selectTrack(i);
                    format = f;
                    mime = m;
                    break;
                }
            }
            if (format == null) return 0;

            long durationUs = format.containsKey(MediaFormat.KEY_DURATION) ? format.getLong(MediaFormat.KEY_DURATION) : 0;
            long startUs = durationUs > 2 * ANALYZE_US ? 30_000_000L : 0;
            long endUs = startUs + ANALYZE_US;
            if (startUs > 0) extractor.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC);

            codec = MediaCodec.createDecoderByType(mime);
            codec.configure(format, null, null, 0);
            codec.start();

            int rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            int channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            int hop = Math.max(1, rate / FRAMES_PER_SECOND);
            float[] energy = new float[(int) (FRAMES_PER_SECOND * (ANALYZE_US / 1_000_000L + 5))];
            int frames = 0;
            double sum = 0;
            int inHop = 0;

            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputDone = false;
            boolean outputDone = false;
            int idle = 0;
            while (!outputDone && frames < energy.length && idle < 500) {
                if (!inputDone) {
                    int in = codec.dequeueInputBuffer(10_000);
                    if (in >= 0) {
                        ByteBuffer buf = codec.getInputBuffer(in);
                        int size = buf == null ? -1 : extractor.readSampleData(buf, 0);
                        if (size < 0 || extractor.getSampleTime() > endUs) {
                            codec.queueInputBuffer(in, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            codec.queueInputBuffer(in, 0, size, extractor.getSampleTime(), 0);
                            extractor.advance();
                        }
                    }
                }
                int out = codec.dequeueOutputBuffer(info, 10_000);
                if (out >= 0) {
                    idle = 0;
                    ByteBuffer buf = codec.getOutputBuffer(out);
                    if (buf != null && info.size > 0) {
                        buf.position(info.offset);
                        buf.limit(info.offset + info.size);
                        ShortBuffer pcm = buf.slice().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
                        while (pcm.remaining() >= channels && frames < energy.length) {
                            float mono = 0;
                            for (int c = 0; c < channels; c++) mono += pcm.get();
                            sum += mono * mono;
                            if (++inHop == hop) {
                                energy[frames++] = (float) Math.log1p(sum / hop);
                                sum = 0;
                                inHop = 0;
                            }
                        }
                    }
                    codec.releaseOutputBuffer(out, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true;
                } else if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat f = codec.getOutputFormat();
                    rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    channels = Math.max(1, f.getInteger(MediaFormat.KEY_CHANNEL_COUNT));
                    hop = Math.max(1, rate / FRAMES_PER_SECOND);
                } else {
                    idle++;
                }
            }
            return fromEnergy(energy, frames);
        } catch (Exception e) {
            Log.w(TAG, "tempo detection failed for " + uri, e);
            return 0;
        } finally {
            if (codec != null) {
                try {
                    codec.stop();
                } catch (IllegalStateException ignored) {
                    // Not started.
                }
                codec.release();
            }
            extractor.release();
        }
    }

    /** Tempo from a log-energy curve sampled at {@link #FRAMES_PER_SECOND}; 0 if there is too little audio. */
    static float fromEnergy(float[] energy, int frames) {
        if (frames < FRAMES_PER_SECOND * 10) return 0;
        // Onset strength: how much louder each frame is than the previous one.
        float[] onset = new float[frames];
        double mean = 0;
        for (int i = 1; i < frames; i++) {
            float d = energy[i] - energy[i - 1];
            onset[i] = d > 0 ? d : 0;
            mean += onset[i];
        }
        mean /= frames;
        for (int i = 0; i < frames; i++) onset[i] -= (float) mean;

        // Autocorrelation up to four beats of the slowest tempo.
        int maxLag = (int) Math.ceil(4 * 60f * FRAMES_PER_SECOND / MIN_BPM) + 2;
        maxLag = Math.min(maxLag, frames / 2);
        float[] acf = new float[maxLag + 1];
        for (int lag = 1; lag <= maxLag; lag++) {
            double s = 0;
            for (int i = lag; i < frames; i++) s += onset[i] * onset[i - lag];
            acf[lag] = (float) (s / (frames - lag));
        }

        // Score each beat period (in 0.05-frame steps) by the correlation at 1, 2 and 4 beats, which sharpens the
        // estimate, with a mild preference for tempos near 120 BPM.
        float bestBpm = 0;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (float bpm = MIN_BPM; bpm <= MAX_BPM; bpm += 0.05f) {
            double lag = 60.0 * FRAMES_PER_SECOND / bpm;
            if (4 * lag + 1 >= maxLag) continue;
            double score = at(acf, lag) + 0.5 * at(acf, 2 * lag) + 0.25 * at(acf, 4 * lag);
            double octave = Math.log(bpm / 120.0) / Math.log(2);
            score *= Math.exp(-0.5 * octave * octave / 0.64);
            if (score > bestScore) {
                bestScore = score;
                bestBpm = bpm;
            }
        }
        return bestScore > 0 ? Math.round(bestBpm * 10) / 10f : 0;
    }

    private static double at(float[] acf, double lag) {
        int i = (int) lag;
        double f = lag - i;
        return acf[i] * (1 - f) + acf[i + 1] * f;
    }
}
