package com.multiagentapp;

import java.io.Serializable;

public class NegotiationPayload implements Serializable {
    private static final long serialVersionUID = 1L;

    private String carId;
    private String sellerName;
    private String buyerName;
    private double catalogPrice;
    private double offeredPrice;
    private double maxBuyerPrice;
    private int round;
    private int maxRounds;
    private boolean accepted;
    private String statusMessage;

    public NegotiationPayload(String carId, String sellerName, String buyerName,
                              double catalogPrice, double offeredPrice,
                              double maxBuyerPrice, int round, int maxRounds) {
        this.carId = carId;
        this.sellerName = sellerName;
        this.buyerName = buyerName;
        this.catalogPrice = catalogPrice;
        this.offeredPrice = offeredPrice;
        this.maxBuyerPrice = maxBuyerPrice;
        this.round = round;
        this.maxRounds = maxRounds;
    }

    public String getCarId() { return carId; }
    public String getSellerName() { return sellerName; }
    public String getBuyerName() { return buyerName; }
    public double getCatalogPrice() { return catalogPrice; }
    public double getOfferedPrice() { return offeredPrice; }
    public void setOfferedPrice(double offeredPrice) { this.offeredPrice = offeredPrice; }
    public double getMaxBuyerPrice() { return maxBuyerPrice; }
    public int getRound() { return round; }
    public void setRound(int round) { this.round = round; }
    public int getMaxRounds() { return maxRounds; }
    public boolean isAccepted() { return accepted; }
    public void setAccepted(boolean accepted) { this.accepted = accepted; }
    public String getStatusMessage() { return statusMessage; }
    public void setStatusMessage(String statusMessage) { this.statusMessage = statusMessage; }
}
