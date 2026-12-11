package org.myloganalyzer;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "mla.collector.enabled", havingValue = "true")
class CollectorConfiguration {
    @Bean
    JdbcTemplate logDatabase(@Value("${mla.collector.jdbc-url}") String url,
                             @Value("${mla.collector.db-password}") String password) {
        DriverManagerDataSource source = new DriverManagerDataSource(url, "mla_app", password);
        source.setDriverClassName("org.postgresql.Driver");
        return new JdbcTemplate(source);
    }

}
