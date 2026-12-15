package com.multiagentapp;

import jade.core.AID;
import jade.core.Agent;
import jade.core.behaviours.TickerBehaviour;
import jade.core.behaviours.WakerBehaviour;
import jade.domain.DFService;
import jade.domain.FIPAAgentManagement.DFAgentDescription;
import jade.domain.FIPAAgentManagement.ServiceDescription;
import jade.lang.acl.ACLMessage;
import jade.lang.acl.MessageTemplate;

import java.util.*;

public class BuyerAgent extends Agent {

    private int purchasedCount = 0;
    private static final int TARGET_PURCHASES = 3;
    private double budget = 250000.0;
    private int failedRounds = 0;
    private static final int MAX_FAILED_ROUNDS = 5;
    private final Random rand = new Random();

    private static final String[] BODY_TYPES = {"SUV", "sedan", "hatchback", "kombi"};
    private static final String[] ENGINE_TYPES = {"benzyna", "olej napędowy"};

    private String requiredBody;
    private String requiredEngine;
    private int requiredMinYear;

    private final Queue<Car> recommendedQueue = new LinkedList<>();
    private boolean hasAttemptedReturn = false;
    private List<Car> lastMarketSnapshot = Collections.emptyList();

    @Override
    protected void setup() {
        Object[] args = getArguments();
        if (args != null && args.length > 0 && args[0] instanceof Number) {
            this.budget = ((Number) args[0]).doubleValue();
        }

        long advisorDelay = 1500 + rand.nextInt(1500);

        this.requiredBody = BODY_TYPES[rand.nextInt(BODY_TYPES.length)];
        this.requiredEngine = ENGINE_TYPES[rand.nextInt(ENGINE_TYPES.length)];
        this.requiredMinYear = 2000 + rand.nextInt(21);

        System.out.println(getLocalName() + " rozpoczyna poszukiwania (cel: " + TARGET_PURCHASES
                + " auta, budżet: " + Math.round(budget) + " PLN).");

        addBehaviour(new WakerBehaviour(this, advisorDelay) {
            @Override
            protected void onWake() {
                askAdvisor();
                startShopping();
            }
        });
    }

