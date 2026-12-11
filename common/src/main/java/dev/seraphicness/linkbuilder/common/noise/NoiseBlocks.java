package dev.seraphicness.linkbuilder.common.noise;

import java.util.Arrays;

/** Which of several blocks a noise value stands for: by each block's share of the area, or by fixed limits. */
public final class NoiseBlocks {

    private final double[] limits;

    private NoiseBlocks(double[] limits) {
        this.limits = limits;
    }

    /** Every block covers its weight's share of the area, whatever the noise looks like. */
    public static NoiseBlocks shares(Noise noise, double[] weights) {
        double[] values = noise.spread(4096), limits = new double[weights.length - 1];
        double total = Arrays.stream(weights).sum(), sum = 0;
        for (int i = 0; i < limits.length; i++) {
            sum += weights[i];
            limits[i] = values[Math.clamp((int) Math.round(sum / total * values.length), 0, values.length - 1)];
        }
        return new NoiseBlocks(limits);
    }

    /** Block {@code i} is used below limit {@code i}; limits that are missing divide the rest evenly. */
    public static NoiseBlocks limits(int blocks, String text) {
        double[] limits = new double[blocks - 1];
        String[] given = text.isBlank() ? new String[0] : text.split("[,; ]+");
        double before = 0;
        for (int i = 0; i < limits.length; i++) {
            before = i < given.length ? Math.max(before, Double.parseDouble(given[i])) : before + (1 - before) / (blocks - i);
            limits[i] = before;
        }
        return new NoiseBlocks(limits);
    }

    public int at(double value) {
        int i = 0;
        while (i < limits.length && value >= limits[i]) {
            i++;
        }
        return i;
    }
}
