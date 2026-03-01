# Setup Instructions

## Prerequisites

Before following these steps, ensure you have:
- A Hetzner Cloud account with an API token
- Jenkins installed and accessible
- SSH key pair for provisioning agents (generate with `ssh-keygen -t ed25519`)
- gopass or equivalent secret manager (optional, for storing credentials)

## Pipeline Library Structure
```
jenkins-pipeline-library/
├── vars/
│   ├── provisionHetznerAgent.groovy
│   └── destroyHetznerAgent.groovy
├── src/com/
│   └── HetznerClient.groovy
├── resources/ansible/
│   └── configure-jenkins-agent.yml
├── examples/
│   ├── sample-build-with-ephemeral-agent.jenkinsfile
│   └── cleanup-expired-agents.jenkinsfile
├── README.md
└── SETUP.md                               (this file)
```

---

## Steps

### Step 1: Generate and Upload SSH Key for Hetzner

```bash
# Generate a dedicated key pair for Jenkins agent provisioning
ssh-keygen -t ed25519 -C "jenkins-hetzner-provisioner" \
    -f ~/.ssh/jenkins-hetzner-provisioner

# Store private key in your secret manager (optional)
gopass insert hetzner/jenkins-provisioner-ssh-key < ~/.ssh/jenkins-hetzner-provisioner
gopass insert hetzner/jenkins-provisioner-ssh-key-pub < ~/.ssh/jenkins-hetzner-provisioner.pub
```

**Upload the public key via the Hetzner Cloud Console:**
1. Navigate to: https://console.hetzner.cloud/projects/YOUR_PROJECT/security/sshkeys
2. Click "Add SSH Key"
3. Name: `jenkins-hetzner-provisioner`
4. Paste the contents of `~/.ssh/jenkins-hetzner-provisioner.pub`
5. Save

### Step 2: Configure Jenkins Credentials

#### a. Hetzner API Token
1. Jenkins → Manage Jenkins → Credentials → System → Global credentials
2. Click "Add Credentials"
3. **Kind**: Secret text
4. **ID**: `hetzner-api-token`
5. **Secret**: Your Hetzner Cloud API token
6. **Description**: Hetzner Cloud API Token for ephemeral agents
7. Save

#### b. Jenkins Agent SSH Key
1. Click "Add Credentials" again
2. **Kind**: SSH Username with private key
3. **ID**: `jenkins-agent-ssh-key`
4. **Username**: `jenkins`
5. **Private Key**: Click "Enter directly"
6. Paste the contents of `~/.ssh/jenkins-hetzner-provisioner`
7. **Description**: SSH key for Jenkins ephemeral agents
8. Save

### Step 3: Install Jenkins SSH Slaves Plugin

```bash
ssh your-jenkins-server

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
    your-jenkins-server:/tmp/

ssh your-jenkins-server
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
   - **Name**: `pipeline-library`
   - **Default version**: `main`
   - **Load implicitly**: unchecked (explicit @Library required)
   - **Allow default version to be overridden**: checked
   - **Include @Library changes in job recent changes**: checked
   - **Retrieval method**: Modern SCM
   - **Source Code Management**: Git
   - **Project Repository**: `https://github.com/your-org/jenkins-pipeline-library.git`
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
6. Save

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

## Testing Checklist

- [ ] Hetzner SSH key uploaded and named `jenkins-hetzner-provisioner`
- [ ] Jenkins credentials configured (`hetzner-api-token`, `jenkins-agent-ssh-key`)
- [ ] SSH Slaves plugin installed
- [ ] Ansible playbook deployed to `/var/jenkins_home/ansible/`
- [ ] Shared library configured in Jenkins
- [ ] TTL cleanup job created and scheduled
- [ ] Test job created
- [ ] First test build successful (with keep-alive enabled)
- [ ] Agent connects to Jenkins and goes online
- [ ] Build executes successfully
- [ ] Agent destroyed after TTL expires (via cleanup job)
- [ ] Second test build without keep-alive (immediate destroy)

---

## Verification Commands

```bash
# 1. Test Hetzner API access
curl -H "Authorization: Bearer YOUR_HETZNER_API_TOKEN" \
     https://api.hetzner.cloud/v1/ssh_keys

# 2. List active Hetzner VMs (should be empty initially)
hcloud server list --selector role=jenkins-agent

# 3. Check Ansible playbook is accessible on Jenkins controller
ssh your-jenkins-server 'ls -la /var/jenkins_home/ansible/configure-jenkins-agent.yml'
```

---

## Cost Monitoring

After first test, monitor costs:

```bash
# List all jenkins-agent VMs
hcloud server list --selector role=jenkins-agent

# Check TTL labels
hcloud server list --selector role=jenkins-agent -o json | jq '.[] | {name, labels}'

# Estimate monthly cost
# (Number of builds) x (Average build time in hours) x (VM hourly rate)
```

---

## Rollback Plan

If testing fails and you need to clean up:

```bash
# 1. Destroy all jenkins-agent VMs
hcloud server list --selector role=jenkins-agent -o json | \
    jq -r '.[].id' | \
    xargs -I {} hcloud server delete {}

# 2. Delete Jenkins agents
# Via Jenkins UI: Manage Jenkins -> Manage Nodes -> Delete offline agents

# 3. Remove library configuration
# Via Jenkins UI: Manage Jenkins -> Configure System -> Remove library
```

---

## Notes

- **SSH Key Name**: The SSH key name in Hetzner must match the `sshKeyName` parameter passed to `provisionHetznerAgent` (defaults to `jenkins-hetzner-provisioner`)
- **Cleanup**: TTL-based reaper runs every 15 minutes to destroy expired agents
- **Security**: Pre-auth keys are single-use with 1-hour expiry
