package com.pbj.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * OcrService uses the Google Cloud Vision API (TEXT_DETECTION) to extract text
 * from uploaded images. This is used as a pre-processing step when the main AI
 * model (e.g. minimax-m2.5:cloud) does not support direct image input.
 *
 * Pipeline: Image → Google Vision OCR → Plain Text → AI model
 */
@Service
public class OcrService {

    private static final String VISION_API_URL =
            "https://vision.googleapis.com/v1/images:annotate";

    @Value("${ai.vision.google-api-key:}")
    private String googleApiKey;

    private final ObjectMapper objectMapper = new ObjectMapper();

    /**
     * Returns true if the OCR service is properly configured with an API key.
     */
    public boolean isEnabled() {
        return googleApiKey != null
                && !googleApiKey.isBlank()
                && !googleApiKey.startsWith("YOUR_");
    }

    /**
     * Extracts text from a list of MultipartFile images using Google Vision.
     * Returns a combined, concatenated plain-text string from all pages/images.
     */
    public String extractTextFromImages(List<MultipartFile> images) {
        if (!isEnabled()) {
            return null;
        }

        StringBuilder combined = new StringBuilder();
        for (MultipartFile file : images) {
            if (file == null || file.isEmpty()) continue;
            try {
                String b64 = Base64.getEncoder().encodeToString(file.getBytes());
                String pageText = callVisionApi(b64);
                if (pageText != null && !pageText.isBlank()) {
                    combined.append(pageText.trim()).append("\n\n");
                }
            } catch (Exception e) {
                System.err.println("WARN: OCR failed for file "
                        + file.getOriginalFilename() + ": " + e.getMessage());
            }
        }

        String result = combined.toString().trim();
        return result.isEmpty() ? null : result;
    }

    /**
     * Sends a single base64-encoded image to Google Vision API and returns the
     * detected text (fullTextAnnotation → text).
     */
    private String callVisionApi(String base64Image) {
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);

            // Build the Vision API request body
            Map<String, Object> imageBody = Map.of("content", base64Image);
            Map<String, Object> feature = Map.of("type", "DOCUMENT_TEXT_DETECTION");
            Map<String, Object> request = Map.of(
                    "image", imageBody,
                    "features", List.of(feature)
            );
            Map<String, Object> requestBody = Map.of("requests", List.of(request));

            String url = VISION_API_URL + "?key=" + googleApiKey;
            HttpEntity<String> entity = new HttpEntity<>(
                    objectMapper.writeValueAsString(requestBody), headers);

            SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
            factory.setConnectTimeout(30_000);
            factory.setReadTimeout(60_000);
            RestTemplate restTemplate = new RestTemplate(factory);

            ResponseEntity<String> response =
                    restTemplate.postForEntity(url, entity, String.class);

            JsonNode root = objectMapper.readTree(response.getBody());

            // Try fullTextAnnotation first (better for multi-line documents)
            JsonNode fullText = root
                    .path("responses")
                    .path(0)
                    .path("fullTextAnnotation")
                    .path("text");

            if (!fullText.isMissingNode() && !fullText.asText().isBlank()) {
                return fullText.asText();
            }

            // Fallback: description from the first textAnnotation
            JsonNode annotations = root
                    .path("responses")
                    .path(0)
                    .path("textAnnotations");

            if (annotations.isArray() && annotations.size() > 0) {
                return annotations.path(0).path("description").asText();
            }

            return null;
        } catch (Exception e) {
            System.err.println("ERROR: Google Vision API call failed: " + e.getMessage());
            return null;
        }
    }
}
