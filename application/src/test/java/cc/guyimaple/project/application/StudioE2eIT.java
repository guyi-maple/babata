package cc.guyimaple.project.application;

import cc.guyimaple.project.babata.task.domain.repository.TaskWaitRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 通过显式 Maven 测试选择启动真实登录、隔离数据库和浏览器，普通构建无需浏览器。 */
class StudioE2eIT {
    @Test
    @Timeout(600)
    void studio(@TempDir Path control) throws Exception {
        var root = Path.of("..").toAbsolutePath().normalize();
        var password = UUID.randomUUID().toString();
        var json = JsonMapper.builder().build();
        var realm = (tools.jackson.databind.node.ObjectNode) json.readTree(
                Files.readString(root.resolve("deploy/compose/babata-realm.json")).replace(":5173", ":15173"));
        var users = realm.putArray("users");
        for (var name : java.util.List.of("studio", "visitor")) {
            users.addObject().put("username", name).put("enabled", true).put("emailVerified", true)
                    .put("firstName", "Test").put("lastName", name).put("email", name + "@example.test")
                    .putArray("credentials").addObject().put("type", "password").put("value", password)
                    .put("temporary", false);
        }
        var image = System.getenv().getOrDefault("STUDIO_KEYCLOAK_IMAGE", "quay.io/keycloak/keycloak:26.4.7");
        try (var audio = new GenericContainer<>("minio/minio:RELEASE.2025-04-22T22-12-26Z")
                     .withCommand("server","/data").withExposedPorts(9000);
             var db = new PostgreSQLContainer("postgres:17");
             var auth = new GenericContainer<>(image).withExposedPorts(8080)
                     .withEnv("JAVA_OPTS_KC_HEAP", "-Xms64m -Xmx320m")
                     .withEnv("JAVA_OPTS_APPEND", "-XX:ActiveProcessorCount=2 -XX:TieredStopAtLevel=1")
                     .withCopyToContainer(Transferable.of(json.writeValueAsBytes(realm)), "/opt/keycloak/data/import/babata-realm.json")
                     .withCommand("start-dev", "--import-realm")
                     .waitingFor(Wait.forHttp("/realms/babata/.well-known/openid-configuration")
                             .withStartupTimeout(Duration.ofSeconds(220)))) {
            audio.start();
            var endpoint = "http://"+audio.getHost()+":"+audio.getMappedPort(9000);
            try (var client = io.minio.MinioClient.builder().endpoint(endpoint).credentials("minioadmin","minioadmin").build()) {
                client.makeBucket(io.minio.MakeBucketArgs.builder().bucket("babata").build());
            }
            db.start();
            auth.start();
            var issuer = "http://127.0.0.1:" + auth.getMappedPort(8080) + "/realms/babata";
            // 子进程不能直接继承 Surefire 的控制管道，单独收集浏览器输出。
            var report = control.resolve("playwright.log");
            var browser = new ProcessBuilder("node_modules/.bin/playwright", "test", "--workers=1")
                    .directory(root.resolve("web-studio").toFile()).redirectErrorStream(true).redirectOutput(report.toFile());
            browser.environment().put("STUDIO_TEST_PASSWORD", password);
            browser.environment().put("STUDIO_ISSUER", issuer);
            browser.environment().put("STUDIO_CONTROL", control.toString());
            var app = start(db, issuer, endpoint);
            Process process = null;
            try {
                process = browser.start();
                // 只在测试进程的临时目录接受故障注入指令，生产服务没有控制端点。
                var restart = control.resolve("restart");
                var expire = control.resolve("expire");
                while (!process.waitFor(100, TimeUnit.MILLISECONDS)) {
                    if (Files.exists(restart)) {
                        app.close();
                        app = start(db, issuer, endpoint);
                        Files.delete(restart);
                    }
                    if (Files.exists(expire)) {
                        var waits = app.getBean(TaskWaitRepository.class);
                        var row = waits.findById(Long.parseLong(Files.readString(expire))).orElseThrow();
                        row.setExpiresAt(Instant.now().minusSeconds(1));
                        waits.saveAndFlush(row);
                        Files.delete(expire);
                    }
                }
                System.out.println(Files.readString(report));
                assertEquals(0, process.exitValue());
            } finally {
                if (process != null && process.isAlive()) process.destroy();
                app.close();
            }
        }
    }

    private ConfigurableApplicationContext start(PostgreSQLContainer db, String issuer, String endpoint) {
        return new SpringApplicationBuilder(Application.class, ConversationTestConfiguration.class)
                .run("--babata.audio.endpoint="+endpoint,"--babata.audio.access=minioadmin","--babata.audio.secret=minioadmin",
                        "--server.address=127.0.0.1", "--server.port=18089", "--babata.tasks.poll-ms=200",
                        "--spring.datasource.url=" + db.getJdbcUrl(), "--spring.datasource.username=" + db.getUsername(),
                        "--spring.datasource.password=" + db.getPassword(), "--babata.oidc.issuer=" + issuer,
                        "--babata.oidc.jwks=" + issuer + "/protocol/openid-connect/certs",
                        "--babata.models.encryption-key=" + ConversationTestConfiguration.KEY,
                        "--babata.models.allowed-base-urls=http://127.0.0.1:18999/v1");
    }
}
