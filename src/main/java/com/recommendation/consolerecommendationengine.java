package com.recommendation;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Scanner;
import java.util.Set;

/**
 * PS-90 Console Product Recommendation Engine (Single-File Solution).
 * Concepts: Graph (HashMap of HashMaps), BFS (depth 2), Hashing, Custom Sorting.
 *
 * Run:
 *   javac -d out src/main/java/com/recommendation/ConsoleRecommendationEngine.java
 *   java -cp out com.recommendation.ConsoleRecommendationEngine
 */
public final class ConsoleRecommendationEngine {

    // Co-purchase graph: Product -> (Neighbour -> Co-purchase Count)
    private final Map<String, Map<String, Integer>> coPurchaseGraph = new HashMap<>();
    // Hashing lookup for case-insensitive product name resolution
    private final Map<String, String> canonicalNames = new HashMap<>();

    public static void main(String[] args) {
        ConsoleRecommendationEngine engine = new ConsoleRecommendationEngine();
        engine.loadSampleData();

        if (args.length > 0 && "--test".equalsIgnoreCase(args[0])) {
            engine.runBuiltInTestCases();
            return;
        }

        engine.runInteractiveConsole();
    }

    /**
     * Pre-loads the exact PS-90 sample co-purchase dataset.
     */
    public void loadSampleData() {
        recordPurchase("Laptop", "Mouse", 8);
        recordPurchase("Laptop", "Keyboard", 6);
        recordPurchase("Laptop", "Bag", 5);
        recordPurchase("Mouse", "Keyboard", 4);
        recordPurchase("Laptop", "Charger", 3);
        recordPurchase("Mouse", "MousePad", 7);
    }

    public void recordPurchase(String productA, String productB) {
        recordPurchase(productA, productB, 1);
    }

    public void recordPurchase(String productA, String productB, int count) {
        String a = normalizeOrRegister(productA);
        String b = normalizeOrRegister(productB);
        if (a.equalsIgnoreCase(b) || count <= 0) {
            return;
        }
        coPurchaseGraph.computeIfAbsent(a, k -> new HashMap<>()).merge(b, count, Integer::sum);
        coPurchaseGraph.computeIfAbsent(b, k -> new HashMap<>()).merge(a, count, Integer::sum);
    }

    private String normalizeOrRegister(String raw) {
        String trimmed = raw.trim();
        String key = trimmed.toLowerCase();
        return canonicalNames.computeIfAbsent(key, k -> trimmed);
    }

    private String resolveExisting(String raw) {
        if (raw == null) {
            return null;
        }
        String canonical = canonicalNames.get(raw.trim().toLowerCase());
        return (canonical != null && coPurchaseGraph.containsKey(canonical)) ? canonical : null;
    }

    /**
     * Option 1: Top K direct co-purchased products sorted by count descending
     * using a custom Selection Sort method.
     */
    public void recommendTopK(String inputProduct, int k) {
        String product = resolveExisting(inputProduct);
        if (product == null) {
            System.out.println("Product " + inputProduct.trim() + " not found.");
            System.out.println("No recommendations.");
            return;
        }

        Map<String, Integer> neighbours = coPurchaseGraph.get(product);
        if (neighbours == null || neighbours.isEmpty()) {
            System.out.println("No recommendations.");
            return;
        }

        List<Map.Entry<String, Integer>> list = new ArrayList<>(neighbours.entrySet());
        sortDescendingByCount(list);

        int limit = Math.min(k, list.size());
        for (int i = 0; i < limit; i++) {
            Map.Entry<String, Integer> entry = list.get(i);
            System.out.println((i + 1) + ". " + entry.getKey() + " (" + entry.getValue() + " times)");
        }
        if (list.size() < k) {
            System.out.println("Only " + list.size() + " recommendation"
                    + (list.size() == 1 ? "" : "s") + " available.");
        }
    }

    /**
     * Custom sorting method (Selection Sort) to arrange neighbours by co-purchase
     * count in descending order (tie-broken alphabetically).
     */
    private void sortDescendingByCount(List<Map.Entry<String, Integer>> items) {
        int n = items.size();
        for (int i = 0; i < n - 1; i++) {
            int bestIdx = i;
            for (int j = i + 1; j < n; j++) {
                Map.Entry<String, Integer> candidate = items.get(j);
                Map.Entry<String, Integer> best = items.get(bestIdx);
                int countCmp = Integer.compare(candidate.getValue(), best.getValue());
                if (countCmp > 0 || (countCmp == 0 && candidate.getKey().compareTo(best.getKey()) < 0)) {
                    bestIdx = j;
                }
            }
            if (bestIdx != i) {
                Map.Entry<String, Integer> temp = items.get(i);
                items.set(i, items.get(bestIdx));
                items.set(bestIdx, temp);
            }
        }
    }

