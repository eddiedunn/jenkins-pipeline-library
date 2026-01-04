# Setup Instructions

## ✅ Completed Steps

### 1. SSH Key Generation
- ✅ Generated ED25519 key pair at `~/.ssh/jenkins-hetzner-provisioner`
- ✅ Private key stored in gopass: `hetzner/jenkins-provisioner-ssh-key`
- ✅ Public key stored in gopass: `hetzner/jenkins-provisioner-ssh-key-pub`

### 2. Pipeline Library Structure
```
jenkins-pipeline-library/
├── vars/
│   ├── provisionHetznerAgent.groovy       ✅ Created
│   └── destroyHetznerAgent.groovy         ✅ Created
├── src/com/pipeline/
│   └── HetznerClient.groovy               ✅ Created
├── resources/ansible/
│   └── configure-jenkins-agent.yml        ✅ Created
├── examples/
│   ├── sample-build-with-ephemeral-agent.jenkinsfile  ✅ Created
│   └── cleanup-expired-agents.jenkinsfile             ✅ Created
├── README.md                              ✅ Created
└── SETUP.md                               ✅ This file
```

---

## 🔧 Next Steps (When Jenkins is Healthy)

### Step 1: Upload SSH Key to Hetzner Cloud

```bash
# Copy this public key:
ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIOg2jivUNMfnGcnYSKtHlB9FLRTOdT8pXPgdMPrAWRdH jenkins-hetzner-provisioner@your-org
```

**Upload via Hetzner Cloud Console:**
1. Navigate to: https://console.hetzner.cloud/projects/YOUR_PROJECT/security/sshkeys
2. Click "Add SSH Key"
3. Name: `jenkins-provisioner`
4. Paste public key above
5. Save

### Step 2: Configure Jenkins Credentials

#### a. Hetzner API Token
1. Jenkins → Manage Jenkins → Credentials → System → Global credentials
2. Click "Add Credentials"
3. **Kind**: Secret text
4. **ID**: `hetzner-api-token`
5. **Secret**: Run `gopass show hetzner/jenkins-agent-api-token` and paste
6. **Description**: Hetzner Cloud API Token for ephemeral agents
7. Save

#### b. Jenkins Agent SSH Key
1. Click "Add Credentials" again
2. **Kind**: SSH Username with private key
3. **ID**: `jenkins-agent-ssh-key`
4. **Username**: `jenkins`
5. **Private Key**: Click "Enter directly"
6. Run `gopass show hetzner/jenkins-provisioner-ssh-key` and paste
7. **Description**: SSH key for Jenkins ephemeral agents
8. Save

### Step 3: Install Jenkins SSH Slaves Plugin

```bash
ssh build-01

# Check if plugin is installed
sudo -u jenkins java -jar /var/jenkins_home/war/WEB-INF/lib/cli.jar \
    -s http://localhost:8080/ \
    list-plugins | grep ssh-slaves

# If not installed, install it:
sudo -u jenkins java -jar /var/jenkins_home/war/WEB-INF/lib/cli.jar \
    -s http://localhost:8080/ \
    install-plugin ssh-slaves

# Restart Jenkins
sudo systemctl restart jenkins  # or however Jenkins is managed
```

### Step 4: Deploy Ansible Playbook to Jenkins Controller

```bash
# From your workstation
scp resources/ansible/configure-jenkins-agent.yml \
    build-01:/tmp/

ssh build-01
sudo mkdir -p /var/jenkins_home/ansible
sudo mv /tmp/configure-jenkins-agent.yml /var/jenkins_home/ansible/
sudo chown -R jenkins:jenkins /var/jenkins_home/ansible
sudo chmod 644 /var/jenkins_home/ansible/configure-jenkins-agent.yml
```

### Step 5: Configure Shared Library in Jenkins

1. Navigate: **Manage Jenkins** → **Configure System**
2. Scroll to **Global Pipeline Libraries**
3. Click **Add**
4. Configure:
   - **Name**: `jenkins-pipeline-library`
   - **Default version**: `main`
   - **Load implicitly**: ❌ (unchecked - explicit @Library required)
   - **Allow default version to be overridden**: ✅ (checked)
   - **Include @Library changes in job recent changes**: ✅ (checked)
   - **Retrieval method**: Modern SCM
   - **Source Code Management**: Git
   - **Project Repository**:
     - For local testing: `file:///Users/tmwsiy/code/jenkins-pipeline-library`
     - For production: `https://github.com/your-org/jenkins-pipeline-library.git`
   - **Behaviors**: Discover branches
5. Click **Save**

### Step 6: Create TTL Cleanup Job

