package com.recommendation;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Entry point for the Java Product Recommendation System.
 *
 * Usage:
 *   java -cp out com.recommendation.Main data/ecommerce_showcase.csv --web
 */
public final class Main {

    private static final class Config {
        Path csvPath;
        Path catalogPath;
        boolean webMode = false;
        int port = 8080;
        String mode = "improved";
        String productId;
        long seed = 42L;
        ItemSimilarityRecommender.Metric metric;
        Integer components;
        Integer minRatings;
        Double threshold;
        int subset = 20_000;
        int topN = 10;
        Boolean sortById;
        boolean noGui = false;
        Path chartPath = Path.of("popular_products.png");
    }

    public static void main(String[] args) throws Exception {
        Config cfg = parseArgs(args);
        if (cfg.csvPath == null) {
            printUsage();
            System.exit(1);
        }

        // Auto-detect products_catalog.csv next to the ratings CSV if --catalog is not specified
        Path catalogPath = cfg.catalogPath;
        if (catalogPath == null && cfg.csvPath.getParent() != null) {
            Path sibling = cfg.csvPath.getParent().resolve("products_catalog.csv");
            if (Files.isRegularFile(sibling)) {
                catalogPath = sibling;
            }
        }
        ProductCatalog catalog = ProductCatalog.loadIfExists(catalogPath);

        // 1. Load dataset
        long t0 = System.currentTimeMillis();
        List<Rating> ratings = RatingsLoader.load(cfg.csvPath);
        List<PopularityRecommender.ProductCount> rankedPopular =
                PopularityRecommender.rankPopular(ratings);

        System.out.printf(Locale.ROOT,
                "Loaded %,d ratings across %,d distinct products in %d ms.%n",
                ratings.size(), rankedPopular.size(), System.currentTimeMillis() - t0);

        if (cfg.webMode) {
            WebDashboardServer server =
                    new WebDashboardServer(ratings, rankedPopular, catalog, cfg.subset, cfg.seed);
            server.start(cfg.port, !cfg.noGui);
            return;
        }

        // Apply mode defaults where flags were not explicitly set
        boolean notebookMode = "notebook".equalsIgnoreCase(cfg.mode);
        ItemSimilarityRecommender.Metric metric = cfg.metric != null
                ? cfg.metric
                : (notebookMode
                        ? ItemSimilarityRecommender.Metric.PEARSON
                        : ItemSimilarityRecommender.Metric.COSINE);
        int components = cfg.components != null ? cfg.components : (notebookMode ? 10 : 50);
        int minRatings = cfg.minRatings != null ? cfg.minRatings : (notebookMode ? 1 : 5);
        double threshold = cfg.threshold != null
                ? cfg.threshold
                : (metric == ItemSimilarityRecommender.Metric.PEARSON ? 0.90 : 0.50);
        boolean sortByScore = cfg.sortById != null ? !cfg.sortById : !notebookMode;

        // 2. Popularity-based recommendations (for new users)
        List<PopularityRecommender.ProductCount> top30 =
                rankedPopular.subList(0, Math.min(30, rankedPopular.size()));
        System.out.println("\n=== Top 10 Most Popular Products (of Top 30 Charted) ===");
        for (int i = 0; i < Math.min(10, top30.size()); i++) {
            PopularityRecommender.ProductCount pc = top30.get(i);
            String label = catalog.isEmpty()
                    ? pc.productId()
                    : pc.productId() + " (" + catalog.nameOf(pc.productId()) + ")";
            System.out.printf(Locale.ROOT, "  %2d. %-45s  %,d ratings%n",
                    i + 1, label, pc.ratingCount());
        }

        BarChart.saveAndShow(top30, cfg.chartPath, !cfg.noGui);
        System.out.println("Saved popularity bar chart to: " + cfg.chartPath.toAbsolutePath());

        // 3. Collaborative filtering via sparse utility matrix + Truncated SVD
        long t1 = System.currentTimeMillis();
        UtilityMatrix utility = UtilityMatrix.build(ratings, cfg.subset, minRatings);
        System.out.printf(Locale.ROOT,
                "%n=== Collaborative Filtering (%s mode) ===%n",
                notebookMode ? "notebook" : "improved");
        System.out.printf(Locale.ROOT,
                "Utility matrix X: (%d products x %d users) [subset=%d, minRatings=%d]%n",
                utility.numProducts(), utility.numUsers(), cfg.subset, minRatings);

        TruncatedSvd.Result svd = TruncatedSvd.fitTransform(utility, components, cfg.seed);
        ItemSimilarityRecommender recommender =
                new ItemSimilarityRecommender(utility.productIds(), svd.decomposed(), metric);
        System.out.printf(Locale.ROOT,
                "Truncated SVD (%d components) + %s similarity ready in %d ms.%n",
                svd.singularValues().length, metric, System.currentTimeMillis() - t1);
        System.out.printf(Locale.ROOT,
                "Products with non-zero SVD representation: %d / %d%n",
                recommender.nonZeroRowCount(), recommender.size());

        // 4. Pick target product (explicit or safe random)
        Random rng = new Random(cfg.seed);
        String targetProduct = cfg.productId;
        if (targetProduct == null) {
            if (!notebookMode && recommender.nonZeroRowCount() > 0) {
                List<String> validIds = recommender.nonZeroProductIds();
                targetProduct = validIds.get(rng.nextInt(validIds.size()));
            } else if (utility.numProducts() > 0) {
                targetProduct = utility.productIds().get(rng.nextInt(utility.numProducts()));
            }
        }

        if (targetProduct == null) {
            System.out.println("No products available in utility matrix.");
            return;
        }

        int productRow = utility.indexOfProduct(targetProduct);
        if (productRow < 0) {
            System.out.printf(Locale.ROOT,
                    "Product '%s' was not found in the filtered utility matrix (subset=%d, minRatings=%d).%n",
                    targetProduct, cfg.subset, minRatings);
            System.out.println("Tip: Try lowering --min-ratings or running with --mode notebook.");
            return;
        }

        System.out.printf(Locale.ROOT,
                "%nTarget Product: %s%s (index=%d, ratings in subset=%d, nonZeroSvd=%s)%n",
                targetProduct,
                catalog.isEmpty() ? "" : " - " + catalog.nameOf(targetProduct),
                productRow,
                utility.ratingCount(productRow),
                recommender.hasNonZeroRow(productRow));

        List<ItemSimilarityRecommender.Recommendation> recs =
                recommender.recommend(targetProduct, cfg.topN, threshold, sortByScore);

        System.out.printf(Locale.ROOT,
                "Top %d Recommended Products (%s > %.2f, ordered by %s):%n",
                cfg.topN, metric.name().toLowerCase(Locale.ROOT), threshold,
                sortByScore ? "similarity score" : "product ID");

        if (recs.isEmpty()) {
            System.out.println("  (none)");
        } else {
            for (int i = 0; i < recs.size(); i++) {
                ItemSimilarityRecommender.Recommendation rec = recs.get(i);
                String label = catalog.isEmpty()
                        ? rec.productId()
                        : rec.productId() + " (" + catalog.nameOf(rec.productId()) + ")";
                System.out.printf(Locale.ROOT, "  %2d. %-45s  similarity=%.4f%n",
                        i + 1, label, rec.score());
            }
        }
    }

