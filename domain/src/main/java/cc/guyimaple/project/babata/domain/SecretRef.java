package cc.guyimaple.project.babata.domain;

/** Opaque alias within the authenticated owner's secret namespace. */
public record SecretRef(String alias) {
    public SecretRef {
        if (alias == null || !alias.matches("[A-Z][A-Z0-9_]{0,62}")) {
            throw new IllegalArgumentException("Invalid secret alias");
        }
    }
}
