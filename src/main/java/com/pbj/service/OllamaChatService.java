package com.pbj.service;

import com.pbj.entity.AiCache;
import com.pbj.repository.AiCacheRepository;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatLanguageModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ResponseFormat;
import dev.langchain4j.model.chat.request.ResponseFormatType;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.ollama.OllamaChatModel;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class OllamaChatService {

    private final AiCacheRepository aiCacheRepository;

    @Value("${ai.provider:gemini}")
    private String provider;

    @Value("${ai.ollama.base-url:https://ollama.com/api}")
    private String baseUrl;

    @Value("${ai.ollama.api-key:}")
    private String apiKey;

    @Value("${ai.ollama.model:deepseek-v3.2}")
    private String modelName;

    @Value("${ai.ollama.timeout-seconds:300}")
    private int timeoutSeconds;

    private ChatLanguageModel chatModel;

    @PostConstruct
    void init() {
        if (!"ollama".equalsIgnoreCase(provider)) {
            return;
        }

        // Normalize baseUrl: OllamaChatModel appends "/api" internally.
        // If user provided "https://ollama.com/api", we should use "https://ollama.com"
        String normalizedBaseUrl = baseUrl;
        if (normalizedBaseUrl.endsWith("/api")) {
            normalizedBaseUrl = normalizedBaseUrl.substring(0, normalizedBaseUrl.length() - 4);
        } else if (normalizedBaseUrl.endsWith("/api/")) {
            normalizedBaseUrl = normalizedBaseUrl.substring(0, normalizedBaseUrl.length() - 5);
        }

        var builder = OllamaChatModel.builder()
                .baseUrl(normalizedBaseUrl)
                .modelName(modelName)
                .timeout(Duration.ofSeconds(timeoutSeconds))
                .temperature(0.0)
                .logRequests(true)
                .logResponses(true);

        // Add API Key if provided
        if (apiKey != null && !apiKey.isBlank()) {
            builder.customHeaders(java.util.Collections.singletonMap("Authorization", "Bearer " + apiKey));
        }

        this.chatModel = builder.build();
        
        System.out.println("INFO: OllamaChatService initialized. Configured URL: " + baseUrl + " -> Target: " + normalizedBaseUrl + "/api/chat");
    }

    public boolean isAvailable() {
        return chatModel != null;
    }

    public String chat(String systemPrompt, String userPrompt) {
        List<ChatMessage> messages = List.of(new SystemMessage(systemPrompt), new UserMessage(userPrompt));
        return executeWithCache(messages, "text");
    }

    public String chatForJson(String systemPrompt, String userPrompt) {
        // For Ollama, we append JSON instruction manually to be safe
        String jsonPrompt = userPrompt + "\n\nIMPORTANT: Return ONLY valid JSON. Do not include any explanation or markdown code blocks.";
        List<ChatMessage> messages = List.of(new SystemMessage(systemPrompt), new UserMessage(jsonPrompt));
        return executeWithCache(messages, "json");
    }

    private String executeWithCache(List<ChatMessage> messages, String format) {
        if (chatModel == null) {
            throw new IllegalStateException("OllamaChatService is not initialized. Check ai.provider in application.yml.");
        }

        String hash = calculateRequestHash(messages, format);
        Optional<AiCache> cached = aiCacheRepository.findByRequestHash(hash);
        if (cached.isPresent()) {
            System.out.println("INFO: Cache hit for Ollama request (hash: " + hash + ")");
            return cached.get().getResponse();
        }

        try {
            // Use the more compatible generate method
            String text = chatModel.generate(messages).content().text();
            
            // Save to cache
            AiCache entry = new AiCache();
            entry.setRequestHash(hash);
            entry.setResponse(text);
            entry.setCreatedAt(LocalDateTime.now());
            aiCacheRepository.save(entry);
            
            return text;
        } catch (Exception e) {
            String errorMsg = (e.getMessage() != null) ? e.getMessage() : e.toString();
            System.err.println("ERROR: Ollama request failed: " + errorMsg);
            e.printStackTrace();
            throw new RuntimeException("Ollama request failed: " + errorMsg, e);
        }
    }

    private String calculateRequestHash(List<ChatMessage> messages, String format) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            StringBuilder sb = new StringBuilder();
            
            sb.append("model:").append(modelName).append("|");
            sb.append("fmt:").append(format).append("|");

            for (ChatMessage m : messages) {
                if (m instanceof SystemMessage sm) sb.append("sys:").append(sm.text());
                else if (m instanceof UserMessage um) sb.append("usr:").append(um.contents().toString());
                else if (m instanceof AiMessage am) sb.append("ai:").append(am.text());
            }

            byte[] hash = digest.digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            return String.valueOf(messages.hashCode());
        }
    }
}
