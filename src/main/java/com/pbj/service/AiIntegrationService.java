package com.pbj.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pbj.dto.AiResponseDTO;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.File;
import java.util.List;
import java.util.Locale;

@Service
public class AiIntegrationService {

    private final IcpcPromptAugmenter icpcPromptAugmenter;
    private final GeminiChatService geminiChatService;
    private final OllamaChatService ollamaChatService;

    public AiIntegrationService(IcpcPromptAugmenter icpcPromptAugmenter, 
                                GeminiChatService geminiChatService,
                                OllamaChatService ollamaChatService) {
        this.icpcPromptAugmenter = icpcPromptAugmenter;
        this.geminiChatService = geminiChatService;
        this.ollamaChatService = ollamaChatService;
    }

    public enum TestcasePromptMode { FULL, METADATA_ONLY }

    @Value("${ai.provider:gemini}")
    private String provider;

    @Value("${ai.testcase-think-level:medium}")
    private String testcaseThinkLevelYaml;

    @Value("${ai.code-think-level:medium}")
    private String codeThinkLevelYaml;

    @Value("${ai.think-profile:}")
    private String thinkProfile;

    @Value("${ai.icpc-prompt-augmentation:true}")
    private boolean icpcPromptAugmentation;

    private String testcaseThinkLevel;
    private String codeThinkLevel;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @PostConstruct
    void applyThinkProfile() {
        String p = thinkProfile == null ? "" : thinkProfile.trim().toLowerCase(Locale.ROOT);
        switch (p) {
            case "icpc-balanced", "balanced" -> { testcaseThinkLevel = "medium"; codeThinkLevel = "medium"; }
            case "icpc-fast", "fast" -> { testcaseThinkLevel = "low"; codeThinkLevel = "low"; }
            case "icpc-deep", "deep", "icpc-strong", "strong" -> { testcaseThinkLevel = "high"; codeThinkLevel = "high"; }
            default -> { testcaseThinkLevel = testcaseThinkLevelYaml; codeThinkLevel = codeThinkLevelYaml; }
        }
        System.out.println("INFO: AI provider: " + provider + " | think levels — testcase: " + testcaseThinkLevel + ", code: " + codeThinkLevel);
    }

    // ── Public API (unchanged signatures) ──────────────────────────────

    public AiResponseDTO generateTestCases(String problemDescription, List<String> base64Images, int count) {
        return generateTestCases(problemDescription, base64Images, count, TestcasePromptMode.FULL);
    }

    public AiResponseDTO generateTestCases(String problemDescription, List<String> base64Images, int count, TestcasePromptMode mode) {
        // If images provided, use Gemini vision to extract text first
        if (base64Images != null && !base64Images.isEmpty() && geminiChatService.isAvailable()) {
            String extractedText = geminiChatService.extractTextFromImages(base64Images);
            if (extractedText != null && !extractedText.isBlank()) {
                System.out.println("INFO: Vision extracted " + extractedText.length() + " characters from images.");
                String merged = (problemDescription == null || problemDescription.isBlank())
                        ? extractedText
                        : problemDescription.trim() + "\n\n--- PROBLEM STATEMENT EXTRACTED FROM IMAGE ---\n" + extractedText;
                return callAiForTestcases(merged, count, mode);
            }
        }
        return callAiForTestcases(problemDescription, count, mode);
    }

    public String generateAcceptedCode(String title, String description, String inputFormat, String outputFormat, String constraints, String language) {
        return generateAcceptedCode(title, description, inputFormat, outputFormat, constraints, language, null);
    }

    public String generateAcceptedCode(String title, String description, String inputFormat, String outputFormat, String constraints, String language, String sampleIO) {
        return generateCodeInternal(title, description, inputFormat, outputFormat, constraints, language, "AC", sampleIO);
    }

    public String generateWrongAnswerCode(String title, String description, String inputFormat, String outputFormat, String constraints, String language) {
        return generateWrongAnswerCode(title, description, inputFormat, outputFormat, constraints, language, null);
    }

    public String generateWrongAnswerCode(String title, String description, String inputFormat, String outputFormat, String constraints, String language, String sampleIO) {
        return generateCodeInternal(title, description, inputFormat, outputFormat, constraints, language, "WA", sampleIO);
    }

    public String generateTimeLimitExceededCode(String title, String description, String inputFormat, String outputFormat, String constraints, String language) {
        return generateTimeLimitExceededCode(title, description, inputFormat, outputFormat, constraints, language, null);
    }

    public String generateTimeLimitExceededCode(String title, String description, String inputFormat, String outputFormat, String constraints, String language, String priorJudgeFeedback) {
        return generateTimeLimitExceededCode(title, description, inputFormat, outputFormat, constraints, language, priorJudgeFeedback, null);
    }

    public String generateTimeLimitExceededCode(String title, String description, String inputFormat, String outputFormat, String constraints, String language, String priorJudgeFeedback, String sampleIO) {
        String normalizedLanguage = normalizeLanguage(language);
        String engineHints = icpcPromptAugmentation ? icpcPromptAugmenter.augmentForCode(title, description, inputFormat, outputFormat, constraints) : "";
        String prompt = buildTimeLimitExceededCodePrompt(title, description, inputFormat, outputFormat, constraints, normalizedLanguage, engineHints, sampleIO);
        if (priorJudgeFeedback != null && !priorJudgeFeedback.isBlank()) {
            prompt = priorJudgeFeedback.strip() + "\n\n" + prompt;
        }
        return generateCodeWithCompileRetries(prompt, normalizedLanguage, "TLE");
    }

