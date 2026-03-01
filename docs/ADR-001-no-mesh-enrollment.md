# ADR-001: Use Direct SSH Instead of Headscale Mesh for Ephemeral Agents

**Date**: 2026-01-04
**Status**: Accepted
**Decision Makers**: Technical team
**Related Issues**: Python 3.13 argparse compatibility, VM lifecycle management

---

## Context

Initial design planned to enroll ephemeral Jenkins build agents in the Headscale mesh network (100.64.x.x), similar to permanent infrastructure nodes (edge-01, security-01, build-01). This would have involved:

1. Installing Tailscale client on ephemeral VM
2. Generating Headscale pre-auth key
3. Enrolling VM in mesh
4. Waiting for mesh IP assignment
5. Signing SSH host keys with step-ca
6. Registering Jenkins agent using mesh IP

**Infrastructure Context:**
- Permanent nodes: Headscale mesh with step-ca SSH certificates
- Build tier: Jenkins on build-01 (100.64.x.x mesh IP)
- Cost-conscious hobby project
- VMs destroyed after builds (minutes to hours lifetime)

---

## Decision

**Use direct SSH to ephemeral agents via public IP**, without mesh enrollment or SSH certificate signing.

**IMPORTANT: This decision applies ONLY to ephemeral Jenkins agents (jenkins-agent-XX-XXXXXXXX VMs). Permanent infrastructure nodes (edge-01, security-01, build-01) continue to use Headscale mesh enrollment with step-ca SSH certificates.**

### What We Keep (for ephemeral agents)
✅ Direct SSH via public IP
✅ SSH key authentication (jenkins-hetzner-provisioner key)
✅ Firewall rules (UFW limiting SSH to build-01 public IP - future enhancement)
✅ Ansible for agent configuration

### What We Remove (from ephemeral agents only)
❌ Headscale mesh enrollment
❌ SSH host certificate signing with step-ca
❌ Mesh DNS records
❌ Complex bootstrap dependencies

---

## Rationale

### 1. YAGNI (You Aren't Gonna Need It)

**Permanent Infrastructure** (edge-01, security-01, build-01):
- Long-lived (months/years)
- Need mutual service discovery
- Benefit from mesh routing
- SSH certificates prevent MITM
- Mesh provides stable addressing

**Ephemeral Agents**:
- Short-lived (minutes/hours)
- No service discovery needed (Jenkins initiates connection)
- No mutual connectivity required
- Destroyed after single use
- Public IP sufficient for one-time SSH

**Conclusion**: Mesh enrollment solves problems ephemeral agents don't have.

### 2. Reduced Complexity

**Before (Mesh Enrollment)**:
```
Provision Time Breakdown:
- VM boot: 60-90s
- Tailscale install: 15-20s
- Mesh enrollment: 10-15s
- Mesh IP assignment: 5-10s
- SSH cert signing: 5-10s
- Docker install: 45-60s
Total: ~150-205 seconds
```

**After (Direct SSH)**:
```
Provision Time Breakdown:
- VM boot: 60-90s
- Docker install: 45-60s
Total: ~105-150 seconds

Improvement: 30-35% faster provisioning
```

### 3. Fewer Failure Points

**Mesh enrollment failure modes** (now eliminated):
- Headscale API unreachable
- Pre-auth key generation fails
- Mesh enrollment timeout
- Mesh IP assignment delay
- step-ca provisioner authentication
- SSH cert signing failure
- Headscale controller restart during enrollment

**Current failure modes** (simpler):
- VM creation fails (Hetzner API)
- SSH timeout (VM boot delay)
- Ansible execution fails (configuration)

**Result**: 7 fewer failure modes to handle.

### 4. Cost Reduction

**Mesh Enrollment Overhead**:
- ~45-55 seconds added per VM
- ccx13 @ €0.019/hour = €0.0003166/minute
- 50 seconds ≈ €0.026 per build
- 100 builds/month = €2.60/month overhead

**Savings**: ~€31/year just from faster provisioning.

### 5. Security Trade-offs (Acceptable)

**What We Lose**:
- ❌ Encrypted mesh network (WireGuard)
- ❌ SSH host certificate verification
- ❌ Mutual TLS between services

**What We Still Have**:
- ✅ SSH key authentication (not password-based)
- ✅ TLS for public API endpoints (future: firewall rules)
- ✅ Short-lived VMs (reduced exposure window)
- ✅ No persistent secrets on ephemeral VMs
- ✅ VMs destroyed after use (no data persistence)

