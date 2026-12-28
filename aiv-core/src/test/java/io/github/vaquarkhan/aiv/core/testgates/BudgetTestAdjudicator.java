/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.vaquarkhan.aiv.core.testgates;

import io.github.vaquarkhan.aiv.model.AIVContext;
import io.github.vaquarkhan.aiv.model.Finding;
import io.github.vaquarkhan.aiv.port.FindingAdjudicator;

import java.util.Collections;
import java.util.List;

public final class BudgetTestAdjudicator implements FindingAdjudicator {
    @Override
    public boolean enabled(AIVContext context) {
        return context.getConfig().getGlobalConfig().containsKey("test_budget_adjudicator");
    }

    @Override
    public Verdicts adjudicate(AIVContext context, List<Finding> findings) {
        String summary = context.getMetadata().containsKey(AIVContext.ADJUDICATION_REMAINING)
                ? "bounded test adjudication" : "unbounded test adjudication";
        return new Verdicts(Collections.nCopies(findings.size(), Label.UNSURE), summary);
    }
}
