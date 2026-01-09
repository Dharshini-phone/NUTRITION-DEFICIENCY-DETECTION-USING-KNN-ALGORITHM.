import java.awt.Color;
import java.util.Random;

public class KMeans {

    public static class ClusterResult {
        public Color[] centers;
        public int[] counts;
    }

    public static ClusterResult cluster(Color[] pixels, int k, int maxIterations) {

        Color[] centers = new Color[k];
        Random random = new Random();

        // Step 1: Initialize cluster centers randomly
        for (int i = 0; i < k; i++) {
            centers[i] = pixels[random.nextInt(pixels.length)];
        }

        int[] labels = new int[pixels.length];
        boolean changed = true;
        int iteration = 0;

        while (changed && iteration < maxIterations) {
            changed = false;

            // Step 2: Assign each pixel to nearest center
            for (int i = 0; i < pixels.length; i++) {
                double minDist = Double.MAX_VALUE;
                int bestCluster = 0;

                for (int j = 0; j < k; j++) {
                    double dist = colorDistance(pixels[i], centers[j]);
                    if (dist < minDist) {
                        minDist = dist;
                        bestCluster = j;
                    }
                }

                if (labels[i] != bestCluster) {
                    changed = true;
                    labels[i] = bestCluster;
                }
            }

            // Step 3: Recalculate cluster centers
            int[] rSum = new int[k];
            int[] gSum = new int[k];
            int[] bSum = new int[k];
            int[] count = new int[k];

            for (int i = 0; i < pixels.length; i++) {
                int cluster = labels[i];
                rSum[cluster] += pixels[i].getRed();
                gSum[cluster] += pixels[i].getGreen();
                bSum[cluster] += pixels[i].getBlue();
                count[cluster]++;
            }

            for (int j = 0; j < k; j++) {
                if (count[j] > 0) {
                    centers[j] = new Color(rSum[j] / count[j], gSum[j] / count[j], bSum[j] / count[j]);
                }
            }

            iteration++;
        }

        ClusterResult result = new ClusterResult();
        result.centers = centers;
        result.counts = new int[k];

        // Count cluster sizes
        for (int i = 0; i < labels.length; i++) {
            result.counts[labels[i]]++;
        }

        return result;
    }

    private static double colorDistance(Color c1, Color c2) {
        return Math.sqrt(
            Math.pow(c1.getRed() - c2.getRed(), 2) +
            Math.pow(c1.getGreen() - c2.getGreen(), 2) +
            Math.pow(c1.getBlue() - c2.getBlue(), 2)
        );
    }
}
