/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.core.testgates;

import io.github.vaquarkhan.aiv.model.AIVContext;
import io.github.vaquarkhan.aiv.model.GateResult;
import io.github.vaquarkhan.aiv.port.QualityGate;

public final class PassGate implements QualityGate {

    @Override
    public String getId() {
        return "pass";
    }

    @Override
    public GateResult evaluate(AIVContext context) {
        Object skip = context.getConfig().findGate(getId()).map(g -> g.getConfig().get("skip_reason")).orElse(null);
        return new GateResult(getId(), true, skip == null ? "OK" : "SKIPPED pass: " + skip);
    }
}

