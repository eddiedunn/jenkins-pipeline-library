# Troubleshooting Guide - Ephemeral Jenkins Agents

## Table of Contents
- [Ansible Issues](#ansible-issues)
- [VM Lifecycle Issues](#vm-lifecycle-issues)
- [Jenkins Agent Registration](#jenkins-agent-registration)
- [Networking & SSH](#networking--ssh)
- [Cost & Resource Management](#cost--resource-management)

---

## Ansible Issues

### Error: "A worker was found in a dead state"

**Symptom:**
```
PLAY [Configure Jenkins ephemeral agent] ***************************************

TASK [Gathering Facts] *********************************************************
[ERROR]: A worker was found in a dead state
```

**Root Cause:**
Python 3.13's stricter `argparse` module rejects SSH options with spaces after `-o`.

**Diagnosis:**
```bash
# Enable Ansible debug logging
ssh build-01 'podman exec jenkins bash -c "ANSIBLE_DEBUG=1 ANSIBLE_LOG_PATH=/tmp/ansible-debug.log ansible-playbook -i \"TARGET_IP,\" -e ansible_ssh_common_args=\"-o StrictHostKeyChecking=no\" /tmp/test.yml 2>&1; cat /tmp/ansible-debug.log"'

# Look for this in logs:
# argparse.ArgumentError: argument -o: expected one argument
```

**Solution:**
Remove space between `-o` and option name:

```groovy
// BROKEN:
ansible_ssh_common_args="-o StrictHostKeyChecking=no"

// FIXED:
ansible_ssh_common_args="-oStrictHostKeyChecking=no"
```

**Files to Check:**
- `vars/provisionHetznerAgent.groovy` (line ~185)
- Any custom playbook invocations

**Prevention:**
- Always use `-oOption=value` format (no spaces)
- Test with `ANSIBLE_DEBUG=1` when troubleshooting SSH issues
- Check Python version: `podman exec jenkins python3 --version`

---

### Error: "ansible-playbook: not found"

**Symptom:**
```
+ ansible-playbook -i 49.13.128.101, ...
ansible-playbook: not found
```

**Root Cause:**
Ansible not installed in Jenkins container.

**Diagnosis:**
```bash
ssh build-01 'podman exec jenkins which ansible-playbook'
# Should output: /usr/bin/ansible-playbook
```

**Solution:**
Ansible should be installed via Quadlet `ExecStartPost`:

```ini
# In roles/jenkins_dev/templates/jenkins.container.j2
ExecStartPost=/bin/sh -c '/usr/bin/podman exec --user root jenkins apt-get update -qq && /usr/bin/podman exec --user root jenkins apt-get install -y -qq ansible'
```

**Manual Fix (temporary):**
```bash
ssh build-01 'podman exec -u root jenkins apt-get update && podman exec -u root jenkins apt-get install -y ansible'
```

**Verification:**
```bash
ssh build-01 'podman exec jenkins ansible-playbook --version'
# Should show: ansible-playbook [core 2.19.4]
```

---

## VM Lifecycle Issues

### VMs Piling Up (Not Being Destroyed)

**Symptom:**
Multiple VMs running in Hetzner Cloud with names like `jenkins-agent-XX-XXXXXXXX` after builds complete.

**Root Cause:**
`RetentionStrategy.Demand` only marks agents as "offline" in Jenkins - it does NOT destroy the underlying VM.

**Understanding the Lifecycle:**
```
Build Completes
    ↓
Agent IDLE (5 minutes)
    ↓
Jenkins marks agent OFFLINE (RetentionStrategy.Demand)
    ↓
⚠️  VM STILL RUNNING ⚠️  ← Cleanup job needed here
    ↓
Cleanup job detects offline agent
    ↓
Destroys Hetzner VM via API
    ↓
Removes agent from Jenkins
```

**Diagnosis:**
```bash
# List all Hetzner VMs
TOKEN=$(gopass show infrastructure/hetzner/api-token)
curl -H "Authorization: Bearer $TOKEN" https://api.hetzner.cloud/v1/servers | \
  jq '.servers[] | select(.name | startswith("jenkins-agent-")) | {id, name, status, created}'

# Check offline agents in Jenkins
ssh build-01 "curl -s 'http://localhost:3333/computer/api/json?tree=computer[displayName,offline]' \
  --user 'your-jenkins-user:$(gopass show jenkins/vps/users/your-jenkins-user/api-token)'" | jq '.computer[] | select(.offline == true)'
```

**Solution:**
Ensure cleanup job is running:

```bash
# Check cleanup job exists
ssh build-01 "curl -s 'http://localhost:3333/job/cleanup-offline-hetzner-agents/api/json' \
  --user 'your-jenkins-user:$(gopass show jenkins/vps/users/your-jenkins-user/api-token)'" | jq '.name, .nextBuildNumber'

# Trigger manual cleanup
ssh build-01 "curl -X POST 'http://localhost:3333/job/cleanup-offline-hetzner-agents/build' \
  --user 'your-jenkins-user:$(gopass show jenkins/vps/users/your-jenkins-user/api-token)'"
```

**Manual Cleanup Script:**
```bash
#!/usr/bin/env bash
# cleanup-orphaned-vms.sh

TOKEN=$(gopass show infrastructure/hetzner/api-token)

echo "Fetching all jenkins-agent VMs..."
curl -s -H "Authorization: Bearer $TOKEN" https://api.hetzner.cloud/v1/servers | \
  jq -r '.servers[] | select(.name | startswith("jenkins-agent-")) | "\(.id) \(.name) \(.public_net.ipv4.ip)"' | \
  while read id name ip; do
    echo "Destroying: $name (ID: $id, IP: $ip)"
    curl -X DELETE -H "Authorization: Bearer $TOKEN" "https://api.hetzner.cloud/v1/servers/$id"
    echo ""
  done
```

---

### Agent Goes Offline Immediately After Registration

**Symptom:**
Agent registers in Jenkins but shows offline immediately, never connects.

**Common Causes:**

1. **SSH Key Mismatch**
   ```bash
   # Verify SSH key in Jenkins container
   ssh build-01 'podman exec jenkins cat /var/jenkins_home/.ssh/jenkins-hetzner-provisioner.pub'

   # Compare with Hetzner public key (ID: 105129190)
   TOKEN=$(gopass show infrastructure/hetzner/api-token)
   curl -H "Authorization: Bearer $TOKEN" https://api.hetzner.cloud/v1/ssh_keys/105129190 | jq '.ssh_key.public_key'
   ```

2. **Wrong Credential ID**
   ```groovy
   // In registerJenkinsAgent(), verify:
   credentialsId: 'jenkins-hetzner-provisioner'  // Must match Jenkins credential ID
   ```

3. **VM Not Ready Yet**
   - Debian 12 takes 60-90 seconds to boot and start SSH
   - Agent registration happens too early
   - Solution: Wait for SSH in provisionHetznerAgent before registration

**Diagnosis:**
```bash
# Check agent launcher logs
ssh build-01 "curl -s 'http://localhost:3333/computer/jenkins-agent-XX-XXXXXXXX/log' \
  --user 'your-jenkins-user:$(gopass show jenkins/vps/users/your-jenkins-user/api-token)'"
```

---

## Jenkins Agent Registration

### Error: "Scripts not permitted to use method"

**Symptom:**
```
org.jenkinsci.plugins.scriptsecurity.sandbox.RejectedAccessException:
Scripts not permitted to use method groovy.lang.GroovyObject invokeMethod
```

**Root Cause:**
Jenkins Script Security sandbox blocking method calls.

**Solution:**
Approve script in Jenkins:
1. Go to: Manage Jenkins → In-process Script Approval
2. Find the pending signature
3. Click "Approve"

**Prevention:**
Use Groovy API directly instead of dynamic invocations:
```groovy
// AVOID: Dynamic calls
destroyHetznerAgent(serverId)

// PREFER: Direct calls
def hetzner = new com.pipeline.HetznerClient(apiToken)
hetzner.destroyServer(serverId)
```

---

### Error: "import statements not allowed"

**Symptom:**
```
Unknown type: IMPORT at line: 211 column: 9
```

**Root Cause:**
Cannot use `import` statements inside `script{}` blocks in Jenkins Pipeline CPS.

**Solution:**
Use fully qualified class names:

```groovy
// BROKEN:
script {
    import hudson.plugins.sshslaves.*
    def launcher = new SSHLauncher(...)
}

// FIXED:
script {
    def launcher = new hudson.plugins.sshslaves.SSHLauncher(...)
}
```

---

## Networking & SSH

### SSH Connection Timeout to Fresh VM

**Symptom:**
```
Waiting for SSH...
Waiting for SSH...
(repeats for 5 minutes, then times out)
```

**Common Causes:**

1. **VM Still Booting**
   - Debian 12 takes 60-90 seconds to boot
   - Wait longer before SSH attempts

2. **Wrong SSH Key**
   ```bash
   # Test SSH manually from Jenkins container
   ssh build-01 'podman exec jenkins ssh -i /var/jenkins_home/.ssh/jenkins-hetzner-provisioner \
     -o StrictHostKeyChecking=no root@TARGET_IP "echo success"'
   ```

3. **Firewall Blocking**
   - Hetzner Cloud has no default firewall
   - Check if firewall rules were accidentally applied

**Diagnosis:**
```bash
# Check if VM is running
TOKEN=$(gopass show infrastructure/hetzner/api-token)
curl -H "Authorization: Bearer $TOKEN" https://api.hetzner.cloud/v1/servers/SERVER_ID | jq '.server.status'

# Test SSH from outside
ssh -i ~/.ssh/jenkins-hetzner-provisioner -o StrictHostKeyChecking=no root@TARGET_IP "echo success"
```

---

## Cost & Resource Management

### Unexpected High Costs

**Diagnosis:**
```bash
# List all running VMs with creation time
TOKEN=$(gopass show infrastructure/hetzner/api-token)
curl -H "Authorization: Bearer $TOKEN" https://api.hetzner.cloud/v1/servers | \
  jq '.servers[] | {id, name, type: .server_type.name, created, hourly_price: .server_type.prices[0].price_hourly.gross}'
```

**Common Causes:**
1. Cleanup job not running → VMs accumulate
2. Cleanup job failing → Check logs
3. Manual VM creation forgot to destroy

**Prevention:**
- Monitor cleanup job: `cleanup-offline-hetzner-agents`
- Set budget alerts in Hetzner Cloud console
- Weekly audit: Run manual cleanup script

---

## Quick Reference Commands

### Jenkins Container
```bash
# Access Jenkins container shell
ssh build-01 'podman exec -it jenkins bash'

# Check Ansible version
ssh build-01 'podman exec jenkins ansible-playbook --version'

# View Jenkins logs
ssh build-01 'journalctl -u jenkins.service -f'
```

### Hetzner API
```bash
# List all servers
TOKEN=$(gopass show infrastructure/hetzner/api-token)
curl -H "Authorization: Bearer $TOKEN" https://api.hetzner.cloud/v1/servers

# Destroy server
curl -X DELETE -H "Authorization: Bearer $TOKEN" https://api.hetzner.cloud/v1/servers/SERVER_ID
```

### Jenkins API
```bash
TOKEN=$(gopass show jenkins/vps/users/your-jenkins-user/api-token)

# List all computers (agents)
ssh build-01 "curl -s 'http://localhost:3333/computer/api/json' --user 'your-jenkins-user:$TOKEN'" | jq .

# Trigger cleanup job
ssh build-01 "curl -X POST 'http://localhost:3333/job/cleanup-offline-hetzner-agents/build' --user 'your-jenkins-user:$TOKEN'"

# Check build console
ssh build-01 "curl -s 'http://localhost:3333/job/test-ephemeral-agent/BUILD_NUM/consoleText' --user 'your-jenkins-user:$TOKEN'"
```

---

## Getting Help

**Check these in order:**

1. **Jenkins build logs** - Full console output
2. **Ansible debug logs** - Enable with `ANSIBLE_DEBUG=1`
3. **Jenkins system logs** - `journalctl -u jenkins.service`
4. **Hetzner API responses** - HTTP status codes and error messages
5. **This troubleshooting guide** - Common issues documented above

**Useful Links:**
- Hetzner Cloud API Docs: https://docs.hetzner.cloud/
- Jenkins Pipeline Syntax: https://www.jenkins.io/doc/book/pipeline/syntax/
- Ansible Documentation: https://docs.ansible.com/ansible/latest/
