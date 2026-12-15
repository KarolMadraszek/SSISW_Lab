package com.multiagentapp;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Estimates vehicle market value using segment averages and a multiple linear regression
 * predictive model (production year, engine capacity, power), and classifies offer prices
 * relative to market value.
 */
public final class VehicleValuationService {

    public static final String CATEGORY_CLOSE_TO_MARKET = "cena zbliżona do rynku";
    public static final String CATEGORY_ELEVATED = "cena podwyższona";
    public static final String CATEGORY_BELOW_MARKET = "cena poniżej rynku";
    public static final String CATEGORY_SIGNIFICANTLY_DEVIATING = "cena znacznie odbiegająca";

    private VehicleValuationService() {
    }

    public static class ValuationResult {
        private final double marketAverage;
        private final double regressionEstimate;
        private final double referenceMarketValue;
        private final double offerPrice;
        private final double difference;
        private final double differencePercent;
        private final String category;

        public ValuationResult(double marketAverage, double regressionEstimate, double referenceMarketValue,
                               double offerPrice, double difference, double differencePercent, String category) {
            this.marketAverage = marketAverage;
            this.regressionEstimate = regressionEstimate;
            this.referenceMarketValue = referenceMarketValue;
            this.offerPrice = offerPrice;
            this.difference = difference;
            this.differencePercent = differencePercent;
            this.category = category;
        }

        public double getMarketAverage() { return marketAverage; }
        public double getRegressionEstimate() { return regressionEstimate; }
        public double getReferenceMarketValue() { return referenceMarketValue; }
        public double getOfferPrice() { return offerPrice; }
        public double getDifference() { return difference; }
        public double getDifferencePercent() { return differencePercent; }
        public String getCategory() { return category; }

        public String formatSummary(Car car) {
            String label = car != null ? (car.getId() + " " + car.getMarka() + " " + car.getModel()) : "Oferta";
            return String.format(Locale.US,
                    "[Wycena rynkowa] %s | Średnia rynkowa: %.0f PLN (model regresyjny: %.0f PLN) | Cena oferty: %.0f PLN | Różnica: %+.0f PLN (%.1f%%) -> %s",
                    label, marketAverage, regressionEstimate, offerPrice, difference, differencePercent, category);
        }
    }

    /**
     * Evaluates a car's offer price against a known market average price.
     */
    public static ValuationResult evaluateAgainstAverage(double marketAverage, double offerPrice) {
        double safeMarket = Math.max(1.0, marketAverage);
        double diff = offerPrice - safeMarket;
        double diffPct = (Math.abs(diff) / safeMarket) * 100.0;
        String category = classifyDeviation(diff, diffPct);
        return new ValuationResult(safeMarket, safeMarket, safeMarket, offerPrice, diff, diffPct, category);
    }

    /**
     * Evaluates an offer against a market sample using both segment average and linear regression.
     */
    public static ValuationResult evaluateOffer(Car offer, List<Car> marketSample) {
        double offerPrice = offer.getCena();
        if (marketSample == null || marketSample.isEmpty()) {
            return evaluateAgainstAverage(offerPrice, offerPrice);
        }

        List<Car> segment = new ArrayList<>();
        for (Car c : marketSample) {
            if (offer.getTypNadwozia() != null
                    && offer.getTypNadwozia().equalsIgnoreCase(c.getTypNadwozia())) {
                segment.add(c);
            }
        }
        List<Car> avgPool = segment.size() >= 2 ? segment : marketSample;
        double marketAvg = avgPool.stream().mapToDouble(Car::getCena).average().orElse(offerPrice);

        double regEstimate = predictWithRegression(offer, marketSample, marketAvg);
        double referenceValue = (marketSample.size() >= 5)
                ? 0.5 * marketAvg + 0.5 * regEstimate
                : marketAvg;

        double safeRef = Math.max(1.0, referenceValue);
        double diff = offerPrice - safeRef;
        double diffPct = (Math.abs(diff) / safeRef) * 100.0;
        String category = classifyDeviation(diff, diffPct);

        return new ValuationResult(
                Math.round(marketAvg),
                Math.round(regEstimate),
                Math.round(safeRef),
                offerPrice,
                Math.round(diff),
                diffPct,
                category
        );
    }

    private static String classifyDeviation(double diff, double diffPct) {
        if (diffPct <= 5.0) {
            return CATEGORY_CLOSE_TO_MARKET;
        }
        if (diffPct <= 15.0) {
            return diff >= 0.0 ? CATEGORY_ELEVATED : CATEGORY_BELOW_MARKET;
        }
        return CATEGORY_SIGNIFICANTLY_DEVIATING;
    }

    /**
     * Fits OLS multiple linear regression: price ~ 1 + year + capacity + power.
     * Falls back cleanly to {@code fallbackValue} if the sample is too small or matrix is singular.
     */
    private static double predictWithRegression(Car target, List<Car> sample, double fallbackValue) {
        if (sample.size() < 5) {
            return fallbackValue;
        }

        int p = 4; // intercept, year, capacity, power
        double[][] xtx = new double[p][p];
        double[] xty = new double[p];

        for (Car c : sample) {
            double[] x = {1.0, c.getRokProdukcji(), c.getPojemnoscSilnika() / 1000.0, c.getMoc() / 100.0};
            double y = c.getCena();
            for (int i = 0; i < p; i++) {
                xty[i] += x[i] * y;
                for (int j = 0; j < p; j++) {
                    xtx[i][j] += x[i] * x[j];
                }
            }
        }

        // Light ridge regularization for numerical stability on collinear samples
        for (int i = 1; i < p; i++) {
            xtx[i][i] += 1e-4;
        }

        double[] beta = solveLinearSystem(xtx, xty);
        if (beta == null) {
            return fallbackValue;
        }

        double predicted = beta[0]
                + beta[1] * target.getRokProdukcji()
                + beta[2] * (target.getPojemnoscSilnika() / 1000.0)
                + beta[3] * (target.getMoc() / 100.0);

        if (Double.isNaN(predicted) || Double.isInfinite(predicted) || predicted <= 0.0) {
            return fallbackValue;
        }
        // Guard against extreme extrapolation
        return Math.max(fallbackValue * 0.4, Math.min(fallbackValue * 1.8, predicted));
    }

    private static double[] solveLinearSystem(double[][] a, double[] b) {
        int n = b.length;
        double[][] m = new double[n][n + 1];
        for (int i = 0; i < n; i++) {
            System.arraycopy(a[i], 0, m[i], 0, n);
            m[i][n] = b[i];
        }

        for (int col = 0; col < n; col++) {
            int pivot = col;
            for (int row = col + 1; row < n; row++) {
                if (Math.abs(m[row][col]) > Math.abs(m[pivot][col])) {
                    pivot = row;
                }
            }
            if (Math.abs(m[pivot][col]) < 1e-10) {
                return null;
            }
            double[] tmp = m[col];
            m[col] = m[pivot];
            m[pivot] = tmp;

            double diag = m[col][col];
            for (int j = col; j <= n; j++) {
                m[col][j] /= diag;
            }
            for (int row = 0; row < n; row++) {
                if (row != col) {
                    double factor = m[row][col];
                    for (int j = col; j <= n; j++) {
                        m[row][j] -= factor * m[col][j];
                    }
                }
            }
        }

        double[] solution = new double[n];
        for (int i = 0; i < n; i++) {
            solution[i] = m[i][n];
        }
        return solution;
    }
}
