package com.multiagentapp;

import java.util.*;

/**
 * Multi-Criteria Decision Analysis (MCDA) using normalized weighted sum across the 6 criteria
 * defined in Lab 11:
 * Cena (30%), Rok produkcji (20%), Koszt całkowity (15%), Typ silnika (10%), Pojemność (10%), Spalanie (15%).
 */
public final class MultiCriteriaDecisionAnalyzer {

    public static final double WEIGHT_PRICE = 0.30;
    public static final double WEIGHT_YEAR = 0.20;
    public static final double WEIGHT_TOTAL_COST = 0.15;
    public static final double WEIGHT_ENGINE_TYPE = 0.10;
    public static final double WEIGHT_CAPACITY = 0.10;
    public static final double WEIGHT_FUEL_CONSUMPTION = 0.15;

    private MultiCriteriaDecisionAnalyzer() {
    }

    public static class McdaScoredCar {
        private final Car car;
        private final double mcdaScore;
        private final double finalDecisionScore;
        private final double estimatedFuelConsumption;
        private final double sellerReputation;
        private final double priceScore;
        private final double yearScore;
        private final double totalCostScore;
        private final double engineScore;
        private final double capacityScore;
        private final double fuelScore;

        public McdaScoredCar(Car car, double mcdaScore, double finalDecisionScore,
                             double estimatedFuelConsumption, double sellerReputation,
                             double priceScore, double yearScore, double totalCostScore,
                             double engineScore, double capacityScore, double fuelScore) {
            this.car = car;
            this.mcdaScore = mcdaScore;
            this.finalDecisionScore = finalDecisionScore;
            this.estimatedFuelConsumption = estimatedFuelConsumption;
            this.sellerReputation = sellerReputation;
            this.priceScore = priceScore;
            this.yearScore = yearScore;
            this.totalCostScore = totalCostScore;
            this.engineScore = engineScore;
            this.capacityScore = capacityScore;
            this.fuelScore = fuelScore;
        }

        public Car getCar() { return car; }
        public double getMcdaScore() { return mcdaScore; }
        public double getFinalDecisionScore() { return finalDecisionScore; }
        public double getEstimatedFuelConsumption() { return estimatedFuelConsumption; }
        public double getSellerReputation() { return sellerReputation; }
        public double getPriceScore() { return priceScore; }
        public double getYearScore() { return yearScore; }
        public double getTotalCostScore() { return totalCostScore; }
        public double getEngineScore() { return engineScore; }
        public double getCapacityScore() { return capacityScore; }
        public double getFuelScore() { return fuelScore; }
    }

    /**
     * Estimates fuel consumption (L/100km) deterministically from engine type, capacity, power, and body type.
     */
    public static double estimateFuelConsumption(Car car) {
        String engine = car.getTypSilnika() != null ? car.getTypSilnika().toLowerCase(Locale.ROOT) : "benzyna";
        double base;
        if (engine.contains("elektrycz")) {
            base = 1.5;
        } else if (engine.contains("hybryd")) {
            base = 4.5;
        } else if (engine.contains("olej") || engine.contains("diesel")) {
            base = 4.9;
        } else if (engine.contains("lpg") || engine.contains("gaz")) {
            base = 7.8;
        } else {
            base = 6.2;
        }

        double capacityAdj = Math.max(-0.5, (car.getPojemnoscSilnika() - 1000) / 1000.0 * 1.4);
        double powerAdj = Math.max(-0.3, (car.getMoc() - 100) / 100.0 * 0.6);
        String body = car.getTypNadwozia() != null ? car.getTypNadwozia().toLowerCase(Locale.ROOT) : "";
        double bodyAdj = body.contains("suv") ? 0.7 : (body.contains("kombi") ? 0.3 : 0.0);

        double estimated = base + capacityAdj + powerAdj + bodyAdj;
        return Math.round(Math.max(1.5, Math.min(18.0, estimated)) * 100.0) / 100.0;
    }

