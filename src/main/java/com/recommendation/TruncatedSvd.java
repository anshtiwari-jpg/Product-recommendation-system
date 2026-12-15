package com.recommendation;

import java.util.Arrays;
import java.util.Random;

/**
 * Pure-Java Truncated SVD (returns U_k * S_k) using sparse subspace iteration
 * with Rayleigh-Ritz projection, symmetric Jacobi eigensolver, and
 * scikit-learn's deterministic sign convention (svd_flip).
 */
public final class TruncatedSvd {

    private static final double EPS = 1e-12;
    private static final double JACOBI_TOL = 1e-14;
    private static final int JACOBI_MAX_SWEEPS = 100;

    public record Result(double[][] decomposed, double[] singularValues) {
    }

    private TruncatedSvd() {
    }

    public static Result fitTransform(UtilityMatrix matrix, int nComponents, long seed) {
        int m = matrix.numProducts();
        int n = matrix.numUsers();
        int maxRank = Math.min(m, n);
        int k = Math.min(Math.max(1, nComponents), maxRank);

        if (m == 0 || n == 0) {
            return new Result(new double[0][0], new double[0]);
        }

        int oversample = Math.min(20, Math.max(10, k / 2));
        int p = Math.min(maxRank, k + oversample);
        int iterations = (k <= 15) ? 30 : 40;

        // Q is stored column-major: qCols[col][row], shape (p x m)
        double[][] qCols = new double[p][m];
        Random rng = new Random(seed);
        for (int j = 0; j < p; j++) {
            for (int i = 0; i < m; i++) {
                qCols[j][i] = rng.nextGaussian();
            }
        }
        orthonormalizeColumns(qCols, m);

        // Subspace iteration: Q <- orth(X * (X^T * Q))
        double[][] zCols = new double[p][m];
        for (int iter = 0; iter < iterations; iter++) {
            for (int j = 0; j < p; j++) {
                double[] xtq = matrix.multiplyTranspose(qCols[j]);
                zCols[j] = matrix.multiply(xtq);
            }
            orthonormalizeColumns(zCols, m);
            double[][] tmp = qCols;
            qCols = zCols;
            zCols = tmp;
        }

        // Rayleigh-Ritz projection: Y = X^T * Q (n x p), B = Y^T * Y (p x p symmetric PSD)
        double[][] yCols = new double[p][];
        for (int j = 0; j < p; j++) {
            yCols[j] = matrix.multiplyTranspose(qCols[j]);
        }

        double[][] b = new double[p][p];
        for (int i = 0; i < p; i++) {
            for (int j = i; j < p; j++) {
                double dot = dot(yCols[i], yCols[j]);
                b[i][j] = dot;
                b[j][i] = dot;
            }
        }

        // Exact eigendecomposition of small p x p symmetric matrix B via Jacobi rotations
        EigenDecomposition eig = jacobiSymmetric(b);

        // Sort eigenvalues descending
        Integer[] order = new Integer[p];
        for (int i = 0; i < p; i++) {
            order[i] = i;
        }
        Arrays.sort(order, (a, c) -> Double.compare(eig.values[c], eig.values[a]));

        double[] singularValues = new double[k];
        double[][] uCols = new double[k][m];

        for (int comp = 0; comp < k; comp++) {
            int eigIdx = order[comp];
            double eigVal = Math.max(0.0, eig.values[eigIdx]);
            double sigma = Math.sqrt(eigVal);
            singularValues[comp] = sigma > EPS ? sigma : 0.0;

            double[] uCol = uCols[comp];
            for (int j = 0; j < p; j++) {
                double weight = eig.vectors[j][eigIdx];
                if (weight == 0.0) {
                    continue;
                }
                double[] qj = qCols[j];
                for (int i = 0; i < m; i++) {
                    uCol[i] += weight * qj[i];
                }
            }

            // Normalize uCol
            double norm = norm(uCol);
            if (norm > EPS) {
                for (int i = 0; i < m; i++) {
                    uCol[i] /= norm;
                }
            }

            // Deterministic sign convention matching scikit-learn's svd_flip
            int maxAbsRow = 0;
            double maxAbsVal = 0.0;
            for (int i = 0; i < m; i++) {
                double absVal = Math.abs(uCol[i]);
                if (absVal > maxAbsVal) {
                    maxAbsVal = absVal;
                    maxAbsRow = i;
                }
            }
            if (uCol[maxAbsRow] < 0.0) {
                for (int i = 0; i < m; i++) {
                    uCol[i] = -uCol[i];
                }
            }
        }

        // Build row-major decomposed matrix: decomposed[i][j] = U[i][j] * S[j]
        double[][] decomposed = new double[m][k];
        for (int i = 0; i < m; i++) {
            double rowNormSq = 0.0;
            for (int j = 0; j < k; j++) {
                double val = uCols[j][i] * singularValues[j];
                decomposed[i][j] = val;
                rowNormSq += val * val;
            }
            // Zero out numerical noise rows so downstream similarity does not correlate noise
            if (Math.sqrt(rowNormSq) < EPS) {
                Arrays.fill(decomposed[i], 0.0);
            }
        }

        return new Result(decomposed, singularValues);
    }

