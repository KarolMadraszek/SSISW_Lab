package com.multiagentapp;

import jade.core.AID;
import jade.core.Agent;
import jade.lang.acl.ACLMessage;
import jade.lang.acl.MessageTemplate;

import java.util.*;

/**
 * Coordinates Lab 11 capabilities for {@link BuyerAgent}:
 * multi-criteria offer ranking (MCDA), market valuation checks, and ACL car return execution.
 */
public final class McdaRankingHelper {

    private McdaRankingHelper() {
    }

    /**
     * Reorders TOP recommendations from {@link AdvisorAgent} using MCDA + seller reputation
     * and logs market valuation for the highest-ranked recommendation.
     */
    public static void rankRecommendationsWithMcda(Agent buyer, Queue<Car> recommendedQueue, String preferredEngine) {
        if (recommendedQueue == null || recommendedQueue.isEmpty()) {
            return;
        }
        List<Car> snapshot = new ArrayList<>(recommendedQueue);
        Map<String, Double> reputations = ReputationAndTrendHelper.fetchSellerReputations(buyer);
        List<MultiCriteriaDecisionAnalyzer.McdaScoredCar> ranked =
                MultiCriteriaDecisionAnalyzer.rankOffers(snapshot, preferredEngine, reputations);

        recommendedQueue.clear();
        for (MultiCriteriaDecisionAnalyzer.McdaScoredCar item : ranked) {
            recommendedQueue.add(item.getCar());
        }

        if (!ranked.isEmpty()) {
            MultiCriteriaDecisionAnalyzer.McdaScoredCar best = ranked.get(0);
            VehicleValuationService.ValuationResult val =
                    VehicleValuationService.evaluateOffer(best.getCar(), snapshot);
            synchronized (System.out) {
                System.out.printf(Locale.US,
                        "[%s] MCDA TOP 3 -> Najlepszy wybór: %s (Score MCDA: %.3f | Decyzja z rep.: %.3f | Spalanie est.: %.2f L/100km) | %s%n",
                        buyer.getLocalName(), best.getCar().getId(), best.getMcdaScore(),
                        best.getFinalDecisionScore(), best.getEstimatedFuelConsumption(),
                        val.getCategory());
            }
        }
    }

    /**
     * Selects the best affordable CFP offer using Lab 11 MCDA weights and Lab 10 seller reputation,
     * and evaluates its price against market value.
     */
    public static Car selectBestOfferWithMcda(Agent buyer, List<Car> affordableOffers,
                                              String preferredEngine, Map<String, Double> reputations) {
        if (affordableOffers == null || affordableOffers.isEmpty()) {
            return null;
        }

        List<MultiCriteriaDecisionAnalyzer.McdaScoredCar> ranked =
                MultiCriteriaDecisionAnalyzer.rankOffers(affordableOffers, preferredEngine, reputations);
        MultiCriteriaDecisionAnalyzer.McdaScoredCar winner = ranked.get(0);
        Car chosen = winner.getCar();

        VehicleValuationService.ValuationResult valuation =
                VehicleValuationService.evaluateOffer(chosen, affordableOffers);

        synchronized (System.out) {
            System.out.printf(Locale.US,
                    "[%s] MCDA wybór z %d ofert -> %s (%s %s, %s) | MCDA: %.3f (C=%.2f R=%.2f K=%.2f S=%.2f P=%.2f Sp=%.2f [%.2f L/100km]) | Rep.: %.2f | Wynik końcowy: %.3f%n",
                    buyer.getLocalName(), affordableOffers.size(), chosen.getId(),
                    chosen.getMarka(), chosen.getModel(), chosen.getSprzedawca(),
                    winner.getMcdaScore(),
                    winner.getPriceScore(), winner.getYearScore(), winner.getTotalCostScore(),
                    winner.getEngineScore(), winner.getCapacityScore(), winner.getFuelScore(),
                    winner.getEstimatedFuelConsumption(), winner.getSellerReputation(),
                    winner.getFinalDecisionScore());
            System.out.println("[" + buyer.getLocalName() + "] " + valuation.formatSummary(chosen));
        }

        return chosen;
    }

