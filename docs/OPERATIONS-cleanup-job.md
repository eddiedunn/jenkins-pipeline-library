# Operations Runbook: Cleanup Job for Offline Hetzner Agents

**Job Name**: `cleanup-offline-hetzner-agents`
**Purpose**: Automatically destroy Hetzner VMs when Jenkins agents go offline
**Schedule**: Every minute (`* * * * *`)
**Owner**: DevOps / Platform Team

---

## Overview

### What It Does

This job implements Phase 2 of the ephemeral agent lifecycle:

```
Build Completes
    ↓
Agent IDLE (5 min) ← Phase 1: RetentionStrategy.Demand
    ↓
Jenkins marks agent OFFLINE
    ↓
Cleanup job detects offline agent ← Phase 2: This Job
    ↓
Destroys Hetzner VM via API
    ↓
Removes agent from Jenkins
```

### Why It's Needed

**Problem**: Jenkins `RetentionStrategy.Demand` only changes agent status to "offline" - it does NOT destroy the underlying Hetzner VM.

**Without this job**: VMs accumulate, costing ~€0.019/hour each.

**With this job**: VMs destroyed within 1 minute of going offline.

---

## Job Configuration

### Jenkins Pipeline

**Location**: https://jenkins.your-domain.example.com/job/cleanup-offline-hetzner-agents/

**Source**: `examples/cleanup-offline-agents.jenkinsfile`

```groovy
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
}
```

### Required Credentials

**Credential ID**: `hetzner-api-token`
- **Type**: Secret text
- **Scope**: GLOBAL
- **Value**: Hetzner Cloud API token
- **Location**: Manage Jenkins → Credentials → System → Global credentials

### Parameters

- **None** (runs automatically)

### Execution Frequency

- **Cron**: `* * * * *` (every minute)
- **Typical runtime**: 5-10 seconds (no agents) or 15-30 seconds (with cleanup)
- **Max timeout**: 2 minutes

---

## Normal Operations

### Expected Behavior

**Scenario 1: No offline agents**
```
[Cleanup Offline Agents]
🔍 Scanning for offline ephemeral agents...
✅ No offline agents to cleanup
🎉 Cleanup scan complete

Duration: ~5 seconds
```

**Scenario 2: One offline agent**
```
[Cleanup Offline Agents]
🔍 Scanning for offline ephemeral agents...
Found 1 offline agent(s) to cleanup:
  - jenkins-agent-27-ea0695e5 (Server ID: 116720574)
🧹 Cleaning up agent: jenkins-agent-27-ea0695e5
  ├─ Destroying Hetzner VM 116720574...
  ├─ ✅ VM destroyed (HTTP 200)
  └─ Removing agent from Jenkins...
     ✅ Agent removed from Jenkins
✅ Cleanup complete for jenkins-agent-27-ea0695e5
🎉 Cleanup scan complete

Duration: ~15 seconds
```

**Scenario 3: Multiple offline agents**
```
Found 3 offline agent(s) to cleanup:
  - jenkins-agent-24-100b7dd8 (Server ID: 116719943)
  - jenkins-agent-26-07fc7923 (Server ID: 116720346)
  - jenkins-agent-27-ea0695e5 (Server ID: 116720574)
[... cleanup each sequentially ...]

Duration: ~30 seconds
```

### Health Checks

**Daily Check** (Automated - should be green):
1. Job ran in last hour: ✅
2. No failures in last 10 builds: ✅
3. Build history shows regular executions: ✅

**Weekly Audit**:
```bash
# Check for orphaned VMs
TOKEN=$(gopass show infrastructure/hetzner/api-token)
curl -H "Authorization: Bearer $TOKEN" https://api.hetzner.cloud/v1/servers | \
  jq '.servers[] | select(.name | startswith("jenkins-agent-")) | {id, name, created}'

# Expected: Empty list (or very recent VMs < 10 minutes old)
```

---

## Troubleshooting

### Job Not Running

**Symptom**: No builds in last hour

**Diagnosis**:
```bash
# Check job exists
ssh build-01 "curl -s 'http://localhost:3333/job/cleanup-offline-hetzner-agents/api/json' \
  --user 'your-jenkins-user:$(gopass show jenkins/vps/users/your-jenkins-user/api-token)'" | jq '.name'

# Check cron trigger
ssh build-01 "curl -s 'http://localhost:3333/job/cleanup-offline-hetzner-agents/config.xml' \
  --user 'your-jenkins-user:$(gopass show jenkins/vps/users/your-jenkins-user/api-token)'" | grep -A 2 "TimerTrigger"
```

