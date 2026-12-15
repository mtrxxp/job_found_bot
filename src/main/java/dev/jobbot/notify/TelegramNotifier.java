package dev.jobbot.notify;

import dev.jobbot.config.TelegramProperties;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

@Component
public class TelegramNotifier {

    private static final Logger log = LoggerFactory.getLogger(TelegramNotifier.class);

    private final TelegramProperties props;
    private final RestClient client = RestClient.create("https://api.telegram.org");

    public TelegramNotifier(TelegramProperties props) {
        this.props = props;
    }

    /** Without a token it just prints to the console. */
    public void send(String text) {
        if (!props.configured()) {
            log.info("[console] {}", text);
            return;
        }
        client.post()
                .uri("/bot{token}/sendMessage", props.token())
                .body(Map.of("chat_id", props.chatId(), "text", text))
                .retrieve()
                .toBodilessEntity();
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
