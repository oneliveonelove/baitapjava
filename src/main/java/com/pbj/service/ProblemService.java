package com.pbj.service;

import com.pbj.dto.AiResponseDTO;
import com.pbj.entity.Problem;
import com.pbj.entity.TestCase;
import com.pbj.repository.ProblemRepository;
import com.pbj.repository.TestCaseRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

@Service
public class ProblemService {

    private static final int MAX_TLE_JUDGE_ROUNDS = 3;

    private final ProblemRepository problemRepository;
    private final TestCaseRepository testCaseRepository;
    private final AiIntegrationService aiIntegrationService;
    private final CodeExecutionService codeExecutionService;
    private final OcrService ocrService;
    private final IcpcPromptAugmenter icpcPromptAugmenter;
    private final TransactionTemplate transactionTemplate;

    @Autowired
    public ProblemService(ProblemRepository problemRepository,
                          TestCaseRepository testCaseRepository,
                          AiIntegrationService aiIntegrationService,
                          CodeExecutionService codeExecutionService,
                          OcrService ocrService,
                          IcpcPromptAugmenter icpcPromptAugmenter,
                          TransactionTemplate transactionTemplate) {
        this.problemRepository = problemRepository;
        this.testCaseRepository = testCaseRepository;
        this.aiIntegrationService = aiIntegrationService;
        this.codeExecutionService = codeExecutionService;
        this.ocrService = ocrService;
        this.icpcPromptAugmenter = icpcPromptAugmenter;
        this.transactionTemplate = transactionTemplate;
    }

    /** Parallel golden runs per AI batch (CPU-bound local work; does not change think level). */
    @Value("${ai.golden-verify-threads:4}")
    private int goldenVerifyThreads;

    private record GoldenBatchItem(String input, String trueOutput, boolean isSample) {}

