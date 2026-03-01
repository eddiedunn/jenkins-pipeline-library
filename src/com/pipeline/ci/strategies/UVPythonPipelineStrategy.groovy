package com.pipeline.ci.strategies

import com.pipeline.ci.RuntimeVersionManager
import com.cloudbees.groovy.cps.NonCPS

/**
 * Enhanced Python pipeline strategy with first-class UV support
 * Configurable for any internal package repository
 */
class UVPythonPipelineStrategy implements PipelineStrategy {

    @Override
    void execute(Object steps, Map config) {
        def pipelineStartTime = System.currentTimeMillis()
        steps.echo "Executing UV Python Pipeline Strategy"

        Map effectiveConfig = getDefaultConfig() + config
        Map stageMetrics = [:]

        // Get version manager from config if available
        RuntimeVersionManager versionManager = config.versionManager
        if (versionManager) {
            steps.echo "Using Python version: ${versionManager.getVersion('python')}"

            // Set Python environment variables
            Map pythonEnv = versionManager.getPythonEnvironment()
            pythonEnv.each { key, value ->
                steps.env[key] = value
            }
        }

        String packageManager = detectPackageManager(steps, effectiveConfig)
        steps.echo "Detected package manager: ${packageManager}"

        // Force Docker execution for UV (needs consistent environment)
        try {
            if (packageManager == 'uv' || config.useDocker || config.publishImage) {
                executeWithDocker(steps, effectiveConfig, packageManager, stageMetrics)
            } else {
                executeNative(steps, effectiveConfig, packageManager, stageMetrics)
            }
        } finally {
            // Log total pipeline duration
            def totalDuration = (System.currentTimeMillis() - pipelineStartTime) / 1000
            steps.echo "✓ Total pipeline duration: ${totalDuration}s"

            // Store build metrics
            storeBuildMetrics(steps, stageMetrics, totalDuration)
        }
    }

    /**
     * Resolve Docker image to use for build
     */
    private String resolveDockerImage(Object steps, Map config, Map versionContext) {
        String dockerImage = null

        if (config.buildDockerfile && steps.fileExists(config.buildDockerfile)) {
            dockerImage = buildDockerfileImage(steps, config, versionContext)
            steps.echo "Using built Docker image: ${dockerImage}"
        } else if (config.buildPythonImage) {
            dockerImage = config.buildPythonImage
            steps.echo "Using custom Docker image: ${dockerImage}"
        } else if (config.versionManager) {
            dockerImage = config.versionManager.getDockerImage('python')
            steps.echo "Using versionManager Docker image: ${dockerImage}"
        } else {
            dockerImage = "python:${config.buildPythonImageTag ?: '3.11-slim'}"
            steps.echo "Using default Docker image: ${dockerImage}"
        }

        return dockerImage
    }

    /**
     * Build Docker environment variables
     */
    private Map buildDockerEnvironment(Object steps, Map config) {
        Map dockerEnv = [:]
        if (config.versionManager) {
            dockerEnv = config.versionManager.getPythonEnvironment()
        }

        // Add PyPI index URL
        dockerEnv.PIP_INDEX_URL = config.pypiIndexUrl ?: steps.env.PYPI_INDEX_URL ?: 'https://pypi.org/simple'
        dockerEnv.PIP_TRUSTED_HOST = config.pypiTrustedHost ?: ''
        dockerEnv.UV_INDEX_URL = dockerEnv.PIP_INDEX_URL
        dockerEnv.UV_CACHE_DIR = '/tmp/uv-cache'
        dockerEnv.PYTHONDONTWRITEBYTECODE = '1'
        dockerEnv.PYTHONUNBUFFERED = '1'

        steps.echo "Using PyPI index: ${dockerEnv.PIP_INDEX_URL}"

        return dockerEnv
    }

    /**
     * Execute hooks and setup environment before Docker execution
     */
    private void executeHooksAndSetupEnv(Object steps, Map config, Map dockerEnv) {
        // Execute beforeTest hook
        if (config.get('runTests') && config.hooks?.hasHook('beforeTest')) {
            steps.echo "[STRATEGY] Executing beforeTest hook OUTSIDE container..."
            config.hooks.executeHook('beforeTest')
        }

        // If beforeTest hook set a database URL, inject it into Docker environment
        def hookConfig = config.hooks?.@configRef
        if (hookConfig?.databaseUrl) {
            dockerEnv.DATABASE_URL = hookConfig.databaseUrl
            dockerEnv.TEST_DATABASE_URL = hookConfig.databaseUrl
            steps.echo "[STRATEGY] Injecting DATABASE_URL from beforeTest hook: ${hookConfig.databaseUrl}"
        }
    }

    /**
     * Build Docker arguments string from environment variables
     */
    private String buildDockerArgs(Map dockerEnv, Map config) {
        String dockerArgs = ''
        dockerEnv.each { key, value ->
            dockerArgs += " -e ${key}='${value}'"
        }

        if (config.additionalDockerArgs) {
            dockerArgs += " ${config.additionalDockerArgs}"
        }

        return dockerArgs
    }