1. Jenkins → New Item
2. Name: `cleanup-expired-agents`
3. Type: Pipeline
4. OK
5. Pipeline section:
   - **Definition**: Pipeline script from SCM
   - **SCM**: Git
   - **Repository URL**: Same as library
   - **Script Path**: `examples/cleanup-expired-agents.jenkinsfile`
6. **OR** copy/paste from `examples/cleanup-expired-agents.jenkinsfile`
7. Save

### Step 7: Test with Example Job

1. Jenkins → New Item
2. Name: `test-ephemeral-agent`
3. Type: Pipeline
4. OK
5. Copy pipeline from `examples/sample-build-with-ephemeral-agent.jenkinsfile`
6. Update parameters:
   - `GIT_REPO`: Use a real test repo
   - `GIT_BRANCH`: Use a valid branch
7. Save
8. Click "Build with Parameters"
9. Select VM size, enable "Keep Agent Alive" for first test
10. Build

---

## 🧪 Testing Checklist

- [ ] Hetzner SSH key uploaded and named `jenkins-provisioner`
- [ ] Jenkins credentials configured (`hetzner-api-token`, `jenkins-agent-ssh-key`)
- [ ] SSH Slaves plugin installed
- [ ] Ansible playbook deployed to `/var/jenkins_home/ansible/`
- [ ] Shared library configured in Jenkins
- [ ] TTL cleanup job created and scheduled
- [ ] Test job created
- [ ] First test build successful (with keep-alive enabled)
- [ ] Agent visible in Headscale: `ssh edge-01 'podman exec headscale headscale nodes list'`
- [ ] Agent connects to Jenkins and goes online
- [ ] Build executes successfully
- [ ] Agent destroyed after TTL expires (via cleanup job)
- [ ] Second test build without keep-alive (immediate destroy)

---

## 🔍 Verification Commands

```bash
# 1. Check gopass secrets are stored
gopass ls hetzner/

# 2. Test Hetzner API access
curl -H "Authorization: Bearer $(gopass show hetzner/jenkins-agent-api-token)" \
     https://api.hetzner.cloud/v1/ssh_keys

# 3. Verify Headscale is accessible
ssh edge-01 'podman exec headscale headscale nodes list'

# 4. Check if Jenkins can reach Headscale
ssh build-01 'ssh edge-01 "podman exec headscale headscale nodes list"'

# 5. List active Hetzner VMs (should be empty initially)
hcloud server list --selector role=jenkins-agent

# 6. Check Ansible playbook is accessible
ssh build-01 'ls -la /var/jenkins_home/ansible/configure-jenkins-agent.yml'
```

---

## 📊 Cost Monitoring

After first test, monitor costs:

```bash
# List all jenkins-agent VMs
hcloud server list --selector role=jenkins-agent

# Check TTL labels
hcloud server list --selector role=jenkins-agent -o json | jq '.[] | {name, labels}'

# Estimate monthly cost
# (Number of builds) × (Average build time in hours) × (VM hourly rate)
# Example: 50 builds × 0.5 hours × €0.009 = €0.225/month
```

---

## 🛑 Rollback Plan

If testing fails and you need to clean up:

```bash
# 1. Destroy all jenkins-agent VMs
hcloud server list --selector role=jenkins-agent -o json | \
    jq -r '.[].id' | \
    xargs -I {} hcloud server delete {}

# 2. Remove nodes from Headscale
ssh edge-01 'podman exec headscale headscale nodes list --output json' | \
    jq -r '.[] | select(.name | startswith("jenkins-agent")) | .name' | \
    xargs -I {} ssh edge-01 "podman exec headscale headscale nodes delete {}"

# 3. Delete Jenkins agents
# Via Jenkins UI: Manage Jenkins → Manage Nodes → Delete offline agents

# 4. Remove library configuration
# Via Jenkins UI: Manage Jenkins → Configure System → Remove library
```

---

## 📝 Notes

- **Headscale API**: Currently using SSH + CLI instead of REST API (no API key configured yet)
- **Bootstrap URL**: Ansible uses IPv6 bootstrap URL for initial Headscale enrollment
- **SSH Certificates**: Agents get SSH host keys signed by step-ca automatically
- **Network**: All agent communication via Headscale mesh (100.64.0.0/10)
- **Cleanup**: TTL-based reaper runs every 15 minutes to destroy expired agents
- **Security**: Pre-auth keys are single-use with 1-hour expiry

---

## 🚀 Ready to Test!

When Jenkins is healthy, follow the steps above in order. Start with a test build using `KEEP_ALIVE=true` to verify the agent provisions correctly and you can SSH in for debugging if needed.

**Good luck!** 🎉
