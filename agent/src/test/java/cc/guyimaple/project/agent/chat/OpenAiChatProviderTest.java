package cc.guyimaple.project.agent.chat;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.ai.session.advisor.SessionAdvisors;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

class OpenAiChatProviderTest {
    @Test
    void remembersOnlyMessagesFromTheSameConversation() throws Exception {
        var requests = new CopyOnWriteArrayList<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat/completions", exchange -> {
            try (exchange) {
                requests.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                byte[] body = """
                        {"id":"test","object":"chat.completion","created":1,"model":"test",
                         "choices":[{"index":0,"message":{"role":"assistant","content":"answer-one"},"finish_reason":"stop"}]}
                        """.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        try {
            var provider = new OpenAiChatProvider("test", "http://127.0.0.1:" + server.getAddress().getPort(), "mock", "test");
            ask(provider, "a", "question-one");
            ask(provider, "a", "question-two");
            ask(provider, "b", "question-three");
            assertThat(requests.get(1)).containsSubsequence("question-one", "answer-one", "question-two");
            assertThat(requests.get(2)).contains("question-three").doesNotContain("question-one", "answer-one", "question-two");
        } finally {
            server.stop(0);
        }
    }

    private void ask(ChatProvider provider, String conversationId, String text) {
        provider.get().prompt().advisors(SessionAdvisors.session(conversationId))
                .user(text).call().content();
    }
}
