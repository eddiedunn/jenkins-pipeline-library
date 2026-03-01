# Test UV Python Project

This is a minimal test project for validating the `UVPythonPipelineStrategy` in the Jenkins Pipeline Library.

## Project Structure

```
test-uv-python-project/
├── pyproject.toml          # Project configuration with dependencies
├── uv.lock                 # UV lock file for reproducible builds
├── Jenkinsfile             # Pipeline configuration using pipelineLibrary
├── Dockerfile              # Container image for deployment testing
├── README.md               # This file
├── src/
│   └── example_app/
│       └── __init__.py     # Simple application with greet() and add() functions
└── tests/
    └── test_example.py     # Pytest test suite
```

## Purpose

This project validates that the UV Python pipeline strategy correctly:

1. **Installs dependencies** using UV package manager
2. **Runs tests** with pytest
3. **Performs linting** using ruff
4. **Runs security scans** (if configured)
5. **Builds wheel packages** for distribution
6. **Executes custom hooks** (beforeBuild, afterBuild)

## Local Development

### Prerequisites

- Python 3.11+
- [UV package manager](https://github.com/astral-sh/uv)

### Setup

```bash
# Install UV if not already installed
curl -LsSf https://astral.sh/uv/install.sh | sh

# Navigate to project directory
cd test-uv-python-project

# Install dependencies
uv sync --dev
```

### Running Tests

```bash
# Run all tests
uv run pytest

# Run with verbose output
uv run pytest -v

# Run with coverage
uv run pytest --cov=example_app
```

### Linting

```bash
# Check code with ruff
uv run ruff check .

# Auto-fix issues
uv run ruff check . --fix

# Format code
uv run ruff format .
```

### Building

```bash
# Build wheel package
uv build --wheel

# Wheel will be in dist/ directory
ls -la dist/
```

## Pipeline Configuration

The `Jenkinsfile` demonstrates various pipeline features:

- **Strategy**: Uses `uv-python` strategy
- **PyPI Index**: Configurable via environment variable
- **Testing**: Enabled with `runTests = true`
- **Linting**: Enabled with `runLinting = true`
- **Security**: Enabled with `runSecurityScan = true`
- **Build**: Creates wheel with `buildWheel = true`
- **Publishing**: Disabled for testing (`publishWheel = false`, `publishImage = false`)
- **Hooks**: Custom beforeBuild and afterBuild hooks

## Test Cases

The test suite includes:

1. **Basic function tests**: Validates greet() and add() functions
2. **Parametrized tests**: Tests add() with multiple input combinations
3. **Commented failing test**: Example of a deliberately failing test (kept commented out)

## Expected Results

When run through the Jenkins pipeline:

- ✅ All tests should pass
- ✅ Linting should pass (ruff check)
- ✅ Security scan should pass (no vulnerabilities)
- ✅ Wheel should build successfully
- ✅ Custom hooks should execute and log messages
- ⏭️  Publishing steps should be skipped (disabled)

## Notes

- The `uv.lock` file ensures reproducible builds across environments
- The Dockerfile demonstrates how the built wheel can be containerized
- This is a test project - it doesn't publish artifacts to avoid polluting registries
