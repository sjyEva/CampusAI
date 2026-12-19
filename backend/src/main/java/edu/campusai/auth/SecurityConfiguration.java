package edu.campusai.auth;

import java.io.IOException;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.campusai.web.ApiExceptionHandler;
import edu.campusai.web.ApiResult;
import jakarta.servlet.FilterChain;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
@EnableConfigurationProperties(AuthRateLimiter.Settings.class)
public class SecurityConfiguration {
    @Bean
    AuthRateLimiter registrationRateLimiter(AuthRateLimiter.Settings settings) {
        return new AuthRateLimiter(settings.registration());
    }

    @Bean
    AuthRateLimiter loginRateLimiter(AuthRateLimiter.Settings settings) {
        return new AuthRateLimiter(settings.login());
    }

    @Bean
    AuthRateLimiter passwordChangeRateLimiter(AuthRateLimiter.Settings settings) {
        return new AuthRateLimiter(settings.login());
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    AuthenticationManager authenticationManager(Accounts accounts, PasswordEncoder encoder) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(accounts);
        provider.setPasswordEncoder(encoder);
        return new ProviderManager(provider);
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, SessionTokens tokens, ObjectMapper json) throws Exception {
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(request -> request
                        .dispatcherTypeMatchers(DispatcherType.ASYNC).permitAll()
                        .requestMatchers(HttpMethod.POST, "/login", "/register").permitAll()
                        .requestMatchers(HttpMethod.GET, "/captchaImage").permitAll()
                        .requestMatchers(HttpMethod.GET, "/readyz").permitAll()
                        .requestMatchers(HttpMethod.GET, "/rag-demo.html", "/rag-demo.css", "/rag-demo.js", "/rag-stream.js").permitAll()
                        .requestMatchers("/getRouters").hasAnyRole("admin", "teacher")
                        .requestMatchers("/campusai/admin/**").hasRole("admin")
                        .requestMatchers("/campusai/courses", "/campusai/courses/**")
                            .hasAnyRole("admin", "teacher", "student")
                        .requestMatchers("/error").permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, error) ->
                                writeError(request, response, json, 401, "请先登录"))
                        .accessDeniedHandler((request, response, error) ->
                                writeError(request, response, json, 403, "没有访问权限")))
                .addFilterBefore(new BearerTokenFilter(tokens), UsernamePasswordAuthenticationFilter.class)
                .build();
    }

    private static void writeError(HttpServletRequest request, HttpServletResponse response, ObjectMapper json, int code, String message)
            throws IOException {
        if (ApiExceptionHandler.isMaterialMetadataRequest(request)) {
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
            response.setStatus(code);
            return;
        }
        // The RuoYi clients read application errors from the JSON code field.
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        json.writeValue(response.getOutputStream(), ApiResult.error(code, message));
    }

    private static final class BearerTokenFilter extends OncePerRequestFilter {
        private final SessionTokens tokens;

        private BearerTokenFilter(SessionTokens tokens) {
            this.tokens = tokens;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            Authentication authentication = tokens.authenticate(request.getHeader(HttpHeaders.AUTHORIZATION));
            if (authentication != null) {
                var context = SecurityContextHolder.createEmptyContext();
                context.setAuthentication(authentication);
                SecurityContextHolder.setContext(context);
            }
            chain.doFilter(request, response);
        }
    }
}
