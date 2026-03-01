#!/usr/bin/env groovy

/**
 * Docker Helper Functions for Jenkins Pipelines
 * Provides utilities for Docker operations including cleanup, building, and container management
 */

def call(Map config = [:]) {
    // Return all helper methods as a map for easy access
    return this
}

/**
 * Pre-build cleanup to ensure a clean Docker environment
 * Removes dangling images, stopped containers, and unused volumes
 */
def preBuildCleanup(Map args = [:]) {
    def dryRun = args.dryRun ?: false
    def aggressive = args.aggressive ?: false

    echo "Starting Docker pre-build cleanup..."

    try {
        // Remove stopped containers
        sh(script: """
            set -e
            stopped_containers=\$(docker ps -aq --filter "status=exited" 2>/dev/null || true)
            if [ -n "\$stopped_containers" ]; then
                echo "Removing stopped containers..."
                ${dryRun ? 'echo' : ''} docker rm -f \$stopped_containers
            fi
        """, returnStdout: false)

        // Remove dangling images
        sh(script: """
            dangling_images=\$(docker images -q --filter "dangling=true" 2>/dev/null || true)
            if [ -n "\$dangling_images" ]; then
                echo "Removing dangling images..."
                ${dryRun ? 'echo' : ''} docker rmi \$dangling_images
            fi
        """, returnStdout: false)

        if (aggressive) {
            // Remove unused volumes
            sh(script: """
                echo "Removing unused volumes..."
                ${dryRun ? 'echo' : ''} docker volume prune -f
            """, returnStdout: false)

            // Remove unused networks
            sh(script: """
                echo "Removing unused networks..."
                ${dryRun ? 'echo' : ''} docker network prune -f
            """, returnStdout: false)
        }

        echo "Docker pre-build cleanup completed"
    } catch (Exception e) {
        echo "Warning: Docker cleanup encountered issues: ${e.message}"
        // Don't fail the build on cleanup errors
    }
}

/**
 * Post-build cleanup to remove build artifacts and temporary containers
 */
def postBuildCleanup(Map args = [:]) {
    def containerPrefix = args.containerPrefix ?: env.BUILD_TAG
    def removeImages = args.removeImages ?: false
    def removeVolumes = args.removeVolumes ?: true

    echo "Starting Docker post-build cleanup..."

    try {
        // Stop and remove containers with build tag
        if (containerPrefix) {
            sh(script: """
                containers=\$(docker ps -aq --filter "name=${containerPrefix}" 2>/dev/null || true)
                if [ -n "\$containers" ]; then
                    echo "Stopping and removing build containers..."
                    docker stop \$containers || true
                    docker rm -f \$containers || true
                fi
            """, returnStdout: false)
        }

        // Remove build-specific images if requested
        if (removeImages && containerPrefix) {
            sh(script: """
                images=\$(docker images -q --filter "reference=*${containerPrefix}*" 2>/dev/null || true)
                if [ -n "\$images" ]; then
                    echo "Removing build images..."
                    docker rmi -f \$images || true
                fi
            """, returnStdout: false)
        }

        // Clean up volumes
        if (removeVolumes) {
            sh(script: "docker volume prune -f || true", returnStdout: false)
        }

        echo "Docker post-build cleanup completed"
    } catch (Exception e) {
        echo "Warning: Post-build cleanup encountered issues: ${e.message}"
    }
}

/**
 * Build a Docker image with proper tagging and caching
 */
