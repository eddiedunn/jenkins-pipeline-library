# Docker Build Pipeline Strategy

## Overview

The **DockerBuildStrategy** is a specialized Jenkins pipeline strategy for building custom Docker base images without application code. This strategy is designed for creating foundation images, sidecar containers, and build tool images that can be reused across multiple projects.

### What This Strategy Does

- **Automated Version Detection**: Intelligently detects version from git tags, IMAGE_VERSION environment variable, or generates from git SHA
- **Multi-Tag Support**: Push images with multiple tags (version, latest, custom tags)
- **Build Args Integration**: Automatically passes version, build metadata, and registry URLs as build args
- **Registry Management**: Supports private registries with authentication
- **Metadata Publishing**: Creates comprehensive image metadata (image-info.json) for tracking and auditing

### When to Use This Strategy

Use this strategy when you need to build Docker images that:

- Are **base images** without application-specific code (custom Python/Node/Java base images)
- Serve as **sidecar containers** (nginx, postgres, redis with custom configuration)
- Provide **build tools** (gradle with pre-installed plugins, maven with settings)
- Are **testing utilities** (selenium, cypress, browser testing images)

**Key characteristic**: The repository contains a `Dockerfile` but **NO** application build files like:
- `build.gradle` or `build.gradle.kts` (Gradle projects)
- `pyproject.toml` (Python projects)
- `package.json` (Node.js projects)
- `pom.xml` (Maven projects)

### Auto-Detection Logic

The strategy uses the following detection criteria:

1. **Must Have**: `Dockerfile` exists in repository root
2. **Must NOT Have**: Any application build files (`build.gradle`, `pyproject.toml`, `package.json`, `pom.xml`)

If application build files exist, use the appropriate application strategy instead (UVPythonPipelineStrategy, etc.).

## Quick Start

### Minimal Jenkinsfile Example

```groovy
@Library('jenkins-pipeline-library') _

pipelineLibrary {
    projectType = 'docker-build'
    dockerImageName = 'python-custom-base'
    publishImage = true
}
```

This minimal configuration will:
- Auto-detect version from git tags or generate from git SHA
- Build Docker image with detected version tag
- Push image to Docker Hub (docker.io)
- Generate and archive image metadata

### Common Configuration Patterns

#### Build and Push to Private Registry

```groovy
@Library('jenkins-pipeline-library') _

pipelineLibrary {
    projectType = 'docker-build'
    dockerImageName = 'myorg/python-odbc'
    dockerRegistry = 'registry.company.com'
    dockerCredentialsId = 'harbor-credentials'
    publishImage = true
}
```

#### Multi-Tag Image Publishing

```groovy
@Library('jenkins-pipeline-library') _

pipelineLibrary {
    projectType = 'docker-build'
    dockerImageName = 'node-chromium'
    dockerTags = ['latest', 'stable', 'v18']
    publishImage = true
}
```

#### Use Git Tag for Version

```groovy
// Tag your commit: git tag v1.2.3 && git push --tags
@Library('jenkins-pipeline-library') _

pipelineLibrary {
    projectType = 'docker-build'
    dockerImageName = 'gradle-android'
    publishImage = true
    // Version will be auto-detected from git tag: v1.2.3
}
```

#### Build Without Publishing (Testing)

```groovy
@Library('jenkins-pipeline-library') _

pipelineLibrary {
    projectType = 'docker-build'
    dockerImageName = 'nginx-sidecar'
    publishImage = false  // Image built locally only
}
```

### Default Behavior

Without any configuration beyond `projectType = 'docker-build'`, the strategy will:

1. ✅ Auto-detect version from git tags or generate from git SHA + build number
2. ✅ Derive image name from repository name or job name
3. ✅ Build Docker image using `Dockerfile` in repository root
4. ✅ Tag image with detected/generated version
5. ✅ Generate and archive metadata (version-info.json, build-metrics.json, image-info.json)
6. ❌ NOT push to registry (requires explicit `publishImage = true`)

## Configuration Reference

### Image Naming

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `dockerImageName` | String | auto-derived | Docker image name without registry. If not set, derived from git repository name or Jenkins job name |
| `dockerRegistry` | String | `'docker.io'` | Docker registry URL. Can be overridden by `DOCKER_REGISTRY` env var |
| `dockerTags` | List/String | `[]` | Additional tags to push. Version tag is always included automatically |

**Auto-Derived Image Name Logic:**

1. Extract repository name from `git config --get remote.origin.url`
2. Sanitize for Docker compliance (lowercase, replace invalid chars with `-`)
3. Fallback to Jenkins job name if git remote unavailable

**Examples:**

```groovy
// Explicit image name
pipelineLibrary {
    projectType = 'docker-build'
    dockerImageName = 'myorg/custom-python'
}

// Auto-derived from repo: https://github.com/myorg/python-base.git → python-base
pipelineLibrary {
    projectType = 'docker-build'
    // dockerImageName not set, will use "python-base"
}

// Multiple tags
pipelineLibrary {
    projectType = 'docker-build'
    dockerImageName = 'node-base'
    dockerTags = ['latest', 'lts', 'v18.20']
    // Results in tags: v1.2.3, latest, lts, v18.20
}
```

