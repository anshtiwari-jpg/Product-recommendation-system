package com.recommendation;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import javax.imageio.ImageIO;
import javax.swing.JFrame;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

/**
 * Pure Java2D/Swing bar chart renderer for the top popular products.
 * Saves a PNG image and optionally opens a Swing preview window.
 */
public final class BarChart {

    private static final int WIDTH = 1200;
    private static final int HEIGHT = 650;

    private BarChart() {
    }

    public static void saveAndShow(
            List<PopularityRecommender.ProductCount> topProducts,
            Path outputPng,
            boolean showGui) throws IOException {
        BufferedImage image = render(topProducts);
        ImageIO.write(image, "png", outputPng.toFile());

        if (showGui && !GraphicsEnvironment.isHeadless()) {
            SwingUtilities.invokeLater(() -> {
                JFrame frame = new JFrame("Top " + topProducts.size() + " Most Popular Products");
                frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
                JPanel panel = new JPanel() {
                    @Override
                    protected void paintComponent(Graphics g) {
                        super.paintComponent(g);
                        g.drawImage(image, 0, 0, getWidth(), getHeight(), null);
                    }
                };
                panel.setPreferredSize(new Dimension(WIDTH, HEIGHT));
                frame.setContentPane(panel);
                frame.pack();
                frame.setLocationRelativeTo(null);
                frame.setVisible(true);
            });
        }
    }

    private static BufferedImage render(List<PopularityRecommender.ProductCount> data) {
        BufferedImage img = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

        // Background
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, WIDTH, HEIGHT);

        if (data.isEmpty()) {
            g.setColor(Color.DARK_GRAY);
            g.setFont(new Font("SansSerif", Font.BOLD, 18));
            g.drawString("No product rating data to display.", 40, 80);
            g.dispose();
            return img;
        }

        int leftMargin = 85;
        int rightMargin = 40;
        int topMargin = 65;
        int bottomMargin = 140;
        int plotW = WIDTH - leftMargin - rightMargin;
        int plotH = HEIGHT - topMargin - bottomMargin;

        long maxCount = 1L;
        for (PopularityRecommender.ProductCount pc : data) {
            if (pc.ratingCount() > maxCount) {
                maxCount = pc.ratingCount();
            }
        }
        long yMax = niceCeiling(maxCount);

        // Title
        g.setColor(new Color(28, 37, 54));
        g.setFont(new Font("SansSerif", Font.BOLD, 22));
        String title = "Top " + data.size() + " Most Popular Products (by Rating Count)";
        FontMetrics titleFm = g.getFontMetrics();
        g.drawString(title, (WIDTH - titleFm.stringWidth(title)) / 2, 38);

        // Horizontal gridlines & Y ticks
        int tickCount = 5;
        g.setFont(new Font("SansSerif", Font.PLAIN, 12));
        FontMetrics tickFm = g.getFontMetrics();
        for (int t = 0; t <= tickCount; t++) {
            double frac = (double) t / tickCount;
            int y = topMargin + plotH - (int) Math.round(frac * plotH);
            long tickVal = Math.round(frac * yMax);

            g.setColor(new Color(226, 232, 240));
            g.setStroke(new BasicStroke(1f));
            g.drawLine(leftMargin, y, leftMargin + plotW, y);

            g.setColor(new Color(71, 85, 105));
            String label = String.valueOf(tickVal);
            g.drawString(label, leftMargin - tickFm.stringWidth(label) - 10, y + 4);
        }

        // Axes
        g.setColor(new Color(100, 116, 139));
        g.setStroke(new BasicStroke(1.5f));
        g.drawLine(leftMargin, topMargin, leftMargin, topMargin + plotH);
        g.drawLine(leftMargin, topMargin + plotH, leftMargin + plotW, topMargin + plotH);

        // Y-axis label
        AffineTransform origTransform = g.getTransform();
        g.setFont(new Font("SansSerif", Font.BOLD, 13));
        g.setColor(new Color(51, 65, 85));
        g.rotate(-Math.PI / 2.0, 24, topMargin + plotH / 2.0);
        g.drawString("Rating Count", 24 - 45, topMargin + plotH / 2);
        g.setTransform(origTransform);

        // Bars
        int n = data.size();
        double slotWidth = (double) plotW / n;
        int barWidth = Math.max(6, (int) Math.round(slotWidth * 0.72));
        Color barColor = new Color(37, 99, 235);
        Color barBorder = new Color(29, 78, 216);

        for (int i = 0; i < n; i++) {
            PopularityRecommender.ProductCount pc = data.get(i);
            int barHeight = (int) Math.round(((double) pc.ratingCount() / yMax) * plotH);
            int x = leftMargin + (int) Math.round(i * slotWidth + (slotWidth - barWidth) / 2.0);
            int y = topMargin + plotH - barHeight;

            g.setColor(barColor);
            g.fillRect(x, y, barWidth, barHeight);
            g.setColor(barBorder);
            g.drawRect(x, y, barWidth, barHeight);

            // Rotated X-axis ProductId label
            AffineTransform saved = g.getTransform();
            g.setFont(new Font("Monospaced", Font.PLAIN, 11));
            g.setColor(new Color(30, 41, 59));
            int labelX = x + barWidth / 2;
            int labelY = topMargin + plotH + 10;
            g.rotate(Math.toRadians(65), labelX, labelY);
            g.drawString(pc.productId(), labelX, labelY);
            g.setTransform(saved);
        }

        g.dispose();
        return img;
    }

    private static long niceCeiling(long maxVal) {
        if (maxVal <= 10) {
            return 10;
        }
        double exp = Math.pow(10, Math.floor(Math.log10(maxVal)));
        double frac = maxVal / exp;
        double niceFrac;
        if (frac <= 1.5) {
            niceFrac = 1.5;
        } else if (frac <= 2.0) {
            niceFrac = 2.0;
        } else if (frac <= 2.5) {
            niceFrac = 2.5;
        } else if (frac <= 5.0) {
            niceFrac = 5.0;
        } else {
            niceFrac = 10.0;
        }
        return (long) Math.ceil(niceFrac * exp);
    }
}
