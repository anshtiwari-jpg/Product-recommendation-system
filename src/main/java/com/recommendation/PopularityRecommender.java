package com.recommendation;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Popularity-based product recommender for cold-start (new) users.
 * Equivalent to:
 *   amazon_ratings.groupby('ProductId')['Rating'].count().sort_values(ascending=False)
 * with deterministic tie-breaking by productId ascending.
 */
public final class PopularityRecommender {

    public record ProductCount(String productId, long ratingCount) {
    }

    private PopularityRecommender() {
    }

    public static List<ProductCount> rankPopular(List<Rating> ratings) {
        Map<String, Long> counts = new HashMap<>();
        for (Rating r : ratings) {
            counts.merge(r.productId(), 1L, Long::sum);
        }

        return counts.entrySet().stream()
                .map(e -> new ProductCount(e.getKey(), e.getValue()))
                .sorted(Comparator.comparingLong(ProductCount::ratingCount).reversed()
                        .thenComparing(ProductCount::productId))
                .toList();
    }

    public static List<ProductCount> topN(List<Rating> ratings, int n) {
        List<ProductCount> ranked = rankPopular(ratings);
        if (n <= 0 || ranked.isEmpty()) {
            return List.of();
        }
        return ranked.subList(0, Math.min(n, ranked.size()));
    }
}
