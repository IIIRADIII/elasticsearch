/*
 * Copyright Elasticsearch B.V. and/or licensed to Elasticsearch B.V. under one
 * or more contributor license agreements. Licensed under the Elastic License
 * 2.0; you may not use this file except in compliance with the Elastic License
 * 2.0.
 */

package org.elasticsearch.xpack.core.ilm;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.lucene.util.SetOnce;
import org.elasticsearch.cluster.ProjectState;
import org.elasticsearch.cluster.metadata.IndexMetadata;
import org.elasticsearch.cluster.metadata.ProjectMetadata;
import org.elasticsearch.index.Index;

import java.util.Objects;
import java.util.function.BiPredicate;

/**
 * This step changes its {@link #getNextStepKey()} depending on the
 * outcome of a defined predicate. It performs no changes to the
 * cluster state.
 */
public class BranchingStep extends ClusterStateActionStep {
    public static final String NAME = "branch";

    private static final Logger logger = LogManager.getLogger(BranchingStep.class);

    private final StepKey nextStepKeyOnFalse;
    private final StepKey nextStepKeyOnTrue;
    private final BiPredicate<Index, ProjectMetadata> predicate;
    private final BiPredicate<Index, ProjectState> projectStatePredicate;
    private final SetOnce<Boolean> predicateValue;

    /**
     * {@link BranchingStep} is a step whose next step is based on
     * the return value of a specific predicate.
     *
     * @param key                the step's key
     * @param nextStepKeyOnFalse the key of the step to run if predicate returns false
     * @param nextStepKeyOnTrue  the key of the step to run if predicate returns true
     * @param predicate          the condition to check when deciding which step to run next
     */
    public BranchingStep(
        StepKey key,
        StepKey nextStepKeyOnFalse,
        StepKey nextStepKeyOnTrue,
        BiPredicate<Index, ProjectMetadata> predicate
    ) {
        this(
            key,
            nextStepKeyOnFalse,
            nextStepKeyOnTrue,
            predicate,
            (index, projectState) -> predicate.test(index, projectState.metadata())
        );
    }

    private BranchingStep(
        StepKey key,
        StepKey nextStepKeyOnFalse,
        StepKey nextStepKeyOnTrue,
        BiPredicate<Index, ProjectMetadata> predicate,
        BiPredicate<Index, ProjectState> projectStatePredicate
    ) {
        // super.nextStepKey is set to null since it is not used by this step
        super(key, null);
        this.nextStepKeyOnFalse = nextStepKeyOnFalse;
        this.nextStepKeyOnTrue = nextStepKeyOnTrue;
        this.predicate = predicate;
        this.projectStatePredicate = projectStatePredicate;
        this.predicateValue = new SetOnce<>();
    }

    /**
     * Creates a {@link BranchingStep} whose predicate can see the whole {@link ProjectState}, including the routing table, for
     * decisions that depend on shard allocation and not only on index metadata.
     *
     * @param key                the step's key
     * @param nextStepKeyOnFalse the key of the step to run if predicate returns false
     * @param nextStepKeyOnTrue  the key of the step to run if predicate returns true
     * @param predicate          the condition to check when deciding which step to run next
     */
    public static BranchingStep withProjectState(
        StepKey key,
        StepKey nextStepKeyOnFalse,
        StepKey nextStepKeyOnTrue,
        BiPredicate<Index, ProjectState> predicate
    ) {
        return new BranchingStep(key, nextStepKeyOnFalse, nextStepKeyOnTrue, null, predicate);
    }

    @Override
    public boolean isRetryable() {
        return true;
    }

    @Override
    public ProjectState performAction(Index index, ProjectState projectState) {
        IndexMetadata indexMetadata = projectState.metadata().index(index);
        if (indexMetadata == null) {
            // Index must have been since deleted, ignore it
            logger.debug("[{}] lifecycle action for index [{}] executed but index no longer exists", getKey().action(), index.getName());
            return projectState;
        }
        predicateValue.set(projectStatePredicate.test(index, projectState));
        return projectState;
    }

    /**
     * This method returns the next step to execute based on the predicate. If
     * the predicate returned true, then nextStepKeyOnTrue is the key of the
     * next step to run, otherwise nextStepKeyOnFalse is.
     * <p>
     * throws {@link UnsupportedOperationException} if performAction was not called yet
     *
     * @return next step to execute
     */
    @Override
    public final StepKey getNextStepKey() {
        if (predicateValue.get() == null) {
            throw new IllegalStateException("Cannot call getNextStepKey before performAction");
        }
        return predicateValue.get() ? nextStepKeyOnTrue : nextStepKeyOnFalse;
    }

    /**
     * @return the next step if {@code predicate} is false
     */
    final StepKey getNextStepKeyOnFalse() {
        return nextStepKeyOnFalse;
    }

    /**
     * @return the next step if {@code predicate} is true
     */
    final StepKey getNextStepKeyOnTrue() {
        return nextStepKeyOnTrue;
    }

    /**
     * @return the metadata-only predicate, or {@code null} if this step was created with {@link #withProjectState}
     */
    public final BiPredicate<Index, ProjectMetadata> getPredicate() {
        return predicate;
    }

    /**
     * @return the predicate evaluated against the whole project state
     */
    public final BiPredicate<Index, ProjectState> getProjectStatePredicate() {
        return projectStatePredicate;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        if (super.equals(o) == false) return false;
        BranchingStep that = (BranchingStep) o;
        return super.equals(o)
            && Objects.equals(nextStepKeyOnFalse, that.nextStepKeyOnFalse)
            && Objects.equals(nextStepKeyOnTrue, that.nextStepKeyOnTrue);
    }

    @Override
    public int hashCode() {
        return Objects.hash(super.hashCode(), nextStepKeyOnFalse, nextStepKeyOnTrue);
    }
}