def buildImage(Map args) {
    def imageName = args.imageName ?: error("imageName is required")
    def dockerfile = args.dockerfile ?: 'Dockerfile'
    def context = args.context ?: '.'
    def buildArgs = args.buildArgs ?: [:]
    def tags = args.tags ?: []
    def cache = args.cache != false  // Default to true
    def platform = args.platform ?: ''
    def target = args.target ?: ''

    def buildCommand = "docker build"

    // Enable BuildKit for better caching and performance
    def envVars = "DOCKER_BUILDKIT=1"

    // Add dockerfile path
    def safeDockerfile = dockerfile.replaceAll(/['\\]/, '\\\\$0')
    buildCommand += " -f '${safeDockerfile}'"

    // Add build arguments
    buildArgs.each { key, value ->
        // Escape shell special characters to prevent command injection
        def safeKey = key.replaceAll(/[^a-zA-Z0-9_-]/, '')
        def safeValue = value.replaceAll(/['\\]/, '\\\\$0')
        buildCommand += " --build-arg ${safeKey}='${safeValue}'"
    }

    // Add platform if specified
    if (platform) {
        // Validate platform to prevent command injection
        def safePlatform = platform.replaceAll(/[^a-zA-Z0-9\/,_-]/, '')
        buildCommand += " --platform '${safePlatform}'"
    }

    // Add target if specified (multi-stage builds)
    if (target) {
        // Validate target to prevent command injection
        def safeTarget = target.replaceAll(/[^a-zA-Z0-9_-]/, '')
        buildCommand += " --target '${safeTarget}'"
    }

    // Handle caching - use inline cache for CI environments
    if (cache) {
        buildCommand += " --build-arg BUILDKIT_INLINE_CACHE=1"
        // Try to use cache from registry if available
        if (args.cacheFrom) {
            def safeCacheFrom = args.cacheFrom.replaceAll(/['\\]/, '\\\\$0')
            buildCommand += " --cache-from '${safeCacheFrom}'"
        }
    } else {
        buildCommand += " --no-cache"
    }

    // Add main tag
    def safeImageNameMain = imageName.replaceAll(/['\\]/, '\\\\$0')
    buildCommand += " -t '${safeImageNameMain}'"

    // Add additional tags
    tags.each { tag ->
        // Validate tag to prevent command injection
        def safeTag = tag.replaceAll(/[^a-zA-Z0-9._-]/, '')
        def safeImageName = imageName.replaceAll(/['\\]/, '\\\\$0')
        buildCommand += " -t '${safeImageName}:${safeTag}'"
    }

    // Add context
    def safeContext = context.replaceAll(/['\\]/, '\\\\$0')
    buildCommand += " '${safeContext}'"

    echo "Building Docker image: ${imageName}"

    if (env.PIPELINE_VERBOSE == 'true') {
        echo "Docker build command: ${buildCommand}"
    }

    sh(script: "${envVars} ${buildCommand}", returnStdout: false)

    return imageName
}

/**
 * Tag a Docker image with multiple tags
 */
def tagImage(Map args) {
    def sourceImage = args.sourceImage ?: error("sourceImage is required")
    def targetImage = args.targetImage ?: sourceImage
    def tags = args.tags ?: error("tags list is required")

    tags.each { tag ->
        // Validate tag to prevent command injection
        def safeTag = tag.replaceAll(/[^a-zA-Z0-9._-]/, '')
        def fullTargetName = "${targetImage}:${safeTag}"
        echo "Tagging ${sourceImage} as ${fullTargetName}"
        // Escape image names for shell safety
        def safeSourceImage = sourceImage.replaceAll(/['\\]/, '\\\\$0')
        def safeTargetName = fullTargetName.replaceAll(/['\\]/, '\\\\$0')
        sh(script: "docker tag '${safeSourceImage}' '${safeTargetName}'", returnStdout: false)
    }
}

/**
 * Push Docker image to registry
 */
def pushImage(Map args) {
    def imageName = args.imageName ?: error("imageName is required")
    def tags = args.tags ?: ['latest']
    def registry = args.registry ?: ''

    def fullImageName = registry ? "${registry}/${imageName}" : imageName

    tags.each { tag ->
        // Validate tag to prevent command injection
        def safeTag = tag.replaceAll(/[^a-zA-Z0-9._-]/, '')
        def imageWithTag = "${fullImageName}:${safeTag}"
        echo "Pushing ${imageWithTag} to registry..."
        // Escape image name for shell safety
        def safeImageWithTag = imageWithTag.replaceAll(/['\\]/, '\\\\$0')
        sh(script: "docker push '${safeImageWithTag}'", returnStdout: false)
    }
}

/**
 * Login to Docker registry
 */
def registryLogin(Map args) {
    def registry = args.registry ?: 'docker.io'
    def credentialsId = args.credentialsId ?: error("credentialsId is required")

    withCredentials([[
        $class           : 'UsernamePasswordMultiBinding',
        credentialsId    : credentialsId,
        usernameVariable : 'DOCKER_USER',
        passwordVariable : 'DOCKER_PASS'
    ]]) {
        // Validate registry to prevent command injection
        def safeRegistry = registry.replaceAll(/[^a-zA-Z0-9.:\/-]/, '')
        sh(script: """
            echo "\${DOCKER_PASS}" | docker login '${safeRegistry}' -u "\${DOCKER_USER}" --password-stdin
        """, returnStdout: false)
        echo "Successfully logged in to ${registry}"
    }
}

/**
 * Logout from Docker registry
 */
def registryLogout(String registry = '') {
    try {
        if (registry) {
            // Validate registry to prevent command injection
            def safeRegistry = registry.replaceAll(/[^a-zA-Z0-9.:\/-]/, '')
            sh(script: "docker logout '${safeRegistry}'", returnStdout: false)
            echo "Logged out from ${registry}"
        } else {
            sh(script: "docker logout", returnStdout: false)
            echo "Logged out from Docker registry"
        }
    } catch (Exception e) {
        echo "Warning: Failed to logout from registry: ${e.message}"
    }
}

/**
 * Run a container with automatic cleanup
 */
def runContainer(Map args) {
    def image = args.image ?: error("image is required")
    def name = args.name ?: "${env.BUILD_TAG}-${UUID.randomUUID().toString().take(8)}"
    def command = args.command ?: ''
    def envVars = args.envVars ?: [:]
    def volumes = args.volumes ?: []
    def network = args.network ?: ''
    def detached = args.detached ?: false
    def remove = args.remove != false  // Default to true
    def workdir = args.workdir ?: ''

    def dockerCommand = "docker run"

    // Add name
    // Validate container name to prevent command injection
    def safeName = name.replaceAll(/[^a-zA-Z0-9_.-]/, '')
    dockerCommand += " --name '${safeName}'"

    // Add auto-remove if specified
    if (remove && !detached) {
        dockerCommand += " --rm"
    }

    // Add environment variables
    envVars.each { key, value ->
        // Escape shell special characters to prevent command injection
        def safeKey = key.replaceAll(/[^a-zA-Z0-9_-]/, '')
        def safeValue = value.replaceAll(/['\\]/, '\\\\$0')
        dockerCommand += " -e ${safeKey}='${safeValue}'"
    }

    // Add volumes
    volumes.each { volume ->
        // Escape shell special characters to prevent command injection
        def safeVolume = volume.replaceAll(/['\\]/, '\\\\$0')
        dockerCommand += " -v '${safeVolume}'"
    }

    // Add network
    if (network) {
        // Validate network name to prevent command injection
        def safeNetwork = network.replaceAll(/[^a-zA-Z0-9_.-]/, '')
        dockerCommand += " --network '${safeNetwork}'"
    }

    // Add workdir
    if (workdir) {
        // Validate workdir path to prevent command injection
        def safeWorkdir = workdir.replaceAll(/['\\]/, '\\\\$0')
        dockerCommand += " -w '${safeWorkdir}'"
    }

    // Add detached mode
    if (detached) {
        dockerCommand += " -d"
    }

    // Add image and command
    def safeImage = image.replaceAll(/['\\]/, '\\\\$0')
    dockerCommand += " '${safeImage}'"
    if (command) {
        // Command should be passed as-is since it's the container command
        // But still escape quotes for shell safety
        def safeCommand = command.replaceAll(/['\\]/, '\\\\$0')
        dockerCommand += " ${safeCommand}"
    }

    echo "Running container: ${name}"
    def result = sh(script: dockerCommand, returnStdout: true).trim()

    return [name: name, output: result]
}

/**
 * Stop and remove a container
 */
def stopContainer(String containerName, boolean force = false) {
    try {
        echo "Stopping container: ${containerName}"
        // Validate container name to prevent command injection
        def safeContainerName = containerName.replaceAll(/[^a-zA-Z0-9_.-]/, '')
        sh(script: "docker stop ${force ? '-t 0' : ''} '${safeContainerName}'", returnStdout: false)
        sh(script: "docker rm ${force ? '-f' : ''} '${safeContainerName}'", returnStdout: false)
    } catch (Exception e) {
        echo "Warning: Failed to stop container ${containerName}: ${e.message}"
    }
}

/**
 * Create a Docker network
 */
def createNetwork(Map args = [:]) {
    def name = args.name ?: "${env.BUILD_TAG}-network"
    def driver = args.driver ?: 'bridge'

    try {
        // Validate network name and driver to prevent command injection
        def safeName = name.replaceAll(/[^a-zA-Z0-9_.-]/, '')
        def safeDriver = driver.replaceAll(/[^a-zA-Z0-9_-]/, '')
        sh(script: "docker network create --driver '${safeDriver}' '${safeName}'", returnStdout: false)
        echo "Created network: ${name}"
        return name
    } catch (Exception e) {
        echo "Warning: Network ${name} might already exist: ${e.message}"
        return name
    }
}

/**
 * Remove a Docker network
 */
def removeNetwork(String networkName) {
    try {
        // Validate network name to prevent command injection
        def safeNetworkName = networkName.replaceAll(/[^a-zA-Z0-9_.-]/, '')
        sh(script: "docker network rm '${safeNetworkName}'", returnStdout: false)
        echo "Removed network: ${networkName}"
    } catch (Exception e) {
        echo "Warning: Failed to remove network ${networkName}: ${e.message}"
    }
}

/**
 * Get Docker info for dynamic agent configuration
 */
def getDockerInfo() {
    def info = [:]

    try {
        // Get Docker version
        info.version = sh(script: "docker version --format '{{.Server.Version}}'", returnStdout: true).trim()

        // Get Docker daemon info
        def dockerInfo = sh(script: "docker info --format '{{json .}}'", returnStdout: true).trim()

        // Validate JSON size to prevent DoS attacks (max 1MB)
        if (dockerInfo.length() > 1024 * 1024) {
            error("Docker info JSON response too large (${dockerInfo.length()} bytes)")
        }

        def dockerData = readJSON text: dockerInfo

        // Use safe map access with get() method instead of direct property access
        info.serverVersion = dockerData.get('ServerVersion') ?: 'unknown'
        info.storageDriver = dockerData.get('Driver') ?: 'unknown'
        info.dockerRootDir = dockerData.get('DockerRootDir') ?: '/var/lib/docker'
        info.cpus = dockerData.get('NCPU') ?: 1

        // Safe access for MemTotal with null check
        def memTotal = dockerData.get('MemTotal')
        info.memoryGB = (memTotal ?: 0) / (1024 * 1024 * 1024)

        echo "Docker Info: Version=${info.version}, CPUs=${info.cpus}, Memory=${info.memoryGB}GB"
    } catch (Exception e) {
        echo "Warning: Failed to get Docker info: ${e.message}"
    }

    return info
}

/**
 * Configure Docker agent dynamically based on resources
 */
def configureDockerAgent(Map args = [:]) {
    def baseImage = args.baseImage ?: 'jenkins/inbound-agent:latest'
    def memory = args.memory ?: '2g'
    def cpus = args.cpus ?: '1'
    def privileged = args.privileged ?: false

    def dockerInfo = getDockerInfo()

    // Adjust resources based on available capacity
    if (dockerInfo.memoryGB && dockerInfo.memoryGB < 4) {
        memory = '1g'
        echo "Adjusted memory limit to ${memory} based on available resources"
    }

    def agentConfig = [
        image: baseImage,
        args: "--memory=${memory} --cpus=${cpus}",
        alwaysPullImage: true
    ]

    if (privileged) {
        agentConfig.args += " --privileged"
    }

    return agentConfig
}

/**
 * Execute Docker Compose operations
 */
def dockerCompose(Map args) {
    def action = args.action ?: 'up'
    def file = args.file ?: 'docker-compose.yml'
    def project = args.project ?: env.BUILD_TAG
    def detached = args.detached ?: false
    def services = args.services ?: []

    // Validate inputs to prevent command injection
    def safeFile = file.replaceAll(/['\\]/, '\\\\$0')
    def safeProject = project.replaceAll(/[^a-zA-Z0-9_.-]/, '')

    def composeCommand = "docker-compose -f '${safeFile}' -p '${safeProject}'"

    switch(action) {
        case 'up':
            composeCommand += " up ${detached ? '-d' : ''}"
            if (services) {
                // Validate service names to prevent command injection
                def safeServices = services.collect { it.replaceAll(/[^a-zA-Z0-9_.-]/, '') }
                composeCommand += " ${safeServices.join(' ')}"
            }
            break
        case 'down':
            composeCommand += " down -v"
            break
        case 'logs':
            composeCommand += " logs"
            if (services) {
                // Validate service names to prevent command injection
                def safeServices = services.collect { it.replaceAll(/[^a-zA-Z0-9_.-]/, '') }
                composeCommand += " ${safeServices.join(' ')}"
            }
            break
        default:
            composeCommand += " ${action}"
    }

    echo "Executing Docker Compose: ${action}"
    sh(script: composeCommand, returnStdout: false)
}

return this
