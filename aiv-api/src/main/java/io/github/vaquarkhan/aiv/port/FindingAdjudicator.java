/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.port;

import io.github.vaquarkhan.aiv.model.AIVContext;
import io.github.vaquarkhan.aiv.model.Finding;

import java.util.List;

/**
 * Optional second opinion on advisory findings, for example from a model. Discovered via ServiceLoader.
 *
 * <p>The contract is deliberately narrow so that a wrong or manipulated answer can do little:
 * <ul>
 *   <li>the orchestrator passes only advisory findings that would be shown on the review ticket, never a
 *       blocking finding;</li>
 *   <li>the answer is one value of a closed set per finding, with no free text;</li>
 *   <li>the only effect of {@link Label#LIKELY_NOISE} is that the finding moves from the ticket into the hidden
 *       count. It stays in the JSON and SARIF reports. No answer can clear a block, raise a block, or change
 *       the exit code.</li>
 * </ul>
 */
public interface FindingAdjudicator {

    enum Label {
        LIKELY_REAL, LIKELY_NOISE, UNSURE
    }

    /** One label per finding, in input order, plus one line for the run notices. */
    record Verdicts(List<Label> labels, String summary) {
    }

    /** True when the project switched this adjudicator on. */
    boolean enabled(AIVContext context);

    /**
     * Must not throw for model or network failures: answer {@link Label#UNSURE} instead. A list of a different
     * size than the input is ignored by the orchestrator.
     */
    Verdicts adjudicate(AIVContext context, List<Finding> advisoryFindings);
}