### Registry Configuration

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `dockerRegistry` | String | `'docker.io'` | Registry URL where images will be pushed. Defaults to `$DOCKER_REGISTRY` env var or `docker.io` |
| `dockerBaseRegistry` | String | `'docker.io'` | Registry for pulling base images in Dockerfile. Passed as `DOCKER_REGISTRY` build arg |
| `dockerCredentialsId` | String | `null` | Jenkins credentials ID for registry authentication. Required for private registries |

**Examples:**

```groovy
// Push to Docker Hub
pipelineLibrary {
    projectType = 'docker-build'
    dockerImageName = 'myuser/myimage'
    dockerRegistry = 'docker.io'
    dockerCredentialsId = 'dockerhub-token'
    publishImage = true
}

// Push to private Harbor registry
pipelineLibrary {
    projectType = 'docker-build'
    dockerImageName = 'team/custom-base'
    dockerRegistry = 'harbor.company.com'
    dockerCredentialsId = 'harbor-robot-account'
    publishImage = true
}

// Air-gapped environment with internal registry for base images
pipelineLibrary {
    projectType = 'docker-build'
    dockerImageName = 'python-odbc'
    dockerRegistry = 'registry.internal.company.com/production'
    dockerBaseRegistry = 'registry.internal.company.com/base-images'
    dockerCredentialsId = 'internal-registry-creds'
    publishImage = true
}
```

### Build Configuration

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `dockerfile` | String | `'Dockerfile'` | Path to Dockerfile relative to repository root |
| `dockerContext` | String | `'.'` | Build context directory for Docker build |
| `dockerBuildArgs` | Map | `[:]` | Custom build arguments to pass to Docker build. Standard args (VERSION, GIT_SHA, etc.) are added automatically |
| `dockerNoCache` | Boolean | `false` | Force rebuild without using cache (`docker build --no-cache`) |

**Examples:**

```groovy
// Use custom Dockerfile location
pipelineLibrary {
    projectType = 'docker-build'
    dockerfile = 'docker/base/Dockerfile'
    dockerContext = 'docker/base'
}

// Custom build args
pipelineLibrary {
    projectType = 'docker-build'
    dockerBuildArgs = [
        PYTHON_VERSION: '3.11',
        DEBIAN_VERSION: 'bookworm',
        INSTALL_DEV_TOOLS: 'true'
    ]
    // Standard args (VERSION, BUILD_NUMBER, GIT_SHA, DOCKER_REGISTRY) are added automatically
}

// Force clean build (no cache)
pipelineLibrary {
    projectType = 'docker-build'
    dockerNoCache = true
}
```

### Publishing Configuration

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `publishImage` | Boolean | `false` | Enable/disable pushing image to registry. Must be explicitly set to `true` |
| `publishMetadata` | Boolean | `true` | Enable/disable publishing image-info.json metadata artifact |

**Examples:**

```groovy
// Build and publish
pipelineLibrary {
    projectType = 'docker-build'
    publishImage = true  // Push to registry
}

// Build only (local testing)
pipelineLibrary {
    projectType = 'docker-build'
    publishImage = false  // Default: image stays on build node
}

// Disable metadata publishing
pipelineLibrary {
    projectType = 'docker-build'
    publishImage = true
    publishMetadata = false
}
```

### Package Repository Configuration

| Parameter | Type | Default | Description |
|-----------|------|---------|-------------|
| `packageRepositoryUrl` | String | `null` | Package repository URL. Passed as `PACKAGE_REPO_URL` build arg |
| `pypiIndexUrl` | String | `null` | PyPI index URL for Python base images. Passed as `PIP_INDEX_URL` build arg |
| `npmRegistry` | String | `null` | NPM registry URL for Node base images. Passed as `NPM_REGISTRY` build arg |

These parameters are useful when building base images that need to install packages from internal repositories.

**Examples:**

```groovy
// Python base image with internal PyPI
pipelineLibrary {
    projectType = 'docker-build'
    dockerImageName = 'python-internal'
    pypiIndexUrl = 'https://pypi.company.com/simple'
}

// Node base image with internal NPM registry
pipelineLibrary {
    projectType = 'docker-build'
    dockerImageName = 'node-internal'
    npmRegistry = 'https://npm.company.com'
}
```

## Version Detection

The strategy implements intelligent version detection with a clear priority order.

### Version Detection Priority

The version is determined using the following priority:

1. **IMAGE_VERSION environment variable** (highest priority)
2. **Git tag on current commit** (semantic versioning)
3. **Git SHA + build number** (fallback)

### 1. IMAGE_VERSION Environment Variable

Set explicitly for complete control:

```groovy
// Option 1: Set in pipeline
environment {
    IMAGE_VERSION = '2.1.0'
}

pipelineLibrary {
    projectType = 'docker-build'
}

// Option 2: Set in Jenkins job parameters
parameters {
    string(name: 'IMAGE_VERSION', defaultValue: '1.0.0', description: 'Image version')
}

pipelineLibrary {
    projectType = 'docker-build'
    // Uses params.IMAGE_VERSION
}
```

**Use case**: Manual version control, hotfixes, special releases

### 2. Git Tags for Semantic Versioning

The preferred approach for versioned releases:

```bash
# On your development machine
git tag v1.2.3
git push origin v1.2.3

# Or annotated tag with message
git tag -a v1.2.3 -m "Release version 1.2.3"
git push origin v1.2.3
```

