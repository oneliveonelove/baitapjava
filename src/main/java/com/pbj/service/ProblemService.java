package com.pbj.service;

import com.pbj.dto.AiResponseDTO;
import com.pbj.entity.Problem;
import com.pbj.entity.TestCase;
import com.pbj.repository.ProblemRepository;
import com.pbj.repository.TestCaseRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class ProblemService {

    private final ProblemRepository problemRepository;
    private final TestCaseRepository testCaseRepository;
    private final AiIntegrationService aiIntegrationService;
    private final CodeExecutionService codeExecutionService;

    @Transactional
    public Problem generateAndSaveProblem(String title, String description, List<MultipartFile> images) {
        List<String> base64Images = new ArrayList<>();
        if (images != null) {
            for (MultipartFile file : images) {
                if (!file.isEmpty()) {
                    try {
                        String b64 = Base64.getEncoder().encodeToString(file.getBytes());
                        base64Images.add(b64);
                    } catch (Exception e) {
                        // Log error or skip
                    }
                }
            }
        }

        // Call AI Service with images and request 10 initial testcases
        AiResponseDTO dto = aiIntegrationService.generateTestCases(description, base64Images, 10);

        Problem p = new Problem();
        p.setTitle(title);
        p.setDescription(description);
        p.setConstraints(dto.getConstraints());
        p.setInputFormat(dto.getInputFormat());
        p.setOutputFormat(dto.getOutputFormat());
        p.setCheckerCode(dto.getCheckerCode());
        p = problemRepository.save(p);

        // Save Test Cases
        if (dto.getTestcases() != null) {
            for (AiResponseDTO.TestCaseDTO tcDto : dto.getTestcases()) {
                TestCase tc = new TestCase();
                tc.setProblem(p);
                tc.setInputData(tcDto.getInput());
                tc.setOutputData(tcDto.getExpectedOutput());
                tc.setIsSample(tcDto.getIsSample() != null ? tcDto.getIsSample() : false);
                testCaseRepository.save(tc);
            }
        }

        return p;
    }

    @Transactional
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

        return aiIntegrationService.generateAcceptedCode(
                problem.getTitle(),
                problem.getDescription(),
                problem.getInputFormat(),
                problem.getOutputFormat(),
                problem.getConstraints(),
                language
        );
    }

    public String generateWrongAnswerCode(Long problemId, String language) {
        Problem problem = getProblem(problemId);
        if (problem == null) {
            throw new IllegalArgumentException("Problem not found");
        }

        return aiIntegrationService.generateWrongAnswerCode(
                problem.getTitle(),
                problem.getDescription(),
                problem.getInputFormat(),
                problem.getOutputFormat(),
                problem.getConstraints(),
                language
        );
    }

    public String generateTimeLimitExceededCode(Long problemId, String language) {
        Problem problem = getProblem(problemId);
        if (problem == null) {
            throw new IllegalArgumentException("Problem not found");
        }

        return aiIntegrationService.generateTimeLimitExceededCode(
                problem.getTitle(),
                problem.getDescription(),
                problem.getInputFormat(),
                problem.getOutputFormat(),
                problem.getConstraints(),
                language
        );
    }

    @Transactional
    public void regenerateTestCases(Long problemId) {
        Problem problem = getProblem(problemId);
        if (problem == null) throw new IllegalArgumentException("Problem not found");

        // Clear existing test cases to start fresh
        testCaseRepository.deleteByProblemId(problemId);

        String goldenCode = generateAcceptedCode(problemId, "cpp");
        if (goldenCode == null || goldenCode.isBlank()) {
            throw new IllegalStateException("Cannot regenerate testcases: failed to generate a valid AC reference solution.");
        }

        final int targetCount = 10;
        final int maxAttempts = 20;
        int savedCount = 0;
        int attempts = 0;
        Set<String> fingerprints = new HashSet<>();

        System.out.println("DEBUG: Starting robust testcase generation for Problem ID: " + problemId);

        while (savedCount < targetCount && attempts < maxAttempts) {
            attempts++;
            int remaining = targetCount - savedCount;
            int requestCount = Math.min(6, Math.max(2, remaining * 2));
            System.out.println("DEBUG: Requesting batch of " + requestCount + " testcases (Attempt " + attempts + ")");

            AiResponseDTO dto;
            try {
                dto = aiIntegrationService.generateTestCases(problem.getDescription(), new ArrayList<>(), requestCount);
                // Update metadata only on the first successful batch
                if (savedCount == 0 && dto.getConstraints() != null) {
                    problem.setConstraints(dto.getConstraints());
                    problem.setInputFormat(dto.getInputFormat());
                    problem.setOutputFormat(dto.getOutputFormat());
                    problem.setCheckerCode(dto.getCheckerCode());
                    problemRepository.save(problem);
                }
            } catch (Exception e) {
                System.err.println("DEBUG: Generation failed at attempt " + attempts + ": " + e.getMessage());
                // If it failed at attempting Batch Size 2, it will automatically drop to 1 in next loop
                continue;
            }

            if (dto.getTestcases() == null) continue;

            for (AiResponseDTO.TestCaseDTO tcDto : dto.getTestcases()) {
                if (savedCount >= targetCount) break;

                String input = tcDto.getInput();
                String expected = tcDto.getExpectedOutput();

                // 1. HARD TRUNCATION CHECK
                if (isTruncated(input) || isTruncated(expected)) {
                    System.err.println("DEBUG: Rejected testcase - AI provided truncated data (found '...')");
                    continue;
                }

                if (input == null || input.isBlank()) {
                    System.err.println("DEBUG: Rejected testcase - empty input.");
                    continue;
                }

                // 2. GOLDEN SOLUTION VERIFICATION
                String trueOutput = codeExecutionService.runGoldenSolution(goldenCode, "cpp", input, problem.getTimeLimit());
                if (trueOutput == null || isTruncated(trueOutput)) {
                    System.err.println("DEBUG: Rejected testcase - Golden Solution failed or returned truncated output.");
                    continue;
                }

                // Normalize all whitespace for exact structural comparison
                String normalizedInput = input.replaceAll("\\s+", " ").trim();
                String normalizedOutput = trueOutput.replaceAll("\\s+", " ").trim();
                String fingerprint = normalizedInput + "###" + normalizedOutput;
                
                if (!fingerprints.add(fingerprint)) {
                    System.err.println("DEBUG: Rejected testcase - duplicate input/output pattern.");
                    continue;
                }

                // 3. MATHEMATHICAL INTEGRITY CHECK (Optional, Golden Solution already covers most)
                // If it passes Golden, it's highly likely valid.
                
                TestCase tc = new TestCase();
                tc.setProblem(problem);
                tc.setInputData(input);
                tc.setOutputData(trueOutput);
                tc.setIsSample(tcDto.getIsSample() != null ? tcDto.getIsSample() : false);
                testCaseRepository.save(tc);
                savedCount++;
                System.out.println("DEBUG: Successfully saved testcase " + savedCount + "/" + targetCount);
            }
        }

        if (savedCount == 0) {
            throw new IllegalStateException(
                "Failed to generate any valid testcases after " + maxAttempts + " attempts. " +
                "AI may be returning broken JSON for all stress cases. " +
                "Try using a simpler problem or regenerating again."
            );
        }

        if (savedCount < targetCount) {
            System.out.println("WARNING: Only generated " + savedCount + "/" + targetCount +
                    " testcases after " + maxAttempts + " attempts. Proceeding with partial set.");
        }

        List<TestCase> finalCases = getTestCases(problemId);
        try {
            validateVerdictSeparation(problem, finalCases, goldenCode);
            System.out.println("SUCCESS: Generation complete with AC/WA/TLE checks passed. Saved: " + savedCount + " testcases.");
        } catch (IllegalStateException validationEx) {
            // Verdict separation failure is a warning, not a hard stop — testcases are already saved.
            System.err.println("WARNING: Verdict separation check did not fully pass: " + validationEx.getMessage());
            System.err.println("Testcases are saved but may need manual review.");
        }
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

    // Overload generateAndSaveProblem to also verify with Golden Solution
    @Transactional
    public Problem generateAndSaveProblemVerified(String title, String description, List<MultipartFile> images) {
        Problem p = generateAndSaveProblem(title, description, images);
        regenerateTestCases(p.getId()); // Use regeneration logic to verify outputs
        return p;
    }
}
