package com.linpj.novel.create.module.creation.pipeline.model;

/** The selected draft after review, polishing and the final safety gate. */
public record PipelineFinalResult(String text, String stage, int round,
                                  ReviewReport reviewReport, SafetyDisposition safetyDisposition) {
    public enum SafetyDisposition {
        PASSED,
        REPAIRED,
        MANUAL_REVIEW,
        UNVERIFIED
    }
}
