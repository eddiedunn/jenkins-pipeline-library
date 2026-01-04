#!/usr/bin/env groovy

/**
 * Security scan a Python package using Artifact Sentinel.
 *
 * Artifact Sentinel orchestrates Syft (SBOM), Grype, and OSV scanning,
 * then enforces policy (max critical/high vulnerabilities).
 *
 * Usage:
 *   securityScan(packageName: 'mypackage', packageVersion: '1.0.0')
 *
 *   // Or with custom settings:
 *   securityScan(
 *       packageName: 'mypackage',
 *       packageVersion: '1.0.0',
 *       sentinelUrl: 'http://localhost:8900',
 *       failOnPolicyViolation: true
 *   )
 *
 * Returns: Map with scan results including 'passed' boolean
 */
def call(Map config = [:]) {
    def packageName = config.packageName ?: error("packageName is required")
    def packageVersion = config.packageVersion ?: error("packageVersion is required")
    def sentinelUrl = config.sentinelUrl ?: 'http://localhost:8900'
    def failOnPolicyViolation = config.failOnPolicyViolation != false  // default true
    def timeout = config.timeout ?: 300  // 5 minutes default

    echo "Security scanning ${packageName}:${packageVersion} via Artifact Sentinel"

    def response
    def scanResult

    try {
        response = httpRequest(
            url: "${sentinelUrl}/scan",
            httpMode: 'POST',
            contentType: 'APPLICATION_JSON',
            requestBody: groovy.json.JsonOutput.toJson([
                package_name: packageName,
                package_version: packageVersion
            ]),
            validResponseCodes: '200,403',  // 403 = policy violation
            timeout: timeout
        )

        scanResult = readJSON(text: response.content)

        // Log vulnerability summary
        if (scanResult.vulnerabilities) {
            def vulns = scanResult.vulnerabilities
            echo """
            ┌─────────────────────────────────────────┐
            │        Security Scan Results            │
            ├─────────────────────────────────────────┤
            │ Package: ${packageName}:${packageVersion}
            │ Critical: ${vulns.critical ?: 0}
            │ High:     ${vulns.high ?: 0}
            │ Medium:   ${vulns.medium ?: 0}
            │ Low:      ${vulns.low ?: 0}
            │ Policy:   ${scanResult.policy_passed ? 'PASSED' : 'FAILED'}
            └─────────────────────────────────────────┘
            """.stripIndent()
        }

        // Handle policy violation
        if (!scanResult.policy_passed && failOnPolicyViolation) {
            error("Security policy violation: ${scanResult.policy_message ?: 'Too many vulnerabilities'}")
        }

    } catch (Exception e) {
        if (e.message?.contains('Security policy violation')) {
            throw e  // Re-throw policy violations
        }
        error("Security scan failed: ${e.message}")
    }

    return scanResult
}

/**
 * Quick check if a package passes security policy without full details.
 */
def check(String packageName, String packageVersion) {
    def result = call(packageName: packageName, packageVersion: packageVersion, failOnPolicyViolation: false)
    return result.policy_passed
}
