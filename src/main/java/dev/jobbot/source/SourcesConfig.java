package dev.jobbot.source;

import dev.jobbot.config.JobsProperties;
import java.util.ArrayList;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class SourcesConfig {

    @Bean
    public List<JobSource> jobSources(JobsProperties props) {
        List<JobSource> sources = new ArrayList<>();
        for (JobsProperties.RssSource s : props.rssSources()) {
            sources.add(s.name().toLowerCase().contains("nofluff")
                    ? new NoFluffRssSource(s.name(), s.url())
                    : new RssJobSource(s.name(), s.url()));
        }
        if (!props.justjoin().isEmpty()) {
            sources.add(new JustJoinSource(props.justjoin()));
        }
        if (props.jooble() != null && props.jooble().configured()) {
            sources.add(new JoobleSource(props.jooble()));
        }
        if (props.email() != null && props.email().configured()) {
            sources.add(new EmailAlertSource(props.email()));
        }
        return sources;
    }
}
