package com.pbj.controller;

import com.pbj.entity.Problem;
import com.pbj.service.CodeExecutionService;
import com.pbj.service.ProblemService;
import com.pbj.service.JobQueueService;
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
@CrossOrigin("*")
@RequiredArgsConstructor
public class ProblemController {

    private final ProblemService problemService;
    private final JobQueueService jobQueueService;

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

    @GetMapping("/problem/{id:\\d+}")
    public String viewProblem(@PathVariable("id") Long id, Model model) {
        Problem problem = problemService.getProblem(id);
        if (problem == null) return "redirect:/";
        
        model.addAttribute("problem", problem);
        model.addAttribute("testcases", problemService.getTestCases(id));
        return "problem";
    }

    public static class RunCodeRequest {
        public Long problemId;
        public String language;
        public CodeExecutionService.RunResult expectedStatus;
        public String sourceCode;
    }

    public static class GenericRequest {
        public Long problemId;
        public String language;
    }

    @PostMapping("/api/problem/run")
    @ResponseBody
    public ResponseEntity<Map<String, String>> runCode(@RequestBody RunCodeRequest req) {
        String jobId = jobQueueService.createJob("RUN");
        jobQueueService.updateState(jobId, JobQueueService.JobState.RUNNING);

        java.util.concurrent.CompletableFuture.runAsync(() -> {
            try {
                CodeExecutionService.SubmissionResult result = problemService.runCodeForProblem(req.problemId, req.sourceCode, req.language, req.expectedStatus);
                if (result != null) {
                    jobQueueService.completeJob(jobId, result);
                } else {
                    jobQueueService.failJob(jobId, "Problem not found or internal error");
                }
            } catch (Exception e) {
                jobQueueService.failJob(jobId, e.getMessage());
            }
        });

        return ResponseEntity.ok(Map.of("jobId", jobId));
    }

    @PostMapping("/api/problem/auto-code")
    @ResponseBody
    public ResponseEntity<Map<String, String>> autoGenerateCode(@RequestBody GenericRequest req) {
        try {
            return ResponseEntity.ok(Map.of("code", problemService.generateAcceptedCode(req.problemId, req.language)));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/api/problem/auto-code-wa")
    @ResponseBody
    public ResponseEntity<Map<String, String>> autoGenerateWrongAnswerCode(@RequestBody GenericRequest req) {
        try {
            return ResponseEntity.ok(Map.of("code", problemService.generateWrongAnswerCode(req.problemId, req.language)));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/api/problem/auto-code-tle")
    @ResponseBody
    public ResponseEntity<Map<String, String>> autoGenerateTimeLimitExceededCode(@RequestBody GenericRequest req) {
        try {
            return ResponseEntity.ok(Map.of("code", problemService.generateTimeLimitExceededCode(req.problemId, req.language)));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/api/problem/regenerate-testcases")
    @ResponseBody
    public ResponseEntity<Map<String, String>> regenerateTestCases(@RequestBody GenericRequest req) {
        String jobId = jobQueueService.createJob("REGENERATE");
        jobQueueService.updateState(jobId, JobQueueService.JobState.RUNNING);

        java.util.concurrent.CompletableFuture.runAsync(() -> {
            try {
                problemService.regenerateTestCases(req.problemId);
                jobQueueService.completeJob(jobId, "success");
            } catch (Exception e) {
                jobQueueService.failJob(jobId, e.getMessage());
            }
        });

        return ResponseEntity.ok(Map.of("jobId", jobId));
    }

    @GetMapping("/api/problem/job-status/{jobId}")
    @ResponseBody
    public ResponseEntity<JobQueueService.JobStatus> getJobStatus(@PathVariable("jobId") String jobId) {
        JobQueueService.JobStatus status = jobQueueService.getStatus(jobId);
        if (status == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(status);
    }
}