    /**
     * Execute cleanup hooks after Docker execution
     */
    private void executeCleanupHooks(Object steps, Map config) {
        if (config.get('runTests') && config.hooks?.hasHook('afterTest')) {
            steps.echo "[STRATEGY] Executing afterTest hook OUTSIDE container..."
            try {
                config.hooks.executeHook('afterTest')
            } catch (Exception e) {
                steps.echo "[STRATEGY] WARNING: afterTest hook failed: ${e.message}"
            }
        }
    }

    /**
     * Run all pipeline stages inside Docker container
     */
    private void runPipelineStages(Object steps, Map config, String packageManager, Map versionContext, Map dockerEnv, Map stageMetrics) {
        // Check if customBuild hook is defined
        if (config.hooks?.hasHook('customBuild')) {
            steps.echo "[HOOKS] Executing customBuild hook (replaces standard build stages)"
            def result = config.hooks.executeHook('customBuild')
            steps.echo "[HOOKS] customBuild hook completed"
            if (result == false) {
                steps.echo "[HOOKS] customBuild returned false, continuing with standard stages"
            } else {
                steps.echo "[HOOKS] customBuild handled all build stages, skipping standard stages"
                return
            }
        }

        // Execute beforeBuild hook
        config.hooks?.executeHook('beforeBuild')

        // Stage: Version Info
        steps.stage('Version Info') {
            def startTime = System.currentTimeMillis()
            try {
                steps.echo "Project: ${versionContext.projectName}"
                steps.echo "Semantic Version: ${versionContext.semanticVersion}"
                steps.echo "Hybrid Version: ${versionContext.version}"
                steps.writeFile file: 'version.txt', text: "${versionContext.version}\n"
                steps.archiveArtifacts artifacts: 'version.txt', allowEmptyArchive: false
            } finally {
                def duration = (System.currentTimeMillis() - startTime) / 1000
                stageMetrics['Version Info'] = duration
                steps.echo "✓ Stage completed in ${duration}s"
            }
        }

        // Stage: Setup
        steps.stage('Setup Python Environment') {
            def startTime = System.currentTimeMillis()
            try {
                steps.echo "Setting up Python environment with ${packageManager}"

                if (packageManager == 'uv') {
                    setupUV(steps, config, dockerEnv)
                } else if (packageManager == 'poetry') {
                    setupPoetry(steps, config)
                } else {
                    setupPip(steps, config)
                }
            } finally {
                def duration = (System.currentTimeMillis() - startTime) / 1000
                stageMetrics['Setup Python Environment'] = duration
                steps.echo "✓ Stage completed in ${duration}s"
            }
        }

        // Stage: Build/Install
        steps.stage('Install Dependencies') {
            def startTime = System.currentTimeMillis()
            try {
                if (packageManager == 'uv') {
                    steps.sh """
                        set -e
                        export UV_INSTALL_DIR="/tmp/uv-\${USER:-jenkins}"
                        export HOME="\${UV_INSTALL_DIR}"
                        export UV_CACHE_DIR="/tmp/uv-cache"
                        export UV_PYTHON_PREFERENCE="only-system"
                        export PATH="\${UV_INSTALL_DIR}/bin:\${UV_INSTALL_DIR}/.local/bin:\$PATH"

                        umask 022
                        uv sync --frozen --all-extras
                        uv pip list
                        chmod 644 uv.lock 2>/dev/null || true
                    """.stripIndent()
                } else if (packageManager == 'poetry') {
                    steps.sh "poetry install"
                } else {
                    steps.sh """
                        set -e
                        . venv/bin/activate
                        pip install -e .[dev]
                        pip list
                    """.stripIndent()
                }
            } finally {
                def duration = (System.currentTimeMillis() - startTime) / 1000
                stageMetrics['Install Dependencies'] = duration
                steps.echo "✓ Stage completed in ${duration}s"
            }
        }

        // Execute afterBuild hook
        config.hooks?.executeHook('afterBuild')

        // Stage: Tests
        if (config.get('runTests')) {
            steps.stage('Run Tests') {
                def startTime = System.currentTimeMillis()
                try {
                    steps.echo "Running Python tests"
                    def testCommand = config.get('testCommand') ?: 'pytest'

                    if (packageManager == 'uv') {
                        steps.sh """
                            set -e
                            export UV_INSTALL_DIR="/tmp/uv-\${USER:-jenkins}"
                            export HOME="\${UV_INSTALL_DIR}"
                            export UV_CACHE_DIR="/tmp/uv-cache"
                            export UV_PYTHON_PREFERENCE="only-system"
                            export PATH="\${UV_INSTALL_DIR}/bin:\${UV_INSTALL_DIR}/.local/bin:\$PATH"
                            uv run ${testCommand}
                        """.stripIndent()
                    } else if (packageManager == 'poetry') {
                        steps.sh "poetry run ${testCommand}"
                    } else {
                        steps.sh ". venv/bin/activate && ${testCommand}"
                    }
                } finally {
                    def duration = (System.currentTimeMillis() - startTime) / 1000
                    stageMetrics['Run Tests'] = duration
                    steps.echo "✓ Stage completed in ${duration}s"
                }
            }
        }

        // Stage: Linting
        if (config.get('runLinting')) {
            steps.stage('Run Linting') {
                steps.echo "Running Python linting"
                def lintCommand = config.get('lintCommand') ?: 'flake8'

                if (packageManager == 'uv') {
                    steps.sh """
                        set -e
                        export UV_INSTALL_DIR="/tmp/uv-\${USER:-jenkins}"
                        export HOME="\${UV_INSTALL_DIR}"
                        export UV_CACHE_DIR="/tmp/uv-cache"
                        export UV_PYTHON_PREFERENCE="only-system"
                        export PATH="\${UV_INSTALL_DIR}/bin:\${UV_INSTALL_DIR}/.local/bin:\$PATH"
                        uv run ${lintCommand} || true
                    """.stripIndent()
                } else if (packageManager == 'poetry') {
                    steps.sh "poetry run ${lintCommand} || true"
                } else {
                    steps.sh ". venv/bin/activate && ${lintCommand} || true"
                }
            }
        }

        // Stage: Security Scan
        if (config.get('runSecurityScan')) {
            steps.stage('Security Scan') {
                runSecurityScan(steps, config, packageManager)
            }
        }

        // Stage: Build artifacts
        if (config.get('buildWheel')) {
            steps.stage('Build Wheel') {
                def startTime = System.currentTimeMillis()
                try {
                    steps.echo "Building Python wheel with version ${versionContext.version}"

                    updatePyprojectVersion(steps, versionContext.version)

                    if (packageManager == 'uv') {
                        steps.sh """
                            set -e
                            export UV_INSTALL_DIR="/tmp/uv-\${USER:-jenkins}"
                            export HOME="\${UV_INSTALL_DIR}"
                            export UV_CACHE_DIR="/tmp/uv-cache"
                            export UV_PYTHON_PREFERENCE="only-system"
                            export PATH="\${UV_INSTALL_DIR}/bin:\${UV_INSTALL_DIR}/.local/bin:\$PATH"
                            uv build --wheel
                            ls -lh dist/
                        """.stripIndent()
                    } else {
                        steps.sh """
                            set -e
                            . venv/bin/activate
                            python -m build --wheel
                            ls -lh dist/
                        """.stripIndent()
                    }

                    // Normalize wheel filename per PEP 427
                    steps.sh """
                        for WHEEL in dist/*.whl; do
                            [ -f "\$WHEEL" ] || continue
                            BASENAME=\$(basename "\$WHEEL")
                            NEW_NAME=\$(echo "\$BASENAME" | sed 's/+/_/g')
                            if [ "\$BASENAME" != "\$NEW_NAME" ]; then
                                mv "\$WHEEL" "dist/\$NEW_NAME"
                                echo "Normalized wheel filename: \$BASENAME -> \$NEW_NAME"
                            else
                                echo "Wheel already normalized: \$BASENAME"
                            fi
                        done
                        echo "All wheels normalized:"
                        ls -lh dist/
                    """.stripIndent()

                    steps.archiveArtifacts artifacts: 'dist/*.whl', fingerprint: true

                    // Publish to package repository if enabled
                    if (config.get('publishWheel', false)) {
                        publishWheel(steps, config, versionContext)
                    }
                } finally {
                    def duration = (System.currentTimeMillis() - startTime) / 1000
                    stageMetrics['Build Wheel'] = duration
                    steps.echo "✓ Stage completed in ${duration}s"
                }
            }
        }
    }