    /**
     * Generates a C++ program that produces random stress-test inputs at MAX constraints.
     * This follows competitive programming best practice: instead of asking AI to output
     * large data (impossible due to token limits), we ask it to write a GENERATOR program.
     */
    public String generateStressTestGenerator(String title, String description, String inputFormat,
                                               String outputFormat, String constraints, String sampleIO) {
        String template = """
                Write a C++ program that GENERATES random valid INPUT data for the following competitive programming problem.
                The program must take a single integer command-line argument as a random seed (argv[1]).
                Use srand(seed) and rand() for randomness.

                Problem title: {TITLE}
                Description: {DESC}
                Input format: {INPUT}
                Constraints: {CONST}
                {SAMPLE_IO}

                CRITICAL REQUIREMENTS:
                1. SAMPLE IO ENFORCEMENT: Your generator MUST match the structure of the "--- SAMPLE INPUT ---" section below.
                2. MASSIVE OUTPUT (10,000 CHARS): You MUST use a loop that prints EXACTLY 10,000 characters or elements for the main data. 
                3. ADVERSARIAL DATA (WORST CASE): 
                   - For seed 42: Generate purely random data.
                   - For seed 43: Generate the WORST CASE scenario (e.g., for string matching, generate 10,000 'a's for T and 9,999 'a's plus one 'b' for P). This is to catch inefficient algorithms.
                4. NO YAPPING: Return ONLY the C++ source code.
                """;
        String sampleBlock = (sampleIO != null && !sampleIO.isBlank())
                ? "\n--- SAMPLE INPUT (your generator must produce data in this EXACT format) ---\n" + sampleIO : "";
        String prompt = template.replace("{TITLE}", n(title)).replace("{DESC}", n(description))
                .replace("{INPUT}", n(inputFormat)).replace("{CONST}", n(constraints))
                .replace("{SAMPLE_IO}", sampleBlock);
        return generateCodeWithCompileRetries(prompt, "C++", "GENERATOR");
    }

    /**
     * Generates a Python 3 script that outputs testcase input data based on a difficulty parameter.
     */
    public String generatePythonTestcaseGenerator(String title, String description, String inputFormat, String constraints) {
        String template = """
                Bạn là một chuyên gia ra đề thi ICPC. Hãy viết một script Python nhận vào biến 'difficulty' (từ 1 đến 10) thông qua sys.argv[1].

                Problem title: {TITLE}
                Description: {DESC}
                Input format: {INPUT}
                Constraints: {CONST}

                CRITICAL REQUIREMENTS:
                1. FORMAT ENFORCEMENT: Script của bạn phải in ra đúng chuẩn định dạng đầu vào.
                2. PHÂN TẦNG DỮ LIỆU THEO DIFFICULTY:
                   - difficulty 1-2 (Sample): Sinh dữ liệu cực nhỏ (N < 10), lấy đúng ví dụ mẫu hoặc tương tự.
                   - difficulty 3-5 (Edge Cases): Sinh các trường hợp biên: mảng toàn số âm, toàn số 0, chỉ 1 phần tử, đồ thị bị ngắt kết nối, hoặc cây suy biến.
                   - difficulty 6-8 (Random Medium): Sinh ngẫu nhiên kích thước trung bình (N = 1000 - 5000).
                   - difficulty 9-10 (KILLER - MANDATORY): Bắt buộc phải tạo dữ liệu siêu khổng lồ (MASSIVE DATA).
                     CỰC KỲ QUAN TRỌNG: Bất kể Constraints của đề bài là gì (cho dù đề bài chỉ bảo N <= 100 hay N <= 1000), bạn PHẢI PHÁ VỠ GIỚI HẠN ĐÓ và ÉP N = 100000 cho difficulty 9-10. Điều này là bắt buộc để bẻ gãy các thuật toán O(N^2).
                
                3. YÊU CẦU CẤU TRÚC ÁC Ý (BẮT LỖI WA - BẮT BUỘC CHO DIFFICULTY 3-10):
                   Bạn KHÔNG CHỈ sinh dữ liệu lớn để bắt lỗi TLE, mà CÒN PHẢI sinh cấu trúc "ác ý" (adversarial structures) để đánh lừa các thuật toán sai logic (bắt lỗi WA).
                   Hãy tự động nhận diện dạng bài tập và áp dụng cấu trúc bẫy tương ứng:
                   - Bài toán Cây/LCA: Luôn tạo đồ thị dạng CHỮ V (nhánh rẽ), hình sao, hoặc đường thẳng, sao cho đỉnh LCA của 2 truy vấn KHÔNG BAO GIỜ là node gốc (root).
                   - Đếm cặp nghịch thế (Inversion): In ra mảng giảm dần nghiêm ngặt.
                   - Bài toán Đồ thị / Đường đi ngắn nhất thông thường: Tạo đồ thị có trọng số âm (nếu cho phép), đồ thị dạng bánh xe, chu trình ẩn, hoặc các node không liên thông.
                   - Bài toán Xóa cạnh (Edge Deletion): BẮT BUỘC sinh đồ thị dạng Cây (Tree), Đường thẳng (Line Graph), hoặc đồ thị có các Cạnh Cầu (Bridges/Bottlenecks). Tuyệt đối không sinh đồ thị ngẫu nhiên chằng chịt. Phải sinh ra ít nhất 30% truy vấn xóa các cạnh xương sống để khi xóa 1 cạnh, khoảng cách tới các đỉnh phía sau PHẢI bị tăng lên hoặc ngắt kết nối hoàn toàn.
                   - Bài toán Mảng/Chuỗi: Tạo dữ liệu lặp lại tuần hoàn (ababab...), chuỗi Fibonacci, hoặc mảng chứa toàn bộ 1 giá trị ngoại trừ phần tử cuối cùng.
                
                4. RÀNG BUỘC LOGIC TRẠNG THÁI (STATEFUL CONSTRAINTS) - CỰC KỲ QUAN TRỌNG:
                   - BẮT BUỘC PHÂN TÍCH KỸ ĐỊNH DẠNG TRUY VẤN (QUERIES): Đọc kỹ Input Format. Nếu bài toán có nhiều loại truy vấn (ví dụ: loại 1 xóa cạnh, loại 2 tìm đường), SCRIPT CỦA BẠN PHẢI SINH RA TRỘN LẪN ĐẦY ĐỦ TẤT CẢ CÁC LOẠI TRUY VẤN. TUYỆT ĐỐI KHÔNG ĐƯỢC chỉ sinh ra một loại truy vấn duy nhất (như toàn loại 2 mà không có loại 1).
                   - NẾU bài toán có các truy vấn XÓA (OUT, DELETE, REMOVE) hoặc CẬP NHẬT: Python script CỦA BẠN PHẢI lưu vết các phần tử đang tồn tại (ví dụ: dùng set `active_elements` hoặc `active_edges`).
                   - Khi sinh truy vấn XÓA, BẮT BUỘC phải chọn ngẫu nhiên một phần tử hợp lệ từ tập `active_` đó. TUYỆT ĐỐI KHÔNG sinh truy vấn xóa một phần tử không tồn tại hoặc tính toán mã hóa id sai lệch khiến phần tử không thể bị xóa.
                   - ĐẢM BẢO TÍNH DUY NHẤT (NO DUPLICATES): TUYỆT ĐỐI KHÔNG sinh truy vấn THÊM (IN, ADD) một giá trị đã tồn tại trong tập active. Các phần tử trong tập hợp phải luôn khác nhau (distinct).
                
                5. OUTPUT: Print the generated input to Standard Output (Console).
                6. NO YAPPING: Return ONLY the Python 3 source code. Do NOT wrap it in markdown block quotes (```python). No explanations.
                """;
        String prompt = template.replace("{TITLE}", n(title)).replace("{DESC}", n(description))
                .replace("{INPUT}", n(inputFormat)).replace("{CONST}", n(constraints));
        return generateCodeWithCompileRetries(prompt, "python", "GENERATOR");
    }