```groovy
pipelineLibrary {
    projectType = 'docker-build'
    publishImage = true
    // Version auto-detected from git tag: v1.2.3
}
```

**Version extraction**: The strategy uses `git describe --tags --exact-match` to find tags on the current commit.

**Tag format**: Any format is accepted (`v1.2.3`, `1.2.3`, `release-2.0`, etc.)

**Use case**: Production releases, semantic versioning, changelog-driven development

### 3. Git SHA + Build Number (Fallback)

When no explicit version or git tag is found:

```
Format: {shortGitSha}-{buildNumber}
Example: a1b2c3d-456
```

This ensures every build has a unique, traceable version.

**Use case**: Development builds, feature branches, CI testing

### Version Metadata

All version information is captured in `build/version-info.json`:

```json
{
  "imageName": "python-custom-base",
  "version": "v1.2.3",
  "versionSource": "git tag",
  "gitSha": "a1b2c3d",
  "buildNumber": "456",
  "timestamp": "2024-01-15T10:30:00Z"
}
```

This file is automatically archived as a Jenkins artifact.

### How to Use Git Tags for Versioning

**Workflow for Semantic Versioning:**

```bash
# 1. Develop and test locally
git checkout -b feature/add-chrome
# ... make changes ...
git commit -m "Add Chromium to base image"

# 2. Push to test in CI (uses SHA-based version)
git push origin feature/add-chrome

# 3. When ready to release, tag on main/master
git checkout main
git merge feature/add-chrome
git tag v1.3.0
git push origin main --tags

# 4. Jenkins builds with version v1.3.0
```

**Tag Naming Conventions:**

- **Semantic**: `v1.2.3`, `1.2.3` (recommended for releases)
- **Descriptive**: `stable`, `latest`, `prod-ready`
- **Date-based**: `2024-01-15`, `2024.Q1`

### Fallback Behavior

If version detection fails entirely (git not available, no tags, no env var), the build will fail with a clear error message. This is intentional to prevent publishing unversioned images.

## Build Args

The strategy automatically passes standard build arguments to Docker builds, and you can add custom arguments as needed.

### Standard Build Args (Automatic)

These arguments are **automatically** passed to every Docker build:

| Build Arg | Value | Description |
|-----------|-------|-------------|
| `VERSION` | Detected version | Full version string (e.g., `v1.2.3` or `a1b2c3d-456`) |
| `BUILD_NUMBER` | Jenkins build number | Jenkins `BUILD_NUMBER` environment variable |
| `GIT_SHA` | Short git commit SHA | First 7 characters of current commit SHA |
| `DOCKER_REGISTRY` | Base registry URL | Registry for pulling base images (from `dockerBaseRegistry` or defaults to `docker.io`) |

**Example Dockerfile usage:**

```dockerfile
ARG DOCKER_REGISTRY=docker.io
FROM ${DOCKER_REGISTRY}/python:3.11-slim

ARG VERSION
ARG BUILD_NUMBER
ARG GIT_SHA

LABEL version="${VERSION}" \
      build.number="${BUILD_NUMBER}" \
      git.sha="${GIT_SHA}"

# Use VERSION in your build
RUN echo "Building version ${VERSION}" > /etc/image-version
```

### Package Repository Build Args (Conditional)

These arguments are passed **only if** configured in the pipeline:

| Build Arg | Config Parameter | Description |
|-----------|------------------|-------------|
| `PACKAGE_REPO_URL` | `packageRepositoryUrl` | Generic package repository URL |
| `PIP_INDEX_URL` | `pypiIndexUrl` | PyPI index URL for pip installations |
| `NPM_REGISTRY` | `npmRegistry` | NPM registry URL for npm installations |

**Example: Python base image with internal PyPI**

```groovy
pipelineLibrary {
    projectType = 'docker-build'
    dockerImageName = 'python-internal'
    pypiIndexUrl = 'https://pypi.company.com/simple'
}
```

```dockerfile
ARG PIP_INDEX_URL=https://pypi.org/simple
FROM python:3.11-slim

# Install packages from internal PyPI
RUN pip install --index-url ${PIP_INDEX_URL} \
    requests==2.31.0 \
    pandas==2.1.0
```

**Example: Node base image with internal NPM**

```groovy
pipelineLibrary {
    projectType = 'docker-build'
    dockerImageName = 'node-internal'
    npmRegistry = 'https://npm.company.com'
}
```

```dockerfile
ARG NPM_REGISTRY=https://registry.npmjs.org
FROM node:18-slim

# Configure npm registry
RUN npm config set registry ${NPM_REGISTRY}

# Install global packages
RUN npm install -g typescript@5.0.0 ts-node@10.9.0
```

### Custom Build Args

Add your own build arguments via `dockerBuildArgs`:

```groovy
pipelineLibrary {
    projectType = 'docker-build'
    dockerBuildArgs = [
        PYTHON_VERSION: '3.11',
        INSTALL_ODBC: 'true',
        DEBIAN_FRONTEND: 'noninteractive'
    ]
}
```

