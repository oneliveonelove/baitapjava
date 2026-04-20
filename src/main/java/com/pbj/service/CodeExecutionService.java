package com.pbj.service;

import com.pbj.entity.TestCase;
import org.springframework.stereotype.Service;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Service
public class CodeExecutionService {

    private static final String CHECKER_CLASS_NAME = "Checker";
    private static final String CHECKER_HARNESS_CLASS_NAME = "CheckerHarness";
    private static final String CHECKER_HARNESS_SOURCE = """
            import java.nio.file.Files;
            import java.nio.file.Path;

            public class CheckerHarness {
                public static void main(String[] args) throws Exception {
                    String input = Files.readString(Path.of("checker_input.txt"));
                    String expected = Files.readString(Path.of("checker_expected.txt"));
                    String actual = Files.readString(Path.of("checker_actual.txt"));
                    System.out.print(Checker.check(input, expected, actual) ? "OK" : "WA");
                }
            }
            """;

    public enum RunResult { AC, WA, TLE, RE, CE }

    private static class CompileResult {
        private final boolean success;
        private final String message;

        private CompileResult(boolean success, String message) {
            this.success = success;
            this.message = message;
        }
    }

    public static class SubmissionResult {
        public RunResult status;
        public RunResult expectedStatus;
        public String message;
        public int passedCases;
        public int totalCases;
        public boolean expectationMet;
        public String actualOutputSnippet;
        
        public SubmissionResult(RunResult status, String message, int passedCases, int totalCases) {
            this(status, null, message, passedCases, totalCases, status == RunResult.AC);
        }

        public SubmissionResult(RunResult status, RunResult expectedStatus, String message, int passedCases, int totalCases, boolean expectationMet) {
            this.status = status;
            this.expectedStatus = expectedStatus;
            this.message = message;
            this.passedCases = passedCases;
            this.totalCases = totalCases;
            this.expectationMet = expectationMet;
        }
    }

    private record TestExecutionInfo(RunResult result, String actualOutput) {}

    public SubmissionResult runCode(String sourceCode,
                                    String language,
                                    List<TestCase> testCases,
                                    int timeLimitMs,
                                    String checkerCode,
                                    RunResult expectedStatus) {
        String dirName = "sandbox_" + UUID.randomUUID().toString();
        Path dirPath = Paths.get(dirName);
        
        try {
            Files.createDirectories(dirPath);
            File dirFile = dirPath.toFile();

            String fileName = getFileName(language);
            File sourceFile = new File(dirFile, fileName);
            Files.writeString(sourceFile.toPath(), sourceCode);

            CompileResult compileResult = compileProgram(language, dirFile, fileName);
            if (!compileResult.success) {
                return buildResult(RunResult.CE, expectedStatus, compileResult.message, 0, testCases.size());
            }

            if (checkerCode != null && !checkerCode.isBlank()) {
                boolean checkerReady = prepareChecker(dirFile, checkerCode);
                if (!checkerReady) {
                    return buildResult(RunResult.RE, expectedStatus, "Custom checker compilation failed", 0, testCases.size());
                }
            }

            int passed = 0;
            for (TestCase tc : testCases) {
                String expected = tc.getOutputData();
                boolean isLazyAiData = expected != null && (expected.contains("...") || expected.contains("(computed") || expected.contains("(etc)"));
                
                TestExecutionInfo info = executeSingleTest(language, dirFile, fileName, tc.getInputData(), expected, checkerCode, timeLimitMs);
                if (info.result != RunResult.AC) {
                    String actualSnippet = info.actualOutput != null ? info.actualOutput : "";
                    if (actualSnippet.length() > 100) actualSnippet = actualSnippet.substring(0, 100) + "...";
                    
                    String failureMsg;
                    if (isLazyAiData) {
                        failureMsg = "Judge Data Error: AI provided truncated output (contains '...'). Please Regenerate Testcases.";
                    } else if (info.result == RunResult.TLE) {
                        failureMsg = "Time Limit Exceeded at Testcase ID " + tc.getId() + ". Time limit: " + timeLimitMs + " ms.";
                    } else if (info.result == RunResult.RE) {
                        failureMsg = "Runtime Error at Testcase ID " + tc.getId() + ": " + (info.actualOutput != null ? info.actualOutput : "Unknown error");
                    } else {
                        String expectedSnippet = expected == null ? "<null>" : truncate(expected.trim(), 50);
                        failureMsg = "Failed at Testcase ID " + tc.getId() + ". " +
                                      "Expected: " + expectedSnippet + " | " +
                                      "Actual: " + actualSnippet;
                    }

                    return buildResult(
                            info.result,
                            expectedStatus,
                            failureMsg,
                            passed,
                            testCases.size()
                    );
                }
                passed++;
            }
            
            return buildResult(RunResult.AC, expectedStatus, "All testcases passed!", passed, testCases.size());

        } catch (Exception e) {
            return buildResult(RunResult.RE, expectedStatus, "Runtime Exception: " + e.getMessage(), 0, testCases.size());
        } finally {
            deleteDir(dirPath.toFile());
        }
    }

