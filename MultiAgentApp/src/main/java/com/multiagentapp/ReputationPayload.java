package com.multiagentapp;

import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Serializable ACL message payload used for communication with {@link ReputationAgent}.
 */
public class ReputationPayload implements Serializable {
    private static final long serialVersionUID = 1L;

    public enum Action {
        RATE,
        QUERY_ALL,
        QUERY_SELLER
    }

    private Action action;
    private String buyerName;
    private String sellerName;
    private String carId;
    private int rating;
    private double catalogPrice;
    private double negotiatedPrice;
    private double averageRating;
    private int ratingCount;
    private Map<String, Double> sellerAverages;
    private Map<String, Integer> sellerCounts;
    private String statusMessage;

    public ReputationPayload() {
        this.sellerAverages = new LinkedHashMap<>();
        this.sellerCounts = new LinkedHashMap<>();
    }

    public static ReputationPayload forRate(String buyerName, String sellerName, String carId,
                                            int rating, double catalogPrice, double negotiatedPrice) {
        ReputationPayload payload = new ReputationPayload();
        payload.action = Action.RATE;
        payload.buyerName = buyerName;
        payload.sellerName = sellerName;
        payload.carId = carId;
        payload.rating = rating;
        payload.catalogPrice = catalogPrice;
        payload.negotiatedPrice = negotiatedPrice;
        return payload;
    }

    public static ReputationPayload forQueryAll() {
        ReputationPayload payload = new ReputationPayload();
        payload.action = Action.QUERY_ALL;
        return payload;
    }

    public static ReputationPayload forQuerySeller(String sellerName) {
        ReputationPayload payload = new ReputationPayload();
        payload.action = Action.QUERY_SELLER;
        payload.sellerName = sellerName;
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

    public int getRating() { return rating; }
    public void setRating(int rating) { this.rating = rating; }

    public double getCatalogPrice() { return catalogPrice; }
    public void setCatalogPrice(double catalogPrice) { this.catalogPrice = catalogPrice; }

    public double getNegotiatedPrice() { return negotiatedPrice; }
    public void setNegotiatedPrice(double negotiatedPrice) { this.negotiatedPrice = negotiatedPrice; }

    public double getAverageRating() { return averageRating; }
    public void setAverageRating(double averageRating) { this.averageRating = averageRating; }

    public int getRatingCount() { return ratingCount; }
    public void setRatingCount(int ratingCount) { this.ratingCount = ratingCount; }

    public Map<String, Double> getSellerAverages() { return sellerAverages; }
    public void setSellerAverages(Map<String, Double> sellerAverages) { this.sellerAverages = sellerAverages; }

    public Map<String, Integer> getSellerCounts() { return sellerCounts; }
    public void setSellerCounts(Map<String, Integer> sellerCounts) { this.sellerCounts = sellerCounts; }

    public String getStatusMessage() { return statusMessage; }
    public void setStatusMessage(String statusMessage) { this.statusMessage = statusMessage; }
}