```dockerfile
ARG PYTHON_VERSION=3.11
ARG INSTALL_ODBC=false

FROM python:${PYTHON_VERSION}-slim

ARG DEBIAN_FRONTEND=noninteractive

# Conditional ODBC installation
RUN if [ "$INSTALL_ODBC" = "true" ]; then \
        apt-get update && \
        apt-get install -y unixodbc-dev odbcinst1debian2 libpq-dev && \
        rm -rf /var/lib/apt/lists/*; \
    fi
```

### Complete Build Args Example

```groovy
pipelineLibrary {
    projectType = 'docker-build'
    dockerImageName = 'python-ml-base'
    dockerRegistry = 'harbor.company.com'
    dockerBaseRegistry = 'harbor.company.com/base-images'
    pypiIndexUrl = 'https://pypi.company.com/simple'
    dockerBuildArgs = [
        PYTHON_VERSION: '3.11',
        CUDA_VERSION: '12.2',
        INSTALL_JUPYTER: 'true'
    ]
}
```

```dockerfile
ARG DOCKER_REGISTRY=docker.io
ARG PYTHON_VERSION=3.11
ARG CUDA_VERSION=12.2

FROM ${DOCKER_REGISTRY}/nvidia/cuda:${CUDA_VERSION}-base-ubuntu22.04

# Standard build args (automatically passed)
ARG VERSION
ARG BUILD_NUMBER
ARG GIT_SHA
ARG PIP_INDEX_URL=https://pypi.org/simple

# Custom build args
ARG INSTALL_JUPYTER=false

LABEL version="${VERSION}" \
      build.number="${BUILD_NUMBER}" \
      git.sha="${GIT_SHA}" \
      cuda.version="${CUDA_VERSION}"

# Install Python
RUN apt-get update && \
    apt-get install -y python${PYTHON_VERSION} python3-pip && \
    rm -rf /var/lib/apt/lists/*

# Install ML packages from internal PyPI
RUN pip install --index-url ${PIP_INDEX_URL} \
    numpy==1.24.0 \
    pandas==2.1.0 \
    scikit-learn==1.3.0

# Conditional Jupyter installation
RUN if [ "$INSTALL_JUPYTER" = "true" ]; then \
        pip install --index-url ${PIP_INDEX_URL} jupyter==1.0.0; \
    fi
```

## Publishing

The strategy supports publishing Docker images to registries with multi-tag support and comprehensive metadata tracking.

### Registry Authentication

For private registries, configure authentication using Jenkins credentials:

```groovy
pipelineLibrary {
    projectType = 'docker-build'
    dockerImageName = 'myorg/custom-base'
    dockerRegistry = 'harbor.company.com'
    dockerCredentialsId = 'harbor-robot-account'
    publishImage = true
}
```

**Credential Types Supported:**

- Username/Password credentials
- Secret text (for tokens)
- Jenkins credential files

The strategy automatically:
1. Logs in to the registry before pushing
2. Pushes all configured tags
3. Logs out after completion (for security)

### Multi-Tag Pushing

Images are always tagged with the detected/generated version, plus any additional tags you specify:

```groovy
pipelineLibrary {
    projectType = 'docker-build'
    dockerImageName = 'python-base'
    dockerTags = ['latest', 'stable', 'v3.11']
    publishImage = true
}

// If version is detected as "1.2.3", results in:
// - registry.company.com/python-base:1.2.3  (version tag, always included)
// - registry.company.com/python-base:latest
// - registry.company.com/python-base:stable
// - registry.company.com/python-base:v3.11
```

**Tag Priority:**

The version tag is always first in the list, ensuring it's the primary reference.

### Publishing Process

When `publishImage = true`, the strategy:

1. **Authenticates** to the registry using provided credentials
2. **Pushes** the image with all tags sequentially
3. **Verifies** each push operation
4. **Logs out** from the registry
5. **Reports** success/failure for each tag

**Console Output Example:**

```
Pushing image to registry: harbor.company.com/myorg/python-base
Logging in to harbor.company.com
Successfully logged in to harbor.company.com
Pushing tag: 1.2.3
Pushing tag: latest
Pushing tag: stable
Successfully pushed harbor.company.com/myorg/python-base with tags: 1.2.3, latest, stable
```

### Metadata (image-info.json)

The strategy creates a comprehensive metadata file with image details:

```json
{
  "image": {
    "name": "python-odbc",
    "version": "v1.2.3",
    "tags": ["v1.2.3", "latest", "stable"],
    "registry": "harbor.company.com"
  },
  "build": {
    "timestamp": "2024-01-15T10:30:00Z",
    "jenkinsUrl": "https://jenkins.company.com/job/python-odbc/123/",
    "jobName": "python-odbc",
    "buildNumber": "123"
  },
  "git": {
    "commit": "a1b2c3d4e5f6g7h8i9j0",
    "shortCommit": "a1b2c3d",
    "branch": "main",
    "url": "https://github.com/myorg/python-odbc.git"
  }
}
```

This file is archived as a Jenkins artifact and can be used for:
- Tracking image provenance
- Auditing builds
- Automated deployment pipelines
- Image lifecycle management

### Metadata Artifacts

The strategy creates and archives these artifacts:

| Artifact | Description | When Created |
|----------|-------------|--------------|
| `build/version-info.json` | Version detection details | Always |
| `build/build-metrics.json` | Stage duration metrics | Always |
| `image-info.json` | Complete image metadata | When `publishMetadata = true` (default) |

