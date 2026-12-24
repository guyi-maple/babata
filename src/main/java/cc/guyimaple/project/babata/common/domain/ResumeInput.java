package cc.guyimaple.project.babata.common.domain;

import java.util.Objects;

/** 封装向暂停的运行提交的恢复参数。 */
public record ResumeInput(String payload) {
    public ResumeInput {
        Objects.requireNonNull(payload, "payload");
    }
}
