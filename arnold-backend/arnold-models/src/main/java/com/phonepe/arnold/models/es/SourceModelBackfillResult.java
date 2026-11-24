package com.phonepe.arnold.models.es;

import java.util.List;

/**
 * Outcome of correcting {@code sourceModel} on already-ingested Arnold-run feedback. {@code skipped} documents have no
 * Copilot model selection on their run (or it expired), so the recorded model stands.
 */
public record SourceModelBackfillResult(boolean dryRun, int matched, int corrected, int skipped,
                                        List<String> failedIds) {
}
