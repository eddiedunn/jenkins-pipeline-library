# UV Python Pipeline Strategy

## Overview

The **UVPythonPipelineStrategy** is a modern, flexible Jenkins pipeline strategy for Python projects with first-class support for [UV](https://github.com/astral-sh/uv), the ultra-fast Python package installer and resolver written in Rust. This strategy provides a complete CI/CD solution for Python projects with intelligent package manager detection, comprehensive testing, security scanning, and artifact publishing.

### What This Strategy Does

- **Automated Package Manager Detection**: Automatically detects and uses UV, Poetry, or pip based on your project files
- **Hybrid Version Management**: Implements PEP 440-compliant versioning with build metadata (e.g., `1.2.3.123` for stable, `1.2.3.dev123` for development)
- **Comprehensive Testing**: Runs tests, linting, and security scans in isolated Docker containers
- **Multi-Artifact Publishing**: Publishes Python wheels to PyPI/Artifactory and Docker images to container registries
- **Flexible Hook System**: Allows customization of the build lifecycle at multiple points
- **Air-Gapped Support**: Works with internal package repositories and private registries

### When to Use This Strategy

Use this strategy when you have a Python project that:

- Uses `pyproject.toml` for project configuration (PEP 621)
- Needs automated builds in Jenkins with consistent, reproducible environments
- Requires publishing to package repositories (PyPI, Artifactory, etc.)
- Benefits from containerized builds for isolation and consistency
- Uses UV, Poetry, or pip for dependency management

### Package Manager Support

The strategy supports three package managers with intelligent auto-detection:

| Package Manager | Detection Logic | Use Case |
|----------------|-----------------|----------|
| **UV** | Presence of `uv.lock` file | Fast, modern Python projects; recommended for new projects |
| **Poetry** | Presence of `poetry.lock` or `[tool.poetry]` in `pyproject.toml` | Projects using Poetry for dependency management |
| **pip** | Fallback when no lockfile found | Legacy projects or simple dependencies |

### Auto-Detection Logic

The strategy uses the following priority order:

1. **Explicit Configuration**: If `packageManager` is set in config, use that
2. **UV Detection**: If `uv.lock` exists → use UV
3. **Poetry Detection**: If `poetry.lock` exists OR `pyproject.toml` contains `[tool.poetry]` → use Poetry
4. **pip Fallback**: Use pip with venv as default

## Quick Start

### Minimal Jenkinsfile Example

```groovy
@Library('jenkins-pipeline-library') _

pythonPipeline {
    // That's it! Auto-detection handles everything else
}
```

This minimal configuration will:
- Auto-detect your package manager (UV/Poetry/pip)
- Run tests with pytest
- Run linting with ruff
- Run security scans
- Build a Python wheel
- Execute everything in a Docker container

### Common Configuration Patterns

#### UV Project with Custom Test Command

```groovy
@Library('jenkins-pipeline-library') _

pythonPipeline {
    testCommand = 'pytest --cov=mypackage --cov-report=xml'
    lintCommand = 'ruff check . && black --check .'
}
```

#### Publish Wheel to Artifactory

```groovy
@Library('jenkins-pipeline-library') _

pythonPipeline {
    buildWheel = true
    publishWheel = true
    packageRepositoryUrl = 'https://artifactory.example.com/pypi-local'
    packageRepositoryCredentialsId = 'artifactory-creds'
}
```

#### Publish Docker Image

```groovy
@Library('jenkins-pipeline-library') _

pythonPipeline {
    publishImage = true
    dockerImageName = 'myorg/myapp'
    dockerRegistry = 'registry.example.com'
    dockerCredentialsId = 'docker-registry-creds'
    dockerTags = ['latest', 'v1.0']
}
```

#### Use Custom Python Version

```groovy
@Library('jenkins-pipeline-library') _

pythonPipeline {
    buildPythonImageTag = '3.12-slim'
}
```

### Default Behavior

Without any configuration, the strategy will:

1. ✅ Auto-detect package manager (UV/Poetry/pip)
2. ✅ Use Python 3.11-slim Docker image
3. ✅ Run tests with `pytest`
4. ✅ Run linting with `ruff check .`
5. ✅ Run security scan with Ruff's S rules (non-blocking)
6. ✅ Build Python wheel
7. ❌ NOT publish wheel (requires explicit configuration)
8. ❌ NOT publish Docker image (requires explicit configuration)

## Configuration Reference

### Build Configuration

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `buildPythonImageTag` | String | `'3.11-slim'` | Docker image tag for Python runtime (e.g., `'3.12-slim'`, `'3.11-bullseye'`) |
| `buildPythonImage` | String | `null` | Custom Docker image for builds. Overrides `buildPythonImageTag` if set |
| `buildDockerfile` | String | `null` | Path to Dockerfile for building a custom environment image. If set and file exists, strategy builds and uses this image |
| `packageManager` | String | auto-detect | Explicitly set package manager: `'uv'`, `'poetry'`, or `'pip'`. Auto-detects if not set |
| `uvVersion` | String | `'0.5.8'` | UV version to install. Only used when UV is the package manager |

**Examples:**

```groovy
// Use Python 3.12
pythonPipeline {
    buildPythonImageTag = '3.12-slim'
}

// Use custom Docker image
pythonPipeline {
    buildPythonImage = 'my-registry.com/python-base:custom'
}

// Build custom environment from Dockerfile
pythonPipeline {
    buildDockerfile = 'docker/build.Dockerfile'
}

// Force Poetry even if uv.lock exists
pythonPipeline {
    packageManager = 'poetry'
}

// Use specific UV version
pythonPipeline {
    uvVersion = '0.6.0'
}
```

### Test Configuration

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `runTests` | Boolean | `true` | Enable/disable test execution |
| `testCommand` | String | `'pytest'` | Command to run tests. Executed with package manager's run command (e.g., `uv run pytest`) |
| `runLinting` | Boolean | `true` | Enable/disable linting |
| `lintCommand` | String | `'ruff check .'` | Command to run linter |

**Examples:**

```groovy
// Custom pytest with coverage
pythonPipeline {
    testCommand = 'pytest --cov=src --cov-report=html --cov-report=term'
}

// Multiple linting tools
pythonPipeline {
    lintCommand = 'ruff check . && black --check . && mypy src'
}

// Skip tests (not recommended)
pythonPipeline {
    runTests = false
    runLinting = false
}
```

### Security Configuration

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `runSecurityScan` | Boolean | `true` | Enable/disable security scanning with Ruff's S rules |
| `securityScanFailOnIssues` | Boolean | `false` | If `true`, build fails when security issues are found. Default is warning-only |

**Examples:**

```groovy
// Fail build on security issues (strict mode)
pythonPipeline {
    securityScanFailOnIssues = true
}

// Skip security scan
pythonPipeline {
    runSecurityScan = false
}
```

### Publish Configuration (Wheels)

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `buildWheel` | Boolean | `true` | Enable/disable wheel building |
| `publishWheel` | Boolean | `false` | Enable/disable wheel publishing to package repository |
| `packageRepositoryUrl` | String | `null` | URL of package repository (PyPI, Artifactory, etc.). Required for publishing |
| `packageRepositoryCredentialsId` | String | `null` | Jenkins credentials ID for package repository authentication |
| `pypiIndexUrl` | String | `null` | PyPI index URL for installing dependencies. Defaults to `https://pypi.org/simple` or `$PYPI_INDEX_URL` environment variable |
| `pypiTrustedHost` | String | `null` | Trusted host for pip (used with internal registries) |

**Examples:**

```groovy
// Publish to PyPI
pythonPipeline {
    publishWheel = true
    packageRepositoryUrl = 'https://upload.pypi.org/legacy/'
    packageRepositoryCredentialsId = 'pypi-token'
}

// Publish to Artifactory with custom index
pythonPipeline {
    publishWheel = true
    packageRepositoryUrl = 'https://artifactory.company.com/pypi-local'
    packageRepositoryCredentialsId = 'artifactory-creds'
    pypiIndexUrl = 'https://artifactory.company.com/pypi-remote/simple'
    pypiTrustedHost = 'artifactory.company.com'
}
```

### Docker Configuration

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `publishImage` | Boolean | `false` | Enable/disable Docker image building and publishing |
| `dockerImageName` | String | `null` | Docker image name (without registry). Defaults to project name from `pyproject.toml` |
| `dockerfile` | String | `'Dockerfile'` | Path to Dockerfile for application image |
| `dockerContext` | String | `'.'` | Build context directory for Docker |
| `dockerRegistry` | String | `null` | Docker registry URL. Defaults to `$DOCKER_REGISTRY` env var or `docker.io` |
| `dockerBaseRegistry` | String | `null` | Registry for base images in Dockerfile. Passed as `DOCKER_BASE_REGISTRY` build arg |
| `dockerTags` | List/String | `null` | Additional Docker tags. Version tag is always included |
| `dockerCredentialsId` | String | `null` | Jenkins credentials ID for Docker registry authentication |
| `additionalDockerArgs` | String | `null` | Additional arguments for `docker run` (e.g., `'-v /data:/data'`) |

**Examples:**

```groovy
// Publish to Docker Hub
pythonPipeline {
    publishImage = true
    dockerImageName = 'myorg/myapp'
    dockerCredentialsId = 'dockerhub-creds'
    dockerTags = ['latest', 'stable']
}

// Publish to private registry
pythonPipeline {
    publishImage = true
    dockerImageName = 'myapp'
    dockerRegistry = 'registry.company.com'
    dockerCredentialsId = 'company-registry-creds'
    dockerfile = 'deploy/Dockerfile'
}

// Air-gapped environment with custom base registry
pythonPipeline {
    publishImage = true
    dockerRegistry = 'harbor.company.com/production'
    dockerBaseRegistry = 'harbor.company.com/base-images'
    pypiIndexUrl = 'https://pypi.company.com/simple'
}
```

## Hook System

The strategy provides a powerful hook system for customizing the build lifecycle. Hooks are executed at specific points and can run either on the Jenkins host or inside Docker containers.

### Available Lifecycle Hooks

| Hook Name | Execution Context | When It Runs | Use Case |
|-----------|------------------|--------------|----------|
| `beforeBuild` | Inside Docker | Before dependency installation | Setup database schema, download test data |
| `afterBuild` | Inside Docker | After dependencies installed | Verify installation, generate code |
| `beforeTest` | **Outside Docker** (host) | Before Docker container starts | Start database containers, setup test services |
| `afterTest` | **Outside Docker** (host) | After Docker container stops | Cleanup test containers and services |
| `beforePublish` | Inside Docker | Before wheel/image publish | Final validation checks |
| `afterPublish` | Inside Docker | After successful publish | Trigger deployments, notifications |
| `customBuild` | Inside Docker | Replaces entire build | Complete custom build logic |

### Hook Execution Context

Understanding where hooks run is critical:

- **Inside Docker**: `beforeBuild`, `afterBuild`, `beforePublish`, `afterPublish`, `customBuild`
  - Have access to Python environment and project code
  - Cannot interact with Jenkins host (e.g., can't start Docker containers)

- **Outside Docker (Host)**: `beforeTest`, `afterTest`
  - Run on Jenkins agent/node directly
  - Can start/stop Docker containers for services (databases, Redis, etc.)
  - Cannot access Python environment from build container

### Example: beforeTest Hook for Database Containers

A common pattern is using `beforeTest` to start a PostgreSQL container for integration tests:

```groovy
@Library('jenkins-pipeline-library') _

def testContainerId = null

pythonPipeline {
    hooks {
        beforeTest {
            echo "Starting PostgreSQL container for tests..."
            testContainerId = sh(
                script: '''
                    docker run -d \
                        --name postgres-test-${BUILD_NUMBER} \
                        -e POSTGRES_PASSWORD=testpass \
                        -e POSTGRES_DB=testdb \
                        -p 5432:5432 \
                        postgres:15-alpine
                ''',
                returnStdout: true
            ).trim()

            // Wait for PostgreSQL to be ready
            sh """
                for i in {1..30}; do
                    docker exec ${testContainerId} pg_isready -U postgres && break
                    echo "Waiting for PostgreSQL..."
                    sleep 1
                done
            """

            // Get container IP and construct DATABASE_URL
            def containerIp = sh(
                script: "docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' ${testContainerId}",
                returnStdout: true
            ).trim()

            // This will be injected into Docker environment
            config.databaseUrl = "postgresql://postgres:testpass@${containerIp}:5432/testdb"
            echo "Database available at: ${config.databaseUrl}"
        }

        afterTest {
            if (testContainerId) {
                echo "Cleaning up PostgreSQL container..."
                sh "docker rm -f ${testContainerId} || true"
            }
        }
    }
}
```

### Example: customBuild Override

For complete control over the build process, use `customBuild`:

```groovy
@Library('jenkins-pipeline-library') _

pythonPipeline {
    hooks {
        customBuild {
            echo "Running custom build logic..."

            stage('Custom Setup') {
                sh '''
                    export UV_INSTALL_DIR="/tmp/uv-${USER:-jenkins}"
                    export PATH="${UV_INSTALL_DIR}/bin:${UV_INSTALL_DIR}/.local/bin:$PATH"
                    uv sync --all-extras
                '''
            }

            stage('Custom Tests') {
                sh '''
                    export UV_INSTALL_DIR="/tmp/uv-${USER:-jenkins}"
                    export PATH="${UV_INSTALL_DIR}/bin:${UV_INSTALL_DIR}/.local/bin:$PATH"
                    uv run pytest tests/unit/
                    uv run pytest tests/integration/ --slow
                '''
            }

            stage('Custom Build') {
                sh '''
                    export UV_INSTALL_DIR="/tmp/uv-${USER:-jenkins}"
                    export PATH="${UV_INSTALL_DIR}/bin:${UV_INSTALL_DIR}/.local/bin:$PATH"
                    uv build --wheel
                    uv build --sdist
                '''
            }

            // Return true to skip standard stages, false to continue with them
            return true
        }
    }
}
```

### Example: beforeBuild Hook for Code Generation

```groovy
@Library('jenkins-pipeline-library') _

pythonPipeline {
    hooks {
        beforeBuild {
            echo "Generating OpenAPI client code..."
            sh '''
                export UV_INSTALL_DIR="/tmp/uv-${USER:-jenkins}"
                export PATH="${UV_INSTALL_DIR}/bin:${UV_INSTALL_DIR}/.local/bin:$PATH"

                # Download OpenAPI spec
                curl -o openapi.yaml https://api.example.com/openapi.yaml

                # Generate client
                uv run openapi-generator generate \
                    -i openapi.yaml \
                    -g python \
                    -o src/generated
            '''
        }
    }
}
```

## Version Management

The strategy implements a **hybrid versioning system** that combines semantic versioning with build metadata to create unique, PEP 440-compliant versions.

### Hybrid Versioning Explained

The strategy generates two types of versions:

1. **Semantic Version**: Read from `pyproject.toml` (e.g., `1.2.3`)
2. **Hybrid Version**: Semantic version + build metadata

#### Version Formats

| Branch Type | Format | Example | Use Case |
|-------------|--------|---------|----------|
| Stable (main/master) | `{semantic}.{buildNumber}` | `1.2.3.456` | Production releases |
| Development (other branches) | `{semantic}.dev{buildNumber}` | `1.2.3.dev456` | Development/feature builds |

#### Docker Version Format

Docker tags use an extended format with git SHA:

```
{semantic}.{buildNumber}-{gitShaShort}
```

Example: `1.2.3.456-a1b2c3d`

### How Version is Read from pyproject.toml

The strategy parses `pyproject.toml` to extract the version from the `[project]` section:

```toml
[project]
name = "mypackage"
version = "1.2.3"
description = "My awesome package"
```

**Requirements:**
- Must use `[project]` section (PEP 621)
- Version must follow semantic versioning: `MAJOR.MINOR.PATCH`
- Version is validated with regex: `^\d+\.\d+\.\d+`

### How to Override Version Detection

If your version is stored elsewhere or uses dynamic versioning:

```groovy
// Option 1: Update pyproject.toml before pipeline runs
sh 'python scripts/update_version.py'

pythonPipeline {
    // Version is re-read from pyproject.toml
}
```

```groovy
// Option 2: Use beforeBuild hook to modify version
pythonPipeline {
    hooks {
        beforeBuild {
            sh '''
                # Update version in pyproject.toml
                sed -i 's/version = .*/version = "2.0.0"/' pyproject.toml
            '''
        }
    }
}
```

### PEP 440 Compliance

The strategy ensures all versions comply with [PEP 440](https://peps.python.org/pep-0440/):

- **Stable releases**: `1.2.3.456` → PEP 440 local version identifier
- **Dev releases**: `1.2.3.dev456` → PEP 440 developmental release
- **Wheel filenames**: Automatically normalized (e.g., `+` → `_`)

### Version Artifacts

The strategy creates several version-related artifacts:

#### version.txt

Simple version string for easy consumption:

```
1.2.3.456
```

Archived as Jenkins artifact.

#### build/version-info.json

Comprehensive version metadata:

```json
{
  "semanticVersion": "1.2.3",
  "buildNumber": "456",
  "gitSha": "a1b2c3d",
  "branchName": "main",
  "isStable": true,
  "pypiVersion": "1.2.3.456",
  "dockerVersion": "1.2.3.456-a1b2c3d",
  "queue2Path": "1.2.3.456",
  "tarballFilename": "mypackage-1.2.3.456.tar.bz2",
  "requirementsTxt": "mypackage==1.2.3.456"
}
```

## Publishing

The strategy supports publishing both Python wheels and Docker images.

### Wheel Publishing to PyPI/Artifactory

When `publishWheel = true`, the strategy:

1. Builds wheel using `uv build --wheel` (or equivalent for Poetry/pip)
2. Normalizes wheel filename per PEP 427 (`+` → `_`)
3. Archives wheel as Jenkins artifact
4. Publishes to configured repository

**Configuration:**

```groovy
pythonPipeline {
    buildWheel = true           // Build wheel
    publishWheel = true         // Publish to repository
    packageRepositoryUrl = 'https://artifactory.company.com/pypi-local'
    packageRepositoryCredentialsId = 'artifactory-creds'
}
```

**Publishing Process:**

The strategy uses `publishHelper` (if available) to upload the wheel:

```groovy
publishHelper.publishArtifact([
    artifactPath: 'dist/mypackage-1.2.3.456-py3-none-any.whl',
    artifactType: 'wheel',
    projectName: 'mypackage',
    version: '1.2.3.456',
    semanticVersion: '1.2.3',
    packageRepositoryUrl: config.packageRepositoryUrl,
    packageRepositoryCredentialsId: config.packageRepositoryCredentialsId
])
```

### Docker Image Publishing

When `publishImage = true`, the strategy:

1. Builds Docker image from your `Dockerfile`
2. Tags with version and custom tags
3. Pushes to configured registry

**Configuration:**

```groovy
pythonPipeline {
    publishImage = true
    dockerImageName = 'myorg/myapp'
    dockerRegistry = 'registry.company.com'
    dockerCredentialsId = 'registry-creds'
    dockerTags = ['latest', 'stable']
    dockerfile = 'Dockerfile'
    dockerContext = '.'
}
```

**Build Arguments:**

The strategy automatically passes these build args to Docker:

| Arg Name | Value | Description |
|----------|-------|-------------|
| `VERSION` | `1.2.3.456` | Hybrid version |
| `GIT_SHA` | `a1b2c3d` | Short git SHA |
| `BUILD_NUMBER` | `456` | Jenkins build number |
| `DOCKER_BASE_REGISTRY` | Registry URL | For pulling base images |
| `PIP_INDEX_URL` | PyPI index URL | For installing dependencies |

**Example Dockerfile:**

```dockerfile
ARG DOCKER_BASE_REGISTRY=docker.io
ARG PIP_INDEX_URL=https://pypi.org/simple

FROM ${DOCKER_BASE_REGISTRY}/python:3.11-slim

ARG VERSION
ARG GIT_SHA
ARG BUILD_NUMBER

LABEL version="${VERSION}" \
      git.sha="${GIT_SHA}" \
      build.number="${BUILD_NUMBER}"

WORKDIR /app

# Install dependencies
COPY requirements.txt .
RUN pip install --index-url ${PIP_INDEX_URL} -r requirements.txt

# Copy application
COPY . .

CMD ["python", "app.py"]
```

### Metadata Artifacts

The strategy creates and archives these artifacts:

1. **version.txt**: Simple version string
2. **build/version-info.json**: Comprehensive version metadata
3. **build/build-metrics.json**: Build performance metrics
4. **security-results.json**: Security scan results (if enabled)
5. **dist/*.whl**: Built Python wheel (if enabled)

## Troubleshooting

### UV Installation Failures (Fallback Behavior)

**Problem:** UV installation fails in air-gapped environments or when PyPI is unavailable.

**Solution:** The strategy implements a three-tier fallback:

```bash
# Tier 1: Try pip install from configured index
pip install --index-url ${PIP_INDEX_URL} uv==0.5.8

# Tier 2: Try python -m pip (different Python installation)
python -m pip install --index-url ${PIP_INDEX_URL} uv==0.5.8

# Tier 3: Try standalone installer (requires internet)
curl -LsSf https://astral.sh/uv/0.5.8/install.sh | sh
```

**Workaround for Air-Gapped Environments:**

Pre-install UV in your base Docker image:

```dockerfile
# build.Dockerfile
FROM python:3.11-slim

ARG PIP_INDEX_URL=https://pypi.org/simple
RUN pip install --index-url ${PIP_INDEX_URL} uv==0.5.8
```

```groovy
pythonPipeline {
    buildDockerfile = 'build.Dockerfile'
}
```

### Permission Errors in Docker Containers

**Problem:** `Permission denied` errors when writing files (e.g., `uv.lock`, `dist/`).

**Symptoms:**

```
chmod: cannot access 'uv.lock': Permission denied
```

**Root Cause:** Docker container runs as root, Jenkins workspace owned by jenkins user.

**Solution:** The strategy uses `umask 022` to ensure files are world-readable:

```bash
umask 022
uv sync --frozen --all-extras
chmod 644 uv.lock 2>/dev/null || true
```

**If Issues Persist:**

```groovy
pythonPipeline {
    additionalDockerArgs = '--user $(id -u):$(id -g)'
}
```

### Wheel Filename Normalization

**Problem:** Wheel filenames with `+` cause issues in some package repositories.

**Symptoms:**

```
mypackage-1.2.3+456-py3-none-any.whl  # Invalid for some repositories
```

**Solution:** The strategy automatically normalizes filenames per PEP 427:

```bash
# Converts: mypackage-1.2.3+456-py3-none-any.whl
# To:       mypackage-1.2.3_456-py3-none-any.whl
```

This is done automatically in the "Build Wheel" stage:

```bash
for WHEEL in dist/*.whl; do
    BASENAME=$(basename "$WHEEL")
    NEW_NAME=$(echo "$BASENAME" | sed 's/+/_/g')
    [ "$BASENAME" != "$NEW_NAME" ] && mv "$WHEEL" "dist/$NEW_NAME"
done
```

### Docker Cleanup Issues

**Problem:** "Failed to rm container" warnings or disk space issues.

**Symptoms:**

```
WARNING: Failed to rm container: container XYZ is already in progress
```

**Solution:** The strategy includes comprehensive cleanup:

```groovy
cleanupDocker(steps, config)
```

Which runs:

```bash
docker container prune -f
docker image prune -f
docker builder prune -f --filter "until=1h"
docker volume prune -f
docker network prune -f
```

**Manual Cleanup:**

```bash
# On Jenkins node
docker system prune -a -f --volumes
```

**Configure Docker Cleanup Job:**

Set up a Jenkins maintenance job to clean up Docker regularly:

```groovy
// Jenkinsfile.cleanup
pipeline {
    triggers {
        cron('H 2 * * *')  // Run at 2 AM daily
    }
    stages {
        stage('Cleanup') {
            steps {
                sh 'docker system prune -a -f --filter "until=24h"'
            }
        }
    }
}
```

### Database Connection Issues in Tests

**Problem:** Tests fail with "connection refused" to database.

**Root Cause:** Database container started in `beforeTest` hook may not be accessible from build container due to Docker networking.

**Solution:** Use container IP instead of localhost:

```groovy
pythonPipeline {
    hooks {
        beforeTest {
            testContainerId = sh(
                script: 'docker run -d --name postgres-test postgres:15',
                returnStdout: true
            ).trim()

            // Get container IP
            def containerIp = sh(
                script: """
                    docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' ${testContainerId}
                """,
                returnStdout: true
            ).trim()

            config.databaseUrl = "postgresql://postgres:pass@${containerIp}:5432/testdb"
        }
    }
}
```

### PyPI Index URL Issues

**Problem:** "No matching distribution found" errors when installing dependencies.

**Solution:** Verify PyPI index configuration:

```groovy
pythonPipeline {
    pypiIndexUrl = 'https://artifactory.company.com/pypi-remote/simple'
    pypiTrustedHost = 'artifactory.company.com'
}
```

**Debug UV Index:**

Add debug output:

```groovy
pythonPipeline {
    hooks {
        afterBuild {
            sh '''
                export UV_INSTALL_DIR="/tmp/uv-${USER:-jenkins}"
                export PATH="${UV_INSTALL_DIR}/bin:$PATH"
                echo "UV_INDEX_URL: $UV_INDEX_URL"
                uv pip list
            '''
        }
    }
}
```

## Advanced Usage

### Custom Docker Images for Builds

For complex build environments, create a custom Dockerfile:

```dockerfile
# docker/build.Dockerfile
FROM python:3.11-slim

# Install system dependencies
RUN apt-get update && apt-get install -y \
    build-essential \
    libpq-dev \
    git \
    && rm -rf /var/lib/apt/lists/*

# Pre-install UV
ARG PIP_INDEX_URL=https://pypi.org/simple
RUN pip install --index-url ${PIP_INDEX_URL} uv==0.5.8

# Install additional tools
RUN apt-get update && apt-get install -y \
    postgresql-client \
    redis-tools \
    && rm -rf /var/lib/apt/lists/*
```

Use in pipeline:

```groovy
pythonPipeline {
    buildDockerfile = 'docker/build.Dockerfile'
}
```

### Air-Gapped Environment Configuration

Complete configuration for fully air-gapped environments:

```groovy
@Library('jenkins-pipeline-library') _

pythonPipeline {
    // Custom base image with pre-installed tools
    buildDockerfile = 'docker/airgap-build.Dockerfile'

    // Internal package repositories
    pypiIndexUrl = 'https://pypi.internal.company.com/simple'
    pypiTrustedHost = 'pypi.internal.company.com'
    packageRepositoryUrl = 'https://pypi.internal.company.com/local'
    packageRepositoryCredentialsId = 'internal-pypi-creds'

    // Internal Docker registry
    dockerRegistry = 'harbor.internal.company.com/production'
    dockerBaseRegistry = 'harbor.internal.company.com/base-images'
    dockerCredentialsId = 'harbor-creds'

    // Publish artifacts
    publishWheel = true
    publishImage = true
}
```

### Multi-Version Testing

Test against multiple Python versions:

```groovy
@Library('jenkins-pipeline-library') _

def pythonVersions = ['3.9-slim', '3.10-slim', '3.11-slim', '3.12-slim']

pipeline {
    stages {
        stage('Test Matrix') {
            matrix {
                axes {
                    axis {
                        name 'PYTHON_VERSION'
                        values '3.9-slim', '3.10-slim', '3.11-slim', '3.12-slim'
                    }
                }
                stages {
                    stage('Test') {
                        steps {
                            script {
                                pythonPipeline {
                                    buildPythonImageTag = env.PYTHON_VERSION
                                    buildWheel = false
                                    publishWheel = false
                                    publishImage = false
                                }
                            }
                        }
                    }
                }
            }
        }

        stage('Build and Publish') {
            steps {
                script {
                    pythonPipeline {
                        buildPythonImageTag = '3.11-slim'
                        publishWheel = true
                        publishImage = true
                    }
                }
            }
        }
    }
}
```

### Parallel Test Execution

Execute different test suites in parallel:

```groovy
@Library('jenkins-pipeline-library') _

pythonPipeline {
    // Disable default test stage
    runTests = false

    hooks {
        afterBuild {
            parallel(
                'Unit Tests': {
                    sh '''
                        export UV_INSTALL_DIR="/tmp/uv-${USER:-jenkins}"
                        export PATH="${UV_INSTALL_DIR}/bin:$PATH"
                        uv run pytest tests/unit/ -v --junitxml=junit-unit.xml
                    '''
                },
                'Integration Tests': {
                    sh '''
                        export UV_INSTALL_DIR="/tmp/uv-${USER:-jenkins}"
                        export PATH="${UV_INSTALL_DIR}/bin:$PATH"
                        uv run pytest tests/integration/ -v --junitxml=junit-integration.xml
                    '''
                },
                'E2E Tests': {
                    sh '''
                        export UV_INSTALL_DIR="/tmp/uv-${USER:-jenkins}"
                        export PATH="${UV_INSTALL_DIR}/bin:$PATH"
                        uv run pytest tests/e2e/ -v --junitxml=junit-e2e.xml
                    '''
                }
            )

            // Collect all test results
            junit testResults: 'junit-*.xml', allowEmptyResults: false
        }
    }
}
```

## Migration Guide

### From pip-based Pipelines

**Before (legacy pip pipeline):**

```groovy
pipeline {
    agent any
    stages {
        stage('Setup') {
            steps {
                sh 'python3 -m venv venv'
                sh '. venv/bin/activate && pip install -e .[dev]'
            }
        }
        stage('Test') {
            steps {
                sh '. venv/bin/activate && pytest'
            }
        }
        stage('Build') {
            steps {
                sh '. venv/bin/activate && python -m build'
            }
        }
    }
}
```

**After (UV Python Strategy):**

```groovy
@Library('jenkins-pipeline-library') _

pythonPipeline {
    // All handled automatically!
    // Optional: force pip if you're not ready for UV
    packageManager = 'pip'
}
```

**Migration Steps:**

1. Add `pyproject.toml` if you only have `setup.py`:
   ```bash
   # Generate from setup.py
   pip install setuptools-py2cfg
   setuptools-py2cfg setup.py
   ```

2. Test the pipeline with pip first:
   ```groovy
   pythonPipeline {
       packageManager = 'pip'
   }
   ```

3. Migrate to UV:
   ```bash
   # Convert to UV locally
   uv init --from-pip requirements.txt
   git add uv.lock pyproject.toml
   git commit -m "Migrate to UV"
   ```

4. Remove `packageManager` config (auto-detect will use UV):
   ```groovy
   pythonPipeline {
       // Will auto-detect UV from uv.lock
   }
   ```

### From Poetry-based Pipelines

**Before:**

```groovy
pipeline {
    agent any
    stages {
        stage('Setup') {
            steps {
                sh 'poetry install'
            }
        }
        stage('Test') {
            steps {
                sh 'poetry run pytest'
            }
        }
        stage('Build') {
            steps {
                sh 'poetry build'
            }
        }
    }
}
```

**After:**

```groovy
@Library('jenkins-pipeline-library') _

pythonPipeline {
    // Auto-detects Poetry from poetry.lock
}
```

**Migration to UV (optional):**

```bash
# Install UV locally
pip install uv

# Convert Poetry project to UV
uv init --from-poetry

# Test locally
uv sync
uv run pytest

# Commit changes
git add uv.lock pyproject.toml
git commit -m "Migrate from Poetry to UV"
```

### From Freestyle Jenkins Jobs

**Before:** Click-based configuration in Jenkins UI

**After:**

1. Create `Jenkinsfile` in repository root:

```groovy
@Library('jenkins-pipeline-library') _

pythonPipeline {
    testCommand = 'pytest'
    lintCommand = 'ruff check .'
}
```

2. Update Jenkins job to use Pipeline from SCM:
   - Job Type: Pipeline
   - Definition: Pipeline script from SCM
   - SCM: Git
   - Script Path: `Jenkinsfile`

3. Configure credentials in Jenkins:
   - Add PyPI/Artifactory credentials
   - Add Docker registry credentials

4. Update Jenkinsfile with credential IDs:

```groovy
@Library('jenkins-pipeline-library') _

pythonPipeline {
    publishWheel = true
    packageRepositoryCredentialsId = 'your-creds-id'

    publishImage = true
    dockerCredentialsId = 'docker-creds-id'
}
```

**Migration Checklist:**

- [ ] Create `pyproject.toml` with project metadata
- [ ] Add `Jenkinsfile` to repository
- [ ] Configure Jenkins credentials
- [ ] Update job to Pipeline type
- [ ] Test pipeline on feature branch
- [ ] Migrate main branch
- [ ] Delete old freestyle job

---

## Summary

The UVPythonPipelineStrategy provides a modern, flexible, and powerful solution for Python CI/CD in Jenkins. With intelligent auto-detection, comprehensive testing, security scanning, and multi-artifact publishing, it streamlines Python project builds while maintaining flexibility for complex workflows.

**Key Benefits:**

- ✅ Zero-configuration for simple projects
- ✅ Intelligent package manager detection
- ✅ PEP 440-compliant versioning
- ✅ Comprehensive security scanning
- ✅ Multi-artifact publishing (wheels + Docker)
- ✅ Flexible hook system for customization
- ✅ Air-gapped environment support

For questions or issues, consult the [troubleshooting section](#troubleshooting) or refer to example projects in the `examples/` directory.