    public String runGoldenSolution(String sourceCode, String language, String input, int timeLimitMs) {
        String dirName = "golden_" + UUID.randomUUID().toString();
        Path dirPath = Paths.get(dirName);
        try {
            Files.createDirectories(dirPath);
            File dirFile = dirPath.toFile();
            String fileName = getFileName(language);
            Files.writeString(new File(dirFile, fileName).toPath(), sourceCode);

            CompileResult compileResult = compileProgram(language, dirFile, fileName);
            if (!compileResult.success) return null;

            TestExecutionInfo info = executeSingleTest(language, dirFile, fileName, input, "", null, timeLimitMs);
            // In golden mode, we don't care about the 'result' (AC/WA) since expectedOutput is empty
            return info.actualOutput;
        } catch (Exception e) {
            return null;
        } finally {
            deleteDir(dirPath.toFile());
        }
    }

    private String getFileName(String language) {
        return switch (language) {
            case "java" -> "Main.java";
            case "cpp" -> "main.cpp";
            case "python" -> "main.py";
            default -> "main.txt";
        };
    }

    private CompileResult compileProgram(String language, File dir, String fileName) throws IOException, InterruptedException {
        if (language.equals("python")) {
            return runCompilation(dir, "python3", "-m", "py_compile", fileName);
        }
        if (language.equals("cpp")) {
            return runCompilation(dir, "g++", fileName, "-o", "main.exe");
        }
        if (language.equals("java")) {
            return runCompilation(dir, "javac", fileName);
        }
        return new CompileResult(true, "No compilation step required.");
    }

    private CompileResult runCompilation(File dir, String... command) throws IOException, InterruptedException {
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.directory(dir);
        pb.redirectErrorStream(true);

        try {
            Process process = pb.start();
            boolean finished = process.waitFor(10, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                return new CompileResult(false, "Compilation timed out.");
            }

            String output = readProcessOutput(process).trim();
            if (process.exitValue() == 0) {
                return new CompileResult(true, output.isBlank() ? "Compilation succeeded." : output);
            }

            return new CompileResult(false, output.isBlank() ? "Compilation Error" : output);
        } catch (IOException ex) {
            return new CompileResult(false, "Compiler/interpreter not available: " + command[0]);
        }
    }

    private boolean prepareChecker(File dir, String checkerCode) throws IOException, InterruptedException {
        Files.writeString(new File(dir, CHECKER_CLASS_NAME + ".java").toPath(), checkerCode);
        Files.writeString(new File(dir, CHECKER_HARNESS_CLASS_NAME + ".java").toPath(), CHECKER_HARNESS_SOURCE);

        ProcessBuilder pb = new ProcessBuilder("javac", CHECKER_CLASS_NAME + ".java", CHECKER_HARNESS_CLASS_NAME + ".java");
        pb.directory(dir);

        Process process = pb.start();
        boolean finished = process.waitFor(10, TimeUnit.SECONDS);
        if (!finished) {
            process.destroyForcibly();
            return false;
        }
        return process.exitValue() == 0;
    }

