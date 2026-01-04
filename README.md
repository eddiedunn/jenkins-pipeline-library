# Star Blue Jenkins Pipeline Library

Jenkins Shared Library for provisioning **ephemeral Hetzner Cloud agents** integrated with the Star Blue Solutions infrastructure (Headscale mesh, step-ca PKI, Zero Trust networking).

---

## 🎯 Features

- **On-Demand Agents** - Spin up Hetzner VMs only when needed
- **Two-Phase Lifecycle** - Idle timeout (5 min) + automatic cleanup when offline
- **Parameterized Sizing** - Choose VM specs per job (cx22, cx32, cx42, etc.)
- **Direct SSH Connection** - No mesh enrollment overhead, 35% faster provisioning
- **No Custom Images** - Uses public Debian images, configured via Ansible
- **Portable Design** - Minimal Hetzner-specific code, easy to adapt to other providers

---

## 📐 Architecture

```
┌──────────────────────────────────────────────────────────────────────┐
│  Jenkins Controller (build-01)                                       │
│  ├─ Shared Library (this repo)                                       │
│  ├─ Hetzner API Token                                                │
│  └─ Cleanup Job (runs every minute)                                  │
└────────────────────┬─────────────────────────────────────────────────┘
                     │
                     ├─> Hetzner Cloud API: Create VM (Debian 13)
                     ├─> Wait for SSH (via public IP)
                     ├─> Ansible: Install Docker
                     ├─> Register as Jenkins agent (via public IP)
                     ├─> Execute job
                     ├─> Agent IDLE (5 minutes) → Jenkins marks OFFLINE
                     └─> Cleanup Job: Destroy VM + Remove agent
```

**Lifecycle:**
1. **Provisioning** (~105-150s): VM boot + Docker install via Ansible
2. **Execution**: Job runs on ephemeral agent (2 executors)
3. **Idle Timeout**: Jenkins waits 5 minutes after last build
4. **Offline Marking**: RetentionStrategy.Demand marks agent offline
5. **Cleanup**: Automated job destroys VM and removes agent from Jenkins

---

## 🚀 Quick Start

### 1. Prerequisites

#### a. Upload SSH Key to Hetzner Cloud

```bash
# Retrieve public key from gopass
gopass show hetzner/jenkins-provisioner-ssh-key-pub

# Upload to Hetzner Cloud Console:
# https://console.hetzner.cloud/projects/YOUR_PROJECT/security/sshkeys
# Name: jenkins-provisioner
```

#### b. Configure Jenkins Credentials

1. **Hetzner API Token**
   - Navigate: Jenkins → Manage Jenkins → Credentials → System → Global credentials
   - Add: **Secret text**
   - ID: `hetzner-api-token`
   - Secret: Your Hetzner Cloud API token from `gopass show hetzner/jenkins-agent-api-token`

2. **Jenkins Agent SSH Key**
   - Add: **SSH Username with private key**
   - ID: `jenkins-agent-ssh-key`
   - Username: `jenkins`
   - Private Key: From `gopass show hetzner/jenkins-provisioner-ssh-key`

#### c. Install Jenkins SSH Slaves Plugin

```bash
# If not already installed
ssh build-01
sudo -u jenkins java -jar /var/jenkins_home/war/WEB-INF/lib/cli.jar \
    -s http://localhost:8080/ \
    install-plugin ssh-slaves
```

#### d. Copy Ansible Playbook to Jenkins

```bash
# From your workstation
scp resources/ansible/configure-jenkins-agent.yml \
    build-01:/var/jenkins_home/ansible/configure-jenkins-agent.yml
```

### 2. Install Shared Library in Jenkins

1. Navigate: **Manage Jenkins** → **Configure System** → **Global Pipeline Libraries**
2. Click **Add**
3. Configure:
   - **Name**: `jenkins-pipeline-library`
   - **Default version**: `main`
   - **Retrieval method**: Modern SCM
   - **Source Code Management**: Git
   - **Project Repository**: `/Users/tmwsiy/code/jenkins-pipeline-library` (or git remote URL)
   - **Behaviors**: Discover branches

4. Save

### 3. Create Example Job

Create a new Pipeline job with this Jenkinsfile:

```groovy
@Library('jenkins-pipeline-library') _

pipeline {
    agent none

    parameters {
        choice(name: 'VM_SIZE', choices: ['cx22', 'cx32', 'cx42'], description: 'VM size')
        booleanParam(name: 'KEEP_ALIVE', defaultValue: false, description: 'Keep agent alive for 60 min')
    }

    environment {
        HETZNER_API_TOKEN = credentials('hetzner-api-token')
    }

    stages {
        stage('Provision') {
            steps {
                script {
                    env.AGENT = provisionHetznerAgent(
                        vmSize: params.VM_SIZE,
                        label: 'docker',
                        keepAlive: params.KEEP_ALIVE ? 60 : 0
                    )
                }
            }
        }

        stage('Build') {
            agent { label env.AGENT.agentName }
            steps {
                sh 'docker --version'
                sh 'java --version'
            }
        }
    }

    post {
        always {
            script {
                if (!params.KEEP_ALIVE) {
                    destroyHetznerAgent(env.AGENT)
                }
            }
        }
    }
}
```

