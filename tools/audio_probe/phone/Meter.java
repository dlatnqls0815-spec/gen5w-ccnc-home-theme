package io.github.k8probe.phone;

/** One 100 ms PCM block. Store peaks per bin, never the input samples. */
final class Meter {
    final float[] peaks = new float[96];
    int quiet, longest, blocks, audible;
    double db;

    void read(short[] pcm, int count) {
        java.util.Arrays.fill(peaks, 0f);
        double sum = 0;
        for (int i = 0; i < count; i++) {
            float a = Math.abs((int) pcm[i]) / 32768f;
            sum += a * a;
            int bin = i * peaks.length / count;
            peaks[bin] = Math.max(peaks[bin], a);
        }
        db = 10 * Math.log10(Math.max(1e-12, sum / count));
        blocks++;
        if (db < -75) {
            longest = Math.max(longest, ++quiet);
        } else {
            quiet = 0;
            audible++;
        }
    }

    String summary() {
        return "신호 " + audible / 10.0 + "초  ·  최장 무음 " + longest / 10.0 + "초";
    }
}
