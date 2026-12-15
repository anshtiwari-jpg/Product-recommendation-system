package com.recommendation;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.awt.Desktop;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;

/**
 * Built-in zero-dependency Java HTTP server providing a storefront-grade
 * e-commerce UI supporting BOTH:
 *   1) AI Engine: Sparse Utility Matrix + Truncated SVD + Cosine/Pearson Similarity
 *   2) DSA Engine: ProductGraph (Adjacency List) + BFS (Queue) + Hashing + SortingModule
 */
public final class WebDashboardServer {

    private record CachedModel(
            UtilityMatrix utility,
            TruncatedSvd.Result svd,
            ItemSimilarityRecommender recommender,
            ProductGraph graph,
            long buildMs) {
    }

    private final List<Rating> ratings;
    private final List<PopularityRecommender.ProductCount> rankedPopular;
    private final ProductCatalog catalog;
    private final int subsetLimit;
    private final long seed;
    private final Map<String, CachedModel> modelCache = new ConcurrentHashMap<>();

    public WebDashboardServer(
            List<Rating> ratings,
            List<PopularityRecommender.ProductCount> rankedPopular,
            ProductCatalog catalog,
            int subsetLimit,
            long seed) {
        this.ratings = ratings;
        this.rankedPopular = rankedPopular;
        this.catalog = catalog;
        this.subsetLimit = subsetLimit;
        this.seed = seed;
    }

    public void start(int port, boolean openBrowser) throws IOException {
        int defaultComponents = rankedPopular.size() <= 100 ? 16 : 50;
        getOrBuildModel(5, defaultComponents, ItemSimilarityRecommender.Metric.COSINE);

        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/", this::handleIndex);
        server.createContext("/api/overview", this::handleOverview);
        server.createContext("/api/recommend", this::handleRecommend);
        server.createContext("/images/", this::handleProductImage);
        server.setExecutor(Executors.newFixedThreadPool(4));
        server.start();

        String url = "http://localhost:" + port;
        System.out.println("\n=== Interactive Web Showcase Running ===");
        System.out.println("Open in browser: " + url);
        System.out.println("Press Ctrl+C in this terminal to stop the server.");

        if (openBrowser && Desktop.isDesktopSupported()) {
            try {
                Desktop.getDesktop().browse(URI.create(url));
            } catch (Exception ignored) {
                // Headless or browser launch restricted
            }
        }
    }

    private CachedModel getOrBuildModel(
            int minRatings,
            int components,
            ItemSimilarityRecommender.Metric metric) {
        String key = minRatings + ":" + components + ":" + metric.name();
        return modelCache.computeIfAbsent(key, k -> {
            long t0 = System.currentTimeMillis();
            UtilityMatrix utility = UtilityMatrix.build(ratings, subsetLimit, minRatings);
            TruncatedSvd.Result svd = TruncatedSvd.fitTransform(utility, components, seed);
            ItemSimilarityRecommender rec =
                    new ItemSimilarityRecommender(utility.productIds(), svd.decomposed(), metric);
            int minCo = rankedPopular.size() <= 100 ? 3 : 2;
            ProductGraph graph = ProductGraph.buildFromRatings(ratings, subsetLimit, catalog, minCo);
            long elapsed = System.currentTimeMillis() - t0;
            return new CachedModel(utility, svd, rec, graph, elapsed);
        });
    }

