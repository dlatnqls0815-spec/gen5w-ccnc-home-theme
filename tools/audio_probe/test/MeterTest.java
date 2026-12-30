package io.github.k8probe.phone;

public final class MeterTest {
    public static void main(String[] args) {
        Meter m = new Meter();
        short[] block = new short[9600];
        for (int i=0; i<20; i++) m.read(block, block.length);
        assert m.quiet == 20 && m.audible == 0 && m.db == -120;
        block[0] = Short.MIN_VALUE;
        m.read(block, block.length);
        assert m.peaks[0] == 1 && m.quiet == 0 && m.longest == 20;
        java.util.Arrays.fill(block, (short)16384);
        m.read(block, block.length);
        assert Math.abs(m.db + 6.0206) < .001 && m.audible == 2;
        java.util.Arrays.fill(block, (short)0);
        m.read(block, block.length);
        assert m.peaks[0] == 0 && m.quiet == 1 && m.longest == 20;
        System.out.println("Meter OK");
    }
}