**Example build-metrics.json:**

```json
{
  "totalDuration": 125.3,
  "stages": {
    "Build Docker Image": 98.7,
    "Push to Registry": 24.1,
    "Publish Metadata": 2.5
  },
  "timestamp": "2024-01-15T10:30:00Z"
}
```

## Examples

### Python Base Image with ODBC Drivers

**Use Case**: Create a Python base image with ODBC drivers pre-installed for database connectivity.

**Jenkinsfile:**

```groovy
@Library('jenkins-pipeline-library') _

pipelineLibrary {
    projectType = 'docker-build'
    dockerImageName = 'python-odbc'
    dockerRegistry = 'harbor.company.com'
    dockerCredentialsId = 'harbor-creds'
    dockerTags = ['latest']
    publishImage = true
    pypiIndexUrl = 'https://pypi.company.com/simple'
}
```

**Dockerfile:**

```dockerfile
ARG DOCKER_REGISTRY=docker.io
FROM ${DOCKER_REGISTRY}/python:3.11-slim

ARG VERSION
ARG BUILD_NUMBER
ARG GIT_SHA
ARG PIP_INDEX_URL=https://pypi.org/simple

LABEL version="${VERSION}" \
      build.number="${BUILD_NUMBER}" \
      git.sha="${GIT_SHA}" \
      description="Python 3.11 with ODBC drivers"

# Install ODBC drivers
RUN apt-get update && \
    apt-get install -y --no-install-recommends \
        unixodbc-dev \
        odbcinst1debian2 \
        libpq-dev \
        curl \
        gnupg && \
    # Install Microsoft ODBC Driver
    curl https://packages.microsoft.com/keys/microsoft.asc | apt-key add - && \
    curl https://packages.microsoft.com/config/debian/11/prod.list > /etc/apt/sources.list.d/mssql-release.list && \
    apt-get update && \
    ACCEPT_EULA=Y apt-get install -y msodbcsql18 && \
    # Cleanup
    rm -rf /var/lib/apt/lists/*

# Install Python ODBC packages
RUN pip install --index-url ${PIP_INDEX_URL} --no-cache-dir \
    pyodbc==5.0.1 \
    psycopg2-binary==2.9.9

# Verify installation
RUN python -c "import pyodbc; print('pyodbc version:', pyodbc.version)"

CMD ["python3"]
```

**Usage in application projects:**

```dockerfile
# In your application's Dockerfile
FROM harbor.company.com/python-odbc:latest

COPY requirements.txt .
RUN pip install -r requirements.txt

COPY . .
CMD ["python", "app.py"]
```

### Node Image with Chromium

**Use Case**: Node.js base image with Chromium pre-installed for headless browser testing.

**Jenkinsfile:**

```groovy
@Library('jenkins-pipeline-library') _

pipelineLibrary {
    projectType = 'docker-build'
    dockerImageName = 'node-chromium'
    dockerTags = ['latest', 'lts', 'v18']
    publishImage = true
    npmRegistry = 'https://npm.company.com'
    dockerBuildArgs = [
        NODE_VERSION: '18',
        INSTALL_PLAYWRIGHT: 'true'
    ]
}
```

**Dockerfile:**

```dockerfile
ARG DOCKER_REGISTRY=docker.io
ARG NODE_VERSION=18

FROM ${DOCKER_REGISTRY}/node:${NODE_VERSION}-slim

ARG VERSION
ARG BUILD_NUMBER
ARG GIT_SHA
ARG NPM_REGISTRY=https://registry.npmjs.org
ARG INSTALL_PLAYWRIGHT=false

LABEL version="${VERSION}" \
      build.number="${BUILD_NUMBER}" \
      git.sha="${GIT_SHA}" \
      description="Node.js ${NODE_VERSION} with Chromium"

# Install Chromium and dependencies
RUN apt-get update && \
    apt-get install -y --no-install-recommends \
        chromium \
        chromium-driver \
        fonts-liberation \
        libasound2 \
        libatk-bridge2.0-0 \
        libatk1.0-0 \
        libatspi2.0-0 \
        libcups2 \
        libdbus-1-3 \
        libdrm2 \
        libgbm1 \
        libgtk-3-0 \
        libnspr4 \
        libnss3 \
        libwayland-client0 \
        libxcomposite1 \
        libxdamage1 \
        libxfixes3 \
        libxkbcommon0 \
        libxrandr2 \
        xdg-utils && \
    rm -rf /var/lib/apt/lists/*

# Configure npm registry
RUN npm config set registry ${NPM_REGISTRY}

# Install global packages
RUN npm install -g \
    typescript@5.3.3 \
    ts-node@10.9.2

# Conditionally install Playwright
RUN if [ "$INSTALL_PLAYWRIGHT" = "true" ]; then \
        npm install -g playwright@1.40.1 && \
        npx playwright install chromium; \
    fi

# Set Chromium path for Puppeteer/Playwright
ENV CHROME_BIN=/usr/bin/chromium
ENV PUPPETEER_SKIP_CHROMIUM_DOWNLOAD=true
ENV PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1

CMD ["node"]
```

### Gradle Image with Plugins Pre-installed

**Use Case**: Gradle base image with commonly used plugins pre-downloaded for faster builds.

**Jenkinsfile:**

