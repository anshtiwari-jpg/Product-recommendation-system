package com.recommendation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Sparse product-by-user utility matrix (equivalent to pandas pivot_table(...).T).
 * Duplicate (userId, productId) pairs are averaged just like pandas pivot_table.
 * Supports optional minimum-rating filtering per product to reduce extreme sparsity.
 */
public final class UtilityMatrix {

    private final List<String> productIds;
    private final List<String> userIds;
    private final Map<String, Integer> productIndex;
    private final int[][] colIndices;
    private final double[][] values;
    private final int[] ratingCounts;

    private UtilityMatrix(
            List<String> productIds,
            List<String> userIds,
            Map<String, Integer> productIndex,
            int[][] colIndices,
            double[][] values,
            int[] ratingCounts) {
        this.productIds = productIds;
        this.userIds = userIds;
        this.productIndex = productIndex;
        this.colIndices = colIndices;
        this.values = values;
        this.ratingCounts = ratingCounts;
    }

    public static UtilityMatrix build(List<Rating> ratings, int subsetLimit, int minRatings) {
        int limit = subsetLimit > 0 ? Math.min(subsetLimit, ratings.size()) : ratings.size();
        int threshold = Math.max(1, minRatings);

        // Count ratings per product within the subset
        Map<String, Integer> rawProductCounts = new HashMap<>();
        for (int i = 0; i < limit; i++) {
            rawProductCounts.merge(ratings.get(i).productId(), 1, Integer::sum);
        }

        // Accumulate sums and counts per (productId, userId) for qualifying products
        // Using TreeMap/TreeSet matches pandas sorted index/columns order
        TreeMap<String, TreeMap<String, double[]>> productToUserAcc = new TreeMap<>();
        TreeSet<String> uniqueUsers = new TreeSet<>();

        for (int i = 0; i < limit; i++) {
            Rating r = ratings.get(i);
            if (rawProductCounts.getOrDefault(r.productId(), 0) < threshold) {
                continue;
            }
            uniqueUsers.add(r.userId());
            TreeMap<String, double[]> userMap =
                    productToUserAcc.computeIfAbsent(r.productId(), k -> new TreeMap<>());
            double[] acc = userMap.computeIfAbsent(r.userId(), k -> new double[2]);
            acc[0] += r.rating();
            acc[1] += 1.0;
        }

        List<String> productIds = new ArrayList<>(productToUserAcc.keySet());
        List<String> userIds = new ArrayList<>(uniqueUsers);

        Map<String, Integer> productIndex = new HashMap<>(productIds.size() * 2);
        for (int i = 0; i < productIds.size(); i++) {
            productIndex.put(productIds.get(i), i);
        }

        Map<String, Integer> userIndex = new HashMap<>(userIds.size() * 2);
        for (int j = 0; j < userIds.size(); j++) {
            userIndex.put(userIds.get(j), j);
        }

        int m = productIds.size();
        int[][] colIndices = new int[m][];
        double[][] values = new double[m][];
        int[] ratingCounts = new int[m];

        for (int i = 0; i < m; i++) {
            String pid = productIds.get(i);
            ratingCounts[i] = rawProductCounts.getOrDefault(pid, 0);
            TreeMap<String, double[]> userMap = productToUserAcc.get(pid);
            int nnz = userMap.size();
            int[] cols = new int[nnz];
            double[] vals = new double[nnz];
            int k = 0;
            for (Map.Entry<String, double[]> entry : userMap.entrySet()) {
                cols[k] = userIndex.get(entry.getKey());
                double[] acc = entry.getValue();
                vals[k] = acc[0] / acc[1];
                k++;
            }
            colIndices[i] = cols;
            values[i] = vals;
        }

        return new UtilityMatrix(
                Collections.unmodifiableList(productIds),
                Collections.unmodifiableList(userIds),
                productIndex,
                colIndices,
                values,
                ratingCounts);
    }

    public int numProducts() {
        return productIds.size();
    }

    public int numUsers() {
        return userIds.size();
    }

    public List<String> productIds() {
        return productIds;
    }

    public List<String> userIds() {
        return userIds;
    }

    public int indexOfProduct(String productId) {
        return productIndex.getOrDefault(productId, -1);
    }

    public int ratingCount(int productRow) {
        return ratingCounts[productRow];
    }

    /**
     * Computes y = X * v where X is (numProducts x numUsers) and v has length numUsers.
     */
    public double[] multiply(double[] v) {
        int m = productIds.size();
        double[] y = new double[m];
        for (int i = 0; i < m; i++) {
            int[] cols = colIndices[i];
            double[] vals = values[i];
            double sum = 0.0;
            for (int k = 0; k < cols.length; k++) {
                sum += vals[k] * v[cols[k]];
            }
            y[i] = sum;
        }
        return y;
    }

    /**
     * Computes y = X^T * u where X is (numProducts x numUsers) and u has length numProducts.
     */
    public double[] multiplyTranspose(double[] u) {
        int n = userIds.size();
        double[] y = new double[n];
        for (int i = 0; i < productIds.size(); i++) {
            double ui = u[i];
            if (ui == 0.0) {
                continue;
            }
            int[] cols = colIndices[i];
            double[] vals = values[i];
            for (int k = 0; k < cols.length; k++) {
                y[cols[k]] += vals[k] * ui;
            }
        }
        return y;
    }
}
