#!/usr/bin/env groovy

/**
 * Simplified helper for publishing artifacts to package repositories.
 *
 * Supports multiple artifact types with checksum calculation, build metadata,
 * and repository upload capabilities.
 *
 * Usage:
 *   publishHelper.publishArtifact([
 *       artifactPath: 'dist/mypackage-1.0.0-py3-none-any.whl',
 *       artifactType: 'wheel',
 *       projectName: 'mypackage',
 *       version: '1.0.0+build.123',
 *       semanticVersion: '1.0.0',
 *       packageRepositoryUrl: 'https://pypi.example.com',
 *       packageRepositoryCredentialsId: 'pypi-creds',
 *       skipArtifactoryUpload: false
 *   ])
 */

/**
 * Main method to publish an artifact to a package repository
 *
 * @param config Configuration map with:
 *   - artifactPath: Path to artifact file (required)
 *   - artifactType: Type of artifact - 'wheel', 'jar', 'docker' (required)
 *   - projectName: Project name (required)
 *   - version: Full hybrid version (required)
 *   - semanticVersion: Semantic version only (required)
 *   - packageRepositoryUrl: Repository URL (optional, defaults to skip upload)
 *   - packageRepositoryCredentialsId: Jenkins credentials ID (optional)
 *   - skipArtifactoryUpload: Boolean flag to skip upload (default: false)
 * @return Map with status and metadata
 */
def publishArtifact(Map config) {
    // Validate required fields
    validateConfig(config)

    def artifactPath = config.artifactPath
    def artifactType = config.artifactType
    def projectName = config.projectName
    def version = config.version
    def semanticVersion = config.semanticVersion
    def packageRepositoryUrl = config.get('packageRepositoryUrl')
    def packageRepositoryCredentialsId = config.get('packageRepositoryCredentialsId')
    def skipUpload = config.get('skipArtifactoryUpload', false)

    echo "Publishing artifact: ${artifactPath}"
    echo "  Type: ${artifactType}"
    echo "  Project: ${projectName}"
    echo "  Version: ${version}"

    // Verify artifact exists
    if (!fileExists(artifactPath)) {
        error("Artifact not found: ${artifactPath}")
    }

    // Calculate checksums
    def checksums = calculateChecksums(artifactPath)
    echo "  MD5: ${checksums.md5}"
    echo "  SHA256: ${checksums.sha256}"

    // Collect build metadata
    def metadata = collectBuildMetadata(config, checksums)

    // Generate build-info.json
    generateBuildInfo(artifactPath, metadata)

    // Archive artifacts locally in Jenkins
    archiveArtifacts artifacts: "${artifactPath},${artifactPath}.build-info.json", fingerprint: true

    // Upload to package repository if configured
    def uploadResult = [
        uploaded: false,
        skipped: false,
        reason: null
    ]

    if (skipUpload) {
        echo "Skipping artifact upload (skipArtifactoryUpload=true)"
        uploadResult.skipped = true
        uploadResult.reason = "skipArtifactoryUpload flag set"
    } else if (!packageRepositoryUrl) {
        echo "No package repository URL configured, skipping upload"
        uploadResult.skipped = true
        uploadResult.reason = "No packageRepositoryUrl provided"
    } else {
        uploadResult = uploadToRepository(artifactPath, artifactType, metadata, packageRepositoryUrl, packageRepositoryCredentialsId)
    }

    return [
        success: true,
        artifactPath: artifactPath,
        checksums: checksums,
        metadata: metadata,
        upload: uploadResult
    ]
}

/**
 * Validate configuration parameters
 */
private void validateConfig(Map config) {
    def required = ['artifactPath', 'artifactType', 'projectName', 'version', 'semanticVersion']
    def missing = required.findAll { !config.containsKey(it) }

    if (missing) {
        error("Missing required configuration parameters: ${missing.join(', ')}")
    }

    def validTypes = ['wheel', 'jar', 'docker']
    if (!validTypes.contains(config.artifactType)) {
        error("Invalid artifactType '${config.artifactType}'. Must be one of: ${validTypes.join(', ')}")
    }
}

/**
 * Calculate MD5 and SHA256 checksums for an artifact
 *
 * @param artifactPath Path to the artifact file
 * @return Map with md5 and sha256 checksums
 */
private Map calculateChecksums(String artifactPath) {
    def md5 = sh(
        script: "md5sum '${artifactPath}' | awk '{print \$1}'",
        returnStdout: true
    ).trim()

    def sha256 = sh(
        script: "sha256sum '${artifactPath}' | awk '{print \$1}'",
        returnStdout: true
    ).trim()

    return [
        md5: md5,
        sha256: sha256
    ]
}

/**
 * Collect build metadata including git SHA, build number, timestamp, etc.
 *
 * @param config Original configuration
 * @param checksums Checksum map
 * @return Map with build metadata
 */
private Map collectBuildMetadata(Map config, Map checksums) {
    def gitSha = sh(
        script: 'git rev-parse HEAD 2>/dev/null || echo "unknown"',
        returnStdout: true
    ).trim()

    def gitBranch = sh(
        script: 'git rev-parse --abbrev-ref HEAD 2>/dev/null || echo "unknown"',
        returnStdout: true
    ).trim()

    return [
        projectName: config.projectName,
        version: config.version,
        semanticVersion: config.semanticVersion,
        artifactType: config.artifactType,
        buildNumber: env.BUILD_NUMBER ?: 'unknown',
        buildUrl: env.BUILD_URL ?: 'unknown',
        jenkinsUrl: env.JENKINS_URL ?: 'unknown',
        timestamp: new Date().format("yyyy-MM-dd'T'HH:mm:ss'Z'", TimeZone.getTimeZone('UTC')),
        gitSha: gitSha,
        gitBranch: gitBranch,
        checksums: checksums
    ]
}