```groovy
@Library('jenkins-pipeline-library') _

pipelineLibrary {
    projectType = 'docker-build'
    dockerImageName = 'gradle-android'
    dockerTags = ['latest', 'v8.5']
    publishImage = true
    dockerBuildArgs = [
        GRADLE_VERSION: '8.5',
        ANDROID_SDK_VERSION: '33'
    ]
}
```

**Dockerfile:**

```dockerfile
ARG DOCKER_REGISTRY=docker.io
ARG GRADLE_VERSION=8.5

FROM ${DOCKER_REGISTRY}/gradle:${GRADLE_VERSION}-jdk17

ARG VERSION
ARG BUILD_NUMBER
ARG GIT_SHA
ARG ANDROID_SDK_VERSION=33

LABEL version="${VERSION}" \
      build.number="${BUILD_NUMBER}" \
      git.sha="${GIT_SHA}" \
      gradle.version="${GRADLE_VERSION}" \
      android.sdk="${ANDROID_SDK_VERSION}"

# Install Android SDK
RUN apt-get update && \
    apt-get install -y --no-install-recommends \
        wget \
        unzip && \
    rm -rf /var/lib/apt/lists/*

# Download Android SDK Command Line Tools
ENV ANDROID_SDK_ROOT=/opt/android-sdk
RUN mkdir -p ${ANDROID_SDK_ROOT}/cmdline-tools && \
    wget -q https://dl.google.com/android/repository/commandlinetools-linux-9477386_latest.zip -O /tmp/cmdline-tools.zip && \
    unzip -q /tmp/cmdline-tools.zip -d ${ANDROID_SDK_ROOT}/cmdline-tools && \
    mv ${ANDROID_SDK_ROOT}/cmdline-tools/cmdline-tools ${ANDROID_SDK_ROOT}/cmdline-tools/latest && \
    rm /tmp/cmdline-tools.zip

# Accept licenses and install Android SDK components
RUN yes | ${ANDROID_SDK_ROOT}/cmdline-tools/latest/bin/sdkmanager --licenses && \
    ${ANDROID_SDK_ROOT}/cmdline-tools/latest/bin/sdkmanager \
        "platforms;android-${ANDROID_SDK_VERSION}" \
        "build-tools;33.0.2" \
        "platform-tools"

# Pre-download common Gradle plugins
WORKDIR /tmp/gradle-cache
COPY gradle-cache-init.gradle .
RUN gradle --init-script gradle-cache-init.gradle tasks && \
    rm -rf /tmp/gradle-cache

WORKDIR /workspace

ENV PATH="${ANDROID_SDK_ROOT}/cmdline-tools/latest/bin:${ANDROID_SDK_ROOT}/platform-tools:${PATH}"

CMD ["gradle"]
```

**gradle-cache-init.gradle:**

```groovy
// Pre-download common plugins
initscript {
    repositories {
        mavenCentral()
        google()
        gradlePluginPortal()
    }
}

// Force download of common plugins
allprojects {
    buildscript {
        repositories {
            mavenCentral()
            google()
            gradlePluginPortal()
        }
        dependencies {
            classpath 'com.android.tools.build:gradle:8.2.0'
            classpath 'org.jetbrains.kotlin:kotlin-gradle-plugin:1.9.20'
        }
    }
}
```

### Nginx Sidecar with Custom Config

**Use Case**: Nginx reverse proxy sidecar with company-specific SSL configuration.

**Jenkinsfile:**

```groovy
@Library('jenkins-pipeline-library') _

pipelineLibrary {
    projectType = 'docker-build'
    dockerImageName = 'nginx-sidecar'
    dockerRegistry = 'harbor.company.com'
    dockerCredentialsId = 'harbor-creds'
    dockerTags = ['latest', 'stable']
    publishImage = true
}
```

**Dockerfile:**

```dockerfile
ARG DOCKER_REGISTRY=docker.io
FROM ${DOCKER_REGISTRY}/nginx:1.25-alpine

ARG VERSION
ARG BUILD_NUMBER
ARG GIT_SHA

LABEL version="${VERSION}" \
      build.number="${BUILD_NUMBER}" \
      git.sha="${GIT_SHA}" \
      description="Nginx sidecar with custom SSL config"

# Copy custom configuration
COPY nginx.conf /etc/nginx/nginx.conf
COPY conf.d/ /etc/nginx/conf.d/

# Copy SSL certificates (from secure location)
COPY certs/ /etc/nginx/certs/

# Create necessary directories
RUN mkdir -p /var/cache/nginx/client_temp \
             /var/cache/nginx/proxy_temp \
             /var/cache/nginx/fastcgi_temp \
             /var/cache/nginx/uwsgi_temp \
             /var/cache/nginx/scgi_temp && \
    chmod -R 755 /var/cache/nginx

# Validate configuration
RUN nginx -t

# Health check
HEALTHCHECK --interval=30s --timeout=3s --start-period=5s --retries=3 \
    CMD wget --quiet --tries=1 --spider http://localhost/health || exit 1

EXPOSE 80 443

CMD ["nginx", "-g", "daemon off;"]
```

**nginx.conf:**

