package com.multiagentapp;

import jade.core.Agent;
import jade.core.behaviours.CyclicBehaviour;
import jade.domain.DFService;
import jade.domain.FIPAAgentManagement.DFAgentDescription;
import jade.domain.FIPAAgentManagement.ServiceDescription;
import jade.lang.acl.ACLMessage;

import java.io.IOException;
import java.util.*;

public class SellerAgent extends Agent {
    private static final double MAX_DISCOUNT = 0.15;
    private static final long RESERVATION_TIME = 5000;
    private List<Car> inventory;
    private final Map<String, Reservation> reservations = new HashMap<>();
    private final ReturnManager returnManager = new ReturnManager();

    private static class Reservation {
        private final String buyer;
        private final long expiresAt;

        Reservation(String buyer, long expiresAt) {
            this.buyer = buyer;
            this.expiresAt = expiresAt;
        }
    }

    @Override
    protected void setup() {
        Object[] args = getArguments();
        int sellerIndex = (args != null && args.length > 0) ? (int) args[0] : 1;
        inventory = DataService.generateCarsForSeller(getLocalName(), sellerIndex);
        System.out.println(getLocalName() + " gotowy. Posiada aut: " + inventory.size());

        DFAgentDescription dfd = new DFAgentDescription();
        dfd.setName(getAID());
        ServiceDescription sd = new ServiceDescription();
        sd.setType("car-selling");
        sd.setName("JADE-car-trading");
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

                if (NegotiatorAgent.NEGOTIATION_PROTOCOL.equals(msg.getProtocol())) {
                    handleNegotiation(msg);
                    return;
                }
                if (ReturnManager.RETURN_PROTOCOL.equals(msg.getProtocol())) {
                    returnManager.handleReturnMessage(SellerAgent.this, msg, inventory, reservations);
                    return;
                }

                if (msg.getPerformative() == ACLMessage.CFP) {
                    handleCfp(msg);
                } else if (msg.getPerformative() == ACLMessage.ACCEPT_PROPOSAL) {
                    handleReservation(msg);
                } else if (msg.getPerformative() == ACLMessage.CONFIRM) {
                    handleConfirm(msg);
                } else if (msg.getPerformative() == ACLMessage.CANCEL) {
                    handleCancel(msg);
                }
            }
        });
    }

    private void removeExpiredReservations() {
        long now = System.currentTimeMillis();
        reservations.entrySet().removeIf(entry -> {
            boolean expired = now >= entry.getValue().expiresAt;
            if (expired) {
                System.out.println("[" + getLocalName() + "] Rezerwacja wygasła: " + entry.getKey());
            }
            return expired;
        });
    }

    private void handleNegotiation(ACLMessage msg) {
        try {
            if (msg.getPerformative() == ACLMessage.PROPOSE) {
                NegotiationPayload req = (NegotiationPayload) msg.getContentObject();
                Car targetCar = null;

                synchronized (inventory) {
                    removeExpiredReservations();
                    for (Car c : inventory) {
                        if (c.getId().equals(req.getCarId()) && !reservations.containsKey(c.getId())) {
                            targetCar = c;
                            break;
                        }
                    }
                }

                if (targetCar == null) {
                    ACLMessage refuse = msg.createReply();
                    refuse.setPerformative(ACLMessage.REFUSE);
                    refuse.setProtocol(NegotiatorAgent.NEGOTIATION_PROTOCOL);
                    refuse.setContent("SAMOCHÓD NIEDOSTĘPNY");
                    send(refuse);
                    return;
                }

                double catalogPrice = targetCar.getCena();
                double minPrice = Math.round(catalogPrice * (1.0 - MAX_DISCOUNT));
                double buyerOffer = req.getOfferedPrice();

                ACLMessage reply = msg.createReply();
                reply.setProtocol(NegotiatorAgent.NEGOTIATION_PROTOCOL);

                if (buyerOffer >= minPrice) {
                    req.setAccepted(true);
                    req.setStatusMessage("Zaakceptowano (powyżej minimalnej ceny " + Math.round(minPrice) + " PLN).");
                    reply.setPerformative(ACLMessage.ACCEPT_PROPOSAL);
                    reply.setContentObject(req);

                } else if (req.getRound() < req.getMaxRounds()) {
                    double discountStep = (req.getRound() == 1) ? 0.06 : 0.11;
                    double counterPrice = Math.max(minPrice, Math.round(catalogPrice * (1.0 - discountStep)));

                    req.setOfferedPrice(counterPrice);
                    req.setAccepted(false);
                    req.setStatusMessage("Kontrpropozycja sprzedawcy (min. akceptowalna cena: "
                            + Math.round(minPrice) + " PLN).");
                    reply.setPerformative(ACLMessage.PROPOSE);
                    reply.setContentObject(req);

                } else {
                    req.setAccepted(false);
                    req.setStatusMessage("Odrzucono: oferta " + Math.round(buyerOffer)
                            + " PLN przekracza maksymalny rabat 15% (min. " + Math.round(minPrice) + " PLN).");
                    reply.setPerformative(ACLMessage.REJECT_PROPOSAL);
                    reply.setContentObject(req);
                }
                send(reply);

            } else if (msg.getPerformative() == ACLMessage.ACCEPT_PROPOSAL) {
                ACLMessage endMsg = msg.createReply();
                endMsg.setPerformative(ACLMessage.INFORM);
                endMsg.setProtocol(NegotiatorAgent.NEGOTIATION_PROTOCOL);
                endMsg.setContent("NEGOTIATION_ENDED:ACCEPTED");
                send(endMsg);

            } else if (msg.getPerformative() == ACLMessage.REJECT_PROPOSAL) {
                System.out.println("[" + getLocalName() + "] Negocjacje zakończone odrzuceniem przez kupującego.");
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void handleCfp(ACLMessage msg) {
        if ("ADVISOR_ALL".equals(msg.getContent())) {
            List<Car> availableCars = new ArrayList<>();
            synchronized (inventory) {
                removeExpiredReservations();
                for (Car car : inventory) {
                    if (!reservations.containsKey(car.getId())) {
                        availableCars.add(car);
                    }
                }
            }

            for (Car car : availableCars) {
                ACLMessage reply = msg.createReply();
                reply.setPerformative(ACLMessage.PROPOSE);
                try {
                    reply.setContentObject(car);
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
                send(reply);
            }

            ACLMessage end = msg.createReply();
            end.setPerformative(ACLMessage.INFORM);
            end.setContent("END");
            send(end);
            return;
        }

        ACLMessage reply = msg.createReply();
        int minRequiredYear = 1975;
        try {
            if (msg.getContent() != null && !msg.getContent().isBlank()) {
                minRequiredYear = Integer.parseInt(msg.getContent().trim());
            }
        } catch (NumberFormatException ignored) {
        }

        Car bestMatchingCar = null;
        double lowestTotalCost = Double.MAX_VALUE;

        synchronized (inventory) {
            removeExpiredReservations();
            for (Car c : inventory) {
                if (reservations.containsKey(c.getId())) continue;
                if (c.getRokProdukcji() >= minRequiredYear) {
                    double totalCost = c.getCena() + c.getKosztDodatkowy();
                    if (totalCost < lowestTotalCost ||
                            (Double.compare(totalCost, lowestTotalCost) == 0 &&
                                    (bestMatchingCar == null || c.getCena() < bestMatchingCar.getCena()))) {
                        lowestTotalCost = totalCost;
                        bestMatchingCar = c;
                    }
                }
            }
        }

        if (bestMatchingCar != null) {
            reply.setPerformative(ACLMessage.PROPOSE);
            try {
                reply.setContentObject(bestMatchingCar);
            } catch (Exception e) {
                e.printStackTrace();
            }
        } else {
            reply.setPerformative(ACLMessage.REFUSE);
            reply.setContent("Brak samochodu spełniającego wymagania (wymagany min. rok: " + minRequiredYear + ")");
        }
        send(reply);
    }

    private void handleReservation(ACLMessage msg) {
        String requestedCarId = msg.getContent();
        Car carToReserve = null;

        synchronized (inventory) {
            removeExpiredReservations();
            for (Car c : inventory) {
                if (c.getId().equals(requestedCarId)) {
                    carToReserve = c;
                    break;
                }
            }

            if (carToReserve != null && !reservations.containsKey(requestedCarId)) {
                reservations.put(
                        requestedCarId,
                        new Reservation(msg.getSender().getLocalName(), System.currentTimeMillis() + RESERVATION_TIME)
                );
            } else {
                carToReserve = null;
            }
        }

        ACLMessage reply = msg.createReply();
        if (carToReserve != null) {
            reply.setPerformative(ACLMessage.INFORM);
            reply.setContent("RESERVED:" + carToReserve.getId());
            System.out.println("[" + getLocalName() + "] Zarezerwowano: " + carToReserve.getId()
                    + " dla " + msg.getSender().getLocalName() + " na 5 sekund.");
        } else {
            reply.setPerformative(ACLMessage.FAILURE);
            reply.setContent("SAMOCHÓD NIEDOSTĘPNY");
            System.out.println("[" + getLocalName() + "] " + msg.getSender().getLocalName()
                    + " nie może zarezerwować " + requestedCarId + " - samochód niedostępny.");
        }
        send(reply);
    }

    private void handleConfirm(ACLMessage msg) {
        String requestedCarId = msg.getContent();
        Car carToSell = null;

        synchronized (inventory) {
            Reservation reservation = reservations.get(requestedCarId);
            if (reservation != null) {
                if (System.currentTimeMillis() < reservation.expiresAt) {
                    if (reservation.buyer.equals(msg.getSender().getLocalName())) {
                        for (Car c : inventory) {
                            if (c.getId().equals(requestedCarId)) {
                                carToSell = c;
                                break;
                            }
                        }
                        if (carToSell != null) {
                            inventory.remove(carToSell);
                            returnManager.recordSale(carToSell, msg.getSender().getLocalName());
                        }
                        reservations.remove(requestedCarId);
                    }
                } else {
                    reservations.remove(requestedCarId);
                }
            }
        }

        ACLMessage reply = msg.createReply();
        if (carToSell != null) {
            reply.setPerformative(ACLMessage.INFORM);
            reply.setContent(carToSell.getId());
            System.out.println("[" + getLocalName() + "] Sprzedano: " + carToSell.getId()
                    + " dla " + msg.getSender().getLocalName());
        } else {
            reply.setPerformative(ACLMessage.FAILURE);
            reply.setContent("SAMOCHÓD NIEDOSTĘPNY");
            System.out.println("[" + getLocalName() + "] Nie udało się sprzedać " + requestedCarId
                    + " - rezerwacja wygasła lub auto jest już niedostępne.");
        }
        send(reply);
    }

    private void handleCancel(ACLMessage msg) {
        String requestedCarId = msg.getContent();
        synchronized (inventory) {
            Reservation reservation = reservations.get(requestedCarId);
            if (reservation != null && reservation.buyer.equals(msg.getSender().getLocalName())) {
                reservations.remove(requestedCarId);
                System.out.println("[" + getLocalName() + "] Zwolniono rezerwację: " + requestedCarId
                        + " przez " + msg.getSender().getLocalName());
            }
        }

        ACLMessage reply = msg.createReply();
        reply.setPerformative(ACLMessage.INFORM);
        reply.setContent("RELEASED:" + requestedCarId);
        send(reply);
    }
}