**Fixes**:
1. **Job disabled**: Go to job page, click "Enable"
2. **Cron invalid**: Update trigger to `* * * * *`
3. **Jenkins restart needed**: `ssh build-01 'systemctl restart jenkins'`

---

### Job Failing Consistently

**Symptom**: Red builds, error in console

**Common Errors**:

#### Error 1: Missing Credential

```
Error: Could not find credentials entry with ID 'hetzner-api-token'
```

**Fix**:
```bash
# Recreate credential
HETZNER_TOKEN=$(gopass show infrastructure/hetzner/api-token)
ssh build-01 "cat > /tmp/create-cred.groovy <<'GROOVY'
import jenkins.model.Jenkins
import com.cloudbees.plugins.credentials.*
import org.jenkinsci.plugins.plaincredentials.impl.StringCredentialsImpl

def store = Jenkins.instance.getExtensionList('com.cloudbees.plugins.credentials.SystemCredentialsProvider')[0].getStore()
def credentials = new StringCredentialsImpl(
    com.cloudbees.plugins.credentials.CredentialsScope.GLOBAL,
    'hetzner-api-token',
    'Hetzner Cloud API Token',
    hudson.util.Secret.fromString('$HETZNER_TOKEN')
)
store.addCredentials(com.cloudbees.plugins.credentials.domains.Domain.global(), credentials)
GROOVY

curl -X POST 'http://localhost:3333/manage/scriptText' \
  --user 'your-jenkins-user:$(gopass show jenkins/vps/users/your-jenkins-user/api-token)' \
  --data-urlencode \"script@/tmp/create-cred.groovy\"
"
```

#### Error 2: Script Security Rejection

```
org.jenkinsci.plugins.scriptsecurity.sandbox.RejectedAccessException:
Scripts not permitted to use method jenkins.model.Jenkins getInstance
```

**Fix**:
1. Go to: Manage Jenkins → In-process Script Approval
2. Find pending signatures
3. Click "Approve" for each

**Common Signatures to Approve**:
- `method jenkins.model.Jenkins getInstance`
- `method jenkins.model.Jenkins getNode java.lang.String`
- `method jenkins.model.Jenkins removeNode hudson.model.Node`
- `method hudson.model.Node getNodeDescription`

#### Error 3: Hetzner API Rate Limit

```
{"error":{"message":"Rate limit exceeded","code":"rate_limit_exceeded"}}
```

**Temporary Fix**:
```groovy
// Add delay between deletions (in cleanupOfflineHetznerAgents.groovy)
offlineAgents.each { agent ->
    // ... cleanup code ...
    sleep(5000)  // 5 second delay
}
```

**Permanent Fix**: Hetzner rate limit is very high (3600 req/hour), this shouldn't happen in normal use.

---

### VMs Not Being Destroyed

**Symptom**: Job runs successfully but VMs still exist in Hetzner

**Diagnosis**:
```bash
# Check if agents are actually offline
ssh build-01 "curl -s 'http://localhost:3333/computer/api/json?tree=computer[displayName,offline]' \
  --user 'your-jenkins-user:$(gopass show jenkins/vps/users/your-jenkins-user/api-token)'" | \
  jq '.computer[] | select(.displayName | startswith("jenkins-agent-"))'

# Check agent descriptions for server IDs
ssh build-01 "curl -s 'http://localhost:3333/computer/jenkins-agent-XX-XXXXXXXX/api/json?tree=description' \
  --user 'your-jenkins-user:$(gopass show jenkins/vps/users/your-jenkins-user/api-token)'" | jq .
```

**Common Causes**:

1. **Agents not marked offline yet**
   - Wait 5 more minutes (idle timeout)
   - Check RetentionStrategy: should be `Demand(5, 1)`

2. **Server ID missing from description**
   - Old agents provisioned before this feature
   - Manual cleanup required:
     ```bash
     TOKEN=$(gopass show infrastructure/hetzner/api-token)
     curl -X DELETE -H "Authorization: Bearer $TOKEN" \
       "https://api.hetzner.cloud/v1/servers/SERVER_ID"
     ```