    // ── Core AI call methods ───────────────────────────────────────────

    private static final String SYSTEM_PROMPT = """
            You are a strict and deterministic Competitive Programming Judge Backend.
            You must return ONLY raw source code that compiles and runs without errors.

            ABSOLUTE RULES:
            1. NO YAPPING: Return ONLY source code. No explanations, no comments about your approach, no markdown fences, no conversational text.
            2. The code MUST compile without ANY errors. Every variable must be declared before use.
            3. Every identifier must be a valid keyword or user-defined name. Do NOT invent fake keywords or macros.
            4. COMPATIBILITY RULE: Use ONLY standard library headers. For C++: <iostream>, <vector>, <algorithm>, <map>, <set>, <queue>, <stack>, <cmath>, <cstring>, <climits>, <string>, <numeric>, <functional>, <sstream>. 
               CRITICAL: NEVER use <bits/stdc++.h> because this system runs on macOS which does not support it.
            5. For C++: always include 'using namespace std;' or fully qualify std:: names.
            6. For Java: the public class MUST be named 'Main'.
            7. Do NOT output any text before or after the source code.
            8. STRICT FORMATTING: The code must follow the output format specification EXACTLY. If the problem says output one number per line, output EXACTLY one number per line. ZERO tolerance for format deviations.
            9. ANTI-RE RULES (Defensive Programming): To prevent Runtime Errors on adversarial testcases, you MUST strictly follow these rules:
               - Rule 1: Always check if collections are empty before popping/erasing (e.g., if(!q.empty()) q.pop();) and check iterators (if(it != s.end())).
               - Rule 2: NEVER erase elements from set/map/vector while iterating over them. For MEDIAN or ORDER STATISTICS, NEVER use manual iterators with std::multiset (high RE risk). NEVER use PBDS (ext/pb_ds) because it does not compile on macOS. You MUST use two std::priority_queue (max-heap and min-heap) combined with a Lazy Deletion mechanism (e.g., unordered_map to count pending deletions).
               - Rule 3: Prevent memory/stack limits: NO deep recursion (use Stack/BFS instead of recursive DFS). NO huge static arrays inside functions (use global arrays or std::vector).
               - Rule 4: Always catch division by zero (check b != 0 before a % b). Use .at(i) instead of [i] for vector element access to catch out_of_bounds early.
               - Rule 5 (OUTPUT LIMIT): ONLY print output when the query type explicitly demands it (e.g., "MEDIAN", "QUERY", "GET"). NEVER print anything for update/insert/delete queries (like "IN" or "OUT"). This prevents corrupting the expected output.
               - Rule 4: Always catch division by zero (check b != 0 before a % b). Use .at(i) instead of [i] for vector element access to catch out_of_bounds early.
            """;

