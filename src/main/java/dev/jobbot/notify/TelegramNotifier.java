package dev.jobbot.notify;

import dev.jobbot.config.TelegramProperties;
import com.fasterxml.jackson.databind.JsonNode;
import dev.jobbot.storage.Stage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

@Component
public class TelegramNotifier {

    private static final Logger log = LoggerFactory.getLogger(TelegramNotifier.class);

    private final TelegramProperties props;
    private final RestClient client;

    @Autowired
    public TelegramNotifier(TelegramProperties props) {
        this(props, "https://api.telegram.org");
    }

    /** For tests: another API address. */
    public TelegramNotifier(TelegramProperties props, String baseUrl) {
        this.props = props;
        this.client = RestClient.create(baseUrl);
    }

    /** Without a token it just prints to the console. */
    public void send(String text) {
        send(text, null);
    }

    /** A message with the status buttons of a vacancy (when jobId is given). Without a token it prints to the console. */
    public void send(String text, Long jobId) {
        if (!props.configured()) {
            log.info("[console] {}", text);
            return;
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("chat_id", props.chatId());
        body.put("text", text);
        if (jobId != null) {
            body.put("reply_markup", keyboard(jobId, null));
        }
        client.post().uri("/bot{token}/sendMessage", props.token()).body(body).retrieve().toBodilessEntity();
    }

    /** The inline keyboard under a vacancy; the current stage is marked with a check. Pressing it again clears it. */
    public static Map<String, Object> keyboard(long jobId, Stage current) {
        List<List<Map<String, String>>> rows = new ArrayList<>();
        Stage[][] layout = {{Stage.APPLIED, Stage.SKIPPED}, {Stage.INTERVIEW, Stage.REFUSED, Stage.OFFER}};
        for (Stage[] line : layout) {
            List<Map<String, String>> row = new ArrayList<>();
            for (Stage s : line) {
                row.add(Map.of("text", (s == current ? "● " : "") + s.label(), "callback_data", "st:" + jobId + ":" + s.code()));
            }
            rows.add(row);
        }
        return Map.of("inline_keyboard", rows);
    }

    /** New events for the bot (button presses and commands); {@code offset} confirms the earlier ones. */
    public JsonNode updates(long offset) {
        return client.get()
                .uri(uri -> uri.path("/bot{token}/getUpdates")
                        .queryParam("offset", offset)
                        .queryParam("limit", 100)
                        .queryParam("allowed_updates", "[\"callback_query\",\"message\"]")
                        .build(props.token()))
                .retrieve()
                .body(JsonNode.class);
    }

    public void answerCallback(String callbackId, String text) {
        client.post().uri("/bot{token}/answerCallbackQuery", props.token())
                .body(Map.of("callback_query_id", callbackId, "text", text)).retrieve().toBodilessEntity();
    }

    public void editButtons(String chatId, long messageId, long jobId, Stage current) {
        client.post().uri("/bot{token}/editMessageReplyMarkup", props.token())
                .body(Map.of("chat_id", chatId, "message_id", messageId, "reply_markup", keyboard(jobId, current)))
                .retrieve().toBodilessEntity();
    }

    /** Without a token it saves the file to ./out. */
    public void sendDocument(String filename, byte[] content, String caption) throws java.io.IOException {
        if (!props.configured()) {
            Path dir = Path.of("out");
            Files.createDirectories(dir);
            Files.write(dir.resolve(filename), content);
            log.info("[console] CV saved: out/{}", filename);
            return;
        }
        MultiValueMap<String, Object> form = new LinkedMultiValueMap<>();
        form.add("chat_id", props.chatId());
        form.add("caption", caption);
        form.add("document", new ByteArrayResource(content) {
            @Override
            public String getFilename() {
                return filename;
            }
        });
        client.post()
                .uri("/bot{token}/sendDocument", props.token())
                .body(form)
                .retrieve()
                .toBodilessEntity();
    }
}
