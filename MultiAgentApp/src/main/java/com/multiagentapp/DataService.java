package com.multiagentapp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import java.io.File;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.*;

public class DataService {
    private static final String ELASTIC_URL = "http://localhost:9200";
    private static final String ELASTIC_USER = "elastic";
    private static final String ELASTIC_PASS = "123456";
    private static final String JSON_FILE_NAME = "pojazdy-oczyszczone.json";

    private static final HttpClient httpClient = createTrustAllHttpClient();
    private static final ObjectMapper mapper = new ObjectMapper();
    private static List<Car> cachedVehicles = null;

    private static HttpClient createTrustAllHttpClient() {
        try {
            TrustManager[] trustAllCerts = new TrustManager[]{
                    new X509TrustManager() {
                        public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
                        public void checkClientTrusted(X509Certificate[] certs, String authType) {}
                        public void checkServerTrusted(X509Certificate[] certs, String authType) {}
                    }
            };
            SSLContext sslContext = SSLContext.getInstance("TLS");
            sslContext.init(null, trustAllCerts, new SecureRandom());
            return HttpClient.newBuilder().sslContext(sslContext).build();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    public static List<Car> generateCarsForSeller(String sellerName, int sellerIndex) {
        List<Car> cars = new ArrayList<>();
        List<Car> fetchedVehicles = loadCarsFromJson();

        Random rand = new Random();
        for (int i = 1; i <= 8; i++) {
            int globalCarNumber = (sellerIndex - 1) * 8 + i;
            String carId = String.format("CAR-%03d", globalCarNumber);

            String marka, model, typNadwozia, typSilnika;
            int pojemnosc, rok, moc;

            if (!fetchedVehicles.isEmpty()) {
                Car template = fetchedVehicles.get(rand.nextInt(fetchedVehicles.size()));
                marka = template.getMarka();
                model = template.getModel();
                typNadwozia = template.getTypNadwozia();
                typSilnika = template.getTypSilnika();
                pojemnosc = template.getPojemnoscSilnika();
                rok = template.getRokProdukcji();
                moc = template.getMoc();
            } else {
                marka = "Toyota"; model = "RAV4"; typNadwozia = "SUV";
                typSilnika = "benzyna"; pojemnosc = 1998; rok = 2022; moc = 175;
            }

            double cena = Math.max(3000.0, 5000 + (rok - 1975) * 2000 + rand.nextInt(5000));
            double kosztDodatkowy = 1000 + rand.nextInt(4000);

            Car car = new Car(carId, marka, model, typNadwozia, typSilnika, pojemnosc, rok, cena, kosztDodatkowy, moc, sellerName);
            cars.add(car);

            sendToElastic("cars", carId, car);
        }
        return cars;
    }

    private static synchronized List<Car> loadCarsFromJson() {
        if (cachedVehicles != null && !cachedVehicles.isEmpty()) {
            return cachedVehicles;
        }

        List<Car> list = new ArrayList<>();
        try {
            String content = readFileAsString();
            if (content == null || content.isBlank()) {
                return list;
            }

            JsonNode root = mapper.readTree(content.trim());
            JsonNode items = root.has("pojazdy") ? root.path("pojazdy")
                    : root.has("data") ? root.path("data")
                    : root.isArray() ? root : null;

            if (items != null && items.isArray()) {
                for (JsonNode node : items) {
                    addCarFromNode(node, list);
                }
            }

            if (!list.isEmpty()) {
                cachedVehicles = list;
                System.out.println(">>> [DEBUG] Wczytano z pliku " + JSON_FILE_NAME + " samochodów: " + list.size());
            } else {
                System.out.println(">>> [UWAGA] Plik wczytany, ale lista pojazdów jest pusta!");
            }
        } catch (Exception e) {
            System.err.println(">>> [BŁĄD] Nie udało się wczytać pliku " + JSON_FILE_NAME + ": " + e.getMessage());
            e.printStackTrace();
        }
        return list;
    }

    private static void addCarFromNode(JsonNode src, List<Car> list) {
        if (src == null || !src.isObject()) return;

        String typPojazdu = getFirstText(src, "SAMOCHÓD OSOBOWY", "typPojazdu");
        if (!typPojazdu.toUpperCase().contains("SAMOCHÓD OSOBOWY")) {
            return;
        }

        String id = getFirstText(src, "", "id");
        String marka = getFirstText(src, "Nieznana", "marka");
        String model = getFirstText(src, "Model", "model");
        String nadwozie = resolveBodyType(src, marka, model, id);

        String paliwo = getFirstText(src, "benzyna", "rodzajPaliwa").toLowerCase();
        int pojemnosc = parseIntSafe(getFirstText(src, "1998", "pojemnoscSilnika"), 1998);
        int rok = parseIntSafe(getFirstText(src, "2021", "rokProdukcji"), 2021);
        int moc = parseIntSafe(getFirstText(src, "150", "moc"), 150);

        list.add(new Car(null, marka, model, nadwozie, paliwo, pojemnosc, rok, 0.0, 0.0, moc, null));
    }

    private static String resolveBodyType(JsonNode src, String marka, String model, String id) {
        String rawBody = getFirstText(src, "", "typNadwozia", "typ_nadwozia", "nadwozie");
        if (!rawBody.isBlank() && !rawBody.equalsIgnoreCase("null")) {
            return rawBody.trim();
        }

        String combined = (marka + " " + model).toUpperCase(Locale.ROOT);
        if (combined.contains("RAV4") || combined.contains("TUCSON") || combined.contains("SPORTAGE")
                || combined.contains("QASHQAI") || combined.contains("TIGUAN") || combined.contains("GRAND CHEROKEE")
                || combined.contains("KODIAQ") || combined.contains("X5") || combined.contains("GLC")) {
            return "SUV";
        }
        if (combined.contains("OCTAVIA") || combined.contains("PASSAT") || combined.contains("AVENSIS")
                || combined.contains("MONDEO") || combined.contains("A4") || combined.contains("V60")) {
            return "kombi";
        }
        if (combined.contains("COROLLA") || combined.contains("GOLF") || combined.contains("FOCUS")
                || combined.contains("ASTRA") || combined.contains("YARIS") || combined.contains("FABIA")) {
            return "hatchback";
        }

        String[] fallbackTypes = {"SUV", "sedan", "hatchback", "kombi"};
        String seedKey = (id != null && !id.isBlank()) ? id : (marka + model);
        int idx = Math.floorMod(seedKey.hashCode(), fallbackTypes.length);
        return fallbackTypes[idx];
    }

    private static String readFileAsString() throws Exception {
        try (InputStream is = DataService.class.getResourceAsStream("/" + JSON_FILE_NAME)) {
            if (is != null) {
                return new String(is.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
        }
        File file = new File(JSON_FILE_NAME);
        if (!file.exists()) {
            file = new File("src/main/resources/" + JSON_FILE_NAME);
        }
        if (file.exists()) {
            return java.nio.file.Files.readString(file.toPath());
        }
        System.err.println(">>> [BŁĄD] Brak pliku " + JSON_FILE_NAME + ". Katalog roboczy: " + new File(".").getAbsolutePath());
        return null;
    }

    private static JsonNode readJsonRoot() throws Exception {
        try (InputStream is = DataService.class.getResourceAsStream("/" + JSON_FILE_NAME)) {
            if (is != null) {
                return mapper.readTree(is);
            }
        }
        File file = new File(JSON_FILE_NAME);
        if (!file.exists()) {
            file = new File("src/main/resources/" + JSON_FILE_NAME);
        }
        if (file.exists()) {
            return mapper.readTree(file);
        }
        System.err.println(">>> [BŁĄD] Brak pliku " + JSON_FILE_NAME + " w resources oraz w katalogu głównym projektu.");
        return null;
    }

    private static String getFirstText(JsonNode node, String defaultValue, String... keys) {
        for (String key : keys) {
            JsonNode value = node.get(key);
            if (value != null && !value.isNull() && !value.asText().isBlank()) {
                return value.asText().trim();
            }
        }
        return defaultValue;
    }

    private static int parseIntSafe(String raw, int defaultValue) {
        if (raw == null || raw.isBlank()) return defaultValue;
        try {
            return (int) Double.parseDouble(raw.replace(",", ".").trim());
        } catch (Exception e) {
            return defaultValue;
        }
    }

    public static void sendToElastic(String indexName, String docId, Object data) {
        try {
            String json = mapper.writeValueAsString(data);
            String auth = Base64.getEncoder().encodeToString((ELASTIC_USER + ":" + ELASTIC_PASS).getBytes());

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(ELASTIC_URL + "/" + indexName + "/_doc/" + docId))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Basic " + auth)
                    .PUT(HttpRequest.BodyPublishers.ofString(json))
                    .build();

            httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString());
        } catch (Exception e) {
            System.err.println("Błąd wysyłki do Elasticsearch: " + e.getMessage());
        }
    }
}