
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

    private double budget = 500000.0;

    private int failedRounds = 0;
    private static final int MAX_FAILED_ROUNDS = 5;

    private final Random rand = new Random();

    // Kryteria przekazywane doradcy
    private static final String REQUIRED_BODY = "SUV";
    private static final String REQUIRED_ENGINE = "benzyna";
    private static final int REQUIRED_MIN_YEAR = 2020;

    // Lista rekomendacji otrzymanych od doradcy
    private List<Car> recommendations = new ArrayList<>();

    @Override
    protected void setup() {

        Object[] args = getArguments();

        if (args != null && args.length > 0
                && args[0] instanceof Number) {
            this.budget = ((Number) args[0]).doubleValue();
        }

        System.out.println(getLocalName()
                + " rozpoczyna poszukiwania (cel: "
                + TARGET_PURCHASES
                + " auta, budżet: "
                + Math.round(budget) + " PLN).");

        // Najpierw pobranie rekomendacji od doradcy
        // Opóźnienie pozwala AdvisorAgent zarejestrować się w DF
        addBehaviour(new WakerBehaviour(this, 2000) {

            @Override
            protected void onWake() {

                askAdvisor();

                // Po otrzymaniu rekomendacji rozpoczynamy zakupy
                startShopping();
            }
        });
    }

    // =====================================================
    // KOMUNIKACJA Z ADVISORAGENT
    // =====================================================

    private void askAdvisor() {

        try {
            DFAgentDescription template =
                    new DFAgentDescription();

            ServiceDescription sd =
                    new ServiceDescription();

            sd.setType("car-advisor");
            template.addServices(sd);

            DFAgentDescription[] advisors =
                    DFService.search(this, template);

            if (advisors.length == 0) {
                System.out.println("[" + getLocalName()
                        + "] Nie znaleziono agenta doradcy."
                        + " Buyer kontynuuje bez rekomendacji.");
                return;
            }

            // Przygotowanie kryteriów wyszukiwania
            AdvisorRequest request = new AdvisorRequest(
                    REQUIRED_BODY,
                    REQUIRED_ENGINE,
                    budget,
                    REQUIRED_MIN_YEAR
            );

            String conversationId =
                    "advisor-" + UUID.randomUUID();

            ACLMessage message =
                    new ACLMessage(ACLMessage.REQUEST);

            message.addReceiver(advisors[0].getName());
            message.setConversationId(conversationId);
            message.setContentObject(request);

            send(message);

            System.out.println("\n[" + getLocalName()
                    + "] Wysłano zapytanie do AdvisorAgent.");

            System.out.println("[" + getLocalName()
                    + "] Kryteria: " + REQUIRED_BODY
                    + ", " + REQUIRED_ENGINE
                    + ", maks. " + Math.round(budget)
                    + " PLN, rok od " + REQUIRED_MIN_YEAR);

            // Oczekiwanie na odpowiedź konkretnego doradcy
            MessageTemplate mt = MessageTemplate.and(
                    MessageTemplate.MatchConversationId(conversationId),
                    MessageTemplate.MatchSender(advisors[0].getName())
            );

            ACLMessage response =
                    blockingReceive(mt, 20000);

            if (response == null) {
                System.out.println("[" + getLocalName()
                        + "] Timeout - brak odpowiedzi od doradcy.");
                return;
            }

            if (response.getPerformative() == ACLMessage.INFORM) {

                recommendations =
                        (ArrayList<Car>) response.getContentObject();

                System.out.println("\n========== REKOMENDACJE ADVISORAGENT ==========");

                if (recommendations.isEmpty()) {
                    System.out.println("Doradca nie znalazł "
                            + "samochodów spełniających kryteria.");
                }

                for (int i = 0; i < recommendations.size(); i++) {

                    Car car = recommendations.get(i);

                    double totalCost =
                            car.getCena() + car.getKosztDodatkowy();

                    System.out.println("\n" + (i + 1) + ". "
                            + car.getMarka() + " " + car.getModel());

                    System.out.println("Rok produkcji: "
                            + car.getRokProdukcji());

                    System.out.println("Cena: "
                            + Math.round(car.getCena()) + " PLN");

                    System.out.println("Koszt dodatkowy: "
                            + Math.round(car.getKosztDodatkowy())
                            + " PLN");

                    System.out.println("Koszt całkowity: "
                            + Math.round(totalCost) + " PLN");

                    System.out.println("Sprzedawca: "
                            + car.getSprzedawca());
                }

                System.out.println("\n===============================================");

            } else if (response.getPerformative() == ACLMessage.FAILURE) {

                System.out.println("[" + getLocalName()
                        + "] Doradca zwrócił błąd: "
                        + response.getContent());
            }

        } catch (Exception e) {
            System.out.println("[" + getLocalName()
                    + "] Błąd komunikacji z doradcą.");
            e.printStackTrace();
        }
    }

    // =====================================================
    // DOTYCHCZASOWA LOGIKA ZAKUPÓW
    // =====================================================

    private void startShopping() {

        addBehaviour(new TickerBehaviour(this, 4000) {

            @Override
            protected void onTick() {

                if (purchasedCount >= TARGET_PURCHASES) {

                    System.out.println(">>> " + getLocalName()
                            + " zakupił komplet " + TARGET_PURCHASES
                            + " samochodów (pozostały budżet: "
                            + Math.round(budget)
                            + " PLN) i kończy działanie.");

                    stop();
                    return;
                }

                if (failedRounds >= MAX_FAILED_ROUNDS) {

                    System.out.println(">>> " + getLocalName()
                            + " kończy działanie — brak dostępnych aut "
                            + "w budżecie (" + Math.round(budget)
                            + " PLN). Kupiono: "
                            + purchasedCount + "/" + TARGET_PURCHASES);

                    stop();
                    return;
                }

                try {

                    DFAgentDescription template =
                            new DFAgentDescription();

                    ServiceDescription sd =
                            new ServiceDescription();

                    sd.setType("car-selling");
                    template.addServices(sd);

                    DFAgentDescription[] result =
                            DFService.search(myAgent, template);

                    if (result.length > 0) {

                        int requiredMinYear =
                                1975 + rand.nextInt(46);

                        String convId =
                                "car-trade-" + UUID.randomUUID();

                        ACLMessage cfp =
                                new ACLMessage(ACLMessage.CFP);

                        for (DFAgentDescription sellerDfd : result) {
                            cfp.addReceiver(sellerDfd.getName());
                        }

                        cfp.setConversationId(convId);
                        cfp.setContent(String.valueOf(requiredMinYear));

                        myAgent.send(cfp);

                        Car bestCar = null;
                        AID bestSeller = null;

                        double bestTotalCost = Double.MAX_VALUE;

                        MessageTemplate mt =
                                MessageTemplate.MatchConversationId(convId);

                        for (int i = 0; i < result.length; i++) {

                            ACLMessage reply =
                                    myAgent.blockingReceive(mt, 1500);

                            if (reply == null) break;

                            if (reply.getPerformative()
                                    == ACLMessage.PROPOSE) {

                                Car offeredCar =
                                        (Car) reply.getContentObject();

                                double cena = offeredCar.getCena();

                                double kosztDodatkowy =
                                        offeredCar.getKosztDodatkowy();

                                double kosztCalkowity =
                                        cena + kosztDodatkowy;

                                StringBuilder offerLog =
                                        new StringBuilder();

                                offerLog.append("\n[")
                                        .append(getLocalName())
                                        .append("] Oferta od ")
                                        .append(reply.getSender().getLocalName())
                                        .append(" (")
                                        .append(offeredCar.getId())
                                        .append(" - ")
                                        .append(offeredCar.getMarka())
                                        .append(" ")
                                        .append(offeredCar.getModel())
                                        .append(", rok ")
                                        .append(offeredCar.getRokProdukcji())
                                        .append("):\n")
                                        .append("[")
                                        .append(getLocalName())
                                        .append("] Cena: ")
                                        .append(Math.round(cena))
                                        .append(" PLN\n")
                                        .append("[")
                                        .append(getLocalName())
                                        .append("] Koszt dodatkowy: ")
                                        .append(Math.round(kosztDodatkowy))
                                        .append(" PLN\n")
                                        .append("[")
                                        .append(getLocalName())
                                        .append("] -----------------------\n")
                                        .append("[")
                                        .append(getLocalName())
                                        .append("] Koszt całkowity: ")
                                        .append(Math.round(kosztCalkowity))
                                        .append(" PLN");

                                synchronized (System.out) {
                                    System.out.println(offerLog);
                                }

                                if (kosztCalkowity > budget) {

                                    StringBuilder rejectLog =
                                            new StringBuilder();

                                    rejectLog.append("\n[")
                                            .append(getLocalName())
                                            .append("] ODRZUCONO ofertę "
                                                    + "(przekroczony budżet) - ")
                                            .append(offeredCar.getId())
                                            .append(" (")
                                            .append(offeredCar.getMarka())
                                            .append(" ")
                                            .append(offeredCar.getModel())
                                            .append("):\n")
                                            .append("Budżet: ")
                                            .append(Math.round(budget))
                                            .append(" PLN\n")
                                            .append("Cena: ")
                                            .append(Math.round(cena))
                                            .append(" PLN\n")
                                            .append("Opłaty: ")
                                            .append(Math.round(kosztDodatkowy))
                                            .append(" PLN\n")
                                            .append("-----------------------\n")
                                            .append("Razem: ")
                                            .append(Math.round(kosztCalkowity))
                                            .append(" PLN (Za drogo!)");

                                    synchronized (System.out) {
                                        System.out.println(rejectLog);
                                    }

                                    continue;
                                }

                                if (kosztCalkowity < bestTotalCost) {

                                    bestTotalCost = kosztCalkowity;
                                    bestCar = offeredCar;
                                    bestSeller = reply.getSender();

                                } else if (
                                        Double.compare(
                                                kosztCalkowity,
                                                bestTotalCost) == 0
                                ) {

                                    if (bestCar == null
                                            || cena < bestCar.getCena()) {

                                        bestCar = offeredCar;
                                        bestSeller = reply.getSender();
                                    }
                                }

                            } else if (reply.getPerformative()
                                    == ACLMessage.REFUSE) {

                                synchronized (System.out) {
                                    System.out.println("[" + getLocalName()
                                            + "] Odmowa od "
                                            + reply.getSender().getLocalName()
                                            + ": " + reply.getContent());
                                }
                            }
                        }

                        if (bestCar != null && bestSeller != null) {

                            ACLMessage accept =
                                    new ACLMessage(ACLMessage.ACCEPT_PROPOSAL);

                            accept.addReceiver(bestSeller);
                            accept.setConversationId(convId);
                            accept.setContent(bestCar.getId());

                            myAgent.send(accept);

                            ACLMessage reservation =
                                    myAgent.blockingReceive(mt, 2000);

                            if (reservation != null) {

                                if (reservation.getPerformative()
                                        == ACLMessage.INFORM
                                        && ("RESERVED:" + bestCar.getId())
                                        .equals(reservation.getContent())) {

                                    // Rezerwacja udana - potwierdzenie zakupu
                                    ACLMessage confirm =
                                            new ACLMessage(ACLMessage.CONFIRM);

                                    confirm.addReceiver(bestSeller);
                                    confirm.setConversationId(convId);
                                    confirm.setContent(bestCar.getId());

                                    myAgent.send(confirm);

                                    ACLMessage confirmReply =
                                            myAgent.blockingReceive(mt, 2000);

                                    if (confirmReply != null) {

                                        if (confirmReply.getPerformative()
                                                == ACLMessage.INFORM) {

                                            purchasedCount++;

                                            budget -= bestTotalCost;

                                            failedRounds = 0;

                                            System.out.println("+++ ["
                                                    + getLocalName()
                                                    + "] Kupiono auto ("
                                                    + purchasedCount + "/"
                                                    + TARGET_PURCHASES
                                                    + "): "
                                                    + bestCar.getMarka()
                                                    + " "
                                                    + bestCar.getModel()
                                                    + " (Koszt całkowity: "
                                                    + Math.round(bestTotalCost)
                                                    + " PLN). Pozostały budżet: "
                                                    + Math.round(budget)
                                                    + " PLN.");

                                            Map<String, Object> tx =
                                                    new HashMap<>();

                                            tx.put("buyer", getLocalName());
                                            tx.put("seller",
                                                    bestSeller.getLocalName());
                                            tx.put("carId", bestCar.getId());
                                            tx.put("marka", bestCar.getMarka());
                                            tx.put("model", bestCar.getModel());
                                            tx.put("cena", bestCar.getCena());
                                            tx.put("kosztDodatkowy",
                                                    bestCar.getKosztDodatkowy());
                                            tx.put("totalCost", bestTotalCost);
                                            tx.put("timestamp", new Date());

                                            DataService.sendToElastic(
                                                    "transactions",
                                                    UUID.randomUUID().toString(),
                                                    tx
                                            );

                                        } else if (confirmReply.getPerformative()
                                                == ACLMessage.FAILURE) {

                                            System.out.println("--- ["
                                                    + getLocalName()
                                                    + "] Nie udało się kupić auta: "
                                                    + confirmReply.getContent());
                                        }
                                    }

                                } else if (reservation.getPerformative()
                                        == ACLMessage.FAILURE) {

                                    System.out.println("--- ["
                                            + getLocalName()
                                            + "] SAMOCHÓD NIEDOSTĘPNY: "
                                            + reservation.getContent());
                                }
                            }

                        } else {

                            failedRounds++;

                            synchronized (System.out) {
                                System.out.println("[" + getLocalName()
                                        + "] Brak ofert mieszczących się "
                                        + "w budżecie ("
                                        + Math.round(budget)
                                        + " PLN) i kryteriach w tej rundzie.");
                            }
                        }
                    }

                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        });
    }
}
