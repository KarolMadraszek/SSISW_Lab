package com.multiagentapp;

import jade.core.AID;
import jade.core.Agent;
import jade.core.behaviours.CyclicBehaviour;
import jade.core.behaviours.OneShotBehaviour;
import jade.domain.DFService;
import jade.domain.FIPAAgentManagement.DFAgentDescription;
import jade.domain.FIPAAgentManagement.ServiceDescription;
import jade.lang.acl.ACLMessage;
import jade.lang.acl.MessageTemplate;

import java.util.UUID;

public class NegotiatorAgent extends Agent {

    public static final String NEGOTIATION_PROTOCOL = "car-negotiation";
    private static final int DEFAULT_MAX_ROUNDS = 3;

    @Override
    protected void setup() {
        System.out.println("[" + getLocalName() + "] Agent negocjator uruchomiony.");

        DFAgentDescription dfd = new DFAgentDescription();
        dfd.setName(getAID());
        ServiceDescription sd = new ServiceDescription();
        sd.setType("car-negotiator");
        sd.setName("JADE-car-negotiator");
        dfd.addServices(sd);

        try {
            DFService.register(this, dfd);
        } catch (Exception e) {
            e.printStackTrace();
        }

        addBehaviour(new CyclicBehaviour() {
            @Override
            public void action() {
                ACLMessage msg = receive(MessageTemplate.MatchPerformative(ACLMessage.REQUEST));
                if (msg != null) {
                    final ACLMessage requestMsg = msg;
                    myAgent.addBehaviour(new OneShotBehaviour() {
                        @Override
                        public void action() {
                            runNegotiation(requestMsg);
                        }
                    });
                } else {
                    block();
                }
            }
        });
    }

