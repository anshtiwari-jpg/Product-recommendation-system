package com.recommendation;

/**
 * Immutable representation of a single customer product rating row.
 */
public record Rating(String userId, String productId, double rating, long timestamp) {
}
