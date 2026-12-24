package cc.guyimaple.project.babata.security.domain;

/** 在已认证账户的命名空间内引用密钥别名。 */
public record SecretRef(String alias) {
    public SecretRef {
        if (alias == null || !alias.matches("[A-Z][A-Z0-9_]{0,62}")) {
            throw new IllegalArgumentException("Invalid secret alias");
        }
    }
}
