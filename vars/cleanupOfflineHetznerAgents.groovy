#!/usr/bin/env groovy

/**
 * Cleanup job for offline Hetzner ephemeral agents.
 *
 * This job should run every minute via Jenkins cron trigger.
 * It finds offline agents, destroys their Hetzner VMs, and removes them from Jenkins.
 *
 * Usage in Jenkinsfile:
 * ```
 * @Library('jenkins-pipeline-library') _
 *
 * cleanupOfflineHetznerAgents()
 * ```
 */
def call() {
    // Get Hetzner API token from credentials
    withCredentials([string(credentialsId: 'hetzner-api-token', variable: 'HETZNER_API_TOKEN')]) {
        script {
            def jenkins = jenkins.model.Jenkins.instance
            def offlineAgents = []

            echo "🔍 Scanning for offline ephemeral agents..."

            // Find all offline agents that start with "jenkins-agent-"
            jenkins.computers.each { computer ->
                def node = computer.node
                if (node && node.getNodeName().startsWith('jenkins-agent-')) {
                    if (computer.isOffline()) {
                        def description = node.getNodeDescription() ?: ""
                        def match = (description =~ /Server ID: (\d+)/)

                        if (match) {
                            def serverId = match[0][1]
                            offlineAgents << [
                                name: node.getNodeName(),
                                serverId: serverId,
                                description: description
                            ]
                        }
                    }
                }
            }

            if (offlineAgents.isEmpty()) {
                echo "✅ No offline agents to cleanup"
                return
            }

            echo "Found ${offlineAgents.size()} offline agent(s) to cleanup:"
            offlineAgents.each { agent ->
                echo "  - ${agent.name} (Server ID: ${agent.serverId})"
            }

            // Cleanup each offline agent
            offlineAgents.each { agent ->
                try {
                    echo "🧹 Cleaning up agent: ${agent.name}"

                    // 1. Destroy Hetzner VM
                    echo "  ├─ Destroying Hetzner VM ${agent.serverId}..."
                    def response = sh(
                        script: """
                            curl -s -X DELETE \
                                -H 'Authorization: Bearer ${HETZNER_API_TOKEN}' \
                                'https://api.hetzner.cloud/v1/servers/${agent.serverId}' \
                                -w '\\n%{http_code}'
                        """,
                        returnStdout: true
                    ).trim()

                    def lines = response.split('\n')
                    def httpCode = lines[-1]

                    if (httpCode == '200' || httpCode == '204' || httpCode == '404') {
                        echo "  ├─ ✅ VM destroyed (HTTP ${httpCode})"
                    } else {
                        echo "  ├─ ⚠️  VM destroy returned HTTP ${httpCode}"
                    }

                    // 2. Remove agent from Jenkins
                    echo "  └─ Removing agent from Jenkins..."
                    def node = jenkins.getNode(agent.name)
                    if (node) {
                        jenkins.removeNode(node)
                        echo "     ✅ Agent removed from Jenkins"
                    }

                    echo "✅ Cleanup complete for ${agent.name}"

                } catch (Exception e) {
                    echo "❌ Failed to cleanup ${agent.name}: ${e.message}"
                }
            }

            echo "🎉 Cleanup scan complete"
        }
    }
}
