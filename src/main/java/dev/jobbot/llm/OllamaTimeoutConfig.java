package dev.jobbot.llm;

import dev.jobbot.config.JobsProperties;
import java.time.Duration;
import org.springframework.boot.web.client.ClientHttpRequestFactories;
import org.springframework.boot.web.client.ClientHttpRequestFactorySettings;
import org.springframework.boot.web.client.RestClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** A local model answers slowly, so the read timeout is increased. */
@Configuration
public class OllamaTimeoutConfig {

    @Bean
    RestClientCustomizer ollamaTimeout(JobsProperties props) {
        return builder -> builder.requestFactory(ClientHttpRequestFactories.get(
                ClientHttpRequestFactorySettings.DEFAULTS
                        .withConnectTimeout(Duration.ofSeconds(10))
                        .withReadTimeout(Duration.ofMinutes(props.llmTimeoutMinutes()))));
    }
}
