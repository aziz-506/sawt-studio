package dev.sawtstudio.flow

import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.telecom.CallAudioState
import android.telecom.Connection
import android.telecom.ConnectionRequest
import android.telecom.ConnectionService
import android.telecom.DisconnectCause
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.util.Log

/**
 * Ahmad round 3: heavier call simulation via a self-managed Telecom call.
 *
 * Round 2 (MODE_IN_COMMUNICATION + speaker route + silent stream) did not make
 * Samsung show Mic mode / Voice Focus on the S23 Ultra. VoIP apps that DO get
 * Mic mode register their calls with Telecom; this does the same: a
 * self-managed PhoneAccount + ConnectionService, an outgoing call placed with
 * speakerphone requested, connection set active for the dictation duration,
 * ended on stop. Self-managed calls do not ring, show no system call UI, and
 * normally do not appear in the call log.
 *
 * Everything is best-effort: any failure logs and degrades to round-2
 * behaviour; recording is never blocked or broken by this.
 */
object SawtCallSimulation {
    private const val TAG = "SawtNoise"
    private const val ACCOUNT_ID = "sawt_dictation_call"

    @Volatile
    private var activeConnection: Connection? = null

    @Volatile
    private var engageRequestedAtMs: Long = 0L

    fun handle(context: Context): PhoneAccountHandle =
        PhoneAccountHandle(
            ComponentName(context.packageName, SawtConnectionService::class.java.name),
            ACCOUNT_ID
        )

    /** Registers (idempotently) the self-managed phone account. Returns handle or null. */
    fun ensureAccount(context: Context): PhoneAccountHandle? {
        return try {
            val tm = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
                ?: return null
            val handle = handle(context)
            val account = PhoneAccount.builder(handle, "Sawt Flow")
                .setCapabilities(PhoneAccount.CAPABILITY_SELF_MANAGED)
                .setShortDescription("Sawt Flow dictation")
                .build()
            tm.registerPhoneAccount(account)
            val registered = try { tm.getPhoneAccount(handle) } catch (_: Throwable) { null }
            Log.i(
                TAG,
                "CallSimTelecom: account registered, enabled=${registered?.isEnabled} " +
                    "capabilities=${registered?.capabilities}"
            )
            handle
        } catch (t: Throwable) {
            Log.w(TAG, "CallSimTelecom: ensureAccount failed: ${t.message}")
            null
        }
    }

    /** True/false if known, null if Telecom unavailable. Self-managed accounts are enabled by default. */
    fun isAccountEnabled(context: Context): Boolean? {
        return try {
            val tm = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
                ?: return null
            tm.getPhoneAccount(handle(context))?.isEnabled
        } catch (t: Throwable) {
            Log.w(TAG, "CallSimTelecom: isAccountEnabled failed: ${t.message}")
            null
        }
    }

    fun isActive(): Boolean = activeConnection != null

    /**
     * Places the self-managed outgoing call. Async: the ConnectionService
     * callback creates the connection and marks it active. Safe to call from
     * a background thread; never throws.
     */
    fun engage(context: Context) {
        try {
            if (activeConnection != null) {
                Log.i(TAG, "CallSimTelecom: already active, skipping")
                return
            }
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (am != null && am.mode == AudioManager.MODE_IN_CALL) {
                Log.i(TAG, "CallSimTelecom: real cellular call active, skipping simulation")
                return
            }
            val tm = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
            if (tm == null) {
                Log.w(TAG, "CallSimTelecom: no TelecomManager")
                return
            }
            val handle = ensureAccount(context) ?: return
            engageRequestedAtMs = System.currentTimeMillis()
            val extras = Bundle().apply {
                putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, handle)
                putBoolean(TelecomManager.EXTRA_START_CALL_WITH_SPEAKERPHONE, true)
            }
            tm.placeCall(Uri.fromParts("tel", "000", null), extras)
            Log.i(TAG, "CallSimTelecom: placeCall issued (speakerphone requested)")
        } catch (t: Throwable) {
            Log.w(TAG, "CallSimTelecom: engage failed, continuing without it: ${t.message}")
        }
    }

    fun end(reason: String) {
        val conn = activeConnection
        activeConnection = null
        if (conn == null) return
        try {
            conn.setDisconnected(DisconnectCause(DisconnectCause.LOCAL))
        } catch (_: Throwable) {}
        try { conn.destroy() } catch (_: Throwable) {}
        Log.i(TAG, "CallSimTelecom: connection ended ($reason)")
    }

    internal fun onConnectionCreated(conn: Connection) {
        activeConnection = conn
        val dt = if (engageRequestedAtMs > 0) System.currentTimeMillis() - engageRequestedAtMs else -1
        Log.i(TAG, "CallSimTelecom: connection created after ${dt}ms, state=${conn.state}")
    }

    internal fun onConnectionGone(conn: Connection) {
        if (activeConnection === conn) activeConnection = null
    }
}

