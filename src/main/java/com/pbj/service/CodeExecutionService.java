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

    public enum RunResult { AC, WA, TLE, RE, CE, MLE }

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

            // Hướng 1: Chỉ chạy Custom Checker nếu code có định dạng chuẩn của Checker (Java class Checker)
            // Nếu là code C++ hoặc Python (Reference Solution), hãy dùng Standard Match.
            boolean isCustomChecker = checkerCode != null && checkerCode.contains("class Checker");

            if (isCustomChecker) {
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
            if (!compileResult.success) {
                System.err.println("DEBUG: Golden solution COMPILE ERROR: " + compileResult.message);
                return null;
            }

            // Use a generous 10s timeout for golden solution to ensure ground truth is calculated even for huge tests
            TestExecutionInfo info = executeSingleTest(language, dirFile, fileName, input, "", null, 10000);
            if (info.result == RunResult.RE) {
                System.err.println("DEBUG: Golden solution RUNTIME ERROR. Output: " + (info.actualOutput != null ? info.actualOutput.substring(0, Math.min(200, info.actualOutput.length())) : "null"));
                return null;
            }
            if (info.result == RunResult.TLE) {
                System.err.println("DEBUG: Golden solution TIMED OUT (10s). Input length: " + (input != null ? input.length() : 0));
                return null;
            }
            // In golden mode, we don't care about the 'result' (AC/WA) since expectedOutput is empty
            return info.actualOutput;
        } catch (Exception e) {
            System.err.println("DEBUG: Golden solution EXCEPTION: " + e.getMessage());
            return null;
        } finally {
            deleteDir(dirPath.toFile());
        }
    }

    /**
     * Compiles a C++ input generator program and runs it with the given seed.
     * Returns the generated input string (stdout of the generator), or null on failure.
     */
    public String runInputGenerator(String generatorCode, int seed) {
        String dirName = "generator_" + UUID.randomUUID().toString();
        Path dirPath = Paths.get(dirName);
        try {
            Files.createDirectories(dirPath);
            File dirFile = dirPath.toFile();
            String fileName = "generator.cpp";
            Files.writeString(new File(dirFile, fileName).toPath(), generatorCode);

            // Compile with optimizations for faster generation
            prepareMacCompatibility(dirFile);
            CompileResult compileResult = runCompilation(dirFile, "g++", "-O2", fileName, "-o", "generator.exe", "-I.");
            if (!compileResult.success) {
                System.err.println("WARN: Stress test generator failed to compile: " + compileResult.message);
                return null;
            }

            // Run with seed argument, 60-second timeout for large data generation
            ProcessBuilder pb = new ProcessBuilder("./generator.exe", String.valueOf(seed));
            pb.directory(dirFile);
            pb.redirectErrorStream(false);

            Process process = pb.start();
            process.getOutputStream().close();

            // CRITICAL: Read stdout in a separate thread to prevent pipe buffer deadlock.
            // Without this, large outputs (100K+ lines) fill the OS pipe buffer (~64KB),
            // causing the process to block forever waiting for the buffer to be drained.
            StringBuilder sb = new StringBuilder();
            Thread readerThread = new Thread(() -> {
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        sb.append(line).append("\n");
                    }
                } catch (Exception ignored) {}
            });
            readerThread.start();

            boolean finished = process.waitFor(60, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                readerThread.interrupt();
                System.err.println("WARN: Stress test generator timed out (seed=" + seed + ")");
                return null;
            }

            readerThread.join(5000); // Wait for reader to finish draining

            if (process.exitValue() != 0) {
                String err = readStream(process.getErrorStream());
                System.err.println("WARN: Stress test generator crashed (seed=" + seed + "): " + err);
                return null;
            }

            String output = sb.toString().trim();
            if (output.isBlank()) {
                System.err.println("WARN: Stress test generator produced empty output (seed=" + seed + ")");
                return null;
            }

            System.out.println("INFO: Stress test generator produced " + output.length() + " chars of input (seed=" + seed + ")");
            return output;
        } catch (Exception e) {
            System.err.println("WARN: Stress test generator error: " + e.getMessage());
            return null;
        } finally {
            deleteDir(dirPath.toFile());
        }
    }

    /**
     * Runs a Python 3 input generator program with the given difficulty parameter.
     * Returns the generated input string (stdout of the generator), or null on failure.
     */
    public String runPythonGenerator(String generatorCode, int difficulty) {
        String dirName = "py_gen_" + UUID.randomUUID().toString();
        Path dirPath = Paths.get(dirName);
        try {
            Files.createDirectories(dirPath);
            File dirFile = dirPath.toFile();
            String fileName = "generator.py";
            Files.writeString(new File(dirFile, fileName).toPath(), generatorCode);

            // Run with difficulty argument, 10-second timeout for python generation
            ProcessBuilder pb = new ProcessBuilder("python3", fileName, String.valueOf(difficulty));
            pb.directory(dirFile);
            pb.redirectErrorStream(false);

            Process process = pb.start();
            process.getOutputStream().close();

            StringBuilder sb = new StringBuilder();
            Thread readerThread = new Thread(() -> {
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        sb.append(line).append("\n");
                    }
                } catch (Exception ignored) {}
            });
            readerThread.start();

            boolean finished = process.waitFor(15, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                readerThread.interrupt();
                System.err.println("WARN: Python generator timed out (difficulty=" + difficulty + ")");
                return null;
            }

            readerThread.join(2000);

            if (process.exitValue() != 0) {
                String err = readStream(process.getErrorStream());
                System.err.println("WARN: Python generator crashed (difficulty=" + difficulty + "): " + err);
                return null;
            }

            String output = sb.toString().trim();
            if (output.isBlank()) {
                System.err.println("WARN: Python generator produced empty output (difficulty=" + difficulty + ")");
                return null;
            }

            System.out.println("INFO: Python generator produced " + output.length() + " chars of input (difficulty=" + difficulty + ")");
            return output;
        } catch (Exception e) {
            System.err.println("WARN: Python generator error: " + e.getMessage());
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
            prepareMacCompatibility(dir);
            return runCompilation(dir, "g++", "-O3", fileName, "-o", "main.exe", "-I.");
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
            pb.command("java", "-Xmx256m", "Main");
        } else if (language.equals("python")) {
            pb.command("python3", fileName); 
        }

        try {
            Process process = pb.start();

            // Read stdout concurrently to prevent pipe buffer deadlock with large outputs
            StringBuilder outputSb = new StringBuilder();
            Thread outputReader = new Thread(() -> {
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                    String line;
                    int totalLength = 0;
                    while ((line = reader.readLine()) != null) {
                        if (totalLength < 1048576) {
                            outputSb.append(line).append("\n");
                            totalLength += line.length() + 1;
                        }
                    }
                } catch (Exception ignored) {}
            });
            outputReader.start();

            // Inject input in a separate thread to prevent stdin pipe deadlock with large inputs
            Thread inputWriter = new Thread(() -> {
                try (BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(process.getOutputStream()))) {
                    writer.write(input);
                    writer.flush();
                } catch (Exception ignored) {}
            });
            inputWriter.start();

            // 1. TRỊ TẬN GỐC: Kiểm tra Timeout trước tiên (Ưu tiên số 1)
            boolean finished = process.waitFor(timeLimitMs, TimeUnit.MILLISECONDS);
            if (!finished) {
                process.destroyForcibly();
                outputReader.interrupt();
                inputWriter.interrupt();
                System.out.println("DEBUG: Verdict TLE detected (Timeout)");
                return new TestExecutionInfo(RunResult.TLE, null);
            }

            // 2. Kiểm tra lỗi Runtime (Exit Code != 0)
            if (process.exitValue() != 0) {
                String errorMsg = readStream(process.getErrorStream());
                System.out.println("DEBUG: Verdict RE detected (Exit Code: " + process.exitValue() + ")");
                if (errorMsg != null && (errorMsg.contains("OutOfMemoryError") || errorMsg.contains("MemoryError") || errorMsg.contains("bad allocation"))) {
                    return new TestExecutionInfo(RunResult.MLE, errorMsg);
                }
                return new TestExecutionInfo(RunResult.RE, errorMsg);
            }

            // Đợi luồng đọc output hoàn tất (vì process đã kết thúc)
            outputReader.join(2000);
            inputWriter.join(1000);

            // 3. So sánh kết quả (WA / AC)
            String outputStr = outputSb.toString().trim();
            RunResult res = compareOutputs(dir, input, expectedOutput, outputStr, checkerCode) ? RunResult.AC : RunResult.WA;
            if (res == RunResult.WA) {
                System.out.println("DEBUG: Verdict WA detected (Output mismatch)");
            }
            return new TestExecutionInfo(res, outputStr);

        } catch (Exception e) {
            return new TestExecutionInfo(RunResult.RE, e.getMessage());
        }
    }

    private String truncate(String s, int n) {
        if (s == null || s.length() <= n) return s;
        return s.substring(0, n) + "...";
    }

    private boolean compareOutputs(File dir, String input, String expectedOutput, String actualOutput, String checkerCode) {
        // Hướng 1: Chỉ chạy Custom Checker nếu code có định dạng chuẩn của Checker (Java class Checker)
        // Nếu là code C++ hoặc Python (Reference Solution), hãy dùng Standard Match (Token Comparison).
        boolean isCustomChecker = checkerCode != null && checkerCode.contains("class Checker");

        if (!isCustomChecker) {
            return compareTokens(expectedOutput, actualOutput);
        }

        try {
            String normalizedExpected = normalizeOutput(expectedOutput);
            String normalizedActual = normalizeOutput(actualOutput);

            Files.writeString(new File(dir, "checker_input.txt").toPath(), input == null ? "" : input);
            Files.writeString(new File(dir, "checker_expected.txt").toPath(), normalizedExpected);
            Files.writeString(new File(dir, "checker_actual.txt").toPath(), normalizedActual);

            ProcessBuilder pb = new ProcessBuilder("java", CHECKER_HARNESS_CLASS_NAME);
            pb.directory(dir);

            Process process = pb.start();
            boolean finished = process.waitFor(5, TimeUnit.SECONDS);
            if (!finished || process.exitValue() != 0) {
                process.destroyForcibly();
                return compareTokens(expectedOutput, actualOutput); // Fallback
            }

            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String verdict = reader.readLine();
                return "OK".equals(verdict);
            }
        } catch (Exception e) {
            return compareTokens(expectedOutput, actualOutput); // Fallback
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
            String exp = expectedTokens[i];
            String act = actualTokens[i];
            if (exp.equals(act)) continue;
            
            // Try numeric comparison if string matching fails (solves 50000 vs 50000.0)
            try {
                double d1 = Double.parseDouble(exp);
                double d2 = Double.parseDouble(act);
                if (Math.abs(d1 - d2) > 1e-6) {
                    return false;
                }
            } catch (NumberFormatException e) {
                return false;
            }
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

    private void prepareMacCompatibility(File sandboxDir) {
        try {
            File bitsSource = new File("bits");
            if (bitsSource.exists() && bitsSource.isDirectory()) {
                File bitsTarget = new File(sandboxDir, "bits");
                bitsTarget.mkdirs();
                File header = new File(bitsSource, "stdc++.h");
                if (header.exists()) {
                    Files.copy(header.toPath(), new File(bitsTarget, "stdc++.h").toPath());
                }
            }
        } catch (Exception ignored) {}
    }
}
