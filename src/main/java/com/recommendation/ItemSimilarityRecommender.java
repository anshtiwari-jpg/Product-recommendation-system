package com.recommendation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Item-to-item similarity recommender operating on SVD-decomposed product rows.
 * Supports both Cosine similarity (recommended default) and Pearson correlation
 * (matching numpy.corrcoef from the original notebook).
 */
public final class ItemSimilarityRecommender {

    private static final double NORM_EPS = 1e-12;

    public enum Metric {
        COSINE,
        PEARSON
    }

    public record Recommendation(String productId, double score) {
    }

    private final List<String> productIds;
    private final Map<String, Integer> productIndex;
    private final double[][] normalizedRows;
    private final boolean[] validRow;
    private final int nonZeroCount;
    private final Metric metric;

    public ItemSimilarityRecommender(
            List<String> productIds,
            double[][] decomposed,
            Metric metric) {
        this.productIds = productIds;
        this.metric = metric;
        int m = productIds.size();
        this.productIndex = new HashMap<>(m * 2);
        this.normalizedRows = new double[m][];
        this.validRow = new boolean[m];

        int valid = 0;
        for (int i = 0; i < m; i++) {
            productIndex.put(productIds.get(i), i);
            double[] row = decomposed[i];
            double[] prepared = prepareRow(row, metric);
            if (prepared != null) {
                normalizedRows[i] = prepared;
                validRow[i] = true;
                valid++;
            }
        }
        this.nonZeroCount = valid;
    }

    private static double[] prepareRow(double[] row, Metric metric) {
        int k = row.length;
        if (k == 0) {
            return null;
        }
        double mean = 0.0;
        if (metric == Metric.PEARSON) {
            for (double v : row) {
                mean += v;
            }
            mean /= k;
        }

        double[] centered = new double[k];
        double normSq = 0.0;
        for (int j = 0; j < k; j++) {
            double val = row[j] - mean;
            centered[j] = val;
            normSq += val * val;
        }

        double norm = Math.sqrt(normSq);
        if (norm < NORM_EPS) {
            return null;
        }

        for (int j = 0; j < k; j++) {
            centered[j] /= norm;
        }
        return centered;
    }

    public int size() {
        return productIds.size();
    }

    public Metric metric() {
        return metric;
    }

    public int nonZeroRowCount() {
        return nonZeroCount;
    }

    public boolean hasNonZeroRow(int idx) {
        return idx >= 0 && idx < validRow.length && validRow[idx];
    }

    public List<String> nonZeroProductIds() {
        List<String> ids = new ArrayList<>(nonZeroCount);
        for (int i = 0; i < productIds.size(); i++) {
            if (validRow[i]) {
                ids.add(productIds.get(i));
            }
        }
        return ids;
    }

    /**
     * Computes the full (m x m) similarity matrix on demand.
     * Pairs involving zero-norm rows receive Double.NaN.
     */
    public double[][] similarityMatrix() {
        int m = productIds.size();
        double[][] sim = new double[m][m];
        for (int i = 0; i < m; i++) {
            if (!validRow[i]) {
                for (int j = 0; j < m; j++) {
                    sim[i][j] = Double.NaN;
                }
                continue;
            }
            sim[i][i] = 1.0;
            for (int j = i + 1; j < m; j++) {
                double s = validRow[j] ? dot(normalizedRows[i], normalizedRows[j]) : Double.NaN;
                sim[i][j] = s;
                sim[j][i] = s;
            }
        }
        return sim;
    }

    /**
     * Recommends up to {@code limit} products similar to {@code productId}
     * with similarity strictly greater than {@code threshold}.
     *
     * @param sortByScore if true, sorts descending by similarity score; if false,
     *                    preserves product-ID ascending order (matching the notebook).
     */
    public List<Recommendation> recommend(
            String productId,
            int limit,
            double threshold,
            boolean sortByScore) {
        Integer idx = productIndex.get(productId);
        if (idx == null || !validRow[idx] || limit <= 0) {
            return List.of();
        }

        double[] target = normalizedRows[idx];
        List<Recommendation> candidates = new ArrayList<>();
        for (int j = 0; j < productIds.size(); j++) {
            if (j == idx || !validRow[j]) {
                continue;
            }
            double score = dot(target, normalizedRows[j]);
            if (score > threshold) {
                candidates.add(new Recommendation(productIds.get(j), score));
            }
        }

        if (sortByScore) {
            candidates.sort(Comparator.comparingDouble(Recommendation::score).reversed()
                    .thenComparing(Recommendation::productId));
        }

        return candidates.size() <= limit ? candidates : candidates.subList(0, limit);
    }

    private static double dot(double[] a, double[] b) {
        double sum = 0.0;
        for (int i = 0; i < a.length; i++) {
            sum += a[i] * b[i];
        }
        return sum;
    }
}