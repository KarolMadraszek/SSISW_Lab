package com.multiagentapp;

import jade.core.Agent;
import jade.core.behaviours.CyclicBehaviour;
import jade.domain.DFService;
import jade.domain.FIPAAgentManagement.DFAgentDescription;
import jade.domain.FIPAAgentManagement.ServiceDescription;
import jade.lang.acl.ACLMessage;

import java.util.*;

/**
 * JADE agent managing seller reputation scores (1-5 scale) and providing
 * aggregated seller averages over ACL.
 */
public class ReputationAgent extends Agent {

    public static final String SERVICE_TYPE = "car-reputation";
    public static final int MIN_RATING = 1;
    public static final int MAX_RATING = 5;

    private final Map<String, List<RatingRecord>> sellerRatings = new LinkedHashMap<>();

    private static class RatingRecord {
        final String buyerName;
        final String sellerName;
        final String carId;
        final int rating;
        final long timestamp;

        RatingRecord(String buyerName, String sellerName, String carId, int rating, long timestamp) {
            this.buyerName = buyerName;
            this.sellerName = sellerName;
            this.carId = carId;
            this.rating = rating;
            this.timestamp = timestamp;
        }
    }

    @Override
    protected void setup() {
        System.out.println("[" + getLocalName() + "] Agent reputacji uruchomiony.");

        DFAgentDescription dfd = new DFAgentDescription();
        dfd.setName(getAID());
        ServiceDescription sd = new ServiceDescription();
        sd.setType(SERVICE_TYPE);
        sd.setName("JADE-car-reputation");
        dfd.addServices(sd);

        try {
            DFService.register(this, dfd);
        } catch (Exception e) {
            e.printStackTrace();
        }

        addBehaviour(new CyclicBehaviour() {
            @Override
            public void action() {
                ACLMessage msg = receive();
                if (msg == null) {
                    block();
                    return;
                }

                if (msg.getPerformative() == ACLMessage.REQUEST
                        || msg.getPerformative() == ACLMessage.INFORM
                        || msg.getPerformative() == ACLMessage.QUERY_REF) {
                    handleMessage(msg);
                }
            }
        });
    }

    private void handleMessage(ACLMessage msg) {
        try {
            Object obj = msg.getContentObject();
            if (!(obj instanceof ReputationPayload req) || req.getAction() == null) {
                sendFailure(msg, "Niepoprawny format komunikatu reputacji.");
                return;
            }

            switch (req.getAction()) {
                case RATE -> handleRate(msg, req);
                case QUERY_ALL -> handleQueryAll(msg);
                case QUERY_SELLER -> handleQuerySeller(msg, req);
            }
        } catch (Exception e) {
            e.printStackTrace();
            sendFailure(msg, "Błąd przetwarzania reputacji: " + e.getMessage());
        }
    }

    private void handleRate(ACLMessage msg, ReputationPayload req) throws Exception {
        String seller = req.getSellerName();
        String buyer = (req.getBuyerName() != null && !req.getBuyerName().isBlank())
                ? req.getBuyerName()
                : msg.getSender().getLocalName();
        int rating = req.getRating();

        if (seller == null || seller.isBlank()) {
            sendFailure(msg, "Brak nazwy sprzedającego.");
            return;
        }
        if (rating < MIN_RATING || rating > MAX_RATING) {
            sendFailure(msg, "Ocena musi mieścić się w zakresie 1-5 (otrzymano: " + rating + ").");
            return;
        }

        List<RatingRecord> records = sellerRatings.computeIfAbsent(seller, k -> new ArrayList<>());
        records.add(new RatingRecord(buyer, seller, req.getCarId(), rating, System.currentTimeMillis()));

        double avg = calculateAverage(records);
        int count = records.size();

        synchronized (System.out) {
            System.out.printf(Locale.US,
                    "[%s] Ocena: %s -> %s -> %d/5 (auto: %s) | Średnia: %.2f (ocen: %d)%n",
                    getLocalName(), buyer, seller, rating,
                    req.getCarId() != null ? req.getCarId() : "-", avg, count);
        }

        Map<String, Object> elasticDoc = new LinkedHashMap<>();
        elasticDoc.put("buyer", buyer);
        elasticDoc.put("seller", seller);
        elasticDoc.put("carId", req.getCarId());
        elasticDoc.put("rating", rating);
        elasticDoc.put("averageRating", avg);
        elasticDoc.put("ratingCount", count);
        elasticDoc.put("timestamp", new Date());
        DataService.sendToElastic("reputations", UUID.randomUUID().toString(), elasticDoc);

        ReputationPayload responsePayload = ReputationPayload.forQuerySeller(seller);
        responsePayload.setBuyerName(buyer);
        responsePayload.setCarId(req.getCarId());
        responsePayload.setRating(rating);
        responsePayload.setAverageRating(avg);
        responsePayload.setRatingCount(count);
        responsePayload.setStatusMessage(String.format(Locale.US,
                "Zapisano ocenę %d/5. Nowa średnia dla %s: %.2f", rating, seller, avg));

        ACLMessage reply = msg.createReply();
        reply.setPerformative(ACLMessage.INFORM);
        reply.setContentObject(responsePayload);
        send(reply);
    }