---

## 📚 API Reference

### `provisionHetznerAgent(Map config)`

Provisions an ephemeral agent on Hetzner Cloud.

**Parameters:**

| Key | Type | Required | Default | Description |
|-----|------|----------|---------|-------------|
| `vmSize` | String | ✅ | - | Hetzner server type: `cx22`, `cx32`, `cx42`, etc. |
| `label` | String | ✅ | - | Jenkins label for targeting jobs to this agent |
| `keepAlive` | Integer | ❌ | `0` | Minutes to keep agent alive after job (0 = destroy immediately) |
| `debug` | Boolean | ❌ | `false` | Keep agent on failure for debugging |
| `location` | String | ❌ | `nbg1` | Hetzner datacenter (`nbg1`, `fsn1`, `hel1`) |
| `image` | String | ❌ | `debian-13` | OS image (must be Debian-based) |

**Returns:**

```groovy
[
    agentName: 'jenkins-agent-123-abc123',
    publicIp: '95.217.x.x',
    serverId: 12345678
]
```

**Example:**

```groovy
def agent = provisionHetznerAgent(
    vmSize: 'cx32',
    label: 'docker-build',
    keepAlive: 30,
    debug: true
)
```

---

### `destroyHetznerAgent(Map agent)`

Destroys an ephemeral agent and cleans up resources.

**Parameters:**

| Key | Type | Required | Description |
|-----|------|----------|-------------|
| `agentName` | String | ✅ | Agent name (from `provisionHetznerAgent`) |
| `serverId` | Long | ✅ | Hetzner server ID |
| `publicIp` | String | ❌ | Public IP (for logging) |

**Example:**

```groovy
destroyHetznerAgent(env.AGENT)
```

---

## 🧹 Automatic Cleanup Job

**REQUIRED**: Create a cleanup job to destroy VMs when agents go offline.

**Why Needed**: Jenkins `RetentionStrategy.Demand` only marks agents as "offline" - it does NOT destroy the underlying Hetzner VM. Without this job, VMs accumulate and cost money.

**Setup:**

1. Create a new Pipeline job named `cleanup-offline-hetzner-agents`
2. Use this Jenkinsfile:

```groovy
// Use examples/cleanup-offline-agents.jenkinsfile
@Library('jenkins-pipeline-library') _

pipeline {
    agent { label 'built-in' }

    triggers {
        cron('* * * * *')  // Every minute
    }

    options {
        buildDiscarder(logRotator(numToKeepStr: '10'))
        disableConcurrentBuilds()
        timeout(time: 2, unit: 'MINUTES')
    }

    stages {
        stage('Cleanup Offline Agents') {
            steps {
                cleanupOfflineHetznerAgents()
            }
        }
    }

    post {
        failure {
            echo '❌ Cleanup job failed - check logs'
        }
    }
}
```

**What It Does:**
- Runs every minute
- Scans for offline agents starting with `jenkins-agent-`
- Extracts server ID from agent description
- Destroys VM via Hetzner API
- Removes agent from Jenkins

**Operational Runbook**: See [docs/OPERATIONS-cleanup-job.md](docs/OPERATIONS-cleanup-job.md)

---

## 🛠️ Troubleshooting

**Comprehensive Guide**: See [docs/TROUBLESHOOTING.md](docs/TROUBLESHOOTING.md)

### Ansible Worker Crash - "A worker was found in a dead state"

**Symptom:**
```
TASK [Gathering Facts] *********************************************************
[ERROR]: A worker was found in a dead state
```

**Root Cause:** Python 3.13's stricter argparse module rejects `-o StrictHostKeyChecking=no` (space after `-o`)

**Fix:** Use `-oStrictHostKeyChecking=no` (no space) in `ansible_ssh_common_args`

