package com.pbj.service;

import com.pbj.repository.AiCacheRepository;
import com.pbj.entity.AiCache;
import dev.langchain4j.data.message.*;
import dev.langchain4j.model.chat.ChatLanguageModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ResponseFormat;
import dev.langchain4j.model.chat.request.ResponseFormatType;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.googleai.GoogleAiGeminiChatModel;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * LangChain4j-based chat service using Google Gemini.
 * Provides text generation (with optional image input) and structured JSON output.
 * Supports automatic fallback from primary model to fallback model on rate-limit errors.
 */
@Service
@RequiredArgsConstructor
public class GeminiChatService {

    private final AiCacheRepository aiCacheRepository;

    // Spring Boot splits comma-separated string into List
    @Value("#{'${ai.gemini.api-keys:}'.split(',')}")
    private List<String> geminiApiKeys;

    @Value("${ai.gemini.model:gemini-2.5-flash}")
    private String geminiModel;

    @Value("${ai.gemini.fallback-model:}")
    private String fallbackModel;

    @Value("${ai.gemini.timeout-seconds:300}")
    private int timeoutSeconds;

    @Value("${ai.provider:gemini}")
    private String provider;

    private List<ChatLanguageModel> primaryModels = new ArrayList<>();
    private List<ChatLanguageModel> fallbackChatModels = new ArrayList<>();
    
    // Index to track current key for round-robin
    private int currentKeyIndex = 0;

    @PostConstruct
    void init() {
        if (geminiApiKeys == null || geminiApiKeys.isEmpty() || geminiApiKeys.get(0).isBlank()) {
            if ("gemini".equalsIgnoreCase(provider)) {
                System.err.println("ERROR: Gemini API keys are missing. Set ai.gemini.api-keys in application.yml.");
            }
            return;
        }
        
        for (String key : geminiApiKeys) {
            String cleanKey = key.trim();
            if (cleanKey.isBlank()) continue;
            primaryModels.add(buildModel(cleanKey, geminiModel));
            
            if (fallbackModel != null && !fallbackModel.isBlank()) {
                fallbackChatModels.add(buildModel(cleanKey, fallbackModel));
            }
        }
        if ("gemini".equalsIgnoreCase(provider)) {
            System.out.println("INFO: GeminiChatService initialized as PRIMARY provider with " + primaryModels.size() + " round-robin API keys.");
        } else {
            System.out.println("INFO: GeminiChatService initialized as VISION-ONLY backend (provider=" + provider + ") with " + primaryModels.size() + " API keys. Used for image OCR/extraction.");
        }
    }

    private ChatLanguageModel buildModel(String apiKey, String modelName) {
        return GoogleAiGeminiChatModel.builder()
                .apiKey(apiKey)
                .modelName(modelName)
                .timeout(java.time.Duration.ofSeconds(timeoutSeconds))
                .temperature(0.0)
                .logRequestsAndResponses(false)
                .build();
    }

    /**
     * Get next index using Round-Robin
     */
    private synchronized int getNextModelIndex() {
        int index = currentKeyIndex;
        currentKeyIndex = (currentKeyIndex + 1) % primaryModels.size();
        return index;
    }

    /**
     * Whether this service is ready to use.
     */
    public boolean isAvailable() {
        return !primaryModels.isEmpty();
    }

    // ── Public Chat Methods ────────────────────────────────────────────

    /**
     * Send a chat request with a system prompt and user prompt.
     * Returns the raw text response from Gemini.
     */
    public String chat(String systemPrompt, String userPrompt) {
        List<ChatMessage> messages = buildTextMessages(systemPrompt, userPrompt);
        ChatRequest request = ChatRequest.builder().messages(messages).build();
        return executeWithFallback(request);
    }

    /**
     * Send a chat request with a system prompt, user prompt, and images (base64).
     * Uses Gemini's native multimodal vision.
     */
    public String chatWithImages(String systemPrompt, String userPrompt, List<String> base64Images) {
        List<ChatMessage> messages = buildMultimodalMessages(systemPrompt, userPrompt, base64Images);
        ChatRequest request = ChatRequest.builder().messages(messages).build();
        return executeWithFallback(request);
    }

