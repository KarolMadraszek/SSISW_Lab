package com.multiagentapp;

import jade.core.AID;
import jade.core.Agent;
import jade.domain.DFService;
import jade.domain.FIPAAgentManagement.DFAgentDescription;
import jade.domain.FIPAAgentManagement.ServiceDescription;
import jade.lang.acl.ACLMessage;
import jade.lang.acl.MessageTemplate;

import java.util.*;

/**
 * Helper encapsulating ACL interactions with {@link ReputationAgent} and {@link TrendAgent}
 * as well as reputation-weighted offer evaluation for {@link BuyerAgent}.
 */
public final class ReputationAndTrendHelper {

    private static final double NEUTRAL_RATING = 3.0;
    private static final double REPUTATION_WEIGHT = 0.05;

    private ReputationAndTrendHelper() {
    }

    /**
     * Queries {@link ReputationAgent} via DF for all known seller average ratings.
     */
    public static Map<String, Double> fetchSellerReputations(Agent agent) {
        try {
            AID repAid = findServiceAgent(agent, ReputationAgent.SERVICE_TYPE);
            if (repAid == null) {
                return Collections.emptyMap();
            }

            String convId = "rep-query-" + UUID.randomUUID();
            ACLMessage msg = new ACLMessage(ACLMessage.REQUEST);
            msg.addReceiver(repAid);
            msg.setConversationId(convId);
            msg.setContentObject(ReputationPayload.forQueryAll());
            agent.send(msg);

            MessageTemplate mt = MessageTemplate.and(
                    MessageTemplate.MatchConversationId(convId),
                    MessageTemplate.MatchSender(repAid)
            );
            ACLMessage reply = agent.blockingReceive(mt, 2000);
            if (reply != null && reply.getPerformative() == ACLMessage.INFORM) {
                ReputationPayload payload = (ReputationPayload) reply.getContentObject();
                if (payload != null && payload.getSellerAverages() != null) {
                    return payload.getSellerAverages();
                }
            }
        } catch (Exception e) {
            System.err.println("[" + agent.getLocalName() + "] Błąd pobierania reputacji: " + e.getMessage());
        }
        return Collections.emptyMap();
    }

    /**
     * Computes a reputation-adjusted effective cost for comparing vehicle offers.
     * Higher seller reputation lowers effective cost; equal or missing ratings preserve price ordering.
     */
    public static double computeEffectiveCost(Car car, Map<String, Double> reputations) {
        double totalCost = car.getCena() + car.getKosztDodatkowy();
        if (reputations == null || reputations.isEmpty() || car.getSprzedawca() == null) {
            return totalCost;
        }
        double rating = reputations.getOrDefault(car.getSprzedawca(), NEUTRAL_RATING);
        double factor = 1.0 - (rating - NEUTRAL_RATING) * REPUTATION_WEIGHT;
        return totalCost * factor;
    }

    /**
     * Reorders recommended vehicles using seller reputation scores while preserving cost tie-breakers.
     */
    public static void reorderRecommendedQueueByReputation(Agent agent, Queue<Car> recommendedQueue) {
        if (recommendedQueue == null || recommendedQueue.size() <= 1) {
            return;
        }
        Map<String, Double> reputations = fetchSellerReputations(agent);
        if (reputations.isEmpty()) {
            return;
        }

        List<Car> sorted = new ArrayList<>(recommendedQueue);
        sorted.sort((a, b) -> {
            int effCmp = Double.compare(
                    computeEffectiveCost(a, reputations),
                    computeEffectiveCost(b, reputations));
            if (effCmp != 0) return effCmp;

            double costA = a.getCena() + a.getKosztDodatkowy();
            double costB = b.getCena() + b.getKosztDodatkowy();
            int costCmp = Double.compare(costA, costB);
            if (costCmp != 0) return costCmp;

            return Double.compare(a.getCena(), b.getCena());
        });

        recommendedQueue.clear();
        recommendedQueue.addAll(sorted);
    }