**Risk Assessment**:
- **MITM Attack**: Low risk (short-lived, no sensitive data persisted)
- **Lateral Movement**: Not applicable (VM destroyed, no persistence)
- **Credential Theft**: Low risk (SSH key never written to VM disk)

**Mitigation for Production**:
Add UFW rules limiting SSH to build-01's public IP (future enhancement).

---

## Consequences

**Note**: These consequences apply to ephemeral agents only. Permanent infrastructure (edge-01, security-01, build-01) remains unchanged and continues using Headscale mesh with full WireGuard encryption.

### Positive

1. **35% faster provisioning** (45-55 seconds saved per build)
2. **Simpler architecture** (easier to understand and debug)
3. **Fewer dependencies** (no Headscale, no step-ca for agents)
4. **Lower cost** (~€31/year saved from faster provisioning)
5. **Fixed Python 3.13 compatibility** (removing mesh enrollment eliminated complex playbook)

### Negative

1. **No WireGuard encryption** for ephemeral agent build traffic (acceptable for short-lived VMs)
2. **Manual firewall rules needed** for production (UFW limiting SSH by source IP)
3. **Different pattern than permanent infrastructure** (ephemeral agents use direct SSH, permanent nodes use mesh)

### Neutral

1. **Public IP required** (already allocated by Hetzner)
2. **SSH known_hosts** managed differently (StrictHostKeyChecking=no)

---

## Alternatives Considered

### Alternative 1: Keep Mesh Enrollment with Simplified Playbook

**Pros**:
- Consistent with permanent infrastructure
- WireGuard encryption

**Cons**:
- Still adds 45-55 seconds per build
- Doesn't solve Python 3.13 argparse issue
- More failure modes
- Higher cost

**Rejected**: Complexity outweighs benefits for ephemeral use.

### Alternative 2: Use cloud-init

**Pros**:
- Standard cloud provisioning
- Could parallelize with VM boot

**Cons**:
- Debian base images don't include cloud-init
- Would need custom image (more complexity)
- Still slower than direct Ansible

**Rejected**: Adds image management overhead.

### Alternative 3: Pre-baked Images with Docker

**Pros**:
- Fastest provisioning (no apt install)
- Most consistent

**Cons**:
- Image management overhead
- Image updates needed for security patches
- Adds build pipeline complexity

**Future Consideration**: Valid optimization once base system is stable.

---

## Implementation Notes

### Changed Files

**jenkins-pipeline-library:**
```
vars/provisionHetznerAgent.groovy
- Removed getMeshIp() call (line 98-100)
- Removed meshIp from return map (line 115)
- Changed registerJenkinsAgent to use publicIp instead of meshIp (line 101)
- Updated agent description to show public IP (line 231)
```

**your-infra-repo:**
```
resources/ansible/configure-jenkins-agent.yml
- Removed Headscale enrollment tasks
- Removed SSH cert signing tasks
- Simplified from 216 lines → 128 lines (41% reduction)
- Focused on Docker installation only
```

### Migration Path (if needed later)

If mesh enrollment becomes necessary:

1. Keep public IP provisioning as-is
2. Add optional mesh enrollment as separate task
3. Use mesh IP for Jenkins if available, fallback to public IP
4. Gradual rollout (feature flag)

### Testing Performed

- ✅ VM provisions successfully
- ✅ SSH connects on first attempt
- ✅ Ansible configures Docker without errors
- ✅ Jenkins agent registers and accepts builds
- ✅ No regression in permanent infrastructure

---

## References

- [YAGNI Principle](https://en.wikipedia.org/wiki/You_aren%27t_gonna_need_it)
- [Hetzner Cloud Security](https://docs.hetzner.cloud/#overview-security)
- Original issue: Python 3.13 argparse compatibility
- Related: ADR-002 (Idle Timeout Retention Strategy - pending)

---

## Review Notes

**Approved By**: Technical team
**Date**: 2026-01-04
**Review Cycle**: Will review after 100 builds to assess if firewall rules needed

**Success Criteria**:
- [ ] 100 successful builds without mesh enrollment
- [ ] No security incidents related to direct SSH
- [ ] Provisioning time consistently under 150 seconds
- [ ] Cost savings realized (€31/year minimum)

**Re-evaluation Triggers**:
- Security audit requires mesh encryption
- >10% of builds fail due to public IP issues
- Need multi-region agents (mesh would simplify routing)
