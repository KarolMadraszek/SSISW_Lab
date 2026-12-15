package com.multiagentapp;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Serializable ACL payload for reporting vehicle sales and querying market trend reports
 * from {@link TrendAgent}.
 */
public class TrendPayload implements Serializable {
    private static final long serialVersionUID = 1L;

    public enum Action {
        RECORD_SALE,
        QUERY_REPORT
    }

    private Action action;
    private String buyerName;
    private String sellerName;
    private String carId;
    private String marka;
    private String model;
    private String typNadwozia;
    private String typSilnika;
    private int rokProdukcji;
    private double cenaKatalogowa;
    private double cenaWynegocjowana;
    private double kosztDodatkowy;
    private double totalCost;
    private String periodLabel;
    private long timestampMillis;

    public TrendPayload() {
        this.timestampMillis = System.currentTimeMillis();
    }

    public static TrendPayload forSale(String buyerName, String sellerName, Car car,
                                        double negotiatedPrice, double totalCost, String periodLabel) {
        TrendPayload payload = new TrendPayload();
        payload.action = Action.RECORD_SALE;
        payload.buyerName = buyerName;
        payload.sellerName = sellerName;
        payload.carId = car.getId();
        payload.marka = car.getMarka();
        payload.model = car.getModel();
        payload.typNadwozia = car.getTypNadwozia();
        payload.typSilnika = car.getTypSilnika();
        payload.rokProdukcji = car.getRokProdukcji();
        payload.cenaKatalogowa = car.getCena();
        payload.cenaWynegocjowana = negotiatedPrice;
        payload.kosztDodatkowy = car.getKosztDodatkowy();
        payload.totalCost = totalCost;
        payload.periodLabel = periodLabel;
        payload.timestampMillis = System.currentTimeMillis();
        return payload;
    }

    public static TrendPayload forQueryReport() {
        TrendPayload payload = new TrendPayload();
        payload.action = Action.QUERY_REPORT;
        return payload;
    }

    public Action getAction() { return action; }
    public void setAction(Action action) { this.action = action; }

    public String getBuyerName() { return buyerName; }
    public void setBuyerName(String buyerName) { this.buyerName = buyerName; }

    public String getSellerName() { return sellerName; }
    public void setSellerName(String sellerName) { this.sellerName = sellerName; }

    public String getCarId() { return carId; }
    public void setCarId(String carId) { this.carId = carId; }

    public String getMarka() { return marka; }
    public void setMarka(String marka) { this.marka = marka; }

    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }

    public String getTypNadwozia() { return typNadwozia; }
    public void setTypNadwozia(String typNadwozia) { this.typNadwozia = typNadwozia; }

    public String getTypSilnika() { return typSilnika; }
    public void setTypSilnika(String typSilnika) { this.typSilnika = typSilnika; }

    public int getRokProdukcji() { return rokProdukcji; }
    public void setRokProdukcji(int rokProdukcji) { this.rokProdukcji = rokProdukcji; }

    public double getCenaKatalogowa() { return cenaKatalogowa; }
    public void setCenaKatalogowa(double cenaKatalogowa) { this.cenaKatalogowa = cenaKatalogowa; }

    public double getCenaWynegocjowana() { return cenaWynegocjowana; }
    public void setCenaWynegocjowana(double cenaWynegocjowana) { this.cenaWynegocjowana = cenaWynegocjowana; }

    public double getKosztDodatkowy() { return kosztDodatkowy; }
    public void setKosztDodatkowy(double kosztDodatkowy) { this.kosztDodatkowy = kosztDodatkowy; }

    public double getTotalCost() { return totalCost; }
    public void setTotalCost(double totalCost) { this.totalCost = totalCost; }

    public String getPeriodLabel() { return periodLabel; }
    public void setPeriodLabel(String periodLabel) { this.periodLabel = periodLabel; }

    public long getTimestampMillis() { return timestampMillis; }
    public void setTimestampMillis(long timestampMillis) { this.timestampMillis = timestampMillis; }

    /**
     * Aggregated market analysis and price trend report returned by {@link TrendAgent}.
     */
    public static class MarketTrendReport implements Serializable {
        private static final long serialVersionUID = 1L;

        private int totalTransactions;
        private String mostPopularBodyType;
        private int mostPopularBodyCount;
        private String mostPopularModel;
        private int mostPopularModelCount;
        private String mostPopularEngineType;
        private int mostPopularEngineCount;
        private double overallAveragePrice;
        private Map<String, Double> averagePriceByBodyType = new LinkedHashMap<>();
        private Map<String, Map<String, Double>> periodPricesByBodyType = new LinkedHashMap<>();
        private List<String> trendMessages = new ArrayList<>();
        private String formattedReport;

        public int getTotalTransactions() { return totalTransactions; }
        public void setTotalTransactions(int totalTransactions) { this.totalTransactions = totalTransactions; }

        public String getMostPopularBodyType() { return mostPopularBodyType; }
        public void setMostPopularBodyType(String mostPopularBodyType) { this.mostPopularBodyType = mostPopularBodyType; }

        public int getMostPopularBodyCount() { return mostPopularBodyCount; }
        public void setMostPopularBodyCount(int mostPopularBodyCount) { this.mostPopularBodyCount = mostPopularBodyCount; }

        public String getMostPopularModel() { return mostPopularModel; }
        public void setMostPopularModel(String mostPopularModel) { this.mostPopularModel = mostPopularModel; }

        public int getMostPopularModelCount() { return mostPopularModelCount; }
        public void setMostPopularModelCount(int mostPopularModelCount) { this.mostPopularModelCount = mostPopularModelCount; }

        public String getMostPopularEngineType() { return mostPopularEngineType; }
        public void setMostPopularEngineType(String mostPopularEngineType) { this.mostPopularEngineType = mostPopularEngineType; }

        public int getMostPopularEngineCount() { return mostPopularEngineCount; }
        public void setMostPopularEngineCount(int mostPopularEngineCount) { this.mostPopularEngineCount = mostPopularEngineCount; }

        public double getOverallAveragePrice() { return overallAveragePrice; }
        public void setOverallAveragePrice(double overallAveragePrice) { this.overallAveragePrice = overallAveragePrice; }

        public Map<String, Double> getAveragePriceByBodyType() { return averagePriceByBodyType; }
        public void setAveragePriceByBodyType(Map<String, Double> averagePriceByBodyType) {
            this.averagePriceByBodyType = averagePriceByBodyType;
        }

        public Map<String, Map<String, Double>> getPeriodPricesByBodyType() { return periodPricesByBodyType; }
        public void setPeriodPricesByBodyType(Map<String, Map<String, Double>> periodPricesByBodyType) {
            this.periodPricesByBodyType = periodPricesByBodyType;
        }

        public List<String> getTrendMessages() { return trendMessages; }
        public void setTrendMessages(List<String> trendMessages) { this.trendMessages = trendMessages; }

        public String getFormattedReport() { return formattedReport; }
        public void setFormattedReport(String formattedReport) { this.formattedReport = formattedReport; }
    }
}
