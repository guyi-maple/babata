package cc.guyimaple.project.application;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import tools.jackson.databind.json.JsonMapper;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** 两个隔离的环回服务，记录真实协议请求和会话释放，不访问外网。 */
final class ResourceServers implements AutoCloseable {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final HttpServer http;
    private final HttpServer mcp;
    final AtomicInteger reads = new AtomicInteger();
    final AtomicInteger calls = new AtomicInteger();
    final AtomicInteger closed = new AtomicInteger();
    final CountDownLatch listing = new CountDownLatch(1);
    final CountDownLatch listed = new CountDownLatch(1);
    volatile boolean pauseList;
    final CountDownLatch cancelledRead = new CountDownLatch(1);
    final CountDownLatch pending = new CountDownLatch(1);
    final CountDownLatch resume = new CountDownLatch(1);

    ResourceServers() throws IOException {
        http = start();
        mcp = start();
        http.createContext("/", this::state);
        mcp.createContext("/mcp", this::rpc);
    }

    private HttpServer start() throws IOException {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();
        return server;
    }

    String url(String path) {
        return "http://127.0.0.1:" + (path.equals("/mcp") ? mcp : http).getAddress().getPort() + path;
    }

    String targets() {
        var entries = new ArrayList<String>();
        for (var path : List.of("/state", "/other", "/auth", "/slow", "/redirect", "/bad", "/pending", "/huge", "/cancel"))
            entries.add("http|" + url(path) + "|127.0.0.1|");
        entries.add("mapping|" + url("/state") + "|127.0.0.1|");
        entries.add("mcp|" + url("/mcp") + "|127.0.0.1|");
        entries.add("mcp|" + url("/mcp") + "/moved|127.0.0.1|");
        return String.join(",", entries);
    }

    private void state(HttpExchange exchange) throws IOException {
        try (exchange) {
            var path = exchange.getRequestURI().getPath();
            try {
                if (path.equals("/pending")) {
                    pending.countDown();
                    resume.await(5, TimeUnit.SECONDS);
                }
                if (path.equals("/cancel")) {
                    // 单独统计取消用例，不干扰其他并发测试的调用计数。
                    cancelledRead.countDown();
                    Thread.sleep(2500);
                }
                if (path.equals("/slow")) Thread.sleep(1000);
            } catch (InterruptedException cancelled) {
                Thread.currentThread().interrupt();
                return;
            }
            if (path.equals("/auth")) {
                exchange.sendResponseHeaders(401, -1);
            } else if (path.equals("/redirect")) {
                exchange.getResponseHeaders().add("Location", url("/state"));
                exchange.sendResponseHeaders(302, -1);
            } else if (exchange.getRequestMethod().equals("HEAD")) {
                exchange.sendResponseHeaders(200, -1);
            } else {
                if (!path.equals("/cancel")) reads.incrementAndGet();
                reply(exchange, "application/json", switch (path) {
                    case "/bad" -> "{}";
                    case "/huge" -> " ".repeat(1_100_000);
                    case "/other" -> "{\"celsius\":18}";
                    default -> "{\"celsius\":26}";
                });
            }
        }
    }

    private void rpc(HttpExchange exchange) throws IOException {
        try (exchange) {
            var session = exchange.getRequestHeaders().getFirst("Mcp-Session-Id");
            if (exchange.getRequestMethod().equals("DELETE")) {
                if ("test-session".equals(session)) closed.incrementAndGet();
                exchange.sendResponseHeaders(204, -1);
                return;
            }
            var request = JSON.readTree(exchange.getRequestBody());
            String method = request.path("method").asString();
            if (!method.equals("initialize") && (!"test-session".equals(session)
                    || !"2025-06-18".equals(exchange.getRequestHeaders().getFirst("MCP-Protocol-Version")))) {
                exchange.sendResponseHeaders(400, -1);
                return;
            }
            if (method.equals("notifications/initialized")) {
                exchange.sendResponseHeaders(202, -1);
                return;
            }
            var response = JSON.createObjectNode().put("jsonrpc", "2.0");
            response.set("id", request.get("id"));
            if (pauseList && method.equals("tools/list")) {
                listing.countDown();
                try {
                    listed.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException cancelled) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            switch (method) {
                case "initialize" -> {
                    exchange.getResponseHeaders().add("Mcp-Session-Id", "test-session");
                    response.set("result", JSON.readTree("""
                            {"protocolVersion":"2025-06-18","serverInfo":{"name":"test","version":"1"},
                             "capabilities":{"tools":{}}}
                            """));
                }
                case "tools/list" -> response.set("result", JSON.readTree(
                        "page2".equals(request.at("/params/cursor").asString("")) ? """
                        {"tools":[{"name":"list_orders","inputSchema":{"type":"object"}}]}
                        """ : """
                        {"tools":[],"nextCursor":"page2"}
                        """));
                case "tools/call" -> {
                    calls.incrementAndGet();
                    var args = request.at("/params/arguments");
                    if (!"list_orders".equals(request.at("/params/name").asString())
                            || args.path("limit").asInt() != 5 || args.has("status")) {
                        exchange.sendResponseHeaders(400, -1);
                        return;
                    }
                    // 下游已经接收请求，但在返回任何响应前断开。
                    if ("lost".equals(args.path("state").asString())) return;
                    switch (args.path("state").asString()) {
                        case "pending" -> response.set("result", JSON.readTree("""
                                {"content":[],"structuredContent":{"ids":["O-1"]}}
                                """));
                        case "text" -> response.set("result", JSON.readTree("""
                                {"content":[{"type":"text","text":"{}"}]}
                                """));
                        default -> response.set("error", JSON.readTree("""
                                {"code":-32602,"message":"private upstream error"}
                                """));
                    }
                    reply(exchange, "text/event-stream", "event: message\ndata: " + response + "\n\n");
                    return;
                }
                default -> throw new IOException();
            }
            reply(exchange, "application/json", response.toString());
        }
    }

    private void reply(HttpExchange exchange, String type, String content) throws IOException {
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", type);
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    /** 释放未完成的探测并关闭两个监听端口。 */
    public void close() {
        resume.countDown();
        http.stop(0);
        mcp.stop(0);
    }
}
