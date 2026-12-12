package com.github.retro_game.retro_game.config;

import com.github.retro_game.retro_game.security.CspHeaderWriter;
import com.github.retro_game.retro_game.security.CustomUser;
import com.github.retro_game.retro_game.service.UserService;
import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.access.PermissionEvaluator;
import org.springframework.security.access.expression.method.DefaultMethodSecurityExpressionHandler;
import org.springframework.security.access.expression.method.MethodSecurityExpressionHandler;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.HeadersConfigurer;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {
  @Bean
  public SecurityFilterChain securityFilterChain(HttpSecurity http,
                                                 @Value("${retro-game.enable-join-captcha}") boolean enableJoinCaptcha,
                                                 AuthenticationSuccessHandler authenticationSuccessHandler,
                                                 UserService userService) throws Exception {
    // Only a signed-in user can be on vacation, anyone else is sent to the login page.
    AuthorizationManager<RequestAuthorizationContext> notOnVacation = (authentication, context) ->
        new AuthorizationDecision(
            authentication.get().getPrincipal() instanceof CustomUser && !userService.isOnVacation());

    // @formatter:off
    http
        .authorizeHttpRequests(requests -> requests
            // The rules below apply to every dispatch, and the error page has to be reachable without signing in.
            .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
            // Public
            .requestMatchers(
                "/",
                "/combat-report",
                "/espionage-report",
                "/join",
                "/reset-password",
                "/change-password",
                "/static/**").permitAll()
            // Admin
            .requestMatchers("/admin/**").hasRole("ADMIN")
            // Vacation mode
            .requestMatchers(HttpMethod.POST, "/body-settings/abandon").access(notOnVacation)
            .requestMatchers(HttpMethod.POST, "/buildings/*").access(notOnVacation)
            .requestMatchers(HttpMethod.POST, "/flights/*").access(notOnVacation)
            .requestMatchers(HttpMethod.POST, "/jump-gate/jump").access(notOnVacation)
            .requestMatchers(HttpMethod.POST, "/party/*").access(notOnVacation)
            .requestMatchers(HttpMethod.GET, "/phalanx").access(notOnVacation)
            .requestMatchers(HttpMethod.POST, "/shipyard/build").access(notOnVacation)
            .requestMatchers(HttpMethod.POST, "/technologies/*").access(notOnVacation)
            // Other
            .anyRequest().authenticated())
        .csrf(csrf -> csrf
            .ignoringRequestMatchers(
                "/flights/send-probes",
                "/messages/private/delete",
                "/messages/private/delete-all",
                "/reports/combat/delete",
                "/reports/combat/delete-all",
                "/reports/espionage/delete",
                "/reports/espionage/delete-all",
                "/reports/harvest/delete",
                "/reports/harvest/delete-all",
                "/reports/transport/delete",
                "/reports/transport/delete-all",
                "/reports/other/delete",
                "/reports/other/delete-all"))
        .formLogin(formLogin -> formLogin
            .loginPage("/")
            .usernameParameter("email")
            .successHandler(authenticationSuccessHandler))
        .headers(headers -> headers
            .addHeaderWriter(new CspHeaderWriter(enableJoinCaptcha))
            .frameOptions(HeadersConfigurer.FrameOptionsConfig::deny)
            .referrerPolicy(referrerPolicy -> referrerPolicy
                .policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER)));
    // @formatter:on
    return http.build();
  }

  // @EnableMethodSecurity does not pick up a PermissionEvaluator bean by itself, hasPermission() needs this handler.
  @Bean
  public static MethodSecurityExpressionHandler methodSecurityExpressionHandler(
      PermissionEvaluator permissionEvaluator) {
    var handler = new DefaultMethodSecurityExpressionHandler();
    handler.setPermissionEvaluator(permissionEvaluator);
    return handler;
  }

  @Bean
  public static PasswordEncoder passwordEncoder() {
    return new BCryptPasswordEncoder();
  }
}
