package com.pipeline

import groovy.json.JsonSlurper
import groovy.json.JsonOutput

/**
 * Hetzner Cloud API client for provisioning ephemeral Jenkins agents.
 *
 * This client provides a minimal interface to Hetzner Cloud for creating
 * and destroying VMs. It's designed to be portable and simple.
 */
class HetznerClient implements Serializable {
    String apiToken
    String sshKeyName = 'jenkins-hetzner-provisioner@your-org'

    private static final String API_BASE = 'https://api.hetzner.cloud/v1'

    /**
     * Create a new server in Hetzner Cloud.
     *
     * @param config Map with keys:
     *   - name: Server hostname
     *   - type: Server type (cx22, cx32, cx42, etc.)
     *   - image: OS image name (e.g., debian-13)
     *   - location: Datacenter location (nbg1, fsn1, hel1)
     *   - labels: Map of labels for resource tagging
     *
     * @return Map with:
     *   - id: Server ID (for deletion)
     *   - publicIp: Public IPv4 address
     *   - publicIpv6: Public IPv6 address
     */
    Map createServer(Map config) {
        validateConfig(config, ['name', 'type', 'image', 'location'])

        def sshKeyId = getSshKeyId(sshKeyName)

        def payload = [
            name: config.name,
            server_type: config.type,
            image: config.image,
            location: config.location,
            ssh_keys: [sshKeyId],
            labels: config.labels ?: [:],
            start_after_create: true,
            public_net: [
                enable_ipv4: true,
                enable_ipv6: true
            ]
        ]

        def response = httpPost("${API_BASE}/servers", payload)

        if (!response.server) {
            throw new Exception("Failed to create server: ${response}")
        }

        return [
            id: response.server.id,
            publicIp: response.server.public_net.ipv4.ip,
            publicIpv6: response.server.public_net.ipv6?.ip
        ]
    }

    /**
     * Delete a server by ID.
     *
     * @param serverId Hetzner server ID (Long)
     */
    void destroyServer(Long serverId) {
        httpDelete("${API_BASE}/servers/${serverId}")
    }

    /**
     * List all servers, optionally filtered by label selector.
     *
     * @param labelSelector Optional label selector (e.g., "role=jenkins-agent")
     * @return List of server maps with id, name, labels, publicIp
     */
    List<Map> listServers(String labelSelector = null) {
        def url = "${API_BASE}/servers"
        if (labelSelector) {
            url += "?label_selector=${URLEncoder.encode(labelSelector, 'UTF-8')}"
        }

        def response = httpGet(url)

        return response.servers.collect { server ->
            [
                id: server.id,
                name: server.name,
                labels: server.labels,
                publicIp: server.public_net.ipv4.ip,
                status: server.status
            ]
        }
    }

    /**
     * Get SSH key ID by name from Hetzner account.
     *
     * @param keyName SSH key name as configured in Hetzner Cloud
     * @return SSH key ID (Long)
     */
    private Long getSshKeyId(String keyName) {
        def response = httpGet("${API_BASE}/ssh_keys")
        def key = response.ssh_keys.find { it.name == keyName }

        if (!key) {
            throw new Exception("SSH key '${keyName}' not found in Hetzner Cloud account. " +
                              "Please upload the key via the Hetzner Cloud Console.")
        }

        return key.id
    }

    /**
     * HTTP POST request to Hetzner API.
     */
    private Map httpPost(String url, Map body) {
        def conn = new URL(url).openConnection() as HttpURLConnection
        conn.setRequestMethod('POST')
        conn.setRequestProperty('Authorization', "Bearer ${apiToken}")
        conn.setRequestProperty('Content-Type', 'application/json')
        conn.setDoOutput(true)
        conn.setConnectTimeout(30000)
        conn.setReadTimeout(30000)

        def requestBody = JsonOutput.toJson(body)
        def outputStream = conn.getOutputStream()
        outputStream.write(requestBody.getBytes('UTF-8'))
        outputStream.flush()
        outputStream.close()

        if (conn.responseCode != 201) {
            def error = conn.errorStream ? conn.errorStream.text : 'Unknown error'
            throw new Exception("Hetzner API POST failed: ${conn.responseCode} - ${error}")
        }

        return new JsonSlurper().parseText(conn.inputStream.text)
    }

    /**
     * HTTP GET request to Hetzner API.
     */
    private Map httpGet(String url) {
        def conn = new URL(url).openConnection() as HttpURLConnection
        conn.setRequestMethod('GET')
        conn.setRequestProperty('Authorization', "Bearer ${apiToken}")
        conn.setConnectTimeout(30000)
        conn.setReadTimeout(30000)

        if (conn.responseCode != 200) {
            def error = conn.errorStream ? conn.errorStream.text : 'Unknown error'
            throw new Exception("Hetzner API GET failed: ${conn.responseCode} - ${error}")
        }

        return new JsonSlurper().parseText(conn.inputStream.text)
    }

    /**
     * HTTP DELETE request to Hetzner API.
     */
    private void httpDelete(String url) {
        def conn = new URL(url).openConnection() as HttpURLConnection
        conn.setRequestMethod('DELETE')
        conn.setRequestProperty('Authorization', "Bearer ${apiToken}")
        conn.setConnectTimeout(30000)
        conn.setReadTimeout(30000)

        if (conn.responseCode != 204) {
            def error = conn.errorStream ? conn.errorStream.text : 'Unknown error'
            throw new Exception("Hetzner API DELETE failed: ${conn.responseCode} - ${error}")
        }
    }

    /**
     * Validate required config keys are present.
     */
    private void validateConfig(Map config, List<String> requiredKeys) {
        def missing = requiredKeys.findAll { !config.containsKey(it) }
        if (missing) {
            throw new IllegalArgumentException("Missing required config keys: ${missing}")
        }
    }
}
