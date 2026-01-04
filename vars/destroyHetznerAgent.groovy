import com.pipeline.HetznerClient

/**
 * Destroys an ephemeral Hetzner agent and cleans up all resources.
 *
 * This step removes the agent from Jenkins, Headscale, and destroys
 * the VM in Hetzner Cloud.
 *
 * @param agent Map returned from provisionHetznerAgent containing:
 *   - agentName: Jenkins agent name
 *   - serverId: Hetzner server ID
 *   - meshIp: Headscale mesh IP (optional)
 *   - publicIp: Public IPv4 (optional)
 */
def call(Map agent) {
    if (!agent.agentName) {
        error("agent.agentName is required")
    }
    if (!agent.serverId) {
        error("agent.serverId is required")
    }

    echo "🧹 Destroying ephemeral agent: ${agent.agentName}"
    echo "   Server ID: ${agent.serverId}"
    if (agent.meshIp) {
        echo "   Mesh IP: ${agent.meshIp}"
    }

    def errors = []

    // 1. Remove from Jenkins
    try {
        echo "📝 Removing agent from Jenkins..."
        removeJenkinsAgent(agent.agentName)
        echo "✅ Agent removed from Jenkins"
    } catch (Exception e) {
        def msg = "Failed to remove Jenkins agent: ${e.message}"
        echo "⚠️  ${msg}"
        errors << msg
    }

    // 2. Remove from Headscale
    try {
        echo "🔗 Removing node from Headscale mesh..."
        removeFromHeadscale(agent.agentName)
        echo "✅ Node removed from Headscale"
    } catch (Exception e) {
        def msg = "Failed to remove Headscale node: ${e.message}"
        echo "⚠️  ${msg}"
        errors << msg
    }

    // 3. Destroy VM in Hetzner
    try {
        echo "💥 Destroying VM in Hetzner Cloud..."
        destroyHetznerVM(agent.serverId)
        echo "✅ VM destroyed"
    } catch (Exception e) {
        def msg = "Failed to destroy Hetzner VM: ${e.message}"
        echo "⚠️  ${msg}"
        errors << msg
    }

    if (errors) {
        echo "⚠️  Cleanup completed with ${errors.size()} error(s):"
        errors.each { echo "   - ${it}" }
    } else {
        echo "✅ Agent destroyed successfully"
    }
}

/**
 * Remove Jenkins agent via CLI.
 */
private void removeJenkinsAgent(String agentName) {
    def result = sh(
        script: """
            java -jar /var/jenkins_home/war/WEB-INF/lib/cli.jar \
                -s http://localhost:8080/ \
                -auth admin:\$(cat /var/jenkins_home/secrets/initialAdminPassword) \
                delete-node ${agentName} || true
        """,
        returnStatus: true
    )

    // Exit code 0 or 1 (node not found) are both acceptable
    if (result != 0 && result != 1) {
        throw new Exception("Jenkins CLI returned unexpected exit code: ${result}")
    }
}

/**
 * Remove node from Headscale mesh.
 */
private void removeFromHeadscale(String agentName) {
    def result = sh(
        script: """
            ssh edge-01 "podman exec headscale headscale nodes delete --identifier ${agentName}" || true
        """,
        returnStatus: true
    )

    // Best effort - don't fail if node doesn't exist
    if (result != 0) {
        echo "Note: Headscale node may have already been removed or never enrolled"
    }
}

/**
 * Destroy VM in Hetzner Cloud.
 */
private void destroyHetznerVM(Long serverId) {
    def hetznerToken = env.HETZNER_API_TOKEN
    if (!hetznerToken) {
        throw new Exception("HETZNER_API_TOKEN not set")
    }

    def hetznerClient = new HetznerClient(
        apiToken: hetznerToken,
        sshKeyName: 'jenkins-provisioner'  // Not used for deletion, but required by constructor
    )

    hetznerClient.destroyServer(serverId)
}
