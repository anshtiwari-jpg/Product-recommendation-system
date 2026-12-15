package com.recommendation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Sorting module (O(n log n)) for ranking recommended products by relevance,
 * customer rating count, or price.
 */
public final class SortingModule {

    public record RankedItem(
            String productId,
            String name,
            String category,
            double priceInr,
            int ratingCount,
            double score,
            int bfsLevel) {
    }

    public enum SortBy {
        RELEVANCE,
        RATING,
        PRICE_ASC,
        PRICE_DESC
    }

    private SortingModule() {
    }

    public static List<RankedItem> sort(List<RankedItem> items, SortBy sortBy) {
        List<RankedItem> copy = new ArrayList<>(items);
        Comparator<RankedItem> comparator = switch (sortBy) {
            case RATING -> Comparator.comparingInt(RankedItem::ratingCount).reversed()
                    .thenComparing(Comparator.comparingDouble(RankedItem::score).reversed());
            case PRICE_ASC -> Comparator.comparingDouble(RankedItem::priceInr)
                    .thenComparing(Comparator.comparingDouble(RankedItem::score).reversed());
            case PRICE_DESC -> Comparator.comparingDouble(RankedItem::priceInr).reversed()
                    .thenComparing(Comparator.comparingDouble(RankedItem::score).reversed());
            case RELEVANCE -> Comparator.comparingInt(RankedItem::bfsLevel)
                    .thenComparing(Comparator.comparingDouble(RankedItem::score).reversed())
                    .thenComparing(Comparator.comparingInt(RankedItem::ratingCount).reversed());
        };
        copy.sort(comparator);
        return copy;
    }

    public static SortBy parseSort(String raw) {
        if (raw == null) return SortBy.RELEVANCE;
        return switch (raw.trim().toLowerCase()) {
            case "rating" -> SortBy.RATING;
            case "price-asc", "price_asc" -> SortBy.PRICE_ASC;
            case "price-desc", "price_desc" -> SortBy.PRICE_DESC;
            default -> SortBy.RELEVANCE;
        };
    }
}
