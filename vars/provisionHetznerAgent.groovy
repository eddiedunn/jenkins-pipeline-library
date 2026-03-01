import com.pipeline.HetznerClient

/**
 * Provisions an ephemeral Jenkins agent on Hetzner Cloud.
 *
 * This pipeline step creates a VM, enrolls it in the Headscale mesh,
 * configures it with Ansible, and registers it as a Jenkins agent.
 *
 * @param config Map with keys:
 *   - vmSize: Hetzner server type (cx22, cx32, cx42, etc.) [REQUIRED]
 *   - label: Jenkins agent label for job targeting [REQUIRED]
 *   - keepAlive: Minutes to keep agent alive after job (default: 0 = destroy immediately)
 *   - debug: Keep agent on failure for debugging (default: false)
 *   - location: Hetzner datacenter (default: nbg1)
 *   - image: OS image (default: debian-13)
 *
 * @return Map with:
 *   - agentName: Jenkins agent name
 *   - meshIp: Headscale mesh IP address
 *   - publicIp: Hetzner public IPv4
 *   - serverId: Hetzner server ID (for cleanup)
 */
def call(Map config) {
    // Validate required parameters
    if (!config.vmSize) {
        error("vmSize is required (e.g., cx22, cx32, cx42)")
    }
    if (!config.label) {
        error("label is required for Jenkins agent targeting")
    }

    // Set defaults
    def keepAlive = config.keepAlive ?: 0
    def debug = config.debug ?: false
    def location = config.location ?: 'fsn1'
    def image = config.image ?: 'debian-12'
    def buildId = env.BUILD_ID ?: 'manual'
    def agentName = "jenkins-agent-${buildId}-${UUID.randomUUID().toString().take(8)}"

    echo "🚀 Provisioning Hetzner ephemeral agent"
    echo "   Name: ${agentName}"
    echo "   VM Size: ${config.vmSize}"
    echo "   Location: ${location}"
    echo "   Label: ${config.label}"
    echo "   Keep-Alive: ${keepAlive} minutes"
    echo "   Debug Mode: ${debug}"

    // Retrieve Hetzner API token from Jenkins credentials
    def hetznerToken = env.HETZNER_API_TOKEN
    if (!hetznerToken) {
        error("HETZNER_API_TOKEN environment variable not set. " +
              "Add Hetzner API token to Jenkins credentials.")
    }

    // Initialize Hetzner client
    def hetznerClient = new HetznerClient(
        apiToken: hetznerToken,
        sshKeyName: config.sshKeyName ?: 'jenkins-hetzner-provisioner'
    )

    def server = null
    def meshIp = null

    try {
        // 1. Create VM in Hetzner Cloud
        echo "📦 Creating VM in Hetzner Cloud..."
        server = hetznerClient.createServer(
            name: agentName,
            type: config.vmSize,
            image: image,
            location: location,
            labels: [
                role: 'jenkins-agent',
                build_id: buildId,
                ttl: calculateTTL(keepAlive),
                label: config.label
            ]
        )

        echo "✅ VM created: ${server.id} at ${server.publicIp}"

        // 2. Wait for SSH to become available
        echo "⏳ Waiting for SSH to become available..."
        timeout(time: 5, unit: 'MINUTES') {
            waitForSSH(server.publicIp)
        }
        echo "✅ SSH is available"

        // 3. Configure agent via Ansible (Headscale enrollment, SSH certs, Docker)
        echo "⚙️  Configuring agent via Ansible..."
        configureAgent(
            publicIp: server.publicIp,
            agentName: agentName
        )
        echo "✅ Agent configured"

        // 4. Register agent with Jenkins (using public IP - no mesh enrollment)
        echo "📝 Registering agent with Jenkins..."
        registerJenkinsAgent(
            name: agentName,
            publicIp: server.publicIp,
            serverId: server.id,
            label: config.label
        )
        echo "✅ Agent registered with Jenkins"

        // 6. Schedule cleanup if keepAlive > 0
        if (keepAlive > 0) {
            echo "⏰ Agent will be destroyed in ${keepAlive} minutes (TTL: ${calculateTTL(keepAlive)})"
        } else {
            echo "🧹 Agent will be destroyed immediately after job completion"
        }

        return [
            agentName: agentName,
            publicIp: server.publicIp,
            serverId: server.id
        ]

    } catch (Exception e) {
        echo "❌ Provisioning failed: ${e.message}"

        if (server && !debug) {
            echo "🧹 Destroying VM due to failure..."
            try {
                hetznerClient.destroyServer(server.id)
                echo "✅ VM destroyed"
            } catch (Exception cleanupError) {
                echo "⚠️  Failed to destroy VM: ${cleanupError.message}"
            }
        } else if (server && debug) {
            echo "⚠️  Debug mode enabled: VM kept alive at ${server.publicIp}"
            echo "   Server ID: ${server.id}"
            echo "   SSH: ssh root@${server.publicIp}"
        }

        throw e
    }
}