    private void handleQueryAll(ACLMessage msg) throws Exception {
        ReputationPayload responsePayload = ReputationPayload.forQueryAll();
        Map<String, Double> averages = new LinkedHashMap<>();
        Map<String, Integer> counts = new LinkedHashMap<>();

        for (Map.Entry<String, List<RatingRecord>> entry : sellerRatings.entrySet()) {
            averages.put(entry.getKey(), calculateAverage(entry.getValue()));
            counts.put(entry.getKey(), entry.getValue().size());
        }

        responsePayload.setSellerAverages(averages);
        responsePayload.setSellerCounts(counts);
        responsePayload.setStatusMessage("Pobrano reputację dla " + averages.size() + " sprzedawców.");

        ACLMessage reply = msg.createReply();
        reply.setPerformative(ACLMessage.INFORM);
        reply.setContentObject(responsePayload);
        send(reply);
    }

    private void handleQuerySeller(ACLMessage msg, ReputationPayload req) throws Exception {
        String seller = req.getSellerName();
        List<RatingRecord> records = sellerRatings.getOrDefault(seller, Collections.emptyList());
        double avg = calculateAverage(records);

        ReputationPayload responsePayload = ReputationPayload.forQuerySeller(seller);
        responsePayload.setAverageRating(avg);
        responsePayload.setRatingCount(records.size());
        responsePayload.setStatusMessage(records.isEmpty()
                ? "Brak ocen dla sprzedawcy " + seller
                : String.format(Locale.US, "Średnia reputacja %s: %.2f (%d ocen)", seller, avg, records.size()));

        ACLMessage reply = msg.createReply();
        reply.setPerformative(ACLMessage.INFORM);
        reply.setContentObject(responsePayload);
        send(reply);
    }

    private double calculateAverage(List<RatingRecord> records) {
        if (records == null || records.isEmpty()) {
            return 0.0;
        }
        double sum = 0.0;
        for (RatingRecord r : records) {
            sum += r.rating;
        }
        return Math.round((sum / records.size()) * 100.0) / 100.0;
    }

    private void sendFailure(ACLMessage msg, String reason) {
        ACLMessage fail = msg.createReply();
        fail.setPerformative(ACLMessage.FAILURE);
        fail.setContent(reason);
        send(fail);
    }

    @Override
    protected void takeDown() {
        try {
            DFService.deregister(this);
        } catch (Exception e) {
            e.printStackTrace();
        }
        if (!sellerRatings.isEmpty()) {
            StringBuilder sb = new StringBuilder("\n========== [" + getLocalName() + "] PODSUMOWANIE REPUTACJI ==========");
            sellerRatings.entrySet().stream()
                    .sorted((a, b) -> Double.compare(calculateAverage(b.getValue()), calculateAverage(a.getValue())))
                    .forEach(entry -> sb.append(String.format(Locale.US, "\n%s -> średnia: %.2f (ocen: %d)",
                            entry.getKey(), calculateAverage(entry.getValue()), entry.getValue().size())));
            sb.append("\n==========================================================");
            synchronized (System.out) {
                System.out.println(sb);
            }
        }
        System.out.println("[" + getLocalName() + "] Agent reputacji zakończył działanie.");
    }
}