    private void executeWithDocker(Object steps, Map config, String packageManager, Map stageMetrics) {
        // Prepare hybrid versioning (semantic + build metadata) FIRST
        Map versionContext = prepareVersion(steps, config)
        String dockerImage = resolveDockerImage(steps, config, versionContext)
        Map dockerEnv = buildDockerEnvironment(steps, config)

        executeHooksAndSetupEnv(steps, config, dockerEnv)

        try {
            String dockerArgs = buildDockerArgs(dockerEnv, config)

            if (config.additionalDockerArgs) {
                steps.echo "Additional Docker args: ${config.additionalDockerArgs}"
            }

            try {
                steps.docker.image(dockerImage).inside(dockerArgs) {
                    runPipelineStages(steps, config, packageManager, versionContext, dockerEnv, stageMetrics)
                }
            } catch (Exception dockerEx) {
                if (dockerEx.message?.contains('Failed to rm container')) {
                    steps.echo "[DOCKER] Cleanup race condition (non-fatal): ${dockerEx.message}"
                } else {
                    throw dockerEx
                }
            }
        } finally {
            executeCleanupHooks(steps, config)
            cleanupDocker(steps, config)
        }

        // Build and publish Docker image (runs on Jenkins host)
        if (config.get('publishImage', false)) {
            if (!config.get('publishWheel', false)) {
                config.hooks?.executeHook('beforePublish')
            }

            buildAndPublishDockerImage(steps, config, versionContext)

            if (!config.get('publishWheel', false)) {
                config.hooks?.executeHook('afterPublish')
            }
        }
    }