    /**
     * Sends an ACL vehicle return request to the seller and returns the seller's structured response.
     */
    public static ReturnPayload sendReturnRequest(Agent buyer, AID seller, Car car, double paidTotalCost) {
        try {
            String convId = "return-" + UUID.randomUUID();
            ReturnPayload payload = new ReturnPayload(
                    car.getId(), buyer.getLocalName(), seller.getLocalName(), paidTotalCost);

            ACLMessage msg = new ACLMessage(ACLMessage.REQUEST);
            msg.addReceiver(seller);
            msg.setProtocol(ReturnManager.RETURN_PROTOCOL);
            msg.setConversationId(convId);
            msg.setContentObject(payload);
            buyer.send(msg);

            MessageTemplate mt = MessageTemplate.and(
                    MessageTemplate.MatchConversationId(convId),
                    MessageTemplate.MatchSender(seller)
            );
            ACLMessage reply = buyer.blockingReceive(mt, 3000);
            if (reply != null && reply.getContentObject() instanceof ReturnPayload replyPayload) {
                return replyPayload;
            }
        } catch (Exception e) {
            System.err.println("[" + buyer.getLocalName() + "] Błąd wysyłania żądania zwrotu: " + e.getMessage());
        }
        return null;
    }

    /**
     * Evaluates whether the buyer should perform a return within the 5-second window
     * (e.g., first elevated-price purchase or demonstration return for BuyerAgent01)
     * and updates transaction history in Elasticsearch when returned.
     */
    public static boolean handleOptionalReturn(Agent buyer, AID seller, Car car, double negotiatedPrice,
                                               double finalTotalCost, List<Car> marketSnapshot,
                                               String txDocId, boolean alreadyAttemptedReturn) {
        if (alreadyAttemptedReturn) {
            return false;
        }

        VehicleValuationService.ValuationResult val =
                VehicleValuationService.evaluateOffer(car, marketSnapshot);
        boolean overMarket = VehicleValuationService.CATEGORY_ELEVATED.equals(val.getCategory())
                || VehicleValuationService.CATEGORY_SIGNIFICANTLY_DEVIATING.equals(val.getCategory());
        boolean demoBuyer = "BuyerAgent01".equals(buyer.getLocalName());

        if (!overMarket && !demoBuyer) {
            return false;
        }

        try {
            // Simulate brief post-purchase inspection within the 5-second return window
            Thread.sleep(600);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }

        synchronized (System.out) {
            System.out.println(">>> [" + buyer.getLocalName() + "] Zgłaszam zwrot samochodu "
                    + car.getId() + " do " + seller.getLocalName() + " (" + val.getCategory() + ")...");
        }

        ReturnPayload response = sendReturnRequest(buyer, seller, car, finalTotalCost);
        if (response != null && response.isAccepted()) {
            Map<String, Object> txUpdate = new HashMap<>();
            txUpdate.put("buyer", buyer.getLocalName());
            txUpdate.put("seller", seller.getLocalName());
            txUpdate.put("carId", car.getId());
            txUpdate.put("marka", car.getMarka());
            txUpdate.put("model", car.getModel());
            txUpdate.put("cenaWynegocjowana", negotiatedPrice);
            txUpdate.put("totalCost", finalTotalCost);
            txUpdate.put("status", "RETURNED");
            txUpdate.put("carStatus", response.getCarStatus());
            txUpdate.put("returnElapsedMillis", response.getElapsedMillis());
            txUpdate.put("timestamp", new Date());
            DataService.sendToElastic("transactions", txDocId, txUpdate);

            synchronized (System.out) {
                System.out.println("<<< [" + buyer.getLocalName() + "] Zwrot zaakceptowany dla "
                        + car.getId() + " | Odzyskano: " + Math.round(finalTotalCost)
                        + " PLN | Status samochodu: " + response.getCarStatus());
            }
            return true;
        }

        if (response != null) {
            synchronized (System.out) {
                System.out.println("--- [" + buyer.getLocalName() + "] Zwrot odrzucony dla "
                        + car.getId() + ": " + response.getStatusMessage());
            }
        }
        return false;
    }
}
