package cc.guyimaple.project.babata.task.service.impl;

import cc.guyimaple.project.babata.device.domain.entity.RecruitmentItemEntity;
import java.util.List;
import java.util.Map;

/** P3 recruitment.invalid / demo 的离线合成页面数据，保留跨页重复并补充重庆样本。 */
final class MockRecruitment {
    private MockRecruitment() {}

    private static final Map<String,List<Map<String,String>>> PAGES = load();

    private static Map<String,List<Map<String,String>>> load() {
        // 与隔离浏览器共用 P3 页面快照，只接受随程序发布的合成记录。
        try (var input = MockRecruitment.class.getResourceAsStream("/recruitment-demo.json")) {
            return tools.jackson.databind.json.JsonMapper.builder().build().readValue(input,
                    new tools.jackson.core.type.TypeReference<>() {});
        } catch (java.io.IOException failure) {
            throw new IllegalStateException(failure);
        }
    }

    static List<Map<String,String>> jobs() {
        return java.util.stream.Stream.concat(PAGES.get("/jobs").stream(), PAGES.get("/page2").stream()).toList();
    }

    static String send(RecruitmentItemEntity item) {
        return "mock-demo-" + item.getKind() + "-" + item.getExternalId();
    }
}