    /**
     * Setup UV package manager
     */
    private void setupUV(Object steps, Map config, Map env) {
        String uvVersion = config.uvVersion ?: '0.5.8'
        String pipIndexUrl = env.PIP_INDEX_URL
        String pipTrustedHost = env.PIP_TRUSTED_HOST

        // Escape single quotes in URLs using '\'' pattern
        String escapedPipIndexUrl = pipIndexUrl.replaceAll("'", "'\\\\''")
        String escapedPipTrustedHost = pipTrustedHost ? pipTrustedHost.replaceAll("'", "'\\\\''") : ""

        String trustHostArgs = pipTrustedHost ? "--trusted-host '${escapedPipTrustedHost}'" : ""

        steps.sh """
            set -e
            echo "Installing UV ${uvVersion}"

            export UV_INSTALL_DIR="/tmp/uv-\${USER:-jenkins}"
            mkdir -p "\${UV_INSTALL_DIR}/bin"
            export PATH="\${UV_INSTALL_DIR}/bin:\$PATH"
            export HOME="\${UV_INSTALL_DIR}"
            echo "Using UV_INSTALL_DIR: \${UV_INSTALL_DIR}"

            pip install --user --no-cache-dir --index-url '${escapedPipIndexUrl}' ${trustHostArgs} uv==${uvVersion} 2>&1 || {
                echo "Warning: pip install failed, trying with python -m pip..."
                python -m pip install --user --no-cache-dir --index-url '${escapedPipIndexUrl}' ${trustHostArgs} uv==${uvVersion} 2>&1 || {
                    echo "Warning: UV not in repo or pip install failed"
                    echo "Attempting standalone installer..."

                    if command -v wget >/dev/null 2>&1; then
                        wget -qO- https://astral.sh/uv/${uvVersion}/install.sh | sh
                    elif command -v curl >/dev/null 2>&1; then
                        curl -LsSf https://astral.sh/uv/${uvVersion}/install.sh | sh
                    else
                        echo "ERROR: Neither wget nor curl found"
                        exit 1
                    fi
                }
            }

            export PATH="\${UV_INSTALL_DIR}/bin:\${UV_INSTALL_DIR}/.local/bin:\$PATH"

            uv --version || {
                echo "ERROR: UV installation failed"
                echo "PATH: \$PATH"
                exit 1
            }

            export UV_INDEX_URL='${escapedPipIndexUrl}'
            export UV_CACHE_DIR="/tmp/uv-cache"

            echo "✅ UV ${uvVersion} installed successfully"
            echo "Using PyPI index: \${UV_INDEX_URL}"
        """.stripIndent()
    }

    /**
     * Setup Poetry package manager
     */
    private void setupPoetry(Object steps, Map config) {
        steps.sh """
            set -e
            echo "Installing dependencies with Poetry"
            poetry config virtualenvs.in-project true
            poetry --version
        """.stripIndent()
    }

    /**
     * Setup pip with venv
     */
    private void setupPip(Object steps, Map config) {
        steps.sh """
            set -e
            echo "Setting up Python virtual environment with pip"
            python3 -m venv venv
            . venv/bin/activate
            pip install --upgrade pip setuptools wheel
            python --version
            pip --version
        """.stripIndent()
    }

    /**
     * Native execution (without Docker)
     */
    private void executeNative(Object steps, Map effectiveConfig, String packageManager, Map stageMetrics) {
        steps.stage('Setup') {
            def startTime = System.currentTimeMillis()
            try {
                steps.echo "Setting up Python environment"
                steps.echo "Using package manager: ${packageManager}"

                if (packageManager == 'uv') {
                    steps.sh """
                        umask 022
                        uv venv
                        uv sync
                        chmod 644 uv.lock 2>/dev/null || true
                    """.stripIndent()
                } else if (packageManager == 'poetry') {
                    steps.sh "poetry install"
                } else {
                    steps.sh "python3 -m venv venv"
                    steps.sh ". venv/bin/activate && pip install -e .[dev]"
                }
            } finally {
                def duration = (System.currentTimeMillis() - startTime) / 1000
                stageMetrics['Setup'] = duration
                steps.echo "✓ Stage completed in ${duration}s"
            }
        }

        if (effectiveConfig.get('runTests')) {
            steps.stage('Test') {
                def startTime = System.currentTimeMillis()
                try {
                    steps.echo "Running Python tests"
                    def testCommand = effectiveConfig.get('testCommand') ?: 'pytest'

                    if (packageManager == 'uv') {
                        steps.sh "uv run ${testCommand}"
                    } else if (packageManager == 'poetry') {
                        steps.sh "poetry run ${testCommand}"
                    } else {
                        steps.sh ". venv/bin/activate && ${testCommand}"
                    }
                } finally {
                    def duration = (System.currentTimeMillis() - startTime) / 1000
                    stageMetrics['Test'] = duration
                    steps.echo "✓ Stage completed in ${duration}s"
                }
            }
        }

        if (effectiveConfig.get('runLinting')) {
            steps.stage('Lint') {
                def startTime = System.currentTimeMillis()
                try {
                    steps.echo "Running Python linting"
                    def lintCommand = effectiveConfig.get('lintCommand') ?: 'flake8'

                    if (packageManager == 'uv') {
                        steps.sh "uv run ${lintCommand}"
                    } else if (packageManager == 'poetry') {
                        steps.sh "poetry run ${lintCommand}"
                    } else {
                        steps.sh ". venv/bin/activate && ${lintCommand}"
                    }
                } finally {
                    def duration = (System.currentTimeMillis() - startTime) / 1000
                    stageMetrics['Lint'] = duration
                    steps.echo "✓ Stage completed in ${duration}s"
                }
            }
        }
    }

