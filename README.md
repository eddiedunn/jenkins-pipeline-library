# Tela Jenkins Pipeline Library

Shared Jenkins pipeline library for Tela dev infrastructure. Provides reusable steps for Python package builds with integrated security scanning.

## Setup

### 1. Configure Jenkins

Add this library to Jenkins:
- Go to **Manage Jenkins** → **Configure System** → **Global Pipeline Libraries**
- Add a library:
  - **Name**: `jenkins-pipeline-library`
  - **Default version**: `main`
  - **Retrieval method**: Modern SCM → Git
  - **Project Repository**: `https://github.com/your-org/jenkins-pipeline-library.git`

### 2. Create Credentials

Create the following credentials in Jenkins:
- **devpi-credentials**: Username/Password for devpi uploads (username: `root`, password from gopass)

## Available Steps

### `securityScan`

Scan a Python package using Artifact Sentinel (orchestrates Syft, Grype, OSV).

```groovy
@Library('jenkins-pipeline-library') _

pipeline {
    agent any
    stages {
        stage('Security Scan') {
            steps {
                script {
                    def result = securityScan(
                        packageName: 'mypackage',
                        packageVersion: '1.0.0',
                        sentinelUrl: 'http://localhost:8900',  // optional
                        failOnPolicyViolation: true  // default: true
                    )

                    echo "Critical: ${result.vulnerabilities.critical}"
                    echo "High: ${result.vulnerabilities.high}"
                    echo "Policy passed: ${result.policy_passed}"
                }
            }
        }
    }
}
```

**Parameters:**
| Parameter | Required | Default | Description |
|-----------|----------|---------|-------------|
| `packageName` | Yes | - | Python package name |
| `packageVersion` | Yes | - | Package version |
| `sentinelUrl` | No | `http://localhost:8900` | Artifact Sentinel URL |
| `failOnPolicyViolation` | No | `true` | Fail build on policy violation |
| `timeout` | No | `300` | Request timeout in seconds |

### `devpiUpload`

Upload built packages to devpi PyPI server.

```groovy
@Library('jenkins-pipeline-library') _

pipeline {
    agent any
    stages {
        stage('Upload') {
            steps {
                devpiUpload(
                    distDir: 'dist/',
                    devpiUrl: 'http://localhost:8800',  // optional
                    index: 'root/pypi',  // optional
                    credentialsId: 'devpi-credentials'
                )
            }
        }
    }
}
```

**Parameters:**
| Parameter | Required | Default | Description |
|-----------|----------|---------|-------------|
| `distDir` | No | `dist/` | Directory containing wheel/sdist |
| `devpiUrl` | No | `http://localhost:8800` | devpi server URL |
| `index` | No | `root/pypi` | devpi index to upload to |
| `credentialsId` | No | `devpi-credentials` | Jenkins credentials ID |

### `devpiUpload.configurePip`

Configure pip/uv to use devpi as package index.

```groovy
devpiUpload.configurePip(
    devpiUrl: 'http://localhost:8800',
    index: 'root/pypi'
)
// Now pip/uv will use devpi for package installation
```

### `pythonPipeline`

Complete Python pipeline with all stages.

```groovy
@Library('jenkins-pipeline-library') _

pythonPipeline(
    packageName: 'mypackage',
    pythonVersion: '3.11',
    runTests: true,
    runSecurityScan: true,
    uploadToDevpi: true
)
```

## Example Jenkinsfile

See `resources/examples/Jenkinsfile.python` for a complete example.

## Infrastructure

This library integrates with the Tela dev infrastructure:

| Service | Port | Purpose |
|---------|------|---------|
| Artifact Sentinel | 8900 | Security scanning orchestration |
| devpi | 8800 | PyPI package server |
| Syft | 8300 | SBOM generation |
| Grype | 8400 | Vulnerability scanning |
| OSV-Scanner | 8500 | OSV database queries |
| Dependency-Track | 8600 | SBOM management |

## Security Policy

Default policy enforced by Artifact Sentinel:
- **Max Critical Vulnerabilities**: 0
- **Max High Vulnerabilities**: 3

Packages exceeding these thresholds will fail the security scan stage.

## Development

### Structure

```
jenkins-pipeline-library/
├── vars/                    # Global pipeline steps
│   ├── securityScan.groovy
│   ├── devpiUpload.groovy
│   └── pythonPipeline.groovy
├── src/org/tela/           # Groovy classes (future)
├── resources/              # Non-Groovy resources
│   └── examples/
│       └── Jenkinsfile.python
└── README.md
```

### Testing

Test changes locally using Jenkins replay or by creating a test pipeline job.

## License

Internal use only - Tela Dev Infrastructure
