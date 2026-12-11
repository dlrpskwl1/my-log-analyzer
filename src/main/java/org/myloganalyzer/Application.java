package org.myloganalyzer;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.servlet.support.SpringBootServletInitializer;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class Application extends SpringBootServletInitializer {
    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }

    @Override
    protected SpringApplicationBuilder configure(SpringApplicationBuilder builder) {
        return builder.sources(Application.class);
    }

    @Bean
    SecurityFilterChain security(HttpSecurity http, Environment environment) throws Exception {
        boolean collector = environment.getProperty("mla.collector.enabled", Boolean.class, false);
        if (collector) {
            http.csrf(csrf -> csrf.ignoringRequestMatchers("/api/v1/ingest/**"));
        }
        return http.authorizeHttpRequests(requests -> {
            if (collector) {
                requests.requestMatchers("/collector/**").permitAll();
                requests.requestMatchers(org.springframework.http.HttpMethod.POST, "/api/v1/ingest/**").permitAll();
            }
            if (environment.acceptsProfiles(Profiles.of("demo & !postgresql"))) {
                requests.requestMatchers("/", "/console/**", "/ops/**", "/data-mode", "/css/**", "/js/**", "/icons/**", "/vendor/**", "/healthz").permitAll();
                requests.dispatcherTypeMatchers(jakarta.servlet.DispatcherType.ERROR).permitAll();
            }
            requests.anyRequest().denyAll();
        }).build();
    }
}