    /**
     * Detect package manager from project files
     */
    private String detectPackageManager(Object steps, Map config) {
        def packageManager = config.get('packageManager')
        if (packageManager) {
            steps.echo "Package manager explicitly set to: ${packageManager}"
            return packageManager
        }

        if (steps.fileExists('uv.lock')) {
            steps.echo "Found uv.lock - using UV package manager"
            return 'uv'
        } else if (steps.fileExists('poetry.lock')) {
            steps.echo "Found poetry.lock - using Poetry package manager"
            return 'poetry'
        } else if (steps.fileExists('pyproject.toml')) {
            def poetryCheck = steps.sh(
                script: "grep -q '\\[tool.poetry\\]' pyproject.toml",
                returnStatus: true
            )
            if (poetryCheck == 0) {
                steps.echo "Found [tool.poetry] in pyproject.toml - using Poetry"
                return 'poetry'
            }
        }

        steps.echo "No lockfile found - defaulting to pip"
        return 'pip'
    }

    @Override
    String getName() {
        return 'uv-python'
    }

    @Override
    boolean validate(Object steps) {
        return steps.fileExists('pyproject.toml') ||
               steps.fileExists('requirements.txt') ||
               steps.fileExists('setup.py')
    }

    @Override
    Map getDefaultConfig() {
        return [
            buildPythonImageTag: '3.11-slim',
            buildPythonImage: null,
            buildDockerfile: null,
            testCommand: 'pytest',
            lintCommand: 'ruff check .',
            runTests: true,
            runLinting: true,
            runSecurityScan: true,
            buildWheel: true,
            publishWheel: false,
            uvVersion: '0.5.8',
            securityScanFailOnIssues: false,
            pypiIndexUrl: null,  // Defaults to https://pypi.org/simple
            pypiTrustedHost: null,
            packageRepositoryUrl: null,
            packageRepositoryCredentialsId: null,
            // OCI/Docker configuration
            publishImage: false,
            dockerImageName: null,
            dockerfile: 'Dockerfile',
            dockerContext: '.',
            dockerRegistry: null,
            dockerBaseRegistry: null,
            dockerTags: null,
            dockerCredentialsId: null
        ]
    }

    /**
     * Run security scan using Ruff's S rules
     */
    private void runSecurityScan(Object steps, Map config, String packageManager) {
        steps.echo "Running Ruff security scan (--select S)..."

        boolean failOnIssues = config.get('securityScanFailOnIssues', false)

        try {
            String ruffCmd = "ruff check --select S --output-format json . > security-results.json 2>&1"

            if (packageManager == 'uv') {
                steps.sh """
                    set -e
                    export UV_INSTALL_DIR="/tmp/uv-\${USER:-jenkins}"
                    export HOME="\${UV_INSTALL_DIR}"
                    export UV_CACHE_DIR="/tmp/uv-cache"
                    export UV_PYTHON_PREFERENCE="only-system"
                    export PATH="\${UV_INSTALL_DIR}/bin:\${UV_INSTALL_DIR}/.local/bin:\$PATH"

                    uv run ${ruffCmd} || true

                    if [ -s security-results.json ] && [ "\$(cat security-results.json)" != "[]" ]; then
                        echo "Security issues detected"
                        uv run ruff check --select S . || ${failOnIssues ? 'exit 1' : 'echo "Security scan found issues (non-blocking)"'}
                    else
                        echo "No security issues found"
                    fi
                """.stripIndent()
            } else if (packageManager == 'poetry') {
                steps.sh """
                    set -e
                    poetry run ${ruffCmd} || true
                    if [ -s security-results.json ] && [ "\$(cat security-results.json)" != "[]" ]; then
                        echo "Security issues detected"
                        poetry run ruff check --select S . || ${failOnIssues ? 'exit 1' : 'echo "Security scan found issues (non-blocking)"'}
                    else
                        echo "No security issues found"
                    fi
                """.stripIndent()
            } else {
                steps.sh """
                    set -e
                    . venv/bin/activate
                    ${ruffCmd} || true
                    if [ -s security-results.json ] && [ "\$(cat security-results.json)" != "[]" ]; then
                        echo "Security issues detected"
                        ruff check --select S . || ${failOnIssues ? 'exit 1' : 'echo "Security scan found issues (non-blocking)"'}
                    else
                        echo "No security issues found"
                    fi
                """.stripIndent()
            }

            storeSecurityResults(steps, config)
            steps.echo "Security scan completed"

        } catch (Exception e) {
            if (failOnIssues) {
                steps.error("Security scan failed: ${e.message}")
            } else {
                steps.echo "Security scan completed with warnings: ${e.message}"
            }
        }
    }

