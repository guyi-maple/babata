package cc.guyimaple.project.babata.common.domain;

import java.util.Objects;

/** 保存可加入下一轮提示的完整用户问题与助手回复。 */
public record ChatTurn(String user, String assistant) {
    public ChatTurn {
        Objects.requireNonNull(user);
        Objects.requireNonNull(assistant);
    }
}