```nginx
user nginx;
worker_processes auto;
error_log /var/log/nginx/error.log warn;
pid /var/run/nginx.pid;

events {
    worker_connections 1024;
}

http {
    include /etc/nginx/mime.types;
    default_type application/octet-stream;

    log_format main '$remote_addr - $remote_user [$time_local] "$request" '
                    '$status $body_bytes_sent "$http_referer" '
                    '"$http_user_agent" "$http_x_forwarded_for"';

    access_log /var/log/nginx/access.log main;

    sendfile on;
    tcp_nopush on;
    keepalive_timeout 65;
    gzip on;

    # SSL configuration
    ssl_protocols TLSv1.2 TLSv1.3;
    ssl_ciphers 'ECDHE-ECDSA-AES128-GCM-SHA256:ECDHE-RSA-AES128-GCM-SHA256';
    ssl_prefer_server_ciphers on;
    ssl_session_cache shared:SSL:10m;
    ssl_session_timeout 10m;

    include /etc/nginx/conf.d/*.conf;
}
```

## Troubleshooting

### Version Detection Failures

**Problem:** Build fails with "Failed to detect version"

**Symptoms:**
```
Error: Could not determine image version
```

**Solutions:**

1. **Explicitly set IMAGE_VERSION:**
```groovy
environment {
    IMAGE_VERSION = '1.0.0'
}

pipelineLibrary {
    projectType = 'docker-build'
}
```

2. **Tag your commit:**
```bash
git tag v1.0.0
git push origin v1.0.0
```

3. **Check git availability:**
```groovy
pipelineLibrary {
    projectType = 'docker-build'
    hooks {
        beforeBuild {
            sh 'git --version'
            sh 'git log -1'
        }
    }
}
```

### Registry Authentication Failures

**Problem:** "unauthorized: authentication required" when pushing

**Symptoms:**
```
Error response from daemon: unauthorized: authentication required
```

**Solutions:**

1. **Verify credentials exist:**
- Go to Jenkins → Credentials
- Confirm credential ID matches `dockerCredentialsId`

2. **Test credentials manually:**
```bash
docker login harbor.company.com -u <username> -p <password>
```

3. **Check credential type:**
- Use "Username with password" for Docker Hub
- Use "Secret text" for registry tokens

4. **Debug authentication:**
```groovy
pipelineLibrary {
    projectType = 'docker-build'
    hooks {
        beforePublish {
            sh 'echo "Registry: ${dockerRegistry}"'
            sh 'echo "Credentials ID: ${dockerCredentialsId}"'
        }
    }
}
```

### Build Args Not Passed to Docker

**Problem:** Build args appear empty in Dockerfile

**Symptoms:**
```
Step 5/10 : ARG VERSION
Step 6/10 : RUN echo "Version: ${VERSION}"
 ---> Running in abc123
Version:
```

**Root Cause:** ARG declared after FROM doesn't receive values from build command

**Solution:** Declare ARGs both before and after FROM:

```dockerfile
# ARG before FROM for use in FROM line
ARG DOCKER_REGISTRY=docker.io
FROM ${DOCKER_REGISTRY}/python:3.11-slim

# Re-declare ARG after FROM for use in build steps
ARG VERSION
ARG BUILD_NUMBER
ARG GIT_SHA

RUN echo "Building version: ${VERSION}"
```

### Image Not Found After Build

**Problem:** Build succeeds but image doesn't exist

**Symptoms:**
```
Successfully built abc123def456
docker: Error response from daemon: No such image: myimage:latest
```

**Root Cause:** Image not tagged correctly

**Solution:** Check image name construction:

```groovy
pipelineLibrary {
    projectType = 'docker-build'
    hooks {
        afterBuild {
            sh 'docker images | grep myimage'
            sh 'docker inspect myimage:${VERSION} || true'
        }
    }
}
```

### Multi-Tag Push Failures

**Problem:** Some tags push successfully, others fail

**Symptoms:**
```
Successfully pushed myimage:v1.2.3
Error pushing myimage:latest: denied: requested access to the resource is denied
```

**Root Cause:** Insufficient permissions for specific tags (common with "latest" in some registries)

**Solution:**

1. **Check registry tag policies:**
- Some registries restrict "latest" tag to specific users
- Verify permissions for all intended tags

2. **Remove problematic tags:**
```groovy
pipelineLibrary {
    projectType = 'docker-build'
    dockerTags = ['v1.2.3', 'stable']  // Remove 'latest' if permission denied
}
```

### Build Context Issues

**Problem:** Files not found during Docker build

**Symptoms:**
```
COPY app.py /app/
COPY failed: file not found in build context
```

**Root Cause:** Incorrect `dockerContext` configuration

**Solution:**

1. **Verify file location:**
```bash
ls -la Dockerfile
ls -la app.py
```

2. **Adjust context:**
```groovy
pipelineLibrary {
    projectType = 'docker-build'
    dockerfile = 'docker/Dockerfile'
    dockerContext = '.'  // Set to repository root
}
```

3. **Use .dockerignore to debug:**
```
# .dockerignore
# Temporarily empty to include everything
```

### Slow Builds (Cache Not Used)

**Problem:** Builds take too long, cache not being utilized

**Symptoms:**
- Every layer rebuilds from scratch
- Build times don't improve on subsequent runs

**Solution:**

1. **Check cache settings:**
```groovy
pipelineLibrary {
    projectType = 'docker-build'
    dockerNoCache = false  // Ensure cache is enabled (default)
}
```