    private void runNegotiation(ACLMessage buyerRequestMsg) {
        try {
            NegotiationPayload req = (NegotiationPayload) buyerRequestMsg.getContentObject();
            int maxRounds = req.getMaxRounds() > 0 ? req.getMaxRounds() : DEFAULT_MAX_ROUNDS;

            AID sellerAid = new AID(req.getSellerName(), AID.ISLOCALNAME);
            String convId = "neg-" + UUID.randomUUID();
            MessageTemplate mt = MessageTemplate.and(
                    MessageTemplate.MatchConversationId(convId),
                    MessageTemplate.MatchSender(sellerAid)
            );

            double currentOffer = Math.round(req.getOfferedPrice());
            double maxBuyerPrice = Math.round(req.getMaxBuyerPrice());
            boolean agreed = false;
            double finalPrice = req.getCatalogPrice();
            String finalStatus = "Zakończono bez porozumienia.";
            int usedRound = 1;

            StringBuilder log = new StringBuilder();
            log.append("\n========== [").append(getLocalName()).append("] NEGOCJACJE: ")
                    .append(req.getBuyerName()).append(" <-> ").append(req.getSellerName())
                    .append(" (").append(req.getCarId()).append(") ==========\n")
                    .append("Cena katalogowa: ").append(Math.round(req.getCatalogPrice()))
                    .append(" PLN | Limit kupującego: ").append(Math.round(maxBuyerPrice))
                    .append(" PLN | Maksymalna liczba rund: ").append(maxRounds);

            for (int round = 1; round <= maxRounds; round++) {
                usedRound = round;
                log.append("\n[Runda ").append(round).append("/").append(maxRounds)
                        .append("] Oferta kupującego: ").append(Math.round(currentOffer)).append(" PLN");

                NegotiationPayload offerPayload = new NegotiationPayload(
                        req.getCarId(), req.getSellerName(), req.getBuyerName(),
                        req.getCatalogPrice(), currentOffer, maxBuyerPrice, round, maxRounds
                );

                ACLMessage propose = new ACLMessage(ACLMessage.PROPOSE);
                propose.addReceiver(sellerAid);
                propose.setProtocol(NEGOTIATION_PROTOCOL);
                propose.setConversationId(convId);
                propose.setContentObject(offerPayload);
                send(propose);

                ACLMessage reply = blockingReceive(mt, 2500);
                if (reply == null) {
                    finalStatus = "Zakończenie negocjacji — brak odpowiedzi od sprzedawcy (timeout).";
                    log.append("\n-> ").append(finalStatus);
                    break;
                }

                if (reply.getPerformative() == ACLMessage.ACCEPT_PROPOSAL) {
                    NegotiationPayload acceptedPayload = (NegotiationPayload) reply.getContentObject();
                    agreed = true;
                    finalPrice = acceptedPayload.getOfferedPrice();
                    finalStatus = "Zaakceptowano ofertę kupującego w rundzie " + round + ".";
                    log.append("\n-> Akceptacja sprzedawcy. Ustalona cena: ")
                            .append(Math.round(finalPrice)).append(" PLN.");
                    break;

                } else if (reply.getPerformative() == ACLMessage.PROPOSE) {
                    NegotiationPayload counter = (NegotiationPayload) reply.getContentObject();
                    double sellerCounterPrice = Math.round(counter.getOfferedPrice());
                    log.append("\n-> Kontrpropozycja sprzedawcy: ")
                            .append(Math.round(sellerCounterPrice)).append(" PLN");

                    if (sellerCounterPrice <= maxBuyerPrice && (round >= maxRounds - 1 || sellerCounterPrice <= currentOffer * 1.04)) {
                        ACLMessage acceptCounter = reply.createReply();
                        acceptCounter.setPerformative(ACLMessage.ACCEPT_PROPOSAL);
                        acceptCounter.setProtocol(NEGOTIATION_PROTOCOL);
                        acceptCounter.setContentObject(counter);
                        send(acceptCounter);

                        blockingReceive(mt, 1500);

                        agreed = true;
                        finalPrice = sellerCounterPrice;
                        finalStatus = "Kupujący zaakceptował kontrpropozycję w rundzie " + round + ".";
                        log.append("\n-> Akceptacja kontrpropozycji przez kupującego! Ustalona cena: ")
                                .append(Math.round(finalPrice)).append(" PLN.");
                        break;
                    }

                    if (round == maxRounds) {
                        sendRejectAndClose(reply, counter, "Osiągnięto limit " + maxRounds + " rund.");
                        finalStatus = "Odrzucono kontrpropozycję — osiągnięto limit rund (" + maxRounds + ").";
                        log.append("\n-> ODRZUCENIE / ZAKOŃCZENIE: ").append(finalStatus);
                        break;
                    }

                    int remainingRounds = maxRounds - round;
                    double step = Math.ceil((maxBuyerPrice - currentOffer) / remainingRounds);
                    double nextOffer = Math.min(maxBuyerPrice, Math.min(sellerCounterPrice, currentOffer + step));

                    if (nextOffer <= currentOffer) {
                        sendRejectAndClose(reply, counter, "Kontrpropozycja przekracza limit ceny kupującego.");
                        finalStatus = "Odrzucono — kontrpropozycja przekracza limit kupującego.";
                        log.append("\n-> ODRZUCENIE / ZAKOŃCZENIE: ").append(finalStatus);
                        break;
                    }
                    currentOffer = Math.round(nextOffer);

                } else if (reply.getPerformative() == ACLMessage.REJECT_PROPOSAL) {
                    NegotiationPayload rejected = (NegotiationPayload) reply.getContentObject();
                    finalStatus = rejected.getStatusMessage() != null
                            ? rejected.getStatusMessage()
                            : "Sprzedawca odrzucił ofertę (przekroczony maksymalny rabat 15%).";
                    log.append("\n-> ODRZUCENIE sprzedawcy: ").append(finalStatus);
                    break;

                } else if (reply.getPerformative() == ACLMessage.REFUSE) {
                    finalStatus = "Negocjacje przerwane: " + reply.getContent();
                    log.append("\n-> ODMOWA: ").append(finalStatus);
                    break;
                }
            }

            log.append("\n========== ZAKOŃCZENIE NEGOCJACJI (Wynik: ")
                    .append(agreed ? "SUKCES - " + Math.round(finalPrice) + " PLN" : "BRAK POROZUMIENIA")
                    .append(") ==========");

            synchronized (System.out) {
                System.out.println(log.toString());
            }

            NegotiationPayload result = new NegotiationPayload(
                    req.getCarId(), req.getSellerName(), req.getBuyerName(),
                    req.getCatalogPrice(), finalPrice, maxBuyerPrice, usedRound, maxRounds
            );
            result.setAccepted(agreed);
            result.setStatusMessage(finalStatus);

            ACLMessage buyerReply = buyerRequestMsg.createReply();
            buyerReply.setPerformative(agreed ? ACLMessage.INFORM : ACLMessage.FAILURE);
            buyerReply.setContentObject(result);
            send(buyerReply);

        } catch (Exception e) {
            e.printStackTrace();
            ACLMessage fail = buyerRequestMsg.createReply();
            fail.setPerformative(ACLMessage.FAILURE);
            fail.setContent("Błąd negocjacji: " + e.getMessage());
            send(fail);
        }
    }

    private void sendRejectAndClose(ACLMessage replyTo, NegotiationPayload payload, String reason) throws Exception {
        payload.setAccepted(false);
        payload.setStatusMessage(reason);
        ACLMessage reject = replyTo.createReply();
        reject.setPerformative(ACLMessage.REJECT_PROPOSAL);
        reject.setProtocol(NEGOTIATION_PROTOCOL);
        reject.setContentObject(payload);
        send(reject);
    }

    @Override
    protected void takeDown() {
        try {
            DFService.deregister(this);
        } catch (Exception e) {
            e.printStackTrace();
        }
        System.out.println("[" + getLocalName() + "] Agent negocjator zakończył działanie.");
    }
}
