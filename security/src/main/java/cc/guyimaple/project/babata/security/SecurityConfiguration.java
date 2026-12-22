package cc.guyimaple.project.babata.security;

import cc.guyimaple.project.babata.domain.SecretResolver;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;

@Configuration(proxyBeanMethods = false)
public class SecurityConfiguration {
    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http, AuthenticationEntryPoint unauthorized,
                                    AccessDeniedHandler forbidden) throws Exception {
        return http.sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a.requestMatchers("/api/v1/**").authenticated().anyRequest().denyAll())
                // Only this stateless API authenticates exclusively with an Authorization header.
                .csrf(csrf -> csrf.ignoringRequestMatchers("/api/v1/**"))
                .exceptionHandling(errors -> errors.authenticationEntryPoint(unauthorized).accessDeniedHandler(forbidden))
                .oauth2ResourceServer(o -> o.jwt(Customizer.withDefaults())
                        .authenticationEntryPoint(unauthorized).accessDeniedHandler(forbidden))
                .build();
    }

    @Bean
    JwtDecoder jwtDecoder(@Value("${babata.oidc.issuer}") String issuer,
                          @Value("${babata.oidc.jwks}") String jwks,
                          @Value("${babata.oidc.audience}") String audience) {
        var decoder = NimbusJwtDecoder.withJwkSetUri(jwks).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(issuer),
                new JwtClaimValidator<java.util.List<String>>("aud", aud -> aud != null && aud.contains(audience)),
                new JwtClaimValidator<String>("sub", sub -> sub != null && !sub.isBlank()),
                new JwtClaimValidator<java.time.Instant>("exp", exp -> exp != null && exp.isAfter(java.time.Instant.now()))));
        return decoder;
    }

    @Bean
    OwnerContext ownerContext(JdbcTemplate jdbc) {
        return new OwnerContext(jdbc);
    }

    @Bean
    SecretResolver secretResolver(OwnerContext owner) {
        return new EnvironmentSecretResolver(owner::currentId, System::getenv);
    }

    @Bean
    PolicyEngine policyEngine(JdbcTemplate jdbc, OwnerContext owner) {
        return new PolicyEngine(jdbc, owner);
    }
}