    /**
     * Option 2: BFS limited to depth 2 to find related products 2 steps away,
     * excluding the product itself and its direct (depth 1) neighbours.
     */
    public void recommendRelatedTwoSteps(String inputProduct) {
        String start = resolveExisting(inputProduct);
        if (start == null) {
            System.out.println("Product " + inputProduct.trim() + " not found.");
            System.out.println("No recommendations.");
            return;
        }

        Set<String> directNeighbours = coPurchaseGraph.getOrDefault(start, Map.of()).keySet();
        Set<String> visited = new HashSet<>();
        Queue<String> queue = new ArrayDeque<>();
        Map<String, Integer> depth = new HashMap<>();
        Map<String, String> parentVia = new HashMap<>();

        visited.add(start);
        depth.put(start, 0);
        queue.offer(start);

        List<String> twoStepResults = new ArrayList<>();

        while (!queue.isEmpty()) {
            String current = queue.poll();
            int currentDepth = depth.get(current);
            if (currentDepth >= 2) {
                continue;
            }

            List<Map.Entry<String, Integer>> neighbours =
                    new ArrayList<>(coPurchaseGraph.getOrDefault(current, Map.of()).entrySet());
            sortDescendingByCount(neighbours);

            for (Map.Entry<String, Integer> edge : neighbours) {
                String next = edge.getKey();
                if (!visited.contains(next)) {
                    visited.add(next);
                    int nextDepth = currentDepth + 1;
                    depth.put(next, nextDepth);
                    parentVia.put(next, current);
                    queue.offer(next);

                    if (nextDepth == 2 && !directNeighbours.contains(next)) {
                        twoStepResults.add(next + " (via " + current + ")");
                    }
                }
            }
        }

        if (twoStepResults.isEmpty()) {
            System.out.println("No 2-step related products found for " + start + ".");
        } else {
            System.out.println("Related (2 steps away): " + String.join(", ", twoStepResults));
        }
    }

    private void runInteractiveConsole() {
        Scanner scanner = new Scanner(System.in);
        System.out.println("=== Product Recommendation Engine (Console - Graph, BFS, Hashing, Sorting) ===");
        System.out.println("Pre-loaded products: " + String.join(", ", coPurchaseGraph.keySet()));

        while (true) {
            System.out.println("\nChoose an option:");
            System.out.println("1. Option 1: Recommend Top K Products");
            System.out.println("2. Option 2: Related Products (2 Steps Away - BFS)");
            System.out.println("3. Record Purchase Together (add-purchase)");
            System.out.println("4. Run All 4 PS-90 Test Cases");
            System.out.println("5. Exit");
            System.out.print("Enter choice (1-5): ");

            if (!scanner.hasNextLine()) {
                break;
            }
            String choice = scanner.nextLine().trim();

            switch (choice) {
                case "1" -> {
                    System.out.print("Enter Product Name: ");
                    String product = scanner.nextLine();
                    System.out.print("Enter K: ");
                    int k;
                    try {
                        k = Integer.parseInt(scanner.nextLine().trim());
                    } catch (NumberFormatException e) {
                        System.out.println("Invalid number for K.");
                        continue;
                    }
                    recommendTopK(product, k);
                }
                case "2" -> {
                    System.out.print("Enter Product Name: ");
                    String product = scanner.nextLine();
                    recommendRelatedTwoSteps(product);
                }
                case "3" -> {
                    System.out.print("Enter First Product: ");
                    String p1 = scanner.nextLine();
                    System.out.print("Enter Second Product: ");
                    String p2 = scanner.nextLine();
                    if (p1.trim().isEmpty() || p2.trim().isEmpty()
                            || p1.trim().equalsIgnoreCase(p2.trim())) {
                        System.out.println("Please enter two different valid product names.");
                        continue;
                    }
                    recordPurchase(p1, p2);
                    String a = resolveExisting(p1);
                    String b = resolveExisting(p2);
                    int updated = coPurchaseGraph.get(a).get(b);
                    System.out.println("Co-purchase updated: " + a + "-" + b + " = " + updated);
                }
                case "4" -> {
                    ConsoleRecommendationEngine fresh = new ConsoleRecommendationEngine();
                    fresh.loadSampleData();
                    fresh.runBuiltInTestCases();
                }
                case "5" -> {
                    System.out.println("Exiting...");
                    return;
                }
                default -> System.out.println("Invalid choice. Please enter 1-5.");
            }
        }
    }

    private void runBuiltInTestCases() {
        System.out.println("--- Test Case 1: Normal Input ---");
        System.out.println("(a) Option 1 (Top K): Laptop, K = 2");
        recommendTopK("Laptop", 2);
        System.out.println("(b) Option 2 (Related products): Laptop");
        recommendRelatedTwoSteps("Laptop");

        System.out.println("\n--- Test Case 2: Boundary / Minimum Input ---");
        System.out.println("Recommend for: Charger, K = 3");
        recommendTopK("Charger", 3);

        System.out.println("\n--- Test Case 3: Invalid Input ---");
        System.out.println("Recommend for: Tablet, K = 2");
        recommendTopK("Tablet", 2);

        System.out.println("\n--- Test Case 4: Different Valid Scenario ---");
        System.out.println("(a) Record purchase together: Bag, Mouse");
        recordPurchase("Bag", "Mouse");
        System.out.println("Co-purchase updated: Bag-Mouse = " + coPurchaseGraph.get("Bag").get("Mouse"));
        System.out.println("(b) Option 1 (Top K): Mouse, K = 2");
        recommendTopK("Mouse", 2);
    }
}