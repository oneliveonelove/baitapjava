package com.pbj.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.util.List;

@Data
public class AiResponseDTO {

    private String understanding;

    @JsonProperty("input_format")
    private String inputFormat;

    @JsonProperty("output_format")
    private String outputFormat;

    private String constraints;

    private List<TestCaseDTO> testcases;

    @JsonProperty("checker_code")
    private String checkerCode;

    @Data
    public static class TestCaseDTO {
        private String input;
        
        @JsonProperty("expected_output")
        private String expectedOutput;
        
        @JsonProperty("is_sample")
        private Boolean isSample;
    }
}
