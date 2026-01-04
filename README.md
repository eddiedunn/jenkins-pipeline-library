# Star Blue Jenkins Pipeline Library

Jenkins Shared Library for provisioning **ephemeral Hetzner Cloud agents** integrated with the Star Blue Solutions infrastructure (Headscale mesh, step-ca PKI, Zero Trust networking).

---

## 🎯 Features

- **On-Demand Agents** - Spin up Hetzner VMs only when needed
- **Zero Trust Integration** - Agents auto-enroll in Headscale mesh
- **Parameterized Sizing** - Choose VM specs per job (cx22, cx32, cx42, etc.)
- **Auto-Cleanup** - TTL-based destruction with optional keep-alive for debugging
- **No Custom Images** - Uses public Debian images, configured via Ansible
- **Portable Design** - Minimal Hetzner-specific code, easy to adapt to other providers

---

## 📐 Architecture

```
┌──────────────────────────────────────────────────────────────────────┐
│  Jenkins Controller (build-01)                                       │
│  ├─ Shared Library (this repo)                                       │
│  └─ Hetzner API Token                                                │
└────────────────────┬─────────────────────────────────────────────────┘
                     │
                     ├─> Hetzner Cloud API: Create VM (Debian 13)
                     ├─> Wait for SSH
                     ├─> Ansible: Enroll in Headscale + Sign SSH certs
                     ├─> Register as Jenkins agent (via mesh IP)
                     ├─> Execute job
                     └─> Destroy VM (or schedule TTL cleanup)
```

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
    meshIp: '100.64.x.x',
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
| `meshIp` | String | ❌ | Headscale mesh IP (for logging) |
| `publicIp` | String | ❌ | Public IP (for logging) |

**Example:**

```groovy
destroyHetznerAgent(env.AGENT)
```

---

## 🧹 TTL Cleanup Job

Create a scheduled job to destroy expired agents:

```groovy
// Use examples/cleanup-expired-agents.jenkinsfile
@Library('jenkins-pipeline-library') _

import com.pipeline.HetznerClient

pipeline {
    agent any
    triggers { cron('H/15 * * * *') }  // Every 15 minutes
    environment {
        HETZNER_API_TOKEN = credentials('hetzner-api-token')
    }
    stages {
        stage('Cleanup') {
            steps {
                script {
                    def hetzner = new HetznerClient(
                        apiToken: env.HETZNER_API_TOKEN,
                        sshKeyName: 'jenkins-provisioner'
                    )
                    def agents = hetzner.listServers('role=jenkins-agent')
                    def now = System.currentTimeMillis()

                    agents.each { agent ->
                        def ttl = agent.labels.ttl?.toLong() ?: 0
                        if (ttl > 0 && now > ttl) {
                            destroyHetznerAgent([
                                agentName: agent.name,
                                serverId: agent.id
                            ])
                        }
                    }
                }
            }
        }
    }
}
```

---

## 🛠️ Troubleshooting

### Agent Fails to Enroll in Headscale

**Symptoms:**
- Provisioning fails at "Retrieving mesh IP from Headscale"
- Error: `Failed to get mesh IP for jenkins-agent-xxx`

**Solution:**
1. Check Headscale logs: `ssh edge-01 'podman logs headscale'`
2. Verify pre-auth key generation: `ssh edge-01 'podman exec headscale headscale preauthkeys list'`
3. Check if agent is using bootstrap URL (IPv6): Ansible should use `headscale_bootstrap_url`

### Agent Not Connecting to Jenkins

**Symptoms:**
- Agent appears in Jenkins but status is "offline"
- SSH connection timeout

**Solution:**
1. Verify mesh connectivity: `ssh edge-01 'podman exec headscale headscale nodes list'`
2. Test SSH from Jenkins controller: `ssh build-01` → `ssh jenkins@<mesh-ip>`
3. Check Jenkins SSH credentials: Ensure `jenkins-agent-ssh-key` is configured correctly

### VM Not Destroyed After Job

**Symptoms:**
- Hetzner Cloud shows leftover VMs
- Cost accumulating

**Solution:**
1. Check TTL cleanup job is running: Jenkins → cleanup job logs
2. Manually destroy:
   ```bash
   # List agents
   ssh edge-01 'podman exec headscale headscale nodes list'

   # Destroy via Hetzner CLI
   hcloud server list | grep jenkins-agent
   hcloud server delete <server-id>
   ```

### Ansible Playbook Fails

**Symptoms:**
- Error: `role 'ssh_host_cert' not found`
- Headscale enrollment fails

**Solution:**
1. Ensure Ansible playbook is in Jenkins controller:
   ```bash
   ssh build-01 'ls -la /var/jenkins_home/ansible/'
   ```
2. Verify role exists in your-infra:
   ```bash
   ls /Users/tmwsiy/code/your-infra/roles/ssh_host_cert
   ```
3. Update playbook path in `provisionHetznerAgent.groovy` if needed

---

## 🔒 Security Considerations

1. **Hetzner API Token**: Use Jenkins credentials, never hardcode
2. **SSH Keys**: Single-purpose key for agents only (not reused elsewhere)
3. **Pre-Auth Keys**: Single-use, 1-hour expiry
4. **Headscale ACLs**: Restrict agent mesh access (see `your-infra/roles/headscale_dev/templates/acl.json.j2`)
5. **Agent Isolation**: Agents run in `EXCLUSIVE` mode (dedicated to one job)
6. **TTL Enforcement**: Cleanup job prevents orphaned resources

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

- [ ] Support for GPU instances (Hetzner Cloud doesn't offer, but prepare for other providers)
- [ ] Agent pooling (warm pool of pre-provisioned agents)
- [ ] Multi-cloud support (AWS, GCP, Azure)
- [ ] Spot instance support (when Hetzner adds this feature)
- [ ] Monitoring dashboard (Grafana integration)
- [ ] Cost reporting (monthly cost breakdown)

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
