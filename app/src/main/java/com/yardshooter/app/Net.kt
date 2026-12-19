package com.yardshooter.app

import android.content.Context
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy

/**
 * Links the phones directly over Bluetooth / Wi-Fi Direct. No router, no internet,
 * no server.
 *
 * One phone hosts and up to five others join it, like spokes on a wheel. The
 * joiners only talk to the host; the host passes messages on to everyone else
 * (MainActivity does the passing on).
 */
class Net(context: Context, private val listener: Listener) {

    interface Listener {
        fun onNetStatus(text: String)

        /** Joiner: we are linked to the host. */
        fun onConnectedToHost()

        /** Joiner: the host went away. */
        fun onHostLost()

        /** Host: another phone joined. [endpoint] is the handle to send to it. */
        fun onPeerJoined(endpoint: String, name: String)

        /** Host: a phone dropped out. */
        fun onPeerLeft(endpoint: String)

        fun onMessage(from: String, msg: String)
    }

    private val client = Nearby.getConnectionsClient(context)
    private val strategy = Strategy.P2P_STAR
    private var myName = "Player"

    var isHost = false
        private set
    private var joining = false
    private var accepting = false
    private val peers = LinkedHashSet<String>()
    private val pendingNames = HashMap<String, String>()

    /** True when at least one other phone is linked. */
    val connected: Boolean
        get() = peers.isNotEmpty()

    private val payloadCallback = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            val bytes = payload.asBytes() ?: return
            listener.onMessage(endpointId, String(bytes, Charsets.UTF_8))
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) {}
    }

    private val lifecycle = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            if (isHost && (!accepting || peers.size >= MAX_PLAYERS - 1)) {
                // Game already running, or the room is full.
                client.rejectConnection(endpointId)
                return
            }
            pendingNames[endpointId] = info.endpointName
            if (!isHost) listener.onNetStatus("Connecting to ${info.endpointName}…")
            client.acceptConnection(endpointId, payloadCallback)
        }

        override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
            val name = pendingNames.remove(endpointId) ?: "Player"
            if (result.status.isSuccess) {
                peers.add(endpointId)
                if (isHost) {
                    listener.onPeerJoined(endpointId, name)
                } else {
                    joining = false
                    client.stopDiscovery()
                    listener.onConnectedToHost()
                }
            } else if (!isHost) {
                listener.onNetStatus("Couldn't connect (code ${result.status.statusCode}). Trying again…")
                if (joining) startDiscovery()
            }
        }

        override fun onDisconnected(endpointId: String) {
            if (!peers.remove(endpointId)) return
            if (isHost) listener.onPeerLeft(endpointId) else listener.onHostLost()
        }
    }

    private val discovery = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            if (peers.isNotEmpty()) return
            listener.onNetStatus("Found ${info.endpointName}'s game…")
            client.stopDiscovery()
            client.requestConnection(myName, endpointId, lifecycle)
                .addOnFailureListener { e ->
                    listener.onNetStatus("Couldn't connect: ${e.message}")
                    if (joining) startDiscovery()
                }
        }

        override fun onEndpointLost(endpointId: String) {}
    }

    /** Open a room. [name] is what the other phones will see you as. */
    fun host(name: String) {
        stop()
        myName = name
        isHost = true
        openRoom()
    }

    /** Host: let phones join (again, after a match). */
    fun openRoom() {
        if (!isHost || accepting) return
        accepting = true
        val options = AdvertisingOptions.Builder().setStrategy(strategy).build()
        client.startAdvertising(myName, SERVICE_ID, lifecycle, options)
            .addOnSuccessListener { listener.onNetStatus("Hosting. Everyone else taps Join.") }
            .addOnFailureListener { e ->
                accepting = false
                listener.onNetStatus("Couldn't host: ${e.message}")
            }
    }

    fun join(name: String) {
        stop()
        myName = name
        joining = true
        startDiscovery()
    }

    private fun startDiscovery() {
        val options = DiscoveryOptions.Builder().setStrategy(strategy).build()
        client.startDiscovery(SERVICE_ID, discovery, options)
            .addOnSuccessListener { listener.onNetStatus("Looking for a game nearby…") }
            .addOnFailureListener { e -> listener.onNetStatus("Couldn't search: ${e.message}") }
    }

    /** Host: the match has started, so nobody new may join. */
    fun closeRoom() {
        accepting = false
        client.stopAdvertising()
    }

    /** Sends to every linked phone, optionally skipping one (the phone the message came from). */
    fun sendToAll(msg: String, except: String? = null) {
        if (peers.isEmpty()) return
        val targets = if (except == null) peers.toList() else peers.filter { it != except }
        if (targets.isEmpty()) return
        client.sendPayload(targets, Payload.fromBytes(msg.toByteArray(Charsets.UTF_8)))
    }

    fun sendTo(endpoint: String, msg: String) {
        if (!peers.contains(endpoint)) return
        client.sendPayload(endpoint, Payload.fromBytes(msg.toByteArray(Charsets.UTF_8)))
    }

    fun stop() {
        joining = false
        accepting = false
        isHost = false
        peers.clear()
        pendingNames.clear()
        client.stopAdvertising()
        client.stopDiscovery()
        client.stopAllEndpoints()
    }

    companion object {
        private const val SERVICE_ID = "com.yardshooter.app.GAME"
        const val MAX_PLAYERS = 6
    }
}