/**
 * Generate build-info.json file with artifact provenance
 *
 * @param artifactPath Path to the artifact
 * @param metadata Build metadata map
 */
private void generateBuildInfo(String artifactPath, Map metadata) {
    def buildInfoPath = "${artifactPath}.build-info.json"

    def buildInfo = groovy.json.JsonOutput.toJson([
        artifact: [
            name: metadata.projectName,
            version: metadata.version,
            semanticVersion: metadata.semanticVersion,
            type: metadata.artifactType,
            path: artifactPath
        ],
        build: [
            number: metadata.buildNumber,
            url: metadata.buildUrl,
            timestamp: metadata.timestamp
        ],
        git: [
            sha: metadata.gitSha,
            branch: metadata.gitBranch
        ],
        jenkins: [
            url: metadata.jenkinsUrl
        ],
        checksums: metadata.checksums
    ])

    writeFile file: buildInfoPath, text: groovy.json.JsonOutput.prettyPrint(buildInfo)
    echo "Generated build-info.json at ${buildInfoPath}"
}

/**
 * Upload artifact to package repository
 *
 * @param artifactPath Path to artifact file
 * @param artifactType Type of artifact
 * @param metadata Build metadata
 * @param repositoryUrl Repository URL
 * @param credentialsId Jenkins credentials ID
 * @return Map with upload result
 */
private Map uploadToRepository(String artifactPath, String artifactType, Map metadata, String repositoryUrl, String credentialsId) {
    echo "Uploading to package repository: ${repositoryUrl}"

    if (!credentialsId) {
        echo "WARNING: No credentials provided for package repository upload. Upload will be skipped."
        return [
            uploaded: false,
            skipped: true,
            reason: "No packageRepositoryCredentialsId provided"
        ]
    }

    try {
        switch (artifactType) {
            case 'wheel':
                return uploadWheel(artifactPath, repositoryUrl, credentialsId)
            case 'jar':
                return uploadJar(artifactPath, metadata, repositoryUrl, credentialsId)
            case 'docker':
                return uploadDockerMetadata(metadata, repositoryUrl, credentialsId)
            default:
                error("Unsupported artifact type for upload: ${artifactType}")
        }
    } catch (Exception e) {
        echo "WARNING: Failed to upload artifact to repository: ${e.message}"
        return [
            uploaded: false,
            skipped: false,
            error: e.message,
            reason: "Upload failed: ${e.message}"
        ]
    }
}

/**
 * Upload Python wheel to PyPI-compatible repository
 *
 * @param artifactPath Path to wheel file
 * @param repositoryUrl Repository URL
 * @param credentialsId Jenkins credentials ID
 * @return Map with upload result
 */
private Map uploadWheel(String artifactPath, String repositoryUrl, String credentialsId) {
    echo "Uploading wheel using twine to ${repositoryUrl}"

    withCredentials([usernamePassword(
        credentialsId: credentialsId,
        usernameVariable: 'REPO_USERNAME',
        passwordVariable: 'REPO_PASSWORD'
    )]) {
        // Install twine if not available
        sh 'pip install --quiet twine || true'

        // Upload using twine with PyPI-compatible protocol
        def uploadStatus = sh(
            script: """
                twine upload \
                    --repository-url '${repositoryUrl}' \
                    --username "\$REPO_USERNAME" \
                    --password "\$REPO_PASSWORD" \
                    --non-interactive \
                    '${artifactPath}' 2>&1 || exit_code=\$?

                # Handle HTTP 409 (already exists) gracefully
                if [ \${exit_code:-0} -ne 0 ]; then
                    if grep -q "409\\|already exists\\|File already exists" <<< "\$output" 2>/dev/null; then
                        echo "ALREADY_EXISTS"
                        exit 0
                    else
                        exit \${exit_code}
                    fi
                fi
                echo "SUCCESS"
            """,
            returnStdout: true
        ).trim()

        if (uploadStatus.contains('ALREADY_EXISTS')) {
            echo "Artifact already exists in repository (HTTP 409), skipping upload"
            return [
                uploaded: false,
                skipped: true,
                reason: "Artifact already exists in repository"
            ]
        }

        echo "Successfully uploaded wheel to repository"
        return [
            uploaded: true,
            skipped: false,
            repositoryUrl: repositoryUrl
        ]
    }
}

/**
 * Upload JAR artifact (future implementation)
 *
 * @param artifactPath Path to JAR file
 * @param metadata Build metadata
 * @param repositoryUrl Repository URL
 * @param credentialsId Jenkins credentials ID
 * @return Map with upload result
 */
private Map uploadJar(String artifactPath, Map metadata, String repositoryUrl, String credentialsId) {
    echo "JAR upload not yet implemented"
    return [
        uploaded: false,
        skipped: true,
        reason: "JAR upload not yet implemented"
    ]
}

/**
 * Upload Docker metadata (image pushed separately)
 *
 * @param metadata Build metadata
 * @param repositoryUrl Repository URL
 * @param credentialsId Jenkins credentials ID
 * @return Map with upload result
 */
private Map uploadDockerMetadata(Map metadata, String repositoryUrl, String credentialsId) {
    echo "Docker metadata upload not yet implemented (image should be pushed separately)"
    return [
        uploaded: false,
        skipped: true,
        reason: "Docker images are pushed separately, metadata upload not required"
    ]
}

/**
 * Helper method to make the publishHelper callable directly
 * This allows: publishHelper.publishArtifact(...)
 */
def call(Map config) {
    return publishArtifact(config)
}
