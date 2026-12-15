package com.checkout.payment.gateway.load;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Year;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@Tag("load")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "server.address=127.0.0.1", "gateway.max-concurrent-payments=8"})
class PaymentLoadTest {

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final HttpClient CLIENT = HttpClient.newBuilder()
      .connectTimeout(Duration.ofSeconds(5)).version(HttpClient.Version.HTTP_1_1).build();
  private static final AtomicInteger BANK_CALLS = new AtomicInteger();
  private static final AtomicInteger BANK_ACTIVE = new AtomicInteger();
  private static final AtomicInteger BANK_PEAK = new AtomicInteger();
  private static final AtomicInteger BANK_DELAY_MS = new AtomicInteger();
  private static final ExecutorService BANK_WORKERS = Executors.newFixedThreadPool(32);
  private static final HttpServer BANK = startBank();

  @LocalServerPort
  private int port;

  @DynamicPropertySource
  static void bankProperties(DynamicPropertyRegistry registry) {
    registry.add("bank.base-url", () -> "http://127.0.0.1:" + BANK.getAddress().getPort());
  }

  @AfterAll
  static void stopBank() throws InterruptedException {
    BANK.stop(0);
    BANK_WORKERS.shutdownNow();
    assertThat(BANK_WORKERS.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
  }

  @Test
  void measuresMixedTrafficOverloadAndRecovery()
      throws IOException, InterruptedException, ExecutionException, TimeoutException {
    HttpResponse<String> seed = post(1);
    assertThat(seed.statusCode()).isEqualTo(201);
    String seedPath = seed.headers().firstValue("Location").orElseThrow();
    runPhase("warmup", 50, 4, 0, seedPath);
    List<Map<String, Object>> phases = List.of(
        runPhase("healthy", 300, 4, 0, seedPath),
        runPhase("slow-bank-overload", 400, 32, 100, seedPath),
        runPhase("recovery", 100, 4, 0, seedPath));
    Path report = Path.of(System.getProperty("load.reportDir", "build/reports/loadTest"));
    Files.createDirectories(report);
    Map<String, Object> summary = Map.of("bankConcurrencyLimit", 8,
        "method", "Closed-loop clients; embedded gateway and bank share the load-generator JVM",
        "warmupTransactions", 50, "phases", phases);
    Files.writeString(report.resolve("results.json"),
        JSON.writerWithDefaultPrettyPrinter().writeValueAsString(summary), StandardCharsets.UTF_8);
  }

  private Map<String, Object> runPhase(String name, int count, int clients, int bankDelay,
      String seedPath) throws InterruptedException, ExecutionException, TimeoutException {
    BANK_DELAY_MS.set(bankDelay);
    BANK_PEAK.set(0);
    int callsBefore = BANK_CALLS.get();
    ExecutorService workers = Executors.newFixedThreadPool(clients);
    List<Future<Sample>> tasks = new ArrayList<>();
    List<Sample> samples = new ArrayList<>();
    long started = System.nanoTime();
    try {
      for (int i = 0; i < count; i++) {
        int index = i;
        tasks.add(workers.submit(() -> transact(index, seedPath)));
      }
      for (Future<Sample> task : tasks) {
        samples.add(task.get(30, TimeUnit.SECONDS));
      }
    } finally {
      workers.shutdownNow();
      assertThat(workers.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
    }
    double seconds = (System.nanoTime() - started) / 1_000_000_000.0;
    long accepted = samples.stream().filter(sample -> sample.status() == 201).count();
    long rejected = samples.stream().filter(sample -> sample.status() == 400).count();
    long busy = samples.stream().filter(sample -> sample.status() == 503).count();
    int bankCalls = BANK_CALLS.get() - callsBefore;
    assertThat(accepted + rejected + busy).isEqualTo(count);
    assertThat(bankCalls).isEqualTo(accepted);
    assertThat(rejected).isEqualTo(count / 10);
    assertThat(BANK_PEAK.get()).isBetween(1, 8);
    assertThat(BANK_ACTIVE.get()).isZero();
    if (bankDelay == 0) {
      assertThat(busy).isZero();
    } else {
      assertThat(busy).isPositive();
      assertThat(accepted).isPositive();
      assertThat(BANK_PEAK.get()).isGreaterThan(1);
    }
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("phase", name);
    result.put("clients", clients);
    result.put("transactions", count);
    result.put("bankDelayMs", bankDelay);
    result.put("elapsedSeconds", seconds);
    result.put("httpRequestsPerSecond", count * 2 / seconds);
    result.put("postStatusCounts", Map.of("201", accepted, "400", rejected, "503", busy));
    result.put("get200Count", count);
    result.put("bankCalls", bankCalls);
    result.put("peakBankConcurrency", BANK_PEAK.get());
    result.put("postLatencyMs",
        percentiles(samples.stream().mapToDouble(Sample::postMs).toArray()));
    result.put("getLatencyMs",
        percentiles(samples.stream().mapToDouble(Sample::getMs).toArray()));
    return result;
  }

  private Sample transact(int index, String seedPath) throws IOException, InterruptedException {
    long started = System.nanoTime();
    HttpResponse<String> response = post(index);
    double postMs = elapsedMs(started);
    JsonNode body = JSON.readTree(response.body());
    String lookup = seedPath;
    if (response.statusCode() == 201) {
      assertThat(body.size()).isEqualTo(7);
      assertThat(UUID.fromString(body.path("id").asText()).version()).isEqualTo(4);
      assertThat(body.path("status").asText())
          .isEqualTo(index % 3 == 0 ? "Declined" : "Authorized");
      assertThat(body.path("cardNumberLastFour").asText())
          .isEqualTo(index % 3 == 0 ? "0002" : "0001");
      lookup = response.headers().firstValue("Location").orElseThrow();
    } else if (index % 10 == 0) {
      assertThat(response.statusCode()).isEqualTo(400);
      assertThat(body.path("status").asText()).isEqualTo("Rejected");
      assertThat(body.has("attemptId")).isFalse();
    } else {
      assertThat(response.statusCode()).isEqualTo(503);
      assertThat(body.size()).isEqualTo(4);
      assertThat(body.path("message").asText()).isEqualTo("Gateway payment processing is busy");
      assertThat(body.path("outcomeUnknown").booleanValue()).isFalse();
      assertThat(body.path("retryable").booleanValue()).isTrue();
    }
    if (response.statusCode() != 201) {
      assertThat(response.headers().firstValue("Location")).isEmpty();
    }
    started = System.nanoTime();
    HttpResponse<String> found = CLIENT.send(HttpRequest.newBuilder(uri(lookup))
        .timeout(Duration.ofSeconds(10)).header("Accept", "application/json").GET().build(),
        HttpResponse.BodyHandlers.ofString());
    double getMs = elapsedMs(started);
    assertThat(found.statusCode()).isEqualTo(200);
    JsonNode payment = JSON.readTree(found.body());
    assertThat(payment.size()).isEqualTo(7);
    if (response.statusCode() == 201) {
      assertThat(payment).isEqualTo(body);
    }
    return new Sample(response.statusCode(), postMs, getMs);
  }

  private HttpResponse<String> post(int index) throws IOException, InterruptedException {
    String card = index % 10 == 0 ? "invalid"
        : index % 3 == 0 ? "0000000000000002" : "0000000000000001";
    String request = JSON.writeValueAsString(Map.of("card_number", card, "expiry_month", 1,
        "expiry_year", Year.now(ZoneOffset.UTC).getValue() + 1,
        "currency", "GBP", "amount", 100, "cvv", "012"));
    return CLIENT.send(HttpRequest.newBuilder(uri("/payment")).timeout(Duration.ofSeconds(10))
        .header("Content-Type", "application/json").header("Accept", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(request)).build(),
        HttpResponse.BodyHandlers.ofString());
  }

  private URI uri(String path) {
    return URI.create("http://127.0.0.1:" + port + path);
  }

  private static double elapsedMs(long started) {
    return (System.nanoTime() - started) / 1_000_000.0;
  }

  private static Map<String, Double> percentiles(double[] values) {
    Arrays.sort(values);
    Map<String, Double> result = new LinkedHashMap<>();
    for (int percentile : new int[] {50, 95, 99}) {
      result.put("p" + percentile, values[(int) Math.ceil(values.length * percentile / 100.0) - 1]);
    }
    return result;
  }

  private static HttpServer startBank() {
    try {
      HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      server.setExecutor(BANK_WORKERS);
      server.createContext("/payments", exchange -> {
        try (exchange) {
          JsonNode request = JSON.readTree(exchange.getRequestBody());
          BANK_CALLS.incrementAndGet();
          int active = BANK_ACTIVE.incrementAndGet();
          BANK_PEAK.accumulateAndGet(active, Math::max);
          try {
            TimeUnit.MILLISECONDS.sleep(BANK_DELAY_MS.get());
          } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IOException("Load-test bank interrupted");
          } finally {
            BANK_ACTIVE.decrementAndGet();
          }
          boolean authorized = !"0000000000000002".equals(request.path("card_number").asText());
          byte[] response = JSON.writeValueAsBytes(Map.of("authorized", authorized,
              "authorization_code", authorized ? "test-code" : ""));
          exchange.getResponseHeaders().set("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, response.length);
          try (OutputStream output = exchange.getResponseBody()) {
            output.write(response);
          }
        }
      });
      server.start();
      return server;
    } catch (IOException exception) {
      throw new ExceptionInInitializerError(exception);
    }
  }

  private record Sample(int status, double postMs, double getMs) {
  }
}