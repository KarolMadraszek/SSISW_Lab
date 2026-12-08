package com.multiagentapp;

import jade.core.Agent;
import jade.core.behaviours.CyclicBehaviour;
import jade.core.behaviours.OneShotBehaviour;
import jade.domain.DFService;
import jade.domain.FIPAAgentManagement.DFAgentDescription;
import jade.domain.FIPAAgentManagement.ServiceDescription;
import jade.lang.acl.ACLMessage;
import jade.lang.acl.MessageTemplate;

import java.util.*;

public class AdvisorAgent extends Agent {

    private static final int KNN_NEIGHBORS = 10;
    private static final int HISTORICAL_USERS = 20;

    @Override
    protected void setup() {
        System.out.println("[" + getLocalName() + "] Agent doradca uruchomiony.");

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

        addBehaviour(new CyclicBehaviour() {
            @Override
            public void action() {
                ACLMessage msg = receive(MessageTemplate.MatchPerformative(ACLMessage.REQUEST));
                if (msg != null) {
                    final ACLMessage requestMessage = msg;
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
            AdvisorRequest request = (AdvisorRequest) msg.getContentObject();
            String buyerName = msg.getSender().getLocalName();

            List<Car> allCars = fetchAllAvailableCars();

            if (allCars.isEmpty()) {
                sendTopCars(msg, new ArrayList<>());
                return;
            }

            // CONTENT-BASED (TF-IDF + COSINE SIMILARITY)
            List<List<String>> documents = buildCarDocuments(allCars);
            Map<String, Integer> vocab = buildVocabulary(documents);
            double[] idf = computeIdf(documents, vocab);

            // Macierz TF-IDF: N_I x |vocab| (wiersze znormalizowane L2)
            double[][] tfidfMatrix = buildTfIdfMatrix(documents, vocab, idf);

            // Wektor profilu kupującego na podstawie zapytania AdvisorRequest
            List<String> queryTokens = buildQueryTokens(request);
            double[] userProfile = vectorizeAndNormalize(queryTokens, vocab, idf);

            // Podobieństwo cosinusowe profilu do każdego auta: cosine_similarity(profile, X)
            double[] cbScores = new double[allCars.size()];
            for (int i = 0; i < allCars.size(); i++) {
                cbScores[i] = cosineSimilarity(userProfile, tfidfMatrix[i]);
            }

            // ITEM-KNN (MACIERZ R -> S -> S_knn -> L @ S_knn.T)
            int nItems = allCars.size();
            int k = Math.min(KNN_NEIGHBORS, Math.max(1, nItems - 1));

            // Macierz ocen użytkowników R_train (HISTORICAL_USERS x nItems)
            double[][] ratingMatrix = buildSyntheticRatingMatrix(allCars);

            // Macierz podobieństw przedmiot-przedmiot S = cosine_similarity(R_train.T), przekątna = 0
            double[][] itemSim = computeItemSimilarityMatrix(ratingMatrix, nItems);

            // Sąsiedztwo — zachowujemy tylko K największych podobieństw w każdym wierszu (S_knn)
            double[][] sKnn = keepTopKNeighbors(itemSim, k);

            // Wektor L bieżącego kupującego (1 dla aut najlepiej pasujących do zapytania — profil początkowy)
            double[] likedVector = buildBuyerLikedVector(allCars, request, cbScores);

            // wynik(u, i) = suma podobieństw i do aut polubionych przez u (L @ S_knn.T)
            double[] rawKnnScores = new double[nItems];
            double maxKnn = 0.0;
            for (int i = 0; i < nItems; i++) {
                double sum = 0.0;
                for (int j = 0; j < nItems; j++) {
                    if (likedVector[j] > 0.0) {
                        sum += sKnn[i][j];
                    }
                }
                rawKnnScores[i] = sum;
                if (sum > maxKnn) {
                    maxKnn = sum;
                }
            }

            List<ScoredCar> candidates = new ArrayList<>();
            int rejectedCount = 0;

            for (int i = 0; i < nItems; i++) {
                Car car = allCars.get(i);
                double totalCost = car.getCena() + car.getKosztDodatkowy();

                String reqBody = request.getTypNadwozia();
                String carBody = car.getTypNadwozia();

                boolean correctBody = (reqBody == null || reqBody.isBlank())
                        || (carBody != null && !carBody.isBlank() && carBody.trim().equalsIgnoreCase(reqBody.trim()));
                boolean correctEngine = safeEqualsIgnoreCase(car.getTypSilnika(), request.getTypSilnika());
                boolean correctPrice = totalCost <= request.getMaksymalnaCena();
                boolean correctYear = car.getRokProdukcji() >= request.getMinimalnyRok();

                if (correctBody && correctEngine && correctPrice && correctYear) {
                    double cb = cbScores[i];
                    double knnNorm = (maxKnn > 0.0) ? (rawKnnScores[i] / maxKnn) : 0.0;
                    // 60% Content-Based TF-IDF + 40% ItemKNN
                    double finalScore = 0.6 * cb + 0.4 * knnNorm;
                    candidates.add(new ScoredCar(car, cb, knnNorm, finalScore));
                } else {
                    rejectedCount++;
                }
            }

            // Sortowanie: najwyższy wynik końcowy, następnie niższy koszt całkowity, następnie nowszy rok
            candidates.sort((a, b) -> {
                int scoreCmp = Double.compare(b.finalScore, a.finalScore);
                if (scoreCmp != 0) return scoreCmp;

                double costA = a.car.getCena() + a.car.getKosztDodatkowy();
                double costB = b.car.getCena() + b.car.getKosztDodatkowy();
                int costCmp = Double.compare(costA, costB);
                if (costCmp != 0) return costCmp;

                return Integer.compare(b.car.getRokProdukcji(), a.car.getRokProdukcji());
            });

            List<Car> topCars = new ArrayList<>();
            int limit = Math.min(3, candidates.size());

            StringBuilder log = new StringBuilder();
            log.append("\n================ [").append(getLocalName()).append("] REKOMENDACJE DLA ")
                    .append(buyerName).append(" ================\n")
                    .append("Kryteria: ").append(request.getTypNadwozia()).append(" | ")
                    .append(request.getTypSilnika()).append(" | max ")
                    .append(Math.round(request.getMaksymalnaCena())).append(" PLN | rok >= ")
                    .append(request.getMinimalnyRok()).append("\n")
                    .append("Pobrano ofert: ").append(nItems)
                    .append(" | Odrzucono: ").append(rejectedCount)
                    .append(" | Zakwalifikowano: ").append(candidates.size()).append("\n")
                    .append("Macierz TF-IDF (X): (").append(nItems).append(", ").append(vocab.size()).append(")")
                    .append(" | Macierz ItemKNN (S): (").append(nItems).append(", ").append(nItems)
                    .append("), K=").append(k).append("\n")
                    .append("---------- TOP 3 ----------");

            if (limit == 0) {
                log.append("\nBrak samochodów spełniających kryteria.");
            } else {
                for (int i = 0; i < limit; i++) {
                    ScoredCar sc = candidates.get(i);
                    Car car = sc.car;
                    double totalCost = car.getCena() + car.getKosztDodatkowy();
                    topCars.add(car);

                    log.append("\n").append(i + 1).append(". ")
                            .append(car.getMarka()).append(" ").append(car.getModel())
                            .append(" (").append(car.getId()).append(", ").append(car.getSprzedawca()).append(")")
                            .append("\n   Rok: ").append(car.getRokProdukcji())
                            .append(" | Nadwozie: ").append(car.getTypNadwozia())
                            .append(" | Silnik: ").append(car.getTypSilnika())
                            .append("\n   Cena: ").append(Math.round(car.getCena()))
                            .append(" PLN + Opłaty: ").append(Math.round(car.getKosztDodatkowy()))
                            .append(" PLN = Razem: ").append(Math.round(totalCost)).append(" PLN")
                            .append(String.format(Locale.US,
                                    "\n   Score: %.4f (Content-Based TF-IDF: %.4f | ItemKNN: %.4f)",
                                    sc.finalScore, sc.cbScore, sc.knnScore));
                }
            }
            log.append("\n========================================================================");

            synchronized (System.out) {
                System.out.println(log.toString());
            }

            sendTopCars(msg, topCars);

        } catch (Exception e) {
            e.printStackTrace();
            ACLMessage failure = msg.createReply();
            failure.setPerformative(ACLMessage.FAILURE);
            failure.setContent("Nie udało się przygotować rekomendacji.");
            send(failure);
        }
    }

    private List<Car> fetchAllAvailableCars() throws Exception {
        DFAgentDescription template = new DFAgentDescription();
        ServiceDescription sd = new ServiceDescription();
        sd.setType("car-selling");
        template.addServices(sd);

        DFAgentDescription[] sellers = DFService.search(this, template);
        List<Car> allCars = new ArrayList<>();

        if (sellers.length == 0) {
            return allCars;
        }

        String convId = "advisor-" + UUID.randomUUID();
        ACLMessage cfp = new ACLMessage(ACLMessage.CFP);
        for (DFAgentDescription seller : sellers) {
            cfp.addReceiver(seller.getName());
        }
        cfp.setConversationId(convId);
        cfp.setContent("ADVISOR_ALL");
        send(cfp);

        MessageTemplate mt = MessageTemplate.MatchConversationId(convId);
        Set<String> finishedSellers = new HashSet<>();

        while (finishedSellers.size() < sellers.length) {
            ACLMessage reply = blockingReceive(mt, 3000);
            if (reply == null) {
                break;
            }
            if (reply.getPerformative() == ACLMessage.PROPOSE) {
                allCars.add((Car) reply.getContentObject());
            } else if (reply.getPerformative() == ACLMessage.INFORM && "END".equals(reply.getContent())) {
                finishedSellers.add(reply.getSender().getName());
            }
        }
        return allCars;
    }

    private List<List<String>> buildCarDocuments(List<Car> cars) {
        double minCost = Double.MAX_VALUE, maxCost = Double.MIN_VALUE;
        int minYear = Integer.MAX_VALUE, maxYear = Integer.MIN_VALUE;

        for (Car c : cars) {
            double total = c.getCena() + c.getKosztDodatkowy();
            minCost = Math.min(minCost, total);
            maxCost = Math.max(maxCost, total);
            minYear = Math.min(minYear, c.getRokProdukcji());
            maxYear = Math.max(maxYear, c.getRokProdukcji());
        }

        List<List<String>> docs = new ArrayList<>(cars.size());
        for (Car c : cars) {
            List<String> tokens = new ArrayList<>();
            tokens.add("nadwozie:" + safeLower(c.getTypNadwozia()));
            tokens.add("silnik:" + safeLower(c.getTypSilnika()));
            tokens.add("marka:" + safeLower(c.getMarka()));

            double total = c.getCena() + c.getKosztDodatkowy();
            double costRatio = (maxCost > minCost) ? (total - minCost) / (maxCost - minCost) : 0.0;
            if (costRatio <= 0.33) {
                tokens.add("cena:niska");
            } else if (costRatio <= 0.66) {
                tokens.add("cena:srednia");
            } else {
                tokens.add("cena:wysoka");
            }

            if (c.getKosztDodatkowy() <= 2000) {
                tokens.add("oplaty:niskie");
            } else if (c.getKosztDodatkowy() <= 3500) {
                tokens.add("oplaty:srednie");
            } else {
                tokens.add("oplaty:wysokie");
            }

            double yearRatio = (maxYear > minYear) ? (double) (c.getRokProdukcji() - minYear) / (maxYear - minYear) : 1.0;
            if (yearRatio >= 0.66) {
                tokens.add("rok:nowy");
            } else if (yearRatio >= 0.33) {
                tokens.add("rok:sredni");
            } else {
                tokens.add("rok:starszy");
            }

            docs.add(tokens);
        }
        return docs;
    }

    private List<String> buildQueryTokens(AdvisorRequest req) {
        List<String> tokens = new ArrayList<>();
        tokens.add("nadwozie:" + safeLower(req.getTypNadwozia()));
        tokens.add("silnik:" + safeLower(req.getTypSilnika()));
        tokens.add("cena:niska");
        tokens.add("oplaty:niskie");
        tokens.add("rok:nowy");
        return tokens;
    }

    private Map<String, Integer> buildVocabulary(List<List<String>> docs) {
        Map<String, Integer> vocab = new LinkedHashMap<>();
        for (List<String> doc : docs) {
            for (String token : doc) {
                vocab.putIfAbsent(token, vocab.size());
            }
        }
        return vocab;
    }

    private double[] computeIdf(List<List<String>> docs, Map<String, Integer> vocab) {
        int nDocs = docs.size();
        int[] df = new int[vocab.size()];
        for (List<String> doc : docs) {
            Set<String> unique = new HashSet<>(doc);
            for (String token : unique) {
                Integer idx = vocab.get(token);
                if (idx != null) df[idx]++;
            }
        }
        // IDF = log((1 + N) / (1 + df)) + 1
        double[] idf = new double[vocab.size()];
        for (int j = 0; j < idf.length; j++) {
            idf[j] = Math.log((1.0 + nDocs) / (1.0 + df[j])) + 1.0;
        }
        return idf;
    }

    private double[][] buildTfIdfMatrix(List<List<String>> docs, Map<String, Integer> vocab, double[] idf) {
        double[][] matrix = new double[docs.size()][vocab.size()];
        for (int i = 0; i < docs.size(); i++) {
            matrix[i] = vectorizeAndNormalize(docs.get(i), vocab, idf);
        }
        return matrix;
    }

    private double[] vectorizeAndNormalize(List<String> tokens, Map<String, Integer> vocab, double[] idf) {
        double[] vec = new double[vocab.size()];
        for (String token : tokens) {
            Integer idx = vocab.get(token);
            if (idx != null) {
                vec[idx] += 1.0;
            }
        }
        double normSq = 0.0;
        for (int j = 0; j < vec.length; j++) {
            if (vec[j] > 0.0) {
                vec[j] *= idf[j];
                normSq += vec[j] * vec[j];
            }
        }
        double norm = Math.sqrt(normSq);
        if (norm > 0.0) {
            for (int j = 0; j < vec.length; j++) {
                vec[j] /= norm;
            }
        }
        return vec;
    }

    // ITEM-KNN (MACIERZ R, S, S_knn)
    private double[][] buildSyntheticRatingMatrix(List<Car> cars) {
        // Deterministyczna historia ocen 20 klientów o zróżnicowanych preferencjach
        Random rng = new Random(42);
        String[] bodyPrefs = {"suv", "sedan", "hatchback", "kombi"};
        String[] enginePrefs = {"benzyna", "olej napędowy", "diesel", "hybryda"};

        double[][] r = new double[HISTORICAL_USERS][cars.size()];

        for (int u = 0; u < HISTORICAL_USERS; u++) {
            String prefBody = bodyPrefs[u % bodyPrefs.length];
            String prefEngine = enginePrefs[(u / 2) % enginePrefs.length];
            double prefBudget = 80000.0 + (u % 5) * 45000.0;
            int prefMinYear = 2000 + (u % 5) * 5;

            for (int i = 0; i < cars.size(); i++) {
                // Rzadkość macierzy (~60% ocenionych pozycji)
                if (rng.nextDouble() > 0.65) {
                    continue;
                }
                Car c = cars.get(i);
                double score = 1.0;
                if (safeLower(c.getTypNadwozia()).equals(prefBody)) score += 1.5;
                if (safeLower(c.getTypSilnika()).contains(prefEngine)) score += 1.0;
                if (c.getCena() + c.getKosztDodatkowy() <= prefBudget) score += 1.0;
                if (c.getRokProdukcji() >= prefMinYear) score += 0.5;

                r[u][i] = Math.min(5.0, Math.round(score));
            }
        }
        return r;
    }

    private double[][] computeItemSimilarityMatrix(double[][] ratingMatrix, int nItems) {
        int nUsers = ratingMatrix.length;
        // Transpozycja R_train.T -> kolumna auta jako wektor ocen
        double[][] itemVectors = new double[nItems][nUsers];
        for (int u = 0; u < nUsers; u++) {
            for (int i = 0; i < nItems; i++) {
                itemVectors[i][u] = ratingMatrix[u][i];
            }
        }

        double[][] sim = new double[nItems][nItems];
        for (int i = 0; i < nItems; i++) {
            sim[i][i] = 0.0;
            for (int j = i + 1; j < nItems; j++) {
                double s = cosineSimilarity(itemVectors[i], itemVectors[j]);
                sim[i][j] = s;
                sim[j][i] = s;
            }
        }
        return sim;
    }

    private double[][] keepTopKNeighbors(double[][] sim, int k) {
        int n = sim.length;
        double[][] sKnn = new double[n][n];

        for (int i = 0; i < n; i++) {
            Integer[] indices = new Integer[n];
            for (int j = 0; j < n; j++) indices[j] = j;

            final int row = i;
            Arrays.sort(indices, (a, b) -> Double.compare(sim[row][b], sim[row][a]));

            for (int rank = 0; rank < Math.min(k, n); rank++) {
                int col = indices[rank];
                sKnn[i][col] = sim[i][col];
            }
        }
        return sKnn;
    }

    private double[] buildBuyerLikedVector(List<Car> cars, AdvisorRequest req, double[] cbScores) {
        double[] liked = new double[cars.size()];
        int likedCount = 0;

        for (int i = 0; i < cars.size(); i++) {
            Car c = cars.get(i);
            double total = c.getCena() + c.getKosztDodatkowy();
            boolean matchesBody = safeEqualsIgnoreCase(c.getTypNadwozia(), req.getTypNadwozia());
            boolean matchesEngine = safeEqualsIgnoreCase(c.getTypSilnika(), req.getTypSilnika());
            if (matchesBody && matchesEngine && total <= req.getMaksymalnaCena() && cbScores[i] >= 0.45) {
                liked[i] = 1.0;
                likedCount++;
            }
        }

        // Awaryjnie: jeśli żaden nie przekroczył progu, to wtedy 3 najwyższe wyniki CB jako wzorce
        if (likedCount == 0 && !cars.isEmpty()) {
            Integer[] idx = new Integer[cars.size()];
            for (int i = 0; i < cars.size(); i++) idx[i] = i;
            Arrays.sort(idx, (a, b) -> Double.compare(cbScores[b], cbScores[a]));
            for (int r = 0; r < Math.min(3, cars.size()); r++) {
                liked[idx[r]] = 1.0;
            }
        }
        return liked;
    }

    private double cosineSimilarity(double[] a, double[] b) {
        double dot = 0.0, normA = 0.0, normB = 0.0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            normA += a[i] * a[i];
            normB += b[i] * b[i];
        }
        if (normA == 0.0 || normB == 0.0) return 0.0;
        return dot / (Math.sqrt(normA) * Math.sqrt(normB));
    }

    private void sendTopCars(ACLMessage originalMsg, List<Car> topCars) throws Exception {
        ACLMessage response = originalMsg.createReply();
        response.setPerformative(ACLMessage.INFORM);
        response.setContentObject(new ArrayList<>(topCars));
        send(response);
    }

    private String safeLower(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private boolean safeEqualsIgnoreCase(String a, String b) {
        if (a == null || b == null) return false;
        return a.trim().equalsIgnoreCase(b.trim());
    }

    private static class ScoredCar {
        final Car car;
        final double cbScore;
        final double knnScore;
        final double finalScore;

        ScoredCar(Car car, double cbScore, double knnScore, double finalScore) {
            this.car = car;
            this.cbScore = cbScore;
            this.knnScore = knnScore;
            this.finalScore = finalScore;
        }
    }

    @Override
    protected void takeDown() {
        try {
            DFService.deregister(this);
        } catch (Exception e) {
            e.printStackTrace();
        }
        System.out.println("[" + getLocalName() + "] Agent doradca zakończył działanie.");
    }
}