    /**
     * Send a chat request and get the response as structured JSON.
     */
    public String chatForJson(String systemPrompt, String userPrompt) {
        List<ChatMessage> messages = buildTextMessages(systemPrompt, userPrompt);
        ChatRequest request = ChatRequest.builder()
                .messages(messages)
                .responseFormat(ResponseFormat.builder()
                        .type(ResponseFormatType.JSON)
                        .build())
                .build();
        return executeWithFallback(request);
    }

    /**
     * Send a multimodal chat request and get the response as structured JSON.
     */
    public String chatWithImagesForJson(String systemPrompt, String userPrompt, List<String> base64Images) {
        List<ChatMessage> messages = buildMultimodalMessages(systemPrompt, userPrompt, base64Images);
        ChatRequest request = ChatRequest.builder()
                .messages(messages)
                .responseFormat(ResponseFormat.builder()
                        .type(ResponseFormatType.JSON)
                        .build())
                .build();
        return executeWithFallback(request);
    }

    /**
     * Extract text from images using Gemini's vision capabilities (OCR replacement).
     */
    public String extractTextFromImages(List<String> base64Images) {
        String prompt = """
                Extract ALL text from this image exactly as it appears.
                This is a competitive programming problem statement.
                Include the problem title, description, input format, output format,
                constraints, and sample inputs/outputs.
                Preserve all mathematical notations, inequalities, and formatting.
                Return ONLY the extracted text, no commentary.
                """;
        return chatWithImages(null, prompt, base64Images);
    }

    // ── Internal ───────────────────────────────────────────────────────

    /**
     * Execute a ChatRequest against the primary model; on 429/rate-limit, retry with fallback.
     */
    private String executeWithFallback(ChatRequest request) {
        String cacheKey = calculateRequestHash(request);
        Optional<AiCache> cached = aiCacheRepository.findByRequestHash(cacheKey);
        if (cached.isPresent()) {
            System.out.println("INFO: Serving AI response from Persistent Cache (Hash: " + cacheKey.substring(0, 8) + ")");
            return cached.get().getResponse();
        }

        String response = executeWithFallback(request, 0);

        // Save to cache if successful
        if (response != null && !response.isBlank()) {
            try {
                AiCache newCache = new AiCache();
                newCache.setRequestHash(cacheKey);
                newCache.setResponse(response);
                aiCacheRepository.save(newCache);
            } catch (Exception e) {
                System.err.println("WARN: Failed to save response to AI cache: " + e.getMessage());
            }
        }

        return response;
    }

    private String calculateRequestHash(ChatRequest request) {
        try {
            StringBuilder sb = new StringBuilder();
            // Include model name if possible, but ChatRequest doesn't have it easily.
            // We use the prompts and formats.
            for (ChatMessage m : request.messages()) {
                if (m instanceof SystemMessage sm) sb.append("sys:").append(sm.text());
                else if (m instanceof UserMessage um) {
                    sb.append("usr:").append(um.contents().stream()
                            .map(c -> {
                                if (c instanceof TextContent tc) return tc.text();
                                if (c instanceof ImageContent ic) return ic.image().base64Data();
                                return "";
                            }).collect(Collectors.joining()));
                }
            }
            if (request.responseFormat() != null) {
                sb.append("fmt:").append(request.responseFormat().type());
            }
            
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hexString = new StringBuilder();
            for (byte b : hash) {
                String hex = Integer.toHexString(0xff & b);
                if (hex.length() == 1) hexString.append('0');
                hexString.append(hex);
            }
            return hexString.toString();
        } catch (Exception e) {
            return String.valueOf(request.hashCode());
        }
    }

