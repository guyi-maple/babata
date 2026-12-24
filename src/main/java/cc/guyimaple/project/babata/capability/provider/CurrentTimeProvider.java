package cc.guyimaple.project.babata.capability.provider;

import cc.guyimaple.project.babata.capability.domain.dto.CapabilityDescriptor;
import lombok.RequiredArgsConstructor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/** 按指定时区计算同一时刻的当地时间和时间戳。 */
@RequiredArgsConstructor
public final class CurrentTimeProvider implements CapabilityProvider {
    private final Clock clock;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final CapabilityDescriptor TIME = new CapabilityDescriptor("current.time", 1,
            "查询当前日期、时间和星期。timezone 使用 IANA 时区，例如 Asia/Shanghai，默认使用服务器时区。",
            JSON.readTree("""
            {"type":"object","additionalProperties":false,"properties":{
              "timezone":{"type":"string","minLength":1,"maxLength":80}}}
            """), JSON.readTree("""
            {"type":"object","required":["timezone","dateTime","dayOfWeek","epochMillis"],"properties":{
              "timezone":{"type":"string"},"dateTime":{"type":"string"},"dayOfWeek":{"type":"string"},
              "epochMillis":{"type":"integer"}}}
            """));

    /** 提供时间工具的时区参数与输出字段。 */
    @Override
    public CapabilityDescriptor descriptor() {
        return TIME;
    }

    /** 读取一次时钟并按目标时区规则计算实际偏移。 */
    @Override
    public JsonNode invoke(JsonNode input) {
        try {
            var zone = input.has("timezone") ? ZoneId.of(input.get("timezone").asString()) : ZoneId.systemDefault();
            var now = clock.instant().atZone(zone);
            return JSON.createObjectNode().put("timezone", zone.getId())
                    .put("dateTime", now.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
                    .put("dayOfWeek", now.getDayOfWeek().name()).put("epochMillis", now.toInstant().toEpochMilli());
        } catch (DateTimeException invalid) {
            throw new IllegalArgumentException("Invalid time zone");
        }
    }
}