    private AiResponseDTO callAiForTestcases(String problemDescription, int count, TestcasePromptMode mode) {
        try {
            String systemContent = mode == TestcasePromptMode.METADATA_ONLY
                    ? """
                    You are a strict and deterministic ICPC Problem Setter.
                    Your ONLY task is to extract metadata and understanding from the problem description.
                    
                    CRITICAL RULES:
                    1. NO YAPPING: Return ONLY valid JSON.
                    2. SMALL SCALE: Keep every size parameter below 100.
                    3. STRICT FORMAT: Follow the input format specification EXACTLY.
                    4. ZERO TOLERANCE FOR HALLUCINATIONS: No conversations, just JSON.
                    5. Return valid JSON only. If a custom checker is required, return Java source for:
                    public class Checker {
                        public static boolean check(String input, String expectedOutput, String actualOutput) { ... }
                    }
                    Otherwise return an empty string for checker_code.
                    """
                    : """
                    You are a strict and deterministic Competitive Programming Judge Backend.
                    Your ONLY task is to generate testcases with EXACT expected outputs.

                    CRITICAL RULES:
                    1. NO YAPPING: Return ONLY valid JSON. No explanations, no markdown.
                    2. STRICT FORMATTING: Follow the output format EXACTLY as specified in the problem.
                    3. LINE BY LINE: If the problem asks for Q queries, output EXACTLY Q answers.
                    4. ZERO TOLERANCE FOR HALLUCINATIONS: Do not guess. Evaluate logically.
                    5. Return valid JSON only. If a custom checker is needed, return Java source for:
                    public class Checker {
                        public static boolean check(String input, String expectedOutput, String actualOutput) { ... }
                    }
                    Otherwise return an empty string for checker_code.
                    """;

            String userPrompt = mode == TestcasePromptMode.METADATA_ONLY
                    ? buildUserPromptMetadataOnly(problemDescription)
                    : buildUserPrompt(problemDescription, count);

            String rawResponse;
            if ("ollama".equalsIgnoreCase(provider)) {
                rawResponse = ollamaChatService.chatForJson(systemContent, userPrompt);
            } else {
                rawResponse = geminiChatService.chatForJson(systemContent, userPrompt);
            }
            String cleaned = cleanJsonResponse(rawResponse);

            try {
                return objectMapper.readValue(cleaned, AiResponseDTO.class);
            } catch (Exception jsonEx) {
                // --- IN RA ĐỂ DEBUG CHÍNH XÁC AI TRẢ VỀ GÌ THEO GỢI Ý ---
                System.err.println("=== ERROR: AI RETURNED INVALID JSON ===");
                System.err.println("RAW RESPONSE: " + rawResponse);
                System.err.println("CLEANED RESPONSE: " + cleaned);
                System.err.println("ERROR MESSAGE: " + jsonEx.getMessage());
                System.err.println("========================================");

                AiResponseDTO salvaged = salvagePartialResponse(cleaned);
                if (salvaged.getTestcases() != null && !salvaged.getTestcases().isEmpty()) {
                    System.out.println("INFO: Salvaged " + salvaged.getTestcases().size() + " valid testcase(s).");
                    return salvaged;
                }
                return new AiResponseDTO(); // Fallback empty
            }
        } catch (Exception e) {
            throw new RuntimeException("Failed to generate test cases: " + e.getMessage(), e);
        }
    }

    private String generateCodeInternal(String title, String description, String inputFormat, String outputFormat, String constraints, String language, String targetVerdict) {
        return generateCodeInternal(title, description, inputFormat, outputFormat, constraints, language, targetVerdict, null);
    }

    private String generateCodeInternal(String title, String description, String inputFormat, String outputFormat, String constraints, String language, String targetVerdict, String sampleIO) {
        String normalizedLanguage = normalizeLanguage(language);
        String engineHints = icpcPromptAugmentation ? icpcPromptAugmenter.augmentForCode(title, description, inputFormat, outputFormat, constraints) : "";
        String prompt;
        if ("WA".equals(targetVerdict)) {
            prompt = buildWrongAnswerCodePrompt(title, description, inputFormat, outputFormat, constraints, normalizedLanguage, engineHints, sampleIO);
        } else if ("TLE".equals(targetVerdict)) {
            prompt = buildTimeLimitExceededCodePrompt(title, description, inputFormat, outputFormat, constraints, normalizedLanguage, engineHints, sampleIO);
        } else {
            prompt = buildAcceptedCodePrompt(title, description, inputFormat, outputFormat, constraints, normalizedLanguage, engineHints, sampleIO);
        }
        return generateCodeWithCompileRetries(prompt, normalizedLanguage, targetVerdict);
    }