/**
 * Wait for SSH to become available on the VM.
 */
private void waitForSSH(String ip) {
    sh """
        set +e
        timeout 300 bash -c '
            while true; do
                ssh -i /var/jenkins_home/.ssh/jenkins-hetzner-provisioner \
                    -o StrictHostKeyChecking=no \
                    -o ConnectTimeout=5 \
                    -o BatchMode=yes \
                    root@${ip} "echo ready" 2>/dev/null
                if [ \$? -eq 0 ]; then
                    echo "SSH is ready"
                    exit 0
                fi
                echo "Waiting for SSH..."
                sleep 5
            done
        '
        exit_code=\$?
        if [ \$exit_code -ne 0 ]; then
            echo "SSH never became available"
            exit 1
        fi
    """
}

/**
 * Configure agent with Ansible (Headscale, SSH certs, Docker).
 */
private void configureAgent(Map config) {
    sh """
        ansible-playbook \
            -i '${config.publicIp},' \
            -e 'agent_name=${config.agentName}' \
            -e 'ansible_user=root' \
            --private-key=/var/jenkins_home/.ssh/jenkins-hetzner-provisioner \
            -e 'ansible_ssh_common_args=-oStrictHostKeyChecking=no' \
            /var/jenkins_home/ansible/configure-jenkins-agent.yml
    """
}

/**
 * Get mesh IP from Headscale by node name.
 */
private String getMeshIp(String agentName) {
    def output = sh(
        script: """
            ssh edge-01 "podman exec headscale headscale nodes list --output json" | \
            jq -r '.[] | select(.name=="${agentName}") | .ipAddresses[0]'
        """,
        returnStdout: true
    ).trim()

    if (!output || output == 'null') {
        error("Failed to get mesh IP for ${agentName}. Node may not have enrolled in Headscale.")
    }

    return output
}

/**
 * Register agent with Jenkins via XML configuration.
 */
private void registerJenkinsAgent(Map config) {
    // Use Jenkins Groovy API with fully qualified class names
    script {
        // Create SSH launcher
        def launcher = new hudson.plugins.sshslaves.SSHLauncher(
            config.publicIp,                                           // host
            22,                                                         // port
            'jenkins-hetzner-provisioner',                            // credentialsId
            null,                                                       // jvmOptions
            null,                                                       // javaPath
            null,                                                       // prefixStartSlaveCmd
            null,                                                       // suffixStartSlaveCmd
            null,                                                       // launchTimeoutSeconds
            3,                                                          // maxNumRetries
            30,                                                         // retryWaitTime
            new hudson.plugins.sshslaves.verifiers.NonVerifyingKeyVerificationStrategy() // sshHostKeyVerificationStrategy
        )

        // Create DumbSlave (permanent agent)
        // Store server ID in description for cleanup job
        def slave = new hudson.slaves.DumbSlave(
            config.name,                                                // name
            "/root",                                                    // remoteFS
            launcher                                                    // launcher
        )
        slave.setNodeDescription("Ephemeral Hetzner agent | Server ID: ${config.serverId} | IP: ${config.publicIp}")

        slave.setNumExecutors(2)
        slave.setMode(hudson.model.Node.Mode.EXCLUSIVE)
        slave.setLabelString(config.label)

        // Idle timeout: keep agent alive for 5 minutes after last build
        // This allows multiple builds to reuse the same agent, reducing VM churn
        slave.setRetentionStrategy(new hudson.slaves.RetentionStrategy.Demand(
            5,  // inDemandDelay: minutes to wait before taking agent offline after idle
            1   // idleDelay: minutes between idle checks
        ))

        // Add node to Jenkins
        jenkins.model.Jenkins.instance.addNode(slave)
    }
}

/**
 * Calculate TTL timestamp (milliseconds since epoch).
 */
private String calculateTTL(int keepAliveMinutes) {
    if (keepAliveMinutes <= 0) {
        return '0'
    }
    def ttl = System.currentTimeMillis() + (keepAliveMinutes * 60 * 1000)
    return ttl.toString()
}