    private String executeWithFallback(ChatRequest request, int attempt) {
        ensureInitialized();
        if (attempt >= primaryModels.size()) {
            throw new RuntimeException("Tất cả " + primaryModels.size() + " API keys đã hết quota hoặc gặp lỗi. Hãy thử lại sau vài phút hoặc thêm API Key mới.");
        }

        int index = getNextModelIndex();
        ChatLanguageModel currentPrimaryModel = primaryModels.get(index);
        ChatLanguageModel currentFallbackModel = fallbackChatModels.isEmpty() ? null : fallbackChatModels.get(index);

        // Try primary model first
        try {
            ChatResponse response = currentPrimaryModel.chat(request);
            return cleanThinkingBlocks(response.aiMessage().text());
        } catch (Exception primaryEx) {
            System.err.println("WARN: Primary model failed (key index " + index + "): " + primaryEx.getMessage());
            
            // Log to a file for investigation
            try {
                java.nio.file.Files.writeString(
                    java.nio.file.Paths.get("debug_ai.log"),
                    "Time: " + java.time.LocalDateTime.now() + "\n" +
                    "Key Index: " + index + "\n" +
                    "Error: " + primaryEx.getMessage() + "\n" +
                    "Stacktrace: " + java.util.Arrays.toString(primaryEx.getStackTrace()) + "\n\n",
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND
                );
            } catch (Exception ignored) {}

            // Try fallback model with same key
            if (currentFallbackModel != null) {
                try {
                    System.out.println("INFO: Trying fallback model for key index " + index + "...");
                    ChatResponse response = currentFallbackModel.chat(request);
                    return cleanThinkingBlocks(response.aiMessage().text());
                } catch (Exception fallbackEx) {
                    System.err.println("WARN: Fallback model also failed (key index " + index + "): " + fallbackEx.getMessage());
                }
            }

            // Always try next key regardless of error type
            if (isRateLimitError(primaryEx)) {
                System.err.println("WARN: Rate limit hit for key index " + index + ". Waiting 2s before rotating...");
                try { Thread.sleep(2000); } catch (InterruptedException ignored) {}
            }
            
            System.out.println("WARN: Rotating to next API key (attempt " + (attempt + 1) + "/" + primaryModels.size() + ")...");
            return executeWithFallback(request, attempt + 1);
        }
    }

    private void ensureInitialized() {
        if (primaryModels.isEmpty()) {
            throw new IllegalStateException("GeminiChatService is not initialized. Check ai.gemini.api-keys in application.yml.");
        }
    }

    private boolean isRateLimitError(Exception e) {
        String msg = e.getMessage();
        if (msg == null) return false;
        return msg.contains("429") || msg.contains("RESOURCE_EXHAUSTED") || msg.contains("quota");
    }

    /**
     * Remove <think>...</think> reasoning blocks that some models emit.
     */
    private String cleanThinkingBlocks(String text) {
        if (text == null) return "";
        return text.replaceAll("(?is)<think>.*?</think>", "").trim();
    }

    private List<ChatMessage> buildTextMessages(String systemPrompt, String userPrompt) {
        List<ChatMessage> messages = new ArrayList<>();
        if (systemPrompt != null && !systemPrompt.isBlank()) {
            messages.add(SystemMessage.from(systemPrompt));
        }
        messages.add(UserMessage.from(userPrompt));
        return messages;
    }

    private List<ChatMessage> buildMultimodalMessages(String systemPrompt, String userPrompt, List<String> base64Images) {
        List<ChatMessage> messages = new ArrayList<>();
        if (systemPrompt != null && !systemPrompt.isBlank()) {
            messages.add(SystemMessage.from(systemPrompt));
        }

        List<Content> contents = new ArrayList<>();
        contents.add(TextContent.from(userPrompt));
        if (base64Images != null) {
            for (String b64 : base64Images) {
                String mimeType = detectMimeType(b64);
                String cleanB64 = stripDataUriPrefix(b64);
                contents.add(ImageContent.from(cleanB64, mimeType));
            }
        }
        messages.add(UserMessage.from(contents));
        return messages;
    }

    private String detectMimeType(String base64) {
        if (base64 == null) return "image/png";
        if (base64.startsWith("data:image/jpeg") || base64.startsWith("data:image/jpg")) return "image/jpeg";
        if (base64.startsWith("data:image/png")) return "image/png";
        if (base64.startsWith("data:image/gif")) return "image/gif";
        if (base64.startsWith("data:image/webp")) return "image/webp";
        // Check raw bytes for JPEG signature (FFD8FF)
        try {
            byte[] sample = java.util.Base64.getDecoder().decode(
                    base64.length() > 100 ? base64.substring(0, 100) + "==" : base64);
            if (sample.length >= 3 && (sample[0] & 0xFF) == 0xFF && (sample[1] & 0xFF) == 0xD8 && (sample[2] & 0xFF) == 0xFF) {
                return "image/jpeg";
            }
        } catch (Exception ignored) {}
        return "image/png";
    }

    private String stripDataUriPrefix(String base64) {
        if (base64 != null && base64.contains(",")) {
            return base64.substring(base64.indexOf(",") + 1);
        }
        return base64;
    }
}
