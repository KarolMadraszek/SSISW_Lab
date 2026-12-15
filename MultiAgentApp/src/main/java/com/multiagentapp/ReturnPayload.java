package com.multiagentapp;

import java.io.Serializable;

/**
 * Serializable ACL payload used for vehicle return requests and responses
 * between {@link BuyerAgent} and {@link SellerAgent}.
 */
public class ReturnPayload implements Serializable {
    private static final long serialVersionUID = 1L;

    private String carId;
    private String buyerName;
    private String sellerName;
    private double paidAmount;
    private boolean accepted;
    private long elapsedMillis;
    private String carStatus;
    private String statusMessage;

    public ReturnPayload() {
    }

    public ReturnPayload(String carId, String buyerName, String sellerName, double paidAmount) {
        this.carId = carId;
        this.buyerName = buyerName;
        this.sellerName = sellerName;
        this.paidAmount = paidAmount;
    }

    public String getCarId() { return carId; }
    public void setCarId(String carId) { this.carId = carId; }

    public String getBuyerName() { return buyerName; }
    public void setBuyerName(String buyerName) { this.buyerName = buyerName; }

    public String getSellerName() { return sellerName; }
    public void setSellerName(String sellerName) { this.sellerName = sellerName; }

    public double getPaidAmount() { return paidAmount; }
    public void setPaidAmount(double paidAmount) { this.paidAmount = paidAmount; }

    public boolean isAccepted() { return accepted; }
    public void setAccepted(boolean accepted) { this.accepted = accepted; }

    public long getElapsedMillis() { return elapsedMillis; }
    public void setElapsedMillis(long elapsedMillis) { this.elapsedMillis = elapsedMillis; }

    public String getCarStatus() { return carStatus; }
    public void setCarStatus(String carStatus) { this.carStatus = carStatus; }

    public String getStatusMessage() { return statusMessage; }
    public void setStatusMessage(String statusMessage) { this.statusMessage = statusMessage; }
}
