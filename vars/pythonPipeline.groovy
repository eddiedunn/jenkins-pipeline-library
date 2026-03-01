#!/usr/bin/env groovy

import com.pipeline.ci.RuntimeVersionManager
import com.pipeline.ci.HooksManager
import com.pipeline.ci.strategies.PipelineStrategy
import com.pipeline.ci.strategies.UVPythonPipelineStrategy
import com.pipeline.ci.strategies.DockerBuildStrategy

/**
 * Main entry point for the Jenkins Pipeline Library
 *
 * This is the primary DSL closure that orchestrates pipeline execution with:
 * - Strategy pattern for different project types (Python, Docker, etc.)
 * - Runtime version management (JDK, Python, Node, etc.)
 * - Lifecycle hooks for custom behavior injection
 * - Configuration merging (user config + strategy defaults)
 *
 * Usage Example:
 * ```groovy
 * @Library('pipeline-library') _
 * pipelineLibrary {
 *     strategy = 'uv-python'  // or 'docker-build', or auto-detect
 *     pypiIndexUrl = 'https://pypi.org/simple'
 *     publishWheel = true
 *     publishImage = false
 *
 *     runtimeVersions = [
 *         python: '3.11',
 *         jdk: '17'
 *     ]
 *
 *     hooks {
 *         beforeTest {
 *             // Custom hook implementation
 *             echo "Setting up test environment..."
 *         }
 *         afterTest {
 *             // Cleanup
 *             echo "Cleaning up test environment..."
 *         }
 *     }
 * }
 * ```
 */
def call(Closure body) {
    // Parse configuration from DSL closure
    def config = [:]
    body.resolveStrategy = Closure.DELEGATE_FIRST
    body.delegate = config
    body()

    // Initialize infrastructure components
    echo "[PIPELINE] Initializing Pipeline Library..."

    // 1. Create RuntimeVersionManager
    RuntimeVersionManager versionManager = new RuntimeVersionManager(
        this,
        config.runtimeVersions ?: [:],
        config.dockerRegistry
    )
    echo "[PIPELINE] RuntimeVersionManager initialized with versions: ${versionManager.getAllVersions()}"

    // 2. Create HooksManager
    HooksManager hooksManager = new HooksManager()

    // Register hooks if provided via the hooks {} block
    if (config.hooks instanceof Closure) {
        def hooksConfig = [:]
        Closure hooksClosure = config.hooks as Closure
        hooksClosure.resolveStrategy = Closure.DELEGATE_FIRST
        hooksClosure.delegate = new HooksRegistrar(hooksManager)
        hooksClosure()
        echo "[PIPELINE] Registered hooks: ${hooksManager.getRegisteredHooks()}"
    }

    // 3. Select or auto-detect strategy
    PipelineStrategy strategy = null
    String strategyName = config.strategy

    if (strategyName) {
        // User explicitly specified strategy
        echo "[PIPELINE] User-specified strategy: ${strategyName}"
        strategy = instantiateStrategy(strategyName)

        if (!strategy) {
            error("[PIPELINE] Strategy '${strategyName}' not found. Available strategies: uv-python, docker-build")
        }

        // Validate that the selected strategy can execute
        if (!strategy.validate(this)) {
            echo "[PIPELINE] WARNING: Strategy '${strategyName}' validation failed. Project may not be compatible."
            echo "[PIPELINE] Continuing anyway since strategy was explicitly specified..."
        }
    } else {
        // Auto-detect strategy
        echo "[PIPELINE] Auto-detecting strategy..."
        strategy = autoDetectStrategy()

        if (!strategy) {
            error("[PIPELINE] Could not auto-detect project type. Please specify 'strategy' parameter. Available: uv-python, docker-build")
        }

        echo "[PIPELINE] Auto-detected strategy: ${strategy.getName()}"
    }

    // 4. Merge configuration (user config overrides strategy defaults)
    Map strategyDefaults = strategy.getDefaultConfig()
    Map mergedConfig = strategyDefaults + config

    // Add infrastructure components to config
    mergedConfig.versionManager = versionManager
    mergedConfig.hooks = hooksManager

    // 5. Log strategy selection and version info
    echo "[PIPELINE] =========================================="
    echo "[PIPELINE] Strategy: ${strategy.getName()}"
    echo "[PIPELINE] Python version: ${versionManager.getVersion('python')}"
    echo "[PIPELINE] JDK version: ${versionManager.getVersion('jdk')}"
    echo "[PIPELINE] Docker registry: ${versionManager.getRegistry()}"
    echo "[PIPELINE] Registered hooks: ${hooksManager.getRegisteredHooks()}"
    echo "[PIPELINE] =========================================="

    // 6. Execute strategy with merged configuration
    try {
        echo "[PIPELINE] Executing ${strategy.getName()} strategy..."
        strategy.execute(this, mergedConfig)
        echo "[PIPELINE] Strategy execution completed successfully"
    } catch (Exception e) {
        echo "[PIPELINE] ERROR: Strategy execution failed: ${e.message}"
        throw e
    } finally {
        echo "[PIPELINE] Pipeline cleanup complete"
    }
}

/**
 * Instantiate strategy by name
 */
private PipelineStrategy instantiateStrategy(String strategyName) {
    switch (strategyName?.toLowerCase()) {
        case 'uv-python':
        case 'python':
        case 'uvpython':
            return new UVPythonPipelineStrategy()
        case 'docker-build':
        case 'docker':
        case 'dockerbuild':
            return new DockerBuildStrategy()
        default:
            return null
    }
}

/**
 * Auto-detect strategy based on project files
 */
private PipelineStrategy autoDetectStrategy() {
    // Try each strategy in priority order
    List<PipelineStrategy> strategies = [
        new UVPythonPipelineStrategy(),
        new DockerBuildStrategy()
    ]

    for (PipelineStrategy strategy : strategies) {
        echo "[PIPELINE] Trying strategy: ${strategy.getName()}..."
        if (strategy.validate(this)) {
            echo "[PIPELINE] ✓ Strategy '${strategy.getName()}' validation passed"
            return strategy
        } else {
            echo "[PIPELINE] ✗ Strategy '${strategy.getName()}' validation failed"
        }
    }

    return null
}

/**
 * Helper class for registering hooks via DSL
 */
class HooksRegistrar implements Serializable {
    private final HooksManager hooksManager

    HooksRegistrar(HooksManager hooksManager) {
        this.hooksManager = hooksManager
    }

    def methodMissing(String name, def args) {
        if (args.length == 1 && args[0] instanceof Closure) {
            hooksManager.registerHook(name, args[0] as Closure)
        } else {
            throw new IllegalArgumentException("Hook '${name}' must be called with a single Closure argument")
        }
    }
}
