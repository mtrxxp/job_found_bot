package dev.jobbot.notify;

import com.fasterxml.jackson.databind.JsonNode;
import dev.jobbot.config.TelegramProperties;
import dev.jobbot.stats.JobStats;
import dev.jobbot.storage.JobEntity;
import dev.jobbot.storage.JobRepository;
import dev.jobbot.storage.Stage;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Reads what the user does in Telegram: the status buttons under a vacancy and the /stats command. The bot makes only
 * outgoing requests (no webhook), so it polls while it runs; Telegram keeps unread events for 24 hours, which covers the
 * hours the machine is off.
 */
@Component
@Profile("!compare & !cvdemo & !mailcheck")
public class TelegramUpdates {

    private static final Logger log = LoggerFactory.getLogger(TelegramUpdates.class);

    private static final String HELP = """
            Команды:
            /stats — статистика по вакансиям и откликам
            Под каждой вакансией кнопки: Откликнулся, Пропустил, Собеседование, Отказали, Оффер.
            Повторное нажатие на выбранную кнопку снимает отметку.""";

    private final TelegramNotifier notifier;
    private final TelegramProperties props;
    private final JobRepository repository;
    private long offset = 0;

    public TelegramUpdates(TelegramNotifier notifier, TelegramProperties props, JobRepository repository) {
        this.notifier = notifier;
        this.props = props;
        this.repository = repository;
    }

    @Scheduled(initialDelayString = "${telegram.poll-initial-ms:10000}", fixedDelayString = "${telegram.poll-ms:30000}")
    public void poll() {
        if (!props.configured()) {
            return;
        }
        try {
            for (int round = 0; round < 10; round++) {
                JsonNode result = notifier.updates(offset).path("result");
                if (!result.isArray() || result.isEmpty()) {
                    return;
                }
                for (JsonNode update : result) {
                    offset = Math.max(offset, update.path("update_id").asLong() + 1);
                    try {
                        handle(update);
                    } catch (RuntimeException e) {
                        log.warn("Could not handle a Telegram update: {}", e.toString());
                    }
                }
            }
        } catch (RuntimeException e) {
            log.warn("Telegram polling failed: {}", e.toString());
        }
    }

    void handle(JsonNode update) {
        JsonNode callback = update.path("callback_query");
        if (!callback.isMissingNode()) {
            onButton(callback);
            return;
        }
        JsonNode message = update.path("message");
        if (!message.isMissingNode() && isOurChat(message.path("chat").path("id").asText())) {
            String text = message.path("text").asText("").strip();
            String command = text.split("[\\s@]", 2)[0].toLowerCase();
            if (command.equals("/stats")) {
                notifier.send(JobStats.render(repository.statsRows(), Instant.now()));
            } else if (command.equals("/start") || command.equals("/help")) {
                notifier.send(HELP);
            }
        }
    }

    private void onButton(JsonNode callback) {
        JsonNode message = callback.path("message");
        String chatId = message.path("chat").path("id").asText();
        if (!isOurChat(chatId)) {
            return; // only the owner's chat can change anything
        }
        String[] parts = callback.path("data").asText("").split(":");
        if (parts.length != 3 || !parts[0].equals("st")) {
            return;
        }
        Stage pressed = Stage.byCode(parts[2]).orElse(null);
        long jobId = Long.parseLong(parts[1]);
        JobEntity job = pressed == null ? null : repository.findById(jobId).orElse(null);
        if (job == null) {
            return;
        }
        // pressing the chosen button again clears it (a misclick)
        Stage now = job.getStage() == pressed ? null : pressed;
        job.setStage(now);
        repository.save(job);
        String id = callback.path("id").asText();
        try {
            notifier.answerCallback(id, now == null ? "Отметка снята" : "Сохранено: " + now.label());
        } catch (RuntimeException e) {
            log.debug("The button press was answered too late: {}", e.toString());
        }
        notifier.editButtons(chatId, message.path("message_id").asLong(), jobId, now);
    }

    private boolean isOurChat(String chatId) {
        return props.chatId() != null && props.chatId().equals(chatId);
    }
}