    private void handleProductImage(HttpExchange exchange) throws IOException {
        String rawPath = exchange.getRequestURI().getPath();
        String fileName = rawPath.substring("/images/".length());
        if (fileName.contains("..") || fileName.contains("/") || fileName.contains("\\")) {
            sendText(exchange, 400, "Invalid path");
            return;
        }
        Path imgPath = Path.of("docs", "images", "products", fileName);
        if (!Files.isRegularFile(imgPath)) {
            sendText(exchange, 404, "Not found");
            return;
        }
        byte[] bytes = Files.readAllBytes(imgPath);
        String ct = fileName.endsWith(".png") ? "image/png" : "image/jpeg";
        exchange.getResponseHeaders().set("Content-Type", ct);
        exchange.getResponseHeaders().set("Cache-Control", "max-age=86400");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private void handleIndex(HttpExchange exchange) throws IOException {
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendText(exchange, 405, "Method Not Allowed");
            return;
        }
        byte[] bytes = DASHBOARD_HTML.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/html; charset=UTF-8");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private void handleOverview(HttpExchange exchange) throws IOException {
        Map<String, String> params = parseQuery(exchange.getRequestURI().getRawQuery());
        int defaultComponents = rankedPopular.size() <= 100 ? 16 : 50;
        int minRatings = parseInt(params.get("minRatings"), 5, 1, 50);
        int components = parseInt(params.get("components"), defaultComponents, 2, 100);
        ItemSimilarityRecommender.Metric metric = parseMetric(params.get("metric"));

        CachedModel model = getOrBuildModel(minRatings, components, metric);
        List<PopularityRecommender.ProductCount> top30 =
                rankedPopular.subList(0, Math.min(30, rankedPopular.size()));

        StringBuilder sb = new StringBuilder(16384);
        sb.append("{");
        sb.append("\"totalRatings\":").append(ratings.size()).append(",");
        sb.append("\"uniqueProducts\":").append(rankedPopular.size()).append(",");
        sb.append("\"subsetRows\":").append(Math.min(subsetLimit, ratings.size())).append(",");
        sb.append("\"matrixProducts\":").append(model.utility.numProducts()).append(",");
        sb.append("\"matrixUsers\":").append(model.utility.numUsers()).append(",");
        sb.append("\"nonZeroSvd\":").append(model.recommender.nonZeroRowCount()).append(",");
        sb.append("\"graphVertices\":").append(model.graph.vertexCount()).append(",");
        sb.append("\"graphEdges\":").append(model.graph.edgeCount()).append(",");
        sb.append("\"defaultComponents\":").append(defaultComponents).append(",");
        sb.append("\"hasCatalog\":").append(!catalog.isEmpty()).append(",");
        sb.append("\"buildMs\":").append(model.buildMs).append(",");

        sb.append("\"topPopular\":[");
        for (int i = 0; i < top30.size(); i++) {
            PopularityRecommender.ProductCount pc = top30.get(i);
            if (i > 0) sb.append(",");
            sb.append("{\"productId\":\"").append(esc(pc.productId())).append("\",")
              .append("\"name\":\"").append(esc(catalog.nameOf(pc.productId()))).append("\",")
              .append("\"category\":\"").append(esc(catalog.categoryOf(pc.productId()))).append("\",")
              .append("\"count\":").append(pc.ratingCount()).append("}");
        }
        sb.append("],");

        sb.append("\"products\":[");
        List<String> pids = model.utility.productIds();
        for (int i = 0; i < pids.size(); i++) {
            String pid = pids.get(i);
            if (i > 0) sb.append(",");
            sb.append("{\"id\":\"").append(esc(pid)).append("\",")
              .append("\"name\":\"").append(esc(catalog.nameOf(pid))).append("\",")
              .append("\"category\":\"").append(esc(catalog.categoryOf(pid))).append("\",")
              .append("\"price\":").append(String.format(Locale.ROOT, "%.0f", catalog.priceOf(pid))).append(",")
              .append("\"ratings\":").append(model.utility.ratingCount(i)).append(",")
              .append("\"nonZero\":").append(model.recommender.hasNonZeroRow(i)).append("}");
        }
        sb.append("]}");

        sendJson(exchange, 200, sb.toString());
    }

    private void handleRecommend(HttpExchange exchange) throws IOException {
        Map<String, String> params = parseQuery(exchange.getRequestURI().getRawQuery());
        int defaultComponents = rankedPopular.size() <= 100 ? 16 : 50;
        String productId = params.getOrDefault("product", "").trim();
        String engine = params.getOrDefault("engine", "svd").trim().toLowerCase(Locale.ROOT);
        SortingModule.SortBy sortBy = SortingModule.parseSort(params.get("sort"));
        int minRatings = parseInt(params.get("minRatings"), 5, 1, 50);
        int components = parseInt(params.get("components"), defaultComponents, 2, 100);
        int topN = parseInt(params.get("top"), 6, 1, 30);
        double threshold = parseDouble(params.get("threshold"), 0.25, -1.0, 1.0);
        ItemSimilarityRecommender.Metric metric = parseMetric(params.get("metric"));

        CachedModel model = getOrBuildModel(minRatings, components, metric);
        int rowIdx = model.utility.indexOfProduct(productId);

        List<SortingModule.RankedItem> items = new ArrayList<>();
        List<String> bfsTrace = List.of();

        if ("bfs".equals(engine)) {
            ProductGraph.BfsResult bfs = model.graph.bfs(productId, 2, topN);
            bfsTrace = bfs.queueTrace();
            int maxWeight = 1;
            for (ProductGraph.BfsNode node : bfs.nodes()) {
                if (node.coPurchaseWeight() > maxWeight) {
                    maxWeight = node.coPurchaseWeight();
                }
            }
            for (ProductGraph.BfsNode node : bfs.nodes()) {
                int rIdx = model.utility.indexOfProduct(node.productId());
                int rCount = rIdx >= 0 ? model.utility.ratingCount(rIdx) : 0;
                double normScore = node.level() == 1
                        ? 0.70 + 0.30 * ((double) node.coPurchaseWeight() / maxWeight)
                        : 0.40 + 0.25 * ((double) node.coPurchaseWeight() / maxWeight);
                items.add(new SortingModule.RankedItem(
                        node.productId(),
                        catalog.nameOf(node.productId()),
                        catalog.categoryOf(node.productId()),
                        catalog.priceOf(node.productId()),
                        rCount,
                        Math.min(1.0, normScore),
                        node.level()));
            }
        } else if (rowIdx >= 0) {
            List<ItemSimilarityRecommender.Recommendation> recs =
                    model.recommender.recommend(productId, topN, threshold, true);
            for (ItemSimilarityRecommender.Recommendation r : recs) {
                int rIdx = model.utility.indexOfProduct(r.productId());
                int rCount = rIdx >= 0 ? model.utility.ratingCount(rIdx) : 0;
                items.add(new SortingModule.RankedItem(
                        r.productId(),
                        catalog.nameOf(r.productId()),
                        catalog.categoryOf(r.productId()),
                        catalog.priceOf(r.productId()),
                        rCount,
                        r.score(),
                        0));
            }
        }

        List<SortingModule.RankedItem> sorted = SortingModule.sort(items, sortBy);

        StringBuilder sb = new StringBuilder(4096);
        sb.append("{");
        sb.append("\"productId\":\"").append(esc(productId)).append("\",");
        sb.append("\"productName\":\"").append(esc(catalog.nameOf(productId))).append("\",");
        sb.append("\"category\":\"").append(esc(catalog.categoryOf(productId))).append("\",");
        sb.append("\"price\":").append(String.format(Locale.ROOT, "%.0f", catalog.priceOf(productId))).append(",");
        sb.append("\"engine\":\"").append(esc(engine)).append("\",");
        sb.append("\"found\":").append(rowIdx >= 0 || !sorted.isEmpty()).append(",");
        sb.append("\"subsetRatings\":").append(rowIdx >= 0 ? model.utility.ratingCount(rowIdx) : 0).append(",");
        sb.append("\"graphVertices\":").append(model.graph.vertexCount()).append(",");
        sb.append("\"graphEdges\":").append(model.graph.edgeCount()).append(",");

        sb.append("\"bfsTrace\":[");
        for (int i = 0; i < bfsTrace.size(); i++) {
            if (i > 0) sb.append(",");
            sb.append("\"").append(esc(bfsTrace.get(i))).append("\"");
        }
        sb.append("],");

        sb.append("\"recommendations\":[");
        for (int i = 0; i < sorted.size(); i++) {
            SortingModule.RankedItem r = sorted.get(i);
            if (i > 0) sb.append(",");
            sb.append(String.format(Locale.ROOT,
                    "{\"productId\":\"%s\",\"name\":\"%s\",\"category\":\"%s\",\"price\":%.0f,\"score\":%.6f,\"subsetRatings\":%d,\"bfsLevel\":%d}",
                    esc(r.productId()),
                    esc(r.name()),
                    esc(r.category()),
                    r.priceInr(),
                    r.score(),
                    r.ratingCount(),
                    r.bfsLevel()));
        }
        sb.append("]}");
        sendJson(exchange, 200, sb.toString());
    }

