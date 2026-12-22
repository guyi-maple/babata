package cc.guyimaple.project.babata.security;

import cc.guyimaple.project.babata.domain.SecretRef;
import cc.guyimaple.project.babata.domain.SecretResolver;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

final class EnvironmentSecretResolver implements SecretResolver {
    private final Supplier<UUID> owner;
    private final Function<String, String> lookup;

    EnvironmentSecretResolver(Supplier<UUID> owner, Function<String, String> lookup) {
        this.owner = owner;
        this.lookup = lookup;
    }

    @Override
    public String resolve(SecretRef reference) {
        String namespace = owner.get().toString().replace("-", "").toUpperCase(Locale.ROOT);
        String secret = lookup.apply("BABATA_SECRET_" + namespace + "_" + reference.alias());
        if (secret == null || secret.isBlank()) throw new IllegalStateException("Secret unavailable");
        return secret;
    }
}