    /**
     * Ranks candidate offers using weighted MCDA criteria and optional seller reputation scores.
     */
    public static List<McdaScoredCar> rankOffers(List<Car> candidates, String preferredEngine,
                                                 Map<String, Double> sellerReputations) {
        if (candidates == null || candidates.isEmpty()) {
            return Collections.emptyList();
        }

        double minPrice = Double.MAX_VALUE, maxPrice = Double.MIN_VALUE;
        double minTotal = Double.MAX_VALUE, maxTotal = Double.MIN_VALUE;
        double minYear = Double.MAX_VALUE, maxYear = Double.MIN_VALUE;
        double minCap = Double.MAX_VALUE, maxCap = Double.MIN_VALUE;
        double minFuel = Double.MAX_VALUE, maxFuel = Double.MIN_VALUE;

        double[] fuels = new double[candidates.size()];
        for (int i = 0; i < candidates.size(); i++) {
            Car c = candidates.get(i);
            double total = c.getCena() + c.getKosztDodatkowy();
            double fuel = estimateFuelConsumption(c);
            fuels[i] = fuel;

            minPrice = Math.min(minPrice, c.getCena());
            maxPrice = Math.max(maxPrice, c.getCena());
            minTotal = Math.min(minTotal, total);
            maxTotal = Math.max(maxTotal, total);
            minYear = Math.min(minYear, c.getRokProdukcji());
            maxYear = Math.max(maxYear, c.getRokProdukcji());
            minCap = Math.min(minCap, c.getPojemnoscSilnika());
            maxCap = Math.max(maxCap, c.getPojemnoscSilnika());
            minFuel = Math.min(minFuel, fuel);
            maxFuel = Math.max(maxFuel, fuel);
        }

        List<McdaScoredCar> scored = new ArrayList<>(candidates.size());
        for (int i = 0; i < candidates.size(); i++) {
            Car c = candidates.get(i);
            double total = c.getCena() + c.getKosztDodatkowy();
            double fuel = fuels[i];

            double sPrice = normalizeCost(c.getCena(), minPrice, maxPrice);
            double sYear = normalizeBenefit(c.getRokProdukcji(), minYear, maxYear);
            double sTotal = normalizeCost(total, minTotal, maxTotal);
            double sEngine = scoreEngineType(c.getTypSilnika(), preferredEngine);
            double sCap = normalizeBenefit(c.getPojemnoscSilnika(), minCap, maxCap);
            double sFuel = normalizeCost(fuel, minFuel, maxFuel);

            double mcdaScore = WEIGHT_PRICE * sPrice
                    + WEIGHT_YEAR * sYear
                    + WEIGHT_TOTAL_COST * sTotal
                    + WEIGHT_ENGINE_TYPE * sEngine
                    + WEIGHT_CAPACITY * sCap
                    + WEIGHT_FUEL_CONSUMPTION * sFuel;

            double rep = (sellerReputations != null && c.getSprzedawca() != null)
                    ? sellerReputations.getOrDefault(c.getSprzedawca(), 3.0)
                    : 3.0;
            // Combine MCDA score with seller reputation bonus (+/- 10% relative adjustment for 1..5 vs neutral 3.0)
            double finalScore = mcdaScore * (1.0 + (rep - 3.0) * 0.05);

            scored.add(new McdaScoredCar(
                    c, mcdaScore, finalScore, fuel, rep,
                    sPrice, sYear, sTotal, sEngine, sCap, sFuel
            ));
        }

        scored.sort((a, b) -> {
            int cmp = Double.compare(b.finalDecisionScore, a.finalDecisionScore);
            if (cmp != 0) return cmp;
            double costA = a.car.getCena() + a.car.getKosztDodatkowy();
            double costB = b.car.getCena() + b.car.getKosztDodatkowy();
            return Double.compare(costA, costB);
        });
        return scored;
    }

    private static double normalizeCost(double val, double min, double max) {
        if (Double.compare(max, min) == 0) return 1.0;
        return (max - val) / (max - min);
    }

    private static double normalizeBenefit(double val, double min, double max) {
        if (Double.compare(max, min) == 0) return 1.0;
        return (val - min) / (max - min);
    }

    private static double scoreEngineType(String carEngine, String preferredEngine) {
        if (carEngine == null || carEngine.isBlank()) return 0.4;
        String normCar = carEngine.trim().toLowerCase(Locale.ROOT);
        if (preferredEngine != null && !preferredEngine.isBlank()
                && normCar.equalsIgnoreCase(preferredEngine.trim())) {
            return 1.0;
        }
        if (normCar.contains("hybryd") || normCar.contains("elektrycz")) {
            return 0.85;
        }
        if (normCar.contains("benzyna")) {
            return 0.7;
        }
        return 0.5;
    }
}