    private static ItemSimilarityRecommender.Metric parseMetric(String raw) {
        if ("pearson".equalsIgnoreCase(raw)) {
            return ItemSimilarityRecommender.Metric.PEARSON;
        }
        return ItemSimilarityRecommender.Metric.COSINE;
    }

    private static int parseInt(String raw, int def, int min, int max) {
        if (raw == null || raw.isBlank()) return def;
        try {
            int v = Integer.parseInt(raw.trim());
            return Math.max(min, Math.min(max, v));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static double parseDouble(String raw, double def, double min, double max) {
        if (raw == null || raw.isBlank()) return def;
        try {
            double v = Double.parseDouble(raw.trim());
            return Math.max(min, Math.min(max, v));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static Map<String, String> parseQuery(String query) {
        Map<String, String> map = new HashMap<>();
        if (query == null || query.isEmpty()) return map;
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                String k = URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8);
                String v = URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
                map.put(k, v);
            }
        }
        return map;
    }

    private static void sendJson(HttpExchange ex, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static void sendText(HttpExchange ex, int status, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "text/plain; charset=UTF-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static String esc(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static final String DASHBOARD_HTML = """
            <!DOCTYPE html>
            <html lang="en">
            <head>
              <meta charset="UTF-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1.0" />
              <title>NEXUS MART — AI + DSA Product Recommendation Engine</title>
              <style>
                :root {
                  --bg: #f4f6fb; --surface: #ffffff; --ink: #0f172a; --muted: #64748b;
                  --border: #e2e8f0; --brand: #2563eb; --teal: #0d9488; --dark: #090d16;
                }
                * { box-sizing: border-box; }
                body {
                  margin: 0; font-family: "Inter", -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
                  background: var(--bg);
                  background-image: radial-gradient(#cbd5e1 1px, transparent 1px);
                  background-size: 24px 24px;
                  color: var(--ink); line-height: 1.45;
                }
                .navbar {
                  position: sticky; top: 0; z-index: 40;
                  background: rgba(15, 23, 42, 0.94); backdrop-filter: blur(12px);
                  color: #fff; border-bottom: 1px solid rgba(255,255,255,0.1);
                }
                .nav-inner {
                  max-width: 1340px; margin: 0 auto; padding: 14px 24px;
                  display: flex; align-items: center; justify-content: space-between; gap: 18px; flex-wrap: wrap;
                }
                .brand { display: flex; align-items: center; gap: 11px; }
                .brand-logo {
                  width: 38px; height: 38px; border-radius: 10px;
                  background: linear-gradient(135deg, #3b82f6, #14b8a6);
                  display: flex; align-items: center; justify-content: center;
                  font-weight: 900; font-size: 1.1rem;
                }
                .brand-title { font-weight: 800; font-size: 1.15rem; letter-spacing: -0.02em; }
                .brand-sub { font-size: 0.74rem; color: #94a3b8; }
                .nav-search { flex: 1; max-width: 440px; position: relative; }
                .nav-search input {
                  width: 100%; padding: 10px 16px 10px 38px; border-radius: 999px;
                  border: 1px solid rgba(255,255,255,0.18); background: rgba(255,255,255,0.1);
                  color: #fff; font-size: 0.9rem; outline: none;
                }
                .nav-search input::placeholder { color: #94a3b8; }
                .nav-search svg { position: absolute; left: 13px; top: 50%; transform: translateY(-50%); opacity: 0.7; }
                .nav-actions { display: flex; align-items: center; gap: 10px; }
                .status-pill {
                  background: rgba(16, 185, 129, 0.16); color: #6ee7b7;
                  border: 1px solid rgba(16, 185, 129, 0.35);
                  padding: 6px 12px; border-radius: 999px; font-size: 0.78rem; font-weight: 600;
                }
                .cart-btn {
                  background: #fff; color: #0f172a; border: none; border-radius: 999px;
                  padding: 8px 16px; font-weight: 700; font-size: 0.85rem; cursor: pointer;
                  display: flex; align-items: center; gap: 7px;
                }
                .cart-badge {
                  background: var(--brand); color: #fff; border-radius: 999px;
                  padding: 1px 7px; font-size: 0.75rem;
                }

                .container { max-width: 1340px; margin: 22px auto; padding: 0 22px 48px; }

                .metrics-strip {
                  display: grid; grid-template-columns: repeat(4, 1fr); gap: 14px; margin-bottom: 20px;
                }
                @media (max-width: 820px) { .metrics-strip { grid-template-columns: 1fr 1fr; } }
                .m-card {
                  background: var(--surface); border: 1px solid var(--border); border-radius: 14px;
                  padding: 14px 18px; display: flex; align-items: center; justify-content: space-between;
                  box-shadow: 0 2px 8px rgba(15,23,42,0.03);
                }
                .m-label { font-size: 0.74rem; color: var(--muted); text-transform: uppercase; font-weight: 700; letter-spacing: .05em; }
                .m-val { font-size: 1.32rem; font-weight: 800; margin-top: 2px; }
                .m-icon {
                  width: 40px; height: 40px; border-radius: 11px; background: #eff6ff;
                  display: flex; align-items: center; justify-content: center; font-size: 1.15rem;
                }

                .recent-bar {
                  background: var(--surface); border: 1px solid var(--border); border-radius: 14px;
                  padding: 12px 18px; margin-bottom: 22px; display: flex; align-items: center;
                  gap: 12px; overflow-x: auto; box-shadow: 0 2px 8px rgba(15,23,42,0.03);
                }
                .recent-tag {
                  background: linear-gradient(135deg, #4f46e5, #2563eb); color: #fff;
                  padding: 6px 13px; border-radius: 999px; font-size: 0.78rem; font-weight: 700; white-space: nowrap;
                }
                .recent-chip {
                  border: 1px solid var(--border); background: #f8fafc; border-radius: 999px;
                  padding: 5px 12px; font-size: 0.8rem; font-weight: 600; cursor: pointer; white-space: nowrap;
                }
                .recent-chip.active { background: #eff6ff; border-color: var(--brand); color: var(--brand); }

                .showcase-grid {
                  display: grid; grid-template-columns: 1.05fr 1.15fr; gap: 24px; align-items: start;
                }
                @media (max-width: 1020px) { .showcase-grid { grid-template-columns: 1fr; } }

                .panel {
                  background: var(--surface); border: 1px solid var(--border); border-radius: 18px;
                  padding: 22px; box-shadow: 0 10px 30px rgba(15,23,42,0.05);
                }
                .rec-panel { border: 2px solid #93c5fd; box-shadow: 0 14px 36px rgba(37, 99, 235, 0.10); }
                .panel-head { display: flex; justify-content: space-between; align-items: center; gap: 10px; margin-bottom: 14px; flex-wrap: wrap; }
                .panel-title { font-size: 1.18rem; font-weight: 800; margin: 0; }
                .panel-sub { font-size: 0.85rem; color: var(--muted); margin: 2px 0 0; }

                .cat-pills { display: flex; flex-wrap: wrap; gap: 7px; margin-bottom: 16px; }
                .cat-pill {
                  padding: 6px 13px; border-radius: 999px; font-size: 0.78rem; font-weight: 600;
                  border: 1px solid var(--border); background: #f8fafc; color: #475569; cursor: pointer;
                }
                .cat-pill.active { background: var(--ink); color: #fff; border-color: var(--ink); }

                .store-grid {
                  display: grid; grid-template-columns: repeat(auto-fill, minmax(175px, 1fr));
                  gap: 14px; max-height: 620px; overflow-y: auto; padding-right: 4px;
                }
                .s-card {
                  border: 1px solid var(--border); border-radius: 14px; padding: 12px;
                  background: #fff; cursor: pointer; transition: all .18s;
                  display: flex; flex-direction: column; justify-content: space-between; gap: 9px;
                }
                .s-card:hover { transform: translateY(-2px); box-shadow: 0 8px 20px rgba(15,23,42,0.08); border-color: #93c5fd; }
                .s-card.selected { border: 2px solid var(--brand); background: #f8faff; box-shadow: 0 8px 22px rgba(37,99,235,0.14); }
                .p-art {
                  height: 110px; border-radius: 10px; display: flex; align-items: center; justify-content: center;
                  position: relative; overflow: hidden; background: #fff; border: 1px solid #f1f5f9;
                }
                .p-art-badge {
                  position: absolute; top: 6px; left: 6px; background: rgba(241,245,249,0.95);
                  padding: 2px 7px; border-radius: 6px; font-size: 0.68rem; font-weight: 700; color: #334155;
                }
                .s-name { font-size: 0.85rem; font-weight: 700; color: var(--ink); line-height: 1.3; min-height: 34px; }
                .s-meta { display: flex; justify-content: space-between; align-items: center; font-size: 0.78rem; }
                .s-price { font-weight: 800; font-size: 0.92rem; color: var(--ink); }
                .s-rate { color: #b45309; font-weight: 700; }
                .buy-btn {
                  width: 100%; background: var(--dark); color: #fff; border: none; border-radius: 8px;
                  padding: 8px 10px; font-size: 0.76rem; font-weight: 800; letter-spacing: .04em; cursor: pointer;
                }
                .buy-btn:hover { background: var(--brand); }

                .rec-hero { text-align: center; padding: 4px 0 14px; border-bottom: 1px solid var(--border); margin-bottom: 14px; }
                .rec-hero-kicker { font-size: 0.74rem; font-weight: 800; letter-spacing: .12em; color: var(--brand); text-transform: uppercase; }
                .rec-hero-title { font-size: 1.55rem; font-weight: 900; letter-spacing: -0.03em; margin: 4px 0 8px; }
                .rec-selected-pill {
                  display: inline-flex; align-items: center; gap: 8px; background: #eff6ff;
                  border: 1px solid #bfdbfe; padding: 6px 14px; border-radius: 999px;
                  font-size: 0.83rem; font-weight: 600; color: #1e3a8a;
                }

                /* Engine Switcher & Sort Bar */
                .controls-bar {
                  display: flex; justify-content: space-between; align-items: center; gap: 10px;
                  flex-wrap: wrap; margin-bottom: 14px; background: #f8fafc;
                  padding: 10px 12px; border-radius: 12px; border: 1px solid var(--border);
                }
                .seg-group { display: flex; gap: 4px; background: #e2e8f0; padding: 3px; border-radius: 9px; }
                .seg-btn {
                  border: none; background: transparent; padding: 6px 12px; border-radius: 7px;
                  font-size: 0.78rem; font-weight: 700; color: #475569; cursor: pointer;
                }
                .seg-btn.active { background: #fff; color: var(--ink); box-shadow: 0 1px 3px rgba(0,0,0,0.1); }
                .sort-select {
                  padding: 6px 10px; border-radius: 8px; border: 1px solid #cbd5e1;
                  font-size: 0.8rem; font-weight: 600; background: #fff;
                }

                .rec-grid { display: grid; grid-template-columns: repeat(2, 1fr); gap: 14px; }
                @media (max-width: 560px) { .rec-grid { grid-template-columns: 1fr; } }
                .r-card {
                  border: 1px solid var(--border); border-radius: 14px; padding: 13px;
                  background: #fff; display: flex; flex-direction: column; justify-content: space-between; gap: 9px;
                }
                .r-card:hover { transform: translateY(-2px); box-shadow: 0 10px 24px rgba(13,148,136,0.12); border-color: #5eead4; }
                .match-pill {
                  position: absolute; top: 6px; right: 6px; background: #0d9488; color: #fff;
                  padding: 2px 8px; border-radius: 999px; font-size: 0.7rem; font-weight: 800;
                }
                .bfs-pill {
                  position: absolute; bottom: 6px; right: 6px; background: #4f46e5; color: #fff;
                  padding: 2px 8px; border-radius: 999px; font-size: 0.68rem; font-weight: 800;
                }
                .sim-bar-wrap { background: #e2e8f0; border-radius: 999px; height: 6px; width: 100%; overflow: hidden; }
                .sim-bar-fill { background: linear-gradient(90deg, #0d9488, #2563eb); height: 100%; border-radius: 999px; }
                .r-actions { display: grid; grid-template-columns: 1fr 1fr; gap: 7px; }
                .btn-outline {
                  background: #fff; color: var(--ink); border: 1px solid #cbd5e1; border-radius: 8px;
                  padding: 7px 8px; font-size: 0.74rem; font-weight: 700; cursor: pointer;
                }
                .btn-outline:hover { border-color: var(--brand); color: var(--brand); }

                .bfs-trace-box {
                  margin-top: 14px; background: #0f172a; color: #e2e8f0; border-radius: 12px;
                  padding: 12px 14px; font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
                  font-size: 0.76rem; line-height: 1.6; display: none;
                }
                .bfs-trace-title { color: #38bdf8; font-weight: 700; margin-bottom: 4px; }

                .browse-more {
                  margin-top: 14px; width: 100%; padding: 11px; border-radius: 10px;
                  border: 1.5px solid var(--ink); background: #fff; color: var(--ink);
                  font-weight: 800; font-size: 0.82rem; letter-spacing: .06em; cursor: pointer;
                }
                .browse-more:hover { background: var(--ink); color: #fff; }

                .pop-panel { margin-top: 24px; }
                .pop-bars { display: flex; align-items: flex-end; gap: 6px; height: 175px; padding-top: 12px; }
                .pop-col { flex: 1; display: flex; flex-direction: column; align-items: center; height: 100%; justify-content: flex-end; min-width: 14px; }
                .pop-bar {
                  width: 100%; background: linear-gradient(180deg, #3b82f6, #1d4ed8);
                  border-radius: 5px 5px 0 0; cursor: pointer;
                }
                .pop-lbl {
                  font-size: 0.66rem; writing-mode: vertical-rl; transform: rotate(180deg);
                  margin-top: 6px; color: var(--muted); height: 74px; overflow: hidden;
                }
                .toast {
                  position: fixed; bottom: 24px; right: 24px; background: #0f172a; color: #fff;
                  padding: 12px 18px; border-radius: 12px; font-size: 0.88rem; font-weight: 600;
                  box-shadow: 0 12px 28px rgba(0,0,0,0.22); opacity: 0; pointer-events: none;
                  transform: translateY(10px); transition: all .2s; z-index: 60;
                }
                .toast.show { opacity: 1; transform: translateY(0); }
              </style>
            </head>
            <body>
              <nav class="navbar">
                <div class="nav-inner">
                  <div class="brand">
                    <div class="brand-logo">NM</div>
                    <div>
                      <div class="brand-title">NEXUS MART</div>
                      <div class="brand-sub">Java 17+ Recommendation Engine (AI SVD + DSA Graph BFS)</div>
                    </div>
                  </div>
                  <div class="nav-search">
                    <svg width="16" height="16" fill="none" stroke="currentColor" stroke-width="2" viewBox="0 0 24 24"><circle cx="11" cy="11" r="8"/><path d="m21 21-4.3-4.3"/></svg>
                    <input id="searchBox" placeholder="Search Laptops, iPhone, Smart TV, Headphones, Cameras..." oninput="renderCatalog()" />
                  </div>
                  <div class="nav-actions">
                    <div class="status-pill" id="engineBadge">Java Engine Ready</div>
                    <button class="cart-btn" onclick="showToast('Cart has ' + cartCount + ' item(s) — Live Demo Mode')">
                      🛒 Cart <span class="cart-badge" id="cartBadge">0</span>
                    </button>
                  </div>
                </div>
              </nav>

              <div class="container">
                <div class="metrics-strip">
                  <div class="m-card">
                    <div><div class="m-label">Total Ratings</div><div class="m-val" id="kpiRatings">—</div></div>
                    <div class="m-icon">⭐</div>
                  </div>
                  <div class="m-card">
                    <div><div class="m-label">SVD Matrix</div><div class="m-val" id="kpiMatrix">—</div></div>
                    <div class="m-icon">🧮</div>
                  </div>
                  <div class="m-card">
                    <div><div class="m-label">Product Graph</div><div class="m-val" id="kpiGraph">—</div></div>
                    <div class="m-icon">🕸️</div>
                  </div>
                  <div class="m-card">
                    <div><div class="m-label">HashMap Lookup</div><div class="m-val">O(1)</div></div>
                    <div class="m-icon">⚡</div>
                  </div>
                </div>

                <div class="recent-bar" id="recentBar">
                  <span class="recent-tag">Recently Visited ➔</span>
                </div>

                <div class="showcase-grid">
                  <div class="panel">
                    <div class="panel-head">
                      <div>
                        <h2 class="panel-title">Browse Storefront (<span id="shownCount">0</span> Products)</h2>
                        <p class="panel-sub">Click any product card to trigger live recommendations.</p>
                      </div>
                      <button class="btn-outline" onclick="pickRandom()">🎲 Random Pick</button>
                    </div>
                    <div class="cat-pills" id="catPills"></div>
                    <div class="store-grid" id="productGrid"></div>
                  </div>

                  <div class="panel rec-panel">
                    <div class="rec-hero">
                      <div class="rec-hero-kicker">Dual-Engine Recommendation Showcase</div>
                      <h2 class="rec-hero-title">RECOMMENDED FOR YOU</h2>
                      <div class="rec-selected-pill" id="targetPill">Selecting product...</div>
                    </div>

                    <div class="controls-bar">
                      <div class="seg-group">
                        <button class="seg-btn active" id="btnSvd" onclick="setEngine('svd')">AI: SVD + Cosine</button>
                        <button class="seg-btn" id="btnBfs" onclick="setEngine('bfs')">DSA: Graph + BFS</button>
                      </div>
                      <select class="sort-select" id="sortBy" onchange="runRecommend()">
                        <option value="relevance">Sort: Relevance</option>
                        <option value="rating">Sort: Popularity (Ratings)</option>
                        <option value="price-asc">Sort: Price Low → High</option>
                        <option value="price-desc">Sort: Price High → Low</option>
                      </select>
                    </div>

                    <div class="rec-grid" id="recGrid"></div>

                    <div class="bfs-trace-box" id="bfsTraceBox">
                      <div class="bfs-trace-title">BFS QUEUE TRACE (FIFO Queue + Visited HashSet)</div>
                      <div id="bfsTraceLines"></div>
                    </div>

                    <button class="browse-more" onclick="pickRandom()">EXPLORE ANOTHER PRODUCT ➔</button>
                  </div>
                </div>

                <div class="panel pop-panel">
                  <div class="panel-head">
                    <div>
                      <h2 class="panel-title">Trending &amp; Cold-Start Popularity (Top 30 Most Rated)</h2>
                      <p class="panel-sub">Click any bar to inspect similar items in SVD or Graph+BFS mode.</p>
                    </div>
                  </div>
                  <div class="pop-bars" id="popChart"></div>
                </div>
              </div>

              <div class="toast" id="toast"></div>

              <script>
                let allProducts = [];
                let selectedCategory = 'All';
                let selectedProductId = '';
                let currentEngine = 'svd';
                let recentlyVisited = [];
                let cartCount = 0;

                function imageFor(category, name) {
                  const n = (name || '').toLowerCase();
                  const c = (category || '').toLowerCase();
                  if (n.includes('backpack')) return 'backpack.jpg';
                  if (n.includes('power bank')) return 'powerbank.jpg';
                  if (n.includes('hub') || n.includes('fire tv stick')) return 'hub.jpg';
                  if (n.includes('airpods') || n.includes('buds')) return 'earbuds.jpg';
                  if (n.includes('headphone') || n.includes('rockerz')) return 'headphones.jpg';
                  if (n.includes('soundbar') || n.includes('home theatre') || n.includes('speaker') || c === 'home audio') return 'soundbar.jpg';
                  if (n.includes('camera') || c === 'cameras') return 'camera.jpg';
                  if (n.includes('watch') || c === 'wearables') return 'smartwatch.jpg';
                  if (c === 'smart tvs' || c === 'monitors' || n.includes('oled') || n.includes('bravia') || n.includes('monitor')) return 'tv.jpg';
                  if (c === 'laptops' || n.includes('macbook') || n.includes('xps') || n.includes('pavilion') || n.includes('ideapad')) return 'laptop.jpg';
                  if (c === 'smartphones' || n.includes('iphone') || n.includes('galaxy s24') || n.includes('oneplus') || n.includes('redmi')) return 'smartphone.jpg';
                  return 'accessories.jpg';
                }

                function showToast(msg) {
                  const t = document.getElementById('toast');
                  t.textContent = msg;
                  t.classList.add('show');
                  setTimeout(() => t.classList.remove('show'), 2400);
                }

                function addToCart(e, name) {
                  e.stopPropagation();
                  cartCount++;
                  document.getElementById('cartBadge').textContent = cartCount;
                  showToast('Added "' + name + '" to cart');
                }

                function setEngine(eng) {
                  currentEngine = eng;
                  document.getElementById('btnSvd').classList.toggle('active', eng === 'svd');
                  document.getElementById('btnBfs').classList.toggle('active', eng === 'bfs');
                  runRecommend();
                }

                async function loadOverview() {
                  const res = await fetch('/api/overview');
                  const data = await res.json();

                  document.getElementById('kpiRatings').textContent = data.totalRatings.toLocaleString();
                  document.getElementById('kpiMatrix').textContent = `${data.matrixProducts} × ${data.matrixUsers.toLocaleString()}`;
                  document.getElementById('kpiGraph').textContent = `${data.graphVertices}V / ${data.graphEdges}E`;
                  document.getElementById('engineBadge').textContent = `SVD + BFS Ready (${data.buildMs} ms)`;

                  allProducts = data.products;
                  buildCategoryPills();

                  if (!selectedProductId && allProducts.length > 0) {
                    const preferred = allProducts.find(p => p.id === 'FLP-MOB-01') || allProducts.find(p => p.nonZero) || allProducts[0];
                    selectedProductId = preferred.id;
                    pushRecent(preferred);
                  }
                  renderCatalog();
                  renderPopChart(data.topPopular);
                }

                function pushRecent(prod) {
                  if (!prod) return;
                  recentlyVisited = [prod, ...recentlyVisited.filter(x => x.id !== prod.id)].slice(0, 6);
                  const bar = document.getElementById('recentBar');
                  bar.innerHTML = '<span class="recent-tag">Recently Visited ➔</span>';
                  recentlyVisited.forEach(item => {
                    const btn = document.createElement('button');
                    btn.className = 'recent-chip' + (item.id === selectedProductId ? ' active' : '');
                    btn.textContent = item.name !== item.id ? item.name.slice(0, 24) : item.id;
                    btn.onclick = () => selectProduct(item.id);
                    bar.appendChild(btn);
                  });
                }

                function buildCategoryPills() {
                  const cats = ['All', ...new Set(allProducts.map(p => p.category).filter(Boolean))];
                  const wrap = document.getElementById('catPills');
                  wrap.innerHTML = '';
                  cats.forEach(cat => {
                    const btn = document.createElement('button');
                    btn.className = 'cat-pill' + (cat === selectedCategory ? ' active' : '');
                    btn.textContent = cat;
                    btn.onclick = () => {
                      selectedCategory = cat;
                      buildCategoryPills();
                      renderCatalog();
                    };
                    wrap.appendChild(btn);
                  });
                }

                function renderCatalog() {
                  const q = document.getElementById('searchBox').value.trim().toLowerCase();
                  const filtered = allProducts.filter(p => {
                    const catOk = selectedCategory === 'All' || p.category === selectedCategory;
                    const qOk = !q || p.name.toLowerCase().includes(q) || p.id.toLowerCase().includes(q) || (p.category && p.category.toLowerCase().includes(q));
                    return catOk && qOk;
                  });

                  document.getElementById('shownCount').textContent = filtered.length;
                  const grid = document.getElementById('productGrid');
                  grid.innerHTML = '';

                  filtered.slice(0, 60).forEach(p => {
                    const card = document.createElement('div');
                    card.className = 's-card' + (p.id === selectedProductId ? ' selected' : '');
                    card.onclick = () => selectProduct(p.id);
                    const priceStr = p.price > 0 ? `₹${Number(p.price).toLocaleString('en-IN')}` : p.id;
                    const safeName = p.name.replace(/'/g, "\\'");
                    card.innerHTML = `
                      <div>
                        <div class="p-art">
                          <span class="p-art-badge">${p.category || 'Product'}</span>
                          <img src="/images/${imageFor(p.category, p.name)}" alt="${p.name}" style="width:100%;height:100%;object-fit:contain;padding:6px;" />
                        </div>
                        <div class="s-name" style="margin-top:8px;">${p.name}</div>
                      </div>
                      <div>
                        <div class="s-meta" style="margin-bottom:8px;">
                          <span class="s-price">${priceStr}</span>
                          <span class="s-rate">★ ${p.ratings}</span>
                        </div>
                        <button class="buy-btn" onclick="addToCart(event, '${safeName}')">BUY NOW</button>
                      </div>
                    `;
                    grid.appendChild(card);
                  });
                }

                function renderPopChart(topPopular) {
                  const chart = document.getElementById('popChart');
                  chart.innerHTML = '';
                  const maxC = Math.max(...topPopular.map(x => x.count), 1);
                  topPopular.forEach(item => {
                    const col = document.createElement('div');
                    col.className = 'pop-col';
                    const bar = document.createElement('div');
                    bar.className = 'pop-bar';
                    bar.style.height = `${Math.max(8, (item.count / maxC) * 100)}%`;
                    bar.title = `${item.name} (${item.productId}): ${item.count.toLocaleString()} ratings`;
                    bar.onclick = () => selectProduct(item.productId);
                    const lbl = document.createElement('div');
                    lbl.className = 'pop-lbl';
                    lbl.textContent = item.name !== item.productId ? item.name.slice(0, 18) : item.productId;
                    col.appendChild(bar);
                    col.appendChild(lbl);
                    chart.appendChild(col);
                  });
                }

                function selectProduct(id) {
                  selectedProductId = id;
                  const found = allProducts.find(p => p.id === id);
                  if (found) pushRecent(found);
                  renderCatalog();
                  runRecommend();
                }

                function pickRandom() {
                  const valid = allProducts.filter(x => x.nonZero);
                  if (valid.length === 0) return;
                  const chosen = valid[Math.floor(Math.random() * valid.length)];
                  selectProduct(chosen.id);
                }

                async function runRecommend() {
                  if (!selectedProductId) return;
                  const sort = document.getElementById('sortBy').value;
                  const url = `/api/recommend?product=${encodeURIComponent(selectedProductId)}&engine=${currentEngine}&sort=${sort}&top=6`;
                  const res = await fetch(url);
                  const data = await res.json();

                  const priceTxt = data.price > 0 ? ` • ₹${Number(data.price).toLocaleString('en-IN')}` : '';
                  document.getElementById('targetPill').innerHTML =
                    `Based on: <b>${data.productName || data.productId}</b>${priceTxt}`;

                  const traceBox = document.getElementById('bfsTraceBox');
                  const traceLines = document.getElementById('bfsTraceLines');
                  if (currentEngine === 'bfs' && data.bfsTrace && data.bfsTrace.length > 0) {
                    traceBox.style.display = 'block';
                    traceLines.innerHTML = data.bfsTrace.map(line => `<div>${line}</div>`).join('');
                  } else {
                    traceBox.style.display = 'none';
                  }

                  const grid = document.getElementById('recGrid');
                  grid.innerHTML = '';

                  if (!data.recommendations || data.recommendations.length === 0) {
                    grid.innerHTML = `<div style="grid-column:1/-1;padding:18px;color:#64748b;border:1px dashed #cbd5e1;border-radius:12px;text-align:center;">No recommendations found for this product.</div>`;
                    return;
                  }

                  data.recommendations.forEach(r => {
                    const pct = Math.max(0, Math.min(100, r.score * 100)).toFixed(1);
                    const rPrice = r.price > 0 ? `₹${Number(r.price).toLocaleString('en-IN')}` : r.productId;
                    const safeName = (r.name || r.productId).replace(/'/g, "\\'");
                    const bfsBadge = r.bfsLevel > 0 ? `<span class="bfs-pill">BFS Level ${r.bfsLevel}</span>` : '';
                    const card = document.createElement('div');
                    card.className = 'r-card';
                    card.innerHTML = `
                      <div>
                        <div class="p-art">
                          <span class="p-art-badge">${r.category || 'Match'}</span>
                          <span class="match-pill">${pct}% Match</span>
                          ${bfsBadge}
                          <img src="/images/${imageFor(r.category, r.name)}" alt="${r.name || r.productId}" style="width:100%;height:100%;object-fit:contain;padding:6px;" />
                        </div>
                        <div class="s-name" style="margin-top:8px;">${r.name || r.productId}</div>
                      </div>
                      <div>
                        <div class="s-meta" style="margin-bottom:6px;">
                          <span class="s-price">${rPrice}</span>
                          <span class="s-rate">★ ${r.subsetRatings}</span>
                        </div>
                        <div class="sim-bar-wrap" style="margin-bottom:10px;"><div class="sim-bar-fill" style="width:${pct}%"></div></div>
                        <div class="r-actions">
                          <button class="buy-btn" onclick="addToCart(event, '${safeName}')">BUY NOW</button>
                          <button class="btn-outline" onclick="selectProduct('${r.productId}')">Similar ➔</button>
                        </div>
                      </div>
                    `;
                    grid.appendChild(card);
                  });
                }

                loadOverview().then(runRecommend);
              </script>
            </body>
            </html>
            """;
}