    /**
     * Two-pass Modified Gram-Schmidt for high numerical orthogonality.
     */
    private static void orthonormalizeColumns(double[][] cols, int m) {
        int p = cols.length;
        for (int pass = 0; pass < 2; pass++) {
            for (int j = 0; j < p; j++) {
                double[] cj = cols[j];
                for (int i = 0; i < j; i++) {
                    double[] ci = cols[i];
                    double proj = dot(ci, cj);
                    if (proj != 0.0) {
                        for (int r = 0; r < m; r++) {
                            cj[r] -= proj * ci[r];
                        }
                    }
                }
                double nrm = norm(cj);
                if (nrm > 1e-15) {
                    for (int r = 0; r < m; r++) {
                        cj[r] /= nrm;
                    }
                } else {
                    Arrays.fill(cj, 0.0);
                }
            }
        }
    }

    private static double dot(double[] a, double[] b) {
        double sum = 0.0;
        for (int i = 0; i < a.length; i++) {
            sum += a[i] * b[i];
        }
        return sum;
    }

    private static double norm(double[] a) {
        return Math.sqrt(dot(a, a));
    }

    private record EigenDecomposition(double[] values, double[][] vectors) {
    }

    private static EigenDecomposition jacobiSymmetric(double[][] a) {
        int n = a.length;
        double[][] d = new double[n][n];
        double[][] v = new double[n][n];
        for (int i = 0; i < n; i++) {
            System.arraycopy(a[i], 0, d[i], 0, n);
            v[i][i] = 1.0;
        }

        for (int sweep = 0; sweep < JACOBI_MAX_SWEEPS; sweep++) {
            double maxOff = 0.0;
            for (int p = 0; p < n - 1; p++) {
                for (int q = p + 1; q < n; q++) {
                    double apq = d[p][q];
                    double absApq = Math.abs(apq);
                    if (absApq > maxOff) {
                        maxOff = absApq;
                    }
                    if (absApq <= JACOBI_TOL) {
                        continue;
                    }

                    double app = d[p][p];
                    double aqq = d[q][q];
                    double tau = (aqq - app) / (2.0 * apq);
                    double t = (tau >= 0.0)
                            ? 1.0 / (tau + Math.sqrt(1.0 + tau * tau))
                            : -1.0 / (-tau + Math.sqrt(1.0 + tau * tau));
                    double c = 1.0 / Math.sqrt(1.0 + t * t);
                    double s = t * c;

                    d[p][p] = app - t * apq;
                    d[q][q] = aqq + t * apq;
                    d[p][q] = 0.0;
                    d[q][p] = 0.0;

                    for (int k = 0; k < n; k++) {
                        if (k != p && k != q) {
                            double dkp = d[k][p];
                            double dkq = d[k][q];
                            d[k][p] = c * dkp - s * dkq;
                            d[p][k] = d[k][p];
                            d[k][q] = s * dkp + c * dkq;
                            d[q][k] = d[k][q];
                        }
                    }

                    for (int k = 0; k < n; k++) {
                        double vkp = v[k][p];
                        double vkq = v[k][q];
                        v[k][p] = c * vkp - s * vkq;
                        v[k][q] = s * vkp + c * vkq;
                    }
                }
            }
            if (maxOff <= JACOBI_TOL) {
                break;
            }
        }

        double[] values = new double[n];
        for (int i = 0; i < n; i++) {
            values[i] = d[i][i];
        }
        return new EigenDecomposition(values, v);
    }
}