class SawtConnectionService : ConnectionService() {

    override fun onCreateOutgoingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?
    ): Connection {
        Log.i("SawtNoise", "CallSimTelecom: onCreateOutgoingConnection")
        val conn = SawtConnection()
        try {
            conn.setAddress(request?.address, TelecomManager.PRESENTATION_ALLOWED)
            conn.setConnectionProperties(Connection.PROPERTY_SELF_MANAGED)
            conn.setAudioModeIsVoip(true)
            conn.setDialing()
        } catch (t: Throwable) {
            Log.w("SawtNoise", "CallSimTelecom: connection setup failed: ${t.message}")
        }
        SawtCallSimulation.onConnectionCreated(conn)
        // Mark active shortly after dialing so Telecom treats it as an ongoing
        // VoIP call (this is the state Samsung keys Mic mode off).
        Handler(Looper.getMainLooper()).post {
            try {
                if (conn.state != Connection.STATE_DISCONNECTED) {
                    conn.setActive()
                    Log.i("SawtNoise", "CallSimTelecom: connection ACTIVE, audioState=${conn.callAudioState}")
                    conn.requestSpeakerRoute()
                }
            } catch (t: Throwable) {
                Log.w("SawtNoise", "CallSimTelecom: setActive failed: ${t.message}")
            }
        }
        return conn
    }

    override fun onCreateOutgoingConnectionFailed(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?
    ) {
        Log.w("SawtNoise", "CallSimTelecom: onCreateOutgoingConnectionFailed")
    }
}

class SawtConnection : Connection() {

    fun requestSpeakerRoute() {
        try {
            @Suppress("DEPRECATION")
            setAudioRoute(CallAudioState.ROUTE_SPEAKER)
            Log.i("SawtNoise", "CallSimTelecom: setAudioRoute(SPEAKER) requested")
        } catch (t: Throwable) {
            Log.w("SawtNoise", "CallSimTelecom: setAudioRoute failed: ${t.message}")
        }
    }

    override fun onStateChanged(state: Int) {
        Log.i("SawtNoise", "CallSimTelecom: state=$state audioState=$callAudioState")
        if (state == STATE_ACTIVE) requestSpeakerRoute()
        if (state == STATE_DISCONNECTED) SawtCallSimulation.onConnectionGone(this)
    }

    override fun onCallAudioStateChanged(state: CallAudioState?) {
        Log.i("SawtNoise", "CallSimTelecom: callAudioState=$state")
        if (state != null && state.route != CallAudioState.ROUTE_SPEAKER &&
            (state.supportedRouteMask and CallAudioState.ROUTE_SPEAKER) != 0
        ) {
            requestSpeakerRoute()
        }
    }

    override fun onDisconnect() {
        Log.i("SawtNoise", "CallSimTelecom: onDisconnect")
        try { setDisconnected(DisconnectCause(DisconnectCause.LOCAL)) } catch (_: Throwable) {}
        try { destroy() } catch (_: Throwable) {}
        SawtCallSimulation.onConnectionGone(this)
    }

    override fun onAbort() {
        Log.i("SawtNoise", "CallSimTelecom: onAbort")
        try { setDisconnected(DisconnectCause(DisconnectCause.CANCELED)) } catch (_: Throwable) {}
        try { destroy() } catch (_: Throwable) {}
        SawtCallSimulation.onConnectionGone(this)
    }
}
