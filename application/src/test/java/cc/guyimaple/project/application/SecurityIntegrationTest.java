package cc.guyimaple.project.application;

import cc.guyimaple.project.agent.registry.ChatAgentHandle;
import cc.guyimaple.project.agent.registry.service.AgentRegistry;
import cc.guyimaple.project.babata.common.domain.entity.PermissionGrantEntity;
import cc.guyimaple.project.babata.common.domain.repository.AccountRepository;
import cc.guyimaple.project.babata.common.domain.repository.AgentVersionRepository;
import cc.guyimaple.project.babata.common.domain.repository.CapabilityInvocationRepository;
import cc.guyimaple.project.babata.common.domain.repository.PermissionGrantRepository;
import cc.guyimaple.project.babata.domain.AgentVersionRef;
import cc.guyimaple.project.babata.security.service.PolicyEngine;
import cc.guyimaple.project.babata.domain.task.ExecutionState;
import cc.guyimaple.project.babata.domain.task.StepAttempt;
import cc.guyimaple.project.babata.domain.task.StepOutcome;
import cc.guyimaple.project.babata.task.service.StepLeaseService;
import cc.guyimaple.project.babata.task.domain.repository.StepAttemptRepository;
import cc.guyimaple.project.babata.domain.task.TaskState;
import cc.guyimaple.project.babata.task.domain.entity.TaskEntity;
import cc.guyimaple.project.babata.task.domain.entity.TaskRunEntity;
import cc.guyimaple.project.babata.task.domain.repository.CheckpointRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskStepRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskRepository;
import cc.guyimaple.project.babata.task.domain.repository.TaskRunRepository;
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

