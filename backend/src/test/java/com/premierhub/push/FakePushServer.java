package com.premierhub.push;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** Local stand-in for a push service: per-device status codes, delays and redirects; records every request. */
final class FakePushServer implements AutoCloseable {
    record Behaviour(int status, String retryAfter, long delayMillis, String location) {
        static Behaviour status(int status) { return new Behaviour(status, null, 0, null); }
    }

    record Received(String name, Map<String, List<String>> headers, byte[] body) {
        String header(String key) {
            for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
                if (entry.getKey().equalsIgnoreCase(key)) return entry.getValue().get(0);
            }
            return null;
        }
    }

    private final HttpServer server;
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final Map<String, Behaviour> behaviours = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> hits = new ConcurrentHashMap<>();
    final ConcurrentLinkedQueue<Received> received = new ConcurrentLinkedQueue<>();

    FakePushServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 512);
        server.createContext("/push/", this::handle);
        server.setExecutor(executor);
        server.start();
    }

    String endpoint(String name) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/push/" + name;
    }

    void behave(String name, Behaviour behaviour) { behaviours.put(name, behaviour); }

    int hits(String name) {
        AtomicInteger count = hits.get(name);
        return count == null ? 0 : count.get();
    }

    int totalHits() { return hits.values().stream().mapToInt(AtomicInteger::get).sum(); }

    Map<String, AtomicInteger> allHits() { return hits; }

    void reset() {
        behaviours.clear();
        hits.clear();
        received.clear();
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            String name = exchange.getRequestURI().getPath().substring("/push/".length());
            byte[] body = exchange.getRequestBody().readAllBytes();
            hits.computeIfAbsent(name, key -> new AtomicInteger()).incrementAndGet();
            received.add(new Received(name, Map.copyOf(exchange.getRequestHeaders()), body));
            Behaviour behaviour = behaviours.getOrDefault(name, Behaviour.status(201));
            if (behaviour.delayMillis() > 0) {
                try {
                    Thread.sleep(behaviour.delayMillis());
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
            if (behaviour.retryAfter() != null) exchange.getResponseHeaders().add("Retry-After", behaviour.retryAfter());
            if (behaviour.location() != null) exchange.getResponseHeaders().add("Location", behaviour.location());
            exchange.sendResponseHeaders(behaviour.status(), -1);
        }
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
    }
}
