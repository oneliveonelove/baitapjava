package com.pbj.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pbj.dto.AiResponseDTO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
public class AiIntegrationService {

    @Value("${ai.ollama.base-url}")
    private String ollamaBaseUrl;

    @Value("${ai.ollama.api-key}")
    private String ollamaApiKey;

    @Value("${ai.ollama.model}")
    private String ollamaModel;

    @Value("${ai.ollama.testcase-think-level:medium}")
    private String testcaseThinkLevel;

    @Value("${ai.ollama.code-think-level:low}")
    private String codeThinkLevel;

    private final ObjectMapper objectMapper = new ObjectMapper();

    public AiResponseDTO generateTestCases(String problemDescription, List<String> base64Images, int count) {
        return callOllamaCloud(problemDescription, base64Images, count);
    }

    public String generateAcceptedCode(String title,
                                       String description,
                                       String inputFormat,
                                       String outputFormat,
                                       String constraints,
                                       String language) {
        return generateCodeInternal(title, description, inputFormat, outputFormat, constraints, language, "AC");
    }

    public String generateWrongAnswerCode(String title,
                                          String description,
                                          String inputFormat,
                                          String outputFormat,
                                          String constraints,
                                          String language) {
        return generateCodeInternal(title, description, inputFormat, outputFormat, constraints, language, "WA");
    }

    public String generateTimeLimitExceededCode(String title,
                                                String description,
                                                String inputFormat,
                                                String outputFormat,
                                                String constraints,
                                                String language) {
        return generateCodeInternal(title, description, inputFormat, outputFormat, constraints, language, "TLE");
    }