2. **Optimize Dockerfile layer ordering:**
```dockerfile
# Good: Dependencies change less frequently than code
FROM python:3.11-slim
COPY requirements.txt .
RUN pip install -r requirements.txt  # Cached if requirements.txt unchanged
COPY . .  # Only this layer rebuilds when code changes

# Bad: Everything rebuilds when code changes
FROM python:3.11-slim
COPY . .
RUN pip install -r requirements.txt
```

3. **Use BuildKit for better caching:**
```groovy
pipelineLibrary {
    projectType = 'docker-build'
    hooks {
        beforeBuild {
            sh 'export DOCKER_BUILDKIT=1'
        }
    }
}
```

### Air-Gapped Environment Issues

**Problem:** Cannot pull base images or download packages

**Symptoms:**
```
Error response from daemon: Get https://registry-1.docker.io/v2/: dial tcp: lookup registry-1.docker.io: no such host
```

**Solution:**

1. **Configure internal registries:**
```groovy
pipelineLibrary {
    projectType = 'docker-build'
    dockerRegistry = 'harbor.internal.company.com/production'
    dockerBaseRegistry = 'harbor.internal.company.com/base-images'
    pypiIndexUrl = 'https://pypi.internal.company.com/simple'
    npmRegistry = 'https://npm.internal.company.com'
}
```

2. **Pre-mirror base images:**
```bash
# On internet-connected machine
docker pull python:3.11-slim
docker tag python:3.11-slim harbor.company.com/base-images/python:3.11-slim
docker push harbor.company.com/base-images/python:3.11-slim
```

3. **Update Dockerfile:**
```dockerfile
ARG DOCKER_REGISTRY=harbor.company.com/base-images
FROM ${DOCKER_REGISTRY}/python:3.11-slim
```

## Best Practices

### 1. Use Semantic Versioning with Git Tags

**Recommended:**
```bash
git tag v1.2.3
git push origin v1.2.3
```

**Benefits:**
- Clear version history
- Easy rollback to specific versions
- Integrates with changelog tools

### 2. Layer Caching Optimization

**Order layers from least to most frequently changing:**

```dockerfile
# 1. Base image (changes rarely)
FROM python:3.11-slim

# 2. System dependencies (change occasionally)
RUN apt-get update && apt-get install -y libpq-dev

# 3. Package dependencies (change sometimes)
COPY requirements.txt .
RUN pip install -r requirements.txt

# 4. Application code (changes frequently)
COPY . .
```

### 3. Multi-Stage Builds for Smaller Images

```dockerfile
# Build stage
FROM python:3.11 as builder
WORKDIR /build
COPY requirements.txt .
RUN pip install --user -r requirements.txt

# Runtime stage
FROM python:3.11-slim
COPY --from=builder /root/.local /root/.local
ENV PATH=/root/.local/bin:$PATH
COPY . .
CMD ["python", "app.py"]
```

### 4. Security Scanning

Integrate security scanning into your pipeline:

```groovy
pipelineLibrary {
    projectType = 'docker-build'
    publishImage = true
    hooks {
        afterBuild {
            // Scan for vulnerabilities
            sh 'trivy image ${DOCKER_IMAGE_NAME}:${VERSION}'
        }
    }
}
```

### 5. Label Images with Metadata

```dockerfile
ARG VERSION
ARG BUILD_NUMBER
ARG GIT_SHA

LABEL org.opencontainers.image.version="${VERSION}" \
      org.opencontainers.image.revision="${GIT_SHA}" \
      org.opencontainers.image.created="$(date -u +'%Y-%m-%dT%H:%M:%SZ')" \
      org.opencontainers.image.vendor="Your Company" \
      org.opencontainers.image.source="https://github.com/yourorg/yourrepo" \
      build.number="${BUILD_NUMBER}"
```

### 6. Health Checks

Always add health checks for runtime images:

```dockerfile
HEALTHCHECK --interval=30s --timeout=3s --start-period=5s --retries=3 \
    CMD curl -f http://localhost:8080/health || exit 1
```

### 7. Use .dockerignore

Reduce build context size:

```
# .dockerignore
.git
.gitignore
.github
.vscode
*.md
docs/
tests/
.pytest_cache/
__pycache__/
*.pyc
build/
dist/
```

---

## Summary

The DockerBuildStrategy provides a streamlined solution for building and publishing custom Docker base images in Jenkins. With intelligent version detection, multi-tag support, and comprehensive metadata tracking, it simplifies the management of foundation images, sidecar containers, and build tool images.

**Key Benefits:**

- ✅ Intelligent version detection (git tags, IMAGE_VERSION, or SHA-based fallback)
- ✅ Automatic build args for versioning and registries
- ✅ Multi-tag support for flexible image distribution
- ✅ Private registry authentication
- ✅ Comprehensive metadata artifacts
- ✅ Air-gapped environment support
- ✅ Minimal configuration required

**When to Use:**

- Building custom base images (Python with ODBC, Node with Chromium)
- Creating sidecar containers (Nginx, Postgres with custom config)
- Packaging build tools (Gradle with plugins, Maven with settings)
- Testing utility images (Selenium, Cypress)

For application-specific Docker images (with application code), use the appropriate application strategy (UVPythonPipelineStrategy, etc.) instead.
