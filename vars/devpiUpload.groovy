#!/usr/bin/env groovy

/**
 * Upload a Python package to devpi.
 *
 * Usage:
 *   devpiUpload(distDir: 'dist/')
 *
 *   // Or with custom settings:
 *   devpiUpload(
 *       distDir: 'dist/',
 *       devpiUrl: 'http://localhost:8800',
 *       index: 'root/pypi',
 *       credentialsId: 'devpi-credentials'
 *   )
 */
def call(Map config = [:]) {
    def distDir = config.distDir ?: 'dist/'
    def devpiUrl = config.devpiUrl ?: 'http://localhost:8800'
    def index = config.index ?: 'root/pypi'
    def credentialsId = config.credentialsId ?: 'devpi-credentials'

    echo "Uploading packages from ${distDir} to devpi at ${devpiUrl}/${index}"

    // Check dist directory exists and has files
    if (!fileExists(distDir)) {
        error("Distribution directory '${distDir}' does not exist. Run 'python -m build' first.")
    }

    def distFiles = findFiles(glob: "${distDir}*.{whl,tar.gz}")
    if (distFiles.length == 0) {
        error("No distribution files found in ${distDir}")
    }

    echo "Found ${distFiles.length} distribution file(s) to upload"
    distFiles.each { file ->
        echo "  - ${file.name}"
    }

    // Upload using devpi client or twine
    withCredentials([usernamePassword(
        credentialsId: credentialsId,
        usernameVariable: 'DEVPI_USER',
        passwordVariable: 'DEVPI_PASSWORD'
    )]) {
        // Using twine for upload (more widely available than devpi-client)
        sh """
            pip install --quiet twine
            twine upload \
                --repository-url ${devpiUrl}/${index}/ \
                --username \$DEVPI_USER \
                --password \$DEVPI_PASSWORD \
                ${distDir}*
        """
    }

    echo "Successfully uploaded to devpi"
}

/**
 * Configure pip to use devpi as index.
 * Call this at the start of your pipeline if you want to use devpi for dependencies.
 */
def configurePip(Map config = [:]) {
    def devpiUrl = config.devpiUrl ?: 'http://localhost:8800'
    def index = config.index ?: 'root/pypi'
    def host = devpiUrl.replaceAll('https?://', '').split(':')[0]

    echo "Configuring pip to use devpi at ${devpiUrl}/${index}/+simple/"

    // Set environment variables for pip
    env.PIP_INDEX_URL = "${devpiUrl}/${index}/+simple/"
    env.PIP_TRUSTED_HOST = host

    // Also set for uv if used
    env.UV_INDEX_URL = "${devpiUrl}/${index}/+simple/"
}