    private String generateCodeInternal(String title, String description, String inputFormat, String outputFormat, String constraints, String language, String targetVerdict) {
        if (ollamaApiKey == null || ollamaApiKey.isBlank()) {
            throw new IllegalStateException("Missing Ollama Cloud API key.");
        }

        String normalizedLanguage = normalizeLanguage(language);
        String prompt;
        if ("WA".equals(targetVerdict)) {
            prompt = buildWrongAnswerCodePrompt(title, description, inputFormat, outputFormat, constraints, normalizedLanguage);
        } else if ("TLE".equals(targetVerdict)) {
            prompt = buildTimeLimitExceededCodePrompt(title, description, inputFormat, outputFormat, constraints, normalizedLanguage);
        } else {
            prompt = buildAcceptedCodePrompt(title, description, inputFormat, outputFormat, constraints, normalizedLanguage);
        }

        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.setBearerAuth(ollamaApiKey);

            Map<String, Object> requestBody = Map.of(
                    "model", ollamaModel,
                    "stream", false,
                    "think", codeThinkLevel,
                    "messages", List.of(
                            Map.of(
                                    "role", "system",
                                    "content", "You are an expert competitive programmer. Return source code only, without markdown fences or explanation."
                            ),
                            Map.of(
                                    "role", "user",
                                    "content", prompt
                            )
                    )
            );

            HttpEntity<String> entity = new HttpEntity<>(objectMapper.writeValueAsString(requestBody), headers);
            ResponseEntity<String> response = buildRestTemplate().postForEntity(ollamaBaseUrl + "/chat", entity, String.class);

            JsonNode rootNode = objectMapper.readTree(response.getBody());
            String responseText = rootNode.path("message").path("content").asText();
            return responseText.replace("```" + normalizedLanguage, "").replace("```", "").trim();
        } catch (Exception e) {
            throw new RuntimeException("Failed to generate " + targetVerdict + " code using Ollama Cloud: " + e.getMessage(), e);
        }
    }

    private AiResponseDTO callOllamaCloud(String problemDescription, List<String> base64Images, int count) {
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.setBearerAuth(ollamaApiKey);

            Map<String, Object> requestBody = Map.of(
                    "model", ollamaModel,
                    "stream", false,
                    "think", testcaseThinkLevel,
                    "format", "json",
                    "options", Map.of("temperature", 0),
                    "messages", List.of(
                            Map.of(
                                    "role", "system",
                                    "content", """
                                            You are an ICPC problem setter and testcase generator.
                                            Analyze the problem description and any provided images.
                                            Return valid JSON only. Do not wrap the result in markdown.
                                            If a custom checker is required, return Java source code for:
                                            public class Checker {
                                                public static boolean check(String input, String expectedOutput, String actualOutput) { ... }
                                            }
                                            Otherwise return an empty string for checker_code.
                                            """
                                    ),
                            base64Images.isEmpty() ? 
                                Map.of(
                                    "role", "user",
                                    "content", buildUserPrompt(problemDescription, count)
                                ) :
                                Map.of(
                                    "role", "user",
                                    "content", buildUserPrompt(problemDescription, count),
                                    "images", base64Images
                                )
                    )
            );

            HttpEntity<String> entity = new HttpEntity<>(objectMapper.writeValueAsString(requestBody), headers);
            ResponseEntity<String> response = buildRestTemplate().postForEntity(ollamaBaseUrl + "/chat", entity, String.class);

            JsonNode rootNode = objectMapper.readTree(response.getBody());
            String responseText = rootNode.path("message").path("content").asText();
            String rawResponse = cleanJsonResponse(responseText);

            try {
                return objectMapper.readValue(rawResponse, AiResponseDTO.class);
            } catch (Exception jsonEx) {
                System.err.println("WARN: AI returned invalid JSON. Attempting partial salvage...");
                // Partial salvage: try to extract individual testcases that ARE valid
                // (skip the broken stress-test entries that contain .repeat() or concatenation)
                AiResponseDTO salvaged = salvagePartialResponse(rawResponse);
                if (salvaged.getTestcases() != null && !salvaged.getTestcases().isEmpty()) {
                    System.out.println("INFO: Salvaged " + salvaged.getTestcases().size() + " valid testcase(s) from broken JSON.");
                    return salvaged;
                }
                // Last resort: return DTO with empty list (no crash)
                System.err.println("CRITICAL: Salvage also failed. Zero testcases recovered.");
                System.err.println(rawResponse);
                AiResponseDTO fallback = new AiResponseDTO();
                fallback.setUnderstanding("Generated problem context (AI Syntax Error Recovered).");
                fallback.setInputFormat("Refer to problem description.");
                fallback.setOutputFormat("Refer to problem description.");
                fallback.setConstraints("Constraints recovered implicitly.");
                fallback.setTestcases(new java.util.ArrayList<>());
                return fallback;
            }
        } catch (Exception e) {
            throw new RuntimeException("Failed to generate test cases: " + e.getMessage(), e);
        }
    }

    private String buildUserPrompt(String problemDescription, int count) {
        String promptHeader = (problemDescription == null || problemDescription.isBlank()) 
            ? "Analyze the provided image(s) to understand the competitive programming problem."
            : "Analyze the following competitive programming problem (and any provided images).";

        String descriptionContent = (problemDescription == null) ? "" : problemDescription;
            
        String template = """
                {HEADER}

                Problem Description (if any):
                {DESCRIPTION}

                As an expert ICPC problem setter, generate exactly {COUNT} high-quality testcases following this strategy:
                1. EDGE CASES: minimum input size, single-element, zeros/ones, duplicates, monotonic patterns.
                2. BOUNDARY CASES: near maximum limits.
                3. TRICKY LOGIC: adversarial structures that break greedy/incorrect assumptions and off-by-one errors.
                4. STRESS CASES: adversarial inputs designed to cause Time Limit Exceeded (TLE) for suboptimal logic (e.g., $O(N^2)$).

                VERDICT-SEPARATION OBJECTIVE:
                - AC: correct and optimal solutions pass.
                - WA: incorrect logic fails on trick/edge cases.
                - TLE: overly slow solutions time out on adversarial stress tests.

                CRITICAL GENERATION SPEED & INTEGRITY RULES:
                - EVERY TESTCASE MUST BE MATHEMATHICALLY AND LOGICALLY UNIQUE. DO NOT output the same problem topology or numbers simply with different whitespaces.
                - To ensure fast generation, DO NOT output massive testcases.
                - Limit the size of STRESS CASES to a maximum of 400 lines or 1500 elements.
                - Because of the size limit, you MUST make stress tests HIGHLY ADVERSARIAL to still trigger TLE (e.g., worst-case permutations, star graphs, extreme skewed data, deep recursion triggers).
                - NEVER use ellipses (...) or placeholders like "(etc)". YOU MUST PROVIDE THE FULL INPUT AND OUTPUT within the size limits.
                - Return EXACTLY {COUNT} testcases in the 'testcases' array.
                - At least 70% of testcases must be hidden (is_sample=false).
                - At least 2 testcases must be STRICT ADVERSARIAL STRESS TESTS to separate AC from TLE.

                Return JSON with exactly this structure:
                {
                  "understanding": "Conceptual summary",
                  "input_format": "Detailed explanation",
                  "output_format": "Detailed explanation",
                  "constraints": "Plain string listing all constraints",
                  "checker_code": "Java source if needed",
                  "testcases": [
                    {
                      "input": "FULL RAW INPUT",
                      "expected_output": "FULL RAW OUTPUT",
                      "is_sample": boolean
                    }
                  ]
                }

                STRICT JSON RULES:
                - Return RAW JSON only. No markdown fences.
                - EVERY VALUE MUST BE A LITERAL PLAIN STRING.
                - NO unquoted math or code expressions (e.g., 10+5, .repeat(), or string concatenation).
                
                EXAMPLE (WRONG): "input": "1".repeat(100)
                EXAMPLE (CORRECT): "input": "11111...[full 100 characters]..."

                - NEVER use code expressions, concat, or .repeat() to describe data.
                - NO trailing commas.
                - NO explanatory text before or after the JSON.
                """;
        
        return template.replace("{HEADER}", promptHeader)
                       .replace("{DESCRIPTION}", descriptionContent)
                       .replace("{COUNT}", String.valueOf(count));
    }

    /**
     * When the full JSON parse fails (AI used .repeat() or JS expressions in large testcases),
     * try to salvage individual testcase objects that are syntactically valid.
     * Strategy: split on the testcases array entries and parse each one independently.
     */
    private AiResponseDTO salvagePartialResponse(String rawResponse) {
        AiResponseDTO dto = new AiResponseDTO();
        java.util.List<AiResponseDTO.TestCaseDTO> valid = new java.util.ArrayList<>();

        // Extract metadata fields via simple regex-safe string search
        dto.setUnderstanding(extractStringField(rawResponse, "understanding"));
        dto.setInputFormat(extractStringField(rawResponse, "input_format"));
        dto.setOutputFormat(extractStringField(rawResponse, "output_format"));
        dto.setConstraints(extractStringField(rawResponse, "constraints"));
        dto.setCheckerCode(extractStringField(rawResponse, "checker_code"));

        // Find the testcases array and try to parse each { ... } block individually
        int arrayStart = rawResponse.indexOf("\"testcases\"");
        if (arrayStart == -1) {
            dto.setTestcases(valid);
            return dto;
        }
        int bracketOpen = rawResponse.indexOf('[', arrayStart);
        if (bracketOpen == -1) {
            dto.setTestcases(valid);
            return dto;
        }

        // Walk through the array extracting individual { } objects
        int pos = bracketOpen + 1;
        while (pos < rawResponse.length()) {
            // skip whitespace / commas
            while (pos < rawResponse.length() && (rawResponse.charAt(pos) == ',' ||
                    Character.isWhitespace(rawResponse.charAt(pos)))) pos++;
            if (pos >= rawResponse.length() || rawResponse.charAt(pos) == ']') break;
            if (rawResponse.charAt(pos) != '{') { pos++; continue; }

            // Find matching closing brace
            int depth = 0;
            boolean inStr = false;
            int start = pos;
            for (int i = pos; i < rawResponse.length(); i++) {
                char c = rawResponse.charAt(i);
                if (c == '"' && (i == 0 || rawResponse.charAt(i - 1) != '\\')) inStr = !inStr;
                if (!inStr) {
                    if (c == '{') depth++;
                    else if (c == '}') { depth--; if (depth == 0) { pos = i + 1; break; } }
                }
                if (i == rawResponse.length() - 1) pos = rawResponse.length();
            }
            String objStr = rawResponse.substring(start, pos);

            // Only accept the object if it has no JS code expressions
            if (objStr.contains(".repeat(") || objStr.contains("\" +") || objStr.contains("+ \"")) {
                System.err.println("SALVAGE: Skipping object with JS expression: " + objStr.substring(0, Math.min(80, objStr.length())));
                continue;
            }

            try {
                AiResponseDTO.TestCaseDTO tc = objectMapper.readValue(objStr, AiResponseDTO.TestCaseDTO.class);
                if (tc.getInput() != null && !tc.getInput().isBlank() &&
                        tc.getExpectedOutput() != null && !tc.getExpectedOutput().isBlank()) {
                    valid.add(tc);
                }
            } catch (Exception ignored) {
                // Skip unparseable individual entry
            }
        }

        dto.setTestcases(valid);
        return dto;
    }

    /** Extract a simple top-level string field from potentially broken JSON. */
    private String extractStringField(String json, String fieldName) {
        String key = "\"" + fieldName + "\"";
        int idx = json.indexOf(key);
        if (idx == -1) return null;
        int colon = json.indexOf(':', idx + key.length());
        if (colon == -1) return null;
        int valStart = colon + 1;
        while (valStart < json.length() && Character.isWhitespace(json.charAt(valStart))) valStart++;
        if (valStart >= json.length() || json.charAt(valStart) != '"') return null;
        valStart++; // skip opening quote
        StringBuilder sb = new StringBuilder();
        for (int i = valStart; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '\\' && i + 1 < json.length()) { sb.append(json.charAt(i + 1)); i++; continue; }
            if (c == '"') break;
            sb.append(c);
        }
        return sb.toString();
    }

    private String cleanJsonResponse(String rawResponse) {
        if (rawResponse == null) return "{}";
        
        // Remove markdown blocks if present
        String cleaned = rawResponse.replace("```json", "").replace("```", "").trim();
        
        // Multi-pass aggressive JS code neutralization
        for (int i = 0; i < 3; i++) {
            cleaned = cleaned.replaceAll("\"\\s*\\+\\s*\"", ""); 
            cleaned = cleaned.replaceAll("\"\\s*\\+\\s*\\(", "\""); 
            cleaned = cleaned.replaceAll("\\)\\s*\\+\\s*\"", "\""); 
            cleaned = cleaned.replaceAll("\\.repeat\\(\\d+\\)", ""); 
            cleaned = cleaned.replaceAll("\"\\s*\\+\\s*", ""); 
        }
        
        // Find the first '{' 
        int start = cleaned.indexOf('{');
        if (start == -1) return "{}";

        // Try to handle truncation by adding missing closing braces
        String jsonSnippet = cleaned.substring(start);
        return repairTruncatedJson(jsonSnippet);
    }

    private String repairTruncatedJson(String json) {
        // Count braces and brackets to see if we need to close them
        int openBraces = 0;
        int openBrackets = 0;
        boolean inString = false;
        
        StringBuilder repaired = new StringBuilder();
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '\"' && (i == 0 || json.charAt(i - 1) != '\\')) inString = !inString;
            
            if (!inString) {
                if (c == '{') openBraces++;
                else if (c == '}') openBraces--;
                else if (c == '[') openBrackets++;
                else if (c == ']') openBrackets--;
            }
            repaired.append(c);
        }

        // If truncated inside a string, close the string
        if (inString) repaired.append('\"');

        // Close arrays/objects in reverse order
        // Note: This is an approximation. We look at the very end of the string.
        String current = repaired.toString().trim();
        
        // If we are inside a testcases array and it ended abruptly
        if (openBrackets > 0) {
            if (!current.endsWith("}") && !current.endsWith("]")) {
                repaired.append("}"); // Close the current testcase object if needed
            }
            while (openBrackets-- > 0) repaired.append("]");
        }
        
        while (openBraces-- > 0) repaired.append("}");
        
        return repaired.toString();
    }

    private String buildAcceptedCodePrompt(String title,
                                           String description,
                                           String inputFormat,
                                           String outputFormat,
                                           String constraints,
                                           String language) {
        String template = """
                Write an accepted competitive-programming solution in {LANG}.

                Problem title:
                {TITLE}

                Description:
                {DESC}

                Input format:
                {INPUT}

                Output format:
                {OUTPUT}

                Constraints:
                {CONST}

                Rules:
                - Return source code only.
                - The solution must read from standard input and write to standard output.
                - Use a single-file solution.
                - Do not include markdown fences.
                - IMPORTANT: Do not use bits/stdc++.h as it is not portable. Use specific standard headers.
                
                TECHNICAL REQUIREMENTS FOR SOLUTION:
                1. OVERFLOW PROTECTION: Always use 'long long' (C++/Java) for distances, weights, and sums that can exceed 2*10^9.
                2. BOUNDS CHECKING (RE PREVENTION): Always verify that vertex indices (u, v) are within range [0, N] or [1, N] before accessing arrays.
                3. INDEXING DETECTION: Look at the source vertex S. If S=0, use 0-based indexing. If S=1, use 1-based indexing.
                4. PERFORMANCE: Include I/O optimizations like 'ios_base::sync_with_stdio(false); cin.tie(NULL);' for C++.
                5. ACCURACY: If a node is unreachable, the code must output exactly '-1'.
                """;
        
        return template.replace("{LANG}", language)
                       .replace("{TITLE}", title)
                       .replace("{DESC}", description)
                       .replace("{INPUT}", inputFormat)
                       .replace("{OUTPUT}", outputFormat)
                       .replace("{CONST}", constraints);
    }

    private String buildWrongAnswerCodePrompt(String title,
                                              String description,
                                              String inputFormat,
                                              String outputFormat,
                                              String constraints,
                                              String language) {
        String template = """
                Write an INCORRECT competitive-programming solution in {LANG} that will result in WRONG ANSWER (WA).

                Problem title:
                {TITLE}

                Description:
                {DESC}

                Input format:
                {INPUT}

                Output format:
                {OUTPUT}

                Constraints:
                {CONST}

                Rules:
                - Return source code only.
                - The solution must read from standard input and write to standard output.
                - Use a single-file solution.
                - Do not include markdown fences.
                
                TECHNICAL REQUIREMENTS FOR WA SOLUTION:
                1. Make a logical error, like an off-by-one bug, missing an edge case, or slightly incorrect math.
                2. Do NOT write completely random code that won't compile or causes a runtime error (RE).
                3. The code must compile successfully and output formatted data correctly, but the numeric/logic answer must be wrong for some cases.
                """;
        
        return template.replace("{LANG}", language)
                       .replace("{TITLE}", title)
                       .replace("{DESC}", description)
                       .replace("{INPUT}", inputFormat)
                       .replace("{OUTPUT}", outputFormat)
                       .replace("{CONST}", constraints);
    }

    private String buildTimeLimitExceededCodePrompt(String title,
                                                    String description,
                                                    String inputFormat,
                                                    String outputFormat,
                                                    String constraints,
                                                    String language) {
        String template = """
                Write an INEFFICIENT competitive-programming solution in {LANG} that will result in TIME LIMIT EXCEEDED (TLE) on large testcases.

                Problem title:
                {TITLE}

                Description:
                {DESC}

                Input format:
                {INPUT}

                Output format:
                {OUTPUT}

                Constraints:
                {CONST}

                Rules:
                - Return source code only.
                - The solution must read from standard input and write to standard output.
                - Use a single-file solution.
                - Do not include markdown fences.
                
                TECHNICAL REQUIREMENTS FOR TLE SOLUTION:
                1. Write a functionally correct logic but with poor time complexity (e.g., $O(N^2)$ or $O(N^3)$ or naive recursion).
                2. Do not use an infinite `while(true)` loop. The solution MUST eventually terminate, but just be too slow for $N=10^5$.
                3. Do NOT cause runtime errors (RE) or memory limit exceeded (MLE). Use standard primitive arrays or vectors.
                """;
        
        return template.replace("{LANG}", language)
                       .replace("{TITLE}", title)
                       .replace("{DESC}", description)
                       .replace("{INPUT}", inputFormat)
                       .replace("{OUTPUT}", outputFormat)
                       .replace("{CONST}", constraints);
    }

    private String normalizeLanguage(String language) {
        return switch (language.toLowerCase(Locale.ROOT)) {
            case "cpp" -> "cpp";
            case "java" -> "java";
            case "python" -> "python";
            default -> throw new IllegalArgumentException("Unsupported language: " + language);
        };
    }

    @Value("${ai.ollama.timeout-seconds:90}")
    private int timeoutSeconds;

    private RestTemplate buildRestTemplate() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        int timeoutMillis = Math.max(timeoutSeconds, 1) * 1000;
        factory.setConnectTimeout(timeoutMillis);
        factory.setReadTimeout(timeoutMillis);
        return new RestTemplate(factory);
    }
}
