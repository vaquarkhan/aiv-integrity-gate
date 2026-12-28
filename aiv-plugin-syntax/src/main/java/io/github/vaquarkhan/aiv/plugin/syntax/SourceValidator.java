/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.vaquarkhan.aiv.plugin.syntax;

/**
 * Validates that a single file's source text parses. Injectable so language checks that need an
 * external toolchain (e.g. a Python interpreter) can be faked in tests.
 */
public interface SourceValidator {

    ValidationResult validate(String source);

    /** Validates many sources; results are in input order. Toolchain validators override this to use one process. */
    default java.util.List<ValidationResult> validateAll(java.util.List<String> sources) {
        java.util.List<ValidationResult> out = new java.util.ArrayList<>(sources.size());
        for (String source : sources) {
            out.add(validate(source));
        }
        return out;
    }
}
