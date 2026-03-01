package com.pipeline.ci.strategies

import com.pipeline.ci.RuntimeVersionManager
import com.cloudbees.groovy.cps.NonCPS

/**
 * Docker Build Strategy - For building custom Docker images without application code
 *
 * Use Cases:
 *   - Custom base images (python-odbc, java-oracle, node-chromium)
 *   - Sidecar containers (nginx, postgres, redis with custom config)
 *   - Build tool images (gradle with plugins, maven with settings)
 *   - Testing utility images (selenium, cypress)
 *
 * Detection Criteria:
 *   - Dockerfile exists
 *   - NO build.gradle, pyproject.toml, package.json (no application code)
 *
 * Pipeline Stages:
 *   1. Version Info (from git tags or IMAGE_VERSION env var)
 *   2. Build Docker Image
 *   3. Push to Registry (if publishImage = true)
 *   4. Publish Metadata (optional)
 *
 * Example Jenkinsfile:
 *   @Library('pipeline-library') _
 *   pipelineLibrary {
 *       projectType = 'docker-build'
 *       dockerImageName = 'python-custom-base'
 *       dockerRegistry = 'registry.example.com'
 *       publishImage = true
 *       dockerTags = ['latest', '1.0.0']
 *   }
 */
class DockerBuildStrategy implements PipelineStrategy {

