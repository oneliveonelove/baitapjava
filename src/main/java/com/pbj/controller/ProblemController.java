package com.pbj.controller;

import com.pbj.entity.Problem;
import com.pbj.service.CodeExecutionService;
import com.pbj.service.ProblemService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.Arrays;
import java.util.Map;

@Controller
@RequiredArgsConstructor
public class ProblemController {

    private final ProblemService problemService;

    @GetMapping("/")
    public String index(Model model) {
        model.addAttribute("problems", problemService.getAllProblems());
        return "index";
    }

    @PostMapping("/api/problem/generate")
    public String generateProblem(@RequestParam("title") String title, 
                                  @RequestParam(value = "description", required = false) String description,
                                  @RequestParam(value = "images", required = false) MultipartFile[] images,
                                  RedirectAttributes redirectAttributes) {
        try {
            Problem p = problemService.generateAndSaveProblemVerified(title, description, 
                    images != null ? Arrays.asList(images) : null);
            redirectAttributes.addFlashAttribute("success", "Problem and testcases generated successfully!");
            return "redirect:/problem/" + p.getId();
        } catch (Exception e) {
            redirectAttributes.addFlashAttribute("error", "Error generating problem: " + e.getMessage());
            return "redirect:/";
        }
    }

    @GetMapping("/problem/{id}")
    public String viewProblem(@PathVariable("id") Long id, Model model) {
        Problem problem = problemService.getProblem(id);
        if (problem == null) return "redirect:/";
        
        model.addAttribute("problem", problem);
        model.addAttribute("testcases", problemService.getTestCases(id));
        return "problem";
    }

    @PostMapping("/api/problem/run")
    public String runCode(@RequestParam("problemId") Long problemId,
                          @RequestParam("language") String language,
                          @RequestParam("expectedStatus") CodeExecutionService.RunResult expectedStatus,
                          @RequestParam("sourceCode") String sourceCode,
                          RedirectAttributes redirectAttributes) {
        CodeExecutionService.SubmissionResult result = problemService.runCodeForProblem(problemId, sourceCode, language, expectedStatus);
        if (result != null) {
            redirectAttributes.addFlashAttribute("runResult", result);
        } else {
            redirectAttributes.addFlashAttribute("runResult", new CodeExecutionService.SubmissionResult(CodeExecutionService.RunResult.RE, "Problem not found", 0, 0));
        }
        return "redirect:/problem/" + problemId + "#submit_section";
    }

    @PostMapping("/api/problem/auto-code")
    @ResponseBody
    public ResponseEntity<Map<String, String>> autoGenerateCode(@RequestParam("problemId") Long problemId,
                                                                @RequestParam("language") String language) {
        try {
            return ResponseEntity.ok(Map.of("code", problemService.generateAcceptedCode(problemId, language)));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/api/problem/auto-code-wa")
    @ResponseBody
    public ResponseEntity<Map<String, String>> autoGenerateWrongAnswerCode(@RequestParam("problemId") Long problemId,
                                                                           @RequestParam("language") String language) {
        try {
            return ResponseEntity.ok(Map.of("code", problemService.generateWrongAnswerCode(problemId, language)));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/api/problem/auto-code-tle")
    @ResponseBody
    public ResponseEntity<Map<String, String>> autoGenerateTimeLimitExceededCode(@RequestParam("problemId") Long problemId,
                                                                                 @RequestParam("language") String language) {
        try {
            return ResponseEntity.ok(Map.of("code", problemService.generateTimeLimitExceededCode(problemId, language)));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/api/problem/regenerate-testcases")
    @ResponseBody
    public ResponseEntity<Map<String, String>> regenerateTestCases(@RequestParam("problemId") Long problemId) {
        try {
            problemService.regenerateTestCases(problemId);
            return ResponseEntity.ok(Map.of("success", "true"));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error", e.getMessage()));
        }
    }
}
