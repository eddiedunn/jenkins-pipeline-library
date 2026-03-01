package com.pipeline.ci

import com.cloudbees.groovy.cps.NonCPS

/**
 * HooksManager - Manages lifecycle hooks for Jenkins pipelines
 *
 * Provides support for registering and executing lifecycle hooks at various
 * stages of the build process, enabling custom behavior injection without
 * modifying core pipeline logic.
 *
 * Standard lifecycle hooks:
 * - beforeBuild: Before dependency installation
 * - afterBuild: After build completes
 * - beforeTest: Before test execution (runs on Jenkins host)
 * - afterTest: After test execution (cleanup)
 * - beforePublish: Before artifact publishing
 * - afterPublish: After artifact publishing
 * - customBuild: Complete override of build stages
 *
 * Usage example:
 * ```groovy
 * def hooks = new HooksManager()
 * hooks.registerHook('beforeTest') {
 *     // Spin up test database on Jenkins host
 *     def dbContainer = docker.run("postgres:15")
 *     hooks.@configRef.databaseUrl = "postgresql://${dbContainer.ip}:5432/testdb"
 * }
 * ```
 */
class HooksManager implements Serializable {

    private static final long serialVersionUID = 1L

    private final Map<String, Closure> hooks = [:]

    // Shared configuration reference for state management
    // Hooks can store values here (e.g., databaseUrl) that strategies can read
    @groovy.transform.PackageScope
    Map configRef = [:]

    /**
     * Register a lifecycle hook
     * @param name Hook name (e.g., 'beforeTest', 'afterBuild')
     * @param closure Closure to execute when hook is triggered
     */
    def registerHook(String name, Closure closure) {
        if (!name) {
            throw new IllegalArgumentException("Hook name cannot be null or empty")
        }
        if (!closure) {
            throw new IllegalArgumentException("Hook closure cannot be null")
        }
        hooks[name] = closure
    }

    /**
     * Check if a hook is registered
     * @param name Hook name
     * @return true if hook exists, false otherwise
     */
    @NonCPS
    boolean hasHook(String name) {
        return hooks.containsKey(name)
    }

    /**
     * Execute a registered hook with optional arguments
     * @param name Hook name
     * @param args Optional arguments to pass to the hook
     * @return Result of hook execution, or null if hook doesn't exist
     */
    def executeHook(String name, Map args = [:]) {
        if (!hasHook(name)) {
            return null
        }

        try {
            Closure hook = hooks[name]
            if (args) {
                return hook.call(args)
            } else {
                return hook.call()
            }
        } catch (Exception e) {
            // Log failure but don't crash pipeline
            System.err.println("Hook '${name}' failed with error: ${e.message}")
            e.printStackTrace()
            return null
        }
    }

    /**
     * Execute a registered hook without arguments
     * @param name Hook name
     * @return Result of hook execution, or null if hook doesn't exist
     */
    def executeHook(String name) {
        return executeHook(name, [:])
    }

    /**
     * Get all registered hook names
     * @return Set of hook names
     */
    @NonCPS
    Set<String> getRegisteredHooks() {
        return hooks.keySet().clone()
    }

    /**
     * Remove a registered hook
     * @param name Hook name
     * @return true if hook was removed, false if it didn't exist
     */
    @NonCPS
    boolean removeHook(String name) {
        return hooks.remove(name) != null
    }

    /**
     * Clear all registered hooks
     */
    @NonCPS
    void clearAllHooks() {
        hooks.clear()
    }
}
