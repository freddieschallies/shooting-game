package com.yardshooter.app

import android.content.Context
import android.os.Build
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
 * Links two phones directly over Bluetooth / Wi-Fi Direct. No router, no internet,
 * no server. One phone hosts, the other joins.
 *
 * First version: one opponent. The star layout is already the one that grows to
 * six players later.
 */
class Net(context: Context, private val listener: Listener) {

    interface Listener {
        fun onNetStatus(text: String)
        fun onPeerConnected(name: String)
        fun onPeerDisconnected()
        fun onMessage(msg: String)
    }

    private val client = Nearby.getConnectionsClient(context)
    private val strategy = Strategy.P2P_STAR
    private val myName: String = Build.MODEL ?: "Player"

    private var peerId: String? = null
    private var pendingName = "Player"
    private var joining = false

    private val payloadCallback = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            val bytes = payload.asBytes() ?: return
            listener.onMessage(String(bytes, Charsets.UTF_8))
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) {}
    }

    private val lifecycle = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            if (peerId != null) {
                // Already in a game: two phones only for now.
                client.rejectConnection(endpointId)
                return
            }
            pendingName = info.endpointName
            listener.onNetStatus("Connecting to $pendingName…")
            client.acceptConnection(endpointId, payloadCallback)
        }

        override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
            if (result.status.isSuccess) {
                peerId = endpointId
                joining = false
                client.stopAdvertising()
                client.stopDiscovery()
                listener.onPeerConnected(pendingName)
            } else {
                listener.onNetStatus("Couldn't connect (code ${result.status.statusCode}). Trying again…")
                if (joining) startDiscovery()
            }
        }

        override fun onDisconnected(endpointId: String) {
            if (endpointId == peerId) {
                peerId = null
                listener.onPeerDisconnected()
            }
        }
    }

    private val discovery = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            if (peerId != null) return
            listener.onNetStatus("Found ${info.endpointName}…")
            client.stopDiscovery()
            client.requestConnection(myName, endpointId, lifecycle)
                .addOnFailureListener { e ->
                    listener.onNetStatus("Couldn't connect: ${e.message}")
                    if (joining) startDiscovery()
                }
        }

        override fun onEndpointLost(endpointId: String) {}
    }

    fun host() {
        stop()
        val options = AdvertisingOptions.Builder().setStrategy(strategy).build()
        client.startAdvertising(myName, SERVICE_ID, lifecycle, options)
            .addOnSuccessListener { listener.onNetStatus("Hosting. Tap Join on the other phone.") }
            .addOnFailureListener { e -> listener.onNetStatus("Couldn't host: ${e.message}") }
    }

    fun join() {
        stop()
        joining = true
        startDiscovery()
    }

    private fun startDiscovery() {
        val options = DiscoveryOptions.Builder().setStrategy(strategy).build()
        client.startDiscovery(SERVICE_ID, discovery, options)
            .addOnSuccessListener { listener.onNetStatus("Looking for a game nearby…") }
            .addOnFailureListener { e -> listener.onNetStatus("Couldn't search: ${e.message}") }
    }

    val connected: Boolean
        get() = peerId != null

    fun send(msg: String) {
        val id = peerId ?: return
        client.sendPayload(id, Payload.fromBytes(msg.toByteArray(Charsets.UTF_8)))
    }

    fun stop() {
        joining = false
        peerId = null
        client.stopAdvertising()
        client.stopDiscovery()
        client.stopAllEndpoints()
    }

    companion object {
        private const val SERVICE_ID = "com.yardshooter.app.GAME"
    }
}