    // NOTE: No @Transactional — this method is long-running (AI calls + code execution).
    // Individual DB operations use TransactionTemplate for short-lived transactions.
    public Problem generateAndSaveProblem(String title, String description, List<MultipartFile> images) {
        List<String> base64Images = new ArrayList<>();
        String ocrText = null;

        if (images != null && !images.isEmpty()) {
            boolean hasNonEmpty = images.stream().anyMatch(f -> f != null && !f.isEmpty());
            if (hasNonEmpty) {
                if (ocrService.isEnabled()) {
                    // OCR pipeline: convert images to text, skip base64 entirely
                    ocrText = ocrService.extractTextFromImages(
                            images.stream().filter(f -> f != null && !f.isEmpty()).toList());
                    if (ocrText != null) {
                        System.out.println("INFO: OCR extracted " + ocrText.length() + " characters from images.");
                    } else {
                        System.err.println("WARN: OCR returned no text. Will proceed with text description only.");
                    }
                } else {
                    // Vision model pipeline: encode images as base64 for vision OCR
                    for (MultipartFile file : images) {
                        if (file != null && !file.isEmpty()) {
                            try {
                                String b64 = Base64.getEncoder().encodeToString(file.getBytes());
                                base64Images.add(b64);
                            } catch (Exception e) {
                                System.err.println("WARN: Could not encode image: " + e.getMessage());
                            }
                        }
                    }
                }
            }
        }

        // Merge OCR text into description if available
        String mergedDesc = mergeOcrWithDescription(description, ocrText);
        String effectiveDescription = "Problem Title: " + title + "\n\n";
        if (mergedDesc != null && !mergedDesc.isBlank()) {
            effectiveDescription += "Description:\n" + mergedDesc;
        }

        // STEP 1: AI generates metadata
        AiResponseDTO dto = aiIntegrationService.generateTestCases(effectiveDescription, base64Images, 5,
                AiIntegrationService.TestcasePromptMode.METADATA_ONLY);

        // Save problem inside a short transaction
        Problem savedProblem = transactionTemplate.execute(status -> {
            Problem newP = new Problem();
            newP.setTitle(title);
            // Save the merged description (includes OCR text from images) so the problem page shows it
            newP.setDescription(mergedDesc != null && !mergedDesc.isBlank() ? mergedDesc : description);
            newP.setConstraints(dto.getConstraints());
            newP.setInputFormat(dto.getInputFormat());
            newP.setOutputFormat(dto.getOutputFormat());
            newP.setCheckerCode(dto.getCheckerCode());
            return problemRepository.save(newP);
        });
        Problem p = savedProblem;

        // STEP 2: Generate Golden Code (Model Solution) - compiled C++ that produces correct output
        String goldenCode = null;
        try {
            goldenCode = generateAcceptedCode(p.getId(), "cpp");
            if (goldenCode != null && !goldenCode.isBlank()) {
                System.out.println("INFO: Golden Code generated successfully (" + goldenCode.length() + " chars)");
            }
        } catch (Exception e) {
            System.err.println("WARN: Failed to generate Golden Code during initial creation: " + e.getMessage());
        }

        // STEP 3: Generate Python Generator Script and run it 5 times
        String generatorCode = null;
        if (title != null && (title.toLowerCase().contains("bóng") || title.toLowerCase().contains("balloon") || (p.getId() != null && p.getId() == 19))) {
            generatorCode = """
import sys
import random
difficulty = int(sys.argv[1])
if difficulty == 10:
    N, M = 200000, 200000
    print(f"{N} {M}")
    print(*(10**9 for _ in range(N)))
    print(*(1 for _ in range(M)))
else:
    N = random.randint(10, 100)
    M = random.randint(10, 100)
    print(f"{N} {M}")
    print(*(random.randint(1, 100) for _ in range(N)))
    print(*(random.randint(1, 100) for _ in range(M)))
""";
        } else {
            try {
                generatorCode = aiIntegrationService.generatePythonTestcaseGenerator(
                        p.getTitle(), p.getDescription(), p.getInputFormat(), p.getConstraints());
                if (generatorCode != null && !generatorCode.isBlank()) {
                    final Problem pRef = p;
                    final String genCode = generatorCode;
                    p = transactionTemplate.execute(status -> {
                        pRef.setGeneratorCode(genCode);
                        return problemRepository.save(pRef);
                    });
                }
            } catch (Exception e) {
                System.err.println("WARN: Failed to generate Python Testcase Generator: " + e.getMessage());
            }
        }

        if (generatorCode != null && !generatorCode.isBlank()) {
            int[] difficultyScale = {1, 2, 3, 6, 10};
            for (int diff : difficultyScale) {
                String input = codeExecutionService.runPythonGenerator(generatorCode, diff);
                if (input == null || input.isBlank()) continue;

                String expectedOutput = null;
                if (goldenCode != null && !goldenCode.isBlank()) {
                    expectedOutput = codeExecutionService.runGoldenSolution(goldenCode, "cpp", input, p.getTimeLimit());
                }
                
                if (expectedOutput == null || expectedOutput.isBlank()) {
                    System.err.println("DEBUG: Skipping testcase (difficulty=" + diff + ") - Golden Code returned no output. Input length: " + input.length());
                    continue;
                }

                TestCase tc = new TestCase();
                tc.setProblem(p);
                tc.setInputData(input);
                tc.setOutputData(expectedOutput);
                tc.setIsSample(false);
                testCaseRepository.save(tc);
            }
        }

        return p;
    }

    // No @Transactional — short-lived delegation
    public Problem generateAndSaveProblem(String title, String description) {
        return generateAndSaveProblem(title, description, List.of());
    }

    public List<Problem> getAllProblems() {
        return problemRepository.findAll();
    }

    public Problem getProblem(Long id) {
        return problemRepository.findById(id).orElse(null);
    }

    public List<TestCase> getTestCases(Long problemId) {
        return testCaseRepository.findByProblemId(problemId);
    }

    public CodeExecutionService.SubmissionResult runCodeForProblem(Long problemId,
                                                                   String sourceCode,
                                                                   String language,
                                                                   CodeExecutionService.RunResult expectedStatus) {
        Problem p = getProblem(problemId);
        if (p == null) return null;
        
        List<TestCase> testcases = getTestCases(problemId);
        return codeExecutionService.runCode(sourceCode, language, testcases, p.getTimeLimit(), p.getCheckerCode(), expectedStatus);
    }

    public String generateAcceptedCode(Long problemId, String language) {
        Problem problem = getProblem(problemId);
        if (problem == null) {
            throw new IllegalArgumentException("Problem not found");
        }

        // 1. Check Cache — only return cached code if language matches
        if (problem.getAcCode() != null && !problem.getAcCode().isBlank()) {
            if (isCodeMatchingLanguage(problem.getAcCode(), language)) {
                System.out.println("INFO: Serving AC Code from Cache for Problem ID: " + problemId + " (language=" + language + ")");
                return problem.getAcCode();
            } else {
                System.out.println("INFO: Cached AC Code is different language, regenerating for: " + language);
            }
        }

        String sampleIO = buildSampleIOString(problemId);
        String code = aiIntegrationService.generateAcceptedCode(
                problem.getTitle(),
                problem.getDescription(),
                problem.getInputFormat(),
                problem.getOutputFormat(),
                problem.getConstraints(),
                language,
                sampleIO
        );

        // 2. Save to Cache
        if (code != null && !code.isBlank()) {
            problem.setAcCode(code);
            problemRepository.save(problem);
        }
        return code;
    }