    /**
     * Parse and store security scan results
     */
    private void storeSecurityResults(Object steps, Map config) {
        try {
            if (!steps.fileExists('security-results.json')) {
                steps.echo "No security results file found, creating empty results"
                steps.writeFile file: 'security-results.json', text: '[]'
            }

            String resultsJson = steps.readFile('security-results.json')
            def results = steps.readJSON(text: resultsJson)

            int issuesCount = results instanceof List ? results.size() : 0

            steps.echo "Security scan summary:"
            steps.echo "  Total issues found: ${issuesCount}"

            if (issuesCount > 0 && results instanceof List) {
                def ruleGroups = results.groupBy { it.code ?: 'unknown' }
                steps.echo "  Issues by rule:"
                ruleGroups.each { code, issues ->
                    steps.echo "    ${code}: ${issues.size()}"
                }
            }

            steps.archiveArtifacts artifacts: 'security-results.json', allowEmptyArchive: true

        } catch (Exception e) {
            steps.echo "Warning: Could not parse security results: ${e.message}"
        }
    }

    /**
     * Publish Python wheel to package repository
     */
    private void publishWheel(Object steps, Map config, Map versionContext) {
        config.hooks?.executeHook('beforePublish')

        steps.stage('Publish Wheel') {
            steps.echo "Publishing wheel to package repository..."

            def wheelFile = steps.sh(
                script: 'for f in dist/*.whl; do [ -f "$f" ] && echo "$f" && break; done',
                returnStdout: true
            ).trim()

            if (!wheelFile) {
                steps.error('No wheel file found in dist/ directory')
            }

            steps.echo "Found wheel: ${wheelFile}"

            // Use publishHelper if available, otherwise error with instructions
            if (steps.hasProperty('publishHelper')) {
                def publishResult = steps.publishHelper.publishArtifact([
                    artifactPath: wheelFile,
                    artifactType: 'wheel',
                    projectName: versionContext.projectName,
                    version: versionContext.version,
                    semanticVersion: versionContext.semanticVersion,
                    packageRepositoryUrl: config.get('packageRepositoryUrl'),
                    packageRepositoryCredentialsId: config.get('packageRepositoryCredentialsId')
                ])

                steps.echo "Published to package repository"
            } else {
                steps.error("publishHelper not available. Please configure package publishing.")
            }
        }

        config.hooks?.executeHook('afterPublish')
    }

    /**
     * Prepare hybrid version (semantic version + build number)
     */
    private Map prepareVersion(Object steps, Map config) {
        def env = steps.env

        String semanticVersion = readSemanticVersionFromPyproject(steps)

        if (!semanticVersion?.trim()) {
            steps.error('Version not found in pyproject.toml. Add version to [project] section')
        }

        if (!semanticVersion.matches(/^\d+\.\d+\.\d+/)) {
            steps.error("Invalid version '${semanticVersion}'. Expected MAJOR.MINOR.PATCH format")
        }

        String gitShaShort = steps.sh(script: 'git rev-parse --short HEAD', returnStdout: true).trim()
        String buildNumber = env.BUILD_NUMBER ?: '0'

        String branchName = env.BRANCH_NAME
        if (!branchName) {
            try {
                branchName = steps.sh(
                    script: 'git rev-parse --abbrev-ref HEAD',
                    returnStdout: true
                ).trim()

                if (branchName == 'HEAD') {
                    try {
                        def remoteBranch = steps.sh(
                            script: '''
                                git branch -r --contains HEAD | \
                                grep -E 'origin/(main|master)' | \
                                head -1 | \
                                sed 's|.*origin/||' | \
                                tr -d '[:space:]'
                            ''',
                            returnStdout: true
                        ).trim()

                        if (remoteBranch) {
                            branchName = remoteBranch
                        } else {
                            remoteBranch = steps.sh(
                                script: '''
                                    git branch -r --contains HEAD | \
                                    grep -v HEAD | \
                                    head -1 | \
                                    sed 's|.*origin/||' | \
                                    tr -d '[:space:]'
                                ''',
                                returnStdout: true
                            ).trim()
                            branchName = remoteBranch ?: 'unknown'
                        }
                    } catch (Exception e2) {
                        branchName = 'unknown'
                    }
                }
            } catch (Exception e) {
                branchName = 'unknown'
            }
        }

        boolean isStable = isStableBuild(branchName)

        String pypiVersion
        if (isStable) {
            pypiVersion = "${semanticVersion}.${buildNumber}"
        } else {
            pypiVersion = "${semanticVersion}.dev${buildNumber}"
        }

        String hybridVersion = pypiVersion
        String dockerVersion = "${semanticVersion}.${buildNumber}-${gitShaShort}"

        String projectName = readProjectNameFromPyproject(steps)
        if (!projectName?.trim()) {
            String job = env.JOB_NAME ?: env.WORKSPACE ?: 'app'
            projectName = job.tokenize('/')?.last() ?: 'app'
        }

        steps.echo "Resolved version: ${hybridVersion} (semantic: ${semanticVersion}, build: ${buildNumber}, git: ${gitShaShort}, branch: ${branchName}, stable: ${isStable}) for project ${projectName}"
        steps.echo "Docker tag version: ${dockerVersion}"

        steps.sh 'mkdir -p build'
        steps.writeJSON(
            file: 'build/version-info.json',
            json: [
                semanticVersion: semanticVersion,
                buildNumber: buildNumber,
                gitSha: gitShaShort,
                branchName: branchName,
                isStable: isStable,
                pypiVersion: pypiVersion,
                dockerVersion: dockerVersion,
                queue2Path: pypiVersion,
                tarballFilename: "${projectName}-${pypiVersion}.tar.bz2",
                requirementsTxt: "${projectName}==${pypiVersion}"
            ]
        )

        return [
            semanticVersion: semanticVersion,
            version: hybridVersion,
            pypiVersion: pypiVersion,
            dockerVersion: dockerVersion,
            projectName: projectName,
            buildNumber: buildNumber,
            gitSha: gitShaShort,
            branchName: branchName,
            isStable: isStable
        ]
    }

