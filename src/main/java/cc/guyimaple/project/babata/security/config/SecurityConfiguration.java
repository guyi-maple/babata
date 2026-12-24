package cc.guyimaple.project.babata.security.config;

import cc.guyimaple.project.babata.security.domain.SecretResolver;
import cc.guyimaple.project.babata.security.domain.repository.AccountRepository;
import cc.guyimaple.project.babata.security.service.impl.OwnerContextImpl;
import cc.guyimaple.project.babata.security.service.OwnerContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Instant;

/** 配置无状态认证、令牌校验及账户上下文。 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfiguration {
    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http, AuthenticationEntryPoint unauthorized,
                                    AccessDeniedHandler forbidden) throws Exception {
        return http.sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a
                        // 设备以短期票据或独立凭据认证，不能复用账户令牌。
                        .requestMatchers("/api/v1/device-link", "/api/v1/device-refresh", "/api/v1/device-ws").permitAll()
                        .requestMatchers("/api/v1/**").authenticated().anyRequest().denyAll())
                // 无状态接口仅通过授权头认证，限制免校验路径。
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
    OwnerContext ownerContext(AccountRepository accounts, PlatformTransactionManager manager) {
        return new OwnerContextImpl(accounts, manager);
    }

    @Bean
    SecretResolver secretResolver(OwnerContext owner) {
        return new EnvironmentSecretResolver(owner::currentId, System::getenv);
    }

}
