package com.multiagentapp;

import jade.core.Agent;
import jade.lang.acl.ACLMessage;

import java.util.*;

/**
 * Manages sold-vehicle history and time-bounded return requests (5-second window)
 * on behalf of {@link SellerAgent}.
 */
public class ReturnManager {

    public static final String RETURN_PROTOCOL = "car-return";
    public static final long RETURN_WINDOW_MS = 5000L;

    private final Map<String, SoldRecord> soldRecords = new HashMap<>();

    private static class SoldRecord {
        final Car car;
        final String buyerName;
        final long soldAtMillis;
        boolean returned;

        SoldRecord(Car car, String buyerName, long soldAtMillis) {
            this.car = car;
            this.buyerName = buyerName;
            this.soldAtMillis = soldAtMillis;
            this.returned = false;
        }
    }

    /**
     * Records a completed sale so subsequent return requests can verify ownership and elapsed time.
     */
    public synchronized void recordSale(Car car, String buyerName) {
        if (car == null || car.getId() == null) {
            return;
        }
        soldRecords.put(car.getId(), new SoldRecord(car, buyerName, System.currentTimeMillis()));
    }

    /**
     * Handles an incoming {@link #RETURN_PROTOCOL} ACL message for the seller.
     */
    public void handleReturnMessage(Agent seller, ACLMessage msg, List<Car> inventory, Map<String, ?> reservations) {
        try {
            Object obj = msg.getContentObject();
            if (!(obj instanceof ReturnPayload req) || req.getCarId() == null) {
                sendRefuse(seller, msg, reqSafe(msg), 0L, "SOLD", "Niepoprawne żądanie zwrotu.");
                return;
            }

            String carId = req.getCarId();
            String buyer = (req.getBuyerName() != null && !req.getBuyerName().isBlank())
                    ? req.getBuyerName()
                    : msg.getSender().getLocalName();

            SoldRecord record;
            synchronized (this) {
                record = soldRecords.get(carId);
            }

            if (record == null || record.returned || !record.buyerName.equals(buyer)) {
                sendRefuse(seller, msg, req, 0L, "UNKNOWN",
                        "ZWROT ODRZUCONY: brak aktywnego zakupu auta " + carId + " dla " + buyer + ".");
                return;
            }

            long elapsed = System.currentTimeMillis() - record.soldAtMillis;
            if (elapsed > RETURN_WINDOW_MS) {
                synchronized (System.out) {
                    System.out.println("[" + seller.getLocalName() + "] ZWROT ODRZUCONY: " + carId
                            + " od " + buyer + " (czas: " + elapsed + " ms > " + RETURN_WINDOW_MS + " ms).");
                }
                sendRefuse(seller, msg, req, elapsed, "SOLD",
                        "ZWROT ODRZUCONY: przekroczono limit 5 sekund (" + elapsed + " ms).");
                return;
            }

            synchronized (inventory) {
                if (reservations != null) {
                    reservations.remove(carId);
                }
                boolean alreadyInInventory = inventory.stream().anyMatch(c -> carId.equals(c.getId()));
                if (!alreadyInInventory) {
                    inventory.add(record.car);
                }
            }
            synchronized (this) {
                record.returned = true;
            }

            DataService.sendToElastic("cars", carId, record.car);

            Map<String, Object> returnDoc = new LinkedHashMap<>();
            returnDoc.put("carId", carId);
            returnDoc.put("buyer", buyer);
            returnDoc.put("seller", seller.getLocalName());
            returnDoc.put("refundAmount", req.getPaidAmount());
            returnDoc.put("elapsedMillis", elapsed);
            returnDoc.put("carStatus", "AVAILABLE");
            returnDoc.put("status", "RETURNED");
            returnDoc.put("timestamp", new Date());
            DataService.sendToElastic("returns", UUID.randomUUID().toString(), returnDoc);

            synchronized (System.out) {
                System.out.println("<<< [" + seller.getLocalName() + "] ZWROT ZAAKCEPTOWANY: " + carId
                        + " od " + buyer + " (czas: " + elapsed + " ms <= " + RETURN_WINDOW_MS + " ms)"
                        + " | Status auta: AVAILABLE | Zwrot środków: " + Math.round(req.getPaidAmount()) + " PLN");
            }

            ReturnPayload replyPayload = new ReturnPayload(carId, buyer, seller.getLocalName(), req.getPaidAmount());
            replyPayload.setAccepted(true);
            replyPayload.setElapsedMillis(elapsed);
            replyPayload.setCarStatus("AVAILABLE");
            replyPayload.setStatusMessage("ZWROT ZAAKCEPTOWANY: samochód wrócił do oferty ze statusem AVAILABLE.");

            ACLMessage reply = msg.createReply();
            reply.setPerformative(ACLMessage.INFORM);
            reply.setProtocol(RETURN_PROTOCOL);
            reply.setContentObject(replyPayload);
            seller.send(reply);

        } catch (Exception e) {
            e.printStackTrace();
            try {
                sendRefuse(seller, msg, reqSafe(msg), 0L, "SOLD", "Błąd obsługi zwrotu: " + e.getMessage());
            } catch (Exception ignored) {
            }
        }
    }

    private ReturnPayload reqSafe(ACLMessage msg) {
        return new ReturnPayload("", msg.getSender().getLocalName(), "", 0.0);
    }

    private void sendRefuse(Agent seller, ACLMessage msg, ReturnPayload req, long elapsed,
                            String carStatus, String reason) throws Exception {
        ReturnPayload replyPayload = new ReturnPayload(req.getCarId(), req.getBuyerName(), req.getSellerName(), req.getPaidAmount());
        replyPayload.setAccepted(false);
        replyPayload.setElapsedMillis(elapsed);
        replyPayload.setCarStatus(carStatus);
        replyPayload.setStatusMessage(reason);

        ACLMessage refuse = msg.createReply();
        refuse.setPerformative(ACLMessage.REFUSE);
        refuse.setProtocol(RETURN_PROTOCOL);
        refuse.setContentObject(replyPayload);
        seller.send(refuse);
    }
}
