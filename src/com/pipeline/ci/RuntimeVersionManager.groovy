package com.pipeline.ci

import com.cloudbees.groovy.cps.NonCPS

/**
 * RuntimeVersionManager - Manages runtime versions and Docker images for Jenkins pipelines
 *
 * Provides centralized management of JDK, Node, Python and other runtime versions,
 * including Docker image mapping and version-specific configurations.
 */
class RuntimeVersionManager implements Serializable {

    private static final long serialVersionUID = 1L

    // Default runtime versions
    private static final Map<String, String> DEFAULT_VERSIONS = [
        jdk: '17',
        node: '18',
        python: '3.11',
        go: '1.21',
        gradle: '8.10',
        maven: '3.9'
    ]

    // Docker image templates - {registry} will be replaced dynamically
    private static final Map<String, Map<String, String>> DOCKER_IMAGE_TEMPLATES = [
        jdk: [
            '8': '{registry}/eclipse-temurin:8-jdk',
            '11': '{registry}/eclipse-temurin:11-jdk',
            '17': '{registry}/eclipse-temurin:17-jdk',
            '21': '{registry}/eclipse-temurin:21-jdk'
        ],
        node: [
            '14': '{registry}/node:14-alpine',
            '16': '{registry}/node:16-alpine',
            '18': '{registry}/node:18-alpine',
            '20': '{registry}/node:20-alpine'
        ],
        python: [
            '3.8': '{registry}/python:3.8-slim',
            '3.9': '{registry}/python:3.9-slim',
            '3.10': '{registry}/python:3.10-slim',
            '3.11': '{registry}/python:3.11-slim',
            '3.12': '{registry}/python:3.12-slim'
        ],
        go: [
            '1.19': '{registry}/golang:1.19-alpine',
            '1.20': '{registry}/golang:1.20-alpine',
            '1.21': '{registry}/golang:1.21-alpine',
            '1.22': '{registry}/golang:1.22-alpine'
        ],
        gradle: [
            '8.5-jdk17': '{registry}/gradle:8.5-jdk17',
            '8.10-jdk17': '{registry}/gradle:8.10-jdk17',
            '8.10-jdk21': '{registry}/gradle:8.10-jdk21'
        ],
        maven: [
            '3.9-jdk17': '{registry}/maven:3.9-eclipse-temurin-17',
            '3.9-jdk21': '{registry}/maven:3.9-eclipse-temurin-21'
        ]
    ]

    private final Map<String, String> versions = [:]
    private final Object steps
    private String dockerRegistry = null

    /**
     * Constructor
     */
    RuntimeVersionManager(Object steps, Map userVersions = [:], String dockerRegistry = null) {
        this.steps = steps
        this.dockerRegistry = dockerRegistry
        initializeVersions(userVersions)
    }

    @NonCPS
    private void initializeVersions(Map userVersions) {
        versions.putAll(DEFAULT_VERSIONS)
        userVersions?.each { key, value ->
            String normalizedKey = normalizeKey(key)
            if (normalizedKey && value) {
                versions[normalizedKey] = value.toString()
            }
        }
    }

    @NonCPS
    String getVersion(String runtime) {
        return versions[normalizeKey(runtime)] ?: DEFAULT_VERSIONS[normalizeKey(runtime)]
    }

    @NonCPS
    String getDockerImage(String runtime, String version = null) {
        String normalizedRuntime = normalizeKey(runtime)
        String effectiveVersion = version ?: getVersion(normalizedRuntime)
        String registry = getRegistry()

        // Special handling for Gradle/Maven with JDK versions
        if (normalizedRuntime in ['gradle', 'maven']) {
            String jdkVersion = getVersion('jdk')
            String imageKey = "${effectiveVersion}-jdk${jdkVersion}"

            def templates = DOCKER_IMAGE_TEMPLATES[normalizedRuntime]
            if (templates?.containsKey(imageKey)) {
                return templates[imageKey].replace('{registry}', registry)
            }
        }

        // Direct lookup for other runtimes
        def templates = DOCKER_IMAGE_TEMPLATES[normalizedRuntime]
        if (templates?.containsKey(effectiveVersion)) {
            return templates[effectiveVersion].replace('{registry}', registry)
        }

        // Default fallback
        steps.echo "Warning: No Docker image found for ${normalizedRuntime}:${effectiveVersion}, using default"
        return "${registry}/${normalizedRuntime}:${effectiveVersion}"
    }

    @NonCPS
    Map getPythonEnvironment(String pythonVersion = null) {
        String version = pythonVersion ?: getVersion('python')
        String pypiUrl = steps.env.PYPI_INDEX_URL ?: 'https://pypi.org/simple'

        return [
            PYTHON_VERSION: version,
            PIP_INDEX_URL: pypiUrl,
            PIP_CACHE_DIR: '/tmp/pip-cache',
            PYTHONDONTWRITEBYTECODE: '1',
            PYTHONUNBUFFERED: '1'
        ]
    }

    @NonCPS
    String getRegistry() {
        if (dockerRegistry) {
            return dockerRegistry
        }
        if (steps.env.DOCKER_REGISTRY) {
            return steps.env.DOCKER_REGISTRY
        }
        return 'docker.io'
    }

    @NonCPS
    private String normalizeKey(String key) {
        if (!key) return null

        String normalized = key.toLowerCase()

        switch(normalized) {
            case ['java', 'jdk', 'jdkversion', 'javaversion']:
                return 'jdk'
            case ['node', 'nodejs', 'nodeversion']:
                return 'node'
            case ['python', 'py', 'pythonversion']:
                return 'python'
            case ['go', 'golang', 'goversion']:
                return 'go'
            case ['gradle', 'gradleversion']:
                return 'gradle'
            case ['maven', 'mvn', 'mavenversion']:
                return 'maven'
            default:
                return normalized
        }
    }

    @NonCPS
    Map getAllVersions() {
        return versions.clone()
    }
}
