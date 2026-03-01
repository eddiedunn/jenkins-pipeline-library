package com.pipeline.ci.strategies

/**
 * Interface defining the contract for all pipeline strategies
 * Each project type should implement this interface
 */
interface PipelineStrategy extends Serializable {

    /**
     * Execute the pipeline strategy
     * @param steps Reference to Jenkins pipeline steps (DSL context)
     * @param config Configuration map passed from the pipeline
     */
    void execute(Object steps, Map config)

    /**
     * Get the name of this strategy
     * @return Strategy name/type
     */
    String getName()

    /**
     * Validate that this strategy can execute in the current context
     * @param steps Reference to Jenkins pipeline steps
     * @return true if strategy can execute, false otherwise
     */
    boolean validate(Object steps)

    /**
     * Get default configuration for this strategy
     * @return Map of default configuration values
     */
    Map getDefaultConfig()
}
