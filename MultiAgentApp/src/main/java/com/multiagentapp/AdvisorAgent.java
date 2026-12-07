
package com.multiagentapp;

import jade.core.Agent;
import jade.core.AID;
import jade.core.behaviours.CyclicBehaviour;
import jade.core.behaviours.OneShotBehaviour;
import jade.domain.DFService;
import jade.domain.FIPAAgentManagement.DFAgentDescription;
import jade.domain.FIPAAgentManagement.ServiceDescription;
import jade.lang.acl.ACLMessage;
import jade.lang.acl.MessageTemplate;

import java.util.*;

public class AdvisorAgent extends Agent {

    @Override
    protected void setup() {
        System.out.println("[" + getLocalName() + "] Agent doradca uruchomiony.");

        // Rejestracja agenta w DF
        DFAgentDescription dfd = new DFAgentDescription();
        dfd.setName(getAID());

        ServiceDescription sd = new ServiceDescription();
        sd.setType("car-advisor");
        sd.setName("JADE-car-advisor");

        dfd.addServices(sd);

        try {
            DFService.register(this, dfd);
        } catch (Exception e) {
            e.printStackTrace();
        }

        // Odbieranie zapytań od kupujących
        addBehaviour(new CyclicBehaviour() {
            @Override
            public void action() {
                ACLMessage msg = receive(
                        MessageTemplate.MatchPerformative(ACLMessage.REQUEST)
                );

                if (msg != null) {
                    ACLMessage requestMessage = msg;

                    myAgent.addBehaviour(new OneShotBehaviour() {
                        @Override
                        public void action() {
                            handleRequest(requestMessage);
                        }
                    });
                } else {
                    block();
                }
            }
        });
    }

