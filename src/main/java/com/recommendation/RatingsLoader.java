package com.recommendation;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Loads customer ratings from CSV, supporting both standard 4-column files
 * (UserId,ProductId,Rating,Timestamp) and pandas-exported files with a leading
 * unnamed index column (,UserId,ProductId,Rating,Timestamp).
 */
public final class RatingsLoader {

    private RatingsLoader() {
    }

    public static List<Rating> load(Path csvPath) throws IOException {
        List<Rating> ratings = new ArrayList<>();

        try (BufferedReader reader = Files.newBufferedReader(csvPath, StandardCharsets.UTF_8)) {
            String headerLine = reader.readLine();
            if (headerLine == null) {
                return ratings;
            }

            List<String> headers = parseCsvLine(headerLine);
            int userCol = findColumn(headers, "UserId");
            int productCol = findColumn(headers, "ProductId");
            int ratingCol = findColumn(headers, "Rating");
            int timestampCol = findColumn(headers, "Timestamp");

            // Fallback positional mapping if headers are non-standard
            if (userCol < 0 || productCol < 0 || ratingCol < 0) {
                int offset = headers.size() >= 5 ? 1 : 0;
                userCol = offset;
                productCol = offset + 1;
                ratingCol = offset + 2;
                timestampCol = headers.size() > offset + 3 ? offset + 3 : -1;
            }

            int requiredCols = Math.max(userCol, Math.max(productCol, ratingCol)) + 1;
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                List<String> fields = parseCsvLine(line);
                if (fields.size() < requiredCols) {
                    continue;
                }

                String userId = fields.get(userCol).trim();
                String productId = fields.get(productCol).trim();
                String ratingStr = fields.get(ratingCol).trim();
                if (userId.isEmpty() || productId.isEmpty() || ratingStr.isEmpty()) {
                    continue;
                }

                double ratingValue;
                try {
                    ratingValue = Double.parseDouble(ratingStr);
                } catch (NumberFormatException e) {
                    continue;
                }

                long timestamp = 0L;
                if (timestampCol >= 0 && timestampCol < fields.size()) {
                    String tsStr = fields.get(timestampCol).trim();
                    if (!tsStr.isEmpty()) {
                        try {
                            timestamp = Long.parseLong(tsStr);
                        } catch (NumberFormatException ignored) {
                            timestamp = 0L;
                        }
                    }
                }

                ratings.add(new Rating(userId, productId, ratingValue, timestamp));
            }
        }

        return ratings;
    }

    private static int findColumn(List<String> headers, String target) {
        for (int i = 0; i < headers.size(); i++) {
            String col = headers.get(i).trim();
            if (col.startsWith("\uFEFF")) {
                col = col.substring(1).trim();
            }
            if (col.equalsIgnoreCase(target)) {
                return i;
            }
        }
        return -1;
    }

    private static List<String> parseCsvLine(String line) {
        List<String> fields = new ArrayList<>(6);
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
            } else {
                if (ch == '"') {
                    inQuotes = true;
                } else if (ch == ',') {
                    fields.add(current.toString());
                    current.setLength(0);
                } else {
                    current.append(ch);
                }
            }
        }
        fields.add(current.toString());
        return fields;
    }
}