    /**
     * Store build metrics to build-metrics.json
     */
    private void storeBuildMetrics(Object steps, Map stageMetrics, def totalDuration) {
        try {
            steps.sh 'mkdir -p build'

            def metricsData = [
                totalDuration: totalDuration,
                stages: stageMetrics,
                timestamp: steps.sh(script: 'date -u +%Y-%m-%dT%H:%M:%SZ', returnStdout: true).trim()
            ]

            steps.writeJSON(
                file: 'build/build-metrics.json',
                json: metricsData
            )

            steps.archiveArtifacts artifacts: 'build/build-metrics.json', allowEmptyArchive: false

            steps.echo "Build Metrics Summary:"
            steps.echo "  Total Duration: ${totalDuration}s"
            stageMetrics.each { stageName, duration ->
                steps.echo "  ${stageName}: ${duration}s"
            }
        } catch (Exception e) {
            steps.echo "Warning: Could not store build metrics: ${e.message}"
        }
    }

    /**
     * Read semantic version from pyproject.toml
     */
    @NonCPS
    private String readSemanticVersionFromPyproject(Object steps) {
        if (!steps.fileExists('pyproject.toml')) {
            return null
        }

        try {
            String content = steps.readFile('pyproject.toml')
            def lines = content.split('\n')
            boolean inProjectSection = false

            for (String line : lines) {
                line = line.trim()

                if (line.startsWith('[project]')) {
                    inProjectSection = true
                    continue
                }

                if (inProjectSection && line.startsWith('[') && !line.startsWith('[project.')) {
                    break
                }

                if (inProjectSection && line.startsWith('version')) {
                    def matcher = (line =~ /version\s*=\s*["']([^"']+)["']/)
                    if (matcher.find()) {
                        return matcher.group(1).trim()
                    }
                }
            }
        } catch (Exception e) {
            steps.echo "Warning: Could not read version from pyproject.toml: ${e.message}"
        }

        return null
    }

    /**
     * Read project name from pyproject.toml
     */
    @NonCPS
    private String readProjectNameFromPyproject(Object steps) {
        if (!steps.fileExists('pyproject.toml')) {
            return null
        }

        try {
            String content = steps.readFile('pyproject.toml')
            def lines = content.split('\n')
            boolean inProjectSection = false

            for (String line : lines) {
                line = line.trim()

                if (line.startsWith('[project]')) {
                    inProjectSection = true
                    continue
                }

                if (inProjectSection && line.startsWith('[') && !line.startsWith('[project.')) {
                    break
                }

                if (inProjectSection && line.startsWith('name')) {
                    def matcher = (line =~ /name\s*=\s*["']([^"']+)["']/)
                    if (matcher.find()) {
                        return matcher.group(1).trim()
                    }
                }
            }
        } catch (Exception e) {
            steps.echo "Warning: Could not read project name from pyproject.toml: ${e.message}"
        }

        return null
    }

    @NonCPS
    boolean isStableBuild(String branchName) {
        return branchName in ['main', 'master']
    }

    /**
     * Update pyproject.toml with hybrid version
     */
    private void updatePyprojectVersion(Object steps, String newVersion) {
        try {
            String content = steps.readFile('pyproject.toml')
            def lines = content.split('\n')
            boolean inProjectSection = false
            List<String> updatedLines = []

            for (String line : lines) {
                String trimmed = line.trim()

                if (trimmed.startsWith('[project]')) {
                    inProjectSection = true
                    updatedLines.add(line)
                    continue
                }

                if (inProjectSection && trimmed.startsWith('[') && !trimmed.startsWith('[project.')) {
                    inProjectSection = false
                }

                if (inProjectSection && trimmed.startsWith('version')) {
                    String indent = line.substring(0, line.indexOf('version'))
                    updatedLines.add("${indent}version = \"${newVersion}\"")
                    steps.echo "Updated pyproject.toml version to: ${newVersion}"
                } else {
                    updatedLines.add(line)
                }
            }

            steps.writeFile file: 'pyproject.toml', text: updatedLines.join('\n')
        } catch (Exception e) {
            steps.echo "Warning: Could not update pyproject.toml version: ${e.message}"
        }
    }