    private static Config parseArgs(String[] args) {
        Config cfg = new Config();
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            switch (arg) {
                case "--catalog" -> cfg.catalogPath = Path.of(requireValue(args, ++i, "--catalog"));
                case "--web" -> cfg.webMode = true;
                case "--port" -> cfg.port = Integer.parseInt(requireValue(args, ++i, "--port"));
                case "--mode" -> cfg.mode = requireValue(args, ++i, "--mode");
                case "--product" -> cfg.productId = requireValue(args, ++i, "--product");
                case "--seed" -> cfg.seed = Long.parseLong(requireValue(args, ++i, "--seed"));
                case "--metric" -> cfg.metric = ItemSimilarityRecommender.Metric.valueOf(
                        requireValue(args, ++i, "--metric").toUpperCase(Locale.ROOT));
                case "--components" -> cfg.components =
                        Integer.parseInt(requireValue(args, ++i, "--components"));
                case "--min-ratings" -> cfg.minRatings =
                        Integer.parseInt(requireValue(args, ++i, "--min-ratings"));
                case "--threshold" -> cfg.threshold =
                        Double.parseDouble(requireValue(args, ++i, "--threshold"));
                case "--subset" -> cfg.subset =
                        Integer.parseInt(requireValue(args, ++i, "--subset"));
                case "--top" -> cfg.topN =
                        Integer.parseInt(requireValue(args, ++i, "--top"));
                case "--sort-by-id" -> cfg.sortById = true;
                case "--no-gui" -> cfg.noGui = true;
                case "--chart" -> cfg.chartPath = Path.of(requireValue(args, ++i, "--chart"));
                case "-h", "--help" -> {
                    printUsage();
                    System.exit(0);
                }
                default -> {
                    if (arg.startsWith("--")) {
                        throw new IllegalArgumentException("Unknown option: " + arg);
                    }
                    if (cfg.csvPath == null) {
                        cfg.csvPath = Path.of(arg);
                    } else {
                        throw new IllegalArgumentException("Unexpected argument: " + arg);
                    }
                }
            }
        }
        return cfg;
    }

    private static String requireValue(String[] args, int index, String flag) {
        if (index >= args.length) {
            throw new IllegalArgumentException("Missing value for " + flag);
        }
        return args[index];
    }

    private static void printUsage() {
        System.out.println("""
                Usage: java -cp out com.recommendation.Main <ratings.csv> [options]

                Options:
                  --web                      Launch interactive web dashboard (http://localhost:8080)
                  --port <int>               Port for --web mode (default: 8080)
                  --catalog <path>           Optional product catalog CSV (auto-detects products_catalog.csv)
                  --mode improved|notebook   Preset mode (default: improved)
                  --product <ProductId>      Pick target product instead of random
                  --seed <long>              Seed for repeatable runs (default: 42)
                  --metric cosine|pearson    Similarity metric
                  --components <int>         SVD components (default: 50 improved, 10 notebook)
                  --min-ratings <int>        Min ratings per product (default: 5 improved, 1 notebook)
                  --threshold <double>       Similarity cutoff (default: 0.50 cosine, 0.90 pearson)
                  --subset <int>             Leading CSV rows for SVD (default: 20000)
                  --top <int>                Max recommendations to print (default: 10)
                  --sort-by-id               Order results by ProductId (notebook behavior)
                  --no-gui                   Skip Swing chart window / auto-opening browser
                  --chart <path>             Output PNG path (default: popular_products.png)
                """);
    }
}