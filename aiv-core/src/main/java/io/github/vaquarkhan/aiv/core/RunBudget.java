/*
 * Copyright 2026 Vaquar Khan
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.vaquarkhan.aiv.core;

import io.github.vaquarkhan.aiv.model.AIVConfig;
import io.github.vaquarkhan.aiv.model.AIVContext;
import io.github.vaquarkhan.aiv.model.GateResult;
import io.github.vaquarkhan.aiv.port.QualityGate;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * Wall-clock budget for one run, so AIV always answers inside a known time and says what it did not check.
 *
 * <p>A gate that is still running when the budget ends is abandoned, and every later gate is not started.
 * Each of them is reported as a passing {@code SKIPPED} result under its own gate id, which the reports list
 * under "not checked". Findings already produced stay; a hard finding still blocks. Projects that want an
 * incomplete run to fail set {@code coverage_policy: require_fully_checked}, which already treats any
 * skipped check as a failure.
 *
 * <p>Budget, in seconds: {@code AIV_MAX_SECONDS}, else global {@code max_seconds}, else {@value #DEFAULT_SECONDS}.
 * Zero or a negative value disables the budget and runs gates on the calling thread as before.
 */
final class RunBudget {

    static final long DEFAULT_SECONDS = 600;
    /** Cheap line and parse checks whose findings can block. */
    private static final Set<String> FIRST = Set.of("invariant", "security", "syntax");
    /** The slowest advisory-only analyses. */
    private static final Set<String> LAST = Set.of("duplication", "deadcode", "tangled-change");

    private final long seconds;
    private final long deadlineNanos;
    private final LongSupplier clock;
    private final List<String> unfinished = new ArrayList<>();
    private ExecutorService worker;
    private boolean exhausted;

    private RunBudget(long seconds, LongSupplier clock) {
        this.seconds = seconds;
        this.clock = clock;
        this.deadlineNanos = clock.getAsLong() + TimeUnit.SECONDS.toNanos(Math.max(0, seconds));
    }

    static RunBudget start(AIVConfig config, Function<String, String> env, LongSupplier clock) {
        return new RunBudget(seconds(config, env), clock);
    }

    static long seconds(AIVConfig config, Function<String, String> env) {
        String fromEnv = env.apply("AIV_MAX_SECONDS");
        String raw = fromEnv != null && !fromEnv.isBlank() ? fromEnv
                : String.valueOf(config.getGlobalConfig().getOrDefault("max_seconds", DEFAULT_SECONDS));
        try {
            return (long) Double.parseDouble(raw.trim());
        } catch (NumberFormatException notANumber) {
            throw new IllegalArgumentException("max_seconds / AIV_MAX_SECONDS must be a number of seconds: " + raw);
        }
    }

    /** 0 for gates that run first, 2 for gates that run last, 1 for the rest. */
    static int order(String gateId) {
        return FIRST.contains(gateId) ? 0 : LAST.contains(gateId) ? 2 : 1;
    }

    GateResult run(QualityGate gate, AIVContext context) {
        return run(gate, context, 0);
    }

    GateResult run(QualityGate gate, AIVContext context, long gateTimeoutSeconds) {
        if (seconds <= 0) {
            return Orchestrator.evaluateGate(gate, context, gateTimeoutSeconds);
        }
        long remaining = deadlineNanos - clock.getAsLong();
        if (exhausted || remaining <= 0) {
            exhausted = true;
            return skipped(gate.getId(), "not started");
        }
        if (worker == null) {
            worker = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "aiv-gate");
                t.setDaemon(true); // an abandoned gate must not keep the JVM alive
                return t;
            });
        }
        long gateLimit = TimeUnit.SECONDS.toNanos(gateTimeoutSeconds);
        boolean gateLimited = gateTimeoutSeconds > 0 && gateLimit < remaining;
        Future<GateResult> future = worker.submit(() -> gate.evaluate(context));
        try {
            return future.get(gateLimited ? gateLimit : remaining, TimeUnit.NANOSECONDS);
        } catch (TimeoutException overBudget) {
            if (gateLimited) {
                future.cancel(true);
                worker.shutdownNow();
                worker = null;
                return new GateResult(gate.getId(), true,
                        "SKIPPED " + gate.getId() + ": exceeded gate_timeout_seconds=" + gateTimeoutSeconds);
            }
            future.cancel(true);
            exhausted = true;
            return skipped(gate.getId(), "stopped before it finished");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            future.cancel(true);
            exhausted = true;
            return skipped(gate.getId(), "interrupted");
        } catch (ExecutionException failed) {
            // QualityGate.evaluate declares no checked exception, so the cause is an Error or a RuntimeException.
            if (failed.getCause() instanceof Error error) {
                throw error;
            }
            throw (RuntimeException) failed.getCause();
        }
    }

    private GateResult skipped(String gateId, String how) {
        unfinished.add(gateId);
        return new GateResult(gateId, true, "SKIPPED: run budget of " + seconds + "s reached; gate " + how, false,
                List.of());
    }

    /** One line naming the gates the budget cut off, or null when every gate finished. */
    String notice() {
        return unfinished.isEmpty() ? null : "[RUN-BUDGET] run budget of " + seconds + "s reached; not checked by: "
                + String.join(", ", unfinished) + ". Raise max_seconds (or AIV_MAX_SECONDS) to check them.";
    }

    boolean enabled() {
        return seconds > 0;
    }

    long remainingNanos() {
        if (exhausted) {
            return 0;
        }
        return Math.max(0, deadlineNanos - clock.getAsLong());
    }

    /** Thrown when optional adjudication cannot finish within the run budget. */
    static final class AdjudicationStopped extends RuntimeException {
        AdjudicationStopped(String reason) {
            super(reason);
        }
    }

    io.github.vaquarkhan.aiv.port.FindingAdjudicator.Verdicts adjudicate(
            io.github.vaquarkhan.aiv.port.FindingAdjudicator adjudicator, AIVContext context,
            List<io.github.vaquarkhan.aiv.model.Finding> findings) {
        if (!enabled()) {
            return adjudicator.adjudicate(context, findings);
        }
        long remaining = remainingNanos();
        if (remaining <= 0) {
            throw new AdjudicationStopped("run budget of " + seconds + "s reached; advisory findings remain visible");
        }
        ExecutorService pool = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "aiv-adjudication");
            t.setDaemon(true);
            return t;
        });
        AIVContext limited = context.withMetadata(AIVContext.ADJUDICATION_REMAINING,
                java.time.Duration.ofNanos(remaining));
        Future<io.github.vaquarkhan.aiv.port.FindingAdjudicator.Verdicts> future = pool.submit(
                () -> adjudicator.adjudicate(limited, findings));
        try {
            return future.get(remaining, TimeUnit.NANOSECONDS);
        } catch (TimeoutException overBudget) {
            future.cancel(true);
            exhausted = true;
            throw new AdjudicationStopped("run budget of " + seconds + "s reached; advisory findings remain visible");
        } catch (InterruptedException interrupted) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new AdjudicationStopped("adjudication interrupted; advisory findings remain visible");
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof Error error) {
                throw error;
            }
            throw (RuntimeException) failed.getCause();
        } finally {
            pool.shutdownNow();
        }
    }

    void close() {
        if (worker != null) {
            worker.shutdownNow();
        }
    }
}