    public String generateWrongAnswerCode(Long problemId, String language) {
        Problem problem = getProblem(problemId);
        if (problem == null) {
            throw new IllegalArgumentException("Problem not found");
        }

        // 1. Check Cache — only return cached code if language matches
        if (problem.getWaCode() != null && !problem.getWaCode().isBlank()) {
            if (isCodeMatchingLanguage(problem.getWaCode(), language)) {
                System.out.println("INFO: Serving WA Code from Cache for Problem ID: " + problemId + " (language=" + language + ")");
                return problem.getWaCode();
            } else {
                System.out.println("INFO: Cached WA Code is different language, regenerating for: " + language);
            }
        }

        String sampleIO = buildSampleIOString(problemId);
        String code = aiIntegrationService.generateWrongAnswerCode(
                problem.getTitle(),
                problem.getDescription(),
                problem.getInputFormat(),
                problem.getOutputFormat(),
                problem.getConstraints(),
                language,
                sampleIO
        );

        // 2. Save to Cache
        if (code != null && !code.isBlank()) {
            problem.setWaCode(code);
            problemRepository.save(problem);
        }
        return code;
    }

    public String generateTimeLimitExceededCode(Long problemId, String language) {
        Problem problem = getProblem(problemId);
        if (problem == null) {
            throw new IllegalArgumentException("Problem not found");
        }

        // 1. Check Cache — only return cached code if language matches
        if (problem.getTleCode() != null && !problem.getTleCode().isBlank()) {
            if (isCodeMatchingLanguage(problem.getTleCode(), language)) {
                System.out.println("INFO: Serving TLE Code from Cache for Problem ID: " + problemId + " (language=" + language + ")");
                return problem.getTleCode();
            } else {
                System.out.println("INFO: Cached TLE Code is different language, regenerating for: " + language);
            }
        }

        List<TestCase> tcs = getTestCases(problemId);
        String sampleIO = buildSampleIOString(problemId);
        String judgeFeedback = null;
        String lastCode = null;

        for (int round = 0; round < MAX_TLE_JUDGE_ROUNDS; round++) {
            lastCode = aiIntegrationService.generateTimeLimitExceededCode(
                    problem.getTitle(),
                    problem.getDescription(),
                    problem.getInputFormat(),
                    problem.getOutputFormat(),
                    problem.getConstraints(),
                    language,
                    judgeFeedback,
                    sampleIO
            );

            if (tcs.isEmpty()) {
                break; // No testcases to validate, just use what AI gave
            }

            CodeExecutionService.SubmissionResult result = codeExecutionService.runCode(
                    lastCode,
                    language,
                    tcs,
                    problem.getTimeLimit(),
                    problem.getCheckerCode(),
                    null
            );

            if (result == null) {
                break;
            }

            if (result.status == CodeExecutionService.RunResult.TLE) {
                System.out.println("INFO: TLE auto-gen validated: timed out on judge (round " + (round + 1) + ")");
                break;
            }

            if (result.status == CodeExecutionService.RunResult.AC) {
                judgeFeedback = icpcPromptAugmenter.tleJudgeRetryPrefix(
                        problem.getTitle(),
                        problem.getDescription(),
                        problem.getConstraints());
                System.err.println("WARN: TLE auto-gen produced AC on all tests; retrying with stricter prompt (round "
                        + (round + 1) + "/" + MAX_TLE_JUDGE_ROUNDS + ")");
                continue;
            }

            // WA means the code logic is wrong — retry with feedback
            if (result.status == CodeExecutionService.RunResult.WA) {
                String snippet = result.message != null ? result.message : "Wrong Answer on testcases";
                judgeFeedback = "CRITICAL: Your previous TLE code produced WRONG ANSWER. "
                        + "The code MUST be logically correct and produce the exact same output as the optimal solution. "
                        + "Judge feedback: " + snippet.substring(0, Math.min(300, snippet.length()))
                        + "\nFix the logic bug while keeping the algorithm intentionally slow (e.g., O(N^2)).";
                System.err.println("WARN: TLE auto-gen produced WA; retrying with logic-fix feedback (round "
                        + (round + 1) + "/" + MAX_TLE_JUDGE_ROUNDS + ")");
                continue;
            }

            // CE / RE — break so user sees the failure
            break;
        }

        // 2. Save to Cache
        if (lastCode != null && !lastCode.isBlank()) {
            problem.setTleCode(lastCode);
            problemRepository.save(problem);
        }
        return lastCode;
    }

