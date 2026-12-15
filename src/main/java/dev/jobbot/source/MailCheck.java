package dev.jobbot.source;

import dev.jobbot.config.JobsProperties;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Profile mailcheck: shows which e-mails the bot sees and what it parses from them. Sends and stores nothing. */
@Component
@Profile("mailcheck")
public class MailCheck implements ApplicationRunner {

    private final JobsProperties props;

    public MailCheck(JobsProperties props) {
        this.props = props;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        if (props.email() == null || !props.email().configured()) {
            System.out.println("Mail is not configured: set IMAP_USER and IMAP_PASSWORD in .env");
        } else {
            System.out.println(new EmailAlertSource(props.email()).diagnose());
        }
        System.exit(0);
    }
}