/** 使用临时 PostgreSQL 和模拟身份端点验证账户隔离及业务接口。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SecurityIntegrationTest {
    private static final PostgreSQLContainer DB = new PostgreSQLContainer("postgres:17");
    private static final String ISSUER = "https://issuer.example.test";
    private static final String AUD = "babata-api";
    private static HttpServer keys;
    private static final java.util.concurrent.atomic.AtomicInteger restartCalls = new java.util.concurrent.atomic.AtomicInteger();
    private static final java.util.concurrent.atomic.AtomicInteger toolRequests = new java.util.concurrent.atomic.AtomicInteger();
    @Autowired cc.guyimaple.project.babata.task.service.ExecutionJournal journal;
    private static RSAKey signingKey;
    @LocalServerPort int port;
    @Autowired AccountRepository accounts;
    @Autowired cc.guyimaple.project.babata.common.domain.repository.ModelProviderRepository providers;
    @Autowired TaskRepository tasks;
    @Autowired cc.guyimaple.project.babata.task.service.WaitService waits;
    @Autowired cc.guyimaple.project.babata.task.service.TaskMaintenance timers;
    @Autowired cc.guyimaple.project.babata.task.domain.repository.OutboxRepository outbox;
    @Autowired cc.guyimaple.project.babata.task.domain.repository.InboxRepository inbox;
    @Autowired cc.guyimaple.project.babata.task.domain.repository.TaskWaitRepository subscriptions;
    @Autowired StepLeaseService leases;
    @Autowired cc.guyimaple.project.babata.task.StepWorker worker;
    @Autowired cc.guyimaple.project.babata.common.domain.repository.ModelProfileRepository profiles;
    @Autowired StepAttemptRepository attempts;
    @Autowired org.springframework.transaction.support.TransactionTemplate transactions;
    @Autowired jakarta.persistence.EntityManager entityManager;
    @Autowired TaskStepRepository steps;
    @Autowired CheckpointRepository checkpoints;
    @Autowired TaskRunRepository runs;
    @Autowired PermissionGrantRepository grants;
    @Autowired CapabilityInvocationRepository invocations;
    @Autowired AgentVersionRepository snapshots;

    private void changeGrant(Long id, Consumer<PermissionGrantEntity> mutation) {
        var grant = grants.findById(id).orElseThrow();
        mutation.accept(grant);
        grants.saveAndFlush(grant);
    }
    @Autowired JwtDecoder decoder;
    @Autowired PolicyEngine policy;
    @Autowired AgentRegistry registry;
    private static final java.util.concurrent.atomic.AtomicInteger modelRequests = new java.util.concurrent.atomic.AtomicInteger();

    private static final org.testcontainers.containers.GenericContainer<?> AUDIO =
            new org.testcontainers.containers.GenericContainer<>("minio/minio:RELEASE.2025-04-22T22-12-26Z")
                    .withCommand("server","/data").withExposedPorts(9000);

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry props) throws Exception {
        props.add("babata.tasks.enabled", () -> "false");
        renderRoot = java.nio.file.Files.createTempDirectory("render-test");
        props.add("babata.creative.directory",renderRoot::toString);
        DB.start();
        AUDIO.start();
        var endpoint = "http://"+AUDIO.getHost()+":"+AUDIO.getMappedPort(9000);
        props.add("babata.audio.endpoint", () -> endpoint);
        props.add("babata.audio.access", () -> "minioadmin");
        props.add("babata.audio.secret", () -> "minioadmin");
        try (var client = io.minio.MinioClient.builder().endpoint(endpoint).credentials("minioadmin","minioadmin").build()) {
            client.makeBucket(io.minio.MakeBucketArgs.builder().bucket("babata").build());
        }
        signingKey = new RSAKeyGenerator(2048).keyID("test").generate();
        byte[] jwks = new JWKSet(signingKey.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
        keys = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        keys.createContext("/keys", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, jwks.length);
            try (var out = exchange.getResponseBody()) { out.write(jwks); }
        });
        keys.createContext("/v1/chat/completions", exchange -> {
            modelRequests.incrementAndGet();
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            boolean ok = "Bearer test-only-secret".equals(auth);
            String json = ok ? """
                    {"id":"test","object":"chat.completion","created":123,"model":"demo",
                     "choices":[{"index":0,"message":{"role":"assistant","content":"OK"},"finish_reason":"stop"}]}
                    """ : "{\"error\":{\"message\":\"private upstream error\"}}";
            String payload = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            // 从实际 HTTP 请求验证预估值不会变成模型输出上限。
            if (ok && payload.contains("stream-case-unlimited")) {
                var request = JsonMapper.builder().build().readTree(payload);
                if (request.hasNonNull("max_tokens") || request.hasNonNull("max_completion_tokens")) {
                    exchange.sendResponseHeaders(400, -1);
                    exchange.close();
                    return;
                }
            }
            if (ok && payload.contains("stream-case-tools-restart")) {
                if (!payload.contains("epochMillis")) toolRequests.incrementAndGet();
                else if (restartCalls.incrementAndGet() == 1) {
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(503, 0);
                    try (var out = exchange.getResponseBody()) {
                        out.write("{\"error\":{\"message\":\"temporary\"}}".getBytes(StandardCharsets.UTF_8));
                    }
                    return;
                }
            }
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
                    if (payload.contains("stream-case-tools") && !payload.contains("epochMillis")) {
                        data = """
                                data: {"id":"s","object":"chat.completion.chunk","created":123,"model":"demo","choices":[{"index":0,"delta":{"role":"assistant","tool_calls":[{"index":0,"id":"call1","type":"function","function":{"name":"current_time","arguments":"{}"}}]}}]}

                                data: {"id":"s","object":"chat.completion.chunk","created":123,"model":"demo","choices":[{"index":0,"delta":{},"finish_reason":"tool_calls"}]}

                                data: [DONE]

                                """;
                    }
                    if (payload.contains("stream-case-partial")) {
                        int split = data.indexOf("data:", 5);
                        out.write(data.substring(0, split).getBytes(StandardCharsets.UTF_8));
                        out.flush();
                        try { Thread.sleep(5000); }
                        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                        data = data.substring(split);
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
                json = json.replace("OK", payload.contains("v1 instructions") && payload.contains("current_time") && payload.contains("web_search") ? "v1" : "v2");
            }
            if (ok && payload.contains("tool-round-trip")) {
                if (!payload.contains("epochMillis")) {
                    json = """
                            {"id":"test","object":"chat.completion","created":123,"model":"demo",
                             "choices":[{"index":0,"message":{"role":"assistant","content":null,
                             "tool_calls":[{"id":"time_call","type":"function","function":{"name":"current_time",
                             "arguments":"{}"}}]},"finish_reason":"tool_calls"}]}
                            """;
                } else {
                    json = json.replace("OK", "tool returned time");
                }
            }
            byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(ok ? 200 : 401, bytes.length);
            try (var out = exchange.getResponseBody()) { out.write(bytes); }
        });
        props.add("babata.models.encryption-key", () -> ConversationTestConfiguration.KEY);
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
        AUDIO.close();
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
    void manualRunPinsVersionsAcrossConcurrentRequestsAndRestart() throws Exception {
        var expiry = Instant.now().plusSeconds(180);
        var alice = jwt("manual-owner", ISSUER, AUD, expiry, signingKey);
        var bob = jwt("manual-other", ISSUER, AUD, expiry, signingKey);
        var json = JsonMapper.builder().build();
        var provider = json.readTree(api(alice, "model-providers", """
                {"name":"demo","baseUrl":"%s","apiKey":"test-only-secret"}
                """.formatted(baseUrl()), 201));
        var model = json.readTree(api(alice, "model-profiles", """
                {"providerId":"%s","name":"chat","modelName":"demo","maxTokens":512}
                """.formatted(provider.get("id").asString()), 201));
        var agent = json.readTree(api(alice, "agents", "{\"name\":\"manual\"}", 201)).get("id").asString();
        String create = """
                {"agentId":"%s","objective":"生成摘要"}
                """.formatted(agent);
        api(alice, "tasks", create, 409);
        api(bob, "tasks", create, 404);
        String draft = """
                {"modelProfileId":"%s","instructions":"v1","capabilityRefs":[]}
                """.formatted(model.get("id").asString());
        assertEquals(200, change(alice, agent + "/draft", 0, draft).statusCode());
        var first = json.readTree(change(alice, agent + "/publish", 1, null).body()).get("id").asString();
        var task = json.readTree(api(alice, "tasks", create, 201)).get("id").asString();
        String path = "tasks/" + task + "/runs";
        String input = "{\"text\":\"hello\"}";
        api(bob, path, input, 404, "one");
        api(alice, path, input, 400);
        api(alice, path, "{}", 400, "one");
        api(alice, path, "{\"text\":123}", 400, "one");
        String accepted;
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var a = pool.submit(() -> api(alice, path, input, 202, "one"));
            var b = pool.submit(() -> api(alice, path, input, 202, "one"));
            accepted = a.get();
            assertEquals(accepted, b.get());
        }
        var run = json.readTree(accepted);
        var id = Long.valueOf(run.get("runId").asString());
        var status = "runs/" + id;
        assertEquals("/api/v1/" + status, run.get("statusUrl").asString());
        api(bob, status, null, 404);
        assertEquals("QUEUED", json.readTree(api(alice, status, null, 200)).get("state").asString());
        api(alice, path, "{\"text\":\"changed\"}", 409, "one");
        api(alice, path, input, 409, "two");
        var owner = accounts.findByIssuerAndOidcSubject(ISSUER, "manual-owner").orElseThrow().getId();
        var queue = steps.findByOwnerIdAndRunIdOrderById(owner, id);
        assertEquals(1, queue.size());
        var step = queue.getFirst();
        assertEquals("agent:" + agent + "@" + first, step.getExecutorRef());
        assertEquals("hello", step.getInput().get("text"));
        var initial = checkpoints.findFirstByOwnerIdAndRunIdAndStepIdOrderByCommittedAtDescIdDesc(
                owner, id, step.getId()).orElseThrow();
        assertNull(initial.getAttemptNo());
        assertEquals("step:" + step.getId() + ":input", initial.getPayloadRef());

        // 新版本发布后由另一个应用实例重放，排除进程内缓存的影响。
        assertEquals(200, change(alice, agent + "/draft", 2, draft.replace("v1", "v2")).statusCode());
        var second = json.readTree(change(alice, agent + "/publish", 3, null).body()).get("id").asString();
        int original = port;
        try (var app = conversationApp()) {
            port = app.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
            assertEquals(accepted, api(alice, path, input, 202, "one"));
            api(alice, status + "/cancel", "{}", 204);
            assertEquals(accepted, api(alice, path, input, 202, "one"));
            var next = json.readTree(api(alice, path, input, 202, "two")).get("runId").asString();
            assertEquals(second, runs.findByOwnerIdAndId(owner, Long.valueOf(next)).orElseThrow()
                    .getVersionSnapshot().get("agentVersionId"));
            api(alice, "runs/" + next + "/cancel", "{}", 204);
        } finally {
            port = original;
        }
        var old = runs.findByOwnerIdAndId(owner, id).orElseThrow();
        var snapshot = old.getVersionSnapshot();
        assertEquals(first, snapshot.get("agentVersionId"));
        assertEquals(java.util.List.of(), snapshot.get("capabilityRefs"));
        assertEquals(512, ((java.util.Map<?, ?>) snapshot.get("model")).get("maxTokens"));
        assertEquals(ExecutionState.CANCELLED, old.getState());
        assertThrows(IllegalStateException.class, () -> old.setState(ExecutionState.QUEUED));
        old.setVersionSnapshot(java.util.Map.of("agentVersionId", second));
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class, () -> runs.saveAndFlush(old));
        assertEquals(first, runs.findByOwnerIdAndId(owner, id).orElseThrow().getVersionSnapshot().get("agentVersionId"));
        var cancelled = steps.findByOwnerIdAndRunIdOrderById(owner, id).getFirst();
        assertEquals(ExecutionState.CANCELLED, cancelled.getStatus());
        assertThrows(IllegalStateException.class, () -> cancelled.setStatus(ExecutionState.RUNNING));
    }

    @Test
    @org.junit.jupiter.api.Timeout(60)
    void concurrentWorkersFenceExpiredAttemptsAndRunAgents() throws Exception {
        var alice = jwt("worker-owner", ISSUER, AUD, Instant.now().plusSeconds(180), signingKey);
        var json = JsonMapper.builder().build();
        var provider = json.readTree(api(alice, "model-providers", """
                {"name":"demo","baseUrl":"%s","apiKey":"test-only-secret"}
                """.formatted(baseUrl()), 201));
        var model = json.readTree(api(alice, "model-profiles", """
                {"providerId":"%s","name":"worker","modelName":"demo"}
                """.formatted(provider.get("id").asString()), 201));
        var agent = json.readTree(api(alice, "agents", "{\"name\":\"worker\"}", 201)).get("id").asString();
        api(alice, "capabilities/mock-write/enable", "{}", 200);
        var draft = """
                {"modelProfileId":"%s","instructions":"original-instructions","capabilityRefs":["mock.write@1"]}
                """.formatted(model.get("id").asString());
        assertEquals(200, change(alice, agent + "/draft", 0, draft).statusCode());
        assertEquals(201, change(alice, agent + "/publish", 1, null).statusCode());
        var owner = accounts.findByIssuerAndOidcSubject(ISSUER, "worker-owner").orElseThrow().getId();
        var create = """
                {"agentId":"%s","objective":"执行测试"}
                """.formatted(agent);
        var path = "tasks/" + json.readTree(api(alice, "tasks", create, 201)).get("id").asString() + "/runs";
        String input = "{\"text\":\"stream-case-tools stream-case-unlimited\"}";
        long id = Long.parseLong(json.readTree(api(alice, path, input, 202, "race")).get("runId").asString());
        try (var other = workerApp(false); var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var peer = other.getBean(StepLeaseService.class);
            // 使用同名工作节点隔离令牌的作用，避免仅靠 worker 名称通过测试。
            var one = pool.submit(() -> leases.claim("worker", 30));
            var two = pool.submit(() -> peer.claim("worker", 30));
            var claimed = java.util.stream.Stream.of(one.get(), two.get()).flatMap(java.util.Optional::stream).toList();
            assertEquals(1, claimed.size());
            var old = claimed.getFirst();
            assertEquals(id, old.runId());
            assertEquals(1, old.attemptNo());
            assertTrue(leases.renew(old, 60));
            var step = steps.findByOwnerIdAndRunIdOrderById(owner, id).getFirst();
            assertTrue(step.getLeaseUntil().isAfter(Instant.now().plusSeconds(40)));
            step.setLeaseUntil(Instant.EPOCH);
            steps.saveAndFlush(step);
            var late = new StepOutcome(ExecutionState.SUCCEEDED, "late", null, null);
            assertFalse(leases.renew(old, 60));
            assertFalse(leases.finish(old, late));
            var current = peer.claim("worker", 30).orElseThrow();
            assertTrue(current.fenceToken() > old.fenceToken());
            assertEquals(2, current.attemptNo());
            assertEquals(old.idempotencyKey(), current.idempotencyKey());
            assertFalse(leases.renew(old, 60));
            assertFalse(leases.finish(old, late));
            assertTrue(peer.finish(current, new StepOutcome(ExecutionState.SUCCEEDED, "current", null, null)));
            assertFalse(peer.finish(current, late));
            var history = attempts.findByOwnerIdAndRunIdAndStepIdOrderByAttemptNo(owner, id, old.stepId());
            assertEquals(2, history.size());
            assertEquals("LEASE_EXPIRED", history.getFirst().getError());
            assertEquals(ExecutionState.SUCCEEDED, history.getLast().getStatus());
            assertEquals("current", steps.findByOwnerIdAndRunIdOrderById(owner, id).getFirst().getOutput().get("text"));
        }

        // 锁定优先级最高的一行，另一个事务必须跳过它并领取下一行。
        var another = "tasks/" + json.readTree(api(alice, "tasks", create, 201)).get("id").asString() + "/runs";
        long lower = Long.parseLong(json.readTree(api(alice, another, input, 202, "low")).get("runId").asString());
        long higher = Long.parseLong(json.readTree(api(alice, path, input, 202, "high")).get("runId").asString());
        var high = steps.findByOwnerIdAndRunIdOrderById(owner, higher).getFirst();
        high.setPriority(10);
        steps.saveAndFlush(high);
        transactions.executeWithoutResult(status -> {
            entityManager.find(high.getClass(), high.getId(), jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
            var skipped = leases.claim("skip", 30).orElseThrow();
            assertEquals(lower, skipped.runId());
            assertTrue(leases.finish(skipped, new StepOutcome(ExecutionState.FAILED, null, null, "TEST")));
        });

        // 使用独立应用的真实定时器和后台身份调用本地模型与授权工具。
        try (var app = workerApp(true)) {
            awaitTask(alice, higher, "SUCCEEDED");
            var visible = json.readTree(api(alice, "runs/" + higher, null, 200));
            assertEquals("hello world", visible.get("text").asString());
            var done = steps.findByOwnerIdAndRunIdOrderById(owner, higher).getFirst();
            assertEquals("hello world", done.getOutput().get("text"));
            assertEquals(9, done.getOutput().get("totalTokens"));
            assertEquals(1, invocations.findByOwnerId(owner).size());
            var slow = json.readTree(api(alice, path, "{\"text\":\"stream-case-slow\"}", 202, "slow"));
            var slowId = Long.parseLong(slow.get("runId").asString());
            awaitTask(alice, slowId, "RUNNING");
            // 长调用跨过两个初始租期，竞争实例仍不能接管。
            Thread.sleep(4200);
            assertTrue(leases.claim("competitor", 30).isEmpty());
            awaitTask(alice, slowId, "SUCCEEDED");
            assertEquals(1, steps.findByOwnerIdAndRunIdOrderById(owner, slowId).getFirst().getAttemptNo());
        }

        // 两个任务在相同配置下入队，较晚到期的高优先级任务应先领取。
        long low = Long.parseLong(json.readTree(api(alice, another, input, 202, "priority-low")).get("runId").asString());
        long top = Long.parseLong(json.readTree(api(alice, path, input, 202, "priority-top")).get("runId").asString());
        var topStep = steps.findByOwnerIdAndRunIdOrderById(owner, top).getFirst();
        topStep.setPriority(10);
        steps.saveAndFlush(topStep);
        var picked = leases.claim("priority", 30).orElseThrow();
        assertEquals(top, picked.runId());
        api(alice, "runs/" + top + "/cancel", "{}", 204);
        assertFalse(leases.renew(picked, 30));
        assertTrue(leases.finish(picked, new StepOutcome(ExecutionState.SUCCEEDED, "late", null, null)));
        assertEquals(ExecutionState.CANCELLED, runs.findByOwnerIdAndId(owner, top).orElseThrow().getState());
        assertNull(steps.findByOwnerIdAndRunIdOrderById(owner, top).getFirst().getOutput());

        // 排队后模型策略被修改时不得静默切换；撤销权限也不能继续调用。
        int before = modelRequests.get();
        var profile = profiles.findByOwnerIdAndId(owner, Long.valueOf(model.get("id").asString())).orElseThrow();
        profile.setTimeoutSeconds(profile.getTimeoutSeconds() + 1);
        profiles.saveAndFlush(profile);
        assertTrue(worker.poll());
        assertEquals(ExecutionState.FAILED, runs.findByOwnerIdAndId(owner, low).orElseThrow().getState());
        var revoked = json.readTree(api(alice, path, input, 202, "revoked")).get("runId").asString();
        changeGrant(grants.findByOwnerId(owner).getFirst().getId(), grant -> grant.setRevokedAt(Instant.now()));
        assertTrue(worker.poll());
        assertEquals(ExecutionState.FAILED, runs.findByOwnerIdAndId(owner, Long.valueOf(revoked)).orElseThrow().getState());
        assertEquals(before, modelRequests.get());
        assertEquals(1, invocations.findByOwnerId(owner).size());
    }

    // 图节点由 JVM 写入到期时间，领取按数据库时钟判断，允许容器时钟略有偏差。
    private StepAttempt awaitBranch(String worker) throws InterruptedException {
        for (int i = 0; i < 50; i++) {
            var attempt = leases.claim(worker, 30);
            if (attempt.isPresent()) return attempt.get();
            Thread.sleep(20);
        }
        throw new AssertionError("未能领取分支 " + worker);
    }

    private void awaitTask(String token, long id, String state) throws Exception {
        var json = JsonMapper.builder().build();
        String actual = "";
        for (int i = 0; i < 100; i++) {
            actual = json.readTree(api(token, "runs/" + id, null, 200)).get("state").asString();
            if (state.equals(actual)) return;
            if ("FAILED".equals(actual)) break;
            Thread.sleep(100);
        }
        assertEquals(state, actual);
    }

    private String publishTaskAgent(String token, String name) throws Exception {
        var json = JsonMapper.builder().build();
        var provider = json.readTree(api(token, "model-providers", """
                {"name":"%s","baseUrl":"%s","apiKey":"test-only-secret"}
                """.formatted(name, baseUrl()), 201));
        var model = json.readTree(api(token, "model-profiles", """
                {"providerId":"%s","name":"%s","modelName":"demo","maxTokens":512}
                """.formatted(provider.get("id").asString(), name), 201));
        var agent = json.readTree(api(token, "agents", "{\"name\":\"" + name + "\"}", 201)).get("id").asString();
        var draft = """
                {"modelProfileId":"%s","instructions":"test","capabilityRefs":[]}
                """.formatted(model.get("id").asString());
        if (name.equals("writes")) {
            api(token, "capabilities/mock-write/enable", "{}", 200);
            draft = draft.replace("[]", "[\"mock.write@1\"]");
        }
        assertEquals(200, change(token, agent + "/draft", 0, draft).statusCode());
        assertEquals(201, change(token, agent + "/publish", 1, null).statusCode());
        return agent;
    }


    private HttpResponse<String> revisionRequest(String token, String path, String body, long revision) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/" + path))
                .timeout(java.time.Duration.ofSeconds(8)).header("Authorization", "Bearer " + token);
        if (body == null) request.header("Last-Event-ID", Long.toString(revision));
        else request.header("If-Match", Long.toString(revision)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        try (var client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private String configured(String token, String agent, String options) throws Exception {
        var body = """
                {"agentId":"%s","objective":"scheduled","options":%s}
                """.formatted(agent, options);
        return "tasks/" + JsonMapper.builder().build().readTree(api(token, "tasks", body, 201)).get("id").asString();
    }

    @Test
    void milestoneTwoWrites() throws Exception {
        var alice = jwt("writes", ISSUER, AUD, Instant.now().plusSeconds(300), signingKey);
        var bob = jwt("writes-other", ISSUER, AUD, Instant.now().plusSeconds(300), signingKey);
        var agent = publishTaskAgent(alice, "writes");
        var json = JsonMapper.builder().build();
        for (String mode : java.util.List.of("TIMEOUT", "ASYNC", "SYNC", "CANCEL", "REJECT", "EXPIRE", "REVOKE")) {
            var task = configured(alice, agent, """
                    {"target":"private-target","mode":"%s"}
                    """.formatted(java.util.Set.of("REJECT", "EXPIRE", "REVOKE").contains(mode) ? "SYNC" : mode));
            var run = enqueue(alice, task + "/runs", "write", "private-message");
            var path = "runs/" + run;
            awaitTask(alice, run, "WAITING_USER");
            api(bob, path + "/audit", null, 404);
            var audit = json.readTree(api(alice, path + "/audit", null, 200));
            assertEquals(0, audit.get("calls").asInt());
            var approval = json.readTree(api(alice, "approvals?status=PENDING", null, 200)).get(0);
            var decision = "approvals/" + approval.get("id").asString() + "/decision";
            var hash = approval.get("payloadHash").asString();
            var body = """
                    {"approved":%s,"payloadHash":"%s"}
                    """.formatted(!mode.equals("REJECT"), hash);
            assertEquals(404, revisionRequest(bob, decision, body, 0).statusCode());
            assertEquals(409, revisionRequest(alice, decision, body.replace(hash, "changed"), 0).statusCode());
            if (mode.equals("EXPIRE")) {
                var row = subscriptions.findById(Long.parseLong(approval.get("id").asString())).orElseThrow();
                row.setExpiresAt(Instant.now().minusSeconds(1));
                subscriptions.saveAndFlush(row);
                assertEquals(409, revisionRequest(alice, decision, body, 1).statusCode());
            } else {
                assertEquals(204, revisionRequest(alice, decision, body, 0).statusCode());
                assertEquals(409, revisionRequest(alice, decision, body, 0).statusCode());
            }
            if (mode.equals("REVOKE")) {
                changeGrant(Long.valueOf(audit.get("grantId").asString()), g -> g.setRevokedAt(Instant.now()));
            }
            waits.deliver();
            waits.resume();
            if (mode.equals("TIMEOUT") || mode.equals("ASYNC")) {
                awaitTask(alice, run, "WAITING_EVENT");
                assertFalse(waits.resume());
                try (var other = workerApp(false)) {
                    var recovered = other.getBean(cc.guyimaple.project.babata.task.service.WaitService.class);
                    recovered.deliver();
                    assertTrue(recovered.resume());
                }
            }
            var failed = java.util.Set.of("REJECT", "EXPIRE", "REVOKE").contains(mode);
            var result = json.readTree(api(alice, path + "/audit", null, 200));
            assertEquals(failed ? 0 : 1, result.get("calls").asInt());
            if (failed) {
                awaitTask(alice, run, "FAILED");
                api(alice, path + "/retry", "{}", 409);
            } else if (mode.equals("SYNC")) {
                assertTrue(worker.poll());
                awaitTask(alice, run, "SUCCEEDED");
                assertEquals(1, json.readTree(api(alice, path + "/audit", null, 200)).get("calls").asInt());
            } else if (!mode.equals("CANCEL")) {
                awaitTask(alice, run, "QUEUED");
                api(alice, path + "/cancel", "{}", 204);
            }
            assertEquals(404, revisionRequest(bob, path + "/events", null, 0).statusCode());
            var events = revisionRequest(alice, path + "/events", null, 1).body();
            assertFalse(events.contains("private-") || events.contains("WAITING_USER"));
            assertTrue(events.contains(failed ? "FAILED" : mode.equals("SYNC") ? "SUCCEEDED" : "CANCELLED"), events);
        }
    }

    @Test
    void milestoneTwoTimersAndSignals() throws Exception {
        var alice = jwt("timers", ISSUER, AUD, Instant.now().plusSeconds(300), signingKey);
        var agent = publishTaskAgent(alice, "timers");
        var task = configured(alice, agent, """
                {"waitType":"USER_INPUT","correlation":"early","cron":"0 0 0 * * *",
                 "timezone":"Asia/Shanghai","misfire":"ONCE"}
                """);
        var json = JsonMapper.builder().build();
        var detail = json.readTree(api(alice, task, null, 200));
        var due = Instant.parse(detail.get("nextFireAt").asString());
        assertEquals(16, due.atZone(java.time.ZoneOffset.UTC).getHour());
        api(alice, "signals", "{\"correlation\":\"early\"}", 202);
        waits.deliver();
        var now = due.plusSeconds(86410);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = pool.submit(() -> timers.fire(now));
            timers.fire(now);
            first.get();
        }
        var id = Long.parseLong(detail.get("id").asString());
        var owner = tasks.findById(id).orElseThrow().getOwnerId();
        var run = runs.findByOwnerIdAndTaskIdAndTriggerKey(owner, id, "CRON:" + due).orElseThrow();
        assertEquals(ExecutionState.WAITING_EVENT, run.getState());
        assertNull(run.getTokenBudget());
        var revision = detail.get("version").asLong();
        assertEquals(204, revisionRequest(alice, task + "/pause", "{}", revision).statusCode());
        assertEquals(409, revisionRequest(alice, task + "/activate", "{}", revision).statusCode());
        assertTrue(waits.resume());
        assertFalse(waits.resume());
        awaitTask(alice, run.getId(), "QUEUED");
        api(alice, "runs/" + run.getId() + "/cancel", "{}", 204);
        assertEquals(204, revisionRequest(alice, task + "/activate", "{}", revision + 1).statusCode());
        assertEquals(1, json.readTree(api(alice, "tasks?state=ACTIVE&limit=1", null, 200)).size());
        var second = enqueue(alice, task + "/runs", "second", "input");
        assertFalse(waits.resume());
        var wait = subscriptions.findFirstByOwnerIdAndRunIdOrderByIdDesc(owner, second).orElseThrow();
        wait.setExpiresAt(Instant.now().minusSeconds(1));
        subscriptions.saveAndFlush(wait);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var timeout = pool.submit(waits::resume);
            api(alice, "runs/" + second + "/cancel", "{}", 204);
            timeout.get();
        }
        assertFalse(waits.resume());
        var terminal = outbox.findTop100ByOwnerIdAndRunIdAndEventNoGreaterThanOrderByEventNo(owner, second, 1);
        assertEquals(1, terminal.size());
        assertTrue(java.util.Set.of("FAILED", "CANCELLED").contains(terminal.getFirst().getKind()));
        assertEquals(204, revisionRequest(alice, task + "/pause", "{}", revision + 2).statusCode());

        var skipped = configured(alice, agent, """
                {"cron":"0 0 0 * * *","timezone":"Asia/Shanghai"}
                """);
        var original = json.readTree(api(alice, skipped, null, 200));
        try (var other = workerApp(false)) {
            other.getBean(cc.guyimaple.project.babata.task.service.TaskMaintenance.class).fire(now);
        }
        assertTrue(runs.findByOwnerIdAndTaskIdAndTriggerKey(owner,
                Long.valueOf(original.get("id").asString()), "CRON:" + due).isEmpty());
        assertTrue(Instant.parse(json.readTree(api(alice, skipped, null, 200)).get("nextFireAt").asString()).isAfter(now));
        assertEquals(204, revisionRequest(alice, skipped + "/pause", "{}", original.get("version").asLong()).statusCode());
    }


    @Test
    void milestoneTwoDeliveryAndRetry() throws Exception {
        var alice = jwt("delivery", ISSUER, AUD, Instant.now().plusSeconds(300), signingKey);
        var agent = publishTaskAgent(alice, "delivery");
        var run = enqueue(alice, manualPath(alice, agent, 50000), "first", "private-delivery");
        var owner = runs.findById(run).orElseThrow().getOwnerId();
        transactions.executeWithoutResult(tx -> {
            var row = runs.findById(run).orElseThrow();
            row.setState(ExecutionState.FAILED);
            runs.saveAndFlush(row);
            assertEquals(2, outbox.findTop100ByOwnerIdAndRunIdAndEventNoGreaterThanOrderByEventNo(owner, run, 0).size());
            tx.setRollbackOnly();
        });
        var messages = outbox.findTop100ByOwnerIdAndRunIdAndEventNoGreaterThanOrderByEventNo(owner, run, 0);
        assertEquals(1, messages.size());
        // 模拟消息已消费但投递确认丢失，重新投递不产生第二条消费记录。
        for (int i = 0; i < 10; i++) waits.deliver();
        var event = outbox.findById(messages.getFirst().getId()).orElseThrow();
        assertTrue(event.isDelivered());
        event.setDelivered(false);
        outbox.saveAndFlush(event);
        waits.deliver();
        assertEquals(1, inbox.findByConsumerAndEventIdIn("wait", java.util.List.of(event.getId())).size());
        var attempt = leases.claim("delivery", 60).orElseThrow();
        assertEquals(run, attempt.runId());
        assertTrue(leases.finish(attempt, new StepOutcome(ExecutionState.FAILED, null, null, "TEST")));
        var retry = "runs/" + run + "/retry";
        var next = api(alice, retry, "{}", 202);
        assertEquals(next, api(alice, retry, "{}", 202));
        // 刷新工作台后按账户重新分页，禁止从历史接口泄露原文。
        var history = "tasks/" + runs.findById(run).orElseThrow().getTaskId() + "/runs?limit=1";
        var first = api(alice, history, null, 200);
        assertFalse(first.contains("private-delivery"));
        assertFalse(first.contains(Long.toString(run)));
        assertTrue(api(alice, history + "&cursor=1", null, 200).contains(Long.toString(run)));
        api(jwt("delivery-other", ISSUER, AUD, Instant.now().plusSeconds(120), signingKey), history, null, 404);
        awaitTask(alice, run, "FAILED");
        var replay = "runs/" + run + "/events";
        var stream = revisionRequest(alice, replay, null, 0).body();
        assertEquals(1, stream.split("FAILED", -1).length - 1);
        assertFalse(stream.contains("private-delivery"));
        outbox.delete(event);
        assertTrue(revisionRequest(alice, replay, null, 0).body().contains("snapshot"));
        var successor = leases.claim("successor", 60).orElseThrow();
        assertTrue(next.contains(Long.toString(successor.runId())));
        assertTrue(leases.finish(successor, new StepOutcome(ExecutionState.SUCCEEDED, "ok", null, null)));
        var dependent = configured(alice, agent, """
                {"waitType":"TASK_COMPLETED","correlation":"%d"}
                """.formatted(successor.runId()));
        var waiting = enqueue(alice, dependent + "/runs", "dependent", "input");
        waits.deliver();
        assertTrue(waits.resume());
        awaitTask(alice, waiting, "QUEUED");
        api(alice, "runs/" + waiting + "/cancel", "{}", 204);
    }

    @Autowired cc.guyimaple.project.babata.orchestration.service.GraphService graphs;

    private String specialist(String token, String name) throws Exception {
        var id = publishTaskAgent(token, name);
        var version = JsonMapper.builder().build().readTree(api(token, "agents/" + id + "/versions", null, 200)).get(0);
        return "agent:" + id + "@" + version.get("id").asString();
    }

    private String publishPlan(String token, String kind, String body, int expected) throws Exception {
        var created = JsonMapper.builder().build().readTree(api(token, kind, body, 201));
        var path = kind + "/" + created.get("id").asString();
        var response = revisionRequest(token, path + "/publish", "{}", created.get("version").asLong());
        assertEquals(expected, response.statusCode(), response.body());
        return path;
    }

    private long invokePlan(String token, String path, String body) throws Exception {
        var result = api(token, path, body, 202, "invoke");
        assertEquals(result, api(token, path, body, 202, "invoke"));
        return Long.parseLong(JsonMapper.builder().build().readTree(result).get("runId").asString());
    }

    @Test
    void milestoneThreeMeeting() throws Exception {
        var alice = jwt("meeting", ISSUER, AUD, Instant.now().plusSeconds(300), signingKey);
        var bob = jwt("meeting-other", ISSUER, AUD, Instant.now().plusSeconds(300), signingKey);
        var agent = specialist(alice, "meeting");
        api(alice, "capabilities/mock-write/enable", "{}", 200);
        var json = JsonMapper.builder().build();
        var definition = """
                {"name":"meeting","schemaVersion":1,"entry":"wait","nodes":[
                  {"id":"wait","type":"WAIT_EVENT","ref":"USER_INPUT","input":{"correlation":"${input.key}"}},
                  {"id":"asr","type":"TOOL","ref":"asr.transcribe@1","input":{"audioId":"${input.audioId}"}},
                  {"id":"summary","type":"AGENT","ref":"%s","input":{"transcriptId":"${steps.asr.output.artifactId}"}},
                  {"id":"approve","type":"APPROVAL","input":{"draft":"${steps.summary.output}"}},
                  {"id":"publish","type":"TOOL","ref":"feishu.doc.publish@1","input":{"draft":"${steps.summary.output}"}}],
                 "edges":[{"from":"wait","to":"asr"},{"from":"asr","to":"summary"},{"from":"summary","to":"approve"},
                          {"from":"approve","to":"publish","when":"approved"}],
                 "policy":{"allow":["mock.write@1"],"target":"demo-box"}}
                """.formatted(agent);
        publishPlan(alice, "workflows", definition.replace("meeting", "tampered")
                .replace("feishu.doc.publish@1\",\"input\":{\"draft\":\"${steps.summary.output}",
                        "feishu.doc.publish@1\",\"input\":{\"draft\":\"${input.audioId}"), 400);
        var path = publishPlan(alice, "workflows", definition, 201);
        api(bob, path, null, 404);
        var input = "{\"audioId\":\"stream-case\",\"key\":\"meeting-ready\"}";
        var run = invokePlan(alice, path + "/runs", input);
        api(alice, path + "/runs", input.replace("stream-case", "other"), 409, "invoke");
        assertTrue(graphs.advance());
        awaitTask(alice, run, "WAITING_EVENT");
        // 等待期间替换草稿目标并发布，原审批必须继续指向旧目标。
        var draft = json.readTree(api(alice, path, null, 200));
        var edit = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/" + path))
                .header("Authorization", "Bearer " + alice).header("Content-Type", "application/json")
                .header("If-Match", draft.get("version").asString())
                .PUT(HttpRequest.BodyPublishers.ofString(draft.get("body").toString().replace("demo-box", "changed"))).build();
        try (var client = HttpClient.newHttpClient()) {
            var saved = client.send(edit, HttpResponse.BodyHandlers.ofString());
            assertEquals(200, saved.statusCode(), saved.body());
            assertEquals(201, revisionRequest(alice, path + "/publish", "{}",
                    json.readTree(saved.body()).get("version").asLong()).statusCode());
        }
        assertTrue(api(alice, path + "/versions/1", null, 200).contains("demo-box"));
        api(alice, "signals", "{\"correlation\":\"meeting-ready\"}", 202);
        try (var other = workerApp(false)) {
            var subscriptions = other.getBean(cc.guyimaple.project.babata.task.service.WaitService.class);
            for (int i = 0; i < 10; i++) subscriptions.deliver();
            assertTrue(subscriptions.resume());
            assertTrue(other.getBean(cc.guyimaple.project.babata.orchestration.service.GraphService.class).advance());
        }
        assertTrue(worker.poll());
        assertTrue(graphs.advance());
        awaitTask(alice, run, "WAITING_USER");
        var calls = invocations.findByOwnerId(runs.findById(run).orElseThrow().getOwnerId());
        assertEquals(1, calls.size());
        assertEquals("asr:" + run + ":asr", calls.getFirst().getIdempotencyKey());
        var auditPath = "runs/" + run + "/audit";
        var audit = json.readTree(api(alice, auditPath, null, 200));
        assertEquals("demo-box", audit.get("target").asString());
        assertEquals("hello world", audit.get("text").asString());
        assertEquals(0, audit.get("calls").asInt());
        var decision = "{\"approved\":true,\"payloadHash\":\"" + audit.get("payloadHash").asString() + "\"}";
        assertEquals(204, revisionRequest(alice, "approvals/" + audit.get("id").asString() + "/decision",
                decision, audit.get("version").asLong()).statusCode());
        waits.deliver();
        assertTrue(waits.resume());
        assertTrue(graphs.advance());
        awaitTask(alice, run, "SUCCEEDED");
        assertEquals(1, json.readTree(api(alice, auditPath, null, 200)).get("calls").asInt());
        assertEquals(5, json.readTree(api(alice, "runs/" + run + "/steps", null, 200)).size());
    }

    @Test
    void milestoneThreeBranches() throws Exception {
        var token = jwt("branches", ISSUER, AUD, Instant.now().plusSeconds(300), signingKey);
        var ref = specialist(token, "branches");
        var definition = """
                {"name":"fanout","schemaVersion":1,"entry":"fork","nodes":[
                  {"id":"fork","type":"PARALLEL"},
                  {"id":"left","type":"AGENT","ref":"%s","input":{"text":"${input.left}"}},
                  {"id":"right","type":"AGENT","ref":"%s","input":{"text":"${input.right}"}},
                  {"id":"merge","type":"JOIN"}],
                 "edges":[{"from":"fork","to":"left"},{"from":"fork","to":"right"},
                          {"from":"left","to":"merge"},{"from":"right","to":"merge"}],
                 "policy":{"allow":[],"maxParallel":2}}
                """.formatted(ref, ref);
        publishPlan(token, "workflows", definition.replace("fanout", "missing-join").replace("JOIN", "PARALLEL"), 400);
        publishPlan(token, "workflows", definition.replace("fanout", "cross-read")
                .replace("input.right", "steps.left.output"), 400);
        var path = publishPlan(token, "workflows", definition, 201);
        var run = invokePlan(token, path + "/runs", "{\"left\":\"red\",\"right\":\"blue\"}");
        assertTrue(graphs.advance());
        var left = awaitBranch("left");
        var right = awaitBranch("right");
        assertEquals(run, left.runId());
        assertNull(runs.findById(run).orElseThrow().getTokenBudget());
        assertEquals(run, right.runId());
        assertNotEquals(left.stepId(), right.stepId());
        assertTrue(leases.finish(left, new StepOutcome(ExecutionState.SUCCEEDED, "first", null, null)));
        assertTrue(leases.finish(right, new StepOutcome(ExecutionState.FAILED, null, null, "NETWORK")));
        assertTrue(graphs.advance());
        assertEquals(3, steps.findByOwnerIdAndRunIdOrderById(left.ownerId(), run).size());
        var retry = steps.findById(right.stepId()).orElseThrow();
        retry.setDueAt(Instant.now().minusSeconds(1));
        steps.saveAndFlush(retry);
        var again = leases.claim("retry", 30).orElseThrow();
        assertEquals(right.stepId(), again.stepId());
        assertEquals(2, again.attemptNo());
        assertTrue(leases.finish(again, new StepOutcome(ExecutionState.SUCCEEDED, "second", null, null)));
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = pool.submit(graphs::advance);
            assertNotEquals(graphs.advance(), first.get());
        }
        awaitTask(token, run, "SUCCEEDED");
        var rows = steps.findByOwnerIdAndRunIdOrderById(left.ownerId(), run);
        assertEquals(4, rows.size());
        var merge = rows.stream().filter(s -> s.getLogicalStepId().equals("merge")).findFirst().orElseThrow();
        assertEquals(2, ((java.util.Map<?, ?>) merge.getOutput().get("branches")).size());
        // 首个分支耗尽预算后，在推进器写入终态前也不能派发兄弟节点。
        var limited = publishPlan(token, "workflows", definition.replace("fanout", "limited"), 201);
        var stopped = invokePlan(token, limited + "/runs", "{\"left\":\"red\",\"right\":\"blue\"}");
        assertTrue(graphs.advance());
        var failed = awaitBranch("limited");
        assertEquals(stopped, failed.runId());
        assertTrue(leases.finish(failed, new StepOutcome(ExecutionState.FAILED, null, null, "BUDGET_EXHAUSTED")));
        assertTrue(leases.claim("blocked", 30).isEmpty());
        assertTrue(graphs.advance());
        awaitTask(token, stopped, "FAILED");
        var skipped = steps.findByOwnerIdAndRunIdOrderById(left.ownerId(), stopped).stream()
                .filter(step -> "PLAN_STOPPED".equals(step.getReason())).findFirst().orElseThrow();
        assertEquals(ExecutionState.CANCELLED, skipped.getStatus());
        assertEquals(0, skipped.getAttemptNo());

        var conditional = definition.replace("fanout", "choice")
                .replace("\"PARALLEL\"", "\"CONDITION\",\"equals\":\"red\",\"input\":{\"value\":\"${input.left}\"}")
                .replace("\"to\":\"left\"", "\"to\":\"left\",\"when\":\"true\"")
                .replace("\"to\":\"right\"", "\"to\":\"right\",\"when\":\"false\"");
        var branch = publishPlan(token, "workflows", conditional, 201);
        var choice = invokePlan(token, branch + "/runs", "{\"left\":\"red\",\"right\":\"blue\"}");
        assertTrue(graphs.advance());
        var picked = awaitBranch("picked");
        assertEquals("red", steps.findById(picked.stepId()).orElseThrow().getInput().get("text"));
        assertTrue(leases.claim("none", 30).isEmpty());
        assertTrue(leases.finish(picked, new StepOutcome(ExecutionState.SUCCEEDED, "red", null, null)));
        assertTrue(graphs.advance());
        awaitTask(token, choice, "SUCCEEDED");
        assertTrue(api(token, "runs/" + choice + "/steps", null, 200).contains("NOT_SELECTED"));
    }

    @Test
    void milestoneThreeSupervisor() throws Exception {
        var token = jwt("team", ISSUER, AUD, Instant.now().plusSeconds(300), signingKey);
        var other = jwt("team-other", ISSUER, AUD, Instant.now().plusSeconds(300), signingKey);
        var definition = """
                {"name":"experts","schemaVersion":1,"members":[
                 {"ref":"%s","keyword":"legal"},{"ref":"%s","keyword":"legal"},{"ref":"%s","keyword":"legal"}],
                 "policy":{"allow":[],"maxDepth":1,"maxCalls":2,"maxParallel":1}}
                """.formatted(specialist(token, "first"), specialist(token, "second"), specialist(token, "third"));
        publishPlan(token, "teams", definition.replace("experts", "deep").replace("Depth\":1", "Depth\":5"), 400);
        publishPlan(token, "teams", definition.replace("experts", "loop").replace("agent:", "team:"), 400);
        publishPlan(token, "teams", definition.replace("experts", "denied").replace("[]", "[\"mock.write@1\"]"), 403);
        var team = publishPlan(token, "teams", definition, 201);
        var path = "capabilities/" + team + "/invoke";
        api(other, path, "{\"text\":\"legal\"}", 404, "other");
        api(token, path, "{\"text\":\"unknown\"}", 400, "unknown");
        api(token, path, "{\"text\":\"legal\",\"secret\":\"private\"}", 400, "extra");
        var run = invokePlan(token, path, "{\"text\":\"legal\"}");
        assertTrue(graphs.advance());
        var calls = invocations.findByOwnerId(runs.findById(run).orElseThrow().getOwnerId());
        assertEquals(1, calls.size());
        assertEquals("team:" + run, calls.getFirst().getIdempotencyKey());
        assertNull(runs.findById(run).orElseThrow().getTokenBudget());
        var tree = "runs/" + run + "/tree";
        api(other, tree, null, 404);
        var trace = api(token, tree, null, 200);
        assertTrue(trace.contains("delegate2") && !trace.contains("delegate3") && !trace.contains("legal"));
        var first = awaitBranch("expert1");
        assertTrue(leases.claim("expert2", 30).isEmpty());
        assertEquals("legal", steps.findById(first.stepId()).orElseThrow().getInput().get("text"));
        api(token, "runs/" + run + "/cancel", "{}", 204);
        assertFalse(leases.active(first));
        assertTrue(leases.finish(first, new StepOutcome(ExecutionState.SUCCEEDED, "late", null, null)));
        assertTrue(graphs.advance());
        awaitTask(token, run, "CANCELLED");
        assertTrue(steps.findByOwnerIdAndRunIdOrderById(first.ownerId(), run).stream()
                .filter(s -> s.getExecutorRef().startsWith("agent:")).allMatch(s -> s.getStatus() == ExecutionState.CANCELLED));
    }

    @Autowired cc.guyimaple.project.babata.domain.task.service.FlowGramService flowGram;
    @Autowired org.springframework.context.ApplicationContext context;

    @Test
    void flowGramApprovalAndRecovery() throws Exception {
        var token = jwt("flow-approval", ISSUER, AUD, Instant.now().plusSeconds(300), signingKey);
        var other = jwt("flow-other", ISSUER, AUD, Instant.now().plusSeconds(300), signingKey);
        var json = JsonMapper.builder().build();
        var path = publishPlan(token, "workflows", """
                {"name":"approved-native","schemaVersion":2,"layout":"free","document":{
                  "nodes":[{"id":"start","type":"start","meta":{"position":{"x":0,"y":0}},
                            "data":{"outputs":{"type":"object","properties":{"n":{"type":"number"}}}}},
                           {"id":"end","type":"end","meta":{"position":{"x":200,"y":0}},
                            "data":{"inputs":{"type":"object","properties":{"n":{"type":"number"}}},
                            "inputsValues":{"n":{"type":"ref","content":["start","n"]}}}}],
                  "edges":[{"sourceNodeID":"start","targetNodeID":"end"}]}}
                """, 201);
        var owner = accounts.findByIssuerAndOidcSubject(ISSUER, "flow-approval").orElseThrow().getId();
        var worker = context.getBean("flowGramWorker");
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var runtime = HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        runtime.createContext("/task/sync", exchange -> {
            var request = json.readTree(exchange.getRequestBody());
            boolean cancel = request.path("cancel").asBoolean(false);
            boolean query = request.path("query").asBoolean(false);
            var response = cancel ? "{\"status\":\"cancelled\"}" : !query ? "{\"status\":\"processing\"}" : """
                    {"status":"succeeded","report":{"outputs":{"n":42},"workflowStatus":{"status":"succeeded"}}}
                    """;
            if (!cancel && !query) {
                assertEquals(42, request.get("inputs").get("n").asInt());
                calls.incrementAndGet();
            }
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (var out = exchange.getResponseBody()) { out.write(bytes); }
        });
        runtime.start();
        var original = new java.util.HashMap<String, Object>();
        try {
            // 只为本次测试的数据库账户开放专属模拟执行器。
            var config = java.util.Map.of("owner", owner.toString(), "token", "x".repeat(32),
                    "url", "http://127.0.0.1:" + runtime.getAddress().getPort());
            config.forEach((field, value) -> {
                original.put(field, org.springframework.test.util.ReflectionTestUtils.getField(worker, field));
                org.springframework.test.util.ReflectionTestUtils.setField(worker, field, value);
            });
            var start = "flowgram/" + path + "/versions/1/runs";
            for (String mode : java.util.List.of("reject", "cancel", "revoke", "success")) {
                var body = "{\"n\":42}";
                var accepted = api(token, start, body, 202, mode);
                var id = json.readTree(accepted).get("runId").asString();
                assertEquals(accepted, api(token, start, body, 202, mode));
                assertEquals(id, json.readTree(api(token, path + "/runs", body, 202, mode)).get("runId").asString());
                api(token, start, "{}", 409, mode);
                api(other, "flowgram/task/report?taskID=" + id, null, 404);
                assertFalse(flowGram.poll());
                var audit = json.readTree(api(token, "runs/" + id + "/audit", null, 200));
                var decision = json.writeValueAsString(java.util.Map.of("approved", !mode.equals("reject"),
                        "payloadHash", audit.get("payloadHash").asString()));
                assertEquals(204, revisionRequest(token, "approvals/" + audit.get("id").asString() + "/decision",
                        decision, audit.get("version").asLong()).statusCode());
                if (mode.equals("reject")) {
                    awaitTask(token, Long.parseLong(id), "FAILED");
                    continue;
                }
                waits.deliver();
                assertTrue(waits.resume());
                long grant = Long.parseLong(audit.get("grantId").asString());
                assertEquals(1, grants.findById(grant).orElseThrow().getUsedCalls());
                assertEquals(1, invocations.findByGrantId(grant).size());
                if (mode.equals("revoke")) changeGrant(grant, g -> g.setRevokedAt(Instant.now()));
                if (mode.equals("cancel")) api(token, "runs/" + id + "/cancel", "{}", 204);
                assertTrue(flowGram.poll());
                assertFalse(flowGram.poll());
                if (mode.equals("success")) {
                    // 模拟下一轮调度从数据库恢复，已接收的任务只能查询，不能再次提交。
                    var pending = steps.findByOwnerIdAndRunIdOrderById(owner, Long.valueOf(id)).getFirst();
                    assertEquals(ExecutionState.WAITING_EVENT, pending.getStatus());
                    assertEquals("flowgram", pending.getLeaseOwner());
                    assertNotNull(pending.getLeaseUntil());
                    pending.setDueAt(Instant.now().minusSeconds(1));
                    steps.saveAndFlush(pending);
                    assertTrue(flowGram.poll());
                    assertNull(steps.findById(pending.getId()).orElseThrow().getLeaseUntil());
                }
                awaitTask(token, Long.parseLong(id), switch (mode) {
                    case "cancel" -> "CANCELLED";
                    case "revoke" -> "FAILED";
                    default -> "SUCCEEDED";
                });
                if (mode.equals("success")) {
                    assertEquals(42, json.readTree(api(token, "flowgram/task/result?taskID=" + id, null, 200))
                            .get("n").asInt());
                }
            }
            assertEquals(1, calls.get());
        } finally {
            runtime.stop(0);
            original.forEach((field, value) -> org.springframework.test.util.ReflectionTestUtils.setField(worker, field, value));
        }
    }

    @Test
    void flowGramDocuments() throws Exception {
        var token = jwt("flowgram", ISSUER, AUD, Instant.now().plusSeconds(300), signingKey);
        var other = jwt("other-flowgram", ISSUER, AUD, Instant.now().plusSeconds(300), signingKey);
        var json = JsonMapper.builder().build();
        var definition = """
                {"name":"native","schemaVersion":2,"layout":"free","editor":{"zoom":2},
                 "document":{"nodes":[{"id":"loop-1","type":"loop","meta":{"position":{"x":1,"y":2}},
                 "blocks":[{"id":"1","type":42,"data":{"plugin":[true,null,3]}},{"id":"b","type":"custom"}],
                 "edges":[{"sourceNodeID":"1","targetNodeID":"b","sourcePortID":0,"targetPortID":"in",
                 "data":{"label":"branch"}}]}],"edges":[]}}
                """;
        var path = publishPlan(token, "workflows", definition, 201);
        var snapshot = json.readTree(api(token, path + "/versions/1", null, 200)).get("body");
        assertEquals(json.readTree(definition).get("document"), snapshot.get("document"));
        assertEquals(2, snapshot.get("editor").get("zoom").asInt());
        api(other, path + "/versions/1", null, 404);
        api(token, path + "/runs", "{}", 403, "no-dag");
        api(token, "flowgram/" + path + "/versions/1/runs", "{}", 403, "disabled");
        publishPlan(token, "workflows", definition.replace("native", "broken")
                .replace("targetNodeID\":\"b", "targetNodeID\":\"missing"), 400);
        publishPlan(token, "teams", definition, 400);
        var fixed = publishPlan(token, "workflows", """
                {"name":"fixed","schemaVersion":2,"layout":"fixed",
                 "document":{"nodes":[{"id":"root","type":"start","blocks":[{"id":"child"}]}]}}
                """, 201);
        assertEquals("fixed", json.readTree(api(token, fixed, null, 200)).get("body").get("layout").asString());
    }

    @Test
    void milestoneThreeCompiler() throws Exception {
        var token = jwt("invalid-plan", ISSUER, AUD, Instant.now().plusSeconds(300), signingKey);
        var simple = """
                {"name":"single","schemaVersion":1,"entry":"a","nodes":[
                 {"id":"a","type":"AGENT","ref":"agent:11@22","input":{"text":"${input.text}"}}],
                 "edges":[],"policy":{}}
                """;
        publishPlan(token, "workflows", simple, 404);
        int index = 0;
        for (var invalid : java.util.List.of(
                simple.replace("Version\":1", "Version\":2"),
                simple.replace("\"entry\":\"a\"", "\"entry\":\"b\""),
                simple.replace("[]", "[{\"from\":\"a\",\"to\":\"a\"}]"),
                simple.replace("input.text", "steps.a.output"),
                simple.replace("input.text", "T(java.lang.Runtime).getRuntime()"),
                simple.replace("AGENT", "SCRIPT"),
                simple.replace("agent:11@22", "agent:11@latest"),
                simple.replace("\"text\":", "\"arbitrary\":"),
                simple.replace("\"policy\":{}", "\"policy\":{\"script\":\"return true\"}"),
                simple.replace("}],", "},{\"id\":\"b\",\"type\":\"JOIN\"}],"))) {
            publishPlan(token, "workflows", invalid.replace("single", "invalid" + index++), 400);
        }
    }

    private String manualPath(String token, String agent, int budget) throws Exception {
        var body = """
                {"agentId":"%s","objective":"演示恢复","tokenBudget":%d}
                """.formatted(agent, budget);
        return "tasks/" + JsonMapper.builder().build().readTree(api(token, "tasks", body, 201)).get("id").asString() + "/runs";
    }

    private long enqueue(String token, String path, String key, String input) throws Exception {
        var accepted = api(token, path, "{\"text\":\"" + input + "\"}", 202, key);
        var json = JsonMapper.builder().build().readTree(accepted);
        assertEquals("/api/v1/runs/" + json.get("runId").asString(), json.get("statusUrl").asString());
        return Long.parseLong(json.get("runId").asString());
    }

    @Test
    @org.junit.jupiter.api.Timeout(60)
    void milestoneOneRestartDemo() throws Exception {
        var alice = jwt("restart-owner", ISSUER, AUD, Instant.now().plusSeconds(180), signingKey);
        var bob = jwt("restart-other", ISSUER, AUD, Instant.now().plusSeconds(180), signingKey);
        var json = JsonMapper.builder().build();
        int original = port;
        long id;
        Long owner;
        Instant deadline;
        String path;
        restartCalls.set(0);
        toolRequests.set(0);
        try {
            try (var first = workerApp(false)) {
                port = first.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
                path = manualPath(alice, publishTaskAgent(alice, "restart"), 50000);
                // api 每次请求后关闭客户端，模型调用期间没有保持任何 HTTP 会话。
                id = enqueue(alice, path, "demo", "stream-case-tools-restart");
                owner = accounts.findByIssuerAndOidcSubject(ISSUER, "restart-owner").orElseThrow().getId();
                deadline = runs.findByOwnerIdAndId(owner, id).orElseThrow().getDeadline();
                assertTrue(first.getBean(cc.guyimaple.project.babata.task.StepWorker.class).poll());
                var step = steps.findByOwnerIdAndRunIdOrderById(owner, id).getFirst();
                assertEquals(ExecutionState.RETRY_WAIT, step.getStatus(), step.getReason());
                assertEquals("NETWORK", step.getReason());
                var saved = checkpoints.findFirstByOwnerIdAndRunIdAndStepIdAndFrameworkStateIsNotNullOrderByIdDesc(
                        owner, id, step.getId()).orElseThrow();
                assertNotNull(saved.getFrameworkKey());
                assertEquals(1, saved.getAttemptNo());
                assertEquals(50000, saved.getTokenBudget());
                assertTrue(saved.getFrameworkState().contains("epochMillis"));
                assertEquals(1, toolRequests.get());
                System.out.println("首次启动，模型在工具返回后暂时不可用，已保存工具轮次。Run " + id);
            }
            // 第一个服务和定时器已关闭，使用相同数据库在新端口恢复。
            try (var second = workerApp(true)) {
                port = second.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
                awaitTask(alice, id, "SUCCEEDED");
                var result = json.readTree(api(alice, "runs/" + id, null, 200));
                assertEquals("hello world", result.get("text").asString());
                assertEquals(9, result.get("usedTokens").asLong());
                assertTrue(result.get("reservedTokens").asLong() > 0);
                var detail = json.readTree(api(alice, "runs/" + id + "/steps", null, 200)).get(0);
                assertEquals(2, detail.get("attemptNo").asInt());
                assertEquals("SUCCEEDED", detail.get("state").asString());
                assertEquals(deadline, runs.findByOwnerIdAndId(owner, id).orElseThrow().getDeadline());
                api(bob, "runs/" + id + "/steps", null, 404);
                assertEquals(id, enqueue(alice, path, "demo", "stream-case-tools-restart"));
                assertEquals(1, invocations.findByOwnerId(owner).size());
                assertEquals(1, toolRequests.get());
                assertEquals(2, restartCalls.get());
                System.out.println("重启后恢复原 Run " + id + "，仅调用一次工具。结果 " + result);
            }
        } finally {
            port = original;
        }
    }

    @Test
    void omittedBudgetKeepsAccountingBeyondFormerLimit() throws Exception {
        var token = jwt("unlimited-owner", ISSUER, AUD, Instant.now().plusSeconds(180), signingKey);
        var agent = publishTaskAgent(token, "unlimited");
        var json = JsonMapper.builder().build();
        var task = json.readTree(api(token, "tasks", """
                {"agentId":"%s","objective":"不限额"}
                """.formatted(agent), 201)).get("id").asString();
        var path = "tasks/" + task;
        assertFalse(json.readTree(api(token, path, null, 200)).get("policy").has("tokenBudget"));
        var id = enqueue(token, path + "/runs", "unlimited", "stream-case");
        var attempt = awaitBranch("unlimited");
        assertEquals(id, attempt.runId());
        assertTrue(journal.reserve(attempt, 1, 200000));
        assertFalse(journal.reserve(attempt, 1, 200000));
        journal.settle(attempt, 1, 160000);
        assertTrue(journal.reserve(attempt, 2, 80000));
        var state = json.readTree(api(token, "runs/" + id, null, 200));
        assertTrue(state.get("tokenBudget").isNull());
        assertEquals(160000, state.get("usedTokens").asLong());
        assertEquals(80000, state.get("reservedTokens").asLong());
        journal.settle(attempt, 2, 70000);
        assertTrue(leases.finish(attempt, new StepOutcome(ExecutionState.SUCCEEDED, "done", null, null)));
        var checkpoint = checkpoints.findFirstByOwnerIdAndRunIdAndStepIdOrderByCommittedAtDescIdDesc(
                attempt.ownerId(), id, attempt.stepId()).orElseThrow();
        assertNull(checkpoint.getTokenBudget());
        assertEquals(230000, checkpoint.getUsedTokens());
    }

    @Test
    void reservesLastTokensOnceAndKeepsRetryBudget() throws Exception {
        var alice = jwt("quota-owner", ISSUER, AUD, Instant.now().plusSeconds(180), signingKey);
        var agent = publishTaskAgent(alice, "quota");
        for (String invalid : java.util.List.of("0", "131073", "1.5", "null")) {
            api(alice, "tasks", """
                    {"agentId":"%s","objective":"额度校验","tokenBudget":%s}
                    """.formatted(agent, invalid), 400);
        }
        var path = manualPath(alice, agent, 10);
        long id = enqueue(alice, path, "quota", "stream-case");
        var attempt = leases.claim("quota", 30).orElseThrow();
        assertEquals(id, attempt.runId());
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = pool.submit(() -> journal.reserve(attempt, 1, 10));
            var other = pool.submit(() -> journal.reserve(attempt, 2, 10));
            boolean won = first.get();
            assertNotEquals(won, other.get());
            journal.settle(attempt, won ? 1 : 2, 7);
            journal.settle(attempt, won ? 1 : 2, 7);
        }
        var run = runs.findByOwnerIdAndId(attempt.ownerId(), id).orElseThrow();
        assertEquals(7, run.getUsedTokens());
        assertEquals(0, run.getReservedTokens());
        assertTrue(leases.finish(attempt, new StepOutcome(ExecutionState.FAILED, null, null, "THROTTLED")));
        var retry = steps.findByOwnerIdAndRunIdOrderById(attempt.ownerId(), id).getFirst();
        assertEquals(ExecutionState.RETRY_WAIT, retry.getStatus());
        retry.setDueAt(Instant.EPOCH);
        steps.saveAndFlush(retry);
        var second = leases.claim("quota", 30).orElseThrow();
        assertFalse(journal.reserve(second, 1, 4));
        assertTrue(journal.reserve(second, 1, 3));
        assertTrue(leases.finish(second, new StepOutcome(ExecutionState.FAILED, null, null, "TIMEOUT")));
        retry = steps.findByOwnerIdAndRunIdOrderById(attempt.ownerId(), id).getFirst();
        retry.setDueAt(Instant.EPOCH);
        steps.saveAndFlush(retry);
        var third = leases.claim("quota", 30).orElseThrow();
        assertFalse(journal.reserve(third, 1, 1));
        assertTrue(leases.finish(third, new StepOutcome(ExecutionState.FAILED, null, null, "NETWORK")));
        assertEquals(ExecutionState.FAILED, runs.findByOwnerIdAndId(attempt.ownerId(), id).orElseThrow().getState());
        long blocked = enqueue(alice, path, "blocked", "stream-case");
        assertTrue(worker.poll());
        var failure = steps.findByOwnerIdAndRunIdOrderById(attempt.ownerId(), blocked).getFirst();
        assertEquals("BUDGET_EXHAUSTED", failure.getReason());

        // 即使重启后出现过期的排队任务，也必须原地结束，不产生模型尝试。
        long expired = enqueue(alice, path, "past-deadline", "stream-case");
        var overdue = runs.findByOwnerIdAndId(attempt.ownerId(), expired).orElseThrow();
        overdue.setDeadline(Instant.EPOCH);
        runs.saveAndFlush(overdue);
        assertTrue(leases.claim("late", 30).isEmpty());
        var expiredStep = steps.findByOwnerIdAndRunIdOrderById(attempt.ownerId(), expired).getFirst();
        assertEquals("DEADLINE_EXCEEDED", expiredStep.getReason());
        assertEquals(0, expiredStep.getAttemptNo());
    }

    @Test
    @org.junit.jupiter.api.Timeout(45)
    void cancellationPreservesPartialOutputAndRecoversAbandonedRequests() throws Exception {
        var token = jwt("partial-owner", ISSUER, AUD, Instant.now().plusSeconds(180), signingKey);
        var path = manualPath(token, publishTaskAgent(token, "partial"), 50000);
        var owner = accounts.findByIssuerAndOidcSubject(ISSUER, "partial-owner").orElseThrow().getId();
        long id = enqueue(token, path, "partial", "stream-case-partial");
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var result = pool.submit(worker::poll);
            for (int i = 0; i < 80; i++) {
                if (api(token, "runs/" + id + "/steps", null, 200).contains("hello")) break;
                Thread.sleep(50);
            }
            api(token, "runs/" + id + "/cancel", "{}", 204);
            assertTrue(result.get(3, java.util.concurrent.TimeUnit.SECONDS));
            var step = steps.findByOwnerIdAndRunIdOrderById(owner, id).getFirst();
            assertEquals(ExecutionState.CANCELLED, step.getStatus());
            assertEquals("hello", step.getPartialText());
            assertNull(step.getOutput());
        }
        long abandoned = enqueue(token, path, "expired", "stream-case");
        var old = leases.claim("offline", 30).orElseThrow();
        api(token, "runs/" + abandoned + "/cancel", "{}", 204);
        var step = steps.findByOwnerIdAndRunIdOrderById(owner, abandoned).getFirst();
        step.setLeaseUntil(Instant.EPOCH);
        steps.saveAndFlush(step);
        assertTrue(leases.claim("replacement", 30).isEmpty());
        assertEquals(ExecutionState.CANCELLED, runs.findByOwnerIdAndId(owner, abandoned).orElseThrow().getState());
        assertFalse(leases.finish(old, new StepOutcome(ExecutionState.SUCCEEDED, "late", null, null)));

        long unknown = enqueue(token, path, "unknown", "stream-case");
        var current = leases.claim("worker", 30).orElseThrow();
        assertTrue(leases.finish(current, new StepOutcome(ExecutionState.FAILED, null, null, "UNKNOWN_EFFECT")));
        assertTrue(leases.claim("replacement", 30).isEmpty());
        assertEquals("RECONCILE", steps.findByOwnerIdAndRunIdOrderById(owner, unknown).getFirst().getReason());
        api(token, "runs/" + unknown + "/cancel", "{}", 204);
    }

    @Test
    void enforcesSharedModelOwnerAndGlobalSlots() throws Exception {
        var expiry = Instant.now().plusSeconds(180);
        var alice = jwt("slots-a", ISSUER, AUD, expiry, signingKey);
        var bob = jwt("slots-b", ISSUER, AUD, expiry, signingKey);
        var modelA = publishTaskAgent(alice, "slots-a");
        var modelB = publishTaskAgent(alice, "slots-b");
        var modelC = publishTaskAgent(bob, "slots-c");
        var modelD = publishTaskAgent(bob, "slots-d");
        var held = new java.util.ArrayList<cc.guyimaple.project.babata.domain.task.StepAttempt>();
        // 同模型第 3 个、同账户第 4 个和全局第 6 个分别等待释放配额。
        for (var model : java.util.List.of(modelA, modelA, modelA, modelB, modelB, modelC, modelC, modelD)) {
            var token = model.equals(modelC) || model.equals(modelD) ? bob : alice;
            var path = manualPath(token, model, 50000);
            long id = enqueue(token, path, "slot", "stream-case");
            var slot = leases.claim("test", 60);
            if (slot.isEmpty()) {
                assertTrue(held.size() == 2 && model.equals(modelA)
                        || held.size() == 3 && model.equals(modelB)
                        || held.size() == 5 && model.equals(modelD));
                api(token, "runs/" + id + "/cancel", "{}", 204);
            } else {
                assertEquals(id, slot.get().runId());
                held.add(slot.get());
            }
        }
        assertEquals(5, held.size());
        for (var attempt : held) {
            assertTrue(leases.finish(attempt, new StepOutcome(ExecutionState.SUCCEEDED, "done", null, null)));
        }
    }

    @Test
    void cancelsOnlyOwnedPersistentRuns() throws Exception {
        var expiry = Instant.now().plusSeconds(120);
        var alice = jwt("task-owner", ISSUER, AUD, expiry, signingKey);
        var bob = jwt("task-other", ISSUER, AUD, expiry, signingKey);
        assertEquals(200, me(alice).statusCode());
        var owner = accounts.findByIssuerAndOidcSubject(ISSUER, "task-owner").orElseThrow().getId();
        var task = new TaskEntity();
        task.setOwnerId(owner);
        task.setObjective("验证取消");
        task.setState(TaskState.ACTIVE);
        task.setExecutorRef("mock@1");
        task.setPolicySnapshot(java.util.Map.of());
        var taskId = tasks.saveAndFlush(task).getId();
        var run = new TaskRunEntity();
        run.setOwnerId(owner);
        run.setTaskId(taskId);
        run.setTriggerKey("manual");
        run.setVersionSnapshot(java.util.Map.of("executor", "mock@1"));
        run.setPlanVersion(1);
        run.setDeadline(expiry);
        run.setState(ExecutionState.QUEUED);
        var id = runs.saveAndFlush(run).getId();
        var stale = runs.findByOwnerIdAndId(owner, id).orElseThrow();
        String path = "runs/" + id + "/cancel";
        api(bob, path, "{}", 404);
        assertEquals(ExecutionState.QUEUED, runs.findByOwnerIdAndId(owner, id).orElseThrow().getState());
        api(alice, path, "{}", 204, "task-cancel");
        api(bob, path, "{}", 404, "task-cancel");
        api(alice, path, "{}", 204);
        var cancelled = runs.findByOwnerIdAndId(owner, id).orElseThrow();
        assertEquals(ExecutionState.CANCELLED, cancelled.getState());
        assertEquals(1L, cancelled.getVersion());
        // 旧领取者不能以取消前的版本重新启动运行。
        stale.setState(ExecutionState.RUNNING);
        assertThrows(org.springframework.dao.OptimisticLockingFailureException.class, () -> runs.saveAndFlush(stale));
        assertEquals(ExecutionState.CANCELLED, runs.findByOwnerIdAndId(owner, id).orElseThrow().getState());
        for (String bad : new String[]{"0", "-1", "01", "9223372036854775808", "1-1-1-1-1"}) {
            api(alice, "runs/" + bad + "/cancel", "{}", 400);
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

    private boolean reserve(String token, Long id, Long resource) {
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
        var resource = 101L;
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
        assertFalse(reserve(alice, grant, 102L));
        assertFalse(reserve(alice, 103L, resource));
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

    @Test
    void validateDeviceProtocolExamples() throws Exception {
        var json = JsonMapper.builder().build();
        var dir = java.nio.file.Path.of("../docs/device");
        var schema = com.networknt.schema.SchemaRegistry.withDefaultDialect(com.networknt.schema.SpecificationVersion.DRAFT_2020_12)
                .getSchema(json.readTree(dir.resolve("v1.schema.json").toFile()));
        var frame = (tools.jackson.databind.node.ObjectNode) json.readTree(dir.resolve("command.json").toFile());
        assertTrue(schema.validate(frame).isEmpty());
        assertTrue(schema.validate(json.readTree(dir.resolve("record.json").toFile())).isEmpty());
        frame.put("protocolVersion",2);
        assertFalse(schema.validate(frame).isEmpty());
        frame.put("protocolVersion",1);
        frame.remove("deviceId");
        assertFalse(schema.validate(frame).isEmpty());
    }

    @Autowired cc.guyimaple.project.babata.device.service.DeviceService devices;

    private String plan(String device, String scenario) {
        return """
                {"deviceId":"%s","resume":"Java-v1","region":"上海","keyword":"Java","salary":"20",
                 "work":"混合","exclude":"外包","limit":"20","minutes":"0","days":"1",
                 "strategy":"confirm","scenario":"%s"}
                """.formatted(device,scenario);
    }

    @Test
    void deviceRecoveryRejectsStaleSessionsAndDuplicateResults() throws Exception {
        var json = JsonMapper.builder().build();
        var owner = jwt("computer", ISSUER, AUD, Instant.now().plusSeconds(120), signingKey);
        var other = jwt("visitor-device", ISSUER, AUD, Instant.now().plusSeconds(120), signingKey);
        var ticket = json.readTree(api(owner,"devices/pair-tickets","{}",200)).get("ticket").asString();
        String body = json.writeValueAsString(java.util.Map.of("ticket",ticket,"name","sim"));
        var creds = json.readTree(api(owner,"device-link",body,200));
        api(owner,"device-link",body,409);
        long id = creds.get("deviceId").asLong();
        String path = "devices/"+id;
        api(other,path+"/revoke","{}",404);
        assertEquals("[]",api(other,"devices",null,200));
        var caps = java.util.List.of("browser.recruitment.mock@1");
        devices.receive("a",id,"HELLO",java.util.Map.of("access",creds.get("access").asString(),"capabilities",caps));
        api(owner,"recruitment",plan(""+id,"normal"),409);
        api(owner,path+"/allow","{}",200);
        devices.disconnect("a",id);
        api(owner,"recruitment",plan(""+id,"normal"),200);
        assertTrue(api(owner,"recruitment",null,200).contains("QUEUED"));
        var second = devices.refresh(creds.get("refresh").asString());
        assertThrows(java.util.NoSuchElementException.class,()->devices.refresh(creds.get("refresh").asString()));
        devices.receive("b",id,"HELLO",java.util.Map.of("access",second.get("access"),"capabilities",caps));
        var cmd = devices.poll("b",id);
        devices.receive("b",id,"COMMAND_ACK",cmd);
        assertTrue(api(owner,"recruitment",null,200).contains("ACKED"));
        // 重建应用上下文，在另一实例用相同数据库恢复 ACK 后断开的会话。
        java.util.Map<String,Object> third;
        try (var app = workerApp(false)) {
            var recovered = app.getBean(cc.guyimaple.project.babata.device.service.DeviceService.class);
            third = recovered.refresh(second.get("refresh").toString());
            recovered.receive("c",id,"HELLO",java.util.Map.of("access",third.get("access"),"capabilities",caps));
        }
        assertThrows(RuntimeException.class,()->devices.poll("b",id));
        var replay = new java.util.HashMap<>(devices.poll("c",id));
        assertEquals(cmd.get("commandId"),replay.get("commandId"));
        assertThrows(RuntimeException.class,()->devices.receive("c",id,"COMMAND_RESULT",cmd));
        devices.receive("c",id,"COMMAND_ACK",replay);
        replay.put("status","SUCCEEDED");
        replay.put("records",java.util.List.of());
        devices.receive("c",id,"COMMAND_RESULT",replay);
        devices.receive("c",id,"COMMAND_RESULT",replay);
        assertEquals("SUCCEEDED",json.readTree(api(owner,"recruitment",null,200)).at("/commands/0/state").asString());
        api(owner,"recruitment",plan(""+id,"normal"),200);
        var queued = deviceCommands.findFirstByDeviceIdAndStateInOrderById(id,java.util.List.of("QUEUED")).orElseThrow();
        queued.setDeadline(Instant.EPOCH);
        deviceCommands.saveAndFlush(queued);
        devices.expire();
        assertEquals("EXPIRED",json.readTree(api(owner,"recruitment",null,200)).at("/commands/0/receipt").asString());
        api(owner,path+"/revoke","{}",200);
        assertThrows(RuntimeException.class,()->devices.poll("c",id));
        assertThrows(RuntimeException.class,()->devices.refresh(third.get("refresh").toString()));
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named="P3_WORKER",matches=".+")
    void desktopBrowserRoundTrip(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        var json=JsonMapper.builder().build();
        var owner=jwt("go-desktop",ISSUER,AUD,Instant.now().plusSeconds(180),signingKey);
        var ticket=json.readTree(api(owner,"devices/pair-tickets","{}",200)).get("ticket").asString();
        var builder=new ProcessBuilder(System.getenv("P3_WORKER"),"-local-test","-server","http://127.0.0.1:"+port,
                "-browser","../web-studio/device-browser.mjs").redirectError(ProcessBuilder.Redirect.INHERIT);
        builder.environment().put("XDG_CONFIG_HOME",dir.toString());
        var process=builder.start();
        try {
            try (var pipe=process.getOutputStream()) {
                pipe.write(("test\n"+ticket+"\nYES\n").getBytes(StandardCharsets.UTF_8));
            }
            var list = awaitDevice(owner,"devices","ONLINE");
            String id=list.at("/0/id").asString();
            api(owner,"devices/"+id+"/allow","{}",200);
            api(owner,"recruitment",plan(id,"lost"),200);
            var table=awaitDevice(owner,"recruitment","SUCCEEDED");
            assertEquals(5,table.get("items").size());
            String item="";
            for(var row:table.get("items")) if ("m1".equals(row.get("externalId").asString())) item=row.get("id").asString();
            String submit="recruitment/items/"+item+"/submit";
            api(owner,submit,"{\"text\":\"first\"}",200);
            var first=json.readTree(api(owner,"approvals",null,200)).get(0);
            api(owner,submit,"{\"text\":\"updated\"}",200);
            var approval=json.readTree(api(owner,"approvals",null,200)).get(0);
            assertNotEquals(first.get("id"),approval.get("id"));
            for(var row:java.util.List.of(first,approval)){
                var decision=revisionRequest(owner,"approvals/"+row.get("id").asString()+"/decision",
                        "{\"approved\":true,\"payloadHash\":\""+row.get("payloadHash").asString()+"\"}",row.get("version").asLong());
                assertEquals(row==first?409:204,decision.statusCode(),decision.body());
            }
            // 共享测试库可能存在超过一批的历史事件，按真实轮询顺序推进到本次写命令入队。
            for (int batch=0;batch<32;batch++) {
                waits.deliver();
                for(int i=0;i<32 && waits.resume();i++) { /* 每轮推进上限与生产调度一致。 */ }
                if (json.readTree(api(owner,"recruitment",null,200)).get("commands").size()==2) break;
            }
            var finished=awaitDevice(owner,"recruitment","mock-"+item);
            assertEquals("SUCCEEDED",finished.at("/commands/0/state").asString());
            try(var files=java.nio.file.Files.walk(dir)){
                assertEquals(1,files.filter(f->f.getFileName().toString().startsWith("receipt-")).count());
            }
            api(owner,"devices/"+id+"/revoke","{}",200);
        } finally { process.destroyForcibly(); }
    }

    private tools.jackson.databind.JsonNode awaitDevice(String owner,String path,String value) throws Exception {
        String last="";
        for(int i=0;i<100;i++){
            last=api(owner,path,null,200);
            if(last.contains(value)) return JsonMapper.builder().build().readTree(last);
            Thread.sleep(200);
        }
        throw new AssertionError(value+" missing: "+last);
    }

    @Autowired cc.guyimaple.project.babata.device.domain.repository.RecruitmentPlanRepository recruitmentPlans;
    @Autowired cc.guyimaple.project.babata.device.domain.repository.DeviceCommandRepository deviceCommands;
    @Autowired cc.guyimaple.project.babata.device.service.RecruitmentService recruitment;

    @Test
    void scheduledSearchHonoursPauseDailyLimitAndRevocation() throws Exception {
        var json = JsonMapper.builder().build();
        var owner = jwt("limits", ISSUER, AUD, Instant.now().plusSeconds(180), signingKey);
        var ticket = json.readTree(api(owner,"devices/pair-tickets","{}",200)).get("ticket").asString();
        var cred = devices.link(ticket,"limited");
        long id = Long.parseLong(cred.get("deviceId").toString());
        devices.receive("local",id,"HELLO",java.util.Map.of("access",cred.get("access"),
                "capabilities",java.util.List.of("browser.recruitment.mock@1")));
        api(owner,"devices/"+id+"/allow","{}",200);
        var cfg = plan(""+id,"normal").replace("\"limit\":\"20\"","\"limit\":\"1\"")
                .replace("\"minutes\":\"0\"","\"minutes\":\"15\"").replace("confirm","draft");
        var task = json.readTree(api(owner,"recruitment",cfg,200)).get("taskId").asString();
        var command = new java.util.HashMap<>(devices.poll("local",id));
        devices.receive("local",id,"COMMAND_ACK",command);
        command.put("status","SUCCEEDED");
        command.put("records",java.util.List.of(
                java.util.Map.of("id","j1","body","上海 Java 混合 35K","thread","hr1"),
                java.util.Map.of("id","j2","body","上海 Java 混合 30K","thread","hr2")));
        devices.receive("local",id,"COMMAND_RESULT",command);
        var dash = json.readTree(api(owner,"recruitment",null,200));
        assertEquals(1,dash.get("items").size());
        String item = dash.at("/items/0/id").asString();
        api(owner,"recruitment/items/"+item+"/submit","{\"text\":\"draft only\"}",409);
        String base = "recruitment/"+task+"/";
        api(owner,base+"search","{}",409);
        api(owner,base+"pause","{}",200);
        var account = accounts.findByIssuerAndOidcSubject(ISSUER,"limits").orElseThrow().getId();
        var row = recruitmentPlans.findByOwnerIdOrderByIdDesc(account).getFirst();
        row.setNextAt(Instant.EPOCH);
        row.setQuotaDate("2000-01-01");
        recruitmentPlans.saveAndFlush(row);
        recruitment.tick();
        assertTrue(devices.poll("local",id).isEmpty());
        api(owner,base+"resume","{}",200);
        row = recruitmentPlans.findById(row.getId()).orElseThrow();
        row.setNextAt(Instant.EPOCH);
        recruitmentPlans.saveAndFlush(row);
        recruitment.tick();
        var second = devices.poll("local",id);
        assertEquals("scan",second.get("action"));
        devices.receive("local",id,"COMMAND_ACK",second);
        var progress = new java.util.HashMap<>(second);
        progress.put("status","TAKEOVER");
        devices.receive("local",id,"COMMAND_PROGRESS",progress);
        api(owner,"devices/"+id+"/revoke","{}",200);
        devices.expire();
        assertEquals("CANCELLED",json.readTree(api(owner,"recruitment",null,200)).at("/commands/0/state").asString());
        api(owner,base+"search","{}",409);
    }

    @Autowired cc.guyimaple.project.babata.device.domain.repository.PairTicketRepository pairTickets;

    @Test
    void pairTicketIsSingleUseAndExpires() throws Exception {
        var json = JsonMapper.builder().build();
        var user = jwt("pair-race",ISSUER,AUD,Instant.now().plusSeconds(120),signingKey);
        String secret = json.readTree(api(user,"devices/pair-tickets","{}",200)).get("ticket").asString();
        var gate = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.Callable<Boolean> attempt = () -> {
            gate.await();
            try {
                devices.link(secret,"test");
                return true;
            } catch (cc.guyimaple.project.babata.domain.task.TaskConflict used) {
                return false;
            }
        };
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var a = pool.submit(attempt);
            var b = pool.submit(attempt);
            gate.countDown();
            assertNotEquals(a.get(),b.get());
        }
        String expired = json.readTree(api(user,"devices/pair-tickets","{}",200)).get("ticket").asString();
        var hash = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(expired.getBytes(StandardCharsets.US_ASCII)));
        transactions.executeWithoutResult(status -> pairTickets.findLockedByDigest(hash).orElseThrow().setExpiresAt(Instant.EPOCH));
        assertThrows(cc.guyimaple.project.babata.domain.task.TaskConflict.class,()->devices.link(expired,"test"));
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
                .method(path.matches("model-(providers|profiles)/[0-9]+") ? "PUT" : "POST",
                        HttpRequest.BodyPublishers.ofString(body));
        try (var client = HttpClient.newHttpClient()) {
            var response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(expected, response.statusCode(), response.body());
            if (expected >= 400) assertError(response, expected);
            assertFalse(response.body().contains("test-only-secret"));
            assertFalse(response.body().contains("private upstream error"));
            assertFalse(response.body().contains("\"apiKey\""));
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
                {"name":"demo","baseUrl":"%s","apiKey":"test-only-secret"}
                """.formatted(baseUrl());
        api(owner, "model-providers", provider.replace(baseUrl(), "https://not-allowed.example"), 400);
        api(owner, "model-providers", provider.replace("test-only-secret", ""), 400);
        var created = api(owner, "model-providers", provider, 201);
        var providerId = Long.valueOf(json.readTree(created).get("id").asString());
        var ciphertext = providers.findById(providerId).orElseThrow().getApiKeyCiphertext();
        assertNotNull(ciphertext);
        assertFalse(ciphertext.contains("test-only-secret"));
        assertFalse(created.contains(ciphertext));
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
        String providerPath = "model-providers/" + json.readTree(created).get("id").asString();
        String profilePath = "model-profiles/" + id;
        api(other, providerPath, provider, 404);
        api(other, profilePath, profile, 404);
        api(owner, providerPath, provider.replace("test-only-secret", "").replace("demo", "updated"), 200);
        assertEquals(ciphertext, providers.findById(providerId).orElseThrow().getApiKeyCiphertext());
        assertTrue(api(owner, profilePath, profile.replace("demo", "changed"), 200).contains("changed"));
        String test = profilePath + "/test";
        api(other, test, "{}", 404);
        assertEquals("{\"ok\":true}", api(owner, test, "{}", 200, "retry-model"));
        assertEquals("{\"ok\":true}", api(owner, test, "{}", 200, "retry-model"));
        api(owner, providerPath, provider.replace("test-only-secret", "incorrect"), 200);
        assertTrue(api(owner, test, "{}", 502).contains("BAD_GATEWAY"));
    }

    @Test
    void builtinToolsAreAvailableWithoutGrantsAndReplayPerOwner() throws Exception {
        var expiry = Instant.now().plusSeconds(120);
        var alice = jwt("tools-user", ISSUER, AUD, expiry, signingKey);
        var bob = jwt("other-tools-user", ISSUER, AUD, expiry, signingKey);
        var json = JsonMapper.builder().build();
        var catalog = json.readTree(api(alice, "capabilities", null, 200));
        assertEquals(2, catalog.size());
        assertEquals("current.time", catalog.get(0).get("descriptor").get("code").asString());
        assertEquals("web.search", catalog.get(1).get("descriptor").get("code").asString());
        assertEquals(catalog, json.readTree(api(alice, "capabilities", null, 200)));
        var owner = accounts.findByIssuerAndOidcSubject(ISSUER, "tools-user").orElseThrow().getId();
        assertTrue(grants.findByOwnerId(owner).isEmpty());
        var path = "capabilities/" + catalog.get(0).get("id").asString() + "/invoke";
        var search = "capabilities/" + catalog.get(1).get("id").asString() + "/invoke";
        var input = "{\"timezone\":\"Asia/Shanghai\"}";
        api(bob, path, input, 403, "a");
        api(alice, path, "{\"timezone\":\"not-a-zone\"}", 400, "a");
        api(alice, path, "{\"extra\":true}", 400, "a");
        api(alice, search, "{\"query\":\"   \"}", 400, "a");
        api(alice, search, "{\"query\":\"demo\",\"limit\":11}", 400, "a");
        api(alice, search, "{\"query\":\"demo\",\"url\":\"other\"}", 400, "a");
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var one = pool.submit(() -> api(alice, path, input, 200, "a"));
            var two = pool.submit(() -> api(alice, path, input, 200, "a"));
            // PostgreSQL JSONB 可能调整字段顺序，按结构比较整个响应。
            assertEquals(json.readTree(one.get()), json.readTree(two.get()));
            var output = json.readTree(one.get()).get("output");
            assertEquals("Asia/Shanghai", output.get("timezone").asString());
            assertTrue(output.get("dateTime").asString().endsWith("+08:00"));
        }
        api(alice, path, "{}", 409, "a");
        api(alice, search, "{\"query\":\"demo\"}", 409, "a");
        var history = invocations.findByOwnerId(owner);
        assertEquals(1, history.size());
        assertNull(history.getFirst().getGrantId());
        var write = json.readTree(api(alice, "capabilities/mock-write/enable", "{}", 200));
        api(alice, "capabilities/" + write.get("id").asString() + "/invoke", "{}", 403, "b");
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
                {"name":"demo","baseUrl":"%s","apiKey":"test-only-secret"}
                """.formatted(baseUrl()), 201));
        var model = json.readTree(api(alice, "model-profiles", """
                {"providerId":"%s","name":"chat","modelName":"demo"}
                """.formatted(provider.get("id").asString()), 201));
        String create = "{\"name\":\"time agent\"}";
        var id = json.readTree(api(alice, "agents", create, 201)).get("id").asString();
        api(alice, "agents", create, 409);
        api(bob, "agents/" + id, null, 404);
        assertEquals("[]", api(bob, "agents", null, 200));
        assertEquals(409, change(alice, id + "/publish", 0, null).statusCode());
        String draft = """
                {"modelProfileId":"%s","instructions":"v1 instructions","capabilityRefs":["mock.write@1"]}
                """.formatted(model.get("id").asString());
        String save = id + "/draft";
        assertEquals(404, change(alice, save, 0, draft).statusCode());
        api(alice, "capabilities/mock-write/enable", "{}", 200);
        assertEquals(404, change(bob, save, 0, draft).statusCode());
        var other = json.readTree(api(bob, "agents", create, 201)).get("id").asString();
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
        var snapshot = snapshots.findById(Long.valueOf(v1)).orElseThrow();
        assertEquals(java.util.List.of("mock.write@1"), snapshot.getCapabilityRefs());
        snapshot.setInstructions("changed");
        assertThrows(DataIntegrityViolationException.class, () -> snapshots.saveAndFlush(snapshot));
        var ownerId = Long.valueOf(json.readTree(me(alice).body()).get("ownerId").asString());
        var ref = new AgentVersionRef(ownerId, Long.valueOf(id), Long.valueOf(v1));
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
        assertEquals("tool returned time", json.readTree(tool).get("output").asString());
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
                {"name":"demo","baseUrl":"%s","apiKey":"test-only-secret"}
                """.formatted(baseUrl()), 201));
        var model = json.readTree(api(alice, "model-profiles", """
                {"providerId":"%s","name":"chat","modelName":"demo"}
                """.formatted(provider.get("id").asString()), 201));
        var id = json.readTree(api(alice, "agents", "{\"name\":\"stream\"}", 201)).get("id").asString();
        var draft = """
                {"modelProfileId":"%s","instructions":"test","capabilityRefs":[]}
                """.formatted(model.get("id").asString());
        assertEquals(200, change(alice, id + "/draft", 0, draft).statusCode());
        assertEquals(201, change(alice, id + "/publish", 1, null).statusCode());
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
        return workerApp(false);
    }

    private org.springframework.context.ConfigurableApplicationContext workerApp(boolean enabled) {
        return new org.springframework.boot.builder.SpringApplicationBuilder(Application.class, ConversationTestConfiguration.class)
                .run("--babata.tasks.enabled=" + enabled, "--babata.tasks.lease-seconds=2",
                        "--babata.tasks.poll-ms=100", "--server.port=0", "--server.address=127.0.0.1", "--spring.datasource.url=" + DB.getJdbcUrl(),
                        "--spring.datasource.username=" + DB.getUsername(), "--spring.datasource.password=" + DB.getPassword(),
                        "--babata.oidc.issuer=" + ISSUER, "--babata.oidc.audience=" + AUD,
                        "--babata.oidc.jwks=http://127.0.0.1:" + keys.getAddress().getPort() + "/keys",
                        "--babata.models.encryption-key=" + ConversationTestConfiguration.KEY,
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
                {"name":"demo","baseUrl":"%s","apiKey":"test-only-secret"}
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
        api(token, "agents/not-a-number", null, 400);
        api(token, "not-a-route", null, 404);
        api(token, "agents", "{\"sensitive-test-value\":", 400);
        api(token, "me", "{}", 405);
        api(token, "agents?cursor=0&page=1", null, 400);
        api(token, "conversations?limit=101", null, 400);
        api(token, "model-profiles?cursor=-1", null, 400);
        var missing = api(token, "conversations/1/messages", "{}", 400);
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
            var stream = streamRequest(token, "1", "test");
            assertError(client.send(stream, HttpResponse.BodyHandlers.ofString()), 404);
            var cancel = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/runs/"
                    + UUID.randomUUID() + "/cancel")).POST(HttpRequest.BodyPublishers.noBody()).build();
            assertError(client.send(cancel, HttpResponse.BodyHandlers.ofString()), 401);
        }
    }
    @Autowired cc.guyimaple.project.babata.device.domain.repository.ArtifactRepository audioAssets;
    @Autowired cc.guyimaple.project.babata.device.service.MeetingService meetingService;
    @Autowired cc.guyimaple.project.babata.device.service.impl.MeetingWorker meetingWorker;

    @Test
    void meetingResumeReviewAndApprove() throws Exception {
        var json = JsonMapper.builder().build();
        var user = jwt("meeting-phone",ISSUER,AUD,Instant.now().plusSeconds(300),signingKey);
        var other = jwt("meeting-other",ISSUER,AUD,Instant.now().plusSeconds(300),signingKey);
        var ticket = json.readTree(api(user,"devices/pair-tickets","{}",200)).get("ticket").asString();
        var cred = devices.link(ticket,"phone");
        long id = Long.parseLong(cred.get("deviceId").toString());
        var caps = java.util.List.of("meeting.record@1");
        devices.receive("first",id,"HELLO",java.util.Map.of("access",cred.get("access"),"capabilities",caps));
        api(user,"devices/"+id+"/allow","{}",409);
        api(user,"devices/"+id+"/allow-recording","{}",200);
        String mid = json.readTree(api(user,"meetings","{\"deviceId\":\""+id+"\"}",200)).get("id").asString();
        assertTrue(json.readTree(api(other,"meetings",null,200)).isEmpty());
        var command = new java.util.HashMap<>(devices.poll("first",id));
        command.put("recordingId",mid);
        devices.receive("first",id,"COMMAND_ACK",command);
        byte[] audio = new byte[4194404];
        var body = new java.util.HashMap<String,String>();
        body.put("deviceId",""+id);
        body.put("commandId",command.get("commandId").toString());
        body.put("recordingId",mid);
        body.put("fenceToken","1");
        body.put("start",Instant.now().minusSeconds(130).toString());
        body.put("end",Instant.now().toString());
        body.put("action","prepare");
        body.put("size",""+audio.length);
        body.put("sha256",java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(audio)));
        var client = HttpClient.newHttpClient();
        var urls = (java.util.Map<?,?>)meetingService.upload("first",body).get("missing");
        assertEquals(2,urls.size());
        putPart(client,urls.get("0"),audio,0,4194304);
        // 更换连接后旧凭据不可用，已上传的分片无需重传。
        var refreshed = devices.refresh(cred.get("refresh").toString());
        devices.receive("second",id,"HELLO",java.util.Map.of("access",refreshed.get("access"),"capabilities",caps));
        var replay = new java.util.HashMap<>(devices.poll("second",id));
        assertEquals(command.get("commandId"),replay.get("commandId"));
        replay.put("recordingId",mid);
        devices.receive("second",id,"COMMAND_ACK",replay);
        assertThrows(RuntimeException.class,()->meetingService.upload("first",body));
        body.put("fenceToken","2");
        urls = (java.util.Map<?,?>)meetingService.upload("second",body).get("missing");
        assertEquals(1,urls.size());
        audio[4194304]=1;
        putPart(client,urls.get("1"),audio,4194304,100);
        body.put("action","complete");
        assertThrows(RuntimeException.class,()->meetingService.upload("second",body));
        body.put("action","prepare");
        urls = (java.util.Map<?,?>)meetingService.upload("second",body).get("missing");
        assertEquals(2,urls.size());
        putPart(client,urls.get("0"),audio,0,4194304);
        body.put("action","complete");
        audio[4194304]=0;
        putPart(client,urls.get("1"),audio,4194304,100);
        var ready = meetingService.upload("second",body);
        assertEquals(ready,meetingService.upload("second",body));
        meetingWorker.tick();
        meetingWorker.tick();
        var m = json.readTree(api(user,"meetings",null,200)).get(0);
        assertEquals("REVIEW",m.get("phase").asString());
        assertEquals(ready.get("artifactId"),m.get("artifactId").asString());
        String path = "meetings/"+mid+"/";
        var file = json.readTree(api(user,path+"download","{}",200));
        assertArrayEquals(audio,client.send(HttpRequest.newBuilder(URI.create(file.get("url").asString())).build(),
                HttpResponse.BodyHandlers.ofByteArray()).body());
        var notes = m.get("notes").asString();
        api(user,path+"submit",json.writeValueAsString(java.util.Map.of("target","mock-folder","notes",notes.replace("[1]","[9]"))),400);
        // 拒绝和过期不能预留任何发布调用，重新送审需绑定新审批。
        for (boolean reject : java.util.List.of(true,false)) {
            var submission = json.readTree(api(user,path+"submit",json.writeValueAsString(
                    java.util.Map.of("target","mock-folder","notes",notes)),200));
            var pending = json.readTree(api(user,"approvals",null,200)).get(0);
            if (reject) {
                var res = revisionRequest(user,"approvals/"+pending.get("id").asString()+"/decision",
                        "{\"approved\":false,\"payloadHash\":\""+pending.get("payloadHash").asString()+"\"}",pending.get("version").asLong());
                assertEquals(204,res.statusCode());
            } else {
                var expiring = subscriptions.findById(Long.valueOf(pending.get("id").asString())).orElseThrow();
                expiring.setExpiresAt(Instant.now().minusSeconds(10));
                subscriptions.saveAndFlush(expiring);
                for (int i=0;i<32 && waits.resume();i++) { /* 处理已过期的审批。 */ }
            }
            meetingWorker.tick();
            var audit = json.readTree(api(user,"runs/"+submission.get("runId").asString()+"/audit",null,200));
            assertEquals(0,audit.get("calls").asInt());
            assertEquals("REVIEW",json.readTree(api(user,"meetings",null,200)).at("/0/phase").asString());
        }
        for (var target : java.util.List.of("mock-folder","mock-other")) {
            api(user,path+"submit",json.writeValueAsString(java.util.Map.of("target",target,"notes",notes)),200);
            var a = json.readTree(api(user,"approvals",null,200)).get(0);
            if ("mock-folder".equals(target)) {
                api(user,path+"submit",json.writeValueAsString(java.util.Map.of("target","mock-other","notes",notes)),200);
            }
            var res = revisionRequest(user,"approvals/"+a.get("id").asString()+"/decision",
                    "{\"approved\":true,\"payloadHash\":\""+a.get("payloadHash").asString()+"\"}",a.get("version").asLong());
            assertEquals("mock-folder".equals(target)?409:204,res.statusCode(),res.body());
        }
        for(int i=0;i<10;i++) {
            waits.deliver();
            while(waits.resume()) { /* 消费已提交事件。 */ }
        }
        meetingWorker.tick();
        meetingWorker.tick();
        var published = json.readTree(api(user,"meetings",null,200)).get(0);
        assertEquals("PUBLISHED",published.get("phase").asString());
        var audit = json.readTree(api(user,"runs/"+published.get("publicationId").asString()+"/audit",null,200));
        assertEquals(1,audit.get("calls").asInt());
        api(other,path+"download","{}",404);
        // 模拟签名到期后触发清理，验证之前的下载地址不再能取得对象。
        var asset = audioAssets.findById(Long.valueOf(ready.get("artifactId").toString())).orElseThrow();
        asset.setCleanupAt(Instant.now().minusSeconds(1));
        audioAssets.saveAndFlush(asset);
        api(user,path+"delete","{}",200);
        meetingWorker.cleanup();
        assertEquals(404,client.send(HttpRequest.newBuilder(URI.create(file.get("url").asString())).build(),
                HttpResponse.BodyHandlers.discarding()).statusCode());
        assertTrue(json.readTree(api(user,"meetings",null,200)).isEmpty());
    }

    private void putPart(HttpClient client,Object url,byte[] audio,int start,int size) throws Exception {
        var res = client.send(HttpRequest.newBuilder(URI.create(url.toString()))
                .PUT(HttpRequest.BodyPublishers.ofByteArray(audio,start,size)).build(),HttpResponse.BodyHandlers.ofString());
        assertEquals(200,res.statusCode());
    }
    private void completeAgent(String output) throws Exception {
        var claim = awaitBranch("planner-worker");
        assertTrue(leases.finish(claim,new StepOutcome(ExecutionState.SUCCEEDED,output,null,null)));
        assertTrue(graphs.advance());
    }

    @Test
    void dynamicReplan() throws Exception {
        var token = jwt("planner", ISSUER, AUD, Instant.now().plusSeconds(300), signingKey);
        var ref = specialist(token,"planner");
        var path = publishPlan(token,"workflows","""
                {"name":"planner","schemaVersion":1,"planner":"%1$s","evaluator":"%1$s","candidates":["%1$s"],
                 "policy":{"timeoutSeconds":120,"tokenBudget":16000,"maxSteps":12}}
                """.formatted(ref),201);
        var run = invokePlan(token,path+"/runs","{\"text\":\"draft\"}");
        assertTrue(graphs.advance());
        var plan = """
                {"steps":[{"stepId":"review","dependsOn":["write"],"ref":"%1$s","input":"check","deliverable":"notes"},
                {"stepId":"write","dependsOn":[],"ref":"%1$s","input":"write","deliverable":"article"}]}
                """.formatted(ref);
        completeAgent(plan);
        completeAgent("first");
        completeAgent("notes");
        completeAgent("{\"decision\":\"REPLAN\",\"reason\":\"repair\"}");
        completeAgent(plan);
        completeAgent("second");
        completeAgent("accepted");
        completeAgent("{\"decision\":\"PASS\",\"reason\":\"ready\"}");
        var row = runs.findById(run).orElseThrow();
        assertEquals(2,row.getPlanVersion());
        assertEquals(ExecutionState.SUCCEEDED,row.getState());
        assertEquals("first",steps.findByOwnerIdAndRunIdAndPlanVersionAndLogicalStepId(
                row.getOwnerId(),run,1,"v1_work_write").orElseThrow().getOutput().get("text"));
        assertTrue(api(token,"runs/"+run,null,200).contains("accepted"));
        var failed = JsonMapper.builder().build().readTree(api(token,path+"/runs","{\"text\":\"cycle\"}",202,"cycle"))
                .get("runId").asString();
        assertTrue(graphs.advance());
        completeAgent(plan.replace("\"dependsOn\":[]","\"dependsOn\":[\"review\"]"));
        assertEquals(ExecutionState.FAILED,runs.findById(Long.parseLong(failed)).orElseThrow().getState());
    }

    @Test
    void nestedTeam() throws Exception {
        var token = jwt("nested", ISSUER, AUD, Instant.now().plusSeconds(300), signingKey);
        var child = publishPlan(token,"teams","""
                {"name":"child","schemaVersion":1,"members":[{"ref":"%s","keyword":"review"}],"policy":{}}
                """.formatted(specialist(token,"reviewer")),201);
        var version = JsonMapper.builder().build().readTree(api(token,child+"/versions/1",null,200));
        var body = """
                {"name":"parent","schemaVersion":1,"members":[{"ref":"team:%s@%s","keyword":"review"}],
                 "policy":{"maxDepth":2,"maxCalls":2}}
                """.formatted(version.get("definitionId").asString(),version.get("id").asString());
        var parent = publishPlan(token,"teams",body,201);
        var run = invokePlan(token,"capabilities/"+parent+"/invoke","{\"text\":\"review\"}");
        assertTrue(graphs.advance());
        completeAgent("reviewed");
        assertTrue(api(token,"runs/"+run,null,200).contains("reviewed"));
        assertEquals(2,invocations.findByOwnerId(runs.findById(run).orElseThrow().getOwnerId()).size());
    }

    @Autowired cc.guyimaple.project.babata.domain.task.service.RenderService renders;
    private static java.nio.file.Path renderRoot;

    @Test
    void creativeWorkflow() throws Exception {
        var token = jwt("creative", ISSUER, AUD, Instant.now().plusSeconds(300), signingKey);
        var other = jwt("other-creative", ISSUER, AUD, Instant.now().plusSeconds(300), signingKey);
        var path = publishPlan(token,"workflows","""
                {"name":"clip","schemaVersion":1,"entry":"concept","policy":{},
                 "nodes":[{"id":"concept","type":"TOOL","ref":"comfy.image@1","input":{"prompt":"${input.text}"}},
                          {"id":"clip","type":"TOOL","ref":"video.compose@1","input":{"artifactId":"${steps.concept.output.artifactId}"}}],
                 "edges":[{"from":"concept","to":"clip"}]}
                """,201);
        var run = invokePlan(token,path+"/runs","{\"text\":\"blue\"}");
        assertTrue(graphs.advance());
        for (var name : java.util.List.of("image.png","video.mp4")) {
            var row = runs.findById(run).orElseThrow();
            assertEquals(ExecutionState.WAITING_EVENT,row.getState());
            assertTrue(renders.poll());
            var step = steps.findByOwnerIdAndRunIdOrderById(row.getOwnerId(),run).getLast();
            var folder = renderRoot.resolve((String)step.getInput().get("jobId"));
            assertTrue(java.nio.file.Files.exists(folder.resolve("request.json")));
            // 默认测试模拟 Worker 回执，配置 Python 后运行同一套真实合成链。
            if (System.getenv("P5_PYTHON") != null) {
                var worker = new ProcessBuilder(System.getenv("P5_PYTHON"),"-B","-c",
                        "from worker import tick,Path,sys; tick(Path(sys.argv[1]),demo=True)",renderRoot.toString())
                        .directory(new java.io.File("../clients/creative")).inheritIO().start();
                assertEquals(0,worker.waitFor());
            } else {
                java.nio.file.Files.writeString(folder.resolve(name),"fixture");
                var checksum = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                        .digest("fixture".getBytes(StandardCharsets.UTF_8)));
                var manifest = "{\"ok\":true,\"bytes\":7,\"sha256\":\""+checksum+"\"}";
                java.nio.file.Files.writeString(folder.resolve("qa.json"),manifest);
                java.nio.file.Files.writeString(folder.resolve("result.json"),manifest);
            }
            Thread.sleep(1100);
            assertTrue(renders.poll());
            assertTrue(graphs.advance());
            var link = "creative/"+step.getId();
            assertTrue(api(token,link+"/qa",null,200).contains("bytes"));
            api(other,link+"/asset",null,404);
            api(token,link+"/asset",null,200);
        }
        assertEquals(ExecutionState.SUCCEEDED,runs.findById(run).orElseThrow().getState());
    }

    @Test
    void plannerConfirmation() throws Exception {
        var token = jwt("approval-planner", ISSUER, AUD, Instant.now().plusSeconds(300), signingKey);
        var ref = specialist(token,"review");
        var path = publishPlan(token,"workflows","""
                {"name":"review","schemaVersion":1,"planner":"%1$s","evaluator":"%1$s","candidates":["%1$s"],
                 "policy":{"tokenBudget":10000,"timeoutSeconds":100}}
                """.formatted(ref),201);
        var run = invokePlan(token,path+"/runs","{\"text\":\"review\"}");
        assertTrue(graphs.advance());
        completeAgent("""
                {"steps":[{"stepId":"one","ref":"%s","dependsOn":[],"input":"review","deliverable":"text"}]}
                """.formatted(ref));
        completeAgent("draft");
        completeAgent("{\"decision\":\"USER_INPUT\",\"reason\":\"confirm draft\"}");
        assertEquals(ExecutionState.WAITING_EVENT,runs.findById(run).orElseThrow().getState());
        var tree = JsonMapper.builder().build().readTree(api(token,"runs/"+run+"/tree",null,200));
        var correlation = tree.get(3).get("confirmation").asString();
        assertTrue(correlation.startsWith("confirm-"));
        api(token,"signals","{\"correlation\":\""+correlation+"\"}",202);
        for (int i=0;i<10;i++) waits.deliver();
        assertTrue(waits.resume());
        assertTrue(graphs.advance());
        assertTrue(api(token,"runs/"+run,null,200).contains("draft"));
    }
}