See: [docs/TROUBLESHOOTING.md#ansible-issues](docs/TROUBLESHOOTING.md#ansible-issues)

### VMs Piling Up (Not Being Destroyed)

**Symptom:** Multiple VMs running in Hetzner Cloud after builds complete

**Root Cause:** `RetentionStrategy.Demand` only marks agents as "offline" - doesn't destroy VMs

**Solution:** Ensure cleanup job is running (`cleanup-offline-hetzner-agents`)

See: [docs/TROUBLESHOOTING.md#vm-lifecycle-issues](docs/TROUBLESHOOTING.md#vm-lifecycle-issues)

### Agent Not Connecting to Jenkins

**Symptoms:**
- Agent appears in Jenkins but status is "offline"
- SSH connection timeout

**Common Causes:**
1. **SSH Key Mismatch** - Verify `jenkins-hetzner-provisioner` credential
2. **VM Not Ready Yet** - Debian 12 takes 60-90 seconds to boot
3. **Wrong Credential ID** - Check `credentialsId: 'jenkins-hetzner-provisioner'`

See: [docs/TROUBLESHOOTING.md#jenkins-agent-registration](docs/TROUBLESHOOTING.md#jenkins-agent-registration)

---

## 🔒 Security Considerations

1. **Hetzner API Token**: Use Jenkins credentials, never hardcode
2. **SSH Keys**: Single-purpose key for agents only (not reused elsewhere)
3. **SSH Key Authentication**: Key-based authentication only, no passwords
4. **Direct SSH**: Uses public IP with SSH key (no mesh enrollment overhead)
5. **Agent Isolation**: Agents run in `EXCLUSIVE` mode (dedicated to one job)
6. **Short-Lived VMs**: Destroyed within minutes of going offline (reduced exposure)
7. **No Persistent Secrets**: SSH key never written to VM disk
8. **Cleanup Enforcement**: Automated job prevents orphaned VMs

**Security Trade-offs** (vs. mesh enrollment):
- ❌ No WireGuard mesh encryption (acceptable for ephemeral use)
- ✅ SSH key authentication
- ✅ Short-lived VMs (minutes to hours)
- ✅ No persistent data on agents

**Future Enhancement**: UFW firewall rules limiting SSH to build-01's public IP

See: [docs/ADR-001-no-mesh-enrollment.md](docs/ADR-001-no-mesh-enrollment.md) for architectural rationale

---

## 📊 Cost Estimation

| VM Type | vCPU | RAM | Cost/Hour | Cost/Day (24h) | Cost/Month (730h) |
|---------|------|-----|-----------|----------------|-------------------|
| cx22 | 2 | 4GB | €0.009 | €0.22 | €6.57 |
| cx32 | 4 | 8GB | €0.017 | €0.41 | €12.41 |
| cx42 | 8 | 16GB | €0.033 | €0.79 | €24.09 |

**Example**: 100 builds/month × 30 min average = 50 hours
→ cx22: €0.45/month (vs. €6.57 for static agent)

---

## 📝 Development

### Directory Structure

```
jenkins-pipeline-library/
├── vars/                                    # User-facing pipeline steps
│   ├── provisionHetznerAgent.groovy
│   └── destroyHetznerAgent.groovy
├── src/com/pipeline/                        # Library classes
│   └── HetznerClient.groovy                 # Hetzner API wrapper
├── resources/ansible/                       # Ansible playbooks
│   └── configure-jenkins-agent.yml
└── examples/                                # Example Jenkinsfiles
    ├── sample-build-with-ephemeral-agent.jenkinsfile
    └── cleanup-expired-agents.jenkinsfile
```

### Testing Locally

```bash
# 1. Test Hetzner API connection
curl -H "Authorization: Bearer $(gopass show hetzner/jenkins-agent-api-token)" \
     https://api.hetzner.cloud/v1/ssh_keys

# 2. Test SSH key
ssh -i ~/.ssh/jenkins-hetzner-provisioner root@<test-vm-ip>

# 3. Test Ansible playbook
ansible-playbook \
    -i '<vm-ip>,' \
    -e 'agent_name=test-agent' \
    -e 'ansible_user=root' \
    resources/ansible/configure-jenkins-agent.yml
```

---

## 🚧 Future Enhancements

- [ ] UFW firewall rules limiting SSH to build-01 public IP
- [ ] Pre-baked Docker images for faster provisioning
- [ ] Agent pooling (warm pool of pre-provisioned agents)
- [ ] Multi-cloud support (AWS, GCP, Azure)
- [ ] Monitoring dashboard (Grafana integration)
- [ ] Cost reporting (monthly cost breakdown)

---

## 📚 Documentation

| Document | Description |
|----------|-------------|
| [TROUBLESHOOTING.md](docs/TROUBLESHOOTING.md) | Comprehensive troubleshooting guide for Ansible, VMs, Jenkins issues |
| [ADR-001-no-mesh-enrollment.md](docs/ADR-001-no-mesh-enrollment.md) | Architecture decision to use direct SSH instead of mesh enrollment |
| [OPERATIONS-cleanup-job.md](docs/OPERATIONS-cleanup-job.md) | Operational runbook for the cleanup job (health checks, troubleshooting) |
| [CHANGELOG-2026-01-04.md](docs/CHANGELOG-2026-01-04.md) | Complete change history with technical details |

**Key Topics:**
- Python 3.13 argparse compatibility fix
- Two-phase lifecycle (idle timeout + cleanup)
- Jenkins Groovy API for agent registration
- Hetzner VM management
- Common error messages and solutions

---

## 📄 License

MIT License - See [LICENSE](LICENSE)

---

## 🤝 Contributing

1. Fork the repository
2. Create a feature branch
3. Test changes with example Jenkinsfile
4. Submit pull request

---

## 📞 Support

- **Issues**: Create a GitHub issue
- **Documentation**: See [Star Blue Infrastructure docs](https://github.com/tmwsiy/your-infra)

---

**Built with ❤️ for Star Blue Solutions Zero Trust Infrastructure**