    @SuppressWarnings("unchecked")
    private void askAdvisor() {
        try {
            DFAgentDescription template = new DFAgentDescription();
            ServiceDescription sd = new ServiceDescription();
            sd.setType("car-advisor");
            template.addServices(sd);

            DFAgentDescription[] advisors = DFService.search(this, template);
            if (advisors.length == 0) {
                System.out.println("[" + getLocalName() + "] Brak AdvisorAgent w DF — przechodzę do trybu CFP.");
                return;
            }

            double maxQueryPrice = Math.round(budget * (0.6 + 0.4 * rand.nextDouble()));
            AdvisorRequest request = new AdvisorRequest(requiredBody, requiredEngine, maxQueryPrice, requiredMinYear);
            String conversationId = "advisor-req-" + UUID.randomUUID();

            ACLMessage message = new ACLMessage(ACLMessage.REQUEST);
            message.addReceiver(advisors[0].getName());
            message.setConversationId(conversationId);
            message.setContentObject(request);
            send(message);

            MessageTemplate mt = MessageTemplate.and(
                    MessageTemplate.MatchConversationId(conversationId),
                    MessageTemplate.MatchSender(advisors[0].getName())
            );

            ACLMessage response = blockingReceive(mt, 15000);
            if (response != null && response.getPerformative() == ACLMessage.INFORM) {
                List<Car> topCars = (List<Car>) response.getContentObject();
                recommendedQueue.clear();
                recommendedQueue.addAll(topCars);
                this.lastMarketSnapshot = new ArrayList<>(topCars);
                McdaRankingHelper.rankRecommendationsWithMcda(this, recommendedQueue, requiredEngine);

                synchronized (System.out) {
                    System.out.println("[" + getLocalName() + "] Odebrano TOP " + topCars.size()
                            + " rekomendacji od AdvisorAgent.");
                }
            } else {
                System.out.println("[" + getLocalName() + "] Brak rekomendacji od AdvisorAgent (timeout lub błąd).");
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void startShopping() {
        addBehaviour(new TickerBehaviour(this, 4000) {
            @Override
            protected void onTick() {
                if (purchasedCount >= TARGET_PURCHASES) {
                    System.out.println(">>> " + getLocalName() + " zakupił komplet " + TARGET_PURCHASES
                            + " samochodów (pozostały budżet: " + Math.round(budget) + " PLN) i kończy działanie.");
                    stop();
                    return;
                }

                if (failedRounds >= MAX_FAILED_ROUNDS) {
                    System.out.println(">>> " + getLocalName() + " kończy działanie — brak dostępnych aut w budżecie ("
                            + Math.round(budget) + " PLN). Kupiono: " + purchasedCount + "/" + TARGET_PURCHASES);
                    stop();
                    return;
                }

                while (!recommendedQueue.isEmpty()) {
                    Car recCar = recommendedQueue.poll();
                    double minPossibleTotalCost = Math.round(recCar.getCena() * 0.85) + recCar.getKosztDodatkowy();

                    if (minPossibleTotalCost > budget) {
                        synchronized (System.out) {
                            System.out.println("[" + getLocalName() + "] Pomijam rekomendację " + recCar.getId()
                                    + " — nawet po maksymalnym rabacie 15% przekracza budżet ("
                                    + Math.round(budget) + " PLN < " + Math.round(minPossibleTotalCost) + " PLN).");
                        }
                        continue;
                    }

                    AID sellerAid = new AID(recCar.getSprzedawca(), AID.ISLOCALNAME);
                    String convId = "advisor-buy-" + UUID.randomUUID();

                    synchronized (System.out) {
                        System.out.println("[" + getLocalName() + "] Próba zakupu rekomendacji z TOP 3: "
                                + recCar.getId() + " (" + recCar.getMarka() + " " + recCar.getModel()
                                + ") od " + recCar.getSprzedawca());
                    }

                    executeNegotiationAndPurchase(recCar, sellerAid, convId);
                    return;
                }

                searchAndBuyViaCfp();
            }
        });
    }

    private void searchAndBuyViaCfp() {
        try {
            DFAgentDescription template = new DFAgentDescription();
            ServiceDescription sd = new ServiceDescription();
            sd.setType("car-selling");
            template.addServices(sd);

            DFAgentDescription[] result = DFService.search(this, template);
            if (result.length == 0) return;

            int minYear = 1975 + rand.nextInt(46);
            String convId = "car-trade-" + UUID.randomUUID();

            ACLMessage cfp = new ACLMessage(ACLMessage.CFP);
            for (DFAgentDescription sellerDfd : result) {
                cfp.addReceiver(sellerDfd.getName());
            }
            cfp.setConversationId(convId);
            cfp.setContent(String.valueOf(minYear));
            send(cfp);

            Map<String, Double> sellerReputations = ReputationAndTrendHelper.fetchSellerReputations(this);
            List<Car> affordableOffers = new ArrayList<>();
            Map<String, AID> sellerByCarId = new HashMap<>();
            MessageTemplate mt = MessageTemplate.MatchConversationId(convId);

            for (int i = 0; i < result.length; i++) {
                ACLMessage reply = blockingReceive(mt, 1500);
                if (reply == null) break;

                if (reply.getPerformative() == ACLMessage.PROPOSE) {
                    Car offeredCar = (Car) reply.getContentObject();
                    double totalCost = offeredCar.getCena() + offeredCar.getKosztDodatkowy();

                    if (totalCost > budget) {
                        continue;
                    }

                    affordableOffers.add(offeredCar);
                    sellerByCarId.put(offeredCar.getId(), reply.getSender());
                }
            }

            if (!affordableOffers.isEmpty()) {
                this.lastMarketSnapshot = new ArrayList<>(affordableOffers);
                Car bestCar = McdaRankingHelper.selectBestOfferWithMcda(
                        this, affordableOffers, requiredEngine, sellerReputations);
                AID bestSeller = (bestCar != null) ? sellerByCarId.get(bestCar.getId()) : null;
                if (bestCar != null && bestSeller != null) {
                    executeNegotiationAndPurchase(bestCar, bestSeller, convId);
                }
            } else {
                failedRounds++;
                synchronized (System.out) {
                    System.out.println("[" + getLocalName() + "] Brak ofert mieszczących się w budżecie ("
                            + Math.round(budget) + " PLN) w tej rundzie.");
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void executeNegotiationAndPurchase(Car car, AID seller, String convId) {
        Double negotiatedPrice = negotiateWithAgent(car, seller);
        if (negotiatedPrice == null) {
            failedRounds++;
            synchronized (System.out) {
                System.out.println("--- [" + getLocalName() + "] Negocjacje dla " + car.getId()
                        + " nie powiodły się — rezygnuję z zakupu tego auta.");
            }
            return;
        }

        double finalTotalCost = negotiatedPrice + car.getKosztDodatkowy();
        if (finalTotalCost > budget) {
            failedRounds++;
            synchronized (System.out) {
                System.out.println("--- [" + getLocalName() + "] Cena po negocjacjach ("
                        + Math.round(finalTotalCost) + " PLN) nadal przekracza budżet ("
                        + Math.round(budget) + " PLN).");
            }
            return;
        }

        MessageTemplate mt = MessageTemplate.and(
                MessageTemplate.MatchConversationId(convId),
                MessageTemplate.MatchSender(seller)
        );

        ACLMessage reserve = new ACLMessage(ACLMessage.ACCEPT_PROPOSAL);
        reserve.addReceiver(seller);
        reserve.setConversationId(convId);
        reserve.setContent(car.getId());
        send(reserve);

        ACLMessage reserveReply = blockingReceive(mt, 2000);
        if (reserveReply == null) return;

        if (reserveReply.getPerformative() == ACLMessage.INFORM
                && ("RESERVED:" + car.getId()).equals(reserveReply.getContent())) {

            ACLMessage confirm = new ACLMessage(ACLMessage.CONFIRM);
            confirm.addReceiver(seller);
            confirm.setConversationId(convId);
            confirm.setContent(car.getId());
            send(confirm);

            ACLMessage confirmReply = blockingReceive(mt, 2000);
            if (confirmReply != null && confirmReply.getPerformative() == ACLMessage.INFORM) {
                purchasedCount++;
                budget -= finalTotalCost;
                failedRounds = 0;

                double discount = car.getCena() - negotiatedPrice;

                synchronized (System.out) {
                    System.out.println("+++ [" + getLocalName() + "] Kupiono (" + purchasedCount + "/"
                            + TARGET_PURCHASES + "): " + car.getId() + " " + car.getMarka() + " " + car.getModel()
                            + " | Cena kat.: " + Math.round(car.getCena())
                            + " PLN -> Po negocjacjach: " + Math.round(negotiatedPrice)
                            + " PLN (rabat: " + Math.round(discount) + " PLN)"
                            + " | Razem z opłatami: " + Math.round(finalTotalCost)
                            + " PLN | Pozostały budżet: " + Math.round(budget) + " PLN");
                }

                Map<String, Object> tx = new HashMap<>();
                tx.put("buyer", getLocalName());
                tx.put("seller", seller.getLocalName());
                tx.put("carId", car.getId());
                tx.put("marka", car.getMarka());
                tx.put("model", car.getModel());
                tx.put("cenaKatalogowa", car.getCena());
                tx.put("cenaWynegocjowana", negotiatedPrice);
                tx.put("rabat", discount);
                tx.put("kosztDodatkowy", car.getKosztDodatkowy());
                tx.put("totalCost", finalTotalCost);
                tx.put("remainingBudget", budget);
                tx.put("timestamp", new Date());
                String txId = UUID.randomUUID().toString();
                tx.put("status", "COMPLETED");
                DataService.sendToElastic("transactions", txId, tx);

                boolean returned = McdaRankingHelper.handleOptionalReturn(
                        this, seller, car, negotiatedPrice, finalTotalCost,
                        lastMarketSnapshot, txId, hasAttemptedReturn);
                if (returned) {
                    hasAttemptedReturn = true;
                    purchasedCount--;
                    budget += finalTotalCost;
                    synchronized (System.out) {
                        System.out.println("<<< [" + getLocalName() + "] Zaktualizowano stan po zwrocie | Kupionych: "
                                + purchasedCount + "/" + TARGET_PURCHASES + " | Budżet: " + Math.round(budget) + " PLN");
                    }
                    return;
                }

                int rating = ReputationAndTrendHelper.computeTransactionRating(car, negotiatedPrice, rand);
                ReputationAndTrendHelper.submitSellerRating(this, seller.getLocalName(), car, negotiatedPrice, rating);
                ReputationAndTrendHelper.notifyTrendAgent(this, seller.getLocalName(), car, negotiatedPrice, finalTotalCost);

            } else if (confirmReply != null) {
                synchronized (System.out) {
                    System.out.println("--- [" + getLocalName() + "] Zakup nieudany (" + car.getId()
                            + "): " + confirmReply.getContent());
                }
            }
        } else if (reserveReply.getPerformative() == ACLMessage.FAILURE) {
            synchronized (System.out) {
                System.out.println("--- [" + getLocalName() + "] Nie udało się zarezerwować " + car.getId()
                        + ": " + reserveReply.getContent());
            }
        }
    }

    private Double negotiateWithAgent(Car car, AID seller) {
        try {
            DFAgentDescription template = new DFAgentDescription();
            ServiceDescription sd = new ServiceDescription();
            sd.setType("car-negotiator");
            template.addServices(sd);

            DFAgentDescription[] negotiators = DFService.search(this, template);
            if (negotiators.length == 0) {
                return car.getCena();
            }

            double catalogPrice = car.getCena();
            double maxAffordableCarPrice = Math.max(0.0, budget - car.getKosztDodatkowy());
            if (maxAffordableCarPrice <= 0.0) {
                return null;
            }

            double initialDiscount = 0.10 + (0.15 * rand.nextDouble());
            double initialOffer = Math.round(catalogPrice * (1.0 - initialDiscount));

            double maxWillingFactor = 0.80 + (0.20 * rand.nextDouble());
            double maxBuyerPrice = Math.min(Math.round(catalogPrice * maxWillingFactor), maxAffordableCarPrice);

            if (initialOffer > maxBuyerPrice) {
                initialOffer = maxBuyerPrice;
            }

            NegotiationPayload request = new NegotiationPayload(
                    car.getId(), seller.getLocalName(), getLocalName(),
                    catalogPrice, initialOffer, maxBuyerPrice, 1, 3
            );

            String convId = "buyer-neg-" + UUID.randomUUID();
            ACLMessage msg = new ACLMessage(ACLMessage.REQUEST);
            msg.addReceiver(negotiators[0].getName());
            msg.setConversationId(convId);
            msg.setContentObject(request);
            send(msg);

            MessageTemplate mt = MessageTemplate.and(
                    MessageTemplate.MatchConversationId(convId),
                    MessageTemplate.MatchSender(negotiators[0].getName())
            );

            ACLMessage reply = blockingReceive(mt, 10000);
            if (reply != null && reply.getPerformative() == ACLMessage.INFORM) {
                NegotiationPayload result = (NegotiationPayload) reply.getContentObject();
                if (result.isAccepted()) {
                    return result.getOfferedPrice();
                }
            }
            return null;
        } catch (Exception e) {
            e.printStackTrace();
            return null;
        }
    }
}