    /**
     * Clean up Docker artifacts
     */
    private void cleanupDocker(Object steps, Map config) {
        try {
            steps.echo "Cleaning up Docker artifacts..."

            steps.sh(
                label: 'Remove stopped containers',
                script: 'docker container prune -f 2>/dev/null || true',
                returnStatus: true
            )

            steps.sh(
                label: 'Remove dangling images',
                script: 'docker image prune -f 2>/dev/null || true',
                returnStatus: true
            )

            steps.sh(
                label: 'Remove old build cache',
                script: 'docker builder prune -f --filter "until=1h" 2>/dev/null || true',
                returnStatus: true
            )

            steps.sh(
                label: 'Remove unused Docker volumes',
                script: 'docker volume prune -f 2>/dev/null || true',
                returnStatus: true
            )

            steps.sh(
                label: 'Remove dangling networks',
                script: 'docker network prune -f 2>/dev/null || true',
                returnStatus: true
            )

            steps.echo "Docker cleanup completed"
        } catch (Exception e) {
            steps.echo "Warning: Docker cleanup failed (non-fatal): ${e.message}"
        }
    }

    /**
     * Sanitize build arg value to prevent shell injection
     */
    private String sanitizeBuildArgValue(String value) {
        if (!value) return value
        // Escape single quotes and backslashes
        return value.replaceAll(/['\\]/, '\\\\$0')
    }

    /**
     * Build Docker image from project Dockerfile
     */
    private String buildDockerfileImage(Object steps, Map config, Map versionContext) {
        String dockerfilePath = config.buildDockerfile
        String projectName = versionContext.projectName?.replaceAll(/[^a-zA-Z0-9_-]/, '-') ?: 'build'
        String buildNumber = steps.env.BUILD_NUMBER ?: '0'
        String imageName = "build-${projectName}:${buildNumber}"

        steps.echo "[BUILD] Building Docker image from ${dockerfilePath}"

        steps.stage('Build Environment Image') {
            String buildArgs = ""
            if (config.packageRepositoryUrl) {
                String safeValue = sanitizeBuildArgValue(config.packageRepositoryUrl)
                buildArgs += " --build-arg PACKAGE_REPO_URL='${safeValue}'"
            }
            if (config.pypiIndexUrl) {
                String safeValue = sanitizeBuildArgValue(config.pypiIndexUrl)
                buildArgs += " --build-arg PIP_INDEX_URL='${safeValue}'"
            }
            if (config.pypiTrustedHost) {
                String safeValue = sanitizeBuildArgValue(config.pypiTrustedHost)
                buildArgs += " --build-arg PIP_TRUSTED_HOST='${safeValue}'"
            }

            steps.sh """
                docker build ${buildArgs} -t ${imageName} -f ${dockerfilePath} .
            """.stripIndent()

            steps.echo "[BUILD] Successfully built image: ${imageName}"
        }

        return imageName
    }

    /**
     * Build and publish Docker image
     */
    private void buildAndPublishDockerImage(Object steps, Map config, Map versionContext) {
        steps.stage('Build Docker Image') {
            String projectName = versionContext.projectName
            String imageBase = config.dockerImageName ?: projectName

            String registry = config.dockerRegistry ?: steps.env.DOCKER_REGISTRY ?: 'docker.io'
            String fullImage = "${registry}/${imageBase}"

            String dockerTag = versionContext.dockerVersion ?: versionContext.version
            steps.echo "Building Docker image: ${fullImage}:${dockerTag}"

            List<String> tags = []
            def tagsConfig = config.dockerTags
            if (tagsConfig instanceof Collection) {
                tags = tagsConfig.collect { it.toString() }
            } else if (tagsConfig) {
                tags = [tagsConfig.toString()]
            }
            if (!tags.contains(dockerTag)) {
                tags.add(0, dockerTag)
            }

            def helpers = steps.dockerHelpers()

            String pipIndexUrl = config.pypiIndexUrl ?: 'https://pypi.org/simple'

            try {
                helpers.buildImage([
                    imageName: fullImage,
                    dockerfile: config.dockerfile ?: 'Dockerfile',
                    context: config.dockerContext ?: '.',
                    tags: tags,
                    buildArgs: [
                        VERSION: sanitizeBuildArgValue(versionContext.version),
                        GIT_SHA: sanitizeBuildArgValue(versionContext.gitSha),
                        BUILD_NUMBER: sanitizeBuildArgValue(versionContext.buildNumber),
                        DOCKER_BASE_REGISTRY: sanitizeBuildArgValue(config.dockerBaseRegistry ?: registry),
                        PIP_INDEX_URL: sanitizeBuildArgValue(pipIndexUrl)
                    ]
                ])

                steps.stage('Push Docker Image') {
                    if (config.dockerCredentialsId) {
                        String registryHost = registry.split('/')[0]
                        steps.echo "Logging in to ${registryHost}..."
                        helpers.registryLogin(
                            registry: registryHost,
                            credentialsId: config.dockerCredentialsId
                        )
                    }

                    helpers.pushImage(
                        imageName: fullImage,
                        tags: tags,
                        registry: ''
                    )

                    steps.echo "Published Docker image:"
                    steps.echo "   Registry: ${registry}"
                    steps.echo "   Image: ${imageBase}"
                    steps.echo "   Tags: ${tags.join(', ')}"

                    if (config.dockerCredentialsId) {
                        try {
                            String registryHost = registry.split('/')[0]
                            helpers.registryLogout(registryHost)
                        } catch (Exception ex) {
                            steps.echo "Warning: Registry logout failed: ${ex.message}"
                        }
                    }
                }
            } finally {
                // Cleanup if needed
            }
        }
    }
}
