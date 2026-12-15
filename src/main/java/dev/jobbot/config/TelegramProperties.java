package dev.jobbot.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("telegram")
public record TelegramProperties(String token, String chatId) {

    public boolean configured() {
        return token != null && !token.isBlank() && chatId != null && !chatId.isBlank();
    }
}