    /**
     * Logs how seller reputation contributed to selecting the winning CFP offer.
     */
    public static void logOfferChoice(Agent agent, Car chosenCar, Map<String, Double> reputations) {
        if (chosenCar == null || reputations == null || !reputations.containsKey(chosenCar.getSprzedawca())) {
            return;
        }
        double rep = reputations.get(chosenCar.getSprzedawca());
        double totalCost = chosenCar.getCena() + chosenCar.getKosztDodatkowy();
        double effectiveCost = computeEffectiveCost(chosenCar, reputations);
        synchronized (System.out) {
            System.out.printf(Locale.US,
                    "[%s] Wybór oferty z uwzględnieniem reputacji: %s (%s) | Reputacja: %.2f/5 | Koszt całk.: %.0f PLN | Koszt skoryg.: %.0f PLN%n",
                    agent.getLocalName(), chosenCar.getId(), chosenCar.getSprzedawca(),
                    rep, totalCost, effectiveCost);
        }
    }

    /**
     * Computes a 1-5 buyer satisfaction rating from achieved discount, additional fee ratio,
     * and transaction experience so seller reputations differentiate naturally across runs.
     */
    public static int computeTransactionRating(Car car, double negotiatedPrice, Random rand) {
        double catalog = car.getCena();
        double discountRatio = (catalog > 0.0) ? (catalog - negotiatedPrice) / catalog : 0.0;
        double extraRatio = (catalog > 0.0) ? car.getKosztDodatkowy() / catalog : 0.0;

        double score = 3.0;
        if (discountRatio >= 0.14) {
            score += 1.5;
        } else if (discountRatio >= 0.10) {
            score += 1.0;
        } else if (discountRatio >= 0.06) {
            score += 0.5;
        }

        if (extraRatio > 0.06) {
            score -= 1.0;
        } else if (extraRatio > 0.04) {
            score -= 0.5;
        } else if (extraRatio <= 0.025) {
            score += 0.5;
        }

        if (rand != null) {
            int[] experienceAdj = {-1, 0, 0, 1};
            score += experienceAdj[rand.nextInt(experienceAdj.length)];
        }

        int rounded = (int) Math.round(score);
        return Math.max(ReputationAgent.MIN_RATING, Math.min(ReputationAgent.MAX_RATING, rounded));
    }

    /**
     * Sends a post-transaction seller rating (1-5) to {@link ReputationAgent}.
     */
    public static void submitSellerRating(Agent agent, String sellerName, Car car,
                                          double negotiatedPrice, int rating) {
        try {
            AID repAid = findServiceAgent(agent, ReputationAgent.SERVICE_TYPE);
            if (repAid == null) {
                return;
            }

            String convId = "rep-rate-" + UUID.randomUUID();
            ACLMessage msg = new ACLMessage(ACLMessage.REQUEST);
            msg.addReceiver(repAid);
            msg.setConversationId(convId);
            msg.setContentObject(ReputationPayload.forRate(
                    agent.getLocalName(), sellerName, car.getId(),
                    rating, car.getCena(), negotiatedPrice));
            agent.send(msg);

            MessageTemplate mt = MessageTemplate.and(
                    MessageTemplate.MatchConversationId(convId),
                    MessageTemplate.MatchSender(repAid)
            );
            agent.blockingReceive(mt, 2000);
        } catch (Exception e) {
            System.err.println("[" + agent.getLocalName() + "] Błąd wysyłania oceny: " + e.getMessage());
        }
    }

    /**
     * Reports a completed vehicle sale to {@link TrendAgent} for market and trend analysis.
     */
    public static void notifyTrendAgent(Agent agent, String sellerName, Car car,
                                        double negotiatedPrice, double totalCost) {
        try {
            AID trendAid = findServiceAgent(agent, TrendAgent.SERVICE_TYPE);
            if (trendAid == null) {
                return;
            }

            ACLMessage msg = new ACLMessage(ACLMessage.INFORM);
            msg.addReceiver(trendAid);
            msg.setConversationId("trend-sale-" + UUID.randomUUID());
            msg.setContentObject(TrendPayload.forSale(
                    agent.getLocalName(), sellerName, car, negotiatedPrice, totalCost, null));
            agent.send(msg);
        } catch (Exception e) {
            System.err.println("[" + agent.getLocalName() + "] Błąd wysyłania danych do TrendAgent: " + e.getMessage());
        }
    }

    private static AID findServiceAgent(Agent agent, String serviceType) throws Exception {
        DFAgentDescription template = new DFAgentDescription();
        ServiceDescription sd = new ServiceDescription();
        sd.setType(serviceType);
        template.addServices(sd);

        DFAgentDescription[] results = DFService.search(agent, template);
        return (results != null && results.length > 0) ? results[0].getName() : null;
    }
}
