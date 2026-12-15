package com.recommendation;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Optional product metadata catalog mapping ProductId to human-readable
 * ProductName, Category, and Price (INR).
 */
public final class ProductCatalog {

    public record ProductInfo(String productId, String name, String category, double priceInr) {
    }

    private static final ProductCatalog EMPTY = new ProductCatalog(Map.of());
    private final Map<String, ProductInfo> byId;

    private ProductCatalog(Map<String, ProductInfo> byId) {
        this.byId = byId;
    }

    public static ProductCatalog empty() {
        return EMPTY;
    }

    public static ProductCatalog loadIfExists(Path catalogPath) throws IOException {
        if (catalogPath == null || !Files.isRegularFile(catalogPath)) {
            return EMPTY;
        }
        Map<String, ProductInfo> map = new HashMap<>();
        try (BufferedReader reader = Files.newBufferedReader(catalogPath, StandardCharsets.UTF_8)) {
            String header = reader.readLine();
            if (header == null) {
                return EMPTY;
            }
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                List<String> cols = parseCsvLine(line);
                if (cols.size() < 2) {
                    continue;
                }
                String id = cols.get(0).trim();
                String name = cols.get(1).trim();
                String category = cols.size() > 2 ? cols.get(2).trim() : "General";
                double price = 0.0;
                if (cols.size() > 3 && !cols.get(3).trim().isEmpty()) {
                    try {
                        price = Double.parseDouble(cols.get(3).trim());
                    } catch (NumberFormatException ignored) {
                        price = 0.0;
                    }
                }
                if (!id.isEmpty()) {
                    map.put(id, new ProductInfo(id, name.isEmpty() ? id : name, category, price));
                }
            }
        }
        return new ProductCatalog(map);
    }

    public boolean isEmpty() {
        return byId.isEmpty();
    }

    public String nameOf(String productId) {
        ProductInfo info = byId.get(productId);
        return info != null ? info.name() : productId;
    }

    public String categoryOf(String productId) {
        ProductInfo info = byId.get(productId);
        return info != null ? info.category() : "";
    }

    public double priceOf(String productId) {
        ProductInfo info = byId.get(productId);
        return info != null ? info.priceInr() : 0.0;
    }

    private static List<String> parseCsvLine(String line) {
        List<String> fields = new ArrayList<>(4);
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        current.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    current.append(ch);
                }
            } else if (ch == '"') {
                inQuotes = true;
            } else if (ch == ',') {
                fields.add(current.toString());
                current.setLength(0);
            } else {
                current.append(ch);
            }
        }
        fields.add(current.toString());
        return fields;
    }
}