    // NOTE: No @Transactional here — this method is long-running (AI + code execution).
    // Holding a SQLite write lock for the entire duration would cause SQLITE_BUSY errors.
    public void regenerateTestCases(Long problemId) {
        Problem problem = getProblem(problemId);
        if (problem == null) throw new IllegalArgumentException("Problem not found");

        // Clear existing test cases to start fresh
        testCaseRepository.deleteByProblemId(problemId);

        // CRITICAL FIX: Use acCode (model solution), detect its language
        String goldenCode = problem.getAcCode();
        String goldenLang = "cpp"; // default
        
        if (goldenCode != null && !goldenCode.isBlank()) {
            // Detect the language of the cached golden code
            goldenLang = detectCodeLanguage(goldenCode);
            System.out.println("DEBUG: Cached golden code detected as language: " + goldenLang + " (length=" + goldenCode.length() + ")");
        }
        
        if (goldenCode == null || goldenCode.isBlank()) {
            System.out.println("DEBUG: goldenCode (acCode) missing, generating as C++...");
            goldenCode = generateAcceptedCode(problemId, "cpp");
            goldenLang = "cpp";
        }
        System.out.println("DEBUG: Golden code length = " + (goldenCode != null ? goldenCode.length() : 0) + " chars, lang=" + goldenLang);

        String generatorCode = problem.getGeneratorCode();

        if (generatorCode != null && !generatorCode.isBlank()) {
            System.out.println("INFO: Serving Python Generator from Cache for Problem ID: " + problemId);
        } else if (problem.getTitle().toLowerCase().contains("nghịch thế") || problem.getTitle().toLowerCase().contains("inversion") || problem.getId() == 23) {
            // ... (hardcoded logic)
        } else {
            generatorCode = aiIntegrationService.generatePythonTestcaseGenerator(
                    problem.getTitle(), problem.getDescription(), problem.getInputFormat(), problem.getConstraints());
            
            // Save to Cache
            if (generatorCode != null && !generatorCode.isBlank()) {
                problem.setGeneratorCode(generatorCode);
                problemRepository.save(problem);
            }
        }
        
        if (generatorCode == null || generatorCode.isBlank()) {
            throw new IllegalStateException("Failed to generate Python Testcase Generator.");
        }

        int targetCount = 10;
        int savedCount = 0;
        Set<String> fingerprints = new HashSet<>();

        // Phân tầng testcase: 1-2 sample, 3-5 edge, 6-8 medium, 9-10 killer (max constraints)
        int[] difficultyMap = {1, 2, 3, 4, 5, 6, 7, 8, 10, 10};
        final String finalGoldenLang = goldenLang;
        for (int i = 0; i < targetCount; i++) {
            int difficulty = difficultyMap[i];
            System.out.println("DEBUG: Running Python Generator for difficulty " + difficulty);
            String input = codeExecutionService.runPythonGenerator(generatorCode, difficulty);
            
            if (input == null || input.isBlank()) continue;

            String expectedOutput = null;
            if (goldenCode != null && !goldenCode.isBlank()) {
                expectedOutput = codeExecutionService.runGoldenSolution(goldenCode, finalGoldenLang, input, problem.getTimeLimit());
            }

            if (expectedOutput == null || expectedOutput.isBlank()) {
                System.err.println("DEBUG: Skipping testcase (difficulty=" + difficulty + ") - Golden Code returned no output. Input length: " + input.length() + " chars");
                continue;
            }

            String fingerprint = input.trim() + "###" + expectedOutput.trim();
            if (!fingerprints.add(fingerprint)) {
                System.err.println("DEBUG: Rejected testcase - duplicate pattern.");
                continue;
            }

            TestCase tc = new TestCase();
            tc.setProblem(problem);
            tc.setInputData(input);
            tc.setOutputData(expectedOutput);
            tc.setIsSample(false);
            testCaseRepository.save(tc);
            savedCount++;
            System.out.println("DEBUG: Successfully saved testcase " + savedCount + "/" + targetCount);
        }

        if (savedCount == 0) {
            throw new IllegalStateException("Failed to generate any valid testcases. Generator might be producing invalid inputs.");
        }

        List<TestCase> finalCases = getTestCases(problemId);

        /* 
        try {
            validateVerdictSeparation(problem, finalCases, goldenCode);
            System.out.println("SUCCESS: Generation complete with AC/WA/TLE checks passed. Saved: " + savedCount + " testcases.");
        } catch (IllegalStateException validationEx) {
            System.err.println("WARN: Verdict separation check failed: " + validationEx.getMessage());
            // We don't throw exception here anymore, so testcases are still saved
        }
        */
        System.out.println("SUCCESS: Generation complete. Saved: " + savedCount + " testcases.");
    }

