# NEXUS MART — E-Commerce Product Recommendation System (Java 17+)

[https://img.shields.io/badge/Java-17%2B-orange?logo=openjdk&logoColor=white]
[https://img.shields.io/badge/Build-Maven%20%7C%20Zero%20Dependencies-blue]
[https://img.shields.io/badge/Live%20UI-Built--in%20Web%20Storefront-teal]
[https://img.shields.io/badge/License-MIT-green]

A pure-Java **E-Commerce Product Recommendation Engine** with zero external dependencies and a built-in **Live Web Storefront (`--web`)**. It combines core **Data Structures & Algorithms** (**Graph**, **BFS**, **Hashing**, and **Sorting**) with **Item-to-Item Collaborative Filtering** (**Truncated SVD** + **Cosine / Pearson Similarity** and **Popularity Ranking**) to generate real-time product recommendations.

---

## Preview

### 1. Top 30 Most Popular Products (`customers_rating.csv`)
[docs/images/popular_products.png]

### 2. Sparsity Reduction & SVD Cosine Recommendations
[docs/images/recommendation_preview.png]

---

## Quick Start (Live Web Storefront)

Run the built-in interactive web storefront (`http://localhost:8080`) with product images, live search, category filters, **Recently Visited** tracking, and **Recommended For You** cards:

```bash
javac -d out src/main/java/com/recommendation/*.java
java -cp out com.recommendation.Main data/ecommerce_showcase.csv --web
```

To run on the 100,000-row Amazon dataset instead:

```bash
java -cp out com.recommendation.Main data/customers_rating.csv --web
```

Or using Maven:

```bash
mvn compile
mvn exec:java -Dexec.args="data/ecommerce_showcase.csv --web"
```

---

## How the Recommendation Engine Works

The system is designed around four core modules that work together:

1. **Hashing (`HashMap`) for Fast Lookup:** Stores products by Product ID (`ProductCatalog`) for $O(1)$ average-time retrieval of product names, categories, prices, and ratings.
2. **Product Graph & BFS Traversal:** Models related and co-rated products as a graph (adjacency list) and uses **Breadth-First Search (BFS)** with a FIFO `Queue` to explore connected recommendations level by level.
3. **Sorting for Ranking:** Arranges recommended products according to **relevance, rating, or price** before displaying them in the storefront.
4. **Collaborative Filtering (`improved` Mode):** Uses **Cosine Similarity (`--metric cosine`)**, a **minimum rating filter (`--min-ratings 5`)**, and **Truncated SVD** on the sparse user-item matrix so recommendations stay accurate even when most users only rate a few items. (Use `--mode notebook` to run the original baseline settings.)

---

## Project Structure

```text
product-recommendation-system/
├── pom.xml                                      # Maven build (Java 17, zero external dependencies)
├── README.md                                    # Project documentation & previews
├── LICENSE                                      # MIT License
├── .gitignore
├── data/
│   ├── ecommerce_showcase.csv                   # 9,900 ratings across 32 Amazon/Flipkart products
│   ├── products_catalog.csv                     # Product names, categories & prices (INR)
│   └── customers_rating.csv                     # 100,000 Amazon customer ratings (6,384 products)
├── docs/
│   └── images/
│       ├── popular_products.png                 # Top-30 popularity chart preview
│       ├── recommendation_preview.png           # Sparsity & cosine similarity preview
│       └── products/                            # Studio product thumbnails for live storefront
└── src/
    └── main/
        └── java/
            └── com/
                └── recommendation/
                    ├── Main.java                # CLI & --web entry point
                    ├── WebDashboardServer.java  # Built-in HttpServer storefront & JSON API
                    ├── ProductCatalog.java      # Product name, category & price lookup
                    ├── Rating.java              # Immutable rating record
                    ├── RatingsLoader.java       # RFC-4180 CSV parser
                    ├── PopularityRecommender.java # Cold-start popularity ranking
                    ├── UtilityMatrix.java       # Sparse product-by-user matrix & SpMV
                    ├── TruncatedSvd.java        # Subspace-iteration SVD + svd_flip sign rule
                    ├── ItemSimilarityRecommender.java # Cosine & Pearson similarity recommender
                    └── BarChart.java            # Java2D PNG exporter & Swing viewer
```

---

## CLI Options

| Flag | Default (`improved`) | `notebook` Preset | Description |
| :--- | :--- | :--- | :--- |
| `--web` | `false` | `false` | Launch interactive web storefront (`http://localhost:8080`) |
| `--port <int>` | `8080` | `8080` | Port for `--web` mode |
| `--catalog <path>` | Auto-detected | Auto-detected | Optional product metadata CSV (`products_catalog.csv`) |
| `--mode` | `improved` | `notebook` | Preset configuration (`improved` or `notebook`) |
| `--product <Id>` | Random valid product | Random product | Target product ID (CLI mode) |
| `--seed <long>` | `42` | `42` | Random seed for reproducible SVD |
| `--metric` | `cosine` | `pearson` | Similarity metric (`cosine` or `pearson`) |
| `--components <int>` | `50` | `10` | Number of Truncated SVD latent components |
| `--min-ratings <int>` | `5` | `1` | Minimum ratings per product in the SVD subset |
| `--threshold <double>` | `0.50` | `0.90` | Minimum similarity score cutoff |
| `--subset <int>` | `20000` | `20000` | Leading CSV rows used to build the utility matrix |
| `--no-gui` | `false` | `false` | Skip Swing chart window / auto-opening browser |