    private void handleRequest(ACLMessage msg) {
        try {
            AdvisorRequest request =
                    (AdvisorRequest) msg.getContentObject();

            System.out.println("\n[" + getLocalName()
                    + "] Otrzymano zapytanie o samochód.");

            System.out.println("Typ nadwozia: "
                    + request.getTypNadwozia());

            System.out.println("Silnik: "
                    + request.getTypSilnika());

            System.out.println("Maksymalna cena: "
                    + request.getMaksymalnaCena() + " PLN");

            System.out.println("Minimalny rok: "
                    + request.getMinimalnyRok());

            // Wyszukiwanie sprzedawców
            DFAgentDescription template = new DFAgentDescription();
            ServiceDescription sd = new ServiceDescription();

            sd.setType("car-selling");
            template.addServices(sd);

            DFAgentDescription[] sellers =
                    DFService.search(this, template);

            List<Car> allCars = new ArrayList<>();

            if (sellers.length > 0) {
                String convId = "advisor-" + UUID.randomUUID();

                ACLMessage cfp = new ACLMessage(ACLMessage.CFP);

                for (DFAgentDescription seller : sellers) {
                    cfp.addReceiver(seller.getName());
                }

                cfp.setConversationId(convId);
                cfp.setContent("ADVISOR_ALL");

                this.send(cfp);

                // Odbieranie ofert od wszystkich sprzedawców
                MessageTemplate mt =
                        MessageTemplate.MatchConversationId(convId);

                Set<String> finishedSellers = new HashSet<>();

                while (finishedSellers.size() < sellers.length) {
                    ACLMessage reply = this.blockingReceive(mt, 10000);

                    if (reply == null) {
                        System.out.println(
                                "[AdvisorAgent] Timeout podczas pobierania ofert."
                        );
                        break;
                    }

                    if (reply.getPerformative() == ACLMessage.PROPOSE) {
                        Car car = (Car) reply.getContentObject();
                        allCars.add(car);

                    } else if (reply.getPerformative() == ACLMessage.INFORM
                            && "END".equals(reply.getContent())) {

                        finishedSellers.add(
                                reply.getSender().getName()
                        );
                    }
                }
            }

            System.out.println("\n[" + getLocalName()
                    + "] Pobrano ofert: " + allCars.size());

            // Filtrowanie i ocenianie ofert
            List<ScoredCar> recommendations = new ArrayList<>();

            for (Car car : allCars) {

                double totalCost =
                        car.getCena() + car.getKosztDodatkowy();

                boolean correctBody =
                        car.getTypNadwozia().equalsIgnoreCase(
                                request.getTypNadwozia()
                        );

                boolean correctEngine =
                        car.getTypSilnika().equalsIgnoreCase(
                                request.getTypSilnika()
                        );

                boolean correctPrice =
                        totalCost <= request.getMaksymalnaCena();

                boolean correctYear =
                        car.getRokProdukcji() >= request.getMinimalnyRok();

                if (correctBody && correctEngine
                        && correctPrice && correctYear) {

                    recommendations.add(new ScoredCar(car));
                } else {
                    System.out.println(
                            "[AdvisorAgent] Odrzucono: "
                                    + car.getMarka() + " " + car.getModel()
                    );
                }
            }

            // Wyznaczenie zakresu lat do punktacji
            int maxYear = request.getMinimalnyRok();

            for (ScoredCar item : recommendations) {
                maxYear = Math.max(
                        maxYear,
                        item.car.getRokProdukcji()
                );
            }

            // Obliczanie punktacji
            for (ScoredCar item : recommendations) {

                double totalCost =
                        item.car.getCena() + item.car.getKosztDodatkowy();

                // Cena: maksymalnie 70 punktów
                double priceScore =
                        70.0 * (request.getMaksymalnaCena() - totalCost)
                                / request.getMaksymalnaCena();

                // Rok: maksymalnie 30 punktów
                double yearScore = 30.0;

                if (maxYear > request.getMinimalnyRok()) {
                    yearScore = 30.0 *
                            (item.car.getRokProdukcji()
                                    - request.getMinimalnyRok())
                            / (maxYear - request.getMinimalnyRok());
                }

                item.score = priceScore + yearScore;
            }

            // Sortowanie: najwięcej punktów, następnie niższa cena
            recommendations.sort((a, b) -> {
                int scoreComparison =
                        Double.compare(b.score, a.score);

                if (scoreComparison != 0) {
                    return scoreComparison;
                }

                double costA =
                        a.car.getCena() + a.car.getKosztDodatkowy();

                double costB =
                        b.car.getCena() + b.car.getKosztDodatkowy();

                int costComparison =
                        Double.compare(costA, costB);

                if (costComparison != 0) {
                    return costComparison;
                }

                return Integer.compare(
                        b.car.getRokProdukcji(),
                        a.car.getRokProdukcji()
                );
            });

            // Wyświetlanie TOP 3
            System.out.println("\n========== TOP 3 REKOMENDACJE ==========");

            List<Car> topCars = new ArrayList<>();

            int limit = Math.min(3, recommendations.size());

            for (int i = 0; i < limit; i++) {
                ScoredCar item = recommendations.get(i);
                Car car = item.car;

                double totalCost =
                        car.getCena() + car.getKosztDodatkowy();

                topCars.add(car);

                System.out.println("\n" + (i + 1) + ". "
                        + car.getMarka() + " " + car.getModel());

                System.out.println("Rok: "
                        + car.getRokProdukcji());

                System.out.println("Cena: "
                        + Math.round(car.getCena()) + " PLN");

                System.out.println("Koszt dodatkowy: "
                        + Math.round(car.getKosztDodatkowy()) + " PLN");

                System.out.println("Koszt całkowity: "
                        + Math.round(totalCost) + " PLN");

                System.out.println("Ocena: "
                        + String.format("%.2f", item.score) + " pkt");
            }

            if (topCars.isEmpty()) {
                System.out.println(
                        "Brak samochodów spełniających kryteria."
                );
            }

            System.out.println("\n========================================");

            // Wysłanie TOP 3 do kupującego
            ACLMessage response = msg.createReply();

            response.setPerformative(ACLMessage.INFORM);
            response.setContentObject((ArrayList<Car>) topCars);

            send(response);

        } catch (Exception e) {
            e.printStackTrace();

            ACLMessage failure = msg.createReply();
            failure.setPerformative(ACLMessage.FAILURE);
            failure.setContent("Nie udało się przygotować rekomendacji.");

            send(failure);
        }
    }

    private static class ScoredCar {
        Car car;
        double score;

        ScoredCar(Car car) {
            this.car = car;
        }
    }

    @Override
    protected void takeDown() {
        try {
            DFService.deregister(this);
        } catch (Exception e) {
            e.printStackTrace();
        }

        System.out.println("[" + getLocalName()
                + "] Agent doradca zakończył działanie.");
    }
}