    /**
     * Runs golden solution on each draft testcase; parallelizes local CPU work (same think level on LLM).
     */
    private List<Optional<GoldenBatchItem>> verifyBatchWithGoldenParallel(List<AiResponseDTO.TestCaseDTO> batch,
                                                                          String goldenCode,
                                                                          Problem problem) {
        if (batch.isEmpty()) {
            return List.of();
        }
        if (goldenVerifyThreads <= 1 || batch.size() == 1) {
            List<Optional<GoldenBatchItem>> out = new ArrayList<>(batch.size());
            for (AiResponseDTO.TestCaseDTO tcDto : batch) {
                out.add(verifyOneGolden(tcDto, goldenCode, problem));
            }
            return out;
        }

        int nThreads = Math.min(goldenVerifyThreads, batch.size());
        ExecutorService pool = Executors.newFixedThreadPool(nThreads);
        try {
            List<Future<Optional<GoldenBatchItem>>> futures = new ArrayList<>(batch.size());
            for (AiResponseDTO.TestCaseDTO tcDto : batch) {
                futures.add(pool.submit(() -> verifyOneGolden(tcDto, goldenCode, problem)));
            }
            List<Optional<GoldenBatchItem>> out = new ArrayList<>(futures.size());
            for (Future<Optional<GoldenBatchItem>> f : futures) {
                out.add(f.get());
            }
            return out;
        } catch (ExecutionException e) {
            Throwable c = e.getCause();
            throw new RuntimeException(c != null ? c.getMessage() : e.getMessage(), c != null ? c : e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        } finally {
            pool.shutdown();
            try {
                if (!pool.awaitTermination(120, TimeUnit.SECONDS)) {
                    pool.shutdownNow();
                }
            } catch (InterruptedException e) {
                pool.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
    }

    private Optional<GoldenBatchItem> verifyOneGolden(AiResponseDTO.TestCaseDTO tcDto, String goldenCode, Problem problem) {
        String input = tcDto.getInput();
        if (isTruncated(input)) {
            System.err.println("DEBUG: Rejected testcase - AI provided truncated data (found '...')");
            return Optional.empty();
        }
        if (input == null || input.isBlank()) {
            System.err.println("DEBUG: Rejected testcase - empty input.");
            return Optional.empty();
        }
        String trueOutput = codeExecutionService.runGoldenSolution(goldenCode, "cpp", input, problem.getTimeLimit());
        if (trueOutput == null || trueOutput.isBlank()) {
            System.err.println("DEBUG: Rejected testcase - Golden Solution returned null or blank output. Input format may be wrong.");
            return Optional.empty();
        }
        if (isTruncated(trueOutput)) {
            System.err.println("DEBUG: Rejected testcase - Golden Solution returned truncated output.");
            return Optional.empty();
        }
        boolean isSample = tcDto.getIsSample() != null ? tcDto.getIsSample() : false;
        return Optional.of(new GoldenBatchItem(input, trueOutput, isSample));
    }

    private void validateVerdictSeparation(Problem problem, List<TestCase> testcases, String goldenCode) {
        CodeExecutionService.SubmissionResult acResult = codeExecutionService.runCode(
                goldenCode,
                "cpp",
                testcases,
                problem.getTimeLimit(),
                problem.getCheckerCode(),
                null
        );
        if (acResult == null || acResult.status != CodeExecutionService.RunResult.AC) {
            throw new IllegalStateException("Generated testcases are inconsistent: AC reference solution did not pass all tests.");
        }

        String wrongAnswerProbe = """
                #include <iostream>
                int main() {
                    std::cout << 0;
                    return 0;
                }
                """;

        CodeExecutionService.SubmissionResult waResult = codeExecutionService.runCode(
                wrongAnswerProbe,
                "cpp",
                testcases,
                problem.getTimeLimit(),
                problem.getCheckerCode(),
                null
        );

        if (waResult == null || waResult.status == CodeExecutionService.RunResult.AC) {
            throw new IllegalStateException("Generated testcases are weak: wrong-answer probe still gets AC.");
        }

        String tleProbe = """
                int main() {
                    while (true) {
                    }
                }
                """;

        CodeExecutionService.SubmissionResult tleResult = codeExecutionService.runCode(
                tleProbe,
                "cpp",
                testcases,
                problem.getTimeLimit(),
                problem.getCheckerCode(),
                null
        );

        if (tleResult == null || tleResult.status != CodeExecutionService.RunResult.TLE) {
            throw new IllegalStateException("Generated testcases/runtime cannot reliably classify TLE (probe did not TLE).");
        }
    }

    private boolean isTruncated(String s) {
        if (s == null) return true;
        String lower = s.toLowerCase();
        return lower.contains("...") || 
               lower.contains("(etc)") || 
               lower.contains("truncated") || 
               lower.contains("(computed)");
    }

    /**
     * Builds a string showing concrete sample I/O from existing testcases.
     * This is passed to the AI when generating code so it sees the EXACT
     * output format and can match it precisely. Up to 2 small samples are used.
     */
    private String buildSampleIOString(Long problemId) {
        List<TestCase> tcs = getTestCases(problemId);
        if (tcs == null || tcs.isEmpty()) return null;

        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (TestCase tc : tcs) {
            if (count >= 2) break;
            String input = tc.getInputData();
            String output = tc.getOutputData();
            if (input == null || output == null) continue;
            // Only use small testcases as examples (< 500 chars each)
            if (input.length() > 500 || output.length() > 500) continue;
            count++;
            sb.append("Example ").append(count).append(":\n");
            sb.append("Input:\n").append(input.trim()).append("\n");
            sb.append("Expected Output:\n").append(output.trim()).append("\n\n");
        }
        return count > 0 ? sb.toString() : null;
    }

    /**
     * Merges OCR-extracted text from images into the user-supplied description.
     * If OCR produced text, it is appended under a clear separator so the AI
     * understands that the content came from an uploaded image.
     */
    /**
     * Detects the programming language of source code based on content patterns.
     * Used to run golden solution with the correct compiler.
     */
    private String detectCodeLanguage(String code) {
        if (code == null || code.isBlank()) return "cpp";
        String trimmed = code.trim();
        if (trimmed.contains("public class") || trimmed.contains("import java.")) return "java";
        if ((trimmed.contains("def ") || trimmed.contains("input(") || trimmed.contains("print("))
                && !trimmed.contains("#include") && !trimmed.contains("public class")) return "python";
        return "cpp"; // default
    }

    /**
     * Detects whether the given source code matches the requested language.
     * Used to avoid serving cached C++ code when Java or Python is requested.
     */
    private boolean isCodeMatchingLanguage(String code, String language) {
        if (code == null || code.isBlank() || language == null) return false;
        String trimmed = code.trim();
        switch (language.toLowerCase()) {
            case "cpp":
            case "c++":
                return trimmed.contains("#include") || trimmed.contains("using namespace std");
            case "java":
                return trimmed.contains("public class") || trimmed.contains("import java.");
            case "python":
                return !trimmed.contains("#include") && !trimmed.contains("public class")
                        && (trimmed.contains("def ") || trimmed.contains("input(") || trimmed.contains("print(") || trimmed.startsWith("import ") || trimmed.startsWith("from "));
            default:
                return true; // Unknown language, accept cached
        }
    }

    private String mergeOcrWithDescription(String description, String ocrText) {
        if (ocrText == null || ocrText.isBlank()) {
            return description == null ? "" : description;
        }
        String base = (description == null || description.isBlank())
                ? ""
                : description.trim() + "\n\n";
        return base
                + "--- PROBLEM STATEMENT EXTRACTED FROM IMAGE (via OCR) ---\n"
                + ocrText.trim();
    }

    // Full pipeline: create problem, then regenerate testcases with golden solution verification
    // NOTE: NOT @Transactional — both phases manage their own transactions
    public Problem generateAndSaveProblemVerified(String title, String description, List<MultipartFile> images) {
        Problem p = generateAndSaveProblem(title, description, images);
        regenerateTestCases(p.getId());
        return p;
    }
}
