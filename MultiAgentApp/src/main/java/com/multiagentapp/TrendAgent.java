package com.multiagentapp;

import jade.core.Agent;
import jade.core.behaviours.CyclicBehaviour;
import jade.core.behaviours.TickerBehaviour;
import jade.domain.DFService;
import jade.domain.FIPAAgentManagement.DFAgentDescription;
import jade.domain.FIPAAgentManagement.ServiceDescription;
import jade.lang.acl.ACLMessage;

import java.util.*;

/**
 * JADE agent responsible for analyzing sales data, identifying the most popular
 * vehicle segments/models/engines, and tracking price trends over time.
 */
public class TrendAgent extends Agent {

    public static final String SERVICE_TYPE = "car-trends";
    private static final int REPORT_EVERY_N_SALES = 3;

    private final List<TrendPayload> salesHistory = new ArrayList<>();
    private int lastPrintedSaleCount = 0;

    @Override
    protected void setup() {
        System.out.println("[" + getLocalName() + "] Agent analizy rynku i trendów uruchomiony.");

        DFAgentDescription dfd = new DFAgentDescription();
        dfd.setName(getAID());
        ServiceDescription sd = new ServiceDescription();
        sd.setType(SERVICE_TYPE);
        sd.setName("JADE-car-trends");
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
                handleMessage(msg);
            }
        });

        addBehaviour(new TickerBehaviour(this, 10000) {
            @Override
            protected void onTick() {
                if (salesHistory.size() > lastPrintedSaleCount) {
                    printReport();
                }
            }
        });
    }

    private void handleMessage(ACLMessage msg) {
        try {
            Object obj = msg.getContentObject();
            if (!(obj instanceof TrendPayload payload) || payload.getAction() == null) {
                if (msg.getPerformative() == ACLMessage.REQUEST) {
                    sendFailure(msg, "Niepoprawny komunikat analizy trendów.");
                }
                return;
            }

            switch (payload.getAction()) {
                case RECORD_SALE -> handleRecordSale(msg, payload);
                case QUERY_REPORT -> handleQueryReport(msg);
            }
        } catch (Exception e) {
            e.printStackTrace();
            if (msg.getPerformative() == ACLMessage.REQUEST) {
                sendFailure(msg, "Błąd analizy trendów: " + e.getMessage());
            }
        }
    }

    private void handleRecordSale(ACLMessage msg, TrendPayload sale) throws Exception {
        salesHistory.add(sale);

        if (msg.getPerformative() == ACLMessage.REQUEST) {
            ACLMessage ack = msg.createReply();
            ack.setPerformative(ACLMessage.INFORM);
            ack.setContent("RECORDED:" + salesHistory.size());
            send(ack);
        }

        TrendPayload.MarketTrendReport report = buildReport();
        publishToElastic(report);

        if (salesHistory.size() % REPORT_EVERY_N_SALES == 0) {
            printReport(report);
        }
    }

    private void handleQueryReport(ACLMessage msg) throws Exception {
        TrendPayload.MarketTrendReport report = buildReport();
        ACLMessage reply = msg.createReply();
        reply.setPerformative(ACLMessage.INFORM);
        reply.setContentObject(report);
        send(reply);
    }

    private void printReport() {
        printReport(buildReport());
    }

    private void printReport(TrendPayload.MarketTrendReport report) {
        lastPrintedSaleCount = salesHistory.size();
        synchronized (System.out) {
            System.out.println(report.getFormattedReport());
        }
    }

    private void publishToElastic(TrendPayload.MarketTrendReport report) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("totalTransactions", report.getTotalTransactions());
        doc.put("mostPopularBodyType", report.getMostPopularBodyType());
        doc.put("mostPopularModel", report.getMostPopularModel());
        doc.put("mostPopularEngineType", report.getMostPopularEngineType());
        doc.put("overallAveragePrice", report.getOverallAveragePrice());
        doc.put("averagePriceByBodyType", report.getAveragePriceByBodyType());
        doc.put("trendMessages", report.getTrendMessages());
        doc.put("timestamp", new Date());
        DataService.sendToElastic("trends", "latest-market-report", doc);
    }

    private TrendPayload.MarketTrendReport buildReport() {
        TrendPayload.MarketTrendReport report = new TrendPayload.MarketTrendReport();
        report.setTotalTransactions(salesHistory.size());

        if (salesHistory.isEmpty()) {
            report.setFormattedReport("\n[" + getLocalName() + "] Brak zarejestrowanych transakcji do analizy.");
            return report;
        }

        Map<String, Integer> bodyCounts = new LinkedHashMap<>();
        Map<String, Integer> modelCounts = new LinkedHashMap<>();
        Map<String, Integer> engineCounts = new LinkedHashMap<>();
        Map<String, List<Double>> pricesByBody = new LinkedHashMap<>();
        double totalSum = 0.0;

        for (TrendPayload sale : salesHistory) {
            String body = normalizeOrDefault(sale.getTypNadwozia(), "Nieznane");
            String model = (normalizeOrDefault(sale.getMarka(), "") + " "
                    + normalizeOrDefault(sale.getModel(), "")).trim();
            if (model.isEmpty()) {
                model = "Nieznany";
            }
            String engine = normalizeOrDefault(sale.getTypSilnika(), "Nieznany");
            double price = sale.getCenaWynegocjowana() > 0 ? sale.getCenaWynegocjowana() : sale.getCenaKatalogowa();

            bodyCounts.merge(body, 1, Integer::sum);
            modelCounts.merge(model, 1, Integer::sum);
            engineCounts.merge(engine, 1, Integer::sum);
            pricesByBody.computeIfAbsent(body, k -> new ArrayList<>()).add(price);
            totalSum += price;
        }

        Map.Entry<String, Integer> topBody = findMaxEntry(bodyCounts);
        Map.Entry<String, Integer> topModel = findMaxEntry(modelCounts);
        Map.Entry<String, Integer> topEngine = findMaxEntry(engineCounts);

        report.setMostPopularBodyType(topBody.getKey());
        report.setMostPopularBodyCount(topBody.getValue());
        report.setMostPopularModel(topModel.getKey());
        report.setMostPopularModelCount(topModel.getValue());
        report.setMostPopularEngineType(topEngine.getKey());
        report.setMostPopularEngineCount(topEngine.getValue());
        report.setOverallAveragePrice(Math.round(totalSum / salesHistory.size()));

        Map<String, Double> avgByBody = new LinkedHashMap<>();
        for (Map.Entry<String, List<Double>> e : pricesByBody.entrySet()) {
            avgByBody.put(e.getKey(), (double) Math.round(average(e.getValue())));
        }
        report.setAveragePriceByBodyType(avgByBody);

        Map<String, Map<String, Double>> periodSeries = analyzePriceChangesOverTime(report.getTrendMessages());
        report.setPeriodPricesByBodyType(periodSeries);

        String formatted = formatReportText(report);
        report.setFormattedReport(formatted);
        return report;
    }

    private Map<String, Map<String, Double>> analyzePriceChangesOverTime(List<String> trendMessages) {
        boolean hasExplicitPeriods = hasMultipleExplicitPeriods();

        Map<String, Map<String, List<Double>>> bodyPeriodPrices = new LinkedHashMap<>();
        Map<String, List<Double>> overallPeriodPrices = new LinkedHashMap<>();

        int n = salesHistory.size();
        int windowCount = Math.min(3, n);

        for (int i = 0; i < n; i++) {
            TrendPayload sale = salesHistory.get(i);
            String body = normalizeOrDefault(sale.getTypNadwozia(), "Nieznane");
            double price = sale.getCenaWynegocjowana() > 0 ? sale.getCenaWynegocjowana() : sale.getCenaKatalogowa();

            String period;
            if (hasExplicitPeriods) {
                period = normalizeOrDefault(sale.getPeriodLabel(), "Bieżący okres");
            } else if (windowCount >= 2) {
                int bucket = Math.min(windowCount - 1, (i * windowCount) / n);
                period = "Etap " + (bucket + 1);
            } else {
                period = "Etap 1";
            }

            bodyPeriodPrices
                    .computeIfAbsent(body, k -> new LinkedHashMap<>())
                    .computeIfAbsent(period, k -> new ArrayList<>())
                    .add(price);
            overallPeriodPrices
                    .computeIfAbsent(period, k -> new ArrayList<>())
                    .add(price);
        }

        Map<String, Map<String, Double>> result = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, List<Double>>> bodyEntry : bodyPeriodPrices.entrySet()) {
            Map<String, Double> periodAvgs = new LinkedHashMap<>();
            for (Map.Entry<String, List<Double>> p : bodyEntry.getValue().entrySet()) {
                periodAvgs.put(p.getKey(), (double) Math.round(average(p.getValue())));
            }
            result.put(bodyEntry.getKey(), periodAvgs);

            if (periodAvgs.size() >= 2) {
                String direction = describeTrendDirection(new ArrayList<>(periodAvgs.values()));
                trendMessages.add("Średnia cena " + pluralBodyLabel(bodyEntry.getKey()) + " " + direction + ".");
            }
        }

        if (overallPeriodPrices.size() >= 2) {
            List<Double> overallAvgs = new ArrayList<>();
            for (List<Double> prices : overallPeriodPrices.values()) {
                overallAvgs.add((double) Math.round(average(prices)));
            }
            String overallDir = describeTrendDirection(overallAvgs);
            trendMessages.add("Ogólna średnia cena transakcji " + overallDir + ".");
        }

        return result;
    }

    private boolean hasMultipleExplicitPeriods() {
        Set<String> explicit = new LinkedHashSet<>();
        for (TrendPayload s : salesHistory) {
            if (s.getPeriodLabel() != null && !s.getPeriodLabel().isBlank()) {
                explicit.add(s.getPeriodLabel().trim());
            }
        }
        return explicit.size() >= 2;
    }

    private String describeTrendDirection(List<Double> orderedAverages) {
        double first = orderedAverages.get(0);
        double last = orderedAverages.get(orderedAverages.size() - 1);
        if (first <= 0.0) {
            return "utrzymuje się na stabilnym poziomie";
        }
        double changeRatio = (last - first) / first;
        if (changeRatio > 0.01) {
            return "wzrasta";
        } else if (changeRatio < -0.01) {
            return "spada";
        }
        return "utrzymuje się na stabilnym poziomie";
    }

    private String pluralBodyLabel(String bodyType) {
        String lower = bodyType.trim().toLowerCase(Locale.ROOT);
        return switch (lower) {
            case "suv" -> "SUV-ów";
            case "sedan" -> "sedanów";
            case "hatchback" -> "hatchbacków";
            case "kombi" -> "kombi";
            default -> "aut typu " + bodyType;
        };
    }

    private String formatReportText(TrendPayload.MarketTrendReport report) {
        StringBuilder sb = new StringBuilder();
        sb.append("\n================ [").append(getLocalName()).append("] ANALIZA RYNKU I TRENDÓW ================")
                .append("\nLiczba przeanalizowanych transakcji: ").append(report.getTotalTransactions())
                .append("\nNajpopularniejsze nadwozie: ").append(report.getMostPopularBodyType())
                .append(" (").append(report.getMostPopularBodyCount()).append(")")
                .append("\nNajpopularniejszy model: ").append(report.getMostPopularModel())
                .append(" (").append(report.getMostPopularModelCount()).append(")")
                .append("\nNajczęściej wybierany silnik: ").append(report.getMostPopularEngineType())
                .append(" (").append(report.getMostPopularEngineCount()).append(")");

        for (Map.Entry<String, Double> e : report.getAveragePriceByBodyType().entrySet()) {
            sb.append("\nŚrednia cena ").append(e.getKey()).append(": ")
                    .append(Math.round(e.getValue())).append(" PLN");
        }
        sb.append("\nOgólna średnia cena sprzedaży: ")
                .append(Math.round(report.getOverallAveragePrice())).append(" PLN");

        if (!report.getPeriodPricesByBodyType().isEmpty()) {
            sb.append("\n--- Zmiany cen w czasie ---");
            for (Map.Entry<String, Map<String, Double>> bodyEntry : report.getPeriodPricesByBodyType().entrySet()) {
                if (bodyEntry.getValue().size() >= 2) {
                    sb.append("\n").append(bodyEntry.getKey()).append(":");
                    for (Map.Entry<String, Double> p : bodyEntry.getValue().entrySet()) {
                        sb.append(" ").append(p.getKey()).append(": ")
                                .append(Math.round(p.getValue())).append(" PLN |");
                    }
                }
            }
        }

        if (!report.getTrendMessages().isEmpty()) {
            sb.append("\n--- Wnioski trendowe ---");
            for (String line : report.getTrendMessages()) {
                sb.append("\n-> ").append(line);
            }
        }
        sb.append("\n===========================================================================");
        return sb.toString();
    }

    private Map.Entry<String, Integer> findMaxEntry(Map<String, Integer> map) {
        Map.Entry<String, Integer> best = null;
        for (Map.Entry<String, Integer> e : map.entrySet()) {
            if (best == null || e.getValue() > best.getValue()) {
                best = e;
            }
        }
        return best;
    }

    private double average(List<Double> values) {
        if (values == null || values.isEmpty()) return 0.0;
        double sum = 0.0;
        for (double v : values) sum += v;
        return sum / values.size();
    }

    private String normalizeOrDefault(String value, String fallback) {
        return (value == null || value.isBlank()) ? fallback : value.trim();
    }

    private void sendFailure(ACLMessage msg, String reason) {
        ACLMessage fail = msg.createReply();
        fail.setPerformative(ACLMessage.FAILURE);
        fail.setContent(reason);
        send(fail);
    }

    @Override
    protected void takeDown() {
        if (salesHistory.size() > lastPrintedSaleCount) {
            printReport();
        }
        try {
            DFService.deregister(this);
        } catch (Exception e) {
            e.printStackTrace();
        }
        System.out.println("[" + getLocalName() + "] Agent analizy rynku zakończył działanie.");
    }
}
