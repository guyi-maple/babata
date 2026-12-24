package cc.guyimaple.project.application;

import cc.guyimaple.project.agent.registry.ChatAgentHandle;
import cc.guyimaple.project.agent.registry.service.AgentRegistry;
import cc.guyimaple.project.babata.security.domain.entity.PermissionGrantEntity;
import cc.guyimaple.project.babata.security.domain.repository.AccountRepository;
import cc.guyimaple.project.agent.domain.repository.AgentVersionRepository;
import cc.guyimaple.project.babata.capability.domain.repository.CapabilityInvocationRepository;
import cc.guyimaple.project.babata.security.domain.repository.PermissionGrantRepository;
import cc.guyimaple.project.babata.domain.AgentVersionRef;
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
import cc.guyimaple.project.babata.capability.resource.ResourceFailure;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataIntegrityViolationException;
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
import java.util.Map;
import java.util.List;
import cc.guyimaple.project.babata.domain.task.ProposalContent;
import cc.guyimaple.project.babata.domain.task.ProposalTrigger;
import cc.guyimaple.project.babata.domain.task.TaskConflict;
import cc.guyimaple.project.babata.domain.task.TaskApproval;
import cc.guyimaple.project.babata.domain.task.TaskEffect;
import cc.guyimaple.project.babata.task.service.TaskProgress;
import cc.guyimaple.project.babata.task.service.TaskProposalService;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/** 使用临时 PostgreSQL 和模拟身份端点验证账户隔离及业务接口。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@org.springframework.context.annotation.Import({ResourceDriverFixture.class,MappingFixture.class,ReceiptFixture.class,ArbitraryFixture.class,ConversationTestConfiguration.class})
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
    @Autowired cc.guyimaple.project.babata.model.domain.repository.ModelRevisionRepository revisions;
    @Autowired TaskRepository tasks;
    @Autowired cc.guyimaple.project.babata.task.service.WaitService waits;
    @Autowired cc.guyimaple.project.babata.task.service.TaskMaintenance timers;
    @Autowired cc.guyimaple.project.babata.task.domain.repository.OutboxRepository outbox;
    @Autowired cc.guyimaple.project.babata.task.domain.repository.InboxRepository inbox;
    @Autowired cc.guyimaple.project.babata.task.domain.repository.TaskWaitRepository subscriptions;
    @Autowired StepLeaseService leases;
    @Autowired cc.guyimaple.project.babata.task.StepWorker worker;
    @Autowired cc.guyimaple.project.babata.model.domain.repository.ModelConnectorRepository connectors;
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
    @Autowired AgentRegistry registry;
    private static final java.util.concurrent.atomic.AtomicInteger modelRequests = new java.util.concurrent.atomic.AtomicInteger();

    private static final String SDK_SECRET = UUID.randomUUID().toString();

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry props) throws Exception {
        props.add("babata.task-sdk.secret", () -> SDK_SECRET);
        props.add("babata.tasks.enabled", () -> "false");
        renderRoot = java.nio.file.Files.createTempDirectory("render-test");
        props.add("babata.creative.contracts",() -> ModuleLayout.ROOT.resolve("clients/creative/contracts.json").toString());
        props.add("babata.creative.directory",renderRoot::toString);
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
            modelRequests.incrementAndGet();
            String auth = exchange.getRequestHeaders().getFirst("Authorization");
            boolean ok = "Bearer test-only-secret".equals(auth);
            String json = ok ? """
                    {"id":"test","object":"chat.completion","created":123,"model":"demo",
                     "choices":[{"index":0,"message":{"role":"assistant","content":"OK"},"finish_reason":"stop"}]}
                    """ : "{\"error\":{\"message\":\"private upstream error\"}}";
            String payload = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (ok && payload.contains("BABATA_CHOICES=")) {
                // 模拟主助手只按协议返回动作，若误挂载工具则整个用例失败。
                var mapper = JsonMapper.builder().build();
                var request = mapper.readTree(payload);
                var messages = request.get("messages");
                var text = messages.get(messages.size() - 1).get("content").asString();
                var ref = mapper.readTree(messages.get(0).get("content").asString().split("BABATA_CHOICES=")[1])
                        .at("/0/ref").asString();
                // 测试模型模拟从目录选择一个已发布工作流，生产协议不解析用户命令格式。
                var action = text.startsWith("执行已选流程 ") ? mapper.readTree(text.substring("执行已选流程 ".length()))
                        : text.startsWith("取消单轮 ") ? Map.of("action","manage","task",text.split(" ")[1],
                        "operation","CANCEL_RUN","runId",text.split(" ")[2]) : switch (text) {
                    case "资源查询","立即测试","定时测试","事件测试","缺失输入","配置测试","独立能力","异步测试" -> {
                        var catalog = mapper.readTree(messages.get(0).get("content").asString()
                                .split("BABATA_CATALOG=")[1].split("BABATA_CHOICES=")[0]);
                        var name = text.equals("资源查询") ? "/test.weather@1" : text.equals("独立能力") ? "current.time@1" : text.equals("异步测试")
                                ? ":current.time@2" : ":"+ArbitraryFixture.CODE+"@7";
                        var target = catalog.values().stream().filter(c -> c.get("ref").asString().endsWith(name))
                                .findFirst().orElseThrow();
                        var trigger = switch (text) {
                            case "定时测试" -> Map.of("type","CRON","cron","0 0 * * * *","timezone","UTC");
                            case "事件测试" -> Map.of("type","EVENT","event","sample");
                            default -> Map.of("type","IMMEDIATE");
                        };
                        yield Map.of("action",text.equals("配置测试") ? "configure" : "propose",
                                "ref",target.get("ref").asString(),"objective",text,"trigger",trigger,
                                "input",text.equals("资源查询") || text.equals("缺失输入") || text.equals("独立能力") || text.equals("异步测试") ? Map.of() : Map.of("value",7));
                    }
                    case "委派 office 电脑", "委派未指定电脑" -> {
                        var candidates = mapper.readTree(messages.get(0).get("content").asString().split("BABATA_CHOICES=")[1]);
                        var office = candidates.values().stream().filter(c -> c.path("deviceName").asString("").equals("office"))
                                .findFirst().orElseThrow();
                        yield Map.of("action","acp","deviceId",office.get("deviceId").asString(),
                                "ref",office.get("ref").asString(),"objective","修复加法","input",ENGINEERING_REQUEST);
                    }
                    case "漏掉补一次" -> Map.of("action","delegate","objective","测试汇总","ref",ref,
                            "input","stream-case data","trigger",Map.of("type","CRON","cron","0 0 10 * * *","timezone","Asia/Shanghai"),
                            "misfire","ONCE");
                    case "重置进度" -> Map.of("action","manage","task","测试汇总","operation","REVISE",
                            "patch",Map.of("constraints",Map.of("range","new")),"cursorMode","RESET");
                    case "分两轮生成摘要" -> Map.of("action","delegate","objective","跨会话摘要","ref",ref,
                            "input","stream-case data","trigger",Map.of("type","CRON","cron","0 0 10 * * *","timezone","Asia/Shanghai"),
                            "requirements",Map.of("delivery",Map.of("format","初稿"),"stop",Map.of("maxRuns",2)));
                    case "最近摘要的结果" -> Map.of("action","manage","task","摘要","operation","HISTORY");
                    case "摘要改用表格" -> Map.of("action","manage","task","摘要","operation","REVISE",
                            "patch",Map.of("delivery",Map.of("format","表格"),"constraints",Map.of("limit",3)));
                    case "每天九点汇总测试数据", "事件汇总" -> Map.of("action","delegate","objective","测试汇总",
                            "input","stream-case data","ref",ref,"steps",List.of(ref,ref),
                            "trigger", text.startsWith("每天") ? Map.of("type","CRON","cron","0 0 9 * * *","timezone","Asia/Shanghai")
                                    : Map.of("type","EVENT","event","ready"));
                    case "暂停", "恢复", "结束", "历史", "采用新版", "改为下午三点" -> Map.of("action","manage","task","测试汇总",
                            "operation", Map.of("暂停","PAUSE","恢复","RESUME","结束","STOP","历史","HISTORY",
                                    "采用新版","REBIND","改为下午三点","RESCHEDULE").get(text), "cron","0 0 15 * * *","timezone","Asia/Shanghai");
                    case "问候" -> Map.of("action", "answer", "text", "你好");
                    case "查进度" -> Map.of("action", "recent");
                    case "帮我整理" -> Map.of("action", "clarify", "text", "请提供材料");
                    default -> Map.of("action", "delegate", "objective", "整理测试摘要", "input", "stream-case " + text,
                            "ref", text.equals("伪造") ? "agent-connector:999@1" : ref);
                };
                var chunk = Map.of("id", "plan", "object", "chat.completion.chunk", "created", 123, "model", "demo",
                        "choices", List.of(Map.of("index", 0, "finish_reason", "stop",
                        "delta", Map.of("role", "assistant", "content", mapper.writeValueAsString(action)))));
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                exchange.sendResponseHeaders(request.path("tools").size() == 0 ? 200 : 400, 0);
                try (var out = exchange.getResponseBody()) {
                    out.write(("data: " + mapper.writeValueAsString(chunk) + "\n\ndata: [DONE]\n\n").getBytes(StandardCharsets.UTF_8));
                }
                return;
            }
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
            if (ok && (payload.contains("stream-case") || payload.contains("hello world") && payload.contains("b2-specialist")) && !payload.contains("stream-case-error")) {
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
                    boolean deviceTool = payload.contains("stream-case-device");
                    if (deviceTool && payload.contains("device-tree-marker")) {
                        data = data.replace("hello", "received-tree");
                    } else if (deviceTool || payload.contains("stream-case-tools") && !payload.contains("epochMillis")) {
                        data = """
                                data: {"id":"s","object":"chat.completion.chunk","created":123,"model":"demo","choices":[{"index":0,"delta":{"role":"assistant","tool_calls":[{"index":0,"id":"call1","type":"function","function":{"name":"current_time","arguments":"{}"}}]}}]}

                                data: {"id":"s","object":"chat.completion.chunk","created":123,"model":"demo","choices":[{"index":0,"delta":{},"finish_reason":"tool_calls"}]}

                                data: [DONE]

                                """;
                        // 模拟模型按顺序导航、读取页面，收到树后才总结。
                        if (deviceTool) {
                            boolean opened = payload.contains("navigation-marker");
                            var operation = opened ? "tree" : "navigate";
                            var name = java.util.regex.Pattern.compile("device_[0-9]+_browser_" + operation + "_1").matcher(payload);
                            if (name.find()) {
                                data = data.replace("current_time", name.group()).replace("call1", operation);
                                if (!opened) {
                                    var arguments = java.util.Map.of("url", "https://www.baidu.com");
                                    var mapper = JsonMapper.builder().build();
                                    data = data.replace(mapper.writeValueAsString("{}"),
                                            mapper.writeValueAsString(mapper.writeValueAsString(arguments)));
                                }
                            } else data = "data: [DONE]\n\n";
                        }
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
        props.add("babata.models.allowed-base-urls", () -> baseUrl() + ("true".equals(System.getenv("BABATA_LIVE_TEST"))
                ? "," + System.getenv("BABATA_MODEL_URL") : ""));
        keys.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        keys.start();
        servers = new ResourceServers();
        props.add("babata.resources.allowed-targets", servers::targets);
        props.add("spring.datasource.url", DB::getJdbcUrl);
        props.add("spring.datasource.username", DB::getUsername);
        props.add("spring.datasource.password", DB::getPassword);
        props.add("babata.oidc.issuer", () -> ISSUER);
        props.add("babata.oidc.audience", () -> AUD);
        props.add("babata.oidc.jwks", () -> "http://127.0.0.1:" + keys.getAddress().getPort() + "/keys");
    }

    @AfterAll
    static void close(@Autowired org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler scheduler) {
        // 先停止周期任务，避免关闭临时数据库后仍有轮询线程申请连接。
        scheduler.shutdown();
        if (keys != null) keys.stop(0);
        if (servers != null) servers.close();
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
        var model = json.readTree(api(alice, "connectors/models", """
                {"baseUrl":"%s","apiKey":"test-only-secret","name":"chat","modelKey":"demo","maxTokens":512}
                """.formatted(baseUrl()), 201));
        var agent = json.readTree(api(alice, "agents", "{\"name\":\"manual\"}", 201)).get("id").asString();
        String create = """
                {"agentId":"%s","objective":"生成摘要"}
                """.formatted(agent);
        api(alice, "tasks", create, 409);
        api(bob, "tasks", create, 404);
        String draft = """
                {"modelConnectorId":"%s","instructions":"v1","capabilityRefs":[]}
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
        var model = json.readTree(api(alice, "connectors/models", """
                {"baseUrl":"%s","apiKey":"test-only-secret","name":"worker","modelKey":"demo"}
                """.formatted(baseUrl()), 201));
        var agent = json.readTree(api(alice, "agents", "{\"name\":\"worker\"}", 201)).get("id").asString();
        var draft = """
                {"modelConnectorId":"%s","instructions":"original-instructions","capabilityRefs":["mock.write@1"]}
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

        // 使用独立应用的真实定时器和后台身份调用本地模型与默认工具。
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

        // 停用实例后，排队任务即使已固定修订也不得再调用模型。
        int before = modelRequests.get();
        var connector = connectors.findByOwnerIdAndId(owner, Long.valueOf(model.get("id").asString())).orElseThrow();
        connector.setEnabled(false);
        connectors.saveAndFlush(connector);
        assertTrue(worker.poll());
        assertEquals(ExecutionState.FAILED, runs.findByOwnerIdAndId(owner, low).orElseThrow().getState());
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
        var model = json.readTree(api(token, "connectors/models", """
                {"baseUrl":"%s","apiKey":"test-only-secret","name":"%s","modelKey":"demo","maxTokens":512}
                """.formatted(baseUrl(), name), 201));
        var agent = json.readTree(api(token, "agents", "{\"name\":\"" + name + "\"}", 201)).get("id").asString();
        var draft = """
                {"modelConnectorId":"%s","instructions":"%s","capabilityRefs":[]}
                """.formatted(model.get("id").asString(), name.equals("b2-specialist") ? name : "test");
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
        for (String mode : java.util.List.of("TIMEOUT", "ASYNC", "SYNC", "CANCEL", "REJECT", "EXPIRE")) {
            var task = configured(alice, agent, """
                    {"target":"private-target","mode":"%s"}
                    """.formatted(java.util.Set.of("REJECT", "EXPIRE").contains(mode) ? "SYNC" : mode));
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
            assertFalse(audit.has("grantId"));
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
            var failed = java.util.Set.of("REJECT", "EXPIRE").contains(mode);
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
        // 前序用例共用出站表，先排空残留批次，避免依赖用例执行顺序。
        for (int i=0; i<10; i++) waits.deliver();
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
        deliverPending();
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
        var chat = bindBabata(alice);
        var run = conversationWorkflow(alice, chat, path, "stream-case meeting-ready");
        var key = "proposal-" + lastProposal(alice, chat).split("/")[1];
        api(alice, path + "/runs", input.replace("stream-case", "other"), 409, key);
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
        deliverPending();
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
        // 预算耗尽时立即阻止兄弟节点，转人工后允许取消。
        var limited = publishPlan(token, "workflows", definition.replace("fanout", "limited"), 201);
        var stopped = invokePlan(token, limited + "/runs", "{\"left\":\"red\",\"right\":\"blue\"}");
        assertTrue(graphs.advance());
        var failed = awaitBranch("limited");
        assertEquals(stopped, failed.runId());
        assertTrue(leases.finish(failed, new StepOutcome(ExecutionState.FAILED, null, null, "BUDGET_EXHAUSTED")));
        assertTrue(leases.claim("blocked", 30).isEmpty());
        assertTrue(graphs.advance());
        awaitTask(token, stopped, "WAITING_EVENT");
        assertTrue(api(token,"runs/"+stopped+"/steps",null,200).contains("BUDGET_EXHAUSTED"));
        api(token,"runs/"+stopped+"/cancel","{}",204);
        var skipped = steps.findByOwnerIdAndRunIdOrderById(left.ownerId(), stopped).stream()
                .filter(step -> step.getAttemptNo()==0 && step.getStatus()==ExecutionState.CANCELLED).findFirst().orElseThrow();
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

    @Autowired cc.guyimaple.project.babata.task.service.FlowGramService flowGram;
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
                deliverPending();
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
    void isolatesAccounts() throws Exception {
        var expiry = Instant.now().plusSeconds(120);
        String alice = jwt("alice", ISSUER, AUD, expiry, signingKey);
        String bob = jwt("bob", ISSUER, AUD, expiry, signingKey);
        var response = me(alice);
        assertEquals(200, response.statusCode());
        var owner = accounts.findByIssuerAndOidcSubject(ISSUER, "alice").orElseThrow().getId();
        assertTrue(response.body().contains(owner.toString()));
        assertEquals(response.body(), me(alice).body());
        assertNotEquals(response.body(), me(bob).body());
    }

    @Test
    void validateDeviceProtocolExamples() throws Exception {
        var json = JsonMapper.builder().build();
        var dir = java.nio.file.Path.of("../docs/device");
        var schema = com.networknt.schema.SchemaRegistry.withDefaultDialect(com.networknt.schema.SpecificationVersion.DRAFT_2020_12)
                .getSchema(json.readTree(dir.resolve("v1.schema.json").toFile()));
        var frame = (tools.jackson.databind.node.ObjectNode) json.readTree(dir.resolve("tool-call.json").toFile());
        assertTrue(schema.validate(frame).isEmpty());
        assertTrue(schema.validate(json.readTree(dir.resolve("tool-result.json").toFile())).isEmpty());
        frame.put("protocolVersion",2);
        assertFalse(schema.validate(frame).isEmpty());
        frame.put("protocolVersion",1);
        frame.remove("deviceId");
        assertFalse(schema.validate(frame).isEmpty());
    }

    @Autowired TaskProposalService proposals;

    private String bindBabata(String token) throws Exception {
        var json = JsonMapper.builder().build();
        var ref = json.readTree(api(token, "delegations/choices", null, 200)).at("/0/ref").asString();
        var connector = ref.split("[:@]")[1];
        api(token, "conversations/babata/" + connector, "{}", 204);
        var chat = json.readTree(api(token, "conversations", "{}", 201));
        assertTrue(chat.get("babata").asBoolean());
        assertEquals(connector, chat.get("agentConnectorId").asString());
        return "conversations/" + chat.get("id").asString() + "/messages";
    }

    private String turn(String token, String path, String text, String key) throws Exception {
        var json = JsonMapper.builder().build();
        return json.readTree(api(token, path, json.writeValueAsString(Map.of("text", text)), 200, key))
                .get("payload").asString();
    }

    private String lastProposal(String token, String path) throws Exception {
        var history = JsonMapper.builder().build().readTree(api(token, path, null, 200));
        return "delegations/" + history.get(history.size() - 1).get("proposalId").asString();
    }

    private String decision(String token, String path, boolean approved) throws Exception {
        var json = JsonMapper.builder().build();
        var card = json.readTree(api(token, path, null, 200));
        return json.writeValueAsString(Map.of("revision", card.get("revision"), "digest", card.get("digest"), "approved", approved));
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "BABATA_LIVE_TEST", matches = "true")
    void liveBabataDelegation() throws Exception {
        var token = jwt("live-b1", ISSUER, AUD, Instant.now().plusSeconds(600), signingKey);
        var json = JsonMapper.builder().build();
        // 只发合成材料；真实凭据仅写入隔离数据库，不打印请求或连接器配置。
        var config = Map.of("baseUrl", System.getenv("BABATA_MODEL_URL"), "apiKey", System.getenv("BABATA_MODEL_KEY"),
                "name", "B1", "modelKey", System.getenv("BABATA_MODEL_NAME"), "timeoutSeconds", 90);
        var model = json.readTree(api(token, "connectors/models", json.writeValueAsString(config), 201));
        var agent = json.readTree(api(token, "agents", json.writeValueAsString(Map.of("name", "会议摘要助手",
                "description", "根据提供的文本整理会议决定和待办")), 201)).get("id").asString();
        var draft = Map.of("modelConnectorId", model.get("id").asString(), "instructions",
                "请用中文直接输出会议决定和待办，保留负责人和日期。", "capabilityRefs", List.of());
        assertEquals(200, change(token, agent + "/draft", 0, json.writeValueAsString(draft)).statusCode());
        assertEquals(201, change(token, agent + "/publish", 1, null).statusCode());
        var path = bindBabata(token);
        var question = api(token, path + "/stream", json.writeValueAsString(Map.of("text",
                "请委派摘要助手整理会议纪要，原文我稍后提供，请先问我要材料。")), 200, "clarify");
        assertEventSequence(question, "run.completed");
        assertTrue(question.contains("原文") || question.contains("材料") || question.contains("内容"), question);
        assertEquals("[]", api(token, "tasks", null, 200));
        var answer = turn(token, path, "请委派会议摘要助手整理下列原文：会议决定周三发布，由小林在周二完成联调。", "submit");
        assertTrue(answer.contains("提案"), answer);
        var proposal = lastProposal(token, path);
        var card = json.readTree(api(token, proposal + "/decision", decision(token, proposal, true), 200));
        assertEquals("会议摘要助手", card.get("executorName").asString());
        assertTrue(worker.poll());
        var status = json.readTree(api(token, "runs/" + card.get("runId").asString(), null, 200));
        assertEquals("SUCCEEDED", status.get("state").asString());
        var text = status.get("text").asString();
        assertTrue(text.contains("小林") && text.contains("周三") && text.contains("联调"), text);
        var usage = api(token, path.replace("/messages", "/usage"), null, 200);
        // 新会话不应继承前一会话的原文；收到启动事件后从运行控制接口取消。
        var fresh = bindBabata(token);
        assertNotEquals(path, fresh);
        assertEquals("[]", api(token, fresh, null, 200));
        var observer = jwt("live-observer", ISSUER, AUD, Instant.now().plusSeconds(60), signingKey);
        api(observer, path, null, 404);
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/" + fresh + "/stream"))
                .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                .header("Idempotency-Key", "live-cancel")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("text", "解释项目管理的基本步骤")))).build();
        try (var client = HttpClient.newHttpClient();
             var lines = client.send(request, HttpResponse.BodyHandlers.ofLines()).body()) {
            var stream = lines.iterator();
            assertEquals("id:1", stream.next());
            assertEquals("event:run.started", stream.next());
            var run = json.readTree(stream.next().substring(5)).get("runId").asString();
            api(token, "runs/" + run + "/cancel", "{}", 204);
            var rest = new java.util.ArrayList<String>();
            stream.forEachRemaining(rest::add);
            assertTrue(rest.contains("event:run.cancelled"));
        }
        assertEquals("CANCELLED", json.readTree(api(token, fresh, null, 200)).at("/0/status").asString());
        assertEquals(4, json.readTree(api(token, path, null, 200)).size());
        System.out.println("B1 LIVE " + config.get("modelKey") + " " + card.get("executorName").asString()
                + " " + usage + " runTokens=" + status.get("usedTokens") + " result=" + text.replaceAll("\\s+", " "));
    }

    @Test
    void babataIndependentServicesUseAuthenticatedSdk() throws Exception {
        var owner = jwt("sdk-owner", ISSUER, AUD, Instant.now().plusSeconds(600), signingKey);
        var json = JsonMapper.builder().build();
        var original = port;
        // 两个独立应用仅通过用户 JWT 和服务凭据协作，不能读写对方的 JPA 仓库。
        try (var taskApp = standalone(cc.guyimaple.project.babata.bootstrap.task.TaskApplication.class, 0)) {
            int taskPort = taskApp.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
            port = taskPort;
            publishTaskAgent(owner, "独立助手");
            var choice = json.readTree(api(owner, "delegations/choices", null, 200)).at("/0/ref").asString();
            var tool = json.readTree(api(owner,"capabilities/search?q=current.time",null,200)).get(0);
            assertEquals(1,json.readTree(api(owner,"capabilities/search?q=current.time",null,200)).size());
            assertEquals("[]",api(owner,"capabilities/search?q="+ArbitraryFixture.CODE,null,200));
            assertEquals("DEFAULT",tool.get("publication").asString());
            String capabilityDraft;
            String draft;
            try (var conversationApp = standalone(cc.guyimaple.project.babata.bootstrap.conversation.ConversationApplication.class, taskPort)) {
                port = conversationApp.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
                assertInstanceOf(cc.guyimaple.project.babata.tasksdk.service.impl.RemoteTaskClient.class,
                        conversationApp.getBean(cc.guyimaple.project.babata.tasksdk.service.TaskClient.class));
                api(owner, "conversations/babata/" + choice.split("[:@]")[1], "{}", 204);
                var chat = json.readTree(api(owner, "conversations", "{}", 201));
                var messages = "conversations/" + chat.get("id").asString() + "/messages";
                var reply = turn(owner, messages, "独立部署", "test");
                assertTrue(reply.contains("提案"), reply);
                draft = lastProposal(owner, messages);
                assertTrue(turn(owner,messages,"独立能力","remote-tool").contains("提案"));
                capabilityDraft = lastProposal(owner,messages);
                assertTrue(turn(owner, messages, "历史", "remote-history").contains("未找到任务"));
            }
            port = taskPort;
            var approved = decision(owner,capabilityDraft,true);
            var receipt = api(owner,capabilityDraft+"/decision",approved,200);
            assertEquals(receipt,api(owner,capabilityDraft+"/decision",approved,200));
            assertTrue(taskApp.getBean(cc.guyimaple.project.babata.task.StepWorker.class).poll());
            awaitTask(owner,json.readTree(receipt).get("runId").asLong(),"SUCCEEDED");
            var card = json.readTree(api(owner, draft, null, 200));
            assertEquals("PENDING", card.get("state").asString());
            var fake = Map.of("conversationId", 1, "messageId", 1, "input", "x",
                    "objective", "fake", "executorRef", card.get("executorRef").asString());
            api(owner, "delegations/preview", json.writeValueAsString(fake), 404);
            var result = json.readTree(api(owner, draft + "/decision", decision(owner, draft, true), 200));
            assertTrue(taskApp.getBean(cc.guyimaple.project.babata.task.StepWorker.class).poll());
            assertEquals("SUCCEEDED", json.readTree(api(owner, "runs/" + result.get("runId").asString(), null, 200))
                    .get("state").asString());
        } finally {
            port = original;
        }
    }

    private org.springframework.context.ConfigurableApplicationContext standalone(Class<?> type, int taskPort) {
        return new org.springframework.boot.builder.SpringApplicationBuilder(type)
                .run("--babata.tasks.enabled=false", "--server.port=0", "--server.address=127.0.0.1",
                        "--babata.resources.allowed-targets=" + servers.targets(),
                        "--babata.task-sdk.url=http://127.0.0.1:" + taskPort, "--babata.task-sdk.secret=" + SDK_SECRET,
                        "--spring.datasource.url=" + DB.getJdbcUrl(), "--spring.datasource.username=" + DB.getUsername(),
                        "--spring.datasource.password=" + DB.getPassword(), "--babata.oidc.issuer=" + ISSUER,
                        "--babata.oidc.audience=" + AUD, "--babata.oidc.jwks=http://127.0.0.1:" + keys.getAddress().getPort() + "/keys",
                        "--babata.models.encryption-key=" + ConversationTestConfiguration.KEY,
                        "--babata.models.allowed-base-urls=" + baseUrl());
    }

    private String confirmTurn(String token, String chat, String text) throws Exception {
        var reply = turn(token, chat, text, UUID.randomUUID().toString());
        assertTrue(reply.contains("提案") || reply.contains("确认"), reply);
        var draft = lastProposal(token, chat);
        var body = decision(token, draft, true);
        var receipt = api(token, draft + "/decision", body, 200);
        assertEquals(receipt, api(token, draft + "/decision", body, 200));
        return JsonMapper.builder().build().readTree(receipt).get("taskId").asString();
    }

    @Test
    void b2RollbackAndValidation() throws Exception {
        var owner = jwt("b2-rollback", ISSUER, AUD, Instant.now().plusSeconds(600), signingKey);
        publishTaskAgent(owner, "rollback");
        var client = context.getBean(cc.guyimaple.project.babata.tasksdk.service.TaskClient.class);
        try {
            SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(decoder.decode(owner), List.of()));
            var ref = client.choices().getFirst().ref();
            var trigger = new cc.guyimaple.project.babata.tasksdk.Schedule("CRON", "0 0 9 * * *", "Asia/Shanghai", "ready");
            var invalid = new cc.guyimaple.project.babata.tasksdk.Delegation(11, 12, ref, "invalid", "data",
                    List.of(ref), trigger, 0, null, null);
            assertThrows(IllegalArgumentException.class, () -> client.preview(invalid));
            var valid = new cc.guyimaple.project.babata.tasksdk.Delegation(11, 12, ref, "rollback", "data",
                    List.of(ref), trigger, 5000, "ONCE", "ALLOW");
            var preview = client.preview(valid);
            var decision = new cc.guyimaple.project.babata.tasksdk.Decision(preview.revision(), preview.digest(), true);
            long id = Long.parseLong(preview.id());
            transactions.executeWithoutResult(tx -> {
                assertNotNull(client.decide(id, decision).taskId());
                tx.setRollbackOnly();
            });
            assertEquals("PENDING", client.card(id).state());
        } finally {
            SecurityContextHolder.clearContext();
        }
        assertEquals("[]", api(owner, "workflows", null, 200));
        assertEquals("[]", api(owner, "tasks", null, 200));
    }

    private tools.jackson.databind.JsonNode config(String owner, String kind, String name, String operation,
                                                   int expected, Map<String,Object> extra) throws Exception {
        var json = JsonMapper.builder().build();
        var request = new java.util.HashMap<String,Object>(extra);
        request.put("kind",kind);
        request.put("name",name);
        request.put("operation",operation);
        request.put("expected",expected);
        var key = UUID.randomUUID().toString();
        var body = json.writeValueAsString(request);
        var result = json.readTree(api(owner,"configurations",body,200,key));
        assertEquals(result,json.readTree(api(owner,"configurations",body,200,key)));
        return result;
    }

    private tools.jackson.databind.JsonNode suggested(String owner, String chat, String operation,
                                                       int expected, Map<String,Object> extra) throws Exception {
        var json = JsonMapper.builder().build();
        var command = new java.util.HashMap<String,Object>(extra);
        command.put("kind","WORKFLOW");
        command.put("name","managed");
        command.put("operation",operation);
        command.put("expected",expected);
        var text = "执行已选流程 " + json.writeValueAsString(Map.of("action","configuration","command",command));
        return json.readTree(turn(owner,chat,text,UUID.randomUUID().toString()));
    }

    /** 用户直接配置文本技能和助手，关联现有模型并检查派生实例撤权。 */
    @Test
    void g5OwnerLifecycle() throws Exception {
        var owner = jwt("g5-owner",ISSUER,AUD,Instant.now().plusSeconds(600),signingKey);
        var other = jwt("g5-other",ISSUER,AUD,Instant.now().plusSeconds(600),signingKey);
        var json = JsonMapper.builder().build();
        publishTaskAgent(owner,"base");
        var model = json.readTree(api(owner,"connectors/models",null,200)).get(0);
        var ref = "model:"+model.get("id").asString()+"@"+model.get("revisionId").asString();
        var skill = Map.<String,Object>of("body",Map.of("text","保留来源"));
        config(owner,"SKILL","format","DRAFT",0,skill);
        var release = config(owner,"SKILL","format","PUBLISH",1,Map.of()).get("release").asString();
        assertEquals("REUSE",config(owner,"SKILL","copy","DRAFT",0,skill).get("status").asString());
        var agent = Map.<String,Object>of("body",Map.of("model",ref,"instructions","整理","skill",release));
        var draft = config(owner,"AGENT","writer","DRAFT",0,agent);
        assertEquals("READY",draft.at("/state/check/status").asString(),draft.toString());
        var before = modelRequests.get();
        assertEquals(0,config(owner,"AGENT","writer","TRIAL",1,Map.of()).at("/trial/externalCalls").asInt());
        assertEquals(before,modelRequests.get());
        assertEquals("CONFLICT",config(owner,"AGENT","writer","PUBLISH",0,Map.of()).get("status").asString());
        assertEquals("",config(owner,"AGENT","writer","PUBLISH",1,Map.of()).get("ref").asString());
        assertEquals(1,json.readTree(api(owner,"connectors/agents",null,200)).size());
        var target = config(owner,"AGENT","writer","BIND",2,Map.of()).get("ref").asString();
        assertTrue(target.startsWith("agent-connector:"));
        var binding = Map.<String,Object>of("body",Map.of("implementation","builtin","source",target));
        config(owner,"CONNECTOR","alias","DRAFT",0,binding);
        config(owner,"CONNECTOR","alias","PUBLISH",1,Map.of());
        var alias = config(owner,"CONNECTOR","alias","BIND",2,Map.of()).get("ref").asString();
        assertNotEquals(target,alias);
        assertTrue(config(owner,"AGENT","writer","CHECK",3,Map.of()).at("/impact/configurations").toString().contains("alias"));
        config(owner,"AGENT","writer","REVOKE",3,Map.of());
        var list = json.readTree(api(owner,"connectors/agents",null,200));
        assertEquals(3,list.size());
        assertEquals(1,list.values().stream().filter(c -> c.get("enabled").asBoolean()).count());
        // 即便知道已撤销版本的编号，旧创建接口也不能恢复执行权。
        var oldVersion = list.values().stream().filter(c -> c.get("automatic").asBoolean() && !c.get("enabled").asBoolean())
                .findFirst().orElseThrow().get("agentVersionId").asString();
        api(owner,"connectors/agents",json.writeValueAsString(Map.of("name","bypass","implementation","builtin",
                "agentVersionId",oldVersion)),404);
        var blocked = config(owner,"CONNECTOR","copy","DRAFT",0,binding);
        assertEquals("BLOCKED",blocked.at("/state/check/status").asString());
        config(owner,"AGENT","writer","DISABLE",4,Map.of());
        var rollback = config(owner,"AGENT","writer","ROLLBACK",5,Map.of("rollbackTo",2));
        assertEquals("AGENT:writer@6",rollback.get("release").asString());
        assertEquals("",rollback.get("ref").asString());
        assertEquals(3,json.readTree(api(owner,"connectors/agents",null,200)).size());
        assertEquals("[]",api(other,"configurations",null,200));
        assertEquals("[]",api(other,"configurations/AGENT/writer/history",null,200));
        assertEquals(6,json.readTree(api(owner,"configurations/AGENT/writer/history",null,200)).size());
        var noModel = config(other,"AGENT","writer","DRAFT",0,
                Map.of("body",Map.of("model",ref,"instructions","整理")));
        assertEquals("BLOCKED",noModel.at("/state/check/status").asString());
        assertEquals("BLOCKED",config(other,"AGENT","writer","PUBLISH",1,Map.of()).get("status").asString());
        var missing = config(owner,"CONNECTOR","external","DRAFT",0,Map.of("body",Map.of("implementation","unknown")));
        assertEquals("BLOCKED",missing.at("/state/check/status").asString());
        api(owner,"configurations","""
                {"kind":"SKILL","name":"illegal","operation":"DRAFT","expected":0,"body":{"text":"x","script":"x"}}
                """,400,"script");
    }

    /** 配置助手只消费本人限定的单次操作，不可自批、执行或通过回退继承旧权限。 */
    @Test
    void g5AssistantLifecycle() throws Exception {
        var owner = jwt("g5-chat",ISSUER,AUD,Instant.now().plusSeconds(600),signingKey);
        publishTaskAgent(owner,"base");
        var chat = bindBabata(owner);
        var json = JsonMapper.builder().build();
        var ref = "agent-connector:"+json.readTree(api(owner,"connectors/agents",null,200)).at("/0/id").asString()+"@1";
        var draft = Map.<String,Object>of("body",Map.of("steps",List.of(ref,ref),"tokenBudget",2048));
        assertEquals(1,suggested(owner,chat,"DRAFT",0,draft).get("revision").asInt());
        assertEquals("NEEDS_PERMISSION",suggested(owner,chat,"PUBLISH",1,Map.of()).get("status").asString());
        var trial = suggested(owner,chat,"TRIAL",1,Map.of());
        assertEquals(2,trial.at("/trial/trace").size());
        var invalid = "执行已选流程 " + json.writeValueAsString(Map.of("action","configuration","command",
                Map.of("kind","WORKFLOW","name","managed","operation","AUTHORIZE","permit","PUBLISH","expected",1)));
        assertTrue(turn(owner,chat,invalid,"self").contains("不能授予"));
        config(owner,"WORKFLOW","managed","AUTHORIZE",1,Map.of("permit","PUBLISH"));
        assertEquals("WORKFLOW:managed@3",suggested(owner,chat,"PUBLISH",2,Map.of()).get("release").asString());
        assertEquals("REUSE",suggested(owner,chat,"DRAFT",3,draft).get("status").asString());
        assertEquals("NEEDS_PERMISSION",suggested(owner,chat,"BIND",3,Map.of()).get("status").asString());
        assertEquals("[]",api(owner,"tasks",null,200));
        config(owner,"WORKFLOW","managed","AUTHORIZE",3,Map.of("permit","BIND"));
        var active = suggested(owner,chat,"BIND",4,Map.of());
        var workflow = active.get("ref").asString();
        assertTrue(workflow.startsWith("workflow:"),active.toString());
        var task = active.at("/state/runtime/taskId").asString();
        assertEquals("[]",api(owner,"tasks/"+task+"/runs",null,200));
        assertEquals(1,json.readTree(api(owner,"workflows",null,200)).size());
        // 配置绑定不会自动执行，普通委派再次从目录解析刚发布的版本。
        var proposal = "执行已选流程 " + json.writeValueAsString(Map.of("action","propose","ref",workflow,
                "objective","验证已绑定的流程","input",Map.of("text","stream-case data")));
        assertEquals(task,confirmTurn(owner,chat,proposal));
        assertEquals(1,json.readTree(api(owner,"tasks/"+task+"/runs",null,200)).size());
        config(owner,"WORKFLOW","managed","AUTHORIZE",5,Map.of("permit","DISABLE"));
        suggested(owner,chat,"DISABLE",6,Map.of());
        assertEquals("CANCELLED",json.readTree(api(owner,"tasks/"+task,null,200)).get("state").asString());
        config(owner,"WORKFLOW","managed","AUTHORIZE",7,Map.of("permit","ROLLBACK","rollbackTo",3));
        assertEquals("NEEDS_PERMISSION",suggested(owner,chat,"ROLLBACK",8,Map.of("rollbackTo",2)).get("status").asString());
        var restored = suggested(owner,chat,"ROLLBACK",8,Map.of("rollbackTo",3));
        assertEquals("WORKFLOW:managed@9",restored.get("release").asString());
        assertEquals("",restored.get("ref").asString());
        assertTrue(restored.get("source").asString().startsWith("BABATA:"));
        assertEquals("NEEDS_PERMISSION",suggested(owner,chat,"BIND",9,Map.of()).get("status").asString());
    }

    /** 模拟两次会话委派和修订，独立工作进程从数据库恢复原始要求。 */
    @Test
    void g4PersistentSpec() throws Exception {
        var token = jwt("g4-spec", ISSUER, AUD, Instant.now().plusSeconds(600), signingKey);
        publishTaskAgent(token, "g4-agent");
        var first = bindBabata(token);
        var id = confirmTurn(token, first, "分两轮生成摘要");
        var path = "tasks/" + id;
        var json = JsonMapper.builder().build();
        var due = Instant.parse(json.readTree(api(token,path,null,200)).get("nextFireAt").asString());
        try (var app = workerApp(false)) {
            app.getBean(cc.guyimaple.project.babata.task.service.TaskMaintenance.class).fire(due);
            assertTrue(app.getBean(cc.guyimaple.project.babata.orchestration.service.GraphService.class).advance());
            assertTrue(app.getBean(cc.guyimaple.project.babata.task.StepWorker.class).poll());
            assertTrue(app.getBean(cc.guyimaple.project.babata.orchestration.service.GraphService.class).advance());
        }
        var second = bindBabata(token);
        var report = turn(token,second,"最近摘要的结果","g4-history");
        assertTrue(report.contains("hello world") && report.contains("初稿"),report);
        // 对同一版本生成两张卡，后确认的旧卡不能覆盖已经提交的要求。
        turn(token,first,"摘要改用表格","older");
        var stale = lastProposal(token,first);
        assertEquals(id, confirmTurn(token,second,"摘要改用表格"));
        api(token, stale + "/decision", decision(token, stale, true), 409);
        timers.fire(due.plusSeconds(86400));
        timers.fire(due.plusSeconds(172800));
        var history = json.readTree(api(token,path+"/runs",null,200));
        assertEquals(2,history.size());
        var old = runs.findById(history.at("/1/runId").asLong()).orElseThrow().getVersionSnapshot();
        var changed = runs.findById(history.at("/0/runId").asLong()).orElseThrow().getVersionSnapshot();
        assertEquals(1,old.get("triggerVersion"));
        assertEquals(2,changed.get("triggerVersion"));
        assertTrue(old.get("input").toString().contains("初稿"));
        assertFalse(old.get("spec").toString().contains("表格"));
        assertTrue(changed.get("input").toString().contains("表格"));
        assertEquals(TaskState.COMPLETED,tasks.findById(Long.valueOf(id)).orElseThrow().getState());
        assertTrue(graphs.advance());
        assertTrue(context.getBean(cc.guyimaple.project.babata.task.StepWorker.class).poll());
        assertTrue(graphs.advance());
    }

    /** 模拟暂停期间错过多轮，恢复后由持久计时器只补一次。 */
    @Test
    void g4ResumeOnce() throws Exception {
        var token = jwt("g4-once", ISSUER, AUD, Instant.now().plusSeconds(600), signingKey);
        publishTaskAgent(token,"g4-once");
        var chat = bindBabata(token);
        var id = confirmTurn(token,chat,"漏掉补一次");
        var task = tasks.findById(Long.valueOf(id)).orElseThrow();
        var triggers = context.getBean(cc.guyimaple.project.babata.task.domain.repository.TaskTriggerRepository.class);
        assertEquals(id,confirmTurn(token,chat,"暂停"));
        var timer = triggers.findByOwnerIdAndTaskIdAndType(task.getOwnerId(),task.getId(),"CRON").orElseThrow();
        timer.setNextFireAt(Instant.now().minusSeconds(259200));
        triggers.saveAndFlush(timer);
        timers.fire(Instant.now());
        assertEquals("[]",api(token,"tasks/"+id+"/runs",null,200));
        assertEquals(id,confirmTurn(token,chat,"恢复"));
        timers.fire(Instant.now());
        timers.fire(Instant.now());
        assertEquals(1,JsonMapper.builder().build().readTree(api(token,"tasks/"+id+"/runs",null,200)).size());
        assertEquals(id,confirmTurn(token,chat,"结束"));
    }

    /** 不同授权命名空间允许同键独立记账，结束后迟到的结果仍可核对。 */
    @Test
    void g4LateReceipt() throws Exception {
        var token = jwt("g4-progress", ISSUER, AUD, Instant.now().plusSeconds(600), signingKey);
        publishTaskAgent(token,"g4-progress");
        var chat = bindBabata(token);
        long id = Long.parseLong(confirmTurn(token,chat,"事件汇总"));
        var service = context.getBean(TaskProgress.class);
        var effect = new TaskEffect("same","send","room","data","alpha");
        var beta = new TaskEffect("same","send","room","data","beta");
        try {
            SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(decoder.decode(token),List.of()));
            service.approve(id,tasks.findById(id).orElseThrow().getVersion(),
                    new TaskApproval(Map.of("lang","zh"),"send","room","data",1,Instant.now().plusSeconds(600),"alpha"));
            assertThrows(TaskConflict.class,() -> service.reserve(id,beta));
            assertEquals("SEND",service.reserve(id,effect));
            service.approve(id,tasks.findById(id).orElseThrow().getVersion(),
                    new TaskApproval(Map.of(),"send","room","data",1,Instant.now().plusSeconds(600),"beta"));
            assertEquals("SEND",service.reserve(id,beta));
        } finally {
            SecurityContextHolder.clearContext();
        }
        var run = JsonMapper.builder().build().readTree(api(token,"tasks/"+id+"/events","{\"event\":\"ready\"}",202,"once"));
        assertTrue(graphs.advance());
        var runId = run.get("runId").asLong();
        var owner = tasks.findById(id).orElseThrow().getOwnerId();
        var step = steps.findByOwnerIdAndRunIdOrderById(owner,runId).getFirst();
        assertEquals(Long.toString(id),confirmTurn(token,chat,"重置进度"));
        assertEquals(Long.toString(id),confirmTurn(token,chat,"结束"));
        assertTrue(graphs.advance());
        assertEquals("CANCELLED",runs.findById(runId).orElseThrow().getState().name());
        api(token,"tasks/"+id+"/events","{\"event\":\"ready\"}",409,"new");
        try {
            SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(decoder.decode(token),List.of()));
            var bytes = "content".getBytes(StandardCharsets.UTF_8);
            var hash = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
            assertThrows(IllegalArgumentException.class,() ->
                    service.settleAsset(id,effect,"receipt","asset","old",step.getId(),bytes,"incorrect"));
            service.settleAsset(id,effect,"receipt","asset","old",step.getId(),bytes,hash);
            assertArrayEquals(bytes,service.asset(id,"alpha","same"));
            assertEquals(Map.of(),service.read(id,"alpha","same").get("position"));
            var url = "tasks/"+id+"/progress/asset?namespace=alpha&key=same";
            assertEquals("content",api(token,url,null,200));
            api(jwt("g4-other", ISSUER, AUD, Instant.now().plusSeconds(600), signingKey),url,null,404);
            assertTrue(service.read(id,"alpha","same").toString().contains("resultHash"));
            var current = service.read(id,"same");
            assertEquals("beta",current.get("namespace"));
            var pending = (Map<?,?>) current.get("effect");
            assertEquals("RECONCILE",pending.get("state"));
            assertFalse(pending.containsKey("asset"));
            assertFalse(pending.containsKey("result"));
            assertFalse(current.get("recent").toString().contains(hash));
            assertEquals("RECONCILE",service.reserve(id,beta));
            assertThrows(TaskConflict.class,() -> service.purge(id,"alpha","same"));
            assertThrows(TaskConflict.class,() -> service.settle(id,effect,"receipt","changed","old"));
            // 只将测试回执的保留时间移至过去，验证清理不解除去重。
            var progress = context.getBean(cc.guyimaple.project.babata.task.domain.repository.TaskProgressRepository.class);
            var row = progress.findByOwnerIdAndTaskIdAndBusinessKey(owner,id,"ns:alpha:effect:same").orElseThrow();
            row.getData().put("retainUntil",Instant.EPOCH.toString());
            progress.saveAndFlush(row);
            service.purge(id,"alpha","same");
            assertThrows(java.util.NoSuchElementException.class,() -> service.asset(id,"alpha","same"));
            assertEquals("CONFIRMED",service.reserve(id,effect));
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void b2Progress() throws Exception {
        var token = jwt("b2-progress", ISSUER, AUD, Instant.now().plusSeconds(600), signingKey);
        publishTaskAgent(token, "progress");
        var chat = bindBabata(token);
        var id = Long.parseLong(confirmTurn(token, chat, "事件汇总"));
        var service = context.getBean(TaskProgress.class);
        var effect = new TaskEffect("first", "send", "room", "approved");
        var next = new TaskEffect("second", "send", "room", "approved");
        var version = tasks.findById(id).orElseThrow().getVersion();
        try {
            SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(decoder.decode(token), List.of()));
            var expired = new TaskApproval(Map.of(), "send", "room", "approved", 1, Instant.EPOCH);
            assertThrows(IllegalArgumentException.class, () -> service.approve(id, version, expired));
            var grant = new TaskApproval(Map.of("city", "重庆"), "send", "room", "approved", 1,
                    Instant.now().plusSeconds(300));
            service.approve(id, version, grant);
            assertThrows(TaskConflict.class, () -> service.reserve(id, new TaskEffect("first","send","room","changed")));
            assertThrows(TaskConflict.class, () -> service.reserve(id, new TaskEffect("first","send","other","approved")));
            assertEquals("SEND", service.reserve(id, effect));
            // 未落回执即重启，只能对账，不能再次消费授权。
            try (var app = workerApp(false)) {
                var restarted = app.getBean(TaskProgress.class);
                assertEquals("RECONCILE", restarted.reserve(id, effect));
                restarted.settle(id, effect, "receipt", "result", "offset");
            }
            assertEquals("CONFIRMED", service.reserve(id, effect));
            assertTrue(service.read(id, "first").toString().contains("offset"));
            assertThrows(TaskConflict.class, () -> service.reserve(id, next));
            service.approve(id, tasks.findById(id).orElseThrow().getVersion(), grant);
            service.revoke(id, tasks.findById(id).orElseThrow().getVersion());
            assertThrows(TaskConflict.class, () -> service.reserve(id, next));
            assertThrows(TaskConflict.class, () -> service.approve(id, version, grant));
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    void b2RecurringConversation() throws Exception {
        var owner = jwt("b2-owner", ISSUER, AUD, Instant.now().plusSeconds(600), signingKey);
        var other = jwt("b2-other", ISSUER, AUD, Instant.now().plusSeconds(600), signingKey);
        var json = JsonMapper.builder().build();
        publishTaskAgent(owner, "b2-specialist");
        var chat = bindBabata(owner);
        var id = confirmTurn(owner, chat, "每天九点汇总测试数据");
        var path = "tasks/" + id;
        assertEquals(1, json.readTree(api(owner, "tasks", null, 200)).size());
        assertEquals("[]", api(owner, path + "/runs", null, 200));
        api(other, path, null, 404);
        var detail = json.readTree(api(owner, path, null, 200));
        var due = Instant.parse(detail.get("nextFireAt").asString());
        assertEquals(1, due.atZone(java.time.ZoneOffset.UTC).getHour());
        var definition = json.readTree(api(owner, "workflows", null, 200)).get(0);
        var workflow = "workflows/" + definition.get("id").asString();
        assertEquals(id, definition.get("taskId").asString());
        // 每轮重新启动完整应用，从数据库领取定时器，不保持浏览器或会话连接。
        for (int round = 0; round < 2; round++) {
            try (var app = workerApp(false)) {
                var timer = app.getBean(cc.guyimaple.project.babata.task.service.TaskMaintenance.class);
                var graph = app.getBean(cc.guyimaple.project.babata.orchestration.service.GraphService.class);
                var executor = app.getBean(cc.guyimaple.project.babata.task.StepWorker.class);
                timer.fire(due);
                timer.fire(due);
                for (int i = 0; i < 2; i++) {
                    assertTrue(graph.advance());
                    assertTrue(executor.poll());
                }
                assertTrue(graph.advance());
            }
            var history = json.readTree(api(owner, path + "/runs", null, 200));
            assertEquals(round + 1, history.size());
            var run = history.at("/0/runId").asString();
            assertEquals("hello world", json.readTree(api(owner, "runs/" + run, null, 200)).path("text").asString());
            // 发布新的预算不应更换已确认的执行版本。
            if (round == 0) {
                var edit = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/" + workflow))
                        .header("Authorization", "Bearer " + owner).header("Content-Type", "application/json")
                        .header("If-Match", definition.get("version").asString())
                        .PUT(HttpRequest.BodyPublishers.ofString(definition.get("body").toString().replace("131072","65536"))).build();
                try (var client = HttpClient.newHttpClient()) {
                    var saved = client.send(edit, HttpResponse.BodyHandlers.ofString());
                    assertEquals(200, saved.statusCode(), saved.body());
                    assertEquals(201, revisionRequest(owner, workflow + "/publish", "{}",
                            json.readTree(saved.body()).get("version").asLong()).statusCode());
                }
            }
            assertEquals(1, history.at("/0/planVersion").asInt());
            assertEquals(1, history.at("/0/triggerVersion").asInt());
            due = due.plusSeconds(86400);
            assertEquals(due.toString(), json.readTree(api(owner, path, null, 200)).get("nextFireAt").asString());
        }
        var second = bindBabata(owner);
        assertEquals(id, confirmTurn(owner, second, "采用新版"));
        assertNotEquals(detail.at("/policy/boundVersion").asString(),
                json.readTree(api(owner, path, null, 200)).at("/policy/boundVersion").asString());
        turn(owner, chat, "暂停", "stale");
        var stale = lastProposal(owner, chat);
        assertEquals(id, confirmTurn(owner, second, "改为下午三点"));
        api(owner, stale + "/decision", decision(owner, stale, true), 409);
        assertTrue(json.readTree(api(owner, stale, null, 200)).get("conflict").asString().contains("0 0 15"));
        assertEquals(id, confirmTurn(owner, second, "暂停"));
        timers.fire(due);
        assertEquals(id, confirmTurn(owner, second, "恢复"));
        var history = turn(owner, second, "历史", "history");
        assertTrue(history.contains("0 0 9") && history.contains("0 0 15") && history.contains("SUCCEEDED"), history);
        assertEquals(id, confirmTurn(owner, second, "结束"));
        timers.fire(due.plusSeconds(86400));
        assertEquals(2, json.readTree(api(owner, path + "/runs", null, 200)).size());
        assertEquals("CANCELLED", json.readTree(api(owner, path, null, 200)).get("state").asString());
        var eventTask = confirmTurn(owner, second, "事件汇总");
        assertTrue(turn(owner, second, "暂停", "ambiguous").contains("同名"));
        var event = "tasks/" + eventTask + "/events";
        var message = json.writeValueAsString(Map.of("event","ready"));
        var receipt = api(owner, event, message, 202, "delivery");
        assertEquals(receipt, api(owner, event, message, 202, "delivery"));
        api(owner, event, message, 409, "busy");
        api(other, event, message, 404, "delivery");
        var runId = json.readTree(receipt).get("runId").asString();
        assertEquals(eventTask, confirmTurn(owner, second, "取消单轮 " + eventTask + " " + runId));
        graphs.advance();
        awaitTask(owner, Long.parseLong(runId), "CANCELLED");
        assertEquals(receipt, api(owner, event, message, 202, "delivery"));
    }

    @Test
    void babataDelegatesOnlyAfterConfirmation() throws Exception {
        var owner = jwt("assistant-owner", ISSUER, AUD, Instant.now().plusSeconds(600), signingKey);
        var other = jwt("assistant-other", ISSUER, AUD, Instant.now().plusSeconds(600), signingKey);
        var json = JsonMapper.builder().build();
        api(owner, "conversations", "{}", 409);
        publishTaskAgent(owner, "摘要助手");
        var path = bindBabata(owner);
        assertEquals("{}", api(other, "conversations/babata", null, 200));
        assertEquals("你好", turn(owner, path, "问候", "q"));
        assertTrue(turn(owner, path, "伪造", "bad").contains("没有匹配"));
        assertEquals("请提供材料", turn(owner, path, "帮我整理", "clarify"));
        var answer = turn(owner, path, "材料", "source");
        assertTrue(answer.contains("提案"), answer);
        assertEquals(answer, turn(owner, path, "材料", "source"));
        var draft = lastProposal(owner, path);
        api(other, draft, null, 404);
        var confirm = decision(owner, draft, true);
        // 人为回滚整个提交事务，覆盖任务、触发器、步骤和回执的共同边界。
        var client = context.getBean(cc.guyimaple.project.babata.tasksdk.service.TaskClient.class);
        try {
            SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(decoder.decode(owner), List.of()));
            var target = client.card(Long.parseLong(draft.substring(draft.lastIndexOf('/') + 1)));
            var data = proposals.get(Long.parseLong(target.id()));
            var changed = new cc.guyimaple.project.babata.tasksdk.Delegation(Long.parseLong(data.conversationId()),
                    Long.parseLong(data.messageId()), target.executorRef(), "修改后的目标", target.input());
            assertThrows(TaskConflict.class, () -> client.preview(changed));
            var submit = json.readValue(confirm, cc.guyimaple.project.babata.tasksdk.Decision.class);
            transactions.executeWithoutResult(tx -> {
                assertNotNull(client.decide(Long.parseLong(target.id()), submit).runId());
                tx.setRollbackOnly();
            });
            assertEquals("PENDING", client.card(Long.parseLong(target.id())).state());
        } finally {
            SecurityContextHolder.clearContext();
        }
        api(owner, draft + "/decision", confirm.replace(":1", ":2"), 409);
        api(other, draft + "/decision", confirm, 404);
        assertEquals("[]", api(owner, "tasks", null, 200));
        // 两个 HTTP 请求并发确认同一修订，响应丢失后再次提交也只能得到原回执。
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var a = pool.submit(() -> api(owner, draft + "/decision", confirm, 200));
            var b = pool.submit(() -> api(owner, draft + "/decision", confirm, 200));
            assertEquals(a.get(), b.get());
            assertEquals(a.get(), api(owner, draft + "/decision", confirm, 200));
        }
        var card = json.readTree(api(owner, draft, null, 200));
        var run = card.get("runId").asString();
        assertEquals(1, json.readTree(api(owner, "tasks/" + card.get("taskId").asString() + "/runs", null, 200)).size());
        assertTrue(worker.poll());
        assertEquals("hello world", json.readTree(api(owner, "runs/" + run, null, 200)).get("text").asString());
        assertTrue(turn(owner, path, "查进度", "progress").contains("SUCCEEDED"));
        turn(owner, path, "拒绝测试", "no");
        var declined = lastProposal(owner, path);
        api(owner, declined + "/decision", decision(owner, declined, false), 200);
        api(owner, declined + "/decision", decision(owner, declined, true), 409);
        assertEquals(1, json.readTree(api(owner, "tasks", null, 200)).size());
        turn(owner, path, "取消测试", "cancel");
        var cancel = lastProposal(owner, path);
        var queued = json.readTree(api(owner, cancel + "/decision", decision(owner, cancel, true), 200));
        api(owner, "runs/" + queued.get("runId").asString() + "/cancel", "{}", 204);
        awaitTask(owner, queued.get("runId").asLong(), "CANCELLED");
        turn(owner, path, "执行失败", "fail");
        var fail = lastProposal(owner, path);
        var pending = json.readTree(api(owner, fail + "/decision", decision(owner, fail, true), 200));
        turn(owner, path, "授权撤销", "revoke");
        var stopped = lastProposal(owner, path);
        var model = json.readTree(api(owner, "connectors/models", null, 200)).at("/0/id").asString();
        api(owner, "connectors/models/" + model, json.writeValueAsString(Map.of("baseUrl", baseUrl(),
                "modelKey", "demo", "name", "摘要助手", "enabled", false)), 200);
        api(owner, stopped + "/decision", decision(owner, stopped, true), 409);
        assertEquals(3, json.readTree(api(owner, "tasks", null, 200)).size());
        assertTrue(worker.poll());
        awaitTask(owner, pending.get("runId").asLong(), "FAILED");
    }

    @Test
    void planningDraftAndReceiptAreScopedAndImmutableAfterSubmission() throws Exception {
        var owner = jwt("proposal-owner", ISSUER, AUD, Instant.now().plusSeconds(300), signingKey);
        var other = jwt("proposal-other", ISSUER, AUD, Instant.now().plusSeconds(300), signingKey);
        var agent = publishTaskAgent(owner, "summarizer");
        var json = JsonMapper.builder().build();
        var search = "capabilities/search?q=summarizer";
        var matches = json.readTree(api(owner, search, null, 200));
        assertEquals(2, matches.size());
        assertEquals("AGENT", matches.at("/0/kind").asString());
        assertEquals("AVAILABLE", matches.at("/0/status").asString());
        assertEquals("MODEL", matches.at("/1/kind").asString());
        assertFalse(matches.toString().contains("instructions"));
        assertFalse(matches.toString().contains(baseUrl()));
        assertEquals("[]", api(other, search, null, 200));
        assertEquals(1, json.readTree(api(owner, search + "&limit=1", null, 200)).size());
        api(owner, search + "&limit=51", null, 400);
        var missing = new ProposalContent("摘要", List.of(), Map.of(), null, null, "内容", List.of("执行器"));
        var ready = new ProposalContent("摘要", List.of("返回文字"), Map.of("语言", "中文"),
                new ProposalTrigger("IMMEDIATE", null, null, null), matches.at("/0/ref").asString(), "内容", List.of());
        try {
            SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(decoder.decode(owner), List.of()));
            var draft = proposals.draft(11, 21, missing);
            long id = Long.parseLong(draft.id());
            assertEquals(draft, proposals.draft(11, 21, ready));
            assertNull(draft.taskId());
            assertThrows(TaskConflict.class, () -> transactions.executeWithoutResult(tx ->
                    proposals.recordSubmission(id, 1, draft.digest(), 1)));
            var invalid = new ProposalContent("摘要", List.of("文字"), Map.of(),
                    new ProposalTrigger("CRON", "0 0 9 * * *", "Asia/Invalid", null), ready.executorRef(), "", List.of());
            assertThrows(IllegalArgumentException.class, () -> proposals.revise(id, 1, invalid));
            var revised = proposals.revise(id, 1, ready);
            assertEquals(2, revised.revision());
            assertEquals(revised, proposals.get(id));
            assertNotEquals(draft.digest(), revised.digest());
            assertThrows(TaskConflict.class, () -> proposals.revise(id, 1, missing));
            api(other, "task-proposals/" + id, null, 404);

            // 使用现有单步任务作为提交事务的测试夹具，不由草稿触发执行。
            var task = Long.parseLong(configured(owner, agent, "{}").substring("tasks/".length()));
            assertThrows(TaskConflict.class, () -> transactions.executeWithoutResult(tx ->
                    proposals.recordSubmission(id, 2, draft.digest(), task)));
            transactions.executeWithoutResult(tx -> {
                proposals.recordSubmission(id, 2, revised.digest(), task);
                tx.setRollbackOnly();
            });
            assertNull(proposals.get(id).submittedAt());
            transactions.executeWithoutResult(tx -> proposals.recordSubmission(id, 2, revised.digest(), task));
            var receipt = proposals.get(id);
            assertNotNull(receipt.submittedAt());
            assertEquals(Long.toString(task), receipt.taskId());
            assertEquals(receipt, transactions.execute(tx -> proposals.recordSubmission(id, 2, revised.digest(), task)));
            assertThrows(TaskConflict.class, () -> proposals.revise(id, 2, missing));
            assertEquals(receipt.taskId(), json.readTree(api(owner, "task-proposals/" + id, null, 200)).get("taskId").asString());

            SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(decoder.decode(other), List.of()));
            // 停用模型也必须使依赖它的已发布 Agent 失去可用状态。
            var modelId = matches.at("/1/ref").asString().split("[:@]")[1];
            api(owner, "connectors/models/" + modelId, json.writeValueAsString(Map.of("baseUrl", baseUrl(),
                    "modelKey", "demo", "name", "summarizer", "enabled", false)), 200);
            var disabled = json.readTree(api(owner, search, null, 200));
            assertEquals("DISABLED", disabled.at("/0/status").asString());
            assertEquals("DISABLED", disabled.at("/1/status").asString());
            var separate = proposals.draft(11, 21, ready);
            assertNotEquals(draft.id(), separate.id());
            assertThrows(java.util.NoSuchElementException.class, () -> transactions.executeWithoutResult(tx ->
                    proposals.recordSubmission(Long.parseLong(separate.id()), 1, separate.digest(), task)));
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private static final String ENGINEERING_REQUEST = "Fix add(a, b) in calc.py to return a + b. Keep signature. Run check.py.";

    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "B3_WORKER", matches = ".+")
    @org.junit.jupiter.api.Timeout(180)
    void b3CodexWorkers(@org.junit.jupiter.api.io.TempDir java.nio.file.Path root) throws Exception {
        var owner = jwt("engineering", ISSUER, AUD, Instant.now().plusSeconds(600), signingKey);
        var json = JsonMapper.builder().build();
        var children = new java.util.ArrayList<Process>();
        var original = "def add(a, b):\n    return a - b\n";
        var hash = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(original.getBytes(StandardCharsets.UTF_8)));
        // 使用可信验收程序，先比对 AST 再执行，避免执行候选附带的其他代码。
        var check = java.nio.file.Files.writeString(root.resolve("check.py"), """
                import ast,sys
                code = sys.stdin.read()
                expected = 'def add(a,b): return a+b'
                assert ast.dump(ast.parse(code)) == ast.dump(ast.parse(expected))
                scope = {}
                exec(code,scope)
                for a,b in [(1,2),(-2,4),(0,0)]:
                    assert scope['add'](a,b)==a+b
                print("3 passed")
                """);
        try {
            publishTaskAgent(owner, "工程委派");
            var chat = bindBabata(owner);
            for (var name : List.of("office","home")) {
                var dir = java.nio.file.Files.createDirectory(root.resolve(name));
                java.nio.file.Files.writeString(dir.resolve("calc.py"), original);
                assertEquals(0, new ProcessBuilder("git","init","-q").directory(dir.toFile()).start().waitFor());
                var permit = java.nio.file.Files.writeString(root.resolve(name + ".json"), json.writeValueAsString(Map.of(
                        "file","calc.py","sha256",hash,"request",ENGINEERING_REQUEST,
                        "test",List.of("/usr/bin/python3","-I",check.toString()),"expires",Instant.now().plusSeconds(300).toString())));
                var config = java.nio.file.Files.writeString(root.resolve(name + ".tools"), json.writeValueAsString(Map.of(
                        "codex",Map.of("command", System.getenv("B3_CODEX"), "codex",true,"cwd",dir.toString(),
                                "approval",permit.toString()))));
                var ticket = json.readTree(api(owner, "devices/pair-tickets", "{}", 200)).get("ticket").asString();
                var process = new ProcessBuilder(System.getenv("B3_WORKER"), "-local-test","-acp-only","-server",
                        "http://127.0.0.1:" + port,"-acp",config.toString()).redirectError(root.resolve(name + ".log").toFile()).start();
                children.add(process);
                try (var stdin = process.outputWriter()) { stdin.write(name + "\n" + ticket + "\nYES\n"); }
                String id = null;
                for (int i = 0; i < 80 && id == null; i++) {
                    Thread.sleep(100);
                    for (var row : json.readTree(api(owner,"connectors/devices",null,200))) {
                        if (name.equals(row.get("name").asString()) && "ONLINE".equals(row.get("state").asString()))
                            id = row.get("id").asString();
                    }
                }
                assertNotNull(id);
                api(owner,"connectors/devices/" + id,json.writeValueAsString(Map.of("enabled",true)),200);
                api(owner,"connectors/agents",json.writeValueAsString(Map.of("implementation","local-acp",
                        "name",name,"deviceConnectorId",id,"toolId","codex")),201);
            }
            var task = confirmTurn(owner,chat,"委派 office 电脑");
            var run = json.readTree(api(owner,"tasks/" + task + "/runs",null,200)).at("/0/runId").asString();
            assertTrue(worker.poll());
            var result = json.readTree(api(owner,"runs/" + run,null,200));
            assertEquals("SUCCEEDED", result.get("state").asString(), result.toString());
            var report = result.get("text").asString();
            assertTrue(report.contains("3 passed") && report.contains("--- a/calc.py"), report);
            assertTrue(java.nio.file.Files.readString(root.resolve("office/calc.py")).contains("+"));
            assertEquals(original,java.nio.file.Files.readString(root.resolve("home/calc.py")));
            assertFalse(java.nio.file.Files.exists(root.resolve("home.json.receipt")));
            assertNotEquals(0,new ProcessBuilder("git","rev-parse","--verify","HEAD").directory(root.resolve("office").toFile()).start().waitFor());
            var office = root.resolve("office").toFile();
            var remote = new ProcessBuilder("git","remote").directory(office).start();
            assertTrue(remote.inputReader().readLine() == null && remote.waitFor() == 0);
            assertEquals(1,java.nio.file.Files.readAllLines(root.resolve("office.log")).stream()
                    .filter("ACP_CALL received"::equals).count());
            assertFalse(java.nio.file.Files.readAllLines(root.resolve("home.log")).contains("ACP_CALL received"));
            api(owner,"tasks/" + task + "/runs",json.writeValueAsString(Map.of("text",ENGINEERING_REQUEST)),409,"repeat");
            System.out.println("B3 isolated Codex " + report);
        } finally {
            children.forEach(Process::destroyForcibly);
        }
    }

    @Test
    void planningDeviceSearchTracksBindingsWithoutDispatch() throws Exception {
        var owner = jwt("catalog-owner", ISSUER, AUD, Instant.now().plusSeconds(300), signingKey);
        var other = jwt("catalog-other", ISSUER, AUD, Instant.now().plusSeconds(300), signingKey);
        var json = JsonMapper.builder().build();
        var path = "capabilities/search?q=";
        var ids = new java.util.ArrayList<Long>();
        for (var name : List.of("office", "home")) {
            var ticket = json.readTree(api(owner, "devices/pair-tickets", "{}", 200)).get("ticket").asString();
            var credentials = devices.link(ticket, name);
            long id = Long.parseLong(credentials.get("deviceId").toString());
            ids.add(id);
            devices.receive(name, id, "HELLO", Map.of("access", credentials.get("access"),
                    "capabilities", List.of("browser.tree@1", "acp.codex@1")));
            api(owner, "connectors/devices/" + id, json.writeValueAsString(Map.of("enabled", true)), 200);
            api(owner, "connectors/agents", json.writeValueAsString(Map.of("implementation", "local-acp",
                    "name", name, "deviceConnectorId", Long.toString(id), "toolId", "codex")), 201);
        }
        publishTaskAgent(owner,"绑定核对");
        var chat = bindBabata(owner);
        assertTrue(turn(owner,chat,"委派未指定电脑","clarify-device").contains("指定目标设备"));
        assertTrue(turn(owner,chat,"委派 office 电脑","propose").contains("提案"));
        var proposal = lastProposal(owner,chat);
        var approval = decision(owner,proposal,true);
        var devicePath = "connectors/devices/" + ids.getFirst();
        api(owner,devicePath,json.writeValueAsString(Map.of("enabled",false)),200);
        api(owner,devicePath,json.writeValueAsString(Map.of("enabled",true)),200);
        api(owner,proposal + "/decision",approval,409);
        var tools = json.readTree(api(owner, path + "browser.tree", null, 200));
        assertEquals(2, tools.size());
        assertNotEquals(tools.at("/0/ref"), tools.at("/1/ref"));
        assertEquals("[]", api(other, path + "codex", null, 200));
        var acp = json.readTree(api(owner, path + "codex", null, 200));
        assertEquals(2, acp.size());
        for (var candidate : acp) {
            assertEquals("LOCAL_ACP", candidate.get("kind").asString());
            assertEquals("AVAILABLE", candidate.get("status").asString());
            assertEquals("string", candidate.at("/inputSchema/type").asString());
            assertFalse(candidate.toString().contains("write"));
        }
        api(owner, "connectors/devices/" + ids.getFirst(), json.writeValueAsString(Map.of("enabled", false)), 200);
        devices.receive("home", ids.getLast(), "CAPABILITIES_UPDATED", Map.of("capabilities", List.of()));
        assertEquals("DISABLED", json.readTree(api(owner, path + "office", null, 200)).at("/0/status").asString());
        assertEquals("TOOL_MISSING", json.readTree(api(owner, path + "home", null, 200)).at("/0/status").asString());
        assertEquals(1, json.readTree(api(owner, path + "browser.tree", null, 200)).size());
        assertTrue(devices.poll("home", ids.getLast()).isEmpty());
    }

    @Autowired cc.guyimaple.project.babata.device.service.DeviceService devices;

    private String deviceFrame(String id, String session, String type, java.util.Map<String,Object> payload) {
        return JsonMapper.builder().build().writeValueAsString(java.util.Map.of("deviceId", id, "type", type,
                "protocolVersion", 1, "connectionId", session, "msgId", UUID.randomUUID().toString(),
                "sentAt", Instant.now().toString(), "payload", payload));
    }


    @Test
    void deviceToolsFollowReportedCapabilities() throws Exception {
        var json = JsonMapper.builder().build();
        var owner = jwt("tool-owner", ISSUER, AUD, Instant.now().plusSeconds(300), signingKey);
        var other = jwt("tool-other", ISSUER, AUD, Instant.now().plusSeconds(300), signingKey);
        var ticket = json.readTree(api(owner,"devices/pair-tickets","{}",200)).get("ticket").asString();
        var credentials = devices.link(ticket, "desktop");
        long id = Long.parseLong(credentials.get("deviceId").toString());
        var scopes = java.util.List.of("browser.tree@1", "browser.click@1", "browser.navigate@1");
        var agent = publishTaskAgent(owner, "writes");
        var conversation = json.readTree(api(owner, "conversations",
                json.writeValueAsString(java.util.Map.of("agentId", agent)), 201));
        var account = accounts.findByIssuerAndOidcSubject(ISSUER, "tool-owner").orElseThrow().getId();
        var frames = new java.util.concurrent.LinkedBlockingQueue<String>();
        try (var client = HttpClient.newHttpClient()) {
            var socket = client.newWebSocketBuilder().buildAsync(URI.create("ws://127.0.0.1:" + port + "/api/v1/device-ws"),
                    new java.net.http.WebSocket.Listener() {
                        private final StringBuilder parts = new StringBuilder();

                        /** 拼接分片后按帧顺序交给测试设备。 */
                        @Override
                        public java.util.concurrent.CompletionStage<?> onText(java.net.http.WebSocket ws, CharSequence text, boolean last) {
                            parts.append(text);
                            if (last) {
                                frames.add(parts.toString());
                                parts.setLength(0);
                            }
                            ws.request(1);
                            return null;
                        }
                    }).join();
            try {
                socket.sendText(deviceFrame(""+id, "", "HELLO", java.util.Map.of("access", credentials.get("access"),
                        "capabilities", scopes, "version", "1", "allowedSites", java.util.List.of(), "sitesLocked", false)), true).join();
                var welcome = json.readTree(frames.poll(5, java.util.concurrent.TimeUnit.SECONDS));
                assertEquals("WELCOME", welcome.get("type").asString());
                var first = welcome.get("connectionId").asString();
                assertEquals("[]", api(other, "devices", null, 200));
                var devicePath = "connectors/devices/" + id;
                var enable = "{\"enabled\":true}";
                var initial = json.readTree(api(owner, "connectors/devices", null, 200)).get(0);
                assertEquals(Long.toString(id), initial.get("id").asString());
                assertFalse(initial.get("enabled").asBoolean());
                assertFalse(initial.get("available").asBoolean());
                assertFalse(initial.get("acpAvailable").asBoolean());
                api(owner, devicePath, "{\"enabled\":\"true\"}", 400);
                assertEquals("ONLINE", initial.get("state").asString());
                api(other, devicePath, enable, 404);
                api(owner, devicePath, enable, 200);
                var entries = json.readTree(api(owner,"devices",null,200)).at("/0/capabilities");
                assertEquals(3, entries.size());
                assertFalse(entries.get(0).has("allowed"));
                assertEquals("browser.click@1", entries.get(0).get("scope").asString());

                // 设备确认前只展示待下发列表，当前规则仍由客户端报告。
                var path = "devices/" + id + "/sites";
                var rules = java.util.List.of("re:https://(www|top)[.]baidu[.]com");
                var body = json.writeValueAsString(java.util.Map.of("allowedSites", rules));
                api(other, path, body, 404);
                api(owner, path, body.replace(rules.getFirst(), "re:["), 400);
                api(owner, path, body, 200);
                var update = json.readTree(frames.poll(5, java.util.concurrent.TimeUnit.SECONDS));
                assertEquals("SET_SITES", update.get("type").asString());
                assertEquals(rules.getFirst(), update.at("/payload/allowedSites/0").asString());
                assertEquals(0, json.readTree(api(owner, "devices", null, 200)).at("/0/allowedSites").size());
                socket.sendText(deviceFrame(""+id, first, "SITES_RESULT", java.util.Map.of(
                        "updateId", update.at("/payload/updateId").asString(), "status", "APPLIED")), true).join();
                socket.sendText(deviceFrame(""+id, first, "PING", java.util.Map.of()), true).join();
                assertEquals("PONG", json.readTree(frames.poll(5, java.util.concurrent.TimeUnit.SECONDS)).get("type").asString());
                assertEquals(rules.getFirst(), json.readTree(api(owner, "devices", null, 200)).at("/0/allowedSites/0").asString());

                // 通过完整模型请求触发调用，仅在模型收到工具输出后返回约定标记。
                var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/conversations/"
                                + conversation.get("id").asString() + "/messages/stream"))
                        .header("Authorization", "Bearer " + owner).header("Content-Type", "application/json")
                        .header("Idempotency-Key", "device-turn")
                        .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(
                                java.util.Map.of("text", "stream-case-device 操作浏览器打开 https://www.baidu.com 并概述网页")))).build();
                var response = client.sendAsync(request, HttpResponse.BodyHandlers.ofString());
                var frame = frames.poll(8, java.util.concurrent.TimeUnit.SECONDS);
                assertNotNull(frame, () -> response.isDone() ? response.join().body() : "未收到工具调用");
                var navigation = json.readTree(frame);
                assertEquals("browser.navigate@1", navigation.at("/payload/capability").asString());
                assertEquals("https://www.baidu.com", navigation.at("/payload/input/url").asString());
                socket.sendText(deviceFrame(""+id, first, "TOOL_RESULT", java.util.Map.of(
                        "callId", navigation.at("/payload/callId").asString(), "status", "SUCCEEDED",
                        "output", java.util.Map.of("url", "https://www.baidu.com/#navigation-marker"))), true).join();
                var call = json.readTree(frames.poll(8, java.util.concurrent.TimeUnit.SECONDS));
                assertEquals("TOOL_CALL", call.get("type").asString());
                assertEquals("browser.tree@1", call.at("/payload/capability").asString());
                socket.sendText(deviceFrame(""+id, first, "TOOL_RESULT", java.util.Map.of(
                        "callId", call.at("/payload/callId").asString(), "status", "SUCCEEDED",
                        "output", java.util.Map.of("tree", "device-tree-marker"))), true).join();
                var result = response.get(10, java.util.concurrent.TimeUnit.SECONDS).body();
                assertTrue(result.contains("received-tree"), result);
                assertEventSequence(result, "run.completed");
                assertTrue(grants.findByOwnerId(account).isEmpty());
                // ACP 工具不经模型调用，必须显式选择当前账户已声明的设备目标。
                socket.sendText(deviceFrame(""+id, first, "CAPABILITIES_UPDATED", java.util.Map.of(
                        "capabilities", java.util.List.of("acp.local@1"))), true).join();
                assertEquals("EVENT_ACK", json.readTree(frames.poll(5, java.util.concurrent.TimeUnit.SECONDS)).get("type").asString());
                api(owner, devicePath, "{\"enabled\":false}", 200);
                assertEquals("[]", api(owner, devicePath + "/acp-tools", null, 200));
                api(owner, devicePath, enable, 200);
                assertEquals("[\"local\"]", api(owner, "connectors/devices/" + id + "/acp-tools", null, 200));
                var restored = json.readTree(api(owner, "connectors/devices", null, 200)).get(0);
                assertTrue(restored.get("acpAvailable").asBoolean());
                assertEquals(3, restored.get("version").asInt());
                var config = """
                        {"implementation":"local-acp","name":"local","deviceConnectorId":"%s","toolId":"local"}
                        """.formatted(id);
                api(other, "connectors/agents", config, 404);
                api(owner, "connectors/agents", config.replace("local\"}", "absent\"}"), 404);
                var connector = json.readTree(api(owner, "connectors/agents", config, 201));
                var target = json.writeValueAsString(java.util.Map.of("agentConnectorId", connector.get("id").asString()));
                api(other, "conversations", target, 404);
                var local = json.readTree(api(owner, "conversations", target, 201));
                assertEquals(connector.get("id"), local.get("agentConnectorId"));
                int before = modelRequests.get();
                var prompt = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/conversations/"
                                + local.get("id").asString() + "/messages/stream"))
                        .header("Authorization", "Bearer " + owner).header("Content-Type", "application/json")
                        .header("Idempotency-Key", "local-turn")
                        .POST(HttpRequest.BodyPublishers.ofString("{\"text\":\"hello-acp\"}")).build();
                var localReply = client.sendAsync(prompt, HttpResponse.BodyHandlers.ofString());
                var command = json.readTree(frames.poll(8, java.util.concurrent.TimeUnit.SECONDS));
                assertEquals("ACP_CALL", command.get("type").asString());
                assertEquals("hello-acp", command.at("/payload/input/text").asString());
                var callId = command.at("/payload/callId").asString();
                for (int sequence : new int[]{1,1,2}) {
                    socket.sendText(deviceFrame(""+id, first, "ACP_EVENT", java.util.Map.of(
                            "callId", callId, "sequence", sequence, "event", sequence == 1 ? "delta" : "completed",
                            "text", "local-answer")), true).join();
                }
                var output = localReply.get(8, java.util.concurrent.TimeUnit.SECONDS).body();
                assertEventSequence(output, "run.completed");
                assertTrue(output.contains("local-answer"));
                assertFalse(output.contains("local-answerlocal-answer"));
                assertEquals(before, modelRequests.get());
                var again = HttpRequest.newBuilder(prompt, (k,v) -> !k.equalsIgnoreCase("Idempotency-Key"))
                        .header("Idempotency-Key", "local-stop").build();
                var interrupted = client.sendAsync(again, HttpResponse.BodyHandlers.ofString());
                var next = json.readTree(frames.poll(8, java.util.concurrent.TimeUnit.SECONDS));
                var nextId = next.at("/payload/callId").asString();
                assertEquals("local-answer", next.at("/payload/input/history/0/assistant").asString());
                api(other, "runs/" + nextId + "/cancel", "{}", 404);
                api(owner, "runs/" + nextId + "/cancel", "{}", 204);
                var cancellation = json.readTree(frames.poll(8, java.util.concurrent.TimeUnit.SECONDS));
                assertEquals("ACP_CANCEL", cancellation.get("type").asString());
                assertFalse(interrupted.isDone());
                socket.sendText(deviceFrame(""+id, first, "ACP_EVENT", java.util.Map.of(
                        "callId", nextId, "sequence", 1, "event", "cancelled")), true).join();
                assertEventSequence(interrupted.get(8, java.util.concurrent.TimeUnit.SECONDS).body(), "run.cancelled");
                var rotated = devices.refresh(credentials.get("refresh").toString());
                // 离线修改不能覆盖重连时由本机强制指定的规则。
                api(owner, path, body, 200);
                devices.receive("second",id,"HELLO",java.util.Map.of("access",rotated.get("access"),"capabilities",scopes,
                        "allowedSites", java.util.List.of("https://example.org"), "sitesLocked", true));
                api(owner, path, body, 409);
                assertTrue(devices.poll("second",id).isEmpty());
                var locked = json.readTree(api(owner, "devices", null, 200)).get(0);
                assertTrue(locked.get("sitesLocked").asBoolean());
                assertEquals("https://example.org", locked.at("/allowedSites/0").asString());
                assertFalse(locked.has("pendingSites"));
                assertThrows(RuntimeException.class, () -> devices.poll(first,id));
                api(owner,"devices/"+id+"/revoke","{}",200);
                api(owner, devicePath, enable, 409);
                assertThrows(RuntimeException.class, () -> devices.poll("second",id));
            } finally {
                socket.abort();
            }
        }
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
                .method(path.matches("connectors/(models|devices)/[0-9]+") ? "PUT" : "POST",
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
        String input = """
                {"name":"demo","baseUrl":"%s","apiKey":"test-only-secret","modelKey":"demo","temperature":0.3}
                """.formatted(baseUrl());
        var path = "connectors/models";
        api(owner, path, input.replace(baseUrl(), "https://not-allowed.example"), 400);
        api(owner, path, input.replace("test-only-secret", ""), 400);
        api(owner, path, input.replace("0.3", "3.0"), 400);
        var created = api(owner, path, input, 201);
        var saved = json.readTree(created);
        var id = saved.get("id").asString();
        var revision = Long.valueOf(saved.get("revisionId").asString());
        var ciphertext = revisions.findById(revision).orElseThrow().getApiKeyCiphertext();
        assertNotNull(ciphertext);
        assertFalse(ciphertext.contains("test-only-secret"));
        assertFalse(created.contains(ciphertext));
        assertFalse(created.contains("test-only-secret"));
        api(owner, path, input, 409);
        assertTrue(api(owner, path, null, 200).contains(id));
        assertEquals("[]", api(other, path, null, 200));
        var item = path + "/" + id;
        api(other, item, input, 404);
        var updated = json.readTree(api(owner, item, input.replace("test-only-secret", "").replace("demo", "changed"), 200));
        var next = Long.valueOf(updated.get("revisionId").asString());
        assertNotEquals(revision, next);
        assertEquals(ciphertext, revisions.findById(next).orElseThrow().getApiKeyCiphertext());
        assertEquals("demo", revisions.findById(revision).orElseThrow().getModelKey());
        var test = item + "/test";
        api(other, test, "{}", 404);
        assertEquals("{\"ok\":true}", api(owner, test, "{}", 200, "retry-model"));
        assertEquals("{\"ok\":true}", api(owner, test, "{}", 200, "retry-model"));
        api(owner, item, input.replace("test-only-secret", "incorrect"), 200);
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
        var model = json.readTree(api(alice, "connectors/models", """
                {"baseUrl":"%s","apiKey":"test-only-secret","name":"chat","modelKey":"demo"}
                """.formatted(baseUrl()), 201));
        String create = "{\"name\":\"time agent\"}";
        var id = json.readTree(api(alice, "agents", create, 201)).get("id").asString();
        api(alice, "agents", create, 409);
        api(bob, "agents/" + id, null, 404);
        assertEquals("[]", api(bob, "agents", null, 200));
        assertEquals(409, change(alice, id + "/publish", 0, null).statusCode());
        String draft = """
                {"modelConnectorId":"%s","instructions":"v1 instructions","capabilityRefs":["mock.write@1"]}
                """.formatted(model.get("id").asString());
        String save = id + "/draft";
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
        // 编辑实例只影响之后发布的版本，历史版本仍指向原有模型修订。
        var edited = json.readTree(api(alice, "connectors/models/" + model.get("id").asString(), """
                {"baseUrl":"%s","name":"chat","modelKey":"demo","temperature":0.5}
                """.formatted(baseUrl()), 200));
        assertNotEquals(model.get("revisionId"), edited.get("revisionId"));
        assertEquals(200, change(alice, save, 2, draft.replace("v1", "v2")).statusCode());
        var second = change(alice, publish, 3, null);
        assertEquals(201, second.statusCode());
        assertEquals(2, json.readTree(second.body()).get("versionNo").asInt());
        assertEquals(edited.get("revisionId"), json.readTree(second.body()).get("modelRevisionId"));
        String history = "agents/" + id + "/versions";
        assertEquals(2, json.readTree(api(alice, history, null, 200)).size());
        assertTrue(api(alice, history + "/" + v1, null, 200).contains("v1 instructions"));
        api(bob, history + "/" + v1, null, 404);
        // 通过实体更新触发数据库的版本不可变约束。
        var snapshot = snapshots.findById(Long.valueOf(v1)).orElseThrow();
        assertEquals(model.get("revisionId").asString(), snapshot.getModelRevisionId().toString());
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
        assertTrue(grants.findByOwnerId(ownerId).isEmpty());
        api(alice, debugPath, debug, 200);
        assertEquals(201, change(alice, publish, 6, null).statusCode());
        assertEquals(3, json.readTree(api(alice, history, null, 200)).size());
        api(alice, "agents/" + save, null, 404);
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
        var model = json.readTree(api(alice, "connectors/models", """
                {"baseUrl":"%s","apiKey":"test-only-secret","name":"chat","modelKey":"demo"}
                """.formatted(baseUrl()), 201));
        var id = json.readTree(api(alice, "agents", "{\"name\":\"stream\"}", 201)).get("id").asString();
        var draft = """
                {"modelConnectorId":"%s","instructions":"test","capabilityRefs":[]}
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

    @Test
    void modelUpdateWithoutMasterKeyKeepsPreviousRevision() throws Exception {
        var token = jwt("connector-key-check", ISSUER, AUD, Instant.now().plusSeconds(120), signingKey);
        var json = JsonMapper.builder().build();
        var body = """
                {"name":"edit","baseUrl":"%s","apiKey":"test-only-secret","modelKey":"demo"}
                """.formatted(baseUrl());
        var saved = json.readTree(api(token, "connectors/models", body, 201));
        int originalPort = port;
        // 用同一个临时数据库模拟漏配主密钥的另一进程，失败后原密文和指针必须不变。
        try (var app = workerApp(false, "")) {
            port = app.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
            var error = api(token, "connectors/models/" + saved.get("id").asString(), body, 503);
            assertTrue(error.contains("MODEL_ENCRYPTION_KEY_MISSING"));
            assertFalse(error.contains("test-only-secret"));
        } finally {
            port = originalPort;
        }
        assertEquals(saved, json.readTree(api(token, "connectors/models", null, 200)).get(0));
    }

    private org.springframework.context.ConfigurableApplicationContext workerApp(boolean enabled) {
        return workerApp(enabled, ConversationTestConfiguration.KEY);
    }

    private org.springframework.context.ConfigurableApplicationContext workerApp(boolean enabled, String encryptionKey) {
        return workerApp(enabled, encryptionKey, DB.getJdbcUrl());
    }

    private org.springframework.context.ConfigurableApplicationContext workerApp(boolean enabled, String encryptionKey, String url) {
        return new org.springframework.boot.builder.SpringApplicationBuilder(Application.class, ConversationTestConfiguration.class)
                .run("--babata.tasks.enabled=" + enabled, "--babata.tasks.lease-seconds=2",
                        "--babata.tasks.poll-ms=100", "--server.port=0", "--server.address=127.0.0.1", "--spring.datasource.url=" + url,
                        "--spring.datasource.username=" + DB.getUsername(), "--spring.datasource.password=" + DB.getPassword(),
                        "--babata.oidc.issuer=" + ISSUER, "--babata.oidc.audience=" + AUD,
                        "--babata.oidc.jwks=http://127.0.0.1:" + keys.getAddress().getPort() + "/keys",
                        "--babata.models.encryption-key=" + encryptionKey,
                        "--babata.models.allowed-base-urls=" + baseUrl());
    }

    @Test
    @org.junit.jupiter.api.Timeout(90)
    void conversationSurvivesRestartAndKeepsOriginalVersion() throws Exception {
        var expiry = Instant.now().plusSeconds(180);
        var alice = jwt("conversation-owner", ISSUER, AUD, expiry, signingKey);
        var bob = jwt("conversation-foreign", ISSUER, AUD, expiry, signingKey);
        var json = JsonMapper.builder().build();
        var model = json.readTree(api(alice, "connectors/models", """
                {"baseUrl":"%s","apiKey":"test-only-secret","name":"chat","modelKey":"demo"}
                """.formatted(baseUrl()), 201));
        String id = json.readTree(api(alice, "agents", "{\"name\":\"memory\"}", 201)).get("id").asString();
        String create = "{\"agentId\":\"" + id + "\"}";
        api(alice, "conversations", create, 404);
        String draft = """
                {"modelConnectorId":"%s","instructions":"original-instructions"}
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
        api(token, "connectors/models?cursor=-1", null, 400);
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

    @Autowired cc.guyimaple.project.babata.task.service.RenderService renders;
    private static java.nio.file.Path renderRoot;

    @Test
    void creativeWorkflow() throws Exception {
        creativeScenario("video.compose@1", "blue", "video.mp4");
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "P5_PYTHON", matches = ".+")
    void b4ThreeViews() throws Exception {
        creativeScenario("blender.hull@1", "fixture-three-views", "model.glb");
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "B4_SPEECH_DIR", matches = ".+")
    void b4Montage() throws Exception {
        assertNotNull(System.getenv("P5_PYTHON"));
        creativeScenario("video.montage@1", "fixture-two-shots", "video.mp4");
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "B4_COMFY_TEMPLATE", matches = ".+")
    void b4ComfyLive() throws Exception {
        assertNotNull(System.getenv("P5_PYTHON"));
        creativeScenario("video.compose@1", "blue ceramic cup on a white table", "video.mp4");
    }

    private void creativeScenario(String template, String prompt, String output) throws Exception {
        var token = jwt("creative-" + prompt, ISSUER, AUD, Instant.now().plusSeconds(300), signingKey);
        var other = jwt("other-creative", ISSUER, AUD, Instant.now().plusSeconds(300), signingKey);
        var path = publishPlan(token,"workflows","""
                {"name":"clip","schemaVersion":1,"entry":"concept","policy":{},
                 "nodes":[{"id":"concept","type":"TOOL","ref":"comfy.image@1","input":{"prompt":"${input.text}"}},
                          {"id":"clip","type":"TOOL","ref":"%s","input":{"artifactId":"${steps.concept.output.artifactId}"}}],
                 "edges":[{"from":"concept","to":"clip"}]}
                """.formatted(template),201);
        publishTaskAgent(token, "创作助手");
        var run = conversationWorkflow(token, bindBabata(token), path, prompt);
        assertTrue(graphs.advance());
        for (var name : java.util.List.of("image.png", output)) {
            var row = runs.findById(run).orElseThrow();
            assertEquals(ExecutionState.WAITING_EVENT,row.getState());
            assertTrue(renders.poll());
            var step = steps.findByOwnerIdAndRunIdOrderById(row.getOwnerId(),run).getLast();
            var folder = renderRoot.resolve((String)step.getInput().get("jobId"));
            assertTrue(java.nio.file.Files.exists(folder.resolve("request.json")));
            // 默认测试模拟 Worker 回执，配置 Python 后运行同一套真实合成链。
            if (System.getenv("P5_PYTHON") != null) {
                if ("video.montage@1".equals(step.getExecutorRef())) {
                    // 使用本机已有的声道测试样本，绝不向模型发送音频。
                    int index = 0;
                    for (String channel : List.of("Front_Left", "Front_Right")) {
                        java.nio.file.Files.copy(java.nio.file.Path.of(System.getenv("B4_SPEECH_DIR"), channel + ".wav"),
                                folder.resolve(index + ".wav"));
                        java.nio.file.Files.writeString(folder.resolve(index + ".txt"), channel.replace('_', ' '));
                        index++;
                    }
                }
                // 真实模板仅由显式启用的独立场景读取，恢复轮询始终沿用首次提交的作业号。
                boolean live = prompt.startsWith("blue ceramic");
                var command = live ? """
                        import sys,time
                        from worker import tick,Path
                        root,folder,template=map(Path,sys.argv[1:])
                        stop=time.monotonic()+180
                        while time.monotonic()<stop and not (folder/'result.json').exists():
                            tick(root,template=template)
                            time.sleep(1)
                        assert (folder/'result.json').exists()
                        """ : "from worker import tick,Path,sys; tick(Path(sys.argv[1]),demo=True)";
                var worker = new ProcessBuilder(System.getenv("P5_PYTHON"),"-B","-c",command,
                        renderRoot.toString(), folder.toString(), live ? System.getenv("B4_COMFY_TEMPLATE") : "")
                        .directory(new java.io.File("../clients/creative")).inheritIO().start();
                assertEquals(0,worker.waitFor());
                if (live && name.equals("image.png")) {
                    var qa = JsonMapper.builder().build().readTree(java.nio.file.Files.readString(folder.resolve("qa.json")));
                    assertTrue(qa.has("promptId") && !qa.has("demo"));
                }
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
            // 工作台按步骤元数据发现文件，下载端仍逐次校验所属账户。
            var delivered = gatewayJson.readTree(api(token,"runs/"+run+"/steps",null,200));
            var attachments = delivered.valueStream().filter(item -> step.getId().toString().equals(item.path("stepId").asString()))
                    .findFirst().orElseThrow().get("attachments");
            assertEquals("asset",attachments.at("/0/part").asString());
            assertTrue(attachments.at("/0/bytes").asLong()>0);
            assertEquals("qa",attachments.at("/1/part").asString());
            api(other,"runs/"+run+"/steps",null,404);
            var attachment = "steps/"+step.getId()+"/attachments/";
            api(other,attachment+"asset",null,404);
            api(other,attachment+"qa",null,404);
            api(token,attachment+"asset",null,200);
            api(token,attachment+"qa",null,200);
            var link = "creative/"+step.getId();
            var report = JsonMapper.builder().build().readTree(api(token,link+"/qa",null,200));
            assertTrue(report.has("bytes"));
            if ("blender.hull@1".equals(step.getExecutorRef())) {
                assertEquals(3, report.get("views").asInt());
                assertEquals(0, report.get("nonManifoldEdges").asInt());
                assertEquals(160, report.at("/dimensionsMm/2").asDouble(), .01);
            }
            if ("video.montage@1".equals(step.getExecutorRef())) {
                assertEquals(2, report.get("shots").asInt());
                assertTrue(report.get("audio").asBoolean() && report.get("subtitles").asBoolean());
            }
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
    private String planPrompt(String token,String path,String input) throws Exception {
        var version = gatewayJson.readTree(api(token,path,null,200)).get("published").asInt();
        var row = gatewayJson.readTree(api(token,path+"/versions/"+version,null,200));
        var ref = "workflow:"+row.get("definitionId").asString()+"@"+row.get("id").asString();
        var fields = input.equals("stream-case meeting-ready") ? Map.of("audioId","stream-case","key","meeting-ready")
                : Map.of("text",input);
        return "执行已选流程 "+gatewayJson.writeValueAsString(Map.of("action","propose","objective","执行已选流程",
                "input",fields,"ref",ref));
    }

    private long conversationWorkflow(String token, String chat, String path, String input) throws Exception {
        var json = JsonMapper.builder().build();
        var id = confirmTurn(token, chat, planPrompt(token,path,input));
        assertEquals(json.readTree(api(token, path, null, 200)).get("taskId").asString(), id);
        return Long.parseLong(json.readTree(api(token, lastProposal(token, chat), null, 200)).get("runId").asString());
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named = "BABATA_LIVE_TEST", matches = "true")
    void b4LivePlan() throws Exception {
        var owner = jwt("live-b4", ISSUER, AUD, Instant.now().plusSeconds(600), signingKey);
        var json = JsonMapper.builder().build();
        var config = Map.of("baseUrl", System.getenv("BABATA_MODEL_URL"), "apiKey", System.getenv("BABATA_MODEL_KEY"),
                "name", "B4", "modelKey", System.getenv("BABATA_MODEL_NAME"), "timeoutSeconds", 90);
        var model = json.readTree(api(owner, "connectors/models", json.writeValueAsString(config), 201));
        var agent = json.readTree(api(owner, "agents", "{\"name\":\"规划与摘要助手\"}", 201)).get("id").asString();
        var draft = Map.of("modelConnectorId", model.get("id").asString(), "instructions",
                "准确遵守本轮格式要求。规划仅安排一个步骤，评估对满足要求的文本直接给 PASS。普通摘要直接返回文本。", "capabilityRefs", List.of());
        assertEquals(200, change(owner, agent + "/draft", 0, json.writeValueAsString(draft)).statusCode());
        assertEquals(201, change(owner, agent + "/publish", 1, null).statusCode());
        var ref = json.readTree(api(owner, "delegations/choices", null, 200)).at("/0/ref").asString();
        var path = publishPlan(owner, "workflows", """
                {"name":"会议提取","schemaVersion":1,"planner":"%1$s","evaluator":"%1$s","candidates":["%1$s"],
                 "policy":{"timeoutSeconds":300,"tokenBudget":32000,"maxSteps":8}}
                """.formatted(ref), 201);
        var run = conversationWorkflow(owner, bindBabata(owner), path, "原样提取负责人和日期，保留日期格式，原文：小林负责在 2027-01-06 发布。");
        assertTrue(graphs.advance());
        for (int i = 0; i < 7 && worker.poll(); i++) assertTrue(graphs.advance());
        var row = runs.findById(run).orElseThrow();
        var tree = api(owner, "runs/" + run + "/tree", null, 200);
        assertEquals(ExecutionState.SUCCEEDED, row.getState(), tree);
        var result = api(owner, "runs/" + run, null, 200);
        assertTrue(result.contains("小林") && result.contains("2027-01-06"), result);
        System.out.println("B4 dynamic tokens=" + row.getUsedTokens());
    }

    @Test
    void b4BackupRestore() throws Exception {
        var owner = jwt("restore-b4", ISSUER, AUD, Instant.now().plusSeconds(300), signingKey);
        publishTaskAgent(owner, "恢复助手");
        var chat = bindBabata(owner);
        var task = confirmTurn(owner, chat, "汇总备份样本");
        var proposal = lastProposal(owner, chat);
        var body = decision(owner, proposal, true);
        var receipt = api(owner, proposal, null, 200);
        var history = api(owner, chat, null, 200);
        var run = "runs/" + JsonMapper.builder().build().readTree(receipt).get("runId").asString();
        // 容器内一致性快照写入独立库，源库继续保留，恢复环境关闭自动领取。
        var name = "restore_" + UUID.randomUUID().toString().replace("-", "");
        for (String[] command : List.of(
                new String[]{"pg_dump","-U",DB.getUsername(),"-Fc","-f","/tmp/b4.dump",DB.getDatabaseName()},
                new String[]{"createdb","-U",DB.getUsername(),name},
                new String[]{"pg_restore","-U",DB.getUsername(),"-e","-d",name,"/tmp/b4.dump"})) {
            var result = DB.execInContainer(command);
            assertEquals(0, result.getExitCode(), result.getStderr());
        }
        int original = port;
        try (var restored = workerApp(false, ConversationTestConfiguration.KEY,
                DB.getJdbcUrl().replace("/" + DB.getDatabaseName(), "/" + name))) {
            port = restored.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
            assertEquals(history, api(owner, chat, null, 200));
            assertEquals(receipt, api(owner, proposal + "/decision", body, 200));
            assertEquals(1, JsonMapper.builder().build().readTree(api(owner, "tasks", null, 200)).size());
            api(owner, "tasks/" + task, null, 200);
            var recovered = restored.getBean(cc.guyimaple.project.babata.task.StepWorker.class);
            assertTrue(recovered.poll());
            assertTrue(api(owner, run, null, 200).contains("SUCCEEDED"));
        } finally {
            port = original;
        }
        // 两个数据库互不影响，原库仍有同一个待执行步骤。
        assertTrue(worker.poll());
        assertTrue(api(owner, run, null, 200).contains("SUCCEEDED"));
    }

    @Test
    void b4Limits() throws Exception {
        var owner = jwt("limits-b4", ISSUER, AUD, Instant.now().plusSeconds(300), signingKey);
        var ref = specialist(owner, "局部重规划");
        var path = publishPlan(owner, "workflows", """
                {"name":"修订","schemaVersion":1,"planner":"%1$s","evaluator":"%1$s","candidates":["%1$s"],
                 "policy":{"timeoutSeconds":120,"tokenBudget":32000,"maxSteps":14}}
                """.formatted(ref), 201);
        var original = api(owner, path, null, 200);
        String step = """
                {"steps":[{"stepId":"one","ref":"%s","dependsOn":[],"input":"review","deliverable":"text"}]}
                """;
        var chat = bindBabata(owner);
        var invalid = conversationWorkflow(owner, chat, path, "越权");
        assertTrue(graphs.advance());
        completeAgent(step.formatted("comfy.image@1"));
        assertEquals(ExecutionState.FAILED, runs.findById(invalid).orElseThrow().getState());
        var run = conversationWorkflow(owner, chat, path, "修订");
        assertTrue(graphs.advance());
        for (int i = 1; i <= 4; i++) {
            completeAgent(step.formatted(ref));
            completeAgent("稿件" + i);
            completeAgent("{\"decision\":\"REPLAN\",\"reason\":\"修订\"}");
        }
        var row = runs.findById(run).orElseThrow();
        assertEquals(ExecutionState.WAITING_EVENT, row.getState());
        assertEquals(4, row.getPlanVersion());
        assertEquals(original, api(owner, path, null, 200));
        var history = steps.findByOwnerIdAndRunIdOrderById(row.getOwnerId(), run);
        assertEquals(13, history.size());
        assertEquals("稿件1", history.get(1).getOutput().get("text"));
        assertTrue(history.get(9).getInput().get("text").toString().contains("稿件1"));
        assertTrue(history.stream().noneMatch(s -> "comfy.image@1".equals(s.getExecutorRef())));
        var confirmation = history.getLast().getInput().get("correlation");
        api(owner, "signals", "{\"correlation\":\"" + confirmation + "\"}", 202);
        for (int i = 0; i < 10; i++) waits.deliver();
        assertTrue(waits.resume());
        assertTrue(graphs.advance());
        var result = api(owner, "runs/" + run, null, 200);
        assertTrue(result.contains("稿件1") && result.contains("稿件4"));
    }

    @Test
    void b4RevisionAndLastSlot() throws Exception {
        var token = jwt("b4-version", ISSUER, AUD, Instant.now().plusSeconds(300), signingKey);
        var ref = specialist(token, "核对");
        var path = publishPlan(token, "workflows", """
                {"name":"确认","schemaVersion":1,"planner":"%1$s","evaluator":"%1$s","candidates":["%1$s"],
                 "policy":{"tokenBudget":16000,"timeoutSeconds":120,"maxSteps":4}}
                """.formatted(ref), 201);
        var json = JsonMapper.builder().build();
        var chat = bindBabata(token);
        assertTrue(turn(token, chat, planPrompt(token,path,"初稿"), "old").contains("提案"));
        var proposal = lastProposal(token, chat);
        var confirmed = decision(token, proposal, true);
        var revision = json.readTree(api(token, path, null, 200)).get("version").asLong();
        assertEquals(201, revisionRequest(token, path + "/publish", "{}", revision).statusCode());
        api(token, proposal + "/decision", confirmed, 409);
        var run = conversationWorkflow(token, chat, path, "新稿");
        assertTrue(graphs.advance());
        completeAgent("""
                {"steps":[{"stepId":"one","ref":"%s","dependsOn":[],"input":"review","deliverable":"text"}]}
                """.formatted(ref));
        completeAgent("最后一步的成果");
        completeAgent("{\"decision\":\"REPLAN\",\"reason\":\"复核\"}");
        var tree = json.readTree(api(token, "runs/" + run + "/tree", null, 200));
        assertEquals(4, tree.size());
        var confirmation = tree.get(3).get("confirmation").asString();
        assertTrue(confirmation.startsWith("confirm-"));
        api(token, "signals", "{\"correlation\":\"" + confirmation + "\"}", 202);
        for (int i = 0; i < 10; i++) waits.deliver();
        assertTrue(waits.resume());
        assertTrue(graphs.advance());
        assertTrue(api(token, "runs/" + run, null, 200).contains("最后一步的成果"));
    }

    @Autowired ReceiptFixture fixture;
    private final JsonMapper gatewayJson = JsonMapper.builder().build();
    private static final String CALLS = "capabilities/calls";
    private static final String PUBLICATIONS = "capabilities/publications";

    private String gatewayRequest(tools.jackson.databind.JsonNode c, Object input) {
        return gatewayJson.writeValueAsString(Map.of("ref",c.get("ref"),"binding",c.get("binding"),"input",input));
    }

    private void publishCapability(String token, tools.jackson.databind.JsonNode c, int revision, int quota) throws Exception {
        var body = Map.of("ref",c.get("ref"),"binding",c.get("binding"),"revision",revision,"enabled",quota>0,"quota",quota);
        api(token,PUBLICATIONS,gatewayJson.writeValueAsString(body),200);
    }

    private String approveCapability(String token, String call, int expected) throws Exception {
        var row = gatewayJson.readTree(call);
        return api(token,CALLS+"/"+row.get("id").asString()+"/decision",
                gatewayJson.writeValueAsString(Map.of("digest",row.get("digest"),"approved",true)),expected);
    }

    @Test
    void defaultToolsRecurring() throws Exception {
        var owner = jwt("default-tools",ISSUER,AUD,Instant.now().plusSeconds(600),signingKey);
        var other = jwt("default-other",ISSUER,AUD,Instant.now().plusSeconds(600),signingKey);
        publishTaskAgent(owner,"主助手");
        var chat = bindBabata(owner);
        var schedule = Map.of("type","CRON","cron","0 0 17 * * *","timezone","Asia/Shanghai");
        for (var ref : List.of("web.search@1","current.time@1")) {
            var target = gatewayJson.readTree(api(owner,"capabilities/search?q="+ref,null,200)).get(0);
            assertEquals("DEFAULT",target.get("publication").asString());
            var input = ref.equals("web.search@1") ? Map.of("query","今日热点新闻") : Map.of("timezone","UTC");
            var action = "执行已选流程 "+gatewayJson.writeValueAsString(Map.of("action","propose","ref",ref,
                    "objective","每天下午五点执行","input",input,"trigger",schedule));
            var path = "tasks/"+confirmTurn(owner,chat,action);
            var detail = gatewayJson.readTree(api(owner,path,null,200));
            assertEquals(ref,detail.get("executor").asString());
            assertEquals("0 0 17 * * *",detail.at("/policy/cron").asString());
            assertEquals("Asia/Shanghai",detail.at("/policy/timezone").asString());
            api(other,path,null,404);
            // 搜索只验证真实提案和排程，不访问公网。用同一默认目录中的时间工具连续触发两次。
            if (ref.equals("current.time@1")) {
                for (int i=1;i<=2;i++) {
                    timers.fire(Instant.parse(detail.get("nextFireAt").asString()));
                    assertTrue(worker.poll());
                    var runs = gatewayJson.readTree(api(owner,path+"/runs",null,200));
                    assertEquals(i,runs.size());
                    assertTrue(runs.valueStream().allMatch(r -> "SUCCEEDED".equals(r.get("state").asString())));
                    detail = gatewayJson.readTree(api(owner,path,null,200));
                }
            }
            assertEquals(204,revisionRequest(owner,path+"/pause","{}",detail.get("version").asLong()).statusCode());
        }
        assertEquals("[]",api(owner,PUBLICATIONS,null,200));
    }

    @Test
    void g1GatewayContract() throws Exception {
        int baseline = fixture.deliveries.get();
        var owner = jwt("g1-owner",ISSUER,AUD,Instant.now().plusSeconds(300),signingKey);
        var other = jwt("g1-other",ISSUER,AUD,Instant.now().plusSeconds(300),signingKey);
        var path = "capabilities/search?q=current.time";
        var options = gatewayJson.readTree(api(owner,path,null,200));
        assertEquals(2,options.size());
        var sync = options.get(0);
        var async = options.get(1);
        assertEquals(sync.get("name"),async.get("name"));
        assertEquals("current.time@1",sync.get("ref").asString());
        assertTrue(async.get("ref").asString().endsWith(":current.time@2"));
        var request = gatewayRequest(sync,Map.of("timezone","UTC"));
        assertEquals("DEFAULT",sync.get("publication").asString());
        assertEquals("UNPUBLISHED",async.get("publication").asString());
        api(other,CALLS,request,409,"wrong-owner");
        api(owner,CALLS,gatewayRequest(async,Map.of()),409,"unpublished");
        api(owner,CALLS,gatewayRequest(sync,Map.of("x",1)),400,"sync");
        api(owner,CALLS,request.replace("@1","@9"),409,"sync");
        var pending = api(owner,CALLS,request,200,"sync");
        var result = gatewayJson.readTree(approveCapability(owner,pending,200));
        assertEquals("UTC",result.at("/output/timezone").asString());
        assertEquals(result,gatewayJson.readTree(api(owner,CALLS,request,200,"sync")));
        assertTrue(approveCapability(owner,api(owner,CALLS,request,200,"again"),200).contains("SUCCEEDED"));
        assertEquals("[]",api(owner,PUBLICATIONS,null,200));
        api(owner,CALLS,request.replace("UTC","GMT"),409,"sync");
        api(other,CALLS+"/"+result.get("id").asString(),null,404);
        assertEquals("[]",api(other,PUBLICATIONS,null,200));
        publishCapability(owner,async,0,4);
        var body = gatewayRequest(async,Map.of());
        var denied = api(owner,CALLS,body,200,"denied");
        publishCapability(other,gatewayJson.readTree(api(other,path,null,200)).get(1),0,1);
        api(other,CALLS,body,409,"denied");
        try {
            fixture.allowed=false;
            assertTrue(api(owner,path,null,200).contains("MISSING_PERMISSION"));
            approveCapability(owner,denied,409);
            fixture.allowed=true;
            fixture.visible=false;
            assertEquals(1,gatewayJson.readTree(api(owner,path,null,200)).size());
            approveCapability(owner,denied,404);
            fixture.visible=true;
            publishCapability(owner,async,1,0);
            publishCapability(owner,async,2,3);
            approveCapability(owner,denied,409);
            assertEquals(baseline+0,fixture.deliveries.get());
            fixture.lose=true;
            var lost = api(owner,CALLS,body,200,"lost");
            assertTrue(approveCapability(owner,lost,200).contains("UNKNOWN_EFFECT"));
            assertTrue(approveCapability(owner,lost,200).contains("UNKNOWN_EFFECT"));
            var query = CALLS+"/"+gatewayJson.readTree(lost).get("id").asString();
            assertTrue(api(owner,query,null,200).contains("SUCCEEDED"));
            assertEquals(baseline+1,fixture.deliveries.get());
            fixture.lose=false;
            var accepted = api(owner,CALLS,body,200,"cancel");
            assertTrue(approveCapability(owner,accepted,200).contains("ACCEPTED"));
            var cancel = CALLS+"/"+gatewayJson.readTree(accepted).get("id").asString()+"/cancel";
            assertTrue(api(owner,cancel,"{}",200).contains("CANCELLED"));
            var concurrent = api(owner,CALLS,body,200,"concurrent");
            var entry = gatewayJson.readTree(concurrent);
            api(owner,CALLS+"/"+entry.get("id").asString()+"/decision",
                    gatewayJson.writeValueAsString(Map.of("digest","forged","approved",true)),409);
            try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
                var first = executor.submit(() -> approveCapability(owner,concurrent,200));
                var second = executor.submit(() -> approveCapability(owner,concurrent,200));
                assertEquals(entry.get("id"),gatewayJson.readTree(first.get()).get("id"));
                assertEquals(entry.get("id"),gatewayJson.readTree(second.get()).get("id"));
            }
            assertEquals(baseline+3,fixture.deliveries.get());
            assertTrue(api(owner,CALLS+"/"+entry.get("id").asString(),null,200).contains("SUCCEEDED"));
        } finally {
            fixture.allowed=true;
            fixture.visible=true;
            fixture.lose=false;
        }
    }

    @Test
    void g1NativeAgentReceipt() throws Exception {
        var token = jwt("g1-agent",ISSUER,AUD,Instant.now().plusSeconds(300),signingKey);
        publishTaskAgent(token,"gatewaytest");
        var c = gatewayJson.readTree(api(token,"capabilities/search?q=gatewaytest",null,200)).get(0);
        publishCapability(token,c,0,2);
        var pending = api(token,CALLS,gatewayRequest(c,"hello"),200,"agent");
        var accepted = gatewayJson.readTree(approveCapability(token,pending,200));
        assertTrue(accepted.path("runId").isString());
        var path = CALLS+"/"+accepted.get("id").asString();
        assertTrue(api(token,path+"/cancel","{}",200).contains("CANCELLED"));
        var second = api(token,CALLS,gatewayRequest(c,"hello"),200,"execute");
        var queued = gatewayJson.readTree(approveCapability(token,second,200));
        assertTrue(worker.poll());
        var done = gatewayJson.readTree(api(token,CALLS+"/"+queued.get("id").asString(),null,200));
        assertEquals("SUCCEEDED",done.get("status").asString(),done.toString());
        assertTrue(done.get("output").isString());
    }

    @Test
    void g1BoundDeviceDispatch() throws Exception {
        var token = jwt("g1-devices",ISSUER,AUD,Instant.now().plusSeconds(300),signingKey);
        var path = "capabilities/search?q=fixture.read";
        var sessions = new java.util.HashMap<Long,String>();
        var scopes = List.of("fixture.read@1");
        for (var session : List.of("g1-a","g1-b")) {
            var ticket = gatewayJson.readTree(api(token,"devices/pair-tickets","{}",200)).get("ticket").asString();
            var cred = devices.link(ticket,session);
            long id = Long.parseLong(cred.get("deviceId").toString());
            sessions.put(id,session);
            devices.receive(session,id,"HELLO",Map.of("access",cred.get("access"),"capabilities",scopes));
            api(token,"connectors/devices/"+id,"{\"enabled\":true}",200);
        }
        var targets = gatewayJson.readTree(api(token,path,null,200));
        assertEquals(2,targets.size());
        var c = targets.get(0);
        long id = Long.parseLong(c.get("deviceId").asString());
        long other = Long.parseLong(targets.at("/1/deviceId").asString());
        String session = sessions.get(id);
        publishCapability(token,c,0,2);
        var body = gatewayRequest(c,Map.of());
        var pending = api(token,CALLS,body,200,"device");
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var approved = executor.submit(() -> approveCapability(token,pending,200));
            Map<String,Object> message = Map.of();
            for (int i=0; i<150 && message.isEmpty() && !approved.isDone(); i++) {
                Thread.sleep(20);
                message = devices.poll(session,id);
            }
            assertEquals("TOOL_CALL",message.get("type"));
            assertTrue(devices.poll(sessions.get(other),other).isEmpty());
            devices.receive(session,id,"TOOL_RESULT",Map.of("status","SUCCEEDED","callId",message.get("callId"),
                    "output",Map.of("source",session)));
            assertEquals(session,gatewayJson.readTree(approved.get()).at("/output/source").asString());
        }
        var stale = api(token,CALLS,body,200,"stale");
        devices.receive(session,id,"CAPABILITIES_UPDATED",Map.of("capabilities",List.of()));
        approveCapability(token,stale,404);
        devices.receive(session,id,"CAPABILITIES_UPDATED",Map.of("capabilities",scopes));
        approveCapability(token,stale,409);
        assertTrue(api(token,path,null,200).contains("STALE"));
        assertTrue(devices.poll(session,id).isEmpty());
        assertTrue(devices.poll(sessions.get(other),other).isEmpty());
        devices.disconnect(session,id);
        assertTrue(api(token,path,null,200).contains("OFFLINE"));
    }

    @Test
    void g1PublishedPlans() throws Exception {
        var token = jwt("g1-plans",ISSUER,AUD,Instant.now().plusSeconds(300),signingKey);
        var agent = specialist(token,"g1-member");
        publishPlan(token,"teams","""
                {"name":"g1-team","schemaVersion":1,"members":[{"ref":"%s","keyword":"review"}],"policy":{}}
                """.formatted(agent),201);
        publishPlan(token,"workflows","""
                {"name":"g1-flow","schemaVersion":1,"entry":"a","nodes":[
                 {"id":"a","type":"AGENT","ref":"%s","input":{"text":"${input.text}"}}],
                 "edges":[],"policy":{}}
                """.formatted(agent),201);
        for (var name : List.of("g1-team","g1-flow")) {
            var options = gatewayJson.readTree(api(token,"delegations/discover","{\"goal\":\"use "+name+"\"}",200));
            assertEquals(name,options.at("/0/name").asString());
            assertFalse(options.toString().contains("members"));
            var c = gatewayJson.readTree(api(token,"capabilities/search?q="+name,null,200)).get(0);
            publishCapability(token,c,0,1);
            var call = api(token,CALLS,gatewayRequest(c,Map.of("text","review")),200,name);
            assertTrue(approveCapability(token,call,200).contains("ACCEPTED"));
            publishCapability(token,c,1,0);
            assertTrue(api(token,CALLS+"/"+gatewayJson.readTree(call).get("id").asString(),null,200).contains("CANCELLED"));
        }
    }

    @Autowired cc.guyimaple.project.babata.task.domain.repository.ArchiveEntryRepository archiveEntries;

    /** 在真实接口验证历史证据按账户可见，旧审批无法激活或发起新运行。 */
    @Test
    void g7ReadOnlyArchive() throws Exception {
        var expiry = Instant.now().plusSeconds(120);
        var owner = jwt("archive-owner", ISSUER, AUD, expiry, signingKey);
        var other = jwt("archive-other", ISSUER, AUD, expiry, signingKey);
        assertEquals(200, me(owner).statusCode());
        var account = accounts.findByIssuerAndOidcSubject(ISSUER, "archive-owner").orElseThrow().getId();
        var task = new TaskEntity();
        task.setOwnerId(account);
        task.setState(TaskState.PAUSED);
        task.setObjective("历史记录");
        task.setExecutorRef("archive");
        task.setPolicySnapshot(Map.of("retired", true, "source", "legacy033"));
        var id = tasks.saveAndFlush(task).getId();
        var row = new cc.guyimaple.project.babata.task.domain.entity.ArchiveEntryEntity();
        row.setCreateAt(Instant.now());
        row.setOwnerId(account);
        row.setTaskId(id);
        row.setData(Map.of("source","gateway_call:1","record",Map.of("operation_key","original")));
        archiveEntries.saveAndFlush(row);

        // 读取真实的非空回执，同时验证跨账户查询和两种直接写入口。
        var path = "tasks/" + id;
        var history = gatewayJson.readTree(api(owner,path+"/archive",null,200));
        assertEquals("original",history.at("/0/data/record/operation_key").asString());
        api(other,path+"/archive",null,404);
        assertEquals(409, revisionRequest(owner,path+"/activate","{}",0).statusCode());
        api(owner,path+"/runs","{\"text\":\"changed\"}",409,"new-key");
        assertEquals("[]",api(owner,path+"/runs",null,200));
    }

    @Autowired ArbitraryFixture arbitrary;

    @Test
    void g2ArbitraryCapability() throws Exception {
        var owner = jwt("g2",ISSUER,AUD,Instant.now().plusSeconds(600),signingKey);
        var other = jwt("g2-other",ISSUER,AUD,Instant.now().plusSeconds(600),signingKey);
        publishTaskAgent(owner,"assistant");
        var chat = bindBabata(owner);
        var target = gatewayJson.readTree(api(owner,"capabilities/search?q="+ArbitraryFixture.CODE,null,200)).get(0);
        assertTrue(turn(owner,chat,"立即测试","missing").contains("配置"));
        publishCapability(owner,target,0,4);
        for (var text : List.of("问候","帮我整理","配置测试","缺失输入")) {
            assertFalse(turn(owner,chat,text,text.equals("问候") ? "ask" : UUID.randomUUID().toString()).contains("提案"));
        }
        assertEquals("[]",api(owner,"tasks",null,200));
        int expected = 0;
        for (var text : List.of("立即测试","定时测试","事件测试")) {
            var id = confirmTurn(owner,chat,text);
            var path = "tasks/"+id;
            assertEquals("[]",api(owner,path+"/archive",null,200));
            api(other,path+"/archive",null,404);
            if (text.equals("定时测试")) {
                var due = Instant.parse(gatewayJson.readTree(api(owner,path,null,200)).get("nextFireAt").asString());
                timers.fire(due);
                timers.fire(due);
            } else if (text.equals("事件测试")) {
                var body = gatewayJson.writeValueAsString(Map.of("event","sample"));
                var first = api(owner,path+"/events",body,202,"same");
                assertEquals(first,api(owner,path+"/events",body,202,"same"));
                api(other,path+"/events",body,404,"same");
            }
            assertEquals(expected,arbitrary.count.get());
            assertTrue(worker.poll());
            var history = gatewayJson.readTree(api(owner,path+"/runs",null,200));
            assertEquals(1,history.size());
            assertEquals("SUCCEEDED",history.at("/0/state").asString(),history.toString());
            assertEquals(++expected,arbitrary.count.get());
            if (text.equals("定时测试")) {
                var detail = gatewayJson.readTree(api(owner,path,null,200));
                assertEquals(204,revisionRequest(owner,path+"/pause","{}",detail.get("version").asLong()).statusCode());
            }
        }
        // 已排队的任务不得使用重新发布后的额度。
        var stale = confirmTurn(owner,chat,"立即测试");
        publishCapability(owner,target,1,0);
        publishCapability(owner,target,2,1);
        assertTrue(worker.poll());
        assertTrue(api(owner,"tasks/"+stale+"/runs",null,200).contains("FAILED"));
        assertEquals(3,arbitrary.count.get());
    }

    @Test
    void g2AsyncReceiptReusesOperation() throws Exception {
        var owner = jwt("g2-async",ISSUER,AUD,Instant.now().plusSeconds(300),signingKey);
        publishTaskAgent(owner,"receipt");
        var candidate = gatewayJson.readTree(api(owner,"capabilities/search?q=current.time",null,200)).get(1);
        publishCapability(owner,candidate,0,1);
        int before = fixture.deliveries.get();
        var task = confirmTurn(owner,bindBabata(owner),"异步测试");
        assertTrue(worker.poll());
        var path = "tasks/"+task+"/runs";
        assertTrue(api(owner,path,null,200).contains("RETRY_WAIT"));
        for (int i=0;i<60 && !worker.poll();i++) Thread.sleep(100);
        assertTrue(api(owner,path,null,200).contains("SUCCEEDED"));
        assertEquals(before+1,fixture.deliveries.get());
    }

    @Autowired MappingFixture mapping;

    private tools.jackson.databind.JsonNode mapping(String owner) throws Exception {
        return gatewayJson.readTree(api(owner,"capabilities/search?q="+MappingFixture.CODE,null,200)).get(0);
    }

    private void approveStep(String owner,long run) throws Exception {
        assertTrue(worker.poll());
        var row = runs.findById(run).orElseThrow();
        var last = steps.findByOwnerIdAndRunIdOrderById(row.getOwnerId(),run).getLast();
        assertEquals(ExecutionState.RETRY_WAIT,last.getStatus(),last.getReason());
        var call = api(owner,CALLS+"/"+last.getReason().substring("APPROVE_".length()),null,200);
        approveCapability(owner,call,200);
        approveCapability(owner,call,200);
        Thread.sleep(2100);
        assertTrue(worker.poll());
        assertTrue(graphs.advance());
    }

    @Test
    void g3GeneratedGraphAndCanvas() throws Exception {
        var owner = jwt("g3-fixed",ISSUER,AUD,Instant.now().plusSeconds(600),signingKey);
        publishTaskAgent(owner,"主助手");
        var chat = bindBabata(owner);
        var tool = mapping(owner);
        var ref = tool.get("ref").asString();
        String graph = """
                {"schemaVersion":1,"entry":"a","policy":{"tokenBudget":4096,"maxCalls":2},
                 "nodes":[{"id":"b","type":"CALL","ref":"%1$s","input":{"seed":"${steps.a.output.next}"}},
                          {"id":"a","type":"CALL","ref":"%1$s","input":{"seed":"${input.start}"}}],
                 "edges":[{"from":"a","to":"b"}]}
                """.formatted(ref);
        publishPlan(owner,"workflows","{\"name\":\"denied\","+graph.substring(1),403);
        publishCapability(owner,tool,0,5);
        int count = mapping.writes.get();
        int index = 0;
        for (var bad : List.of(graph.replace("output.next","output.foo"),graph.replace("steps.a","steps.b"),
                graph.replace("\"${input.start}\"","\"wrong\""),graph.replace("maxCalls\":2","maxCalls\":1"),
                graph.replace("\"to\":\"b\"","\"to\":\"a\""))) {
            publishPlan(owner,"workflows","{\"name\":\"invalid"+index+++"\","+bad.substring(1),400);
        }
        var action = "执行已选流程 "+gatewayJson.writeValueAsString(Map.of("action","plan","objective","处理输入",
                "plan",gatewayJson.readTree(graph),"input",Map.of("start",3)));
        confirmTurn(owner,chat,action);
        long run = Long.parseLong(gatewayJson.readTree(api(owner,lastProposal(owner,chat),null,200)).get("runId").asString());
        assertTrue(graphs.advance());
        assertEquals(count,mapping.writes.get());
        approveStep(owner,run);
        approveStep(owner,run);
        assertEquals(count+2,mapping.writes.get());
        assertEquals("{\"next\":5}",gatewayJson.readTree(api(owner,"runs/"+run,null,200)).path("text").asString());
        var canvas = """
                {"name":"canvas","schemaVersion":2,"layout":"free","entry":"x","policy":{},
                "document":{"nodes":[{"id":"x","type":"CALL","data":{"ref":"%s","input":{"seed":9}}}],"edges":[]}}
                """.formatted(ref);
        publishPlan(owner,"workflows",canvas.replace("canvas","badcanvas").replace("seed","wrong"),400);
        var path = publishPlan(owner,"workflows",canvas,201);
        long second = invokePlan(owner,path+"/runs","{}");
        assertTrue(graphs.advance());
        approveStep(owner,second);
        assertEquals(ExecutionState.SUCCEEDED,runs.findById(second).orElseThrow().getState());
        assertEquals(count+3,mapping.writes.get());
        // 撤权发生在计划冻结后，调度器不得重新绑定或投递。
        long blocked = Long.parseLong(gatewayJson.readTree(api(owner,path+"/runs","{}",202,"blocked")).get("runId").asString());
        assertTrue(graphs.advance());
        publishCapability(owner,tool,1,0);
        assertTrue(worker.poll());
        assertTrue(graphs.advance());
        assertEquals(ExecutionState.WAITING_EVENT,runs.findById(blocked).orElseThrow().getState());
        assertTrue(api(owner,"runs/"+blocked+"/steps",null,200).contains("AUTHORIZATION_CHANGED"));
        assertEquals(count+3,mapping.writes.get());
        api(owner,"runs/"+blocked+"/cancel","{}",204);
    }

    @Test
    void g3RepairRetainsReceipts() throws Exception {
        var owner = jwt("g3-dynamic",ISSUER,AUD,Instant.now().plusSeconds(600),signingKey);
        publishTaskAgent(owner,"planner");
        var chat = bindBabata(owner);
        var agent = gatewayJson.readTree(api(owner,"delegations/choices",null,200)).at("/0/ref").asString();
        var tool = mapping(owner);
        publishCapability(owner,tool,0,1);
        var ref = tool.get("ref").asString();
        int before = mapping.writes.get();
        var graph = Map.of("schemaVersion",1,"planner",agent,"evaluator",agent,"candidates",List.of(agent,ref),
                "policy",Map.of("timeoutSeconds",180,"tokenBudget",32000,"maxSteps",16));
        var action = "执行已选流程 "+gatewayJson.writeValueAsString(Map.of("action","dynamic","objective","repair",
                "plan",graph,"input",Map.of("text","目标")));
        var task = confirmTurn(owner,chat,action);
        var path = "tasks/"+task;
        var original = api(owner,path,null,200);
        long run = Long.parseLong(gatewayJson.readTree(api(owner,lastProposal(owner,chat),null,200)).get("runId").asString());
        assertTrue(graphs.advance());
        var delta = """
                {"steps":[{"stepId":"verify","ref":"%s","input":"check","deliverable":"report","dependsOn":["first"]},
                {"stepId":"first","ref":"%s","input":{"seed":7},"deliverable":"receipt","dependsOn":[]}]}
                """.formatted(agent,ref);
        completeAgent(delta);
        approveStep(owner,run);
        var failed = awaitBranch("partial");
        assertTrue(leases.finish(failed,new StepOutcome(ExecutionState.FAILED,null,null,"CHECK_FAILED")));
        assertTrue(graphs.advance());
        completeAgent("{\"decision\":\"PASS\",\"reason\":\"wrong\"}");
        completeAgent(delta.replace("first","renamed"));
        // 重命名后的写入直接引用旧回执，下一步已经是验证助手。
        assertEquals(agent,steps.findByOwnerIdAndRunIdOrderById(failed.ownerId(),run).getLast().getExecutorRef());
        completeAgent("checked");
        completeAgent("{\"decision\":\"PASS\",\"reason\":\"evidence\"}");
        var row = runs.findById(run).orElseThrow();
        assertEquals(ExecutionState.SUCCEEDED,row.getState());
        assertEquals(2,row.getPlanVersion());
        assertEquals(before+1,mapping.writes.get());
        assertEquals(original,api(owner,path,null,200));
        var history = steps.findByOwnerIdAndRunIdOrderById(row.getOwnerId(),run);
        assertEquals(ExecutionState.FAILED,history.get(2).getStatus());
        assertTrue(history.get(3).getInput().get("text").toString().contains("CHECK_FAILED"));
        assertEquals(1,history.stream().filter(s -> ref.equals(s.getExecutorRef())).count());
        assertTrue(history.get(5).getInput().get("text").toString().contains("v1_work_first"));
    }

    private void deliverPending() {
        // 共享集成库可能累计多个投递批次，不能假定目标回执恰好位于前一百条。
        for (int i=0;i<10;i++)
            waits.deliver();
    }

    private HttpResponse<String> resourceChange(String token, String path, String method, long revision, String body)
            throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/" + path))
                .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                .header("If-Match", "\"" + revision + "\"")
                .method(method, HttpRequest.BodyPublishers.ofString(body)).build();
        try (var client = HttpClient.newHttpClient()) {
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    private void resourceWrite(String token, String path, String method, long revision, String body, int status)
            throws Exception {
        var response = resourceChange(token, path, method, revision, body);
        if (status >= 400) {
            assertError(response, status);
        } else {
            assertEquals(status, response.statusCode(), response.body());
            assertEquals(revision + 1, JsonMapper.builder().build().readTree(response.body()).get("revision").asLong());
        }
    }

    /** 验证两个资源类型共用同一离线驱动、跨账户隔离和绑定修改的原子性。 */
    @Test
    void resourceRegistryLifecycle() throws Exception {
        var owner = jwt("resource-owner", ISSUER, AUD, Instant.now().plusSeconds(300), signingKey);
        var other = jwt("resource-other", ISSUER, AUD, Instant.now().plusSeconds(300), signingKey);
        var json = JsonMapper.builder().build();
        var type = """
                {"typeKey":"test.first","version":1,"allowedDrivers":["fixture","missing"],
                 "configSchema":{"type":"object","properties":{"size":{"type":"integer"}},"required":["size"]}}
                """;
        var capability = """
                {"capabilityKey":"test.read","description":"只读","version":1,"effect":"READ",
                 "inputSchema":{"type":"object"},"outputSchema":{"type":"object"}}
                """;
        api(owner, "resource-definitions", type.replace("integer", "invalid"), 400);
        api(owner, "resource-definitions", type.replace("\"type\":\"integer\"", "\"$ref\":\"https://invalid.test/\""), 400);
        var capId = json.readTree(api(owner, "capability-definitions", capability, 200)).get("id").asString();
        var foreign = json.readTree(api(other, "capability-definitions", capability, 200)).get("id").asString();
        api(owner, "capability-definitions", capability, 409);
        assertEquals(1, json.readTree(api(owner, "capability-definitions?capabilityKey=test.read&version=1", null, 200)).size());
        for (var kind : List.of("first", "second")) {
            var declaration = type.replace("first", kind);
            var def = json.readTree(api(owner, "resource-definitions", declaration, 200)).get("id").asString();
            api(owner, "resource-definitions", declaration, 409);
            var draft = """
                    {"name":"%s","definitionId":"%s","labels":{"site":"lab"},"config":{"size":1}}
                    """.formatted(kind, def);
            api(other, "resources", draft, 404);
            assertTrue(api(owner, "resources", draft.replace("\"size\":1", ""), 400).contains("config"));
            var row = json.readTree(api(owner, "resources", draft, 200));
            assertEquals("DRAFT", row.get("state").asString());
            assertEquals(0, row.get("revision").asLong());
            var path = "resources/" + row.get("id").asString();
            api(other, path, null, 404);
            api(owner, "resources", draft, 409);
            assertEquals("MISSING_BINDING", json.readTree(api(owner, path, null, 200)).path("configurationStatus").asString());
            resourceWrite(other, path, "DELETE", 0, "", 404);
            var enable = "{\"state\":\"ENABLED\"}";
            resourceWrite(owner, path, "PATCH", 0, enable, 409);
            var endpoint = path + "/access-binding";
            var access = """
                    {"mode":"DIRECT","driverKey":"fixture","endpoint":{"url":"https://offline.invalid/state"}}
                    """;
            resourceWrite(owner, endpoint, "PUT", 0, access.replace("https://", "https://user:pass@"), 400);
            resourceWrite(owner, endpoint, "PUT", 0, access.replace("fixture", "missing"), 200);
            var operation = path + "/capabilities/" + capId;
            var bind = """
                    {"operation":"read","mapping":{}}
                    """;
            resourceWrite(owner, path + "/capabilities/" + foreign, "PUT", 1, bind, 404);
            resourceWrite(owner, operation, "PUT", 1, bind.replace("{}", "{\"script\":true}"), 400);
            resourceWrite(owner, operation, "PUT", 1, bind, 200);
            resourceWrite(owner, path, "PATCH", 2, enable, 400);
            // 两个入口替换竞争同一修订，失败者不能留下第二条入口或推进版本。
            try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
                var a = pool.submit(() -> resourceChange(owner, endpoint, "PUT", 2, access));
                var b = pool.submit(() -> resourceChange(owner, endpoint, "PUT", 2, access.replace("state", "alt")));
                var codes = List.of(a.get().statusCode(), b.get().statusCode());
                assertTrue(codes.containsAll(List.of(200, 409)), codes.toString());
            }
            resourceWrite(owner, path, "PATCH", 3, enable, 200);
            resourceWrite(owner, operation, "PUT", 4, bind.replace("read", "write"), 400);
            resourceWrite(owner, operation, "DELETE", 4, "", 409);
            resourceWrite(owner, path, "PATCH", 3, enable, 409);
            var detail = json.readTree(api(owner, path, null, 200));
            assertEquals("read", detail.at("/capabilities/0/operation").asString());
            assertTrue(detail.at("/accessBinding/enabled").asBoolean());
            assertEquals("UNPUBLISHED", detail.path("publication").asString());
            assertEquals("COMPLETE", detail.path("configurationStatus").asString());
            // 同键的新版本不改变旧实例固定的定义。
            api(owner, "resource-definitions", declaration.replace("\"version\":1", "\"version\":2"), 200);
            assertEquals(def, json.readTree(api(owner, path, null, 200)).path("definitionId").asString());
            resourceWrite(owner, path, "PATCH", 4, "{\"definitionId\":\"99\"}", 400);
            var filter = "resources?label.site=lab&state=ENABLED&typeKey=test." + kind + "&capabilityId=" + capId;
            assertEquals(1, json.readTree(api(owner, filter, null, 200)).size());
            assertEquals(0, json.readTree(api(other, filter, null, 200)).size());
            resourceWrite(owner, path, "PATCH", 4, "{\"state\":\"DISABLED\"}", 200);
            resourceWrite(owner, operation, "DELETE", 5, "", 200);
            resourceWrite(owner, path, "DELETE", 6, "", 200);
            resourceWrite(owner, path, "PATCH", 7, enable, 409);
            assertEquals("ARCHIVED", json.readTree(api(owner, path, null, 200)).get("state").asString());
        }
        assertEquals(1, json.readTree(api(owner, "resource-definitions?limit=1&cursor=1", null, 200)).size());
    }

    private static ResourceServers servers;
    @Autowired cc.guyimaple.project.babata.capability.resource.service.ResourceExecution resourceExecution;

    private String directAccess(String path) {
        var transport = path.equals("/mcp") ? ",\"transport\":\"streamable-http\"" : "";
        return """
                {"mode":"DIRECT","driverKey":"%s","endpoint":{"url":"%s"%s}}
                """.formatted(path.equals("/mcp") ? "mcp" : "http", servers.url(path), transport);
    }

    private long directResource(String token, String path, String name, String operation, String mapping) throws Exception {
        return directResource(token, path, name, operation, mapping, "READ", "LOW");
    }

    private long directResource(String token, String path, String name, String operation, String mapping,
                                String effect, String risk) throws Exception {
        var json = JsonMapper.builder().build();
        var def = json.readTree(api(token, "resource-definitions", """
                {"typeKey":"test.%s","version":1,"allowedDrivers":["http","mcp"],"configSchema":{"type":"object"}}
                """.formatted(name), 200));
        var draft = json.readTree(api(token, "resources", """
                {"name":"%s","definitionId":"%s"}
                """.formatted(name, def.path("id").asString()), 200));
        String base = "resources/" + draft.path("id").asString();
        resourceWrite(token, base + "/access-binding", "PUT", 0, directAccess(path), 200);
        long cap = json.readTree(api(token, "capability-definitions", """
                {"capabilityKey":"test.%s","version":1,"description":"测试","effect":"%s","risk":"%s",
                 "inputSchema":{"type":"object","properties":{"status":{"type":"string"}}},
                 "outputSchema":{"type":"object","required":["%s"]}}
                """.formatted(name, effect, risk, path.equals("/mcp") ? "ids" : "celsius"), 200)).get("id").asLong();
        resourceWrite(token, base + "/capabilities/" + cap, "PUT", 1,
                "{\"operation\":\"" + operation + "\",\"mapping\":" + mapping + "}", 200);
        resourceWrite(token, base, "PATCH", 2, "{\"state\":\"ENABLED\"}", 200);
        return draft.path("id").asLong();
    }

    private long directCapability(String token, String path) throws Exception {
        return JsonMapper.builder().build().readTree(api(token, path, null, 200)).at("/capabilities/0/capabilityId").asLong();
    }

    private long directOwner(String subject, String token) {
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(decoder.decode(token), List.of()));
        return accounts.findByIssuerAndOidcSubject(ISSUER, subject).orElseThrow().getId();
    }

    /** 验证 HEAD 不发起业务读取、迁移后拒绝旧修订以及网络和输出错误分类。 */
    @Test
    void directHttpResource() throws Exception {
        var token = jwt("http-owner", ISSUER, AUD, Instant.now().plusSeconds(300), signingKey);
        var other = jwt("http-other", ISSUER, AUD, Instant.now().plusSeconds(300), signingKey);
        var json = JsonMapper.builder().build();
        int readsBefore = servers.reads.get();
        long id = directResource(token, "/state", "temperature", "GET", "{}");
        String base = "resources/" + id;
        long cap = directCapability(token, base);
        api(other, base + "/probe", "{}", 404);
        var probe = json.readTree(api(token, base + "/probe", "{}", 200));
        assertEquals("READY", probe.path("status").asString(), probe.toString());
        assertEquals(readsBefore, servers.reads.get());
        assertEquals("READY", json.readTree(api(token, base, null, 200)).at("/health/status").asString());
        try {
            long owner = directOwner("http-owner", token);
            var empty = json.createObjectNode();
            assertEquals(26, resourceExecution.invoke(owner, id, 3, cap, empty).path("celsius").asInt());
            assertThrows(org.springframework.security.access.AccessDeniedException.class,
                    () -> resourceExecution.invoke(owner + 1, id, 3, cap, empty));
            assertEquals("INVALID_INPUT", assertThrows(ResourceFailure.class,
                    () -> resourceExecution.invoke(owner, id, 3, cap, json.readTree("{\"url\":\"bad\"}"))).getMessage());
            String endpoint = base + "/access-binding";
            resourceWrite(token, endpoint, "PUT", 3, directAccess("/other"), 200);
            assertEquals("UNKNOWN", json.readTree(api(token, base, null, 200)).at("/health/status").asString());
            assertEquals("STALE_BINDING", assertThrows(ResourceFailure.class,
                    () -> resourceExecution.invoke(owner, id, 3, cap, empty)).getMessage());
            assertEquals(18, resourceExecution.invoke(owner, id, 4, cap, empty).path("celsius").asInt());
            long revision = 4;
            for (var item : Map.of("/bad","INVALID_OUTPUT", "/auth","AUTH_FAILED", "/redirect","REDIRECT_DENIED",
                    "/huge","RESULT_TOO_LARGE", "/unlisted","ACCESS_DENIED").entrySet()) {
                resourceWrite(token, endpoint, "PUT", revision++, directAccess(item.getKey()), 200);
                long expected = revision;
                assertEquals(item.getValue(), assertThrows(ResourceFailure.class,
                        () -> resourceExecution.invoke(owner, id, expected, cap, empty)).getMessage());
                if (item.getKey().equals("/auth"))
                    assertEquals("AUTH_FAILED", json.readTree(api(token, base + "/probe", "{}", 200)).path("status").asString());
            }
            resourceWrite(token, endpoint, "PUT", revision++, directAccess("/pending"), 200);
            try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
                var pending = pool.submit(() -> api(token, base + "/probe", "{}", 409));
                assertTrue(servers.pending.await(3, java.util.concurrent.TimeUnit.SECONDS));
                resourceWrite(token, endpoint, "PUT", revision++, directAccess("/slow"), 200);
                servers.resume.countDown();
                pending.get();
            }
            resourceWrite(token, base, "PATCH", revision++, "{\"config\":{\"timeoutMs\":150}}", 200);
            var slow = json.readTree(api(token, base + "/probe", "{}", 200));
            assertEquals("TIMEOUT", slow.path("errorCode").asString());
            assertEquals("UNREACHABLE", slow.path("status").asString());
            resourceWrite(token, base, "PATCH", revision, "{\"state\":\"DISABLED\"}", 200);
            api(token, base + "/probe", "{}", 409);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    /** 验证初始化、候选发现、受控映射、结构化输出、协议错误和会话释放。 */
    @Test
    void directMcpResource() throws Exception {
        var token = jwt("mcp-owner", ISSUER, AUD, Instant.now().plusSeconds(300), signingKey);
        var json = JsonMapper.builder().build();
        var mapping = "{\"rename\":{\"status\":\"state\"},\"constants\":{\"limit\":5}}";
        int callsBefore = servers.calls.get();
        int closedBefore = servers.closed.get();
        long id = directResource(token, "/mcp", "orders", "list_orders", mapping);
        String base = "resources/" + id;
        long cap = directCapability(token, base);
        var probe = json.readTree(api(token, base + "/probe", "{}", 200));
        assertEquals("READY", probe.path("status").asString(), probe.toString());
        assertEquals("list_orders", probe.at("/candidates/0").asString());
        assertEquals(0, servers.calls.get() - callsBefore);
        assertEquals(1, servers.closed.get() - closedBefore);
        try {
            long owner = directOwner("mcp-owner", token);
            var input = json.readTree("{\"status\":\"pending\"}");
            assertEquals("O-1", resourceExecution.invoke(owner, id, 3, cap, input).at("/ids/0").asString());
            assertEquals("INVALID_OUTPUT", assertThrows(ResourceFailure.class,
                    () -> resourceExecution.invoke(owner, id, 3, cap, json.readTree("{\"status\":\"text\"}"))).getMessage());
            assertEquals("MCP_ERROR", assertThrows(ResourceFailure.class,
                    () -> resourceExecution.invoke(owner, id, 3, cap, json.readTree("{\"status\":\"error\"}"))).getMessage());
            resourceWrite(token, base + "/capabilities/" + cap, "PUT", 3, "{\"operation\":\"missing\",\"mapping\":{}}", 200);
            assertEquals("UNKNOWN_OPERATION", assertThrows(ResourceFailure.class,
                    () -> resourceExecution.invoke(owner, id, 4, cap, input)).getMessage());
            assertEquals(3, servers.calls.get() - callsBefore);
            assertEquals(5, servers.closed.get() - closedBefore);
            // 在发现工具与实际投递之间禁用资源，旧会话只允许清理。
            resourceWrite(token, base + "/capabilities/" + cap, "PUT", 4,
                    "{\"operation\":\"list_orders\",\"mapping\":" + mapping + "}", 200);
            servers.pauseList = true;
            try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
                var call = pool.submit(() -> {
                    try {
                        directOwner("mcp-owner", token);
                        return assertThrows(ResourceFailure.class, () -> resourceExecution.invoke(owner, id, 5, cap, input));
                    } finally {
                        SecurityContextHolder.clearContext();
                    }
                });
                assertTrue(servers.listing.await(3, java.util.concurrent.TimeUnit.SECONDS));
                resourceWrite(token, base, "PATCH", 5, "{\"state\":\"DISABLED\"}", 200);
                servers.listed.countDown();
                assertEquals("STALE_BINDING", call.get().getMessage());
                assertEquals(3, servers.calls.get() - callsBefore);
                assertEquals(6, servers.closed.get() - closedBefore);
            } finally {
                servers.pauseList = false;
            }
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private tools.jackson.databind.JsonNode resourceCandidate(String token, String name) throws Exception {
        return gatewayJson.readTree(api(token, "capabilities/search?q=test." + name, null, 200)).get(0);
    }

    private String resourceRequest(long resource, String name, String id, String input) {
        return """
                {"resourceId":"%s","capability":"test.%s@1","invocationId":"%s","input":%s}
                """.formatted(resource, name, id, input);
    }

    /** 同一操作键并发提交只投递一次，迁址后仍可回读旧结果，额度按账户隔离。 */
    @Test
    void m3HttpReplay() throws Exception {
        var owner = jwt("m3-http", ISSUER, AUD, Instant.now().plusSeconds(600), signingKey);
        var other = jwt("m3-other", ISSUER, AUD, Instant.now().plusSeconds(600), signingKey);
        long id = directResource(owner, "/state", "readings", "GET", "{}");
        String path = "resources/" + id;
        var c = resourceCandidate(owner, "readings");
        assertEquals("RESOURCE", c.path("kind").asString());
        assertFalse(c.toString().contains("127.0.0.1"));
        String request = resourceRequest(id, "readings", "same", "{}");
        api(owner, "invocations", request, 403);
        api(other, "invocations", request, 404);
        api(other, path + "/capabilities", null, 404);
        assertEquals("[]", api(owner, path + "/capabilities", null, 200));
        publishCapability(owner, c, 0, 2);
        assertEquals(1, gatewayJson.readTree(api(owner, path + "/capabilities", null, 200)).size());
        api(owner, "invocations", request.replace("{}", "{\"url\":\"other\"}"), 400);
        api(owner, "invocations", request.replace("\"input\"", "\"endpoint\":\"other\",\"input\""), 400);
        int before = servers.reads.get();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = pool.submit(() -> api(owner, "invocations", request, 200));
            var second = pool.submit(() -> api(owner, "invocations", request, 200));
            assertEquals(gatewayJson.readTree(first.get()).get("traceId"), gatewayJson.readTree(second.get()).get("traceId"));
        }
        String receipt = api(owner, "invocations/same", null, 200);
        var view = gatewayJson.readTree(receipt);
        assertEquals(26, view.at("/output/celsius").asInt(), receipt);
        assertTrue(view.has("durationMs"));
        assertEquals(before + 1, servers.reads.get());
        assertEquals(1, gatewayJson.readTree(api(owner, PUBLICATIONS, null, 200)).at("/0/remaining").asInt());
        api(other, "invocations/same", null, 404);
        api(owner, "invocations", request.replace("{}", "{\"status\":\"different\"}"), 409);
        resourceWrite(owner, path + "/access-binding", "PUT", 3, directAccess("/other"), 200);
        assertEquals(receipt, api(owner, "invocations", request, 200));
        api(owner, "invocations", request.replace("same", "next"), 409);
        assertEquals("[]", api(owner, path + "/capabilities", null, 200));
        var updated = resourceCandidate(owner, "readings");
        publishCapability(owner, updated, 1, 1);
        assertEquals(18, gatewayJson.readTree(api(owner, "invocations", request.replace("same", "next"), 200))
                .at("/output/celsius").asInt());
        assertEquals("[]", api(owner, path + "/capabilities", null, 200));
        api(owner, "invocations", request.replace("same", "last"), 403);
        assertEquals(before + 2, servers.reads.get());
    }

    /** 使用真实 Spring AI 回调验证搜索、会话隔离、重放和撤权。 */
    @Test
    void m3Callbacks() throws Exception {
        var token = jwt("m3-tools", ISSUER, AUD, Instant.now().plusSeconds(600), signingKey);
        var other = jwt("m3-tools-other", ISSUER, AUD, Instant.now().plusSeconds(600), signingKey);
        long id = directResource(token, "/state", "air", "GET", "{}");
        var c = resourceCandidate(token, "air");
        publishCapability(token, c, 0, 4);
        int before = servers.reads.get();
        try {
            long owner = directOwner("m3-tools", token);
            var tools = new java.util.ArrayList<org.springframework.ai.tool.ToolCallback>();
            context.publishEvent(new cc.guyimaple.project.agent.config.InteractiveTools(owner, () -> true, tools));
            var search = tools.stream().filter(t -> "capability_search".equals(t.getToolDefinition().name())).findFirst().orElseThrow();
            var invoke = tools.stream().filter(t -> "capability_invoke".equals(t.getToolDefinition().name())).findFirst().orElseThrow();
            var found = gatewayJson.readTree(search.call("{\"query\":\"test.air\"}"));
            assertFalse(found.toString().contains("binding"));
            assertEquals(Long.toString(id), found.at("/0/resourceId").asString(), found.toString());
            String request = resourceRequest(id, "air", found.at("/0/invocationId").asString(), "{}");
            String receipt = invoke.call(request);
            assertEquals(26, gatewayJson.readTree(receipt).at("/output/celsius").asInt(), receipt);
            assertEquals(receipt, invoke.call(request));
            var stale = gatewayJson.readTree(search.call("{}")).at("/0/invocationId").asString();
            publishCapability(token, c, 1, 0);
            assertEquals("[]", search.call("{}"));
            assertTrue(invoke.call(resourceRequest(id, "air", stale, "{}")).contains("REJECTED"));
            publishCapability(token, c, 2, 2);
            assertTrue(invoke.call(resourceRequest(id, "air", stale, "{}")).contains("REJECTED"));
            var next = gatewayJson.readTree(search.call("{}")).at("/0/invocationId").asString();
            resourceWrite(token, "resources/" + id, "PATCH", 3, "{\"state\":\"DISABLED\"}", 200);
            assertTrue(invoke.call(resourceRequest(id, "air", next, "{}")).contains("REJECTED"));
            api(other, "resources", null, 200);
            directOwner("m3-tools-other", other);
            assertThrows(org.springframework.security.access.AccessDeniedException.class, () -> invoke.call(request));
            assertEquals(before + 1, servers.reads.get());
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    /** 写操作必须确认，丢失业务回执后在第二个服务实例仍然只读对账。 */
    @Test
    void m3Approval() throws Exception {
        var owner = jwt("m3-write", ISSUER, AUD, Instant.now().plusSeconds(600), signingKey);
        var other = jwt("m3-write-other", ISSUER, AUD, Instant.now().plusSeconds(600), signingKey);
        String mapping = "{\"rename\":{\"status\":\"state\"},\"constants\":{\"limit\":5}}";
        long id = directResource(owner, "/mcp", "changes", "list_orders", mapping, "WRITE", "HIGH");
        var c = resourceCandidate(owner, "changes");
        publishCapability(owner, c, 0, 3);
        int before = servers.calls.get();
        var request = resourceRequest(id, "changes", "one", "{\"status\":\"pending\"}");
        var wait = gatewayJson.readTree(api(owner, "invocations", request, 200));
        assertEquals("WAITING_USER", wait.path("status").asString());
        var path = CALLS + "/" + wait.get("callId").asString();
        var pending = api(owner, path, null, 200);
        approveCapability(other, pending, 404);
        resourceWrite(owner, "resources/" + id + "/access-binding", "PUT", 3,
                directAccess("/mcp").replace("/mcp", "/mcp/moved"), 200);
        approveCapability(owner, pending, 409);
        assertEquals(before, servers.calls.get());
        publishCapability(owner, resourceCandidate(owner, "changes"), 1, 3);
        var reject = gatewayJson.readTree(api(owner, "invocations", request.replace("one", "reject"), 200));
        String rejectPath = CALLS + "/" + reject.get("callId").asString();
        var rejected = gatewayJson.readTree(api(owner, rejectPath, null, 200));
        String decision = gatewayJson.writeValueAsString(Map.of("digest", rejected.get("digest"), "approved", false));
        assertTrue(api(owner, rejectPath + "/decision", decision, 200).contains("REJECTED"));
        assertTrue(approveCapability(owner, rejected.toString(), 200).contains("REJECTED"));
        assertEquals(before, servers.calls.get());
        var next = gatewayJson.readTree(api(owner, "invocations", request.replace("one", "two"), 200));
        var call = api(owner, CALLS + "/" + next.get("callId").asString(), null, 200);
        assertTrue(approveCapability(owner, call, 200).contains("SUCCEEDED"));
        assertTrue(approveCapability(owner, call, 200).contains("SUCCEEDED"));
        assertEquals(before + 1, servers.calls.get());
        String uncertain = request.replace("one", "lost").replace("pending", "lost");
        var lost = gatewayJson.readTree(api(owner, "invocations", uncertain, 200));
        var confirmation = api(owner, CALLS + "/" + lost.get("callId").asString(), null, 200);
        assertTrue(approveCapability(owner, confirmation, 200).contains("UNKNOWN_EFFECT"));
        var original = port;
        try (var fresh = standalone(cc.guyimaple.project.babata.bootstrap.task.TaskApplication.class, 0)) {
            port = fresh.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
            assertTrue(api(owner, "invocations/lost", null, 200).contains("UNKNOWN_EFFECT"));
            assertTrue(api(owner, "invocations", uncertain, 200).contains("UNKNOWN_EFFECT"));
        } finally {
            port = original;
        }
        assertEquals(before + 2, servers.calls.get());
    }

    /** 从自然语言提案运行资源步骤，撤权后排队任务不能使用新授权。 */
    @Test
    void m3Task() throws Exception {
        var owner = jwt("m3-task", ISSUER, AUD, Instant.now().plusSeconds(600), signingKey);
        publishTaskAgent(owner, "主助手");
        var chat = bindBabata(owner);
        directResource(owner, "/state", "weather", "GET", "{}");
        var c = resourceCandidate(owner, "weather");
        publishCapability(owner, c, 0, 3);
        int before = servers.reads.get();
        var task = confirmTurn(owner, chat, "资源查询");
        assertTrue(worker.poll());
        var history = gatewayJson.readTree(api(owner, "tasks/" + task + "/runs", null, 200));
        assertEquals("SUCCEEDED", history.at("/0/state").asString(), history.toString());
        assertEquals(before + 1, servers.reads.get());
        // 同一资源也可作为工作流 CALL 节点，复用发布额度和网关回执。
        String graph = """
                {"schemaVersion":1,"entry":"a","policy":{"tokenBudget":4096,"maxCalls":1},
                 "nodes":[{"id":"a","type":"CALL","ref":"%s","input":{}}],"edges":[]}
                """.formatted(c.get("ref").asString());
        var action = "执行已选流程 " + gatewayJson.writeValueAsString(Map.of("action","plan","objective","查询资源",
                "plan", gatewayJson.readTree(graph), "input", Map.of()));
        confirmTurn(owner, chat, action);
        String run = gatewayJson.readTree(api(owner, lastProposal(owner, chat), null, 200)).get("runId").asString();
        assertTrue(graphs.advance());
        assertTrue(worker.poll());
        assertTrue(graphs.advance());
        assertEquals("SUCCEEDED", gatewayJson.readTree(api(owner, "runs/" + run, null, 200)).get("state").asString());
        assertEquals(before + 2, servers.reads.get());
        var stale = confirmTurn(owner, chat, "资源查询");
        publishCapability(owner, c, 1, 0);
        publishCapability(owner, c, 2, 2);
        assertTrue(worker.poll());
        assertFalse(api(owner, "tasks/" + stale + "/runs", null, 200).contains("SUCCEEDED"));
        assertEquals(before + 2, servers.reads.get());
    }

    /** 独立会话进程经已认证的 SDK 申请高风险读取，模型无法自行确认。 */
    @Test
    void m3RemoteToolApproval() throws Exception {
        var token = jwt("m3-remote", ISSUER, AUD, Instant.now().plusSeconds(600), signingKey);
        long id = directResource(token, "/other", "remote", "GET", "{}", "READ", "HIGH");
        publishCapability(token, resourceCandidate(token, "remote"), 0, 2);
        api(token, "delegations/resource-tool", "{\"action\":\"search\"}", 404);
        int before = servers.reads.get();
        try (var app = standalone(cc.guyimaple.project.babata.bootstrap.conversation.ConversationApplication.class, port)) {
            long owner = directOwner("m3-remote", token);
            var tools = new java.util.ArrayList<org.springframework.ai.tool.ToolCallback>();
            app.publishEvent(new cc.guyimaple.project.agent.config.InteractiveTools(owner, () -> true, tools));
            var search = tools.stream().filter(t -> "capability_search".equals(t.getToolDefinition().name())).findFirst().orElseThrow();
            var invoke = tools.stream().filter(t -> "capability_invoke".equals(t.getToolDefinition().name())).findFirst().orElseThrow();
            var candidate = gatewayJson.readTree(search.call("{}")).get(0);
            String input = resourceRequest(id, "remote", candidate.get("invocationId").asString(), "{}");
            var waiting = gatewayJson.readTree(invoke.call(input));
            assertEquals("WAITING_USER", waiting.path("status").asString(), waiting.toString());
            assertFalse(waiting.has("digest"));
            assertEquals(before, servers.reads.get());
            var call = api(token, CALLS + "/" + waiting.get("callId").asString(), null, 200);
            assertTrue(approveCapability(token, call, 200).contains("SUCCEEDED"));
            assertEquals(18, gatewayJson.readTree(invoke.call(input)).at("/output/celsius").asInt());
            assertEquals(before + 1, servers.reads.get());
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    /** 跨 HTTP 请求取消正在等待的读取，已发生的调用不退还额度或重新投递。 */
    @Test
    void m3Cancel() throws Exception {
        var owner = jwt("m3-cancel", ISSUER, AUD, Instant.now().plusSeconds(600), signingKey);
        long id = directResource(owner, "/cancel", "delay", "GET", "{}");
        publishCapability(owner, resourceCandidate(owner, "delay"), 0, 1);
        var request = resourceRequest(id, "delay", "cancel-once", "{}");
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var call = pool.submit(() -> api(owner, "invocations", request, 200));
            assertTrue(servers.cancelledRead.await(4, java.util.concurrent.TimeUnit.SECONDS));
            var pending = gatewayJson.readTree(api(owner, "invocations/cancel-once", null, 200));
            api(owner, CALLS + "/" + pending.get("callId").asString() + "/cancel", "{}", 200);
            assertEquals("CANCELLED", gatewayJson.readTree(call.get()).get("status").asString());
            assertTrue(api(owner, "invocations", request, 200).contains("CANCELLED"));
            assertEquals(0, gatewayJson.readTree(api(owner, PUBLICATIONS, null, 200)).at("/0/remaining").asInt());
        }
    }
}