    private TestExecutionInfo executeSingleTest(String language,
                                                File dir,
                                                String fileName,
                                                String input,
                                                String expectedOutput,
                                                String checkerCode,
                                                int timeLimitMs) {
        ProcessBuilder pb = new ProcessBuilder();
        pb.directory(dir);

        if (language.equals("cpp")) {
            pb.command(dir.getAbsolutePath() + File.separator + "main.exe");
        } else if (language.equals("java")) {
            pb.command("java", "Main");
        } else if (language.equals("python")) {
            pb.command("python3", fileName); 
        }

        try {
            Process process = pb.start();

            // Inject input
            try (BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(process.getOutputStream()))) {
                writer.write(input);
                writer.flush();
            }

            boolean finished = process.waitFor(timeLimitMs, TimeUnit.MILLISECONDS);
            if (!finished) {
                process.destroyForcibly();
                return new TestExecutionInfo(RunResult.TLE, null);
            }

            if (process.exitValue() != 0) {
                String errorMsg = readStream(process.getErrorStream());
                return new TestExecutionInfo(RunResult.RE, errorMsg);
            }

            // Read output
            String outputStr;
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line).append("\n");
                }
                outputStr = sb.toString().trim();
            }

            RunResult res = compareOutputs(dir, input, expectedOutput, outputStr, checkerCode) ? RunResult.AC : RunResult.WA;
            return new TestExecutionInfo(res, outputStr);

        } catch (Exception e) {
            return new TestExecutionInfo(RunResult.RE, e.getMessage());
        }
    }

    private String truncate(String s, int n) {
        if (s == null || s.length() <= n) return s;
        return s.substring(0, n) + "...";
    }

    private boolean compareOutputs(File dir, String input, String expectedOutput, String actualOutput, String checkerCode) throws IOException, InterruptedException {
        if (checkerCode == null || checkerCode.isBlank()) {
            return compareTokens(expectedOutput, actualOutput);
        }

        String normalizedExpected = normalizeOutput(expectedOutput);
        String normalizedActual = normalizeOutput(actualOutput);

        Files.writeString(new File(dir, "checker_input.txt").toPath(), input == null ? "" : input);
        Files.writeString(new File(dir, "checker_expected.txt").toPath(), normalizedExpected);
        Files.writeString(new File(dir, "checker_actual.txt").toPath(), normalizedActual);

        ProcessBuilder pb = new ProcessBuilder("java", CHECKER_HARNESS_CLASS_NAME);
        pb.directory(dir);

        Process process = pb.start();
        boolean finished = process.waitFor(10, TimeUnit.SECONDS);
        if (!finished) {
            process.destroyForcibly();
            return false;
        }

        if (process.exitValue() != 0) {
            return false;
        }

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
            String verdict = reader.readLine();
            return "OK".equals(verdict);
        }
    }

    private boolean compareTokens(String expected, String actual) {
        if (expected == null || actual == null) return expected == actual;
        
        String[] expectedTokens = expected.trim().split("\\s+");
        String[] actualTokens = actual.trim().split("\\s+");
        
        if (expectedTokens.length != actualTokens.length) {
            // Check if expected is suspiciously small compared to actual
            return false;
        }
        
        for (int i = 0; i < expectedTokens.length; i++) {
            if (!expectedTokens[i].equals(actualTokens[i])) return false;
        }
        return true;
    }

    private String normalizeOutput(String output) {
        return output == null ? "" : output.trim().replace("\r\n", "\n");
    }

    private String readProcessOutput(Process process) throws IOException {
        String out = readStream(process.getInputStream());
        String err = readStream(process.getErrorStream());
        if (err == null || err.isBlank()) return out;
        return out + "\n[STDERR]\n" + err;
    }

    private String readStream(InputStream is) throws IOException {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(is))) {
            StringBuilder sb = new StringBuilder();
            String line;
            int linesRead = 0;
            while ((line = reader.readLine()) != null && linesRead < 50) {
                sb.append(line).append("\n");
                linesRead++;
            }
            return sb.toString().trim();
        }
    }

    private SubmissionResult buildResult(RunResult actualStatus,
                                         RunResult expectedStatus,
                                         String baseMessage,
                                         int passedCases,
                                         int totalCases) {
        boolean expectationMet = expectedStatus == null || actualStatus == expectedStatus;
        String message = expectedStatus == null
                ? baseMessage
                : baseMessage + System.lineSeparator() + "Expected verdict: " + expectedStatus + " | Actual verdict: " + actualStatus;
        return new SubmissionResult(actualStatus, expectedStatus, message, passedCases, totalCases, expectationMet);
    }

    private void deleteDir(File file) {
        if (file.isDirectory()) {
            File[] entries = file.listFiles();
            if (entries != null) {
                for (File entry : entries) deleteDir(entry);
            }
        }
        file.delete();
    }
}