3. **Hetzner API error**
   - Check build console for HTTP error codes
   - Verify token: `gopass show infrastructure/hetzner/api-token`
   - Test API manually:
     ```bash
     TOKEN=$(gopass show infrastructure/hetzner/api-token)
     curl -H "Authorization: Bearer $TOKEN" https://api.hetzner.cloud/v1/servers
     ```

---

## Manual Operations

### Trigger Job Manually

```bash
ssh build-01 "curl -X POST 'http://localhost:3333/job/cleanup-offline-hetzner-agents/build' \
  --user 'your-jenkins-user:$(gopass show jenkins/vps/users/your-jenkins-user/api-token)'"
```

### Cleanup Specific VM

```bash
# 1. Find server ID
TOKEN=$(gopass show infrastructure/hetzner/api-token)
curl -H "Authorization: Bearer $TOKEN" https://api.hetzner.cloud/v1/servers | \
  jq '.servers[] | select(.name == "jenkins-agent-XX-XXXXXXXX")'

# 2. Delete VM
curl -X DELETE -H "Authorization: Bearer $TOKEN" \
  "https://api.hetzner.cloud/v1/servers/SERVER_ID"

# 3. Remove from Jenkins
ssh build-01 "cat > /tmp/remove-agent.groovy <<'GROOVY'
def node = jenkins.model.Jenkins.instance.getNode('jenkins-agent-XX-XXXXXXXX')
if (node) {
    jenkins.model.Jenkins.instance.removeNode(node)
    println('Agent removed')
}
GROOVY

curl -X POST 'http://localhost:3333/manage/scriptText' \
  --user 'your-jenkins-user:$(gopass show jenkins/vps/users/your-jenkins-user/api-token)' \
  --data-urlencode \"script@/tmp/remove-agent.groovy\"
"
```

### Cleanup All Orphaned VMs

**Use Case**: After system outage or cleanup job downtime

```bash
#!/usr/bin/env bash
# cleanup-all-orphaned-vms.sh

TOKEN=$(gopass show infrastructure/hetzner/api-token)
JENKINS_TOKEN=$(gopass show jenkins/vps/users/your-jenkins-user/api-token)

echo "🔍 Finding all jenkins-agent VMs..."
curl -s -H "Authorization: Bearer $TOKEN" https://api.hetzner.cloud/v1/servers | \
  jq -r '.servers[] | select(.name | startswith("jenkins-agent-")) | "\(.id) \(.name)"' | \
  while read id name; do
    echo "🧹 Destroying: $name (ID: $id)"

    # Delete from Hetzner
    curl -s -X DELETE -H "Authorization: Bearer $TOKEN" \
      "https://api.hetzner.cloud/v1/servers/$id"

    # Remove from Jenkins
    ssh build-01 "curl -s -X POST 'http://localhost:3333/manage/scriptText' \
      --user 'your-jenkins-user:$JENKINS_TOKEN' \
      --data-urlencode \"script=jenkins.model.Jenkins.instance.removeNode(jenkins.model.Jenkins.instance.getNode('$name'))\""

    echo "✅ Cleaned up $name"
    sleep 2  # Rate limiting
  done

echo "🎉 Cleanup complete"
```

---

## Monitoring & Alerts

### Metrics to Track

1. **Build Success Rate**
   - Target: > 98%
   - Alert if < 90% over 1 hour

2. **Average Cleanup Count**
   - Track: agents cleaned per run
   - Alert if > 10 (possible leak)

3. **Execution Time**
   - Normal: 5-30 seconds
   - Alert if > 90 seconds

4. **Orphaned VM Count** (Weekly check)
   - Target: 0
   - Alert if > 3

### Alert Conditions

**CRITICAL**:
- Job disabled
- > 5 consecutive failures
- > 10 orphaned VMs detected

**WARNING**:
- 1-2 failures in last hour
- Execution time > 60 seconds
- > 3 orphaned VMs

---

## Runbook History

| Date | Change | Author |
|------|--------|--------|
| 2026-01-04 | Initial creation | Principal Polyglot Automation Architect |

---

## Related Documentation

- [TROUBLESHOOTING.md](./TROUBLESHOOTING.md) - General troubleshooting
- [ADR-001-no-mesh-enrollment.md](./ADR-001-no-mesh-enrollment.md) - Architecture decisions
- [CHANGELOG-2026-01-04.md](./CHANGELOG-2026-01-04.md) - Implementation details
- Jenkins job: https://jenkins.your-domain.example.com/job/cleanup-offline-hetzner-agents/