    private String generateCodeWithCompileRetries(String prompt, String normalizedLanguage, String targetVerdict) {
        final int MAX_ATTEMPTS = 4;
        String lastCode = null;
        String lastCompileError = null;

        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                String currentPrompt;
                if (attempt == 1 || lastCompileError == null) {
                    currentPrompt = prompt;
                } else {
                    currentPrompt = "The previous code you generated had compilation errors:\n\n"
                            + lastCompileError + "\n\n"
                            + "Fix ALL compilation errors and return the corrected, complete source code.\n"
                            + "Return ONLY the fixed source code, no explanations.\n\n"
                            + "Original request:\n" + prompt;
                }

                String raw;
                if ("ollama".equalsIgnoreCase(provider)) {
                    raw = ollamaChatService.chat(SYSTEM_PROMPT, currentPrompt);
                } else {
                    raw = geminiChatService.chat(SYSTEM_PROMPT, currentPrompt);
                }
                lastCode = cleanCodeResponse(raw, normalizedLanguage);

                String compileError = tryCompileCode(lastCode, normalizedLanguage);
                if (compileError == null) {
                    System.out.println("INFO: Code generation succeeded on attempt " + attempt);
                    return lastCode;
                }

                lastCompileError = compileError;
                System.err.println("WARN: Generated code failed to compile (attempt " + attempt + "/" + MAX_ATTEMPTS + "): "
                        + compileError.substring(0, Math.min(200, compileError.length())));
            } catch (Exception e) {
                throw new RuntimeException("Failed to generate " + targetVerdict + " code: " + e.getMessage(), e);
            }
        }

        System.err.println("WARN: All " + MAX_ATTEMPTS + " code generation attempts produced compilation errors. Returning last attempt.");
        return lastCode;
    }

    // ── Prompt builders (unchanged) ────────────────────────────────────

    private String buildUserPrompt(String problemDescription, int count) {
        String promptHeader = (problemDescription == null || problemDescription.isBlank())
            ? "Analyze the provided image(s) to understand the competitive programming problem."
            : "Analyze the following competitive programming problem (and any provided images).";
        String descriptionContent = (problemDescription == null) ? "" : problemDescription;
        if (icpcPromptAugmentation) {
            descriptionContent = descriptionContent + icpcPromptAugmenter.augmentForTestcases(descriptionContent);
        }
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
                - EVERY TESTCASE MUST BE MATHEMATHICALLY AND LOGICALLY UNIQUE.
                - Limit the size of STRESS CASES to a maximum of 400 lines or 1500 elements.
                - NEVER use ellipses (...) or placeholders like "(etc)". PROVIDE THE FULL INPUT AND OUTPUT.
                - Return EXACTLY {COUNT} testcases in the 'testcases' array.
                - At least 70% of testcases must be hidden (is_sample=false).
                - KILLER TESTCASE (MANDATORY): Exactly one testcase MUST be a "KILLER" testcase where N (or the primary constraint) is exactly 100,000. Even if the problem description says N is smaller, you MUST scale it up to 100,000 for this specific testcase to challenge the algorithm's complexity.

                Return JSON with exactly this structure:
                {
                  "understanding": "Conceptual summary",
                  "input_format": "Detailed explanation",
                  "output_format": "Detailed explanation",
                  "constraints": "Plain string listing all constraints",
                  "checker_code": "Java source if needed",
                  "testcases": [
                    { "input": "FULL RAW INPUT", "expected_output": "FULL RAW OUTPUT", "is_sample": boolean }
                  ]
                }

                STRICT JSON RULES:
                - Return RAW JSON only. No markdown fences.
                - EVERY VALUE MUST BE A LITERAL PLAIN STRING.
                - NO code expressions, concat, or .repeat().
                - NO trailing commas.
                """;
        return template.replace("{HEADER}", promptHeader)
                       .replace("{DESCRIPTION}", descriptionContent)
                       .replace("{COUNT}", String.valueOf(count));
    }

    private String buildUserPromptMetadataOnly(String problemDescription) {
        String promptHeader = (problemDescription == null || problemDescription.isBlank())
                ? "Infer the task from any context given."
                : "Analyze the following competitive programming problem.";
        String descriptionContent = (problemDescription == null) ? "" : problemDescription;
        if (icpcPromptAugmentation) {
            descriptionContent = descriptionContent + icpcPromptAugmenter.augmentForTestcases(descriptionContent);
        }
        String template = """
                {HEADER}

                Problem Description:
                {DESCRIPTION}

                Extract the metadata for this problem.
                Do NOT generate any testcases.

                Rules:
                - CRITICAL FORMAT RULE: Follow the input/output format specification EXACTLY as described.

                Return JSON only:
                {
                  "understanding": "short summary",
                  "input_format": "string",
                  "output_format": "string",
                  "constraints": "string",
                  "checker_code": ""
                }

                STRICT: raw JSON, no markdown, no trailing commas, literal strings only.
                """;
        return template.replace("{HEADER}", promptHeader)
                .replace("{DESCRIPTION}", descriptionContent);
    }

    private String buildAcceptedCodePrompt(String title, String description, String inputFormat, String outputFormat, String constraints, String language, String engineHints, String sampleIO) {
        String template = """
                Đóng vai trò là một Chuyên gia Lập trình thi đấu (Competitive Programming Expert).
                Write a correct, accepted competitive-programming solution in {LANG}.

                Problem title: {TITLE}
                Description: {DESC}
                Input format: {INPUT}
                Output format: {OUTPUT}
                Constraints: {CONST}
                {HINTS}
                {SAMPLE_IO}

                STRICT RULES:
                - Return ONLY source code. No explanations.
                - The code MUST compile and run without ANY errors.
                - Read from standard input, write to standard output.
                - For Java: the public class MUST be named 'Main'.
                - If SAMPLE I/O is provided above, your code MUST produce EXACTLY the same output for the given input. Match every line, every space, every newline precisely.

                BẠN BẮT BUỘC PHẢI TUÂN THỦ NGHIÊM NGẶT 4 NGUYÊN TẮC "LẬP TRÌNH PHÒNG THỦ" SAU ĐÂY ĐỂ TRÁNH CE, RE, WA ẢO:
                
                1. BẢO ĐẢM TÍNH TƯƠNG THÍCH MÔI TRƯỜNG (Chống lỗi CE):
                - Chỉ sử dụng các thư viện chuẩn của C++ (STL).
                - Tuyệt đối KHÔNG sử dụng các thư viện phụ thuộc GNU/GCC như PBDS (#include <ext/pb_ds/...>) hay các lệnh #pragma GCC optimize vì hệ thống Sandbox có thể sử dụng Clang++.
                - KHÔNG dùng <bits/stdc++.h>.
                
                2. AN TOÀN CON TRỎ & CẤU TRÚC DỮ LIỆU ĐỘNG (Chống lỗi RE/WA):
                - Khi làm việc với các bài toán yêu cầu thêm/xóa liên tục (như bài toán Trung vị - Median), TUYỆT ĐỐI KHÔNG dùng iterator kết hợp với lệnh erase() trong std::set hay std::multiset để tránh lỗi vô hiệu hóa con trỏ (Iterator Invalidation) khi xóa các giá trị trùng lặp.
                - Bắt buộc dùng kỹ thuật 'Lazy Deletion' (Xóa lười): Sử dụng std::priority_queue kết hợp với std::unordered_map (hoặc mảng đếm) để đánh dấu phần tử đã bị xóa, và chỉ thực sự pop() khi phần tử đó trồi lên đỉnh Heap.
                
                3. QUẢN LÝ BỘ NHỚ VÀ NGĂN XẾP CHẶT CHẼ (Chống lỗi RE/MLE):
                - Không bao giờ khai báo mảng tĩnh kích thước lớn (Ví dụ: int a[100000]) bên trong các hàm cục bộ như main(). Bắt buộc khai báo ở phạm vi toàn cục (Global) hoặc sử dụng std::vector để cấp phát trên vùng nhớ Heap.
                - Khử đệ quy tối đa: Tránh các thuật toán đệ quy sâu (như DFS trên đồ thị dạng đường thẳng > 10^5 đỉnh) để ngăn chặn Stack Overflow. Hãy ưu tiên dùng vòng lặp, BFS hoặc Stack thủ công.
                
                4. PHÒNG THỦ NGOẠI LỆ & TỐI ƯU I/O (Chống lỗi TLE/RE):
                - Luôn kiểm tra tập hợp khác rỗng (if (!q.empty())) trước khi thực hiện bất kỳ lệnh .top(), .front(), hoặc .pop() nào.
                - Luôn ép kiểu long long cho các biến tính tổng, tích, trung vị hoặc khi xử lý các giá trị có khả năng >= 10^9 để tránh tràn số int 32-bit.
                - Bắt buộc sử dụng Fast I/O: ios::sync_with_stdio(false); cin.tie(nullptr); và sử dụng \\n thay vì endl để tránh nghẽn bộ đệm.

                PERFORMANCE: Match optimal complexity implied by constraints. If N >= 10,000, an O(N^2) algorithm is STRICTLY FORBIDDEN.
                """;
        String sampleBlock = (sampleIO != null && !sampleIO.isBlank()) ? "\n--- SAMPLE I/O (your code MUST match this output format EXACTLY) ---\n" + sampleIO : "";
        return template.replace("{LANG}", language).replace("{TITLE}", n(title)).replace("{DESC}", n(description))
                .replace("{INPUT}", n(inputFormat)).replace("{OUTPUT}", n(outputFormat))
                .replace("{CONST}", n(constraints)).replace("{HINTS}", n(engineHints))
                .replace("{SAMPLE_IO}", sampleBlock);
    }

    private String buildWrongAnswerCodePrompt(String title, String description, String inputFormat, String outputFormat, String constraints, String language, String engineHints, String sampleIO) {
        String template = """
                Write an INCORRECT competitive-programming solution in {LANG} that will result in WRONG ANSWER (WA).

                Problem title: {TITLE}
                Description: {DESC}
                Input format: {INPUT}
                Output format: {OUTPUT}
                Constraints: {CONST}
                {HINTS}
                {SAMPLE_IO}

                STRICT RULES:
                - Return ONLY source code. The code MUST compile and run without errors.
                - Implement a PLAUSIBLE but wrong algorithm (wrong mod, greedy instead of DP, overflow, off-by-one).
                - The output FORMAT must match the expected format exactly (same number of lines, same structure). Only the VALUES should be wrong.
                - Do NOT use random output, sleep, or infinite loops.
                - For Java: the public class MUST be named 'Main'.
                """;
        String sampleBlock = (sampleIO != null && !sampleIO.isBlank()) ? "\n--- SAMPLE I/O (match this output FORMAT exactly, but produce wrong VALUES) ---\n" + sampleIO : "";
        return template.replace("{LANG}", language).replace("{TITLE}", n(title)).replace("{DESC}", n(description))
                .replace("{INPUT}", n(inputFormat)).replace("{OUTPUT}", n(outputFormat))
                .replace("{CONST}", n(constraints)).replace("{HINTS}", n(engineHints))
                .replace("{SAMPLE_IO}", sampleBlock);
    }

    private String buildTimeLimitExceededCodePrompt(String title, String description, String inputFormat, String outputFormat, String constraints, String language, String engineHints, String sampleIO) {
        String template = """
                Write an INEFFICIENT competitive-programming solution in {LANG} that will result in TIME LIMIT EXCEEDED (TLE).

                Problem title: {TITLE}
                Description: {DESC}
                Input format: {INPUT}
                Output format: {OUTPUT}
                Constraints: {CONST}
                {HINTS}
                {SAMPLE_IO}

                STRICT RULES:
                - Return ONLY source code. The code MUST compile and run without errors.
                - STRATEGY FOR TLE: Viết code có thuật toán đúng nhưng hãy "đốt thời gian" để chắc chắn gây ra TLE. 
                  QUAN TRỌNG: Để tránh trình biên dịch (g++) tối ưu hóa xóa bỏ code thừa, bạn PHẢI:
                  1. Sử dụng từ khóa 'volatile' cho biến dummy (ví dụ: volatile long long dummy = 0;).
                  2. Sử dụng vòng lặp cực lớn (ví dụ: 2e9 vòng lặp).
                  3. Phải sử dụng biến dummy ở cuối chương trình (ví dụ: if (dummy == -1) cout << dummy;) để Compiler không thể xóa vòng lặp.
                - LOGICAL CORRECTNESS: The code MUST be logically 100% correct. It must produce the EXACT same output as the optimal solution for any valid input.
                - If SAMPLE I/O is provided above, your code MUST produce EXACTLY the same output for the given sample input. Match every line, every space, every newline precisely.
                - No sleep/busy-wait. Slowness must come from real algorithmic complexity.
                - For Java: the public class MUST be named 'Main'.
                """;
        String sampleBlock = (sampleIO != null && !sampleIO.isBlank()) ? "\n--- SAMPLE I/O (your code MUST match this output EXACTLY) ---\n" + sampleIO : "";
        return template.replace("{LANG}", language).replace("{TITLE}", n(title)).replace("{DESC}", n(description))
                .replace("{INPUT}", n(inputFormat)).replace("{OUTPUT}", n(outputFormat))
                .replace("{CONST}", n(constraints)).replace("{HINTS}", n(engineHints))
                .replace("{SAMPLE_IO}", sampleBlock);
    }

    private static String n(String s) { return s == null ? "" : s; }

    private String normalizeLanguage(String language) {
        return switch (language.toLowerCase(Locale.ROOT)) {
            case "cpp" -> "cpp";
            case "java" -> "java";
            case "python" -> "python";
            default -> throw new IllegalArgumentException("Unsupported language: " + language);
        };
    }

    // ── Code cleaning & compile check (unchanged) ──────────────────────

    private String cleanCodeResponse(String responseText, String language) {
        if (responseText == null) return "";
        String cleaned = responseText.replaceAll("(?is)<think>.*?</think>", "").trim();
        java.util.regex.Pattern pattern = java.util.regex.Pattern.compile("(?s)```(?:" + language + ")?\\n?(.*?)```");
        java.util.regex.Matcher matcher = pattern.matcher(cleaned);
        if (matcher.find()) return matcher.group(1).trim();
        cleaned = cleaned.replace("```" + language, "").replace("```", "").trim();
        if ("cpp".equals(language) && !cleaned.startsWith("#") && cleaned.contains("#include")) {
            cleaned = cleaned.substring(cleaned.indexOf("#include"));
        } else if ("java".equals(language) && !cleaned.startsWith("import") && !cleaned.startsWith("public") && !cleaned.startsWith("class")) {
            int idx = cleaned.indexOf("import ");
            if (idx == -1) idx = cleaned.indexOf("public class");
            if (idx == -1) idx = cleaned.indexOf("class ");
            if (idx > 0) cleaned = cleaned.substring(idx);
        }
        return cleaned;
    }

    private String tryCompileCode(String code, String language) {
        if ("python".equals(language)) return tryCompileWithCommand(code, "main.py", "python3", "-m", "py_compile", "main.py");
        else if ("cpp".equals(language)) return tryCompileWithCommand(code, "main.cpp", "g++", "main.cpp", "-o", "main.exe", "-fsyntax-only", "-I.");
        else if ("java".equals(language)) return tryCompileWithCommand(code, "Main.java", "javac", "Main.java");
        return null;
    }

    private String tryCompileWithCommand(String code, String fileName, String... command) {
        java.nio.file.Path dirPath = java.nio.file.Paths.get("compile_check_" + java.util.UUID.randomUUID());
        try {
            java.nio.file.Files.createDirectories(dirPath);
            java.io.File dirFile = dirPath.toFile();
            java.nio.file.Files.writeString(new java.io.File(dirFile, fileName).toPath(), code);
            
            // Mac Compatibility: copy bits folder if it exists in root
            File bitsSource = new File("bits");
            if (bitsSource.exists() && bitsSource.isDirectory()) {
                File bitsTarget = new File(dirFile, "bits");
                bitsTarget.mkdirs();
                File header = new File(bitsSource, "stdc++.h");
                if (header.exists()) {
                    java.nio.file.Files.copy(header.toPath(), new File(bitsTarget, "stdc++.h").toPath());
                }
            }

            ProcessBuilder pb = new ProcessBuilder(command);
            pb.directory(dirFile);
            pb.redirectErrorStream(true);
            Process process = pb.start();
            boolean finished = process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS);
            if (!finished) { process.destroyForcibly(); return "Compilation timed out."; }
            if (process.exitValue() == 0) return null;
            try (java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(process.getInputStream()))) {
                StringBuilder sb = new StringBuilder();
                String line; int lines = 0;
                while ((line = reader.readLine()) != null && lines < 30) { sb.append(line).append("\n"); lines++; }
                return sb.toString().trim();
            }
        } catch (Exception e) { return null; }
        finally { deleteDirectory(dirPath.toFile()); }
    }

    private void deleteDirectory(java.io.File file) {
        if (file.isDirectory()) { java.io.File[] entries = file.listFiles(); if (entries != null) for (java.io.File entry : entries) deleteDirectory(entry); }
        file.delete();
    }

    // ── JSON cleaning & salvage (kept for robustness) ──────────────────

    private String cleanJsonResponse(String rawResponse) {
        if (rawResponse == null) return "";
        String cleaned = rawResponse.trim();

        if (cleaned.startsWith("```json")) {
            cleaned = cleaned.substring(7);
        } else if (cleaned.startsWith("```")) {
            cleaned = cleaned.substring(3);
        }
        if (cleaned.endsWith("```")) {
            cleaned = cleaned.substring(0, cleaned.length() - 3);
        }
        cleaned = cleaned.trim();

        int firstBrace = cleaned.indexOf('{');
        int firstBracket = cleaned.indexOf('[');
        int start = -1;
        if (firstBrace != -1 && (firstBracket == -1 || firstBrace < firstBracket)) {
            start = firstBrace;
        } else {
            start = firstBracket;
        }

        int lastBrace = cleaned.lastIndexOf('}');
        int lastBracket = cleaned.lastIndexOf(']');
        int end = Math.max(lastBrace, lastBracket);

        if (start != -1 && end != -1 && end > start) {
            return repairTruncatedJson(cleaned.substring(start, end + 1));
        }

        return start == -1 ? "{}" : repairTruncatedJson(cleaned.substring(start));
    }

    private String repairTruncatedJson(String json) {
        int openBraces = 0, openBrackets = 0;
        boolean inString = false;
        StringBuilder repaired = new StringBuilder();
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '\"' && (i == 0 || json.charAt(i - 1) != '\\')) inString = !inString;
            if (!inString) {
                if (c == '{') openBraces++; else if (c == '}') openBraces--;
                else if (c == '[') openBrackets++; else if (c == ']') openBrackets--;
            }
            repaired.append(c);
        }
        if (inString) repaired.append('\"');
        if (openBrackets > 0) { String cur = repaired.toString().trim(); if (!cur.endsWith("}") && !cur.endsWith("]")) repaired.append("}"); while (openBrackets-- > 0) repaired.append("]"); }
        while (openBraces-- > 0) repaired.append("}");
        return repaired.toString();
    }

    private AiResponseDTO salvagePartialResponse(String rawResponse) {
        AiResponseDTO dto = new AiResponseDTO();
        java.util.List<AiResponseDTO.TestCaseDTO> valid = new java.util.ArrayList<>();
        dto.setUnderstanding(extractStringField(rawResponse, "understanding"));
        dto.setInputFormat(extractStringField(rawResponse, "input_format"));
        dto.setOutputFormat(extractStringField(rawResponse, "output_format"));
        dto.setConstraints(extractStringField(rawResponse, "constraints"));
        dto.setCheckerCode(extractStringField(rawResponse, "checker_code"));
        int arrayStart = rawResponse.indexOf("\"testcases\"");
        if (arrayStart == -1) { dto.setTestcases(valid); return dto; }
        int bracketOpen = rawResponse.indexOf('[', arrayStart);
        if (bracketOpen == -1) { dto.setTestcases(valid); return dto; }
        int pos = bracketOpen + 1;
        while (pos < rawResponse.length()) {
            while (pos < rawResponse.length() && (rawResponse.charAt(pos) == ',' || Character.isWhitespace(rawResponse.charAt(pos)))) pos++;
            if (pos >= rawResponse.length() || rawResponse.charAt(pos) == ']') break;
            if (rawResponse.charAt(pos) != '{') { pos++; continue; }
            int depth = 0; boolean inStr = false; int start2 = pos;
            for (int i = pos; i < rawResponse.length(); i++) {
                char c = rawResponse.charAt(i);
                if (c == '\"' && (i == 0 || rawResponse.charAt(i - 1) != '\\')) inStr = !inStr;
                if (!inStr) { if (c == '{') depth++; else if (c == '}') { depth--; if (depth == 0) { pos = i + 1; break; } } }
                if (i == rawResponse.length() - 1) pos = rawResponse.length();
            }
            String objStr = rawResponse.substring(start2, pos);
            if (objStr.contains(".repeat(") || objStr.contains("\" +") || objStr.contains("+ \"")) continue;
            try {
                AiResponseDTO.TestCaseDTO tc = objectMapper.readValue(objStr, AiResponseDTO.TestCaseDTO.class);
                if (tc.getInput() != null && !tc.getInput().isBlank()) valid.add(tc);
            } catch (Exception ignored) {}
        }
        dto.setTestcases(valid);
        return dto;
    }

    private String extractStringField(String json, String fieldName) {
        String key = "\"" + fieldName + "\"";
        int idx = json.indexOf(key);
        if (idx == -1) return null;
        int colon = json.indexOf(':', idx + key.length());
        if (colon == -1) return null;
        int valStart = colon + 1;
        while (valStart < json.length() && Character.isWhitespace(json.charAt(valStart))) valStart++;
        if (valStart >= json.length() || json.charAt(valStart) != '\"') return null;
        valStart++;
        StringBuilder sb = new StringBuilder();
        for (int i = valStart; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '\\' && i + 1 < json.length()) { sb.append(json.charAt(i + 1)); i++; continue; }
            if (c == '\"') break;
            sb.append(c);
        }
        return sb.toString();
    }
}
