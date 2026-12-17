package com.kozel.server;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;

/** Точка входа сервера «Козёл онлайн». */
public final class Main {
    private static final int MAX_BODY = 64 * 1024;
    private final GameServer game = new GameServer();

    private Main() {}

    public static void main(String[] args) throws Exception {
        int port = 10000;
        String envPort = System.getenv("PORT");
        if (envPort != null && !envPort.isEmpty()) port = Integer.parseInt(envPort);

        Main app = new Main();
        HttpServer server = HttpServer.create(new InetSocketAddress("0.0.0.0", port), 0);
        server.createContext("/", app::handleExchange);
        server.setExecutor(Executors.newFixedThreadPool(8));
        server.start();
        System.out.println("Kozel online server listening on port " + port);
    }

    private void handleExchange(HttpExchange exchange) throws IOException {
        try {
            String method = exchange.getRequestMethod();
            if ("OPTIONS".equalsIgnoreCase(method)) {
                exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
                exchange.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type");
                exchange.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
                exchange.sendResponseHeaders(204, -1);
                exchange.close();
                return;
            }

            String path = exchange.getRequestURI().getPath();
            String query = exchange.getRequestURI().getRawQuery();
            JSONObject response;
            if ("/".equals(path) || "/api/health".equals(path)) {
                response = game.health();
            } else if (path.startsWith("/api/")) {
                String body = ("GET".equalsIgnoreCase(method) || "HEAD".equalsIgnoreCase(method))
                    ? "" : readBody(exchange);
                response = game.handle(method, path, query, body);
            } else {
                response = new JSONObject();
                response.put("ok", false);
                response.put("error", "Страница не найдена");
            }
            sendJson(exchange, response);
        } catch (Exception e) {
            e.printStackTrace();
            try {
                JSONObject err = new JSONObject();
                err.put("ok", false);
                err.put("error", "Ошибка сервера");
                sendJson(exchange, err);
            } catch (Exception ignored) {
                exchange.close();
            }
        }
    }

    private static String readBody(HttpExchange exchange) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (InputStream in = exchange.getRequestBody()) {
            byte[] chunk = new byte[4096];
            int n;
            while ((n = in.read(chunk)) != -1) {
                if (buffer.size() + n > MAX_BODY) {
                    throw new IOException("Слишком большой запрос");
                }
                buffer.write(chunk, 0, n);
            }
        }
        return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void sendJson(HttpExchange exchange, JSONObject object) throws IOException {
        byte[] bytes = object.toString().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        exchange.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type");
        exchange.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
