#!/usr/bin/env groovy

/**
 * Complete Python package pipeline with security scanning.
 *
 * This pipeline:
 * 1. Checks out code
 * 2. Sets up Python environment (uv)
 * 3. Runs tests
 * 4. Builds package
 * 5. Security scans via Artifact Sentinel
 * 6. Uploads to devpi (if security passes)
 *
 * Usage in Jenkinsfile:
 *   @Library('jenkins-pipeline-library') _
 *   pythonPipeline(
 *       packageName: 'mypackage',
 *       pythonVersion: '3.11'
 *   )
 */
def call(Map config = [:]) {
    def packageName = config.packageName ?: error("packageName is required")
    def pythonVersion = config.pythonVersion ?: '3.11'
    def runTests = config.runTests != false  // default true
    def runSecurityScan = config.runSecurityScan != false  // default true
    def uploadToDevpi = config.uploadToDevpi != false  // default true
    def devpiCredentialsId = config.devpiCredentialsId ?: 'devpi-credentials'

    pipeline {
        agent any

        environment {
            PACKAGE_NAME = "${packageName}"
            UV_SYSTEM_PYTHON = 'true'
        }

        stages {
            stage('Checkout') {
                steps {
                    checkout scm
                }
            }

            stage('Setup Python') {
                steps {
                    sh '''
                        # Install uv if not present
                        if ! command -v uv &> /dev/null; then
                            curl -LsSf https://astral.sh/uv/install.sh | sh
                            export PATH="$HOME/.cargo/bin:$PATH"
                        fi

                        # Create venv and install deps
                        uv venv .venv --python ${pythonVersion}
                        . .venv/bin/activate
                        uv pip install -e ".[dev]"
                    '''
                }
            }

            stage('Lint') {
                steps {
                    sh '''
                        . .venv/bin/activate
                        uv pip install ruff
                        ruff check src/ tests/ || true
                    '''
                }
            }

            stage('Test') {
                when { expression { runTests } }
                steps {
                    sh '''
                        . .venv/bin/activate
                        uv pip install pytest pytest-cov
                        pytest tests/ -v --cov=src --cov-report=xml
                    '''
                }
                post {
                    always {
                        junit allowEmptyResults: true, testResults: '**/test-results.xml'
                        publishCoverage adapters: [coberturaAdapter('coverage.xml')]
                    }
                }
            }

            stage('Build') {
                steps {
                    sh '''
                        . .venv/bin/activate
                        uv pip install build
                        python -m build
                    '''
                }
            }

            stage('Security Scan') {
                when { expression { runSecurityScan } }
                steps {
                    script {
                        // Extract version from pyproject.toml or setup.py
                        def version = sh(
                            script: "grep -Po '(?<=version = \")[^\"]+' pyproject.toml || echo '0.0.0'",
                            returnStdout: true
                        ).trim()

                        def scanResult = securityScan(
                            packageName: packageName,
                            packageVersion: version,
                            failOnPolicyViolation: true
                        )

                        env.SECURITY_SCAN_PASSED = scanResult.policy_passed ? 'true' : 'false'
                    }
                }
            }

            stage('Upload to devpi') {
                when {
                    expression { uploadToDevpi && env.SECURITY_SCAN_PASSED == 'true' }
                }
                steps {
                    devpiUpload(
                        distDir: 'dist/',
                        credentialsId: devpiCredentialsId
                    )
                }
            }
        }

        post {
            always {
                cleanWs()
            }
            success {
                echo "Pipeline completed successfully"
            }
            failure {
                echo "Pipeline failed"
            }
        }
    }
}
