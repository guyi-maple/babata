package cc.guyimaple.project.babata.service.impl.orchestration;

import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.NoSuchElementException;

/** 仅允许部署时指定的账户使用受信任进程，外部请求不携带登录令牌。 */
@Service
@RequiredArgsConstructor
final class FlowGramWorker {
    private final ObjectMapper json;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    @Value("${babata.flowgram.url:}")
    private String url;
    @Value("${babata.flowgram.token:}")
    private String token;
    @Value("${babata.flowgram.owner:}")
    private String owner;

    boolean enabled(long id) {
        return !url.isBlank() && token.length() >= 32 && java.util.Arrays.stream(owner.split(","))
                .map(String::trim).anyMatch(Long.toString(id)::equals);
    }

    Map<String, Object> request(long id, String path, Map<String, Object> data) {
        if (!enabled(id)) throw new AccessDeniedException("FlowGram disabled");
        var builder = HttpRequest.newBuilder(URI.create(url + path)).timeout(Duration.ofSeconds(15))
                .header("Authorization", "Bearer " + token).header("X-Babata-Owner", Long.toString(id));
        if (data != null) {
            builder.header("Content-Type", "application/json").POST(
                    HttpRequest.BodyPublishers.ofString(json.writeValueAsString(data)));
        }
        try {
            // 不把运行时的异常正文转交浏览器。
            var response = client.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream());
            try (var stream = response.body()) {
                return switch (response.statusCode()) {
                    case 200 -> {
                        var bytes = stream.readNBytes(8_388_609);
                        if (bytes.length > 8_388_608) throw new IOException();
                        yield json.readValue(bytes, new TypeReference<Map<String, Object>>() {});
                    }
                    case 400, 413 -> throw new IllegalArgumentException();
                    case 404 -> throw new NoSuchElementException();
                    case 429 -> throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
                    default -> throw new ResponseStatusException(HttpStatus.BAD_GATEWAY);
                };
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        } catch (IOException | JacksonException failure) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY);
        }
    }
}
