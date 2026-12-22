package cc.guyimaple.project.babata.capability;

import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.*;

/** 用可控时钟和本地搜索页面验证内置工具，无需访问公网。 */
class BuiltinToolsTest {
    @Test
    void appliesDaylightSavingAndKeepsInstant() {
        var clock = Clock.fixed(Instant.parse("2026-07-01T00:00:00Z"), ZoneOffset.UTC);
        var time = new CurrentTimeProvider(clock);
        var input = JsonMapper.builder().build().createObjectNode().put("timezone", "America/New_York");
        var output = time.invoke(input);
        assertEquals("2026-06-30T20:00:00-04:00", output.get("dateTime").asString());
        assertEquals(clock.millis(), output.get("epochMillis").asLong());
        assertEquals("TUESDAY", output.get("dayOfWeek").asString());
    }

    @Test
    void extractsPlainTextAndSkipsDuplicatesAndUnsafeLinks() {
        var page = Jsoup.parse("""
                <ul>
                  <li class="b_algo"><h2><a href="javascript:void(0)">无效链接</a></h2></li>
                  <li class="b_algo"><h2><a href="https://example.org/a">网页 A</a></h2><p>中文<b>摘要</b></p></li>
                  <li class="b_algo"><h2><a href="https://example.org/a">重复</a></h2></li>
                  <li class="b_algo"><h2><a href="https://example.org/b">网页 B</a></h2></li>
                </ul>
                """);
        var results = WebSearchProvider.results(page, 5).get("results");
        assertEquals(2, results.size());
        assertEquals("中文摘要", results.get(0).get("snippet").asString());
        assertEquals("https://example.org/a", results.get(0).get("url").asString());
        assertEquals("网页 B", results.get(1).get("title").asString());
        assertEquals(1, WebSearchProvider.results(page, 1).get("results").size());
    }

    @Test
    void distinguishesEmptySearchFromUnexpectedPage() {
        assertTrue(WebSearchProvider.results(Jsoup.parse("<div class=b_no></div>"), 5).get("results").isEmpty());
        assertThrows(SearchUnavailable.class, () -> WebSearchProvider.results(Jsoup.parse("Service busy"), 5));
    }
}
