package cc.guyimaple.project.application;

import cc.guyimaple.project.agent.registry.ChatAgentHandle;
import cc.guyimaple.project.agent.registry.service.AgentRegistry;
import cc.guyimaple.project.babata.common.domain.entity.PermissionGrantEntity;
import cc.guyimaple.project.babata.common.domain.repository.AccountRepository;
import cc.guyimaple.project.babata.common.domain.repository.AgentVersionRepository;
import cc.guyimaple.project.babata.common.domain.repository.CapabilityInvocationRepository;
import cc.guyimaple.project.babata.common.domain.repository.PermissionGrantRepository;
import cc.guyimaple.project.babata.domain.AgentVersionRef;
import cc.guyimaple.project.babata.domain.SecretRef;
import cc.guyimaple.project.babata.domain.SecretResolver;
import cc.guyimaple.project.babata.security.service.PolicyEngine;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

/** 使用临时 PostgreSQL 和模拟身份端点验证账户隔离及业务接口。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SecurityIntegrationTest {
    private static final PostgreSQLContainer DB = new PostgreSQLContainer("postgres:17");
    private static final String ISSUER = "https://issuer.example.test";
    private static final String AUD = "babata-api";
    private static HttpServer keys;
    private static RSAKey signingKey;
    @LocalServerPort int port;
    @Autowired AccountRepository accounts;
    @Autowired PermissionGrantRepository grants;
    @Autowired CapabilityInvocationRepository invocations;
    @Autowired AgentVersionRepository snapshots;

    private void changeGrant(UUID id, Consumer<PermissionGrantEntity> mutation) {
        var grant = grants.findById(id).orElseThrow();
        mutation.accept(grant);
        grants.saveAndFlush(grant);
    }
    @Autowired JwtDecoder decoder;
    @Autowired PolicyEngine policy;
    @Autowired AgentRegistry registry;
    @MockitoBean SecretResolver secrets;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry props) throws Exception {
        DB.start();
        signingKey = new RSAKeyGenerator(2048).keyID("test").generate();
        byte[] jwks = new JWKSet(signingKey.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
        keys = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        keys.createContext("/keys", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, jwks.length);
            try (var out = exchange.getResponseBody()) { out.write(jwks); }
        });
        keys.createContext("/v1/chat/completions", exchange -> {
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            boolean ok = "Bearer test-only-secret".equals(auth);
            String json = ok ? """
                    {"id":"test","object":"chat.completion","created":123,"model":"demo",
                     "choices":[{"index":0,"message":{"role":"assistant","content":"OK"},"finish_reason":"stop"}]}
                    """ : "{\"error\":{\"message\":\"private upstream error\"}}";
            String payload = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (ok && payload.contains("stream-case") && !payload.contains("stream-case-error")) {
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                exchange.sendResponseHeaders(200, 0);
                try (var out = exchange.getResponseBody()) {
                    if (payload.contains("stream-case-slow")) {
                        try { Thread.sleep(6000); }
                        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                    }
                    String data = """
                            data: {"id":"s","object":"chat.completion.chunk","created":123,"model":"demo","choices":[{"index":0,"delta":{"role":"assistant","content":"hello"}}]}

                            data: {"id":"s","object":"chat.completion.chunk","created":123,"model":"demo","choices":[{"index":0,"delta":{"content":" world"},"finish_reason":"stop"}]}

                            data: {"id":"s","object":"chat.completion.chunk","created":123,"model":"demo","choices":[],"usage":{"prompt_tokens":7,"completion_tokens":2,"total_tokens":9}}

                            data: [DONE]

                            """;
                    if (payload.contains("stream-case-recall")) {
                        boolean remembered = payload.contains("remember-purple") && payload.contains("hello world");
                        String answer = payload.contains("original-instructions") ? "V1" : "V2";
                        data = data.replace("hello", answer).replace(" world", remembered ? " purple" : " unknown");
                    }
                    if (payload.contains("stream-case-tools") && !payload.contains("22")) {
                        data = """
                                data: {"id":"s","object":"chat.completion.chunk","created":123,"model":"demo","choices":[{"index":0,"delta":{"role":"assistant","tool_calls":[{"index":0,"id":"call1","type":"function","function":{"name":"mock_weather","arguments":"{\\\"city\\\":\\\"Shanghai\\\"}"}}]}}]}

                                data: {"id":"s","object":"chat.completion.chunk","created":123,"model":"demo","choices":[{"index":0,"delta":{},"finish_reason":"tool_calls"}]}

                                data: [DONE]

                                """;
                    }
                    out.write(data.getBytes(StandardCharsets.UTF_8));
                }
                return;
            }
            if (payload.contains("stream-case-error")) {
                ok = false;
                json = "{\"error\":{\"message\":\"private upstream error\"}}";
            }
            if (ok && payload.contains("historical-test")) {
                json = json.replace("OK", payload.contains("v1 instructions") && payload.contains("mock_weather") ? "v1" : "v2");
            }
            if (ok && payload.contains("tool-round-trip")) {
                if (!payload.contains("temperatureC") || !payload.contains("22")) {
                    json = """
                            {"id":"test","object":"chat.completion","created":123,"model":"demo",
                             "choices":[{"index":0,"message":{"role":"assistant","content":null,
                             "tool_calls":[{"id":"weather_call","type":"function","function":{"name":"mock_weather",
                             "arguments":"{\\\"city\\\":\\\"Shanghai\\\"}"}}]},"finish_reason":"tool_calls"}]}
                            """;
                } else {
                    json = json.replace("OK", "tool returned 22");
                }
            }
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(ok ? 200 : 401, bytes.length);
            try (var out = exchange.getResponseBody()) { out.write(bytes); }
        });
        props.add("babata.models.allowed-base-urls", SecurityIntegrationTest::baseUrl);
        keys.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        keys.start();
        props.add("spring.datasource.url", DB::getJdbcUrl);
        props.add("spring.datasource.username", DB::getUsername);
        props.add("spring.datasource.password", DB::getPassword);
        props.add("babata.oidc.issuer", () -> ISSUER);
        props.add("babata.oidc.audience", () -> AUD);
        props.add("babata.oidc.jwks", () -> "http://127.0.0.1:" + keys.getAddress().getPort() + "/keys");
    }

    @AfterAll
    static void close() {
        if (keys != null) keys.stop(0);
        DB.close();
    }

    private String jwt(String subject, String issuer, String audience, Instant expiry, RSAKey key) throws Exception {
        var claims = new JWTClaimsSet.Builder().subject(subject).issuer(issuer).audience(audience);
        if (expiry != null) claims.expirationTime(Date.from(expiry));
        var token = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test").build(), claims.build());
        token.sign(new RSASSASigner(key));
        return token.serialize();
    }

    private HttpResponse<String> me(String token) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/me?ownerId=forged"))
                .header("X-Owner-Id", "forged");
        if (token != null) request.header("Authorization", "Bearer " + token);
        try (var client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    @Test
    void rejectsInvalidBearerTokens() throws Exception {
        var valid = Instant.now().plusSeconds(120);
        assertEquals(401, me(null).statusCode());
        assertEquals(401, me(jwt("a", "https://wrong.test", AUD, valid, signingKey)).statusCode());
        assertEquals(401, me(jwt("a", ISSUER, "wrong", valid, signingKey)).statusCode());
        assertEquals(401, me(jwt("a", ISSUER, AUD, Instant.now().minusSeconds(1), signingKey)).statusCode());
        assertEquals(401, me(jwt("a", ISSUER, AUD, null, signingKey)).statusCode());
        assertEquals(401, me(jwt("", ISSUER, AUD, valid, signingKey)).statusCode());
        assertEquals(401, me(jwt("a", ISSUER, AUD, valid, new RSAKeyGenerator(2048).generate())).statusCode());
    }

    private boolean reserve(String token, UUID id, UUID resource) {
        try {
            var jwt = decoder.decode(token);
            SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, java.util.List.of()));
            policy.reserveRead(id, "weather.read", resource, "local", "public");
            return true;
        } catch (AccessDeniedException denied) {
            return false;
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void concurrentFirstLoginUsesOneAccount() throws Exception {
        var token = jwt("first-login", ISSUER, AUD, Instant.now().plusSeconds(120), signingKey);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = pool.submit(() -> me(token));
            var second = pool.submit(() -> me(token));
            assertEquals(200, first.get().statusCode());
            assertEquals(200, second.get().statusCode());
            assertEquals(first.get().body(), second.get().body());
        }
    }

    @Test
    void isolatesAccountsAndAtomicallyReservesTheLastCall() throws Exception {
        var expiry = Instant.now().plusSeconds(120);
        String alice = jwt("alice", ISSUER, AUD, expiry, signingKey);
        String bob = jwt("bob", ISSUER, AUD, expiry, signingKey);
        var response = me(alice);
        assertEquals(200, response.statusCode());
        var owner = accounts.findByIssuerAndOidcSubject(ISSUER, "alice").orElseThrow().getId();
        assertTrue(response.body().contains(owner.toString()));
        assertEquals(response.body(), me(alice).body());
        assertNotEquals(response.body(), me(bob).body());
        var resource = UUID.randomUUID();
        var permission = new PermissionGrantEntity();
        permission.setOwnerId(owner);
        permission.setScope("weather.read");
        permission.setResourceId(resource);
        permission.setOrigin("local");
        permission.setDataScope("public");
        permission.setExpiresAt(Instant.now().plusSeconds(3600));
        permission.setMaxCalls(1);
        var grant = grants.saveAndFlush(permission).getId();
        assertFalse(reserve(alice, grant, resource));
        changeGrant(grant, g -> g.setApprovalMode("READ_ONLY"));
        assertFalse(reserve(bob, grant, resource));
        assertThrows(AccessDeniedException.class, () ->
                policy.reserveRead(grant, "weather.read", resource, "local", "public"));
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(decoder.decode(alice), java.util.List.of()));
        try {
            assertThrows(AccessDeniedException.class, () ->
                    policy.reserveRead(grant, "weather.write", resource, "local", "public"));
            assertThrows(AccessDeniedException.class, () ->
                    policy.reserveRead(grant, "weather.read", resource, "remote", "public"));
            assertThrows(AccessDeniedException.class, () ->
                    policy.reserveRead(grant, "weather.read", resource, "local", "private"));
        } finally {
            SecurityContextHolder.clearContext();
        }
        assertFalse(reserve(alice, grant, UUID.randomUUID()));
        assertFalse(reserve(alice, UUID.randomUUID(), resource));
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var one = pool.submit(() -> reserve(alice, grant, resource));
            var two = pool.submit(() -> reserve(alice, grant, resource));
            assertNotEquals(one.get(), two.get());
        }
        assertFalse(reserve(alice, grant, resource));
        changeGrant(grant, g -> {
            g.setMaxCalls(2);
            g.setExpiresAt(Instant.now());
        });
        assertFalse(reserve(alice, grant, resource));
        changeGrant(grant, g -> {
            g.setExpiresAt(Instant.now().plusSeconds(3600));
            g.setRevokedAt(Instant.now());
        });
        assertFalse(reserve(alice, grant, resource));
    }

    private static String baseUrl() {
        return "http://127.0.0.1:" + keys.getAddress().getPort() + "/v1";
    }

    private String api(String token, String path, String body, int expected) throws Exception {
        return api(token, path, body, expected, null);
    }

    private String api(String token, String path, String body, int expected, String key) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/" + path))
                .header("Authorization", "Bearer " + token);
        if (key != null) request.header("Idempotency-Key", key);
        if (body != null) request.header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        try (var client = HttpClient.newHttpClient()) {
            var response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(expected, response.statusCode(), response.body());
            if (expected >= 400) assertError(response, expected);
            assertFalse(response.body().contains("test-only-secret"));
            assertFalse(response.body().contains("private upstream error"));
            assertFalse(response.body().contains("secretRef"));
            return response.body();
        }
    }

    @Test
    void modelConfigurationAndCallsAreScopedToTheAuthenticatedOwner() throws Exception {
        var expires = Instant.now().plusSeconds(120);
        var owner = jwt("models", ISSUER, AUD, expires, signingKey);
        var other = jwt("different", ISSUER, AUD, expires, signingKey);
        var json = JsonMapper.builder().build();
        String provider = """
                {"name":"demo","baseUrl":"%s","secretRef":"CHAT"}
                """.formatted(baseUrl());
        api(owner, "model-providers", provider.replace(baseUrl(), "https://not-allowed.example"), 400);
        var created = api(owner, "model-providers", provider, 201);
        api(owner, "model-providers", provider, 409);
        assertEquals("[]", api(other, "model-providers", null, 200));
        String profile = """
                {"providerId":"%s","name":"demo","modelName":"demo","temperature":0.3,"maxTokens":20}
                """.formatted(json.readTree(created).get("id").asString());
        api(other, "model-profiles", profile, 404);
        api(owner, "model-profiles", profile.replace("0.3", "3.0"), 400);
        var saved = api(owner, "model-profiles", profile, 201);
        String id = json.readTree(saved).get("id").asString();
        assertTrue(api(owner, "model-profiles", null, 200).contains(id));
        assertEquals("[]", api(other, "model-profiles", null, 200));
        String test = "model-profiles/" + id + "/test";
        api(other, test, "{}", 404);
        when(secrets.resolve(new SecretRef("CHAT"))).thenReturn("test-only-secret", "incorrect");
        assertEquals("{\"ok\":true}", api(owner, test, "{}", 200, "retry-model"));
        assertEquals("{\"ok\":true}", api(owner, test, "{}", 200, "retry-model"));
        assertTrue(api(owner, test, "{}", 502).contains("BAD_GATEWAY"));
    }

    @Test
    void capabilityValidatesScopeAndReplaysOnlyIdenticalInputs() throws Exception {
        var expiry = Instant.now().plusSeconds(120);
        var alice = jwt("weather-user", ISSUER, AUD, expiry, signingKey);
        var bob = jwt("other-weather-user", ISSUER, AUD, expiry, signingKey);
        var json = JsonMapper.builder().build();
        assertEquals("[]", api(alice, "capabilities", null, 200));
        String enable = "capabilities/mock-weather/enable";
        var grant = json.readTree(api(alice, enable, "{}", 200));
        assertEquals(grant, json.readTree(api(alice, enable, "{}", 200)));
        assertTrue(api(alice, "capabilities", null, 200).contains("mock.weather"));
        assertEquals("[]", api(bob, "capabilities", null, 200));
        var grantId = UUID.fromString(grant.get("grantId").asString());
        var path = "capabilities/" + grant.get("id").asString() + "/invoke?grantId=" + grantId;
        var input = "{\"city\":\"上海\"}";
        api(bob, path, input, 403, "a");
        api(alice, path, "{}", 400, "a");
        api(alice, path, "{\"city\":\"   \"}", 400, "a");
        api(alice, path, "{\"city\":\"上海\",\"extra\":true}", 400, "a");
        changeGrant(grantId, g -> g.setMaxCalls(1));
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var one = pool.submit(() -> api(alice, path, input, 200, "a"));
            var two = pool.submit(() -> api(alice, path, input, 200, "a"));
            assertEquals(one.get(), two.get());
            assertEquals(22, json.readTree(one.get()).get("output").get("temperatureC").asInt());
        }
        api(alice, path, "{\"city\":\"杭州\"}", 409, "a");
        api(alice, path, input, 403, "b");
        assertEquals(1, invocations.findByGrantId(grantId).size());
        assertEquals(1, grants.findById(grantId).orElseThrow().getUsedCalls());
        changeGrant(grantId, g -> g.setRevokedAt(Instant.now()));
        api(alice, path, input, 403, "a");
    }

    private HttpResponse<String> change(String token, String path, long revision, String draft) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/agents/" + path))
                .header("Authorization", "Bearer " + token)
                .header("If-Match", "\"" + revision + "\"");
        if (draft != null) request.header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(draft));
        else request.POST(HttpRequest.BodyPublishers.noBody());
        try (var client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    @Test
    void agentPublishingIsAtomicImmutableAndOwnerScoped() throws Exception {
        var expiry = Instant.now().plusSeconds(120);
        var alice = jwt("agent-owner", ISSUER, AUD, expiry, signingKey);
        var bob = jwt("agent-other", ISSUER, AUD, expiry, signingKey);
        var json = JsonMapper.builder().build();
        var provider = json.readTree(api(alice, "model-providers", """
                {"name":"demo","baseUrl":"%s","secretRef":"CHAT"}
                """.formatted(baseUrl()), 201));
        var model = json.readTree(api(alice, "model-profiles", """
                {"providerId":"%s","name":"chat","modelName":"demo"}
                """.formatted(provider.get("id").asString()), 201));
        String create = "{\"name\":\"weather agent\"}";
        var id = json.readTree(api(alice, "agents", create, 201)).get("id").asString();
        api(alice, "agents", create, 409);
        api(bob, "agents/" + id, null, 404);
        assertEquals("[]", api(bob, "agents", null, 200));
        assertEquals(409, change(alice, id + "/publish", 0, null).statusCode());
        String draft = """
                {"modelProfileId":"%s","instructions":"v1 instructions","capabilityRefs":["mock.weather@1"]}
                """.formatted(model.get("id").asString());
        String save = id + "/draft";
        assertEquals(404, change(alice, save, 0, draft).statusCode());
        api(alice, "capabilities/mock-weather/enable", "{}", 200);
        assertEquals(404, change(bob, save, 0, draft).statusCode());
        var other = json.readTree(api(bob, "agents", create, 201)).get("id").asString();
        api(bob, "capabilities/mock-weather/enable", "{}", 200);
        assertEquals(404, change(bob, other + "/draft", 0, draft).statusCode());
        var saved = change(alice, save, 0, draft);
        assertEquals(200, saved.statusCode(), saved.body());
        assertEquals("\"1\"", saved.headers().firstValue("ETag").orElseThrow());
        assertEquals(409, change(alice, save, 0, draft).statusCode());
        assertEquals(json.readTree(draft), json.readTree(api(alice, "agents/" + save, null, 200)));
        String publish = id + "/publish";
        String v1;
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var one = pool.submit(() -> change(alice, publish, 1, null));
            var two = pool.submit(() -> change(alice, publish, 1, null));
            var results = java.util.List.of(one.get(), two.get());
            assertEquals(java.util.List.of(201, 409), results.stream().map(HttpResponse::statusCode).sorted().toList());
            v1 = json.readTree(results.stream().filter(r -> r.statusCode() == 201).findFirst().orElseThrow().body())
                    .get("id").asString();
        }
        api(alice, "agents/" + save, null, 404);
        assertEquals(200, change(alice, save, 2, draft.replace("v1", "v2")).statusCode());
        var second = change(alice, publish, 3, null);
        assertEquals(201, second.statusCode());
        assertEquals(2, json.readTree(second.body()).get("versionNo").asInt());
        String history = "agents/" + id + "/versions";
        assertEquals(2, json.readTree(api(alice, history, null, 200)).size());
        assertTrue(api(alice, history + "/" + v1, null, 200).contains("v1 instructions"));
        api(bob, history + "/" + v1, null, 404);
        // 通过实体更新触发数据库的版本不可变约束。
        var snapshot = snapshots.findById(UUID.fromString(v1)).orElseThrow();
        snapshot.setInstructions("changed");
        assertThrows(DataIntegrityViolationException.class, () -> snapshots.saveAndFlush(snapshot));
        var ownerId = UUID.fromString(json.readTree(me(alice).body()).get("ownerId").asString());
        var ref = new AgentVersionRef(ownerId, UUID.fromString(id), UUID.fromString(v1));
        when(secrets.resolve(new SecretRef("CHAT"))).thenReturn("test-only-secret");
        try {
            SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(decoder.decode(alice), java.util.List.of()));
            var handle = assertInstanceOf(ChatAgentHandle.class, registry.resolve(ref));
            assertEquals(ref, handle.version());

            SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(decoder.decode(bob), java.util.List.of()));
            assertThrows(java.util.NoSuchElementException.class, () -> registry.resolve(ref));
        } finally {
            SecurityContextHolder.clearContext();
        }
        var debugPath = "agents/" + id + "/test-runs";
        var debug = "{\"text\":\"historical-test\"}";
        api(bob, debugPath, debug, 404);
        assertEquals("v2", json.readTree(api(alice, debugPath, debug, 200)).get("output").asString());
        String historical = json.createObjectNode().put("versionId", v1).put("text", "historical-test").toString();
        assertEquals("v1", json.readTree(api(alice, debugPath, historical, 200)).get("output").asString());
        api(alice, "agents/" + other + "/versions/" + v1, null, 404);
        assertEquals(409, change(alice, id + "/versions/" + v1 + "/activate", 3, null).statusCode());
        var activated = change(alice, id + "/versions/" + v1 + "/activate", 4, null);
        assertEquals(200, activated.statusCode());
        assertEquals(v1, json.readTree(activated.body()).get("currentVersionId").asString());
        assertEquals("v1", json.readTree(api(alice, debugPath, debug, 200)).get("output").asString());
        var tool = api(alice, debugPath, "{\"text\":\"tool-round-trip\"}", 200, "paid");
        assertEquals(tool, api(alice, debugPath, "{\"text\":\"tool-round-trip\"}", 200, "paid"));
        api(alice, debugPath, debug, 409, "paid");
        api(bob, debugPath, debug, 404, "paid");
        assertEquals("tool returned 22", json.readTree(tool).get("output").asString());
        assertEquals(1, invocations.findByOwnerId(ownerId).size());
        assertEquals(200, change(alice, save, 5, draft).statusCode());
        var permissions = grants.findByOwnerId(ownerId);
        permissions.forEach(g -> g.setRevokedAt(Instant.now()));
        grants.saveAllAndFlush(permissions);
        api(alice, debugPath, debug, 404);
        assertEquals(404, change(alice, publish, 6, null).statusCode());
        assertEquals(2, json.readTree(api(alice, history, null, 200)).size());
        assertEquals(json.readTree(draft), json.readTree(api(alice, "agents/" + save, null, 200)));
    }

    private HttpRequest streamRequest(String jwt, String agent, String text) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/agents/" + agent + "/test-runs/stream"))
                .header("Authorization", "Bearer " + jwt)
                .header("Accept", "text/event-stream")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"text\":\"" + text + "\"}")).build();
    }

    @Test
    @org.junit.jupiter.api.Timeout(40)
    void streamingReportsUsageToolsFailureAndOwnerScopedCancellation() throws Exception {
        var expires = Instant.now().plusSeconds(120);
        var alice = jwt("stream-owner", ISSUER, AUD, expires, signingKey);
        var bob = jwt("stream-foreign", ISSUER, AUD, expires, signingKey);
        var json = JsonMapper.builder().build();
        var provider = json.readTree(api(alice, "model-providers", """
                {"name":"demo","baseUrl":"%s","secretRef":"CHAT"}
                """.formatted(baseUrl()), 201));
        var model = json.readTree(api(alice, "model-profiles", """
                {"providerId":"%s","name":"chat","modelName":"demo"}
                """.formatted(provider.get("id").asString()), 201));
        var id = json.readTree(api(alice, "agents", "{\"name\":\"stream\"}", 201)).get("id").asString();
        api(alice, "capabilities/mock-weather/enable", "{}", 200);
        var draft = """
                {"modelProfileId":"%s","instructions":"test","capabilityRefs":["mock.weather@1"]}
                """.formatted(model.get("id").asString());
        assertEquals(200, change(alice, id + "/draft", 0, draft).statusCode());
        assertEquals(201, change(alice, id + "/publish", 1, null).statusCode());
        when(secrets.resolve(new SecretRef("CHAT"))).thenReturn("test-only-secret");
        try (var client = HttpClient.newHttpClient()) {
            var streamTest = HttpRequest.newBuilder(streamRequest(alice, id, "stream-case"), (k, v) -> true)
                    .header("Idempotency-Key", "stream-retry").build();
            var ok = client.send(streamTest, HttpResponse.BodyHandlers.ofString());
            assertEquals(200, ok.statusCode(), ok.body());
            assertEquals("no", ok.headers().firstValue("X-Accel-Buffering").orElseThrow());
            assertEventSequence(ok.body(), "run.completed");
            var replay = client.send(streamTest, HttpResponse.BodyHandlers.ofString());
            assertEquals(200, replay.statusCode());
            assertTrue(ok.body().endsWith(replay.body()), replay.body());
            assertEquals(1, replay.body().lines().filter(l -> l.startsWith("event:")).count());
            var different = HttpRequest.newBuilder(streamRequest(alice, id, "other"), (k, v) -> true)
                    .header("Idempotency-Key", "stream-retry").build();
            assertError(client.send(different, HttpResponse.BodyHandlers.ofString()), 409);
            var lines = ok.body().lines().filter(l -> l.startsWith("event:")).toList();
            assertEquals("event:run.started", lines.getFirst());
            assertTrue(lines.contains("event:message.delta"), ok.body());
            assertEquals("event:run.completed", lines.getLast(), ok.body());
            assertTrue(ok.body().contains("\"totalTokens\":9"), ok.body());
            assertTrue(ok.body().contains("hello world"), ok.body());
            var tools = client.send(streamRequest(alice, id, "stream-case-tools"), HttpResponse.BodyHandlers.ofString()).body();
            assertEventSequence(tools, "run.completed");
            assertTrue(tools.indexOf("event:tool.started") < tools.indexOf("event:tool.completed"));
            assertTrue(tools.contains("event:tool.started"), tools);
            assertTrue(tools.contains("event:tool.completed"), tools);
            assertTrue(tools.contains("event:run.completed"), tools);
            assertFalse(tools.contains("Shanghai"));
            var error = client.send(streamRequest(alice, id, "stream-case-error"), HttpResponse.BodyHandlers.ofString()).body();
            assertEventSequence(error, "run.failed");
            assertEquals(1, error.lines().filter(l -> l.equals("event:run.failed")).count(), error);
            assertFalse(error.contains("private upstream error"));
            assertFalse(error.contains("event:run.completed"));
            try (var stream = client.send(streamRequest(alice, id, "stream-case-slow"), HttpResponse.BodyHandlers.ofLines()).body()) {
                var iter = stream.iterator();
                assertEquals("id:1", iter.next());
                assertEquals("event:run.started", iter.next());
                var run = json.readTree(iter.next().substring("data:".length())).get("runId").asString();
                String path = "runs/" + run + "/cancel";
                api(bob, path, "{}", 404);
                api(alice, path, "{}", 204, "cancel-retry");
                api(alice, path, "{}", 204, "cancel-retry");
                api(bob, path, "{}", 404, "cancel-retry");
                var remaining = new java.util.ArrayList<String>();
                iter.forEachRemaining(remaining::add);
                assertEquals(java.util.List.of("event:run.cancelled"),
                        remaining.stream().filter(l -> l.startsWith("event:run.")).toList());
                api(alice, path, "{}", 404);
            }
        }
    }

    private org.springframework.context.ConfigurableApplicationContext conversationApp() {
        return new org.springframework.boot.builder.SpringApplicationBuilder(Application.class, ConversationTestConfiguration.class)
                .run("--server.port=0", "--server.address=127.0.0.1", "--spring.datasource.url=" + DB.getJdbcUrl(),
                        "--spring.datasource.username=" + DB.getUsername(), "--spring.datasource.password=" + DB.getPassword(),
                        "--babata.oidc.issuer=" + ISSUER, "--babata.oidc.audience=" + AUD,
                        "--babata.oidc.jwks=http://127.0.0.1:" + keys.getAddress().getPort() + "/keys",
                        "--babata.models.allowed-base-urls=" + baseUrl());
    }

    @Test
    @org.junit.jupiter.api.Timeout(90)
    void conversationSurvivesRestartAndKeepsOriginalVersion() throws Exception {
        var expiry = Instant.now().plusSeconds(180);
        var alice = jwt("conversation-owner", ISSUER, AUD, expiry, signingKey);
        var bob = jwt("conversation-foreign", ISSUER, AUD, expiry, signingKey);
        var json = JsonMapper.builder().build();
        var provider = json.readTree(api(alice, "model-providers", """
                {"name":"demo","baseUrl":"%s","secretRef":"CHAT"}
                """.formatted(baseUrl()), 201));
        var model = json.readTree(api(alice, "model-profiles", """
                {"providerId":"%s","name":"chat","modelName":"demo"}
                """.formatted(provider.get("id").asString()), 201));
        String id = json.readTree(api(alice, "agents", "{\"name\":\"memory\"}", 201)).get("id").asString();
        String create = "{\"agentId\":\"" + id + "\"}";
        api(alice, "conversations", create, 404);
        String draft = """
                {"modelProfileId":"%s","instructions":"original-instructions"}
                """.formatted(model.get("id").asString());
        assertEquals(200, change(alice, id + "/draft", 0, draft).statusCode());
        var version = json.readTree(change(alice, id + "/publish", 1, null).body()).get("id");
        api(bob, "conversations", create, 404);
        var conversation = json.readTree(api(alice, "conversations", create, 201));
        assertEquals(version, conversation.get("agentVersionId"));
        String path = "conversations/" + conversation.get("id").asString();
        String messages = path + "/messages";
        String first = "{\"text\":\"stream-case remember-purple\"}";
        String recall = "{\"text\":\"stream-case-recall\"}";
        assertEquals("[]", api(bob, "conversations", null, 200));
        api(bob, path, null, 404);
        api(bob, messages, null, 404);
        api(bob, messages, first, 404, "first");
        api(bob, path + "/usage", null, 404);
        int originalPort = port;
        try {
            String result;
            try (var app = conversationApp()) {
                port = app.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
                result = api(alice, messages, first, 200, "first");
                assertTrue(result.contains("hello world"), result);
                assertEquals(200, change(alice, id + "/draft", 2, draft.replace("original", "new")).statusCode());
                assertEquals(201, change(alice, id + "/publish", 3, null).statusCode());
            }
            try (var restarted = conversationApp()) {
                port = restarted.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
                assertEquals(result, api(alice, messages, first, 200, "first"));
                api(alice, messages, recall, 409, "first");
                var history = json.readTree(api(alice, messages, null, 200));
                assertEquals(2, history.size());
                assertEquals("USER", history.get(0).get("role").asString());
                assertEquals("hello world", history.get(1).get("body").asString());
                assertEquals(9, history.get(1).get("usage").get("totalTokens").asInt());
                assertEquals(history.get(1), json.readTree(api(alice, messages + "?page=2&size=1", null, 200)).get(0));
                api(alice, messages, "{\"text\":\"stream-case-error\"}", 502, "bad");
                var continued = api(alice, messages + "/stream", recall, 200, "recall");
                assertTrue(continued.contains("event:run.completed"), continued);
                assertTrue(continued.contains("V1 purple"), continued);
                var after = json.readTree(api(alice, messages, null, 200));
                assertEquals(5, after.size());
                assertEquals("FAILED", after.get(2).get("status").asString());
                assertEquals("V1 purple", after.get(4).get("body").asString());
                var usage = json.readTree(api(alice, path + "/usage", null, 200));
                assertEquals(2, usage.get("completedTurns").asInt());
                assertEquals(18, usage.get("totalTokens").asInt());
                var fresh = json.readTree(api(alice, "conversations", create, 201));
                assertNotEquals(version, fresh.get("agentVersionId"));
                var next = "conversations/" + fresh.get("id").asString() + "/messages";
                assertTrue(api(alice, next, recall, 200, "first").contains("V2 unknown"));
                verifyConversationCancellation(alice, next, recall);
            }
        } finally {
            port = originalPort;
        }
    }

    private void verifyConversationCancellation(String owner, String messages, String recall) throws Exception {
        String body = "{\"text\":\"stream-case-slow\"}";
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/" + messages + "/stream"))
                .header("Authorization", "Bearer " + owner)
                .header("Content-Type", "application/json")
                .header("Idempotency-Key", "slow")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        var json = JsonMapper.builder().build();
        try (var client = HttpClient.newHttpClient();
             var stream = client.send(request, HttpResponse.BodyHandlers.ofLines()).body()) {
            var lines = stream.iterator();
            assertEquals("id:1", lines.next());
            assertEquals("event:run.started", lines.next());
            var runId = json.readTree(lines.next().substring(5)).get("runId").asString();
            api(owner, messages, body, 409, "slow");
            api(owner, messages, recall, 409, "parallel");
            api(owner, "runs/" + runId + "/cancel", "{}", 204);
            var remaining = new java.util.ArrayList<String>();
            lines.forEachRemaining(remaining::add);
            assertTrue(remaining.contains("event:run.cancelled"));
        }
        var history = json.readTree(api(owner, messages, null, 200));
        assertEquals(3, history.size());
        assertEquals("CANCELLED", history.get(2).get("status").asString());
        assertTrue(api(owner, messages, body, 200, "slow").contains("run.cancelled"));
        assertTrue(api(owner, messages, recall, 200, "parallel").contains("V2 unknown"));
        assertEquals(5, json.readTree(api(owner, messages, null, 200)).size());
    }

    private static void assertError(HttpResponse<String> response, int status) {
        assertEquals(status, response.statusCode(), response.body());
        assertTrue(response.headers().firstValue("Content-Type").orElse("").startsWith("application/json"), response.body());
        var error = JsonMapper.builder().build().readTree(response.body());
        assertEquals(org.springframework.http.HttpStatus.valueOf(status).name(), error.get("code").asString());
        assertFalse(error.get("message").asString().isBlank());
        assertTrue(error.get("details").isObject());
        String request = response.headers().firstValue("X-Request-Id").orElseThrow();
        assertEquals(request, error.get("requestId").asString());
        assertDoesNotThrow(() -> UUID.fromString(request));
        assertFalse(response.body().contains("sensitive-test-value"));
    }

    private static void assertEventSequence(String body, String terminal) {
        var json = JsonMapper.builder().build();
        var records = body.replace("\r\n", "\n").split("\n\n");
        String runId = null;
        for (int i = 0; i < records.length; i++) {
            var lines = records[i].lines().toList();
            assertEquals("id:" + (i + 1), lines.get(0));
            var data = json.readTree(lines.get(2).substring("data:".length()));
            var type = data.get("type").asString();
            assertEquals("event:" + type, lines.get(1));
            assertEquals(i + 1, data.get("sequence").asInt());
            if (i == 0) {
                assertEquals("run.started", type);
                runId = data.get("runId").asString();
            } else if (i == records.length - 1) {
                assertEquals(terminal, type);
            } else {
                assertFalse(type.startsWith("run."), body);
            }
            assertEquals(runId, data.get("runId").asString());
        }
        assertTrue(records.length >= 2);
    }

    @Test
    void apiContractCoversSecurityMalformedRequestsAndPagination() throws Exception {
        var token = jwt("api-contract", ISSUER, AUD, Instant.now().plusSeconds(120), signingKey);
        var unauthorized = me(null);
        assertError(unauthorized, 401);
        assertEquals("Bearer", unauthorized.headers().firstValue("WWW-Authenticate").orElseThrow());
        assertError(me("sensitive-test-value"), 401);
        api(token, "agents/not-uuid", null, 400);
        api(token, "not-a-route", null, 404);
        api(token, "agents", "{\"sensitive-test-value\":", 400);
        api(token, "me", "{}", 405);
        api(token, "agents?cursor=0&page=1", null, 400);
        api(token, "conversations?limit=101", null, 400);
        api(token, "model-profiles?cursor=-1", null, 400);
        var missing = api(token, "conversations/" + UUID.randomUUID() + "/messages", "{}", 400);
        assertTrue(missing.contains("Idempotency-Key"), missing);
        api(token, "agents", "{\"name\":\"first\"}", 201);
        api(token, "agents", "{\"name\":\"second\"}", 201);
        try (var client = HttpClient.newHttpClient()) {
            var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/agents?limit=1"))
                    .header("Authorization", "Bearer " + token).build();
            var first = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertEquals(200, first.statusCode());
            String cursor = first.headers().firstValue("X-Next-Cursor").orElseThrow();
            var next = api(token, "agents?limit=1&cursor=" + cursor, null, 200);
            assertTrue(first.body().contains("first"));
            assertFalse(first.body().contains("second"));
            assertTrue(next.contains("second"));
            assertFalse(next.contains("first"));
            var stream = streamRequest(token, UUID.randomUUID().toString(), "test");
            assertError(client.send(stream, HttpResponse.BodyHandlers.ofString()), 404);
            var cancel = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/runs/"
                    + UUID.randomUUID() + "/cancel")).POST(HttpRequest.BodyPublishers.noBody()).build();
            assertError(client.send(cancel, HttpResponse.BodyHandlers.ofString()), 401);
        }
    }
}