    @Override
    void execute(Object steps, Map config) {
        def pipelineStartTime = System.currentTimeMillis()
        steps.echo "Executing Docker Build Strategy (Base Image Factory)"

        Map effectiveConfig = getDefaultConfig() + config
        Map stageMetrics = [:]

        // Prepare version context
        Map versionContext = prepareVersion(steps, effectiveConfig)

        try {
            // Execute beforeBuild hook
            config.hooks?.executeHook('beforeBuild')

            // Stage: Build Docker Image
            steps.stage('Build Docker Image') {
                def startTime = System.currentTimeMillis()
                try {
                    buildDockerImage(steps, effectiveConfig, versionContext)
                } finally {
                    def duration = (System.currentTimeMillis() - startTime) / 1000
                    stageMetrics['Build Docker Image'] = duration
                    steps.echo "✓ Stage completed in ${duration}s"
                }
            }

            // Execute afterBuild hook
            config.hooks?.executeHook('afterBuild')

            // Stage: Push to Registry (conditional)
            if (effectiveConfig.get('publishImage', false)) {
                // Execute beforePublish hook
                config.hooks?.executeHook('beforePublish')

                steps.stage('Push to Registry') {
                    def startTime = System.currentTimeMillis()
                    try {
                        pushDockerImage(steps, effectiveConfig, versionContext)
                    } finally {
                        def duration = (System.currentTimeMillis() - startTime) / 1000
                        stageMetrics['Push to Registry'] = duration
                        steps.echo "✓ Stage completed in ${duration}s"
                    }
                }

                // Execute afterPublish hook
                config.hooks?.executeHook('afterPublish')
            } else {
                steps.echo "Image publishing disabled (publishImage = false)"
                steps.echo "Built image available locally for testing"
            }

            // Stage: Update Metadata (optional)
            if (effectiveConfig.get('publishMetadata', true)) {
                steps.stage('Publish Metadata') {
                    def startTime = System.currentTimeMillis()
                    try {
                        publishImageMetadata(steps, effectiveConfig, versionContext)
                    } finally {
                        def duration = (System.currentTimeMillis() - startTime) / 1000
                        stageMetrics['Publish Metadata'] = duration
                        steps.echo "✓ Stage completed in ${duration}s"
                    }
                }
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
     * Prepare version from git tags or environment variable
     * Priority: IMAGE_VERSION env var > git tags > git commit SHA
     */
    private Map prepareVersion(Object steps, Map config) {
        def env = steps.env

        String version = null
        String versionSource = null

        // 1. Check for explicit IMAGE_VERSION env var
        if (env.IMAGE_VERSION?.trim()) {
            version = env.IMAGE_VERSION.trim()
            versionSource = 'IMAGE_VERSION env var'
        }

        // 2. Try git tags (semantic versioning)
        if (!version) {
            try {
                // Get latest tag on current commit
                version = steps.sh(
                    script: 'git describe --tags --exact-match 2>/dev/null || true',
                    returnStdout: true
                ).trim()

                if (version) {
                    versionSource = 'git tag'
                }
            } catch (Exception e) {
                steps.echo "No git tag on current commit"
            }
        }

        // 3. Fallback to git commit SHA + build number
        if (!version) {
            String gitSha = steps.sh(script: 'git rev-parse --short HEAD', returnStdout: true).trim()
            String buildNum = env.BUILD_NUMBER ?: '0'
            version = "${gitSha}-${buildNum}"
            versionSource = 'git SHA + build number'
        }

        String imageName = config.dockerImageName ?: deriveImageName(steps, config)

        steps.echo "Image version: ${version} (source: ${versionSource})"
        steps.echo "Image name: ${imageName}"

        // Write version-info.json
        steps.sh 'mkdir -p build'
        steps.writeJSON(
            file: 'build/version-info.json',
            json: [
                imageName: imageName,
                version: version,
                versionSource: versionSource,
                gitSha: steps.sh(script: 'git rev-parse --short HEAD', returnStdout: true).trim(),
                buildNumber: env.BUILD_NUMBER ?: '0',
                timestamp: steps.sh(script: 'date -u +%Y-%m-%dT%H:%M:%SZ', returnStdout: true).trim()
            ]
        )

        return [
            imageName: imageName,
            version: version,
            versionSource: versionSource,
            gitSha: steps.sh(script: 'git rev-parse --short HEAD', returnStdout: true).trim(),
            buildNumber: env.BUILD_NUMBER ?: '0'
        ]
    }

    /**
     * Derive image name from repo name or job name
     */
    private String deriveImageName(Object steps, Map config) {
        // Try to get repo name from git remote URL
        try {
            String remoteUrl = steps.sh(
                script: 'git config --get remote.origin.url',
                returnStdout: true
            ).trim()

            // Extract repo name (last part before .git)
            def matcher = (remoteUrl =~ /([^\/]+?)(\.git)?$/)
            if (matcher.find()) {
                String repoName = matcher.group(1).replaceAll(/\.git$/, '')
                // Sanitize for Docker image name
                return repoName.toLowerCase().replaceAll(/[^a-z0-9._-]/, '-')
            }
        } catch (Exception e) {
            steps.echo "Could not derive image name from git remote: ${e.message}"
        }

        // Fallback to Jenkins job name
        String jobName = steps.env.JOB_NAME ?: 'docker-image'
        return jobName.split('/').last().toLowerCase().replaceAll(/[^a-z0-9._-]/, '-')
    }

    /**
     * Build Docker image with version tag
     */
    private void buildDockerImage(Object steps, Map config, Map versionContext) {
        String dockerfile = config.dockerfile ?: 'Dockerfile'
        String context = config.dockerContext ?: '.'
        String imageName = versionContext.imageName
        String version = versionContext.version

        // Build list of tags
        List<String> tags = []
        def tagsConfig = config.dockerTags
        if (tagsConfig instanceof Collection) {
            tags = tagsConfig.collect { it.toString() }
        } else if (tagsConfig) {
            tags = [tagsConfig.toString()]
        }

        // Always include version tag
        if (!tags.contains(version)) {
            tags.add(0, version)
        }

        // Resolve registry
        String registry = resolveRegistry(steps, config)
        String fullImageName = "${registry}/${imageName}"

        steps.echo "Building image: ${fullImageName}"
        steps.echo "Tags: ${tags.join(', ')}"
        steps.echo "Dockerfile: ${dockerfile}"
        steps.echo "Context: ${context}"

        // Build Docker image with all tags
        def helpers = steps.dockerHelpers()

        // Prepare build args
        Map buildArgs = config.dockerBuildArgs ?: [:]

        // Add standard build args
        buildArgs.VERSION = version
        buildArgs.BUILD_NUMBER = versionContext.buildNumber
        buildArgs.GIT_SHA = versionContext.gitSha

        // Add Docker registry for base image pulling
        String dockerRegistry = config.dockerBaseRegistry ?: config.versionManager?.getRegistry() ?: 'docker.io'
        buildArgs.DOCKER_REGISTRY = dockerRegistry

        // Add package repository URLs if configured
        if (config.packageRepositoryUrl) {
            buildArgs.PACKAGE_REPO_URL = config.packageRepositoryUrl
        }
        if (config.pypiIndexUrl) {
            buildArgs.PIP_INDEX_URL = config.pypiIndexUrl
        }
        if (config.npmRegistry) {
            buildArgs.NPM_REGISTRY = config.npmRegistry
        }

        helpers.buildImage([
            imageName: fullImageName,
            dockerfile: dockerfile,
            context: context,
            tags: tags,
            buildArgs: buildArgs,
            noCache: config.get('dockerNoCache', false)
        ])

        steps.echo "Successfully built ${fullImageName} with tags: ${tags.join(', ')}"

        // Store image name and tags for later stages
        steps.env.DOCKER_IMAGE_NAME = fullImageName
        steps.env.DOCKER_IMAGE_TAGS = tags.join(',')
    }

    /**
     * Push Docker image to registry
     */
    private void pushDockerImage(Object steps, Map config, Map versionContext) {
        String imageName = steps.env.DOCKER_IMAGE_NAME
        String tagsStr = steps.env.DOCKER_IMAGE_TAGS
        List<String> tags = tagsStr.split(',').toList()

        steps.echo "Pushing image to registry: ${imageName}"

        def helpers = steps.dockerHelpers()

        // Login to registry
        if (config.dockerCredentialsId) {
            String registry = imageName.split('/')[0]
            steps.echo "Logging in to ${registry}"
            helpers.registryLogin(
                registry: registry,
                credentialsId: config.dockerCredentialsId
            )
        }

        // Push all tags
        helpers.pushImage(
            imageName: imageName,
            tags: tags,
            registry: ''
        )

        steps.echo "Successfully pushed ${imageName} with tags: ${tags.join(', ')}"

        // Logout for security
        if (config.dockerCredentialsId) {
            try {
                String registry = imageName.split('/')[0]
                helpers.registryLogout(registry)
            } catch (Exception e) {
                steps.echo "Warning: Registry logout failed: ${e.message}"
            }
        }
    }

    /**
     * Publish image metadata
     */
    private void publishImageMetadata(Object steps, Map config, Map versionContext) {
        String imageName = versionContext.imageName
        String version = versionContext.version

        // Create image-info.json with metadata
        def metadata = [
            image: [
                name: imageName,
                version: version,
                tags: steps.env.DOCKER_IMAGE_TAGS.split(',').toList(),
                registry: resolveRegistry(steps, config)
            ],
            build: [
                timestamp: steps.sh(script: 'date -u +%Y-%m-%dT%H:%M:%SZ', returnStdout: true).trim(),
                jenkinsUrl: steps.env.BUILD_URL ?: 'unknown',
                jobName: steps.env.JOB_NAME ?: 'unknown',
                buildNumber: steps.env.BUILD_NUMBER ?: 'unknown'
            ],
            git: [
                commit: steps.sh(script: 'git rev-parse HEAD', returnStdout: true).trim(),
                shortCommit: versionContext.gitSha,
                branch: steps.env.BRANCH_NAME ?: 'unknown',
                url: steps.sh(script: 'git config --get remote.origin.url', returnStdout: true).trim()
            ]
        ]

        def metadataJson = groovy.json.JsonOutput.prettyPrint(
            groovy.json.JsonOutput.toJson(metadata)
        )

        steps.writeFile file: 'image-info.json', text: metadataJson
        steps.archiveArtifacts artifacts: 'image-info.json', allowEmptyArchive: false

        steps.echo "Published image metadata to image-info.json"
    }

    /**
     * Resolve registry from config
     */
    @NonCPS
    private String resolveRegistry(Object steps, Map config) {
        // Check for explicit registry
        if (config.dockerRegistry?.trim()) {
            return config.dockerRegistry.trim().replaceAll('/+$', '')
        }

        // Check environment variable
        String envRegistry = steps.env.DOCKER_REGISTRY
        if (envRegistry?.trim()) {
            return envRegistry.trim().replaceAll('/+$', '')
        }

        // Default to Docker Hub
        return 'docker.io'
    }

    @Override
    String getName() {
        return 'docker-build'
    }

    @Override
    boolean validate(Object steps) {
        // Must have Dockerfile
        boolean hasDockerfile = steps.fileExists('Dockerfile')

        // Must NOT have application build files (otherwise use other strategies)
        boolean hasGradle = steps.fileExists('build.gradle') || steps.fileExists('build.gradle.kts')
        boolean hasPython = steps.fileExists('pyproject.toml')
        boolean hasNode = steps.fileExists('package.json')
        boolean hasMaven = steps.fileExists('pom.xml')

        return hasDockerfile && !hasGradle && !hasPython && !hasNode && !hasMaven
    }

    @Override
    Map getDefaultConfig() {
        return [
            // Image naming
            dockerImageName: null,              // Auto-derived from repo name if not set
            dockerRegistry: null,               // Defaults to docker.io or env.DOCKER_REGISTRY
            dockerTags: [],                     // Additional tags to push
            dockerBaseRegistry: null,           // Registry for base image pulls (defaults to docker.io)

            // Publishing flags
            publishImage: false,                // Explicitly enable publishing to registry

            // Build configuration
            dockerfile: 'Dockerfile',
            dockerContext: '.',
            dockerBuildArgs: [:],
            dockerNoCache: false,
            dockerCredentialsId: null,          // Required for private registries

            // Metadata
            publishMetadata: true,              // Publish image-info.json

            // Package repository configuration
            packageRepositoryUrl: null,
            pypiIndexUrl: null,
            npmRegistry: null
        ]
    }
}
