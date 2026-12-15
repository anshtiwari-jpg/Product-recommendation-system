package com.recommendation;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;

/**
 * Adjacency-list Product Graph with FIFO Queue-based Breadth-First Search (BFS),
 * implementing the DSA architecture (ProductGraph + HashTable + BFS).
 *
 * Edges connect products co-purchased/co-rated by the same customers (and/or
 * sharing a catalog category if co-rating edges are sparse).
 */
public final class ProductGraph {

    public record BfsNode(String productId, int level, int coPurchaseWeight) {
    }

    public record BfsResult(List<BfsNode> nodes, List<String> queueTrace) {
    }

    // Hashing-backed adjacency list for O(1) average lookup
    private final Map<String, Set<String>> adjacency = new LinkedHashMap<>();
    private final Map<String, Map<String, Integer>> edgeWeights = new HashMap<>();

    public void addProduct(String productId) {
        adjacency.computeIfAbsent(productId, k -> new LinkedHashSet<>());
        edgeWeights.computeIfAbsent(productId, k -> new HashMap<>());
    }

    public void addEdge(String productA, String productB) {
        if (productA == null || productB == null || productA.equals(productB)) {
            return;
        }
        addProduct(productA);
        addProduct(productB);
        adjacency.get(productA).add(productB);
        adjacency.get(productB).add(productA);
        edgeWeights.get(productA).merge(productB, 1, Integer::sum);
        edgeWeights.get(productB).merge(productA, 1, Integer::sum);
    }

    public int vertexCount() {
        return adjacency.size();
    }

    public int edgeCount() {
        int sum = 0;
        for (Set<String> neighbors : adjacency.values()) {
            sum += neighbors.size();
        }
        return sum / 2;
    }

    public Set<String> neighborsOf(String productId) {
        return adjacency.getOrDefault(productId, Collections.emptySet());
    }

    /**
     * Builds a ProductGraph from customer ratings by connecting products
     * co-rated by the same user, keeping the strongest edges per node so BFS
     * levels remain meaningful and fast.
     */
    public static ProductGraph buildFromRatings(
            List<Rating> ratings,
            int subsetLimit,
            ProductCatalog catalog,
            int minCoOccurrences) {
        ProductGraph graph = new ProductGraph();
        int limit = subsetLimit > 0 ? Math.min(subsetLimit, ratings.size()) : ratings.size();

        Map<String, List<String>> userToProducts = new HashMap<>();
        for (int i = 0; i < limit; i++) {
            Rating r = ratings.get(i);
            graph.addProduct(r.productId());
            userToProducts.computeIfAbsent(r.userId(), k -> new ArrayList<>()).add(r.productId());
        }

        // Count co-occurrences per pair
        Map<String, Map<String, Integer>> pairCounts = new HashMap<>();
        for (List<String> items : userToProducts.values()) {
            if (items.size() < 2) {
                continue;
            }
            // Deduplicate per user
            List<String> unique = new ArrayList<>(new LinkedHashSet<>(items));
            int cap = Math.min(unique.size(), 25);
            for (int i = 0; i < cap; i++) {
                String a = unique.get(i);
                for (int j = i + 1; j < cap; j++) {
                    String b = unique.get(j);
                    pairCounts.computeIfAbsent(a, k -> new HashMap<>()).merge(b, 1, Integer::sum);
                    pairCounts.computeIfAbsent(b, k -> new HashMap<>()).merge(a, 1, Integer::sum);
                }
            }
        }

        // Keep top strongest co-rated edges per product for clean BFS levels
        for (Map.Entry<String, Map<String, Integer>> entry : pairCounts.entrySet()) {
            String a = entry.getKey();
            List<Map.Entry<String, Integer>> sortedNeighbors = new ArrayList<>(entry.getValue().entrySet());
            sortedNeighbors.sort((e1, e2) -> Integer.compare(e2.getValue(), e1.getValue()));

            int added = 0;
            for (Map.Entry<String, Integer> nb : sortedNeighbors) {
                if (nb.getValue() >= minCoOccurrences && added < 6) {
                    graph.addProduct(a);
                    graph.addProduct(nb.getKey());
                    graph.adjacency.get(a).add(nb.getKey());
                    graph.adjacency.get(nb.getKey()).add(a);
                    graph.edgeWeights.get(a).put(nb.getKey(), nb.getValue());
                    graph.edgeWeights.get(nb.getKey()).put(a, nb.getValue());
                    added++;
                }
            }
        }

        // Fallback: if a product has no co-rating edges, link it to same-category products
        if (!catalog.isEmpty()) {
            Map<String, List<String>> byCategory = new HashMap<>();
            for (String pid : graph.adjacency.keySet()) {
                String cat = catalog.categoryOf(pid);
                if (!cat.isEmpty()) {
                    byCategory.computeIfAbsent(cat, k -> new ArrayList<>()).add(pid);
                }
            }
            for (String pid : graph.adjacency.keySet()) {
                if (graph.adjacency.get(pid).isEmpty()) {
                    String cat = catalog.categoryOf(pid);
                    for (String peer : byCategory.getOrDefault(cat, List.of())) {
                        if (!peer.equals(pid)) {
                            graph.addEdge(pid, peer);
                        }
                    }
                }
            }
        }

        return graph;
    }

    /**
     * Runs Breadth-First Search (BFS) from {@code startProductId} up to {@code maxDepth}
     * levels using a FIFO Queue and Visited HashSet.
     */
    public BfsResult bfs(String startProductId, int maxDepth, int maxResults) {
        if (!adjacency.containsKey(startProductId)) {
            return new BfsResult(List.of(), List.of());
        }

        List<BfsNode> discovered = new ArrayList<>();
        List<String> trace = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        Queue<String> queue = new ArrayDeque<>();
        Map<String, Integer> levels = new HashMap<>();

        visited.add(startProductId);
        levels.put(startProductId, 0);
        queue.offer(startProductId);
        trace.add("START: Enqueue [" + startProductId + "] (Level 0)");

        while (!queue.isEmpty() && discovered.size() < maxResults) {
            String current = queue.poll();
            int currentLevel = levels.get(current);
            if (currentLevel >= maxDepth) {
                continue;
            }

            List<String> newlyQueued = new ArrayList<>();
            // Order neighbors by strongest co-purchase weight first
            List<String> neighbors = new ArrayList<>(adjacency.getOrDefault(current, Set.of()));
            Map<String, Integer> weights = edgeWeights.getOrDefault(current, Map.of());
            neighbors.sort((a, b) -> Integer.compare(
                    weights.getOrDefault(b, 0),
                    weights.getOrDefault(a, 0)));

            for (String neighbor : neighbors) {
                if (!visited.contains(neighbor)) {
                    visited.add(neighbor);
                    int nextLevel = currentLevel + 1;
                    levels.put(neighbor, nextLevel);
                    queue.offer(neighbor);
                    newlyQueued.add(neighbor);
                    discovered.add(new BfsNode(neighbor, nextLevel, weights.getOrDefault(neighbor, 1)));
                    if (discovered.size() >= maxResults) {
                        break;
                    }
                }
            }

            if (!newlyQueued.isEmpty() && trace.size() < 8) {
                trace.add("DEQUEUE [" + current + "] -> ENQUEUE Level " + (currentLevel + 1)
                        + ": " + newlyQueued);
            }
        }

        trace.add("STOP: BFS complete (" + discovered.size() + " products discovered)");
        return new BfsResult(discovered, trace);
    }
}
